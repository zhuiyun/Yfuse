package com.yfuse.core.designsystem

import android.app.UiModeManager
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun rememberIncreasedContrast(): Boolean {
    val highText = if (Build.VERSION.SDK_INT >= 36) rememberHighContrastText() else false
    val contrast = if (Build.VERSION.SDK_INT >= 34) rememberSystemContrast() else false
    return highText || contrast
}

@Composable
@RequiresApi(34)
private fun rememberSystemContrast(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(UiModeManager::class.java) } ?: return false
    var contrast by remember(manager) { mutableStateOf(manager.contrast) }
    DisposableEffect(manager, context) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        manager.addContrastChangeListener(context.mainExecutor, listener)
        contrast = manager.contrast
        onDispose { manager.removeContrastChangeListener(listener) }
    }
    return contrast >= 0.5f
}

@Composable
@RequiresApi(36)
private fun rememberHighContrastText(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) } ?: return false
    var highText by remember(manager) { mutableStateOf(manager.isHighContrastTextEnabled) }
    DisposableEffect(manager, context) {
        val listener = AccessibilityManager.HighContrastTextStateChangeListener { highText = it }
        manager.addHighContrastTextStateChangeListener(context.mainExecutor, listener)
        highText = manager.isHighContrastTextEnabled
        onDispose { manager.removeHighContrastTextStateChangeListener(listener) }
    }
    return highText
}
