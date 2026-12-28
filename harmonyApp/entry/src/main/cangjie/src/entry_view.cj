package com.yfuse.harmony.entry

import com.yfuse.harmony.entry.design.DesignTokens

import ohos.base.*
import ohos.arkui.component.*
import ohos.arkui.state_management.*
import ohos.arkui.state_macro_manage.*

@Entry
@Component
class EntryView {
    @State var connectedPlaying: Bool = false
    let homeSession = createConnectedMediaSession()
    let librarySession = createConnectedMediaSession()
    let serversSession = createConnectedMediaSession()
    let searchSession = createConnectedMediaSession()
    @State var selectedTab: Int64 = 0
    @State var homeRoute: Int64 = 0
    @State var libraryRoute: Int64 = 0
    @State var serversRoute: Int64 = 0
    @State var searchRoute: Int64 = 0
    @State var profileRoute: Int64 = 0
    @State var sessionsFromAccount: Bool = false
    @State var playerSource: String = ""

    func build() {
        Column {
            if (atRoot()) {
                RootContent()
            } else {
                SecondaryContent()
            }

            if (atRoot() && !connectedPlaying) {
                Row {
                    NavButton("首页", 0)
                    NavButton("媒体库", 1)
                    NavButton("服务器", 2)
                    NavButton("搜索", 3)
                    NavButton("我的", 4)
                }
                .width(100.percent).height(DesignTokens.tabBarHeight)
                .backgroundColor(Color(DesignTokens.glassPanel)).borderRadius(DesignTokens.radiusLarge)
            }
        }
        .width(100.percent)
        .height(100.percent).backgroundColor(Color(DesignTokens.darkBackground))
    }

    @Builder
    func RootContent() {
        if (selectedTab == 0) {
            ConnectedMediaScreen(mode: 0, session: homeSession,
                onOpenTmdb: { => homeRoute = 3 }, onOpenCalendar: { => homeRoute = 4 },
                onPlayingChanged: { value => connectedPlaying = value })
        } else if (selectedTab == 1) {
            ConnectedMediaScreen(mode: 1, session: librarySession,
                onPlayingChanged: { value => connectedPlaying = value })
        } else if (selectedTab == 2) {
            ConnectedMediaScreen(mode: 2, session: serversSession,
                onPlayingChanged: { value => connectedPlaying = value })
        } else if (selectedTab == 3) {
            ConnectedMediaScreen(mode: 3, session: searchSession,
                onPlayingChanged: { value => connectedPlaying = value })
        } else {
            ProfileScreen(
                onOpenServers: () => { selectedTab = 2 },
                onOpenDownloads: () => { profileRoute = 1 },
                onOpenAccount: () => { profileRoute = 2 },
                onOpenSessions: () => { sessionsFromAccount = false; profileRoute = 3 }
            )
        }
    }

    @Builder
    func SecondaryContent() {
        Column {
            Row {
                Button("‹ 返回").height(48).backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge).onClick(() => { popOne() })
                Blank()
            }.height(52).padding(left: 12, right: 12)

            if (selectedTab == 0) {
                if (homeRoute == 1) {
                    DetailScreen(
                        onPlay: () => { popToRoot(); selectedTab = 3 },
                        onOpenEpisodes: () => { homeRoute = 5 }
                    )
                } else if (homeRoute == 2) {
                    PlayerScreen(source: playerSource, onBack: () => { popOne() })
                } else if (homeRoute == 3) {
                    TmdbInfoScreen(onOpenDetail: () => { homeRoute = 1 })
                } else if (homeRoute == 4) {
                    CalendarScreen(onOpenDetail: () => { homeRoute = 1 })
                } else {
                    SeasonEpisodesScreen(onPlay: () => { popToRoot(); selectedTab = 3 })
                }
            } else if (selectedTab == 1) {
                if (libraryRoute == 1) {
                    LibraryGridScreen(onOpenDetail: () => { libraryRoute = 2 })
                } else if (libraryRoute == 2) {
                    DetailScreen(
                        onPlay: () => { popToRoot(); selectedTab = 3 },
                        onOpenEpisodes: () => { libraryRoute = 4 }
                    )
                } else if (libraryRoute == 3) {
                    PlayerScreen(source: playerSource, onBack: () => { popOne() })
                } else {
                    SeasonEpisodesScreen(onPlay: () => { popToRoot(); selectedTab = 3 })
                }
            } else if (selectedTab == 2) {
                ServerEditorScreen()
            } else if (selectedTab == 3) {
                if (searchRoute == 1) {
                    DetailScreen(
                        onPlay: () => { popToRoot(); selectedTab = 3 },
                        onOpenEpisodes: () => { searchRoute = 3 }
                    )
                } else if (searchRoute == 2) {
                    PlayerScreen(source: playerSource, onBack: () => { popOne() })
                } else {
                    SeasonEpisodesScreen(onPlay: () => { popToRoot(); selectedTab = 3 })
                }
            } else {
                if (profileRoute == 1) {
                    DownloadsScreen(onBrowseLibrary: { => profileRoute = 0; selectedTab = 1 })
                } else if (profileRoute == 2) {
                    AccountSettingsScreen(onOpenSessions: () => { sessionsFromAccount = true; profileRoute = 3 },
                        onOpenServers: { => profileRoute = 0; selectedTab = 2 })
                } else if (profileRoute == 3) {
                    AccountSessionsScreen()
                }
            }
        }.width(100.percent).height(100.percent).backgroundColor(Color(DesignTokens.darkBackground))
    }

    @Builder
    func NavButton(label: String, index: Int64) {
        Button(label).backgroundColor(Color(if (selectedTab == index) { DesignTokens.darkAccent } else { DesignTokens.glassPanel })).fontColor(Color(if (selectedTab == index) { DesignTokens.darkOnAccent } else { DesignTokens.darkText })).borderRadius(DesignTokens.radiusLarge)
            .onClick { event =>
                if (selectedTab == index) { popToRoot() } else { selectedTab = index }
            }
            .layoutWeight(1)
            .height(48)
    }

    private func atRoot(): Bool {
        if (selectedTab == 0) { return homeRoute == 0 }
        if (selectedTab == 1) { return libraryRoute == 0 }
        if (selectedTab == 2) { return serversRoute == 0 }
        if (selectedTab == 3) { return searchRoute == 0 }
        return profileRoute == 0
    }

    private func popOne(): Unit {
        if (selectedTab == 0 && (homeRoute == 2 || homeRoute == 5)) { homeRoute = 1 }
        else if (selectedTab == 1 && libraryRoute > 1) { libraryRoute = if (libraryRoute == 2) { 1 } else { 2 } }
        else if (selectedTab == 3 && searchRoute > 1) { searchRoute = 1 }
        else if (selectedTab == 4 && profileRoute == 3 && sessionsFromAccount) { profileRoute = 2 }
        else { popToRoot() }
    }

    private func popToRoot(): Unit {
        if (selectedTab == 0) { homeRoute = 0 }
        else if (selectedTab == 1) { libraryRoute = 0 }
        else if (selectedTab == 2) { serversRoute = 0 }
        else if (selectedTab == 3) { searchRoute = 0 }
        else { profileRoute = 0 }
    }
}
