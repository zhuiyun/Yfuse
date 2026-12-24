package com.yfuse.tv.ui

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlin.test.Test
import kotlin.test.assertEquals

class TvDucklogPairingTest {
    @Test
    fun activationQrDecodesToOnlyTheOfficialPageAtDifferentDensities() {
        for (side in listOf(108, 126, 132, 148, 165, 198, 222, 240, 264, 296, 396, 444, 528, 592, 768)) {
            val source = RGBLuminanceSource(side, side, tvDucklogQrPixels(side))
            val scan =
                MultiFormatReader().decode(
                    BinaryBitmap(HybridBinarizer(source)),
                    mapOf(DecodeHintType.CHARACTER_SET to "UTF-8", DecodeHintType.TRY_HARDER to true),
                )
            assertEquals("https://ducklog.feifeiduck.cn/activate", scan.text, "QR size $side")
        }
    }
}
