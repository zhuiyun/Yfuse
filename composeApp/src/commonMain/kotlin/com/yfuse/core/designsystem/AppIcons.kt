package com.yfuse.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The app's icon set: one geometry, one weight, one set of ends.
 *
 * It did not start that way. The glyphs were transcribed from the spec's SVGs one at a
 * time, and each carried whatever its source happened to specify, so the set drifted in
 * three directions at once:
 *
 *  * **Ends.** [strokeVector]'s defaults were butt caps and mitre joins, so every icon that
 *    did not name its own — 锁, 字幕, 音量, 心形, 书签, 星 — was drawn with squared-off ends
 *    inside an interface made entirely of rounded glass. The shackle on 锁 looked snipped.
 *  * **Weight.** Four stroke widths were in play: 1.9 for the tab bar, 1.8 for the set,
 *    2.0 for 下载, 2.2 for 聊天's dots. Side by side in one row — the player's chip strip
 *    does exactly that — the difference reads as some icons being bolder than others.
 *  * **Size.** No shared optical box. 云 ran the full 24 units edge to edge while 播放 sat
 *    in 14, so at a common `size(13.dp)` one was half again as big as the other.
 *
 * The system now, and what a new icon has to follow:
 *
 *  * **24×24 viewport, [BOX] optical square.** Everything is drawn inside x,y ∈ [3, 21].
 *    Icons need not fill it — a chevron shouldn't — but nothing may exceed it.
 *  * **[STROKE] everywhere**, round caps, round joins. These are the defaults, so an icon
 *    gets them by saying nothing.
 *  * **Solid glyphs are [SOLID_BOX]**, one unit inside the outline box, because a filled
 *    shape reads heavier than an outlined one of equal size — and they carry a hairline
 *    round-joined outline of their own so their corners match the rounded set around them.
 */
object AppIcons {
    // ------------------------------------------------------------ navigation

    /** Navigation glyphs use a larger optical box and heavier rounded edge for glass ink. */
    val Home =
        strokeVector("home", width = TAB_STROKE) {
            moveTo(2.9f, 11.3f)
            lineTo(12f, 3.5f)
            lineTo(21.1f, 11.3f)
        }.andPath(width = TAB_STROKE) {
            moveTo(5.2f, 9.7f)
            verticalLineTo(20.5f)
            horizontalLineTo(18.8f)
            verticalLineTo(9.7f)
        }.andPath(width = TAB_STROKE) {
            moveTo(9.3f, 20.5f)
            verticalLineTo(14.1f)
            horizontalLineTo(14.7f)
            verticalLineTo(20.5f)
        }.build()

    val Grid =
        strokeVector("grid", width = TAB_STROKE) {
            roundRect(2.9f, 2.9f, 8.1f, 8.1f, 2.3f)
            roundRect(13f, 2.9f, 8.1f, 8.1f, 2.3f)
            roundRect(2.9f, 13f, 8.1f, 8.1f, 2.3f)
            roundRect(13f, 13f, 8.1f, 8.1f, 2.3f)
        }.build()

    /** 搜索 in the dock: a heavy ring so it carries the same weight as the solid tab glyphs. */
    val SearchTab =
        search(
            name = "search-tab",
            width = TAB_SEARCH_STROKE,
            radius = 6.7f,
            center = 10.6f,
            handleEnd = 21f,
        )

    val User =
        strokeVector("user", width = TAB_STROKE) {
            circle(12f, 7.7f, 3.9f)
        }.andPath(width = TAB_STROKE) {
            moveTo(3.8f, 20.6f)
            curveToRelative(1.05f, -4.65f, 4.45f, -6.75f, 8.2f, -6.75f)
            reflectiveCurveToRelative(7.15f, 2.1f, 8.2f, 6.75f)
        }.build()

    /** Two stacked units with their status lamps. */
    val Server =
        strokeVector("server", width = TAB_STROKE) {
            roundRect(2.9f, 3.4f, 18.2f, 6.8f, 2.2f)
            roundRect(2.9f, 13.8f, 18.2f, 6.8f, 2.2f)
        }.andDots(7.1f to 6.8f, 7.1f to 17.2f).build()

    // ------------------------------------------------------------ settings (modern minimalist)

    /** 账号与同步 — sleek circular avatar inside a clean soft frame. */
    val SettingsAccount =
        strokeVector("settings-account") {
            circle(12f, 8.6f, 3.3f)
            moveTo(5.6f, 19.6f)
            curveTo(6.6f, 16.0f, 9.0f, 14.3f, 12f, 14.3f)
            curveTo(15.0f, 14.3f, 17.4f, 16.0f, 18.4f, 19.6f)
        }.andDots(18.6f to 6.2f).build()

    /** 服务器 — minimalist dual-capsule node rack with crisp status indicators. */
    val SettingsServer =
        strokeVector("settings-server") {
            roundRect(3.8f, 4.4f, 16.4f, 6.2f, 2.4f)
            roundRect(3.8f, 13.4f, 16.4f, 6.2f, 2.4f)
            moveTo(13.6f, 7.5f)
            horizontalLineTo(17.0f)
            moveTo(13.6f, 16.5f)
            horizontalLineTo(17.0f)
        }.andDots(7.6f to 7.5f, 7.6f to 16.5f).build()

    /** 插件 — modern isometric modular cube. */
    val SettingsPlugin =
        strokeVector("settings-plugin") {
            moveTo(12f, 3.8f)
            lineTo(19.2f, 7.9f)
            verticalLineTo(16.1f)
            lineTo(12f, 20.2f)
            lineTo(4.8f, 16.1f)
            verticalLineTo(7.9f)
            close()
            moveTo(12f, 12f)
            lineTo(19.2f, 7.9f)
            moveTo(12f, 12f)
            lineTo(4.8f, 7.9f)
            moveTo(12f, 12f)
            verticalLineTo(20.2f)
        }.build()

    /** 我的片单 — sleek layered bookmark card. */
    val SettingsCollections =
        strokeVector("settings-collections") {
            moveTo(7.2f, 4.4f)
            horizontalLineTo(16.8f)
            arcToRelative(1.8f, 1.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 1.8f, 1.8f)
            verticalLineTo(19.6f)
            lineTo(12f, 15.8f)
            lineTo(5.4f, 19.6f)
            verticalLineTo(6.2f)
            arcToRelative(1.8f, 1.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 1.8f, -1.8f)
            close()
            moveTo(9.4f, 8.8f)
            horizontalLineTo(14.6f)
        }.build()

    /** 观影统计 — minimalist ascending rounded bar chart. */
    val SettingsStats =
        strokeVector("settings-stats") {
            roundRect(4.4f, 12.6f, 3.6f, 6.8f, 1.4f)
            roundRect(10.2f, 8.6f, 3.6f, 10.8f, 1.4f)
            roundRect(16.0f, 4.6f, 3.6f, 14.8f, 1.4f)
        }.build()

    /** 家庭资料 — clean dual-profile silhouettes. */
    val SettingsFamily =
        strokeVector("settings-family") {
            circle(9.2f, 8.4f, 2.9f)
            moveTo(3.8f, 19.2f)
            curveTo(4.6f, 16.0f, 6.6f, 14.5f, 9.2f, 14.5f)
            curveTo(11.8f, 14.5f, 13.8f, 16.0f, 14.6f, 19.2f)
            circle(16.2f, 9.4f, 2.3f)
            moveTo(15.8f, 14.8f)
            curveTo(17.8f, 15.0f, 19.4f, 16.4f, 20.2f, 19.2f)
        }.build()

