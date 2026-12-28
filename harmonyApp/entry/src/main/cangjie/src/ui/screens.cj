package com.yfuse.harmony.entry

import com.yfuse.harmony.entry.design.DesignTokens

import ohos.base.*
import ohos.arkui.component.*
import ohos.arkui.state_management.*
import ohos.arkui.state_macro_manage.*

@Component
class HomeScreen {
    var onOpenDetail: () -> Unit = { => }
    var onPlay: () -> Unit = { => }
    var onOpenTmdb: () -> Unit = { => }
    var onOpenCalendar: () -> Unit = { => }

    func build() {
        Scroll {
            Column {
                Stack {
                    Column {
                        Text("Yfuse").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeDisplay).fontWeight(FontWeight.Bold)
                        Text("把影院带回家").fontColor(Color(DesignTokens.darkSecondary)).fontSize(DesignTokens.typeBody)
                        Blank().height(86)
                        Text("正在热映 · Living Poster").fontColor(Color(DesignTokens.darkAccent)).fontSize(11).fontWeight(FontWeight.Medium)
                        Text("连接服务器后呈现动态海报与真实取色").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeSection).fontWeight(FontWeight.Bold)
                        Row {
                            AccentAction("播放", onPlay)
                            GlassAction("详情", onOpenDetail)
                        }.height(48)
                    }.padding(20).width(100.percent).backgroundColor(Color(DesignTokens.glassPanel)).borderRadius(DesignTokens.radiusLarge)
                }.height(310).padding(left: 16, right: 16, top: 8)
                MediaRail("继续观看")
                MediaRail("最近添加")
                MediaRail("热门 TMDB")
                MediaRail("即将上映")
                Row {
                    GlassAction("影视资料", onOpenTmdb)
                    GlassAction("追剧日历", onOpenCalendar)
                }.padding(left: 18, right: 18).width(100.percent)
                Blank().height(122)
            }.width(100.percent)
        }.layoutWeight(1).width(100.percent)
    }

    @Builder
    func MediaRail(title: String) {
        Column {
            Row { Text(title).fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeSection).fontWeight(FontWeight.Bold); Blank(); Text("更多").fontColor(Color(DesignTokens.darkSecondary)).fontSize(DesignTokens.typeBody) }.width(100.percent)
            Row {
                PosterCard("媒体内容")
                PosterCard("媒体内容")
                PosterCard("媒体内容")
            }.width(100.percent)
        }.padding(18).width(100.percent)
    }
}

@Component
class LibraryScreen {
    @State var grid: Bool = true
    var onOpenGrid: () -> Unit = { => }
    var onOpenDetail: () -> Unit = { => }
    var onPlay: () -> Unit = { => }

    func build() {
        Scroll { Column {
            Row { Text("媒体库").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeDisplay).fontWeight(FontWeight.Bold); Blank(); GlassAction(if (grid) { "列表" } else { "海报" }, { => grid = !grid }) }
            Row {
                Button("全部").backgroundColor(Color(DesignTokens.darkAccent)).fontColor(Color(DesignTokens.darkOnAccent)).borderRadius(DesignTokens.radiusLarge)
                Button("电影").backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge)
                Button("剧集").backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge)
                Button("筛选").backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge)
                Button("排序").backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge)
            }.width(100.percent)
            MediaRail("继续观看")
            MediaRail("播放列表")
            MediaRail("全部媒体")
            Row {
                GlassAction("查看全部", onOpenGrid)
                GlassAction("打开详情", onOpenDetail)
                AccentAction("继续播放", onPlay)
            }.width(100.percent)
            Blank().height(122)
        }.padding(18).width(100.percent) }.layoutWeight(1)
    }
    @Builder func MediaRail(title: String) {
        Column { Text(title).fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeSection).fontWeight(FontWeight.Bold); Row { PosterCard("媒体"); PosterCard("媒体"); PosterCard("媒体") } }.width(100.percent)
    }
}

@Component
class ServersScreen {
    var onOpenEditor: () -> Unit = { => }

    func build() {
        Scroll { Column {
            Row {
                Text("服务器与来源").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeDisplay).fontWeight(FontWeight.Bold)
                Blank()
                AccentAction("添加", onOpenEditor)
            }
            EmptyState("连接一台媒体服务器", "支持 Emby、Jellyfin 与 Plex", "添加服务器", onOpenEditor)
            Blank().height(122)
        }.padding(18).width(100.percent) }.layoutWeight(1)
    }
}

