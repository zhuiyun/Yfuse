package com.yfuse.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.yfuse.core.model.BadgePackMatcher
import com.yfuse.core.model.BuiltInBadgeStyle
import com.yfuse.core.model.ImportedBadgePack
import com.yfuse.core.model.MediaSpecBadge
import com.yfuse.core.model.ResolvedSpecBadge
import com.yfuse.core.model.toBadgeMatchInput
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * Active external badge pack (BetterFormatter / CapyPlayer Fusion Filters), or `null` when using
 * built-in vector emblems.
 */
val LocalBadgePack = compositionLocalOf<ImportedBadgePack?> { null }

/**
 * Built-in vector badge visual style when no external badge pack is active (or as fallback):
 * [BuiltInBadgeStyle.Colorful] ("Cinema Emblem · 影院铭牌") or [BuiltInBadgeStyle.Monochrome].
 */
val LocalBuiltInBadgeStyle = compositionLocalOf { BuiltInBadgeStyle.Colorful }

internal val SpecBadgeHeight = 22.dp
private val SpecBadgeEdgeFade = 16.dp
private val EmblemShape = RoundedCornerShape(5.dp)
private val EmblemSubBlockShape = RoundedCornerShape(3.dp)
private val EmblemBorderWidth = 0.8.dp
private const val SPEC_BADGE_MAX_FONT_SCALE = 1.15f

/**
 * Cinema/AV specification emblem rendered purely in Compose vector & typography.
 *
 * Supports both [BuiltInBadgeStyle.Colorful] (v2 Cinema Emblem hardware plates) and
 * [BuiltInBadgeStyle.Monochrome] (minimalist single-tint emblems). Every badge shares a consistent
 * [SpecBadgeHeight] baseline and vertical centering so mixed emblems sit cleanly on one rail.
 */
@Composable
fun MediaSpecBadgeIcon(
    badge: MediaSpecBadge,
    tint: Color,
    modifier: Modifier = Modifier,
    style: BuiltInBadgeStyle = LocalBuiltInBadgeStyle.current,
) {
    val density = LocalDensity.current
    val clampedDensity =
        if (density.fontScale > SPEC_BADGE_MAX_FONT_SCALE) {
            Density(density.density, SPEC_BADGE_MAX_FONT_SCALE)
        } else {
            density
        }
    CompositionLocalProvider(LocalDensity provides clampedDensity) {
        when (style) {
            BuiltInBadgeStyle.Colorful -> CinemaEmblemBadge(badge = badge, modifier = modifier)
            BuiltInBadgeStyle.Monochrome -> MonochromeSpecBadge(badge = badge, tint = tint, modifier = modifier)
        }
    }
}

/**
 * Horizontally scrollable strip of specification badges with automatic edge fade.
 *
 * When [LocalBadgePack] provides an active external pack, badges are resolved through
 * [BadgePackMatcher] and rendered as PNG/SVG emblems (or styled pills) on the same
 * [SpecBadgeHeight] baseline, automatically falling back to built-in [MediaSpecBadgeIcon]
 * emblems when no external pack is active, no rule matches, or an image fails to load.
 *
 * When all badges fit without overflowing, horizontal scrolling is disabled so outer horizontal
 * carousels (such as source card rails) receive drag gestures unhindered.
 */