    /** 设备接力 — modern overlapping screen + phone transfer. */
    val SettingsHandoff =
        strokeVector("settings-handoff") {
            moveTo(10.2f, 16.8f)
            horizontalLineTo(5.6f)
            arcToRelative(1.8f, 1.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, -1.8f, -1.8f)
            verticalLineTo(6.4f)
            arcToRelative(1.8f, 1.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 1.8f, -1.8f)
            horizontalLineTo(16.8f)
            arcToRelative(1.8f, 1.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 1.8f, 1.8f)
            verticalLineTo(8.2f)
            roundRect(13.2f, 10.6f, 7.0f, 9.2f, 1.8f)
        }.andDots(16.7f to 17.4f).build()

    /** Trakt — minimalist circular badge with crisp check mark. */
    val SettingsTrakt =
        strokeVector("settings-trakt") {
            circle(12f, 12f, 8.2f)
            moveTo(8.4f, 12.2f)
            lineTo(10.9f, 14.7f)
            lineTo(15.8f, 9.6f)
        }.build()

    /** 播放设置 — sleek rounded squircle play badge. */
    val SettingsPlayback =
        strokeVector("settings-playback") {
            roundRect(3.8f, 4.8f, 16.4f, 14.4f, 4.0f)
        }.andSolidPath {
            moveTo(10.0f, 8.9f)
            lineTo(15.6f, 12.0f)
            lineTo(10.0f, 15.1f)
            close()
        }.build()

    /** 一起看 — modern paired cinema bubbles. */
    val SettingsWatchTogether =
        strokeVector("settings-watch-together") {
            roundRect(3.6f, 5.2f, 12.4f, 9.6f, 3.2f)
            moveTo(16.0f, 10.6f)
            horizontalLineTo(18.0f)
            arcToRelative(2.4f, 2.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 2.4f, 2.4f)
            verticalLineTo(16.6f)
            arcToRelative(2.4f, 2.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, -2.4f, 2.4f)
            horizontalLineTo(10.6f)
            arcToRelative(2.4f, 2.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, -2.4f, -2.4f)
            verticalLineTo(14.8f)
        }.andDots(8.0f to 10.0f, 11.6f to 10.0f).build()

    /** 打开链接 — crisp diagonal interlocking link capsules. */
    val SettingsLink =
        strokeVector("settings-link") {
            moveTo(10.4f, 13.6f)
            lineTo(13.6f, 10.4f)
            moveTo(13.2f, 15.8f)
            lineTo(11.1f, 17.9f)
            arcToRelative(3.6f, 3.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, -5.1f, -5.1f)
            lineTo(8.1f, 10.7f)
            moveTo(10.8f, 8.2f)
            lineTo(12.9f, 6.1f)
            arcToRelative(3.6f, 3.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 5.1f, 5.1f)
            lineTo(15.9f, 13.3f)
        }.build()

    /** 弹幕设置 — sleek rounded screen with flowing danmaku stream bars. */
    val SettingsDanmaku =
        strokeVector("settings-danmaku") {
            roundRect(3.6f, 5.0f, 16.8f, 14.0f, 3.4f)
            moveTo(7.2f, 9.4f)
            horizontalLineTo(13.8f)
            moveTo(10.2f, 13.0f)
            horizontalLineTo(16.8f)
            moveTo(7.2f, 15.8f)
            horizontalLineTo(11.4f)
        }.build()

    /** 下载与离线库 — minimalist down-arrow settling into a soft tray. */
    val SettingsDownload =
        strokeVector("settings-download") {
            moveTo(12f, 4.6f)
            verticalLineTo(14.2f)
            moveTo(8.2f, 10.8f)
            lineTo(12f, 14.6f)
            lineTo(15.8f, 10.8f)
            moveTo(4.8f, 15.8f)
            verticalLineTo(17.4f)
            arcToRelative(2.0f, 2.0f, 0f, isMoreThanHalf = false, isPositiveArc = false, 2.0f, 2.0f)
            horizontalLineTo(17.2f)
            arcToRelative(2.0f, 2.0f, 0f, isMoreThanHalf = false, isPositiveArc = false, 2.0f, -2.0f)
            verticalLineTo(15.8f)
        }.build()

    /** 同步状态与恢复 — clean dual-orbit sync arrows. */
    val SettingsSync =
        strokeVector("settings-sync") {
            moveTo(19.2f, 10.2f)
            arcToRelative(7.4f, 7.4f, 0f, isMoreThanHalf = false, isPositiveArc = false, -13.2f, -2.4f)
            moveTo(19.4f, 6.2f)
            verticalLineTo(10.2f)
            horizontalLineTo(15.4f)
            moveTo(4.8f, 13.8f)
            arcToRelative(7.4f, 7.4f, 0f, isMoreThanHalf = false, isPositiveArc = false, 13.2f, 2.4f)
            moveTo(4.6f, 17.8f)
            verticalLineTo(13.8f)
            horizontalLineTo(8.6f)
        }.build()

    /** 数据与诊断 — sleek minimalist pulse waveform inside a soft rounded frame. */
    val SettingsDiagnostics =
        strokeVector("settings-diagnostics") {
            roundRect(3.8f, 4.6f, 16.4f, 14.8f, 3.8f)
            moveTo(6.6f, 12.2f)
            horizontalLineTo(9.0f)
            lineTo(10.8f, 8.6f)
            lineTo(13.2f, 15.4f)
            lineTo(15.0f, 12.2f)
            horizontalLineTo(17.4f)
        }.build()

    /** 外观与交互 — modern 4-point sparkle + orbiting micro-star. */
    val SettingsAppearance =
        strokeVector("settings-appearance") {
            moveTo(11.0f, 4.2f)
            curveTo(11.3f, 8.4f, 12.6f, 9.7f, 16.8f, 10.0f)
            curveTo(12.6f, 10.3f, 11.3f, 11.6f, 11.0f, 15.8f)
            curveTo(10.7f, 11.6f, 9.4f, 10.3f, 5.2f, 10.0f)
            curveTo(9.4f, 9.7f, 10.7f, 8.4f, 11.0f, 4.2f)
            close()
            moveTo(17.6f, 14.6f)
            verticalLineTo(19.2f)
            moveTo(15.3f, 16.9f)
            horizontalLineTo(19.9f)
        }.build()

    /** 玻璃材质 — overlapping translucent rounded planes. */
    val SettingsGlass =
        strokeVector("settings-glass") {
            roundRect(4.2f, 4.4f, 11.4f, 11.4f, 3.0f)
            roundRect(8.4f, 8.2f, 11.4f, 11.4f, 3.0f)
        }.build()

    // ------------------------------------------------------------ transport

    val Play =
        solidVector("play") {
            moveTo(7.4f, 5.4f)
            lineTo(19.4f, 12f)
            lineTo(7.4f, 18.6f)
            close()
        }

    val Pause =
        solidVector("pause") {
            roundRect(7.6f, 6f, 3.2f, 12f, 1.3f)
            roundRect(13.2f, 6f, 3.2f, 12f, 1.3f)
        }

