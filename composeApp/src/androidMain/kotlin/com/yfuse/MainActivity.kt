package com.yfuse

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.arkivanov.decompose.retainedComponent
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.yfuse.app.AnimatedSplashApp
import com.yfuse.app.AppDependencies
import com.yfuse.app.RootComponent
import com.yfuse.app.isNightMode
import com.yfuse.app.launchWindowDarkMode
import com.yfuse.app.splashBackground
import com.yfuse.core.data.CalendarFollowStore
import com.yfuse.core.data.CalendarReminderMode
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.SearchHistory
import com.yfuse.core.data.ServerHealthMonitor
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.data.TmdbRepository
import com.yfuse.core.designsystem.LocalWindowPosture
import com.yfuse.core.designsystem.rememberAndroidWindowPosture
import com.yfuse.core.designsystem.resolveDark
import com.yfuse.core.designsystem.watchForAppIconSwitch
import com.yfuse.core.ducklog.DUCKLOG_CALLBACK
import com.yfuse.core.ducklog.DucklogRepository
import com.yfuse.core.logging.AppLog
import com.yfuse.core.offline.DownloadStatus
import com.yfuse.core.offline.OfflineMediaManager
import com.yfuse.core.performance.AppJankMonitor
import com.yfuse.core.performance.PageFrameRateOverlay
import com.yfuse.core.performance.preferHighRefreshRateForUi
import com.yfuse.core.security.ServerSessionRecovery
import com.yfuse.core.sync.ServerSyncManager
import com.yfuse.core.sync.WatchInvite
import com.yfuse.feature.calendar.LocalCalendarNotificationSettings
import com.yfuse.feature.calendar.calendarNotificationsAllowed
import com.yfuse.feature.calendar.openCalendarNotificationSettings
import com.yfuse.feature.calendar.scheduleCalendarReminderWork
import com.yfuse.feature.player.PlaybackSourcePreloader
import com.yfuse.feature.player.PlayerForegroundRegistry
import com.yfuse.update.AppUpdateManager
import com.yfuse.update.AppUpdateOverlay
import com.yfuse.update.LocalAppUpdateManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.Koin
import org.koin.core.context.GlobalContext

class MainActivity : ComponentActivity() {
    private lateinit var updateManager: AppUpdateManager
    private lateinit var serverHealthMonitor: ServerHealthMonitor
    private lateinit var serverSyncManager: ServerSyncManager
    private var playerVisibilityJob: Job? = null
    private var rootComponent: RootComponent? = null
    private var rootBackFallback: RootBackFallback? = null
    private var jankMonitor: AppJankMonitor? = null
    private var calendarNotificationPermissionRequested = false
    private val calendarNotifications = androidx.compose.runtime.mutableStateOf(false)
    private val openCalendarSettings: () -> Unit = { openCalendarNotificationSettings(this) }
    private var downloadNotificationPermissionRequested = false
    private var exitConfirmationUntil = 0L
    private var exitConfirmationToast: Toast? = null

    /** Whether [getIntent] has been acted on, here or by the instance this one replaces. */
    private var launchIntentHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A chosen launcher icon waits until the whole app has been left, which only a
        // process-wide view of the started activities can tell.
        watchForAppIconSwitch(application)
        // Reopened from Recents after Android killed the backgrounded process, or with the task
        // rebuilt from history, this activity is handed the intent that first launched it. The
        // widget tap, link or notification in it was acted on back then; acting on it again
        // restarted playback or reopened a sheet the user had long finished with.
        launchIntentHandled =
            savedInstanceState?.getBoolean(STATE_LAUNCH_INTENT_HANDLED) == true ||
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0

