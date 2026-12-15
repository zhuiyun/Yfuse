package com.yfuse.core.data

import com.russhwolf.settings.Settings
import com.yfuse.backend.BackendEndpoints
import com.yfuse.backend.CalendarBackendApi
import com.yfuse.backend.HttpCalendarBackendApi
import com.yfuse.backend.OfficialScheduleEnvelope
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.AiringAccessTier
import com.yfuse.core.model.AiringEpisode
import com.yfuse.core.model.AiringKind
import com.yfuse.core.model.AiringScheduleAuthority
import com.yfuse.core.model.AiringScheduleEvidence
import com.yfuse.core.model.ShowOrigin
import com.yfuse.core.security.verifyEd25519Signature
import com.yfuse.core.util.currentEpochMillis
import com.yfuse.core.util.scheduledEpochMillis
import com.yfuse.watch.protocol.SupplementalCalendarEntry
import io.ktor.client.HttpClient
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

/**
 * The calendar's server publication, containing schedules collected and verified by the backend.
 * Entries retain provider identities and signed provenance. The app caches the publication and
 * checks media availability locally; schedule discovery belongs to the backend.
 */
class OfficialAiringScheduleCatalog(
    private val api: CalendarBackendApi,
    private val settings: Settings,
    private val nowEpochMs: () -> Long = ::currentEpochMillis,
) {
    constructor(
        client: HttpClient,
        settings: Settings,
        endpoint: String = BackendEndpoints.CALENDAR,
        nowEpochMs: () -> Long = ::currentEpochMillis,
    ) : this(HttpCalendarBackendApi(client, endpoint), settings, nowEpochMs)

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    // Written by the refresh on an IO thread and read by every calendar load; the refresh is
    // serialised below, and the reads need to see the swap without a lock of their own.
    private data class CatalogSnapshot(
        val schedules: Map<Int, OfficialSeriesSchedule>,
        val supplemental: List<AiringEpisode>,
    )

    @Volatile
    private var publication = loadCachedSchedules() ?: CatalogSnapshot(FALLBACK_SCHEDULES, emptyList())

    private val schedules: Map<Int, OfficialSeriesSchedule> get() = publication.schedules

    private val refreshMutex = Mutex()

    fun series(
        tmdbId: Int,
        fallbackTitle: String,
    ): List<AiringEpisode>? {
        val snapshot = publication
        return mergeRe0CalendarEpisodes(
            snapshot.schedules[tmdbId]
                ?.let { schedule ->
                    schedule.episodes.map { schedule.toEpisode(it, fallbackTitle) }
                }.orEmpty(),
            snapshot.supplemental.filter { it.showTmdbId == tmdbId && it.kind == AiringKind.Episode },
        ).takeIf(List<AiringEpisode>::isNotEmpty)
    }

    fun between(
        fromDate: String,
        toDate: String,
    ): List<AiringEpisode> {
        val snapshot = publication
        return mergeRe0CalendarEpisodes(
            snapshot.schedules.values.flatMap { schedule ->
                schedule.episodes.map { schedule.toEpisode(it, schedule.title) }
            },
            snapshot.supplemental,
        ).filter { it.airDate in fromDate..toDate }
    }

    /** Identity choices come from the same server publication as the calendar rows. */
    fun identityCandidates(title: String): List<TmdbSeriesIdentityCandidate> {
        val normalized = normalizeIdentityTitle(title)
        if (normalized.isBlank()) return emptyList()
        return schedules.values
            .filter {
                val candidate = normalizeIdentityTitle(it.title)
                candidate.isNotBlank() && (candidate.contains(normalized) || normalized.contains(candidate))
            }.sortedByDescending { normalizeIdentityTitle(it.title) == normalized }
            .map { TmdbSeriesIdentityCandidate(it.tmdbId, it.title, it.premiereYear(), it.posterPath) }
            .take(8)
    }

    /** The year a show premiered, where the publication lists its first episode. */
    fun premiereYear(tmdbId: Int): Int? = schedules[tmdbId]?.premiereYear()

    /**
     * Refreshes a signed remote overlay at most once per interval.
     *
     * A failed, malformed or unsigned response never replaces the last verified payload. The
     * bundled schedule remains a complete offline fallback for the rows known at release time.
     */
    suspend fun refreshIfDue(force: Boolean = false): Result<Boolean> =
        // The interval check is read-then-write, so two callers arriving together (the
        // identity resolver fans out four at a time) would each decide a refresh is due and
        // race the same request; under the lock the second sees the first's attempt.
        refreshMutex.withLock { refreshLocked(force) }

    private suspend fun refreshLocked(force: Boolean): Result<Boolean> {
        if (!api.enabled) return Result.success(false)
        val now = nowEpochMs()
        val lastAttempt = settings.getLong(KEY_LAST_ATTEMPT_EPOCH_MS, 0L)
        val lastSuccess = settings.getLong(KEY_LAST_SUCCESS_EPOCH_MS, 0L)
        val retryInterval =
            if (lastAttempt > lastSuccess) {
                FAILURE_RETRY_INTERVAL_MS
            } else {
                REFRESH_INTERVAL_MS
            }
        if (!force && now - lastAttempt in 0 until retryInterval) return Result.success(false)
        settings.putLong(KEY_LAST_ATTEMPT_EPOCH_MS, now)
        return runCatching {
            val envelope = api.fetch(settings.getString(KEY_REVISION, ""))
            if (envelope == null) {
                settings.putLong(KEY_LAST_SUCCESS_EPOCH_MS, now)
                return@runCatching false
            }
            require(envelope.schemaVersion == SCHEMA_VERSION) { "Unsupported calendar schema" }
            require(
                verifyEd25519Signature(
                    publicKeyBase64 = CALENDAR_PUBLIC_KEY,
                    payload = envelope.payload.encodeToByteArray(),
                    signatureBase64 = envelope.signature,
                ),
            ) { "Calendar signature verification failed" }
            val payload = json.decodeFromString<OfficialSchedulePayload>(envelope.payload)
            val verified =
                validate(payload, expectedRevision = envelope.revision)
                    .associateBy(OfficialSeriesSchedule::tmdbId)
            val existingRevision = settings.getString(KEY_REVISION, "")
            require(existingRevision.isBlank() || calendarRevisionIsAtLeast(envelope.revision, existingRevision)) {
                "Calendar revision rollback rejected"
            }
            val updatedSchedules = FALLBACK_SCHEDULES + verified
            if (existingRevision.isNotBlank() && envelope.revision != existingRevision) {
                val changes = detectScheduleChanges(schedules, updatedSchedules, now)
                if (changes.isNotEmpty()) {
                    settings.putString(KEY_CHANGES, json.encodeToString(changes))
                }
            }
            publication =
                CatalogSnapshot(updatedSchedules, re0CalendarEpisodes(payload.supplemental, envelope.revision))
            settings.putString(KEY_ENVELOPE, json.encodeToString(OfficialScheduleEnvelope.serializer(), envelope))
            settings.putString(KEY_REVISION, envelope.revision)
            settings.putLong(KEY_LAST_SUCCESS_EPOCH_MS, now)
            true
        }.onFailure { error ->
            currentCoroutineContext().ensureActive()
            AppLog.warning(
                category = "feature.calendar",
                event = "official_schedule_refresh_failed",
                message = "Signed official calendar overlay could not be refreshed; verified cache remains active",
                throwable = error,
            )
        }
    }

    fun recentChanges(): List<OfficialScheduleChange> =
        settings
            .getStringOrNull(KEY_CHANGES)
            ?.let { raw ->
                runCatching { json.decodeFromString<List<OfficialScheduleChange>>(raw) }.getOrNull()
            }.orEmpty()

    fun acknowledgeChanges(changes: List<OfficialScheduleChange>) {
        val remaining = recentChanges() - changes.toSet()
        if (remaining.isEmpty()) {
            settings.remove(KEY_CHANGES)
        } else {
            settings.putString(KEY_CHANGES, json.encodeToString(remaining))
        }
    }

    private fun detectScheduleChanges(
        previous: Map<Int, OfficialSeriesSchedule>,
        updated: Map<Int, OfficialSeriesSchedule>,
        detectedAtEpochMs: Long,
    ): List<OfficialScheduleChange> =
        updated.values
            .flatMap { next ->
                val old = previous[next.tmdbId] ?: return@flatMap emptyList()
                val oldSlots = old.episodes.associateBy(OfficialEpisodeSlot::episodeNumber)
                val nextSlots = next.episodes.associateBy(OfficialEpisodeSlot::episodeNumber)
                buildList {
                    nextSlots.forEach { (episodeNumber, slot) ->
                        val previousSlot = oldSlots[episodeNumber]
                        when {
                            previousSlot == null ->
                                add("新增第 $episodeNumber 集：${slot.airDate}")
                            previousSlot.airDate != slot.airDate ->
                                add(
                                    "第 $episodeNumber 集由 ${previousSlot.airDate} 调整为 ${slot.airDate}",
                                )
                        }
                    }
                    oldSlots.keys.filterNot(nextSlots::containsKey).forEach { episodeNumber ->
                        add("第 $episodeNumber 集已从官方排期移除")
                    }
                    scheduleBroadcastTimeChangeMessage(old.airTime, old.timeZoneId, next.airTime, next.timeZoneId)
                        ?.let(::add)
                }.map { message ->
                    OfficialScheduleChange(
                        tmdbId = next.tmdbId,
                        title = next.title,
                        message = message,
                        revision = next.revision,
                        detectedAtEpochMs = detectedAtEpochMs,
                    )
                }
            }.take(MAX_RECORDED_CHANGES)

    fun diagnostics(): OfficialScheduleDiagnostics =
        OfficialScheduleDiagnostics(
            revision = settings.getString(KEY_REVISION, BUNDLED_REVISION),
            lastSuccessfulRefreshEpochMs = settings.getLong(KEY_LAST_SUCCESS_EPOCH_MS, 0L),
            seriesCount = schedules.size,
            remoteConfigured = api.enabled,
        )

    private fun loadCachedSchedules(): CatalogSnapshot? {
        val raw = settings.getStringOrNull(KEY_ENVELOPE) ?: return null
        return runCatching {
            val envelope = json.decodeFromString(OfficialScheduleEnvelope.serializer(), raw)
            require(envelope.schemaVersion == SCHEMA_VERSION)
            require(
                verifyEd25519Signature(
                    CALENDAR_PUBLIC_KEY,
                    envelope.payload.encodeToByteArray(),
                    envelope.signature,
                ),
            )
            val payload = json.decodeFromString<OfficialSchedulePayload>(envelope.payload)
            val restored =
                (
                    FALLBACK_SCHEDULES.values +
                        validate(
                            payload,
                            expectedRevision = envelope.revision,
                        )
                ).associateBy(OfficialSeriesSchedule::tmdbId)
            CatalogSnapshot(restored, re0CalendarEpisodes(payload.supplemental, envelope.revision))
        }.onFailure {
            settings.remove(KEY_ENVELOPE)
            settings.remove(KEY_REVISION)
        }.getOrNull()
    }

    /**
     * The rows of a verified publication that this build can use.
     *
     * Rows are judged one at a time. The publication is signed as a whole, so its integrity
     * is settled before this runs; what is checked here is whether each row fits the shape
     * this client understands, and a row that does not is dropped with a warning rather than
     * taking the other rows with it. Rejecting the whole payload over one row meant every
     * installed client froze on its previous cache until the server changed that one row.
     */
    internal fun validate(
        payload: OfficialSchedulePayload,
        expectedRevision: String,
    ): List<OfficialSeriesSchedule> {
        require(payload.schedules.size <= MAX_SERIES)
        require(payload.schedules.distinctBy(OfficialSeriesSchedule::tmdbId).size == payload.schedules.size)
        return payload.schedules.filter { schedule ->
            runCatching { validateRow(schedule, expectedRevision) }
                .onFailure { error ->
                    AppLog.warning(
                        category = "feature.calendar",
                        event = "official_schedule_row_rejected",
                        message = "A published schedule row does not fit this build and was skipped",
                        throwable = error,
                        attributes = mapOf("tmdbId" to schedule.tmdbId.toString(), "title" to schedule.title),
                    )
                }.isSuccess
        }
    }

    private fun validateRow(
        schedule: OfficialSeriesSchedule,
        expectedRevision: String,
    ) {
        require(schedule.tmdbId > 0)
        require(schedule.seasonNumber > 0)
        require(schedule.title.isNotBlank() && schedule.title.length <= 120)
        require(schedule.episodes.isNotEmpty() && schedule.episodes.size <= MAX_EPISODES_PER_SERIES)
        require(schedule.sourceUrl.startsWith("https://") && schedule.sourceUrl.length <= 2_048)
        require((schedule.airTime == null) == (schedule.timeZoneId == null))
        schedule.airTime?.let { require(it.matches(TIME_PATTERN)) }
        schedule.timeZoneId?.let { require(it.matches(ZONE_PATTERN)) }
        require(schedule.platforms.isNotEmpty() && schedule.platforms.size <= 10)
        require(schedule.platforms.all { it.isNotBlank() && it.length <= 40 })
        require(schedule.availabilityRegion?.matches(REGION_PATTERN) != false)
        require(schedule.releaseMode in RELEASE_MODES)
        require(schedule.revision == expectedRevision)
        require(schedule.updatedAt.length in 10..64)
        require(
            schedule.authority == AiringScheduleAuthority.Official &&
                schedule.confidence in 80..100 ||
                schedule.authority == AiringScheduleAuthority.Verified &&
                schedule.confidence in 80..89 ||
                schedule.authority == AiringScheduleAuthority.Estimated &&
                schedule.confidence in 60..79,
        )
        require(schedule.evidence.size <= 20)
        require(schedule.evidence.isNotEmpty())
        require(
            schedule.evidence.all { evidence ->
                evidence.type in EVIDENCE_TYPES &&
                    evidence.publisher.isNotBlank() &&
                    evidence.publisher.length <= 80 &&
                    evidence.sourceUrl.startsWith("https://") &&
                    evidence.sourceUrl.length <= 2_048 &&
                    evidence.capturedAt.length in 10..64 &&
                    evidence.contentHash.matches(HASH_PATTERN) &&
                    evidence.extractionMethod.isNotBlank() &&
                    evidence.extractionMethod.length <= 80
            },
        )
        require(schedule.episodes.distinctBy(OfficialEpisodeSlot::episodeNumber).size == schedule.episodes.size)
        // Legacy feeds could interpret an update count as an episode number. Reject just the
        // contradictory season so other verified shows and independent metadata remain usable.
        if (schedule.origin == ShowOrigin.Domestic) {
            val slots = schedule.episodes.sortedBy(OfficialEpisodeSlot::episodeNumber)
            require((1 until slots.size).all { slots[it - 1].airDate <= slots[it].airDate }) {
                "Domestic episode dates are out of sequence"
            }
        }
        require(
            schedule.episodes.all {
                it.airDate.matches(DATE_PATTERN) &&
                    it.episodeNumber > 0 &&
                    (
                        schedule.airTime == null ||
                            scheduledEpochMillis(
                                it.airDate,
                                schedule.airTime,
                                requireNotNull(schedule.timeZoneId),
                            ) != null
                    ) &&
                    (it.releaseAtUtc == null) == (it.releaseAtBeijing == null) &&
                    it.releaseAtUtc?.let(ISO_INSTANT_PATTERN::matches) != false &&
                    it.releaseAtBeijing?.let(ISO_OFFSET_PATTERN::matches) != false
            },
        )
    }

    @Serializable
    internal data class OfficialSeriesSchedule(
        val tmdbId: Int,
        val title: String,
        val seasonNumber: Int,
        val posterPath: String?,
        val airTime: String? = null,
        val timeZoneId: String? = null,
        val platforms: List<String>,
        val accessTier: AiringAccessTier,
        val origin: ShowOrigin = ShowOrigin.Domestic,
        val availabilityRegion: String? = null,
        val releaseMode: String = "Scheduled",
        val sourceUrl: String,
        val revision: String,
        val updatedAt: String,
        val authority: AiringScheduleAuthority = AiringScheduleAuthority.Official,
        val confidence: Int = 100,
        val evidence: List<OfficialScheduleEvidence> = emptyList(),
        val episodes: List<OfficialEpisodeSlot>,
    ) {
        /**
         * Only a first season's first episode dates the show itself; a later season, or a
         * listing that starts mid-season, says nothing about the year it began.
         */
        fun premiereYear(): Int? =
            episodes
                .takeIf { seasonNumber == 1 }
                ?.firstOrNull { it.episodeNumber == 1 }
                ?.airDate
                ?.take(4)
                ?.toIntOrNull()

        fun toEpisode(
            slot: OfficialEpisodeSlot,
            fallbackTitle: String,
        ) = AiringEpisode(
            showTmdbId = tmdbId,
            showTitle = title.ifBlank { fallbackTitle },
            posterPath = posterPath,
            seasonNumber = seasonNumber,
            episodeNumber = slot.episodeNumber,
            episodeTitle = null,
            airDate = slot.airDate,
            origin = origin,
            scheduleAuthority = authority,
            airTime = airTime,
            timeZoneId = timeZoneId,
            releaseAtUtc = slot.releaseAtUtc,
            releaseAtBeijing = slot.releaseAtBeijing,
            availabilityRegion = availabilityRegion,
            releaseMode = releaseMode,
            platforms = platforms,
            accessTier = accessTier,
            sourceUrl = sourceUrl,
            scheduleRevision = revision,
            scheduleUpdatedAt = updatedAt,
            scheduleConfidence = confidence,
            scheduleEvidence = evidence.map(OfficialScheduleEvidence::toModel),
        )
    }

    @Serializable
    internal data class OfficialScheduleEvidence(
        val type: String,
        val publisher: String,
        val sourceUrl: String,
        val capturedAt: String,
        val contentHash: String,
        val extractionMethod: String,
    ) {
        fun toModel() =
            AiringScheduleEvidence(
                type = type,
                publisher = publisher,
                sourceUrl = sourceUrl,
                capturedAt = capturedAt,
                contentHash = contentHash,
                extractionMethod = extractionMethod,
            )
    }

    @Serializable
    internal data class OfficialEpisodeSlot(
        val episodeNumber: Int,
        val airDate: String,
        val releaseAtUtc: String? = null,
        val releaseAtBeijing: String? = null,
    )

    private companion object {
        const val SCHEMA_VERSION = 1
        const val BUNDLED_REVISION = "2026-10-09-r1"
        const val KEY_ENVELOPE = "calendar.official.envelope"
        const val KEY_REVISION = "calendar.official.revision"
        const val KEY_LAST_ATTEMPT_EPOCH_MS = "calendar.official.lastAttemptEpochMs"
        const val KEY_LAST_SUCCESS_EPOCH_MS = "calendar.official.lastSuccessEpochMs"
        const val KEY_CHANGES = "calendar.official.changes.v1"
        const val REFRESH_INTERVAL_MS = 60 * 60 * 1_000L
        const val FAILURE_RETRY_INTERVAL_MS = 15 * 60 * 1_000L
        const val MAX_SERIES = 1_000
        const val MAX_EPISODES_PER_SERIES = 500
        const val MAX_RECORDED_CHANGES = 50
        val DATE_PATTERN = Regex("\\d{4}-\\d{2}-\\d{2}")
        val TIME_PATTERN = Regex("(?:[01]\\d|2[0-3]):[0-5]\\d")

        // Region ids and the slashless fixed zones ("UTC", "GMT") alike; the per-episode
        // scheduledEpochMillis check below is what proves the id resolves.
        val ZONE_PATTERN = Regex("[A-Za-z_]+(?:/[A-Za-z0-9_+\\-]+)*")
        val HASH_PATTERN = Regex("[a-f0-9]{64}")
        val REGION_PATTERN = Regex("[A-Z]{2}|GLOBAL")
        val RELEASE_MODES = setOf("Scheduled", "Weekly", "Batch", "DateOnly", "Unknown")
        val EVIDENCE_TYPES =
            setOf(
                "PlatformPage",
                "VerifiedAccount",
                "OcrConsensus",
                "TmdbIdentity",
                "TmdbSchedule",
                "TvmazeSchedule",
            )
        val ISO_INSTANT_PATTERN = Regex("\\d{4}-\\d{2}-\\d{2}T.*Z")
        val ISO_OFFSET_PATTERN = Regex("\\d{4}-\\d{2}-\\d{2}T.*[+-]\\d{2}:\\d{2}")

        // The matching private key is deployment-only and is never stored in the app or repo.
        const val CALENDAR_PUBLIC_KEY =
            "MCowBQYDK2VwAyEALedMp5RHVd/Cw9v26cP50e0F8hFqKQ/SXm9J9T3oU/4="

        /** Official member calendars reviewed at release time; unpublished dates stay unknown. */
        val FALLBACK_SCHEDULES =
            listOf(
                // 《师兄太稳健》 revised on 2026-08-23; dates beyond episode 21 remain unknown.
                OfficialSeriesSchedule(
                    tmdbId = 272938,
                    title = "师兄太稳健",
                    seasonNumber = 1,
                    posterPath = "/pV38dHjE2fPWmd0ltJQpBdbpz7g.jpg",
                    airTime = "12:00",
                    timeZoneId = "Asia/Shanghai",
                    platforms = listOf("优酷", "爱奇艺"),
                    accessTier = AiringAccessTier.Member,
                    sourceUrl = "https://weibo.com/7758737065",
                    revision = "2026-08-23-r2",
                    updatedAt = "2026-08-23T12:00:00+08:00",
                    confidence = 100,
                    evidence =
                        listOf(
                            OfficialScheduleEvidence(
                                type = "VerifiedAccount",
                                publisher = "师兄太稳健官微",
                                sourceUrl = "https://weibo.com/7758737065",
                                capturedAt = "2026-08-23T12:00:00+08:00",
                                contentHash = "0f9e53e8c823fd09c3b56d03079fe0a634e700597b10ba138c8d55b675d0b93e",
                                extractionMethod = "reviewed-official-text",
                            ),
                        ),
                    episodes =
                        buildList {
                            addEpisodes("2026-08-19", 1..3)
                            addEpisodes("2026-08-20", 4..5)
                            addEpisodes("2026-08-21", 6..7)
                            addEpisodes("2026-08-22", 8..9)
                            addEpisodes("2026-08-23", 10..11)
                            addEpisodes("2026-08-24", 12..12)
                            addEpisodes("2026-08-25", 13..14)
                            addEpisodes("2026-08-26", 15..15)
                            addEpisodes("2026-08-27", 16..17)
                            addEpisodes("2026-08-28", 18..18)
                            addEpisodes("2026-08-29", 19..20)
                            addEpisodes("2026-08-30", 21..21)
                        },
                ),
                // The official image separates Tencent VIP, SVIP and satellite TV schedules.
                // Only its VIP row, explicitly published through 2026-10-16, is included here.
                OfficialSeriesSchedule(
                    tmdbId = 294446,
                    title = "美人余",
                    seasonNumber = 1,
                    posterPath = "/m3r695bVVi5y4UjbqIdkSkz060f.jpg",
                    airTime = "18:00",
                    timeZoneId = "Asia/Shanghai",
                    platforms = listOf("腾讯视频"),
                    accessTier = AiringAccessTier.Member,
                    sourceUrl = "https://www.sina.cn/news/detail/5352063342217226.html",
                    revision = "2026-10-09-r1",
                    updatedAt = "2026-10-09T11:00:00+08:00",
                    evidence =
                        listOf(
                            OfficialScheduleEvidence(
                                type = "VerifiedAccount",
                                publisher = "美人余官微",
                                sourceUrl = "https://www.sina.cn/news/detail/5352063342217226.html",
                                capturedAt = "2026-10-11",
                                contentHash = "d76ae7f1f9f41e1c75715585e4e54407ba5dd504e5bc0e6a72e345a6aa3254f0",
                                extractionMethod = "reviewed-official-calendar",
                            ),
                            OfficialScheduleEvidence(
                                type = "TmdbIdentity",
                                publisher = "TMDB",
                                sourceUrl = "https://www.themoviedb.org/tv/294446",
                                capturedAt = "2026-10-11",
                                contentHash = "3dba6288f5ce04b1f1a94092d8f218c1b6f0f46c68a306989e94eff872e06217",
                                extractionMethod = "reviewed-exact-title-year-cast",
                            ),
                        ),
                    episodes =
                        buildList {
                            addTencentMemberEpisodes("2026-10-09", 1..3)
                            addTencentMemberEpisodes("2026-10-10", 4..5)
                            addTencentMemberEpisodes("2026-10-11", 6..7)
                            addTencentMemberEpisodes("2026-10-12", 8..9)
                            addTencentMemberEpisodes("2026-10-13", 10..11)
                            addTencentMemberEpisodes("2026-10-14", 12..13)
                            addTencentMemberEpisodes("2026-10-15", 14..15)
                            addTencentMemberEpisodes("2026-10-16", 16..17)
                        },
                ),
            ).associateBy { it.tmdbId }

        fun MutableList<OfficialEpisodeSlot>.addEpisodes(
            date: String,
            episodeNumbers: IntRange,
        ) {
            episodeNumbers.forEach { add(OfficialEpisodeSlot(it, date)) }
        }

        fun MutableList<OfficialEpisodeSlot>.addTencentMemberEpisodes(
            date: String,
            episodeNumbers: IntRange,
        ) {
            episodeNumbers.forEach {
                add(OfficialEpisodeSlot(it, date, "${date}T10:00:00Z", "${date}T18:00:00+08:00"))
            }
        }
    }
}