    /** Circular ten-second seek glyphs are deliberately not the double-triangle transport mark. */
    val SeekBackward10 =
        strokeVector("seek-backward-10", width = TRANSPORT_STROKE) {
            moveTo(8.2f, 6.2f)
            curveTo(5.4f, 7.5f, 3.9f, 10.6f, 4.6f, 13.8f)
            curveTo(5.4f, 17.4f, 8.6f, 19.7f, 12.3f, 19.7f)
            curveTo(16.5f, 19.7f, 19.8f, 16.3f, 19.8f, 12.1f)
            curveTo(19.8f, 8.9f, 17.8f, 6.1f, 14.9f, 4.9f)
        }.andPath(width = TRANSPORT_STROKE) {
            moveTo(8.2f, 3.5f)
            verticalLineTo(7.1f)
            horizontalLineTo(4.6f)
        }.andPath(width = TRANSPORT_DIGIT_STROKE) {
            moveTo(9.2f, 10.2f)
            lineTo(10.2f, 9.5f)
            verticalLineTo(14.7f)
            moveTo(15f, 9.5f)
            curveTo(13.7f, 9.5f, 13.2f, 10.5f, 13.2f, 12.1f)
            curveTo(13.2f, 13.7f, 13.7f, 14.7f, 15f, 14.7f)
            curveTo(16.3f, 14.7f, 16.8f, 13.7f, 16.8f, 12.1f)
            curveTo(16.8f, 10.5f, 16.3f, 9.5f, 15f, 9.5f)
            close()
        }.build()

    /** Mirror of [SeekBackward10], retaining the same centred 10-second label. */
    val SeekForward10 =
        strokeVector("seek-forward-10", width = TRANSPORT_STROKE) {
            moveTo(15.8f, 6.2f)
            curveTo(18.6f, 7.5f, 20.1f, 10.6f, 19.4f, 13.8f)
            curveTo(18.6f, 17.4f, 15.4f, 19.7f, 11.7f, 19.7f)
            curveTo(7.5f, 19.7f, 4.2f, 16.3f, 4.2f, 12.1f)
            curveTo(4.2f, 8.9f, 6.2f, 6.1f, 9.1f, 4.9f)
        }.andPath(width = TRANSPORT_STROKE) {
            moveTo(15.8f, 3.5f)
            verticalLineTo(7.1f)
            horizontalLineTo(19.4f)
        }.andPath(width = TRANSPORT_DIGIT_STROKE) {
            moveTo(9.2f, 10.2f)
            lineTo(10.2f, 9.5f)
            verticalLineTo(14.7f)
            moveTo(15f, 9.5f)
            curveTo(13.7f, 9.5f, 13.2f, 10.5f, 13.2f, 12.1f)
            curveTo(13.2f, 13.7f, 13.7f, 14.7f, 15f, 14.7f)
            curveTo(16.3f, 14.7f, 16.8f, 13.7f, 16.8f, 12.1f)
            curveTo(16.8f, 10.5f, 16.3f, 9.5f, 15f, 9.5f)
            close()
        }.build()

    /** Two heads pointing back, inside the solid box rather than off the viewport edge. */
    val Rewind =
        solidVector("rewind") {
            moveTo(11.7f, 5.6f)
            verticalLineToRelative(12.8f)
            lineTo(3.9f, 12f)
            close()
            moveTo(20.1f, 5.6f)
            verticalLineToRelative(12.8f)
            lineTo(12.3f, 12f)
            close()
        }

    /** Mirror of [Rewind] across x = 12. */
    val Forward =
        solidVector("forward") {
            moveTo(12.3f, 5.6f)
            verticalLineToRelative(12.8f)
            lineTo(20.1f, 12f)
            close()
            moveTo(3.9f, 5.6f)
            verticalLineToRelative(12.8f)
            lineTo(11.7f, 12f)
            close()
        }

    val Previous =
        solidVector("previous") {
            roundRect(4.4f, 5.6f, 2.6f, 12.8f, 1.2f)
            moveTo(19.4f, 5.6f)
            verticalLineToRelative(12.8f)
            lineTo(8.6f, 12f)
            close()
        }

    val Next =
        solidVector("next") {
            roundRect(17f, 5.6f, 2.6f, 12.8f, 1.2f)
            moveTo(4.6f, 5.6f)
            verticalLineToRelative(12.8f)
            lineTo(15.4f, 12f)
            close()
        }

    // ------------------------------------------------------------ player chrome

    val Lock =
        strokeVector("lock") {
            roundRect(4.6f, 10.6f, 14.8f, 9.4f, 2.4f)
        }.andPath {
            moveTo(8f, 10.6f)
            verticalLineTo(7.6f)
            arcToRelative(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 8f, 0f)
            verticalLineTo(10.6f)
        }.build()

    val Unlock =
        strokeVector("unlock") {
            roundRect(4.6f, 10.6f, 14.8f, 9.4f, 2.4f)
        }.andPath {
            moveTo(8f, 10.6f)
            verticalLineTo(7.6f)
            arcToRelative(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 7.4f, -2.1f)
        }.build()

    /** Password visibility toggle, kept inside the shared rounded 24 dp optical system. */
    val Eye =
        strokeVector("eye") {
            moveTo(3.2f, 12f)
            curveTo(5.4f, 7.9f, 8.4f, 5.8f, 12f, 5.8f)
            curveTo(15.6f, 5.8f, 18.6f, 7.9f, 20.8f, 12f)
            curveTo(18.6f, 16.1f, 15.6f, 18.2f, 12f, 18.2f)
            curveTo(8.4f, 18.2f, 5.4f, 16.1f, 3.2f, 12f)
            close()
        }.andPath {
            circle(12f, 12f, 2.7f)
        }.build()

    val Menu =
        strokeVector("menu") {
            moveTo(4f, 6.6f)
            horizontalLineTo(20f)
            moveTo(4f, 12f)
            horizontalLineTo(20f)
            moveTo(4f, 17.4f)
            horizontalLineTo(14f)
        }.build()

    /** Episode drawer — three bullet rows, matching the player control stroke. */
    val EpisodeList =
        strokeVector("episode-list") {
            moveTo(9f, 5.6f)
            horizontalLineTo(20.2f)
            moveTo(9f, 12f)
            horizontalLineTo(20.2f)
            moveTo(9f, 18.4f)
            horizontalLineTo(20.2f)
        }.andDots(4.6f to 5.6f, 4.6f to 12f, 4.6f to 18.4f).build()

    /**
     * Enter fullscreen — and nothing else. It carried 切换画面比例 until [AspectFit] took
     * that over; the four brackets are too well known as the fullscreen mark to spend on a
     * second meaning.
     */
    val Expand =
        strokeVector("expand") {
            moveTo(9.2f, 4.2f)
            horizontalLineTo(4.2f)
            verticalLineTo(9.2f)
            moveTo(14.8f, 4.2f)
            horizontalLineTo(19.8f)
            verticalLineTo(9.2f)
            moveTo(9.2f, 19.8f)
            horizontalLineTo(4.2f)
            verticalLineTo(14.8f)
            moveTo(14.8f, 19.8f)
            horizontalLineTo(19.8f)
            verticalLineTo(14.8f)
        }.build()

    val Collapse =
        strokeVector("collapse") {
            moveTo(4.2f, 9.2f)
            horizontalLineTo(9.2f)
            verticalLineTo(4.2f)
            moveTo(19.8f, 9.2f)
            horizontalLineTo(14.8f)
            verticalLineTo(4.2f)
            moveTo(4.2f, 14.8f)
            horizontalLineTo(9.2f)
            verticalLineTo(19.8f)
            moveTo(19.8f, 14.8f)
            horizontalLineTo(14.8f)
            verticalLineTo(19.8f)
        }.build()

