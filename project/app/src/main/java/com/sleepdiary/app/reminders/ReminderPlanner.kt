package com.sleepdiary.app.reminders

import com.sleepdiary.app.data.DiaryPhase
import com.sleepdiary.app.data.DiarySnapshot
import com.sleepdiary.app.data.emptyWorkData
import com.sleepdiary.app.data.local.entity.NightDraftEntity
import com.sleepdiary.app.domain.CONTRACT_ZONE
import com.sleepdiary.app.domain.NightData
import com.sleepdiary.app.domain.targetWakeDateAt
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

enum class ReminderKind {
    EVENING_A,
    WAKE_MORNING,
    AFTERNOON_C,
}

/** Fixed defaults from v1.0 §10; toggles are independent. No fixed 09:30/10:00 second wake reminder. */
data class ReminderSettings(
    val eveningAEnabled: Boolean = true,
    val wakeEnabled: Boolean = true,
    val afternoonCEnabled: Boolean = false,
    val bedtimeMinute: Int = 22 * 60 + 30,
) {
    fun isEnabled(kind: ReminderKind): Boolean = when (kind) {
        ReminderKind.EVENING_A -> eveningAEnabled
        ReminderKind.WAKE_MORNING -> wakeEnabled
        ReminderKind.AFTERNOON_C -> false
    }
}

data class ReminderLedger(val consumedKeys: Set<String> = emptySet())

data class PlannedAlarm(
    val kind: ReminderKind,
    val occurrenceKey: String,
    val triggerAtMs: Long,
)

data class ReminderNotification(
    val kind: ReminderKind,
    val occurrenceKey: String,
    val title: String,
    val body: String,
)

enum class ReminderSuppressionReason {
    DISABLED,
    ALREADY_CONSUMED,
    NO_ACTIVE_WAKE_SESSION,
    NO_ACTIVE_C_RECORD,
    FIELDS_COMPLETE_OR_ALREADY_ANSWERED,
    MORNING_KEY_FIELDS_COMPLETE,
    STALE_OR_INVALID_TRIGGER,
    USER_FACING_NOTIFICATION_DISABLED,
}

data class ReminderSuppression(
    val kind: ReminderKind,
    val occurrenceKey: String?,
    val reason: ReminderSuppressionReason,
)

data class ReminderPlan(
    val alarms: List<PlannedAlarm>,
    val due: List<ReminderNotification>,
    val suppressed: List<ReminderSuppression> = emptyList(),
)

data class TriggerDecision(
    val notification: ReminderNotification? = null,
    val suppression: ReminderSuppressionReason? = null,
)

object ReminderPolicy {
    const val EVENING_A_MINUTE: Int = 22 * 60 + 30
    const val AFTERNOON_C_MINUTE: Int = 14 * 60
    const val WAKE_DELAY_MINUTES: Long = 30
    const val WAKE_DELAY_MS: Long = WAKE_DELAY_MINUTES * 60_000L

    const val TITLE_A = "睡前记一笔"
    const val BODY_A = "准备睡觉时，记下今晚的感受。"
    const val TITLE_WAKE = "还有一晚待保存"
    const val BODY_WAKE = "醒来时间已记下，打开睡眠日记即可保存。"
    const val TITLE_C = "下午的睡眠记录还差几项"
    const val BODY_C = "方便时打开睡眠日记，补一下今天的下午记录。"

    const val EVENING_A_FIELDS: String = "morning_requirement,planned_attempt_time,latest_out_of_bed(if must)"
    const val MORNING_KEY_FIELDS: String =
        "first_sleepy_time,postpone_reason,attempt_start_time,sleep_latency_min,night_awake_min," +
            "restless,final_wake_time,final_wake_reason,want_sleep_more"
    const val AFTERNOON_C_FIELDS: String = "sleepiness_0_10,knee_pain,last_night_status"

    fun eveningAKey(targetWakeDate: String): String = "A:$targetWakeDate"
    fun wakeKey(sessionId: String): String = "WAKE:$sessionId"
    fun afternoonCKey(wakeDate: String): String = "C:$wakeDate"

    fun eveningATriggerForTarget(targetWakeDate: String, zone: ZoneId = CONTRACT_ZONE, minute: Int = EVENING_A_MINUTE): Long =
        ZonedDateTime.of(
            LocalDate.parse(targetWakeDate).minusDays(if (minute < 720) 0L else 1L),
            LocalTime.of(minute / 60, minute % 60),
            zone,
        ).toInstant().toEpochMilli()

    fun afternoonCTriggerForWakeDate(wakeDate: String, zone: ZoneId = CONTRACT_ZONE): Long =
        ZonedDateTime.of(LocalDate.parse(wakeDate), LocalTime.of(14, 0), zone).toInstant().toEpochMilli()

