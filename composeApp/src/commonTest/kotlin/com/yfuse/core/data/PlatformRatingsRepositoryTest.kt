package com.yfuse.core.data

import com.yfuse.core.model.MediaRating
import com.yfuse.core.model.RatingSource
import com.yfuse.feature.json
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlatformRatingsRepositoryTest {
    @Test
    fun distinct_sources_use_exact_ids_and_cache_without_forwarding_server_identity() =
        runTest {
            var calls = 0
            val public =
                HttpClient(
                    mockEngine { request ->
                        calls++
                        assertEquals("v3-cinemeta.strem.io", request.url.host)
                        assertEquals("/meta/series/tt0903747.json", request.url.encodedPath)
                        assertNull(request.headers["Authorization"])
                        assertNull(request.headers["X-Emby-Token"])
                        assertTrue(request.url.parameters.isEmpty())
                        json("""{"meta":{"id":"tt0903747","imdbRating":"9.5"}}""")
                    },
                )
            val tmdbClient =
                HttpClient(
                    mockEngine { request ->
                        calls++
                        assertEquals("/3/tv/1396", request.url.encodedPath)
                        assertEquals("external_ids", request.url.parameters["append_to_response"])
                        json("""{"vote_average":8.9,"external_ids":{"imdb_id":"tt0903747"}}""")
                    },
                ) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
            try {
                val repository =
                    PlatformRatingsRepository(
                        public,
                        TmdbRepository(tmdbClient),
                        parsingDispatcher = StandardTestDispatcher(testScheduler),
                    )
                repeat(2) {
                    assertEquals(
                        listOf(MediaRating(RatingSource.Tmdb, 8.9), MediaRating(RatingSource.Imdb, 9.5)),
                        repository.ratings("Series", mapOf("Tmdb" to "1396")),
                    )
                }
                assertEquals(2, calls)
            } finally {
                public.close()
                tmdbClient.close()
            }
        }

    @Test
    fun missing_wrong_identity_and_invalid_scores_are_not_shown_as_imdb() {
        for (payload in listOf(
            "{}",
            "not json",
            """{"meta":{"id":"tt9999999","imdbRating":"8.5"}}""",
            """{"meta":{"id":"tt0903747","imdbRating":"11"}}""",
            """{"meta":{"id":"tt0903747","imdbRating":"N/A"}}""",
        )) {
            assertNull(parseCinemetaRating(payload, "tt0903747"))
        }
        assertTrue(!validImdbId("tt0903747?token=secret"))
    }

    @Test
    fun leaving_page_cancels_work_instead_of_caching_an_empty_result() =
        runTest {
            val client = HttpClient(mockEngine { throw CancellationException("route hidden") })
            try {
                val repository =
                    PlatformRatingsRepository(
                        client,
                        TmdbRepository(client),
                        parsingDispatcher = StandardTestDispatcher(testScheduler),
                    )
                assertFailsWith<CancellationException> { repository.ratings("Movie", mapOf("Imdb" to "tt1234567")) }
            } finally {
                client.close()
            }
        }

    private fun TestScope.mockEngine(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        MockEngine(
            MockEngineConfig().apply {
                // Requests, parsing and optional deadlines must share the same virtual clock.
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler(handler)
            },
        )
}
