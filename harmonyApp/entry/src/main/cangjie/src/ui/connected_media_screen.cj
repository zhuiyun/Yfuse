package com.yfuse.harmony.entry

import com.yfuse.harmony.entry.design.DesignTokens

import ohos.base.*
import ohos.arkui.component.*
import ohos.arkui.state_management.*
import ohos.arkui.state_macro_manage.*
import com.yfuse.harmony.entry.data.*
import com.yfuse.harmony.entry.provider.*
import com.yfuse.harmony.entry.storage.*
import com.yfuse.harmony.entry.network.*

/** Real Emby/Jellyfin slice; other feature pages keep their existing capability gates. */
@Component
class ConnectedMediaScreen {
    var mode: Int64 = 0
    var onOpenTmdb: () -> Unit = { => }
    var onOpenCalendar: () -> Unit = { => }
    var onPlayingChanged: (Bool) -> Unit = { _ => }
    @State var revision: Int64 = 0
    @State var endpoint: String = ""
    @State var userName: String = ""
    @State var password: String = ""
    @State var query: String = ""
    @State var jellyfin: Bool = false
    var session: ConnectedMediaSession = createConnectedMediaSession()

    func aboutToAppear(): Unit {
        session.changed = { => revision++; onPlayingChanged(session.route == 2) }
        session.restore()
        query = session.draftQuery
        if (mode != 2 && session.route == 0 && session.items.isEmpty()) { session.refresh() }
        session.changed()
    }
    func aboutToDisappear(): Unit { session.leave(); onPlayingChanged(false) }

