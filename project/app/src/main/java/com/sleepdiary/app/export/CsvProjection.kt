package com.sleepdiary.app.export

import com.sleepdiary.app.domain.NightData
import com.sleepdiary.app.domain.EXPERIENCE_COLUMNS
import com.sleepdiary.app.domain.withDerived
import java.time.LocalDate

/** CSV is a versioned projection of canonical NightData; it is never an import authority. */
object CsvProjection {
    const val BOM: String = "\uFEFF"
    const val CRLF: String = "\r\n"

    val COLUMNS: List<String> = listOf(
        "entry_no", "wake_date", "phase", "morning_requirement", "latest_out_of_bed",
        "planned_attempt_time", "first_sleepy_time", "postpone_reason", "postpone_detail",
        "work_stop_time", "phone_stop_time", "bed_time", "attempt_start_time",
        "sleep_latency_min", "night_awake_min", "restless", "final_wake_time",
        "final_wake_reason", "final_wake_reason_other", "want_sleep_more", "leave_bed_time",
        "morning_resleep_min", "sleepiness_0_10", "knee_pain", "med_change",
        "last_night_status", "last_night_detail", "case_a", "case_b",
        "caffeine_last_time", "daylight_first_time", "notes",
    )

    /** Projects supplied active records (caller must exclude tombstones), sorted by wake date. */
    fun project(rows: List<NightData>, diaryStartDate: LocalDate, version: Int = 1): String {
        val columns = if (version == 1) COLUMNS else COLUMNS + EXPERIENCE_COLUMNS
        val normalized = rows.map { withDerived(it, diaryStartDate) }.sortedBy { it.wakeDate }
        return buildString {
            append(BOM)
            append(columns.joinToString(","))
            append(CRLF)
            for (row in normalized) {
                append(rowForCsv(row).take(columns.size).joinToString(",") { escape(it) })
                append(CRLF)
            }
        }
    }

    /** Convenience snapshot projection: tombstones are explicitly filtered out. */
    fun projectActive(envelopes: List<NightEnvelope>, diaryStartDate: LocalDate, version: Int = envelopes.maxOfOrNull { it.schemaVersion } ?: 2): String =
        project(envelopes.asSequence().filter { it.deletedAt == null }.map { it.data }.toList(), diaryStartDate, version)

    fun rowForCsv(data: NightData): List<String> = listOf(
        data.entryNo.toString(),
        data.wakeDate,
        data.phase.orEmpty(),
        data.morningRequirement.orEmpty(),
        data.latestOutOfBed.orEmpty(),
        data.plannedAttemptTime.orEmpty(),
        data.firstSleepyTime.orEmpty(),
        data.postponeReason.orEmpty(),
        data.postponeDetail.orEmpty(),
        data.workStopTime.orEmpty(),
        data.phoneStopTime.orEmpty(),
        data.bedTime.orEmpty(),
        data.attemptStartTime.orEmpty(),
        data.sleepLatencyMin?.toString().orEmpty(),
        data.nightAwakeMin?.toString().orEmpty(),
        data.restless.orEmpty(),
        data.finalWakeTime.orEmpty(),
        data.finalWakeReason.orEmpty(),
        data.finalWakeReasonOther.orEmpty(),
        data.wantSleepMore.orEmpty(),
        data.leaveBedTime.orEmpty(),
        data.morningResleepMin?.toString().orEmpty(),
        data.sleepiness0To10?.toString().orEmpty(),
        data.kneePain.orEmpty(),
        data.medChange.orEmpty(),
        data.lastNightStatus.orEmpty(),
        data.lastNightDetail.orEmpty(),
        data.caseA,
        data.caseB,
        data.caffeineLastTime.orEmpty(),
        data.daylightFirstTime.orEmpty(),
        data.notes.orEmpty(),
        data.bedtimeSleepiness.orEmpty(),
        data.mentalActivity.orEmpty(),
        data.bedtimeReason.orEmpty(),
        data.priorDaySleepiness.orEmpty(),
        data.priorWakeDate.orEmpty(),
        data.sleepQuality.orEmpty(),
        data.rested.orEmpty(),
        data.sleepDifficulties.orEmpty(),
        data.specialTags.orEmpty(),
    )

    private fun escape(value: String): String {
        val needsQuote = value.any { it == ',' || it == '"' || it == '\r' || it == '\n' }
        return if (needsQuote) "\"${value.replace("\"", "\"\"")}\"" else value
    }
}
