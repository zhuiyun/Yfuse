#if os(iOS)
import SwiftUI

#if canImport(YfuseIOSCore)
import YfuseIOSCore
#endif

@main
struct YfuseIOSApp: App {
    @StateObject private var controller = IOSAppController()

    var body: some Scene {
        WindowGroup {
            IOSRootShellView(controller: controller)
                .preferredColorScheme(preferredScheme(controller.snapshot.appearance.theme))
                .dynamicTypeSize((controller.snapshot.appearance.largeText ? DynamicTypeSize.xxxLarge : .xSmall)...)
                .onAppear {
                    controller.onLaunch()
                }
        }
    }

    private func preferredScheme(_ mode: YfuseThemeMode) -> ColorScheme? {
        switch mode {
        case .system: return nil
        case .dark: return .dark
        case .light: return .light
        }
    }
}

struct IOSRootShellView: View {
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @ObservedObject var controller: IOSAppController

    var body: some View {
        ZStack(alignment: .bottom) {
            YfuseAmbientBackdrop()

            NavigationStack {
                Group {
                    switch controller.activeTab {
                    case .library:
                        IOSLibraryView(controller: controller)
                    case .home:
                        IOSHomeView(controller: controller)
                    case .watching:
                        IOSWatchingView(controller: controller)
                    case .servers:
                        IOSServersView(controller: controller)
                    case .profile:
                        IOSProfileView(controller: controller)
                    case .search:
                        IOSSearchView(controller: controller)
                    }
                }
                .navigationDestination(
                    isPresented: Binding(
                        get: { controller.activeSubPage != nil },
                        set: { if !$0 { controller.activeSubPage = nil } }
                    )
                ) {
                    if let page = controller.activeSubPage {
                        switch page {
                        case .calendar:
                            IOSCalendarView(controller: controller)
                        case .lists:
                            IOSListsView(controller: controller)
                        case .appearance:
                            IOSAppearanceSettingsView(controller: controller)
                        case .playback:
                            IOSPlaybackSettingsView(controller: controller)
                        case .diagnostics:
                            IOSDiagnosticsView(controller: controller)
                        }
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if controller.activeSubPage == nil {
                    IOSBottomGlassDock(
                        activeTab: $controller.activeTab,
                        glassStyle: controller.snapshot.appearance.glass,
                        reduceTransparency: controller.snapshot.appearance.reduceTransparency,
                        reduceMotion: systemReduceMotion || controller.snapshot.appearance.reduceMotion
                    )
                    .frame(maxWidth: 560)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                }
            }
        }
        .sheet(item: $controller.selectedDetailItem) { item in
            IOSMediaDetailSheet(controller: controller, item: item)
        }
        .sheet(isPresented: $controller.showAddServerSheet) {
            IOSAddServerSheet(controller: controller)
        }
        .sheet(isPresented: $controller.showOpenLinkSheet) {
            IOSOpenLinkSheet(controller: controller)
        }
        .fullScreenCover(isPresented: $controller.isShowingPlayer, onDismiss: {
            controller.closePlayer()
        }) {
            YCoreIOSPlayerSheet(
                title: controller.activePlaybackTitle,
                bridge: controller.player,
                onClose: { controller.closePlayer() }
            )
        }
        .alert("提示", isPresented: Binding(
            get: { controller.errorMessage != nil },
            set: { if !$0 { controller.errorMessage = nil } }
        )) {
            Button("确定", role: .cancel) { controller.errorMessage = nil }
        } message: {
            Text(controller.errorMessage ?? "")
        }
    }
}

/// Liquid-glass floating capsule navigation dock with sliding matched-geometry pill + detached Search orb,
/// aligned 1:1 with Android / macOS / Windows BottomNavigationDock.
struct IOSBottomGlassDock: View {
    @Binding var activeTab: IOSTab
    let glassStyle: YfuseGlassStyle
    let reduceTransparency: Bool
    let reduceMotion: Bool
    @Namespace private var dockNamespace
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        HStack(spacing: 8) {
            HStack(spacing: 2) {
                ForEach(IOSTab.mainTabs) { tab in
                    let selected = activeTab == tab
                    Button {
                        YfuseHaptics.selection()
                        if reduceMotion {
                            activeTab = tab
                        } else {
                            withAnimation(.spring(response: 0.30, dampingFraction: 0.78)) {
                                activeTab = tab
                            }
                        }
                    } label: {
                        VStack(spacing: 3) {
                            Image(systemName: tab.icon)
                                .font(.system(size: 16, weight: selected ? .semibold : .regular))
                                .symbolVariant(selected ? .fill : .none)
                            if selected {
                                Text(tab.rawValue)
                                    .font(.caption2.weight(.semibold))
                                    .dynamicTypeSize(...DynamicTypeSize.large)
                                    .lineLimit(1)
                            }
                        }
                        .foregroundStyle(selected ? YfusePalette.accent(scheme) : YfusePalette.secondaryText(scheme))
                        .frame(minWidth: 44, maxWidth: .infinity, minHeight: 44)
                        .contentShape(Rectangle())
                        .background {
                            if selected {
                                Capsule()
                                    .fill(YfusePalette.accent(scheme).opacity(scheme == .dark ? 0.22 : 0.14))
                                    .overlay(
                                        Capsule().strokeBorder(YfusePalette.accent(scheme).opacity(0.32), lineWidth: 0.75)
                                    )
                                    .matchedGeometryEffect(id: "activeDockTab", in: dockNamespace)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(tab.rawValue)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
            .padding(.horizontal, 6)
            .padding(.vertical, 6)
            .yfuseGlass(radius: 30, style: glassStyle, reduceTransparency: reduceTransparency, elevated: true)

            Button {
                YfuseHaptics.selection()
                if reduceMotion {
                    activeTab = .search
                } else {
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                        activeTab = .search
                    }
                }
            } label: {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(activeTab == .search ? YfusePalette.accent(scheme) : YfusePalette.primaryText(scheme))
                    .frame(width: 48, height: 48)
            }
            .buttonStyle(YfusePressScaleStyle(reduceMotion: reduceMotion))
            .yfuseGlass(radius: 24, style: glassStyle, reduceTransparency: reduceTransparency, elevated: true)
            .accessibilityLabel("搜索")
            .accessibilityAddTraits(activeTab == .search ? .isSelected : [])
        }
    }
}

// MARK: - Library Screen

struct IOSLibraryView: View {
    @ObservedObject var controller: IOSAppController
    @State private var heroIndex = 0
    @Environment(\.colorScheme) private var scheme

    private let columns = [
        GridItem(.adaptive(minimum: 108, maximum: 160), spacing: 12)
    ]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("媒体库")
                            .font(.largeTitle.bold())
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                        if let srv = controller.snapshot.activeServer {
                            HStack(spacing: 6) {
                                Circle().fill(YfusePalette.online).frame(width: 7, height: 7)
                                Text(srv.name)
                                    .font(.subheadline)
                                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                            }
                        } else {
                            Text("尚未连接媒体服务器")
                                .font(.subheadline)
                                .foregroundStyle(YfusePalette.secondaryText(scheme))
                        }
                    }
                    Spacer()
                    Button {
                        YfuseHaptics.impact(.light)
                        controller.showAddServerSheet = true
                    } label: {
                        Image(systemName: "plus")
                            .font(.headline)
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                            .frame(width: 44, height: 44)
                            .yfuseGlass(
                                radius: 22,
                                style: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            )
                    }
                    .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
                    .accessibilityLabel("添加服务器")
                }

                if controller.isLoading && controller.libraryItems.isEmpty {
                    loadingSkeleton
                } else {
                    let slides = Array(controller.libraryItems.prefix(6))
                    if controller.snapshot.appearance.showFeature && !slides.isEmpty {
                        heroCarousel(slides)
                    }

                    let recent = controller.snapshot.recentHistory()
                    if !recent.isEmpty {
                        HStack {
                            sectionHeader("继续观看")
                            Spacer()
                            Button("全部") {
                                controller.activeTab = .watching
                            }
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(YfusePalette.accent(scheme))
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 12) {
                                ForEach(recent) { entry in
                                    continueWatchingCard(entry)
                                }
                            }
                            .padding(.vertical, 2)
                        }
                    }

                    if controller.libraryItems.isEmpty {
                        emptyLibraryCard
                    } else {
                        sectionHeader("最近入库")
                        LazyVGrid(columns: columns, spacing: 14) {
                            ForEach(controller.libraryItems) { item in
                                IOSPosterCard(
                                    title: item.title,
                                    subtitle: item.facts,
                                    played: item.played,
                                    imageURL: controller.posterURL(for: item),
                                    glassStyle: controller.snapshot.appearance.glass,
                                    reduceTransparency: controller.snapshot.appearance.reduceTransparency,
                                    reduceMotion: controller.snapshot.appearance.reduceMotion
                                ) {
                                    YfuseHaptics.impact(.light)
                                    controller.selectedDetailItem = item
                                }
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
        }
        .refreshable {
            await controller.refreshLibrary()
        }
    }

    private var loadingSkeleton: some View {
        VStack(alignment: .leading, spacing: 18) {
            YfuseShimmerBox(reduceMotion: controller.snapshot.appearance.reduceMotion, cornerRadius: 24).frame(height: 230)
            LazyVGrid(columns: columns, spacing: 14) {
                ForEach(0..<6, id: \.self) { _ in
                    VStack(alignment: .leading, spacing: 8) {
                        YfuseShimmerBox(reduceMotion: controller.snapshot.appearance.reduceMotion, cornerRadius: 16).frame(height: 168)
                        YfuseShimmerBox(reduceMotion: controller.snapshot.appearance.reduceMotion, cornerRadius: 6).frame(width: 84, height: 12)
                    }
                }
            }
        }
    }

    private func heroCarousel(_ slides: [IOSMediaItem]) -> some View {
        ZStack(alignment: .bottomTrailing) {
            TabView(selection: $heroIndex) {
                ForEach(Array(slides.enumerated()), id: \.element.id) { idx, item in
                    heroSlide(item).tag(idx)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .onChange(of: slides.map(\.key)) { _ in heroIndex = 0 }
            .frame(height: 240)
            .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 24, style: .continuous)
                    .strokeBorder(
                        LinearGradient(
                            colors: [Color.white.opacity(0.32), Color.white.opacity(0.08)],
                            startPoint: .top,
                            endPoint: .bottom
                        ),
                        lineWidth: 1
                    )
            )
            .shadow(color: Color.black.opacity(0.32), radius: 18, x: 0, y: 10)

            if slides.count > 1 {
                HStack(spacing: 5) {
                    ForEach(0..<slides.count, id: \.self) { idx in
                        Capsule()
                            .fill(idx == heroIndex ? Color.white : Color.white.opacity(0.36))
                            .frame(width: idx == heroIndex ? 16 : 6, height: 6)
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(YfusePalette.playerScrim.opacity(0.62), in: Capsule())
                .overlay(Capsule().strokeBorder(Color.white.opacity(0.18), lineWidth: 0.75))
                .padding(14)
            }
        }
    }

    private func heroSlide(_ item: IOSMediaItem) -> some View {
        ZStack(alignment: .bottomLeading) {
            AsyncImage(url: controller.posterURL(for: item, backdrop: true)) { phase in
                switch phase {
                case .success(let image):
                    image.resizable().scaledToFill()
                default:
                    LinearGradient(
                        colors: [YfusePalette.brandPrimary.opacity(0.68), YfusePalette.darkBackground],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                }
            }
            .frame(height: 240)
            .clipped()
            .overlay(
                LinearGradient(
                    colors: [.clear, YfusePalette.playerScrim.opacity(0.45), YfusePalette.playerScrim.opacity(0.92)],
                    startPoint: .top,
                    endPoint: .bottom
                )
            )

            VStack(alignment: .leading, spacing: 7) {
                if !item.facts.isEmpty {
                    Text(item.facts)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.90))
                        .padding(.horizontal, 9)
                        .padding(.vertical, 4)
                        .background(Color.white.opacity(0.16), in: Capsule())
                        .overlay(Capsule().strokeBorder(Color.white.opacity(0.22), lineWidth: 0.75))
                }
                Text(item.title)
                    .font(.title2.bold())
                    .foregroundStyle(.white)
                    .lineLimit(1)
                HStack(spacing: 10) {
                    Button {
                        YfuseHaptics.impact(.medium)
                        Task { await controller.playMediaItem(item) }
                    } label: {
                        Label("播放", systemImage: "play.fill")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 18)
                            .padding(.vertical, 9)
                            .background(YfusePalette.primaryGradient, in: Capsule())
                    }
                    .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))

                    Button {
                        YfuseHaptics.impact(.light)
                        controller.selectedDetailItem = item
                    } label: {
                        Label("详情", systemImage: "info.circle")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 15)
                            .padding(.vertical, 9)
                            .background(.ultraThinMaterial, in: Capsule())
                            .overlay(Capsule().strokeBorder(Color.white.opacity(0.26), lineWidth: 0.8))
                    }
                    .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
                }
                .padding(.top, 2)
            }
            .padding(18)
        }
    }

    private func continueWatchingCard(_ entry: IOSHistoryEntry) -> some View {
        let item = entry.resolveItem()
        return Button {
            YfuseHaptics.impact(.light)
            Task { await controller.playMediaItem(item) }
        } label: {
            ZStack(alignment: .bottomLeading) {
                AsyncImage(url: controller.posterURL(for: item, backdrop: true)) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().scaledToFill()
                    default:
                        LinearGradient(
                            colors: [YfusePalette.brandPrimary.opacity(0.42), YfusePalette.darkBackground],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    }
                }
                .frame(width: 214, height: 122)
                .clipped()
                .overlay(
                    LinearGradient(
                        colors: [.clear, YfusePalette.playerScrim.opacity(0.92)],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                )

                VStack(alignment: .leading, spacing: 5) {
                    Text(entry.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                    Text(entry.actionLabel)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.white.opacity(0.82))
                    YfuseProgressBar(progress: entry.progressPercent / 100.0)
                }
                .padding(12)
            }
            .frame(width: 214, height: 122)
            .yfuseGlass(
                radius: 18,
                style: controller.snapshot.appearance.glass,
                reduceTransparency: controller.snapshot.appearance.reduceTransparency
            )
        }
        .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
    }

    private var emptyLibraryCard: some View {
        VStack(spacing: 14) {
            ZStack {
                Circle()
                    .fill(YfusePalette.brandPrimary.opacity(0.18))
                    .frame(width: 64, height: 64)
                Image(systemName: "film.stack")
                    .font(.system(size: 28, weight: .medium))
                    .foregroundStyle(YfusePalette.accent(scheme))
            }
            Text(controller.snapshot.activeServer == nil ? "连接你的媒体库" : "还没有可展示的作品")
                .font(.headline)
                .foregroundStyle(YfusePalette.primaryText(scheme))
            Text(controller.snapshot.activeServer == nil ? "添加 Emby 或 Jellyfin 服务器，在这里浏览影片和剧集。" : "下拉刷新媒体库，或检查当前账号的访问权限。")
                .font(.subheadline)
                .foregroundStyle(YfusePalette.secondaryText(scheme))
                .multilineTextAlignment(.center)
            YfuseAdaptiveRow(spacing: 10, minimumWidth: 300) {
                Button {
                    YfuseHaptics.impact(.light)
                    if controller.snapshot.activeServer == nil {
                        controller.showAddServerSheet = true
                    } else {
                        Task { await controller.refreshLibrary() }
                    }
                } label: {
                    Label(controller.snapshot.activeServer == nil ? "添加服务器" : "刷新媒体库",
                          systemImage: controller.snapshot.activeServer == nil ? "plus" : "arrow.clockwise")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 18)
                        .padding(.vertical, 10)
                        .background(YfusePalette.primaryGradient, in: Capsule())
                }
                .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))

                Button {
                    YfuseHaptics.impact(.light)
                    controller.showOpenLinkSheet = true
                } label: {
                    Label("打开链接", systemImage: "link")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(YfusePalette.primaryText(scheme))
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .yfuseGlass(
                            radius: 50,
                            style: controller.snapshot.appearance.glass,
                            reduceTransparency: controller.snapshot.appearance.reduceTransparency
                        )
                }
                .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
            }
            .padding(.top, 4)
        }
        .frame(maxWidth: .infinity)
        .padding(26)
        .yfuseGlass(
            radius: 24,
            style: controller.snapshot.appearance.glass,
            reduceTransparency: controller.snapshot.appearance.reduceTransparency,
            elevated: true
        )
    }

    private func sectionHeader(_ title: String) -> some View {
        Text(title)
            .font(.title3.bold())
            .foregroundStyle(YfusePalette.primaryText(scheme))
    }
}

