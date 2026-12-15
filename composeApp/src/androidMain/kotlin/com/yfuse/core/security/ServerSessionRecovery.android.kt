package com.yfuse.core.security

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.yfuse.core.data.AsyncServerSessionStartup
import com.yfuse.core.data.SessionStartupPhase
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.ThemeMode
import com.yfuse.core.designsystem.YfButton
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.designsystem.resolveDark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/** Application installs this before any account or server-dependent work starts. Main-thread owned. */
object ServerSessionRecovery {
    private var startup: AsyncServerSessionStartup? = null
    private var startupScope: CoroutineScope? = null

    fun initialize(
        restore: () -> Unit,
        startServices: () -> Unit,
    ): AsyncServerSessionStartup {
        startupScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        startupScope = scope
        val pending = AsyncServerSessionStartup(scope, restore, startServices, Dispatchers.IO)
        startup = pending
        pending.start()
        return pending
    }

    suspend fun awaitReady() {
        startup?.phase?.first { it == SessionStartupPhase.Ready }
    }

    /** Whether [awaitReady] would return at once: sessions restored, or no restore installed. */
    val isReady: Boolean
        get() = startup?.phase?.value?.let { it == SessionStartupPhase.Ready } ?: true

    fun showIfNeeded(activity: ComponentActivity): Boolean {
        // Restoring is an asynchronous warm-up, not a reason to block the app. In particular,
        // users who never signed in must be able to enter the local library while secure state is
        // being checked. Only an explicit retryable failure owns this fallback screen.
        val pending = startup ?: return false
        if (pending.phase.value == SessionStartupPhase.Restoring) {
            // Do not flash a recovery screen during a normal cold start. If the background read
            // later proves that secure storage is unavailable, recreate into the retry screen.
            activity.lifecycleScope.launch {
                pending.phase.first { it != SessionStartupPhase.Restoring }
                if (pending.phase.value == SessionStartupPhase.NeedsRetry && !activity.isFinishing) {
                    activity.recreate()
                }
            }
            return false
        }
        if (pending.phase.value != SessionStartupPhase.NeedsRetry) return false
        activity.setContent {
            val phase by pending.phase.collectAsState()
            val restoring = phase == SessionStartupPhase.Restoring
            val retryFocus = remember { FocusRequester() }
            LaunchedEffect(phase) {
                when (phase) {
                    SessionStartupPhase.Ready -> activity.recreate()
                    SessionStartupPhase.NeedsRetry -> retryFocus.requestFocus()
                    SessionStartupPhase.Restoring -> Unit
                }
            }
            val mode =
                remember {
                    runCatching {
                        GlobalContext
                            .get()
                            .get<ThemePreferences>()
                            .mode.value
                    }.getOrDefault(
                        ThemeMode.Dark,
                    )
                }
            YfuseTheme(dark = mode.resolveDark(isSystemInDarkTheme())) {
                Surface(Modifier.fillMaxSize(), color = LocalPalette.current.background) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("恢复登录信息", style = MaterialTheme.typography.headlineSmall)
                        Text("服务器和缓存均已保留。若暂时无法读取，请解锁设备后重试。")
                        if (restoring) {
                            CircularProgressIndicator()
                        } else {
                            YfButton("重试", onClick = pending::start, modifier = Modifier.focusRequester(retryFocus))
                        }
                    }
                }
            }
        }
        return true
    }
}
