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
                .dynamicTypeSize(controller.snapshot.appearance.largeText ? .xxxLarge : .large)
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
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack(alignment: .bottom) {
            YfusePalette.pageBackground(scheme).ignoresSafeArea()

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
                .safeAreaInset(edge: .bottom) {
                    Color.clear.frame(height: 84)
                }
                .navigationDestination(item: $controller.activeSubPage) { page in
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

            if controller.activeSubPage == nil {
                IOSBottomGlassDock(
                    activeTab: $controller.activeTab,
                    glassStyle: controller.snapshot.appearance.glass,
                    reduceTransparency: controller.snapshot.appearance.reduceTransparency
                )
                .padding(.horizontal, 14)
                .padding(.bottom, 8)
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

/// Liquid-glass floating capsule navigation dock + detached circular Search button,
/// aligned 1:1 with Android / macOS / Windows BottomNavigationDock.
struct IOSBottomGlassDock: View {
    @Binding var activeTab: IOSTab
    let glassStyle: YfuseGlassStyle
    let reduceTransparency: Bool
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        HStack(spacing: 10) {
            HStack(spacing: 4) {
                ForEach(IOSTab.mainTabs) { tab in
                    let selected = activeTab == tab
                    Button {
                        withAnimation(.easeInOut(duration: 0.18)) {
                            activeTab = tab
                        }
                    } label: {
                        VStack(spacing: 3) {
                            Image(systemName: tab.icon)
                                .font(.system(size: 16, weight: selected ? .semibold : .regular))
                            Text(tab.rawValue)
                                .font(.system(size: 10, weight: selected ? .semibold : .medium))
                        }
                        .foregroundStyle(selected ? YfusePalette.accent(scheme) : YfusePalette.secondaryText(scheme))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(
                            Capsule().fill(selected ? YfusePalette.accent(scheme).opacity(0.16) : Color.clear)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 6)
            .yfuseGlass(radius: 28, style: glassStyle, reduceTransparency: reduceTransparency)

            Button {
                withAnimation(.easeInOut(duration: 0.18)) {
                    activeTab = .search
                }
            } label: {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(activeTab == .search ? YfusePalette.accent(scheme) : YfusePalette.primaryText(scheme))
                    .frame(width: 54, height: 54)
            }
            .buttonStyle(.plain)
            .yfuseGlass(radius: 27, style: glassStyle, reduceTransparency: reduceTransparency)
            .accessibilityLabel("搜索")
        }
    }
}

// MARK: - Library Screen

struct IOSLibraryView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    private let columns = [
        GridItem(.adaptive(minimum: 110, maximum: 160), spacing: 12)
    ]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("媒体库")
                            .font(.largeTitle.bold())
                            .foregroundStyle(YfusePalette.primaryText(scheme))
                        Text(controller.snapshot.activeServer?.name ?? "尚未连接媒体服务器")
                            .font(.subheadline)
                            .foregroundStyle(YfusePalette.secondaryText(scheme))
                    }
                    Spacer()
                    Button {
                        controller.showAddServerSheet = true
                    } label: {
                        Image(systemName: "plus")
                            .font(.headline)
                            .frame(width: 38, height: 38)
                            .yfuseGlass(
                                radius: 19,
                                style: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            )
                    }
                    .buttonStyle(.plain)
                }

                if controller.snapshot.appearance.showFeature, let hero = controller.libraryItems.first {
                    heroCard(hero)
                }

                let recent = controller.snapshot.recentHistory(limit: 8)
                if !recent.isEmpty {
                    sectionHeader("继续观看")
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 12) {
                            ForEach(recent) { entry in
                                Button {
                                    controller.selectedDetailItem = entry.resolveItem()
                                } label: {
                                    VStack(alignment: .leading, spacing: 6) {
                                        Text(entry.title)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(YfusePalette.primaryText(scheme))
                                            .lineLimit(1)
                                        Text(entry.actionLabel)
                                            .font(.caption)
                                            .foregroundStyle(YfusePalette.accent(scheme))
                                    }
                                    .frame(width: 170, alignment: .leading)
                                    .padding(12)
                                    .yfuseGlass(
                                        radius: 16,
                                        style: controller.snapshot.appearance.glass,
                                        reduceTransparency: controller.snapshot.appearance.reduceTransparency
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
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
                                imageURL: controller.posterURL(for: item),
                                glassStyle: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            ) {
                                controller.selectedDetailItem = item
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
        }
        .refreshable {
            await controller.refreshLibrary()
        }
    }

    private func heroCard(_ item: IOSMediaItem) -> some View {
        ZStack(alignment: .bottomLeading) {
            AsyncImage(url: controller.posterURL(for: item, backdrop: true)) { phase in
                switch phase {
                case .success(let image):
                    image.resizable().scaledToFill()
                default:
                    LinearGradient(
                        colors: [YfusePalette.brandPrimary.opacity(0.65), YfusePalette.darkBackground],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                }
            }
            .frame(height: 210)
            .clipped()
            .overlay(
                LinearGradient(
                    colors: [.clear, Color.black.opacity(0.78)],
                    startPoint: .top,
                    endPoint: .bottom
                )
            )

            VStack(alignment: .leading, spacing: 6) {
                Text(item.title)
                    .font(.title2.bold())
                    .foregroundStyle(.white)
                    .lineLimit(1)
                Text(item.facts)
                    .font(.caption)
                    .foregroundStyle(.white.opacity(0.82))
                HStack(spacing: 10) {
                    Button {
                        Task { await controller.playMediaItem(item) }
                    } label: {
                        Label("播放", systemImage: "play.fill")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 8)
                            .background(YfusePalette.brandPrimary, in: Capsule())
                    }
                    Button {
                        controller.selectedDetailItem = item
                    } label: {
                        Text("详情")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(.ultraThinMaterial, in: Capsule())
                    }
                }
                .padding(.top, 4)
            }
            .padding(16)
        }
        .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
    }

    private var emptyLibraryCard: some View {
        VStack(spacing: 12) {
            Image(systemName: "film.stack")
                .font(.system(size: 34))
                .foregroundStyle(YfusePalette.accent(scheme))
            Text("连接 Emby 或 Jellyfin 媒体库")
                .font(.headline)
                .foregroundStyle(YfusePalette.primaryText(scheme))
            Text("支持 iOS 系统级 EDR / HDR10 / 杜比视界与空间音频直通播放")
                .font(.subheadline)
                .foregroundStyle(YfusePalette.secondaryText(scheme))
                .multilineTextAlignment(.center)
            HStack(spacing: 10) {
                Button("添加服务器") {
                    controller.showAddServerSheet = true
                }
                .buttonStyle(.borderedProminent)
                .tint(YfusePalette.brandPrimary)

                Button("打开视频链接") {
                    controller.showOpenLinkSheet = true
                }
                .buttonStyle(.bordered)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(24)
        .yfuseGlass(
            radius: 22,
            style: controller.snapshot.appearance.glass,
            reduceTransparency: controller.snapshot.appearance.reduceTransparency
        )
    }

    private func sectionHeader(_ title: String) -> some View {
        Text(title)
            .font(.headline)
            .foregroundStyle(YfusePalette.primaryText(scheme))
    }
}

struct IOSPosterCard: View {
    let title: String
    let subtitle: String
    let imageURL: URL?
    let glassStyle: YfuseGlassStyle
    let reduceTransparency: Bool
    let action: () -> Void
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 6) {
                AsyncImage(url: imageURL) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().scaledToFill()
                    default:
                        Rectangle()
                            .fill(YfusePalette.brandPrimary.opacity(0.18))
                            .overlay(
                                Image(systemName: "film")
                                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                            )
                    }
                }
                .frame(height: 168)
                .clipped()
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(YfusePalette.primaryText(scheme))
                    .lineLimit(1)
                Text(subtitle)
                    .font(.caption2)
                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                    .lineLimit(1)
            }
            .padding(8)
            .yfuseGlass(radius: 18, style: glassStyle, reduceTransparency: reduceTransparency)
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Home Screen

struct IOSHomeView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("首页")
                    .font(.largeTitle.bold())
                    .foregroundStyle(YfusePalette.primaryText(scheme))

                HStack(spacing: 12) {
                    metricCard(title: "媒体服务器", value: "\(controller.snapshot.servers.count)")
                    metricCard(title: "收藏", value: "\(controller.snapshot.favorites.count)")
                    metricCard(title: "待看", value: "\(controller.snapshot.watchlist.count)")
                }

                VStack(alignment: .leading, spacing: 8) {
                    Text("Apple HDR & 杜比显示能力")
                        .font(.headline)
                        .foregroundStyle(YfusePalette.primaryText(scheme))
                    Text(controller.player.displayCaps.summary)
                        .font(.subheadline)
                        .foregroundStyle(YfusePalette.accent(scheme))
                    Text("YCore iOS 使用原生 AVFoundation / AVKit 管线，支持 fMP4 HEVC 10-bit、逐帧 HDR 元数据、杜比视界与空间音频。")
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

                if !controller.snapshot.favorites.isEmpty {
                    Text("我的收藏")
                        .font(.headline)
                        .foregroundStyle(YfusePalette.primaryText(scheme))
                    ForEach(controller.snapshot.favorites.prefix(6)) { item in
                        Button {
                            controller.selectedDetailItem = item
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(item.title)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(YfusePalette.primaryText(scheme))
                                    Text(item.facts)
                                        .font(.caption)
                                        .foregroundStyle(YfusePalette.secondaryText(scheme))
                                }
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.caption)
                                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                            }
                            .padding(14)
                            .yfuseGlass(
                                radius: 16,
                                style: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
        }
    }

    private func metricCard(title: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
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
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text("观看")
                        .font(.largeTitle.bold())
                        .foregroundStyle(YfusePalette.primaryText(scheme))
                    Spacer()
                    Button {
                        controller.showOpenLinkSheet = true
                    } label: {
                        Label("打开链接", systemImage: "link")
                            .font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .yfuseGlass(
                                radius: 16,
                                style: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            )
                    }
                    .buttonStyle(.plain)
                }

                HStack(spacing: 12) {
                    entryCard(title: "追剧日历", subtitle: "\(controller.snapshot.calendar.count) 条排期", icon: "calendar") {
                        controller.activeSubPage = .calendar
                    }
                    entryCard(title: "个人片单", subtitle: "收藏与待看", icon: "star") {
                        controller.activeSubPage = .lists
                    }
                }

                Text("观看记录")
                    .font(.headline)
                    .foregroundStyle(YfusePalette.primaryText(scheme))

                let history = controller.snapshot.recentHistory(limit: 20)
                if history.isEmpty {
                    Text("暂无播放记录，点击右上角「打开链接」或从媒体库开始播放。")
                        .font(.subheadline)
                        .foregroundStyle(YfusePalette.secondaryText(scheme))
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(18)
                        .yfuseGlass(
                            radius: 18,
                            style: controller.snapshot.appearance.glass,
                            reduceTransparency: controller.snapshot.appearance.reduceTransparency
                        )
                } else {
                    ForEach(history) { entry in
                        HStack {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(entry.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(YfusePalette.primaryText(scheme))
                                Text(entry.actionLabel)
                                    .font(.caption)
                                    .foregroundStyle(YfusePalette.accent(scheme))
                            }
                            Spacer()
                            Button("播放") {
                                Task { await controller.playMediaItem(entry.resolveItem()) }
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(YfusePalette.brandPrimary)
                        }
                        .padding(14)
                        .yfuseGlass(
                            radius: 16,
                            style: controller.snapshot.appearance.glass,
                            reduceTransparency: controller.snapshot.appearance.reduceTransparency
                        )
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
        }
    }

    private func entryCard(title: String, subtitle: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 6) {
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
            .padding(14)
            .yfuseGlass(
                radius: 18,
                style: controller.snapshot.appearance.glass,
                reduceTransparency: controller.snapshot.appearance.reduceTransparency
            )
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Servers Screen

struct IOSServersView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text("服务器")
                        .font(.largeTitle.bold())
                        .foregroundStyle(YfusePalette.primaryText(scheme))
                    Spacer()
                    Button {
                        controller.showAddServerSheet = true
                    } label: {
                        Label("添加", systemImage: "plus")
                            .font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .yfuseGlass(
                                radius: 16,
                                style: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            )
                    }
                    .buttonStyle(.plain)
                }

                if controller.snapshot.servers.isEmpty {
                    Text("尚未配置 Emby / Jellyfin 服务器。服务器凭据仅保存在 iOS 钥匙串（Keychain）中。")
                        .font(.subheadline)
                        .foregroundStyle(YfusePalette.secondaryText(scheme))
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(18)
                        .yfuseGlass(
                            radius: 18,
                            style: controller.snapshot.appearance.glass,
                            reduceTransparency: controller.snapshot.appearance.reduceTransparency
                        )
                } else {
                    ForEach(controller.snapshot.servers) { server in
                        let isActive = server.id == controller.snapshot.activeServer?.id
                        HStack(spacing: 12) {
                            Circle()
                                .fill(isActive ? YfusePalette.online : YfusePalette.secondaryText(scheme).opacity(0.4))
                                .frame(width: 10, height: 10)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(server.name)
                                    .font(.headline)
                                    .foregroundStyle(YfusePalette.primaryText(scheme))
                                Text("\(server.serverKind) · \(server.baseUrl)")
                                    .font(.caption)
                                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                                    .lineLimit(1)
                            }
                            Spacer()
                            if !isActive {
                                Button("切换") {
                                    controller.selectServer(server)
                                }
                                .buttonStyle(.bordered)
                            }
                            Button(role: .destructive) {
                                controller.deleteServer(server)
                            } label: {
                                Image(systemName: "trash")
                            }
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
            .padding(.top, 12)
        }
    }
}

// MARK: - Profile & Settings

struct IOSProfileView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("我的")
                    .font(.largeTitle.bold())
                    .foregroundStyle(YfusePalette.primaryText(scheme))

                navRow(title: "外观与玻璃材质", subtitle: "\(controller.snapshot.appearance.theme.label) · \(controller.snapshot.appearance.glass.label)", icon: "paintbrush") {
                    controller.activeSubPage = .appearance
                }
                navRow(title: "播放、HDR 与杜比设置", subtitle: controller.player.displayCaps.summary, icon: "sparkles.tv") {
                    controller.activeSubPage = .playback
                }
                navRow(title: "个人片单", subtitle: "收藏 \(controller.snapshot.favorites.count) · 待看 \(controller.snapshot.watchlist.count)", icon: "heart") {
                    controller.activeSubPage = .lists
                }
                navRow(title: "播放内核与 EDR 诊断", subtitle: "YCore iOS (AVFoundation / AVKit)", icon: "waveform.path.ecg") {
                    controller.activeSubPage = .diagnostics
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
        }
    }

    private func navRow(title: String, subtitle: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: icon)
                    .font(.title3)
                    .foregroundStyle(YfusePalette.accent(scheme))
                    .frame(width: 30)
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
                    .font(.caption)
                    .foregroundStyle(YfusePalette.secondaryText(scheme))
            }
            .padding(16)
            .yfuseGlass(
                radius: 18,
                style: controller.snapshot.appearance.glass,
                reduceTransparency: controller.snapshot.appearance.reduceTransparency
            )
        }
        .buttonStyle(.plain)
    }
}

