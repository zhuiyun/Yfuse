package com.yfuse.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.CinemaSelectionCheck
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MediaSpecBadgeRow
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.PillSwitch
import com.yfuse.core.designsystem.PressFeedback
import com.yfuse.core.designsystem.cinemaMotion
import com.yfuse.core.designsystem.cinemaSelectionTarget
import com.yfuse.core.designsystem.floatingLight
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.softSelectionSurface
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.MediaSpecBadge
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** Shared building blocks used by player settings, danmaku, watch-together, and diagnostics. */
@Composable
internal fun DiagnosticRow(
    label: String,
    value: String,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = AppTypography.caption.medium, color = LocalPalette.current.sub)
        Text(
            value,
            style = AppTypography.caption.medium,
            color = Color.White.copy(alpha = 0.90f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp).weight(1f),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
internal fun GroupLabel(text: String) {
    Text(
        text,
        style = AppTypography.caption.medium,
        color = LocalPalette.current.sub,
        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
    )
}

@Composable
internal fun OptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    detailLabel: String? = null,
    specBadges: List<MediaSpecBadge> = emptyList(),
    modifier: Modifier = Modifier,
    selectionKey: Any = label,
    busy: Boolean = false,
    enabled: Boolean = true,
) {
    val palette = LocalPalette.current
    val ink = if (selected) palette.text else palette.body
    val detailInk = if (selected) palette.text else palette.sub
    val stackedDetail = detailLabel != null && !busy && actionLabel == null && detailLabel.length > 10
    val hasBadges = specBadges.isNotEmpty()
    Row(
        modifier
            .fillMaxWidth()
            .cinemaSelectionTarget(selectionKey, selected)
            .then(
                if (enabled &&
                    !busy
                ) {
                    Modifier.playerChoiceFeedback(selected = selected, onClick = onClick)
                } else {
                    Modifier
                },
            ).semantics {
                if (!enabled || busy) disabled()
                if (busy) stateDescription = "处理中"
            }.padding(horizontal = 11.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (stackedDetail || hasBadges) {
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = if (selected) AppTypography.body.strong else AppTypography.body.medium,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (hasBadges) {
                    MediaSpecBadgeRow(
                        badges = specBadges,
                        tint = detailInk,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .focusProperties { canFocus = false },
                    )
                }
                if (stackedDetail) {
                    Text(
                        detailLabel.orEmpty(),
                        style = AppTypography.caption.medium,
                        color = detailInk,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        } else {
            Text(
                label,
                style = if (selected) AppTypography.body.strong else AppTypography.body.medium,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        when {
            busy -> OrbProgress(size = 18.dp, color = LocalAccentColors.current.accent, contentDescription = "处理中")
            actionLabel != null ->
                Text(
                    actionLabel,
                    style = AppTypography.caption.medium,
                    color = palette.error,
                    maxLines = 1,
                    modifier =
                        Modifier
                            .noRippleClickable(onAction)
                            .padding(start = 10.dp, top = 2.dp, bottom = 2.dp),
                )

            detailLabel != null && !stackedDetail ->
                Text(
                    detailLabel,
                    style = AppTypography.caption.medium,
                    color = detailInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 10.dp),
                )

            stackedDetail -> Unit

            cinemaMotion() -> CinemaSelectionCheck(selected, palette.text, Modifier.padding(start = 10.dp))

            selected ->
                Box(
                    Modifier
                        .padding(start = 10.dp)
                        .size(6.dp)
                        .background(palette.text, CircleShape),
                )
        }
    }
}

@Composable
internal fun PopupDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.10f)),
    )
}

internal val PlayerChoiceMint = Color(0xFF80EFD1)
internal val PlayerChoiceInk = Color(0xFF10352C)

@Composable
internal fun PopupToggleHeader(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            // A switch, as [com.yfuse.core.designsystem.SwitchRow] is one: read out as 「开关，已开启」
            // rather than as a button with a label, with the same tick when it flips.
            .pressable(role = Role.Switch, haptic = HapticSignal.Select, onClick = onToggle)
            .touchTarget()
            .semantics { toggleableState = ToggleableState(checked) }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = AppTypography.body.medium,
            modifier = Modifier.weight(1f),
            color = Color.White.copy(alpha = 0.94f),
        )
        // The design system's switch, not Material's: this row is the last place in the player
        // where a stock control was drawing its own knob, its own track and its own ripple over
        // the picture. The row already owns the gesture, which is exactly what [PillSwitch]
        // expects of whoever draws it.
        PillSwitch(
            checked,
            activeColor = PlayerChoiceMint,
            checkedThumb = PlayerChoiceInk,
            inactiveColor = Color(0xFF656565),
        )
    }
}

@Composable
internal fun PopupMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    detail: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val ink = if (selected) palette.text else palette.body
    val detailInk = if (selected) palette.text else palette.sub
    Row(
        Modifier
            .fillMaxWidth()
            .playerChoiceFeedback(selected = selected, plated = false, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(21.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = AppTypography.body.strong,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(
                    it,
                    style = AppTypography.caption.medium,
                    color = detailInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        when {
            detail != null ->
                Text(
                    detail,
                    style = AppTypography.caption.medium,
                    color = detailInk,
                    maxLines = 1,
                )

            selected ->
                Icon(
                    AppIcons.Check,
                    contentDescription = null,
                    tint = palette.text,
                    modifier = Modifier.size(19.dp),
                )

            else ->
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.62f),
                    modifier = Modifier.size(17.dp),
                )
        }
    }
}

/** Player overlays use a press response without drawing a ripple over the video. */
@Composable
internal fun Modifier.noRippleClickable(onClick: () -> Unit): Modifier = pressable(onClick = onClick).touchTarget()

/** One neutral material for player choices; only the background responds, never the text opacity. */
@Composable
internal fun Modifier.playerChoiceFeedback(
    selected: Boolean,
    shape: Shape = AppShapes.thumb,
    plated: Boolean = true,
    role: Role = Role.Button,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val opaque = LocalAccessibilityOptions.current.opaqueGlass
    return pressable(
        pressedScale = PressFeedback.QUIET,
        lightFeedback = false,
        interactionSource = interactions,
        focusShape = shape,
        role = role,
        onClickLabel = onClickLabel,
        // [softSelectionSurface] below paints the pressed colour; a state layer would wash it twice.
        stateLayer = false,
        onClick = onClick,
    ).touchTarget()
        .then(
            if (plated) {
                Modifier.glass(shape, Color.White.copy(alpha = 0.045f), Color.White.copy(alpha = 0.07f))
            } else {
                Modifier
            },
        ).softSelectionSurface(
            interactionSource = interactions,
            shape = shape,
            selected = selected,
            selectedColor = if (opaque) LocalAccentColors.current.container else Color.White.copy(alpha = 0.10f),
            pressedColor = Color.White.copy(alpha = 0.10f),
        ).floatingLight(shape, selected)
        .semantics { this.selected = selected }
}
