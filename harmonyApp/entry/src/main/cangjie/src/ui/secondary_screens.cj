package com.yfuse.harmony.entry

import com.yfuse.harmony.entry.design.DesignTokens
import com.yfuse.harmony.entry.data.*
import std.collection.*
import ohos.base.*
import ohos.arkui.component.*
import ohos.arkui.state_management.*
import ohos.arkui.state_macro_manage.*

/** Every displayed title, duration and source comes from the selected provider result. */
@Component
class DetailScreen {
    var detail: Option<MediaDetailModel> = None
    var sources: ArrayList<MediaSourceModel> = ArrayList<MediaSourceModel>()
    var loading: Bool = false
    var resumeMs: Int64 = 0
    var onPlay: () -> Unit = { => }
    var onPlaySource: (String) -> Unit = { _ => }
    var onOpenEpisodes: () -> Unit = { => }
    @State var sourceOpen: Bool = false

    func build() {
        Column {
            if (let Some(value) <- detail) {
                Text(value.item.title).fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeDisplay).fontWeight(FontWeight.Bold)
                Text(value.item.subtitle).fontColor(Color(DesignTokens.darkSecondary))
                if (resumeMs > 0) {
                    Text("续播位置约 ${resumeMs / 60000} 分钟").fontColor(Color(DesignTokens.darkSecondary))
                }
                Blank().height(DesignTokens.cardGap)
                Row {
                    Button(if (resumeMs > 0) { "继续观看" } else { "播放" }).height(48).layoutWeight(1).backgroundColor(Color(DesignTokens.darkAccent)).fontColor(Color(DesignTokens.darkOnAccent)).borderRadius(DesignTokens.radiusLarge).enabled(!loading).onClick({ => onPlay() })
                    Button("片源 (${sources.size})").height(48).layoutWeight(1).backgroundColor(Color(DesignTokens.glassControl)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusLarge).enabled(!loading).onClick({ => sourceOpen = !sourceOpen })
                }
                if (sourceOpen) {
                    if (sources.isEmpty()) { Text("服务器未返回可播放片源").fontColor(Color(DesignTokens.darkSecondary)) }
                    ForEach(sources.toArray(), { source: MediaSourceModel =>
                        Button(source.name + " · " + source.container + " · ${source.width}×${source.height}")
                            .backgroundColor(Color(DesignTokens.glassPanel)).fontColor(Color(DesignTokens.darkText)).borderRadius(DesignTokens.radiusMedium)
                            .enabled(!loading).onClick({ => onPlaySource(source.id) }).width(100.percent)
                    })
                    Text("重新请求所选片源后播放；需要额外请求头或跨域认证的片源将显示错误。").fontColor(Color(DesignTokens.darkSecondary))
                }
                Blank().height(DesignTokens.cardGap)
                Text(if (value.item.overview.isEmpty()) { "服务器未提供简介" } else { value.item.overview }).fontColor(Color(DesignTokens.darkText))
                Text("暂不支持收藏和分季浏览，请在媒体库选择单集。").fontColor(Color(DesignTokens.darkSecondary))
            } else {
                Text(if (loading) { "正在加载媒体详情…" } else { "尚未选择媒体" }).fontColor(Color(DesignTokens.darkText))
                Text("从已连接服务器的媒体库或搜索结果打开真实条目。").fontColor(Color(DesignTokens.darkSecondary))
            }
        }.padding(18).width(100.percent)
    }
}

@Component
class SeasonEpisodesScreen {
    var onPlay: () -> Unit = { => }
    func build() {
        FeatureUnavailable("剧集", "尚未连接按季剧集列表。请返回媒体库或搜索选择具体单集。")
    }
}

@Component
class CalendarScreen {
    var onOpenDetail: () -> Unit = { => }
    func build() {
        FeatureUnavailable("追剧日历", "尚未配置日历数据源与 TMDB 授权，没有已验证的播出日期可显示。")
    }
}

@Component
class DownloadsScreen {
    var onBrowseLibrary: () -> Unit = { => }
    func build() {
        Column {
            FeatureUnavailable("下载管理", "当前 Harmony 版本尚未连接下载传输和文件存储，不能创建离线任务。")
            GlassAction("浏览媒体库", onBrowseLibrary)
        }.padding(18).width(100.percent)
    }
}

@Component
class AccountSettingsScreen {
    var onOpenSessions: () -> Unit = { => }
    var onOpenServers: () -> Unit = { => }
    func build() {
        Column {
            Text("账户与同步").fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeDisplay).fontWeight(FontWeight.Bold)
            Text("播放进度可保存到本机并上报当前媒体服务器；跨设备加密账户同步尚未接入。").fontColor(Color(DesignTokens.darkSecondary))
            Blank().height(DesignTokens.cardGap)
            AccentAction("管理已连接的服务器账户", onOpenServers)
            Text("云端登录、导出与删除账号暂不可用。").fontColor(Color(DesignTokens.darkSecondary))
            GlassAction("设备会话说明", onOpenSessions)
        }.padding(18).width(100.percent)
    }
}

@Component
class AccountSessionsScreen {
    func build() {
        FeatureUnavailable("设备会话", "尚未接入云端会话查询和撤销，无法确认当前设备或其他设备的登录状态。")
    }
}

@Builder
func FeatureUnavailable(title: String, reason: String) {
    Column {
        Text(title).fontColor(Color(DesignTokens.darkText)).fontSize(DesignTokens.typeDisplay).fontWeight(FontWeight.Bold)
        Blank().height(DesignTokens.cardGap)
        Text(reason).fontColor(Color(DesignTokens.darkSecondary))
    }.padding(18).width(100.percent).backgroundColor(Color(DesignTokens.glassPanel)).borderRadius(DesignTokens.radiusMedium)
}
