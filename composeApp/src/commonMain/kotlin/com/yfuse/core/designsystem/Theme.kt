package com.yfuse.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Which glass the app is made of.
 *
 * Both were already implemented and in use — [Modifier.glass] draws a soft diagonal sheen,
 * [Modifier.liquidGlass] adds a body ramp and a specular highlight — but which surface got
 * which was a decision made per call site, and the user had no say at all. 减弱透明度 was the
 * only nearby control and it is an accessibility switch that flattens everything.
 */
enum class GlassStyle(
    val label: String,
) {
    /** Softer and quieter: wider diffusion, a cool mist and no specular sweep. */
    Frosted("毛玻璃"),

    /** The product default — lit edges, a body ramp, and a highlight that reads as a surface. */
    Liquid("液态玻璃"),
}

/** Light / dark / follow-system. */
enum class ThemeMode(
    val label: String,
) {
    System("跟随系统"),
    Dark("深色"),
    Light("浅色"),
}

/**
 * Which mark a launch is drawn around.
 *
 * A logo and the animation that assembles it are one decision, not two: the water-fire
 * choreographies unfold that mark's ribbon, and the cloud ones are built entirely out of the
 * cloud player's own shapes. Pairing them here means neither settings UI nor the splash has
 * to carry a table of which goes with which.
 */
enum class SplashMark(
    val label: String,
) {
    /** The original folded-ribbon mark, still selectable. */
    WaterFire("原版 Logo"),

    /** The mark the app carried before it. */
    CloudPlayer("云朵播放器 Logo"),
    WaterOverFire("水火既济 Logo"),
}

/** Saved choreography choice. Reduced motion holds the selected logo's resolved frame. */
enum class SplashAnimation(
    val label: String,
    val description: String,
    val mark: SplashMark,
) {
    /** The original folded-ribbon choreography: 速度线冲入 → 折带绕轴展开 → 渐变线拉出. */
    One("折带展开", "速度线冲入 → 折带绕轴展开 → 渐变线拉出", SplashMark.WaterFire),
    Cloud("云朵浮现", "云朵轻轻浮起，播放键渐渐清晰", SplashMark.CloudPlayer),
    Magnet("磁粉成型", "彩色微粒从四周聚拢，吸附成标志", SplashMark.WaterOverFire),
    Bloom("墨晕成型", "三团水火色墨晕相遇，收拢为清晰轮廓", SplashMark.WaterOverFire),
    Register("分色套印成型", "三块色版依次落下，微微错位后精准对齐", SplashMark.WaterOverFire),
    Pour("液态灌注成型", "一滴水落下，蓝、橙、金三色沿轮廓注满", SplashMark.WaterOverFire),
    Fold("折纸成型", "三片彩纸沿折痕翻开，合成水火标志", SplashMark.WaterOverFire),
    Stitch("针迹缝合成型", "针尖沿轮廓向下缝合，织出彩色标志", SplashMark.WaterOverFire),
    Crystal("结晶成型", "冰晶从三个晶核生长，逐渐显出完整色块", SplashMark.WaterOverFire),
    Focus("对焦成型", "朦胧光斑与色散收拢，镜头缓缓对焦", SplashMark.WaterOverFire),
    Crayon("蜡笔涂色成型", "灰色线稿上依次涂满三色，留下细腻蜡笔纹理", SplashMark.WaterOverFire),
    Beads("拼豆成型", "彩色拼豆逐颗落位，熨斗扫过后融亮定型", SplashMark.WaterOverFire),
    Sand("沙画成型", "漏斗缓缓移动，彩沙落下、轻弹，堆出标志", SplashMark.WaterOverFire),
    Rubbing("拓印成型", "纸下浮雕隐约透出，蜡笔来回擦出水火色彩", SplashMark.WaterOverFire),
    Hologram("全息扫描成型", "扫描线逐层点亮切片，红青虚影合拢成清晰标志", SplashMark.WaterOverFire),
    Marble("大理石纹成型", "梳齿拉开三色水拓纹路，水面平静后收束成标志", SplashMark.WaterOverFire),
    Fan("折扇成型", "十八折彩纸绕扇钉依次展开，落在浅色纸面上", SplashMark.WaterOverFire),
    Domino("多米诺成型", "彩色骨牌沿对角线连锁倒下，轻弹后拼出标志", SplashMark.WaterOverFire),

    /** The 减弱动态效果 variant: the resolved mark, a short hold, a short fade. */
    Still("静帧", "标志直接显示，短暂停留后淡出", SplashMark.WaterFire),
    ;

    companion object {
        val selectable: List<SplashAnimation> = entries.filter { it != Still }

        fun forMark(
            mark: SplashMark,
            preferred: SplashAnimation,
        ): SplashAnimation = preferred.takeIf { it != Still && it.mark == mark } ?: selectable.first { it.mark == mark }

        /** Which of the two plays, given the effective reduce-motion state. */
        fun forMotion(reduceMotion: Boolean): SplashAnimation = if (reduceMotion) Still else One
    }
}

