package com.yfuse.feature.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class ScrubFrameReadTest {
    @Test
    fun onlyTheUnchangedFocusedPreviewRechecksALateCacheCommit() =
        runTest {
            val result =
                readScrubFrame(false, false, {
                    delay(it)
                    false
                }, focused = true) {
                    "frame".takeIf { currentTime >= 1_300L }
                }
            assertEquals("frame", result)
            assertEquals(1_980L, currentTime)
            var calls = 0
            val changed =
                readScrubFrame<String>(false, false, { calls == 4 }, focused = true) {
                    calls++
                    null
                }
            assertNull(changed)
            assertEquals(4, calls)
        }

    @Test
    fun stepCanShowAFrameThatArrivesAfterTwoSeconds() =
        runTest {
            val frame =
                readScrubFrame(false, true, {
                    delay(it)
                    false
                }) {
                    "frame".takeIf { currentTime >= 2_000L }
                }
            assertEquals("frame", frame)
            assertEquals(2_700L, currentTime)
        }

    @Test
    fun aCanceledStepStopsReadingAndOrdinaryScrubbingHasABoundedBudget() =
        runTest {
            var reads = 0
            val step =
                launch {
                    readScrubFrame<String>(false, true, {
                        delay(it)
                        false
                    }) {
                        reads++
                        null
                    }
                }
            delay(4_000L)
            step.cancel()
            val readsAtExpiry = reads
            delay(2_000L)
            assertEquals(readsAtExpiry, reads)
            val start = currentTime
            assertNull(
                readScrubFrame<String>(false, false, {
                    delay(it)
                    false
                }) { null },
            )
            assertEquals(1_260L, currentTime - start)
        }

    @Test
    fun newTargetStopsTheOldDecodeAndLocalFilesDoNotPoll() =
        runTest {
            var reads = 0
            assertNull(
                readScrubFrame<String>(false, true, { true }) {
                    reads++
                    null
                },
            )
            assertNull(
                readScrubFrame<String>(true, true, { error("local retry") }) {
                    reads++
                    null
                },
            )
            assertEquals(2, reads)
        }
}
