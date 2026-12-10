package com.yfuse.core2.android

import com.yfuse.core2.capability.YContainer
import com.yfuse.core2.capability.YHdrType
import com.yfuse.core2.capability.YVideoCodec
import com.yfuse.core2.quirk.YDeviceQuirkAction
import com.yfuse.core2.quirk.YDeviceQuirkDatabase
import com.yfuse.core2.quirk.YDeviceQuirkRule
import com.yfuse.core2.quirk.YTextMatch

/** Conservative built-in rules. Product/device lab results can append versioned rules here. */
internal fun androidCore2QuirkDatabase(): YDeviceQuirkDatabase =
    YDeviceQuirkDatabase(
        rules =
            listOf(
                YDeviceQuirkRule(
                    id = "oppo-plg110-api37-p7-conversion-dark",
                    manufacturer = YTextMatch.Exact("OPPO"),
                    model = YTextMatch.Exact("PLG110"),
                    minimumApi = 37,
                    maximumApi = 37,
                    decoder = YTextMatch.Exact("c2.dolby.decoder.hevc"),
                    container = YContainer.Matroska,
                    videoCodec = YVideoCodec.H265,
                    hdrType = YHdrType.DolbyVision,
                    dolbyVisionProfile = 7,
                    actions = setOf(YDeviceQuirkAction.PreferHdr10ToConvertedProfile7),
                ),
                YDeviceQuirkRule(
                    id = "platform-software-c2-no-tunnel-v1",
                    decoder = YTextMatch.Prefix("c2.android."),
                    actions = setOf(YDeviceQuirkAction.DisableTunnel),
                ),
                YDeviceQuirkRule(
                    id = "platform-software-omx-no-tunnel-v1",
                    decoder = YTextMatch.Prefix("OMX.google."),
                    actions = setOf(YDeviceQuirkAction.DisableTunnel),
                ),
            ),
    )
