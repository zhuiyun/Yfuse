package com.yfuse.core.designsystem

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yfuse.core.model.MediaSpecBadge
import com.yfuse.core.designsystem.ThemeIcon as Icon

@Composable
internal fun MonochromeSpecBadge(
    badge: MediaSpecBadge,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.heightIn(min = SpecBadgeHeight), contentAlignment = Alignment.Center) {
        when (badge) {
            MediaSpecBadge.UHD_4K -> Resolution4kBadge(tint)
            MediaSpecBadge.HD_1080P -> ResolutionProgressiveBadge("1080", "P", tint)
            MediaSpecBadge.HD_720P -> ResolutionProgressiveBadge("720", "P", tint)
            MediaSpecBadge.SD -> FramedSingleLineBadge("SD", tint)
            MediaSpecBadge.HDR10_PLUS -> DynamicRangeUnderlineBadge("HDR10+", tint)
            MediaSpecBadge.HDR10 -> DynamicRangeUnderlineBadge("HDR10", tint)
            MediaSpecBadge.HLG -> DynamicRangeUnderlineBadge("HLG", tint)
            MediaSpecBadge.SDR -> DynamicRangeUnderlineBadge("SDR", tint)
            MediaSpecBadge.HEVC_H265 -> FramedStackedBadge("H.265", "HEVC", tint)
            MediaSpecBadge.AVC_H264 -> FramedStackedBadge("H.264", "AVC", tint)
            MediaSpecBadge.AV1 -> FramedSingleLineBadge("AV1", tint)
            MediaSpecBadge.VP9 -> FramedSingleLineBadge("VP9", tint)
            MediaSpecBadge.DOLBY_VISION -> DolbySpecLockup("DOLBY", "VISION", tint)
            MediaSpecBadge.DOLBY_ATMOS -> DolbySpecLockup("DOLBY", "ATMOS", tint)
            MediaSpecBadge.DOLBY_TRUEHD -> DolbySpecLockup("DOLBY", "TRUEHD", tint)
            MediaSpecBadge.DOLBY_DIGITAL_PLUS -> DolbySpecLockup("DIGITAL", "PLUS", tint)
            MediaSpecBadge.DOLBY_DIGITAL -> DolbySpecLockup("DOLBY", "DIGITAL", tint)
            MediaSpecBadge.DTS_X -> DtsXBadge(tint)
            MediaSpecBadge.DTS_HD -> DtsHdBadge(tint)
            MediaSpecBadge.DTS -> DtsWordmarkBadge(tint)
            MediaSpecBadge.FLAC -> FramedSingleLineBadge("FLAC", tint)
            MediaSpecBadge.AAC -> FramedSingleLineBadge("AAC", tint)
            MediaSpecBadge.CH_7_1 -> ChannelBadge("7.1", tint)
            MediaSpecBadge.CH_5_1 -> ChannelBadge("5.1", tint)
            MediaSpecBadge.BIT_10 -> FramedSingleLineBadge("10-BIT", tint)
            MediaSpecBadge.FPS_60 -> FrameRateBadge(tint)
        }
    }
}

