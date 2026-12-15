package com.yfuse.feature.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.core.account.canUseWatchTogether
import com.yfuse.core.data.CalendarIdentityAmbiguousException
import com.yfuse.core.data.CalendarReminderMode
import com.yfuse.core.data.TmdbSeriesIdentityCandidate
import com.yfuse.core.data.rankServerSources
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.AnimatedColorContent
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ArtworkAccent
import com.yfuse.core.designsystem.ArtworkPageTheme
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.DialogPresence
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.HeroPageFade
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.OverlayPage
import com.yfuse.core.designsystem.SkeletonHandoff
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.ToastAction
import com.yfuse.core.designsystem.ZoomBackAnchor
import com.yfuse.core.designsystem.backdropSource
import com.yfuse.core.designsystem.cinemaDetailArrival
import com.yfuse.core.designsystem.liftOverHero
import com.yfuse.core.designsystem.lightOnAppear
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.playerArtworkOnClick
import com.yfuse.core.designsystem.rememberAnimatedArtworkAccent
import com.yfuse.core.designsystem.rememberAnimatedColorState
import com.yfuse.core.designsystem.rememberArtworkPageColor
import com.yfuse.core.designsystem.rememberBackdropState
import com.yfuse.core.designsystem.zoomBackAnchor
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.ServerSource
import com.yfuse.core.model.capabilities
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.network.HeroArtworkRequest
import com.yfuse.core.network.currentPlaybackNetworkClass
import com.yfuse.core.network.playbackNetworkClasses
import com.yfuse.core.network.toUserMessage
import com.yfuse.core.offline.OfflineBatchMode
import com.yfuse.core.sync.WatchInvite
import com.yfuse.core.sync.WatchTogetherState
import com.yfuse.core.sync.parseEpisodeWatchKey
import com.yfuse.core.sync.watchKey
import com.yfuse.core.sync.watchMatchKeys
import com.yfuse.core.util.rememberPosterCardSharer
import com.yfuse.core.util.rememberShareHandler
import com.yfuse.feature.extras.DetailThemeSong
import com.yfuse.feature.extras.inlineTrailerUrls
import com.yfuse.feature.library.posterShareCard
import com.yfuse.feature.player.PlaybackSelection
import com.yfuse.feature.player.PlaybackSelectionState
import com.yfuse.feature.watch.WatchInviteShareSheet
import kotlinx.coroutines.launch
import com.yfuse.core.designsystem.ThemeText as Text

/** Height of the collapsing top bar's content row, above the status bar inset. */
internal val TopBarHeight = 52.dp

/** The sheet's own rhythm — above the title block, and between it and everything after. */
internal val SheetGap = 18.dp

/** The hero overlap is measured through the premium primary play key. */
internal val DetailPlayButtonHeight = 52.dp

/** Keep the hero artwork visible for 20dp below the primary play button. */
internal val PlayButtonHeroOverlap = SheetGap + DetailPlayButtonHeight + 20.dp

/**
 * A one-line title with year, rating and genre under it. Only the seed for the measured
 * lift, so being a little out costs one frame of settling and nothing else.
 */
internal val TypicalCaptionHeight = 116.dp

/**
 * A player selection is consumed only after this detail screen can resolve it.
 *
 * The player may publish its selection before either the initial playable episode or the
 * cross-server comparison has arrived. Returning false leaves the one-shot pending so the
 * surrounding [LaunchedEffect] can try again when those asynchronous inputs change.
 */
internal fun shouldApplyPlaybackSelection(
    selection: PlaybackSelectionState,
    appliedSelection: PlaybackSelectionState?,
    detailReady: Boolean,
    playServerId: String?,
    currentRootItemId: String?,
    playTargetReady: Boolean,
    sources: List<ServerSource>,
): Boolean {
    if (!detailReady || selection == appliedSelection) return false
    val serverId = selection.serverId ?: return false
    val selectionItemId = selection.itemId ?: return false
    val selectionRootItemId = selection.seriesId ?: selectionItemId
    return if (playServerId == serverId) {
        playTargetReady && currentRootItemId == selectionRootItemId
    } else {
        sources.any { source ->
            source.serverId == serverId &&
                (source.itemId == selectionRootItemId || source.itemId == selectionItemId) &&
                source.reachable &&
                source.source != null
        }
    }
}

/** What 一起看 on the detail page does, given the room this device is already in. */
internal enum class WatchRoomAction { Create, Share, ConfirmReplace }

/**
 * Creating a room leaves the current one first, so tapping 一起看 while in a room for this title
 * used to rebuild it under a new code, leaving everyone who had joined behind the old one. A room
 * for this title is shared again instead, one for another title is only left once the person
 * agrees, and a room whose title is not known yet is shared rather than left.
 *
 * [titleKeys] are all the names the page's title answers to ([detailWatchKeys]): the room names
 * what the host's library calls it, and once playing a show it names the episode, `tmdb:1399/s1e1`,
 * where the show's page is `tmdb:1399`. One exact key made every show's own room look foreign.
 */
internal fun watchRoomAction(
    state: WatchTogetherState,
    titleKeys: Collection<String>,
): WatchRoomAction {
    val roomKey = state.mediaKey?.takeIf(String::isNotBlank)
    return when {
        state.roomCode == null -> WatchRoomAction.Create
        roomKey == null || roomKey in titleKeys -> WatchRoomAction.Share
        parseEpisodeWatchKey(roomKey)?.seriesKey?.let { it in titleKeys } == true -> WatchRoomAction.Share
        else -> WatchRoomAction.ConfirmReplace
    }
}

/**
 * Every name [detail] answers to in a room: its own provider ids and server id, and on an episode
 * page its show's — the server id always, the TMDB id once the show is followed ([seriesTmdbId]).
 */
internal fun detailWatchKeys(
    detail: MediaDetail,
    seriesTmdbId: String?,
): Set<String> =
    buildSet {
        addAll(watchMatchKeys(ownProviderIds = detail.providerIds, fallbackId = detail.id))
        seriesTmdbId?.let { add("tmdb:$it") }
        detail.seriesId?.let { add("emby:$it") }
    }