struct IOSPosterCard: View {
    let title: String
    let subtitle: String
    let played: Bool
    let imageURL: URL?
    let glassStyle: YfuseGlassStyle
    let reduceTransparency: Bool
    let reduceMotion: Bool
    let action: () -> Void
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let innerShape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        let neutralOutline = (scheme == .dark ? Color.white : Color.black).opacity(0.10)
        Button(action: action) {
            VStack(alignment: .leading, spacing: 7) {
                ZStack(alignment: .topTrailing) {
                    AsyncImage(url: imageURL) { phase in
                        switch phase {
                        case .success(let image):
                            image.resizable().scaledToFill()
                        default:
                            Rectangle()
                                .fill(YfusePalette.brandPrimary.opacity(0.16))
                                .overlay(
                                    Image(systemName: "film")
                                        .font(.title3)
                                        .foregroundStyle(YfusePalette.secondaryText(scheme).opacity(0.6))
                                )
                        }
                    }
                    .frame(height: 168)
                    .clipped()
                    .clipShape(innerShape)
                    .overlay(innerShape.strokeBorder(neutralOutline, lineWidth: 1))

                    if played {
                        HStack(spacing: 3) {
                            Image(systemName: "checkmark")
                                .font(.system(size: 9, weight: .bold))
                                .foregroundStyle(YfusePalette.online)
                            Text("已看")
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(.white)
                        }
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(YfusePalette.playerScrim.opacity(0.76), in: Capsule())
                        .padding(7)
                    }
                }

                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(YfusePalette.primaryText(scheme))
                    .lineLimit(1)
                Text(subtitle)
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                    .lineLimit(1)
            }
            .padding(8)
            // Concentric corner math (better-ui / Apple HIG): outer 20 = inner 12 + padding 8.
            .yfuseGlass(radius: 20, style: glassStyle, reduceTransparency: reduceTransparency)
        }
        .buttonStyle(YfusePressScaleStyle(reduceMotion: reduceMotion))
    }
}