    func build() {
        Column {
            if (revision >= 0) {
                if (session.route == 2) {
                    PlayerScreen(source: session.source, title: session.selected.title, resumePositionMs: session.resumeMs,
                        onCheckpoint: { position, paused, force => session.checkpoint(position, paused, force) },
                        onBack: { => session.back() })
                } else {
                    Scroll {
                        Column {
                            Text(if (session.route == 1) { "影片详情" } else if (mode == 0) { "首页" } else if (mode == 2) { "服务器与来源" } else if (mode == 3) { "搜索" } else { "媒体库" }).fontColor(Color(DesignTokens.darkText))
                                .fontSize(DesignTokens.typeDisplay).fontWeight(FontWeight.Bold)
                            Blank().height(DesignTokens.cardGap)
                            if (mode == 0 && session.route == 0 && !session.registry.servers.isEmpty()) {
                                Text("搜索已连接的片库，选择影片查看详情与可用版本").fontColor(Color(DesignTokens.darkSecondary))
                            }
                            if (!session.error.isEmpty()) { Text(session.error).fontColor(Color(DesignTokens.darkText)) }
                            if (session.loading) {
                                Text(if (session.route == 1) { "正在读取可用版本…" } else if (mode == 2) { "正在连接服务器…" } else { "正在更新媒体列表…" }).fontColor(Color(DesignTokens.darkText))
                            }
                            if (!session.loading && !session.error.isEmpty() && session.ready && mode != 2 && session.route == 0 && !session.registry.servers.isEmpty()) {
                                GlassAction("重新加载", { => session.refresh() })
                            }
                            if (session.route == 1) {
                                GlassAction(if (mode == 3) { "返回搜索结果" } else if (mode == 0) { "返回首页" } else { "返回媒体库" }, { => session.back() })
                                if (!session.loading && session.detailFailed) {
                                    GlassAction("重新读取详情与片源", { => session.retryDetail() })
                                }
                                DetailScreen(detail: session.selected, sources: session.sources, loading: session.loading,
                                    resumeMs: session.resumeMs,
                                    onPlay: { => session.play() },
                                    onPlaySource: { id => session.play(selectedSourceId: id) })
                            } else {
                                if (mode == 2 || session.registry.servers.isEmpty()) {
                                    LoginForm()
                                    Blank().height(DesignTokens.cardGap)
                                }
                                ForEach(session.registry.servers.toArray(), { server: SavedServer =>
                                    Blank().height(8)
                                    Button(server.serverName + " · " + server.userName).width(100.percent).height(48).backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge)
                                        .onClick({ => session.chooseServer(server); query = session.draftQuery })
                                })
                                if (mode != 2 && !session.registry.servers.isEmpty()) {
                                    Blank().height(DesignTokens.cardGap)
                                    TextInput(text: query, placeholder: "搜索当前服务器").backgroundColor(Color(DesignTokens.darkSurface)).borderRadius(DesignTokens.radiusMedium).fontColor(Color(DesignTokens.darkText)).placeholderColor(Color(DesignTokens.darkSecondary))
                                        .onChange({ value => query = value; session.draftQuery = value })
                                    Row {
                                        Button("搜索").layoutWeight(1).height(48).backgroundColor(Color(DesignTokens.darkAccent)).fontColor(Color(DesignTokens.darkOnAccent)).borderRadius(DesignTokens.radiusSmall).enabled(!session.loading).onClick({ => session.load(query) })
                                        Button("刷新").layoutWeight(1).height(48).backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge).enabled(!session.loading).onClick({ => session.refresh() })
                                    }
                                    if (session.pages.hasPrevious()) {
                                        Button("上一页").backgroundColor(Color(DesignTokens.glassControl))
                                            .fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge)
                                            .enabled(!session.loading).onClick({ => session.previous() })
                                    }
                                    if (!session.items.isEmpty()) {
                                        Text("第 ${session.pages.start + 1}–${session.pages.start + session.items.size} 项")
                                            .fontColor(Color(DesignTokens.darkSecondary))
                                    }
                                    ForEach(session.items.toArray(), { item: MediaItemModel =>
                                        Blank().height(8)
                                        Button(item.title + " · " + item.subtitle).height(48).backgroundColor(Color(DesignTokens.glassPanel)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusMedium).width(100.percent)
                                            .onClick({ => session.open(item) })
                                    })
                                    if (!session.loading && session.error.isEmpty() && session.items.isEmpty()) { Text("暂无媒体，请选择服务器或调整搜索词").fontColor(Color(DesignTokens.darkText)) }
                                    if (session.hasMore) {
                                        Button("下一页").backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge).enabled(!session.loading).onClick({ => session.more() })
                                    }
                                }
                            }
                        }.padding(18).width(100.percent)
                    }.layoutWeight(1)
                }
            }
        }.width(100.percent).layoutWeight(1).backgroundColor(Color(DesignTokens.darkBackground))
    }
    @Builder
    func LoginForm() {
        Column {
            Text("添加服务器").fontColor(Color(DesignTokens.darkText)).fontSize(20)
            Button(if (jellyfin) { "类型：Jellyfin" } else { "类型：Emby" }).backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge).onClick({ => jellyfin = !jellyfin })
            Blank().height(8)
            TextInput(text: endpoint, placeholder: "https://媒体服务器").backgroundColor(Color(DesignTokens.darkSurface)).borderRadius(DesignTokens.radiusMedium).fontColor(Color(DesignTokens.darkText)).placeholderColor(Color(DesignTokens.darkSecondary)).onChange({ value => endpoint = value })
            Blank().height(8)
            TextInput(text: userName, placeholder: "用户名").backgroundColor(Color(DesignTokens.darkSurface)).borderRadius(DesignTokens.radiusMedium).fontColor(Color(DesignTokens.darkText)).placeholderColor(Color(DesignTokens.darkSecondary)).onChange({ value => userName = value })
            Blank().height(8)
            TextInput(text: password, placeholder: "密码").backgroundColor(Color(DesignTokens.darkSurface)).borderRadius(DesignTokens.radiusMedium).fontColor(Color(DesignTokens.darkText)).placeholderColor(Color(DesignTokens.darkSecondary)).type(InputType.Password).onChange({ value => password = value })
            Blank().height(DesignTokens.cardGap)
            Button("登录并连接").width(100.percent).height(48).backgroundColor(Color(DesignTokens.darkAccent)).fontColor(Color(DesignTokens.darkOnAccent)).borderRadius(DesignTokens.radiusSmall).enabled(session.ready && !session.loading).onClick({ =>
                let submitted = password; password = ""
                session.login(if (jellyfin) { ProviderKind.Jellyfin } else { ProviderKind.Emby },
                    endpoint, userName, submitted, false)
            })
        }.padding(12).width(100.percent).backgroundColor(Color(DesignTokens.glassPanel)).borderRadius(DesignTokens.radiusMedium)
    }
}

func createConnectedMediaSession(): ConnectedMediaSession {
    return ConnectedMediaSession(NativeStringPreferenceStore(), AssetStoreSecretStore(),
        NativeSecretReferenceFactory(), HarmonyHttpTransport())
}
