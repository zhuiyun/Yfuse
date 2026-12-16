package com.yfuse.core.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

enum class GlassInk { Theme, Light, Dark }

/** Shared by the panel renderer and the contrast calculation for its contents. */
@Immutable
data class GlassMaterial(
    val opacity: Float,
    val scrim: Float,
    val preset: GlassMaterialPreset,
    val tintRgb: Int? = null,
    val blur: Float = preset.blur,
    val saturation: Float = preset.saturation,
    val refraction: Float = preset.refraction,
    val rim: Float = preset.rim,
    val rimWidth: Float = preset.rimWidth,
    val prism: Float = 0f,
    val pearl: Float = 0f,
    val fluted: Float = 0f,
    val fluteWidth: Float = 12f,
    val ink: GlassInk = GlassInk.Theme,
) {
    fun tint(dark: Boolean): Color {
        tintRgb?.let { return Color(it or (0xFF shl 24)).copy(alpha = opacity) }
        return preset.tint(dark).copy(alpha = opacity)
    }

    /** The refraction shader compresses bright highlights before the glass tint is applied. */
    internal val backdropLimit: Float
        get() = if (preset == GlassMaterialPreset.Crystal && opacity < UNFILTERED_OPACITY) 0.46f else 1f

    /** A video surface or blur-only device cannot filter bright pixels behind white captions. */
    fun forUnfilteredBackdrop(): GlassMaterial = if (backdropLimit < 1f) copy(opacity = UNFILTERED_OPACITY) else this

    fun panelBody(
        dark: Boolean,
        opaque: Boolean,
    ): Color {
        val tint = tint(dark)
        if (!opaque) return tint
        if (dark || ink == GlassInk.Light) return tint.copy(alpha = 1f)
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
        val peak = maxOf(page.red, page.green, page.blue)
        val backing =
            if (peak > backdropLimit) {
                val scale = backdropLimit / peak
                Color(page.red * scale, page.green * scale, page.blue * scale)
            } else {
                page
            }
        return panelBody(palette.isDark, opaque).compositeOver(backing)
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
                val backing = if (lightInk) Color(backdropLimit, backdropLimit, backdropLimit) else Color.Black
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

        private const val UNFILTERED_OPACITY = 0.74f
    }
}
