package com.sleepdiary.app.domain

/** Wire values allowed by v1.0 §6.1. Keeping raw strings in NightData preserves exact JSON. */
object EnumValues {
    val PHASES = setOf("baseline", "trial02", "trial03", "observe", "review")
    val MORNING_REQUIREMENTS = setOf("free", "must", "unclear")
    val POSTPONE_REASONS = setOf("none", "late_sleepy", "busy_but_sleepy", "other", "unclear")
    val RESTLESS = setOf(
        "none",
        "unclear",
        "pre_sleep",
        "night_wanted_sleep",
        "pre_sleep;night_wanted_sleep",
    )
    val FINAL_WAKE_REASONS = setOf(
        "alarm",
        "natural",
        "noise",
        "cold",
        "stomach_discomfort",
        "discomfort",
        "pain",
        "choking",
        "other",
        "unclear",
    )
    val WANT_SLEEP_MORE = setOf("yes", "no", "unclear")
    val KNEE_PAIN = setOf("none", "mild", "moderate", "severe")
    val LAST_NIGHT_STATUS = setOf("as_usual", "done", "skipped")
    val TRINARY = setOf("yes", "no", "unknown")

    val PREVIOUS_NIGHT_TIME_FIELDS = setOf(
        "planned_attempt_time",
        "first_sleepy_time",
        "work_stop_time",
        "phone_stop_time",
        "bed_time",
        "attempt_start_time",
    )
    val WAKE_DAY_TIME_FIELDS = setOf(
        "latest_out_of_bed",
        "final_wake_time",
        "leave_bed_time",
        "daylight_first_time",
    )
    val DISPLAY_ONLY_TIME_FIELDS = setOf("caffeine_last_time")
}

enum class Trinary(val wire: String) {
    YES("yes"),
    NO("no"),
    UNKNOWN("unknown"),
}

enum class TimeFieldRole {
    PREVIOUS_NIGHT,
    WAKE_DAY,
    DISPLAY_ONLY,
}

/** All 11 wall-time fields and the role frozen in v1.0 §5.2. */
enum class TimedField(val wireName: String, val role: TimeFieldRole) {
    LATEST_OUT_OF_BED("latest_out_of_bed", TimeFieldRole.WAKE_DAY),
    PLANNED_ATTEMPT_TIME("planned_attempt_time", TimeFieldRole.PREVIOUS_NIGHT),
    FIRST_SLEEPY_TIME("first_sleepy_time", TimeFieldRole.PREVIOUS_NIGHT),
    WORK_STOP_TIME("work_stop_time", TimeFieldRole.PREVIOUS_NIGHT),
    PHONE_STOP_TIME("phone_stop_time", TimeFieldRole.PREVIOUS_NIGHT),
    BED_TIME("bed_time", TimeFieldRole.PREVIOUS_NIGHT),
    ATTEMPT_START_TIME("attempt_start_time", TimeFieldRole.PREVIOUS_NIGHT),
    FINAL_WAKE_TIME("final_wake_time", TimeFieldRole.WAKE_DAY),
    LEAVE_BED_TIME("leave_bed_time", TimeFieldRole.WAKE_DAY),
    CAFFEINE_LAST_TIME("caffeine_last_time", TimeFieldRole.DISPLAY_ONLY),
    DAYLIGHT_FIRST_TIME("daylight_first_time", TimeFieldRole.WAKE_DAY),
}

enum class KneePainLevel(val wire: String, val severity: Int) {
    NONE("none", 0),
    MILD("mild", 1),
    MODERATE("moderate", 2),
    SEVERE("severe", 3),
}

class InvalidDomainValueException(message: String) : IllegalArgumentException(message)