@Composable
private fun Resolution4kBadge(tint: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        EmblemText("4K", tint, sizeSp = 11.5f, lineHeightSp = 11.5f, weight = FontWeight.Black, spacingSp = -0.2f)
        EmblemText(
            "UHD",
            tint.copy(alpha = 0.82f),
            sizeSp = 6f,
            lineHeightSp = 6.5f,
            weight = FontWeight.Bold,
            spacingSp = 0.8f,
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
        EmblemText(digits, tint, sizeSp = 11.5f, lineHeightSp = 13f, weight = FontWeight.Black, spacingSp = -0.3f)
        EmblemText(
            suffix,
            tint.copy(alpha = 0.86f),
            sizeSp = 8f,
            lineHeightSp = 10f,
            spacingSp = 0f,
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
                    drawLine(tint.copy(alpha = 0.82f), Offset(0f, y), Offset(size.width, y), strokePx, StrokeCap.Round)
                }.padding(horizontal = 1.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        EmblemText(label, tint, sizeSp = 10.5f, lineHeightSp = 12f)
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
                .height(SpecBadgeHeight - 2.dp)
                .border(Dimens.hairline, tint.copy(alpha = 0.72f), AppShapes.micro)
                .padding(horizontal = 4.5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        EmblemText(top, tint, sizeSp = 7.5f, lineHeightSp = 8f, spacingSp = 0.1f)
        EmblemText(
            bottom,
            tint.copy(alpha = 0.84f),
            sizeSp = 6.5f,
            lineHeightSp = 7f,
            weight = FontWeight.Bold,
            spacingSp = 0.3f,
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
                .height(SpecBadgeHeight - 3.dp)
                .border(Dimens.hairline, tint.copy(alpha = 0.72f), AppShapes.micro)
                .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        EmblemText(label, tint, sizeSp = 9f, lineHeightSp = 10f)
    }
}

@Composable
private fun DolbySpecLockup(
    top: String,
    bottom: String,
    tint: Color,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(DolbyDoubleD, null, tint = tint, modifier = Modifier.width(15.dp).height(11.dp))
        Column(verticalArrangement = Arrangement.Center) {
            EmblemText(
                top,
                tint.copy(alpha = 0.84f),
                sizeSp = 6.5f,
                lineHeightSp = 7f,
                weight = FontWeight.Bold,
                spacingSp = 0.5f,
            )
            EmblemText(bottom, tint, sizeSp = 8f, lineHeightSp = 8.5f, spacingSp = 0.4f)
        }
    }
}

@Composable
private fun DtsWordmarkBadge(tint: Color) {
    EmblemText(
        "dts",
        tint,
        sizeSp = 12f,
        lineHeightSp = 13f,
        weight = FontWeight.Black,
        spacingSp = -0.4f,
        italic = true,
    )
}

@Composable
private fun DtsXBadge(tint: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(1.5.dp), verticalAlignment = Alignment.CenterVertically) {
        DtsWordmarkBadge(tint)
        EmblemText(":X", tint, sizeSp = 11f, lineHeightSp = 12f, weight = FontWeight.Black, spacingSp = -0.2f)
    }
}

@Composable
private fun DtsHdBadge(tint: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.5.dp), verticalAlignment = Alignment.CenterVertically) {
        DtsWordmarkBadge(tint)
        Box(
            Modifier
                .border(
                    Dimens.hairline,
                    tint.copy(alpha = 0.78f),
                    AppShapes.track,
                ).padding(horizontal = 3.dp, vertical = 1.dp),
            contentAlignment = Alignment.Center,
        ) {
            EmblemText("HD", tint, sizeSp = 7.5f, lineHeightSp = 8f)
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
                .height(SpecBadgeHeight - 3.dp)
                .border(Dimens.hairline, tint.copy(alpha = 0.72f), AppShapes.micro)
                .padding(horizontal = 4.5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmblemText(label, tint, sizeSp = 9.5f, lineHeightSp = 10f, spacingSp = 0f)
        EmblemText(
            "CH",
            tint.copy(alpha = 0.78f),
            sizeSp = 6f,
            lineHeightSp = 7f,
            weight = FontWeight.Bold,
            spacingSp = 0f,
        )
    }
}

@Composable
private fun FrameRateBadge(tint: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(1.dp), verticalAlignment = Alignment.Bottom) {
        EmblemText("60", tint, sizeSp = 10.5f, lineHeightSp = 12f, spacingSp = 0f)
        EmblemText(
            "fps",
            tint.copy(alpha = 0.82f),
            sizeSp = 7.5f,
            lineHeightSp = 9f,
            weight = FontWeight.SemiBold,
            spacingSp = 0f,
            modifier = Modifier.padding(bottom = 0.5.dp),
        )
    }
}
