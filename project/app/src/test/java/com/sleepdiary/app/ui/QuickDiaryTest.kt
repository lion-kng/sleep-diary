package com.sleepdiary.app.ui

import com.sleepdiary.app.data.*
import com.sleepdiary.app.domain.mainNetSleep
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class QuickDiaryTest {
    private val store = InMemoryDiaryStore()
    private var now = Instant.parse("2026-12-22T23:40:00+08:00")
    private val repo = DiaryRepository(store, object : Clock() {
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    })

    @Test fun onlyTwoTimestampsAndSave() = runBlocking {
        repo.requestStartAttempt()
        now = Instant.parse("2026-12-23T07:50:00+08:00")
        repo.markWake()
        val saved = (repo.confirmAndSave() as ConfirmResult.Recorded).night.data
        assertEquals("2026-12-23", saved.wakeDate)
        assertEquals("23:40", saved.attemptStartTime)
        assertEquals("07:50", saved.finalWakeTime)
        assertNull(saved.sleepLatencyMin)
        assertNull(saved.nightAwakeMin)
        assertEquals("已记时间", sleepSummary(saved))
        assertTrue((repo.confirmAndSave() as ConfirmResult.Recorded).idempotent)
        assertEquals(1, repo.snapshot().nights.size)
    }

    @Test fun resumeSleepThenEditPreviousNight() = runBlocking {
        repo.requestStartAttempt()
        now = Instant.parse("2026-12-23T06:30:00+08:00")
        repo.markWake()
        repo.saveCandidateWork(emptyWorkData().copy(sleepLatencyMin = 15, nightAwakeMin = 0))
        repo.revertWake()
        assertTrue(repo.snapshot().nights.isEmpty())
        now = Instant.parse("2026-12-23T07:40:00+08:00")
        repo.markWake()
        val saved = (repo.confirmAndSave() as ConfirmResult.Recorded).night.data
        assertEquals(465, mainNetSleep(saved))
        assertEquals("约 7 小时 45 分", sleepSummary(saved))
        now = Instant.parse("2026-12-23T22:55:00+08:00")
        assertTrue(repo.requestStartAttempt() is StartAttemptResult.Started)
        val changed = saved.copy(nightAwakeMin = 15, finalWakeTime = "07:30")
        assertTrue(repo.saveRecord(saved.wakeDate, changed) is SaveNightResult.Saved)
        val latest = repo.snapshot()
        assertTrue(latest.phase is DiaryPhase.Sleeping)
        assertEquals("约 7 小时 20 分", sleepSummary(latest.nights.single().data))
    }

    @Test fun wakeOnlyCanFillStartLater() = runBlocking {
        now = Instant.parse("2026-12-23T07:40:00+08:00")
        repo.markWake()
        val saved = (repo.confirmAndSave() as ConfirmResult.Recorded).night.data
        assertEquals("未记睡前时间", sleepSummary(saved))
        val corrected = saved.copy(attemptStartTime = "00:20", sleepLatencyMin = 15, nightAwakeMin = 5)
        repo.saveRecord(saved.wakeDate, corrected)
        assertEquals("约 7 小时", sleepSummary(repo.snapshot().nights.single().data))
        assertEquals("请核对时间", sleepSummary(corrected.copy(finalWakeTime = "00:25")))
    }
}