    /**
     * 画面比例 · 适应 — the whole frame fits the screen, leaving bars above and below.
     *
     * This action used to borrow [Expand] / [Collapse]. Those four corner brackets are the
     * universal enter/exit-fullscreen mark, so at the player's 12dp they answer a question
     * nobody asked — 全屏 — while the control actually cycles the picture's fit. The pair
     * below says it with the thing itself: where the picture sits inside the screen, and
     * whether there are bars.
     */
    val AspectFit =
        strokeVector("aspect-fit") {
            roundRect(3.2f, 5.2f, 17.6f, 13.6f, 2.6f)
        }.andSolidPath {
            roundRect(6.3f, 9.4f, 11.4f, 5.2f, 1.1f)
        }.build()

    /** 画面比例 · 填充 — the picture reaches both edges; nothing is left over to letterbox. */
    val AspectFill =
        strokeVector("aspect-fill") {
            roundRect(3.2f, 5.2f, 17.6f, 13.6f, 2.6f)
        }.andSolidPath {
            roundRect(6.3f, 6.5f, 11.4f, 11f, 1.1f)
        }.build()

    /** Subtitle tracks — the familiar CC mark inside a screen. */
    val Subtitle =
        strokeVector("subtitle") {
            roundRect(3.2f, 5.2f, 17.6f, 13.6f, 2.8f)
        }.andPath(width = 1.65f) {
            moveTo(10.1f, 10.1f)
            curveTo(9.5f, 9.4f, 8.7f, 9.1f, 7.9f, 9.1f)
            curveTo(6.3f, 9.1f, 5.5f, 10.2f, 5.5f, 12f)
            curveTo(5.5f, 13.8f, 6.3f, 14.9f, 7.9f, 14.9f)
            curveTo(8.7f, 14.9f, 9.5f, 14.6f, 10.1f, 13.9f)
            moveTo(18.5f, 10.1f)
            curveTo(17.9f, 9.4f, 17.1f, 9.1f, 16.3f, 9.1f)
            curveTo(14.7f, 9.1f, 13.9f, 10.2f, 13.9f, 12f)
            curveTo(13.9f, 13.8f, 14.7f, 14.9f, 16.3f, 14.9f)
            curveTo(17.1f, 14.9f, 17.9f, 14.6f, 18.5f, 13.9f)
        }.build()

    /** Speech bubble with a vector 弹 glyph; independent of device fonts and font scaling. */
    val Danmaku =
        strokeVector("danmaku") { danmakuBubble() }
            .andPath(width = DANMAKU_GLYPH_STROKE) { danmakuGlyph() }
            .build()

    /**
     * [Danmaku] struck through, for 弹幕 switched off. A gap is cut either side of the slash: without
     * it, at the player's 12dp the slash read as one more stroke of 弹.
     */
    val DanmakuOff =
        VectorParts("danmaku-off", newBuilder("danmaku-off"))
            .andClippedPath(clip = { besideDanmakuSlash() }) { danmakuBubble() }
            .andClippedPath(width = DANMAKU_GLYPH_STROKE, clip = { besideDanmakuSlash() }) { danmakuGlyph() }
            .andPath {
                moveTo(4.3f, 4.3f)
                lineTo(19.7f, 19.7f)
            }.build()

    /** Room chat — a speech bubble with three dots. */
    val Chat =
        strokeVector("chat") {
            roundRect(3.2f, 4.6f, 17.6f, 12.8f, 3.2f)
            moveTo(8f, 17.4f)
            lineTo(6.2f, 20.4f)
            lineTo(11.8f, 17.4f)
        }.andDots(8f to 11f, 12f to 11f, 16f to 11f).build()

    val Volume =
        strokeVector("volume") {
            moveTo(3.8f, 9.8f)
            verticalLineToRelative(4.4f)
            horizontalLineToRelative(3.9f)
            lineToRelative(4.9f, 3.9f)
            verticalLineTo(5.9f)
            lineTo(7.7f, 9.8f)
            close()
        }.andPath {
            moveTo(16.3f, 9.1f)
            arcToRelative(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 0f, 5.8f)
        }.build()

    /** Audio track selection — paired notes, distinct from the device-volume speaker. */
    val AudioTrack =
        strokeVector("audio-track") {
            moveTo(10.2f, 17.1f)
            verticalLineTo(6.7f)
            lineTo(19.2f, 4.4f)
            verticalLineTo(14.8f)
            moveTo(10.2f, 9.2f)
            lineTo(19.2f, 6.9f)
        }.andPath(width = 2.1f) {
            circle(7.4f, 17.2f, 2.8f)
            circle(16.4f, 14.9f, 2.8f)
        }.build()

    val Cast =
        strokeVector("cast") {
            moveTo(4.2f, 11.1f)
            verticalLineTo(6.8f)
            arcToRelative(2.1f, 2.1f, 0f, isMoreThanHalf = false, isPositiveArc = true, 2.1f, -2.1f)
            horizontalLineTo(18.2f)
            arcToRelative(2.1f, 2.1f, 0f, isMoreThanHalf = false, isPositiveArc = true, 2.1f, 2.1f)
            verticalLineTo(16.7f)
            moveTo(4.2f, 15.1f)
            curveTo(7.2f, 15.1f, 9.6f, 17.5f, 9.6f, 20.5f)
            moveTo(4.2f, 11.2f)
            curveTo(9.4f, 11.2f, 13.5f, 15.3f, 13.5f, 20.5f)
        }.andDots(4.2f to 20.1f).build()

    /** Playback source — two independent video tiles make server/source switching explicit. */
    val PlaybackSource =
        strokeVector("playback-source") {
            roundRect(3.2f, 4.1f, 13.3f, 10.2f, 2.2f)
            roundRect(7.5f, 9.7f, 13.3f, 10.2f, 2.2f)
        }.andSolidPath {
            moveTo(8f, 7.4f)
            lineTo(12.3f, 9.8f)
            lineTo(8f, 12.2f)
            close()
        }.build()

    /** Intro/outro markers — start and end gates around the playback head. */
    val SkipMarkers =
        strokeVector("skip-markers") {
            moveTo(5.1f, 4.4f)
            verticalLineTo(19.6f)
            horizontalLineTo(8f)
            moveTo(18.9f, 4.4f)
            verticalLineTo(19.6f)
            horizontalLineTo(16f)
        }.andSolidPath {
            moveTo(9.3f, 8f)
            lineTo(15.2f, 12f)
            lineTo(9.3f, 16f)
            close()
        }.build()

    val PictureInPicture =
        strokeVector("picture-in-picture") {
            roundRect(3.2f, 5.2f, 17.6f, 13.6f, 2.6f)
            roundRect(12.2f, 11.4f, 6.6f, 5f, 1.4f)
        }.build()

    /** 旋转锁, on: the phone on its side beside a shut padlock — [Lock]'s shackle, smaller. */
    val RotationLocked =
        strokeVector("rotation-locked") {
            roundRect(3.2f, 7.2f, 10.6f, 9.6f, 1.8f)
            roundRect(14.8f, 12.4f, 6f, 5.4f, 1.3f)
        }.andPath {
            moveTo(16.2f, 12.4f)
            verticalLineTo(10.8f)
            arcToRelative(1.6f, 1.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 3.2f, 0f)
            verticalLineTo(12.4f)
        }.build()

