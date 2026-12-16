package com.yfuse.app

import com.yfuse.core.designsystem.GlassMaterialPreset
import com.yfuse.core.model.TmdbItem
import com.yfuse.feature.home.HomeTabComponent
import com.yfuse.feature.library.LibraryComponent
import com.yfuse.feature.person.PersonPageRequest
import com.yfuse.feature.search.SearchComponent
import kotlin.test.Test
import kotlin.test.assertEquals

class RouteGlassTest {
    @Test
    fun library_and_watching_share_navigation_but_keep_distinct_materials() {
        assertEquals(GlassMaterialPreset.Crystal, LibraryComponent.Config.Home.routeGlass())
        assertEquals(GlassMaterialPreset.Crystal, LibraryComponent.Config.Unified.routeGlass())
        assertEquals(GlassMaterialPreset.Crystal, LibraryComponent.Config.Grid("id", "电影").routeGlass())
        assertEquals(GlassMaterialPreset.Frosted, LibraryComponent.Config.History.routeGlass())
        assertEquals(GlassMaterialPreset.Frosted, LibraryComponent.Config.WatchingCenter.routeGlass())
        assertEquals(GlassMaterialPreset.Frosted, LibraryComponent.Config.Calendar.routeGlass())
    }

    @Test
    fun media_and_person_details_use_crystal_from_every_origin() {
        val title = TmdbItem(1, "电影", null, null, null, null, "Movie", null)
        val actor = PersonPageRequest("server", "actor", "演员")
        assertEquals(GlassMaterialPreset.Crystal, LibraryComponent.Config.Detail("server", "id").routeGlass())
        assertEquals(GlassMaterialPreset.Crystal, HomeTabComponent.Config.Detail("server", "id").routeGlass())
        assertEquals(GlassMaterialPreset.Crystal, HomeTabComponent.Config.Info(title, null).routeGlass())
        assertEquals(GlassMaterialPreset.Crystal, SearchComponent.Config.Detail("server", "id").routeGlass())
        assertEquals(GlassMaterialPreset.Crystal, SearchComponent.Config.Info(title).routeGlass())
        assertEquals(GlassMaterialPreset.Crystal, SearchComponent.Config.Person(actor).routeGlass())
    }

    @Test
    fun player_uses_crystal_from_every_origin() {
        assertEquals(GlassMaterialPreset.Crystal, LibraryComponent.Config.Player("server", "id", 0L).routeGlass())
        assertEquals(GlassMaterialPreset.Crystal, HomeTabComponent.Config.Player("server", "id", 0L).routeGlass())
        assertEquals(GlassMaterialPreset.Crystal, SearchComponent.Config.Player("server", "id", 0L).routeGlass())
    }

    @Test
    fun browsing_and_search_are_frosted_before_or_after_opening_a_detail() {
        assertEquals(GlassMaterialPreset.Frosted, HomeTabComponent.Config.Home.routeGlass())
        assertEquals(GlassMaterialPreset.Frosted, HomeTabComponent.Config.WidgetHome.routeGlass())
        assertEquals(GlassMaterialPreset.Frosted, HomeTabComponent.Config.Calendar.routeGlass())
        assertEquals(GlassMaterialPreset.Frosted, SearchComponent.Config.Home.routeGlass())
    }
}