// MARK: - Home Screen

struct IOSHomeView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text("首页")
                    .font(.largeTitle.bold())
                    .foregroundStyle(YfusePalette.primaryText(scheme))

                YfuseAdaptiveRow(spacing: 12, minimumWidth: 294) {
                    metricCard(title: "媒体服务器", value: "\(controller.snapshot.servers.count)", icon: "server.rack")
                    metricCard(title: "收藏", value: "\(controller.snapshot.favorites.count)", icon: "heart.fill")
                    metricCard(title: "想看", value: "\(controller.snapshot.watchlist.count)", icon: "bookmark.fill")
                }

                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("Apple HDR & 杜比能力")
                            .font(.headline)
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                        Spacer()
                        Image(systemName: "sparkles.tv")
                            .foregroundStyle(YfusePalette.accent(scheme))
                    }
                    YfuseAdaptiveRow(spacing: 8, minimumWidth: 280) {
                        YfuseStatusPill(
                            label: controller.player.displayCaps.eligibleForHDR
                                ? String(format: "EDR %.2f×", controller.player.displayCaps.potentialEDRHeadroom)
                                : "SDR",
                            tint: controller.player.displayCaps.eligibleForHDR ? YfusePalette.online : YfusePalette.secondaryText(scheme)
                        )
                        YfuseStatusPill(
                            label: "杜比视界",
                            tint: controller.player.displayCaps.supportsDolbyVision ? YfusePalette.accent(scheme) : YfusePalette.secondaryText(scheme)
                        )
                        YfuseStatusPill(
                            label: "杜比全景声",
                            tint: controller.player.displayCaps.supportsDolbyAtmos ? YfusePalette.online : YfusePalette.secondaryText(scheme)
                        )
                    }
                    Text("YCore iOS 原生 AVFoundation / AVKit 管线，支持 fMP4 HEVC 10-bit、逐帧 HDR 元数据、杜比视界与空间音频。")
                        .font(.caption)
                        .foregroundStyle(YfusePalette.secondaryText(scheme))
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(16)
                .yfuseGlass(
                    radius: 22,
                    style: controller.snapshot.appearance.glass,
                    reduceTransparency: controller.snapshot.appearance.reduceTransparency,
                    elevated: true
                )

                if !controller.snapshot.favorites.isEmpty {
                    Text("我的收藏")
                        .font(.title3.bold())
                        .foregroundStyle(YfusePalette.primaryText(scheme))
                    ForEach(controller.snapshot.favorites.prefix(6)) { item in
                        Button {
                            YfuseHaptics.impact(.light)
                            controller.selectedDetailItem = item
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(item.title)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(YfusePalette.primaryText(scheme))
                                    Text(item.facts)
                                        .font(.caption)
                                        .foregroundStyle(YfusePalette.secondaryText(scheme))
                                }
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                            }
                            .padding(14)
                            .yfuseGlass(
                                radius: 18,
                                style: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            )
                        }
                        .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
        }
    }

    private func metricCard(title: String, value: String, icon: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Image(systemName: icon)
                .font(.caption)
                .foregroundStyle(YfusePalette.accent(scheme))
            Text(value)
                .font(.title2.bold())
                .foregroundStyle(YfusePalette.primaryText(scheme))
            Text(title)
                .font(.caption)
                .foregroundStyle(YfusePalette.secondaryText(scheme))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .yfuseGlass(
            radius: 18,
            style: controller.snapshot.appearance.glass,
            reduceTransparency: controller.snapshot.appearance.reduceTransparency
        )
    }
}

