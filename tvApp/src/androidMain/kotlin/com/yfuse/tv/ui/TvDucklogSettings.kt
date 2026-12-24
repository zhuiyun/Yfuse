package com.yfuse.tv.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.ducklog.DUCKLOG_SITE
import com.yfuse.core.ducklog.DucklogRepository
import kotlinx.coroutines.delay

internal const val DUCKLOG_ACTIVATION_URL = "$DUCKLOG_SITE/activate"

/** Encode the public ASCII URL at display resolution, with a full quiet zone and no device code. */
internal fun tvDucklogQrPixels(side: Int): IntArray {
    val matrix =
        QRCodeWriter().encode(
            DUCKLOG_ACTIVATION_URL,
            BarcodeFormat.QR_CODE,
            side,
            side,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
        )
    require(matrix.width == side && matrix.height == side)
    return IntArray(side * side) { index ->
        if (matrix[index % side, index / side]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
}

/** The QR opens the official activation page only. The TV keeps the device credential. */
@Composable
internal fun TvDucklogSettings(
    repository: DucklogRepository,
    focusMemory: TvUiFocusMemory,
    navigation: FocusRequester,
    onOpenAccount: () -> Unit,
) {
    val state by repository.state.collectAsState()
    val code = state.code
    val linked = state.link != null
    DisposableEffect(repository) {
        onDispose {
            if (repository.state.value.busy) repository.cancelPairing()
        }
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            state.username?.let { "Ducklog   @$it" } ?: "连接 Ducklog",
            color = TvOnSurface,
            fontSize = TvType.section,
            fontWeight = FontWeight.Bold,
        )
        if (code == null) {
            Text(
                when {
                    !state.signedIn -> "先登录这台电视的 Yfuse 账号，再用手机配对 Ducklog。"
                    linked -> "仅关联当前账号和家庭资料。播放时自动上报，收藏、想看和已看记录自动同步。"
                    state.busy -> "正在申请电视配对码…"
                    else -> "用手机授权后，自动同步当前资料的片单、可访问媒体服的收藏与稍后看、观看记录和续播进度。"
                },
                color = TvOnSurfaceMuted,
                fontSize = TvType.body,
            )
        } else {
            val side = with(LocalDensity.current) { 132.dp.roundToPx().coerceAtLeast(96) }
            val qr =
                remember(side) {
                    Bitmap.createBitmap(tvDucklogQrPixels(side), side, side, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
            var seconds by remember(code) { mutableLongStateOf(0L) }
            LaunchedEffect(state.codeExpiresAt) {
                do {
                    seconds = ((state.codeExpiresAt - System.currentTimeMillis() + 999L) / 1_000L).coerceAtLeast(0L)
                    delay(1_000L)
                } while (seconds > 0L)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Image(
                    qr,
                    contentDescription = "用手机打开 Ducklog 设备授权页",
                    modifier = Modifier.size(148.dp).background(Color.White, AppShapes.control).padding(8.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("用手机扫码或打开下方网址，核对账号并输入配对码", color = TvOnSurface, fontSize = TvType.body)
                    Text(DUCKLOG_ACTIVATION_URL, color = TvOnSurfaceMuted, fontSize = TvType.caption)
                    Text(
                        code,
                        color = TvOnSurface,
                        fontSize = TvType.display,
                        letterSpacing = 4.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "剩余 ${seconds / 60} 分 ${seconds % 60} 秒，授权后自动连接",
                        color = TvOnSurfaceMuted,
                        fontSize = TvType.caption,
                    )
                }
            }
        }
        (state.syncProgress ?: state.message)?.let {
            Text(it, color = TvOnSurface, fontSize = TvType.body)
        }
        TvSettingRow(
            title =
                when {
                    !state.signedIn -> "登录 Yfuse"
                    linked -> "自动同步"
                    state.busy -> "取消配对"
                    else -> "获取电视配对码"
                },
            value = if (linked) (if (state.enabled) "已开启" else "已关闭") else "",
            stableId = "settings:ducklog:primary",
            focusScope = "settings:product:Ducklog",
            focusMemory = focusMemory,
            navigationRequester = navigation,
            icon = AppIcons.SettingsSync,
            onClick = {
                when {
                    !state.signedIn -> onOpenAccount()
                    linked -> repository.enable(!state.enabled)
                    state.busy -> repository.cancelPairing()
                    else -> repository.connect()
                }
            },
        )
        if (linked) {
            TvSettingRow(
                title = "断开本机授权",
                value = "",
                stableId = "settings:ducklog:unlink",
                focusScope = "settings:product:Ducklog",
                focusMemory = focusMemory,
                navigationRequester = navigation,
                icon = AppIcons.SettingsLink,
                onClick = repository::disconnect,
            )
        }
    }
}
