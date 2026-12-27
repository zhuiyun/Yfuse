package com.yfuse.windows

// No configured server, network, or user artwork is needed to exercise the packaged layouts.
internal fun smokeMedia() =
    (1..12).map { n ->
        WinMediaItem(
            id = "demo$n",
            serverId = "fixture",
            title = "播放检查 · 第 $n 部",
            type = if (n == 1) "Series" else "Movie",
            overview = "简介与长标题排版检查。".repeat(12),
            year = 2026,
            durationMs = if (n == 1) 0L else 5_400_000L,
            positionMs = if (n == 1) 0L else 2_268_000L,
            played = n % 4 == 0,
            playedPercentage = 42.0,
            lastPlayed = 1_700_000_000_000L - n * 86_400_000L,
        )
    }

internal suspend fun WinController.smokePages() {
    check(System.getenv("YFUSE_WINDOWS_SMOKE") != null)
    suspend fun settle() {
        repeat(3) { androidx.compose.runtime.withFrameNanos { } }
    }
    for (page in Tab.entries) {
        tab = page
        settle()
        if (page == Tab.Library) {
            detail = items.first()
            episodes = listOf(WinMediaItem("ep", "fixture", "第一集", "Episode", season = 1, episode = 1))
            settle()
            show(null)
            settle()
        }
    }
    println("YFUSE_PAGES_OK")
}