/**
 * The single definition of "is the UI dark right now". The splash, the window background and
 * the app itself all have to agree — when they each rolled their own `== ThemeMode.Dark` the
 * launch traded a black frame for a white one before the first screen appeared.
 */
fun ThemeMode.resolveDark(systemDark: Boolean): Boolean =
    when (this) {
        ThemeMode.System -> systemDark
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }

val LocalPalette = compositionLocalOf { LightPalette }

/**
 * Fixed semantic emphasis colours for interactive controls.
 *
 * The product uses one stable brand emphasis outside artwork-driven pages. Detail/media
 * surfaces may temporarily derive the same semantic roles from their artwork through
 * [ArtworkAccent], but there is no user-selectable theme colour.
 */
@Immutable
data class AccentColors(
    val accent: Color,
    val onAccent: Color,
    val container: Color,
    val border: Color,
)

private const val MINIMUM_ACCENT_CONTRAST = 4.5f
private val DarkAccentSurface = Color(0xFF182235)

private fun contrastRatio(
    first: Color,
    second: Color,
): Float {
    val light = maxOf(first.luminance(), second.luminance())
    val dark = minOf(first.luminance(), second.luminance())
    return (light + 0.05f) / (dark + 0.05f)
}

/** Pure resolver for semantic emphasis used by theme code, artwork pages and tests. */
fun resolveAccentColors(
    base: Color,
    dark: Boolean,
    surface: Color = if (dark) DarkAccentSurface else Color.White,
): AccentColors {
    val adjustmentTarget = contentColorForSurface(surface)
    val containerBlend = if (dark) 0.14f else 0.08f
    val accent =
        (0..20).firstNotNullOfOrNull { step ->
            val candidate = lerp(base, adjustmentTarget, step / 20f)
            val container = lerp(surface, candidate, containerBlend)
            candidate.takeIf {
                contrastRatio(it, surface) >= MINIMUM_ACCENT_CONTRAST &&
                    contrastRatio(it, container) >= MINIMUM_ACCENT_CONTRAST
            }
        } ?: adjustmentTarget
    val container =
        lerp(surface, accent, containerBlend).takeIf {
            contrastRatio(accent, it) >= MINIMUM_ACCENT_CONTRAST
        } ?: surface
    val onAccent = contentColorForSurface(accent)
    return AccentColors(
        accent = accent,
        onAccent = onAccent,
        container = container,
        border = accent,
    )
}

val LocalAccentColors =
    compositionLocalOf {
        resolveAccentColors(Brand.Primary, dark = false) // design-system: brand-identity
    }

/**
 * The colour of whatever the page currently on screen is showing, or null where it shows no
 * artwork at all. Published by the screens that already derive one — see [ArtworkAccent].
 */
val LocalArtworkAccent = compositionLocalOf<Color?> { null }

/**
 * Runs [content] with semantic emphasis derived from [color]. Pages without artwork keep
 * the fixed product emphasis.
 */
@Composable
fun ArtworkAccent(
    color: Color?,
    content: @Composable () -> Unit,
) {
    val dark = LocalPalette.current.isDark
    if (color == null) {
        content()
        return
    }
    val colors = remember(color, dark) { resolveAccentColors(color, dark) }
    CompositionLocalProvider(
        LocalArtworkAccent provides color,
        LocalAccentColors provides colors,
        content = content,
    )
}

