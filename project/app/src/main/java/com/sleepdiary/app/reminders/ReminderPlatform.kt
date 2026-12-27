package com.sleepdiary.app.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.sleepdiary.app.MainActivity
import com.sleepdiary.app.data.DiaryRepository
import com.sleepdiary.app.data.local.RoomDiaryStore
import com.sleepdiary.app.data.local.SleepDiaryDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock

const val REMINDER_ALARM_ACTION = "com.sleepdiary.app.action.REMINDER_ALARM"
private const val EXTRA_KIND = "reminder_kind"
private const val EXTRA_KEY = "reminder_key"
private const val EXTRA_TRIGGER_AT = "reminder_trigger_at"
const val REMINDER_CHANNEL_ID = "sleep_diary_reminders"
const val REMINDER_CHANNEL_NAME = "睡眠日记提醒"
private const val REMINDER_NOTIFICATION_BASE_ID = 2200

/** AlarmManager adapter. Exact alarms are optional; absent grant falls back to inexact idle alarms. */
class AlarmReminderScheduler(private val context: Context) : ReminderAlarmPort {
    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)
    private val appContext = context.applicationContext

    override fun cancelAll() {
        ReminderKind.entries.forEach { kind ->
            val pi = PendingIntent.getBroadcast(
                appContext,
                requestCode(kind),
                fireIntent(kind),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }
    }

    override fun schedule(alarm: PlannedAlarm) {
        val pi = PendingIntent.getBroadcast(
            appContext,
            requestCode(alarm.kind),
            fireIntent(alarm.kind, alarm.occurrenceKey, alarm.triggerAtMs),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (canExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.triggerAtMs, pi)
                return
            } catch (_: SecurityException) {
                // Some OEMs still revoke at call time; fall through to the documented inexact path.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.triggerAtMs, pi)
    }

    fun canScheduleExactAlarms(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    fun canUseExactAlarmPermission(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private fun fireIntent(kind: ReminderKind, key: String? = null, triggerAtMs: Long = 0L): Intent =
        Intent(appContext, ReminderAlarmReceiver::class.java).setAction(REMINDER_ALARM_ACTION).apply {
            putExtra(EXTRA_KIND, kind.name)
            if (key != null) {
                putExtra(EXTRA_KEY, key)
                putExtra(EXTRA_TRIGGER_AT, triggerAtMs)
            }
        }

    private fun requestCode(kind: ReminderKind): Int = 7300 + kind.ordinal
}

/**
 * Platform notification adapter. Titles/bodies are the neutral constants from ReminderPolicy and
 * are the only user-visible content. No field values, pain/medication/sleep details or names are
 * logged or embedded. Channel is DEFAULT importance and never bypasses DND or full-screen.
 */
class AndroidReminderNotifier(private val context: Context) : ReminderNotificationPort {
    private val appContext = context.applicationContext
    private val manager: NotificationManager = appContext.getSystemService(NotificationManager::class.java)

    init {
        val channel = NotificationChannel(
            REMINDER_CHANNEL_ID,
            REMINDER_CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "睡眠日记的本地记录提醒"
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(false)
        }
        manager.createNotificationChannel(channel)
    }

    override fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return manager.areNotificationsEnabled()
    }

    override fun post(notification: ReminderNotification) {
        if (!canPostNotifications()) return
        val launch = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            appContext,
            7400 + notification.kind.ordinal,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val built = Notification.Builder(appContext, REMINDER_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(notification.title)
            .setContentText(notification.body)
            .setStyle(Notification.BigTextStyle().bigText(notification.body))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        manager.notify(REMINDER_NOTIFICATION_BASE_ID + notification.kind.ordinal, built)
    }

    fun appNotificationsEnabled(): Boolean = manager.areNotificationsEnabled()
}

/** Alarm broadcast: read current DB/settings, recheck missing fields, consume once, replan. */
class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != REMINDER_ALARM_ACTION) return
        val kind = intent.getStringExtra(EXTRA_KIND)?.let { name ->
            ReminderKind.entries.firstOrNull { it.name == name }
        } ?: return
        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        val triggerAt = intent.getLongExtra(EXTRA_TRIGGER_AT, 0L)
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ReminderRuntime.onAlarm(context.applicationContext, kind, key, triggerAt)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * System events that invalidate alarm timing/permission: reboot, app update, manual/timezone clock
 * change, exact-alarm permission broadcast. Every event cancels all old app alarms and replans from
 * the injected contract clock and current DB facts; it never revives a consumed wake reminder.
 */
class ReminderSystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val supported = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
        if (intent.action !in supported) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ReminderRuntime.refresh(context.applicationContext)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/** Wires production adapters for process-wide entry points (receivers, Activity, ViewModel). */
object ReminderRuntime {
    private val gate = Mutex()

    data class ProcessComponents(
        val database: SleepDiaryDatabase,
        val repository: DiaryRepository,
        val settingsStore: ReminderSettingsStore,
        val coordinator: ReminderCoordinator,
    )

    @Volatile
    private var cached: ProcessComponents? = null

    fun components(context: Context): ProcessComponents =
        cached ?: synchronized(this) {
            cached ?: run {
                val appContext = context.applicationContext
                val database = SleepDiaryDatabase.getInstance(appContext)
                val repository = DiaryRepository(RoomDiaryStore(database), Clock.systemUTC())
                val store = ReminderSettingsStore(appContext)
                val coordinator = ReminderCoordinator(
                    repository = repository,
                    settingsPort = store,
                    alarmPort = AlarmReminderScheduler(appContext),
                    notificationPort = AndroidReminderNotifier(appContext),
                )
                ProcessComponents(database, repository, store, coordinator).also { cached = it }
            }
        }

    suspend fun refresh(context: Context) {
        gate.withLock {
            withContext(Dispatchers.IO) {
                components(context).coordinator.refresh()
            }
        }
    }

    suspend fun onAlarm(context: Context, kind: ReminderKind, key: String, triggerAtMs: Long) {
        gate.withLock {
            withContext(Dispatchers.IO) {
                components(context).coordinator.onAlarm(kind, key, triggerAtMs)
            }
        }
    }
}
