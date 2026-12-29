package com.yfuse.feature.servers

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DisabledAlpha
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalMotionBudget
import com.yfuse.core.designsystem.LocalOverlayEntrance
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.Palette
import com.yfuse.core.designsystem.awaitOverlayEntered
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.designsystem.controlSurface
import com.yfuse.core.designsystem.formDivider
import com.yfuse.core.designsystem.glassSelection
import com.yfuse.core.designsystem.mutedGlassControl
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.readableSurfaceInk
import com.yfuse.core.designsystem.rememberGlassSelectionStyle
import com.yfuse.core.designsystem.rememberTouchTargetFocus
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/*
 * Shared with `feature/profile/AddServerDialog.kt` — 添加/编辑服务器's modal — and the old
 * full-page manual-entry route (`ServersScreen`, removed once the 服务器 tab moved to a grid
 * with this modal as its only add/edit surface), which had each grown their own copy of the
 * same row, text field and protocol pill. The two had drifted: only the full-page form's text
 * field gained a password show/hide toggle and IME next/done plus focus-advance (`imeAction` +
 * `KeyboardActions`) while the modal's stayed on the default IME action with no way to reveal
 * a password. Both now get all three.
 */

// A white specular rim disappears on light glass. Use the resolved dialog surface, including custom tints.
internal fun serverFormOutlineColor(
    palette: Palette,
    accent: Color,
    emphasized: Boolean,
    highContrast: Boolean,
): Color =
    readableSurfaceInk(
        ink = if (emphasized) accent else palette.sub2.copy(alpha = 0.72f),
        surface = palette.background,
        minimum = if (emphasized || highContrast) 4.5f else 3.2f,
    )

@Composable
internal fun Modifier.serverFormOutline(
    shape: Shape,
    emphasized: Boolean = false,
): Modifier {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    val highContrast = LocalAccessibilityOptions.current.increaseContrast
    val color =
        remember(palette, accent, emphasized, highContrast) {
            serverFormOutlineColor(palette, accent, emphasized, highContrast)
        }
    val width = if (emphasized) 2.dp else 1.dp
    return border(if (highContrast) width + 0.5.dp else width, color, shape)
}

internal val LocalServerEditor = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Form row — label above content, optional hairline divider below. */
@Composable
internal fun ServerFormRow(
    label: String,
    divider: Boolean,
    labelBottomPadding: Dp = 3.dp,
    capsule: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val palette = LocalPalette.current
    if (LocalServerEditor.current &&
        capsule &&
        androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.3f
    ) {
        Row(
            modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = AppTypography.body.medium, color = palette.text, modifier = Modifier.weight(0.34f))
            Box(Modifier.weight(0.66f)) { content() }
        }
        if (divider) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(0.5.dp)
                    .background(formDivider()),
            )
        }
        return
    }
    val inset = if (capsule) 0.dp else 12.dp
    Column(modifier.fillMaxWidth().padding(horizontal = inset, vertical = if (capsule) 3.dp else 6.dp)) {
        Text(
            label,
            style = AppTypography.caption.regular,
            color = palette.sub2,
            modifier = Modifier.padding(bottom = labelBottomPadding),
        )
        content()
    }
    if (divider) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(formDivider()))
    }
}

/**
 * A [ServerFormRow] with a single-line text input. Password fields get a "显示/隐藏" toggle
 * next to the field rather than a permanently-obscured value with no way to check it, and
 * every field advances focus to the next one on IME "next" so a five-field form does not
 * need the keyboard dismissed and reopened between each.
 *
 * A password field also gets a password keyboard with autocorrect off: on a plain text keyboard
 * the IME suggested, corrected, and could learn the server's password or Plex token as a word.
 */
