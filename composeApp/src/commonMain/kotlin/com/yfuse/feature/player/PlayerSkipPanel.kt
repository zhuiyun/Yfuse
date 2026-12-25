package com.yfuse.feature.player

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.SkipMode
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.RollingNumber
import com.yfuse.core.designsystem.floatingLight
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.rememberAccentColorsForSurface
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * 标记片头片尾 — where this series' intro begins and ends and where its credits begin, typed in or
 * taken from the picture behind the popup with 当前.
 */
@Composable
internal fun SkipPanel(
    skip: SkipSegmentState,
    skipActions: SkipSegmentActions,
    state: PlaybackState,
    /** Read when 当前 is tapped, never kept up to date while the panel is open. */
    playback: State<PlaybackState>,
) {
    val enabled = skip.mode != SkipMode.Off
    // 使用当前时间 is a question asked at the moment of the tap, so it is read
    // when the tap happens rather than kept up to date while the panel sits
    // open over the film.
    val here = { (playback.value.positionMs / 1000).coerceAtLeast(0L) }
    val durationSeconds = (state.durationMs / 1000).coerceAtLeast(0L)
    var introStartInput by remember(skip.editorKey) {
        mutableStateOf(formatSkipTimestamp(skip.introStartSeconds))
    }
    var introEndInput by remember(skip.editorKey) {
        mutableStateOf(
            skip.introEndSeconds
                .takeIf { it > 0L }
                ?.let(::formatSkipTimestamp)
                .orEmpty(),
        )
    }
    var creditsInput by remember(skip.editorKey) {
        mutableStateOf(
            skip.creditsLeadSeconds
                .takeIf { it > 0L }
                ?.toString()
                .orEmpty(),
        )
    }
    var introDirty by remember(skip.editorKey) { mutableStateOf(false) }
    var creditsDirty by remember(skip.editorKey) { mutableStateOf(false) }
    LaunchedEffect(skip.introStartSeconds, skip.introEndSeconds, introDirty) {
        if (!introDirty) {
            introStartInput = formatSkipTimestamp(skip.introStartSeconds)
            introEndInput =
                skip.introEndSeconds
                    .takeIf { it > 0L }
                    ?.let(::formatSkipTimestamp)
                    .orEmpty()
        }
    }
    LaunchedEffect(skip.creditsLeadSeconds, creditsDirty) {
        if (!creditsDirty) {
            creditsInput =
                skip.creditsLeadSeconds
                    .takeIf { it > 0L }
                    ?.toString()
                    .orEmpty()
        }
    }
    var introError by remember(skip.introStartSeconds, skip.introEndSeconds) {
        mutableStateOf<String?>(null)
    }
    var creditsError by remember(skip.creditsLeadSeconds, durationSeconds) {
        mutableStateOf<String?>(null)
    }

    var manual by remember(skip.seriesName) { mutableStateOf(false) }
    com.yfuse.core.designsystem
        .PlatformBackHandler(enabled = manual) { manual = false }
    if (!manual) {
        PopupToggleHeader(
            label = "跳过片头 / 片尾",
            checked = enabled,
            onToggle = {
                skipActions.onSelectMode(
                    if (enabled) SkipMode.Off else SkipMode.Button,
                )
            },
        )
        var showExplanation by remember { mutableStateOf(false) }
        if (enabled) {
            CompactChoiceGrid(
                options = listOf("显示跳过按钮", "自动跳过"),
                selectedIndex = if (skip.mode == SkipMode.Auto) 1 else 0,
                columns = 2,
                highlighted = true,
                onSelect = { skipActions.onSelectMode(if (it == 0) SkipMode.Button else SkipMode.Auto) },
            )
        }
        Text(
            "${if (showExplanation) "▾" else "▸"}  仅对${skip.seriesName ?: "本剧"}生效",
            style = AppTypography.caption.medium,
            color = Color.White.copy(alpha = 0.86f),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .pressable(
                        onClick = { showExplanation = !showExplanation },
                    ).padding(vertical = 4.dp),
        )
        if (showExplanation) {
            Text(
                "其他影视沿用「设置 → 播放 → 片头片尾」。自动模式遇到 15 秒内的片头、短剧片头或开场片头会直接跳过，可撤销。",
                style = AppTypography.caption.regular,
                color = Color.White.copy(alpha = 0.8f),
            )
        }
        PopupDivider()
        PanelLink("手动标记", "片头 / 片尾") { manual = true }
        PopupDivider()
        PopupToggleHeader(
            label = "在线获取片头片尾 · 全局",
            checked = skip.onlineEnabled,
            onToggle = { skipActions.onSetOnlineEnabled(!skip.onlineEnabled) },
        )
        if (skip.onlineEnabled && skip.onlineStatus.isNotBlank()) {
            Text(
                "TheOtherDB · TheIntroDB · IntroDB",
                style = AppTypography.caption.regular,
                color = PlayerVideoPalette.sub,
            )
            Text(skip.onlineStatus, style = AppTypography.caption.regular, color = PlayerVideoPalette.sub)
        }
        return
    }
    PanelHeading("手动标记", "返回") { manual = false }
    Text("自定义优先，保存 0 可禁用对应片段。", style = AppTypography.caption.medium, color = PlayerVideoPalette.sub)
    GroupLabel("片头 · ${skip.introSource}")
    SkipTimeField(
        label = "开始时间",
        value = introStartInput,
        onValueChange = {
            introDirty = true
            introStartInput = it
            introError = null
        },
        onUseCurrent = {
            introDirty = true
            introStartInput = formatSkipTimestamp(here())
            introError = null
        },
    )
    SkipTimeField(
        label = "结束时间",
        value = introEndInput,
        onValueChange = {
            introDirty = true
            introEndInput = it
            introError = null
        },
        onUseCurrent = {
            introDirty = true
            introEndInput = formatSkipTimestamp(here())
            introError = null
        },
    )
    introError?.let { error ->
        Text(
            error,
            style = AppTypography.caption.medium,
            color = DarkPalette.error,
            modifier = Modifier.padding(horizontal = 5.dp),
        )
    }
    OptionRow(
        label = "保存片头时间",
        selected = false,
        onClick = {
            val introStart = parseSkipTimestamp(introStartInput)
            val introEnd = parseSkipTimestamp(introEndInput)
            introError =
                when {
                    introStart == null || introEnd == null ->
                        "请输入秒数、mm:ss 或 hh:mm:ss"
                    introStart == 0L && introEnd == 0L -> {
                        introDirty = false
                        skipActions.onSetIntro(0L, 0L)
                        null
                    }
                    introEnd <= introStart -> "片头结束时间必须晚于开始时间"
                    durationSeconds > 0L && introEnd >= durationSeconds ->
                        "片头结束时间必须早于视频结束"
                    else -> {
                        introDirty = false
                        skipActions.onSetIntro(introStart, introEnd)
                        null
                    }
                }
        },
    )

    if (skip.introOverridden) {
        OptionRow("片头恢复自动获取", false, onClick = {
            introDirty = false
            skipActions.onResetIntro()
        })
    }
    PopupDivider()
    GroupLabel("片尾 · ${skip.creditsSource}")
    Text(
        "填写距离视频结束的秒数，例如 90 表示剩余 90 秒时进入片尾。",
        style = AppTypography.caption.medium,
        color = Color.White.copy(alpha = 0.54f),
        modifier = Modifier.padding(horizontal = 5.dp),
    )
    SkipTimeField(
        label = "距离结束（秒）",
        secondsOnly = true,
        value = creditsInput,
        onValueChange = {
            creditsDirty = true
            creditsInput = it
            creditsError = null
        },
        onUseCurrent = {
            val current = playback.value
            if (current.durationMs > 0L) {
                creditsDirty = true
                creditsInput = ((current.durationMs - current.positionMs).coerceAtLeast(0L) / 1_000L).toString()
                creditsError = null
            } else {
                creditsError = "视频时长尚未就绪"
            }
        },
    )
    creditsError?.let { error ->
        Text(
            error,
            style = AppTypography.caption.medium,
            color = DarkPalette.error,
            modifier = Modifier.padding(horizontal = 5.dp),
        )
    }
    OptionRow(
        label = "保存片尾时间",
        selected = false,
        onClick = {
            val lead = parseCreditsLeadInput(creditsInput, durationSeconds)
            creditsError =
                if (lead == null) {
                    "请输入小于视频时长的非负秒数（最多 36000 秒）"
                } else {
                    creditsDirty = false
                    skipActions.onSetCredits(lead)
                    null
                }
        },
    )
    if (skip.creditsOverridden) {
        OptionRow("片尾恢复自动获取", false, onClick = {
            creditsDirty = false
            skipActions.onResetCredits()
        })
    }
    if (skip.anySet) {
        PopupDivider()
        OptionRow(
            label = "禁用本剧片头片尾标记",
            selected = false,
            onClick = {
                introDirty = false
                creditsDirty = false
                skipActions.onSetTimes(0L, 0L, 0L)
            },
        )
    }
}

