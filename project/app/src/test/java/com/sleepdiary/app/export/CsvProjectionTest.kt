package com.sleepdiary.app.export

import com.sleepdiary.app.domain.NightData
import com.sleepdiary.app.domain.withDerived
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvProjectionTest {
    private val start = GoldenSample.diaryStartDate
    private val goldenData = GoldenSample.envelope().data

    @Test
    fun csv_hasBomCrLf32ColumnsAndGoldenRowValues() {
        val csv = GoldenSample.csv()
        assertTrue(csv.startsWith(CsvProjection.BOM))
        assertTrue(csv.contains("\r\n"))
        val rows = CsvTestSupport.parse(csv)
        assertEquals(2, rows.size)
        assertEquals(32, rows[0].size)
        assertEquals(CsvProjection.COLUMNS, rows[0])
        assertEquals(32, rows[1].size)
        assertEquals("5", rows[1][0])
        assertEquals("2026-12-23", rows[1][1])
        assertEquals("baseline", rows[1][2])
        assertEquals("must", rows[1][3])
        assertEquals("01:00", rows[1][12])
        assertEquals("25", rows[1][13])
        assertEquals("15", rows[1][14])
        assertEquals("none", rows[1][15])
        assertEquals("08:12", rows[1][16])
        assertEquals("yes", rows[1][19])
        assertEquals("0", rows[1][21]) // explicit zero, not empty
        assertEquals("7", rows[1][22])
        assertEquals("mild", rows[1][23])
        assertEquals("", rows[1][24]) // null med_change -> empty
        assertEquals("as_usual", rows[1][25])
        assertEquals("", rows[1][26]) // null last_night_detail -> empty
        assertEquals("yes", rows[1][27])
        assertEquals("no", rows[1][28])
        assertEquals("14:30", rows[1][29])
        assertEquals("08:40", rows[1][30])
        assertEquals("", rows[1][31]) // null notes -> empty
        assertTrue(csv.endsWith("\r\n"))
    }

    @Test
    fun csv_escapesCommasQuotesAndNewlines_andRoundTripsThroughParser() {
        val data = goldenData.copy(
            postponeDetail = "刷手机, 回消息",
            notes = "第一行 \"引号\"\n第二行,逗号",
        )
        val csv = CsvProjection.project(listOf(data), start)
        val rows = CsvTestSupport.parse(csv)
        assertEquals(2, rows.size)
        assertEquals(32, rows[1].size)
        assertEquals("刷手机, 回消息", rows[1][8])
        assertEquals("第一行 \"引号\"\n第二行,逗号", rows[1][31])
        assertTrue(csv.contains("\"刷手机, 回消息\""))
        assertTrue(csv.contains("\"\"引号\"\""))
    }

    @Test
    fun csv_rederivesEntryAndCasesInsteadOfTrustingStaleValues() {
        val stale = goldenData.copy(entryNo = 99, caseA = "no", caseB = "yes")
        val derived = withDerived(stale, start)
        assertEquals(5, derived.entryNo)
        assertEquals("yes", derived.caseA)
        assertEquals("no", derived.caseB)
        val rows = CsvTestSupport.parse(CsvProjection.project(listOf(stale), start))
        assertEquals("5", rows[1][0])
        assertEquals("yes", rows[1][27])
        assertEquals("no", rows[1][28])
    }

    @Test
    fun projectionActive_excludesTombstones() {
        val tombData = withDerived(goldenData.copy(wakeDate = "2026-12-24"), start)
        val active = GoldenSample.envelope()
        val tombstone = GoldenSample.envelope().copy(
            data = tombData,
            revision = 2,
            deletedAt = "2026-12-24T08:00:00+08:00",
            updatedAt = "2026-12-24T08:00:00+08:00",
        )
        val rows = CsvTestSupport.parse(CsvProjection.projectActive(listOf(tombstone, active), start))
        assertEquals(2, rows.size)
        assertEquals("2026-12-23", rows[1][1])
        assertEquals(6, tombData.entryNo)
        assertFalse(CsvProjection.projectActive(listOf(tombstone), start).contains("2026-12-24"))
    }

    @Test
    fun csv_sorting_isByWakeDateNotInputOrder() {
        val next: NightData = withDerived(goldenData.copy(wakeDate = "2026-12-24"), start)
        val rows = CsvTestSupport.parse(CsvProjection.project(listOf(next, goldenData), start))
        assertEquals(listOf("2026-12-23", "2026-12-24"), rows.drop(1).map { it[1] })
        assertEquals(listOf("5", "6"), rows.drop(1).map { it[0] })
    }
}
