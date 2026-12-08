package com.yfuse.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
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
import com.yfuse.core.model.ImportedBadgePack
import com.yfuse.core.model.MediaSpecBadge
import com.yfuse.core.model.ResolvedSpecBadge
import com.yfuse.core.model.toBadgeMatchInput
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * Active external badge pack (BetterFormatter / CapyPlayer Fusion Filters), or `null` when using
 * the built-in monochrome vector emblems.
 */
val LocalBadgePack = compositionLocalOf<ImportedBadgePack?> { null }

private val SpecBadgeHeight = 20.dp
private val SpecBadgeEdgeFade = 16.dp
private const val SPEC_BADGE_MAX_FONT_SCALE = 1.15f

/**
 * Monochrome cinema/AV specification emblem rendered purely in Compose vector & typography.
 *
 * Every badge shares a consistent [SpecBadgeHeight] baseline and vertical centering so mixed
 * resolution, HDR, codec, Dolby, DTS, and channel emblems sit cleanly on one optical rail
 * while adapting automatically to light and dark surfaces through [tint].
 */
@Composable
fun MediaSpecBadgeIcon(
    badge: MediaSpecBadge,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val clampedDensity =
        if (density.fontScale > SPEC_BADGE_MAX_FONT_SCALE) {
            Density(density.density, SPEC_BADGE_MAX_FONT_SCALE)
        } else {
            density
        }
    CompositionLocalProvider(LocalDensity provides clampedDensity) {
        Box(
            modifier = modifier.heightIn(min = SpecBadgeHeight),
            contentAlignment = Alignment.Center,
        ) {
            when (badge) {
                MediaSpecBadge.UHD_4K -> Resolution4kBadge(tint)
                MediaSpecBadge.HD_1080P -> ResolutionProgressiveBadge(digits = "1080", suffix = "P", tint = tint)
                MediaSpecBadge.HD_720P -> ResolutionProgressiveBadge(digits = "720", suffix = "P", tint = tint)
                MediaSpecBadge.SD -> FramedSingleLineBadge(label = "SD", tint = tint)

                MediaSpecBadge.HDR10_PLUS -> DynamicRangeUnderlineBadge(label = "HDR10+", tint = tint)
                MediaSpecBadge.HDR10 -> DynamicRangeUnderlineBadge(label = "HDR10", tint = tint)
                MediaSpecBadge.HLG -> DynamicRangeUnderlineBadge(label = "HLG", tint = tint)
                MediaSpecBadge.SDR -> DynamicRangeUnderlineBadge(label = "SDR", tint = tint)

                MediaSpecBadge.HEVC_H265 -> FramedStackedBadge(top = "H.265", bottom = "HEVC", tint = tint)
                MediaSpecBadge.AVC_H264 -> FramedStackedBadge(top = "H.264", bottom = "AVC", tint = tint)
                MediaSpecBadge.AV1 -> FramedSingleLineBadge(label = "AV1", tint = tint)
                MediaSpecBadge.VP9 -> FramedSingleLineBadge(label = "VP9", tint = tint)

                MediaSpecBadge.DOLBY_VISION -> DolbySpecLockup(top = "DOLBY", bottom = "VISION", tint = tint)
                MediaSpecBadge.DOLBY_ATMOS -> DolbySpecLockup(top = "DOLBY", bottom = "ATMOS", tint = tint)
                MediaSpecBadge.DOLBY_TRUEHD -> DolbySpecLockup(top = "DOLBY", bottom = "TRUEHD", tint = tint)
                MediaSpecBadge.DOLBY_DIGITAL_PLUS -> DolbySpecLockup(top = "DIGITAL", bottom = "PLUS", tint = tint)
                MediaSpecBadge.DOLBY_DIGITAL -> DolbySpecLockup(top = "DOLBY", bottom = "DIGITAL", tint = tint)

                MediaSpecBadge.DTS_X -> DtsXBadge(tint)
                MediaSpecBadge.DTS_HD -> DtsHdBadge(tint)
                MediaSpecBadge.DTS -> DtsWordmarkBadge(tint)

                MediaSpecBadge.FLAC -> FramedSingleLineBadge(label = "FLAC", tint = tint)
                MediaSpecBadge.AAC -> FramedSingleLineBadge(label = "AAC", tint = tint)

                MediaSpecBadge.CH_7_1 -> ChannelBadge(label = "7.1", tint = tint)
                MediaSpecBadge.CH_5_1 -> ChannelBadge(label = "5.1", tint = tint)
                MediaSpecBadge.BIT_10 -> FramedSingleLineBadge(label = "10-BIT", tint = tint)
                MediaSpecBadge.FPS_60 -> FrameRateBadge(tint)
            }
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
 * carousels (such as source card rails) receive drag gestures unhindered. When content overflows,
 * it scrolls independently and paints transparent `DstIn` edge fades that blend naturally over
 * frosted glass, liquid glass, and dynamic artwork-tinted surfaces.
 */
@Composable
fun MediaSpecBadgeRow(
    badges: List<MediaSpecBadge>,
    tint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    rawHint: String = "",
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
                is ResolvedSpecBadge.BuiltIn -> MediaSpecBadgeIcon(badge = item.badge, tint = tint)
                is ResolvedSpecBadge.ExternalImage -> ExternalImageSpecBadge(badge = item, tint = tint)
                is ResolvedSpecBadge.ExternalText -> ExternalTextSpecBadge(badge = item, tint = tint)
            }
        }
    }
}

