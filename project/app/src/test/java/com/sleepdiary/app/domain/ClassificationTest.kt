package com.sleepdiary.app.domain

import com.sleepdiary.app.export.GoldenSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ClassificationTest {
    private val golden = GoldenSample.envelope().data

    private fun a(morning: String?, postpone: String?, first: String?): Trinary =
        classifyA(golden.copy(morningRequirement = morning, postponeReason = postpone, firstSleepyTime = first))

    @Test
    fun classifyA_unknownWhenMorningRequirementIsMissingOrUnclear() {
        assertEquals(Trinary.UNKNOWN, a(null, "busy_but_sleepy", "00:10"))
        assertEquals(Trinary.UNKNOWN, a("unclear", "busy_but_sleepy", "00:10"))
        assertEquals(Trinary.UNKNOWN, a("not-an-enum", "busy_but_sleepy", "00:10"))
    }

    @Test
    fun classifyA_freeRequirementIsAlwaysNo() {
        assertEquals(Trinary.NO, a("free", "busy_but_sleepy", "00:10"))
        assertEquals(Trinary.NO, a("free", null, null))
    }

    @Test
    fun classifyA_mustWithoutBusyBlock_isNo() {
        listOf("none", "late_sleepy", "other").forEach { reason ->
            assertEquals("reason=$reason", Trinary.NO, a("must", reason, "00:10"))
            assertEquals("reason=$reason", Trinary.NO, a("must", reason, null))
        }
    }

    @Test
    fun classifyA_mustWithUncertainReason_orNoClearFirstSleepy_isUnknown() {
        assertEquals(Trinary.UNKNOWN, a("must", "unclear", "00:10"))
        assertEquals(Trinary.UNKNOWN, a("must", null, "00:10"))
        assertEquals(Trinary.UNKNOWN, a("must", "busy_but_sleepy", null))
        assertEquals(Trinary.UNKNOWN, a("must", "busy_but_sleepy", "unclear"))
        assertEquals(Trinary.UNKNOWN, a("must", "busy_but_sleepy", "not-a-time"))
    }

    @Test
    fun classifyA_yes_needsMustBusyAndClearFirstSleepy() {
        assertEquals(Trinary.YES, a("must", "busy_but_sleepy", "00:10"))
        assertEquals(Trinary.YES, a("must", "busy_but_sleepy", "23:55"))
        assertEquals("yes", classifyA(golden).wire)
    }

    @Test
    fun classifyB_truthTableHasAllSixCanonicalInputs() {
        assertEquals(Trinary.NO, classifyB("none"))
        assertEquals(Trinary.YES, classifyB("pre_sleep"))
        assertEquals(Trinary.YES, classifyB("night_wanted_sleep"))
        assertEquals(Trinary.YES, classifyB("pre_sleep;night_wanted_sleep"))
        assertEquals(Trinary.UNKNOWN, classifyB("unclear"))
        assertEquals(Trinary.UNKNOWN, classifyB(null))
        assertEquals(Trinary.NO, classifyB(golden.copy(restless = "none")))
    }

    @Test
    fun classifyB_rejectsMixedInvalidOrNonCanonicalValues() {
        val invalid = listOf(
            "",
            "none;pre_sleep",
            "pre_sleep;none",
            "unclear;pre_sleep",
            "pre_sleep;unclear",
            "night_wanted_sleep;pre_sleep",
            "pre_sleep;pre_sleep",
            "pre_sleep;",
            "pre_sleep,night_wanted_sleep",
            "PRE_SLEEP",
            "none;none",
            "unknown",
            "pre_sleep;night_wanted_sleep;none",
        )
        invalid.forEach { value ->
            assertThrows("should reject <$value>", InvalidDomainValueException::class.java) {
                classifyB(value)
            }
        }
    }

    @Test
    fun aAndBCanBothBeYes_forTheSameNight() {
        val both = golden.copy(
            morningRequirement = "must",
            postponeReason = "busy_but_sleepy",
            firstSleepyTime = "00:10",
            restless = "pre_sleep;night_wanted_sleep",
        )
        assertEquals(Trinary.YES, classifyA(both))
        assertEquals(Trinary.YES, classifyB(both))
        val derived = withDerived(both, GoldenSample.diaryStartDate)
        assertEquals("yes", derived.caseA)
        assertEquals("yes", derived.caseB)
    }
}
