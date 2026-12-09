package com.yfuse.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BadgePackMatcherTest {
    @Test
    fun `null pack falls back to built-in MediaSpecBadge list`() {
        val input =
            listOf(MediaSpecBadge.UHD_4K, MediaSpecBadge.DOLBY_VISION, MediaSpecBadge.DOLBY_ATMOS)
                .toBadgeMatchInput()
        val resolved = BadgePackMatcher.resolve(pack = null, input = input)
        assertEquals(
            listOf(
                ResolvedSpecBadge.BuiltIn(MediaSpecBadge.UHD_4K),
                ResolvedSpecBadge.BuiltIn(MediaSpecBadge.DOLBY_VISION),
                ResolvedSpecBadge.BuiltIn(MediaSpecBadge.DOLBY_ATMOS),
            ),
            resolved,
        )
    }

    @Test
    fun `matches xinyue4capyplayer standard regex filters with svg imageURL`() {
        val rawJson =
            """
            {
              "groups": [
                {"id": "resolution", "name": "Resolution"},
                {"id": "video-tech", "name": "Video Tech"},
                {"id": "audio-tech", "name": "Audio Tech"},
                {"id": "jp-brand", "name": "JP Studio"}
              ],
              "filters": [
                {
                  "id": "r-4k",
                  "groupId": "resolution",
                  "name": "4K Ultra HD",
                  "pattern": "(?i)\\b(4k|2160[pi]?|uhd)\\b",
                  "imageURL": "https://media-badges.app.workbuddy.host/images/ext/4Kx-1.svg?sharecode=HM4GU4HHWC",
                  "tagColor": "#00000000",
                  "borderColor": "#00000000",
                  "textColor": "#00000000",
                  "tagStyle": "filled and bordered",
                  "isEnabled": true,
                  "type": "filter"
                },
                {
                  "id": "v-dv",
                  "groupId": "video-tech",
                  "name": "Dolby Vision",
                  "pattern": "(?i)(\\b(dolby[\\s._-]*vision|dovi|dv)\\b|杜比视界)",
                  "imageURL": "https://media-badges.app.workbuddy.host/images/ext/dv.svg?sharecode=HM4GU4HHWC",
                  "isEnabled": true,
                  "type": "filter"
                },
                {
                  "id": "a-atmos",
                  "groupId": "audio-tech",
                  "name": "Dolby Atmos",
                  "pattern": "(?i)\\b(dolby[\\s._-]*atmos|atmos)\\b",
                  "imageURL": "https://media-badges.app.workbuddy.host/images/ext/atmos.svg?sharecode=HM4GU4HHWC",
                  "isEnabled": true,
                  "type": "filter"
                },
                {
                  "id": "bad-regex",
                  "groupId": "audio-tech",
                  "name": "Broken",
                  "pattern": "(?i)[unclosed",
                  "imageURL": "https://example.com/broken.svg",
                  "isEnabled": true,
                  "type": "filter"
                }
              ]
            }
            """.trimIndent()

        val document = BadgePackMatcher.parseDocument(rawJson)
        val pack =
            ImportedBadgePack(
                summary =
                    BadgePackSummary(
                        id = "capy",
                        name = "Xinyue",
                        disabledGroupIds = setOf("audio-tech"),
                    ),
                document = document,
            )

        val input =
            listOf(MediaSpecBadge.UHD_4K, MediaSpecBadge.DOLBY_VISION, MediaSpecBadge.DOLBY_ATMOS)
                .toBadgeMatchInput(rawText = "Movie.2025.2160p.REMUX.DV.Atmos.mkv")
        val resolved = BadgePackMatcher.resolve(pack, input)

        // A disabled external group falls back to the built-in spec when other rules match.
        assertEquals(3, resolved.size)
        val first = assertIs<ResolvedSpecBadge.ExternalImage>(resolved[0])
        assertEquals("r-4k", first.id)
        assertEquals(MediaSpecBadge.UHD_4K, first.fallbackBadge)
        assertTrue(first.imageUrl.endsWith("sharecode=HM4GU4HHWC"))

        val second = assertIs<ResolvedSpecBadge.ExternalImage>(resolved[1])
        assertEquals("v-dv", second.id)
        assertEquals(MediaSpecBadge.DOLBY_VISION, second.fallbackBadge)
        assertEquals(ResolvedSpecBadge.BuiltIn(MediaSpecBadge.DOLBY_ATMOS), resolved[2])
    }

    @Test
    fun `matches BetterFormatter v2 invisible Unicode marker protocol including combined badges`() {
        val modernBadges = "https://raw.githubusercontent.com/9mousaa/BetterFormatter/main/assets/badges/modern"
        val m4k = BadgePackMatcher.encodeMarker(12) // Resolution4K
        val mDv = BadgePackMatcher.encodeMarker(19) // DV
        val mAtmos = BadgePackMatcher.encodeMarker(22) // Atmos
        val mHdr10 = BadgePackMatcher.encodeMarker(17) // HDR10

        val document =
            BadgePackDocument(
                groups =
                    listOf(
                        BadgeGroup(id = "gr", name = "Resolution"),
                        BadgeGroup(id = "gv", name = "Visual"),
                        BadgeGroup(id = "ga", name = "Audio"),
                    ),
                filters =
                    listOf(
                        BadgeFilter(
                            id = "r-4k",
                            groupId = "gr",
                            name = "4K",
                            pattern = "(?s)^(?=.*$m4k)",
                            imageURL = "$modernBadges/resolution/4k.png",
                            tagColor = "#33FFFFFF",
                            borderColor = "#FF858283",
                            textColor = "#FFFFFF",
                        ),
                        // DV Priority suppresses HDR10 when DV is present
                        BadgeFilter(
                            id = "v-h10",
                            groupId = "gv",
                            name = "HDR10",
                            pattern = "(?s)^(?=.*$mHdr10)(?!.*$mDv)",
                            imageURL = "$modernBadges/visual/hdr10.png",
                        ),
                        // Combined Atmos + DV badge
                        BadgeFilter(
                            id = "a-at-dv",
                            groupId = "ga",
                            name = "Atmos + DV",
                            pattern = "(?s)^(?=.*$mAtmos)(?=.*$mDv)",
                            imageURL = "$modernBadges/combined/dolby-vision-atmos.png",
                        ),
                        // Text-only badge (no imageURL)
                        BadgeFilter(
                            id = "l-zh",
                            groupId = "ga",
                            name = "🇨🇳",
                            pattern = "(?s)^(?=.*$m4k)",
                            imageURL = "",
                            textColor = "#80FFFFFF",
                        ),
                    ),
            )
        val pack =
            ImportedBadgePack(
                summary = BadgePackSummary(id = "bf", name = "BetterFormatter"),
                document = document,
            )

        val input =
            listOf(
                MediaSpecBadge.UHD_4K,
                MediaSpecBadge.DOLBY_VISION,
                MediaSpecBadge.HDR10,
                MediaSpecBadge.DOLBY_ATMOS,
            ).toBadgeMatchInput()

        val resolved = BadgePackMatcher.resolve(pack, input)
        assertEquals(3, resolved.size)
        assertEquals("r-4k", assertIs<ResolvedSpecBadge.ExternalImage>(resolved[0]).id)
        val combined = assertIs<ResolvedSpecBadge.ExternalImage>(resolved[1])
        assertEquals("a-at-dv", combined.id)
        assertEquals(setOf(MediaSpecBadge.DOLBY_ATMOS, MediaSpecBadge.DOLBY_VISION), combined.coveredBadges)
        assertEquals("🇨🇳", assertIs<ResolvedSpecBadge.ExternalText>(resolved[2]).name)
    }

    @Test
    fun `falls back to built-in badges when external pack has zero matches`() {
        val pack =
            ImportedBadgePack(
                summary = BadgePackSummary(id = "empty-match", name = "Empty"),
                document =
                    BadgePackDocument(
                        filters =
                            listOf(
                                BadgeFilter(
                                    id = "r-8k",
                                    name = "8K",
                                    pattern = "(?i)\\b8k\\b",
                                    imageURL = "https://example.com/8k.svg",
                                ),
                            ),
                    ),
            )
        val input = listOf(MediaSpecBadge.HD_1080P).toBadgeMatchInput()
        val resolved = BadgePackMatcher.resolve(pack, input)
        assertEquals(listOf(ResolvedSpecBadge.BuiltIn(MediaSpecBadge.HD_1080P)), resolved)
    }

    @Test
    fun `parseDocument rejects empty filters`() {
        assertFailsWith<IllegalArgumentException> {
            BadgePackMatcher.parseDocument("""{"groups": [], "filters": []}""")
        }
    }
}