@Component
class SearchScreen {
    @State var query: String = ""
    var onOpenDetail: () -> Unit = { => }

    func build() {
        Scroll { Column {
                Text("搜索").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeDisplay).fontWeight(FontWeight.Bold)
            TextInput(text: query, placeholder: "搜索全部服务器").backgroundColor(Color(DesignTokens.darkSurface)).fontColor(Color(DesignTokens.darkText)).placeholderColor(Color(DesignTokens.darkSecondary)).borderRadius(DesignTokens.radiusLarge).onChange({ value => query = value })
            if (query.isEmpty()) {
                Text("搜索历史").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeSection).fontWeight(FontWeight.Bold)
                Text("输入片名、剧集、演员或年份").fontColor(Color(DesignTokens.darkSecondary)).fontSize(DesignTokens.typeBody)
            } else {
                Text("全部服务器中的“${query}”").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeSection).fontWeight(FontWeight.Bold)
                Row { PosterCard(query); PosterCard(query); PosterCard(query) }
                AccentAction("打开详情", onOpenDetail)
            }
            Blank().height(122)
        }.padding(18).width(100.percent) }.layoutWeight(1)
    }
}

@Component
class ProfileScreen {
    var onOpenDownloads: () -> Unit = { => }
    var onOpenServers: () -> Unit = { => }
    var onOpenAccount: () -> Unit = { => }
    var onOpenSessions: () -> Unit = { => }

    func build() {
        Scroll { Column {
            Text("我的与设置").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeDisplay).fontWeight(FontWeight.Bold)
            Text("在服务器页管理媒体账号。播放进度保存在本机，并可上报媒体服务器。").fontColor(Color(DesignTokens.darkSecondary))
            Text("应用账户同步、设备会话和离线下载暂不可用。").fontColor(Color(DesignTokens.darkSecondary))
            Blank().height(DesignTokens.sectionGap)
            Text("快捷入口").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeSection).fontWeight(FontWeight.Bold)
            Blank().height(8)
            AccentAction("管理媒体服务器", onOpenServers)
            Blank().height(8)
            GlassAction("账号说明", onOpenAccount)
            Blank().height(8)
            GlassAction("会话说明", onOpenSessions)
            Blank().height(8)
            GlassAction("下载说明", onOpenDownloads)
            Blank().height(122)
        }.padding(18).width(100.percent) }.layoutWeight(1)
    }
}

@Builder
func PosterCard(title: String) {
    Column {
        Blank().height(132)
        Text(title).fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeBody).fontWeight(FontWeight.Medium).maxLines(1)
    }.width(92).height(176).margin(4).padding(8).backgroundColor(Color(DesignTokens.darkSurface)).borderRadius(DesignTokens.radiusMedium)
}

@Builder
func EmptyState(title: String, message: String, action: String, onAction!: () -> Unit = { => }) {
    Column {
        Text(title).fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeSection).fontWeight(FontWeight.Bold)
        Text(message).fontColor(Color(DesignTokens.darkSecondary)).fontSize(DesignTokens.typeBody)
        AccentAction(action, onAction)
    }.padding(24).margin(top: 32).width(100.percent).backgroundColor(Color(DesignTokens.glassPanel)).borderRadius(DesignTokens.radiusLarge)
}

@Builder
func AccentAction(label: String, onAction: () -> Unit) {
    Button(label).height(48).backgroundColor(Color(DesignTokens.darkAccent)).fontColor(Color(DesignTokens.darkOnAccent)).borderRadius(DesignTokens.radiusLarge).onClick(() => { onAction() })
}

@Builder
func GlassAction(label: String, onAction: () -> Unit) {
    Button(label).height(48).backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge).onClick(() => { onAction() })
}

@Builder
func SettingsEntry(label: String) {
    Text(label).fontColor(Color(DesignTokens.darkSecondary)).fontSize(DesignTokens.typeBody).padding(6).width(100.percent)
}

@Builder
func SettingsGroup(title: String, first: String, second: String, third: String, fourth!: String = "") {
    Column {
        Text(title).fontColor(Color(DesignTokens.darkText)).fontSize(14).fontWeight(FontWeight.Bold)
        SettingsEntry(first)
        SettingsEntry(second)
        SettingsEntry(third)
        if (!fourth.isEmpty()) { SettingsEntry(fourth) }
    }.padding(12).width(100.percent).backgroundColor(Color(DesignTokens.glassPanel)).borderRadius(DesignTokens.radiusMedium)
}
