import SwiftUI
#if os(iOS)
import UIKit
#endif

#if canImport(YfuseIOSCore)
import YfuseIOSCore
#endif

/// Mirrors composeApp/src/commonMain/kotlin/com/yfuse/core/designsystem/Tokens.kt 1:1.
enum YfusePalette {
    static let brandPrimary = Color(red: 0x3D / 255.0, green: 0x64 / 255.0, blue: 0xC9 / 255.0)
    static let brandGradTop = Color(red: 0x8F / 255.0, green: 0xB2 / 255.0, blue: 0xE8 / 255.0)
    static let brandGradBottom = Color(red: 0x5B / 255.0, green: 0x7F / 255.0, blue: 0xD1 / 255.0)
    static let darkBackground = Color(red: 0x08 / 255.0, green: 0x0D / 255.0, blue: 0x17 / 255.0)
    static let lightBackground = Color(red: 0xF3 / 255.0, green: 0xF5 / 255.0, blue: 0xF8 / 255.0)
    static let darkText = Color(red: 0xEE / 255.0, green: 0xF0 / 255.0, blue: 0xF3 / 255.0)
    static let lightText = Color(red: 0x15 / 255.0, green: 0x1A / 255.0, blue: 0x22 / 255.0)
    static let darkSub = Color(red: 0x9A / 255.0, green: 0xA4 / 255.0, blue: 0xB4 / 255.0)
    static let lightSub = Color(red: 0x5F / 255.0, green: 0x68 / 255.0, blue: 0x76 / 255.0)
    static let playerScrim = Color(red: 0x08 / 255.0, green: 0x0B / 255.0, blue: 0x12 / 255.0)
    static let accentDark = Color(red: 0x8F / 255.0, green: 0xB2 / 255.0, blue: 0xE8 / 255.0)
    static let danger = Color(red: 0xC9 / 255.0, green: 0x58 / 255.0, blue: 0x4A / 255.0)
    static let online = Color(red: 0x4F / 255.0, green: 0xB5 / 255.0, blue: 0x6A / 255.0)

    private static let serverBadgePalette: [Color] = [
        Color(red: 0x66 / 255.0, green: 0x89 / 255.0, blue: 0xD3 / 255.0),
        Color(red: 0xC9 / 255.0, green: 0x8F / 255.0, blue: 0x5B / 255.0),
        Color(red: 0x82 / 255.0, green: 0x98 / 255.0, blue: 0xC1 / 255.0),
        Color(red: 0x71 / 255.0, green: 0x98 / 255.0, blue: 0xCB / 255.0),
    ]

    static func serverBadgeColor(for id: String) -> Color {
        var hash = 0
        for scalar in id.unicodeScalars {
            hash = (hash &* 31) &+ Int(scalar.value)
        }
        return serverBadgePalette[abs(hash) % serverBadgePalette.count]
    }

    static func pageBackground(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? darkBackground : lightBackground
    }

    static func primaryText(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? darkText : lightText
    }

    static func secondaryText(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? darkSub : lightSub
    }

    static func accent(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? accentDark : brandPrimary
    }

    static var primaryGradient: LinearGradient {
        LinearGradient(
            colors: [brandPrimary, brandGradBottom],
            startPoint: .topLeading,
            endPoint: .bottomTrailing
        )
    }
}

/// Atmospheric ambient backdrop matching composeApp AppBackdrop with subtle radial luminescence.
struct YfuseAmbientBackdrop: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            YfusePalette.pageBackground(scheme)
            RadialGradient(
                colors: [
                    YfusePalette.brandPrimary.opacity(scheme == .dark ? 0.22 : 0.11),
                    Color.clear,
                ],
                center: .topLeading,
                startRadius: 20,
                endRadius: 420
            )
            RadialGradient(
                colors: [
                    YfusePalette.brandGradTop.opacity(scheme == .dark ? 0.12 : 0.08),
                    Color.clear,
                ],
                center: .bottomTrailing,
                startRadius: 10,
                endRadius: 360
            )
        }
        .ignoresSafeArea()
    }
}

/// Keep related actions side by side only while their scaled content fits.
struct YfuseAdaptiveRow<Content: View>: View {
    let spacing: CGFloat
    let alignment: HorizontalAlignment
    @ScaledMetric private var minimumWidth: CGFloat
    private let content: Content

    init(spacing: CGFloat, minimumWidth: CGFloat, alignment: HorizontalAlignment = .center,
         @ViewBuilder content: () -> Content) {
        self.spacing = spacing
        self.alignment = alignment
        self._minimumWidth = ScaledMetric(wrappedValue: minimumWidth, relativeTo: .body)
        self.content = content()
    }

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: spacing) { content }.frame(minWidth: minimumWidth)
            VStack(alignment: alignment, spacing: spacing) { content }
        }
    }
}

struct YfuseGlassModifier: ViewModifier {
    let cornerRadius: CGFloat
    let style: YfuseGlassStyle
    let reduceTransparency: Bool
    let elevated: Bool
    @Environment(\.colorScheme) private var scheme

    @Environment(\.accessibilityReduceTransparency) private var useSolidSurfaces