/** The selected visual target puts the glass summary over the lower third of the hero. */
@Composable
fun DetailScreen(component: DetailComponent) {
    val rawState by component.store.states.collectAsState(component.store.state)
    val series = rawState.detail?.let { if (it.type.equals("Series", true)) it.id else it.seriesId }
    val spoiler =
        rememberSpoilerChoice(
            rawState.server?.id ?: component.serverId,
            series,
            rawState.detail?.airingCalendarTmdbId(),
        )
    var revealed by remember(spoiler) { mutableStateOf<String?>(null) }
    val state =
        remember(rawState, spoiler.enabled, revealed) {
            if (!spoiler.enabled) {
                rawState
            } else {
                rawState.copy(
                    detail =
                        rawState.detail?.let { detail ->
                            if (detail.type.equals("Episode", true) && !detail.played && revealed != detail.id) {
                                detail.copy(
                                    title = detail.seriesName ?: HIDDEN_EPISODE,
                                    overview = null,
                                    backdropTags = emptyList(),
                                    backdropTag = null,
                                    posterTag = null,
                                    trickplay = null,
                                )
                            } else {
                                detail
                            }
                        },
                    episodes = rawState.episodes.map { if (it.id == revealed) it else it.withoutSpoilers() },
                )
            }
        }
    val playbackSelection by PlaybackSelection.state.collectAsState()
    val palette = LocalPalette.current
    val detail = rememberRatedDetail(state.detail, state.server?.id)
    val pageArtwork = state.pageArtwork
    val artworkDetail = pageArtwork?.detail ?: detail
    val artworkServer = if (pageArtwork != null) pageArtwork.server else state.server
    val artworkServerId = artworkServer?.id ?: component.serverId
    val cinemaArtwork = rememberCinemaDetailArtwork(artworkServerId, component.itemId)
    LaunchedEffect(component, detail != null) {
        if (detail != null) {
            // Record after a content composition has crossed a frame, not just after HTTP returned.
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            component.recordFirstContentFrame()
        }
    }
    val baseUrl = state.server?.baseUrl.orEmpty()
    // Emby answers 401 for artwork without it when the server requires authentication, so
    // every image on this page — hero, 艺术图, 剧集, 主演, 相关推荐 — is built with it.
    val accessToken = state.server?.accessToken.orEmpty()
    val playBaseUrl = state.playServer?.baseUrl ?: baseUrl
    val playAccessToken = state.playServer?.accessToken ?: accessToken
    // Episode details carry the episode title in `title` and the show's name separately.
    // The artwork is the show's visual identity, so its caption and collapsed bar use the
    // show name; episode coordinates remain on the play action below.
    val displayTitle =
        detail
            ?.let { item ->
                if (item.type == "Episode") {
                    item.seriesName?.takeIf { it.isNotBlank() } ?: item.title
                } else {
                    item.title
                }
            }.orEmpty()

    val artworkBaseUrl = artworkServer?.baseUrl.orEmpty()
    val artworkAccessToken = artworkServer?.accessToken
    val posterUrl =
        artworkDetail?.let { EmbyImages.poster(artworkBaseUrl, it, accessToken = artworkAccessToken) }
    val heroIdentity = remember(artworkServerId, artworkDetail?.id) { artworkServerId to artworkDetail?.id }
    val sharedHeroKey =
        artworkDetail?.let {
            MediaSharedElementKey(
                serverId = artworkServerId,
                itemId = it.id,
            )
        }
    var resolvedHeroUrl by remember(heroIdentity, artworkDetail?.posterTag, artworkDetail?.backdropTag) {
        mutableStateOf<String?>(null)
    }
    val artworkColorUrl = resolvedHeroUrl
    val artworkFallback = remember(heroIdentity) { detailArtworkFallbackColor(heroIdentity) }
    val detailAccentState =
        rememberAnimatedArtworkAccent(
            url = artworkColorUrl,
            fallback = artworkFallback,
            darkTheme = palette.isDark,
            identity = heroIdentity,
        )
    // The settled accent. Sections and overlays take it as it is and recompose once when the
    // artwork's colour arrives; following the 500ms blend recomposed every one of them on every
    // frame. The blend itself is painted where it shows: the rating and the 简介 link read it
    // while drawing, and the play key and top bar follow it in their own small scopes.
    val detailAccent = detailAccentState.target
    var seasonPickerOpen by remember { mutableStateOf(false) }
    // Where the season title sits; the floating season list opens from it.
    val seasonPickerAnchor = remember { SeasonPickerAnchor() }
    // The season whose episodes the rail is showing. It trails the selection while a newly picked
    // season loads: the header already names that season, the cards are still the last one's.
    val listedSeasonId = state.listedSeasonId
    var overviewExpanded by remember(component.itemId) { mutableStateOf(false) }
    // Hoisted out of the list: the hero badges what this copy is, and 媒体信息 at the foot
    // of the page spells the same file out — one answer to "which file", read twice.
    val serverVersions = state.playTarget?.versions.orEmpty()
    val playableVersions = remember(serverVersions) { serverVersions.bestVersionsFirst() }
    // Resolved against the server's own order, not the sorted one: the fallback is "whatever
    // the server lists first", which is also what an unqualified stream request returns.
    val selectedVersion =
        serverVersions.firstOrNull { it.id == state.selectedVersionId }
            ?: serverVersions.firstOrNull()
    // 资源 has to describe the file that will play, not the server's default — see `describing`.
    val sourceHealth by component.dependencies.serverHealthMonitor.health
        .collectAsState()
    val smartSourceRanking by component.dependencies.playbackPreferences.smartCrossServerSource
        .collectAsState()
    // ConnectivityManager costs two or three binder round-trips; read it once per screen and then
    // only when the default network actually changes.
    val initialSourceNetwork = remember { currentPlaybackNetworkClass() }
    val sourceNetwork by
        remember { playbackNetworkClasses() }
            .collectAsState(initial = initialSourceNetwork)
    val comparableSources =
        remember(
            state.sources,
            state.playServer,
            state.playSourceDetail?.id,
            sourceHealth,
            smartSourceRanking,
            sourceNetwork,
            selectedVersion,
            state.selectedSourceServerId,
            state.selectedSourceItemId,
        ) {
            // Restate first, then rank the facts the cards actually display. Sorting the old
            // default and rewriting it afterwards could leave a selected 720p copy wearing Best
            // while a visible 1080p copy sat behind it.
            state.sources
                .withResolvedCurrentSource(
                    version = selectedVersion,
                    serverId = state.playServer?.id,
                    serverName = state.playServer?.serverName,
                    itemId = state.playSourceDetail?.id,
                ).describing(
                    version = selectedVersion,
                    selectedServerId = state.selectedSourceServerId,
                    selectedItemId = state.selectedSourceItemId,
                ).let { sources ->
                    if (smartSourceRanking) {
                        rankServerSources(
                            sources = sources,
                            health = sourceHealth,
                            network = sourceNetwork,
                        ).map { it.source }
                    } else {
                        sources.bestSourcesFirst()
                    }
                }
        }
    val sourcePresentation =
        sourceSelectionPresentation(
            sources = comparableSources,
            selectedServerId = state.selectedSourceServerId,
            selectedItemId = state.selectedSourceItemId,
            selectedVersionName = selectedVersion?.name?.ifBlank { selectedVersion.qualityLabel },
            health = sourceHealth,
            network = sourceNetwork,
            smartRanking = smartSourceRanking,
        )
    // The action describes what will play. Server identity belongs to 资源; putting it here
    // made labels such as "WordPress · S1 E3" look like episode metadata.
    val playDetailLine =
        remember(state.playTarget) {
            val target = state.playTarget
            val coordinate =
                target?.episodeNumber?.let { episodeNumber ->
                    target.seasonNumber
                        ?.takeIf { it > 1 }
                        ?.let { seasonNumber -> "第 $seasonNumber 季 · 第 $episodeNumber 集" }
                        ?: "第 $episodeNumber 集"
                }
            listOfNotNull(
                coordinate,
                target?.runtimeMinutes?.takeIf { coordinate != null }?.let(::runtimeLabel),
            ).joinToString(" · ").takeIf { it.isNotBlank() }
        }

    val watchTogether = component.dependencies.watchTogether
    val detailScope = rememberCoroutineScope()
    val followedSeries by component.dependencies.calendarFollowStore.followed
        .collectAsState()
    val watchPreferences = component.dependencies.watchTogetherPreferences
    val accountState by component.dependencies.account.state
        .collectAsState()
    val watchAvailable = accountState.canUseWatchTogether() && !state.catalogPlayback
    val watchState by watchTogether.state.collectAsState()
    val watchEndpoint by watchPreferences.endpoint.collectAsState()
    val share = rememberShareHandler()
    var shareSheetOpen by remember { mutableStateOf(false) }
    var replaceRoomConfirmOpen by remember { mutableStateOf(false) }
    var seriesPlayedConfirmOpen by remember { mutableStateOf(false) }
    // A show is every episode's history and resume point in one tap, so it asks first — from the key
    // under 播放 and from both of 更多's menus alike.
    val togglePlayed = {
        if (detail?.type.equals("Series", ignoreCase = true)) {
            seriesPlayedConfirmOpen = true
        } else {
            component.store.accept(DetailIntent.TogglePlayed)
        }
    }
    var moreSheetOpen by remember { mutableStateOf(false) }
    var metadataEditorOpen by remember { mutableStateOf(false) }
    // The range the 下载 sheet opens on; null while it is closed.
    var downloadRange by remember(component) { mutableStateOf<OfflineBatchMode?>(null) }
    val openDownload: (OfflineBatchMode) -> Unit = { range -> downloadRange = range }
    val sharer = rememberPosterCardSharer()
    // The episode rows' 浮起菜单, swipes and 长按拖选, and what of the season is downloaded.
    val episodeRowActions = rememberEpisodeRowActions(component, state.playServer?.id)
    // The top bar's 投屏 and its device list; null where this platform cannot cast.
    val cast = rememberDetailCast(component).takeUnless { state.catalogPlayback }
    // 预告片: a key under 播放 while the title has one — see DetailTrailers. 主题曲 plays itself.
    var trailerStarted by androidx.compose.runtime.saveable
        .rememberSaveable(component) { mutableStateOf(false) }
    val trailers =
        rememberDetailTrailers(component, displayTitle) {
            trailerStarted = true
            com.yfuse.feature.extras
                .silenceThemeSong()
        }
    DetailThemeSong(component, trailerStarted)
    var organizationSheetOpen by remember { mutableStateOf(false) }
    var sourceListOpen by remember { mutableStateOf(false) }
    var allEpisodesOpen by remember { mutableStateOf(false) }
    // The rail 全部剧集 opens out of, and folds back into when that page is pulled down.
    val allEpisodesSource = remember { ZoomBackAnchor() }
    var airingCalendarOpen by remember { mutableStateOf(false) }
    var airingCalendarReload by remember { mutableStateOf(0) }
    var airingCalendarLoading by remember(detail?.id) { mutableStateOf(false) }
    var airingCalendarDays by remember(detail?.id) { mutableStateOf<List<CalendarDay>>(emptyList()) }
    var airingCalendarError by remember(detail?.id) { mutableStateOf<String?>(null) }
    var airingCalendarCandidates by remember(detail?.id) {
        mutableStateOf<List<TmdbSeriesIdentityCandidate>>(emptyList())
    }
    var followAfterIdentitySelection by remember(detail?.id) { mutableStateOf(false) }
    val detailFollow =
        detail?.let { item ->
            val directTmdb = item.airingCalendarTmdbId()
            followedSeries.firstOrNull { followed ->
                (directTmdb != null && followed.tmdbId == directTmdb) ||
                    (followed.seriesItemId == item.id && followed.serverId == (state.server?.id ?: component.serverId))
            }
        }
    val detailIsFollowed = detailFollow != null
    // An episode page holds only the episode's own ids. A followed show — 追剧, or one the library
    // tracks by itself — has recorded the series' TMDB id, which is what its TMDB page is under.
    val seriesTmdbId =
        detail
            ?.takeIf { it.type.equals("Episode", ignoreCase = true) }
            ?.seriesId
            ?.let { seriesId ->
                followedSeries.firstOrNull { followed ->
                    followed.seriesItemId == seriesId &&
                        (followed.serverId == null || followed.serverId == (state.server?.id ?: component.serverId))
                }
            }?.tmdbId
            ?.takeIf { it > 0 }
            ?.toString()
    val downloadAvailable = state.canOfferDownload
    val catalogError =
        component.catalog
            ?.resources
            ?.collectAsState()
            ?.value
            ?.error
            ?.takeIf { state.catalogPlayback }
    val serverFavoriteAvailable =
        state.server != null &&
            state.playServer
                ?.kind
                ?.capabilities()
                ?.favorites != false
    // 下载第 2 季（10 集）… in 更多: only where 播放 opens an episode, whose season can be taken whole.
    val seasonDownloadLabel =
        state.playTarget?.seriesId?.let { listedSeasonLabel(state.episodesForDownload, state.seasons) }

    LaunchedEffect(airingCalendarOpen, airingCalendarReload, detail?.id) {
        val target = detail ?: return@LaunchedEffect
        if (!airingCalendarOpen || !target.type.equals("Series", ignoreCase = true)) return@LaunchedEffect
        airingCalendarLoading = true
        airingCalendarError = null
        component
            .loadSeriesAiringCalendar(target, forceRefresh = airingCalendarReload > 0) { preview ->
                airingCalendarDays =
                    preview
            }.onSuccess { airingCalendarDays = it }
            .onFailure { error ->
                if (error is CalendarIdentityAmbiguousException) {
                    airingCalendarCandidates = error.candidates
                    airingCalendarError = error.message
                } else {
                    airingCalendarError = error.toUserMessage("播出日历加载失败，请重试")
                }
            }
        airingCalendarLoading = false
    }

    // Mirroring the player's selection is a one-shot per *new* selection, not a standing
    // rule. The value already present when this page is created belongs to an older player
    // session and must not override the server from the navigation request. Keeping it as
    // the initial applied value still lets the player update this existing page while it is
    // covered, including episode/version changes made before the user returns.
    //
    // `state.playTarget?.versions` used to be a key, and selecting an episode is precisely
    // what changes it — so every manual switch re-ran this effect, which pushed the episode
    // the *player* had last played straight back over the one just tapped. Returning from
    // the player therefore froze the episode list on that episode: the selection was applied,
    // reverted, and applied again on every attempt.
    var appliedSelection by remember { mutableStateOf<PlaybackSelectionState?>(playbackSelection) }
    LaunchedEffect(
        playbackSelection,
        state.detail,
        state.sources,
        state.episodes,
        state.playServer,
        state.playTarget,
    ) {
        // Do not consume the one-shot until the store has enough data to act on it. The old
        // code marked it applied as soon as the title detail arrived; if cross-server sources
        // or the playable episode were still loading, SyncPlaybackSelection did nothing and
        // every later re-run skipped the selection forever.
        if (
            !shouldApplyPlaybackSelection(
                selection = playbackSelection,
                appliedSelection = appliedSelection,
                detailReady = state.detail != null,
                playServerId = state.playServer?.id,
                currentRootItemId =
                    state.playSourceDetail?.let { source ->
                        if (source.type == "Episode") source.seriesId ?: source.id else source.id
                    },
                playTargetReady = state.playTarget != null,
                sources = state.sources,
            )
        ) {
            return@LaunchedEffect
        }
        val syncedServerId = playbackSelection.serverId ?: return@LaunchedEffect
        val syncedItemId = playbackSelection.itemId ?: return@LaunchedEffect
        component.store.accept(
            DetailIntent.SyncPlaybackSelection(
                serverId = syncedServerId,
                itemId = syncedItemId,
                versionId = playbackSelection.versionId,
            ),
        )
        appliedSelection = playbackSelection
    }

    // 影视详情页 has always coloured its own controls from the poster; under 跟随封面 that
    // becomes the page's whole accent, so chips, switches and sheets follow it too.
    ArtworkAccent(detailAccent) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val preferredHeroHeight = maxHeight * if (maxWidth > maxHeight) 0.72f else 0.64f
            // Lift the measured caption and the primary action over the artwork. The backdrop
            // continues 20dp below 播放, while the blend into the page still begins at the
            // artwork's physical lower edge.
            var captionLift by remember {
                mutableStateOf(TypicalCaptionHeight + SheetGap + PlayButtonHeroOverlap)
            }
            // A larger caption must grow the artwork instead of rising behind Back/More.
            // Measure the real title block so long names, accessibility text and badges
            // all leave the same status-bar and toolbar clearance on short windows.
            val statusBarHeight = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
            val heroHeight = preferredHeroHeight.coerceAtLeast(captionLift + statusBarHeight + TopBarHeight)
            val heroHeightPx = with(density) { heroHeight.toPx() }
            val request = HeroArtworkRequest.forFrame(with(density) { maxWidth.toPx() }, heroHeightPx)
            val heroUrls =
                remember(artworkBaseUrl, artworkAccessToken, artworkDetail, request) {
                    artworkDetail
                        ?.let {
                            request.urls(
                                EmbyImages.poster(artworkBaseUrl, it, request.posterHeight, artworkAccessToken),
                                EmbyImages.backdrop(artworkBaseUrl, it, request.backdropWidth, artworkAccessToken),
                            )
                        }.orEmpty()
                }

            // Automatically sample the lower dissolve band of the active hero artwork so the
            // page background blends seamlessly into the top poster in both light and dark modes.
            val sampledDetailPageColor =
                rememberArtworkPageColor(
                    url = artworkColorUrl,
                    targetAspectRatio =
                        if (heroHeight > 0.dp) maxWidth.value / heroHeight.value else 1f,
                    fadeFraction =
                        if (heroHeight > 0.dp) {
                            (HeroPageFade.value / heroHeight.value).coerceIn(0.05f, 0.6f)
                        } else {
                            0.25f
                        },
                )
            val detailSurface =
                remember(sampledDetailPageColor) {
                    sampledDetailPageColor?.let {
                        com.yfuse.core.designsystem
                            .cinemaArtworkPageSurface(it)
                    }
                        ?: com.yfuse.core.designsystem.DarkPalette.background
                }
            val detailSurfaceState = rememberAnimatedColorState(detailSurface, Motion.ACCENT)
            val detailPlayColor =
                remember(detailAccent, detailSurface, sampledDetailPageColor) {
                    val tint = if (sampledDetailPageColor == null) Color(0xFF9AA9BB) else detailAccent
                    harmonizeDetailPlayButtonColor(tint, detailSurface, darkTheme = true)
                }

            val detailPlayColorState = rememberAnimatedColorState(detailPlayColor)
            ArtworkPageTheme(
                background = detailSurface,
                artworkAccent = detailAccent,
            ) {
                val pagePalette = LocalPalette.current

                // A different detail route must always start at its hero. Keying the state by the
                // route item also prevents a newly opened title inheriting the previous title's offset.
                // Saveable, not just remembered: detail -> related detail -> back used to land back
                // at the hero because plain `remember` does not survive the child route's push.
                val listState =
                    rememberSaveable(component.itemId, saver = LazyListState.Saver) { LazyListState() }
                val detailBackdrop = rememberBackdropState()
                val routeVisible = LocalRouteVisible.current
                // The season list follows its title, but not off the page: scrolling closes it.
                LaunchedEffect(listState) {
                    snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
                        if (scrolling) seasonPickerOpen = false
                    }
                }
                val (overscrollPull, overscrollConnection) =
                    rememberOverscrollPull(
                        LocalAccessibilityOptions.current.reduceMotion,
                    )
                val heroScroll = rememberHeroScroll(listState, heroHeightPx, overscrollPull)
                val heroInView by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
                val trailerUrls = remember(trailers.trailers) { inlineTrailerUrls(trailers.trailers) }
                val visibleTrailers =
                    if (routeVisible &&
                        heroInView &&
                        !state.resolvingPlay &&
                        !allEpisodesOpen &&
                        !overviewExpanded &&
                        !trailers.choosing &&
                        trailers.launcher.queued == null
                    ) {
                        trailerUrls
                    } else {
                        emptyList()
                    }
                val topBarProgress =
                    rememberTopBarProgress(
                        listState = listState,
                        heroHeightPx = heroHeightPx,
                        density = density,
                        // Take over before the lifted title reaches the status bar.
                        takeoverInset = captionLift + TopBarHeight,
                    )
                val barSolid by remember(topBarProgress) { derivedStateOf { topBarProgress.value > 0.5f } }
                // The skeleton's replacement rises into place in order: artwork, then the
                // title sheet, then the synopsis. Already-loaded pages compose at rest.

                StatusBarIconStyle(darkIcons = !pagePalette.isDark && (detail == null || barSolid))

                // The only opaque ground on the page. Hero, sheet and tail all reveal this exact colour.
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawBehind { drawRect(detailSurfaceState.value) },
                )

                // Still composed under 全部剧集, where a screen reader would walk on through the page
                // and its top bar. Given back once that layer starts to leave, which the reader no
                // longer finds.
                val underAllEpisodes =
                    if (allEpisodesOpen) {
                        Modifier
                            .clearAndSetSemantics {}
                            .focusProperties { canFocus = false }
                    } else {
                        Modifier
                    }

                Box(
                    Modifier.fillMaxSize().backdropSource(
                        detailBackdrop,
                        // The floating keys sample the hero even with the collapsed bar fully transparent.
                        record = { routeVisible && !allEpisodesOpen },
                    ),
                ) {
                    if (cinemaArtwork != null) {
                        CinemaDetailHero(
                            cinemaArtwork,
                            heroUrls,
                            displayTitle,
                            heroHeight,
                            detailSurfaceState,
                            heroScroll,
                            visibleTrailers,
                        ) {
                            resolvedHeroUrl = it
                        }
                    }
                    SkeletonHandoff(
                        loading = detail == null && state.error == null,
                        modifier = Modifier.fillMaxSize().then(underAllEpisodes),
                        skeleton = { DetailSkeleton(heroHeight, artworkBehind = cinemaArtwork != null) },
                    ) {
                        when {
                            detail == null ->
                                ErrorState(
                                    message = state.error ?: "加载失败",
                                    onRetry = { component.store.accept(DetailIntent.Retry) },
                                    modifier = Modifier.align(Alignment.Center),
                                )

                            else ->
                                LazyColumn(
                                    Modifier
                                        .fillMaxSize()
                                        .nestedScroll(overscrollConnection),
                                    state = listState,
                                    contentPadding = PaddingValues(bottom = Dimens.contentBottom),
                                ) {
                                    motionItem(key = "hero") {
                                        if (cinemaArtwork != null) {
                                            Box(Modifier.fillMaxWidth().height(heroHeight))
                                        } else {
                                            Box(Modifier.lightOnAppear(enhancedOnly = true)) {
                                                Hero(
                                                    urls = heroUrls,
                                                    title = displayTitle,
                                                    height = heroHeight,
                                                    surfaceColor = detailSurfaceState,
                                                    animationKey = "detail-hero-${artworkDetail?.id}",
                                                    sharedKey = sharedHeroKey,
                                                    scroll = heroScroll,
                                                    trailerUrls = visibleTrailers,
                                                    onResolvedUrl = { resolvedHeroUrl = it },
                                                )
                                            }
                                        }
                                    }

                                    motionItem(key = "sheet") {
                                        Column(
                                            Modifier
                                                .fillMaxWidth()
                                                .cinemaDetailArrival()
                                                .liftOverHero(captionLift)
                                                .padding(horizontal = Dimens.pageHorizontal)
                                                .padding(top = SheetGap),
                                            verticalArrangement = Arrangement.spacedBy(SheetGap),
                                        ) {
                                            TitleBlock(
                                                detail = detail,
                                                title = displayTitle,
                                                source = state.playSourceDetail?.source ?: detail.source,
                                                onReadOverview = { overviewExpanded = true },
                                                // A series has no file of its own, so its 杜比 facts belong to
                                                // the episode 继续观看 would open — which is the copy the badge
                                                // would be describing anyway.
                                                version = selectedVersion ?: state.playTarget?.versions?.firstOrNull(),
                                                logoUrl =
                                                    EmbyImages.logo(
                                                        baseUrl,
                                                        detail.id,
                                                        accessToken = accessToken,
                                                    ),
                                                modifier =
                                                    Modifier.onSizeChanged {
                                                        captionLift = with(density) { it.height.toDp() } +
                                                            SheetGap + PlayButtonHeroOverlap
                                                    },
                                            )
                                            // Built out here rather than in the colour scope below: the play key
                                            // repaints on every frame of its blend, the keys stay the same list.
                                            val actionKeys =
                                                detailPageActionKeys(
                                                    state,
                                                    episodeRowActions.downloads,
                                                    accept = component.store::accept,
                                                    onTogglePlayed = togglePlayed,
                                                ) { openDownload(OfflineBatchMode.Current) } +
                                                    listOfNotNull(trailers.key)
                                            AnimatedColorContent(detailPlayColorState) { detailPlayColor ->
                                                DetailActionDock(
                                                    accent = detailPlayColor,
                                                    label =
                                                        when {
                                                            catalogError != null -> "重新查找片源"
                                                            state.playPositionTicks > 0L -> "继续播放"
                                                            else -> "播放"
                                                        },
                                                    detailLine = catalogError ?: playDetailLine,
                                                    resumeTimeLabel = formatResumePosition(state.playPositionTicks),
                                                    resolving = state.resolvingPlay,
                                                    canPlayFromStart = state.playPositionTicks > 0L,
                                                    onPlay =
                                                        playerArtworkOnClick(
                                                            sharedHeroKey,
                                                        ) { component.store.accept(DetailIntent.Play) },
                                                    onPlayFromStart =
                                                        playerArtworkOnClick(sharedHeroKey) {
                                                            component.store.accept(DetailIntent.PlayFromStart)
                                                        },
                                                    keys = actionKeys,
                                                    keyAccent = detailAccent,
                                                )
                                            }
                                        }
                                    }

                                    if (state.server != null) {
                                        motionItem(key = "server-list-owner") {
                                            Text(
                                                "收藏和稍后看保存至服务器 · 我的片单跟随当前资料",
                                                style = AppTypography.caption.regular,
                                                color = LocalPalette.current.sub,
                                                modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
                                            )
                                        }
                                    }
                                    // A season with no episodes still has a section so other seasons can be picked.
                                    if (detail.type.equals("Series", ignoreCase = true) ||
                                        state.episodes.isNotEmpty() ||
                                        state.seasons.size > 1
                                    ) {
                                        if (series != null) {
                                            motionItem(key = "spoilers") {
                                                SpoilerOptions(spoiler, rawState.episodes, revealed) { revealed = it }
                                            }
                                        }
                                        motionItem(key = "episodes") {
                                            Box(Modifier.zoomBackAnchor(allEpisodesSource)) {
                                                EpisodeSection(
                                                    baseUrl = playBaseUrl,
                                                    accessToken = playAccessToken,
                                                    episodes = state.episodes,
                                                    seriesPosterUrl = posterUrl,
                                                    selectedEpisodeId = state.selectedEpisodeId,
                                                    accent = detailAccent,
                                                    seasonLabel =
                                                        state.seasons
                                                            .firstOrNull { it.id == state.selectedSeasonId }
                                                            ?.name
                                                            ?: "剧集",
                                                    availableEpisodeCount = state.episodes.size,
                                                    seasonCount = state.seasons.size,
                                                    seasonLoading = state.episodesLoading,
                                                    error = state.episodesError,
                                                    onRetry = { component.store.accept(DetailIntent.RetryEpisodes) },
                                                    listedSeasonId = listedSeasonId,
                                                    pickerOpen = seasonPickerOpen,
                                                    onTogglePicker = { seasonPickerOpen = !seasonPickerOpen },
                                                    onPickerAnchor = { seasonPickerAnchor.bounds = it },
                                                    onManageProgress = {
                                                        component.store.accept(DetailIntent.OpenProgressManager)
                                                    },
                                                    onOpenCalendar = { airingCalendarOpen = true },
                                                    onPlayEpisode = { episode ->
                                                        com.yfuse.core.designsystem.PlayerArtworkOrigins.begin(
                                                            sharedHeroKey,
                                                        )
                                                        component.store.accept(
                                                            DetailIntent.SelectEpisode(
                                                                episode.id,
                                                                episode.resumePositionTicks ?: 0L,
                                                            ),
                                                        )
                                                    },
                                                    onSeeAll = { allEpisodesOpen = true },
                                                    rowActions = episodeRowActions,
                                                )
                                            }
                                        }
                                    }

                                    component.catalog?.let { catalog ->
                                        motionItem(key = "catalog-sources") {
                                            DetailCatalogResources(
                                                catalog,
                                                selected = state.catalogPlayback,
                                                onSelect = {
                                                    component.store.accept(
                                                        DetailIntent.SelectCatalogSource(it),
                                                    )
                                                },
                                                onCoordinate = { season, episode ->
                                                    component.store.accept(
                                                        DetailIntent.SelectCatalogCoordinate(season, episode),
                                                    )
                                                },
                                                modifier = Modifier.sectionPadding(),
                                            )
                                        }
                                    }
                                    if (state.server != null ||
                                        comparableSources.isNotEmpty() ||
                                        state.sourcesLoading ||
                                        state.sourcesError != null
                                    ) {
                                        motionItem(key = "sources") {
                                            SourceSection(
                                                sources = comparableSources,
                                                pendingSource = state.pendingSource,
                                                presentation = sourcePresentation,
                                                sourceHealth = sourceHealth,
                                                loading = state.sourcesLoading,
                                                onRetry = { component.store.accept(DetailIntent.RetrySources) },
                                                selectedServerId = state.selectedSourceServerId,
                                                selectedItemId = state.selectedSourceItemId,
                                                accent = detailAccent,
                                                onSelect = { serverId, itemId ->
                                                    component.store.accept(DetailIntent.SelectSource(serverId, itemId))
                                                },
                                                onSeeAll = { sourceListOpen = true },
                                                modifier = Modifier.padding(top = 12.dp),
                                            )
                                        }
                                    }

                                    if (playableVersions.isNotEmpty()) {
                                        motionItem(key = "versions") {
                                            VersionSection(
                                                versions = playableVersions,
                                                onTrial = { component.store.accept(DetailIntent.Play) },
                                                selectedId = state.selectedVersionId,
                                                accent = detailAccent,
                                                onSelect = {
                                                    component.store.accept(DetailIntent.SelectVersion(it))
                                                },
                                                modifier = Modifier.padding(top = Dimens.sectionGap),
                                            )
                                        }
                                    }

                                    // The tracks of whatever file will actually open. A film's own, or, for a
                                    // series, the episode 继续观看 resolves to — the same copy the 杜比 badge
                                    // above describes.
                                    val playableVersion = selectedVersion
                                    if (playableVersion != null &&
                                        (
                                            playableVersion.audioTracks.size > 1 ||
                                                playableVersion.subtitleTracks.isNotEmpty()
                                        )
                                    ) {
                                        motionItem(key = "tracks") {
                                            TrackSection(
                                                version = playableVersion,
                                                audioLanguage = state.preferredAudioLanguage,
                                                audioOrdinal = state.preferredAudioOrdinal,
                                                subtitleLanguage = state.preferredSubtitleLanguage,
                                                subtitleOrdinal = state.preferredSubtitleOrdinal,
                                                accent = detailAccent,
                                                onSelectAudio = { choice ->
                                                    component.store.accept(
                                                        DetailIntent.SelectAudioLanguage(choice.value, choice.ordinal),
                                                    )
                                                },
                                                onSelectSubtitle = { choice ->
                                                    component.store.accept(
                                                        DetailIntent.SelectSubtitleLanguage(
                                                            choice.value,
                                                            choice.ordinal,
                                                        ),
                                                    )
                                                },
                                                modifier = Modifier.padding(top = Dimens.sectionGap),
                                            )
                                        }
                                    }

                                    if (detail.genres.isNotEmpty()) {
                                        motionItem(key = "genres") {
                                            GenreSection(
                                                detail.genres,
                                                Modifier.sectionPadding(),
                                                onGenreClick = component::searchFor,
                                            )
                                        }
                                    }

                                    if (detail.backdropTags.isNotEmpty()) {
                                        motionItem(key = "artwork") {
                                            ArtworkSection(
                                                // Whichever item owns the artwork — the episode's own, or the
                                                // show's when the episode has none. The index addresses that
                                                // item's backdrop list, so it has to be that item's id.
                                                baseUrl = baseUrl,
                                                accessToken = accessToken,
                                                itemId = detail.backdropItemId,
                                                tags = detail.backdropTags,
                                                modifier = Modifier.padding(top = Dimens.sectionGap),
                                            )
                                        }
                                    }

                                    val links =
                                        externalLinks(
                                            providerIds = detail.providerIds,
                                            type = detail.type,
                                            seriesTmdbId = seriesTmdbId,
                                            seasonNumber = detail.seasonNumber,
                                            episodeNumber = detail.episodeNumber,
                                        )
                                    if (links.isNotEmpty()) {
                                        motionItem(key = "links") {
                                            ExternalLinksSection(links, Modifier.sectionPadding())
                                        }
                                    }

                                    if (detail.people.isNotEmpty()) {
                                        motionItem(key = "cast") {
                                            CastRow(
                                                serverId = state.server?.id,
                                                baseUrl = baseUrl,
                                                accessToken = accessToken,
                                                people = detail.people,
                                                modifier = Modifier.padding(top = Dimens.sectionGap),
                                                onPersonClick = component::openPerson,
                                            )
                                        }
                                    }

                                    if (state.related.isNotEmpty()) {
                                        motionItem(key = "related") {
                                            RelatedSection(
                                                baseUrl = baseUrl,
                                                accessToken = accessToken,
                                                serverId = state.server?.id,
                                                items = state.related,
                                                accent = detailAccent,
                                                onOpen = { itemId ->
                                                    state.server?.id?.let { component.onOpenRelated(it, itemId) }
                                                },
                                                liftMenu =
                                                    state.server?.let { server ->
                                                        { item: MediaItem ->
                                                            component.relatedLiftMenu(
                                                                serverId = server.id,
                                                                listed = item,
                                                                backdropUrl =
                                                                    EmbyImages.backdrop(
                                                                        baseUrl,
                                                                        item,
                                                                        accessToken = accessToken,
                                                                    ),
                                                                onShare = {
                                                                    sharer.sharePosterCard(
                                                                        item.posterShareCard(
                                                                            EmbyImages.poster(
                                                                                baseUrl,
                                                                                item,
                                                                                accessToken = accessToken,
                                                                            ),
                                                                        ),
                                                                    )
                                                                },
                                                            )
                                                        }
                                                    },
                                            )
                                        }
                                    }

                                    // Last on the page: 媒体信息 is the file's technical readout — codec,
                                    // bitrate, size — which is what someone comes back for, not what they came
                                    // for. Everything above it is about the title itself.
                                    if (selectedVersion != null) {
                                        motionItem(key = "mediaInfo") {
                                            MediaInfoSection(
                                                version = selectedVersion,
                                                dateCreated = state.playTarget?.dateCreated,
                                                modifier = Modifier.padding(top = Dimens.sectionGap),
                                            )
                                        }
                                    }
                                }
                        }
                    }
                }
                AnimatedColorContent(detailPlayColorState) { detailPlayColor ->
                    DetailTopBar(
                        title = displayTitle,
                        backdrop = detailBackdrop,
                        progress = topBarProgress,
                        surfaceColor = detailSurface,
                        accent = detailPlayColor,
                        showPlay = detail != null,
                        showMore = detail != null,
                        solid = barSolid,
                        // 播放 waits on whichever key was pressed — the dock's, or this one once the
                        // dock has scrolled away — and on no second orb over the page.
                        resolving = state.resolvingPlay,
                        onBack = component.onBack,
                        onPlay = playerArtworkOnClick(sharedHeroKey) { component.store.accept(DetailIntent.Play) },
                        onMore = { moreSheetOpen = true },
                        modifier = underAllEpisodes,
                        moreMenu =
                            detail?.let { shown ->
                                {
                                    detailMoreLiftMenu(
                                        title = shown.title,
                                        played = shown.played,
                                        serverActions = state.server != null,
                                        downloadAvailable = downloadAvailable,
                                        favoriteAvailable = serverFavoriteAvailable,
                                        favorite = shown.isFavorite,
                                        watchLater = state.watchLater,
                                        onTogglePlayed = togglePlayed,
                                        onToggleFavorite = { component.store.accept(DetailIntent.ToggleFavorite) },
                                        onToggleWatchLater = { component.store.accept(DetailIntent.ToggleWatchLater) },
                                        onDownload = { openDownload(OfflineBatchMode.Current) },
                                        seasonDownload = seasonDownloadLabel,
                                        onDownloadSeason = { openDownload(OfflineBatchMode.Season) },
                                        onWatchTogether =
                                            if (watchAvailable && watchState.roomCode == null) {
                                                {
                                                    watchTogether.createRoom(
                                                        endpoint = watchEndpoint,
                                                        mediaKey = shown.providerIds.watchKey(shown.id),
                                                    )
                                                    shareSheetOpen = true
                                                }
                                            } else {
                                                null
                                            },
                                        onAllActions = { moreSheetOpen = true },
                                        onShare = { sharer.sharePosterCard(shown.shareCardAt(baseUrl, accessToken)) },
                                    )
                                }
                            },
                        cast = cast.takeIf { detail != null },
                    )
                }

                // Above the list and the top bar: it blurs the page, so it has to be a sibling
                // drawn after everything it floats over.
                SeasonPickerOverlay(
                    open = seasonPickerOpen && state.seasons.size > 1,
                    anchor = seasonPickerAnchor.bounds,
                    backdrop = detailBackdrop,
                    accent = detailAccent,
                    seasons = state.seasons.map { it.id to it.name },
                    selectedSeasonId = state.selectedSeasonId,
                    onSelectSeason = {
                        seasonPickerOpen = false
                        component.store.accept(DetailIntent.SelectSeason(it))
                    },
                    onDismiss = { seasonPickerOpen = false },
                )

                DialogPresence(
                    if (metadataEditorOpen &&
                        detail != null &&
                        state.server != null
                    ) {
                        state.server!! to detail.id
                    } else {
                        null
                    },
                ) { (srv, id) ->
                    MetadataEditorDialog(
                        server = srv,
                        itemId = id,
                        onChanged = { component.store.accept(DetailIntent.Retry) },
                        onDismiss = { metadataEditorOpen = false },
                    )
                }
                DialogPresence(if (moreSheetOpen && detail != null) detail else null) { shownDetail ->
                    DetailMoreActionsDialog(
                        title = shownDetail.title,
                        artworkUrls = heroUrls,
                        isSeries = shownDetail.type.equals("Series", ignoreCase = true),
                        followed = detailIsFollowed,
                        played = shownDetail.played,
                        isPlex = state.server?.kind == com.yfuse.core.model.MediaServerKind.Plex,
                        watchAvailable = watchAvailable,
                        // 继续分享邀请 only for a room this title can be shared into; any other room is
                        // left, after asking, for a new one.
                        watchActive =
                            watchRoomAction(watchState, detailWatchKeys(shownDetail, seriesTmdbId)) ==
                                WatchRoomAction.Share,
                        serverActions = state.server != null,
                        downloadAvailable = downloadAvailable,
                        serverFavoriteAvailable = serverFavoriteAvailable,
                        serverFavorite = shownDetail.isFavorite,
                        serverWatchLater = state.watchLater,
                        serverWatchLaterMutating = state.watchLaterMutating,
                        personalLists =
                            if (state.server != null || component.catalog != null) {
                                com.yfuse.feature.personal.rememberPersonalMediaLists(
                                    shownDetail,
                                    state.server?.id,
                                    component.catalog?.context,
                                )
                            } else {
                                null
                            },
                        onToggleServerFavorite = { component.store.accept(DetailIntent.ToggleFavorite) },
                        onToggleServerWatchLater = { component.store.accept(DetailIntent.ToggleWatchLater) },
                        onDownload = {
                            moreSheetOpen = false
                            openDownload(OfflineBatchMode.Current)
                        },
                        onCalendar = {
                            moreSheetOpen = false
                            airingCalendarOpen = true
                        },
                        onToggleFollow = {
                            moreSheetOpen = false
                            detailScope.launch {
                                component.toggleSeriesFollow(shownDetail).onFailure { error ->
                                    if (error is CalendarIdentityAmbiguousException) {
                                        followAfterIdentitySelection = true
                                        airingCalendarCandidates = error.candidates
                                        airingCalendarError = error.message
                                        airingCalendarOpen = true
                                    } else {
                                        airingCalendarError = error.toUserMessage("追剧设置失败，请重试")
                                    }
                                }
                            }
                        },
                        onTogglePlayed = {
                            moreSheetOpen = false
                            togglePlayed()
                        },
                        onOrganization = {
                            moreSheetOpen = false
                            organizationSheetOpen = true
                            component.store.accept(DetailIntent.LoadOrganizationContainers)
                        },
                        onRefresh = {
                            moreSheetOpen = false
                            detailScope.launch {
                                component.refreshServerMetadata(shownDetail)
                            }
                        },
                        onEditMetadata = {
                            moreSheetOpen = false
                            metadataEditorOpen = true
                        },
                        onAnalyze = {
                            moreSheetOpen = false
                            detailScope.launch {
                                component.analyzeServerMetadata(shownDetail)
                            }
                        },
                        // Playback is intentionally not started here. The invite sheet owns the
                        // handoff so the host can share the room before entering the player.
                        onWatchTogether = {
                            moreSheetOpen = false
                            val mediaKey = shownDetail.providerIds.watchKey(shownDetail.id)
                            when (watchRoomAction(watchState, detailWatchKeys(shownDetail, seriesTmdbId))) {
                                WatchRoomAction.Share -> shareSheetOpen = true
                                WatchRoomAction.ConfirmReplace -> replaceRoomConfirmOpen = true
                                WatchRoomAction.Create -> {
                                    watchTogether.createRoom(endpoint = watchEndpoint, mediaKey = mediaKey)
                                    shareSheetOpen = true
                                }
                            }
                        },
                        onDismiss = { moreSheetOpen = false },
                        onShare = {
                            moreSheetOpen = false
                            sharer.sharePosterCard(shownDetail.shareCardAt(baseUrl, accessToken))
                        },
                    )
                }

                downloadRange?.let { range ->
                    DetailDownloadSheet(component, state, range, onClose = { downloadRange = null })
                }

                // Picked, a device plays what 播放 would open, and the page stays where it is.
                if (cast != null && cast.listOpen && detail != null) {
                    DetailCastSheet(cast, state.playPositionTicks, playDetailLine, onPick = component::castTo)
                }

                if (organizationSheetOpen && detail != null) {
                    OrganizationContainerDialog(
                        containers = state.organizationContainers,
                        loading = state.organizationLoading,
                        error = state.organizationError,
                        addingIds = state.addingContainerIds,
                        addedIds = state.addedContainerIds,
                        onRetry = {
                            component.store.accept(DetailIntent.LoadOrganizationContainers)
                        },
                        onAdd = {
                            component.store.accept(DetailIntent.AddToOrganizationContainer(it))
                        },
                        onDismiss = { organizationSheetOpen = false },
                    )
                }

                if (airingCalendarOpen && detail != null) {
                    SeriesAiringCalendarDialog(
                        title = detail.title,
                        days =
                            if (spoiler.enabled) {
                                com.yfuse.feature.calendar.protectCalendarDays(airingCalendarDays) {
                                    true
                                }
                            } else {
                                airingCalendarDays
                            },
                        loading = airingCalendarLoading,
                        error = airingCalendarError,
                        // The card frames a poster; the backdrop only stands in for a missing one.
                        posterUrls = listOf(posterUrl) + heroUrls,
                        artworkColorUrl = artworkColorUrl,
                        overview = detail.overview,
                        rating = detail.communityRating,
                        identityCandidates = airingCalendarCandidates,
                        followed = detailIsFollowed,
                        reminderMode = detailFollow?.reminderMode ?: CalendarReminderMode.Off,
                        remindBeforeMinutes = detailFollow?.remindBeforeMinutes ?: 30,
                        onToggleFollow = {
                            detailScope.launch {
                                component.toggleSeriesFollow(detail).onFailure { error ->
                                    if (error is CalendarIdentityAmbiguousException) {
                                        followAfterIdentitySelection = true
                                        airingCalendarCandidates = error.candidates
                                        airingCalendarError = error.message
                                    } else {
                                        airingCalendarError = error.toUserMessage("追剧设置失败，请重试")
                                    }
                                }
                            }
                        },
                        onSetReminder = { mode, beforeMinutes ->
                            detailScope.launch {
                                component.setSeriesReminder(detail, mode, beforeMinutes).onFailure { error ->
                                    airingCalendarError = error.toUserMessage("提醒设置失败，请重试")
                                }
                            }
                        },
                        onRebindIdentity = {
                            detailScope.launch {
                                airingCalendarError = null
                                component
                                    .findSeriesCalendarIdentityCandidates(detail)
                                    .onSuccess { candidates ->
                                        followAfterIdentitySelection = false
                                        airingCalendarCandidates = candidates
                                    }.onFailure { error ->
                                        airingCalendarError =
                                            error.toUserMessage("重新匹配失败，请重试")
                                    }
                            }
                        },
                        onSelectIdentity = { candidate ->
                            component.rememberSeriesCalendarIdentity(detail, candidate)
                            airingCalendarCandidates = emptyList()
                            airingCalendarError = null
                            airingCalendarReload += 1
                            if (followAfterIdentitySelection) {
                                followAfterIdentitySelection = false
                                detailScope.launch {
                                    component.toggleSeriesFollow(detail).onFailure { error ->
                                        airingCalendarError = error.toUserMessage("追剧设置失败，请重试")
                                    }
                                }
                            }
                        },
                        onRetry = { airingCalendarReload += 1 },
                        onDismiss = { airingCalendarOpen = false },
                    )
                }

                // Held through its exit: 再点已选项 closes the list here while playback starts.
                DialogPresence(Unit.takeIf { sourceListOpen }) {
                    SourceListDialog(
                        sources = comparableSources,
                        presentation = sourcePresentation,
                        selectedServerId = state.selectedSourceServerId,
                        selectedItemId = state.selectedSourceItemId,
                        accent = detailAccent,
                        onSelect = { serverId, itemId ->
                            val willPlay =
                                state.selectedSourceServerId == serverId &&
                                    state.selectedSourceItemId == itemId
                            if (willPlay) sourceListOpen = false
                            component.store.accept(DetailIntent.SelectSource(serverId, itemId))
                        },
                        onDismiss = { sourceListOpen = false },
                    )
                }

                // A layer rather than a route: it covers the page that owns this season and its
                // artwork, and the detail store has already loaded the episodes it lists. It
                // arrives and leaves like a pushed route all the same.
                OverlayPage(
                    value = detail?.takeIf { allEpisodesOpen },
                    onBack = { allEpisodesOpen = false },
                    source = allEpisodesSource,
                ) { shown ->
                    SeasonEpisodesPage(
                        seasonLabel =
                            state.seasons
                                .firstOrNull { it.id == state.selectedSeasonId }
                                ?.name
                                ?: "剧集",
                        seriesName = shown.seriesName?.ifBlank { null } ?: shown.title,
                        episodes = state.episodes,
                        heroUrls = heroUrls,
                        baseUrl = playBaseUrl,
                        accessToken = playAccessToken,
                        seriesPosterUrl = posterUrl,
                        accent = detailAccent,
                        currentEpisodeId = state.selectedEpisodeId,
                        onPlayEpisode = { episode ->
                            com.yfuse.core.designsystem.PlayerArtworkOrigins.begin(
                                sharedHeroKey,
                            )
                            if (state.selectedEpisodeId == episode.id) allEpisodesOpen = false
                            component.store.accept(
                                DetailIntent.SelectEpisode(
                                    episode.id,
                                    episode.resumePositionTicks ?: 0L,
                                ),
                            )
                        },
                        onDismiss = { allEpisodesOpen = false },
                        seasons = state.seasons.map { it.id to it.name },
                        selectedSeasonId = state.selectedSeasonId,
                        listedSeasonId = listedSeasonId,
                        onSelectSeason = { component.store.accept(DetailIntent.SelectSeason(it)) },
                    )
                }

                if (state.progressManagerOpen) {
                    EpisodeProgressManager(
                        episodes = state.episodes,
                        baseUrl = playBaseUrl,
                        accessToken = playAccessToken,
                        seriesPosterUrl = posterUrl,
                        selectedIds = state.progressSelection,
                        saving = state.progressSaving,
                        savingCompleted = state.progressCompleted,
                        savingTotal = state.progressTotal,
                        accent = detailAccent,
                        onToggle = {
                            component.store.accept(DetailIntent.ToggleProgressEpisode(it))
                        },
                        onPreset = {
                            component.store.accept(DetailIntent.SelectProgressEpisodes(it))
                        },
                        onApply = {
                            component.store.accept(DetailIntent.ApplyEpisodeProgress(it))
                        },
                        onDismiss = {
                            component.store.accept(DetailIntent.CloseProgressManager)
                        },
                        rowActions = episodeRowActions,
                    )
                }

                if (seriesPlayedConfirmOpen && detail != null) {
                    val close = { seriesPlayedConfirmOpen = false }
                    SeriesPlayedConfirmDialog(detail, state.seasons.size, onDismiss = close) {
                        close()
                        component.store.accept(DetailIntent.TogglePlayed)
                    }
                }

                if (replaceRoomConfirmOpen && detail != null) {
                    ConfirmDialog(
                        title = "离开当前房间，为《${detail.title}》新建房间？",
                        message =
                            if (watchState.isHost) {
                                "其他成员会留在原房间，房主身份稍后交给其中一人；新房间要重新发送邀请。"
                            } else {
                                "你会离开正在同步的房间，之后仍可以用房间码重新加入。"
                            },
                        confirmLabel = "新建房间",
                        dismissLabel = "留在房间",
                        destructive = true,
                        onConfirm = {
                            replaceRoomConfirmOpen = false
                            watchTogether.createRoom(
                                endpoint = watchEndpoint,
                                mediaKey = detail.providerIds.watchKey(detail.id),
                            )
                            shareSheetOpen = true
                        },
                        onDismiss = { replaceRoomConfirmOpen = false },
                    )
                }

                // Opened as soon as the room is asked for, not once it exists: the relay can be slow
                // or down, and the tap used to have no visible result at all in either case.
                if (shareSheetOpen) {
                    val invite =
                        WatchInvite(
                            roomCode = watchState.roomCode.orEmpty(),
                            mediaKey = detail?.let { it.providerIds.watchKey(it.id) },
                            title = detail?.title,
                        )
                    WatchInviteShareSheet(
                        roomCode = watchState.roomCode,
                        connecting = watchState.connecting,
                        error = watchState.error,
                        title = detail?.title,
                        participantCount = watchState.participantCount,
                        shareText = invite.shareText(),
                        onShare = share::shareText,
                        onCopy = share::copyText,
                        onStartPlayback = {
                            shareSheetOpen = false
                            component.store.accept(DetailIntent.Play)
                        },
                        onDismiss = { shareSheetOpen = false },
                    )
                }

                // Over the page rather than inside it: as a row in the action column this
                // pushed 简介 and everything under it down the moment a tap was confirmed,
                // and it stayed there until some other action happened to replace it.
                // A flag written from a 相关推荐 poster's 浮起菜单 reports in the same place.
                val relatedMessage by component.relatedFlags.message.collectAsState()
                val notice = relatedMessage ?: state.actionMessage ?: state.sourceFailure?.toDetailMessage()
                val receipt = state.watchLaterReceipt?.takeIf { notice == null }
                ActionToast(
                    message = notice ?: receipt?.let { "已加入服务器稍后看" },
                    action =
                        receipt?.let { added ->
                            ToastAction("撤销") {
                                val current = component.store.state
                                if (current.watchLaterReceipt === added &&
                                    current.watchLater &&
                                    !current.watchLaterBusy &&
                                    current.server?.id == added.first &&
                                    current.detail?.id == added.second
                                ) {
                                    component.store.accept(DetailIntent.ToggleWatchLater)
                                }
                            }
                        },
                    onDismiss = {
                        if (relatedMessage != null) {
                            component.relatedFlags.dismissMessage()
                        } else {
                            component.store.accept(DetailIntent.DismissMessage)
                        }
                    },
                    accent = detailAccent,
                )
                if (overviewExpanded) {
                    detail?.overview?.let { text ->
                        DetailOverviewDialog(text, onDismiss = { overviewExpanded = false })
                    }
                }
                DetailTrailerHost(trailers, detailAccent)
            }
        }
    }
}
