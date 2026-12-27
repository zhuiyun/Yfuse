package com.yfuse.core.designsystem

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * The binary and pick-one controls, in one place.
 *
 * These grew up inside 设置 and inside the player panel, which is why the same switch was
 * drawn twice and the same segmented pill three times. They are form controls, not screen
 * parts: a switch row belongs beside [YfFormField] and [YfButton], and the light and dark
 * segmented pills belong beside each other so they cannot drift apart again.
 *
 * One switch and its label. [embedded] drops the glass plate for rows stacked inside a card.
 * The whole row is the target — a 28dp knob is not something to aim at — so the row owns the
 * gesture and the semantics, and the switch itself draws without an interaction of its own.
 */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    embedded: Boolean = false,
    icon: ImageVector? = null,
    iconTint: Color = Color.Unspecified,
    description: String? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .settingsSearchAnchor(title)
            .fillMaxWidth()
            .let { if (embedded) it else it.flatGlass(AppShapes.control, palette.card2, palette.border) }
            // The row was the one gesture in the app on a bare `toggleable(indication = null)`:
            // no press scale, no focus ring, no haptic. It answers like every other control now,
            // and carries the on/off state the toggle used to publish on its own.
            .pressable(
                enabled = enabled,
                role = Role.Switch,
                pressedScale = PressFeedback.QUIET,
                tintOnPress = true,
                focusShape = if (embedded) AppShapes.chip else AppShapes.control,
                haptic = HapticSignal.Select,
                onClick = { onChange(!checked) },
            ).semantics { toggleableState = ToggleableState(checked) }
            .heightIn(min = MinTouchTarget)
            .padding(horizontal = 16.dp, vertical = 11.dp)
            .alpha(if (enabled) 1f else DisabledAlpha.SOLID),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) SettingIconTile(icon, iconTint)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = AppTypography.body.medium,
                color = palette.text,
            )
            description?.takeIf(String::isNotBlank)?.let { copy ->
                Spacer(Modifier.height(Dimens.space.xs))
                // Helper copy that depends on the switch ("已开启…" / "关闭后…") crossfades with it
                // instead of being swapped in the frame the thumb starts moving.
                val reduceCopyMotion = LocalAccessibilityOptions.current.reduceMotion || !LocalRouteVisible.current
                val copyFade = if (reduceCopyMotion) 0 else Motion.QUICK
                AnimatedContent(
                    targetState = copy,
                    transitionSpec = {
                        // The height change between one line and two follows the same switch: the
                        // default size spring answered only to the system animator scale.
                        fadeIn(Motion.tween(copyFade)) togetherWith
                            fadeOut(Motion.tween(copyFade)) using
                            Motion.sizeTransform(reduceCopyMotion)
                    },
                    label = "switch-row-description",
                ) { text ->
                    Text(
                        text,
                        style = AppTypography.caption.regular,
                        color = palette.sub2,
                    )
                }
            }
        }
        PillSwitch(checked)
    }
}

private val settingSegmentInset = 4.dp
private val settingSegmentShape = AppShapes.chip.inset(settingSegmentInset)

/**
 * The pick-one pill used on light settings surfaces. [expanded] spreads it to the full width
 * for a control that owns its own row rather than sitting at the end of a label.
 */
