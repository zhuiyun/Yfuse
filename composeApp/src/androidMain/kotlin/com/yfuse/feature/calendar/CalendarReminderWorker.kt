package com.yfuse.feature.calendar

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.russhwolf.settings.Settings
import com.yfuse.appEntryIntent
import com.yfuse.core.data.AiringCalendarRepository
import com.yfuse.core.data.CalendarFollowStore
import com.yfuse.core.data.CalendarReminderMode
import com.yfuse.core.data.FollowedSeries
import com.yfuse.core.data.broadcastEpochMillis
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.notification.setChosenAppIcon
import com.yfuse.core.util.currentEpochMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.GlobalContext
import java.util.concurrent.TimeUnit

private const val WORK_NAME = "yfuse.calendar.reminders.v1"
private const val IMMEDIATE_WORK_NAME = "yfuse.calendar.reminders.immediate.v1"
private const val NEXT_ALARM_ACTION = "com.yfuse.calendar.NEXT_REMINDER"
private const val NEXT_ALARM_REQUEST_CODE = 4104
private const val CHANNEL_ID = "airing_calendar"

internal fun calendarNotificationsAllowed(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) {
        return false
    }
    val manager = context.getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
}

internal fun openCalendarNotificationSettings(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    val channelBlocked =
        manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
    val action =
        if (channelBlocked) {
            android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
        } else {
            android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
        }
    val target = Intent(action).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
    if (channelBlocked) target.putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
    try {
        context.startActivity(target)
    } catch (_: android.content.ActivityNotFoundException) {
        context.startActivity(
            Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:${context.packageName}"),
            ),
        )
    }
}

fun scheduleCalendarReminderWork(context: Context) {
    scheduleCalendarReminderWork(context, GlobalContext.get().get<CalendarFollowStore>())
}

private val reminderScheduler = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

internal fun scheduleCalendarReminderWork(
    context: Context,
    follows: CalendarFollowStore,
    immediatePolicy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP,
): Job {
    val app = context.applicationContext
    return reminderScheduler.launch {
        // Read the scope under the profile lock, then wait outside it for YfuseApp's pending
        // preference writes. Otherwise a persisted job can outlive an uncommitted subscription.
        val scope = follows.scopeToken
        val saved = app.getSharedPreferences("yfuse", Context.MODE_PRIVATE).edit().commit()
        if (!saved) {
            AppLog.warning("calendar", "preferences_flush_failed", "Unable to flush reminder preferences")
        }
        follows.runWithReminderSubscriptions(scope) { subscriptions ->
            if (subscriptions.isEmpty()) {
                val workManager = WorkManager.getInstance(app)
                workManager.cancelUniqueWork(WORK_NAME)
                workManager.cancelUniqueWork(IMMEDIATE_WORK_NAME)
                scheduleNextCalendarAlarm(app, null)
            } else {
                enqueueCalendarReminderWork(app, immediatePolicy)
            }
        }
    }
}

private fun enqueueCalendarReminderWork(
    context: Context,
    immediatePolicy: ExistingWorkPolicy,
) {
    val request =
        PeriodicWorkRequest
            .Builder(CalendarReminderWorker::class.java, 15, TimeUnit.MINUTES)
            // Broadcast reminders can be evaluated from the verified on-device schedule
            // cache. Requiring a network hid notifications whenever the device was offline.
            .build()
    val workManager = WorkManager.getInstance(context)
    workManager.enqueueUniquePeriodicWork(
        WORK_NAME,
        ExistingPeriodicWorkPolicy.UPDATE,
        request,
    )
    // Populate caches and arm the nearest exact alarm immediately after app/process start.
    workManager.enqueueUniqueWork(
        IMMEDIATE_WORK_NAME,
        immediatePolicy,
        OneTimeWorkRequest.Builder(CalendarReminderWorker::class.java).build(),
    )
}

class CalendarReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val policy =
            when (intent.action) {
                NEXT_ALARM_ACTION -> ExistingWorkPolicy.REPLACE
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                -> ExistingWorkPolicy.KEEP
                else -> return
            }
        val follows = GlobalContext.get().get<CalendarFollowStore>()
        val pending = goAsync()
        scheduleCalendarReminderWork(context, follows, policy).invokeOnCompletion { pending?.finish() }
    }
}

