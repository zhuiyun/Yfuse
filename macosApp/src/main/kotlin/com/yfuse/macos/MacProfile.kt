package com.yfuse.macos

import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yfuse.app.LocalWideWindow
import com.yfuse.core.designsystem.*
import com.yfuse.core.personal.PersonalLibraryState
import com.yfuse.feature.profile.PersonalSettingsSection
import com.yfuse.feature.profile.SettingsMaterialEntry
import com.yfuse.feature.profile.SettingsPanes

@Composable
internal fun EntryRow(title: String, subtitle: String, icon: ImageVector, tint: Color, action: () -> Unit) {
    SettingRow(title, subtitle, onClick = action, icon = icon, iconTint = tint)
}

private data class Destination(
    val name: String, val summary: String, val page: Tab, val icon: ImageVector, val tint: Color,
)

@Composable
internal fun PersonalCenter(app: MacController) {
    val wide = LocalWideWindow.current
    val data = app.data
    val library = remember(data.history, data.watchlist, data.favorites) { data.personalLibrary() }
    val index: @Composable () -> Unit = { SettingsIndex(app, library) }
    if (!wide && app.tab == Tab.Profile) {
        index()
        return
    }
    SettingsPanes(wide, index) {
        val page = if (app.tab == Tab.Profile) Tab.Appearance else app.tab
        Box(Modifier.fillMaxSize().contentHandoff(page)) {
            key(page) {
                if (page == Tab.Lists || page == Tab.Stats) {
                    DesktopPersonalPage(app, library)
                } else {
                    Column(Modifier.fillMaxSize().padding(horizontal = Dimens.pageHorizontal),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (app.previous.isNotEmpty()) {
                                IconButton(onClick = app::back) { Icon(AppIcons.ChevronLeft, "返回") }
                            }
                            Text(page.label, style = AppTypography.hero.strong, modifier = Modifier.weight(1f).semantics { heading() })
                            if (app.syncing) Text("同步中…", color = muted)
                            app.update?.let { update ->
                                TextButton(onClick = { app.task { update.open() } }) { Text("下载新版 ${update.version}") }
                            }
                        }
                        if (app.status.isNotBlank()) Text(app.status, color = muted, style = AppTypography.caption.regular, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.liveStatus())
                        when (page) {
                            Tab.Account -> AccountPane(app)
                            Tab.Playback, Tab.Ducklog -> Servers(app)
                            Tab.Appearance -> AppearancePane(app)
                            else -> ProfileDetail(app, page)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsIndex(app: MacController, library: PersonalLibraryState) {
    val data = app.data
    val personal = remember(library) { DesktopPersonalLibrary(library) }
    val scroll = rememberScrollState()
    var query by remember { mutableStateOf("") }
    val filter = query.trim()
    LaunchedEffect(filter) { scroll.scrollTo(0) }
    val accountSummary =
        when (val acc = app.accountState) {
            is MacAccountState.SignedIn -> "${acc.session.user.nickname} · @${acc.session.user.username} · 版本 ${acc.syncVersion}"
            MacAccountState.Restoring -> "正在恢复账号…"
            is MacAccountState.RestoreFailed -> "恢复失败，点击重试"
            MacAccountState.SignedOut -> "登录同步手机端服务器、收藏与观影记录"
        }
    val groups = listOf(
        "服务器与账号" to listOf(
            Destination("Yfuse 账号", accountSummary, Tab.Account, AppIcons.User, SettingTint.account),
            Destination("账号与同步", data.ducklogUsername?.let { "Ducklog · $it" } ?: "Yfuse 云同步 · Ducklog",
                Tab.Sync, AppIcons.SettingsAccount, SettingTint.account),
            Destination("服务器", data.active?.let { "${data.servers.size} 台 · ${it.name}" } ?: "尚未连接",
                Tab.Servers, AppIcons.SettingsServer, SettingTint.servers),
        ),
        "播放" to listOf(
            Destination("播放设置", if (data.autoSkip) "YCore · 自动跳过片头片尾" else "YCore",
                Tab.Playback, AppIcons.SettingsPlayback, SettingTint.playback),
            Destination("观看记录", "", Tab.History, AppIcons.TabWatching, accent),
            Destination("追剧日历", "", Tab.Calendar, AppIcons.WatchCalendar, SettingTint.general),
        ),
        "同步与数据" to listOf(
            Destination("Ducklog", if (data.ducklogEnabled) "已启用同步" else "片单、历史与播放自动同步",
                Tab.Ducklog, AppIcons.SettingsSync, SettingTint.sync),
            Destination("数据与诊断", "本机保存状态与播放内核", Tab.Diagnostics, AppIcons.SettingsDiagnostics, SettingTint.advanced),
        ),
        "关于" to listOf(
            Destination("关于 Yfuse", "版本 ${MacBuildConfig.VERSION_NAME} · 检查更新", Tab.About, AppIcons.Info, accent),
        ),
    )
    fun open(page: Tab) = app.navigate(page)
    @Composable
    fun group(title: String, entries: List<Destination>) {
        Section(title) {
            SettingsCard {
                entries.forEachIndexed { index, row ->
                    if (index != 0) SettingsDivider()
                    SettingRow(row.name, row.summary, embedded = true, icon = row.icon, iconTint = row.tint,
                        onClick = { open(row.page) })
                }
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = Dimens.contentTop),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("我的与设置", style = AppTypography.display.medium, modifier = Modifier.semantics { heading() })
                GlassSearchField(query, { query = it.take(60) }, "搜索设置")
            }
            if (filter.isNotEmpty()) {
                val extra = listOf(
                    Destination("外观与交互", "主题 玻璃 海报 字号 透明度 动效", Tab.Appearance, AppIcons.SettingsAppearance, accent),
                    Destination("我的片单", "想看 收藏 历史", Tab.Lists, AppIcons.SettingsCollections, SettingTint.library),
                    Destination("观影统计", "", Tab.Stats, AppIcons.SettingsStats, SettingTint.general),
                    Destination("家庭资料", "个人", Tab.Family, AppIcons.SettingsFamily, SettingTint.account),
                )
                val matches = (extra + groups.flatMap { it.second })
                    .filter { "${it.name} ${it.summary}".contains(filter, ignoreCase = true) }
                if (matches.isEmpty()) Text("没有匹配的设置", Modifier.padding(horizontal = Dimens.pageHorizontal), color = muted)
                else group("搜索结果", matches)
            } else {
                val themeLabel = when (app.themeMode) {
                    ThemeMode.System -> "跟随系统"
                    ThemeMode.Dark -> "深色外观"
                    ThemeMode.Light -> "浅色外观"
                }
                SettingsMaterialEntry(themeLabel) { open(Tab.Appearance) }
                group(groups.first().first, groups.first().second)
                PersonalSettingsSection(
                    personal = personal,
                    onOpenContent = { open(Tab.Lists) },
                    onOpenStatistics = { open(Tab.Stats) },
                    onOpenFamily = { open(Tab.Family) },
                    onOpenHandoff = { app.status = "当前未接入设备接力" },
                    onOpenTrakt = { app.status = "当前未接入 Trakt" },
                    onOpenDucklog = { open(Tab.Ducklog) },
                )
                for ((name, entries) in groups.drop(1)) group(name, entries)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

internal val posterSizes = listOf(125, 151, 188)

@Composable
private fun AppearancePane(app: MacController) {
    val scroll = rememberScrollState()
    val options = app.accessibility
    val spacing = Arrangement.spacedBy(10.dp)
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.verticalScroll(scroll).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = spacing) {
                    Text("外观", style = AppTypography.section.strong)
                    SettingSegmentControl(ThemeMode.entries.map { it.label }, app.themeMode.ordinal, false) {
                        app.themeMode = ThemeMode.entries[it]
                    }
                    Text("玻璃材质", style = AppTypography.body.medium)
                    SettingSegmentControl(GlassStyle.entries.map { it.label }, app.glassStyle.ordinal, false) {
                        app.glassStyle = GlassStyle.entries[it]
                    }
                }
                SettingsDivider()
                SwitchRow("降低透明度", options.reduceTransparency, embedded = true) {
                    app.accessibility = options.copy(reduceTransparency = it)
                }
                SettingsDivider()
                SwitchRow("减弱动态效果", options.reduceMotion, embedded = true) {
                    app.accessibility = options.copy(reduceMotion = it, reduceMotionByUser = it)
                }
                SettingsDivider()
                SwitchRow("大号文字", options.largeText, embedded = true) {
                    app.accessibility = options.copy(largeText = it)
                }
            }
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = spacing) {
                    Text("海报大小", style = AppTypography.section.strong)
                    SettingSegmentControl(listOf("紧凑", "标准", "宽松"), posterSizes.indexOf(app.posterWidth), false) {
                        app.posterWidth = posterSizes[it]
                    }
                }
                SettingsDivider()
                SwitchRow("显示焦点图", app.showFeature, embedded = true) { app.showFeature = it }
            }
            Text("外观偏好保存在这台 Mac 上。", color = muted, style = AppTypography.caption.regular)
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
internal fun ProfileDetail(app: MacController, page: Tab) {
    val data = app.data
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).glass().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (page) {
            Tab.Family -> {
                Text("个人", style = AppTypography.section.strong)
                Text("当前桌面资料共用这台 Mac 的媒体库、片单和历史。", color = muted)
                Text("尚不支持切换家庭成员和儿童 PIN。", color = muted)
                EntryRow("我的片单", "想看 ${data.watchlist.size} · 收藏 ${data.favorites.size} · 历史 ${data.history.size}",
                    AppIcons.SettingsCollections, SettingTint.library) { app.navigate(Tab.Lists) }
            }
            Tab.Sync -> {
                Text("Yfuse 账号", fontWeight = FontWeight.Bold)
                val accSub =
                    when (val acc = app.accountState) {
                        is MacAccountState.SignedIn -> "${acc.session.user.nickname} (@${acc.session.user.username}) · 云端版本 ${acc.syncVersion}"
                        MacAccountState.Restoring -> "正在恢复登录状态…"
                        is MacAccountState.RestoreFailed -> acc.message
                        MacAccountState.SignedOut -> "未登录 · 点击登录并恢复手机端服务器与片单"
                    }
                EntryRow("Yfuse 云账号", accSub, AppIcons.User, SettingTint.account) { app.navigate(Tab.Account) }
                Text("媒体服务器", fontWeight = FontWeight.Bold)
                EntryRow(data.active?.name ?: "尚未连接", data.active?.counts() ?: "连接 Emby 或 Jellyfin",
                    AppIcons.SettingsServer, accent) { app.navigate(Tab.Servers) }
                Text("个人内容", fontWeight = FontWeight.Bold)
                EntryRow("Ducklog", data.ducklogUsername ?: "未登录", AppIcons.SettingsSync, accent) {
                    app.navigate(Tab.Ducklog)
                }
                if (data.ducklogEnabled) {
                    Button(onClick = app::sync, enabled = !app.syncing) {
                        Text(if (app.syncing) "正在同步…" else "立即同步")
                    }
                }
                Text("Yfuse 云账号同步服务器、外观与片单；Ducklog 同步观看历史与续播点。", color = muted)
            }
            Tab.Diagnostics -> {
                val caps = app.ycore.displayCaps
                Text("YCore · ${app.ycore.architecture}", style = AppTypography.section.strong)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CapabilityChip(
                        label = if (caps.eligibleForHdr) "EDR %.2f× / %.2f×".format(caps.currentEdrHeadroom, caps.potentialEdrHeadroom) else "SDR",
                        active = caps.eligibleForHdr,
                    )
                    CapabilityChip(label = "杜比视界", active = caps.supportsDolbyVision)
                    CapabilityChip(label = "杜比全景声", active = caps.supportsDolbyAtmos)
                }
                Text(app.ycore.detail, color = muted, style = AppTypography.caption.regular)
                app.ycore.sha256?.let {
                    Text("SHA-256: $it", color = muted, style = AppTypography.caption.regular.copy(fontFeatureSettings = "tnum"))
                }
                SettingsDivider()
                val numStyle = AppTypography.body.regular.copy(fontFeatureSettings = "tnum")
                Text("动效采样：${DesktopMotion.samples.get()} 次  ·  存储状态：${if (app.savingError) "最近保存失败" else "正常"}", style = numStyle)
                Text("服务器：${data.servers.size} 台  ·  观看记录：${data.history.size} 条  ·  Ducklog：${if (data.ducklogEnabled) "已启用" else "未启用"}", style = numStyle, color = muted)
                if (app.savingError) Button(onClick = app::retrySave) { Text("重新保存") }
            }
            Tab.About -> {
                Text("Yfuse for macOS  ${MacBuildConfig.VERSION_NAME} (${MacBuildConfig.VERSION_CODE})")
                Text("YCore · ${app.ycore.architecture}", color = muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { app.checkUpdate(true) }) { Text("检查更新") }
                    app.update?.let { u ->
                        Button(onClick = { app.task { u.open() } }) { Text("下载新版 ${u.version}") }
                    }
                }
            }
            else -> Unit
        }
    }
}