@Composable
private fun ExternalImageSpecBadge(
    badge: ResolvedSpecBadge.ExternalImage,
    tint: Color,
) {
    var loadFailed by remember(badge.imageUrl) { mutableStateOf(false) }
    if (loadFailed) {
        val fallback = badge.fallbackBadge
        if (fallback != null) {
            MediaSpecBadgeIcon(badge = fallback, tint = tint)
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
    val fillColor =
        tagColor?.takeIf { styleLower != "bordered" && styleLower != "plain" && styleLower != "none" }
    val strokeColor =
        borderColor?.takeIf { styleLower != "filled" && styleLower != "plain" && styleLower != "none" }
    val hasChrome = fillColor != null || strokeColor != null

    if (hasChrome) {
        Box(
            modifier =
                Modifier
                    .height(SpecBadgeHeight)
                    .clip(AppShapes.micro)
                    .then(if (fillColor != null) Modifier.background(fillColor) else Modifier)
                    .then(
                        if (strokeColor != null) {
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
        Box(
            modifier = Modifier.height(SpecBadgeHeight),
            contentAlignment = Alignment.Center,
        ) {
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
    val fillColor =
        tagColor?.takeIf { styleLower != "bordered" && styleLower != "plain" && styleLower != "none" }
    val strokeColor =
        borderColor?.takeIf { styleLower != "filled" && styleLower != "plain" && styleLower != "none" }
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
                        if (effectiveBorder != null) {
                            Modifier.border(Dimens.hairline, effectiveBorder, AppShapes.micro)
                        } else {
                            Modifier
                        },
                    ).padding(horizontal = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = badge.name,
                style =
                    AppTypography.caption.strong.copy(
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                color = textColor,
                maxLines = 1,
            )
        }
    }
}

/**
 * Parses Fusion Filters / BetterFormatter `#RRGGBB` or `#AARRGGBB` hex colors.
 * Returns `null` for blank, malformed, or fully transparent (`alpha == 0`) values.
 */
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
    val red = ((parsed ushr 16) and 0xFFL).toInt()
    val green = ((parsed ushr 8) and 0xFFL).toInt()
    val blue = (parsed and 0xFFL).toInt()
    return Color(red = red, green = green, blue = blue, alpha = alpha)
}

@Composable
private fun Resolution4kBadge(tint: Color) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "4K",
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 11.5.sp,
                    lineHeight = 11.5.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.2).sp,
                ),
            color = tint,
            maxLines = 1,
        )
        Text(
            text = "UHD",
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 6.sp,
                    lineHeight = 6.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                ),
            color = tint.copy(alpha = 0.82f),
            maxLines = 1,
        )
    }
}

@Composable
private fun ResolutionProgressiveBadge(
    digits: String,
    suffix: String,
    tint: Color,
) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            text = digits,
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 11.5.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.3).sp,
                ),
            color = tint,
            maxLines = 1,
        )
        Text(
            text = suffix,
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 8.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                ),
            color = tint.copy(alpha = 0.86f),
            maxLines = 1,
            modifier = Modifier.padding(bottom = 0.5.dp),
        )
    }
}

