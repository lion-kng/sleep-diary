package com.sleepdiary.app.domain

import androidx.room.ColumnInfo
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** The first 32 fields are the legacy payload. New optional answers are nullable on migration. */
@Serializable
data class NightData(
    @ColumnInfo(name = "entry_no")
    @SerialName("entry_no")
    val entryNo: Int,
    @ColumnInfo(name = "wake_date")
    @SerialName("wake_date")
    val wakeDate: String,
    @ColumnInfo(name = "phase")
    @SerialName("phase")
    val phase: String?,
    @ColumnInfo(name = "morning_requirement")
    @SerialName("morning_requirement")
    val morningRequirement: String?,
    @ColumnInfo(name = "latest_out_of_bed")
    @SerialName("latest_out_of_bed")
    val latestOutOfBed: String?,
    @ColumnInfo(name = "planned_attempt_time")
    @SerialName("planned_attempt_time")
    val plannedAttemptTime: String?,
    @ColumnInfo(name = "first_sleepy_time")
    @SerialName("first_sleepy_time")
    val firstSleepyTime: String?,
    @ColumnInfo(name = "postpone_reason")
    @SerialName("postpone_reason")
    val postponeReason: String?,
    @ColumnInfo(name = "postpone_detail")
    @SerialName("postpone_detail")
    val postponeDetail: String?,
    @ColumnInfo(name = "work_stop_time")
    @SerialName("work_stop_time")
    val workStopTime: String?,
    @ColumnInfo(name = "phone_stop_time")
    @SerialName("phone_stop_time")
    val phoneStopTime: String?,
    @ColumnInfo(name = "bed_time")
    @SerialName("bed_time")
    val bedTime: String?,
    @ColumnInfo(name = "attempt_start_time")
    @SerialName("attempt_start_time")
    val attemptStartTime: String?,
    @ColumnInfo(name = "sleep_latency_min")
    @SerialName("sleep_latency_min")
    val sleepLatencyMin: Int?,
    @ColumnInfo(name = "night_awake_min")
    @SerialName("night_awake_min")
    val nightAwakeMin: Int?,
    @ColumnInfo(name = "restless")
    @SerialName("restless")
    val restless: String?,
    @ColumnInfo(name = "final_wake_time")
    @SerialName("final_wake_time")
    val finalWakeTime: String?,
    @ColumnInfo(name = "final_wake_reason")
    @SerialName("final_wake_reason")
    val finalWakeReason: String?,
    @ColumnInfo(name = "final_wake_reason_other")
    @SerialName("final_wake_reason_other")
    val finalWakeReasonOther: String?,
    @ColumnInfo(name = "want_sleep_more")
    @SerialName("want_sleep_more")
    val wantSleepMore: String?,
    @ColumnInfo(name = "leave_bed_time")
    @SerialName("leave_bed_time")
    val leaveBedTime: String?,
    @ColumnInfo(name = "morning_resleep_min")
    @SerialName("morning_resleep_min")
    val morningResleepMin: Int?,
    @ColumnInfo(name = "sleepiness_0_10")
    @SerialName("sleepiness_0_10")
    val sleepiness0To10: Int?,
    @ColumnInfo(name = "knee_pain")
    @SerialName("knee_pain")
    val kneePain: String?,
    @ColumnInfo(name = "med_change")
    @SerialName("med_change")
    val medChange: String?,
    @ColumnInfo(name = "last_night_status")
    @SerialName("last_night_status")
    val lastNightStatus: String?,
    @ColumnInfo(name = "last_night_detail")
    @SerialName("last_night_detail")
    val lastNightDetail: String?,
    @ColumnInfo(name = "case_a")
    @SerialName("case_a")
    val caseA: String,
    @ColumnInfo(name = "case_b")
    @SerialName("case_b")
    val caseB: String,
    @ColumnInfo(name = "caffeine_last_time")
    @SerialName("caffeine_last_time")
    val caffeineLastTime: String?,
    @ColumnInfo(name = "daylight_first_time")
    @SerialName("daylight_first_time")
    val daylightFirstTime: String?,
    @ColumnInfo(name = "notes")
    @SerialName("notes")
    val notes: String?,
    @ColumnInfo(name = "bedtime_sleepiness") @SerialName("bedtime_sleepiness")
    val bedtimeSleepiness: String? = null,
    @ColumnInfo(name = "mental_activity") @SerialName("mental_activity")
    val mentalActivity: String? = null,
    @ColumnInfo(name = "bedtime_reason") @SerialName("bedtime_reason")
    val bedtimeReason: String? = null,
    @ColumnInfo(name = "prior_day_sleepiness") @SerialName("prior_day_sleepiness")
    val priorDaySleepiness: String? = null,
    @ColumnInfo(name = "prior_wake_date") @SerialName("prior_wake_date")
    val priorWakeDate: String? = null,
    @ColumnInfo(name = "sleep_quality") @SerialName("sleep_quality")
    val sleepQuality: String? = null,
    @ColumnInfo(name = "rested") @SerialName("rested")
    val rested: String? = null,
    @ColumnInfo(name = "sleep_difficulties") @SerialName("sleep_difficulties")
    val sleepDifficulties: String? = null,
    @ColumnInfo(name = "special_tags") @SerialName("special_tags")
    val specialTags: String? = null,
) {
    fun wakeLocalDate(): LocalDate = LocalDate.parse(wakeDate)

    companion object {
        fun empty(wakeDate: LocalDate, entryNo: Int): NightData = NightData(
            entryNo = entryNo,
            wakeDate = wakeDate.toString(),
            phase = null,
            morningRequirement = null,
            latestOutOfBed = null,
            plannedAttemptTime = null,
            firstSleepyTime = null,
            postponeReason = null,
            postponeDetail = null,
            workStopTime = null,
            phoneStopTime = null,
            bedTime = null,
            attemptStartTime = null,
            sleepLatencyMin = null,
            nightAwakeMin = null,
            restless = null,
            finalWakeTime = null,
            finalWakeReason = null,
            finalWakeReasonOther = null,
            wantSleepMore = null,
            leaveBedTime = null,
            morningResleepMin = null,
            sleepiness0To10 = null,
            kneePain = null,
            medChange = null,
            lastNightStatus = null,
            lastNightDetail = null,
            caseA = Trinary.UNKNOWN.wire,
            caseB = Trinary.UNKNOWN.wire,
            caffeineLastTime = null,
            daylightFirstTime = null,
            notes = null,
        )
    }
}

val EXPERIENCE_COLUMNS = listOf("bedtime_sleepiness", "mental_activity", "bedtime_reason", "prior_day_sleepiness", "prior_wake_date", "sleep_quality", "rested", "sleep_difficulties", "special_tags")
val NIGHT_DATA_FIELD_COUNT = 32 + EXPERIENCE_COLUMNS.size
