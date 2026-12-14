package com.yfuse.core.model

/**
 * Where a cold start lands.
 *
 * [Automatic] stays the default because it is right for both ends of the first-run/长期使用
 * split: with nothing connected yet 服务器 is where the first server is added, and once one
 * exists the library is what the app was opened for. The explicit choices exist because that
 * guess is still a guess — someone who lives in 搜索, or who juggles several servers, knows
 * better than the rule does.
 */
enum class StartupTab(
    val label: String,
    val description: String,
) {
    Automatic("自动", "有服务器时进入「库」，否则进入「服务器」"),

    /** Kept for persisted preferences from releases with a separate home tab. */
    Home("首页（已合并到库）", "原首页启动偏好现在进入媒体库"),
    Library("库", "直接进入媒体库"),
    Servers("服务器", "先挑一台服务器"),
    Watching("观看", "直接打开观看记录和续播"),
    CustomHome("首页", "打开自定义首页，隐藏时按连接状态自动进入"),
    LastHome("上次首页", "回到上次使用的自定义首页或按连接状态自动进入"),
    ;

    companion object {
        val selectable: List<StartupTab> = listOf(Automatic, Library, Watching, CustomHome, Servers, LastHome)
    }
}
