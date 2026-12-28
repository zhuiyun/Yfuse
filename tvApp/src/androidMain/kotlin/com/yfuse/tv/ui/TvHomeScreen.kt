package com.yfuse.tv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.CinemaMotion
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.cinemaHeroLayer
import com.yfuse.core.designsystem.cinemaMotion
import com.yfuse.core.designsystem.contentHandoff
import com.yfuse.core.designsystem.rememberAnimatedArtworkAccent
import com.yfuse.core.designsystem.rememberCinemaHeroProgress
import com.yfuse.core.model.TmdbItem
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.network.TmdbImages
import com.yfuse.feature.home.HomeComponent
import com.yfuse.feature.home.HomeIntent
import com.yfuse.feature.home.HomeLabel
import com.yfuse.feature.home.HomeRecommendationRefreshEffect
import com.yfuse.feature.home.HomeResumeEntry
import com.yfuse.feature.home.HomeState
import com.yfuse.feature.home.homeLiftMenu
import kotlinx.coroutines.delay

@Composable
internal fun TvHomeScreen(
    component: HomeComponent,
    focusMemory: TvUiFocusMemory,
    navigationRequester: FocusRequester,
    contentRequester: FocusRequester,
) {
    val state by component.store.states.collectAsState(component.store.state)
    val store = component.store
    HomeRecommendationRefreshEffect(component)
    val heroItems = state.featuredSlides.take(8)
    val heroKeys = heroItems.map { it.mediaType to it.id }
    var heroIndex by remember(heroKeys) { mutableIntStateOf(0) }
    val hero = heroItems.getOrNull(heroIndex)
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    var heroFocused by remember { mutableStateOf(false) }
    TvRestoreRouteFocusEffect(
        route = "home",
        focusMemory = focusMemory,
        lazyFallback =
            if (hero == null) {
                focusMemory.targetId("home:quick", "home:calendar")
            } else {
                focusMemory.targetId("home:hero", "home:hero:play:${hero.id}")
            },
        contentGeneration = listOf(state.loading, hero?.id, state.resume.size, state.nextUp.size),
    )

    // The carousel holds still while any of its own controls has focus: the reader is
    // deciding about *this* title, and advancing under the play key would start another one.
    // Under 减弱动态效果 it never advances on its own.
    val imageContext = LocalPlatformContext.current
    LaunchedEffect(heroKeys, heroIndex, heroFocused, reduceMotion) {
        if (heroItems.size > 1 && !heroFocused && !reduceMotion) {
            delay(8_000L)
            val next = tvHeroIndex(heroIndex, 1, heroItems.size)
            // Turn once the next backdrop is decoded: the crossfade used to fade in an image that
            // had not loaded yet, grey placeholder first and the picture cutting in after it.
            TmdbImages.backdrop(heroItems[next].backdropPath, "w1280")?.let { url ->
                SingletonImageLoader.get(imageContext).execute(ImageRequest.Builder(imageContext).data(url).build())
            }
            heroIndex = next
        }
    }

    val waiting = state.loading && heroItems.isEmpty() && state.resume.isEmpty()
    // Taken before the loading state returns, so it spans the swap: the page fades in over
    // Motion.STATE_HANDOFF when it arrives instead of cutting in.
    val arrival = Modifier.contentHandoff(waiting)
    if (waiting) {
        TvLoadingState("正在准备首页")
        return
    }

    LazyColumn(
        state = component.listState,
        modifier = Modifier.fillMaxSize().then(arrival),
        contentPadding = PaddingValues(top = TvSafeVertical, bottom = TvSafeVertical + 32.dp),
        verticalArrangement = Arrangement.spacedBy(25.dp),
    ) {
        item(key = "home-hero") {
            TvHomeHero(
                item = hero,
                index = heroIndex,
                count = heroItems.size,
                onStep = { delta ->
                    stopTrailerPreview()
                    heroIndex = tvHeroIndex(heroIndex, delta, heroItems.size)
                },
                onOpen = { hero?.let { store.accept(HomeIntent.Open(it)) } },
                onPlay = {
                    stopTrailerPreview()
                    hero?.let { store.accept(HomeIntent.Play(it)) }
                },
                focusMemory = focusMemory,
                navigationRequester = navigationRequester,
                contentRequester = contentRequester,
                reduceMotion = reduceMotion,
                focused = heroFocused,
                modifier = Modifier.onFocusChanged { heroFocused = it.hasFocus }.focusGroup(),
            )
        }

        if (state.resume.isNotEmpty()) {
            item(key = "home-resume") {
                TvMediaRow(
                    title = "继续观看",
                    sectionKey = "home:resume",
                    items = state.resume.map { it.toTvCard(store, "resume") },
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }

        if (state.nextUp.isNotEmpty()) {
            item(key = "home-next-up") {
                TvMediaRow(
                    title = "接下来",
                    sectionKey = "home:next-up",
                    items = state.nextUp.map { it.toTvCard(store, "next") },
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }

        // HomeState already derives these two lists for the phone; the television simply never
        // rendered them, so a viewer had no way to reach favourites or newly added titles.
        if (state.favorites.isNotEmpty()) {
            item(key = "home-favorites") {
                TvMediaRow(
                    title = "我的收藏",
                    sectionKey = "home:favorites",
                    items = state.favorites.map { it.toTvCard(store, "favorite") },
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }

        if (state.recentAdded.isNotEmpty()) {
            item(key = "home-recent-added") {
                TvMediaRow(
                    title = "最近添加",
                    sectionKey = "home:recent-added",
                    items = state.recentAdded.map { it.toTvCard(store, "recent") },
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }

        item(key = "home-quick-entries") {
            Row(
                modifier = Modifier.padding(horizontal = TvSafeHorizontal),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TvActionButton(
                    label = "追剧日历",
                    stableId = "home:calendar",
                    focusScope = "home:quick",
                    focusMemory = focusMemory,
                    onClick = component.onOpenCalendar,
                    icon = AppIcons.WatchCalendar,
                    focusRequester = contentRequester.takeIf { hero == null },
                    navigationRequester = navigationRequester,
                    returnToNavigationOnLeft = true,
                )
                TvActionButton(
                    label = "刷新首页",
                    stableId = "home:refresh",
                    focusScope = "home:quick",
                    focusMemory = focusMemory,
                    onClick = { store.accept(HomeIntent.Refresh) },
                    icon = AppIcons.Refresh,
                    navigationRequester = navigationRequester,
                )
            }
        }

        state.content.rows.forEachIndexed { rowIndex, row ->
            if (row.items.isNotEmpty()) {
                item(key = "home-tmdb:${row.title}:$rowIndex") {
                    TvMediaRow(
                        title = row.title,
                        sectionKey = "home:tmdb:${row.title}:$rowIndex",
                        items =
                            row.items.map { item ->
                                item.toTvCard(quickActions = { item.homeLiftMenu(onIntent = store::accept) }) {
                                    store.accept(HomeIntent.Open(item))
                                }
                            },
                        focusMemory = focusMemory,
                        navigationRequester = navigationRequester,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }

        // Every library's row, as the phone shows them: a cap of five per server left a sixth
        // library — often the 短剧 one, added last — off the television's home altogether.
        state.libraryContent.forEach { source ->
            source.content.rows.forEach { row ->
                if (row.items.isNotEmpty()) {
                    item(key = "home-server:${source.server.id}:${row.libraryId}:${row.title}") {
                        TvMediaRow(
                            title = "${source.server.serverName} · ${row.title}",
                            sectionKey = "home:server:${source.server.id}:${row.libraryId}",
                            items =
                                row.items.map { media ->
                                    TvMediaCardModel(
                                        stableId =
                                            "${source.server.kind.name.lowercase()}:${source.server.id}:${media.id}",
                                        title = media.title,
                                        subtitle = media.subtitle ?: media.year?.toString(),
                                        imageUrl =
                                            EmbyImages.poster(
                                                source.server.baseUrl,
                                                media,
                                                accessToken = source.server.accessToken,
                                            ),
                                        serverId = source.server.id,
                                        profileId = source.server.userId,
                                        progress = media.playedPercentage?.div(100.0)?.toFloat(),
                                        badge = media.communityRating?.let { "%.1f".format(it) },
                                        quickActions = {
                                            HomeResumeEntry(media, source.server).homeLiftMenu(onIntent = store::accept)
                                        },
                                        onClick = {
                                            store.accept(
                                                HomeIntent.OpenResume(
                                                    HomeResumeEntry(media, source.server),
                                                ),
                                            )
                                        },
                                    )
                                },
                            focusMemory = focusMemory,
                            navigationRequester = navigationRequester,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }

        if (state.error != null && heroItems.isEmpty() && state.resume.isEmpty()) {
            item(key = "home-error") {
                TvEmptyState(
                    title = "首页加载失败",
                    description = state.error.orEmpty(),
                    actionLabel = "重试",
                    onAction = { store.accept(HomeIntent.Retry) },
                    focusScope = "home:error",
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                )
            }
        }
    }
}

internal fun tvHeroIndex(
    index: Int,
    delta: Int,
    size: Int,
): Int = if (size <= 1) 0 else (index + delta + size) % size

@Composable
private fun TvHomeHero(
    item: TmdbItem?,
    index: Int,
    count: Int,
    onStep: (Int) -> Unit,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    focusMemory: TvUiFocusMemory,
    navigationRequester: FocusRequester,
    contentRequester: FocusRequester,
    reduceMotion: Boolean,
    /** Focus rests on 播放 or 详情 — what a 静音预告 waits for. */
    focused: Boolean,
    modifier: Modifier = Modifier,
) {
    val cinema = cinemaMotion()
    val heroKey = item?.let { it.mediaType to it.id }
    val progress = rememberCinemaHeroProgress(heroKey)
    val accent =
        rememberAnimatedArtworkAccent(
            url = TmdbImages.backdrop(item?.backdropPath, "w1280").takeIf { cinema },
            fallback = TvAccent,
            darkTheme = true,
            identity = heroKey,
            durationMillis = if (cinema) CinemaMotion.COLOR else 0,
        )
    Box(
        modifier
            .tvHeroSurface(390.dp),
    ) {
        Crossfade(
            targetState = item,
            animationSpec =
                if (reduceMotion) {
                    snap()
                } else {
                    Motion.tween(
                        if (cinema) CinemaMotion.HERO else Motion.AMBIENT,
                    )
                },
            label = "tv-living-poster",
        ) { current ->
            TvLoadingImage(
                model = rememberTvImage(TmdbImages.backdrop(current?.backdropPath, "w1280")),
                // Silent: the title is written over it, and the backdrop read it a second time.
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 今日精选 is TMDB's pick: its trailer is the one the library's copy of it holds, if any.
        TvHeroTrailerPreview(
            previewKey = item?.let { "tmdb:${it.mediaType}:${it.id}" },
            focused = focused,
            lookup = { item?.let { tmdbTrailerPreview(it) } },
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.9f),
                        0.54f to Color.Black.copy(alpha = 0.26f),
                        1f to Color.Transparent,
                    ),
                ).background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.72f to Color.Transparent,
                        1f to TvBackground,
                    ),
                ),
        )
        if (cinema) {
            Box(
                Modifier.fillMaxSize().drawBehind {
                    drawRect(Brush.horizontalGradient(listOf(accent.value.copy(alpha = 0.14f), Color.Transparent)))
                },
            )
        }
        Column(
            Modifier
                .cinemaHeroLayer(progress, stage = 1)
                .align(Alignment.CenterStart)
                .width(540.dp)
                .padding(start = 34.dp),
        ) {
            Text(
                text = "今日精选",
                color = TvAccent,
                fontSize = TvType.caption,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(9.dp))
            Text(
                text = item?.title ?: "欢迎使用 Yfuse",
                color = Color.White,
                fontSize = TvType.display,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (item != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text =
                        listOfNotNull(
                            item.year,
                            item.rating?.let { "%.1f 分".format(it) },
                            item.runtimeMinutes?.let { "$it 分钟" },
                        ).joinToString("  ·  "),
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = TvType.caption,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = item.overview.orEmpty(),
                    color = Color.White.copy(alpha = 0.74f),
                    fontSize = TvType.caption,
                    lineHeight = TvType.readingLineHeight,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(21.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvActionButton(
                        label = "播放",
                        stableId = "home:hero:play:${item.id}",
                        focusScope = "home:hero",
                        focusMemory = focusMemory,
                        onClick = onPlay,
                        modifier = Modifier.width(150.dp),
                        icon = AppIcons.Play,
                        primary = true,
                        focusRequester = contentRequester,
                        navigationRequester = navigationRequester,
                        returnToNavigationOnLeft = true,
                    )
                    TvActionButton(
                        label = "详情",
                        stableId = "home:hero:detail:${item.id}",
                        focusScope = "home:hero",
                        focusMemory = focusMemory,
                        onClick = onOpen,
                        modifier = Modifier.width(150.dp),
                        icon = AppIcons.Info,
                    )
                }
            }
        }
        if (count > 1) {
            Row(
                modifier = Modifier.align(Alignment.BottomEnd).padding(22.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (step in listOf(-1, 1)) {
                    TvActionButton(
                        label = if (step < 0) "上一张" else "下一张",
                        stableId = "home:hero:step:$step",
                        focusScope = "home:hero",
                        focusMemory = focusMemory,
                        onClick = { onStep(step) },
                    )
                }
            }
            Text(
                text = "${index + 1} / $count",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = TvType.caption,
                modifier = Modifier.align(Alignment.TopEnd).padding(22.dp),
            )
        }
    }
}

private fun HomeResumeEntry.toTvCard(
    store: com.arkivanov.mvikotlin.core.store.Store<HomeIntent, HomeState, HomeLabel>,
    prefix: String,
): TvMediaCardModel =
    TvMediaCardModel(
        stableId = "$prefix:${server.kind.name.lowercase()}:${server.id}:${item.id}",
        title = item.title,
        subtitle = item.subtitle ?: item.runtimeMinutes?.let { "$it 分钟" },
        imageUrl = EmbyImages.backdrop(server.baseUrl, item, accessToken = server.accessToken),
        imageFallbackUrls =
            listOf(
                EmbyImages.still(server.baseUrl, item, accessToken = server.accessToken),
                EmbyImages.poster(server.baseUrl, item, accessToken = server.accessToken),
            ),
        serverId = server.id,
        profileId = server.userId,
        progress = item.playedPercentage?.div(100.0)?.toFloat(),
        badge = item.communityRating?.let { "%.1f".format(it) },
        artworkShape = TvArtworkShape.Landscape,
        // The phone's 浮起菜单 for the same card, less two rows: 从继续观看移除 waits on a toast's
        // 撤销 that the television does not show, and a television has nothing to share to.
        quickActions = { homeLiftMenu(onIntent = store::accept, playsOnTap = resumesOnClick(prefix)) },
        // 继续观看 and 接下来 pick up where they were left on 确定, as on the phone; the title's page is
        // in the long-press panel. The other rows still open the title.
        onClick = {
            store.accept(if (resumesOnClick(prefix)) HomeIntent.PlayEntry(this) else HomeIntent.OpenResume(this))
        },
    )

/** The rows whose cards resume on 确定 rather than open the title. */
private fun resumesOnClick(prefix: String): Boolean = prefix == "resume" || prefix == "next"

private fun TmdbItem.toTvCard(
    quickActions: (() -> LiftMenu)? = null,
    onClick: () -> Unit,
): TvMediaCardModel =
    TvMediaCardModel(
        stableId = "tmdb:$mediaType:$id",
        title = title,
        subtitle = year,
        imageUrl = TmdbImages.poster(posterPath),
        badge = rating?.let { "%.1f".format(it) },
        quickActions = quickActions,
        onClick = onClick,
    )
