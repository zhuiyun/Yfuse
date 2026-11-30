package com.yfuse.performance

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.R
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.DialogPresence
import com.yfuse.core.designsystem.GlassToolbarCluster
import com.yfuse.core.designsystem.GlassToolbarIconButton
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.ThemeText
import com.yfuse.core.model.ServerSource
import com.yfuse.core.model.SourceInfo
import com.yfuse.feature.detail.SourceListDialog

internal enum class GlassFixtureSample(
    val id: String,
    val label: String,
    val artwork: Int?,
) {
    Bright("bright", "亮海报", R.drawable.perf_glass_bright),
    Dark("dark", "暗海报", R.drawable.perf_glass_dark),
    HighDetail("high-detail", "高细节", R.drawable.perf_glass_detail),
    NoImage("no-image", "无图", null),
    LongTitle("long-title", "长标题", R.drawable.perf_poster_4),
    ;

    // Distinct Coil keys even when each scenario starts at item zero.
    val offset: Int get() = (ordinal + 1) * 1000
}

private val fixtureSources =
    listOf(
        ServerSource(
            "archive",
            "典藏库",
            true,
            SourceInfo("4K", "24 GB", "32 Mbps", 2, 3, videoWidth = 3840),
            true,
            "4k-film",
        ),
        ServerSource(
            "travel",
            "随行库",
            false,
            SourceInfo("1080p", "4 GB", "6 Mbps", 1, 1, videoWidth = 1920),
            true,
            "hd-film",
        ),
        ServerSource("offline", "离线库", false, null, false),
    )

@Composable
internal fun GlassFixtureControls(
    sample: GlassFixtureSample,
    backdrop: BackdropState,
    modifier: Modifier,
    onSample: (GlassFixtureSample) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf(fixtureSources.first().serverId) }
    var confirmed by rememberSaveable { mutableStateOf(false) }
    val selected = fixtureSources.first { it.serverId == selectedId }
    val cases = GlassFixtureSample.entries
    GlassToolbarCluster(
        modifier = modifier.widthIn(max = 440.dp).fillMaxWidth(),
        backdrop = backdrop,
        clear = sample != GlassFixtureSample.NoImage,
    ) {
        GlassToolbarIconButton(
            icon = AppIcons.ChevronLeft,
            contentDescription = "上一个样本",
            onClick = { onSample(cases[(sample.ordinal + cases.size - 1) % cases.size]) },
        )
        ThemeText(
            "${sample.label} · ${if (confirmed) "已确认" else "已选"}${selected.serverName}",
            modifier = Modifier.weight(1f),
            color = LocalPalette.current.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        GlassToolbarIconButton(AppIcons.Server, "资源比较", { open = true })
        GlassToolbarIconButton(
            icon = AppIcons.ChevronRight,
            contentDescription = "下一个样本",
            onClick = { onSample(cases[(sample.ordinal + 1) % cases.size]) },
        )
    }
    DialogPresence(sample.takeIf { open }) {
        SourceListDialog(
            sources = fixtureSources,
            selectedServerId = selectedId,
            selectedItemId = selected.itemId,
            accent = LocalAccentColors.current.accent,
            onSelect = { serverId, itemId ->
                confirmed = serverId == selectedId && itemId == selected.itemId
                selectedId = serverId
                if (confirmed) open = false
            },
            onDismiss = { open = false },
        )
    }
}
