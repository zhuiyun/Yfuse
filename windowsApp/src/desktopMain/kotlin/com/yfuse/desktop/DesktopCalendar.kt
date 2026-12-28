package com.yfuse.desktop

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import java.time.LocalDate

@Composable
internal fun DesktopCalendarPane(app: DesktopController) {
    val rows = (app.calendar + app.data.calendar).distinctBy { it.id }.sortedBy { it.airDate }
    var source by remember { mutableIntStateOf(0) }
    val filtered = when (source) {
        1 -> rows.filter { it.inLibrary }
        2 -> rows.filterNot { it.inLibrary }
        else -> rows
    }
    val days = filtered.map { it.airDate }.distinct()
    var selected by remember(source) { mutableStateOf<String?>(null) }
    val day = selected?.takeIf { it in days }
    var manage by remember { mutableStateOf(false) }
    val rail = rememberLazyListState()
    val scroll = rememberLazyListState()
    LaunchedEffect(day, source) { scroll.scrollToItem(0) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (app.previous.isNotEmpty()) IconButton(onClick = app::back) {
                Icon(AppIcons.ChevronLeft, "返回")
            }
            Column(Modifier.weight(1f)) {
                Text("追剧日历", style = AppTypography.section.strong, modifier = Modifier.semantics { heading() })
                Text("按本机时间显示", style = AppTypography.caption.regular, color = LocalPalette.current.sub)
            }
            GlassActionPill("追剧管理", { manage = true }, compact = true)
            if (app.data.active != null) {
                GlassToolbarCluster { GlassToolbarIconButton(AppIcons.Refresh, "刷新日历", app::loadCalendar) }
            }
        }
        SettingSegmentControl(listOf("全部", "媒体库", "手动添加"), source, true) { source = it }
        if (days.isNotEmpty()) {
            LazyRow(state = rail, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { GlassActionPill("所有日期", { selected = null }, compact = true, prominent = day == null) }
                items(days) { date ->
                    GlassActionPill(if (date == LocalDate.now().toString()) "今天" else date,
                        { selected = date }, compact = true, prominent = day == date)
                }
            }
            HorizontalScrollbar(rememberScrollbarAdapter(rail), Modifier.fillMaxWidth().height(8.dp))
        }
        if (filtered.isEmpty()) {
            PageHint(
                title = "暂无播出安排", text = "可在追剧管理中添加剧集和播出日期。", icon = AppIcons.WatchCalendar,
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                actionLabel = "添加追剧", onAction = { manage = true },
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), state = scroll,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filtered.filter { day == null || it.airDate == day }, key = { it.id }) { entry ->
                    SettingsCard {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SettingIconTile(AppIcons.WatchCalendar, SettingTint.general)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${entry.title} · ${entry.episodeLabel}", style = AppTypography.body.strong)
                                Text(listOf(entry.airDate, entry.platform).filter(String::isNotBlank).joinToString(" · "),
                                    style = AppTypography.caption.medium.copy(fontFeatureSettings = "tnum"), color = LocalPalette.current.sub)
                            }
                            if (entry.serverId == null) {
                                TextButton(onClick = {
                                    app.change { data -> data.copy(calendar = data.calendar.filterNot { it.id == entry.id }) }
                                }) { Text("移除") }
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
    if (manage) {
        GlassDialog(onDismiss = { manage = false }, maxWidth = 550.dp, dimBackground = true) {
            OverlayHeader("追剧管理", onClose = { manage = false })
            DesktopCalendarForm(
                onAdd = { title, episode, date ->
                    val entry = newCalendarEntry(title, episode, date)
                    app.change { it.copy(calendar = it.calendar + entry) }
                    source = 0
                    selected = null
                    manage = false
                },
                onRefresh = app::loadCalendar,
            )
        }
    }
}
