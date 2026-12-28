package com.yfuse.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*

@Composable
internal fun DesktopPageHeader(
    title: String,
    subtitle: String,
    status: String,
    mark: ImageBitmap?,
    back: (() -> Unit)?,
    server: String?,
    loading: Boolean,
    openServers: () -> Unit,
    refresh: () -> Unit,
    connected: Boolean? = null,
    serverInHero: Boolean = false,
    badges: @Composable RowScope.() -> Unit,
) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.space.xs)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
        ) {
            if (back != null) IconButton(onClick = back) { Icon(AppIcons.ChevronLeft, "返回") }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = AppTypography.section.strong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, style = AppTypography.body.regular.copy(fontFeatureSettings = "tnum"), color = palette.sub)
                }
            }
            badges()
            if (server != null && !serverInHero) {
                Surface(
                    onClick = openServers, shape = CircleShape, color = palette.card,
                    border = BorderStroke(1.dp, palette.border),
                ) {
                    Row(
                        Modifier.padding(horizontal = Dimens.space.md, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (connected != null) Box(Modifier.size(7.dp).background(if (connected) Brand.Online else palette.sub2, CircleShape))
                        Text(
                            server, Modifier.widthIn(max = 120.dp), style = AppTypography.body.medium,
                            color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (server != null) {
                IconButton(onClick = refresh, enabled = !loading) { Icon(AppIcons.Refresh, "刷新媒体库") }
            }
            if (mark != null) Image(mark, "Yfuse", Modifier.size(34.dp))
        }
        // Status strings can be long. Keep the title, back and refresh actions available at 900 dp.
        if (status.isNotBlank()) {
            Text(
                status, Modifier.fillMaxWidth().liveStatus(), color = palette.sub, style = AppTypography.body.regular,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
