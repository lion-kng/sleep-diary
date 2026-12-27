package com.sleepdiary.app.domain

import com.sleepdiary.app.export.GoldenSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CompletenessTest {
    private val golden = GoldenSample.envelope().data

    @Test
    fun goldenNight_isFilledGroupKnownAndComplete() {
        assertTrue(filled(golden))
        assertTrue(groupKnown(golden))
        assertTrue(isComplete(golden))
    }

    @Test
    fun eachRequiredCompletenessFieldNull_deductsFilled() {
        val missingFields = listOf(
            golden.copy(phase = null),
            golden.copy(morningRequirement = null),
            golden.copy(postponeReason = null),
            golden.copy(firstSleepyTime = null),
            golden.copy(restless = null),
            golden.copy(attemptStartTime = null),
            golden.copy(sleepLatencyMin = null),
            golden.copy(nightAwakeMin = null),
            golden.copy(finalWakeTime = null),
            golden.copy(finalWakeReason = null),
            golden.copy(wantSleepMore = null),
            golden.copy(sleepiness0To10 = null),
            golden.copy(kneePain = null),
            golden.copy(lastNightStatus = null),
        )
        assertEquals(14, missingFields.size)
        missingFields.forEachIndexed { index, value ->
            assertFalse("missing index $index must make filled=false", filled(value))
        }
    }

    @Test
    fun unclearCountsAsAnswered_forFilledButNotForClassification() {
        val data = golden.copy(
            postponeReason = "unclear",
            firstSleepyTime = "unclear",
            restless = "unclear",
        )
        assertTrue(filled(data))
        assertTrue(groupKnown(data))
        assertTrue(isComplete(data))
        assertEquals(Trinary.UNKNOWN, classifyA(data))
        assertEquals(Trinary.UNKNOWN, classifyB(data))

        val derived = withDerived(data, GoldenSample.diaryStartDate)
        assertEquals("unknown", derived.caseA)
        assertEquals("unknown", derived.caseB)
        // A/B unknown is deliberately allowed in a complete night.
        assertTrue(isComplete(derived))
    }

    @Test
    fun morningRequirementUnclear_isFilledButGroupUnknownAndNotComplete() {
        val data = golden.copy(morningRequirement = "unclear")
        assertTrue(filled(data))
        assertFalse(groupKnown(data))
        assertFalse(isComplete(data))
        assertNull(groupOfNight(data))
    }

    @Test
    fun freeDoesNotNeedLatestOutOfBed_butMustDoes() {
        val free = golden.copy(morningRequirement = "free", latestOutOfBed = null)
        assertTrue(filled(free))
        assertTrue(groupKnown(free))
        assertTrue(isComplete(free))
        assertEquals(NightGroup.Free, groupOfNight(free))

        val mustMissing = golden.copy(morningRequirement = "must", latestOutOfBed = null)
        assertFalse(filled(mustMissing))
        assertFalse(groupKnown(mustMissing))
        assertFalse(isComplete(mustMissing))
        assertNull(groupOfNight(mustMissing))

        val mustInvalid = golden.copy(morningRequirement = "must", latestOutOfBed = "unclear")
        assertFalse(filled(mustInvalid))
        assertFalse(groupKnown(mustInvalid))
    }

    @Test
    fun optionalAndDetailFieldsDoNotParticipateInFilled() {
        val withOptionals = golden.copy(
            postponeDetail = "a detail",
            finalWakeReasonOther = "another detail",
            lastNightDetail = "yet another",
            caffeineLastTime = "14:30",
            daylightFirstTime = "08:40",
            notes = "note",
        )
        assertTrue(filled(withOptionals))
        val cleared = golden.copy(
            postponeDetail = null,
            finalWakeReasonOther = null,
            lastNightDetail = null,
            caffeineLastTime = null,
            daylightFirstTime = null,
            notes = null,
        )
        assertTrue(filled(cleared))
        assertTrue(isComplete(cleared))
    }

    @Test
    fun invalidValuesCannotCountAsFilled() {
        assertFalse(filled(golden.copy(phase = "not-a-phase")))
        assertFalse(filled(golden.copy(firstSleepyTime = "25:00")))
        assertFalse(filled(golden.copy(restless = "pre_sleep;none")))
        assertFalse(filled(golden.copy(sleepLatencyMin = -1)))
        assertFalse(filled(golden.copy(nightAwakeMin = -1)))
        assertFalse(filled(golden.copy(sleepiness0To10 = 11)))
        assertFalse(filled(golden.copy(kneePain = "extreme")))
        assertFalse(filled(golden.copy(attemptStartTime = "9:00")))
    }

    @Test
    fun groupOfNight_bucketsLatestOutOfBedLeftClosedRightOpen() {
        fun groupFor(latest: String): NightGroup.MustBucket =
            groupOfNight(golden.copy(morningRequirement = "must", latestOutOfBed = latest)) as NightGroup.MustBucket

        assertEquals(480, groupFor("08:00").startMinute)
        assertEquals(480, groupFor("08:15").startMinute)
        assertEquals(480, groupFor("08:29").startMinute)
        assertEquals("08:00–08:29", groupFor("08:15").label)
        assertEquals("must:480", groupFor("08:15").key)
        assertEquals(510, groupFor("08:30").startMinute)
        assertEquals("08:30–08:59", groupFor("08:30").label)
        assertEquals("00:00–00:29", groupFor("00:15").label)
        assertEquals("23:30–23:59", groupFor("23:59").label)
        assertNull(groupOfNight(golden.copy(morningRequirement = "must", latestOutOfBed = null)))
    }

    @Test
    fun missingCompletenessFields_listsOnlyMissingRequiredAnswers_notExplicitUnclear() {
        assertTrue(missingCompletenessFields(golden).isEmpty())
        val stripped = golden.copy(
            phase = null,
            morningRequirement = "must",
            latestOutOfBed = null,
            postponeReason = null,
            firstSleepyTime = null,
            restless = null,
            attemptStartTime = null,
            sleepLatencyMin = null,
            nightAwakeMin = null,
            finalWakeTime = null,
            finalWakeReason = null,
            wantSleepMore = null,
            sleepiness0To10 = null,
            kneePain = null,
            lastNightStatus = null,
        )
        val missing = missingCompletenessFields(stripped)
        assertEquals(14, missing.size)
        assertEquals(
            setOf(
                "phase", "latest_out_of_bed", "postpone_reason", "first_sleepy_time",
                "restless", "attempt_start_time", "sleep_latency_min", "night_awake_min",
                "final_wake_time", "final_wake_reason", "want_sleep_more", "sleepiness_0_10",
                "knee_pain", "last_night_status",
            ),
            missing.toSet(),
        )
        assertTrue("morning_requirement" in missingCompletenessFields(stripped.copy(morningRequirement = null)))
        assertTrue("latest_out_of_bed" !in missingCompletenessFields(stripped.copy(morningRequirement = "free")))
        val unclear = golden.copy(
            morningRequirement = "unclear",
            latestOutOfBed = null,
            postponeReason = "unclear",
            firstSleepyTime = "unclear",
            restless = "unclear",
        )
        assertTrue(missingCompletenessFields(unclear).isEmpty())
        assertFalse(isComplete(unclear))
    }
}