/**
 * Compares date-based revisions such as 2026-08-23-r10 numerically.
 *
 * Plain string comparison considers r10 older than r2 and permanently rejects a legitimate
 * tenth correction. Unknown formats retain conservative lexical ordering for compatibility.
 */
internal fun calendarRevisionIsAtLeast(
    candidate: String,
    existing: String,
): Boolean {
    fun parse(value: String): Pair<String, Int>? {
        val marker = value.lastIndexOf("-r")
        if (marker <= 0) return null
        val sequence = value.substring(marker + 2).toIntOrNull() ?: return null
        return value.substring(0, marker) to sequence
    }
    val next = parse(candidate)
    val current = parse(existing)
    return if (next != null && current != null) {
        next.first > current.first || next.first == current.first && next.second >= current.second
    } else {
        candidate >= existing
    }
}

@Serializable
internal data class OfficialSchedulePayload(
    val schedules: List<OfficialAiringScheduleCatalog.OfficialSeriesSchedule>,
    val supplemental: List<SupplementalCalendarEntry> = emptyList(),
)

@Serializable
data class OfficialScheduleChange(
    val tmdbId: Int,
    val title: String,
    val message: String,
    val revision: String,
    val detectedAtEpochMs: Long,
) {
    /** Keep the stored message for stable dedup keys; display old nullable-time messages readably. */
    val displayMessage: String
        get() = message.replace(Regex("\\bnull\\b", RegexOption.IGNORE_CASE), "待公布")
}

internal fun scheduleBroadcastTimeChangeMessage(
    previousTime: String?,
    previousZone: String?,
    nextTime: String?,
    nextZone: String?,
): String? {
    if (previousTime == nextTime && previousZone == nextZone) return null

    fun label(
        time: String?,
        zone: String?,
    ): String {
        val clock = time?.takeIf(String::isNotBlank) ?: return "待公布"
        return if (previousTime != null && nextTime != null && previousZone != nextZone) {
            "$clock（${zone?.takeIf(String::isNotBlank) ?: "时区待公布"}）"
        } else {
            clock
        }
    }
    return "播出时间由 ${label(previousTime, previousZone)} 调整为 ${label(nextTime, nextZone)}"
}

data class OfficialScheduleDiagnostics(
    val revision: String,
    val lastSuccessfulRefreshEpochMs: Long,
    val seriesCount: Int,
    val remoteConfigured: Boolean,
)
