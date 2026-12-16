package com.yfuse.app

import com.yfuse.core.designsystem.GlassMaterialPreset
import com.yfuse.feature.home.HomeTabComponent
import com.yfuse.feature.library.LibraryComponent
import com.yfuse.feature.search.SearchComponent

// The library and watching tabs share a stack type. Select by destination so that
// history and calendar stay frosted, even when opened from the media library.
internal fun LibraryComponent.Config.routeGlass(): GlassMaterialPreset =
    when (this) {
        LibraryComponent.Config.Home,
        LibraryComponent.Config.Unified,
        is LibraryComponent.Config.Grid,
        is LibraryComponent.Config.Detail,
        is LibraryComponent.Config.Player,
        -> GlassMaterialPreset.Crystal
        LibraryComponent.Config.Calendar,
        LibraryComponent.Config.History,
        LibraryComponent.Config.WatchingCenter,
        -> GlassMaterialPreset.Frosted
    }

internal fun HomeTabComponent.Config.routeGlass(): GlassMaterialPreset =
    when (this) {
        is HomeTabComponent.Config.Detail,
        is HomeTabComponent.Config.Info,
        is HomeTabComponent.Config.Player,
        -> GlassMaterialPreset.Crystal
        HomeTabComponent.Config.Home,
        HomeTabComponent.Config.WidgetHome,
        HomeTabComponent.Config.Calendar,
        -> GlassMaterialPreset.Frosted
    }

internal fun SearchComponent.Config.routeGlass(): GlassMaterialPreset =
    when (this) {
        is SearchComponent.Config.Detail,
        is SearchComponent.Config.Info,
        is SearchComponent.Config.Person,
        is SearchComponent.Config.Player,
        -> GlassMaterialPreset.Crystal
        SearchComponent.Config.Home -> GlassMaterialPreset.Frosted
    }
