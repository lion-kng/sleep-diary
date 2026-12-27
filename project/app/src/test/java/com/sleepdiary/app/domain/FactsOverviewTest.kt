package com.sleepdiary.app.domain

import com.sleepdiary.app.export.GoldenSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FactsOverviewTest {
    private val golden = GoldenSample.envelope().data

    private fun record(
        entry: Int,
        group: NightGroup,
        complete: Boolean = true,
        status: String? = "as_usual",
    ): NightData {
        val date = LocalDate.of(2026, 12, 19).plusDays((entry - 1).toLong())
        var data = golden.copy(
            entryNo = entry,
            wakeDate = date.toString(),
            phase = if (entry <= 7) "baseline" else "observe",
            morningRequirement = if (group is NightGroup.Free) "free" else "must",
            latestOutOfBed = (group as? NightGroup.MustBucket)?.let {
                minutesOfDayToHHMM(it.startMinute + 15)
            },
            lastNightStatus = status,
        )
        if (!complete) data = data.copy(sleepiness0To10 = null)
        return withDerived(data, LocalDate.of(2026, 12, 19))
    }

    @Test
    fun firstWeek_countsOnlyEntry1to7CompleteNightsPerKnownGroup() {
        val free = NightGroup.Free
        val must0800 = NightGroup.MustBucket(480)
        val records = listOf(
            record(1, free, complete = true),
            record(2, free, complete = true),
            record(3, must0800, complete = true),
            record(4, must0800, complete = true),
            record(5, must0800, complete = true),
            record(6, must0800, complete = true),
            record(7, free, complete = false),
            record(8, free, complete = true), // week 2 excluded
        )
        val facts = firstWeekFacts(records)
        val byGroup = facts.groups.associateBy { it.group }
        assertEquals(2, byGroup.getValue(free).completeNights)
        assertEquals(3, byGroup.getValue(free).totalNights)
        assertEquals(4, byGroup.getValue(must0800).completeNights)
        assertEquals(4, byGroup.getValue(must0800).totalNights)
        assertEquals(4, facts.maxCompleteNights)
        assertEquals(listOf(must0800), facts.leadingGroups)
        assertFalse(facts.isTie)
        assertTrue(facts.hasUniqueGroupWithAtLeastThreeCompleteNights)
        assertFalse(byGroup.containsKey(NightGroup.MustBucket(510)))
    }

    @Test
    fun tieAtMaximum_isMarkedAndNeverBecomesAUniqueSelectionHint() {
        val free = NightGroup.Free
        val must = NightGroup.MustBucket(480)
        val records = listOf(
            record(1, free), record(2, free), record(3, free),
            record(4, must), record(5, must), record(6, must),
        )
        val facts = firstWeekFacts(records)
        assertEquals(3, facts.maxCompleteNights)
        assertTrue(facts.isTie)
        assertEquals(setOf(free, must), facts.leadingGroups.toSet())
        assertFalse(facts.hasUniqueGroupWithAtLeastThreeCompleteNights)
    }

    @Test
    fun fewerThanThreeCompleteNights_isFactWithoutThreeNightHint() {
        val facts = firstWeekFacts(listOf(record(1, NightGroup.Free), record(2, NightGroup.Free)))
        assertEquals(2, facts.maxCompleteNights)
        assertFalse(facts.isTie)
        assertFalse(facts.hasUniqueGroupWithAtLeastThreeCompleteNights)
        assertTrue(firstWeekFacts(emptyList()).groups.isEmpty())
        assertFalse(firstWeekFacts(emptyList()).hasUniqueGroupWithAtLeastThreeCompleteNights)
    }

    @Test
    fun incompleteAndUnknownGroupRecordsDoNotIncreaseCompleteCounts() {
        val free = NightGroup.Free
        val records = listOf(
            record(1, free, complete = false),
            record(2, free, complete = true).copy(morningRequirement = "unclear"), // complete false, group unknown
            record(3, free, complete = true),
        )
        val facts = firstWeekFacts(records)
        assertEquals(1, facts.groups.single().completeNights)
        assertEquals(2, facts.groups.single().totalNights) // unknown group row excluded from both
    }

    @Test
    fun executionFacts_countExplicitDoneSkippedSeparatelyFromAsUsualAndNull() {
        val records = listOf(
            golden.copy(entryNo = 1, lastNightStatus = "done"),
            golden.copy(entryNo = 2, lastNightStatus = "skipped"),
            golden.copy(entryNo = 3, lastNightStatus = "as_usual"),
            golden.copy(entryNo = 4, lastNightStatus = null),
            golden.copy(entryNo = 5, lastNightStatus = "done"),
        )
        val facts = executionFacts(records)
        assertEquals(2, facts.done)
        assertEquals(1, facts.skipped)
        assertEquals(1, facts.asUsual)
        assertEquals("自由", groupDisplayLabel(NightGroup.Free))
        assertEquals("必须早起 08:00–08:29", groupDisplayLabel(NightGroup.MustBucket(480)))
    }
}
