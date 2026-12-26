import SwiftUI

/// Mirrors composeApp/src/commonMain/kotlin/com/yfuse/core/designsystem/Tokens.kt 1:1.
enum YfusePalette {
    static let brandPrimary = Color(red: 0x3D / 255.0, green: 0x64 / 255.0, blue: 0xC9 / 255.0)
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
}

struct YfuseGlassModifier: ViewModifier {
    let cornerRadius: CGFloat
    let style: YfuseGlassStyle
    let reduceTransparency: Bool
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let border = (scheme == .dark ? Color.white : Color.black).opacity(reduceTransparency ? 0.30 : 0.14)
        Group {
            if reduceTransparency {
                content
                    .background(scheme == .dark ? Color(red: 0x14 / 255, green: 0x1B / 255, blue: 0x2A / 255) : Color.white, in: shape)
            } else {
                content
                    .background(style == .liquid ? AnyShapeStyle(.ultraThinMaterial) : AnyShapeStyle(.regularMaterial), in: shape)
            }
        }
        .overlay(shape.strokeBorder(border, lineWidth: 1))
        .clipShape(shape)
    }
}

extension View {
    func yfuseGlass(
        radius: CGFloat = 20,
        style: YfuseGlassStyle = .liquid,
        reduceTransparency: Bool = false
    ) -> some View {
        modifier(YfuseGlassModifier(cornerRadius: radius, style: style, reduceTransparency: reduceTransparency))
    }
}
