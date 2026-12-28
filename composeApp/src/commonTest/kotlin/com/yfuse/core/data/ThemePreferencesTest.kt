package com.yfuse.core.data

import com.russhwolf.settings.MapSettings
import com.yfuse.core.designsystem.LoadingAnimation
import com.yfuse.core.designsystem.ParticleLight
import com.yfuse.core.designsystem.ThemeMode
import com.yfuse.core.model.BuiltInBadgeStyle
import com.yfuse.core.model.DecoderMode
import com.yfuse.core.model.PlayerEngine
import com.yfuse.core.model.ServerLayout
import com.yfuse.core.model.StartupTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemePreferencesTest {
    @Test
    fun glassSettingsPersistAndResetWithoutChangingAccessibility() {
        val settings = MapSettings()
        val prefs = ThemePreferences(settings)
        prefs.setGlassBlur(99)
        prefs.setGlassDensity(-1)
        prefs.setGlassFlow(false)
        prefs.setGlassEconomy(true)
        prefs.setReduceMotion(true)
        prefs.setReduceTransparency(true)
        val restored = ThemePreferences(settings)
        assertEquals(2, restored.glassBlur.value)
        assertEquals(0, restored.glassDensity.value)
        assertFalse(restored.glassFlow.value)
        assertTrue(restored.glassEconomy.value)
        restored.resetGlass()
        val reset = ThemePreferences(settings)
        assertEquals(1, reset.glassBlur.value)
        assertEquals(1, reset.glassDensity.value)
        assertTrue(reset.glassFlow.value)
        assertFalse(reset.glassEconomy.value)
        assertTrue(reset.reduceMotion.value)
        assertTrue(reset.reduceTransparency.value)
    }

    @Test
    fun old_custom_home_is_honoured_once_and_never_overrides_a_fixed_destination() {
        val settings = MapSettings().apply { putBoolean("appearance.resumeCustomHome", true) }
        val migrated = ThemePreferences(settings)
        assertEquals(StartupTab.LastHome, migrated.startupTab.value)
        migrated.setStartupTab(StartupTab.Automatic)
        migrated.rememberHome(true)
        assertEquals(StartupTab.Automatic, ThemePreferences(settings).startupTab.value)
        val fixed =
            MapSettings().apply {
                putString("appearance.startupTab", "Servers")
                putBoolean("appearance.resumeCustomHome", true)
            }
        assertEquals(StartupTab.Servers, ThemePreferences(fixed).startupTab.value)
    }

    @Test
    fun retired_engines_migrate_to_real_ycore_and_rewrite_storage() {
        listOf("Exo", "Mpv", "Mdk", "Unknown").forEach { old ->
            val settings = MapSettings().apply { putString("player.engine", old) }
            assertEquals(PlayerEngine.YCore, ThemePreferences(settings).engine.value)
            assertEquals("YCore", settings.getStringOrNull("player.engine"))
            assertEquals(PlayerEngine.YCore, ThemePreferences(settings).engine.value)
        }
        assertEquals(PlayerEngine.YCore, ThemePreferences(MapSettings()).engine.value)
    }

    @Test
    fun legacy_home_startup_preference_migrates_to_library() {
        val settings = MapSettings().apply { putString("appearance.startupTab", "Home") }
        assertEquals(StartupTab.Library, ThemePreferences(settings).startupTab.value)
        assertFalse(StartupTab.Home in StartupTab.selectable)
    }

    @Test
    fun all_loading_choices_survive_restart_without_changing_accessibility() {
        val settings = MapSettings()
        val preferences = ThemePreferences(settings)
        assertEquals(LoadingAnimation.Orbit, preferences.loadingAnimation.value)
        preferences.setReduceMotion(true)
        LoadingAnimation.entries.forEach { animation ->
            preferences.setLoadingAnimation(animation)
            assertEquals(animation, preferences.loadingAnimation.value)
            val restored = ThemePreferences(settings)
            assertEquals(animation, restored.loadingAnimation.value)
            assertTrue(restored.reduceMotion.value)
        }
    }

    @Test
    fun unknown_loading_choice_falls_back_and_can_be_replaced() {
        val settings = MapSettings()
        settings.putString("appearance.loadingAnimation", "UnknownFutureStyle")
        val preferences = ThemePreferences(settings)
        assertEquals(LoadingAnimation.Orbit, preferences.loadingAnimation.value)
        preferences.setLoadingAnimation(LoadingAnimation.BeadRelay)
        assertEquals(LoadingAnimation.BeadRelay, ThemePreferences(settings).loadingAnimation.value)
    }

    @Test
    fun library_carousel_defaults_to_original_layout_and_remembers_explicit_choice() {
        val settings = MapSettings()
        // The former compact-mode default must not silently hide the restored carousel.
        settings.putBoolean("appearance.compactLibrary", true)
        val original = ThemePreferences(settings)
        assertTrue(original.libraryCarousel.value)
        original.setLibraryCarousel(false)
        val restored = ThemePreferences(settings)
        assertFalse(restored.libraryCarousel.value)
        assertTrue(restored.splashAnimation.value)
        restored.setLibraryCarousel(true)
        assertTrue(ThemePreferences(settings).libraryCarousel.value)
    }

    @Test
    fun the_bottom_bar_collapses_under_a_scroll_until_turned_off_and_remembers_it() {
        val settings = MapSettings()
        val original = ThemePreferences(settings)
        assertTrue(original.navCollapseOnScroll.value)
        original.setNavCollapseOnScroll(false)
        val restored = ThemePreferences(settings)
        assertFalse(restored.navCollapseOnScroll.value)
        // Its own switch: turning it off leaves the navigation motion alone.
        assertTrue(restored.pulseSweep.value)
        restored.setNavCollapseOnScroll(true)
        assertTrue(ThemePreferences(settings).navCollapseOnScroll.value)
    }

    @Test
    fun pulse_sweep_can_be_disabled_and_restored_independently_of_reduced_motion() {
        val settings = MapSettings()
        val original = ThemePreferences(settings)
        assertTrue(original.pulseSweep.value)
        original.setPulseSweep(false)
        val restored = ThemePreferences(settings)
        assertFalse(restored.pulseSweep.value)
        assertFalse(restored.reduceMotion.value)
        restored.setReduceMotion(true)
        restored.setPulseSweep(true)
        val enabledAgain = ThemePreferences(settings)
        assertTrue(enabledAgain.pulseSweep.value)
        assertTrue(enabledAgain.reduceMotion.value)
    }

    @Test
    fun theme_defaults_to_dark_and_particle_light_keeps_its_level() {
        val settings = MapSettings()
        val original = ThemePreferences(settings)
        assertEquals(ThemeMode.Dark, original.mode.value)
        assertEquals(ParticleLight.Gentle, original.particleLight.value)
        original.setParticleLight(ParticleLight.Off)
        assertEquals(ParticleLight.Off, ThemePreferences(settings).particleLight.value)
    }

    @Test
    fun retired_variant_keys_are_scrubbed() {
        val settings = MapSettings()
        settings.putString("appearance.particleStyle", "Flow")
        settings.putString("appearance.splashVariant.v2", "CloudWell")
        // 弹窗动画 and 玻璃材质 are gone; what an older build wrote must not linger.
        settings.putBoolean("appearance.dialogAnimationLab", true)
        settings.putString("appearance.dialogAnimation", "Hologram")
        settings.putString("appearance.glassMaterial.light", "v4{}")
        settings.putString("appearance.glassMaterial.dark", "v4{}")
        val prefs = ThemePreferences(settings)
        assertNull(settings.getStringOrNull("appearance.particleStyle"))
        assertNull(settings.getStringOrNull("appearance.splashVariant.v2"))
        assertNull(settings.getStringOrNull("appearance.dialogAnimation"))
        assertNull(settings.getStringOrNull("appearance.glassMaterial.light"))
        assertNull(settings.getStringOrNull("appearance.glassMaterial.dark"))
        assertFalse(settings.hasKey("appearance.dialogAnimationLab"))
        assertEquals(ThemeMode.Dark, prefs.mode.value)
    }

    @Test
    fun player_preferences_survive_recreation() {
        val settings = MapSettings()
        ThemePreferences(settings).apply {
            setEngine(PlayerEngine.YCore)
            setDecoder(DecoderMode.Software)
            setAutoNext(false)
            setMode(ThemeMode.System)
            setReduceTransparency(true)
            setLargeText(true)
            setReduceMotion(true)
            setSplashAnimation(false)
            setServerLayout(ServerLayout.List)
        }

        val restored = ThemePreferences(settings)

        assertEquals(PlayerEngine.YCore, restored.engine.value)
        assertEquals(DecoderMode.Software, restored.decoder.value)
        assertFalse(restored.autoNext.value)
        assertEquals(ThemeMode.System, restored.mode.value)
        assertTrue(restored.reduceTransparency.value)
        assertTrue(restored.largeText.value)
        assertTrue(restored.reduceMotion.value)
        assertFalse(restored.splashAnimation.value)
        assertEquals(ServerLayout.List, restored.serverLayout.value)
    }

    @Test
    fun poster_badge_preferences_default_true_and_persist_under_expected_keys() {
        val settings = MapSettings()
        val prefs = ThemePreferences(settings)

        assertTrue(prefs.posterRatingBadge.value)
        assertTrue(prefs.posterWatchedBadge.value)

        prefs.setPosterRatingBadge(false)
        prefs.setPosterWatchedBadge(false)

        assertFalse(prefs.posterRatingBadge.value)
        assertFalse(prefs.posterWatchedBadge.value)
        assertEquals(false, settings.getBooleanOrNull("appearance.posterRatingBadge"))
        assertEquals(false, settings.getBooleanOrNull("appearance.posterWatchedBadge"))

        val restored = ThemePreferences(settings)
        assertFalse(restored.posterRatingBadge.value)
        assertFalse(restored.posterWatchedBadge.value)
    }

    @Test
    fun built_in_badge_style_defaults_to_colorful_and_persists_under_expected_key() {
        val settings = MapSettings()
        val prefs = ThemePreferences(settings)

        assertEquals(BuiltInBadgeStyle.Colorful, prefs.builtInBadgeStyle.value)

        prefs.setBuiltInBadgeStyle(BuiltInBadgeStyle.Monochrome)
        assertEquals(BuiltInBadgeStyle.Monochrome, prefs.builtInBadgeStyle.value)
        assertEquals("monochrome", settings.getStringOrNull("appearance.builtInBadgeStyle"))
        assertEquals(BuiltInBadgeStyle.Monochrome, ThemePreferences(settings).builtInBadgeStyle.value)

        prefs.setBuiltInBadgeStyle(BuiltInBadgeStyle.Colorful)
        assertEquals("colorful", settings.getStringOrNull("appearance.builtInBadgeStyle"))
        assertEquals(BuiltInBadgeStyle.Colorful, ThemePreferences(settings).builtInBadgeStyle.value)

        settings.putString("appearance.builtInBadgeStyle", "unknown-value")
        assertEquals(BuiltInBadgeStyle.Colorful, ThemePreferences(settings).builtInBadgeStyle.value)
    }
}