struct IOSAppearanceSettingsView: View {
    @ObservedObject var controller: IOSAppController

    var body: some View {
        Form {
            Section("外观主题") {
                Picker("主题模式", selection: Binding(
                    get: { controller.snapshot.appearance.theme },
                    set: { mode in controller.updateAppearance { $0.theme = mode } }
                )) {
                    ForEach(YfuseThemeMode.allCases, id: \.self) { mode in
                        Text(mode.label).tag(mode)
                    }
                }
                .pickerStyle(.segmented)

                Picker("玻璃风格", selection: Binding(
                    get: { controller.snapshot.appearance.glass },
                    set: { style in controller.updateAppearance { $0.glass = style } }
                )) {
                    ForEach(YfuseGlassStyle.allCases, id: \.self) { style in
                        Text(style.label).tag(style)
                    }
                }
                .pickerStyle(.segmented)
            }

            Section("无障碍与首页布局") {
                Toggle("降低透明度", isOn: Binding(
                    get: { controller.snapshot.appearance.reduceTransparency },
                    set: { value in controller.updateAppearance { $0.reduceTransparency = value } }
                ))
                Toggle("减弱动态效果", isOn: Binding(
                    get: { controller.snapshot.appearance.reduceMotion },
                    set: { value in controller.updateAppearance { $0.reduceMotion = value } }
                ))
                Toggle("更大字号", isOn: Binding(
                    get: { controller.snapshot.appearance.largeText },
                    set: { value in controller.updateAppearance { $0.largeText = value } }
                ))
                Toggle("显示媒体库焦点推荐", isOn: Binding(
                    get: { controller.snapshot.appearance.showFeature },
                    set: { value in controller.updateAppearance { $0.showFeature = value } }
                ))
            }
        }
        .navigationTitle("外观与玻璃材质")
    }
}