@Composable
fun MediaSpecBadgeRow(
    badges: List<MediaSpecBadge>,
    tint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    rawHint: String = "",
    style: BuiltInBadgeStyle = LocalBuiltInBadgeStyle.current,
) {
    if (badges.isEmpty() && rawHint.isBlank()) return
    val activePack = LocalBadgePack.current
    val resolvedBadges =
        remember(activePack, badges, rawHint) {
            BadgePackMatcher.resolve(activePack, badges.toBadgeMatchInput(rawHint))
        }
    if (resolvedBadges.isEmpty()) return

    val scrollState = rememberScrollState()
    val overflows = scrollState.maxValue > 0
    val fadeStart = scrollState.canScrollBackward
    val fadeEnd = scrollState.canScrollForward
    val needsEdgeFade = fadeStart || fadeEnd
    val accessibilityDescription =
        contentDescription
            ?: resolvedBadges.joinToString("、") { item ->
                when (item) {
                    is ResolvedSpecBadge.BuiltIn -> item.badge.accessibilityLabel()
                    is ResolvedSpecBadge.ExternalImage -> item.name
                    is ResolvedSpecBadge.ExternalText -> item.name
                }
            }

    Row(
        modifier =
            modifier
                .clearAndSetSemantics { this.contentDescription = accessibilityDescription }
                .graphicsLayer {
                    compositingStrategy =
                        if (needsEdgeFade) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                }.drawWithContent {
                    drawContent()
                    if (needsEdgeFade) {
                        val fadePx = SpecBadgeEdgeFade.toPx().coerceAtMost(size.width * 0.25f)
                        if (fadePx > 0f) {
                            if (fadeStart) {
                                drawRect(
                                    brush =
                                        Brush.horizontalGradient(
                                            colors = listOf(Color.Transparent, Color.Black),
                                            startX = 0f,
                                            endX = fadePx,
                                        ),
                                    topLeft = Offset.Zero,
                                    size = Size(fadePx, size.height),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                            if (fadeEnd) {
                                drawRect(
                                    brush =
                                        Brush.horizontalGradient(
                                            colors = listOf(Color.Black, Color.Transparent),
                                            startX = size.width - fadePx,
                                            endX = size.width,
                                        ),
                                    topLeft = Offset(size.width - fadePx, 0f),
                                    size = Size(fadePx, size.height),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                        }
                    }
                }.horizontalScroll(scrollState, enabled = overflows),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        resolvedBadges.forEach { item ->
            when (item) {
                is ResolvedSpecBadge.BuiltIn ->
                    MediaSpecBadgeIcon(badge = item.badge, tint = tint, style = style)
                is ResolvedSpecBadge.ExternalImage ->
                    ExternalImageSpecBadge(badge = item, tint = tint, fallbackStyle = style)
                is ResolvedSpecBadge.ExternalText -> ExternalTextSpecBadge(badge = item, tint = tint)
            }
        }
    }
}

// ---------------------------------------------------------------- Cinema Emblem v2 (22.dp)

@Composable
private fun CinemaEmblemBadge(
    badge: MediaSpecBadge,
    modifier: Modifier = Modifier,
) {
    when (badge) {
        // 1. 分辨率（双色斜切金属铭牌）
        MediaSpecBadge.UHD_4K -> EmblemUhd4k(modifier)
        MediaSpecBadge.HD_1080P ->
            EmblemLeftSlantPair(
                base = Color(0xFF0F172A),
                border = Color(0xFF60A5FA).copy(alpha = 0.7f),
                slantColors = listOf(Color(0xFF60A5FA), Color(0xFF2563EB)),
                leftText = "1080",
                leftColor = Color.White,
                rightText = "P",
                rightColor = Color(0xFF93C5FD),
                modifier = modifier,
            )
        MediaSpecBadge.HD_720P ->
            EmblemLeftSlantPair(
                base = Color(0xFF111827),
                border = Color(0xFF64748B).copy(alpha = 0.65f),
                slantColors = listOf(Color(0xFF64748B), Color(0xFF475569)),
                leftText = "720",
                leftColor = Color.White,
                rightText = "HD",
                rightColor = Color(0xFFCBD5E1),
                rightSizeSp = 8.5f,
                modifier = modifier,
            )
        MediaSpecBadge.SD ->
            EmblemBarLabel(
                base = Color(0xFF181C24),
                border = Color(0xFF64748B).copy(alpha = 0.55f),
                barTop = Color(0xFFCBD5E1),
                barBottom = Color(0xFF64748B),
                label = "SD",
                labelColor = Color(0xFFCBD5E1),
                modifier = modifier,
            )

        // 2. 动态范围（光学棱镜/光谱铭牌）
        MediaSpecBadge.DOLBY_VISION -> EmblemDolbyVision(modifier)
        MediaSpecBadge.HDR10_PLUS -> EmblemHdr10Plus(modifier)
        MediaSpecBadge.HDR10 -> EmblemHdr10(modifier)
        MediaSpecBadge.HLG -> EmblemHlg(modifier)
        MediaSpecBadge.SDR ->
            EmblemTriBarLabel(
                base = Color(0xFF181A20),
                border = Color(0xFF64748B).copy(alpha = 0.55f),
                c1 = Color(0xFF475569),
                c2 = Color(0xFF94A3B8),
                c3 = Color(0xFFE2E8F0),
                label = "SDR",
                labelColor = Color(0xFFCBD5E1),
                modifier = modifier,
            )

        // 3. 视频编码（芯片与斜切标）
        MediaSpecBadge.HEVC_H265 -> EmblemHevc(modifier)
        MediaSpecBadge.AV1 ->
            EmblemRightSlantPair(
                base = Color(0xFF091926),
                border = Color(0xFF06B6D4).copy(alpha = 0.65f),
                leftText = "AV",
                leftColor = Color(0xFFF0F9FF),
                rightText = "1",
                rightTextColor = Color(0xFF041524),
                slantColors = listOf(Color(0xFF67E8F9), Color(0xFF06B6D4), Color(0xFF0284C7)),
                modifier = modifier,
            )
        MediaSpecBadge.AVC_H264 -> EmblemAvc(modifier)
        MediaSpecBadge.VP9 ->
            EmblemRightSlantPair(
                base = Color(0xFF0E1729),
                border = Color(0xFF64748B).copy(alpha = 0.6f),
                leftText = "VP",
                leftColor = Color(0xFFE2E8F0),
                rightText = "9",
                rightTextColor = Color(0xFFF8FAFC),
                slantColors = listOf(Color(0xFF64748B), Color(0xFF334155)),
                modifier = modifier,
            )

        // 4. 音频格式（声场弧线/黑橙蓝光/Hi-Res 金标）
        MediaSpecBadge.DOLBY_ATMOS -> EmblemDolbyAtmos(modifier)
        MediaSpecBadge.DOLBY_TRUEHD ->
            EmblemDolbySolidBlock(
                base = Color(0xFF10132A),
                border = Color(0xFF6366F1).copy(alpha = 0.65f),
                blockColors = listOf(Color(0xFF6366F1), Color(0xFF4338CA)),
                label = "TrueHD",
                labelColor = Color(0xFFE0E7FF),
                modifier = modifier,
            )
        MediaSpecBadge.DOLBY_DIGITAL_PLUS -> EmblemDolbyDigitalPlus(modifier)
        MediaSpecBadge.DOLBY_DIGITAL ->
            EmblemDolbySolidBlock(
                base = Color(0xFF0D172A),
                border = Color(0xFF3B82F6).copy(alpha = 0.6f),
                blockColors = listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8)),
                label = "DIGITAL",
                labelColor = Color(0xFFDBEAFE),
                modifier = modifier,
            )
        MediaSpecBadge.DTS_X -> EmblemDtsX(modifier)
        MediaSpecBadge.DTS_HD ->
            EmblemLeftSlantPair(
                base = Color(0xFF1A100D),
                border = Color(0xFFEF4444).copy(alpha = 0.72f),
                slantColors = listOf(Color(0xFFF97316), Color(0xFFDC2626)),
                leftText = "dts",
                leftColor = Color.White,
                leftItalic = true,
                leftSizeSp = 10f,
                rightText = "HD",
                rightColor = Color(0xFFFDBA74),
                rightSizeSp = 8.5f,
                modifier = modifier,
            )
        MediaSpecBadge.DTS ->
            EmblemBarLabel(
                base = Color(0xFF1A100D),
                border = Color(0xFFF97316).copy(alpha = 0.65f),
                barTop = Color(0xFFF97316),
                barBottom = Color(0xFFEF4444),
                label = "dts",
                labelColor = Color.White,
                italic = true,
                sizeSp = 10.5f,
                modifier = modifier,
            )
        MediaSpecBadge.FLAC -> EmblemFlac(modifier)
        MediaSpecBadge.AAC -> EmblemAac(modifier)

        // 5. 声道、色深与帧率（声场点阵 & RGB）
        MediaSpecBadge.CH_7_1 -> EmblemSurroundChannels(is71 = true, modifier = modifier)
        MediaSpecBadge.CH_5_1 -> EmblemSurroundChannels(is71 = false, modifier = modifier)
        MediaSpecBadge.BIT_10 ->
            EmblemTriBarLabel(
                base = Color(0xFF0E1A1E),
                border = Color(0xFF2DD4BF).copy(alpha = 0.65f),
                c1 = Color(0xFFF87171),
                c2 = Color(0xFF34D399),
                c3 = Color(0xFF60A5FA),
                label = "10-BIT",
                labelColor = Color(0xFFCCFBF1),
                sizeSp = 8.5f,
                modifier = modifier,
            )
        MediaSpecBadge.FPS_60 -> EmblemFps60(modifier)
    }
}

@Composable
internal fun EmblemText(
    text: String,
    color: Color,
    sizeSp: Float = 9.5f,
    lineHeightSp: Float = sizeSp + 1.5f,
    weight: FontWeight = FontWeight.ExtraBold,
    spacingSp: Float = 0.2f,
    italic: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style =
            AppTypography.caption.strong.copy(
                fontSize = sizeSp.sp,
                lineHeight = lineHeightSp.sp,
                fontWeight = weight,
                fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                letterSpacing = spacingSp.sp,
            ),
        color = color,
        maxLines = 1,
        modifier = modifier,
    )
}

@Composable
private fun EmblemPlate(
    base: Color,
    border: Brush,
    modifier: Modifier = Modifier,
    bottomAccent: Brush? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier =
            modifier
                .height(SpecBadgeHeight)
                .clip(EmblemShape)
                .background(base)
                .drawWithContent {
                    drawContent()
                    // Top hardware bevel specular catch (0.8dp white sheen)
                    val topStroke = 0.8.dp.toPx()
                    drawLine(
                        brush =
                            Brush.horizontalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.08f),
                                    Color.White.copy(alpha = 0.30f),
                                    Color.White.copy(alpha = 0.08f),
                                ),
                            ),
                        start = Offset(0f, topStroke * 0.5f),
                        end = Offset(size.width, topStroke * 0.5f),
                        strokeWidth = topStroke,
                    )
                    if (bottomAccent != null) {
                        val barH = 1.5.dp.toPx()
                        drawRect(bottomAccent, Offset(0f, size.height - barH), Size(size.width, barH))
                    }
                }.border(EmblemBorderWidth, border, EmblemShape),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun EmblemPlate(
    base: Color,
    border: Color,
    modifier: Modifier = Modifier,
    bottomAccent: Brush? = null,
    content: @Composable RowScope.() -> Unit,
) = EmblemPlate(
    base = base,
    border = Brush.horizontalGradient(listOf(border, border.copy(alpha = border.alpha * 0.72f))),
    modifier = modifier,
    bottomAccent = bottomAccent,
    content = content,
)

