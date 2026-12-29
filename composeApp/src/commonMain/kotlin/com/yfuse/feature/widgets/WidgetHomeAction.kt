package com.yfuse.feature.widgets

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.ThemeIcon
import com.yfuse.core.designsystem.decorationAllowed
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.readableSurfaceInk
import com.yfuse.core.designsystem.ThemeText as Text

/** Header actions stay visually light while retaining a complete, labelled touch target. */
@Composable
internal fun WidgetHomeAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    label: String? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    val ink = readableSurfaceInk(accent, palette.background)
    val rotation =
        if (busy && decorationAllowed()) {
            val transition = rememberInfiniteTransition(label = "widgetRefresh")
            transition.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec =
                    infiniteRepeatable(
                        tween(Motion.SPINNER_TURN, easing = LinearEasing),
                        RepeatMode.Restart,
                    ),
                label = "widgetRefreshAngle",
            )
        } else {
            rememberUpdatedState(0f)
        }
    Box(
        Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .alpha(if (enabled || busy) 1f else .5f)
            .pressable(enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (busy) stateDescription = "正在加载"
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.padding(horizontal = if (label == null) 12.dp else 8.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemeIcon(
                icon,
                null,
                tint = ink,
                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation.value },
            )
            label?.let { Text(it, color = ink, style = AppTypography.caption.medium, maxLines = 1) }
        }
    }
}
