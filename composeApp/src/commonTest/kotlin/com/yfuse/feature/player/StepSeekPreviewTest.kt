package com.yfuse.feature.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class StepSeekPreviewTest {
    @Test
    fun slowFrameGetsTheEntireDisplayInterval() =
        runTest {
            val preview = StepSeekPreview(7_000L)
            launch {
                delay(2_500L)
                preview.frameShown()
            }
            preview.awaitExpiry()
            assertEquals(4_100L, currentTime)
        }

    @Test
    fun releasedDragCanFinishItsDecodeWithoutWaitingToCommitTheSeek() =
        runTest {
            val trace = SeekPreviewTrace("picture", 900L)
            val preview = StepSeekPreview(1_500L, continuedDrag = trace)
            assertEquals(trace.request, preview.trace.request)
            launch {
                delay(300L)
                preview.frameShown()
            }
            preview.awaitExpiry()
            assertEquals(700L, currentTime)
            StepSeekPreview(2_000L, continuedDrag = SeekPreviewTrace("picture", 1_500L)).awaitExpiry()
            assertEquals(2_200L, currentTime)
        }

    @Test
    fun cacheMissExpiresAndAnotherTargetsFrameCannotExtendIt() =
        runTest {
            val missing = StepSeekPreview(12_000L)
            StepSeekPreview(7_000L).frameShown()
            missing.awaitExpiry()
            assertEquals(4_000L, currentTime)
        }
}