    /** Missing fields for A; explicit unclear counts as answered; phase never participates. */
    fun missingEveningAFields(draft: NightDraftEntity?): List<String> = buildList {
        if (draft?.morningRequirement == null) add("morning_requirement")
        if (draft?.plannedAttemptTime == null) add("planned_attempt_time")
        if (draft?.morningRequirement == "must" && draft.latestOutOfBed == null) add("latest_out_of_bed")
    }

    /** Nine morning key fields; null only. Legal unclear is answered. Anchors come from the session. */
    fun missingMorningKeyFields(snapshot: DiarySnapshot): List<String> = buildList {
        when (val phase = snapshot.phase) {
            is DiaryPhase.CandidateWake -> {
                val work = snapshot.workData ?: emptyWorkData()
                addMissingWorkFields(work)
                if (phase.session.attemptStartedAtMs == null) add("attempt_start_time")
                if (phase.session.candidateWakeAtMs == null) add("final_wake_time")
            }
            is DiaryPhase.Recorded -> addMissingRecordFields(phase.night.data)
            else -> Unit
        }
    }

    private fun MutableList<String>.addMissingWorkFields(work: NightData) {
        if (work.firstSleepyTime == null) add("first_sleepy_time")
        if (work.postponeReason == null) add("postpone_reason")
        if (work.restless == null) add("restless")
        if (work.finalWakeReason == null) add("final_wake_reason")
        if (work.wantSleepMore == null) add("want_sleep_more")
        if (work.sleepLatencyMin == null) add("sleep_latency_min")
        if (work.nightAwakeMin == null) add("night_awake_min")
    }

    private fun MutableList<String>.addMissingRecordFields(data: NightData) {
        if (data.firstSleepyTime == null) add("first_sleepy_time")
        if (data.postponeReason == null) add("postpone_reason")
        if (data.attemptStartTime == null) add("attempt_start_time")
        if (data.sleepLatencyMin == null) add("sleep_latency_min")
        if (data.nightAwakeMin == null) add("night_awake_min")
        if (data.restless == null) add("restless")
        if (data.finalWakeTime == null) add("final_wake_time")
        if (data.finalWakeReason == null) add("final_wake_reason")
        if (data.wantSleepMore == null) add("want_sleep_more")
    }

    /** C is only for an existing active formal record of the target wake_date; med_change is optional. */
    fun missingAfternoonCFields(night: NightData?): List<String> {
        if (night == null) return AFTERNOON_C_FIELDS.split(",")
        return buildList {
            if (night.sleepiness0To10 == null) add("sleepiness_0_10")
            if (night.kneePain == null) add("knee_pain")
            if (night.lastNightStatus == null) add("last_night_status")
        }
    }

    /** One daily bedtime check and one pending-wake reminder. */
    fun plan(
        snapshot: DiarySnapshot,
        settings: ReminderSettings,
        ledger: ReminderLedger,
        nowMs: Long,
        zone: ZoneId = CONTRACT_ZONE,
    ): ReminderPlan {
        val alarms = mutableListOf<PlannedAlarm>()
        val due = mutableListOf<ReminderNotification>()
        val suppressed = mutableListOf<ReminderSuppression>()
        if (settings.eveningAEnabled) {
            val trigger = nextDailyOccurrence(nowMs, settings.bedtimeMinute, zone)
            val target = targetWakeDateAt(Instant.ofEpochMilli(trigger), zone).toString()
            alarms += PlannedAlarm(ReminderKind.EVENING_A, eveningAKey(target), trigger)
        } else {
            suppressed += ReminderSuppression(ReminderKind.EVENING_A, null, ReminderSuppressionReason.DISABLED)
        }
        val candidate = snapshot.phase as? DiaryPhase.CandidateWake
        val wakeSessionId = candidate?.session?.sessionId
        val wakeKey = wakeSessionId?.let(::wakeKey)
        val wakeDueAt = candidate?.candidateWakeAtMs?.plus(WAKE_DELAY_MS)
        when {
            !settings.wakeEnabled -> suppressed += ReminderSuppression(ReminderKind.WAKE_MORNING, wakeKey, ReminderSuppressionReason.DISABLED)
            wakeSessionId == null -> suppressed += ReminderSuppression(ReminderKind.WAKE_MORNING, null, ReminderSuppressionReason.NO_ACTIVE_WAKE_SESSION)
            wakeKey in ledger.consumedKeys -> suppressed += ReminderSuppression(ReminderKind.WAKE_MORNING, wakeKey, ReminderSuppressionReason.ALREADY_CONSUMED)
            wakeDueAt != null && wakeDueAt <= nowMs -> due += notification(ReminderKind.WAKE_MORNING, wakeKey!!)
            wakeDueAt != null -> alarms += PlannedAlarm(ReminderKind.WAKE_MORNING, wakeKey!!, wakeDueAt)
            else -> suppressed += ReminderSuppression(ReminderKind.WAKE_MORNING, wakeKey, ReminderSuppressionReason.STALE_OR_INVALID_TRIGGER)
        }
        return ReminderPlan(alarms, due, suppressed)
    }

