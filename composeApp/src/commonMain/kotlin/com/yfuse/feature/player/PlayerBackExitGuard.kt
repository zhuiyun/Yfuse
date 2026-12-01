package com.yfuse.feature.player

/**
 * 播放页面系统返回 / 边缘侧滑退出的二次确认状态机。
 *
 * 首次返回仅进入确认窗口并提示「再按一次退出播放」，在窗口内再次返回时放行退出；
 * 超时或进入锁屏 / 弹层 / 报错等场景时自动重置，避免误触边缘手势直接退出观影。
 */
internal class PlayerBackExitGuard(
    private val confirmWindowMs: Long = CONFIRM_WINDOW_MS,
) {
    private var armedAtMs: Long? = null

    fun isArmed(nowMs: Long): Boolean {
        val armedAt = armedAtMs ?: return false
        if (nowMs - armedAt !in 0L..confirmWindowMs) {
            armedAtMs = null
            return false
        }
        return true
    }

    /**
     * 记录一次系统返回操作。
     *
     * @return `true` 表示在确认窗口内二次确认，应直接退出；`false` 表示首次触发，已进入确认窗口并应拦截本次返回。
     */
    fun onBackPressed(nowMs: Long): Boolean {
        if (isArmed(nowMs)) {
            armedAtMs = null
            return true
        }
        armedAtMs = nowMs
        return false
    }

    fun reset() {
        armedAtMs = null
    }

    companion object {
        const val CONFIRM_WINDOW_MS = 2_000L
        const val CONFIRM_EXIT_MESSAGE = "再按一次退出播放"
    }
}
