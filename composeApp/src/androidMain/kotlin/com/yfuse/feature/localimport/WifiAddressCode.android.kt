package com.yfuse.feature.localimport

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.yfuse.feature.profile.qrBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Only the listening address goes into the QR code. Enter the pairing code separately.
@Composable
internal actual fun WifiAddressCode(address: String) {
    val bitmap by produceState<ImageBitmap?>(null, address) {
        value = null
        value = withContext(Dispatchers.Default) { runCatching { qrBitmap(address).asImageBitmap() }.getOrNull() }
    }
    bitmap?.let { Image(it, "扫描打开接收地址，仍需输入配对码", Modifier.size(132.dp)) }
}
