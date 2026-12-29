package com.yfuse.feature.servers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.ThemeText
import com.yfuse.core.designsystem.backdropBlur
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.serverTintColor

internal class ServerMenuState {
    var id by mutableStateOf<String?>(null)
    var bounds by mutableStateOf(Rect.Zero)
    var drag by mutableStateOf<Offset?>(null)
    var choose: ((Offset) -> Unit)? = null

    fun close() {
        id = null
        choose = null
        drag = null
    }
}

internal class ServerCardAnchor {
    var coordinates: LayoutCoordinates? = null

    fun open(
        menu: ServerMenuState,
        id: String,
    ) {
        val card = coordinates?.takeIf { it.isAttached } ?: return
        menu.close()
        menu.bounds = card.boundsInRoot()
        menu.id = id
    }
}

// Observe the original pointer without consuming the grid's scroll or the card's long press.
internal fun Modifier.serverMenuAnchor(
    anchor: ServerCardAnchor,
    menu: ServerMenuState,
    id: String,
) = onGloballyPositioned { anchor.coordinates = it }.pointerInput(menu, id) {
    awaitPointerEventScope {
        var start: Offset? = null
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.singleOrNull()
            if (change == null) {
                start = null
                menu.drag = null
                continue
            }
            if (!change.previousPressed) start = change.position
            val origin = start ?: continue
            if (menu.id == id && (change.position - origin).getDistance() <= viewConfiguration.touchSlop) {
                menu.drag = null
            } else if (menu.id == id) {
                val card = anchor.coordinates?.takeIf { it.isAttached } ?: continue
                val point = card.localToRoot(change.position)
                if (change.pressed) {
                    menu.drag = point
                } else {
                    if (menu.drag != null) menu.choose?.invoke(point)
                    menu.drag = null
                }
            }
            if (!change.pressed) start = null
        }
    }
}

internal class ServerMenuAction(
    val label: String,
    val divider: Boolean,
    val run: () -> Unit,
)

internal fun serverMenuActions(
    canManage: Boolean,
    current: Boolean,
    aggregate: Boolean,
    configure: () -> Unit,
    toggleAggregation: () -> Unit,
    makeDefault: () -> Unit,
    routes: () -> Unit,
    refresh: () -> Unit,
    icon: () -> Unit,
    more: () -> Unit,
    remove: () -> Unit,
): List<ServerMenuAction> =
    buildList {
        if (canManage) {
            add(ServerMenuAction("服务配置", false, configure))
            add(ServerMenuAction(if (aggregate) "禁用聚合" else "启用聚合", false, toggleAggregation))
        }
        if (!current) add(ServerMenuAction("设为默认服务器", false, makeDefault))
        if (canManage) add(ServerMenuAction("切换线路", true, routes))
        add(ServerMenuAction("检测连接", false, refresh))
        if (canManage) add(ServerMenuAction("修改图标", false, icon))
        add(ServerMenuAction("更多管理", false, more))
        if (canManage) add(ServerMenuAction("删除服务器", true, remove))
    }

internal class ServerMenuContent(
    val id: String,
    val serverName: String,
    val iconTint: Long?,
    val actions: List<ServerMenuAction>,
)

