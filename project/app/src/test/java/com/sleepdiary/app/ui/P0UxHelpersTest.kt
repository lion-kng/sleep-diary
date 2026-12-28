package com.sleepdiary.app.ui

import com.sleepdiary.app.data.DiaryRepository
import com.sleepdiary.app.data.InMemoryDiaryStore
import com.sleepdiary.app.data.MarkWakeResult
import com.sleepdiary.app.data.StartAttemptResult
import com.sleepdiary.app.data.contractDateTimeToEpochMs
import com.sleepdiary.app.data.emptyWorkData
import com.sleepdiary.app.domain.NightData
import com.sleepdiary.app.domain.ValidationIssue
import com.sleepdiary.app.domain.forPreviousDay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class P0UxHelpersTest {

    @Test
    fun updateAttemptMessage_handlesNullWithout1970_afterWakeOnlyRevert() = runBlocking {
        val store = InMemoryDiaryStore()
        val now = Instant.parse("2026-12-28T07:30:00+08:00")
        val repo = DiaryRepository(store, Clock.fixed(now, ZoneOffset.UTC))

        assertTrue(repo.markWake() is MarkWakeResult.Candidate)
        val reverted = repo.revertWake()!!
        assertNull(reverted.attemptStartedAtMs)

        val prompt = repo.requestStartAttempt() as StartAttemptResult.UpdateAttemptPrompt
        assertNull(prompt.session.attemptStartedAtMs)

        val message = updateAttemptMessage(prompt.session.attemptStartedAtMs)
        assertTrue(message.contains("尚无睡前开始时间"))
        assertFalse(message.contains("1970"))
        assertFalse(updateWakeMessage(null).contains("1970"))

        val explicitMs = contractDateTimeToEpochMs("2026-12-27", "23:45")
        val withTime = updateAttemptMessage(explicitMs)
        assertTrue(withTime.contains("2026-12-27 23:45"))
    }

    @Test
    fun hasWakeAnswers_ignoresEmptyAndBedtimeOnly_detectsMorningAndExtras() {
        assertFalse(hasWakeAnswers(null))
        assertFalse(hasWakeAnswers(emptyWorkData()))
        assertFalse(hasWakeAnswers(emptyWorkData().copy(bedtimeSleepiness = "sleepy", mentalActivity = "calm")))
        assertTrue(hasWakeAnswers(emptyWorkData().copy(sleepQuality = "good")))
        assertTrue(hasWakeAnswers(emptyWorkData().copy(notes = "半夜醒过")))
        assertTrue(hasWakeAnswers(emptyWorkData().copy(specialTags = "coffee")))
        assertTrue(hasWakeAnswers(emptyWorkData().copy(sleepLatencyMin = 15)))
    }

    @Test
    fun defaultBackfillDate_picksMostRecentUnrecordedValidDate() {
        val today = LocalDate.of(2026, 12, 28)
        val start = LocalDate.of(2026, 12, 25)

        // Today unrecorded and >= start
        assertEquals(
            LocalDate.of(2026, 12, 28),
            defaultBackfillDate(today, start, setOf("2026-12-25", "2026-12-26", "2026-12-27")),
        )
        // Today and yesterday recorded, gap on 12-26
        assertEquals(
            LocalDate.of(2026, 12, 26),
            defaultBackfillDate(today, start, setOf("2026-12-25", "2026-12-27", "2026-12-28")),
        )
        // All dates since start recorded -> fall back to today
        assertEquals(
            today,
            defaultBackfillDate(today, start, setOf("2026-12-25", "2026-12-26", "2026-12-27", "2026-12-28")),
        )
        // No start date yet
        assertEquals(
            LocalDate.of(2026, 12, 27),
            defaultBackfillDate(today, null, setOf("2026-12-28")),
        )
        assertEquals(
            today,
            defaultBackfillDate(today, null, emptySet()),
        )
    }

    @Test
    fun backfillDraft_isDirty_tracksActualContentChanges() {
        val day = LocalDate.of(2026, 12, 27)
        val empty = NightData.empty(day, 1)
        val clean = BackfillDraft(day.toString(), empty)
        assertFalse(clean.isDirty)

        // Date change alone without content edits stays clean
        val otherDay = LocalDate.of(2026, 12, 26)
        val movedDate = BackfillDraft(
            date = otherDay.toString(),
            data = empty.copy(wakeDate = otherDay.toString()).forPreviousDay(otherDay.minusDays(1)),
        )
        assertFalse(movedDate.isDirty)

        val edited = clean.copy(data = empty.copy(notes = "补记"))
        assertTrue(edited.isDirty)

        val reverted = edited.copy(data = edited.data.copy(notes = null))
        assertFalse(reverted.isDirty)
    }

    @Test
    fun formatFieldDisplay_translatesAllEnumsAndMultiValuesToChinese() {
        assertEquals("不错", formatFieldDisplay("sleep_quality", "good"))
        assertEquals("较差", formatFieldDisplay("sleep_quality", "poor"))
        assertEquals("自然醒", formatFieldDisplay("final_wake_reason", "natural"))
        assertEquals("肚子不舒服", formatFieldDisplay("final_wake_reason", "stomach_discomfort"))
        assertEquals("不适（旧）", formatFieldDisplay("final_wake_reason", "discomfort"))
        assertEquals("没有", formatFieldDisplay("sleep_difficulties", "none"))
        assertEquals("难入睡、早醒", formatFieldDisplay("sleep_difficulties", "onset;early"))
        assertEquals("下午咖啡、长时间刷手机", formatFieldDisplay("special_tags", "coffee;scroll"))
        assertEquals("入睡前、夜里仍想睡", formatFieldDisplay("restless", "pre_sleep;night_wanted_sleep"))
        assertEquals("未填", formatFieldDisplay("special_tags", "未填"))
        assertEquals("不清楚", formatFieldDisplay("first_sleepy_time", "unclear"))
        assertEquals("00:15", formatFieldDisplay("first_sleepy_time", "00:15"))
        assertEquals("20 分钟", formatFieldDisplay("sleep_latency_min", "20"))
        assertEquals("7 分", formatFieldDisplay("sleepiness_0_10", "7"))
        assertEquals("基线", formatFieldDisplay("phase", "baseline"))
        assertEquals("必须早起", formatFieldDisplay("morning_requirement", "must"))
        assertEquals("已困但被可挪的事拖住", formatFieldDisplay("postpone_reason", "busy_but_sleepy"))
        assertEquals("轻", formatFieldDisplay("knee_pain", "mild"))
        assertEquals("跳过", formatFieldDisplay("last_night_status", "skipped"))
        assertEquals("想", formatFieldDisplay("want_sleep_more", "yes"))
        assertEquals("原始备注文本", formatFieldDisplay("notes", "原始备注文本"))
    }

    @Test
    fun fieldLabels_coverAllMutableFields_andFormatValidationIssuesUsesChinese() {
        val missing = DiaryRepository.MUTABLE_FIELD_KEYS
            .filter { it != "prior_wake_date" }
            .filterNot { it in FIELD_LABELS }
        assertTrue("Missing FIELD_LABELS for: $missing", missing.isEmpty())

        val formatted = formatValidationIssues(
            listOf(
                ValidationIssue("sleep_latency_min", "must be >= 0"),
                ValidationIssue("sleep_latency_min", "duplicate"),
                ValidationIssue("wake_date", "bad date"),
                ValidationIssue("prior_wake_date", "missing date"),
            ),
        )
        assertEquals("估计入睡用时；醒来日期；白天困倦日期", formatted)
        assertFalse(formatted.contains("sleep_latency_min"))
        assertFalse(formatted.contains("wake_date"))
    }
}