// MARK: - Watching Screen

struct IOSWatchingView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack {
                    Text("观看")
                        .font(.largeTitle.bold())
                        .foregroundStyle(YfusePalette.primaryText(scheme))
                    Spacer()
                    Button {
                        YfuseHaptics.impact(.light)
                        controller.showOpenLinkSheet = true
                    } label: {
                        Label("打开链接", systemImage: "link")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .yfuseGlass(
                                radius: 50,
                                style: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            )
                    }
                    .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
                }

                YfuseAdaptiveRow(spacing: 12, minimumWidth: 280) {
                    entryCard(title: "追剧日历", subtitle: "\(controller.snapshot.calendar.count) 条排期", icon: "calendar") {
                        controller.activeSubPage = .calendar
                    }
                    entryCard(title: "我的片单", subtitle: "收藏与想看", icon: "star.fill") {
                        controller.activeSubPage = .lists
                    }
                }

                Text("观看记录")
                    .font(.title3.bold())
                    .foregroundStyle(YfusePalette.primaryText(scheme))

                let history = controller.snapshot.recentHistory(limit: .max)
                if history.isEmpty {
                    Text("还没有播放记录。可打开链接或从媒体库开始播放。")
                        .font(.subheadline)
                        .foregroundStyle(YfusePalette.secondaryText(scheme))
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(18)
                        .yfuseGlass(
                            radius: 20,
                            style: controller.snapshot.appearance.glass,
                            reduceTransparency: controller.snapshot.appearance.reduceTransparency
                        )
                } else {
                    ForEach(history) { entry in
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(entry.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(YfusePalette.primaryText(scheme))
                                    .lineLimit(1)
                                Text(entry.actionLabel)
                                    .font(.caption)
                                    .foregroundStyle(YfusePalette.accent(scheme))
                                YfuseProgressBar(progress: entry.progressPercent / 100.0)
                            }
                            Button {
                                YfuseHaptics.impact(.medium)
                                Task { await controller.playMediaItem(entry.resolveItem()) }
                            } label: {
                                Label("播放", systemImage: "play.fill")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 8)
                                    .background(YfusePalette.primaryGradient, in: Capsule())
                            }
                            .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
                        }
                        .padding(14)
                        .yfuseGlass(
                            radius: 18,
                            style: controller.snapshot.appearance.glass,
                            reduceTransparency: controller.snapshot.appearance.reduceTransparency
                        )
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
        }
    }

    private func entryCard(title: String, subtitle: String, icon: String, action: @escaping () -> Void) -> some View {
        Button {
            YfuseHaptics.impact(.light)
            action()
        } label: {
            VStack(alignment: .leading, spacing: 7) {
                Image(systemName: icon)
                    .font(.title3)
                    .foregroundStyle(YfusePalette.accent(scheme))
                Text(title)
                    .font(.headline)
                    .foregroundStyle(YfusePalette.primaryText(scheme))
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(YfusePalette.secondaryText(scheme))
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(16)
            .yfuseGlass(
                radius: 20,
                style: controller.snapshot.appearance.glass,
                reduceTransparency: controller.snapshot.appearance.reduceTransparency
            )
        }
        .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
    }
}

// MARK: - Servers Screen

