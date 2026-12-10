package com.yfuse.tv.ui

import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.yfuse.feature.extras.stopInlineTrailer

@Composable
internal fun rememberPowerSaveCheck(): () -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }
    }
}

internal fun stopTrailerPreview() = stopInlineTrailer()
