package tests.app

import std.collection.*
import std.unittest.*
import std.unittest.testmacro.*
import com.yfuse.harmony.entry.app.*
import com.yfuse.harmony.entry.data.*

private func routeName(value: AppRoute): String {
    return match (value) {
        case AppRoute.Root(_) => "root"
        case AppRoute.TmdbInfo(_) => "tmdb"
        case AppRoute.Calendar => "calendar"
        case AppRoute.LibraryGrid(_) => "grid"
        case AppRoute.Detail(_, _) => "detail"
        case AppRoute.SeasonEpisodes(_, _) => "episodes"
        case AppRoute.ServerEditor(_) => "editor"
        case AppRoute.Downloads => "downloads"
        case AppRoute.AccountSettings => "account"
        case AppRoute.AccountSessions => "sessions"
        case AppRoute.Player(_, _) => "player"
    }
}

@Test
func each_tab_keeps_its_own_stack(): Unit {
    let navigation = NavigationState()
    navigation.selectTab(RootTab.Home)
    navigation.push(AppRoute.Detail("s1", "i1"))
    @Expect(routeName(navigation.current()), "detail")

    // Switching tabs must not destroy what the previous tab was showing.
    navigation.selectTab(RootTab.Search)
    @Expect(routeName(navigation.current()), "root")

    navigation.selectTab(RootTab.Home)
    @Expect(routeName(navigation.current()), "detail")
}

@Test
func back_unwinds_only_the_active_tab_and_stops_at_its_root(): Unit {
    let navigation = NavigationState()
    navigation.selectTab(RootTab.Library)
    navigation.push(AppRoute.LibraryGrid("lib1"))
    navigation.push(AppRoute.Detail("s1", "i1"))

    @Expect(navigation.pop(), true)
    @Expect(routeName(navigation.current()), "grid")
    @Expect(navigation.pop(), true)
    @Expect(routeName(navigation.current()), "root")
    // At the tab root there is nothing left to unwind, and the shell decides what happens next.
    @Expect(navigation.pop(), false)
}

@Test
func replace_swaps_the_top_without_growing_the_stack(): Unit {
    let navigation = NavigationState()
    navigation.selectTab(RootTab.Home)
    navigation.push(AppRoute.Detail("s1", "i1"))
    navigation.replace(AppRoute.Player("s1", "i1"))
    @Expect(routeName(navigation.current()), "player")
    @Expect(navigation.pop(), true)
    @Expect(routeName(navigation.current()), "root")
}

@Test
func resetting_a_tab_returns_it_to_its_root(): Unit {
    let navigation = NavigationState()
    navigation.selectTab(RootTab.Profile)
    navigation.push(AppRoute.Downloads)
    navigation.push(AppRoute.AccountSessions)
    navigation.resetTab(RootTab.Profile)
    @Expect(routeName(navigation.current()), "root")
    @Expect(navigation.pop(), false)
}

private func group(serverId: String): SearchResultGroup {
    let items = ArrayList<MediaItemModel>()
    items.add(MediaItemModel(serverId, "item-1", "结果"))
    return SearchResultGroup(serverId, "服务器", items)
}

@Test
func a_stale_search_response_is_discarded(): Unit {
    let state = SearchViewState()
    let first = state.beginQuery("阿甘")
    let second = state.beginQuery("阿甘正传")

    let stale = ArrayList<SearchResultGroup>()
    stale.add(group("s1"))
    @Expect(state.accept(first, "阿甘", stale), false)
    // The screen still shows nothing from the abandoned request.
    @Expect(state.groups.size, 0)

    let fresh = ArrayList<SearchResultGroup>()
    fresh.add(group("s1"))
    @Expect(state.accept(second, "阿甘正传", fresh), true)
    @Expect(state.groups.size, 1)
    @Expect(state.submittedQuery, "阿甘正传")
}

@Test
func an_empty_result_set_reports_empty_rather_than_content(): Unit {
    let state = SearchViewState()
    let generation = state.beginQuery("找不到的片名")
    @Expect(state.accept(generation, "找不到的片名", ArrayList<SearchResultGroup>()), true)
    let empty = match (state.phase) {
        case LoadPhase.Empty => true
        case _ => false
    }
    @Expect(empty, true)
}

