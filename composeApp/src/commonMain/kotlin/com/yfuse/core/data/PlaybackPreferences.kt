package com.yfuse.core.data

import com.russhwolf.settings.Settings
import com.yfuse.core.model.PlayerEngine
import com.yfuse.core.model.ShortDramaMode
import com.yfuse.core.playback.AudioEnhancementMode
import com.yfuse.core.playback.PlaybackEngineSelection
import com.yfuse.core.playback.PlaybackFailureRecord
import com.yfuse.core.playback.PlaybackOptimizationMode
import com.yfuse.core.playback.PlaybackPerformanceRecord
import com.yfuse.core2.strategy.YP7Preference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** SDR anime processing; Off keeps the original direct output. */
enum class Anime4KMode(
    val label: String,
    val scale: Float,
) {
    Off("关闭", 1f),
    Light("轻量", 1f),
    Balanced("均衡", 1.5f),
    Quality("高质量", 2f),
}

/** Amount of on-device storage available to the streaming video cache. */
enum class VideoCacheSize(
    val label: String,
    val bytes: Long,
) {
    Off("关闭", 0L),
    Small("256 MB", 256L * 1024L * 1024L),
    Medium("512 MB", 512L * 1024L * 1024L),
    Large("1 GB", 1024L * 1024L * 1024L),
    ExtraLarge("2 GB", 2L * 1024L * 1024L * 1024L),
    Maximum("4 GB", 4L * 1024L * 1024L * 1024L),
}

/** What the phone player does with an upright picture — a 短剧 shot 9:16. */
enum class PortraitVideoOrientation(
    val label: String,
    val description: String,
) {
    Auto("自动竖屏", "竖屏拍摄的视频（如短剧）竖着全屏播放，横屏视频仍横屏"),
    Landscape("始终横屏", "所有视频都横屏播放，竖屏视频两侧留黑边；播放器里设为「短剧」的剧仍竖屏"),
}

/**
 * Whether the detail page prepares the selected title before 播放 is pressed: the container probe,
 * the seek to the start position and its first sample. Playback adopts that work instead of
 * repeating it, which removes 2-7 s from a remote start. System Data Saver and power saving always
 * skip it; the next-episode warmup is a separate, Wi-Fi-only behavior.
 */
enum class SourcePreheatMode(
    val label: String,
    val description: String,
) {
    Off("关闭", "点击播放后才开始读取片源"),
    WifiOnly("仅 Wi-Fi", "移动网络下不预读，起播时多出片源探测时间"),
    WifiAndMobile("Wi-Fi 和移动网络", "移动网络下停留约 1.5 秒后预读片头与索引，每部通常 2–6 MB"),
}

/** Forward cache target, independent of startup/rebuffer gates and bounded by disk capacity. */
enum class YCoreBufferDuration(
    val label: String,
    val targetDurationUs: Long?,
) {
    Auto("自动", null),
    Seconds3("3 秒", 3_000_000L),
    Seconds6("6 秒", 6_000_000L),
    Seconds10("10 秒", 10_000_000L),
    Seconds15("15 秒", 15_000_000L),
    Seconds30("30 秒", 30_000_000L),
    Minutes1("1 分钟", 60_000_000L),
    Minutes2("2 分钟", 120_000_000L),
    Minutes5("5 分钟", 300_000_000L),
}

/** Persisted display refresh-rate intent; backend support is resolved by the player feature. */
enum class PlaybackFrameRateMatch(
    val storageValue: String,
) {
    Disabled("off"),
    SeamlessOnly("seamless_only"),
    Always("always"),
    ;

    companion object {
        fun fromStorage(value: String?): PlaybackFrameRateMatch =
            entries.firstOrNull { it.storageValue == value } ?: Disabled
    }
}

/** Persisted encoded-audio intent. Compatible never means forcing an unsupported route. */
enum class PlaybackAudioPassthrough(
    val storageValue: String,
) {
    Disabled("off"),
    Compatible("compatible"),
    ;

    companion object {
        fun fromStorage(value: String?): PlaybackAudioPassthrough =
            entries.firstOrNull { it.storageValue == value } ?: Disabled
    }
}

/** Engine-independent track identity; numeric track ids change between files and backends. */
@Serializable
data class RememberedPlaybackTrack(
    val language: String? = null,
    val label: String = "",
    val codec: String? = null,
    /** Position among same-language tracks when chosen; disambiguates identical labels. */
    val languageOrdinal: Int? = null,
)