    /** 旋转锁, off: the same padlock open, as [Unlock] opens. */
    val RotationUnlocked =
        strokeVector("rotation-unlocked") {
            roundRect(3.2f, 7.2f, 10.6f, 9.6f, 1.8f)
            roundRect(14.8f, 12.4f, 6f, 5.4f, 1.3f)
        }.andPath {
            moveTo(16.2f, 12.4f)
            verticalLineTo(10.8f)
            arcToRelative(1.6f, 1.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 2.96f, -0.84f)
        }.build()

    // ------------------------------------------------------------ controls

    /**
     * Three dots — the overflow affordance, and nothing else.
     *
     * The dot radius was 1.65 in a 24 viewport, which is a 2.3dp mark at the toolbar's 17dp size:
     * next to a 13dp stroked glyph in the same capsule it read as a speck, and a filter that had
     * been applied announced itself only by tinting that speck. 2.1 keeps the dots from merging
     * (1.9 units of air between them) while lifting the ink to 3dp.
     */
    val More = dotVector("more", 5.9f to 12f, 12f to 12f, 18.1f to 12f, radius = 2.1f)

    /**
     * 筛选 — the funnel, for the list pages that sort and narrow rather than overflow.
     *
     * These pages used [More], which promises a menu and opens a filter sheet. The funnel is
     * drawn in the same 24-viewport [STROKE] language as the rest of the set, and spans the full
     * 4.4–19.6 box so it carries the same weight as [Refresh] beside it.
     */
    val Filter =
        strokeVector("filter") {
            moveTo(4.4f, 5.6f)
            lineTo(19.6f, 5.6f)
            lineTo(13.8f, 12.4f)
            verticalLineTo(18.8f)
            lineTo(10.2f, 20.2f)
            verticalLineTo(12.4f)
            close()
        }.build()

    /** Pencil — 编辑服务器, and anything else that renames rather than replaces. */
    val Edit =
        strokeVector("edit") {
            moveTo(14.6f, 5.2f)
            lineTo(18.8f, 9.4f)
            lineTo(8.2f, 20f)
            lineTo(4f, 20f)
            verticalLineTo(15.8f)
            close()
        }.andPath {
            // Where the shaft ends and the tip begins.
            moveTo(13.2f, 6.6f)
            lineTo(17.4f, 10.8f)
        }.build()

    val ChevronLeft =
        strokeVector("chevron-left") {
            moveTo(14.8f, 5.2f)
            lineTo(8.4f, 12f)
            lineTo(14.8f, 18.8f)
        }.build()

    val Shuffle =
        strokeVector("shuffle") {
            moveTo(3f, 6f)
            horizontalLineTo(6f)
            lineTo(16f, 18f)
            horizontalLineTo(21f)
            moveTo(18f, 15f)
            lineTo(21f, 18f)
            lineTo(18f, 21f)
            moveTo(3f, 18f)
            horizontalLineTo(6f)
            lineTo(9.5f, 14f)
            moveTo(13.5f, 9f)
            lineTo(16f, 6f)
            horizontalLineTo(21f)
            moveTo(18f, 3f)
            lineTo(21f, 6f)
            lineTo(18f, 9f)
        }.build()

    val ChevronDown =
        strokeVector("chevron-down") {
            moveTo(5.2f, 9.2f)
            lineTo(12f, 15.6f)
            lineTo(18.8f, 9.2f)
        }.build()

    val ChevronRight =
        strokeVector("chevron-right") {
            moveTo(9.2f, 5.2f)
            lineTo(15.6f, 12f)
            lineTo(9.2f, 18.8f)
        }.build()

    val Check =
        strokeVector("check") {
            moveTo(4.6f, 12.6f)
            lineTo(9.7f, 17.7f)
            lineTo(19.4f, 6.9f)
        }.build()

    val Close =
        strokeVector("close") {
            moveTo(5.6f, 5.6f)
            lineTo(18.4f, 18.4f)
            moveTo(18.4f, 5.6f)
            lineTo(5.6f, 18.4f)
        }.build()

    val Search = search("search")

    val Add =
        strokeVector("add") {
            moveTo(12f, 4.8f)
            verticalLineTo(19.2f)
            moveTo(4.8f, 12f)
            horizontalLineTo(19.2f)
        }.build()

    /**
     * 追剧中心 — calendar structure plus the set's small solid playback anchor.
     *
     * The frame and binding tabs carry the shared rounded outline; the play mark stays
     * solid so the glyph remains legible in the home's 17dp glass action.
     */
    val WatchCalendar =
        strokeVector("watch-calendar") {
            roundRect(3.2f, 5.2f, 17.6f, 15.3f, 2.6f)
            moveTo(3.2f, 9.4f)
            horizontalLineTo(20.8f)
        }.andPath {
            moveTo(8f, 3.5f)
            verticalLineTo(6.8f)
            moveTo(16f, 3.5f)
            verticalLineTo(6.8f)
        }.andSolidPath {
            moveTo(9.8f, 12.1f)
            lineTo(15.7f, 15.45f)
            lineTo(9.8f, 18.8f)
            close()
        }.build()

    /**
     * ↻ — 追剧日历's manual re-check.
     *
     * Three quarters of a circle with an arrowhead on the open end, which is the shape
     * everyone reads as "do that again".
     */
    val Refresh =
        strokeVector("refresh") {
            moveTo(19.2f, 8.8f)
            arcToRelative(7.6f, 7.6f, 0f, isMoreThanHalf = true, isPositiveArc = false, 1.4f, 4.2f)
            moveTo(19.2f, 4.2f)
            verticalLineTo(8.8f)
            horizontalLineTo(14.6f)
        }.build()

    /** Update reminder — the same rounded 24×24 stroke language as the rest of AppIcons. */
    val Bell =
        strokeVector("bell") {
            moveTo(5.3f, 17.4f)
            lineTo(6.9f, 15.2f)
            verticalLineTo(10.2f)
            curveTo(6.9f, 7.1f, 9f, 4.7f, 12f, 4.7f)
            curveTo(15f, 4.7f, 17.1f, 7.1f, 17.1f, 10.2f)
            verticalLineTo(15.2f)
            lineTo(18.7f, 17.4f)
            close()
        }.andPath {
            moveTo(9.7f, 19.2f)
            curveTo(10.2f, 20.1f, 11f, 20.5f, 12f, 20.5f)
            curveTo(13f, 20.5f, 13.8f, 20.1f, 14.3f, 19.2f)
        }.build()

    /** 分享 — an arrow leaving an open tray, the platform's share glyph. */
    val Share =
        strokeVector("share") {
            moveTo(12f, 3.8f)
            verticalLineTo(14.2f)
            moveTo(8.4f, 7.4f)
            lineTo(12f, 3.8f)
            lineTo(15.6f, 7.4f)
            moveTo(8.4f, 10.4f)
            horizontalLineTo(6.8f)
            arcToRelative(1.9f, 1.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, -1.9f, 1.9f)
            verticalLineTo(18.3f)
            arcToRelative(1.9f, 1.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 1.9f, 1.9f)
            horizontalLineTo(17.2f)
            arcToRelative(1.9f, 1.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 1.9f, -1.9f)
            verticalLineTo(12.3f)
            arcToRelative(1.9f, 1.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, -1.9f, -1.9f)
            horizontalLineTo(15.6f)
        }.build()

