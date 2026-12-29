package com.yfuse.feature.profile

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassSurfaceRole
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.glassControlSurface
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.ThemeIcon as Icon

@Composable
internal fun SettingsBackButton(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val dark = palette.isDark
    val borderColor = palette.text.copy(alpha = if (dark) 0.14f else 0.08f)
    Box(
        modifier
            .pressableTarget(CircleShape, onClickLabel = "返回", onClick = onBack)
            .size(38.dp)
            .let { base ->
                if (dark) {
                    base
                } else {
                    base.then(
                        Modifier.glassControlSurface(GlassSurfaceRole.Regular, CircleShape),
                    )
                }
            }.let { base ->
                if (dark) base.glassControlSurface(GlassSurfaceRole.Regular, CircleShape) else base
            }.border(Dimens.hairline, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(AppIcons.ChevronLeft, "返回", tint = palette.text, modifier = Modifier.size(18.dp))
    }
}