@Composable
internal fun ServerFormInput(
    label: String,
    value: String,
    divider: Boolean,
    enabled: Boolean = true,
    placeholder: String? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    /** What a password manager may fill in here; a password keyboard already implies a password. */
    autofillType: ContentType? = null,
    /** The keyboard's 完成 on this field sends the form, as the button would, instead of only closing. */
    onSubmit: (() -> Unit)? = null,
    /** Takes focus once the dialog has arrived — the password of a server to sign in to again. */
    autoFocus: Boolean = false,
    /** Separate editable controls from the surrounding server section. */
    outlined: Boolean = false,
    capsule: Boolean = false,
    fieldFocus: FocusRequester? = null,
    nextField: FocusRequester? = null,
    leading: (@Composable () -> Unit)? = null,
    onValueChange: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val focusManager = LocalFocusManager.current
    var revealPassword by remember(password, enabled, value.isEmpty()) { mutableStateOf(false) }
    val focusRequester = fieldFocus ?: remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    if (autoFocus) {
        val entrance = LocalOverlayEntrance.current
        LaunchedEffect(Unit) {
            // Once the dialog is in: a keyboard raised during its entrance resizes the panel while
            // it is still moving, and the two animate against each other.
            awaitOverlayEntered(entrance)
            runCatching { focusRequester.requestFocus() }
        }
    }
    val row = remember { BringIntoViewRequester() }
    val keyboardHeight = if (focused) WindowInsets.ime.getBottom(LocalDensity.current) else 0
    LaunchedEffect(focused, keyboardHeight) {
        if (focused) {
            withFrameNanos { }
            row.bringIntoView()
        }
    }
    ServerFormRow(
        modifier = Modifier.bringIntoViewRequester(row),
        label = label,
        divider = divider,
        labelBottomPadding = if (outlined || capsule) 6.dp else 3.dp,
        capsule = capsule,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            interactionSource = interactionSource,
            textStyle = AppTypography.body.medium.copy(color = palette.text),
            cursorBrush = SolidColor(accent.accent),
            visualTransformation =
                if (password && !revealPassword) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
            keyboardOptions =
                KeyboardOptions(
                    autoCorrectEnabled = if (password) false else null,
                    keyboardType = if (password) secretKeyboardType(keyboardType) else keyboardType,
                    imeAction = if (password) ImeAction.Done else ImeAction.Next,
                ),
            keyboardActions =
                KeyboardActions(
                    onNext = {
                        if (nextField != null) nextField.requestFocus() else focusManager.moveFocus(FocusDirection.Down)
                    },
                    onDone = {
                        focusManager.clearFocus()
                        onSubmit?.invoke()
                    },
                ),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (LocalServerEditor.current && capsule) {
                            Modifier.heightIn(min = 48.dp)
                        } else if (outlined || capsule) {
                            val shape = if (capsule) AppShapes.pill else AppShapes.control
                            Modifier
                                .graphicsLayer { alpha = if (enabled) 1f else DisabledAlpha.FIELD }
                                .mutedGlassControl(
                                    shape = shape,
                                    fill =
                                        if (focused) {
                                            lerp(
                                                palette.controlSurface,
                                                accent.container,
                                                0.16f,
                                            )
                                        } else {
                                            palette.controlSurface
                                        },
                                    border = null,
                                ).serverFormOutline(shape, focused)
                                .defaultMinSize(minHeight = MinTouchTarget)
                                .padding(
                                    horizontal = if (capsule) 15.dp else 12.dp,
                                    vertical = if (capsule && (password || leading != null)) 0.dp else 8.dp,
                                )
                        } else {
                            Modifier
                        },
                    ).focusRequester(focusRequester)
                    .semantics {
                        contentDescription = label
                        if (autofillType != null) contentType = autofillType
                    },
            decorationBox = { innerTextField ->
                Row(
                    Modifier.fillMaxWidth().then(
                        if (LocalServerEditor.current) Modifier.heightIn(min = 48.dp) else Modifier,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    leading?.invoke()
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                placeholder,
                                style = AppTypography.body.medium,
                                color = palette.sub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                    if (password && capsule) {
                        val action = if (revealPassword) "隐藏密码" else "显示密码"
                        Box(
                            Modifier.pressableTarget(AppShapes.pill, enabled = enabled, onClickLabel = action) {
                                revealPassword = !revealPassword
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(AppIcons.Eye, action, tint = palette.text, modifier = Modifier.size(21.dp))
                            if (revealPassword) {
                                Canvas(Modifier.size(22.dp)) {
                                    drawLine(
                                        palette.text,
                                        Offset(1.dp.toPx(), 1.dp.toPx()),
                                        Offset(size.width, size.height),
                                        2.dp.toPx(),
                                        StrokeCap.Round,
                                    )
                                }
                            }
                        }
                    } else if (password) {
                        Text(
                            if (revealPassword) "隐藏" else "显示",
                            style = AppTypography.caption.strong,
                            color = palette.text,
                            modifier =
                                Modifier
                                    .pressable(
                                        enabled = enabled,
                                        onClickLabel = if (revealPassword) "隐藏密码" else "显示密码",
                                    ) { revealPassword = !revealPassword }
                                    .touchTarget()
                                    .padding(start = 8.dp),
                        )
                    }
                }
            },
        )
    }
}

/** The keyboard for a secret: one that neither suggests nor learns what is typed — a PIN stays numeric. */
private fun secretKeyboardType(requested: KeyboardType): KeyboardType =
    if (requested == KeyboardType.Number) KeyboardType.NumberPassword else KeyboardType.Password

