package com.yfuse.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

enum class YfButtonTone {
    Primary,
    Secondary,
    Destructive,
}

@Composable
internal fun GlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    selectRequest: Int = 0,
    onClear: () -> Unit = { onValueChange("") },
    onSubmit: () -> Unit = {},
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val focusManager = LocalFocusManager.current
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    var editing by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val field = if (editing.text == value) editing else TextFieldValue(value, TextRange(value.length))
    LaunchedEffect(selectRequest) {
        if (selectRequest > 0) editing = field.copy(selection = TextRange(0, value.length))
    }
    BasicTextField(
        value = field,
        onValueChange = {
            editing = it
            if (it.text != value) onValueChange(it.text)
        },
        modifier =
            modifier
                .fillMaxWidth()
                .shadow(if (focused) Shadows.searchBarFocused else Shadows.searchBar, AppShapes.pill)
                .glassControlSurface(GlassSurfaceRole.Regular, AppShapes.pill)
                .floatingLight(AppShapes.pill, focused)
                .then(
                    if (focused) {
                        Modifier.border(2.dp, glassControlHighlight(accent, palette.isDark), AppShapes.pill)
                    } else {
                        Modifier
                    },
                ).semantics { contentDescription = label },
        interactionSource = interactions,
        singleLine = true,
        textStyle = AppTypography.body.regular.copy(color = palette.text),
        cursorBrush = SolidColor(accent.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions =
            KeyboardActions(onSearch = {
                onSubmit()
                focusManager.clearFocus()
            }),
        decorationBox = { inner ->
            Row(
                Modifier
                    .heightIn(min = MinTouchTarget)
                    .padding(start = Dimens.space.lg, end = if (value.isEmpty()) Dimens.space.lg else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
            ) {
                Icon(AppIcons.Search, null, tint = palette.sub2, modifier = Modifier.size(18.dp).then(iconModifier))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            label,
                            style = AppTypography.body.regular,
                            color = readableSurfaceInk(palette.hint, palette.controlSurface),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
                trailing?.invoke()
                if (value.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(MinTouchTarget)
                            .pressable(label = "清除搜索", focusShape = AppShapes.pill, onClick = onClear),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.Close, null, tint = palette.sub2, modifier = Modifier.size(18.dp))
                    }
                }
            }
        },
    )
}

/** Match the persisted Kotlin string limit without cutting a pasted grapheme in half. */
@Composable
internal fun InputLimitHint(
    value: String,
    limit: Int,
) {
    if (value.length < limit * 4 / 5) return
    val over = value.length - limit
    val palette = LocalPalette.current
    Text(
        if (over > 0) "超出 $over，请缩短内容后再提交" else "已用 ${value.length} / $limit",
        style = AppTypography.caption.medium,
        color = if (over > 0) palette.error else palette.sub,
        modifier = Modifier.padding(top = 4.dp).liveStatus(),
    )
}