struct IOSServersView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                YfuseAdaptiveRow(spacing: 8, minimumWidth: 308, alignment: .leading) {
                    Text("服务器与来源")
                        .font(.largeTitle.bold())
                        .foregroundStyle(YfusePalette.primaryText(scheme))
                    Spacer()
                    Button {
                        YfuseHaptics.impact(.light)
                        controller.showAddServerSheet = true
                    } label: {
                        Label("添加", systemImage: "plus")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 8)
                            .background(YfusePalette.primaryGradient, in: Capsule())
                    }
                    .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
                }

                if controller.snapshot.servers.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("添加第一台服务器")
                            .font(.headline)
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                        Text("账号令牌仅保存在 iOS 系统钥匙串（Keychain）中，不会写入明文配置。")
                            .font(.subheadline)
                            .foregroundStyle(YfusePalette.secondaryText(scheme))
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(18)
                    .yfuseGlass(
                        radius: 20,
                        style: controller.snapshot.appearance.glass,
                        reduceTransparency: controller.snapshot.appearance.reduceTransparency
                    )
                } else {
                    ForEach(controller.snapshot.servers) { server in
                        let isActive = server.id == controller.snapshot.activeServer?.id
                        VStack(alignment: .leading, spacing: 10) {
                            HStack(spacing: 10) {
                                Circle()
                                    .fill(YfusePalette.serverBadgeColor(for: server.id))
                                    .frame(width: 11, height: 11)
                                Text(server.name)
                                    .font(.headline)
                                    .foregroundStyle(YfusePalette.primaryText(scheme))
                                    .lineLimit(1)
                                Spacer()
                                if isActive {
                                    YfuseStatusPill(label: "当前", tint: YfusePalette.online)
                                }
                            }
                            Text("\(server.serverKind) · \(server.baseUrl)")
                                .font(.caption)
                                .foregroundStyle(YfusePalette.secondaryText(scheme))
                                .lineLimit(1)
                            HStack(spacing: 10) {
                                if !isActive {
                                    Button("切换") {
                                        YfuseHaptics.selection()
                                        controller.selectServer(server)
                                    }
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 6)
                                    .background(YfusePalette.primaryGradient, in: Capsule())
                                }
                                Spacer()
                                Button(role: .destructive) {
                                    YfuseHaptics.impact(.light)
                                    controller.deleteServer(server)
                                } label: {
                                    Label("删除", systemImage: "trash")
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(YfusePalette.danger)
                                }
                            }
                        }
                        .padding(16)
                        .yfuseGlass(
                            radius: 20,
                            style: controller.snapshot.appearance.glass,
                            reduceTransparency: controller.snapshot.appearance.reduceTransparency,
                            elevated: isActive
                        )
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
        }
    }
}

// MARK: - Profile & Liquid-Glass Settings Subpages

struct IOSProfileView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("我的与设置")
                    .font(.largeTitle.bold())
                    .foregroundStyle(YfusePalette.primaryText(scheme))

                navRow(title: "外观与交互", subtitle: "\(controller.snapshot.appearance.theme.label) · \(controller.snapshot.appearance.glass.label)", icon: "paintbrush.fill") {
                    controller.activeSubPage = .appearance
                }
                navRow(title: "播放设置", subtitle: controller.player.displayCaps.summary, icon: "sparkles.tv") {
                    controller.activeSubPage = .playback
                }
                navRow(title: "我的片单", subtitle: "收藏 \(controller.snapshot.favorites.count) · 想看 \(controller.snapshot.watchlist.count)", icon: "heart.fill") {
                    controller.activeSubPage = .lists
                }
                navRow(title: "数据与诊断", subtitle: "YCore iOS (AVFoundation / AVKit)", icon: "waveform.path.ecg") {
                    controller.activeSubPage = .diagnostics
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
        }
    }

    private func navRow(title: String, subtitle: String, icon: String, action: @escaping () -> Void) -> some View {
        Button {
            YfuseHaptics.impact(.light)
            action()
        } label: {
            HStack(spacing: 14) {
                ZStack {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(YfusePalette.accent(scheme).opacity(0.16))
                        .frame(width: 40, height: 40)
                    Image(systemName: icon)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(YfusePalette.accent(scheme))
                }
                VStack(alignment: .leading, spacing: 3) {
                    Text(title)
                        .font(.headline)
                        .foregroundStyle(YfusePalette.primaryText(scheme))
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(YfusePalette.secondaryText(scheme))
                        .lineLimit(1)
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(YfusePalette.secondaryText(scheme))
            }
            .padding(14)
            .yfuseGlass(
                radius: 20,
                style: controller.snapshot.appearance.glass,
                reduceTransparency: controller.snapshot.appearance.reduceTransparency
            )
        }
        .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
    }
}

struct IOSAppearanceSettingsView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            YfuseAmbientBackdrop()
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    VStack(alignment: .leading, spacing: 14) {
                        Text("主题模式")
                            .font(.headline)
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                        YfuseSegmentedControl(
                            options: YfuseThemeMode.allCases.map { ($0.label, $0) },
                            selection: Binding(
                                get: { controller.snapshot.appearance.theme },
                                set: { mode in controller.updateAppearance { $0.theme = mode } }
                            ),
                            reduceMotion: controller.snapshot.appearance.reduceMotion
                        )

                        Text("玻璃材质")
                            .font(.headline)
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                            .padding(.top, 4)
                        YfuseSegmentedControl(
                            options: YfuseGlassStyle.allCases.map { ($0.label, $0) },
                            selection: Binding(
                                get: { controller.snapshot.appearance.glass },
                                set: { style in controller.updateAppearance { $0.glass = style } }
                            ),
                            reduceMotion: controller.snapshot.appearance.reduceMotion
                        )
                    }
                    .padding(16)
                    .yfuseGlass(
                        radius: 22,
                        style: controller.snapshot.appearance.glass,
                        reduceTransparency: controller.snapshot.appearance.reduceTransparency
                    )

                    VStack(spacing: 0) {
                        glassToggleRow("降低透明度", isOn: Binding(
                            get: { controller.snapshot.appearance.reduceTransparency },
                            set: { value in controller.updateAppearance { $0.reduceTransparency = value } }
                        ))
                        Divider().opacity(0.25)
                        glassToggleRow("减弱动态效果", isOn: Binding(
                            get: { controller.snapshot.appearance.reduceMotion },
                            set: { value in controller.updateAppearance { $0.reduceMotion = value } }
                        ))
                        Divider().opacity(0.25)
                        glassToggleRow("大号文字", isOn: Binding(
                            get: { controller.snapshot.appearance.largeText },
                            set: { value in controller.updateAppearance { $0.largeText = value } }
                        ))
                        Divider().opacity(0.25)
                        glassToggleRow("显示媒体库焦点推荐", isOn: Binding(
                            get: { controller.snapshot.appearance.showFeature },
                            set: { value in controller.updateAppearance { $0.showFeature = value } }
                        ))
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 6)
                    .yfuseGlass(
                        radius: 22,
                        style: controller.snapshot.appearance.glass,
                        reduceTransparency: controller.snapshot.appearance.reduceTransparency
                    )
                }
                .padding(16)
            }
        }
        .navigationTitle("外观与交互")
    }

    private func glassToggleRow(_ title: String, isOn: Binding<Bool>) -> some View {
        Toggle(title, isOn: isOn)
            .tint(YfusePalette.brandPrimary)
            .foregroundStyle(YfusePalette.primaryText(scheme))
            .padding(.vertical, 10)
    }
}