@Composable
private fun DynamicRangeUnderlineBadge(
    label: String,
    tint: Color,
) {
    Box(
        modifier =
            Modifier
                .drawBehind {
                    val strokePx = 1.5.dp.toPx()
                    val y = size.height - strokePx * 0.6f
                    drawLine(
                        color = tint.copy(alpha = 0.82f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round,
                    )
                }.padding(horizontal = 1.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 10.5.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.2.sp,
                ),
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun FramedStackedBadge(
    top: String,
    bottom: String,
    tint: Color,
) {
    Column(
        modifier =
            Modifier
                .height(SpecBadgeHeight)
                .border(Dimens.hairline, tint.copy(alpha = 0.72f), AppShapes.micro)
                .padding(horizontal = 4.5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = top,
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 7.5.sp,
                    lineHeight = 8.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.1.sp,
                ),
            color = tint,
            maxLines = 1,
        )
        Text(
            text = bottom,
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 6.5.sp,
                    lineHeight = 7.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.3.sp,
                ),
            color = tint.copy(alpha = 0.84f),
            maxLines = 1,
        )
    }
}

@Composable
private fun FramedSingleLineBadge(
    label: String,
    tint: Color,
) {
    Box(
        modifier =
            Modifier
                .height(SpecBadgeHeight - 2.dp)
                .border(Dimens.hairline, tint.copy(alpha = 0.72f), AppShapes.micro)
                .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 9.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.2.sp,
                ),
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun DolbySpecLockup(
    top: String,
    bottom: String,
    tint: Color,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            DolbyDoubleD,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.width(15.dp).height(11.dp),
        )
        Column(verticalArrangement = Arrangement.Center) {
            Text(
                text = top,
                style =
                    AppTypography.caption.strong.copy(
                        fontSize = 6.5.sp,
                        lineHeight = 7.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                    ),
                color = tint.copy(alpha = 0.84f),
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = bottom,
                style =
                    AppTypography.caption.strong.copy(
                        fontSize = 8.sp,
                        lineHeight = 8.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.4.sp,
                    ),
                color = tint,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun DtsWordmarkBadge(tint: Color) {
    Text(
        text = "dts",
        style =
            AppTypography.caption.strong.copy(
                fontSize = 12.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.Black,
                fontStyle = FontStyle.Italic,
                letterSpacing = (-0.4).sp,
            ),
        color = tint,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun DtsXBadge(tint: Color) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(1.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DtsWordmarkBadge(tint)
        Text(
            text = ":X",
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 11.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.2).sp,
                ),
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun DtsHdBadge(tint: Color) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DtsWordmarkBadge(tint)
        Box(
            modifier =
                Modifier
                    .border(Dimens.hairline, tint.copy(alpha = 0.78f), AppShapes.track)
                    .padding(horizontal = 3.dp, vertical = 1.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "HD",
                style =
                    AppTypography.caption.strong.copy(
                        fontSize = 7.5.sp,
                        lineHeight = 8.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.2.sp,
                    ),
                color = tint,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ChannelBadge(
    label: String,
    tint: Color,
) {
    Row(
        modifier =
            Modifier
                .height(SpecBadgeHeight - 2.dp)
                .border(Dimens.hairline, tint.copy(alpha = 0.72f), AppShapes.micro)
                .padding(horizontal = 4.5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 9.5.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                ),
            color = tint,
            maxLines = 1,
        )
        Text(
            text = "CH",
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 6.sp,
                    lineHeight = 7.sp,
                    fontWeight = FontWeight.Bold,
                ),
            color = tint.copy(alpha = 0.78f),
            maxLines = 1,
        )
    }
}

@Composable
private fun FrameRateBadge(tint: Color) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = "60",
            style =
                AppTypography.caption.strong.copy(
                    fontSize = 10.5.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                ),
            color = tint,
            maxLines = 1,
        )
        Text(
            text = "fps",
            style =
                AppTypography.caption.medium.copy(
                    fontSize = 7.5.sp,
                    lineHeight = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            color = tint.copy(alpha = 0.82f),
            maxLines = 1,
            modifier = Modifier.padding(bottom = 0.5.dp),
        )
    }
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
