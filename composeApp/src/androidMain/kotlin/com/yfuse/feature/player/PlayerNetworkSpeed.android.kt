package com.yfuse.feature.player

import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** The cold flow establishes a fresh baseline every time the controls come back on screen. */
private val playerReceiveRate =
    flow<Long?> {
        emit(null)
        val uid = Process.myUid()
        var previousBytes = TrafficStats.getUidRxBytes(uid)
        var previousTime = SystemClock.elapsedRealtime()
        while (true) {
            delay(1_000L)
            val currentBytes = TrafficStats.getUidRxBytes(uid)
            val now = SystemClock.elapsedRealtime()
            emit(playerReceiveBytesPerSecond(previousBytes, currentBytes, now - previousTime))
            previousBytes = currentBytes
            previousTime = now
        }
    }.flowOn(Dispatchers.IO)

@Composable
internal actual fun rememberPlayerReceiveRate(): State<Long?> =
    playerReceiveRate.collectAsStateWithLifecycle(initialValue = null)