struct IOSPlaybackSettingsView: View {
    @ObservedObject var controller: IOSAppController

    var body: some View {
        Form {
            Section("Apple 系统级 HDR 与杜比") {
                Toggle("系统级 HDR / EDR 输出", isOn: Binding(
                    get: { controller.snapshot.hdrOutput },
                    set: { controller.updateHDRPreferences(hdr: $0) }
                ))
                Toggle("杜比视界直通（Dolby Vision）", isOn: Binding(
                    get: { controller.snapshot.dolbyVisionOutput },
                    set: { controller.updateHDRPreferences(dolbyVision: $0) }
                ))
                .disabled(!controller.snapshot.hdrOutput)
                Toggle("空间音频与杜比全景声（Dolby Atmos）", isOn: Binding(
                    get: { controller.snapshot.spatialAudioOutput },
                    set: { controller.updateHDRPreferences(spatialAudio: $0) }
                ))
            }

            Section("当前设备能力") {
                LabeledContent("显示能力", value: controller.player.displayCaps.summary)
                LabeledContent("潜在 EDR 峰值", value: String(format: "%.2f×", controller.player.displayCaps.potentialEDRHeadroom))
                LabeledContent("当前 EDR 峰值", value: String(format: "%.2f×", controller.player.displayCaps.currentEDRHeadroom))
                LabeledContent("杜比视界支持", value: controller.player.displayCaps.supportsDolbyVision ? "支持" : "不支持")
                LabeledContent("杜比全景声 / 空间音频", value: controller.player.displayCaps.supportsDolbyAtmos ? "支持" : "立体声路由")
            }
        }
        .navigationTitle("播放、HDR 与杜比")
        .onAppear {
            controller.player.refreshDisplayCapabilities()
        }
    }
}

