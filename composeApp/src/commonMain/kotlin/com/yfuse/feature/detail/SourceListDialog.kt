package com.yfuse.feature.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.CinemaSelectionCheck
import com.yfuse.core.designsystem.CinemaSelectionGroup
import com.yfuse.core.designsystem.DolbyChip
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MediaSpecBadgeRow
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.RecommendBadge
import com.yfuse.core.designsystem.cinemaMotion
import com.yfuse.core.designsystem.cinemaSelectionTarget
import com.yfuse.core.designsystem.flatGlass
import com.yfuse.core.designsystem.overlayActionBeforeExit
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.model.ServerSource
import com.yfuse.core.model.toSpecBadges
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * 资源 in full — every server that holds this title, one row each.
 *
 * The rail on the page answers "who has it" in a glance and stops at two cards; this
 * answers "which copy do I want", which needs the numbers side by side and vertically
 * aligned. Same facts, laid out to be compared rather than skimmed: a rail makes you hold
 * the previous card's bitrate in your head while you scroll to the next one.
 *
 * Centred, because that is where overlays live outside the player. It is a long list, so
 * it scrolls inside a bounded panel rather than growing past the screen.
 *
 * Hold it in a [com.yfuse.core.designsystem.DialogPresence]: picking the selected copy again
 * starts playback and closes the list from its owner while the exit is still to play.
 */
@Composable
internal fun SourceListDialog(
    sources: List<ServerSource>,
    selectedServerId: String?,
    selectedItemId: String?,
    accent: Color,
    onSelect: (serverId: String, itemId: String) -> Unit,
    onDismiss: () -> Unit,
    presentation: SourceSelectionPresentation? = null,
) {
    // Order is the caller's, which ranks on what each server holds before the selected entry
    // is restated in terms of the chosen version. Filtering preserves it.
    val available =
        remember(sources) {
            sources.filter { it.reachable && it.source != null && it.itemId != null }
        }
    // The best copy, called out once. It is the first row by construction, but saying so
    // beats making the reader infer it from the ordering.
    val bestServerId =
        presentation?.recommendedServerId
            ?: remember(available) {
                available
                    .firstOrNull()
                    ?.takeIf { available.size > 1 && it.source?.hasQualityEvidence() == true }
                    ?.serverId
            }

    val unavailable = remember(sources, available) { sources.filter { it !in available } }
    val selectedEntry =
        remember(available, selectedServerId, selectedItemId) {
            available.firstOrNull { it.serverId == selectedServerId && it.itemId == selectedItemId }
        }

    GlassDialog(scrollable = false, liquidButtons = false, onDismiss = onDismiss) {
        val palette = LocalPalette.current
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val density = LocalDensity.current
            // In a very short window let the action scroll with the choices. Otherwise measure
            // it before the lazy viewport so it keeps its full text height at any font scale.
            val pinAction =
                maxHeight >= 96.dp + with(density) {
                    AppTypography.body.strong.fontSize
                        .toDp()
                } * 3
            val playButton: @Composable () -> Unit = {
                selectedEntry?.itemId?.let { itemId ->
                    val playSelected = overlayActionBeforeExit { onSelect(selectedEntry.serverId, itemId) }
                    OverlayButton(
                        label = "播放此版本",
                        tone = OverlayButtonTone.Primary,
                        onClick = playSelected,
                    )
                }
            }
            Column {
                CinemaSelectionGroup(accent, modifier = Modifier.weight(1f, fill = false)) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "sources-header") {
                            OverlayHeader(
                                title = "资源比较",
                                subtitle = "${available.size} 个媒体库有这个片子 · 选择版本后即可播放",
                                onClose = onDismiss,
                            )
                        }
                        items(
                            count = available.size,
                            key = { index -> "${available[index].serverId}:${available[index].itemId}" },
                        ) { index ->
                            val entry = available[index]
                            val selected = entry.serverId == selectedServerId && entry.itemId == selectedItemId
                            val select = {
                                entry.itemId?.let { onSelect(entry.serverId, it) }
                                Unit
                            }
                            val animatedSelect = overlayActionBeforeExit(select)
                            SourceRow(
                                entry = entry,
                                selected = selected,
                                accent = accent,
                                best =
                                    if (presentation != null) {
                                        entry.serverId == presentation.recommendedServerId &&
                                            entry.itemId == presentation.recommendedItemId
                                    } else {
                                        entry.serverId == bestServerId
                                    },
                                onSelect = if (selected) animatedSelect else select,
                            )
                        }
                        if (available.isEmpty()) {
                            item(key = "source-empty") {
                                Text(
                                    "暂未找到可比较的版本，请返回后重试。",
                                    style = AppTypography.caption.regular,
                                    color = palette.sub2,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            }
                        }
                        items(
                            count = unavailable.size,
                            key = { index -> "unavailable:${unavailable[index].serverId}" },
                        ) { index ->
                            val entry = unavailable[index]
                            Text(
                                entry.serverName + " · " +
                                    when {
                                        !entry.reachable -> "暂时无法连接"
                                        entry.itemId == null -> "未找到对应作品或集数"
                                        else -> "服务器未提供版本信息"
                                    },
                                style = AppTypography.caption.regular,
                                color = palette.sub2,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                        if (!pinAction && selectedEntry != null) {
                            item(key = "source-play") { playButton() }
                        }
                    }
                }
                if (pinAction) playButton()
            }
        }
    }
}

