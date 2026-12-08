package com.yfuse.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** Clear floats over artwork. Regular diffuses busy content behind text and control groups. */
enum class GlassSurfaceRole { Clear, Regular }

private val ClearEdge = BackdropRefraction(edgeX = 0.22f, edgeY = 0.36f, strength = 16.dp)
private val RegularEdge = BackdropRefraction(edgeX = 0.18f, edgeY = 0.30f, strength = 12.dp)

internal fun glassControlFill(
    role: GlassSurfaceRole,
    dark: Boolean,
    live: Boolean,
    opaque: Boolean,
): Color {
    val base = if (dark) HeroInk else LightPalette.background
    val alpha =
        when {
            opaque -> 1f
            !live -> if (dark) 0.76f else 0.88f
            role == GlassSurfaceRole.Regular -> if (dark) 0.74f else 0.82f
            else -> 0.64f
        }
    return base.copy(alpha = alpha)
}

/** Paint one plate per group. Only a sibling's explicitly supplied backdrop can be sampled. */
@Composable
fun Modifier.glassControlSurface(
    role: GlassSurfaceRole,
    shape: Shape,
    backdrop: BackdropState? = null,
    darkSurface: Boolean = LocalPalette.current.isDark,
): Modifier {
    val options = LocalAccessibilityOptions.current
    val opaque = options.opaqueGlass
    val muted = LocalMutedGlass.current
    val live = backdrop?.active == true && !opaque && !muted
    val fill = glassControlFill(role, darkSurface, live, opaque)
    val edge = if (darkSurface) Color.White else Color.Black
    if (opaque) {
        return clip(shape).background(fill).border(
            1.dp,
            edge.copy(alpha = if (options.increaseContrast) 0.72f else 0.32f),
            shape,
        )
    }
    val surface =
        if (live && backdrop != null) {
            // Scaled by the user's recipe, so 雾化半径 / 边缘折射 reach the hero buttons and
            // control groups instead of stopping at the modal panels.
            val material = glassMaterialFor(darkSurface)
            val base = if (role == GlassSurfaceRole.Clear) ClearEdge else RegularEdge
            backdropBlur(
                state = backdrop,
                shape = shape,
                radius = material.scaledBlur(if (role == GlassSurfaceRole.Clear) 6.dp else 20.dp),
                refraction = material.scaledRefraction(base.edgeX, base.edgeY, base.strength),
            )
        } else {
            this
        }
    return surface.liquidGlass(
        shape = shape,
        fill = fill,
        border = edge.copy(alpha = if (darkSurface) 0.24f else 0.16f),
        over = if (darkSurface) DarkPalette.background else LightPalette.background,
        sheen = if (role == GlassSurfaceRole.Clear) 1f else 0.72f,
    )
}