/**
 * Resolves semantic emphasis for a surface whose luminance contract is independent from the
 * app theme. The player is always dark; media pages can publish an artwork colour.
 */
@Composable
fun rememberAccentColorsForSurface(dark: Boolean): AccentColors {
    val artwork = LocalArtworkAccent.current
    val base = artwork ?: Brand.Primary // design-system: brand-identity
    return remember(base, dark) { resolveAccentColors(base, dark) }
}

@Immutable
data class AccessibilityOptions(
    val reduceTransparency: Boolean = false,
    val largeText: Boolean = false,
    /** 减弱动态效果, with the system's 「移除动画」 folded in: how long anything is allowed to take. */
    val reduceMotion: Boolean = false,
    /**
     * The user's own 减弱动态效果, without the system flag.
     *
     * Shortening every transition is not the same request as giving up a way of doing something.
     * Folding the two together took the drag-to-dismiss gesture away from everyone whose device
     * has animations off system-wide, leaving those dialogs closable only by the scrim or a
     * button — so a control that exists *because of* a gesture reads this, and durations read
     * [reduceMotion].
     */
    val reduceMotionByUser: Boolean = reduceMotion,
    val increaseContrast: Boolean = false,
    val glassLight: Boolean = true,
    val glassHaptics: Boolean = true,
    val glassArtwork: Boolean = true,
    val glassContrast: Boolean = false,
    val glassDensity: Int = 1,
    val glassBlur: Int = 1,
    val glassFlow: Boolean = true,
    val glassRefraction: Boolean = true,
    val glassCurve: Boolean = true,
    val glassEconomy: Boolean = false,
) {
    val opaqueGlass: Boolean get() = reduceTransparency || increaseContrast
}

@Composable
internal expect fun rememberIncreasedContrast(): Boolean

val LocalAccessibilityOptions = staticCompositionLocalOf { AccessibilityOptions() }

private fun darkScheme(accent: AccentColors) =
    darkColorScheme(
        primary = accent.accent,
        onPrimary = accent.onAccent,
        primaryContainer = accent.container,
        onPrimaryContainer = accent.accent,
        secondary = DarkPalette.sub,
        tertiary = accent.accent,
        onTertiary = accent.onAccent,
        tertiaryContainer = accent.container,
        onTertiaryContainer = accent.accent,
        background = DarkPalette.background,
        onBackground = DarkPalette.text,
        surface = DarkPalette.reducedFill.card,
        onSurface = DarkPalette.text,
        surfaceVariant = DarkPalette.reducedFill.card2,
        onSurfaceVariant = DarkPalette.sub2,
        outline = DarkPalette.controlBorder,
        outlineVariant = DarkPalette.border,
        error = DarkPalette.error,
        onError = DarkPalette.onError,
        errorContainer = DarkPalette.errorContainer,
        onErrorContainer = DarkPalette.onErrorContainer,
    )

private fun lightScheme(accent: AccentColors) =
    lightColorScheme(
        primary = accent.accent,
        onPrimary = accent.onAccent,
        primaryContainer = accent.container,
        onPrimaryContainer = accent.accent,
        secondary = LightPalette.sub,
        tertiary = accent.accent,
        onTertiary = accent.onAccent,
        tertiaryContainer = accent.container,
        onTertiaryContainer = accent.accent,
        background = LightPalette.background,
        onBackground = LightPalette.text,
        surface = LightPalette.reducedFill.card,
        onSurface = LightPalette.text,
        surfaceVariant = LightPalette.reducedFill.card2,
        onSurfaceVariant = LightPalette.sub2,
        outline = LightPalette.controlBorder,
        outlineVariant = LightPalette.border,
        error = LightPalette.error,
        onError = LightPalette.onError,
        errorContainer = LightPalette.errorContainer,
        onErrorContainer = LightPalette.onErrorContainer,
    )

/**
 * The app's theme. Emphasis is the fixed brand blue — there is no accent parameter any more;
 * artwork pages derive theirs through [ArtworkAccent].
 *
 * The theme also owns the window's [OverlayVisibility]: the dialog backdrop capture inside
 * it records only while something is actually open, and the shell's furniture reads the
 * same object to get out of a sheet's way.
 */