    /** 移除 — a bin with its lid on and a cross inside; 播出日历 uses it for 取消追剧. */
    val Remove =
        strokeVector("remove") {
            moveTo(4.6f, 6.7f)
            horizontalLineTo(19.4f)
            moveTo(9.3f, 6.7f)
            verticalLineTo(5.1f)
            arcToRelative(0.9f, 0.9f, 0f, isMoreThanHalf = false, isPositiveArc = true, 0.9f, -0.9f)
            horizontalLineTo(13.8f)
            arcToRelative(0.9f, 0.9f, 0f, isMoreThanHalf = false, isPositiveArc = true, 0.9f, 0.9f)
            verticalLineTo(6.7f)
        }.andPath {
            moveTo(6.4f, 6.7f)
            lineTo(7.15f, 18.4f)
            curveTo(7.22f, 19.36f, 7.98f, 20.1f, 8.94f, 20.1f)
            horizontalLineTo(15.06f)
            curveTo(16.02f, 20.1f, 16.78f, 19.36f, 16.85f, 18.4f)
            lineTo(17.6f, 6.7f)
        }.andPath {
            moveTo(10.2f, 11.1f)
            lineTo(13.8f, 14.7f)
            moveTo(13.8f, 11.1f)
            lineTo(10.2f, 14.7f)
        }.build()

    val Download =
        strokeVector("download") {
            moveTo(12f, 4.4f)
            verticalLineTo(14.8f)
            moveTo(12f, 14.8f)
            lineTo(7.7f, 10.5f)
            moveTo(12f, 14.8f)
            lineTo(16.3f, 10.5f)
            moveTo(4.8f, 19.2f)
            horizontalLineTo(19.2f)
        }.build()

    /**
     * 片源 — the detail page marks each reachable server with a cloud.
     *
     * Redrawn on the shared box. The transcribed original was built on an r=8 lobe that put
     * the shape from x=1 to x=23, half again the width of everything it sat beside.
     */
    val Cloud =
        strokeVector("cloud") {
            moveTo(17.2f, 11.2f)
            horizontalLineToRelative(-1.05f)
            arcToRelative(6.2f, 6.2f, 0f, isMoreThanHalf = true, isPositiveArc = false, -6f, 7.75f)
            horizontalLineToRelative(7.05f)
            arcToRelative(3.9f, 3.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, 0f, -7.75f)
            close()
        }.build()

    /** 详情 — the button supplies the glass circle, so the glyph must not supply another. */
    val Info =
        strokeVector("info") {
            moveTo(12f, 10.2f)
            verticalLineTo(18.2f)
        }.andDots(12f to 5.8f)
            .build()

    /** 手势与快捷键 — a touch and the two rings it sends out. */
    val Gesture =
        strokeVector("gesture") {
            moveTo(7.5f, 15f)
            arcToRelative(4.5f, 4.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 9f, 0f)
            moveTo(4f, 15f)
            arcToRelative(8f, 8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 16f, 0f)
        }.andDots(12f to 15f)
            .build()

    // ------------------------------------------------- state glyphs (收藏 / 稍后 / 评分)

    /** 收藏 — outline; [HeartFilled] is the same contour filled. */
    val Heart = strokeVector("heart") { heart() }.build()
    val HeartFilled = solidVector("heart-filled") { heart() }

    /** 稍后观看 — outline bookmark; [BookmarkFilled] marks the queued state. */
    val Bookmark = strokeVector("bookmark") { bookmark() }.build()
    val BookmarkFilled = solidVector("bookmark-filled") { bookmark() }

    /** 评分 — the star that precedes a community rating. */
    val Star = strokeVector("star") { star() }.build()
    val StarFilled = solidVector("star-filled") { star() }

    // ------------------------------------------------------------ library counts

    /**
     * 电影 — a film body with its two perforation strips.
     *
     * Drawn as one rounded rect plus four sprocket holes rather than the usual clapperboard:
     * at the 12dp the server cards use it, a clapper's angled bar collapses into a smudge,
     * while holes stay legible because they are the widest features on the glyph.
     */
    val Movie =
        strokeVector("movie") {
            roundRect(2.9f, 5.2f, 18.2f, 13.6f, 2.4f)
        }.andPath {
            moveTo(7.4f, 5.2f)
            verticalLineTo(18.8f)
        }.andPath {
            moveTo(16.6f, 5.2f)
            verticalLineTo(18.8f)
        }.andDots(5.1f to 8.6f, 5.1f to 15.4f, 18.9f to 8.6f, 18.9f to 15.4f)
            .build()

    /** 剧集 — a screen on a stand, the counterpart to [Movie]. */
    val Series =
        strokeVector("series") {
            roundRect(2.9f, 6.6f, 18.2f, 12.2f, 2.4f)
        }.andPath {
            moveTo(8.2f, 2.9f)
            lineTo(12f, 6.6f)
            lineTo(15.8f, 2.9f)
        }.build()

    /**
     * 文件夹 — a folder and its tab, for 文件来源. No flap line across the front: at the 14dp a
     * browser row draws it, that line and the top edge merge into one heavy bar.
     */
    val Folder =
        strokeVector("folder") {
            moveTo(3.2f, 7.1f)
            arcToRelative(1.9f, 1.9f, 0f, isMoreThanHalf = false, isPositiveArc = true, 1.9f, -1.9f)
            horizontalLineTo(9.2f)
            lineTo(11.1f, 7.4f)
            horizontalLineTo(18.9f)
            arcToRelative(1.9f, 1.9f, 0f, isMoreThanHalf = false, isPositiveArc = true, 1.9f, 1.9f)
            verticalLineTo(16.9f)
            arcToRelative(1.9f, 1.9f, 0f, isMoreThanHalf = false, isPositiveArc = true, -1.9f, 1.9f)
            horizontalLineTo(5.1f)
            arcToRelative(1.9f, 1.9f, 0f, isMoreThanHalf = false, isPositiveArc = true, -1.9f, -1.9f)
            close()
        }.build()

    // ------------------------------------------------------------ navigation
    //
    // The bar's own family, drawn apart from the general set.
    //
    // The tabs used to be fine 1.6 outlines in a grey ink: four drawings of roughly equal
    // weight, which at the bar's size read as one texture and disappeared over artwork. These
    // are silhouettes — solid shapes with the one feature each needs cut straight through
    // them, so the glass shows in the holes and the glyph still reads at a glance from the
    // edge of vision. They share the optical box, the corner radius and [TAB_SOLID_LINE] for
    // the few strokes that remain, so they still read as one set.

    /** 首页 — a playback display with the play triangle cut out of it, on a short stand. */
    val TabHome =
        solidParts("tab-home")
            .andSolidShape(evenOdd = true) {
                roundRect(3f, 4.2f, 18f, 14f, 3.2f)
                moveTo(10.1f, 7.8f)
                lineTo(15.7f, 11f)
                lineTo(10.1f, 14.2f)
                close()
            }.andPath(width = TAB_SOLID_LINE) {
                moveTo(8.6f, 21f)
                horizontalLineTo(15.4f)
            }.build()

