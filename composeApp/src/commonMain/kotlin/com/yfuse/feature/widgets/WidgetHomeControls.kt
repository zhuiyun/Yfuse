package com.yfuse.feature.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.controlSurface
import com.yfuse.core.widget.WidgetStyle

/** Inline recovery uses the same 48 dp touch target and light styling as the section arrow. */
@Composable
internal fun WidgetRetryButton(
    onRetry: () -> Unit,
    busy: Boolean = false,
) {
    WidgetHomeAction(
        AppIcons.Refresh,
        if (busy) "正在重试" else "重试加载",
        onRetry,
        label = if (busy) "重试中" else "重试",
        busy = busy,
    )
}

@Composable
internal fun WidgetSectionLoading(
    style: WidgetStyle,
    compact: Boolean,
    metadata: Boolean,
) {
    val palette = LocalPalette.current
    // Use the same rail geometry as the loaded cards. A visible loading label shifts every row below it.
    BoxWithConstraints(Modifier.fillMaxWidth().semantics { contentDescription = "正在加载内容" }) {
        val metrics = widgetRailMetrics(style, compact, metadata, maxWidth)
        val pager = style == WidgetStyle.CenterPoster || style == WidgetStyle.PeekCarousel
        val footer =
            if (pager) {
                with(LocalDensity.current) {
                    AppTypography.caption.regular.lineHeight
                        .toDp() + 6.dp
                }
            } else {
                0.dp
            }
        LazyRow(
            Modifier.fillMaxWidth().padding(bottom = footer).height(metrics.height),
            contentPadding = PaddingValues(horizontal = if (pager) metrics.pageInset else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact && !pager) 8.dp else 12.dp),
            userScrollEnabled = false,
        ) {
            items(8) {
                Column(Modifier.width(metrics.width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(metrics.imageHeight.coerceIn(1.dp, metrics.height))
                            .clip(AppShapes.thumb)
                            .background(palette.controlSurface),
                    )
                    if (metrics.height - metrics.imageHeight >= 20.dp) {
                        Box(
                            Modifier
                                .fillMaxWidth(.7f)
                                .height(12.dp)
                                .clip(AppShapes.chip)
                                .background(palette.controlSurface),
                        )
                    }
                }
            }
        }
    }
}
