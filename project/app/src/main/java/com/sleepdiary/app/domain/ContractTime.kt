package com.sleepdiary.app.domain

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.time.temporal.ChronoUnit
import java.util.Locale

const val CONTRACT_ZONE_TEXT: String = "Asia/Shanghai"
val CONTRACT_ZONE: ZoneId = ZoneId.of(CONTRACT_ZONE_TEXT)

/** Current contract wall-clock time; the zone is always injected, never ZoneId.systemDefault(). */
fun contractNow(clock: Clock = Clock.systemUTC(), zone: ZoneId = CONTRACT_ZONE): OffsetDateTime =
    OffsetDateTime.ofInstant(clock.instant(), zone)

fun contractToday(clock: Clock = Clock.systemUTC(), zone: ZoneId = CONTRACT_ZONE): LocalDate =
    contractNow(clock, zone).toLocalDate()

fun Instant.asContractOffsetDateTime(zone: ZoneId = CONTRACT_ZONE): OffsetDateTime =
    OffsetDateTime.ofInstant(this, zone)

fun OffsetDateTime.inContractZone(zone: ZoneId = CONTRACT_ZONE): OffsetDateTime =
    withOffsetSameInstant(zone.rules.getOffset(toInstant()))

fun truncateToMinute(value: OffsetDateTime): OffsetDateTime =
    value.truncatedTo(ChronoUnit.MINUTES)

fun truncateToMinute(instant: Instant, zone: ZoneId = CONTRACT_ZONE): OffsetDateTime =
    instant.asContractOffsetDateTime(zone).truncatedTo(ChronoUnit.MINUTES)

/** Whole seconds are discarded (not rounded); the date part is untouched. */
fun canonicalHHMM(instant: Instant, zone: ZoneId = CONTRACT_ZONE): String =
    formatHHMM(truncateToMinute(instant, zone).toLocalTime())

fun formatHHMM(time: LocalTime): String = String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)

fun isValidHHMM(value: String): Boolean = parseHHMM(value) != null

/** Strict 24-hour HH:MM. Returns null for malformed strings such as 24:00 or 8:05. */
fun parseHHMM(value: String): LocalTime? {
    if (!Regex("""(?:[01]\d|2[0-3]):[0-5]\d""").matches(value)) return null
    return LocalTime.of(value.substring(0, 2).toInt(), value.substring(3, 5).toInt())
}

fun parseHHMMMinutes(value: String): Int =
    parseHHMM(value)?.let { it.hour * 60 + it.minute }
        ?: throw InvalidDomainValueException("Invalid HH:MM: $value")

fun minutesOfDayToHHMM(minutes: Int): String {
    val normalized = Math.floorMod(minutes, 1440)
    return String.format(Locale.ROOT, "%02d:%02d", normalized / 60, normalized % 60)
}

/**
 * RFC3339 with an explicit offset. Unlike OffsetDateTime.toString()/ISO_OFFSET_DATE_TIME this
 * always includes the seconds field (the capture schema requires 含秒) and keeps optional fraction
 * when epochMs has sub-second precision.
 */
fun formatEpochMs(epochMs: Long, zone: ZoneId = CONTRACT_ZONE): String =
    RFC3339_WITH_SECONDS.format(Instant.ofEpochMilli(epochMs).asContractOffsetDateTime(zone))

/** Local wall clock without offset, always including seconds and optional sub-second fraction. */
fun formatLocalWall(epochMs: Long, zone: ZoneId = CONTRACT_ZONE): String =
    LOCAL_WALL_WITH_SECONDS.format(Instant.ofEpochMilli(epochMs).asContractOffsetDateTime(zone))

private val RFC3339_WITH_SECONDS: DateTimeFormatter = DateTimeFormatterBuilder()
    .append(DateTimeFormatter.ISO_LOCAL_DATE)
    .appendLiteral('T')
    .appendPattern("HH:mm:ss")
    .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
    .appendOffset("+HH:MM", "Z")
    .toFormatter(Locale.ROOT)

private val LOCAL_WALL_WITH_SECONDS: DateTimeFormatter = DateTimeFormatterBuilder()
    .append(DateTimeFormatter.ISO_LOCAL_DATE)
    .appendLiteral('T')
    .appendPattern("HH:mm:ss")
    .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
    .toFormatter(Locale.ROOT)

/**
 * v1.0 §4.3.1: tentative target wake date for a sleep attempt.
 * Before 12:00 in the contract zone -> same local date; at/after 12:00 -> next date.
 * This is not the final NightRecord.wake_date.
 */
fun targetWakeDateAt(instant: Instant, zone: ZoneId = CONTRACT_ZONE): LocalDate {
    val local = instant.asContractOffsetDateTime(zone)
    return if (local.toLocalTime().isBefore(LocalTime.NOON)) {
        local.toLocalDate()
    } else {
        local.toLocalDate().plusDays(1)
    }
}
