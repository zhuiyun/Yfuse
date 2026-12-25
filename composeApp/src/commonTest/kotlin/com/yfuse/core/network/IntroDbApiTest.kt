package com.yfuse.core.network

import com.yfuse.core.model.PlaybackSegment
import com.yfuse.core.model.PlaybackSegmentType
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IntroDbApiTest {
    private val episode = IntroDbQuery(1396, 81189, "tt0903747", 1, 1, 3_500_000L)

    @Test
    fun usesSeriesAndDurationAndOnlySkipsTerminalCredits() =
        runTest {
            val client =
                createTheOtherDbClient(
                    MockEngine { request ->
                        assertEquals("api.theintrodb.org", request.url.host)
                        assertEquals("/v4/media", request.url.encodedPath)
                        assertEquals("81189", request.url.parameters["tvdb_id"])
                        assertEquals("1", request.url.parameters["episode"])
                        assertEquals("3500000", request.url.parameters["duration_ms"])
                        assertNull(request.headers[HttpHeaders.Authorization])
                        respond(
                            """{"type":"tv","tvdb_id":81189,"season":1,"episode":1,
                    "intro":[{"start_ms":null,"end_ms":25000}],
                    "credits":[{"start_ms":3200000,"end_ms":3300000},{"start_ms":3430000,"end_ms":null}]}""",
                        )
                    },
                )
            try {
                assertEquals(
                    mapOf(
                        PlaybackSegment(PlaybackSegmentType.Intro, 0, 25_000) to "TheIntroDB",
                        PlaybackSegment(PlaybackSegmentType.Credits, 3_430_000, null) to "TheIntroDB",
                    ),
                    IntroDbApi(client).markers(episode),
                )
            } finally {
                client.close()
            }
        }

    @Test
    fun fillsMissingCreditsWithoutReplacingTheIntro() =
        runTest {
            val client =
                createTheOtherDbClient(
                    MockEngine { request ->
                        if (request.url.host == "api.theintrodb.org") {
                            respond(
                                """{"type":"tv","tvdb_id":81189,"season":1,"episode":1,
                                    "intro":[{"end_ms":25000}]}""",
                            )
                        } else {
                            assertEquals("api.introdb.app", request.url.host)
                            assertEquals("/segments", request.url.encodedPath)
                            assertEquals("tt0903747", request.url.parameters["imdb_id"])
                            assertEquals("1", request.url.parameters["season"])
                            respond(
                                """{"media_type":"tv","imdb_id":"tt0903747","season":1,"episode":1,
                        "intro":{"start_ms":0,"end_ms":31000},"outro":{"start_ms":3431000,"end_ms":3500000}}""",
                            )
                        }
                    },
                )
            try {
                val result = IntroDbApi(client).markers(episode)
                assertEquals(2, result.size)
                assertEquals("TheIntroDB", result[PlaybackSegment(PlaybackSegmentType.Intro, 0, 25_000)])
                assertEquals("IntroDB", result[PlaybackSegment(PlaybackSegmentType.Credits, 3_431_000, null)])
            } finally {
                client.close()
            }
        }

    @Test
    fun protectsPostCreditsScenesAndRejectsMismatchedEpisodes() =
        runTest {
            val client =
                createTheOtherDbClient(
                    MockEngine { request ->
                        when {
                            request.url.host == "api.theintrodb.org" -> respond("{}", HttpStatusCode.NotFound)
                            request.url.parameters["is_movie"] == "true" ->
                                respond(
                                    """{"media_type":"movie","imdb_id":"tt0903747","post_credits":{"start_ms":3499000},
                        "outro":{"start_ms":3431000,"end_ms":3500000}}""",
                                )
                            else ->
                                respond(
                                    """{"media_type":"tv","imdb_id":"tt0903747","season":1,"episode":2,
                        "intro":{"start_ms":0,"end_ms":90000}}""",
                                )
                        }
                    },
                )
            try {
                val api = IntroDbApi(client)
                assertTrue(api.markers(episode).isEmpty())
                assertTrue(api.markers(episode.copy(season = null, episode = null)).isEmpty())
                assertTrue(api.markers(episode.copy(durationMs = 0)).isEmpty())
            } finally {
                client.close()
            }
        }
}