@Composable
private fun SkipTimeField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    onUseCurrent: () -> Unit,
    secondsOnly: Boolean = false,
) {
    val accent = rememberAccentColorsForSurface(dark = true)
    var expanded by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            label,
            style = AppTypography.caption.strong,
            color = Color.White.copy(alpha = 0.72f),
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .glass(
                        shape = AppShapes.thumb,
                        fill = Color.White.copy(alpha = 0.055f),
                        border = Color.White.copy(alpha = 0.13f),
                    ).padding(horizontal = 7.dp, vertical = 6.dp),
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = { candidate ->
                        val normalized = candidate.replace('：', ':')
                        if (
                            normalized.length <= 10 &&
                            normalized.all { it.isDigit() || (!secondsOnly && it == ':') }
                        ) {
                            onValueChange(normalized)
                        }
                    },
                    singleLine = true,
                    textStyle =
                        AppTypography.body.strong.copy(
                            color = Color.White.copy(alpha = 0.94f),
                        ),
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = if (secondsOnly) KeyboardType.Number else KeyboardType.Ascii,
                        ),
                    cursorBrush = SolidColor(accent.accent),
                    decorationBox = { field ->
                        if (value.isBlank()) {
                            Text(
                                if (secondsOnly) "秒，例如 90" else "mm:ss / hh:mm:ss",
                                style = AppTypography.body.medium,
                                color = Color.White.copy(alpha = 0.66f),
                            )
                        }
                        field()
                    },
                )
            }
            Text(
                if (expanded) "收起" else "微调",
                style = AppTypography.caption.strong,
                color = accent.accent,
                modifier =
                    Modifier.pressable(onClick = { expanded = !expanded }).padding(
                        horizontal = 6.dp,
                        vertical = 12.dp,
                    ),
            )
            Text(
                "当前",
                style = AppTypography.caption.strong,
                color = accent.accent,
                modifier =
                    Modifier
                        .glass(
                            shape = AppShapes.thumb,
                            fill = accent.container,
                            border = accent.border,
                        ).noRippleClickable(onUseCurrent)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        if (expanded) {
            val seconds = parseSkipTimestamp(value)
            if (seconds == null || seconds > 3599999L) {
                Text("请先输入有效时间（不超过 999:59:59）", style = AppTypography.caption.medium, color = Color.White)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf(3600L to "时", 60L to "分", 1L to "秒").forEach { (step, unit) ->
                        val number = if (step == 3600L) seconds / step else (seconds / step) % 60L
                        val threshold = with(LocalDensity.current) { 22.dp.toPx() }
                        val remainder = remember { floatArrayOf(0f) }
                        val latest by rememberUpdatedState(onValueChange)
                        val cursor = remember { longArrayOf(seconds) }

                        fun write(next: Long) {
                            cursor[0] = next.coerceIn(0L, 3599999L)
                            latest(if (secondsOnly) cursor[0].toString() else formatSkipTimestamp(cursor[0]))
                        }
                        val drag =
                            rememberDraggableState { delta ->
                                remainder[0] -= delta
                                val count = (remainder[0] / threshold).toInt()
                                if (count != 0) {
                                    remainder[0] -= count * threshold
                                    write(cursor[0] + count * step)
                                }
                            }
                        Box(
                            Modifier
                                .size(76.dp, 56.dp)
                                .glass(AppShapes.thumb, accent.container, accent.border)
                                .floatingLight(AppShapes.thumb, tint = accent.accent)
                                .draggable(drag, Orientation.Vertical, onDragStarted = {
                                    cursor[0] = seconds
                                    remainder[0] = 0f
                                })
                                .semantics {
                                    contentDescription = "$label ${number}$unit"
                                    customActions =
                                        listOf(
                                            CustomAccessibilityAction("增加一$unit") {
                                                write(seconds + step)
                                                true
                                            },
                                            CustomAccessibilityAction("减少一$unit") {
                                                write(seconds - step)
                                                true
                                            },
                                        )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            RollingNumber(
                                number.toString().padStart(2, '0') + unit,
                                AppTypography.body.strong,
                                color = Color.White,
                            )
                        }
                    }
                }
                Text("上下滑动调整时间", style = AppTypography.caption.medium, color = Color.White)
            }
        }
    }
}
