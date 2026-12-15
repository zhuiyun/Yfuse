package com.yfuse.feature.iptv

import com.yfuse.core.iptv.IptvChannel
import com.yfuse.core.iptv.IptvSubscription
import kotlin.test.Test
import kotlin.test.assertEquals

class IptvFilteringTest {
    @Test
    fun largeListsKeepProviderOrderWithinRecentFavoritesAndOtherResults() {
        val channels = List(5_000) { IptvChannel("$it", "TV$it", "stream$it", if (it % 2 == 0) "体育" else "新闻") }
        val source = IptvSubscription("a", "A", channels = channels, favorites = setOf("12", "14", "17"))
        val filtered = filterIptvChannels(source, "体育", false, " tv1 ", "18")
        assertEquals(listOf("18", "12", "14", "10", "16"), filtered.take(5).map { it.id })
        assertEquals(listOf("17"), filterIptvChannels(source, "新闻", true, "", "18").map { it.id })
        assertEquals(5_000, filterIptvChannels(source, null, false, "", null).size)
    }
}