    /**
     * 库 — two viewing panes, the front one solid and the back one lighter, with a gap cut
     * around the front pane so the overlap reads as two things rather than one blob.
     */
    val TabLibrary =
        solidParts("tab-library")
            .andClippedSolidShape(
                alpha = 0.55f,
                clip = { roundRect(9.4f, 3f, 11.6f, 14.4f, 3.2f) },
            ) {
                roundRect(9.4f, 3f, 11.6f, 14.4f, 3.2f)
                roundRect(2.05f, 5.65f, 13.5f, 16.3f, 4.15f)
            }.andSolidShape {
                roundRect(3f, 6.6f, 11.6f, 14.4f, 3.2f)
            }.build()

    /** 观看 — a rounded replay ring surrounding a solid play mark, matching the dock family. */
    val TabWatching =
        solidParts("tab-watching")
            .andPath(width = TAB_SOLID_LINE) {
                moveTo(6.4f, 6.1f)
                curveTo(7.9f, 4.6f, 9.9f, 3.8f, 12f, 3.8f)
                curveTo(16.5f, 3.8f, 20.2f, 7.5f, 20.2f, 12f)
                curveTo(20.2f, 16.5f, 16.5f, 20.2f, 12f, 20.2f)
                curveTo(7.5f, 20.2f, 3.8f, 16.5f, 3.8f, 12f)
            }.andPath(width = TAB_SOLID_LINE) {
                moveTo(6.4f, 3.6f)
                verticalLineTo(7.4f)
                horizontalLineTo(2.9f)
            }.andSolidShape {
                moveTo(10.5f, 8.3f)
                lineTo(16f, 12f)
                lineTo(10.5f, 15.7f)
                close()
            }.build()

    /** 服务器 — one unit with two lamps cut through it, an antenna arc and a grounding line. */
    val TabServers =
        solidParts("tab-servers")
            .andSolidShape(evenOdd = true) {
                roundRect(3f, 9.2f, 18f, 8.6f, 3.2f)
                circle(7.5f, 13.5f, 1.4f)
                circle(11.1f, 13.5f, 1.4f)
            }.andPath(width = TAB_SOLID_LINE) {
                moveTo(7.4f, 5.9f)
                curveToRelative(2.7f, -2.4f, 6.5f, -2.4f, 9.2f, 0f)
            }.andPath(width = TAB_SOLID_LINE) {
                moveTo(7f, 21f)
                horizontalLineTo(17f)
            }.build()

    /** 我的 — solid head and shoulders. */
    val TabProfile =
        solidParts("tab-profile")
            .andSolidShape {
                circle(12f, 7.9f, 4.3f)
            }.andSolidShape {
                moveTo(3.9f, 20.2f)
                curveToRelative(0.9f, -4.6f, 4.2f, -7f, 8.1f, -7f)
                reflectiveCurveToRelative(7.2f, 2.4f, 8.1f, 7f)
                curveToRelative(0.15f, 0.8f, -0.5f, 1.5f, -1.3f, 1.5f)
                horizontalLineTo(5.2f)
                curveToRelative(-0.8f, 0f, -1.45f, -0.7f, -1.3f, -1.5f)
                close()
            }.build()
}

// ---------------------------------------------------------------- the system

private const val VIEWPORT = 24f

/** The optical square every glyph is drawn inside: x, y ∈ [3, 21]. */
private const val BOX = 18f

/** One weight for the whole set. */
private const val STROKE = 1.8f

/** Slightly lighter transport rings keep the number legible at the player's 14dp icon size. */
private const val TRANSPORT_STROKE = 1.65f

private const val TRANSPORT_DIGIT_STROKE = 1.35f

/** The 弹 inside 弹幕's bubble, lighter than the bubble so its counters stay open at 12dp. */
private const val DANMAKU_GLYPH_STROKE = 1.1f

/** Fine rounded edge for the enlarged navigation glass glyphs outside the dock. */
private const val TAB_STROKE = 1.6f

/** The few strokes left in the dock's silhouette family: stands, antennae, grounding lines. */
private const val TAB_SOLID_LINE = 2.5f

/** 搜索's ring, weighted to match a solid glyph beside it. */
private const val TAB_SEARCH_STROKE = 2.7f

/**
 * Solid glyphs sit a unit inside [BOX]: equal areas of ink and outline do not read as
 * equal, and a filled square always looks larger than a drawn one.
 */
private const val SOLID_BOX = 16f

/**
 * The hairline that rounds a solid glyph's corners.
 *
 * A filled path has no joins to round, so a play triangle came to three needle points in
 * an interface with no sharp corner anywhere else. Stroking the same path in the same
 * colour, round-joined, blunts them — and the geometry above is drawn [SOFTEN] / 2 small
 * to pay for the width the stroke adds back.
 */
private const val SOFTEN = 1f

/** A dot's radius, wherever the set needs one. */
private const val DOT = 0.85f

/** Accumulates sub-paths so one icon can mix stroked and filled parts. */
private class VectorParts(
    val name: String,
    val builder: ImageVector.Builder,
)

/**
 * A stroked glyph. Round caps and round joins are the default, not an option a call site
 * has to remember — forgetting them is exactly how the set drifted.
 */
private fun strokeVector(
    name: String,
    width: Float = STROKE,
    cap: StrokeCap = StrokeCap.Round,
    join: StrokeJoin = StrokeJoin.Round,
    block: PathBuilder.() -> Unit,
): VectorParts = VectorParts(name, newBuilder(name)).andPath(width, cap, join, block)

private fun VectorParts.andPath(
    width: Float = STROKE,
    cap: StrokeCap = StrokeCap.Round,
    join: StrokeJoin = StrokeJoin.Round,
    block: PathBuilder.() -> Unit,
): VectorParts =
    apply {
        builder.path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = cap,
            strokeLineJoin = join,
            pathBuilder = block,
        )
    }

/** Filled dots at [centres], all at [DOT]. */
private fun VectorParts.andDots(vararg centres: Pair<Float, Float>): VectorParts =
    apply {
        builder.path(fill = SolidColor(Color.Black)) {
            centres.forEach { (x, y) -> circle(x, y, DOT) }
        }
    }

