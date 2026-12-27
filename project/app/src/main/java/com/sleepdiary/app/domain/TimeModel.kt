package com.sleepdiary.app.domain

import java.time.LocalDate

/**
 * Converts a canonical wall time into minutes relative to the wake date's midnight.
 *
 * PREVIOUS_NIGHT: clock time at/after 12:00 is the previous evening (negative); before 12:00 is
 * the early morning of the wake date (positive). WAKE_DAY: plain 00:00..23:59 minutes.
 * DISPLAY_ONLY (caffeine_last_time) is deliberately not assigned a signed-minute semantics.
 */
@Suppress("UNUSED_PARAMETER")
fun wallTimeToSignedMinutes(
    wakeDate: LocalDate,
    time: String,
    role: TimeFieldRole,
): Int? {
    val minutes = parseHHMMMinutes(time)
    return when (role) {
        TimeFieldRole.PREVIOUS_NIGHT -> if (minutes >= 12 * 60) minutes - 1440 else minutes
        TimeFieldRole.WAKE_DAY -> minutes
        TimeFieldRole.DISPLAY_ONLY -> null
    }
}

/** Formats signed minutes relative to wake-date midnight as a clock HH:MM, wrapping at midnight. */
fun formatSignedMinutesToHHMM(signedMinutes: Int): String = minutesOfDayToHHMM(signedMinutes)

/** Adds elapsed minutes to a canonical clock time, wrapping across midnight. */
fun addMinutes(time: String, minutes: Int): String {
    val start = parseHHMMMinutes(time)
    return minutesOfDayToHHMM(Math.floorMod(start.toLong() + minutes.toLong(), 1440L).toInt())
}

/** The displayed estimated onset clock time, or null if either input is missing. */
fun estimateOnset(
    attemptStartTime: String?,
    sleepLatencyMin: Int?,
): String? {
    if (attemptStartTime == null || sleepLatencyMin == null) return null
    require(sleepLatencyMin >= 0) { "sleep_latency_min must be >= 0" }
    return addMinutes(attemptStartTime, sleepLatencyMin)
}

/** Signed minutes of estimated onset relative to wake midnight. */
fun estimateOnsetSignedMinutes(attemptStartSignedMinutes: Int?, sleepLatencyMin: Int?): Int? {
    if (attemptStartSignedMinutes == null || sleepLatencyMin == null) return null
    require(sleepLatencyMin >= 0) { "sleep_latency_min must be >= 0" }
    return attemptStartSignedMinutes + sleepLatencyMin
}

/** Convenience for a full night payload; uses only attempt_start_time and sleep_latency_min. */
fun estimateOnset(data: NightData): String? =
    estimateOnset(data.attemptStartTime, data.sleepLatencyMin)

fun estimateOnsetSignedMinutes(data: NightData): Int? {
    val attempt = data.attemptStartTime ?: return null
    val signedAttempt = wallTimeToSignedMinutes(
        wakeDate = data.wakeLocalDate(),
        time = attempt,
        role = TimeFieldRole.PREVIOUS_NIGHT,
    )
    return estimateOnsetSignedMinutes(signedAttempt, data.sleepLatencyMin)
}

/**
 * final_wake_time - estimated_onset - night_awake_min.
 * Returns the raw integer even when inconsistent/negative; callers must surface a warning rather
 * than clamping to zero. morning_resleep_min is intentionally absent.
 */
fun mainNetSleep(
    finalWakeMinutes: Int?,
    estimatedOnsetSignedMinutes: Int?,
    nightAwakeMin: Int?,
): Int? {
    if (finalWakeMinutes == null || estimatedOnsetSignedMinutes == null || nightAwakeMin == null) {
        return null
    }
    return finalWakeMinutes - estimatedOnsetSignedMinutes - nightAwakeMin
}

fun mainNetSleep(data: NightData): Int? {
    val finalWake = data.finalWakeTime?.let(::parseHHMMMinutes) ?: return null
    return mainNetSleep(finalWake, estimateOnsetSignedMinutes(data), data.nightAwakeMin)
}

/**
 * Median of signed minutes. Sorting is numeric, never string-based. Even-length results can be
 * x.5 minutes and are kept exact; [formatSignedMinutesToHHMM] accepts whole minutes only.
 */
fun medianSignedTime(values: List<Int>): Double? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) {
        sorted[middle].toDouble()
    } else {
        (sorted[middle - 1].toDouble() + sorted[middle].toDouble()) / 2.0
    }
}

/**
 * none < mild < moderate < severe. Odd count takes the middle; even takes the heavier of the
 * two middle values as frozen in v1.0 §5.2.
 */
fun kneePainMedian(values: List<String>): String? {
    if (values.isEmpty()) return null
    val levels = values.map { wire ->
        KneePainLevel.entries.firstOrNull { it.wire == wire }
            ?: throw InvalidDomainValueException("Invalid knee_pain value: $wire")
    }.sortedBy { it.severity }
    val index = levels.size / 2
    return levels[index].wire
}