@Test
func clearing_the_query_returns_to_idle(): Unit {
    let state = SearchViewState()
    state.beginQuery("阿甘")
    state.beginQuery("")
    let idle = match (state.phase) {
        case LoadPhase.Idle => true
        case _ => false
    }
    @Expect(idle, true)
    @Expect(state.groups.size, 0)
}

@Test
func pending_local_position_beats_stale_remote_until_confirmed(): Unit {
    @Expect(PlaybackCheckpoint(1200000, 100, true).resume(300000, 0), 1200000)
    @Expect(PlaybackCheckpoint(120000, 0, true).resume(300000, 200), 120000)
    @Expect(PlaybackCheckpoint(1200000, 0, false).resume(300000, 0), 300000)
    @Expect(PlaybackCheckpoint(1200000, 0, false).resume(0, 0), 1200000)
}

@Test
func newest_play_time_wins_even_if_offset_decreases(): Unit {
    @Expect(PlaybackCheckpoint(1200000, 200, false).resume(300000, 100), 1200000)
    @Expect(PlaybackCheckpoint(120000, 200, false).resume(300000, 100), 120000)
    @Expect(PlaybackCheckpoint(1200000, 100, true).resume(300000, 200), 300000)
    @Expect(PlaybackCheckpoint(1200000, 100, true).resume(0, 200), 0)
    @Expect(PlaybackCheckpoint(1200000, 100, true).resume(300000, 100), 1200000)
    @Expect(PlaybackCheckpoint(1200000, 100, true).resume(-1, 200), 1200000)
}

@Test
func provider_time_accepts_fractional_utc_or_offset_and_ignores_invalid_dates(): Unit {
    @Expect(playbackUpdateMs("1970-01-01T00:00:01.1234567Z"), 1123)
    @Expect(playbackUpdateMs("1970-01-01T08:00:01.123+08:00"), 1123)
    @Expect(playbackUpdateMs("not-a-date"), 0)
    @Expect(playbackUpdateMs(""), 0)
}

@Test
func late_receipt_only_confirms_the_original_local_save(): Unit {
    let sent = PlaybackCheckpoint.capture(120000)
    @Expect(sent.updatedAtMs > 0, true)
    @Expect(PlaybackCheckpoint(120000, sent.updatedAtMs, true).acceptsReceipt(sent), true)
    @Expect(PlaybackCheckpoint(120000, sent.updatedAtMs + 1, true).acceptsReceipt(sent), false)
    @Expect(PlaybackCheckpoint(30000, sent.updatedAtMs, true).acceptsReceipt(sent), false)
    @Expect(PlaybackCheckpoint(120000, sent.updatedAtMs, false).acceptsReceipt(sent), false)
}

@Test
func page_window_handles_short_batches_refresh_and_reset(): Unit {
    let pages = MediaPageWindow()
    pages.commit(60)
    pages.commit(83)
    pages.commit(83)
    @Expect(pages.previousOffset(), 60)
    pages.commit(pages.previousOffset())
    @Expect(pages.previousOffset(), 0)
    pages.reset()
    @Expect(pages.start, 0)
    @Expect(pages.hasPrevious(), false)
}

@Test
func history_is_deduplicated_newest_first_and_capped(): Unit {
    let state = SearchViewState()
    var generation = state.beginQuery("a")
    state.accept(generation, "a", ArrayList<SearchResultGroup>())
    generation = state.beginQuery("b")
    state.accept(generation, "b", ArrayList<SearchResultGroup>())
    generation = state.beginQuery("a")
    state.accept(generation, "a", ArrayList<SearchResultGroup>())

    @Expect(state.history.size, 2)
    @Expect(state.history[0], "a")
    @Expect(state.history[1], "b")

    for (index in 0..15) {
        let g = state.beginQuery("q${index}")
        state.accept(g, "q${index}", ArrayList<SearchResultGroup>())
    }
    @Expect(state.history.size <= 10, true)
}