@Composable
internal fun SettingSegmentControl(
    options: List<String>,
    selectedIndex: Int,
    expanded: Boolean,
    onSelect: (Int) -> Unit,
) {
    val palette = LocalPalette.current
    val selection = rememberGlassSelectionStyle()
    val indicator =
        rememberSegmentIndicator(selectedIndex, Color.Transparent, settingSegmentShape, selectionStyle = selection)
    Row(
        Modifier
            .then(if (expanded) Modifier.fillMaxWidth() else Modifier)
            .selectableGroup()
            .flatGlass(AppShapes.chip, palette.card3, palette.border)
            .padding(settingSegmentInset)
            .then(indicator.container),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val isSelected = index == selectedIndex
            Box(
                Modifier
                    .then(if (expanded) Modifier.weight(1f) else Modifier)
                    .heightIn(min = MinTouchTarget)
                    .then(indicator.item(index))
                    .pressable(
                        pressedScale = 0.97f,
                        haptic = HapticSignal.Select,
                        role = Role.RadioButton,
                        focusShape = settingSegmentShape,
                        onClickLabel = label,
                        onClick = { onSelect(index) },
                    ).semantics { selected = isSelected }
                    .padding(horizontal = if (expanded) 6.dp else 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = if (isSelected) AppTypography.caption.strong else AppTypography.caption.medium,
                    color = selectionColor(if (isSelected) selection.contentColor else palette.sub2),
                    maxLines = 2,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The pick-one pill as it reads over film: always-dark accents, one always-full-width row.
 *
 * The player draws on top of the picture rather than on a page, so it resolves its accent
 * against a dark surface instead of the live palette.
 */
@Composable
internal fun SegmentedRow(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val accent = rememberAccentColorsForSurface(dark = true)
    val indicator = rememberSegmentIndicator(selectedIndex, accent.container, AppShapes.pill, accent.border)
    Row(
        Modifier
            .fillMaxWidth()
            .selectableGroup()
            .glass(
                shape = AppShapes.pill,
                fill = Color.White.copy(alpha = 0.07f),
                border = Color.White.copy(alpha = 0.12f),
            ).padding(3.dp)
            .then(indicator.container),
    ) {
        options.forEachIndexed { index, label ->
            val active = index == selectedIndex
            Text(
                label,
                style = if (active) AppTypography.caption.strong else AppTypography.caption.medium,
                color = selectionColor(if (active) accent.accent else Color.White.copy(alpha = 0.62f)),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .weight(1f)
                        .then(indicator.item(index))
                        .pressable(
                            haptic = HapticSignal.Select,
                            role = Role.RadioButton,
                            focusShape = AppShapes.pill,
                            onClick = { onSelect(index) },
                        ).semantics { selected = active }
                        .touchTarget()
                        .padding(vertical = 9.dp),
            )
        }
    }
}

/**
 * The switch itself: knob and track only. Its row owns the gesture and the semantics.
 *
 * [activeColor] lets a page that already speaks in its artwork's colour — 更多操作 on a detail
 * page, the airing sheet — keep that colour on the track instead of carrying a private switch
 * whose knob jumped without a spring.
 */
@Composable
internal fun PillSwitch(
    checked: Boolean,
    activeColor: Color? = null,
    modifier: Modifier = Modifier,
    checkedThumb: Color = Color.White,
    inactiveColor: Color? = null,
    compact: Boolean = false,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion || !LocalRouteVisible.current
    val reduceTransparency = LocalAccessibilityOptions.current.opaqueGlass
    val transition =
        androidx.compose.animation.core
            .updateTransition(targetState = checked, label = "pillSwitch")
    val progress =
        transition.animateFloat(
            transitionSpec = { Motion.settle(reduceMotion) },
            label = "switchKnob",
        ) { isChecked -> if (isChecked) 1f else 0f }
    val trackTint = Color(0xFF8190A2).copy(alpha = if (palette.isDark) 0.38f else 0.28f)
    val offTrack = inactiveColor ?: if (reduceTransparency) trackTint.compositeOver(palette.background) else trackTint
    val onTrack = activeColor ?: accent.accent
    val illuminated = floatingLightEnabled()
    val track =
        transition.animateColor(
            transitionSpec = { Motion.settle(reduceMotion) },
            label = "switchTrack",
        ) { isChecked -> if (isChecked) onTrack else offTrack }
    Box(
        modifier
            .width(if (compact) 38.dp else 50.dp)
            .height(if (compact) 22.dp else 30.dp)
            .clip(AppShapes.pill)
            .drawBehind {
                // Draw track + stretched optical lens knob entirely in draw phase (zero per-frame recomposition).
                val p = progress.value.coerceIn(0f, 1f)
                val corner =
                    androidx.compose.ui.geometry
                        .CornerRadius(size.height / 2f)
                drawRoundRect(color = track.value, cornerRadius = corner)
                drawRoundRect(
                    brush =
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.16f), Color.Transparent, Color.Black.copy(alpha = 0.08f)),
                        ),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    brush =
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.48f), Color.Black.copy(alpha = 0.10f)),
                        ),
                    cornerRadius = corner,
                    style =
                        androidx.compose.ui.graphics.drawscope
                            .Stroke(0.75.dp.toPx()),
                )
                val inFlight = kotlin.math.sin(kotlin.math.PI * p).toFloat()
                val insetPx = 3.dp.toPx()
                val knobHeightPx = size.height - insetPx * 2f
                val knobWidthPx = knobHeightPx + 6.dp.toPx() * inFlight
                val travelPx = (size.width - insetPx * 2f - knobWidthPx).coerceAtLeast(0f)
                val left = insetPx + travelPx * p
                if (illuminated) {
                    lightPool(
                        Color.White,
                        Offset(left + knobWidthPx / 2f, size.height / 2f),
                        size.height,
                        p * 0.38f,
                    )
                }
                val top = (size.height - knobHeightPx) / 2f
                val knobCorner =
                    androidx.compose.ui.geometry
                        .CornerRadius(knobHeightPx / 2f)
                val glassAlpha = if (reduceTransparency) 1f else (1f - 0.42f * inFlight)
                val thumb =
                    androidx.compose.ui.graphics
                        .lerp(Color.White, checkedThumb, p)
                val lowerThumb = if (checkedThumb == Color.White) Color(0xFFEAF0F7) else thumb
                // Soft lifted contact shadow under knob
                drawRoundRect(
                    color = Color(0xFF17263B).copy(alpha = 0.20f),
                    topLeft =
                        androidx.compose.ui.geometry
                            .Offset(left, top + 1.5.dp.toPx()),
                    size = Size(knobWidthPx, knobHeightPx),
                    cornerRadius = knobCorner,
                )
                drawRoundRect(
                    brush =
                        Brush.verticalGradient(
                            listOf(
                                thumb.copy(alpha = glassAlpha),
                                lowerThumb.copy(alpha = if (reduceTransparency) 1f else glassAlpha * 0.92f),
                            ),
                            startY = top,
                            endY = top + knobHeightPx,
                        ),
                    topLeft =
                        androidx.compose.ui.geometry
                            .Offset(left, top),
                    size = Size(knobWidthPx, knobHeightPx),
                    cornerRadius = knobCorner,
                )
                drawRoundRect(
                    brush =
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.92f),
                                Color.White.copy(alpha = 0.32f),
                                Color.White.copy(alpha = 0.68f),
                            ),
                            startY = top,
                            endY = top + knobHeightPx,
                        ),
                    topLeft =
                        androidx.compose.ui.geometry
                            .Offset(left, top),
                    size = Size(knobWidthPx, knobHeightPx),
                    cornerRadius = knobCorner,
                    style =
                        androidx.compose.ui.graphics.drawscope
                            .Stroke(0.85.dp.toPx()),
                )
            },
    )
}

