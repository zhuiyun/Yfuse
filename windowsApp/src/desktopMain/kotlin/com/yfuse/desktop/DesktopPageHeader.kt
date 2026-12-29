package com.yfuse.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
    serverInHero: Boolean = false,
    badges: @Composable RowScope.() -> Unit,
) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.space.xs)) {
        if (server == null || !serverInHero || back != null) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
            ) {
                if (back != null) IconButton(onClick = back) { Icon(AppIcons.ChevronLeft, "返回") }
                if (server != null && !serverInHero) {
                    SettingRow(title, server, icon = AppIcons.Server, onClick = openServers, modifier = Modifier.weight(1f))
                    GlassToolbarIconButton(AppIcons.Refresh, "刷新媒体库", refresh, enabled = !loading, standalone = true)
                } else {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = AppTypography.section.strong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                        if (subtitle.isNotEmpty()) {
                            Text(subtitle, style = AppTypography.body.regular.copy(fontFeatureSettings = "tnum"), color = palette.sub)
                        }
                    }
                }
                badges()
                if (mark != null) Image(mark, "Yfuse", Modifier.size(34.dp))
            }
        } else {
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm), content = badges)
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
