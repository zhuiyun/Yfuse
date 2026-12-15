package com.yfuse.feature.calendar

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.russhwolf.settings.SharedPreferencesSettings
import com.yfuse.core.data.CalendarFollowStore
import com.yfuse.core.data.CalendarReminderMode
import com.yfuse.core.data.FollowedSeries
import com.yfuse.launchMainActivityForInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class CalendarReminderSchedulingInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val workManager get() = WorkManager.getInstance(context)
    private val periodicName = "yfuse.calendar.reminders.v1"
    private val immediateName = "yfuse.calendar.reminders.immediate.v1"

    @Test(timeout = 90_000L)
    fun empty_and_automatic_follows_cancel_stale_work_and_manual_reminders_restore_it() {
        val preferences = context.getSharedPreferences("calendar-scheduler-test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val follows = CalendarFollowStore(SharedPreferencesSettings(preferences))
        try {
            follows.follow(
                FollowedSeries(19_000_001, "Scheduler fixture", reminderMode = CalendarReminderMode.AtBroadcast),
            )
            scheduleCalendarReminderWork(context, follows)
            await("Enabled reminder has periodic work") { active(periodicName).isNotEmpty() }
            follows.unfollowAll()
            scheduleCalendarReminderWork(context, follows)
            await("Empty subscriptions remove existing work") { noReminderWork() }
            // The first fixture was explicitly dismissed; automatic discovery must
            // not restore it. Exercise enabling a different, newly discovered show.
            assertEquals(
                1,
                follows.autoFollowLibrarySeries(listOf(FollowedSeries(19_000_003, "Automatic fixture"))),
            )
            scheduleCalendarReminderWork(context, follows)
            await("Automatic discovery does not authorize reminders") { noReminderWork() }
            follows.setReminder(19_000_003, CalendarReminderMode.AtBroadcast)
            assertEquals(1, follows.notificationSubscriptions().size)
            scheduleCalendarReminderWork(context, follows)
            await("Explicit subscription restores work") { active(periodicName).size == 1 }
            follows.setReminder(19_000_003, CalendarReminderMode.Off)
            scheduleCalendarReminderWork(context, follows)
            await("Disabling the final reminder cancels work") { noReminderWork() }
        } finally {
            follows.unfollowAll()
            scheduleCalendarReminderWork(context, follows)
            preferences.edit().clear().commit()
        }
    }

    @Test(timeout = 90_000L)
    fun broadcastRescheduleRestoresPeriodicWorkAfterAnAlarmOrClockReset() {
        val follows = GlobalContext.get().get<CalendarFollowStore>()
        val previous = follows.followed.value
        try {
            follows.follow(FollowedSeries(19_000_005, "日历调度测试", reminderMode = CalendarReminderMode.AtBroadcast))
            for (action in listOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
            )) {
                workManager.cancelUniqueWork(periodicName).result.get(10, TimeUnit.SECONDS)
                CalendarReminderAlarmReceiver().onReceive(context, Intent(action))
                await("Rescheduled for $action") { active(periodicName).isNotEmpty() }
            }
        } finally {
            follows.replaceFromSync(previous).getOrThrow()
            scheduleCalendarReminderWork(context, follows)
        }
    }

    // Run twice with -e reminderPhase prepare / verify on an empty review emulator.
    // Between runs the host can stop the process or restart the virtual device.
    @Test(timeout = 90_000L)
    fun reminderPersistsAcrossStoreAndProcessRecreation() {
        val phase = InstrumentationRegistry.getArguments().getString("reminderPhase")
        val fixture = FollowedSeries(19_000_007, "提醒恢复验证", reminderMode = CalendarReminderMode.AtBroadcast)
        if (phase == null) {
            val prefs = context.getSharedPreferences("calendar-recreation-test", Context.MODE_PRIVATE)
            try {
                CalendarFollowStore(SharedPreferencesSettings(prefs)).follow(fixture)
                val reopened = CalendarFollowStore(SharedPreferencesSettings(prefs))
                assertEquals(listOf(fixture), reopened.notificationSubscriptions())
            } finally {
                prefs.edit().clear().commit()
            }
            return
        }
        check(
            context.packageName == "com.yfuse.review" &&
                android.os.Build.FINGERPRINT
                    .startsWith("google/sdk_gphone"),
        )
        val follows = GlobalContext.get().get<CalendarFollowStore>()
        if (phase == "prepare") {
            check(follows.followed.value.isEmpty())
            follows.follow(fixture)
            runBlocking { scheduleCalendarReminderWork(context, follows).join() }
            await("Initial reminder persisted") { active(periodicName).size == 1 }
            return
        }
        check(phase == "verify")
        try {
            assertEquals(listOf(fixture.tmdbId), follows.notificationSubscriptions().map { it.tmdbId })
            await("A single periodic reminder survived restart") { active(periodicName).size == 1 }
        } finally {
            follows.replaceFromSync(follows.followed.value.filterNot { it.tmdbId == fixture.tmdbId }).getOrThrow()
            runBlocking { scheduleCalendarReminderWork(context, follows).join() }
            await("Fixture work removed") { noReminderWork() }
        }
    }

    @Test(timeout = 30_000L)
    fun realNotificationIsDeduplicatedOrLeftPendingWhenBlocked() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val prefs = context.getSharedPreferences("calendar-delivery-test", Context.MODE_PRIVATE)
        val settings = SharedPreferencesSettings(prefs)
        val key = "air.19000006.delivery"
        val sent = "calendar.reminder.sent.$key"
        val id = key.hashCode()
        settings.remove(sent)
        manager.cancel(id)
        try {
            val allowed = calendarNotificationsAllowed(context)

            fun send(title: String) =
                context.notifyCalendarOnce(settings, key, title, "验证提醒送达与去重", FollowedSeries(19_000_006, "测试"))
            send("追剧提醒测试")
            if (allowed) {
                await("Real notification shown") { manager.activeNotifications.any { it.id == id } }
                val timestamp = settings.getLong(sent, 0L)
                assertTrue(timestamp > 0L)
                send("此条应被去重")
                assertEquals(timestamp, settings.getLong(sent, 0L))
                val shown = manager.activeNotifications.single { it.id == id }
                assertEquals("追剧提醒测试", shown.notification.extras.getString(android.app.Notification.EXTRA_TITLE))
            } else {
                assertTrue(!settings.hasKey(sent))
                assertTrue(manager.activeNotifications.none { it.id == id })
            }
        } finally {
            manager.cancel(id)
            settings.remove(sent)
        }
    }

    @Test(timeout = 90_000L)
    fun visible_activity_reacts_to_subscription_changes_on_every_supported_android_version() {
        val follows = GlobalContext.get().get<CalendarFollowStore>()
        val previous = follows.followed.value
        try {
            follows.unfollowAll()
            launchMainActivityForInput().use {
                await("No subscriptions leave no reminder jobs") { noReminderWork() }
                follows.follow(FollowedSeries(19_000_002, "Observer fixture"))
                follows.setReminder(19_000_002, CalendarReminderMode.AtBroadcast)
                await("Activity observer schedules the enabled reminder") { active(periodicName).isNotEmpty() }
                follows.unfollow(19_000_002)
                await("Activity observer cancels the removed reminder") { noReminderWork() }
            }
        } finally {
            follows.replaceFromSync(previous).getOrThrow()
            scheduleCalendarReminderWork(context, follows)
        }
    }

    private fun active(name: String): List<WorkInfo> =
        workManager.getWorkInfosForUniqueWork(name).get(5, TimeUnit.SECONDS).filterNot { it.state.isFinished }

    private fun noReminderWork(): Boolean = active(periodicName).isEmpty() && active(immediateName).isEmpty()

    private fun await(
        message: String,
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + 15_000L
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        assertTrue(message, condition())
    }
}