struct IOSPlaybackSettingsView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            YfuseAmbientBackdrop()
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    VStack(alignment: .leading, spacing: 12) {
                        Text("当前设备显示与音频能力")
                            .font(.headline)
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                        HStack(spacing: 8) {
                            YfuseStatusPill(
                                label: controller.player.displayCaps.eligibleForHDR
                                    ? String(format: "EDR %.2f×", controller.player.displayCaps.potentialEDRHeadroom)
                                    : "SDR",
                                tint: controller.player.displayCaps.eligibleForHDR ? YfusePalette.online : YfusePalette.secondaryText(scheme)
                            )
                            YfuseStatusPill(
                                label: "杜比视界",
                                tint: controller.player.displayCaps.supportsDolbyVision ? YfusePalette.accent(scheme) : YfusePalette.secondaryText(scheme)
                            )
                            YfuseStatusPill(
                                label: "杜比全景声",
                                tint: controller.player.displayCaps.supportsDolbyAtmos ? YfusePalette.online : YfusePalette.secondaryText(scheme)
                            )
                        }
                        metricRow("潜在 EDR 峰值", String(format: "%.2f×", controller.player.displayCaps.potentialEDRHeadroom))
                        metricRow("当前 EDR 峰值", String(format: "%.2f×", controller.player.displayCaps.currentEDRHeadroom))
                    }
                    .padding(16)
                    .yfuseGlass(
                        radius: 22,
                        style: controller.snapshot.appearance.glass,
                        reduceTransparency: controller.snapshot.appearance.reduceTransparency,
                        elevated: true
                    )

                    VStack(spacing: 0) {
                        Toggle("系统级 HDR / EDR 输出", isOn: Binding(
                            get: { controller.snapshot.hdrOutput },
                            set: { controller.updateHDRPreferences(hdr: $0) }
                        ))
                        .tint(YfusePalette.brandPrimary)
                        .padding(.vertical, 10)

                        Divider().opacity(0.25)

                        Toggle("杜比视界直通（Profile 5 / 8）", isOn: Binding(
                            get: { controller.snapshot.dolbyVisionOutput },
                            set: { controller.updateHDRPreferences(dolbyVision: $0) }
                        ))
                        .tint(YfusePalette.brandPrimary)
                        .disabled(!controller.snapshot.hdrOutput)
                        .padding(.vertical, 10)

                        Divider().opacity(0.25)

                        Toggle("空间音频与杜比全景声（EAC3）", isOn: Binding(
                            get: { controller.snapshot.spatialAudioOutput },
                            set: { controller.updateHDRPreferences(spatialAudio: $0) }
                        ))
                        .tint(YfusePalette.brandPrimary)
                        .padding(.vertical, 10)
                    }
                    .foregroundStyle(YfusePalette.primaryText(scheme))
                    .padding(.horizontal, 16)
                    .padding(.vertical, 6)
                    .yfuseGlass(
                        radius: 22,
                        style: controller.snapshot.appearance.glass,
                        reduceTransparency: controller.snapshot.appearance.reduceTransparency
                    )
                }
                .padding(16)
            }
        }
        .navigationTitle("播放、HDR 与杜比")
        .onAppear {
            controller.player.refreshDisplayCapabilities()
        }
    }

    private func metricRow(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label)
                .font(.subheadline)
                .foregroundStyle(YfusePalette.secondaryText(scheme))
            Spacer()
            Text(value)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(YfusePalette.primaryText(scheme))
        }
    }
}

struct IOSDiagnosticsView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            YfuseAmbientBackdrop()
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("YCore iOS 播放内核")
                            .font(.headline)
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                        diagRow("当前内核", controller.player.sample.engine)
                        diagRow("解码管线", controller.player.sample.decoder.isEmpty ? "VideoToolbox / AVFoundation" : controller.player.sample.decoder)
                        diagRow("渲染管线", controller.player.sample.renderer.isEmpty ? "AVKit EDR" : controller.player.sample.renderer)
                        diagRow("杜比视界实测", controller.player.sample.dolbyVisionVerified ? "已验证直通" : "待播放 HDR/DV 片源")
                        diagRow("杜比全景声实测", controller.player.sample.dolbyAtmosVerified ? "已验证空间音频" : "待播放 EAC3/Atmos 片源")
                    }
                    .padding(16)
                    .yfuseGlass(
                        radius: 22,
                        style: controller.snapshot.appearance.glass,
                        reduceTransparency: controller.snapshot.appearance.reduceTransparency
                    )

                    VStack(alignment: .leading, spacing: 10) {
                        Text("系统 EDR 遥测")
                            .font(.headline)
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                        diagRow("HDR 硬件资格", controller.player.displayCaps.eligibleForHDR ? "可用" : "仅 SDR")
                        diagRow("HDR 模式掩码", "0x\(String(controller.player.displayCaps.hdrModeMask, radix: 16))")
                        diagRow("潜在 EDR Headroom", String(format: "%.2f×", controller.player.displayCaps.potentialEDRHeadroom))
                        Button {
                            YfuseHaptics.impact(.light)
                            controller.player.refreshDisplayCapabilities()
                        } label: {
                            Text("刷新硬件检测")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(YfusePalette.primaryGradient, in: Capsule())
                        }
                        .padding(.top, 4)
                    }
                    .padding(16)
                    .yfuseGlass(
                        radius: 22,
                        style: controller.snapshot.appearance.glass,
                        reduceTransparency: controller.snapshot.appearance.reduceTransparency
                    )
                }
                .padding(16)
            }
        }
        .navigationTitle("数据与诊断")
    }

    private func diagRow(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label)
                .font(.subheadline)
                .foregroundStyle(YfusePalette.secondaryText(scheme))
            Spacer()
            Text(value)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(YfusePalette.primaryText(scheme))
        }
    }
}

// MARK: - Search, Lists, Calendar & Glass Sheets