/** A compact labelled field on the same glass, type and emphasis system as the rest of Yfuse. */
@Composable
fun YfFormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions(),
    placeholder: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: ImageVector? = null,
    trailingIconContentDescription: String? = null,
    onTrailingIconClick: (() -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val still = LocalAccessibilityOptions.current.reduceMotion || !LocalRouteVisible.current
    val focusColor by animateColorAsState(
        if (focused) {
            glassControlHighlight(
                accent,
                palette.isDark,
            )
        } else {
            palette.text.copy(alpha = if (palette.isDark) 0.38f else 0.48f)
        },
        animationSpec = Motion.tween(if (still) 0 else Motion.QUICK),
        label = "field-focus",
    )

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier =
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .graphicsLayer { alpha = if (enabled) 1f else DisabledAlpha.FIELD }
                .flatGlass(
                    shape = AppShapes.control,
                    fill = palette.controlSurface,
                    border = palette.controlBorder,
                ).border(1.5.dp, focusColor, AppShapes.control)
                .floatingLight(AppShapes.control, focused)
                .padding(
                    horizontal = 14.dp,
                    vertical = 9.dp,
                ).semantics { contentDescription = label },
        enabled = enabled,
        singleLine = singleLine,
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        textStyle = AppTypography.body.medium.copy(color = palette.text),
        cursorBrush = SolidColor(accent.accent),
        interactionSource = interactionSource,
        decorationBox = { innerTextField ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = label,
                        style = AppTypography.caption.strong,
                        color = if (focused) accent.accent else palette.sub2,
                    )
                    Box(
                        Modifier.fillMaxWidth().defaultMinSize(minHeight = 20.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                text = placeholder,
                                style = AppTypography.body.regular,
                                color = readableSurfaceInk(palette.hint, palette.controlSurface),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                }
                trailingIcon?.let { icon ->
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier =
                            Modifier
                                .then(
                                    if (onTrailingIconClick != null) {
                                        Modifier
                                            .pressable(
                                                enabled = enabled,
                                                onClickLabel = trailingIconContentDescription,
                                                // The icon's own contentDescription is nulled below so
                                                // this is the node's only name — without it the control
                                                // had an activation verb but no name, and TalkBack read
                                                // it as an unlabelled button.
                                                label = trailingIconContentDescription,
                                                onClick = onTrailingIconClick,
                                            ).touchTarget()
                                    } else {
                                        Modifier
                                    },
                                ).size(40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription =
                                trailingIconContentDescription.takeIf { onTrailingIconClick == null },
                            tint = if (focused) accent.accent else palette.sub2,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        },
    )
}

@Composable
fun YfButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    tone: YfButtonTone = YfButtonTone.Primary,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val emphasis =
        when (tone) {
            YfButtonTone.Primary -> GlassButtonEmphasis.Primary
            YfButtonTone.Secondary -> GlassButtonEmphasis.Neutral
            YfButtonTone.Destructive -> GlassButtonEmphasis.Destructive
        }
    val visuals = resolveGlassButtonVisuals(emphasis, palette, accent)

    Row(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MinTouchTarget)
            .graphicsLayer { alpha = glassButtonAlpha(enabled) }
            .pressable(
                enabled = enabled && !loading,
                // Tap, not Confirm: a press is not a result, and 登录 or 删除 that then failed had
                // already buzzed success. The outcome, when it lands, is the screen's to signal.
                haptic = HapticSignal.Tap.takeIf { tone != YfButtonTone.Secondary },
                focusShape = AppShapes.control,
                onClickLabel = label,
                onClick = onClick,
            ).shadow(glassButtonLift(palette), AppShapes.control)
            .liquidGlass(
                shape = AppShapes.control,
                fill = visuals.fill,
                border = visuals.border,
                over = palette.background,
                sheen = visuals.sheen,
            ).waitingPulse(
                active = loading,
                shape = AppShapes.control,
                // On an accent-filled key the accent would vanish; the ink is what shows there.
                color = if (emphasis == GlassButtonEmphasis.Neutral) accent.accent else visuals.content,
            ).padding(horizontal = 16.dp, vertical = 11.dp)
            .semantics {
                if (loading) stateDescription = "处理中"
            },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            OrbProgress(size = 16.dp, color = visuals.content)
            Spacer(Modifier.width(8.dp))
        }
        MotionSwap(label) {
            Text(it, style = AppTypography.body.strong, color = visuals.content, textAlign = TextAlign.Center)
        }
    }
}

/** A low-emphasis text action for mode switches below a dominant form action. */
@Composable
fun YfInlineLinkButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val accent = LocalAccentColors.current
    Row(
        modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .graphicsLayer { alpha = if (enabled) 1f else DisabledAlpha.CONTENT }
            .pressable(
                enabled = enabled,
                haptic = HapticSignal.Select,
                onClickLabel = label,
                onClick = onClick,
            ).touchTarget()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = AppTypography.body.medium,
            color = accent.accent,
        )
    }
}

@Composable
fun YfLinkButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val visuals =
        if (destructive) {
            resolveGlassButtonVisuals(GlassButtonEmphasis.Destructive, palette, accent)
        } else {
            val fill = palette.card2
            GlassButtonVisuals(
                fill = fill,
                border = glassControlHighlight(accent, palette.isDark),
                content = readableGlassButtonInk(accent.accent, fill, palette),
                sheen = 0.50f,
            )
        }
    Row(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MinTouchTarget)
            .graphicsLayer { alpha = glassButtonAlpha(enabled) }
            .pressable(
                enabled = enabled,
                haptic = HapticSignal.Tap.takeIf { destructive },
                focusShape = AppShapes.control,
                onClickLabel = label,
                onClick = onClick,
            ).shadow(glassButtonLift(palette), AppShapes.control)
            .liquidGlass(
                shape = AppShapes.control,
                fill = visuals.fill,
                border = visuals.border,
                over = palette.background,
                sheen = visuals.sheen,
            ).padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = AppTypography.body.strong,
            color = visuals.content,
        )
    }
}
