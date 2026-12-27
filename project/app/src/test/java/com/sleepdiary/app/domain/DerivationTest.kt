package com.sleepdiary.app.domain

import com.sleepdiary.app.export.GoldenSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DerivationTest {
    @Test
    fun entryNo_isContinuousCalendarDayOrdinal() {
        val start = LocalDate.of(2026, 12, 19)
        assertEquals(1, deriveEntryNo(start, start))
        assertEquals(5, deriveEntryNo(LocalDate.of(2026, 12, 23), start))
        assertEquals(8, deriveEntryNo(LocalDate.of(2026, 12, 26), start))
        // A skipped date still counts: no renumbering by filled rows.
        assertEquals(22, deriveEntryNo(LocalDate.of(2027, 1, 9), start))
        assertEquals(0, deriveEntryNo(start.minusDays(1), start))
    }

    @Test
    fun initialPhase_defaultsByEntryNoWithoutAdviceOrTrial() {
        assertEquals("baseline", initialPhase(1))
        assertEquals("baseline", initialPhase(7))
        assertEquals("observe", initialPhase(8))
        assertEquals("observe", initialPhase(31))
        assertEquals("trial02", initialPhase(9, "trial02"))
        assertEquals("review", initialPhase(22, "review"))
        assertThrows(IllegalArgumentException::class.java) { initialPhase(0) }
        assertThrows(IllegalArgumentException::class.java) { initialPhase(2, "trial99") }
    }

    @Test
    fun withDerived_replacesStaleDerivedFieldsFromSources() {
        val stale = GoldenSample.envelope().data.copy(entryNo = 99, caseA = "no", caseB = "yes")
        val fresh = withDerived(stale, GoldenSample.diaryStartDate)
        assertEquals(5, fresh.entryNo)
        assertEquals("yes", fresh.caseA)
        assertEquals("no", fresh.caseB)
        assertTrue(validateData(fresh, GoldenSample.diaryStartDate).none { it.severity == IssueSeverity.ERROR })
    }

    @Test
    fun withDerived_rejectsInvalidRestlessRatherThanGuessing() {
        assertThrows(InvalidDomainValueException::class.java) {
            withDerived(
                GoldenSample.envelope().data.copy(restless = "none;pre_sleep"),
                GoldenSample.diaryStartDate,
            )
        }
    }
}