private val SwitchTravel = 20.dp

/**
 * The continuous control, in the glass language.
 *
 * Material's `Slider` was the last stock control left on a settings page — M3 colours, M3
 * ripple and an M3 knob in the middle of a glass app. Track, fill and knob here are the
 * switch's own materials, and the knob rides the same [Motion.settle] spring rather than
 * chasing the finger on a tween, so an interrupted drag keeps its velocity.
 *
 * [steps] is Material's count: the number of stops *between* the two ends. Crossing one is a
 * selection, so it answers like one; a continuous slider has nothing to announce and stays
 * silent.
 */
@Composable
internal fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    /** How far one arrow key moves the value, as a fraction of the range; null is one stop. */
    keyStride: Float? = null,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion || !LocalRouteVisible.current
    val haptics = LocalHaptics.current
    val light = rememberLightFeedback()
    val currentLight by rememberUpdatedState(light)
    val currentFraction by rememberUpdatedState(value)
    val span = (valueRange.endInclusive - valueRange.start).let { if (it > 0f) it else 1f }
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    // Under the finger the knob is the finger: a spring there trailed it by roughly 0.08s of
    // travel. Taps, keys and values set from outside still settle on the shared spring.
    var dragging by remember { mutableStateOf(false) }
    val knob = remember { Animatable(fraction) }
    LaunchedEffect(fraction, dragging, reduceMotion) {
        if (dragging || reduceMotion) knob.snapTo(fraction) else knob.animateTo(fraction, Motion.settle())
    }
    val focusSource = remember { MutableInteractionSource() }
    val focused by focusSource.collectIsFocusedAsState()
    val track = palette.controlBorder
    val latestChange by rememberUpdatedState(onValueChange)
    // Which stop the value last answered on, so one crossing is one tick rather than one per
    // frame of the drag that crosses it.
    var lastStep by remember { mutableIntStateOf(sliderStepIndex(fraction, steps)) }

    fun report(raw: Float) {
        val snapped = snapSliderFraction(raw.coerceIn(0f, 1f), steps)
        if (steps > 0) {
            val index = sliderStepIndex(snapped, steps)
            if (index != lastStep) {
                lastStep = index
                haptics.play(HapticSignal.Select)
            }
        }
        latestChange(valueRange.start + snapped * span)
        currentLight.emit(LightEffect.Trail, fractionX = snapped)
    }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .lightFeedback(light)
            .heightIn(min = MinTouchTarget)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(valueRange), valueRange, steps)
                setProgress { target ->
                    report((target - valueRange.start) / span)
                    true
                }
            }
            // A keyboard or remote reaches it too: left and right move one stop (or a twentieth).
            .onPreviewKeyEvent { event ->
                val direction =
                    when (event.key) {
                        Key.DirectionLeft, Key.Minus -> -1
                        Key.DirectionRight, Key.Plus, Key.Equals -> 1
                        else -> 0
                    }
                if (direction == 0 || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val stride = keyStride ?: if (steps > 0) 1f / (steps + 1) else SLIDER_KEY_STRIDE
                report(currentFraction.let { (it - valueRange.start) / span } + direction * stride)
                true
            }.focusable(interactionSource = focusSource)
            .pointerInput(steps, valueRange) {
                val thumb = SliderThumb.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        dragging = true
                        report(sliderFractionAt(start.x, size.width, thumb))
                    },
                    onDragEnd = {
                        dragging = false
                        currentLight.emit(
                            LightEffect.Converge,
                            fractionX =
                                (
                                    (
                                        currentFraction -
                                            valueRange.start
                                    ) /
                                        span
                                ).coerceIn(0f, 1f),
                        )
                    },
                    onDragCancel = {
                        dragging = false
                        currentLight.clear()
                    },
                ) { change, _ ->
                    change.consume()
                    report(sliderFractionAt(change.position.x, size.width, thumb))
                }
            }.pointerInput(steps, valueRange) {
                val thumb = SliderThumb.toPx()
                detectTapGestures { tap -> report(sliderFractionAt(tap.x, size.width, thumb)) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val travel = maxWidth - SliderThumb
        val reduceTransparency = LocalAccessibilityOptions.current.opaqueGlass
        val lensLift =
            animateFloatAsState(
                targetValue = if (dragging && !reduceMotion) 1f else 0f,
                animationSpec = Motion.settle<Float>(reduceMotion),
                label = "sliderLensLift",
            )
        Box(
            Modifier
                .fillMaxWidth()
                .height(SliderTrack)
                .clip(AppShapes.track)
                // Drawn rather than laid out, for the same reason the knob is placed rather
                // than composed: the fill changes with every frame of the spring.
                .drawBehind {
                    drawRect(track)
                    drawRect(accent.accent, size = Size(size.width * knob.value, size.height))
                },
        )
        val restingColor = contentColorForSurface(accent.accent)
        // Fixed max-size box with draw-phase sizing/rim so dragging never recomposes the slider.
        val maxThumbWidth = SliderThumb + 12.dp
        val litSlider = floatingLightEnabled()
        val maxThumbHeight = SliderThumb + 2.dp
        Box(
            Modifier
                .offset {
                    val centerX = travel.toPx() * knob.value + SliderThumb.toPx() / 2f
                    IntOffset((centerX - maxThumbWidth.toPx() / 2f).roundToInt(), 0)
                }.width(maxThumbWidth)
                .height(maxThumbHeight)
                .drawBehind {
                    val lift = lensLift.value.coerceIn(0f, 1f)
                    if (litSlider) lightPool(accent.accent, center, size.width, lift * 0.38f)
                    val w = SliderThumb.toPx() + 12.dp.toPx() * lift
                    val h = SliderThumb.toPx() + 2.dp.toPx() * lift
                    val left = (size.width - w) / 2f
                    val top = (size.height - h) / 2f
                    val corner =
                        androidx.compose.ui.geometry
                            .CornerRadius(h / 2f)
                    val thumbAlpha = if (reduceTransparency) 1f else (1f - 0.56f * lift)
                    drawRoundRect(
                        color = Color.Black.copy(alpha = (if (palette.isDark) 0.34f else 0.16f)),
                        topLeft =
                            androidx.compose.ui.geometry
                                .Offset(left, top + (2.dp + 2.dp * lift).toPx()),
                        size = Size(w, h),
                        cornerRadius = corner,
                    )
                    drawRoundRect(
                        brush =
                            Brush.verticalGradient(
                                0f to restingColor.copy(alpha = (thumbAlpha + 0.14f).coerceAtMost(1f)),
                                0.5f to restingColor.copy(alpha = thumbAlpha),
                                1f to restingColor.copy(alpha = if (reduceTransparency) 1f else thumbAlpha * 0.88f),
                                startY = top,
                                endY = top + h,
                            ),
                        topLeft =
                            androidx.compose.ui.geometry
                                .Offset(left, top),
                        size = Size(w, h),
                        cornerRadius = corner,
                    )
                    val rimWidth = if (focused) SliderFocusRing.toPx() else 0.9.dp.toPx()
                    val rimBrush =
                        if (focused) {
                            Brush.linearGradient(listOf(accent.accent, accent.accent))
                        } else {
                            Brush.verticalGradient(
                                0f to Color.White.copy(alpha = 0.92f),
                                0.35f to Color.White.copy(alpha = 0.25f + 0.30f * (1f - lift)),
                                1f to Color.White.copy(alpha = 0.65f),
                                startY = top,
                                endY = top + h,
                            )
                        }
                    drawRoundRect(
                        brush = rimBrush,
                        topLeft =
                            androidx.compose.ui.geometry
                                .Offset(left, top),
                        size = Size(w, h),
                        cornerRadius = corner,
                        style =
                            androidx.compose.ui.graphics.drawscope
                                .Stroke(rimWidth),
                    )
                },
        )
    }
}