@Composable
internal fun ServerMenuPanel(
    menu: ServerMenuState,
    server: ServerMenuContent?,
    modifier: Modifier = Modifier,
    backdrop: BackdropState? = null,
) {
    val accessibility = LocalAccessibilityOptions.current
    val reduced = accessibility.reduceMotion
    val anchor = menu.bounds
    val density = LocalDensity.current
    var root by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val above = anchor.top - root.y
    val below = size.height - (anchor.bottom - root.y)
    val up = above > below && below < measured.height + with(density) { 6.dp.toPx() }
    val origin = TransformOrigin(if (anchor.center.x - root.x > size.width / 2f) 1f else 0f, if (up) 1f else 0f)
    if (server != null) {
        Box(Modifier.fillMaxSize().pointerInput(menu) { detectTapGestures { menu.close() } })
    }
    val gap = with(density) { 6.dp.roundToPx() }
    Box(
        modifier
            .fillMaxSize()
            .padding(10.dp)
            .onGloballyPositioned {
                root = it.positionInRoot()
                size = it.size
            },
    ) {
        AnimatedVisibility(
            modifier =
                Modifier.absoluteOffset {
                    val x = anchor.center.x - root.x - measured.width / 2f
                    val y = if (up) anchor.top - root.y - measured.height - gap else anchor.bottom - root.y + gap
                    IntOffset(
                        x.toInt().coerceIn(0, (size.width - measured.width).coerceAtLeast(0)),
                        y.toInt().coerceIn(0, (size.height - measured.height).coerceAtLeast(0)),
                    )
                },
            visible = server != null,
            enter =
                if (reduced) {
                    fadeIn(Motion.tween(Motion.QUICK))
                } else {
                    fadeIn(Motion.tween(Motion.STATE_HANDOFF)) + scaleIn(Motion.tween(Motion.MENU_ENTER), 0.92f, origin)
                },
            exit =
                if (reduced) {
                    fadeOut(Motion.tween(Motion.QUICK))
                } else {
                    fadeOut(Motion.tween(Motion.DISCLOSURE)) + scaleOut(Motion.tween(Motion.DISCLOSURE), 0.92f, origin)
                },
        ) {
            val last = remember { mutableStateOf<ServerMenuContent?>(server) }
            SideEffect { if (server != null) last.value = server }
            val target = server ?: last.value ?: return@AnimatedVisibility

            val actions = target.actions
            val rows = remember(target.id) { mutableMapOf<String, LayoutCoordinates>() }

            fun invoke(action: ServerMenuAction) {
                if (menu.id != target.id) return
                menu.close()
                action.run()
            }
            SideEffect {
                if (server != null) {
                    menu.choose = { point ->
                        actions
                            .firstOrNull {
                                rows[it.label]?.let { c -> c.isAttached && c.boundsInRoot().contains(point) } ==
                                    true
                            }?.let { invoke(it) }
                    }
                }
            }
            val palette = LocalPalette.current
            val shape = RoundedCornerShape(24.dp)
            val tint = serverTintColor(target.id, target.iconTint)
            Column(
                Modifier
                    .width(232.dp)
                    .onGloballyPositioned { measured = it.size }
                    .semantics { paneTitle = target.serverName + "服务器操作" }
                    .shadow(14.dp, shape)
                    .then(if (backdrop == null) Modifier else Modifier.backdropBlur(backdrop, shape, radius = 32.dp))
                    .liquidGlass(
                        shape,
                        fill =
                            lerp(palette.card, tint, 0.045f).copy(
                                alpha =
                                    if (backdrop?.active == true &&
                                        !accessibility.opaqueGlass
                                    ) {
                                        0.86f
                                    } else {
                                        1f
                                    },
                            ),
                    ).verticalScroll(rememberScrollState())
                    .padding(vertical = 6.dp, horizontal = 8.dp),
            ) {
                actions.forEach { action ->
                    if (action.divider) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .height(0.5.dp)
                                .background(palette.border),
                        )
                    }
                    val hover =
                        menu.drag?.let { p ->
                            rows[action.label]?.let { it.isAttached && it.boundsInRoot().contains(p) }
                        } ==
                            true
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .onGloballyPositioned { rows[action.label] = it }
                            .background(tint.copy(alpha = if (hover) 0.16f else 0f), AppShapes.control)
                            .pressable(onClick = { invoke(action) })
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = androidx.compose.ui.Alignment.CenterStart,
                    ) {
                        ThemeText(
                            action.label,
                            style = AppTypography.body.medium,
                            color = if (action.label == "删除服务器") palette.error else palette.text,
                        )
                    }
                }
            }
        }
    }
}
