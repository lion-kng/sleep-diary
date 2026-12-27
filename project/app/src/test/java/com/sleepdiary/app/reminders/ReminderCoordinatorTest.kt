package com.sleepdiary.app.reminders

import com.sleepdiary.app.data.DiaryRepository
import com.sleepdiary.app.data.InMemoryDiaryStore
import com.sleepdiary.app.data.emptyWorkData
import com.sleepdiary.app.data.local.entity.SessionStates
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

private class ReminderTestClock(var now: Instant) : Clock() {
    override fun instant(): Instant = now
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = this
    fun set(iso: String) { now = Instant.parse(iso) }
}

private class FakeReminderSettingsPort(
    var settings: ReminderSettings = ReminderSettings(),
    val consumed: MutableSet<String> = mutableSetOf(),
) : ReminderSettingsPort {
    override suspend fun currentSettings(): ReminderSettings = settings
    override suspend fun currentLedger(): ReminderLedger = ReminderLedger(consumed.toSet())
    override suspend fun consume(occurrenceKey: String) { consumed += occurrenceKey }
}

private class FakeAlarmPort : ReminderAlarmPort {
    val scheduled = mutableListOf<PlannedAlarm>()
    var cancelCalls = 0
    override fun cancelAll() {
        cancelCalls++
        scheduled.clear()
    }
    override fun schedule(alarm: PlannedAlarm) { scheduled += alarm }
}

private class FakeNotificationPort(var allowed: Boolean = true) : ReminderNotificationPort {
    val posted = mutableListOf<ReminderNotification>()
    override fun canPostNotifications(): Boolean = allowed
    override fun post(notification: ReminderNotification) { posted += notification }
}

class ReminderCoordinatorTest {
    private lateinit var clock: ReminderTestClock
    private lateinit var repo: DiaryRepository
    private lateinit var settingsPort: FakeReminderSettingsPort
    private lateinit var alarms: FakeAlarmPort
    private lateinit var notifier: FakeNotificationPort
    private lateinit var coordinator: ReminderCoordinator

    @Before
    fun setup() {
        clock = ReminderTestClock(Instant.parse("2026-12-22T10:00:00+08:00"))
        repo = DiaryRepository(InMemoryDiaryStore(), clock)
        settingsPort = FakeReminderSettingsPort()
        alarms = FakeAlarmPort()
        notifier = FakeNotificationPort()
        coordinator = ReminderCoordinator(repo, settingsPort, alarms, notifier, nowProvider = clock::millis)
    }

    private fun wakeAlarm() = alarms.scheduled.singleOrNull { it.kind == ReminderKind.WAKE_MORNING }

    @Test
    fun refresh_cancelsPreviousAlarmsAndSchedulesOnlyBedtime() = runBlocking {
        coordinator.refresh()
        assertEquals(1, alarms.scheduled.size)
        assertEquals(setOf(ReminderKind.EVENING_A), alarms.scheduled.map { it.kind }.toSet())
        assertEquals(1, alarms.cancelCalls)
        assertEquals(0, notifier.posted.size)

        settingsPort.settings = ReminderSettings(eveningAEnabled = false)
        coordinator.refresh()
        assertTrue(alarms.scheduled.isEmpty())
        assertTrue(alarms.cancelCalls >= 2)
        settingsPort.settings = ReminderSettings(eveningAEnabled = false, wakeEnabled = false, afternoonCEnabled = false)
        coordinator.refresh()
        assertTrue(alarms.scheduled.isEmpty())
    }

    @Test
    fun eveningA_alarmPostsOnlyWhenMissing_andConsumedKeyNeverPostsTwice() = runBlocking {
        repo.saveDraft("2026-12-23", "baseline", "must", null, "23:50")
        clock.set("2026-12-22T22:29:00+08:00")
        coordinator.refresh()
        val a = alarms.scheduled.single { it.kind == ReminderKind.EVENING_A }
        assertEquals("A:2026-12-23", a.occurrenceKey)

        clock.set("2026-12-22T22:30:00+08:00")
        coordinator.onAlarm(a.kind, a.occurrenceKey, a.triggerAtMs)
        assertEquals(1, notifier.posted.size)
        assertEquals(ReminderPolicy.TITLE_A, notifier.posted.single().title)
        assertTrue("A:2026-12-23" in settingsPort.consumed)
        assertEquals(1, alarms.scheduled.count { it.kind == ReminderKind.EVENING_A })
        assertTrue(alarms.scheduled.single { it.kind == ReminderKind.EVENING_A }.triggerAtMs > a.triggerAtMs)

        coordinator.onAlarm(a.kind, a.occurrenceKey, a.triggerAtMs)
        assertEquals("repeat broadcast of a consumed occurrence must not post again", 1, notifier.posted.size)
    }

    @Test
    fun eveningA_completeDraftSuppressesButDoesNotEraseTheDailyNextAlarm() = runBlocking {
        repo.saveDraft("2026-12-23", "baseline", "free", null, "23:50")
        clock.set("2026-12-22T22:30:00+08:00")
        val key = ReminderPolicy.eveningAKey("2026-12-23")
        coordinator.onAlarm(ReminderKind.EVENING_A, key, clock.millis())
        assertTrue(notifier.posted.isEmpty())
        assertFalse(key in settingsPort.consumed)
        assertEquals(1, alarms.scheduled.count { it.kind == ReminderKind.EVENING_A })
        assertEquals("A:2026-12-24", alarms.scheduled.single { it.kind == ReminderKind.EVENING_A }.occurrenceKey)
    }