/** A small solid accent inside an otherwise fine-line navigation glyph. */
private fun VectorParts.andSolidPath(block: PathBuilder.() -> Unit): VectorParts =
    apply {
        builder.path(
            fill = SolidColor(Color.Black),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 0.45f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

/** Starts a glyph made of solid shapes rather than strokes. */
private fun solidParts(name: String): VectorParts = VectorParts(name, newBuilder(name))

/**
 * A solid shape. With [evenOdd], any contour drawn inside another becomes a hole, so the
 * material under the glyph shows through instead of a second colour being painted in.
 */
private fun VectorParts.andSolidShape(
    alpha: Float = 1f,
    evenOdd: Boolean = false,
    block: PathBuilder.() -> Unit,
): VectorParts =
    apply {
        builder.path(
            fill = SolidColor(Color.Black),
            fillAlpha = alpha,
            pathFillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero,
            pathBuilder = block,
        )
    }

/**
 * An even-odd solid shape confined to [clip]: the way to cut a gap around one shape out of
 * another without the cutter's outline leaking past the shape it is cutting.
 */
private fun VectorParts.andClippedSolidShape(
    alpha: Float = 1f,
    clip: PathBuilder.() -> Unit,
    block: PathBuilder.() -> Unit,
): VectorParts =
    apply {
        builder.group(clipPathData = PathData(clip)) {
            path(
                fill = SolidColor(Color.Black),
                fillAlpha = alpha,
                pathFillType = PathFillType.EvenOdd,
                pathBuilder = block,
            )
        }
    }

/**
 * A stroke confined to [clip]: the way to cut a gap into a line glyph where another stroke
 * crosses it, as [andClippedSolidShape] does for a solid one.
 */
private fun VectorParts.andClippedPath(
    width: Float = STROKE,
    clip: PathBuilder.() -> Unit,
    block: PathBuilder.() -> Unit,
): VectorParts =
    apply {
        builder.group(clipPathData = PathData(clip)) {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }
    }

private fun VectorParts.build(): ImageVector = builder.build()

/** A solid glyph with its corners rounded — see [SOFTEN]. */
private fun solidVector(
    name: String,
    block: PathBuilder.() -> Unit,
): ImageVector =
    newBuilder(name)
        .path(
            fill = SolidColor(Color.Black),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = SOFTEN,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        ).build()

private fun dotVector(
    name: String,
    vararg centres: Pair<Float, Float>,
    radius: Float = 1.65f,
): ImageVector =
    newBuilder(name)
        .path(fill = SolidColor(Color.Black)) {
            centres.forEach { (x, y) -> circle(x, y, radius) }
        }.build()

/** 搜索 — one drawing, used by both the tab bar and the pages. */
private fun search(
    name: String,
    width: Float = STROKE,
    radius: Float = 6.4f,
    center: Float = 10.6f,
    handleEnd: Float = 20.1f,
) = strokeVector(name, width = width) {
    circle(center, center, radius)
}.andPath(width = width) {
    moveTo(handleEnd, handleEnd)
    lineTo(center + radius * 0.74f, center + radius * 0.74f)
}.build()

private fun newBuilder(name: String) =
    ImageVector.Builder(
        name = name,
        defaultWidth = VIEWPORT.dp,
        defaultHeight = VIEWPORT.dp,
        viewportWidth = VIEWPORT,
        viewportHeight = VIEWPORT,
    )

/** SVG `<circle>` as two half arcs. */
private fun PathBuilder.circle(
    cx: Float,
    cy: Float,
    r: Float,
) {
    moveTo(cx - r, cy)
    arcToRelative(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, 2 * r, 0f)
    arcToRelative(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, -2 * r, 0f)
    close()
}

/** 弹幕's speech bubble, its tail at the lower left. */
private fun PathBuilder.danmakuBubble() {
    moveTo(6f, 3.8f)
    horizontalLineTo(18f)
    curveTo(19.55f, 3.8f, 20.8f, 5.05f, 20.8f, 6.6f)
    verticalLineTo(15f)
    curveTo(20.8f, 16.55f, 19.55f, 17.8f, 18f, 17.8f)
    horizontalLineTo(10.2f)
    lineTo(6.2f, 20.6f)
    verticalLineTo(17.8f)
    horizontalLineTo(6f)
    curveTo(4.45f, 17.8f, 3.2f, 16.55f, 3.2f, 15f)
    verticalLineTo(6.6f)
    curveTo(3.2f, 5.05f, 4.45f, 3.8f, 6f, 3.8f)
    close()
}

/** The 弹 inside 弹幕's bubble. */
private fun PathBuilder.danmakuGlyph() {
    // 弓: keep open counters readable at the same control size as 字幕 and 音轨.
    moveTo(6.7f, 7.1f)
    horizontalLineTo(9.5f)
    verticalLineTo(9.5f)
    horizontalLineTo(6.9f)
    lineTo(6.6f, 11.9f)
    horizontalLineTo(9.5f)
    lineTo(9.2f, 14.8f)
    curveTo(9.1f, 15.5f, 8.5f, 15.7f, 7.6f, 15.3f)
    // 单.
    moveTo(12.1f, 6.7f)
    lineTo(12.8f, 7.8f)
    moveTo(16.7f, 6.7f)
    lineTo(16f, 7.8f)
    moveTo(11.9f, 9.1f)
    horizontalLineTo(17f)
    verticalLineTo(12.4f)
    horizontalLineTo(11.9f)
    close()
    moveTo(12f, 10.75f)
    horizontalLineTo(16.9f)
    moveTo(14.45f, 9.1f)
    verticalLineTo(15.8f)
    moveTo(11.3f, 14.3f)
    horizontalLineTo(17.6f)
}

/**
 * The canvas less a band along [AppIcons.DanmakuOff]'s slash, the line y = x: 1.8 units either
 * side of it, the stroke's half width and as much again of gap. At 45° that is 1.8√2 ≈ 2.55
 * across, so the two triangles left over start 2.55 in from the corner.
 */
private fun PathBuilder.besideDanmakuSlash() {
    moveTo(2.55f, 0f)
    lineTo(VIEWPORT, 0f)
    lineTo(VIEWPORT, VIEWPORT - 2.55f)
    close()
    moveTo(0f, 2.55f)
    lineTo(0f, VIEWPORT)
    lineTo(VIEWPORT - 2.55f, VIEWPORT)
    close()
}

/** One closed heart contour, drawn either stroked or filled. */
private fun PathBuilder.heart() {
    moveTo(12f, 20f)
    lineToRelative(-1.24f, -1.13f)
    curveTo(6.15f, 14.83f, 3.3f, 12.2f, 3.3f, 8.98f)
    curveTo(3.3f, 6.36f, 5.37f, 4.29f, 7.99f, 4.29f)
    curveToRelative(1.48f, 0f, 2.9f, 0.69f, 3.77f, 1.78f)
    curveTo(12.63f, 4.98f, 14.05f, 4.29f, 15.53f, 4.29f)
    curveToRelative(2.62f, 0f, 4.69f, 2.07f, 4.69f, 4.69f)
    curveToRelative(0f, 3.22f, -2.85f, 5.85f, -7.22f, 9.82f)
    close()
}

/** One closed bookmark contour, drawn either stroked or filled. */
private fun PathBuilder.bookmark() {
    moveTo(7.8f, 4.2f)
    horizontalLineTo(16.2f)
    arcToRelative(1.4f, 1.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 1.4f, 1.4f)
    verticalLineTo(19.8f)
    lineTo(12f, 16.3f)
    lineTo(6.4f, 19.8f)
    verticalLineTo(5.6f)
    arcToRelative(1.4f, 1.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 1.4f, -1.4f)
    close()
}

/** One closed five-point star, drawn either stroked or filled. */
private fun PathBuilder.star() {
    moveTo(12f, 4.2f)
    lineToRelative(2.45f, 4.99f)
    lineToRelative(5.46f, 0.8f)
    lineToRelative(-3.95f, 3.86f)
    lineToRelative(0.94f, 5.46f)
    lineTo(12f, 16.73f)
    lineToRelative(-4.9f, 2.59f)
    lineToRelative(0.94f, -5.46f)
    lineTo(4.09f, 9.99f)
    lineToRelative(5.46f, -0.8f)
    close()
}

/** SVG `<rect rx>`. */
private fun PathBuilder.roundRect(
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    r: Float,
) {
    moveTo(x + r, y)
    horizontalLineTo(x + w - r)
    arcToRelative(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, r, r)
    verticalLineTo(y + h - r)
    arcToRelative(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, -r, r)
    horizontalLineTo(x + r)
    arcToRelative(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, -r, -r)
    verticalLineTo(y + r)
    arcToRelative(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, r, -r)
    close()
}