private fun Modifier.leftSlantFill(colors: List<Color>): Modifier =
    drawBehind {
        val slant = 4.dp.toPx()
        val path =
            Path().apply {
                moveTo(0f, 0f)
                lineTo(size.width, 0f)
                lineTo((size.width - slant).coerceAtLeast(0f), size.height)
                lineTo(0f, size.height)
                close()
            }
        drawPath(path, Brush.linearGradient(colors, Offset.Zero, Offset(size.width, size.height)))
    }

private fun Modifier.rightSlantFill(colors: List<Color>): Modifier =
    drawBehind {
        val slant = 4.dp.toPx()
        val path =
            Path().apply {
                moveTo(slant, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
        drawPath(path, Brush.linearGradient(colors, Offset.Zero, Offset(size.width, size.height)))
    }

@Composable
private fun EmblemUhd4k(modifier: Modifier) {
    EmblemPlate(
        base = Color(0xFF141310),
        border =
            Brush.horizontalGradient(
                listOf(Color(0xFFFFE082).copy(alpha = 0.85f), Color(0xFFC98212).copy(alpha = 0.65f)),
            ),
        modifier = modifier,
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .leftSlantFill(listOf(Color(0xFFFFE082), Color(0xFFF5B731), Color(0xFFC98212)))
                .padding(start = 6.dp, end = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            EmblemText(
                "4K",
                Color(0xFF141310),
                sizeSp = 11f,
                lineHeightSp = 12f,
                weight = FontWeight.Black,
                spacingSp = -0.3f,
            )
        }
        Column(
            Modifier.padding(start = 2.dp, end = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            EmblemText("ULTRA", Color(0xFFFDE68A), sizeSp = 5.5f, lineHeightSp = 6.5f, spacingSp = 0.6f)
            EmblemText(
                "HD",
                Color(0xFFF5B731),
                sizeSp = 7.5f,
                lineHeightSp = 8f,
                weight = FontWeight.Black,
                spacingSp = 0.8f,
            )
        }
    }
}

@Composable
private fun EmblemLeftSlantPair(
    base: Color,
    border: Color,
    slantColors: List<Color>,
    leftText: String,
    leftColor: Color,
    rightText: String,
    rightColor: Color,
    leftSizeSp: Float = 9.5f,
    rightSizeSp: Float = 9.5f,
    leftItalic: Boolean = false,
    modifier: Modifier,
) {
    EmblemPlate(base = base, border = border, modifier = modifier) {
        Box(
            Modifier.fillMaxHeight().leftSlantFill(slantColors).padding(start = 5.5.dp, end = 7.5.dp),
            contentAlignment = Alignment.Center,
        ) {
            EmblemText(
                leftText,
                leftColor,
                sizeSp = leftSizeSp,
                weight = FontWeight.Black,
                spacingSp = -0.3f,
                italic = leftItalic,
            )
        }
        EmblemText(
            rightText,
            rightColor,
            sizeSp = rightSizeSp,
            weight = FontWeight.Black,
            spacingSp = 0.3f,
            modifier = Modifier.padding(start = 2.dp, end = 5.5.dp),
        )
    }
}

@Composable
private fun EmblemRightSlantPair(
    base: Color,
    border: Color,
    leftText: String,
    leftColor: Color,
    rightText: String,
    rightTextColor: Color,
    slantColors: List<Color>,
    modifier: Modifier,
) {
    EmblemPlate(base = base, border = border, modifier = modifier) {
        EmblemText(
            leftText,
            leftColor,
            weight = FontWeight.Black,
            modifier = Modifier.padding(start = 6.dp, end = 2.5.dp),
        )
        Box(
            Modifier.fillMaxHeight().rightSlantFill(slantColors).padding(start = 7.dp, end = 5.5.dp),
            contentAlignment = Alignment.Center,
        ) {
            EmblemText(
                rightText,
                rightTextColor,
                sizeSp = 10f,
                lineHeightSp = 11f,
                weight = FontWeight.Black,
                spacingSp = 0f,
            )
        }
    }
}

@Composable
private fun EmblemBarLabel(
    base: Color,
    border: Color,
    barTop: Color,
    barBottom: Color,
    label: String,
    labelColor: Color,
    italic: Boolean = false,
    sizeSp: Float = 9.5f,
    modifier: Modifier,
) {
    EmblemPlate(base = base, border = border, modifier = modifier) {
        Box(Modifier.fillMaxHeight().width(2.5.dp).background(Brush.verticalGradient(listOf(barTop, barBottom))))
        EmblemText(
            label,
            labelColor,
            sizeSp = sizeSp,
            weight = if (italic) FontWeight.Black else FontWeight.ExtraBold,
            spacingSp = if (italic) -0.4f else 0.4f,
            italic = italic,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

@Composable
private fun EmblemTriBarLabel(
    base: Color,
    border: Color,
    c1: Color,
    c2: Color,
    c3: Color,
    label: String,
    labelColor: Color,
    sizeSp: Float = 9.5f,
    modifier: Modifier,
) {
    EmblemPlate(base = base, border = border, modifier = modifier) {
        Row(
            Modifier.padding(horizontal = 5.5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(width = 8.dp, height = 10.dp)) {
                val barW = size.width / 4.2f
                val gap = barW * 0.6f
                val cr = CornerRadius(1f, 1f)
                drawRoundRect(c1, Offset(0f, 0f), Size(barW, size.height), cr)
                drawRoundRect(c2, Offset(barW + gap, 0f), Size(barW, size.height), cr)
                drawRoundRect(c3, Offset((barW + gap) * 2f, 0f), Size(barW, size.height), cr)
            }
            EmblemText(label, labelColor, sizeSp = sizeSp, spacingSp = 0.25f)
        }
    }
}

@Composable
private fun EmblemDolbyVision(modifier: Modifier) {
    EmblemPlate(
        base = Color(0xFF14101F),
        border =
            Brush.horizontalGradient(
                listOf(
                    Color(0xFF8B5CF6).copy(alpha = 0.85f),
                    Color(0xFFEC4899).copy(alpha = 0.85f),
                    Color(0xFFF59E0B).copy(alpha = 0.8f),
                ),
            ),
        bottomAccent =
            Brush.horizontalGradient(
                listOf(Color(0xFF22D3EE), Color(0xFF8B5CF6), Color(0xFFEC4899), Color(0xFFF59E0B)),
            ),
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(DolbyDoubleD, null, tint = Color(0xFFE879F9), modifier = Modifier.width(14.dp).height(10.dp))
            Column(verticalArrangement = Arrangement.Center) {
                EmblemText(
                    "DOLBY",
                    Color(0xFFDDD6FE),
                    sizeSp = 5.5f,
                    lineHeightSp = 6f,
                    weight = FontWeight.Bold,
                    spacingSp = 0.6f,
                )
                EmblemText(
                    "VISION",
                    Color(0xFFF472B6),
                    sizeSp = 7.5f,
                    lineHeightSp = 8f,
                    weight = FontWeight.Black,
                    spacingSp = 0.5f,
                )
            }
        }
    }
}

@Composable
private fun EmblemHdr10Plus(modifier: Modifier) {
    EmblemPlate(
        base = Color(0xFF17130E),
        border =
            Brush.horizontalGradient(
                listOf(Color(0xFFFFF7ED).copy(alpha = 0.7f), Color(0xFFFB923C).copy(alpha = 0.85f)),
            ),
        modifier = modifier,
    ) {
        Box(
            Modifier.fillMaxHeight().background(Color(0xFFFFF7ED)).padding(horizontal = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            EmblemText(
                "HDR",
                Color(0xFF17130E),
                sizeSp = 9f,
                lineHeightSp = 10f,
                weight = FontWeight.Black,
                spacingSp = 0.1f,
            )
        }
        Row(
            Modifier.padding(start = 4.5.dp, end = 5.5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EmblemText("10", Color(0xFFFCD34D), weight = FontWeight.Black, spacingSp = 0f)
            Canvas(Modifier.size(8.dp)) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val arm = size.minDimension * 0.38f
                val stroke = 1.6.dp.toPx()
                drawLine(Color(0xFFFB923C), Offset(cx - arm, cy), Offset(cx + arm, cy), stroke, StrokeCap.Round)
                drawLine(Color(0xFFFFB347), Offset(cx, cy - arm), Offset(cx, cy + arm), stroke, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun EmblemHdr10(modifier: Modifier) {
    EmblemPlate(base = Color(0xFF1A150B), border = Color(0xFFF59E0B).copy(alpha = 0.72f), modifier = modifier) {
        Box(
            Modifier
                .fillMaxHeight()
                .width(
                    2.5.dp,
                ).background(Brush.verticalGradient(listOf(Color(0xFFFDE68A), Color(0xFFD97706)))),
        )
        EmblemText(
            "HDR",
            Color(0xFFFEF3C7),
            sizeSp = 9f,
            lineHeightSp = 10f,
            modifier = Modifier.padding(start = 4.5.dp, end = 3.5.dp),
        )
        Box(
            Modifier
                .padding(end = 3.dp)
                .clip(EmblemSubBlockShape)
                .background(Brush.horizontalGradient(listOf(Color(0xFFF59E0B), Color(0xFFD97706))))
                .padding(horizontal = 4.dp, vertical = 1.5.dp),
            contentAlignment = Alignment.Center,
        ) {
            EmblemText(
                "10",
                Color(0xFF141008),
                sizeSp = 8.5f,
                lineHeightSp = 9.5f,
                weight = FontWeight.Black,
                spacingSp = 0f,
            )
        }
    }
}

@Composable
private fun EmblemHlg(modifier: Modifier) {
    EmblemPlate(base = Color(0xFF0B1B1B), border = Color(0xFF14B8A6).copy(alpha = 0.7f), modifier = modifier) {
        Row(
            Modifier.padding(horizontal = 5.5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(11.dp)) {
                val path =
                    Path().apply {
                        moveTo(size.width * 0.08f, size.height * 0.86f)
                        cubicTo(
                            size.width * 0.42f,
                            size.height * 0.86f,
                            size.width * 0.46f,
                            size.height * 0.14f,
                            size.width * 0.92f,
                            size.height * 0.14f,
                        )
                    }
                drawPath(
                    path,
                    Brush.horizontalGradient(listOf(Color(0xFF14B8A6), Color(0xFF5EEAD4))),
                    style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            EmblemText("HLG", Color(0xFF5EEAD4), spacingSp = 0.3f)
        }
    }
}

@Composable
private fun EmblemHevc(modifier: Modifier) {
    EmblemPlate(base = Color(0xFF0B1E18), border = Color(0xFF10B981).copy(alpha = 0.72f), modifier = modifier) {
        Row(
            Modifier.padding(start = 5.dp, end = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(10.dp)) {
                val stroke = 1.dp.toPx()
                val inset = size.width * 0.24f
                val body = size.width - inset * 2f
                val c = Color(0xFF34D399)
                drawRoundRect(
                    c,
                    Offset(inset, inset),
                    Size(body, body),
                    CornerRadius(1.2.dp.toPx()),
                    style = Stroke(stroke),
                )
                val p1 = size.width * 0.38f
                val p2 = size.width * 0.62f
                drawLine(c, Offset(p1, 0f), Offset(p1, inset), stroke)
                drawLine(c, Offset(p2, 0f), Offset(p2, inset), stroke)
                drawLine(c, Offset(p1, size.height - inset), Offset(p1, size.height), stroke)
                drawLine(c, Offset(p2, size.height - inset), Offset(p2, size.height), stroke)
                drawLine(c, Offset(0f, p1), Offset(inset, p1), stroke)
                drawLine(c, Offset(0f, p2), Offset(inset, p2), stroke)
                drawLine(c, Offset(size.width - inset, p1), Offset(size.width, p1), stroke)
                drawLine(c, Offset(size.width - inset, p2), Offset(size.width, p2), stroke)
            }
            EmblemText("H.265", Color(0xFFECFDF5), sizeSp = 8.5f, lineHeightSp = 10f, spacingSp = 0f)
            Box(
                Modifier
                    .clip(
                        EmblemSubBlockShape,
                    ).background(Color(0xFF10B981))
                    .padding(horizontal = 3.5.dp, vertical = 1.5.dp),
                contentAlignment = Alignment.Center,
            ) {
                EmblemText("HEVC", Color(0xFF052E16), sizeSp = 7.5f, lineHeightSp = 8.5f, weight = FontWeight.Black)
            }
        }
    }
}

@Composable
private fun EmblemAvc(modifier: Modifier) {
    EmblemPlate(base = Color(0xFF111A26), border = Color(0xFF64748B).copy(alpha = 0.6f), modifier = modifier) {
        Row(
            Modifier.padding(start = 5.5.dp, end = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EmblemText("H.264", Color(0xFFE2E8F0), sizeSp = 8.5f, lineHeightSp = 10f, spacingSp = 0f)
            Box(
                Modifier
                    .clip(
                        EmblemSubBlockShape,
                    ).background(Color(0xFF475569))
                    .padding(horizontal = 3.5.dp, vertical = 1.5.dp),
                contentAlignment = Alignment.Center,
            ) {
                EmblemText("AVC", Color(0xFFF8FAFC), sizeSp = 7.5f, lineHeightSp = 8.5f, weight = FontWeight.Black)
            }
        }
    }
}

@Composable
private fun EmblemDolbyAtmos(modifier: Modifier) {
    EmblemPlate(
        base = Color(0xFF0B162C),
        border =
            Brush.horizontalGradient(
                listOf(Color(0xFF3B82F6).copy(alpha = 0.8f), Color(0xFF38BDF8).copy(alpha = 0.85f)),
            ),
        modifier = modifier,
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .drawBehind {
                    val stroke = Stroke(1.dp.toPx(), cap = StrokeCap.Round)
                    val r1 = 9.dp.toPx()
                    val r2 = 13.dp.toPx()
                    drawArc(
                        Color(0xFF38BDF8).copy(alpha = 0.48f),
                        95f,
                        80f,
                        false,
                        Offset(size.width - r1, -r1),
                        Size(
                            r1 * 2f,
                            r1 * 2f,
                        ),
                        style = stroke,
                    )
                    drawArc(
                        Color(0xFF38BDF8).copy(alpha = 0.26f),
                        95f,
                        80f,
                        false,
                        Offset(size.width - r2, -r2),
                        Size(
                            r2 * 2f,
                            r2 * 2f,
                        ),
                        style = stroke,
                    )
                }.padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(DolbyDoubleD, null, tint = Color(0xFF7DD3FC), modifier = Modifier.width(14.dp).height(10.dp))
                Column(verticalArrangement = Arrangement.Center) {
                    EmblemText(
                        "DOLBY",
                        Color(0xFFBAE6FD),
                        sizeSp = 5.5f,
                        lineHeightSp = 6f,
                        weight = FontWeight.Bold,
                        spacingSp = 0.6f,
                    )
                    EmblemText(
                        "ATMOS",
                        Color(0xFF38BDF8),
                        sizeSp = 7.5f,
                        lineHeightSp = 8f,
                        weight = FontWeight.Black,
                        spacingSp = 0.5f,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmblemDolbySolidBlock(
    base: Color,
    border: Color,
    blockColors: List<Color>,
    label: String,
    labelColor: Color,
    modifier: Modifier,
) {
    EmblemPlate(base = base, border = border, modifier = modifier) {
        Box(
            Modifier.fillMaxHeight().background(Brush.verticalGradient(blockColors)).padding(horizontal = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(DolbyDoubleD, null, tint = Color.White, modifier = Modifier.width(13.dp).height(9.5.dp))
        }
        EmblemText(
            label,
            labelColor,
            sizeSp = 8.5f,
            lineHeightSp = 10f,
            modifier = Modifier.padding(horizontal = 5.5.dp),
        )
    }
}

@Composable
private fun EmblemDolbyDigitalPlus(modifier: Modifier) {
    EmblemPlate(base = Color(0xFF0B1829), border = Color(0xFF0EA5E9).copy(alpha = 0.68f), modifier = modifier) {
        Box(
            Modifier
                .fillMaxHeight()
                .background(
                    Brush.verticalGradient(listOf(Color(0xFF0EA5E9), Color(0xFF0284C7))),
                ).padding(horizontal = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(DolbyDoubleD, null, tint = Color.White, modifier = Modifier.width(13.dp).height(9.5.dp))
        }
        Column(Modifier.padding(horizontal = 5.5.dp), verticalArrangement = Arrangement.Center) {
            EmblemText(
                "DIGITAL",
                Color(0xFFBAE6FD),
                sizeSp = 5.5f,
                lineHeightSp = 6f,
                weight = FontWeight.Bold,
                spacingSp = 0.4f,
            )
            EmblemText(
                "PLUS",
                Color(0xFF38BDF8),
                sizeSp = 7.5f,
                lineHeightSp = 8f,
                weight = FontWeight.Black,
                spacingSp = 0.5f,
            )
        }
    }
}

@Composable
private fun EmblemDtsX(modifier: Modifier) {
    EmblemPlate(
        base = Color(0xFF1A100D),
        border = Color(0xFFF97316).copy(alpha = 0.72f),
        bottomAccent = Brush.horizontalGradient(listOf(Color(0xFFF97316), Color(0xFFEF4444))),
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EmblemText(
                "dts",
                Color.White,
                sizeSp = 10.5f,
                lineHeightSp = 11.5f,
                weight = FontWeight.Black,
                spacingSp = -0.4f,
                italic = true,
            )
            EmblemText(
                ":",
                Color(0xFFF97316),
                sizeSp = 10f,
                lineHeightSp = 11f,
                weight = FontWeight.Black,
                spacingSp = 0f,
            )
            Canvas(Modifier.size(9.dp)) {
                val pad = size.width * 0.14f
                val stroke = 1.7.dp.toPx()
                drawLine(
                    Brush.linearGradient(listOf(Color(0xFFFDBA74), Color(0xFFEF4444))),
                    Offset(pad, pad),
                    Offset(
                        size.width - pad,
                        size.height - pad,
                    ),
                    stroke,
                    StrokeCap.Round,
                )
                drawLine(
                    Brush.linearGradient(listOf(Color(0xFFEF4444), Color(0xFFFDBA74))),
                    Offset(size.width - pad, pad),
                    Offset(
                        pad,
                        size.height - pad,
                    ),
                    stroke,
                    StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun EmblemFlac(modifier: Modifier) {
    EmblemPlate(
        base = Color(0xFF141208),
        border =
            Brush.horizontalGradient(
                listOf(Color(0xFFFDE047).copy(alpha = 0.8f), Color(0xFFCA8A04).copy(alpha = 0.65f)),
            ),
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 5.5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(width = 11.dp, height = 10.dp)) {
                val heights = floatArrayOf(0.45f, 0.92f, 0.65f, 0.80f)
                val barW = size.width / 6.4f
                val gap = (size.width - barW * 4f) / 3f
                val barBrush = Brush.verticalGradient(listOf(Color(0xFFFDE047), Color(0xFFCA8A04)))
                heights.forEachIndexed { i, fraction ->
                    val h = size.height * fraction
                    drawRoundRect(
                        barBrush,
                        Offset(i * (barW + gap), size.height - h),
                        Size(barW, h),
                        CornerRadius(1f, 1f),
                    )
                }
            }
            EmblemText(
                "FLAC",
                Color(0xFFFDE047),
                sizeSp = 9f,
                lineHeightSp = 10.5f,
                weight = FontWeight.Black,
                spacingSp = 0.3f,
            )
        }
    }
}

@Composable
private fun EmblemAac(modifier: Modifier) {
    EmblemPlate(base = Color(0xFF171522), border = Color(0xFFA78BFA).copy(alpha = 0.55f), modifier = modifier) {
        Row(
            Modifier.padding(horizontal = 5.5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(width = 12.dp, height = 10.dp)) {
                val midY = size.height * 0.5f
                val path =
                    Path().apply {
                        moveTo(0f, midY)
                        cubicTo(
                            size.width * 0.22f,
                            size.height * 0.05f,
                            size.width * 0.34f,
                            size.height * 0.05f,
                            size.width * 0.50f,
                            midY,
                        )
                        cubicTo(
                            size.width * 0.66f,
                            size.height * 0.95f,
                            size.width * 0.78f,
                            size.height * 0.95f,
                            size.width,
                            midY,
                        )
                    }
                drawPath(path, Color(0xFFC4B5FD), style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round))
            }
            EmblemText("AAC", Color(0xFFE2E8F0), sizeSp = 9f, lineHeightSp = 10.5f, spacingSp = 0.3f)
        }
    }
}

@Composable
private fun EmblemSurroundChannels(
    is71: Boolean,
    modifier: Modifier,
) {
    val dotColor = if (is71) Color(0xFF38BDF8) else Color(0xFF94A3B8)
    EmblemPlate(
        base = if (is71) Color(0xFF0D1924) else Color(0xFF121923),
        border = dotColor.copy(alpha = 0.62f),
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 5.5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(11.dp)) {
                val r = 1.15.dp.toPx()
                val w = size.width
                val h = size.height
                val speakers =
                    if (is71) {
                        listOf(
                            Offset(w * 0.16f, h * 0.16f),
                            Offset(w * 0.50f, h * 0.12f),
                            Offset(w * 0.84f, h * 0.16f),
                            Offset(w * 0.12f, h * 0.52f),
                            Offset(w * 0.88f, h * 0.52f),
                            Offset(w * 0.20f, h * 0.86f),
                            Offset(w * 0.80f, h * 0.86f),
                        )
                    } else {
                        listOf(
                            Offset(w * 0.16f, h * 0.18f),
                            Offset(w * 0.50f, h * 0.14f),
                            Offset(w * 0.84f, h * 0.18f),
                            Offset(w * 0.18f, h * 0.84f),
                            Offset(w * 0.82f, h * 0.84f),
                        )
                    }
                speakers.forEach { drawCircle(dotColor, r, it) }
                val sub = 2.4.dp.toPx()
                drawRoundRect(
                    dotColor.copy(alpha = 0.88f),
                    Offset((w - sub) * 0.5f, (h - sub) * 0.5f),
                    Size(sub, sub),
                    CornerRadius(0.6.dp.toPx()),
                )
            }
            EmblemText(
                if (is71) "7.1" else "5.1",
                if (is71) Color(0xFF7DD3FC) else Color(0xFFCBD5E1),
                weight = FontWeight.Black,
                spacingSp = 0f,
            )
        }
    }
}

@Composable
private fun EmblemFps60(modifier: Modifier) {
    EmblemPlate(base = Color(0xFF1A1410), border = Color(0xFFFB923C).copy(alpha = 0.68f), modifier = modifier) {
        Row(
            Modifier.padding(horizontal = 5.5.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(9.dp)) {
                val stroke = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val p1 =
                    Path().apply {
                        moveTo(size.width * 0.12f, size.height * 0.18f)
                        lineTo(size.width * 0.44f, size.height * 0.50f)
                        lineTo(size.width * 0.12f, size.height * 0.82f)
                    }
                val p2 =
                    Path().apply {
                        moveTo(size.width * 0.54f, size.height * 0.18f)
                        lineTo(size.width * 0.86f, size.height * 0.50f)
                        lineTo(size.width * 0.54f, size.height * 0.82f)
                    }
                drawPath(p1, Color(0xFFFB923C).copy(alpha = 0.65f), style = stroke)
                drawPath(p2, Color(0xFFFB923C), style = stroke)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(1.5.dp), verticalAlignment = Alignment.Bottom) {
                EmblemText("60", Color.White, weight = FontWeight.Black, spacingSp = 0f)
                EmblemText(
                    "FPS",
                    Color(0xFFFB923C),
                    sizeSp = 7f,
                    lineHeightSp = 8.5f,
                    spacingSp = 0.1f,
                    modifier = Modifier.padding(bottom = 0.5.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------- External badge pack renderers

@Composable
private fun ExternalImageSpecBadge(
    badge: ResolvedSpecBadge.ExternalImage,
    tint: Color,
    fallbackStyle: BuiltInBadgeStyle,
) {
    var loadFailed by remember(badge.imageUrl) { mutableStateOf(false) }
    if (loadFailed) {
        val fallback = badge.fallbackBadge
        if (fallback != null) {
            MediaSpecBadgeIcon(badge = fallback, tint = tint, style = fallbackStyle)
        } else {
            ExternalTextSpecBadge(
                badge =
                    ResolvedSpecBadge.ExternalText(
                        id = badge.id,
                        name = badge.name,
                        tagColorHex = badge.tagColorHex,
                        borderColorHex = badge.borderColorHex,
                        textColorHex = badge.textColorHex,
                        tagStyle = badge.tagStyle,
                    ),
                tint = tint,
            )
        }
        return
    }

    val styleLower = badge.tagStyle.trim().lowercase()
    val tagColor = remember(badge.tagColorHex) { parseBadgeHexColor(badge.tagColorHex) }
    val borderColor = remember(badge.borderColorHex) { parseBadgeHexColor(badge.borderColorHex) }
    val fillColor = tagColor?.takeIf { styleLower != "bordered" && styleLower != "plain" && styleLower != "none" }
    val strokeColor = borderColor?.takeIf { styleLower != "filled" && styleLower != "plain" && styleLower != "none" }

    if (fillColor != null || strokeColor != null) {
        Box(
            modifier =
                Modifier
                    .height(SpecBadgeHeight)
                    .clip(AppShapes.micro)
                    .then(if (fillColor != null) Modifier.background(fillColor) else Modifier)
                    .then(
                        if (strokeColor !=
                            null
                        ) {
                            Modifier.border(Dimens.hairline, strokeColor, AppShapes.micro)
                        } else {
                            Modifier
                        },
                    ).padding(horizontal = 4.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = badge.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(SpecBadgeHeight - 4.dp).widthIn(min = 12.dp, max = 96.dp),
                onError = { loadFailed = true },
            )
        }
    } else {
        Box(Modifier.height(SpecBadgeHeight), contentAlignment = Alignment.Center) {
            AsyncImage(
                model = badge.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(SpecBadgeHeight).widthIn(min = 14.dp, max = 108.dp),
                onError = { loadFailed = true },
            )
        }
    }
}

@Composable
private fun ExternalTextSpecBadge(
    badge: ResolvedSpecBadge.ExternalText,
    tint: Color,
) {
    val density = LocalDensity.current
    val clampedDensity =
        if (density.fontScale > SPEC_BADGE_MAX_FONT_SCALE) {
            Density(density.density, SPEC_BADGE_MAX_FONT_SCALE)
        } else {
            density
        }
    val styleLower = badge.tagStyle.trim().lowercase()
    val tagColor = remember(badge.tagColorHex) { parseBadgeHexColor(badge.tagColorHex) }
    val borderColor = remember(badge.borderColorHex) { parseBadgeHexColor(badge.borderColorHex) }
    val textColor = remember(badge.textColorHex) { parseBadgeHexColor(badge.textColorHex) } ?: tint
    val fillColor = tagColor?.takeIf { styleLower != "bordered" && styleLower != "plain" && styleLower != "none" }
    val strokeColor = borderColor?.takeIf { styleLower != "filled" && styleLower != "plain" && styleLower != "none" }
    val effectiveBorder =
        when {
            strokeColor != null -> strokeColor
            fillColor == null -> tint.copy(alpha = 0.72f)
            else -> null
        }

    CompositionLocalProvider(LocalDensity provides clampedDensity) {
        Box(
            modifier =
                Modifier
                    .height(SpecBadgeHeight)
                    .clip(AppShapes.micro)
                    .then(if (fillColor != null) Modifier.background(fillColor) else Modifier)
                    .then(
                        if (effectiveBorder !=
                            null
                        ) {
                            Modifier.border(Dimens.hairline, effectiveBorder, AppShapes.micro)
                        } else {
                            Modifier
                        },
                    ).padding(horizontal = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            EmblemText(badge.name, textColor, sizeSp = 9f, lineHeightSp = 11f, weight = FontWeight.Bold, spacingSp = 0f)
        }
    }
}

private fun parseBadgeHexColor(raw: String): Color? {
    val hex = raw.trim().removePrefix("#")
    val parsed =
        when (hex.length) {
            6 -> hex.toLongOrNull(16)?.or(0xFF000000L)
            8 -> hex.toLongOrNull(16)
            else -> null
        } ?: return null
    val alpha = ((parsed ushr 24) and 0xFFL).toInt()
    if (alpha == 0) return null
    return Color(
        red = ((parsed ushr 16) and 0xFFL).toInt(),
        green = ((parsed ushr 8) and 0xFFL).toInt(),
        blue = (parsed and 0xFFL).toInt(),
        alpha = alpha,
    )
}

private fun MediaSpecBadge.accessibilityLabel(): String =
    when (this) {
        MediaSpecBadge.UHD_4K -> "4K 超高清"
        MediaSpecBadge.HD_1080P -> "1080P 全高清"
        MediaSpecBadge.HD_720P -> "720P 高清"
        MediaSpecBadge.SD -> "标清"
        MediaSpecBadge.DOLBY_VISION -> "杜比视界"
        MediaSpecBadge.HDR10_PLUS -> "HDR10+"
        MediaSpecBadge.HDR10 -> "HDR10"
        MediaSpecBadge.HLG -> "HLG"
        MediaSpecBadge.SDR -> "SDR"
        MediaSpecBadge.HEVC_H265 -> "H.265 HEVC"
        MediaSpecBadge.AVC_H264 -> "H.264 AVC"
        MediaSpecBadge.AV1 -> "AV1"
        MediaSpecBadge.VP9 -> "VP9"
        MediaSpecBadge.DOLBY_ATMOS -> "杜比全景声"
        MediaSpecBadge.DOLBY_TRUEHD -> "杜比 TrueHD"
        MediaSpecBadge.DOLBY_DIGITAL_PLUS -> "杜比数字+"
        MediaSpecBadge.DOLBY_DIGITAL -> "杜比数字"
        MediaSpecBadge.DTS_X -> "DTS:X"
        MediaSpecBadge.DTS_HD -> "DTS-HD"
        MediaSpecBadge.DTS -> "DTS"
        MediaSpecBadge.FLAC -> "FLAC 无损"
        MediaSpecBadge.AAC -> "AAC"
        MediaSpecBadge.CH_7_1 -> "7.1 声道"
        MediaSpecBadge.CH_5_1 -> "5.1 声道"
        MediaSpecBadge.BIT_10 -> "10-bit 色深"
        MediaSpecBadge.FPS_60 -> "60 帧"
    }