/** Per-series enthusiast controls, isolated by server and bounded in [PlaybackPreferences]. */
@Serializable
data class SeriesPlaybackPreference(
    val audio: RememberedPlaybackTrack? = null,
    /** Null means no remembered choice, true means explicitly off, false means [primarySubtitle]. */
    val primarySubtitlesOff: Boolean? = null,
    val primarySubtitle: RememberedPlaybackTrack? = null,
    val secondarySubtitle: RememberedPlaybackTrack? = null,
    val audioDelayMs: Long = 0L,
    val audioEnhancement: String = AudioEnhancementMode.Off.name,
    val subtitleOffsetMs: Long = 0L,
    val subtitleScale: Float = 1f,
    val secondarySubtitleScale: Float = 1f,
    val secondarySubtitleOffsetMs: Long = 0L,
    val subtitleBrightness: Float = 1f,
    val subtitlePosition: Float = 0.92f,
    val subtitlePreferBlackBars: Boolean = true,
    val subtitleStylePreset: String = "Standard",
    val subtitleTextColorArgb: Long = 0xFFFFFFFFL,
    val subtitleBackgroundColorArgb: Long = 0x00000000L,
    val subtitleOutlineColorArgb: Long = 0xFF000000L,
    val subtitleOutlineWidth: Float = 2f,
    val speed: Float = 1f,
    val aspectMode: String = "Fit",
    /** [com.yfuse.core.model.ShortDramaMode] by name: whether this series plays as a 短剧. */
    val shortDrama: String = "Auto",
)

@Serializable
private data class StoredSeriesPlaybackPreference(
    val serverId: String,
    val seriesId: String,
    val value: SeriesPlaybackPreference,
)

@Serializable
private data class StoredPlaybackFailureRecord(
    val signature: String,
    val engine: String,
    val count: Int,
    val lastFailureEpochMs: Long,
)

@Serializable
private data class StoredPlaybackPerformanceRecord(
    val signature: String,
    val engine: String,
    val sessions: Int,
    val averageStartupMs: Long,
    val averageRebufferEventsPerMinute: Float,
    val averageDroppedFramesPerMinute: Float,
    val lastObservedEpochMs: Long,
)

