package com.sleepdiary.app.domain

/**
 * "filled" is about the frozen completeness fields only: every applicable field is non-null and
 * has a legal value. A legal unclear counts as an answer. A/B classification is not required.
 */
fun filled(data: NightData): Boolean {
    val phase = data.phase
    val morning = data.morningRequirement
    if (phase != null && phase !in EnumValues.PHASES) return false
    if (morning != null && morning !in EnumValues.MORNING_REQUIREMENTS) return false
    if (morning == null) return false
    if (morning == "must" && (data.latestOutOfBed == null || !isValidHHMM(data.latestOutOfBed))) return false
    if (data.postponeReason != null && data.postponeReason !in EnumValues.POSTPONE_REASONS) return false
    if (!validFirstSleepy(data.firstSleepyTime)) return false
    if (data.restless != null && data.restless !in EnumValues.RESTLESS) return false
    if (data.finalWakeReason != null && data.finalWakeReason !in EnumValues.FINAL_WAKE_REASONS) return false
    if (data.wantSleepMore != null && data.wantSleepMore !in EnumValues.WANT_SLEEP_MORE) return false
    if (data.kneePain != null && data.kneePain !in EnumValues.KNEE_PAIN) return false
    if (data.lastNightStatus != null && data.lastNightStatus !in EnumValues.LAST_NIGHT_STATUS) return false

    return phase != null &&
        data.postponeReason != null &&
        data.firstSleepyTime != null &&
        data.restless != null &&
        data.attemptStartTime != null && isValidHHMM(data.attemptStartTime) &&
        data.sleepLatencyMin != null && data.sleepLatencyMin >= 0 &&
        data.nightAwakeMin != null && data.nightAwakeMin >= 0 &&
        data.finalWakeTime != null && isValidHHMM(data.finalWakeTime) &&
        data.finalWakeReason != null &&
        data.wantSleepMore != null &&
        data.sleepiness0To10 != null && data.sleepiness0To10 in 0..10 &&
        data.kneePain != null &&
        data.lastNightStatus != null
}

/** Group is known only for free, or must with a legal latest_out_of_bed wall time. */
fun groupKnown(data: NightData): Boolean = when (data.morningRequirement) {
    "free" -> true
    "must" -> data.latestOutOfBed?.let(::isValidHHMM) == true
    else -> false
}

fun isComplete(data: NightData): Boolean = filled(data) && groupKnown(data)

/**
 * Human-readable missing list for that same completeness field set. An explicit unclear is an
 * answer and is not listed; an unknown group due to unclear morning is shown by groupKnown=false.
 */
fun missingCompletenessFields(data: NightData): List<String> = buildList {
    if (data.phase == null) add("phase")
    if (data.morningRequirement == null) add("morning_requirement")
    if (data.postponeReason == null) add("postpone_reason")
    if (data.firstSleepyTime == null) add("first_sleepy_time")
    if (data.restless == null) add("restless")
    if (data.attemptStartTime == null) add("attempt_start_time")
    if (data.sleepLatencyMin == null) add("sleep_latency_min")
    if (data.nightAwakeMin == null) add("night_awake_min")
    if (data.finalWakeTime == null) add("final_wake_time")
    if (data.finalWakeReason == null) add("final_wake_reason")
    if (data.wantSleepMore == null) add("want_sleep_more")
    if (data.sleepiness0To10 == null) add("sleepiness_0_10")
    if (data.kneePain == null) add("knee_pain")
    if (data.lastNightStatus == null) add("last_night_status")
    if (data.morningRequirement == "must" && data.latestOutOfBed == null) add("latest_out_of_bed")
}

sealed interface NightGroup {
    data object Free : NightGroup

    /** A left-closed, right-open half-hour bucket [startMinute, startMinute+30) shown inclusively. */
    data class MustBucket(val startMinute: Int) : NightGroup {
        init {
            require(startMinute in 0..1410 && startMinute % 30 == 0) { "Invalid half-hour bucket: $startMinute" }
        }

        val endMinuteInclusive: Int get() = minOf(startMinute + 29, 1439)
        val key: String get() = "must:$startMinute"
        val label: String
            get() = "${minutesOfDayToHHMM(startMinute)}–${minutesOfDayToHHMM(endMinuteInclusive)}"
    }
}

/** Free is one group; must is bucketed by latest_out_of_bed in 30-minute intervals. */
fun groupOfNight(data: NightData): NightGroup? = when (data.morningRequirement) {
    "free" -> NightGroup.Free
    "must" -> {
        val latest = data.latestOutOfBed ?: return null
        val minutes = parseHHMM(latest)?.let { it.hour * 60 + it.minute } ?: return null
        NightGroup.MustBucket((minutes / 30) * 30)
    }
    else -> null
}

private fun validFirstSleepy(value: String?): Boolean =
    value != null && (value == "unclear" || isValidHHMM(value))