    @Test
    fun wakeReminder_revertCancelsOldAlarm_andReWakeSameSessionCanFireOnlyOnce() = runBlocking {
        clock.set("2026-12-23T08:12:10+08:00")
        repo.markWake()
        val originalSession = repo.snapshot().phase.let { (it as com.sleepdiary.app.data.DiaryPhase.CandidateWake).session.sessionId }
        val key = ReminderPolicy.wakeKey(originalSession)
        coordinator.refresh()
        val firstAlarm = wakeAlarm()!!
        assertEquals(clock.millis() + ReminderPolicy.WAKE_DELAY_MS, firstAlarm.triggerAtMs)

        clock.set("2026-12-23T08:12:20+08:00")
        repo.revertWake()
        coordinator.refresh()
        assertEquals(null, wakeAlarm())
        // The already-posted old PendingIntent is harmless: fire-time recheck sees SLEEPING.
        clock.set("2026-12-23T08:42:10+08:00")
        coordinator.onAlarm(firstAlarm.kind, firstAlarm.occurrenceKey, firstAlarm.triggerAtMs)
        assertTrue(notifier.posted.isEmpty())
        assertFalse(key in settingsPort.consumed)

        clock.set("2026-12-23T08:20:00+08:00")
        repo.markWake()
        assertEquals(originalSession, (repo.snapshot().phase as com.sleepdiary.app.data.DiaryPhase.CandidateWake).session.sessionId)
        coordinator.refresh()
        val secondAlarm = wakeAlarm()!!
        assertEquals(originalSession, key.removePrefix("WAKE:"))
        assertEquals(clock.millis() + ReminderPolicy.WAKE_DELAY_MS, secondAlarm.triggerAtMs)
        clock.set("2026-12-23T08:50:00+08:00")
        coordinator.onAlarm(secondAlarm.kind, secondAlarm.occurrenceKey, secondAlarm.triggerAtMs)
        assertEquals(1, notifier.posted.size)
        assertEquals(ReminderPolicy.TITLE_WAKE, notifier.posted.single().title)
        assertTrue(key in settingsPort.consumed)

        // A second episode of "又睡了" then waking in the same session must not send a 2nd alert.
        clock.set("2026-12-23T08:51:00+08:00")
        repo.revertWake()
        repo.markWake()
        coordinator.refresh()
        assertEquals(null, wakeAlarm())
        assertEquals(1, notifier.posted.size)
    }

    @Test
    fun wakeUpdated_replacesOldAlarmTime_oldBroadcastIsStale_andNewTimePosts() = runBlocking {
        clock.set("2026-12-23T08:12:10+08:00")
        repo.markWake()
        coordinator.refresh()
        val old = wakeAlarm()!!
        val newCandidate = Instant.parse("2026-12-23T09:00:00+08:00").toEpochMilli()
        clock.set("2026-12-23T08:15:00+08:00")
        repo.updateCandidateWakeAt(newCandidate)
        coordinator.refresh()
        val updated = wakeAlarm()!!
        assertEquals(newCandidate + ReminderPolicy.WAKE_DELAY_MS, updated.triggerAtMs)
        assertEquals(old.occurrenceKey, updated.occurrenceKey)
        assertTrue(updated.triggerAtMs != old.triggerAtMs)

        clock.set("2026-12-23T08:42:10+08:00")
        coordinator.onAlarm(old.kind, old.occurrenceKey, old.triggerAtMs)
        assertTrue("old alarm fired before rescheduled time must not post", notifier.posted.isEmpty())
        assertEquals(updated.triggerAtMs, wakeAlarm()!!.triggerAtMs)
        assertFalse(old.occurrenceKey in settingsPort.consumed)

        clock.set("2026-12-23T09:30:00+08:00")
        coordinator.onAlarm(updated.kind, updated.occurrenceKey, updated.triggerAtMs)
        assertEquals(1, notifier.posted.size)
    }

    @Test
    fun confirmBeforeDue_cancelsWakeReminderEvenIfBroadcastIsLate() = runBlocking {
        clock.set("2026-12-23T08:12:10+08:00")
        repo.markWake()
        coordinator.refresh()
        val alarm = wakeAlarm()!!
        repo.confirmAndSave()
        coordinator.refresh()
        assertEquals(null, wakeAlarm())
        clock.set("2026-12-23T08:50:00+08:00")
        coordinator.onAlarm(alarm.kind, alarm.occurrenceKey, alarm.triggerAtMs)
        assertTrue(notifier.posted.isEmpty())
        assertEquals(null, wakeAlarm())
    }

    @Test
    fun deniedNotificationPermission_consumesOccurrence_noLoop_andNoPostUntilNextOccurrence() = runBlocking {
        notifier.allowed = false
        clock.set("2026-12-23T08:12:10+08:00")
        repo.markWake()
        coordinator.refresh()
        val alarm = wakeAlarm()!!
        clock.set("2026-12-23T08:42:10+08:00")
        coordinator.onAlarm(alarm.kind, alarm.occurrenceKey, alarm.triggerAtMs)
        assertTrue(notifier.posted.isEmpty())
        assertTrue(alarm.occurrenceKey in settingsPort.consumed)
        assertEquals(null, wakeAlarm())
        notifier.allowed = true
        coordinator.refresh()
        coordinator.onAlarm(alarm.kind, alarm.occurrenceKey, alarm.triggerAtMs)
        assertTrue("granting later must not replay the consumed wake occurrence", notifier.posted.isEmpty())
    }
}