    func body(content: Content) -> some View {
        let opaque = useSolidSurfaces || reduceTransparency
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let rim = LinearGradient(
            colors: [
                Color.white.opacity(scheme == .dark ? (elevated ? 0.34 : 0.22) : 0.72),
                (scheme == .dark ? Color.white : Color.black).opacity(opaque ? 0.26 : 0.10),
                (scheme == .dark ? Color.white : Color.black).opacity(0.05),
            ],
            startPoint: .top,
            endPoint: .bottom
        )
        Group {
            if opaque {
                content
                    .background(
                        scheme == .dark
                            ? Color(white: 0.115)
                            : Color.white,
                        in: shape
                    )
            } else {
                content
                    .background(
                        style == .liquid ? AnyShapeStyle(.ultraThinMaterial) : AnyShapeStyle(.regularMaterial),
                        in: shape
                    )
            }
        }
        .overlay(shape.strokeBorder(rim, lineWidth: 1))
        .clipShape(shape)
        .shadow(
            color: Color.black.opacity(scheme == .dark ? (elevated ? 0.38 : 0.20) : (elevated ? 0.12 : 0.06)),
            radius: elevated ? 22 : 10,
            x: 0,
            y: elevated ? 10 : 4
        )
    }
}

struct YfusePressScaleStyle: ButtonStyle {
    let reduceMotion: Bool

    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let gentle = reduceMotion || systemReduceMotion
        configuration.label
            .scaleEffect(configuration.isPressed && !gentle ? 0.968 : 1.0)
            .opacity(configuration.isPressed ? 0.92 : 1.0)
            .animation(gentle ? .easeOut(duration: 0.11) : .spring(response: 0.24, dampingFraction: 0.76), value: configuration.isPressed)
    }
}

enum YfuseHaptics {
    static func selection() {
        #if os(iOS)
        UISelectionFeedbackGenerator().selectionChanged()
        #endif
    }

    static func impact(_ style: ImpactKind = .light) {
        #if os(iOS)
        let generator: UIImpactFeedbackGenerator
        switch style {
        case .light: generator = UIImpactFeedbackGenerator(style: .light)
        case .medium: generator = UIImpactFeedbackGenerator(style: .medium)
        }
        generator.impactOccurred()
        #endif
    }

    enum ImpactKind {
        case light
        case medium
    }
}

struct YfuseProgressBar: View {
    let progress: Double

    var body: some View {
        GeometryReader { proxy in
            let clamped = min(max(progress, 0.0), 1.0)
            ZStack(alignment: .leading) {
                Capsule().fill(Color.white.opacity(0.22))
                if clamped > 0 {
                    Capsule()
                        .fill(
                            LinearGradient(
                                colors: [YfusePalette.brandGradBottom, YfusePalette.brandGradTop],
                                startPoint: .leading,
                                endPoint: .trailing
                            )
                        )
                        .frame(width: max(6, proxy.size.width * clamped))
                }
            }
        }
        .frame(height: 3.5)
    }
}

struct YfuseStatusPill: View {
    let label: String
    let tint: Color
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        HStack(spacing: 6) {
            Circle()
                .fill(tint)
                .frame(width: 6.5, height: 6.5)
            Text(label)
                .font(.caption.weight(.medium).monospacedDigit())
                .foregroundStyle(YfusePalette.primaryText(scheme))
                .lineLimit(1)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(tint.opacity(0.14), in: Capsule())
        .overlay(Capsule().strokeBorder(tint.opacity(0.32), lineWidth: 1))
    }
}

struct YfuseSegmentedControl<T: Hashable>: View {
    let options: [(title: String, value: T)]
    @Binding var selection: T
    let reduceMotion: Bool
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @Namespace private var pillNamespace
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        HStack(spacing: 4) {
            ForEach(options, id: \.value) { option in
                let active = selection == option.value
                Button {
                    YfuseHaptics.selection()
                    if reduceMotion || systemReduceMotion {
                        selection = option.value
                    } else {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
                            selection = option.value
                        }
                    }
                } label: {
                    Text(option.title)
                        .font(.subheadline.weight(active ? .semibold : .medium))
                        .foregroundStyle(active ? Color.white : YfusePalette.secondaryText(scheme))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                        .background {
                            if active {
                                Capsule()
                                    .fill(YfusePalette.primaryGradient)
                                    .matchedGeometryEffect(id: "segmentPill", in: pillNamespace)
                            }
                        }
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(active ? .isSelected : [])
            }
        }
        .padding(4)
        .background(
            Capsule().fill((scheme == .dark ? Color.white : Color.black).opacity(0.08))
        )
    }
}

struct YfuseShimmerBox: View {
    let reduceMotion: Bool
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @Environment(\.colorScheme) private var scheme
    let cornerRadius: CGFloat
    @State private var phase: CGFloat = -0.6

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let ink = scheme == .dark ? Color.white : Color.black
        shape
            .fill(ink.opacity(0.08))
            .overlay {
                if !reduceMotion && !systemReduceMotion {
                    GeometryReader { geo in
                        LinearGradient(
                            colors: [.clear, ink.opacity(0.14), .clear],
                            startPoint: .leading,
                            endPoint: .trailing
                        )
                        .frame(width: geo.size.width * 0.7)
                        .offset(x: geo.size.width * phase)
                    }
                    .clipShape(shape)
                    .onAppear {
                        phase = -0.7
                        withAnimation(.linear(duration: 1.35).repeatForever(autoreverses: false)) {
                            phase = 1.4
                        }
                    }
                }
            }
            .accessibilityHidden(true)
    }
}

extension View {
    func yfuseGlass(
        radius: CGFloat = 20,
        style: YfuseGlassStyle = .liquid,
        reduceTransparency: Bool = false,
        elevated: Bool = false
    ) -> some View {
        modifier(
            YfuseGlassModifier(
                cornerRadius: radius,
                style: style,
                reduceTransparency: reduceTransparency,
                elevated: elevated
            )
        )
    }
}