struct IOSSearchView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme
    @State private var results: [IOSMediaItem] = []
    @State private var searchError: String?
    @State private var searching = false
    @State private var retry = 0

    private struct SearchRequest: Equatable {
        let text: String
        let serverID: String?
        let retry: Int
    }

    private var request: SearchRequest {
        SearchRequest(
            text: controller.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines),
            serverID: controller.snapshot.activeServer?.id,
            retry: retry
        )
    }

    @MainActor
    private func search(_ submitted: SearchRequest) async {
        results = []
        searchError = nil
        searching = false
        guard !submitted.text.isEmpty else { return }
        let local = controller.snapshot.searchPersonalMedia(submitted.text)
        guard let server = controller.snapshot.activeServer else {
            results = local
            return
        }
        searching = true
        defer { if !Task.isCancelled && submitted == request { searching = false } }
        do {
            try await Task.sleep(nanoseconds: 280_000_000)
            try Task.checkCancellation()
            let remote = try await controller.emby.browse(server: server, query: submitted.text, limit: 48)
            guard !Task.isCancelled, submitted == request else { return }
            let keys = Set(remote.map(\.key))
            results = remote + local.filter { !keys.contains($0.key) }
        } catch {
            guard !Task.isCancelled, submitted == request else { return }
            results = local
            searchError = error.localizedDescription
        }
    }

    var body: some View {
        let current = request
        VStack(spacing: 14) {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                TextField("搜索电影、剧集和我的片单", text: $controller.searchQuery)
                    .font(.body)
                    .foregroundStyle(YfusePalette.primaryText(scheme))
                    .submitLabel(.search)
                    .onSubmit { if searchError != nil { retry += 1 } }
                if !controller.searchQuery.isEmpty {
                    Button {
                        controller.searchQuery = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(YfusePalette.secondaryText(scheme))
                            .frame(width: 44, height: 44)
                    }
                    .accessibilityLabel("清空搜索")
                }
            }
            .frame(minHeight: 44)
            .padding(.horizontal, 14)
            .padding(.vertical, 4)
            .yfuseGlass(
                radius: 22,
                style: controller.snapshot.appearance.glass,
                reduceTransparency: controller.snapshot.appearance.reduceTransparency
            )
            .padding(.horizontal, 16)
            .padding(.top, 10)

            ScrollView {
                LazyVStack(spacing: 10) {
                    if current.text.isEmpty {
                        Text(current.serverID == nil ? "搜索本地片单和观看历史，连接服务器后还可以搜索媒体库。" : "输入片名，搜索媒体库和我的片单。")
                            .foregroundStyle(YfusePalette.secondaryText(scheme))
                    } else if searching {
                        ProgressView("正在搜索…")
                    } else if let searchError {
                        Text(searchError).foregroundStyle(YfusePalette.secondaryText(scheme))
                        Button("重试") { retry += 1 }.frame(minHeight: 44)
                    } else if results.isEmpty {
                        Text("没有找到相关影片").font(.headline)
                        Text("换个片名或关键词试试。").foregroundStyle(YfusePalette.secondaryText(scheme))
                    }
                    if current.serverID == nil && results.isEmpty {
                        Button("添加服务器") { controller.showAddServerSheet = true }
                            .frame(minHeight: 44)
                    }
                    ForEach(results, id: \.key) { item in
                        Button {
                            YfuseHaptics.impact(.light)
                            controller.selectedDetailItem = item
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(item.title)
                                        .font(.headline)
                                        .foregroundStyle(YfusePalette.primaryText(scheme))
                                    Text(item.facts)
                                        .font(.caption)
                                        .foregroundStyle(YfusePalette.secondaryText(scheme))
                                }
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                            }
                            .padding(14)
                            .yfuseGlass(
                                radius: 18,
                                style: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            )
                        }
                        .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))
                    }
                }
                .padding(.horizontal, 16)
            }
        }
        .task(id: current) { await search(current) }
    }
}

struct IOSListsView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            YfuseAmbientBackdrop()
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    listSection("想看（\(controller.snapshot.watchlist.count)）", items: controller.snapshot.watchlist)
                    listSection("收藏（\(controller.snapshot.favorites.count)）", items: controller.snapshot.favorites)
                }
                .padding(16)
            }
        }
        .navigationTitle("我的片单")
    }

    private func listSection(_ title: String, items: [IOSMediaItem]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .font(.headline)
                .foregroundStyle(YfusePalette.primaryText(scheme))
            if items.isEmpty {
                Text("暂无影片")
                    .font(.subheadline)
                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
                    .yfuseGlass(radius: 18, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)
            } else {
                ForEach(items, id: \.key) { item in
                    Button {
                        controller.selectedDetailItem = item
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.title).font(.subheadline.weight(.semibold)).foregroundStyle(YfusePalette.primaryText(scheme))
                                Text(item.facts).font(.caption).foregroundStyle(YfusePalette.secondaryText(scheme))
                            }
                            Spacer()
                            Image(systemName: "chevron.right").font(.caption).foregroundStyle(YfusePalette.secondaryText(scheme))
                        }
                        .padding(14)
                        .yfuseGlass(radius: 16, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }
}

struct IOSCalendarView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            YfuseAmbientBackdrop()
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if controller.snapshot.calendar.isEmpty {
                        Text("暂无追剧排期")
                            .font(.subheadline)
                            .foregroundStyle(YfusePalette.secondaryText(scheme))
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(18)
                            .yfuseGlass(radius: 20, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)
                    } else {
                        ForEach(controller.snapshot.calendar) { entry in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(entry.title).font(.headline).foregroundStyle(YfusePalette.primaryText(scheme))
                                Text("\(entry.episodeLabel) · \(entry.airDate)")
                                    .font(.caption)
                                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(16)
                            .yfuseGlass(radius: 18, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)
                        }
                    }
                }
                .padding(16)
            }
        }
        .navigationTitle("追剧日历")
    }
}

struct IOSMediaDetailSheet: View {
    @ObservedObject var controller: IOSAppController
    let item: IOSMediaItem
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        NavigationStack {
            ZStack {
                YfuseAmbientBackdrop()
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        ZStack(alignment: .bottomLeading) {
                            AsyncImage(url: controller.posterURL(for: item, backdrop: true)) { phase in
                                if case .success(let image) = phase {
                                    image.resizable().scaledToFill()
                                } else {
                                    LinearGradient(
                                        colors: [YfusePalette.brandPrimary.opacity(0.45), YfusePalette.darkBackground],
                                        startPoint: .topLeading,
                                        endPoint: .bottomTrailing
                                    )
                                }
                            }
                            .frame(height: 230)
                            .clipped()
                            .overlay(
                                LinearGradient(
                                    colors: [.clear, YfusePalette.playerScrim.opacity(0.88)],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            )

                            VStack(alignment: .leading, spacing: 6) {
                                Text(item.title)
                                    .font(.title2.bold())
                                    .foregroundStyle(.white)
                                Text(item.facts)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.white.opacity(0.82))
                            }
                            .padding(18)
                        }
                        .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 22, style: .continuous)
                                .strokeBorder(Color.white.opacity(0.20), lineWidth: 1)
                        )

                        HStack(spacing: 10) {
                            Button {
                                YfuseHaptics.impact(.medium)
                                dismiss()
                                Task { await controller.playMediaItem(item) }
                            } label: {
                                Label("立即播放", systemImage: "play.fill")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 12)
                                    .background(YfusePalette.primaryGradient, in: Capsule())
                            }
                            .buttonStyle(YfusePressScaleStyle(reduceMotion: controller.snapshot.appearance.reduceMotion))