/**
 * Protocol/provider segment — a `RadioButton`-role pill inside a [androidx.compose.foundation.selection.selectableGroup].
 */
@Composable
internal fun ServerProtocolSegment(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    outlined: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val selection = rememberGlassSelectionStyle()
    val segmentFocus = rememberTouchTargetFocus(AppShapes.thumb)
    Box(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else DisabledAlpha.FIELD }
            .pressable(enabled = enabled, role = Role.RadioButton, focusShape = segmentFocus, onClick = onClick)
            .semantics { this.selected = selected }
            .touchTarget(focus = segmentFocus)
            .then(if (outlined) Modifier.serverFormOutline(AppShapes.thumb, selected) else Modifier)
            .then(
                if (selected) {
                    Modifier.glassSelection(AppShapes.thumb, selection)
                } else {
                    Modifier.mutedGlassControl(
                        shape = AppShapes.thumb,
                        fill = if (outlined) palette.card3 else palette.card2,
                        border = if (outlined) null else palette.border,
                    )
                },
            ).padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = if (selected) AppTypography.caption.strong else AppTypography.caption.medium,
            color =
                if (selected) {
                    selection.contentColor
                } else if (outlined) {
                    palette.text
                } else {
                    palette.sub2
                },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Stable equal-width cards. Scale only the artwork to keep the text and touch target still. */
@Composable
internal fun ServerProviderSegment(
    label: String,
    kind: MediaServerKind,
    selectedKind: MediaServerKind,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val active = kind == selectedKind
    val still = LocalAccessibilityOptions.current.reduceMotion || calmMotion() || LocalMotionBudget.current.reduced
    val scale by animateFloatAsState(
        targetValue = if (active) 1f else 0.88f,
        animationSpec = if (still) snap() else Motion.tween(Motion.QUICK),
        label = "providerArtwork",
    )
    Column(
        modifier =
            modifier
                .graphicsLayer { alpha = if (enabled) 1f else DisabledAlpha.FIELD }
                .pressableTarget(AppShapes.card, enabled, role = Role.RadioButton, onClick = onClick)
                .semantics { selected = active }
                .mutedGlassControl(
                    shape = AppShapes.card,
                    fill = if (active) LocalAccentColors.current.accent.copy(alpha = 0.10f) else palette.controlSurface,
                    border = null,
                ).serverFormOutline(AppShapes.card, active)
                .padding(horizontal = 2.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier
                .size(30.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.providerArtwork(kind),
        )
        Text(
            label,
            style = if (active) AppTypography.caption.strong else AppTypography.caption.medium,
            color = palette.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Modifier.providerArtwork(kind: MediaServerKind): Modifier =
    drawWithCache {
        val unit = size.minDimension / 32f

        fun polygon(vararg xy: Int): Path =
            Path().apply {
                moveTo(xy[0] * unit, xy[1] * unit)
                for (i in 2 until xy.size step 2) lineTo(xy[i] * unit, xy[i + 1] * unit)
                close()
            }

        when (kind) {
            MediaServerKind.Emby -> {
                val tile = polygon(16, 0, 32, 16, 16, 32, 0, 16)
                val play = polygon(13, 9, 23, 16, 13, 23)
                onDrawBehind {
                    drawPath(tile, Color(0xFF46B844))
                    drawPath(play, Color.White)
                }
            }
            MediaServerKind.Jellyfin -> {
                val outer = polygon(16, 4, 29, 27, 3, 27)
                val inner = polygon(16, 12, 21, 22, 11, 22)
                val tint = Brush.linearGradient(listOf(Color(0xFFC15CDD), Color(0xFF059DE6)))
                val line = Stroke(width = 4f * unit, join = StrokeJoin.Round)
                onDrawBehind {
                    drawPath(outer, tint, style = line)
                    drawPath(inner, tint)
                }
            }
            MediaServerKind.Plex -> {
                val chevron = polygon(7, 1, 17, 1, 26, 16, 17, 31, 7, 31, 16, 16)
                onDrawBehind { drawPath(chevron, Color(0xFFEAA20F)) }
            }
        }
    }

@Composable
internal fun ServerEditorTitle(title: String) {
    Text(
        title,
        style = AppTypography.caption.medium,
        color = LocalPalette.current.sub2,
        modifier = Modifier.padding(start = 14.dp, top = 14.dp),
    )
}

@Composable
internal fun ServerEditorGroup(content: @Composable ColumnScope.() -> Unit) {
    CompositionLocalProvider(LocalServerEditor provides true) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(LocalPalette.current.card, RoundedCornerShape(24.dp))
                .padding(vertical = 3.dp),
            content = content,
        )
    }
}
