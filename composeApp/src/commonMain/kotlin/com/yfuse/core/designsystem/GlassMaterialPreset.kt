package com.yfuse.core.designsystem

import androidx.compose.ui.graphics.Color

/**
 * The one glass recipe.
 *
 * There used to be seventeen of them, plus fifteen sliders, a preview pane and a settings sheet —
 * and none of it reached the screen. Every window built its own recipe with the default
 * constructor, so the recipe the renderer read was 经典玻璃 whatever the person had chosen, and
 * the sheet that offered the choice was editing a value nothing read. What is left is the recipe
 * that was always drawn.
 */
enum class GlassMaterialPreset(
    val id: String,
    val label: String,
    val description: String,
    val blur: Float,
    val saturation: Float,
    val refraction: Float,
    val rim: Float,
    private val lightOpacity: Float,
    private val darkOpacity: Float,
    internal val rimWidth: Float = 0.6f,
    internal val prism: Float = 0f,
    internal val pearl: Float = 0f,
    internal val fluted: Float = 0f,
    internal val fluteWidth: Float = 12f,
    /** Where the light theme starts on [tints]; the dark theme always starts at 0. */
    private val lightTone: Float = 1f,
    private val tints: GlassTints = GlassTints.Classic,
) {
    Default(
        id = "default",
        label = "经典玻璃",
        description = "清透雾面 · 斜向细亮边",
        // Restore the translucent library-popover body shipped before the 2.8.x opacity clamp.
        blur = 18f,
        saturation = 1.08f,
        refraction = 4f,
        rim = 0.45f,
        lightOpacity = 0.46f,
        darkOpacity = 0.62f,
        rimWidth = 0.75f,
    ),
    ;

    fun material(dark: Boolean): GlassMaterial =
        GlassMaterial(
            tone = if (dark) 0f else lightTone,
            opacity = if (dark) darkOpacity else lightOpacity,
            // 0.30 is the light scrim every dialog got in 1.0.69; a preset must not undo it.
            scrim = if (dark) 0.28f else 0.30f,
            preset = this,
        )

    /** The colours the 色调 slider moves between: dark theme at 0, light theme at [lightTone]. */
    internal fun tintRange(dark: Boolean): Pair<Color, Color> = tints.range(dark)
}

/** Tint endpoints per theme, as ARGB. A range that ignores the theme repeats itself. */
internal enum class GlassTints(
    private val darkStart: Long,
    private val darkEnd: Long,
    private val lightStart: Long,
    private val lightEnd: Long,
) {
    Classic(0xFF17222C, 0xFF878F9B, 0xFF878F9B, 0xFFF5F8FB),
    ;

    fun range(dark: Boolean): Pair<Color, Color> =
        if (dark) Color(darkStart) to Color(darkEnd) else Color(lightStart) to Color(lightEnd)
}