@Composable
fun YfuseTheme(
    dark: Boolean,
    accessibility: AccessibilityOptions = AccessibilityOptions(),
    glassStyle: GlassStyle = GlassStyle.Liquid,
    particleLight: ParticleLight = ParticleLight.Gentle,
    particleStyle: ParticleStyle = ParticleStyle.Stardust,
    particleLimit: Int = 64,
    particleActive: Boolean = true,
    loadingAnimation: LoadingAnimation = LoadingAnimation.Orbit,
    motionTheme: MotionTheme = MotionTheme.Classic,
    content: @Composable () -> Unit,
) {
    // 静息 overrides the decorative choices it has an opinion on; the individual settings are kept
    // and come back with 经典. A device short of power or memory draws as 静息 whatever was
    // chosen, for as long as it is (see [MotionBudget]).
    val budget = rememberMotionBudget()
    val lifecycleState =
        LocalLifecycleOwner.current.lifecycle.currentStateFlow
            .collectAsState()
            .value
    val foreground = lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && LocalWindowInfo.current.isWindowFocused
    val systemContrast = rememberIncreasedContrast()
    val resolvedAccessibility =
        if (systemContrast ||
            accessibility.glassContrast
        ) {
            accessibility.copy(increaseContrast = true)
        } else {
            accessibility
        }
    val resolvedGlassStyle = if (resolvedAccessibility.opaqueGlass) GlassStyle.Frosted else glassStyle
    val theme = effectiveMotionTheme(motionTheme, budget)
    val calm = theme == MotionTheme.Calm
    val targetPalette = if (dark) DarkPalette else LightPalette
    val targetAccent = remember(dark) { resolveAccentColors(Brand.Primary, dark) } // design-system: brand-identity
    val colors = remember(targetPalette, targetAccent) { ThemeColors(targetPalette, targetAccent) }
    val density = LocalDensity.current
    val adjustedDensity =
        if (accessibility.largeText) {
            Density(density.density, density.fontScale * 1.12f)
        } else {
            density
        }
    CompositionLocalProvider(
        LocalAccessibilityOptions provides resolvedAccessibility,
        LocalGlassStyle provides resolvedGlassStyle,
        LocalGlassAppearance provides dark,
        LocalLoadingAnimation provides if (calm) CalmLoadingAnimation else loadingAnimation,
        LocalParticleLight provides if (calm) ParticleLight.Off else particleLight,
        LocalMotionTheme provides theme,
        LocalMotionBudget provides budget,
        LocalParticleStyle provides particleStyle,
        LocalParticleLimit provides particleLimit.coerceIn(0, 64),
        LocalMotionForeground provides foreground,
        LocalParticleActive provides (particleActive && foreground && !resolvedAccessibility.reduceMotion && !calm),
        LocalParticleBudget provides remember { LightParticleBudget() },
        LocalOverlayVisibility provides remember { OverlayVisibility() },
        LocalDensity provides adjustedDensity,
        LocalHaptics provides if (accessibility.glassHaptics) rememberHaptics() else NoHaptics,
    ) {
        TargetThemeColors(dark, colors) { DialogBackdropHost(content) }
    }
}

/** Publish targets once. Finite colour motion is owned by the consuming text/material node. */
@Composable
private fun TargetThemeColors(
    dark: Boolean,
    colors: ThemeColors,
    content: @Composable () -> Unit,
) {
    val shown = colors
    val scheme =
        remember(dark, shown.accent) {
            if (dark) darkScheme(shown.accent) else lightScheme(shown.accent)
        }
    CompositionLocalProvider(
        LocalThemeColorTarget provides colors,
        LocalPalette provides shown.palette,
        LocalAccentColors provides shown.accent,
    ) {
        val background = rememberThemeConsumerColor(shown.palette.background)
        CompositionLocalProvider(LocalThemeSurface provides background) {
            MaterialTheme(
                colorScheme = scheme,
                typography = AppTypography.material,
                shapes = AppShapes.material,
                content = content,
            )
        }
    }
}
