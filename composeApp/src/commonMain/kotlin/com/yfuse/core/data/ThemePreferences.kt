package com.yfuse.core.data

import androidx.compose.ui.graphics.Color
import com.russhwolf.settings.Settings
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.DEFAULT_BACKGROUND_DIM
import com.yfuse.core.designsystem.GlassStyle
import com.yfuse.core.designsystem.LoadingAnimation
import com.yfuse.core.designsystem.MIN_BACKGROUND_DIM
import com.yfuse.core.designsystem.MotionTheme
import com.yfuse.core.designsystem.ParticleLight
import com.yfuse.core.designsystem.ParticleStyle
import com.yfuse.core.designsystem.PlayerTransitionStyle
import com.yfuse.core.designsystem.SplashAnimation
import com.yfuse.core.designsystem.ThemeMode
import com.yfuse.core.model.BuiltInBadgeStyle
import com.yfuse.core.model.DecoderMode
import com.yfuse.core.model.PlayerEngine
import com.yfuse.core.model.ServerLayout
import com.yfuse.core.model.StartupTab
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persisted appearance, accessibility, and playback preferences.
 *
 * Appearance keeps the switches that change what the product does — theme, glass, wallpaper,
 * server layout, where a launch lands — and launch playback and choreography. Retired particle,
 * v2 splash and dialog-lab keys are scrubbed; current splash choices use the v3 key.
 */