private val SliderThumb = 22.dp
private val SliderTrack = 5.dp
private val SliderFocusRing = 2.dp

/** How far one key press moves a continuous slider. */
private const val SLIDER_KEY_STRIDE = 0.05f

/** Where along the knob's travel [x] falls, with the knob's own width taken out of the span. */
private fun sliderFractionAt(
    x: Float,
    width: Int,
    thumbPx: Float,
): Float {
    val travel = (width - thumbPx).coerceAtLeast(1f)
    return ((x - thumbPx / 2f) / travel).coerceIn(0f, 1f)
}

/** The nearest of the [steps] + 2 stops, or the value untouched when the slider is continuous. */
private fun snapSliderFraction(
    fraction: Float,
    steps: Int,
): Float = if (steps <= 0) fraction else sliderStepIndex(fraction, steps) / (steps + 1).toFloat()

private fun sliderStepIndex(
    fraction: Float,
    steps: Int,
): Int = if (steps <= 0) 0 else (fraction * (steps + 1)).roundToInt()

/**
 * Modern squircle icon tile with a subtle diagonal dual-tone tint and top-lit rim.
 * Stable category colours keep settings recognisable across themes and artwork accents.
 */
@Composable
internal fun SettingIconTile(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
) {
    val palette = LocalPalette.current
    val base = if (tint.isSpecified) tint.copy(alpha = 1f) else SettingTint.general
    val surface = palette.card2.compositeOver(palette.background)
    val topAlpha = if (palette.isDark) 0.30f else 0.17f
    val bottomAlpha = if (palette.isDark) 0.13f else 0.07f
    val midFill = base.copy(alpha = (topAlpha + bottomAlpha) / 2f).compositeOver(surface)
    val ink = readableSurfaceInk(base, midFill)
    val shape = RoundedCornerShape(size * 0.32f)
    val reduceTransparency = LocalAccessibilityOptions.current.opaqueGlass
    val fillModifier =
        if (reduceTransparency) {
            Modifier.background(midFill, shape)
        } else {
            Modifier.background(
                Brush.linearGradient(
                    0f to base.copy(alpha = topAlpha),
                    1f to base.copy(alpha = bottomAlpha),
                ),
                shape,
            )
        }
    val borderBrush =
        Brush.linearGradient(
            0f to if (palette.isDark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.82f),
            1f to ink.copy(alpha = if (palette.isDark) 0.22f else 0.16f),
        )
    Box(
        modifier
            .size(size)
            .clip(shape)
            .then(fillModifier)
            .border(0.75.dp, borderBrush, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(size * 0.56f))
    }
}