struct IOSDiagnosticsView: View {
    @ObservedObject var controller: IOSAppController

    var body: some View {
        Form {
            Section("YCore iOS 播放内核") {
                LabeledContent("当前内核", value: controller.player.sample.engine)
                LabeledContent("解码管线", value: controller.player.sample.decoder.isEmpty ? "VideoToolbox / AVFoundation" : controller.player.sample.decoder)
                LabeledContent("渲染管线", value: controller.player.sample.renderer.isEmpty ? "AVKit EDR" : controller.player.sample.renderer)
                LabeledContent("杜比视界已验证", value: controller.player.sample.dolbyVisionVerified ? "是" : "待播放 HDR/DV 片源")
                LabeledContent("杜比全景声已验证", value: controller.player.sample.dolbyAtmosVerified ? "是" : "待播放 EAC3/Atmos 片源")
            }
            Section("系统 EDR 遥测") {
                LabeledContent("HDR 硬件资格", value: controller.player.displayCaps.eligibleForHDR ? "可用" : "仅 SDR")
                LabeledContent("HDR 模式掩码", value: "0x\(String(controller.player.displayCaps.hdrModeMask, radix: 16))")
                LabeledContent("潜在 EDR Headroom", value: String(format: "%.2f×", controller.player.displayCaps.potentialEDRHeadroom))
                Button("刷新硬件检测") {
                    controller.player.refreshDisplayCapabilities()
                }
            }
        }
        .navigationTitle("内核与 EDR 诊断")
    }
}

