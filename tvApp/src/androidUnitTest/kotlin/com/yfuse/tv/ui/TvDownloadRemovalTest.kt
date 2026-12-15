package com.yfuse.tv.ui

import com.yfuse.core.offline.OfflineRemovalOutcome
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TvDownloadRemovalTest {
    @Test
    fun only_a_confirmed_removal_says_that_files_were_deleted() {
        val removed = OfflineRemovalOutcome.Removed.tvRemovalNotice("测试")
        assertFalse(removed.isError)
        assertTrue(removed.message.contains("已删除《测试》"))
        val missing = OfflineRemovalOutcome.Missing.tvRemovalNotice("测试")
        assertFalse(missing.isError)
        assertTrue(missing.message.contains("已不在下载列表"))
        OfflineRemovalOutcome.entries
            .filterNot {
                it == OfflineRemovalOutcome.Removed || it == OfflineRemovalOutcome.Missing
            }.forEach {
                val notice = it.tvRemovalNotice("测试")
                assertTrue(notice.isError)
                assertFalse(notice.message.contains("已删除"))
            }
    }
}
