package com.sleepdiary.app.domain

import com.sleepdiary.app.export.GoldenSample
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ValidationTest {
    private val start = GoldenSample.diaryStartDate
    private val golden = GoldenSample.envelope().data
    private fun errors(data: NightData) = validateData(data, start).filter { it.severity == IssueSeverity.ERROR }
    private fun warnings(data: NightData) = validateData(data, start).filter { it.severity == IssueSeverity.WARNING }

    @Test
    fun goldenPayload_hasNoValidationIssues() {
        assertTrue(validateData(golden, start).isEmpty())
    }

    @Test
    fun derivedMismatch_isRejectedAndReportedOnField() {
        assertTrue(errors(golden.copy(entryNo = 99)).any { it.path == "entry_no" })
        assertTrue(errors(golden.copy(caseA = "no")).any { it.path == "case_a" })
        assertTrue(errors(golden.copy(caseB = "yes")).any { it.path == "case_b" })
        assertTrue(errors(golden.copy(restless = "pre_sleep", caseB = "no")).any { it.path == "case_b" })
        assertTrue(errors(golden.copy(entryNo = 0)).any { it.path == "entry_no" })
    }

    @Test
    fun everyStaleDerivedField_isRecomputedBeforeValidUse() {
        val data = withDerived(
            golden.copy(restless = "pre_sleep;night_wanted_sleep", entryNo = -5, caseA = "bad", caseB = "bad"),
            start,
        )
        assertTrue(errors(data).isEmpty())
        assertTrue(data.caseB == "yes")
        assertTrue(data.caseA == "yes")
    }

    @Test
    fun invalidEnumsAndRanges_areErrors() {
        assertTrue(errors(golden.copy(phase = "week0")).any { it.path == "phase" })
        assertTrue(errors(golden.copy(morningRequirement = "maybe")).any { it.path == "morning_requirement" })
        assertTrue(errors(golden.copy(postponeReason = "unknown")).any { it.path == "postpone_reason" })
        assertTrue(errors(golden.copy(finalWakeReason = "dream")).any { it.path == "final_wake_reason" })
        assertTrue(errors(golden.copy(wantSleepMore = "maybe")).any { it.path == "want_sleep_more" })
        assertTrue(errors(golden.copy(kneePain = "extreme")).any { it.path == "knee_pain" })
        assertTrue(errors(golden.copy(lastNightStatus = "never")).any { it.path == "last_night_status" })
        assertTrue(errors(golden.copy(caseA = "sometimes")).any { it.path == "case_a" })
        assertTrue(errors(golden.copy(sleepiness0To10 = 11)).any { it.path == "sleepiness_0_10" })
        assertTrue(errors(golden.copy(sleepiness0To10 = -1)).any { it.path == "sleepiness_0_10" })
        assertTrue(errors(golden.copy(sleepLatencyMin = -1)).any { it.path == "sleep_latency_min" })
        assertTrue(errors(golden.copy(nightAwakeMin = -2)).any { it.path == "night_awake_min" })
        assertTrue(errors(golden.copy(morningResleepMin = -3)).any { it.path == "morning_resleep_min" })
    }

    @Test
    fun invalidTimeAndEmptyText_areErrorsButNullIsValid() {
        assertTrue(errors(golden.copy(attemptStartTime = "1:00")).any { it.path == "attempt_start_time" })
        assertTrue(errors(golden.copy(finalWakeTime = "24:00")).any { it.path == "final_wake_time" })
        assertTrue(errors(golden.copy(caffeineLastTime = "9:05")).any { it.path == "caffeine_last_time" })
        assertTrue(errors(golden.copy(firstSleepyTime = "25:00")).any { it.path == "first_sleepy_time" })
        assertTrue(errors(golden.copy(notes = "")).any { it.path == "notes" })
        assertTrue(errors(golden.copy(notes = " padded ")).any { it.path == "notes" })
        assertTrue(errors(golden.copy(finalWakeReasonOther = "")).any { it.path == "final_wake_reason_other" })
        assertTrue(errors(golden.copy(medChange = "   ")).any { it.path == "med_change" })
        assertTrue(errors(golden).isEmpty())
        assertTrue(errors(golden.copy(notes = null, medChange = null, finalWakeReasonOther = null)).isEmpty())
    }

    @Test
    fun invalidRestless_isUnsafeNotSilentlyUnknown() {
        val findings = validateData(golden.copy(restless = "none;pre_sleep"), start)
        assertTrue(findings.any { it.path == "restless" && it.severity == IssueSeverity.ERROR })
        assertTrue(findings.any { it.path == "case_b" && it.severity == IssueSeverity.ERROR })
        assertFalse(classifyB(golden.restless) == Trinary.YES)
    }

    @Test
    fun legalUnclearValuesPassAfterDerivation() {
        val data = withDerived(
            golden.copy(
                postponeReason = "unclear",
                firstSleepyTime = "unclear",
                restless = "unclear",
            ),
            start,
        )
        assertTrue(validateData(data, start).none { it.severity == IssueSeverity.ERROR })
        assertTrue(data.caseA == "unknown")
        assertTrue(data.caseB == "unknown")
    }

    @Test
    fun invalidWakeDateAndPreStartEntry_areErrorsWithoutCrashing() {
        val invalidDate = validateData(golden.copy(wakeDate = "2026-02-30"), start)
        assertTrue(invalidDate.any { it.path == "wake_date" && it.severity == IssueSeverity.ERROR })

        val beforeStart = validateData(golden.copy(wakeDate = "2026-12-18", entryNo = 0), start)
        assertTrue(beforeStart.any { it.path == "wake_date" })
        assertTrue(beforeStart.any { it.path == "entry_no" })
    }

    @Test
    fun temporalInconsistenciesAreWarningsNotSaveBlockers_rawNegativeKept() {
        val inconsistent = withDerived(
            golden.copy(finalWakeTime = "00:30", nightAwakeMin = 120, leaveBedTime = null),
            start,
        )
        val findings = validateData(inconsistent, start)
        assertFalse(findings.any { it.severity == IssueSeverity.ERROR })
        assertTrue(findings.any { it.severity == IssueSeverity.WARNING && it.message.contains("negative") })
        assertTrue(findings.any { it.path == "final_wake_time" && it.severity == IssueSeverity.WARNING })
        assertTrue(findings.any { it.path == "night_awake_min" && it.severity == IssueSeverity.WARNING })
        // 00:30 = 30; onset 01:25 = 85; awake 120 -> -175. Not clamped.
        assertTrue(mainNetSleep(inconsistent) == -175)
    }

    @Test
    fun diaryStartDateMismatchAndLeaveBedWarning_areReported() {
        assertTrue(errors(golden).isEmpty())
        val movedStart = validateData(golden, LocalDate.of(2026, 12, 20))
        assertTrue(movedStart.any { it.path == "entry_no" })

        val leaveBeforeWake = validateData(golden.copy(leaveBedTime = "08:00"), start)
        assertTrue(leaveBeforeWake.any { it.path == "leave_bed_time" && it.severity == IssueSeverity.WARNING })
        assertFalse(leaveBeforeWake.any { it.severity == IssueSeverity.ERROR })
    }

    @Test
    fun finalWakeReason_acceptsSplitColdAndStomachDiscomfort_andPreservesLegacyDiscomfort() {
        for (reason in listOf("natural", "alarm", "noise", "cold", "stomach_discomfort", "other", "discomfort", "pain", "choking", "unclear")) {
            val candidate = golden.copy(finalWakeReason = reason)
            assertTrue("expected $reason to pass validation", errors(candidate).isEmpty())
            assertTrue("expected $reason to satisfy filled()", filled(candidate))
        }
        assertTrue(errors(golden.copy(finalWakeReason = "stomach")).any { it.path == "final_wake_reason" })
        assertFalse(filled(golden.copy(finalWakeReason = "stomach")))
    }
}
