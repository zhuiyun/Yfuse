package com.yfuse.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** Clear floats over artwork. Regular diffuses busy content behind text and control groups. */
enum class GlassSurfaceRole { Clear, Regular }

private val ClearEdge = BackdropRefraction(edgeX = 0.22f, edgeY = 0.36f, strength = 8.dp)
private val RegularEdge = BackdropRefraction(edgeX = 0.18f, edgeY = 0.30f, strength = 6.dp)

internal fun glassControlFill(
    material: GlassMaterial,
    role: GlassSurfaceRole,
    dark: Boolean,
    live: Boolean,
    opaque: Boolean,
): Color {
    // Toolbar labels inherit the page ink. Light pages need a pale lens behind dark icons.
    val paleLens = !dark && material.preset == GlassMaterialPreset.Crystal
    val base = if (paleLens) Color(0xFFE5F1FF) else material.tint(dark)
    val clear = live && role == GlassSurfaceRole.Clear
    val alpha =
        when {
            opaque -> 1f
            paleLens -> if (clear) 0.58f else 0.63f
            clear -> material.opacity
            else -> (material.opacity + 0.05f).coerceAtMost(1f)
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
    if (LocalMutedGlass.current) {
        return mutedGlassControl(shape, LocalPalette.current.controlSurface, LocalPalette.current.controlBorder)
    }
    val live = backdrop?.active == true && !opaque
    val recipe = glassMaterialFor(darkSurface)
    val material = if (live && supportsGlassRefraction) recipe else recipe.forUnfilteredBackdrop()
    val fill = glassControlFill(material, role, darkSurface, live, opaque)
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
            val base = if (role == GlassSurfaceRole.Clear) ClearEdge else RegularEdge
            backdropBlur(
                state = backdrop,
                shape = shape,
                radius = material.scaledBlur(if (role == GlassSurfaceRole.Clear) 18.dp else 26.dp),
                refraction =
                    material
                        .scaledRefraction(base.edgeX, base.edgeY, base.strength)
                        ?.copy(backdropLimit = if (darkSurface) material.backdropLimit else 1f),
            )
        } else {
            this
        }
    val lens = !frostedGlass()
    val plate =
        surface.liquidGlass(
            shape = shape,
            fill = fill,
            border = if (lens) null else edge.copy(alpha = material.rim),
            over = if (darkSurface) DarkPalette.background else LightPalette.background,
            sheen = 0.45f,
        )
    if (!lens) return plate
    val rim = remember(material, darkSurface) { material.rimBrush(darkSurface) }
    return plate.border(material.rimWidth.dp, rim, shape)
}
