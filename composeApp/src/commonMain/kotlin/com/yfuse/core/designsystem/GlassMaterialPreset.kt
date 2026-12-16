package com.yfuse.core.designsystem

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Page-scoped so both destinations of a transition can draw their own glass. */
val LocalGlassMaterialPreset = compositionLocalOf { GlassMaterialPreset.Frosted }

enum class GlassMaterialPreset(
    val id: String,
    val label: String,
    val blur: Float,
    val saturation: Float,
    val refraction: Float,
    val rim: Float,
    val rimWidth: Float,
    val panelShape: ContinuousRoundedCornerShape,
    internal val grain: Float,
    private val lightTint: Color,
    private val darkTint: Color,
    private val opacity: Float,
    private val ink: GlassInk,
) {
    Crystal(
        id = "crystal",
        label = "水晶透镜",
        blur = 6f,
        saturation = 1.26f,
        refraction = 13f,
        rim = 0.88f,
        rimWidth = 0.85f,
        panelShape = ContinuousRoundedCornerShape(31.dp),
        grain = 0.006f,
        lightTint = Color(0xFF101E2F),
        darkTint = Color(0xFF101E2F),
        opacity = 0.38f,
        ink = GlassInk.Light,
    ),
    Frosted(
        id = "frosted",
        label = "细雾磨砂",
        blur = 30f,
        saturation = 0.87f,
        refraction = 2f,
        rim = 0.18f,
        rimWidth = 0.55f,
        panelShape = ContinuousRoundedCornerShape(25.dp),
        grain = 0.018f,
        lightTint = Color(0xFFF1EFE9),
        darkTint = Color(0xFF222D3F),
        opacity = 0.70f,
        ink = GlassInk.Theme,
    ),
    ;

    private val light = GlassMaterial(opacity = opacity, scrim = 0.30f, preset = this, ink = ink)
    private val dark = light.copy(scrim = 0.28f)

    fun material(dark: Boolean): GlassMaterial = if (dark) this.dark else light

    internal fun tint(dark: Boolean): Color = if (dark) darkTint else lightTint
}
