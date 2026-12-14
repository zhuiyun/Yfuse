package com.yfuse.core2.android

import com.yfuse.core2.api.YExternalSubtitleSource
import com.yfuse.core2.api.YMediaItem
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExternalSubtitleAdditionTest {
    @Test
    fun appendingRetainsLiveTrackIdsAndInFlightCuesAcrossSurfaceChanges() =
        runTest {
            val completions = mutableListOf<AndroidExternalSubtitleSession.Completion>()
            val session =
                AndroidExternalSubtitleSession(
                    scope = this,
                    load = { source, _, id -> AndroidLoadedExternalSubtitle(source.catalogTrack(id), emptyList()) },
                    completed = completions::add,
                    dispatcher = StandardTestDispatcher(testScheduler),
                )
            val remote = YExternalSubtitleSource("https://example.invalid/original.srt", default = true)
            val local = YExternalSubtitleSource("file:/cache/test.srt", language = "迅雷简体 · 1")
            val item =
                YMediaItem(id = "movie", uri = "file:/movie.mkv", title = "movie", externalSubtitles = listOf(remote))
            val update = ExternalSubtitleAddition(item.id, listOf(remote, local))
            session.reset(item)
            val original =
                session.tracks
                    .single()
                    .track.id
            session.request(original)
            assertFalse(session.append("other", update))
            assertFalse(session.append(item.id, ExternalSubtitleAddition(item.id, listOf(local, remote))))
            assertFalse(session.append(item.id, ExternalSubtitleAddition(item.id, listOf(remote, remote))))
            assertFalse(
                session.append(
                    item.id,
                    ExternalSubtitleAddition(item.id, listOf(remote, remote.copy(uri = "http://invalid/x"))),
                ),
            )
            assertTrue(session.append(item.id, update))
            assertEquals(
                original,
                session.tracks
                    .first()
                    .track.id,
            )
            assertEquals(
                externalSubtitleTrackId(1),
                session.tracks
                    .last()
                    .track.id,
            )
            assertFalse(session.append(item.id, update))
            runCurrent()
            assertTrue(session.accept(completions.single()))
            session.request(externalSubtitleTrackId(1))
            runCurrent()
            assertTrue(session.accept(completions.last()))
            session.reset(item)
            assertEquals(2, session.tracks.size)
            session.reset(item.copy(id = "next"))
            assertEquals(1, session.tracks.size)
            session.close()
        }
}
