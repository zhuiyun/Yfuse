package com.yfuse.app

import com.yfuse.app.RootComponent.Tab
import com.yfuse.core.model.StartupTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TopLevelBackStackTest {
    @Test
    fun the_start_tab_is_the_only_system_exit_root() {
        Tab.entries.filterNot { it == Tab.Home }.forEach { start ->
            assertEquals(listOf(start), topLevelBackStack(start, start))
        }
    }

    @Test
    fun every_other_root_previews_the_start_tab() {
        assertEquals(listOf(Tab.Home, Tab.Browse), topLevelBackStack(Tab.Browse, start = Tab.Home))
        assertEquals(listOf(Tab.Browse, Tab.Home), topLevelBackStack(Tab.Home, start = Tab.Browse))
        assertEquals(listOf(Tab.Browse, Tab.Search), topLevelBackStack(Tab.Search, start = Tab.Browse))
        assertEquals(listOf(Tab.Servers, Tab.Profile), topLevelBackStack(Tab.Profile, start = Tab.Servers))
    }

    @Test
    fun a_saved_tab_is_restored_by_name() {
        Tab.entries.forEach { tab -> assertEquals(tab, restoredTab(tab.name)) }
    }

    @Test
    fun no_saved_tab_or_an_unknown_one_falls_back_to_the_startup_rule() {
        assertNull(restoredTab(null))
        assertNull(restoredTab("Downloads"))
    }

    @Test
    fun automatic_start_opens_servers_until_there_is_one_and_the_library_after() {
        assertEquals(Tab.Servers, startupTab(StartupTab.Automatic, hasServers = false))
        assertEquals(Tab.Browse, startupTab(StartupTab.Automatic, hasServers = true))
    }

    @Test
    fun cold_start_resumes_custom_home_and_falls_back_when_it_is_hidden() {
        for (hasServers in listOf(false, true)) {
            assertEquals(Tab.CustomHome, startupTab(StartupTab.LastHome, hasServers, resumeCustomHome = true))
            for (preference in StartupTab.entries - StartupTab.LastHome) {
                assertEquals(
                    startupTab(preference, hasServers),
                    startupTab(preference, hasServers, resumeCustomHome = true),
                )
            }
            assertEquals(
                startupTab(StartupTab.Automatic, hasServers),
                startupTab(StartupTab.LastHome, hasServers, customHomeVisible = false, resumeCustomHome = true),
            )
            assertEquals(
                if (hasServers) Tab.Browse else Tab.Servers,
                startupTab(StartupTab.Automatic, hasServers, customHomeVisible = false, resumeCustomHome = true),
            )
        }
    }

    @Test
    fun a_chosen_start_tab_holds_with_or_without_servers() {
        listOf(false, true).forEach { hasServers ->
            assertEquals(Tab.Browse, startupTab(StartupTab.Home, hasServers))
            assertEquals(Tab.Browse, startupTab(StartupTab.Library, hasServers))
            assertEquals(Tab.Servers, startupTab(StartupTab.Servers, hasServers))
        }
    }

    @Test
    fun discovery_returns_to_library_even_when_servers_is_the_start_page() {
        assertEquals(listOf(Tab.Browse, Tab.Home), topLevelBackStack(Tab.Home, start = Tab.Servers))
    }

    @Test
    fun discovery_opened_from_watching_returns_to_the_watching_tab() {
        assertEquals(
            listOf(Tab.Watching, Tab.Home),
            topLevelBackStack(Tab.Home, start = Tab.Browse, discoveryOrigin = Tab.Watching),
        )
    }
}
