package com.sleepdiary.app.domain

import com.sleepdiary.app.export.GoldenSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TimeFunctionsTest {
    private val wake = LocalDate.of(2026, 12, 23)

    @Test
    fun fieldRoles_coverEveryTimedFieldExactlyOnce() {
        val previous = TimedField.entries.filter { it.role == TimeFieldRole.PREVIOUS_NIGHT }.map { it.wireName }.toSet()
        val wakeDay = TimedField.entries.filter { it.role == TimeFieldRole.WAKE_DAY }.map { it.wireName }.toSet()
        val display = TimedField.entries.filter { it.role == TimeFieldRole.DISPLAY_ONLY }.map { it.wireName }.toSet()
        assertEquals(EnumValues.PREVIOUS_NIGHT_TIME_FIELDS, previous)
        assertEquals(EnumValues.WAKE_DAY_TIME_FIELDS, wakeDay)
        assertEquals(EnumValues.DISPLAY_ONLY_TIME_FIELDS, display)
        assertEquals(11, TimedField.entries.size)
    }

    @Test
    fun wallTime_signedMinutesRespectRolesAndNoonBoundary() {
        assertEquals(-10, wallTimeToSignedMinutes(wake, "23:50", TimeFieldRole.PREVIOUS_NIGHT))
        assertEquals(20, wallTimeToSignedMinutes(wake, "00:20", TimeFieldRole.PREVIOUS_NIGHT))
        assertEquals(-720, wallTimeToSignedMinutes(wake, "12:00", TimeFieldRole.PREVIOUS_NIGHT))
        assertEquals(719, wallTimeToSignedMinutes(wake, "11:59", TimeFieldRole.PREVIOUS_NIGHT))
        assertEquals(492, wallTimeToSignedMinutes(wake, "08:12", TimeFieldRole.WAKE_DAY))
        assertEquals(495, wallTimeToSignedMinutes(wake, "08:15", TimeFieldRole.WAKE_DAY))
        assertNull(wallTimeToSignedMinutes(wake, "14:30", TimeFieldRole.DISPLAY_ONLY))
    }

    @Test
    fun signedMinutes_formatAndAddWrapAcrossMidnight() {
        assertEquals("23:50", formatSignedMinutesToHHMM(-10))
        assertEquals("00:20", formatSignedMinutesToHHMM(20))
        assertEquals("00:15", addMinutes("23:50", 25))
        assertEquals("23:50", addMinutes("00:05", -15))
        assertEquals("01:25", addMinutes("01:00", 25))
        assertEquals("00:15", estimateOnset("23:50", 25))
        assertNull(estimateOnset(null, 25))
        assertNull(estimateOnset("23:50", null))
    }

    @Test
    fun estimateOnsetAndNetSleep_matchGoldenNight() {
        val data = GoldenSample.envelope().data
        assertEquals(60, wallTimeToSignedMinutes(wake, "01:00", TimeFieldRole.PREVIOUS_NIGHT))
        assertEquals(85, estimateOnsetSignedMinutes(data))
        assertEquals("01:25", estimateOnset(data))
        assertEquals(392, mainNetSleep(data))
        assertEquals(15, estimateOnsetSignedMinutes(-10, 25))
    }

    @Test
    fun mainNetSleep_doesNotClampNegativeAndIgnoresMorningResleep() {
        // estimated onset 08:00 (480), final wake 06:00 (360), awake 120 -> -240, not 0.
        assertEquals(-240, mainNetSleep(360, 480, 120))
        val negativeNight = GoldenSample.envelope().data.copy(
            attemptStartTime = "08:00",
            sleepLatencyMin = 0,
            finalWakeTime = "06:00",
            nightAwakeMin = 120,
            morningResleepMin = 600,
        )
        assertEquals(480, estimateOnsetSignedMinutes(negativeNight))
        assertEquals(-240, mainNetSleep(negativeNight))
        assertNull(mainNetSleep(480, null, 15))
    }

    @Test
    fun median_usesNumericSignedMinutesNotStrings() {
        assertEquals(5.0, medianSignedTime(listOf(-10, 20))!!, 0.0)
        assertEquals("00:05", formatSignedMinutesToHHMM(medianSignedTime(listOf(20, -10))!!.toInt()))
        assertEquals(5.0, medianSignedTime(listOf(20, -30, 10, 0))!!, 0.0)
        assertEquals(-10.0, medianSignedTime(listOf(-30, -10, 20))!!, 0.0)
        assertNull(medianSignedTime(emptyList()))
    }

    @Test
    fun kneePainMedian_ordersSeverityAndEvenPicksHeavierMiddle() {
        assertEquals("none", kneePainMedian(listOf("none")))
        assertEquals("mild", kneePainMedian(listOf("mild", "none")))
        assertEquals("moderate", kneePainMedian(listOf("severe", "none", "mild", "moderate")))
        assertEquals("severe", kneePainMedian(listOf("severe", "mild")))
        assertNull(kneePainMedian(emptyList()))
        assertTrue(runCatching { kneePainMedian(listOf("extreme")) }.exceptionOrNull() is InvalidDomainValueException)
    }
}