                            let fav = controller.isFavorite(item)
                            Button {
                                YfuseHaptics.impact(.light)
                                controller.toggleFavorite(item)
                            } label: {
                                Image(systemName: fav ? "heart.fill" : "heart")
                                    .foregroundStyle(fav ? YfusePalette.danger : YfusePalette.primaryText(scheme))
                                    .frame(width: 46, height: 46)
                                    .yfuseGlass(radius: 23, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)
                            }

                            .accessibilityLabel(fav ? "取消收藏" : "收藏")
                            .accessibilityAddTraits(fav ? .isSelected : [])

                            let wl = controller.isInWatchlist(item)
                            Button {
                                YfuseHaptics.impact(.light)
                                controller.toggleWatchlist(item)
                            } label: {
                                Image(systemName: wl ? "bookmark.fill" : "bookmark")
                                    .foregroundStyle(wl ? YfusePalette.accent(scheme) : YfusePalette.primaryText(scheme))
                                    .frame(width: 46, height: 46)
                                    .yfuseGlass(radius: 23, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)
                            }
                            .accessibilityLabel(wl ? "移出想看" : "加入想看")
                            .accessibilityAddTraits(wl ? .isSelected : [])
                        }

                        if !item.overview.isEmpty {
                            VStack(alignment: .leading, spacing: 8) {
                                Text("剧情简介")
                                    .font(.headline)
                                    .foregroundStyle(YfusePalette.primaryText(scheme))
                                Text(item.overview)
                                    .font(.body)
                                    .lineSpacing(4)
                                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(16)
                            .yfuseGlass(radius: 20, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("影片详情")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }
}

struct IOSAddServerSheet: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme

    @State private var name = ""
    @State private var url = "https://"
    @State private var username = ""
    @State private var password = ""
    @State private var kind = "Emby"
    @State private var connecting = false
    @State private var allowHTTP = false

    private var normalizedURL: String? { try? IOSEmbyClient.normalizeBaseURL(url) }
    private var usesHTTP: Bool { normalizedURL?.lowercased().hasPrefix("http://") == true }
    private var canSubmit: Bool {
        !connecting && normalizedURL != nil && (!usesHTTP || allowHTTP) &&
            !username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        NavigationStack {
            ZStack {
                YfuseAmbientBackdrop()
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        VStack(alignment: .leading, spacing: 12) {
                            Text("服务器类型").font(.headline).foregroundStyle(YfusePalette.primaryText(scheme))
                            YfuseSegmentedControl(
                                options: [("Emby", "Emby"), ("Jellyfin", "Jellyfin")],
                                selection: $kind,
                                reduceMotion: controller.snapshot.appearance.reduceMotion
                            )
                            glassField("名称（可选）", text: $name)
                            glassField("服务器地址", text: $url, isURL: true)
                                .onChange(of: url) { _ in
                                    allowHTTP = false
                                    controller.serverLoginError = nil
                                }
                            if normalizedURL == nil && !["", "https://", "http://"].contains(url) {
                                Text("请填写完整的 HTTP 或 HTTPS 服务器地址。")
                                    .font(.subheadline)
                                    .foregroundStyle(YfusePalette.danger)
                            }
                            if usesHTTP {
                                Toggle("我信任此网络并允许 HTTP 连接", isOn: $allowHTTP)
                                Text("HTTP 会明文传输密码和令牌。建议使用 HTTPS。")
                                    .font(.subheadline)
                                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                            }
                        }
                        .padding(16)
                        .yfuseGlass(radius: 22, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)

                        VStack(alignment: .leading, spacing: 12) {
                            Text("账号凭据").font(.headline).foregroundStyle(YfusePalette.primaryText(scheme))
                            glassField("用户名", text: $username)
                                .textContentType(.username)
                            SecureField("密码", text: $password)
                                .textContentType(.password)
                                .font(.body)
                                .padding(12)
                                .background((scheme == .dark ? Color.white : Color.black).opacity(0.08), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .padding(16)
                        .yfuseGlass(radius: 22, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)
                        if let loginError = controller.serverLoginError {
                            Text(loginError).font(.subheadline).foregroundStyle(YfusePalette.danger)
                        }
                    }
                    .padding(16)
                    .disabled(connecting)
                }
            }
            .onAppear { controller.serverLoginError = nil }
            .interactiveDismissDisabled(connecting)
            .navigationTitle("添加服务器")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }.disabled(connecting)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(connecting ? "登录中…" : "登录并连接") {
                        guard canSubmit else { return }
                        connecting = true
                        YfuseHaptics.impact(.light)
                        Task {
                            defer { connecting = false }
                            if await controller.addServer(
                                name: name,
                                rawURL: url,
                                username: username,
                                password: password,
                                kind: kind
                            ) {
                                dismiss()
                            }
                        }
                    }
                    .disabled(!canSubmit)
                }
            }
        }
    }

    private func glassField(_ placeholder: String, text: Binding<String>, isURL: Bool = false) -> some View {
        TextField(placeholder, text: text)
            .font(.body)
            .keyboardType(isURL ? .URL : .default)
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .padding(12)
            .background((scheme == .dark ? Color.white : Color.black).opacity(0.08), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

struct IOSOpenLinkSheet: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme

    @State private var rawURL = ""
    @State private var title = ""
    @State private var validationError: String?

    var body: some View {
        NavigationStack {
            ZStack {
                YfuseAmbientBackdrop()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        VStack(alignment: .leading, spacing: 12) {
                            Text("直接播放网络流")
                                .font(.headline)
                                .foregroundStyle(YfusePalette.primaryText(scheme))
                            Text("支持 HLS fMP4 HDR10 / 杜比视界 / MP4 直链，地址与进度不会落盘保存。")
                                .font(.caption)
                                .foregroundStyle(YfusePalette.secondaryText(scheme))
                            TextField("https://example.com/master.m3u8", text: $rawURL)
                                .font(.body)
                                .keyboardType(.URL)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .padding(12)
                                .background((scheme == .dark ? Color.white : Color.black).opacity(0.08), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                            TextField("自定义标题（可选）", text: $title)
                                .font(.body)
                                .padding(12)
                                .background((scheme == .dark ? Color.white : Color.black).opacity(0.08), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                            if let validationError {
                                Text(validationError)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(YfusePalette.danger)
                            }
                        }
                        .padding(16)
                        .yfuseGlass(radius: 22, style: controller.snapshot.appearance.glass, reduceTransparency: controller.snapshot.appearance.reduceTransparency)
                    }
                    .padding(16)
                }
            }
            .navigationTitle("打开视频链接")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("播放") {
                        if let error = controller.openExternalLink(rawURL, title: title) {
                            validationError = error
                        } else {
                            YfuseHaptics.impact(.medium)
                            dismiss()
                        }
                    }
                }
            }
        }
    }
}
#endif
