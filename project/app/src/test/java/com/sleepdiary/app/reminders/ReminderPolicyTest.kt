package com.sleepdiary.app.reminders

import com.sleepdiary.app.data.DiaryPhase
import com.sleepdiary.app.data.DiarySnapshot
import com.sleepdiary.app.data.emptyWorkData
import com.sleepdiary.app.data.local.entity.NightDraftEntity
import com.sleepdiary.app.data.local.entity.NightEntity
import com.sleepdiary.app.data.local.entity.SessionStates
import com.sleepdiary.app.data.local.entity.SleepSessionEntity
import com.sleepdiary.app.domain.NightData
import com.sleepdiary.app.export.GoldenSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ReminderPolicyTest {
    private val local = { text: String -> Instant.parse(text).toEpochMilli() }
    private val golden: NightData = GoldenSample.envelope().data

    private fun draft(
        date: String = "2026-12-23",
        phase: String? = "baseline",
        morning: String? = "must",
        latest: String? = "08:15",
        planned: String? = "23:50",
    ) = NightDraftEntity(date, phase, morning, latest, planned, 1L, 1L)

    private fun session(
        id: String = "11111111-1111-4111-8111-111111111111",
        attemptMs: Long? = null,
        candidateMs: Long? = null,
        state: String = SessionStates.CANDIDATE_WAKE,
        updatedAtMs: Long = 1L,
    ) = SleepSessionEntity(
        sessionId = id,
        attemptStartedAtMs = attemptMs,
        targetWakeDate = "2026-12-23",
        draftTargetWakeDate = null,
        candidateWakeAtMs = candidateMs,
        state = state,
        workFieldsJson = null,
        createdAtMs = 1L,
        updatedAtMs = updatedAtMs,
    )

    private fun snapshot(
        phase: DiaryPhase = DiaryPhase.Idle,
        work: NightData? = null,
        nights: List<NightEntity> = emptyList(),
        drafts: List<NightDraftEntity> = emptyList(),
    ) = DiarySnapshot(
        phase = phase,
        planningDate = LocalDate.of(2026, 12, 23),
        draft = drafts.firstOrNull(),
        workData = work,
        nights = nights,
        diaryStartDate = null,
        metaRevision = 0,
        drafts = drafts,
    )

    private fun night(data: NightData, deleted: Boolean = false) = NightEntity(
        data = data,
        sessionId = "s",
        revision = 1,
        deletedAtMs = if (deleted) 123L else null,
        createdAtMs = 1L,
        updatedAtMs = 2L,
        id = 1L,
    )

    private fun completeWorkForReminder(): NightData = emptyWorkData().copy(
        firstSleepyTime = "00:10",
        postponeReason = "busy_but_sleepy",
        sleepLatencyMin = 25,
        nightAwakeMin = 15,
        restless = "none",
        finalWakeReason = "alarm",
        wantSleepMore = "yes",
    )

    @Test
    fun missingEveningA_checksOnlyMorningPlannedAndConditionalLatest() {
        assertTrue(ReminderPolicy.missingEveningAFields(null).containsAll(listOf("morning_requirement", "planned_attempt_time")))
        val mustMissingLatest = draft(latest = null)
        assertEquals(
            setOf("latest_out_of_bed"),
            ReminderPolicy.missingEveningAFields(mustMissingLatest).toSet(),
        )
        val complete = draft(phase = null)
        assertTrue("phase must not participate in A reminder", ReminderPolicy.missingEveningAFields(complete).isEmpty())
        val unclear = draft(morning = "unclear", latest = null)
        assertEquals(
            emptySet<String>(),
            ReminderPolicy.missingEveningAFields(unclear).toSet(),
        )
        val freeNoLatest = draft(morning = "free", latest = null)
        assertTrue(ReminderPolicy.missingEveningAFields(freeNoLatest).isEmpty())
        assertTrue(ReminderPolicy.missingEveningAFields(draft(planned = null)).contains("planned_attempt_time"))
    }

    @Test
    fun missingMorningKeys_areNineNullOnlyAndAnchorsComeFromSession() {
        assertTrue(ReminderPolicy.missingMorningKeyFields(snapshot(phase = DiaryPhase.Recorded(session(), night(golden)))).isEmpty())
        val unclear = golden.copy(
            firstSleepyTime = "unclear",
            postponeReason = "unclear",
            restless = "unclear",
            finalWakeReason = "unclear",
            wantSleepMore = "unclear",
        )
        assertTrue(ReminderPolicy.missingMorningKeyFields(snapshot(phase = DiaryPhase.Recorded(session(), night(unclear)))).isEmpty())

        val fields = listOf(
            "first_sleepy_time" to golden.copy(firstSleepyTime = null),
            "postpone_reason" to golden.copy(postponeReason = null),
            "attempt_start_time" to golden.copy(attemptStartTime = null),
            "sleep_latency_min" to golden.copy(sleepLatencyMin = null),
            "night_awake_min" to golden.copy(nightAwakeMin = null),
            "restless" to golden.copy(restless = null),
            "final_wake_time" to golden.copy(finalWakeTime = null),
            "final_wake_reason" to golden.copy(finalWakeReason = null),
            "want_sleep_more" to golden.copy(wantSleepMore = null),
        )
        fields.forEach { (name, data) ->
            val missing = ReminderPolicy.missingMorningKeyFields(snapshot(phase = DiaryPhase.Recorded(session(), night(data))))
            assertEquals("null $name must be missing", listOf(name), missing)
        }

        val candidateAt = local("2026-12-23T08:12:10+08:00")
        val withAttempt = session(attemptMs = local("2026-12-22T23:50:00+08:00"), candidateMs = candidateAt)
        val candidate = DiaryPhase.CandidateWake(withAttempt, candidateAt)
        assertTrue(
            "candidate anchors from session count as present",
            ReminderPolicy.missingMorningKeyFields(snapshot(phase = candidate, work = completeWorkForReminder())).isEmpty(),
        )
        val noAttempt = withAttempt.copy(attemptStartedAtMs = null)
        assertEquals(
            listOf("attempt_start_time"),
            ReminderPolicy.missingMorningKeyFields(
                snapshot(phase = DiaryPhase.CandidateWake(noAttempt, candidateAt), work = completeWorkForReminder()),
            ),
        )
    }

    @Test
    fun missingAfternoonC_ignoresOptionalMedChange_andRequiresActiveRecordForTrigger() {
        assertTrue(ReminderPolicy.missingAfternoonCFields(golden.copy(medChange = null)).isEmpty())
        assertEquals(
            setOf("sleepiness_0_10", "last_night_status"),
            ReminderPolicy.missingAfternoonCFields(golden.copy(sleepiness0To10 = null, lastNightStatus = null, medChange = null)).toSet(),
        )
        assertTrue(ReminderPolicy.missingAfternoonCFields(null).containsAll(listOf("sleepiness_0_10", "knee_pain", "last_night_status")))
    }

    @Test
    fun plan_schedulesOnlyBedtimeByContractClock() {
        val now = local("2026-12-22T10:00:00+08:00")
        val plan = ReminderPolicy.plan(snapshot(), ReminderSettings(), ReminderLedger(), now)
        val a = plan.alarms.single { it.kind == ReminderKind.EVENING_A }
        assertTrue(plan.alarms.none { it.kind == ReminderKind.AFTERNOON_C })
        assertEquals("A:2026-12-23", a.occurrenceKey)
        assertEquals(local("2026-12-22T22:30:00+08:00"), a.triggerAtMs)
        assertTrue(plan.alarms.none { it.kind == ReminderKind.WAKE_MORNING })
        assertTrue(plan.suppressed.any { it.kind == ReminderKind.WAKE_MORNING && it.reason == ReminderSuppressionReason.NO_ACTIVE_WAKE_SESSION })
    }

    @Test
    fun plan_atExactTimeDoesNotDuplicateCurrentOccurrence_andRollsToNextDay() {
        val at2230 = local("2026-12-22T22:30:00+08:00")
        val plan = ReminderPolicy.plan(snapshot(), ReminderSettings(), ReminderLedger(), at2230)
        val a = plan.alarms.single { it.kind == ReminderKind.EVENING_A }
        assertTrue(plan.alarms.none { it.kind == ReminderKind.AFTERNOON_C })
        assertEquals("A:2026-12-24", a.occurrenceKey)
        assertEquals(local("2026-12-23T22:30:00+08:00"), a.triggerAtMs)
        assertTrue(plan.alarms.none { it.kind == ReminderKind.EVENING_A && it.triggerAtMs == at2230 })
    }

    @Test
    fun settings_areIndependent_andOffMeansNoAOrCAlarm() {
        val off = ReminderSettings(eveningAEnabled = false, wakeEnabled = false, afternoonCEnabled = false)
        val plan = ReminderPolicy.plan(snapshot(), off, ReminderLedger(), local("2026-12-22T10:00:00+08:00"))
        assertTrue(plan.alarms.isEmpty())
        assertEquals(2, plan.suppressed.count { it.reason == ReminderSuppressionReason.DISABLED })
    }

    @Test
    fun wakePlan_futureDueAlarm_overdueDueOnce_consumedAndDisabled() {
        val candidateAt = local("2026-12-23T08:12:10+08:00")
        val s = session(candidateMs = candidateAt)
        val phase = DiaryPhase.CandidateWake(s, candidateAt)
        val dueAt = candidateAt + ReminderPolicy.WAKE_DELAY_MS
        val before = ReminderPolicy.plan(
            snapshot(phase = phase, work = emptyWorkData()), ReminderSettings(), ReminderLedger(),
            candidateAt + 5 * 60_000,
        )
        assertEquals("WAKE:${s.sessionId}", before.alarms.single { it.kind == ReminderKind.WAKE_MORNING }.occurrenceKey)
        assertEquals(dueAt, before.alarms.single { it.kind == ReminderKind.WAKE_MORNING }.triggerAtMs)
        val overdue = ReminderPolicy.plan(
            snapshot(phase = phase, work = emptyWorkData()), ReminderSettings(), ReminderLedger(),
            dueAt + 1000,
        )
        assertEquals(ReminderKind.WAKE_MORNING, overdue.due.single().kind)
        assertEquals("WAKE:${s.sessionId}", overdue.due.single().occurrenceKey)
        assertTrue(overdue.alarms.none { it.kind == ReminderKind.WAKE_MORNING })
        val consumed = ReminderPolicy.plan(
            snapshot(phase = phase, work = emptyWorkData()), ReminderSettings(),
            ReminderLedger(setOf(ReminderPolicy.wakeKey(s.sessionId))), dueAt + 1000,
        )
        assertTrue(consumed.due.none { it.kind == ReminderKind.WAKE_MORNING })
        assertTrue(consumed.suppressed.any { it.reason == ReminderSuppressionReason.ALREADY_CONSUMED })
        val disabled = ReminderPolicy.plan(
            snapshot(phase = phase, work = emptyWorkData()), ReminderSettings(wakeEnabled = false), ReminderLedger(),
            candidateAt,
        )
        assertTrue(disabled.alarms.none { it.kind == ReminderKind.WAKE_MORNING })
        assertTrue(disabled.suppressed.any { it.kind == ReminderKind.WAKE_MORNING && it.reason == ReminderSuppressionReason.DISABLED })
    }

    @Test
    fun wakePlan_untilSavedRegardlessOfOptionalFields() {
        val candidateAt = local("2026-12-23T08:12:10+08:00")
        val attempt = local("2026-12-22T23:50:00+08:00")
        val s = session(attemptMs = attempt, candidateMs = candidateAt)
        val complete = ReminderPolicy.plan(
            snapshot(phase = DiaryPhase.CandidateWake(s, candidateAt), work = completeWorkForReminder()),
            ReminderSettings(), ReminderLedger(), candidateAt + 60_000,
        )
        assertTrue(complete.alarms.any { it.kind == ReminderKind.WAKE_MORNING })
        assertTrue(complete.suppressed.none { it.reason == ReminderSuppressionReason.MORNING_KEY_FIELDS_COMPLETE })

        val confirmAt = candidateAt + 8 * 60_000
        val recorded = session(attemptMs = attempt, candidateMs = null, state = SessionStates.RECORDED, updatedAtMs = confirmAt)
        val plan = ReminderPolicy.plan(
            snapshot(phase = DiaryPhase.Recorded(recorded, night(golden.copy(attemptStartTime = null))), work = null),
            ReminderSettings(), ReminderLedger(), confirmAt + 1000,
        )
        assertTrue(plan.alarms.none { it.kind == ReminderKind.WAKE_MORNING })
    }

    @Test
    fun eveningATrigger_needsMissingA_andConsumedOrDisabledSuppresses() {
        val trigger = local("2026-12-22T22:30:00+08:00")
        val key = "A:2026-12-23"
        val missing = ReminderPolicy.decideTrigger(
            ReminderKind.EVENING_A, key, trigger, snapshot(drafts = listOf(draft(planned = null))),
            ReminderSettings(), ReminderLedger(), trigger + 500,
        )
        assertNotNull(missing.notification)
        assertEquals(ReminderPolicy.TITLE_A, missing.notification!!.title)
        val complete = ReminderPolicy.decideTrigger(
            ReminderKind.EVENING_A, key, trigger, snapshot(drafts = listOf(draft())),
            ReminderSettings(), ReminderLedger(), trigger + 500,
        )
        assertNull(complete.notification)
        assertEquals(ReminderSuppressionReason.FIELDS_COMPLETE_OR_ALREADY_ANSWERED, complete.suppression)
        val unclear = ReminderPolicy.decideTrigger(
            ReminderKind.EVENING_A, key, trigger, snapshot(drafts = listOf(draft(morning = "unclear", latest = null, planned = "23:50"))),
            ReminderSettings(), ReminderLedger(), trigger + 500,
        )
        assertNull(unclear.notification)
        assertEquals(ReminderSuppressionReason.FIELDS_COMPLETE_OR_ALREADY_ANSWERED, unclear.suppression)
        val consumed = ReminderPolicy.decideTrigger(
            ReminderKind.EVENING_A, key, trigger, snapshot(drafts = listOf(draft(planned = null))),
            ReminderSettings(), ReminderLedger(setOf(key)), trigger + 500,
        )
        assertNull(consumed.notification)
        assertEquals(ReminderSuppressionReason.ALREADY_CONSUMED, consumed.suppression)
        val disabled = ReminderPolicy.decideTrigger(
            ReminderKind.EVENING_A, key, trigger, snapshot(drafts = listOf(draft(planned = null))),
            ReminderSettings(eveningAEnabled = false), ReminderLedger(), trigger + 500,
        )
        assertNull(disabled.notification)
        assertEquals(ReminderSuppressionReason.DISABLED, disabled.suppression)
    }

    @Test
    fun afternoonCTrigger_legacyBroadcastAlwaysDisabled() {
        val trigger = local("2026-12-22T14:00:00+08:00")
        val key = "C:2026-12-22"
        val todayGolden = golden.copy(wakeDate = "2026-12-22")
        val missingOne = ReminderPolicy.decideTrigger(
            ReminderKind.AFTERNOON_C, key, trigger,
            snapshot(nights = listOf(night(todayGolden.copy(sleepiness0To10 = null), deleted = false))),
            ReminderSettings(), ReminderLedger(), trigger + 1000,
        )
        assertEquals(ReminderSuppressionReason.DISABLED, missingOne.suppression)
        val complete = ReminderPolicy.decideTrigger(
            ReminderKind.AFTERNOON_C, key, trigger,
            snapshot(nights = listOf(night(todayGolden.copy(medChange = null), deleted = false))),
            ReminderSettings(), ReminderLedger(), trigger + 1000,
        )
        assertEquals(ReminderSuppressionReason.DISABLED, complete.suppression)
        val tombOnly = ReminderPolicy.decideTrigger(
            ReminderKind.AFTERNOON_C, key, trigger,
            snapshot(nights = listOf(night(todayGolden.copy(sleepiness0To10 = null), deleted = true))),
            ReminderSettings(), ReminderLedger(), trigger + 1000,
        )
        assertEquals(ReminderSuppressionReason.DISABLED, tombOnly.suppression)
        val yesterdayOnly = ReminderPolicy.decideTrigger(
            ReminderKind.AFTERNOON_C, key, trigger,
            snapshot(nights = listOf(night(todayGolden.copy(wakeDate = "2026-12-21", sleepiness0To10 = null)))),
            ReminderSettings(), ReminderLedger(), trigger + 1000,
        )
        assertEquals(ReminderSuppressionReason.DISABLED, yesterdayOnly.suppression)
    }

    @Test
    fun wakeTrigger_rechecksFieldsAndRejectsConsumedWrongTimeOrRevert() {
        val candidateAt = local("2026-12-23T08:12:10+08:00")
        val due = candidateAt + ReminderPolicy.WAKE_DELAY_MS
        val s = session(candidateMs = candidateAt)
        val key = ReminderPolicy.wakeKey(s.sessionId)
        val phase = DiaryPhase.CandidateWake(s, candidateAt)
        val missing = ReminderPolicy.decideTrigger(
            ReminderKind.WAKE_MORNING, key, due, snapshot(phase = phase, work = emptyWorkData()),
            ReminderSettings(), ReminderLedger(), due + 500,
        )
        assertNotNull(missing.notification)
        assertEquals(ReminderPolicy.TITLE_WAKE, missing.notification!!.title)
        val complete = ReminderPolicy.decideTrigger(
            ReminderKind.WAKE_MORNING, key, due,
            snapshot(phase = DiaryPhase.CandidateWake(s.copy(attemptStartedAtMs = local("2026-12-22T23:50:00+08:00")), candidateAt), work = completeWorkForReminder()),
            ReminderSettings(), ReminderLedger(), due + 500,
        )
        assertNotNull(complete.notification)
        val consumed = ReminderPolicy.decideTrigger(
            ReminderKind.WAKE_MORNING, key, due, snapshot(phase = phase, work = emptyWorkData()),
            ReminderSettings(), ReminderLedger(setOf(key)), due + 500,
        )
        assertEquals(ReminderSuppressionReason.ALREADY_CONSUMED, consumed.suppression)
        val oldTime = ReminderPolicy.decideTrigger(
            ReminderKind.WAKE_MORNING, key, due - 60_000, snapshot(phase = phase, work = emptyWorkData()),
            ReminderSettings(), ReminderLedger(), due,
        )
        assertEquals(ReminderSuppressionReason.STALE_OR_INVALID_TRIGGER, oldTime.suppression)
        val reverted = ReminderPolicy.decideTrigger(
            ReminderKind.WAKE_MORNING, key, due,
            snapshot(phase = DiaryPhase.Sleeping(s.copy(state = SessionStates.SLEEPING, candidateWakeAtMs = null))),
            ReminderSettings(), ReminderLedger(), due,
        )
        assertEquals(ReminderSuppressionReason.NO_ACTIVE_WAKE_SESSION, reverted.suppression)
        assertFalse(ReminderPolicy.TITLE_WAKE.contains("膝") || ReminderPolicy.BODY_WAKE.contains("痛"))
    }
}