private fun scheduleNextCalendarAlarm(
    context: Context,
    triggerAtEpochMs: Long?,
) {
    val manager = context.getSystemService(AlarmManager::class.java)
    val intent = Intent(context, CalendarReminderAlarmReceiver::class.java).setAction(NEXT_ALARM_ACTION)
    val pending =
        PendingIntent.getBroadcast(
            context,
            NEXT_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    if (triggerAtEpochMs == null) {
        manager.cancel(pending)
        return
    }
    if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
        try {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtEpochMs, pending)
            return
        } catch (_: SecurityException) {
            // Exact alarm access may be revoked between checking and scheduling.
        }
    }
    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtEpochMs, pending)
}

private const val BROADCAST_LATE_WINDOW_MS = 90 * 60_000L
private const val REMINDER_WORK_DEADLINE_MS = 30_000L

private fun availableSeenKey(
    tmdbId: Int,
    entry: com.yfuse.core.model.CalendarEntry,
): String =
    "calendar.reminder.available.seen.$tmdbId." +
        "${entry.episode.seasonNumber}.${entry.episode.episodeNumber}"

class CalendarReminderWorker(
    appContext: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(appContext, parameters) {
    override suspend fun doWork(): Result {
        val koin = runCatching { GlobalContext.get() }.getOrElse { return Result.retry() }
        val repository =
            runCatching { koin.get<AiringCalendarRepository>() }
                .getOrElse { return Result.retry() }
        val followStore = koin.get<CalendarFollowStore>()
        val scopeToken = followStore.scopeToken
        val settings = followStore.reminderSettings()
        if (scopeToken != followStore.scopeToken) return Result.success()
        if (followStore.notificationSubscriptions().isEmpty()) {
            followStore.runInScope(scopeToken) { scheduleNextCalendarAlarm(applicationContext, null) }
            return Result.success()
        }
        if (!calendarNotificationsAllowed(applicationContext)) {
            followStore.runInScope(scopeToken) { scheduleNextCalendarAlarm(applicationContext, null) }
            return Result.success()
        }
        val calendarResult =
            withTimeoutOrNull(REMINDER_WORK_DEADLINE_MS) {
                repository.followedCalendar(pastDays = 7, futureDays = 2)
            } ?: return Result.retry()
        val days = calendarResult.getOrElse { return Result.retry() }
        followStore.runWithReminderSubscriptions(scopeToken) { follows ->
            val now = currentEpochMillis()
            pruneReminderDedupKeys(settings, now)
            val nextWakeCandidates = mutableListOf<Long>()
            val followedByTmdb = follows.associateBy { it.tmdbId }
            repository.scheduleChanges().forEach { change ->
                val followed = followedByTmdb[change.tmdbId] ?: return@forEach
                applicationContext.notifyCalendarOnce(
                    settings = settings,
                    key = "schedule-change.${change.tmdbId}.${change.revision}.${change.message.hashCode()}",
                    title = "${change.title} 排期有调整",
                    text = change.displayMessage,
                    followed = followed,
                )
            }
            follows.forEach { followed ->
                val entries = days.flatMap { it.entries }.filter { it.episode.showTmdbId == followed.tmdbId }
                val available = entries.filter { it.status in setOf(LibraryStatus.Available, LibraryStatus.InProgress) }
                if (followed.reminderMode == CalendarReminderMode.WhenAvailable) {
                    val baselineKey = "calendar.reminder.available.baseline.${followed.tmdbId}"
                    val hasLookupFailure = entries.any { it.status == LibraryStatus.Unknown && it.dataIssue != null }
                    if (!settings.getBoolean(baselineKey, false)) {
                        // Do not record an empty baseline when library lookups failed; otherwise
                        // existing episodes will fire false notifications once servers recover.
                        if (available.isNotEmpty() || !hasLookupFailure) {
                            available.forEach { entry ->
                                settings.putBoolean(availableSeenKey(followed.tmdbId, entry), true)
                            }
                            settings.putBoolean(baselineKey, true)
                        }
                    } else {
                        val newlyAvailable =
                            available.filterNot { entry ->
                                settings.getBoolean(availableSeenKey(followed.tmdbId, entry), false)
                            }
                        if (newlyAvailable.isNotEmpty()) {
                            val coordinates =
                                newlyAvailable
                                    .joinToString("|") {
                                        "${it.episode.seasonNumber}:${it.episode.episodeNumber}"
                                    }
                            applicationContext.notifyCalendarOnce(
                                settings = settings,
                                key = "available.${followed.tmdbId}.${coordinates.hashCode()}",
                                title = "${followed.title} 已入库",
                                text = newlyAvailable.joinToString("、") { it.episode.episodeLabel },
                                followed = followed,
                            )
                            newlyAvailable.forEach { entry ->
                                settings.putBoolean(availableSeenKey(followed.tmdbId, entry), true)
                            }
                        }
                    }
                }
                if (followed.reminderMode in
                    setOf(CalendarReminderMode.AtBroadcast, CalendarReminderMode.BeforeAndAtBroadcast)
                ) {
                    entries.groupBy { it.episode.broadcastEpochMillis() }.forEach { (at, sameSlot) ->
                        if (at == null) return@forEach
                        val sample = sameSlot.first().episode
                        val delta = at - now
                        val beforeWindow = followed.remindBeforeMinutes * 60_000L
                        if (at > now) nextWakeCandidates += at
                        if (
                            followed.reminderMode == CalendarReminderMode.BeforeAndAtBroadcast &&
                            at - beforeWindow > now
                        ) {
                            nextWakeCandidates += at - beforeWindow
                        }
                        if (
                            followed.reminderMode == CalendarReminderMode.BeforeAndAtBroadcast &&
                            delta in 1L..beforeWindow
                        ) {
                            // The alarm fires by the converted instant, so the text reads the
                            // same clock: a 21:00 New York episode is announced for 09:00 here.
                            val localTime = localAirTimeAt(at, sample.airDate)?.time ?: return@forEach
                            applicationContext.notifyCalendarOnce(
                                settings,
                                "before.${followed.tmdbId}.$at." +
                                    sameSlot.joinToString("-") {
                                        "${it.episode.seasonNumber}e${it.episode.episodeNumber}"
                                    },
                                "${followed.title} 即将更新",
                                "${sameSlot.joinToString("、") { it.episode.episodeLabel }} · $localTime",
                                followed = followed,
                            )
                        }
                        if (delta in -BROADCAST_LATE_WINDOW_MS..0L) {
                            applicationContext.notifyCalendarOnce(
                                settings,
                                "air.${followed.tmdbId}.$at." +
                                    sameSlot.joinToString("-") {
                                        "${it.episode.seasonNumber}e${it.episode.episodeNumber}"
                                    },
                                "${followed.title} 已播出",
                                sameSlot.joinToString("、") { it.episode.episodeLabel },
                                followed = followed,
                            )
                        }
                    }
                }
            }
            scheduleNextCalendarAlarm(applicationContext, nextWakeCandidates.minOrNull())
        }
        return Result.success()
    }
}

internal fun Context.notifyCalendarOnce(
    settings: Settings,
    key: String,
    title: String,
    text: String,
    followed: FollowedSeries,
) {
    val settingKey = "calendar.reminder.sent.$key"
    if (settings.hasKey(settingKey) || !calendarNotificationsAllowed(this)) return
    val manager = applicationContext.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "追剧更新", NotificationManager.IMPORTANCE_DEFAULT),
    )
    // The entry alias rather than the launch intent, which names whichever launcher icon is
    // enabled right now: a reminder still unread when the user picks another icon would
    // otherwise open nothing.
    val launch =
        appEntryIntent(applicationContext).apply {
            followed.seriesItemId?.let {
                putExtra("calendar_series_item_id", it)
                putExtra("calendar_server_id", followed.serverId)
            }
        }
    val pending =
        PendingIntent.getActivity(
            applicationContext,
            key.hashCode(),
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    try {
        manager.notify(
            key.hashCode(),
            NotificationCompat
                .Builder(applicationContext, CHANNEL_ID)
                .setChosenAppIcon(applicationContext)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build(),
        )
    } catch (denied: SecurityException) {
        // Permission can be revoked between the initial check and the notification binder call.
        if (calendarNotificationsAllowed(this)) throw denied
        return
    }
    settings.putLong(settingKey, currentEpochMillis())
}
