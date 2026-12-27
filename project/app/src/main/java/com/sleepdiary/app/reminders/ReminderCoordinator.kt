package com.sleepdiary.app.reminders

import com.sleepdiary.app.data.DiaryRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Small injectable ports so scheduling/dedupe/cancel/re-plan can be tested on the JVM. */
interface ReminderSettingsPort {
    suspend fun currentSettings(): ReminderSettings
    suspend fun currentLedger(): ReminderLedger
    suspend fun consume(occurrenceKey: String)
}

interface ReminderAlarmPort {
    fun cancelAll()
    fun schedule(alarm: PlannedAlarm)
}

interface ReminderNotificationPort {
    fun canPostNotifications(): Boolean
    fun post(notification: ReminderNotification)
}

/**
 * Serializes refresh/alarm handling. A refresh always cancels every existing app alarm first and
 * installs exactly the plan's current occurrences; this is how revert/wake_updated/disable/delete
 * remove old wake alarms instead of layering duplicates. A consumed occurrence is never posted
 * again, even if Android retries a broadcast.
 */
class ReminderCoordinator(
    private val repository: DiaryRepository,
    private val settingsPort: ReminderSettingsPort,
    private val alarmPort: ReminderAlarmPort,
    private val notificationPort: ReminderNotificationPort,
    private val nowProvider: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()

    suspend fun refresh() = mutex.withLock {
        val now = nowProvider()
        val snapshot = repository.snapshot()
        val settings = settingsPort.currentSettings()
        val ledger = settingsPort.currentLedger()
        val plan = ReminderPolicy.plan(snapshot, settings, ledger, now)
        alarmPort.cancelAll()
        for (due in plan.due) deliverConsumedOnce(due)
        for (alarm in plan.alarms) alarmPort.schedule(alarm)
    }

    suspend fun onAlarm(kind: ReminderKind, occurrenceKey: String, triggerAtMs: Long) = mutex.withLock {
        val now = nowProvider()
        val snapshot = repository.snapshot()
        val settings = settingsPort.currentSettings()
        val ledger = settingsPort.currentLedger()
        val decision = ReminderPolicy.decideTrigger(kind, occurrenceKey, triggerAtMs, snapshot, settings, ledger, now)
        decision.notification?.let { deliverConsumedOnce(it) }

        // Always replace all alarms with the current plan. A stale wake alarm (triggerAt no longer
        // equals the new wake_updated/confirmation delay) is suppressed above and replaced here.
        val latestLedger = settingsPort.currentLedger()
        val plan = ReminderPolicy.plan(snapshot, settings, latestLedger, now)
        alarmPort.cancelAll()
        for (due in plan.due) deliverConsumedOnce(due)
        for (alarm in plan.alarms) alarmPort.schedule(alarm)
    }

    private suspend fun deliverConsumedOnce(notification: ReminderNotification) {
        // Consume even if the user refused notifications so a granted-later permission cannot
        // replay an old occurrence in a loop; future occurrences still work normally.
        settingsPort.consume(notification.occurrenceKey)
        if (notificationPort.canPostNotifications()) {
            notificationPort.post(notification)
        }
    }
}
