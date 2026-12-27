package com.sleepdiary.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.TimeZone

class ContractTimeTest {
    @Test
    fun contractNow_usesAsiaShanghaiAcrossUtcDateBoundary() {
        val clock = Clock.fixed(Instant.parse("2026-12-22T16:30:45Z"), ZoneOffset.UTC)
        assertEquals(OffsetDateTime.parse("2026-12-23T00:30:45+08:00"), contractNow(clock))
        assertEquals(LocalDate.of(2026, 12, 23), contractToday(clock))
    }

    @Test
    fun contractClock_ignoresJvmDefaultTimeZone() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            val clock = Clock.fixed(Instant.parse("2026-12-22T16:30:45Z"), ZoneOffset.UTC)
            assertEquals(LocalDate.of(2026, 12, 23), contractToday(clock))
            assertEquals(480, contractNow(clock).offset.totalSeconds / 60)
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun truncateToMinute_discardsSecondsWithoutChangingDate() {
        val at235959 = Instant.parse("2026-12-23T15:59:59.999Z")
        val truncated = truncateToMinute(at235959)
        assertEquals(OffsetDateTime.parse("2026-12-23T23:59+08:00"), truncated)
        assertEquals("23:59", canonicalHHMM(at235959))
        assertEquals(LocalDate.of(2026, 12, 23), truncated.toLocalDate())

        val at000059 = Instant.parse("2026-12-22T16:00:59Z")
        assertEquals("00:00", canonicalHHMM(at000059))
        assertEquals(LocalDate.of(2026, 12, 23), truncateToMinute(at000059).toLocalDate())
    }

    @Test
    fun truncateToMinute_doesNotRoundUp() {
        val instant = Instant.parse("2026-12-23T03:50:25.900Z") // 11:50:25.900 contract time
        assertEquals("11:50", canonicalHHMM(instant))
    }

    @Test
    fun targetWakeDate_hasNoonBoundaryInContractZone() {
        // 03:59:59Z = 11:59:59 Asia/Shanghai
        assertEquals(
            LocalDate.of(2026, 12, 23),
            targetWakeDateAt(Instant.parse("2026-12-23T03:59:59Z")),
        )
        // 04:00:00Z = 12:00:00 Asia/Shanghai -> next date
        assertEquals(
            LocalDate.of(2026, 12, 24),
            targetWakeDateAt(Instant.parse("2026-12-23T04:00:00Z")),
        )
        // 23:59:59 local -> next date
        assertEquals(
            LocalDate.of(2026, 12, 24),
            targetWakeDateAt(Instant.parse("2026-12-23T15:59:59Z")),
        )
    }

    @Test
    fun formatEpochMs_preservesInstantOfGoldenCapture() {
        val text = formatEpochMs(1797958800120)
        assertEquals(Instant.ofEpochMilli(1797958800120), OffsetDateTime.parse(text).toInstant())
        assertEquals(480, OffsetDateTime.parse(text).offset.totalSeconds / 60)
        assertTrue("formatEpochMs must always include seconds: $text", text.contains(":00.12+08:00"))
        val wholeSecond = formatEpochMs(1797962400000)
        assertTrue("whole-second timestamp must still include seconds: $wholeSecond", wholeSecond.contains(":00+08:00"))
        assertEquals("2026-12-23T02:00:00", formatLocalWall(1797962400000))
    }

    @Test
    fun parseHHMM_isStrict24HourClock() {
        assertEquals("23:59", formatHHMM(parseHHMM("23:59")!!))
        assertEquals("00:00", formatHHMM(parseHHMM("00:00")!!))
        listOf("24:00", "8:05", "12:60", "12:5", " noon", "-1:00").forEach {
            assertEquals("should reject $it", null, parseHHMM(it))
        }
    }
}