    /**
     * Fire-time recheck for an alarm that was actually delivered by AlarmManager. Stale wake alarms
     * (old candidate time after wake_updated) fail the triggerAt equality check and can never fire
     * early. Missing/unclear conditions are re-read from snapshot at this moment.
     */
    fun decideTrigger(
        kind: ReminderKind,
        occurrenceKey: String,
        triggerAtMs: Long,
        snapshot: DiarySnapshot,
        settings: ReminderSettings,
        ledger: ReminderLedger,
        nowMs: Long,
    ): TriggerDecision {
        if (!settings.isEnabled(kind)) return TriggerDecision(suppression = ReminderSuppressionReason.DISABLED)
        if (occurrenceKey in ledger.consumedKeys) return TriggerDecision(suppression = ReminderSuppressionReason.ALREADY_CONSUMED)
        if (triggerAtMs > nowMs + 1_000L) return TriggerDecision(suppression = ReminderSuppressionReason.STALE_OR_INVALID_TRIGGER)
        return when (kind) {
            ReminderKind.EVENING_A -> {
                if (!occurrenceKey.startsWith("A:")) return TriggerDecision(suppression = ReminderSuppressionReason.STALE_OR_INVALID_TRIGGER)
                val target = occurrenceKey.removePrefix("A:")
                if (runCatching { eveningATriggerForTarget(target, minute = settings.bedtimeMinute) }.getOrNull() != triggerAtMs) {
                    return TriggerDecision(suppression = ReminderSuppressionReason.STALE_OR_INVALID_TRIGGER)
                }
                if (snapshot.drafts.any { it.targetWakeDate == target && missingEveningAFields(it).isEmpty() } ||
                    snapshot.phase is DiaryPhase.Sleeping || snapshot.phase is DiaryPhase.CandidateWake ||
                    snapshot.nights.any { it.data.wakeDate == target && it.deletedAtMs == null } ||
                    targetWakeDateAt(Instant.ofEpochMilli(nowMs)).toString() != target) {
                    TriggerDecision(suppression = ReminderSuppressionReason.FIELDS_COMPLETE_OR_ALREADY_ANSWERED)
                } else {
                    TriggerDecision(notification = notification(kind, occurrenceKey))
                }
            }
            ReminderKind.AFTERNOON_C -> TriggerDecision(suppression = ReminderSuppressionReason.DISABLED)
            ReminderKind.WAKE_MORNING -> {
                if (!occurrenceKey.startsWith("WAKE:")) return TriggerDecision(suppression = ReminderSuppressionReason.STALE_OR_INVALID_TRIGGER)
                val sessionId = occurrenceKey.removePrefix("WAKE:")
                val phase = snapshot.phase
                val expectedDue = when {
                    phase is DiaryPhase.CandidateWake && phase.session.sessionId == sessionId ->
                        phase.candidateWakeAtMs + WAKE_DELAY_MS
                    else -> null
                }
                when {
                    expectedDue == null -> TriggerDecision(suppression = ReminderSuppressionReason.NO_ACTIVE_WAKE_SESSION)
                    expectedDue != triggerAtMs -> TriggerDecision(suppression = ReminderSuppressionReason.STALE_OR_INVALID_TRIGGER)
                    else -> TriggerDecision(notification = notification(kind, occurrenceKey))
                }
            }
        }
    }

    private fun notification(kind: ReminderKind, key: String): ReminderNotification = when (kind) {
        ReminderKind.EVENING_A -> ReminderNotification(kind, key, TITLE_A, BODY_A)
        ReminderKind.WAKE_MORNING -> ReminderNotification(kind, key, TITLE_WAKE, BODY_WAKE)
        ReminderKind.AFTERNOON_C -> ReminderNotification(kind, key, TITLE_C, BODY_C)
    }

    private fun nextDailyOccurrence(nowMs: Long, minuteOfDay: Int, zone: ZoneId): Long {
        val local = Instant.ofEpochMilli(nowMs).atZone(zone)
        val hour = minuteOfDay / 60
        val minute = minuteOfDay % 60
        var date = local.toLocalDate()
        var candidate = ZonedDateTime.of(date, LocalTime.of(hour, minute), zone)
        if (!candidate.toInstant().isAfter(Instant.ofEpochMilli(nowMs))) {
            date = date.plusDays(1)
            candidate = ZonedDateTime.of(date, LocalTime.of(hour, minute), zone)
        }
        return candidate.toInstant().toEpochMilli()
    }
}
