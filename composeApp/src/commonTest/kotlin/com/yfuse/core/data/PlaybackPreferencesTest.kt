package com.yfuse.core.data

import com.russhwolf.settings.MapSettings
import com.yfuse.core.model.PlayerEngine
import com.yfuse.core.playback.PlaybackEngineSelection
import com.yfuse.core.playback.PlaybackFailureRecord
import com.yfuse.core.playback.PlaybackOptimizationMode
import com.yfuse.core.playback.PlaybackPerformanceRecord
import com.yfuse.core2.strategy.YP7Preference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackPreferencesTest {
    @Test
    fun p7PreferenceDefaultsToAutoAndSurvivesRestart() {
        val settings = MapSettings()
        assertEquals(YP7Preference.Automatic, PlaybackPreferences(settings).p7Preference.value)
        for (value in YP7Preference.entries) {
            PlaybackPreferences(settings).setP7Preference(value)
            assertEquals(value, PlaybackPreferences(settings).p7Preference.value)
        }
    }

    @Test
    fun forward_cache_defaults_to_four_gibibytes_and_preserves_explicit_smaller_or_disabled_limits() {
        val settings = MapSettings()
        val preferences = PlaybackPreferences(settings)
        assertEquals(4L * 1024L * 1024L * 1024L, preferences.videoCacheSize.value.bytes)
        assertEquals(YCoreBufferDuration.Auto, preferences.yCoreBufferDuration.value)
        preferences.setVideoCacheSize(VideoCacheSize.Medium)
        assertEquals(VideoCacheSize.Medium, PlaybackPreferences(settings).videoCacheSize.value)
        preferences.setVideoCacheSize(VideoCacheSize.Off)
        assertEquals(VideoCacheSize.Off, PlaybackPreferences(settings).videoCacheSize.value)
        preferences.setVideoCacheSize(VideoCacheSize.Maximum)
        assertEquals(VideoCacheSize.Maximum, PlaybackPreferences(settings).videoCacheSize.value)
    }

    @Test
    fun anime4k_is_opt_in_and_survives_restart() {
        val settings = MapSettings()
        val preferences = PlaybackPreferences(settings)
        assertEquals(Anime4KMode.Off, preferences.anime4KMode.value)
        preferences.setAnime4KMode(Anime4KMode.Balanced)
        assertEquals(Anime4KMode.Balanced, PlaybackPreferences(settings).anime4KMode.value)
        settings.putString("playback.anime4k", "unknown_future_value")
        assertEquals(Anime4KMode.Off, PlaybackPreferences(settings).anime4KMode.value)
    }

    @Test
    fun gesture_settings_default_to_the_old_behaviour_and_survive_restart() {
        val settings = MapSettings()
        val preferences = PlaybackPreferences(settings)
        assertEquals(PlayerGestureSettings(), preferences.gestureSettings.value)
        assertEquals(10_000L, preferences.gestureSettings.value.doubleTapSeekMs)

        preferences.setGestureSettings(
            PlayerGestureSettings(
                doubleTapSeekSeconds = 30,
                centerHoldSpeedBoost = false,
                swapBrightnessVolume = true,
            ),
        )

        val restored = PlaybackPreferences(settings).gestureSettings.value
        assertEquals(30, restored.doubleTapSeekSeconds)
        assertFalse(restored.centerHoldSpeedBoost)
        assertTrue(restored.swapBrightnessVolume)
        settings.putInt("player.gesture.doubleTapSeekSeconds", 7)
        assertEquals(10, PlaybackPreferences(settings).gestureSettings.value.doubleTapSeekSeconds)
    }

    @Test
    fun double_tap_and_unlock_choices_survive_restart() {
        val settings = MapSettings()
        PlaybackPreferences(settings).setGestureSettings(
            PlayerGestureSettings(
                doubleTapPausesAnywhere = true,
                unlockByLongPress = true,
            ),
        )

        val restored = PlaybackPreferences(settings).gestureSettings.value
        assertTrue(restored.doubleTapPausesAnywhere)
        assertTrue(restored.unlockByLongPress)
    }

    @Test
    fun source_preheat_defaults_to_wifi_and_mobile_and_survives_restart() {
        val settings = MapSettings()
        val preferences = PlaybackPreferences(settings)
        assertEquals(SourcePreheatMode.WifiAndMobile, preferences.sourcePreheat.value)

        preferences.setSourcePreheat(SourcePreheatMode.WifiOnly)

        assertEquals(SourcePreheatMode.WifiOnly, PlaybackPreferences(settings).sourcePreheat.value)
        settings.putString("player.sourcePreheat", "unknown_future_value")
        assertEquals(SourcePreheatMode.WifiAndMobile, PlaybackPreferences(settings).sourcePreheat.value)
    }

    @Test
    fun ambient_light_defaults_on_and_persists_off() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)

        assertTrue(first.ambientLight.value)
        first.setAmbientLight(false)

        assertFalse(PlaybackPreferences(settings).ambientLight.value)
    }

    @Test
    fun smart_source_defaults_on_and_persists_off() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)

        assertTrue(first.smartCrossServerSource.value)
        first.setSmartCrossServerSource(false)

        assertFalse(PlaybackPreferences(settings).smartCrossServerSource.value)
    }

    @Test
    fun detail_theme_song_defaults_off_and_persists_on() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)

        assertFalse(first.detailThemeSong.value)
        first.setDetailThemeSong(true)

        assertTrue(PlaybackPreferences(settings).detailThemeSong.value)
    }

    @Test
    fun background_audio_defaults_off_and_persists_on() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)

        assertFalse(first.backgroundAudio.value)
        first.setBackgroundAudio(true)

        assertTrue(PlaybackPreferences(settings).backgroundAudio.value)
    }

    @Test
    fun playback_output_preferences_default_off_and_persist() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)

        assertEquals(PlaybackFrameRateMatch.Disabled, first.frameRateMatch.value)
        assertEquals(PlaybackAudioPassthrough.Disabled, first.audioPassthrough.value)

        first.setFrameRateMatch(PlaybackFrameRateMatch.Always)
        first.setAudioPassthrough(PlaybackAudioPassthrough.Compatible)

        val restored = PlaybackPreferences(settings)
        assertEquals(PlaybackFrameRateMatch.Always, restored.frameRateMatch.value)
        assertEquals(PlaybackAudioPassthrough.Compatible, restored.audioPassthrough.value)
    }

    @Test
    fun ycore_buffer_duration_defaults_to_auto_and_persists() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)

        assertEquals(YCoreBufferDuration.Auto, first.yCoreBufferDuration.value)
        first.setYCoreBufferDuration(YCoreBufferDuration.Seconds30)

        assertEquals(
            YCoreBufferDuration.Seconds30,
            PlaybackPreferences(settings).yCoreBufferDuration.value,
        )
    }

    @Test
    fun media_version_preference_defaults_to_hdr_and_persists() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)

        assertEquals(MediaVersionPreference.HdrFirst, first.mediaVersionPreference.value)
        first.setMediaVersionPreference(MediaVersionPreference.DolbyVisionFirst)

        assertEquals(
            MediaVersionPreference.DolbyVisionFirst,
            PlaybackPreferences(settings).mediaVersionPreference.value,
        )
    }

    @Test
    fun ycore_optimization_mode_defaults_balanced_and_persists() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)

        assertEquals(PlaybackOptimizationMode.Balanced, first.optimizationMode.value)
        first.setOptimizationMode(PlaybackOptimizationMode.PowerSaver)

        assertEquals(
            PlaybackOptimizationMode.PowerSaver,
            PlaybackPreferences(settings).optimizationMode.value,
        )
    }

    @Test
    fun ycore_engine_selection_defaults_to_auto_and_persists_a_lock() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)

        assertEquals(PlaybackEngineSelection.Auto, first.engineSelection.value)
        first.setEngineSelection(PlaybackEngineSelection.LockYCore)

        assertEquals(
            PlaybackEngineSelection.LockYCore,
            PlaybackPreferences(settings).engineSelection.value,
        )
    }

    @Test
    fun retired_engine_locks_migrate_and_persist_as_ycore() {
        listOf("LockExo", "LockMpv", "LockMdk").forEach { old ->
            val settings = MapSettings().apply { putString("player.ycore.engineSelection", old) }
            assertEquals(PlaybackEngineSelection.LockYCore, PlaybackPreferences(settings).engineSelection.value)
            assertEquals("LockYCore", settings.getStringOrNull("player.ycore.engineSelection"))
            assertEquals(PlaybackEngineSelection.LockYCore, PlaybackPreferences(settings).engineSelection.value)
        }
    }

    @Test
    fun unknown_engine_lock_becomes_auto_without_opting_into_senplayer() {
        val settings = MapSettings().apply { putString("player.ycore.engineSelection", "FutureEngine") }
        assertEquals(PlaybackEngineSelection.Auto, PlaybackPreferences(settings).engineSelection.value)
        assertEquals("Auto", settings.getStringOrNull("player.ycore.engineSelection"))
    }

    @Test
    fun ycore_is_always_native_even_after_retired_switch_opt_out() {
        val settings =
            MapSettings().apply {
                putBoolean("player.ycore2.trialEnabled", false)
                putBoolean("player.ycore2.nativeOnlyEnabled", false)
            }
        val preferences = PlaybackPreferences(settings)
        preferences.setCore2TrialEnabled(false)
        preferences.setCore2NativeOnlyEnabled(false)
        preferences.setEngineSelection(PlaybackEngineSelection.LockYCore)
        val restored = PlaybackPreferences(settings)
        assertTrue(restored.core2TrialEnabled.value)
        assertTrue(restored.core2NativeOnlyEnabled.value)
        assertTrue(settings.getBoolean("player.ycore2.trialEnabled", false))
        assertTrue(settings.getBoolean("player.ycore2.nativeOnlyEnabled", false))
    }

    @Test
    fun ycore_device_quirks_are_bounded_and_persist_without_media_identity() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)
        val records =
            List(MAX_PLAYBACK_FAILURE_RECORDS + 1) { index ->
                PlaybackFailureRecord(
                    signature = "MKV|HEVC|$index",
                    engine = PlayerEngine.YCore,
                    count = 2,
                    lastFailureEpochMs = 1_000L + index,
                )
            }

        first.storePlaybackFailureRecords(records)
        val restored = PlaybackPreferences(settings).playbackFailureRecords()

        assertEquals(MAX_PLAYBACK_FAILURE_RECORDS, restored.size)
        assertEquals("MKV|HEVC|1", restored.first().signature)
        assertEquals("MKV|HEVC|$MAX_PLAYBACK_FAILURE_RECORDS", restored.last().signature)
        assertTrue(restored.none { it.signature.contains("http", ignoreCase = true) })
    }

    @Test
    fun ycore_performance_baselines_are_bounded_and_private() {
        val settings = MapSettings()
        val first = PlaybackPreferences(settings)
        val records =
            List(MAX_PLAYBACK_PERFORMANCE_RECORDS + 1) { index ->
                PlaybackPerformanceRecord(
                    signature = "MKV|HEVC|$index",
                    engine = PlayerEngine.YCore,
                    sessions = 3,
                    averageStartupMs = 1_200L,
                    averageRebufferEventsPerMinute = 0.5f,
                    averageDroppedFramesPerMinute = 1f,
                    lastObservedEpochMs = 1_000L + index,
                )
            }

        first.storePlaybackPerformanceRecords(records)
        val restored = PlaybackPreferences(settings).playbackPerformanceRecords()

        assertEquals(MAX_PLAYBACK_PERFORMANCE_RECORDS, restored.size)
        assertEquals("MKV|HEVC|1", restored.first().signature)
        assertTrue(restored.none { it.signature.contains("http", ignoreCase = true) })
    }

    @Test
    fun series_playback_is_server_scoped_persistent_and_normalized() {
        val settings = MapSettings()
        val preferences = PlaybackPreferences(settings)
        preferences.updateSeriesPlayback("server-a", "series-1") {
            SeriesPlaybackPreference(
                audio = RememberedPlaybackTrack(" zho ", " 国语 ", " eac3 "),
                primarySubtitlesOff = false,
                primarySubtitle = RememberedPlaybackTrack("zho", "简体", "srt"),
                secondarySubtitle = RememberedPlaybackTrack("eng", "English", "ass"),
                audioDelayMs = 25_000L,
                audioEnhancement = "Unknown",
                subtitleOffsetMs = 90_000L,
                subtitleScale = 4f,
                subtitleBrightness = 0.1f,
                subtitlePosition = 0.1f,
                subtitleStylePreset = "Unknown",
                subtitleTextColorArgb = -1L,
                subtitleBackgroundColorArgb = 0x1FFFFFFFFL,
                subtitleOutlineColorArgb = -2L,
                subtitleOutlineWidth = 99f,
                speed = 8f,
                aspectMode = "not-a-mode",
            )
        }

        val restored = PlaybackPreferences(settings).rememberedSeriesPlayback("server-a", "series-1")
        assertEquals(RememberedPlaybackTrack("zho", "国语", "eac3"), restored?.audio)
        assertEquals(10_000L, restored?.audioDelayMs)
        assertEquals("Off", restored?.audioEnhancement)
        assertEquals(60_000L, restored?.subtitleOffsetMs)
        assertEquals(1.8f, restored?.subtitleScale)
        assertEquals(0.35f, restored?.subtitleBrightness)
        assertEquals(0.60f, restored?.subtitlePosition)
        assertEquals("Standard", restored?.subtitleStylePreset)
        assertEquals(0xFFFFFFFFL, restored?.subtitleTextColorArgb)
        assertEquals(0xFFFFFFFFL, restored?.subtitleBackgroundColorArgb)
        assertEquals(0xFFFFFFFEL, restored?.subtitleOutlineColorArgb)
        assertEquals(6f, restored?.subtitleOutlineWidth)
        assertEquals(4f, restored?.speed)
        assertEquals("Fit", restored?.aspectMode)
        assertNull(PlaybackPreferences(settings).rememberedSeriesPlayback("server-b", "series-1"))
        assertNull(PlaybackPreferences(settings).rememberedSeriesPlayback("server-a", ""))
    }

    @Test
    fun a_film_keeps_its_choices_under_its_own_id_and_never_leaks_into_a_series() {
        val settings = MapSettings()
        val preferences = PlaybackPreferences(settings)

        preferences.updateSeriesPlayback("server-a", seriesId = null, itemId = "film-7") { current ->
            current.copy(audioDelayMs = 250L)
        }

        assertEquals(250L, preferences.rememberedSeriesPlayback("server-a", null, "film-7")?.audioDelayMs)
        assertNull(preferences.rememberedSeriesPlayback("server-a", "film-7"))
        assertNull(preferences.rememberedSeriesPlayback("server-a", null, null))
    }

    @Test
    fun series_playback_memory_is_bounded_and_evicts_the_oldest_choice() {
        val preferences = PlaybackPreferences(MapSettings())
        repeat(MAX_SERIES_PLAYBACK_PREFERENCES + 1) { index ->
            preferences.updateSeriesPlayback("server", "series-$index") { current ->
                current.copy(speed = 1f + index / 100f)
            }
        }

        assertEquals(MAX_SERIES_PLAYBACK_PREFERENCES, preferences.rememberedSeriesPlaybackCount())
        assertNull(preferences.rememberedSeriesPlayback("server", "series-0"))
        assertEquals(
            1f + MAX_SERIES_PLAYBACK_PREFERENCES / 100f,
            preferences
                .rememberedSeriesPlayback("server", "series-$MAX_SERIES_PLAYBACK_PREFERENCES")
                ?.speed,
        )
    }
}