        // Register first so menus, details and the model back stack keep priority. Use the
        // same callback for both root gestures so the platform never has to switch mid-pair.
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    // A deep link can open a detail after this gesture started at the root.
                    if (rootComponent?.backNavigationState()?.enabled == true) return
                    val now = SystemClock.elapsedRealtime()
                    if (now < exitConfirmationUntil) {
                        resetExitConfirmation()
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !moveTaskToBack(false)) {
                            finishAfterTransition()
                        }
                        return
                    }
                    exitConfirmationUntil = now + EXIT_CONFIRMATION_WINDOW_MS
                    exitConfirmationToast?.cancel()
                    exitConfirmationToast =
                        Toast
                            .makeText(this@MainActivity, "再按一次返回键退出 Yfuse", Toast.LENGTH_SHORT)
                            .also(Toast::show)
                }
            },
        )
        preferHighRefreshRateForUi()
        enableEdgeToEdge()
        if (ServerSessionRecovery.showIfNeeded(this)) return

        // Keep the window on exactly the colour the first Compose frame will draw. With the
        // animated splash enabled that frame deliberately starts from the system resource theme
        // and eases towards the app theme. Repainting the window to the app theme here used to
        // produce a system -> app -> system -> app flash when those themes differed.
        val koin = GlobalContext.get()
        val themePreferences = koin.get<ThemePreferences>()
        val systemDark = resources.isNightMode()
        val appDark = themePreferences.mode.value.resolveDark(systemDark)
        val windowDark =
            launchWindowDarkMode(
                splashEnabled = themePreferences.splashAnimation.value,
                systemDark = systemDark,
                appDark = appDark,
            )
        window.setBackgroundDrawable(ColorDrawable(splashBackground(windowDark).toArgb()))

        // Application-scoped: a download started here has to survive this activity, so the
        // update check that starts one is triggered from the UI (see AppUpdateOverlay) rather
        // than from onCreate. It needs no saved session, so onResume can always reach it.
        updateManager = koin.get<AppUpdateManager>()

        if (ServerSessionRecovery.isReady) {
            showApp(koin, themePreferences)
        } else {
            // A cold start restores the saved sessions on a worker, a Keystore decrypt per token.
            // Everything showApp resolves depends on that registry, and resolving it here made this
            // thread wait on the restore behind Koin's lock - or run the decrypts itself when it
            // got there first. The window already shows the launch colour meanwhile.
            lifecycleScope.launch {
                ServerSessionRecovery.awaitReady()
                showApp(koin, themePreferences)
            }
        }
    }

    private fun showApp(
        koin: Koin,
        themePreferences: ThemePreferences,
    ) {
        serverHealthMonitor = koin.get()
        serverSyncManager = koin.get()
        val root =
            retainedComponent { ctx ->
                RootComponent(
                    componentContext = ctx,
                    storeFactory = koin.get<StoreFactory>(),
                    repo = koin.get<EmbyRepository>(),
                    tmdb = koin.get<TmdbRepository>(),
                    registry = koin.get<ServerRegistry>(),
                    themePreferences = themePreferences,
                    searchHistory = koin.get<SearchHistory>(),
                    syncManager = koin.get<ServerSyncManager>(),
                    dependencies =
                        AppDependencies(
                            calendarRepository = koin.get(),
                            calendarIdentityResolver = koin.get(),
                            calendarFollowStore = koin.get(),
                            tmdbHomeCache = koin.get(),
                            offlineMediaManager = koin.get(),
                            playbackTrackRequest = koin.get(),
                            serverSyncManager = koin.get(),
                            watchTogether = koin.get(),
                            watchTogetherPreferences = koin.get(),
                            inviteResolver = koin.get(),
                            playbackSourcePreloader = runCatching { koin.get<PlaybackSourcePreloader>() }.getOrNull(),
                            playbackReportingCoordinator = koin.get(),
                            playbackPreferences = koin.get(),
                            playbackFailoverRequest = koin.get(),
                            userAgentPreferences = koin.get(),
                            danmakuPreferences = koin.get(),
                            skipSegmentPreferences = koin.get(),
                            libraryCache = koin.get(),
                            lanDiscovery = koin.get(),
                            quickConnectGateway = koin.get(),
                            searchRequests = koin.get(),
                            account = koin.get(),
                            serverHealthMonitor = koin.get(),
                            serverActivity = koin.get(),
                            serverStats = koin.get(),
                            serverRegistry = koin.get(),
                        ),
                )
            }

        rootComponent = root
        if (rootBackFallback == null) rootBackFallback = RootBackFallback(this, root, ::resetExitConfirmation)
        calendarNotifications.value = calendarNotificationsAllowed(this)
        observeCalendarNotificationPermission(koin.get())
        observeDownloadNotificationPermission(koin.get())

        setContent {
            val posture = rememberAndroidWindowPosture(this)
            CompositionLocalProvider(
                LocalAppUpdateManager provides updateManager,
                LocalWindowPosture provides posture,
                LocalCalendarNotificationSettings provides
                    if (calendarNotifications.value) null else openCalendarSettings,
            ) {
                AnimatedSplashApp(root) {
                    AppUpdateOverlay(updateManager, root)
                    PageFrameRateOverlay()
                }
            }
        }
        jankMonitor =
            runCatching { AppJankMonitor(window) }
                .onFailure { error ->
                    AppLog.warning(
                        category = "performance.ui",
                        event = "jank_monitor_unavailable",
                        message = "JankStats could not attach to the main window",
                        throwable = error,
                    )
                }.getOrNull()

        // A cold start from a shared link arrives here rather than in onNewIntent.
        if (!launchIntentHandled) consumeIntent(intent)
        // Built after a deferred restore, the activity may already be started: onStart skipped
        // the foreground wiring then because none of this existed yet.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startForegroundWork()
    }

    /**
     * The first download this process starts asks for the notification permission it needs to
     * show progress. Downloads used to run silently on Android 13+ because only the calendar and
     * the player paths ever asked.
     */
    private fun observeDownloadNotificationPermission(offline: OfflineMediaManager) {
        if (Build.VERSION.SDK_INT < 33) return
        lifecycleScope.launch {
            offline.items
                .map { items -> items.any { it.status in ACTIVE_DOWNLOAD_STATUSES } }
                .distinctUntilChanged()
                .collect { downloading ->
                    if (
                        downloading &&
                        !downloadNotificationPermissionRequested &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        downloadNotificationPermissionRequested = true
                        requestPermissions(
                            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                            DOWNLOAD_NOTIFICATION_PERMISSION_REQUEST,
                        )
                    }
                }
        }
    }

    private fun observeCalendarNotificationPermission(follows: CalendarFollowStore) {
        lifecycleScope.launch {
            follows.followed
                .map { followed ->
                    followed
                        .filter {
                            it.trackingOrigin == com.yfuse.core.data.CalendarTrackingOrigin.Manual &&
                                it.reminderMode != CalendarReminderMode.Off
                        }.map { listOf(it.tmdbId.toString(), it.reminderMode.name, it.remindBeforeMinutes.toString()) }
                }.distinctUntilChanged()
                .collect { reminderConfiguration ->
                    scheduleCalendarReminderWork(this@MainActivity)
                    if (
                        Build.VERSION.SDK_INT >= 33 &&
                        reminderConfiguration.isNotEmpty() &&
                        !calendarNotificationPermissionRequested &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        calendarNotificationPermissionRequested = true
                        requestPermissions(
                            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                            CALENDAR_NOTIFICATION_PERMISSION_REQUEST,
                        )
                    }
                }
        }
    }

    /**
     * The activity is `singleTask`, so a link tapped while Yfuse is already running is
     * delivered here instead of creating a second instance — including while the player is
     * in the foreground on top of us.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (rootComponent == null) {
            // showApp has yet to run and will act on this one, even in an activity rebuilt from
            // Recents whose replayed launch intent it was going to skip.
            launchIntentHandled = false
            return
        }
        consumeIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_LAUNCH_INTENT_HANDLED, launchIntentHandled)
    }

    private fun consumeIntent(intent: Intent) {
        val uri = intent.dataString
        if (intent.action == Intent.ACTION_VIEW && uri?.startsWith("$DUCKLOG_CALLBACK?") == true) {
            intent.data = null
            launchIntentHandled = true
            GlobalContext.get().get<DucklogRepository>().handleCallback(uri)
            return
        }
        intent.getStringExtra("widget_search_query")?.takeIf { it.isNotBlank() }?.let { query ->
            rootComponent?.openSearch(query.take(300))
            intent.removeExtra("widget_search_query")
        }
        consumeInviteIntent(intent)
        consumeCalendarIntent(intent)
        consumeDownloadIntent(intent)
        consumeWidgetIntent(intent)
        launchIntentHandled = true
    }

    private companion object {
        const val EXIT_CONFIRMATION_WINDOW_MS = 2_000L
        const val STATE_LAUNCH_INTENT_HANDLED = "yfuse.launch_intent_handled"
        const val EXTRA_CALENDAR_SERVER_ID = "calendar_server_id"
        const val EXTRA_CALENDAR_SERIES_ITEM_ID = "calendar_series_item_id"
        const val CALENDAR_NOTIFICATION_PERMISSION_REQUEST = 4103
        const val DOWNLOAD_NOTIFICATION_PERMISSION_REQUEST = 4104
        val ACTIVE_DOWNLOAD_STATUSES =
            setOf(DownloadStatus.Queued, DownloadStatus.WaitingForWifi, DownloadStatus.Downloading)
    }

    private fun consumeWidgetIntent(intent: Intent?) {
        val action = intent?.getStringExtra("widget_action") ?: return
        // The launcher's 搜索 shortcut: the search tab with its field focused.
        if (action == "search") {
            rootComponent?.openSearch()
            intent.removeExtra("widget_action")
            return
        }
        if (action == "open") {
            rootComponent?.selectTab(com.yfuse.app.RootComponent.Tab.Home)
            listOf("widget_action", "widget_server", "widget_item", "widget_position").forEach(intent::removeExtra)
            return
        }
        val serverId = intent.getStringExtra("widget_server")
        val itemId = intent.getStringExtra("widget_item")
        // A removed account/old launcher PendingIntent must never reopen a different server.
        val exists =
            GlobalContext
                .get()
                .get<ServerRegistry>()
                .data.value.servers
                .any { it.id == serverId }
        if (exists && !itemId.isNullOrBlank()) {
            if (action ==
                "resume"
            ) {
                // Launcher updates can be delayed by Doze; re-read progress at the tap.
                val current =
                    serverId?.let { id ->
                        GlobalContext
                            .get()
                            .get<com.yfuse.core.sync.playback.PlaybackSyncStore>()
                            .statesForServer(id)
                            .filter { it.serverItemId == itemId }
                            .maxByOrNull { it.lastPlayedAtEpochMs }
                    }
                if (current?.played == true) {
                    rootComponent?.openCalendarTarget(serverId, itemId)
                } else {
                    rootComponent?.resumePlayback(
                        serverId,
                        itemId,
                        current?.positionMs ?: intent.getLongExtra("widget_position", 0L).coerceAtLeast(0L),
                    )
                }
            } else if (action == "follow" || action == "detail") {
                rootComponent?.openCalendarTarget(serverId, itemId)
            }
        }
        if (action == "resume" && (!exists || itemId.isNullOrBlank())) {
            rootComponent?.selectTab(com.yfuse.app.RootComponent.Tab.Browse)
        }
        listOf("widget_action", "widget_server", "widget_item", "widget_position").forEach(intent::removeExtra)
    }

    private fun consumeDownloadIntent(intent: Intent?) {
        val key = com.yfuse.core.offline.DownloadNotificationActions.EXTRA_OPEN_DOWNLOADS
        if (intent?.getBooleanExtra(key, false) == true) {
            rootComponent?.openDownloads()
            intent.removeExtra(key)
        }
    }

    private fun consumeCalendarIntent(intent: Intent?) {
        val itemId =
            intent
                ?.getStringExtra(EXTRA_CALENDAR_SERIES_ITEM_ID)
                ?.takeIf(String::isNotBlank)
                ?: return
        rootComponent?.openCalendarTarget(
            serverId = intent.getStringExtra(EXTRA_CALENDAR_SERVER_ID),
            itemId = itemId,
        )
        intent.removeExtra(EXTRA_CALENDAR_SERVER_ID)
        intent.removeExtra(EXTRA_CALENDAR_SERIES_ITEM_ID)
    }

    private fun consumeInviteIntent(intent: Intent?) {
        val data = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        val invite = WatchInvite.parse(data.toString()) ?: return
        rootComponent?.offerInvite(invite)
        // Clear the payload so a configuration change or a later resume doesn't re-offer an
        // invite the user already dealt with.
        intent.data = null
    }

    override fun onResume() {
        super.onResume()
        val allowed = calendarNotificationsAllowed(this)
        if (allowed && !calendarNotifications.value && rootComponent != null) {
            scheduleCalendarReminderWork(this, GlobalContext.get().get(), androidx.work.ExistingWorkPolicy.REPLACE)
        }
        calendarNotifications.value = allowed
        preferHighRefreshRateForUi()
        if (::updateManager.isInitialized) updateManager.resumeInstall()
    }

    override fun onStart() {
        super.onStart()
        if (!::serverHealthMonitor.isInitialized || !::serverSyncManager.isInitialized) return
        startForegroundWork()
    }

    private fun startForegroundWork() {
        jankMonitor?.start()
        // Background work follows the player as well as this activity. Entering picture-in-picture
        // restarts MainActivity underneath the PiP window, and claiming foreground there resumed
        // sixty-second health probes across every server and address plus library sync - over the
        // one connection the PiP window is still streaming on.
        //
        // The full-screen player also stops this activity while it covers it, so most starts are
        // the user closing the player - which is still flagged visible here, its onStop running
        // after ours. Publishing that before the foreground keeps the return from counting as the
        // app coming back, which re-probed every saved server, dead ones included, after each
        // playback. Only a start with no player on screen does.
        serverHealthMonitor.setPlayerVisible(PlayerForegroundRegistry.visible.value)
        serverHealthMonitor.setAppForeground(true)
        playerVisibilityJob?.cancel()
        playerVisibilityJob =
            lifecycleScope.launch {
                PlayerForegroundRegistry.visible.collect { playerVisible ->
                    serverHealthMonitor.setPlayerVisible(playerVisible)
                    serverSyncManager.setAppForeground(!playerVisible)
                }
            }
    }

    private fun resetExitConfirmation() {
        exitConfirmationUntil = 0L
        exitConfirmationToast?.cancel()
        exitConfirmationToast = null
    }

    override fun onStop() {
        resetExitConfirmation()
        jankMonitor?.stop()
        playerVisibilityJob?.cancel()
        playerVisibilityJob = null
        if (::serverHealthMonitor.isInitialized) serverHealthMonitor.setAppForeground(false)
        if (::serverSyncManager.isInitialized) serverSyncManager.setAppForeground(false)
        super.onStop()
    }
}

/**
 * Opens the app from outside it: notifications, the widget, launcher shortcuts, reminders.
 *
 * Names the `com.yfuse.AppEntry` alias rather than [MainActivity]. Choosing another launcher
 * icon disables MainActivity's own component, and an intent aimed at a disabled component
 * opens nothing; the alias is never disabled. It still reaches the running MainActivity
 * through onNewIntent, since an alias shares its target's instance and task.
 */
fun appEntryIntent(context: Context): Intent = Intent().setClassName(context, APP_ENTRY_ALIAS)

/** The `activity-alias` in the manifest that is never disabled. */
internal const val APP_ENTRY_ALIAS = "com.yfuse.AppEntry"