class ThemePreferences(
    private val settings: Settings,
) {
    private companion object {
        const val KEY_MODE = "theme.mode"
        const val KEY_ENGINE = "player.engine"
        const val KEY_DECODER = "player.decoder"
        const val KEY_AUTO_NEXT = "player.autoNext"
        const val KEY_REDUCE_TRANSPARENCY = "accessibility.reduceTransparency"
        const val KEY_LARGE_TEXT = "accessibility.largeText"
        const val KEY_REDUCE_MOTION = "accessibility.reduceMotion"
        const val KEY_PARTICLE_LIGHT = "appearance.particleLight"
        const val KEY_PULSE_SWEEP = "appearance.pulseSweep"
        const val KEY_POSTER_NAMES = "appearance.posterNames"
        const val KEY_MEDIA_SPEC_BADGES = "appearance.mediaSpecBadges"
        const val KEY_POSTER_RATING_BADGE = "appearance.posterRatingBadge"
        const val KEY_POSTER_WATCHED_BADGE = "appearance.posterWatchedBadge"
        const val KEY_BUILT_IN_BADGE_STYLE = "appearance.builtInBadgeStyle"
        const val KEY_LIBRARY_CAROUSEL = "appearance.libraryCarousel"
        const val KEY_NAV_COLLAPSE_ON_SCROLL = "appearance.navCollapseOnScroll"
        const val KEY_SPLASH_ANIMATION = "appearance.splashAnimation"
        const val KEY_SPLASH_VARIANT = "appearance.splashVariant.v3"
        const val KEY_CUSTOM_HOME = "appearance.customHomeVisible"
        const val KEY_STARTUP_TAB = "appearance.startupTab"
        const val KEY_RESUME_CUSTOM_HOME = "appearance.resumeCustomHome"
        const val KEY_CUSTOM_HOME_PAGE = "appearance.customHomePage"
        const val KEY_GLASS_STYLE = "appearance.glassStyle"
        const val KEY_LOADING_ANIMATION = "appearance.loadingAnimation"
        const val KEY_PLAYER_TRANSITION = "appearance.playerTransition"
        const val KEY_MOTION_THEME = "appearance.motionTheme"
        const val KEY_SERVER_LAYOUT = "appearance.serverLayout"
        const val KEY_BACKGROUND_IMAGE = "appearance.backgroundImage"
        const val KEY_BACKGROUND_DIM = "appearance.backgroundDim"
        const val MAX_BACKGROUND_URI_CHARS = 2_048

        /** Written by earlier builds for pickers that no longer exist. */
        val RETIRED_KEYS =
            listOf(
                "appearance.particleStyle",
                "appearance.splashVariant.v2",
                // 弹窗动画 and 玻璃材质 used to be pickers of their own. Both are gone — every
                // dialog has one entrance and one recipe — so scrub what an older build wrote.
                "appearance.dialogAnimationLab",
                "appearance.dialogAnimation",
                "appearance.glassMaterial.light",
                "appearance.glassMaterial.dark",
            )
    }

    init {
        RETIRED_KEYS.forEach(settings::remove)
    }

    // 深色为主: the product's material is dark glass, and a first launch should look like it.
    private val _mode = MutableStateFlow(load(KEY_MODE, ThemeMode.entries, ThemeMode.Dark))
    val mode: StateFlow<ThemeMode> = _mode.asStateFlow()

    /**
     * Transitional source compatibility for the Android player only. This is fixed product
     * identity, not a user preference: it is never persisted and has no setter.
     */
    @Deprecated("Emphasis is Brand.Primary; YfuseTheme no longer takes an accent.")
    internal val accent: StateFlow<Color> = MutableStateFlow<Color>(Brand.Primary).asStateFlow()

    private val _engine =
        MutableStateFlow(
            load(KEY_ENGINE, PlayerEngine.selectable, PlayerEngine.YCore).also { resolved ->
                // Persist migration of retired engines instead of resurrecting them on restart.
                settings.getStringOrNull(KEY_ENGINE)?.let { stored ->
                    if (stored != resolved.name) settings.putString(KEY_ENGINE, resolved.name)
                }
            },
        )
    val engine: StateFlow<PlayerEngine> = _engine.asStateFlow()

    private val _decoder = MutableStateFlow(load(KEY_DECODER, DecoderMode.entries, DecoderMode.Hardware))
    val decoder: StateFlow<DecoderMode> = _decoder.asStateFlow()

    private val _autoNext = MutableStateFlow(settings.getBoolean(KEY_AUTO_NEXT, true))
    val autoNext: StateFlow<Boolean> = _autoNext.asStateFlow()

    private val _glassLight = MutableStateFlow(settings.getBoolean("appearance.glassLight", true))
    val glassLight: StateFlow<Boolean> = _glassLight.asStateFlow()

    fun setGlassLight(value: Boolean) {
        _glassLight.value = value
        settings.putBoolean("appearance.glassLight", _glassLight.value)
    }

    private val _glassHaptics = MutableStateFlow(settings.getBoolean("appearance.glassHaptics", true))
    val glassHaptics: StateFlow<Boolean> = _glassHaptics.asStateFlow()

    fun setGlassHaptics(value: Boolean) {
        _glassHaptics.value = value
        settings.putBoolean("appearance.glassHaptics", _glassHaptics.value)
    }

    private val _glassArtwork = MutableStateFlow(settings.getBoolean("appearance.glassArtwork", true))
    val glassArtwork: StateFlow<Boolean> = _glassArtwork.asStateFlow()

    fun setGlassArtwork(value: Boolean) {
        _glassArtwork.value = value
        settings.putBoolean("appearance.glassArtwork", _glassArtwork.value)
    }

    private val _glassContrast = MutableStateFlow(settings.getBoolean("appearance.glassContrast", false))
    val glassContrast: StateFlow<Boolean> = _glassContrast.asStateFlow()

    fun setGlassContrast(value: Boolean) {
        _glassContrast.value = value
        settings.putBoolean("appearance.glassContrast", _glassContrast.value)
    }

    private val _glassDensity = MutableStateFlow(settings.getInt("appearance.glassDensity", 1).coerceIn(0, 2))
    val glassDensity: StateFlow<Int> = _glassDensity.asStateFlow()

    fun setGlassDensity(value: Int) {
        _glassDensity.value = value.coerceIn(0, 2)
        settings.putInt("appearance.glassDensity", _glassDensity.value)
    }

    private val _glassBlur = MutableStateFlow(settings.getInt("appearance.glassBlur", 1).coerceIn(0, 2))
    val glassBlur: StateFlow<Int> = _glassBlur.asStateFlow()

    fun setGlassBlur(value: Int) {
        _glassBlur.value = value.coerceIn(0, 2)
        settings.putInt("appearance.glassBlur", _glassBlur.value)
    }

    fun resetGlass() {
        setGlassLight(true)
        setGlassHaptics(true)
        setGlassArtwork(true)
        setGlassContrast(false)
        setGlassDensity(1)
        setGlassBlur(1)
        setGlassFlow(true)
        setGlassRefraction(true)
        setGlassEconomy(false)
        setGlassCurve(true)
    }

    private val _glassFlow = MutableStateFlow(settings.getBoolean("appearance.glassFlow", true))
    val glassFlow: StateFlow<Boolean> = _glassFlow.asStateFlow()

    fun setGlassFlow(enabled: Boolean) {
        _glassFlow.value = enabled
        settings.putBoolean("appearance.glassFlow", enabled)
    }

    private val _glassRefraction = MutableStateFlow(settings.getBoolean("appearance.glassRefraction", true))
    val glassRefraction: StateFlow<Boolean> = _glassRefraction.asStateFlow()

    fun setGlassRefraction(enabled: Boolean) {
        _glassRefraction.value = enabled
        settings.putBoolean("appearance.glassRefraction", enabled)
    }

    private val _glassCurve = MutableStateFlow(settings.getBoolean("appearance.glassCurve", true))
    val glassCurve: StateFlow<Boolean> = _glassCurve.asStateFlow()

    fun setGlassCurve(enabled: Boolean) {
        _glassCurve.value = enabled
        settings.putBoolean("appearance.glassCurve", enabled)
    }

    private val _glassEconomy = MutableStateFlow(settings.getBoolean("appearance.glassEconomy", false))
    val glassEconomy: StateFlow<Boolean> = _glassEconomy.asStateFlow()

    fun setGlassEconomy(enabled: Boolean) {
        _glassEconomy.value = enabled
        settings.putBoolean("appearance.glassEconomy", enabled)
    }

    private val _reduceTransparency = MutableStateFlow(settings.getBoolean(KEY_REDUCE_TRANSPARENCY, false))
    val reduceTransparency: StateFlow<Boolean> = _reduceTransparency.asStateFlow()

    private val _largeText = MutableStateFlow(settings.getBoolean(KEY_LARGE_TEXT, false))
    val largeText: StateFlow<Boolean> = _largeText.asStateFlow()

    private val _reduceMotion = MutableStateFlow(settings.getBoolean(KEY_REDUCE_MOTION, false))
    val reduceMotion: StateFlow<Boolean> = _reduceMotion.asStateFlow()

    private val _particleLight = MutableStateFlow(load(KEY_PARTICLE_LIGHT, ParticleLight.entries, ParticleLight.Gentle))
    val particleLight: StateFlow<ParticleLight> = _particleLight.asStateFlow()

    fun setParticleLight(mode: ParticleLight) {
        _particleLight.value = mode
        settings.putString(KEY_PARTICLE_LIGHT, mode.name)
    }

    /**
     * The one particle style. Not a preference any more — the picker offered three shapes for
     * the same feedback — and never persisted. Kept as a flow for the Android player, which is
     * migrated in the next wave.
     */
    @Deprecated("There is one particle style; read LocalParticleStyle or pass nothing.")
    val particleStyle: StateFlow<ParticleStyle> = MutableStateFlow(ParticleStyle.Stardust).asStateFlow()

    private val _pulseSweep = MutableStateFlow(settings.getBoolean(KEY_PULSE_SWEEP, true))
    val pulseSweep: StateFlow<Boolean> = _pulseSweep.asStateFlow()

    fun setPulseSweep(enabled: Boolean) {
        _pulseSweep.value = enabled
        settings.putBoolean(KEY_PULSE_SWEEP, enabled)
    }

    private fun readPosterNames(): Boolean {
        settings.getBooleanOrNull(KEY_POSTER_NAMES)?.let { return it }
        val libraryKeys = settings.keys.filter { it.startsWith("library.showPosterNames.v1.") }
        val show =
            settings.getBooleanOrNull("appearance.homePosterNames")
                ?: (libraryKeys.isNotEmpty() && libraryKeys.all { settings.getBoolean(it, false) })
        settings.putBoolean(KEY_POSTER_NAMES, show)
        settings.remove("appearance.homePosterNames")
        libraryKeys.forEach(settings::remove)
        return show
    }

    private val _posterNames = MutableStateFlow(readPosterNames())
    val posterNames: StateFlow<Boolean> = _posterNames.asStateFlow()

    fun setPosterNames(enabled: Boolean) {
        settings.putBoolean(KEY_POSTER_NAMES, enabled)
        _posterNames.value = enabled
    }

    private val _mediaSpecBadges = MutableStateFlow(settings.getBoolean(KEY_MEDIA_SPEC_BADGES, true))
    val mediaSpecBadges = _mediaSpecBadges.asStateFlow()

    fun setMediaSpecBadges(enabled: Boolean) {
        settings.putBoolean(KEY_MEDIA_SPEC_BADGES, enabled)
        _mediaSpecBadges.value = enabled
    }

    private val _posterRatingBadge = MutableStateFlow(settings.getBoolean(KEY_POSTER_RATING_BADGE, true))
    val posterRatingBadge: StateFlow<Boolean> = _posterRatingBadge.asStateFlow()

    fun setPosterRatingBadge(enabled: Boolean) {
        settings.putBoolean(KEY_POSTER_RATING_BADGE, enabled)
        _posterRatingBadge.value = enabled
    }

    private val _posterWatchedBadge = MutableStateFlow(settings.getBoolean(KEY_POSTER_WATCHED_BADGE, true))
    val posterWatchedBadge: StateFlow<Boolean> = _posterWatchedBadge.asStateFlow()

    fun setPosterWatchedBadge(enabled: Boolean) {
        settings.putBoolean(KEY_POSTER_WATCHED_BADGE, enabled)
        _posterWatchedBadge.value = enabled
    }

    private val _builtInBadgeStyle = MutableStateFlow(readBuiltInBadgeStyle())
    val builtInBadgeStyle: StateFlow<BuiltInBadgeStyle> = _builtInBadgeStyle.asStateFlow()

    fun setBuiltInBadgeStyle(style: BuiltInBadgeStyle) {
        settings.putString(KEY_BUILT_IN_BADGE_STYLE, style.key)
        _builtInBadgeStyle.value = style
    }

    private fun readBuiltInBadgeStyle(): BuiltInBadgeStyle {
        val stored = settings.getStringOrNull(KEY_BUILT_IN_BADGE_STYLE) ?: return BuiltInBadgeStyle.Colorful
        return BuiltInBadgeStyle.entries.firstOrNull {
            it.key.equals(stored, ignoreCase = true) || it.name.equals(stored, ignoreCase = true)
        } ?: BuiltInBadgeStyle.Colorful
    }

    private val _libraryCarousel = MutableStateFlow(settings.getBoolean(KEY_LIBRARY_CAROUSEL, true))
    val libraryCarousel: StateFlow<Boolean> = _libraryCarousel.asStateFlow()

    fun setLibraryCarousel(enabled: Boolean) {
        settings.putBoolean(KEY_LIBRARY_CAROUSEL, enabled)
        _libraryCarousel.value = enabled
    }

    // Whether the bottom bar gives the screen to reading: collapsed to one key while scrolling down a
    // root page, back on the way up. Off, the bar stays up everywhere it is shown.
    private val _navCollapseOnScroll = MutableStateFlow(settings.getBoolean(KEY_NAV_COLLAPSE_ON_SCROLL, true))
    val navCollapseOnScroll: StateFlow<Boolean> = _navCollapseOnScroll.asStateFlow()

    fun setNavCollapseOnScroll(enabled: Boolean) {
        settings.putBoolean(KEY_NAV_COLLAPSE_ON_SCROLL, enabled)
        _navCollapseOnScroll.value = enabled
    }

    // Playback and choreography are independent preferences.
    private val _splashAnimation = MutableStateFlow(settings.getBoolean(KEY_SPLASH_ANIMATION, true))
    val splashAnimation: StateFlow<Boolean> = _splashAnimation.asStateFlow()

    private val _customHomeVisible = MutableStateFlow(settings.getBoolean(KEY_CUSTOM_HOME, true))
    val customHomeVisible: StateFlow<Boolean> = _customHomeVisible.asStateFlow()

    fun setCustomHomeVisible(value: Boolean) {
        _customHomeVisible.value = value
        settings.putBoolean(KEY_CUSTOM_HOME, value)
    }

    private val _startupTab =
        MutableStateFlow(
            initialStartupTab(),
        )
    val startupTab: StateFlow<StartupTab> = _startupTab.asStateFlow()

    private fun initialStartupTab(): StartupTab {
        val saved = load(KEY_STARTUP_TAB, StartupTab.entries, StartupTab.Automatic)
        if (saved == StartupTab.Home) return StartupTab.Library
        // This marker belongs to the upgrade, not the current destination. Once migrated,
        // a visit to the custom page cannot silently turn Automatic into LastHome.
        val migrationKey = "appearance.startupChoiceMigrated"
        if (!settings.getBoolean(migrationKey, false)) {
            val upgraded = if (saved == StartupTab.Automatic && resumeCustomHome) StartupTab.LastHome else saved
            if (upgraded != saved) settings.putString(KEY_STARTUP_TAB, upgraded.name)
            settings.putBoolean(migrationKey, true)
            return upgraded
        }
        return saved
    }

    val resumeCustomHome: Boolean get() = settings.getBoolean(KEY_RESUME_CUSTOM_HOME, false)

    fun rememberHome(custom: Boolean) = settings.putBoolean(KEY_RESUME_CUSTOM_HOME, custom)

    var customHomePageId: String?
        get() = settings.getStringOrNull(KEY_CUSTOM_HOME_PAGE)
        set(value) {
            if (value ==
                null
            ) {
                settings.remove(KEY_CUSTOM_HOME_PAGE)
            } else {
                settings.putString(KEY_CUSTOM_HOME_PAGE, value)
            }
        }

    private val _glassStyle = MutableStateFlow(load(KEY_GLASS_STYLE, GlassStyle.entries, GlassStyle.Liquid))
    val glassStyle: StateFlow<GlassStyle> = _glassStyle.asStateFlow()

    private val _loadingAnimation =
        MutableStateFlow(load(KEY_LOADING_ANIMATION, LoadingAnimation.entries, LoadingAnimation.Orbit))
    val loadingAnimation: StateFlow<LoadingAnimation> = _loadingAnimation.asStateFlow()

    fun setLoadingAnimation(animation: LoadingAnimation) {
        settings.putString(KEY_LOADING_ANIMATION, animation.name)
        _loadingAnimation.value = animation
    }

    private val _playerTransition =
        MutableStateFlow(load(KEY_PLAYER_TRANSITION, PlayerTransitionStyle.entries, PlayerTransitionStyle.Turn))

    /** How the player opens from a page and closes back into it; 设置 → 外观 → 播放器进出场. */
    val playerTransition: StateFlow<PlayerTransitionStyle> = _playerTransition.asStateFlow()

    fun setPlayerTransition(style: PlayerTransitionStyle) {
        settings.putString(KEY_PLAYER_TRANSITION, style.name)
        _playerTransition.value = style
    }

    private val _motionTheme = MutableStateFlow(load(KEY_MOTION_THEME, MotionTheme.entries, MotionTheme.Classic))

    /** One choice for the whole motion language; see [MotionTheme]. 经典 leaves everything as it was. */
    val motionTheme: StateFlow<MotionTheme> = _motionTheme.asStateFlow()

    fun setMotionTheme(theme: MotionTheme) {
        settings.putString(KEY_MOTION_THEME, theme.name)
        _motionTheme.value = theme
    }

    private val _serverLayout = MutableStateFlow(load(KEY_SERVER_LAYOUT, ServerLayout.entries, ServerLayout.Grid))
    val serverLayout: StateFlow<ServerLayout> = _serverLayout.asStateFlow()

    private val _backgroundImage =
        MutableStateFlow(settings.getStringOrNull(KEY_BACKGROUND_IMAGE)?.takeIf(String::isNotBlank))
    val backgroundImage: StateFlow<String?> = _backgroundImage.asStateFlow()

    private val _backgroundDim =
        MutableStateFlow(
            normalizedBackgroundDim(settings.getFloat(KEY_BACKGROUND_DIM, DEFAULT_BACKGROUND_DIM)),
        )
    val backgroundDim: StateFlow<Float> = _backgroundDim.asStateFlow()

    private val _splashVariant =
        MutableStateFlow(load(KEY_SPLASH_VARIANT, SplashAnimation.selectable, SplashAnimation.One))
    val splashVariant: StateFlow<SplashAnimation> = _splashVariant.asStateFlow()

    fun setSplashVariant(variant: SplashAnimation) {
        val selected = variant.takeIf { it in SplashAnimation.selectable } ?: SplashAnimation.One
        settings.putString(KEY_SPLASH_VARIANT, selected.name)
        _splashVariant.value = selected
    }

    fun setEngine(engine: PlayerEngine) {
        if (!engine.available) return
        _engine.value = engine
        settings.putString(KEY_ENGINE, engine.name)
    }

    fun setDecoder(decoder: DecoderMode) {
        _decoder.value = decoder
        settings.putString(KEY_DECODER, decoder.name)
    }

    fun setAutoNext(enabled: Boolean) {
        _autoNext.value = enabled
        settings.putBoolean(KEY_AUTO_NEXT, enabled)
    }

    fun setMode(mode: ThemeMode) {
        _mode.value = mode
        settings.putString(KEY_MODE, mode.name)
    }

    fun setServerLayout(layout: ServerLayout) {
        _serverLayout.value = layout
        settings.putString(KEY_SERVER_LAYOUT, layout.name)
    }

    fun setGlassStyle(style: GlassStyle) {
        _glassStyle.value = style
        settings.putString(KEY_GLASS_STYLE, style.name)
    }

    fun setBackgroundImage(uri: String?) {
        val normalized = uri?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_BACKGROUND_URI_CHARS }
        _backgroundImage.value = normalized
        if (normalized == null) {
            settings.remove(KEY_BACKGROUND_IMAGE)
        } else {
            settings.putString(KEY_BACKGROUND_IMAGE, normalized)
        }
    }

    fun setBackgroundDim(value: Float) {
        val clamped = normalizedBackgroundDim(value)
        _backgroundDim.value = clamped
        settings.putFloat(KEY_BACKGROUND_DIM, clamped)
    }

    fun setReduceTransparency(enabled: Boolean) {
        _reduceTransparency.value = enabled
        settings.putBoolean(KEY_REDUCE_TRANSPARENCY, enabled)
    }

    fun setLargeText(enabled: Boolean) {
        _largeText.value = enabled
        settings.putBoolean(KEY_LARGE_TEXT, enabled)
    }

    fun setReduceMotion(enabled: Boolean) {
        _reduceMotion.value = enabled
        settings.putBoolean(KEY_REDUCE_MOTION, enabled)
    }

    fun setSplashAnimation(enabled: Boolean) {
        _splashAnimation.value = enabled
        settings.putBoolean(KEY_SPLASH_ANIMATION, enabled)
    }

    fun setStartupTab(tab: StartupTab) {
        val selected = if (tab == StartupTab.Home) StartupTab.Library else tab
        _startupTab.value = selected
        settings.putString(KEY_STARTUP_TAB, selected.name)
        if (selected != StartupTab.LastHome) rememberHome(false)
    }

    private fun <T : Enum<T>> load(
        key: String,
        values: List<T>,
        fallback: T,
    ): T {
        val stored = settings.getStringOrNull(key) ?: return fallback
        return values.firstOrNull { it.name == stored } ?: fallback
    }
}

private fun normalizedBackgroundDim(value: Float): Float =
    if (value.isFinite()) value.coerceIn(MIN_BACKGROUND_DIM, 1f) else DEFAULT_BACKGROUND_DIM
