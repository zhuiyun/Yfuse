package com.yfuse.core.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

enum class GlassInk { Theme, Light, Dark }

/**
 * The optical recipe the renderer reads. It is no longer editable: [GlassMaterialPreset] has one
 * entry and nothing writes a recipe of its own, so every field here is the shipped 经典玻璃.
 * The shape stays because the renderer — [paintGlassPanel], [glassControlSurface],
 * [backdropBlur] — reads the knobs individually.
 */
@Immutable
data class GlassMaterial(
    val tone: Float,
    val opacity: Float,
    val scrim: Float,
    val preset: GlassMaterialPreset = GlassMaterialPreset.Default,
    /**
     * An explicit body colour, for the one surface that is not the page: the player panel floats
     * over video and needs its own dark body rather than the theme's. Not a user setting.
     */
    val tintRgb: Int? = null,
    val blur: Float = preset.blur,
    val saturation: Float = preset.saturation,
    val refraction: Float = preset.refraction,
    val rim: Float = preset.rim,
    val rimWidth: Float = preset.rimWidth,
    val prism: Float = preset.prism,
    val pearl: Float = preset.pearl,
    val fluted: Float = preset.fluted,
    val fluteWidth: Float = preset.fluteWidth,
    val ink: GlassInk = GlassInk.Theme,
) {
    fun tint(dark: Boolean): Color = rawTint(dark)

    private fun rawTint(dark: Boolean): Color {
        tintRgb?.let { return Color(it or (0xFF shl 24)).copy(alpha = opacity) }
        val (start, end) = preset.tintRange(dark)
        val color =
            when (tone) {
                0f -> start
                1f -> end
                else -> lerp(start, end, tone)
            }
        return color.copy(alpha = opacity)
    }

    /**
     * The fill [mutedGlassPanel] paints. [opaque] is the solid fallback - no backdrop blur below
     * Android 12, or 降低透明度. There the tint is laid over the page colour at its own opacity,
     * so a preset keeps its hue and weight instead of every recipe collapsing into one colour.
     */
    fun panelBody(
        dark: Boolean,
        opaque: Boolean,
    ): Color {
        val tint = rawTint(dark)
        if (!opaque) return tint
        if (dark) return tint.copy(alpha = 1f)
        return tint.compositeOver(LightPalette.background)
    }

    /**
     * The panel as the eye meets it: [panelBody] over the page its own scrim has dimmed. An
     * estimate - the blurred page behind translucent glass can be any colour - but it is the
     * same estimate the fixed dialog inks were calibrated against.
     */
    internal fun perceivedSurface(
        palette: Palette,
        opaque: Boolean,
    ): Color {
        val page = palette.scrim.copy(alpha = scrim).compositeOver(palette.background)
        return panelBody(palette.isDark, opaque).compositeOver(page)
    }

    /**
     * The ink in use. An explicit 浅色/深色文字 is the user's call. 跟随主题 yields to the other
     * ink only when the theme's own text falls under [MIN_TEXT_CONTRAST] on this recipe and the
     * other ink reads better - a dark custom tint in the light theme, for one.
     */
    fun resolvedInk(
        palette: Palette,
        opaque: Boolean = false,
    ): GlassInk {
        if (ink != GlassInk.Theme) return ink
        val surface = perceivedSurface(palette, opaque)
        val themeInk = if (palette.isDark) GlassInk.Light else GlassInk.Dark
        val otherInk = if (palette.isDark) GlassInk.Dark else GlassInk.Light
        val themeContrast = inkContrast(themeInk, surface)
        if (themeContrast >= MIN_TEXT_CONTRAST) return GlassInk.Theme
        return if (inkContrast(otherInk, surface) > themeContrast) otherInk else GlassInk.Theme
    }

    /** Body-text contrast of [resolvedInk] against [perceivedSurface], for the settings notice. */
    fun textContrast(
        palette: Palette,
        opaque: Boolean = false,
    ): Float {
        val resolved = resolvedInk(palette, opaque)
        val effective =
            if (resolved == GlassInk.Theme) {
                if (palette.isDark) GlassInk.Light else GlassInk.Dark
            } else {
                resolved
            }
        return inkContrast(effective, perceivedSurface(palette, opaque))
    }

    private fun inkContrast(
        ink: GlassInk,
        surface: Color,
    ): Float {
        val text = if (ink == GlassInk.Light) DarkPalette.dialogBody else LightPalette.dialogBody
        val lighter = maxOf(text.luminance(), surface.luminance())
        val darker = minOf(text.luminance(), surface.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    /** Resolve ink for any captured backing; recipe selection stays in LocalGlassAppearance. */
    fun contentPalette(
        palette: Palette,
        opaque: Boolean = false,
    ): Palette {
        val estimatedSurface = perceivedSurface(palette, opaque)
        val base =
            when (resolvedInk(palette, opaque)) {
                GlassInk.Theme -> palette
                GlassInk.Light -> DarkPalette
                GlassInk.Dark -> LightPalette
            }
        val lightInk = base.text.luminance() > estimatedSurface.luminance()
        // A video or poster can be the opposite of the app theme. Calibrating only against the
        // page's nominal background made grey captions disappear over white video frames.
        // Publish the least-contrasting possible surface so nested accents use the same bound.
        val surface =
            if (opaque) {
                estimatedSurface
            } else {
                val backing = if (lightInk) Color.White else Color.Black
                val body = panelBody(palette.isDark, false).compositeOver(backing)
                if (lightInk) {
                    Color.White.copy(alpha = if (palette.isDark) 0.025f else 0.04f).compositeOver(body)
                } else {
                    body
                }
            }
        val text = readableSurfaceInk(base.text, surface, 7f)
        // Inner glass must move away from the resolved ink, even when a custom tint
        // switches the text polarity relative to the saved application theme.
        val controls = if (text.luminance() > surface.luminance()) DarkPalette else LightPalette
        return base.copy(
            background = surface,
            card = controls.card,
            card2 = controls.card2,
            card3 = controls.card3,
            border = controls.border,
            reducedFill = controls.reducedFill,
            text = text,
            body = readableSurfaceInk(base.dialogBody, surface, 5f),
            sub = readableSurfaceInk(base.dialogSub, surface, 5f),
            sub2 = readableSurfaceInk(base.dialogSub2, surface, 5f),
            hint = readableSurfaceInk(base.dialogHint, surface, 5f),
            error = readableSurfaceInk(base.error, surface, 5f),
            success = readableSurfaceInk(base.success, surface, 5f),
            warning = readableSurfaceInk(base.warning, surface, 5f),
            isDark = text.luminance() > surface.luminance(),
        )
    }

    companion object {
        /** WCAG AA for body text. */
        const val MIN_TEXT_CONTRAST = 4.5f

        fun defaults(dark: Boolean): GlassMaterial = GlassMaterialPreset.Default.material(dark)
    }
}

/** The recipe for [dark] — the one every window draws. */
fun glassMaterialsFor(dark: Boolean): GlassMaterial = GlassMaterial.defaults(dark)
