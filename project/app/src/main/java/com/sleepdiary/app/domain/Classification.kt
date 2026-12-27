package com.sleepdiary.app.domain

/** A = must-wake tomorrow and clearly sleepy but kept up by a movable task. */
fun classifyA(data: NightData): Trinary {
    val requirement = data.morningRequirement
    if (requirement != "free" && requirement != "must") return Trinary.UNKNOWN
    if (requirement == "free") return Trinary.NO

    return when (data.postponeReason) {
        "none", "late_sleepy", "other" -> Trinary.NO
        "busy_but_sleepy" -> {
            val firstSleepy = data.firstSleepyTime
            if (firstSleepy != null && isValidHHMM(firstSleepy)) Trinary.YES else Trinary.UNKNOWN
        }
        // null, "unclear", or an invalid value is not evidence for NO.
        else -> Trinary.UNKNOWN
    }
}

/**
 * B truth table over the six canonical values. Any syntactically mixed/invalid value is rejected
 * rather than silently coerced to unknown. A caller validating untrusted JSON must catch
 * [InvalidDomainValueException] and report a validation error.
 */
fun classifyB(restless: String?): Trinary = when (restless) {
    "none" -> Trinary.NO
    "pre_sleep", "night_wanted_sleep", "pre_sleep;night_wanted_sleep" -> Trinary.YES
    "unclear", null -> Trinary.UNKNOWN
    else -> throw InvalidDomainValueException("Invalid restless value: $restless")
}

fun classifyB(data: NightData): Trinary = classifyB(data.restless)