@Composable
private fun SourceRow(
    entry: ServerSource,
    selected: Boolean,
    accent: Color,
    best: Boolean,
    onSelect: () -> Unit,
) {
    val palette = LocalPalette.current
    val source = entry.source
    val specBadges = remember(source) { source?.toSpecBadges().orEmpty() }
    Column(
        Modifier
            .fillMaxWidth()
            .cinemaSelectionTarget(entry.serverId to entry.itemId, selected)
            .pressable(role = Role.RadioButton, onClick = onSelect)
            .semantics { this.selected = selected }
            .flatGlass(
                shape = AppShapes.card,
                fill =
                    if (palette.isDark) {
                        Color.White.copy(alpha = 0.06f)
                    } else {
                        Color.White.copy(alpha = 0.82f)
                    },
                border = null,
            ).then(
                if (selected) {
                    Modifier.detailSelectionOutline(true, accent)
                } else {
                    Modifier
                },
            ).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).background(serverTint(entry.serverId), CircleShape))
            Text(
                entry.serverName,
                style = AppTypography.body.strong,
                color = palette.text,
                modifier = Modifier.weight(1f),
            )
            if (best) {
                RecommendBadge()
            }
            if (cinemaMotion()) {
                CinemaSelectionCheck(selected, accent)
            } else if (selected) {
                Icon(AppIcons.Check, "已选择", tint = accent, modifier = Modifier.size(16.dp))
            }
        }
        if (specBadges.isNotEmpty()) {
            MediaSpecBadgeRow(
                badges = specBadges,
                tint = if (selected) accent else palette.sub,
                modifier = Modifier.fillMaxWidth().focusProperties { canFocus = false },
            )
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (!source?.size.isNullOrBlank()) {
                Text(
                    source.size.orEmpty(),
                    style = AppTypography.caption.strong,
                    color = if (selected) accent else palette.body,
                    maxLines = 1,
                )
            }
            if (specBadges.isEmpty()) {
                if (source?.dolbyVision == true) {
                    DolbyChip("VISION", if (selected) accent else palette.sub)
                } else if (!source?.rangeLabel.isNullOrBlank()) {
                    FactChip(source.rangeLabel.orEmpty())
                }
            }
            source?.bitrate?.let { FactChip(it) }
            if (specBadges.isEmpty()) {
                source?.frameRate?.let { FactChip(it) }
            }
            CountFact(AppIcons.Volume, source?.audioTrackCount ?: 0)
            CountFact(AppIcons.Subtitle, source?.subtitleTrackCount ?: 0)
        }
    }
}

@Composable
private fun FactChip(label: String) {
    val palette = LocalPalette.current
    Text(
        label,
        style = AppTypography.caption.strong,
        color = palette.sub,
        maxLines = 1,
        modifier =
            Modifier
                .clip(AppShapes.chip)
                .background(
                    if (palette.isDark) {
                        Color.White.copy(alpha = 0.08f)
                    } else {
                        com.yfuse.core.designsystem.PlayerSurfaceColors.DarkElevated
                            .copy(alpha = 0.05f)
                    },
                ).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun CountFact(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    count: Int,
) {
    val palette = LocalPalette.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = palette.sub2, modifier = Modifier.size(11.dp))
        Text(count.toString(), style = AppTypography.caption.strong, color = palette.sub2)
    }
}
