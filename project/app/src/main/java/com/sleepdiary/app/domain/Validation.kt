package com.sleepdiary.app.domain

import java.time.LocalDate
import java.time.format.DateTimeParseException

enum class IssueSeverity { ERROR, WARNING }

data class ValidationIssue(
    val path: String,
    val message: String,
    val severity: IssueSeverity = IssueSeverity.ERROR,
)

private val UUID_V4 = Regex("""^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$""")

internal fun isUuidV4(value: String): Boolean = UUID_V4.matches(value)

/**
 * Validates the canonical 32-field payload (not its JSON envelope). ERROR findings make the
 * payload ineligible for canonical storage/import; WARNING findings are clinically inconsistent
 * values that v1.0 says must remain saveable.
 */
fun validateData(data: NightData, diaryStartDate: LocalDate): List<ValidationIssue> {
    val issues = mutableListOf<ValidationIssue>()
    fun error(path: String, message: String) { issues += ValidationIssue(path, message) }
    fun warning(path: String, message: String) { issues += ValidationIssue(path, message, IssueSeverity.WARNING) }

    val wakeDate = try {
        data.wakeLocalDate()
    } catch (_: DateTimeParseException) {
        error("wake_date", "wake_date must be a valid YYYY-MM-DD date")
        null
    }
    if (data.entryNo < 1) error("entry_no", "entry_no must be >= 1")

    fun checkEnum(path: String, value: String?, allowed: Set<String>, nullable: Boolean = true) {
        if (value == null) {
            if (!nullable) error(path, "$path is required")
        } else if (value !in allowed) {
            error(path, "Invalid $path value: $value")
        }
    }

    checkEnum("phase", data.phase, EnumValues.PHASES)
    checkEnum("morning_requirement", data.morningRequirement, EnumValues.MORNING_REQUIREMENTS)
    checkEnum("postpone_reason", data.postponeReason, EnumValues.POSTPONE_REASONS)
    checkEnum("final_wake_reason", data.finalWakeReason, EnumValues.FINAL_WAKE_REASONS)
    checkEnum("want_sleep_more", data.wantSleepMore, EnumValues.WANT_SLEEP_MORE)
    checkEnum("knee_pain", data.kneePain, EnumValues.KNEE_PAIN)
    checkEnum("last_night_status", data.lastNightStatus, EnumValues.LAST_NIGHT_STATUS)
    checkEnum("case_a", data.caseA, EnumValues.TRINARY, nullable = false)
    checkEnum("case_b", data.caseB, EnumValues.TRINARY, nullable = false)
    checkEnum("restless", data.restless, EnumValues.RESTLESS)

    checkEnum("bedtime_sleepiness", data.bedtimeSleepiness, Experience.bedtimeSleepiness.keys)
    checkEnum("mental_activity", data.mentalActivity, Experience.mentalActivity.keys)
    checkEnum("bedtime_reason", data.bedtimeReason, Experience.bedtimeReason.keys)
    checkEnum("prior_day_sleepiness", data.priorDaySleepiness, Experience.priorDaySleepiness.keys)
    checkEnum("sleep_quality", data.sleepQuality, Experience.sleepQuality.keys)
    checkEnum("rested", data.rested, Experience.rested.keys)
    if (!Experience.validMulti(data.sleepDifficulties, Experience.sleepDifficulties))
        error("sleep_difficulties", "Invalid sleep difficulties")
    if (!Experience.validMulti(data.specialTags, Experience.specialTags))
        error("special_tags", "Invalid special tags")
    if ((data.priorDaySleepiness == null) != (data.priorWakeDate == null) ||
        (data.priorWakeDate != null && runCatching { LocalDate.parse(data.priorWakeDate) }.isFailure))
        error("prior_wake_date", "Daytime rating must have a valid reference date")

    val optionalTimes = mapOf(
        "latest_out_of_bed" to data.latestOutOfBed,
        "planned_attempt_time" to data.plannedAttemptTime,
        "work_stop_time" to data.workStopTime,
        "phone_stop_time" to data.phoneStopTime,
        "bed_time" to data.bedTime,
        "attempt_start_time" to data.attemptStartTime,
        "final_wake_time" to data.finalWakeTime,
        "leave_bed_time" to data.leaveBedTime,
        "caffeine_last_time" to data.caffeineLastTime,
        "daylight_first_time" to data.daylightFirstTime,
    )
    for ((path, value) in optionalTimes) {
        if (value != null && !isValidHHMM(value)) error(path, "$path must be a canonical HH:MM or null")
    }
    val firstSleepy = data.firstSleepyTime
    if (firstSleepy != null && firstSleepy != "unclear" && !isValidHHMM(firstSleepy)) {
        error("first_sleepy_time", "first_sleepy_time must be canonical HH:MM, unclear, or null")
    }

    data.sleepLatencyMin?.let { if (it < 0) error("sleep_latency_min", "must be >= 0") }
    data.nightAwakeMin?.let { if (it < 0) error("night_awake_min", "must be >= 0") }
    data.morningResleepMin?.let { if (it < 0) error("morning_resleep_min", "must be >= 0") }
    data.sleepiness0To10?.let { if (it !in 0..10) error("sleepiness_0_10", "must be an integer 0..10") }

    val textValues = mapOf(
        "postpone_detail" to data.postponeDetail,
        "final_wake_reason_other" to data.finalWakeReasonOther,
        "med_change" to data.medChange,
        "last_night_detail" to data.lastNightDetail,
        "notes" to data.notes,
    )
    for ((path, value) in textValues) {
        if (value != null && (value.isEmpty() || value != value.trim())) {
            error(path, "$path must be null or non-empty text trimmed at input")
        }
    }

    // Derived fields are never trusted as supplied; compare against the source fields.
    if (wakeDate != null) {
        val expectedEntry = deriveEntryNo(wakeDate, diaryStartDate)
        if (expectedEntry < 1) {
            error("wake_date", "wake_date is before diary_start_date; start date must be explicitly reset")
        }
        if (data.entryNo != expectedEntry) {
            error("entry_no", "entry_no must be ${if (expectedEntry < 1) ">=1" else expectedEntry} (derived), was ${data.entryNo}")
        }
    }
    val expectedA = classifyA(data).wire
    if (data.caseA != expectedA) error("case_a", "case_a must be derived as $expectedA, was ${data.caseA}")
    val expectedB = try {
        classifyB(data.restless).wire
    } catch (_: InvalidDomainValueException) {
        error("case_b", "case_b cannot be derived from invalid restless")
        null
    }
    if (expectedB != null && data.caseB != expectedB) {
        error("case_b", "case_b must be derived as $expectedB, was ${data.caseB}")
    }

    // Temporal consistency is advisory only; saving user-entered facts is not blocked.
    val finalWakeMinutes = data.finalWakeTime?.let { parseHHMM(it)?.let { t -> t.hour * 60 + t.minute } }
    val attemptSigned = runCatching {
        if (wakeDate != null && data.attemptStartTime != null && isValidHHMM(data.attemptStartTime)) {
            wallTimeToSignedMinutes(wakeDate, data.attemptStartTime, TimeFieldRole.PREVIOUS_NIGHT)
        } else null
    }.getOrNull()
    val onsetSigned = if (data.sleepLatencyMin != null && data.sleepLatencyMin >= 0) {
        estimateOnsetSignedMinutes(attemptSigned, data.sleepLatencyMin)
    } else null

    if (finalWakeMinutes != null && attemptSigned != null && finalWakeMinutes < attemptSigned) {
        warning("final_wake_time", "final_wake_time is earlier than attempt_start_time; please check")
    }
    if (finalWakeMinutes != null && onsetSigned != null) {
        val sleepSpan = finalWakeMinutes - onsetSigned
        if (data.nightAwakeMin != null && data.nightAwakeMin > sleepSpan) {
            warning("night_awake_min", "night_awake_min exceeds the interval from estimated onset to final wake")
        }
    }
    val net = if (finalWakeMinutes != null && onsetSigned != null &&
        data.nightAwakeMin != null && data.nightAwakeMin >= 0
    ) {
        mainNetSleep(finalWakeMinutes, onsetSigned, data.nightAwakeMin)
    } else {
        null
    }
    if (net != null && net < 0) {
        warning("night_awake_min", "main_net_sleep is negative ($net); raw values are kept and not clamped")
    }
    val finalTime = data.finalWakeTime?.let(::parseHHMM)
    val leaveTime = data.leaveBedTime?.let(::parseHHMM)
    if (finalTime != null && leaveTime != null && leaveTime.isBefore(finalTime)) {
        warning("leave_bed_time", "leave_bed_time is before final_wake_time; please check")
    }

    return issues
}
