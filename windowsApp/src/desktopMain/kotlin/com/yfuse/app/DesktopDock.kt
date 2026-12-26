package com.yfuse.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState

// The shared dock defines zero tilt for devices without a gravity sensor.
@Composable
internal actual fun rememberDockTiltX(enabled: Boolean): State<Float> = rememberUpdatedState(0f)