/** Playback settings that are independent from appearance and decoder selection. */
class PlaybackPreferences(
    private val settings: Settings,
) {
    private val _anime4KMode = MutableStateFlow(enumSetting("playback.anime4k", Anime4KMode.Off))
    val anime4KMode: StateFlow<Anime4KMode> = _anime4KMode.asStateFlow()

    fun setAnime4KMode(mode: Anime4KMode) {
        settings.putString("playback.anime4k", mode.name)
        _anime4KMode.value = mode
    }

    val bookmarks by lazy { PlaybackBookmarks(settings) }

    fun bookmarksFor(namespace: String) =
        PlaybackBookmarks(
            com.yfuse.core.personal
                .PersonalScopedSettings(settings) { namespace },
        )

    private val seriesLock = Any()
    private val json = Json { ignoreUnknownKeys = true }
    private val _videoCacheSize =
        MutableStateFlow(
            settings
                .getStringOrNull(KEY_VIDEO_CACHE_SIZE)
                ?.let { stored -> VideoCacheSize.entries.firstOrNull { it.name == stored } }
                ?: VideoCacheSize.Maximum,
        )
    val videoCacheSize: StateFlow<VideoCacheSize> = _videoCacheSize.asStateFlow()

    fun setVideoCacheSize(size: VideoCacheSize) {
        _videoCacheSize.value = size
        settings.putString(KEY_VIDEO_CACHE_SIZE, size.name)
    }

    private val _portraitVideoOrientation =
        MutableStateFlow(enumSetting(KEY_PORTRAIT_VIDEO_ORIENTATION, PortraitVideoOrientation.Auto))
    val portraitVideoOrientation: StateFlow<PortraitVideoOrientation> = _portraitVideoOrientation.asStateFlow()

    fun setPortraitVideoOrientation(mode: PortraitVideoOrientation) {
        _portraitVideoOrientation.value = mode
        settings.putString(KEY_PORTRAIT_VIDEO_ORIENTATION, mode.name)
    }

    /**
     * 默认倍速: what a title starts at where its series has kept no speed of its own — every film,
     * and a series' first episode. A 短剧 viewer who watches everything at 1.5× set it per series.
     */
    private val _defaultSpeed =
        MutableStateFlow(normalizedDefaultSpeed(settings.getFloat(KEY_DEFAULT_SPEED, 1f)))
    val defaultSpeed: StateFlow<Float> = _defaultSpeed.asStateFlow()

    fun setDefaultSpeed(speed: Float) {
        val bounded = normalizedDefaultSpeed(speed)
        _defaultSpeed.value = bounded
        settings.putFloat(KEY_DEFAULT_SPEED, bounded)
    }

    private fun normalizedDefaultSpeed(value: Float): Float =
        if (value.isFinite()) value.coerceIn(MIN_DEFAULT_SPEED, MAX_DEFAULT_SPEED) else 1f

    private val _sourcePreheat =
        MutableStateFlow(enumSetting(KEY_SOURCE_PREHEAT, SourcePreheatMode.WifiAndMobile))
    val sourcePreheat: StateFlow<SourcePreheatMode> = _sourcePreheat.asStateFlow()

    fun setSourcePreheat(mode: SourcePreheatMode) {
        _sourcePreheat.value = mode
        settings.putString(KEY_SOURCE_PREHEAT, mode.name)
    }

    private val _yCoreBufferDuration =
        MutableStateFlow(enumSetting(KEY_YCORE_BUFFER_DURATION, YCoreBufferDuration.Auto))
    val yCoreBufferDuration: StateFlow<YCoreBufferDuration> = _yCoreBufferDuration.asStateFlow()

    fun setYCoreBufferDuration(duration: YCoreBufferDuration) {
        _yCoreBufferDuration.value = duration
        settings.putString(KEY_YCORE_BUFFER_DURATION, duration.name)
    }

    private val _frameRateMatch =
        MutableStateFlow(
            PlaybackFrameRateMatch.fromStorage(settings.getStringOrNull(KEY_FRAME_RATE_MATCH)),
        )
    val frameRateMatch: StateFlow<PlaybackFrameRateMatch> = _frameRateMatch.asStateFlow()

    fun setFrameRateMatch(mode: PlaybackFrameRateMatch) {
        _frameRateMatch.value = mode
        settings.putString(KEY_FRAME_RATE_MATCH, mode.storageValue)
    }

    private val _showFrameRate = MutableStateFlow(settings.getBoolean(KEY_SHOW_FRAME_RATE, false))
    val showFrameRate: StateFlow<Boolean> = _showFrameRate.asStateFlow()

    fun setShowFrameRate(enabled: Boolean) {
        _showFrameRate.value = enabled
        settings.putBoolean(KEY_SHOW_FRAME_RATE, enabled)
    }

    private val _confirmBackExit = MutableStateFlow(settings.getBoolean("playback.confirmBackExit", false))
    val confirmBackExit: StateFlow<Boolean> = _confirmBackExit.asStateFlow()

    fun setConfirmBackExit(enabled: Boolean) {
        settings.putBoolean("playback.confirmBackExit", enabled)
        _confirmBackExit.value = enabled
    }

    private val _backgroundAudio = MutableStateFlow(settings.getBoolean(KEY_BACKGROUND_AUDIO, false))

    /** 熄屏继续播放声音: audio carries on with the screen off or the player in the background. */
    val backgroundAudio: StateFlow<Boolean> = _backgroundAudio.asStateFlow()

    fun setBackgroundAudio(enabled: Boolean) {
        _backgroundAudio.value = enabled
        settings.putBoolean(KEY_BACKGROUND_AUDIO, enabled)
    }

    private val _audioPassthrough =
        MutableStateFlow(
            PlaybackAudioPassthrough.fromStorage(settings.getStringOrNull(KEY_AUDIO_PASSTHROUGH)),
        )
    val audioPassthrough: StateFlow<PlaybackAudioPassthrough> = _audioPassthrough.asStateFlow()

    fun setAudioPassthrough(mode: PlaybackAudioPassthrough) {
        _audioPassthrough.value = mode
        settings.putString(KEY_AUDIO_PASSTHROUGH, mode.storageValue)
    }

    private val _mediaVersionPreference =
        MutableStateFlow(
            MediaVersionPreference.fromStorage(
                settings.getStringOrNull(KEY_MEDIA_VERSION_PREFERENCE),
            ),
        )
    val mediaVersionPreference: StateFlow<MediaVersionPreference> =
        _mediaVersionPreference.asStateFlow()

    fun setMediaVersionPreference(preference: MediaVersionPreference) {
        _mediaVersionPreference.value = preference
        settings.putString(KEY_MEDIA_VERSION_PREFERENCE, preference.storageValue)
    }

    private val _p7Preference = MutableStateFlow(enumSetting(KEY_P7_PREFERENCE, YP7Preference.Automatic))
    val p7Preference: StateFlow<YP7Preference> = _p7Preference.asStateFlow()

    fun setP7Preference(value: YP7Preference) {
        settings.putString(KEY_P7_PREFERENCE, value.name)
        _p7Preference.value = value
    }

    private val _optimizationMode =
        MutableStateFlow(
            enumSetting(KEY_OPTIMIZATION_MODE, PlaybackOptimizationMode.Balanced),
        )
    val optimizationMode: StateFlow<PlaybackOptimizationMode> = _optimizationMode.asStateFlow()

    fun setOptimizationMode(mode: PlaybackOptimizationMode) {
        _optimizationMode.value = mode
        settings.putString(KEY_OPTIMIZATION_MODE, mode.name)
    }

    private val _engineSelection =
        MutableStateFlow(
            settings.getStringOrNull(KEY_ENGINE_SELECTION).let { stored ->
                settings.remove("playback.senplayer.upscaling")
                settings.remove("playback.senplayer.sdr_to_hdr")
                val migrated =
                    when (stored) {
                        "LockExo", "LockMpv", "LockMdk", "LockSenPlayer" -> PlaybackEngineSelection.LockYCore
                        else -> PlaybackEngineSelection.entries.firstOrNull { it.name == stored }
                    } ?: PlaybackEngineSelection.Auto
                val available =
                    migrated.takeIf { it in PlaybackEngineSelection.selectable }
                        ?: PlaybackEngineSelection.Auto
                if (stored != null && stored != available.name) {
                    settings.putString(KEY_ENGINE_SELECTION, available.name)
                }
                available
            },
        )
    val engineSelection: StateFlow<PlaybackEngineSelection> = _engineSelection.asStateFlow()

    fun setEngineSelection(selection: PlaybackEngineSelection) {
        val available =
            selection.takeIf { it in PlaybackEngineSelection.selectable }
                ?: PlaybackEngineSelection.Auto
        _engineSelection.value = available
        settings.putString(KEY_ENGINE_SELECTION, available.name)
    }

    /** 氛围光: the picture's edge colours leak into the letterbox and tint the player chrome. */
    private val _ambientLight = MutableStateFlow(settings.getBoolean(KEY_AMBIENT_LIGHT, true))
    val ambientLight: StateFlow<Boolean> = _ambientLight.asStateFlow()

    fun setAmbientLight(enabled: Boolean) {
        _ambientLight.value = enabled
        settings.putBoolean(KEY_AMBIENT_LIGHT, enabled)
    }

    /** 手势 in the player's 播放设置; a missing key reads as what the player did before it existed. */
    private val _gestureSettings =
        MutableStateFlow(
            PlayerGestureSettings(
                doubleTapSeekSeconds =
                    normalizedDoubleTapSeekSeconds(
                        settings.getInt(
                            KEY_DOUBLE_TAP_SEEK_SECONDS,
                            PlayerGestureSettings.DEFAULT_DOUBLE_TAP_SEEK_SECONDS,
                        ),
                    ),
                holdSpeed = PlayerGestureSettings.holdRate(settings.getFloat(KEY_HOLD_SPEED, 2f)),
                brightnessEnabled = settings.getBoolean(KEY_BRIGHTNESS_GESTURE, true),
                volumeEnabled = settings.getBoolean(KEY_VOLUME_GESTURE, true),
                centerHoldSpeedBoost = settings.getBoolean(KEY_CENTER_HOLD_SPEED_BOOST, true),
                swapBrightnessVolume = settings.getBoolean(KEY_SWAP_BRIGHTNESS_VOLUME, false),
                doubleTapPausesAnywhere = settings.getBoolean(KEY_DOUBLE_TAP_PAUSES_ANYWHERE, false),
                unlockByLongPress = settings.getBoolean(KEY_UNLOCK_BY_LONG_PRESS, false),
            ),
        )
    val gestureSettings: StateFlow<PlayerGestureSettings> = _gestureSettings.asStateFlow()

    fun setGestureSettings(gestures: PlayerGestureSettings) {
        val normalized =
            gestures.copy(
                holdSpeed = PlayerGestureSettings.holdRate(gestures.holdSpeed),
                doubleTapSeekSeconds = normalizedDoubleTapSeekSeconds(gestures.doubleTapSeekSeconds),
            )
        _gestureSettings.value = normalized
        settings.putFloat(KEY_HOLD_SPEED, normalized.holdSpeed)
        settings.putBoolean(KEY_BRIGHTNESS_GESTURE, normalized.brightnessEnabled)
        settings.putBoolean(KEY_VOLUME_GESTURE, normalized.volumeEnabled)
        settings.putInt(KEY_DOUBLE_TAP_SEEK_SECONDS, normalized.doubleTapSeekSeconds)
        settings.putBoolean(KEY_CENTER_HOLD_SPEED_BOOST, normalized.centerHoldSpeedBoost)
        settings.putBoolean(KEY_SWAP_BRIGHTNESS_VOLUME, normalized.swapBrightnessVolume)
        settings.putBoolean(KEY_DOUBLE_TAP_PAUSES_ANYWHERE, normalized.doubleTapPausesAnywhere)
        settings.putBoolean(KEY_UNLOCK_BY_LONG_PRESS, normalized.unlockByLongPress)
    }

    // Compatibility for callers of the former trial switches. YCore now always means the
    // owned native implementation; a persisted opt-out must never select a removed backend.
    private val _core2TrialEnabled =
        MutableStateFlow(true.also { settings.putBoolean(KEY_CORE2_TRIAL_ENABLED, it) })
    val core2TrialEnabled: StateFlow<Boolean> = _core2TrialEnabled.asStateFlow()

    @Suppress("UNUSED_PARAMETER")
    fun setCore2TrialEnabled(enabled: Boolean) {
        settings.putBoolean(KEY_CORE2_TRIAL_ENABLED, true)
    }

    private val _core2NativeOnlyEnabled =
        MutableStateFlow(true.also { settings.putBoolean(KEY_CORE2_NATIVE_ONLY_ENABLED, it) })
    val core2NativeOnlyEnabled: StateFlow<Boolean> = _core2NativeOnlyEnabled.asStateFlow()

    @Suppress("UNUSED_PARAMETER")
    fun setCore2NativeOnlyEnabled(enabled: Boolean) {
        settings.putBoolean(KEY_CORE2_NATIVE_ONLY_ENABLED, true)
    }

    internal fun playbackFailureRecords(): List<PlaybackFailureRecord> =
        settings
            .getStringOrNull(KEY_PLAYBACK_FAILURES)
            ?.let { stored ->
                runCatching {
                    json.decodeFromString<List<StoredPlaybackFailureRecord>>(stored)
                }.getOrNull()
            }.orEmpty()
            .takeLast(MAX_PLAYBACK_FAILURE_RECORDS)
            .mapNotNull { stored ->
                val engine = PlayerEngine.entries.firstOrNull { it.name == stored.engine }
                val signature =
                    stored.signature
                        .trim()
                        .take(MAX_PLAYBACK_FAILURE_SIGNATURE_CHARS)
                        .takeIf(String::isNotEmpty)
                if (
                    engine == null ||
                    engine !in PlayerEngine.selectable ||
                    signature == null ||
                    stored.count <= 0 ||
                    stored.lastFailureEpochMs <= 0L
                ) {
                    null
                } else {
                    PlaybackFailureRecord(
                        signature = signature,
                        engine = engine,
                        count = stored.count.coerceAtMost(MAX_PLAYBACK_FAILURE_COUNT),
                        lastFailureEpochMs = stored.lastFailureEpochMs,
                    )
                }
            }

    internal fun storePlaybackFailureRecords(records: List<PlaybackFailureRecord>) {
        val stored =
            records
                .takeLast(MAX_PLAYBACK_FAILURE_RECORDS)
                .mapNotNull { record ->
                    val signature =
                        record.signature
                            .trim()
                            .take(MAX_PLAYBACK_FAILURE_SIGNATURE_CHARS)
                            .takeIf(String::isNotEmpty)
                    if (
                        signature == null ||
                        record.engine !in PlayerEngine.selectable ||
                        record.count <= 0 ||
                        record.lastFailureEpochMs <= 0L
                    ) {
                        null
                    } else {
                        StoredPlaybackFailureRecord(
                            signature = signature,
                            engine = record.engine.name,
                            count = record.count.coerceAtMost(MAX_PLAYBACK_FAILURE_COUNT),
                            lastFailureEpochMs = record.lastFailureEpochMs,
                        )
                    }
                }
        if (stored.isEmpty()) {
            settings.remove(KEY_PLAYBACK_FAILURES)
        } else {
            settings.putString(KEY_PLAYBACK_FAILURES, json.encodeToString(stored))
        }
    }

    internal fun playbackPerformanceRecords(): List<PlaybackPerformanceRecord> =
        settings
            .getStringOrNull(KEY_PLAYBACK_PERFORMANCE)
            ?.let { stored ->
                runCatching {
                    json.decodeFromString<List<StoredPlaybackPerformanceRecord>>(stored)
                }.getOrNull()
            }.orEmpty()
            .takeLast(MAX_PLAYBACK_PERFORMANCE_RECORDS)
            .mapNotNull { stored ->
                val engine = PlayerEngine.entries.firstOrNull { it.name == stored.engine }
                val signature = stored.signature.normalizedPerformanceSignature()
                if (
                    engine == null ||
                    engine !in PlayerEngine.selectable ||
                    signature == null ||
                    stored.sessions <= 0 ||
                    stored.averageStartupMs < 0L ||
                    !stored.averageRebufferEventsPerMinute.isFinite() ||
                    !stored.averageDroppedFramesPerMinute.isFinite() ||
                    stored.lastObservedEpochMs <= 0L
                ) {
                    null
                } else {
                    PlaybackPerformanceRecord(
                        signature = signature,
                        engine = engine,
                        sessions = stored.sessions.coerceAtMost(MAX_PLAYBACK_PERFORMANCE_SESSIONS),
                        averageStartupMs =
                            stored.averageStartupMs.coerceAtMost(MAX_PLAYBACK_STARTUP_MS),
                        averageRebufferEventsPerMinute =
                            stored.averageRebufferEventsPerMinute.coerceIn(
                                0f,
                                MAX_PLAYBACK_RATE_PER_MINUTE,
                            ),
                        averageDroppedFramesPerMinute =
                            stored.averageDroppedFramesPerMinute.coerceIn(
                                0f,
                                MAX_PLAYBACK_RATE_PER_MINUTE,
                            ),
                        lastObservedEpochMs = stored.lastObservedEpochMs,
                    )
                }
            }

    internal fun storePlaybackPerformanceRecords(records: List<PlaybackPerformanceRecord>) {
        val stored =
            records
                .takeLast(MAX_PLAYBACK_PERFORMANCE_RECORDS)
                .mapNotNull { record ->
                    val signature = record.signature.normalizedPerformanceSignature()
                    if (
                        signature == null ||
                        record.engine !in PlayerEngine.selectable ||
                        record.sessions <= 0 ||
                        record.averageStartupMs < 0L ||
                        !record.averageRebufferEventsPerMinute.isFinite() ||
                        !record.averageDroppedFramesPerMinute.isFinite() ||
                        record.lastObservedEpochMs <= 0L
                    ) {
                        null
                    } else {
                        StoredPlaybackPerformanceRecord(
                            signature = signature,
                            engine = record.engine.name,
                            sessions =
                                record.sessions.coerceAtMost(MAX_PLAYBACK_PERFORMANCE_SESSIONS),
                            averageStartupMs =
                                record.averageStartupMs.coerceAtMost(MAX_PLAYBACK_STARTUP_MS),
                            averageRebufferEventsPerMinute =
                                record.averageRebufferEventsPerMinute.coerceIn(
                                    0f,
                                    MAX_PLAYBACK_RATE_PER_MINUTE,
                                ),
                            averageDroppedFramesPerMinute =
                                record.averageDroppedFramesPerMinute.coerceIn(
                                    0f,
                                    MAX_PLAYBACK_RATE_PER_MINUTE,
                                ),
                            lastObservedEpochMs = record.lastObservedEpochMs,
                        )
                    }
                }
        if (stored.isEmpty()) {
            settings.remove(KEY_PLAYBACK_PERFORMANCE)
        } else {
            settings.putString(KEY_PLAYBACK_PERFORMANCE, json.encodeToString(stored))
        }
    }

    private val _smartCrossServerSource =
        MutableStateFlow(
            settings.getBoolean(KEY_SMART_CROSS_SERVER_SOURCE, true),
        )

    /**
     * Groups identical titles from different servers and lets playback use a ranked fallback.
     *
     * Enabled by default: it changes neither the library nor the chosen file, and the complete
     * source list stays available in the detail page. Turning it off restores server-scoped
     * search cards and disables automatic cross-server fallback planning.
     */
    val smartCrossServerSource: StateFlow<Boolean> = _smartCrossServerSource.asStateFlow()

    fun setSmartCrossServerSource(enabled: Boolean) {
        _smartCrossServerSource.value = enabled
        settings.putBoolean(KEY_SMART_CROSS_SERVER_SOURCE, enabled)
    }

    private val _anonymousQoeSharing =
        MutableStateFlow(settings.getBoolean(KEY_ANONYMOUS_QOE_SHARING, false))
    val anonymousQoeSharing: StateFlow<Boolean> = _anonymousQoeSharing.asStateFlow()

    fun setAnonymousQoeSharing(enabled: Boolean) {
        _anonymousQoeSharing.value = enabled
        settings.putBoolean(KEY_ANONYMOUS_QOE_SHARING, enabled)
        if (!enabled) settings.remove(PLAYBACK_QOE_OUTBOX_KEY)
    }

    private val _detailThemeSong = MutableStateFlow(settings.getBoolean(KEY_DETAIL_THEME_SONG, false))

    /**
     * 详情页主题曲: a title's theme music, faded in once its detail page has settled. Off by default —
     * sound nobody asked for is the one thing a page must not start on its own.
     */
    val detailThemeSong: StateFlow<Boolean> = _detailThemeSong.asStateFlow()

    fun setDetailThemeSong(enabled: Boolean) {
        _detailThemeSong.value = enabled
        settings.putBoolean(KEY_DETAIL_THEME_SONG, enabled)
    }

    /**
     * The remembered choices for a title. Episodes share one entry per series; a film has
     * no series, so it keys its own entry by [itemId] — without that fallback every choice
     * made in a film was silently discarded on exit.
     */
    fun rememberedSeriesPlayback(
        serverId: String?,
        seriesId: String?,
        itemId: String? = null,
    ): SeriesPlaybackPreference? {
        val key = seriesPreferenceKey(serverId, seriesId, itemId) ?: return null
        return synchronized(seriesLock) {
            readSeriesPreferences()
                .lastOrNull { it.serverId == key.first && it.seriesId == key.second }
                ?.value
        }
    }

    /**
     * Updates and moves one series to the newest end of a compact persisted LRU-like list.
     * Reads do not rewrite storage; choices do, which keeps a hot playback screen write-light.
     */
    fun updateSeriesPlayback(
        serverId: String?,
        seriesId: String?,
        transform: (SeriesPlaybackPreference) -> SeriesPlaybackPreference,
    ) = updateSeriesPlayback(serverId, seriesId, itemId = null, transform = transform)

    fun updateSeriesPlayback(
        serverId: String?,
        seriesId: String?,
        itemId: String?,
        transform: (SeriesPlaybackPreference) -> SeriesPlaybackPreference,
    ) {
        val key = seriesPreferenceKey(serverId, seriesId, itemId) ?: return
        synchronized(seriesLock) {
            val entries = readSeriesPreferences()
            val current =
                entries
                    .lastOrNull { it.serverId == key.first && it.seriesId == key.second }
                    ?.value
                    ?: SeriesPlaybackPreference()
            val updated = transform(current).normalized()
            val next =
                (
                    entries.filterNot { it.serverId == key.first && it.seriesId == key.second } +
                        StoredSeriesPlaybackPreference(key.first, key.second, updated)
                ).takeLast(MAX_SERIES_PLAYBACK_PREFERENCES)
            settings.putString(KEY_SERIES_PLAYBACK, json.encodeToString(next))
        }
    }

    internal fun rememberedSeriesPlaybackCount(): Int = synchronized(seriesLock) { readSeriesPreferences().size }

    private fun readSeriesPreferences(): List<StoredSeriesPlaybackPreference> =
        settings
            .getStringOrNull(KEY_SERIES_PLAYBACK)
            ?.let { stored ->
                runCatching {
                    json.decodeFromString<List<StoredSeriesPlaybackPreference>>(stored)
                }.getOrNull()
            }.orEmpty()
            .takeLast(MAX_SERIES_PLAYBACK_PREFERENCES)

    private fun seriesPreferenceKey(
        serverId: String?,
        seriesId: String?,
        itemId: String?,
    ): Pair<String, String>? {
        val server = serverId?.trim()?.takeIf(String::isNotEmpty)?.take(MAX_SERIES_KEY_CHARS) ?: return null
        val series =
            seriesId?.trim()?.takeIf(String::isNotEmpty)
                ?: itemId?.trim()?.takeIf(String::isNotEmpty)?.let { "item:$it" }
                ?: return null
        return server to series.take(MAX_SERIES_KEY_CHARS)
    }

    private fun SeriesPlaybackPreference.normalized(): SeriesPlaybackPreference =
        copy(
            audio = audio?.normalized(),
            primarySubtitle = primarySubtitle?.normalized(),
            secondarySubtitle = secondarySubtitle?.normalized(),
            audioDelayMs = audioDelayMs.coerceIn(-10_000L, 10_000L),
            audioEnhancement =
                audioEnhancement.takeIf { stored ->
                    AudioEnhancementMode.entries.any { it.name == stored }
                } ?: AudioEnhancementMode.Off.name,
            subtitleOffsetMs = subtitleOffsetMs.coerceIn(-60_000L, 60_000L),
            subtitleScale = subtitleScale.coerceIn(0.6f, 1.8f),
            secondarySubtitleScale = secondarySubtitleScale.coerceIn(0.6f, 1.8f),
            secondarySubtitleOffsetMs = secondarySubtitleOffsetMs.coerceIn(-60_000L, 60_000L),
            subtitleBrightness = subtitleBrightness.coerceIn(0.35f, 1f),
            subtitlePosition = subtitlePosition.coerceIn(0.60f, 0.96f),
            subtitleStylePreset =
                subtitleStylePreset.takeIf { stored ->
                    stored in setOf("Standard", "Cinema", "Compact", "Accessible", "Custom")
                } ?: "Standard",
            subtitleTextColorArgb = subtitleTextColorArgb and 0xFFFFFFFFL,
            subtitleBackgroundColorArgb = subtitleBackgroundColorArgb and 0xFFFFFFFFL,
            subtitleOutlineColorArgb = subtitleOutlineColorArgb and 0xFFFFFFFFL,
            subtitleOutlineWidth = subtitleOutlineWidth.coerceIn(0f, 6f),
            speed = speed.coerceIn(0.25f, 4f),
            aspectMode = aspectMode.takeIf { it in SERIES_ASPECT_MODES } ?: "Fit",
            shortDrama = ShortDramaMode.fromStorage(shortDrama).name,
        )

    private fun RememberedPlaybackTrack.normalized(): RememberedPlaybackTrack =
        copy(
            language = language?.trim()?.take(MAX_TRACK_FIELD_CHARS)?.takeIf(String::isNotEmpty),
            label = label.trim().take(MAX_TRACK_FIELD_CHARS),
            codec = codec?.trim()?.take(MAX_TRACK_FIELD_CHARS)?.takeIf(String::isNotEmpty),
        )

    private fun String.normalizedPerformanceSignature(): String? =
        trim().take(MAX_PLAYBACK_PERFORMANCE_SIGNATURE_CHARS).takeIf(String::isNotEmpty)

    private inline fun <reified T : Enum<T>> enumSetting(
        key: String,
        fallback: T,
    ): T =
        settings
            .getStringOrNull(key)
            ?.let { stored -> enumValues<T>().firstOrNull { it.name == stored } }
            ?: fallback

    private companion object {
        const val KEY_VIDEO_CACHE_SIZE = "player.videoCacheSize"
        const val KEY_SOURCE_PREHEAT = "player.sourcePreheat"
        const val KEY_PORTRAIT_VIDEO_ORIENTATION = "player.portraitVideoOrientation"
        const val KEY_YCORE_BUFFER_DURATION = "player.ycore.bufferDuration"
        const val KEY_FRAME_RATE_MATCH = "player.output.frameRateMatch"
        const val KEY_SHOW_FRAME_RATE = "player.showFrameRate"
        const val KEY_BACKGROUND_AUDIO = "player.backgroundAudio"
        const val KEY_AUDIO_PASSTHROUGH = "player.output.audioPassthrough"
        const val KEY_MEDIA_VERSION_PREFERENCE = "player.mediaVersionPreference"
        const val KEY_P7_PREFERENCE = "player.p7Preference"
        const val KEY_OPTIMIZATION_MODE = "player.optimizationMode"
        const val KEY_ENGINE_SELECTION = "player.ycore.engineSelection"
        const val KEY_CORE2_TRIAL_ENABLED = "player.ycore2.trialEnabled"
        const val KEY_AMBIENT_LIGHT = "player.ambientLight"
        const val KEY_DEFAULT_SPEED = "player.defaultSpeed"
        const val MIN_DEFAULT_SPEED = 0.5f
        const val MAX_DEFAULT_SPEED = 3f
        const val KEY_DOUBLE_TAP_SEEK_SECONDS = "player.gesture.doubleTapSeekSeconds"
        const val KEY_HOLD_SPEED = "player.gesture.holdRate"
        const val KEY_BRIGHTNESS_GESTURE = "player.gesture.brightness"
        const val KEY_VOLUME_GESTURE = "player.gesture.volume"
        const val KEY_CENTER_HOLD_SPEED_BOOST = "player.gesture.centerHoldSpeedBoost"
        const val KEY_SWAP_BRIGHTNESS_VOLUME = "player.gesture.swapBrightnessVolume"
        const val KEY_DOUBLE_TAP_PAUSES_ANYWHERE = "player.gesture.doubleTapPausesAnywhere"
        const val KEY_UNLOCK_BY_LONG_PRESS = "player.gesture.unlockByLongPress"
        const val KEY_CORE2_NATIVE_ONLY_ENABLED = "player.ycore2.nativeOnlyEnabled"
        const val KEY_PLAYBACK_FAILURES = "player.ycore.failures.v1"
        const val KEY_PLAYBACK_PERFORMANCE = "player.ycore.performance.v1"
        const val KEY_SMART_CROSS_SERVER_SOURCE = "player.smartCrossServerSource"
        const val KEY_ANONYMOUS_QOE_SHARING = "player.ycore.qoeSharing"
        const val KEY_DETAIL_THEME_SONG = "detail.themeSong"
        const val KEY_SERIES_PLAYBACK = "player.seriesPlayback.v1"
        const val MAX_SERIES_KEY_CHARS = 256
        const val MAX_TRACK_FIELD_CHARS = 128
        val SERIES_ASPECT_MODES = setOf("Fit", "Fill", "Stretch")
    }
}

internal const val PLAYBACK_QOE_OUTBOX_KEY = "player.ycore.qoe.outbox.v1"

// A 短剧 viewer goes through series quickly; 32 forgot the speed and choices of last month's.
internal const val MAX_SERIES_PLAYBACK_PREFERENCES = 96
internal const val MAX_PLAYBACK_FAILURE_RECORDS = 96
internal const val MAX_PLAYBACK_PERFORMANCE_RECORDS = 96
private const val MAX_PLAYBACK_FAILURE_SIGNATURE_CHARS = 256
private const val MAX_PLAYBACK_FAILURE_COUNT = 100
private const val MAX_PLAYBACK_PERFORMANCE_SIGNATURE_CHARS = 320
private const val MAX_PLAYBACK_PERFORMANCE_SESSIONS = 1_000
private const val MAX_PLAYBACK_STARTUP_MS = 120_000L
private const val MAX_PLAYBACK_RATE_PER_MINUTE = 10_000f