// MARK: - Search, Lists, Calendar & Sheets

struct IOSSearchView: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        VStack(spacing: 12) {
            HStack {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(YfusePalette.secondaryText(scheme))
                TextField("搜索电影、剧集...", text: $controller.searchQuery)
                    .submitLabel(.search)
                    .onSubmit {
                        Task { await controller.runSearch() }
                    }
                if !controller.searchQuery.isEmpty {
                    Button {
                        controller.searchQuery = ""
                        controller.searchResults = []
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(YfusePalette.secondaryText(scheme))
                    }
                }
            }
            .padding(12)
            .yfuseGlass(
                radius: 16,
                style: controller.snapshot.appearance.glass,
                reduceTransparency: controller.snapshot.appearance.reduceTransparency
            )
            .padding(.horizontal, 16)
            .padding(.top, 12)

            ScrollView {
                LazyVStack(spacing: 10) {
                    ForEach(controller.searchResults) { item in
                        Button {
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
                                radius: 16,
                                style: controller.snapshot.appearance.glass,
                                reduceTransparency: controller.snapshot.appearance.reduceTransparency
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

struct IOSListsView: View {
    @ObservedObject var controller: IOSAppController

    var body: some View {
        List {
            Section("收藏（\(controller.snapshot.favorites.count)）") {
                ForEach(controller.snapshot.favorites) { item in
                    Button(item.title) { controller.selectedDetailItem = item }
                }
            }
            Section("待看（\(controller.snapshot.watchlist.count)）") {
                ForEach(controller.snapshot.watchlist) { item in
                    Button(item.title) { controller.selectedDetailItem = item }
                }
            }
        }
        .navigationTitle("个人片单")
    }
}

struct IOSCalendarView: View {
    @ObservedObject var controller: IOSAppController

    var body: some View {
        List {
            if controller.snapshot.calendar.isEmpty {
                Text("暂无追剧排期")
                    .foregroundStyle(.secondary)
            } else {
                ForEach(controller.snapshot.calendar) { entry in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(entry.title).font(.headline)
                        Text("\(entry.episodeLabel) · \(entry.airDate)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
        .navigationTitle("追剧日历")
    }
}

struct IOSMediaDetailSheet: View {
    @ObservedObject var controller: IOSAppController
    let item: IOSMediaItem
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    AsyncImage(url: controller.posterURL(for: item, backdrop: true)) { phase in
                        if case .success(let image) = phase {
                            image.resizable().scaledToFill()
                        } else {
                            Color.gray.opacity(0.2)
                        }
                    }
                    .frame(height: 200)
                    .clipped()
                    .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))

                    Text(item.title).font(.title2.bold())
                    Text(item.facts).font(.subheadline).foregroundStyle(.secondary)

                    HStack(spacing: 10) {
                        Button {
                            dismiss()
                            Task { await controller.playMediaItem(item) }
                        } label: {
                            Label("播放", systemImage: "play.fill")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(YfusePalette.brandPrimary)

                        Button {
                            controller.toggleFavorite(item)
                        } label: {
                            Image(systemName: controller.isFavorite(item) ? "heart.fill" : "heart")
                        }
                        .buttonStyle(.bordered)

                        Button {
                            controller.toggleWatchlist(item)
                        } label: {
                            Image(systemName: controller.isInWatchlist(item) ? "bookmark.fill" : "bookmark")
                        }
                        .buttonStyle(.bordered)
                    }

                    if !item.overview.isEmpty {
                        Text(item.overview)
                            .font(.body)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(16)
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

    @State private var name = ""
    @State private var url = "https://"
    @State private var username = ""
    @State private var password = ""
    @State private var kind = "Emby"

    var body: some View {
        NavigationStack {
            Form {
                Section("服务器信息") {
                    Picker("类型", selection: $kind) {
                        Text("Emby").tag("Emby")
                        Text("Jellyfin").tag("Jellyfin")
                    }
                    .pickerStyle(.segmented)
                    TextField("名称（可选）", text: $name)
                    TextField("服务器地址", text: $url)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
                Section("账号凭据") {
                    TextField("用户名", text: $username)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("密码", text: $password)
                }
            }
            .navigationTitle("添加服务器")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("连接") {
                        Task {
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
                    .disabled(url.trimmingCharacters(in: .whitespaces).isEmpty || username.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}

struct IOSOpenLinkSheet: View {
    @ObservedObject var controller: IOSAppController
    @Environment(\.dismiss) private var dismiss

    @State private var rawURL = ""
    @State private var title = ""
    @State private var validationError: String?

    var body: some View {
        NavigationStack {
            Form {
                Section("直接播放网络流（支持 HLS fMP4 HDR / 杜比视界 / MP4）") {
                    TextField("https://example.com/master.m3u8", text: $rawURL)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField("自定义标题（可选）", text: $title)
                }
                if let validationError {
                    Section {
                        Text(validationError).foregroundStyle(YfusePalette.danger)
                    }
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
                            dismiss()
                        }
                    }
                }
            }
        }
    }
}
#endif
