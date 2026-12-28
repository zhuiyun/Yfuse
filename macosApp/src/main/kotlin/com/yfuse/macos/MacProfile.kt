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
import com.yfuse.feature.profile.SettingSegmentRow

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
                            Text(page.label, style = AppTypography.section.strong, modifier = Modifier.weight(1f).semantics { heading() })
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
            MacAccountState.SignedOut -> "未登录"
        }
    val groups = listOf(
        "服务器与账号" to listOf(
            Destination("账号与同步", accountSummary, Tab.Account, AppIcons.SettingsAccount, SettingTint.account),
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
            Destination("同步设置", "Yfuse 云同步 · 媒体服务器 · Ducklog", Tab.Sync, AppIcons.Cloud, SettingTint.sync),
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
                    .filter {
                        "${it.name} ${it.summary}".contains(filter, ignoreCase = true) ||
                            (it.page == Tab.Account && "Yfuse 账号".contains(filter, ignoreCase = true))
                    }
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
    val modes = listOf(ThemeMode.Light, ThemeMode.System, ThemeMode.Dark)
    val tint = SettingTint.appearance
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 10.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsCard {
                SettingSegmentRow("主题", modes.map { it.label }, modes.indexOf(app.themeMode),
                    { app.themeMode = modes[it] }, AppIcons.Cloud, tint)
            }
            SettingsGroup("背景与动效") {
                val wallpaper = app.data.appearance.wallpaper
                SettingRow("背景图", if (wallpaper == null) "未设置" else "已设置", true,
                    { app.chooseWallpaper() }, AppIcons.AspectFit, tint)
                if (wallpaper != null) {
                    SettingsDivider()
                    SettingRow("移除背景图", embedded = true, onClick = {
                        app.change { it.copy(appearance = it.appearance.copy(wallpaper = null)) }
                    }, icon = AppIcons.Close, iconTint = tint)
                }
                SettingsDivider()
                val themes = MotionTheme.entries
                SettingSegmentRow("动效主题", themes.map { it.label },
                    themes.indexOfFirst { it.name == app.data.appearance.motionTheme }.coerceAtLeast(0),
                    { index -> app.change { it.copy(appearance = it.appearance.copy(motionTheme = themes[index].name)) } },
                    AppIcons.StarFilled, tint)
            }
            SettingsGroup("布局与交互") {
                SwitchRow("海报下显示片名", app.posterNames, true, AppIcons.Subtitle, tint,
                    "显示各页面海报下方的片名和附属文字") { app.posterNames = it }
                SettingsDivider()
                SwitchRow("显示评分角标", app.posterRatingBadge, true, AppIcons.StarFilled, tint,
                    "在海报左上角显示社区评分") { app.posterRatingBadge = it }
                SettingsDivider()
                SwitchRow("显示已看/未看角标", app.posterWatchedBadge, true, AppIcons.Check, tint,
                    "在海报右上角显示已看标记或未看集数") { app.posterWatchedBadge = it }
                SettingsDivider()
                SettingSegmentRow("海报大小", listOf("紧凑", "标准", "宽松"), posterSizes.indexOf(app.posterWidth),
                    { app.posterWidth = posterSizes[it] }, AppIcons.TabLibrary, tint)
                SettingsDivider()
                SwitchRow("显示焦点图", app.showFeature, true, AppIcons.TabHome, tint) { app.showFeature = it }
            }
            SettingsGroup("材质与辅助功能") {
                SettingSegmentRow("玻璃材质", GlassStyle.entries.map { it.label }, app.glassStyle.ordinal,
                    { app.glassStyle = GlassStyle.entries[it] }, AppIcons.SettingsAppearance, tint)
                SettingsDivider()
                SwitchRow("降低透明度", options.reduceTransparency, true, AppIcons.Eye, tint) {
                    app.accessibility = options.copy(reduceTransparency = it)
                }
                SettingsDivider()
                SwitchRow("减弱动态效果", options.reduceMotion, true, AppIcons.SettingsPlayback, tint) {
                    app.accessibility = options.copy(reduceMotion = it, reduceMotionByUser = it)
                }
                SettingsDivider()
                SwitchRow("大号文字", options.largeText, true, AppIcons.Subtitle, tint) {
                    app.accessibility = options.copy(largeText = it)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

private fun MacController.chooseWallpaper() {
    val picker = java.awt.FileDialog(java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? java.awt.Frame,
        "选择背景图", java.awt.FileDialog.LOAD)
    val selected = try {
        picker.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp") }
        picker.isVisible = true
        picker.files.firstOrNull()
    } finally {
        picker.dispose()
    } ?: return
    task {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(selected.isFile && selected.length() in 1..16_777_216) { "请选择不超过 16 MB 的图片" }
            val readable = runCatching {
                org.jetbrains.skia.Image.makeFromEncoded(selected.readBytes()).use { image ->
                    image.width.toLong() * image.height in 1..32_000_000
                }
            }.getOrDefault(false)
            require(readable) { "图片无法读取或分辨率过高" }
        }
        change { it.copy(appearance = it.appearance.copy(wallpaper = selected.absolutePath)) }
    }
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = AppTypography.body.medium, color = muted, modifier = Modifier.semantics { heading() })
        SettingsCard(content)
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
                SwitchRow("启动时检查 macOS 更新", data.autoUpdate, true, AppIcons.Refresh, SettingTint.general) { enabled ->
                    app.change { it.copy(autoUpdate = enabled) }
                }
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
