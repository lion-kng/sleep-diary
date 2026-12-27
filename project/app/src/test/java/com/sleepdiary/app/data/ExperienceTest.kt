package com.sleepdiary.app.data

import com.sleepdiary.app.domain.*
import com.sleepdiary.app.export.*
import com.sleepdiary.app.reminders.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class ExperienceTest {
    private val at = Instant.parse("2026-12-24T01:00:00+08:00")
    private val store = InMemoryDiaryStore()
    private fun repo(offset: Long = 0) = DiaryRepository(store, Clock.fixed(at.plusSeconds(offset), ZoneOffset.UTC))
    private val day = LocalDate.parse("2026-12-24")
    private val answers = emptyWorkData().copy(
        bedtimeSleepiness = "slight", mentalActivity = "racing", bedtimeReason = "work",
        morningRequirement = "must", priorDaySleepiness = "often", specialTags = "coffee;knee",
        notes = "跨午夜",
    )

    @Test fun sessionSurvivesBackupAndDatesAreNotShifted() = runBlocking {
        repo().requestStartAttempt(answers = answers)
        val pending = repo().buildBackup("0.7.0")
        val snapshot = BackupArchiveCodec.decodeAndValidate(BackupArchiveCodec.encode(pending)) as ArchiveDecodeResult.Valid
        val copy = DiaryRepository(InMemoryDiaryStore(), Clock.fixed(at.plusSeconds(7*3600), ZoneOffset.UTC))
        copy.restoreBackup(snapshot.archive, false)
        copy.markWake()
        val a = copy.snapshot().workData!!
        assertEquals("2026-12-23", a.priorWakeDate)
        assertEquals("racing", a.mentalActivity)
        copy.saveCandidateWork(a.copy(sleepQuality = "fair", rested = "fresh", finalWakeReason = "noise",
            sleepDifficulties = "onset;early"))
        val data = (copy.confirmAndSave() as ConfirmResult.Recorded).night.data
        assertEquals("2026-12-24", data.wakeDate)
        assertEquals("must", data.morningRequirement)
        assertEquals("01:00", data.attemptStartTime)
        assertEquals("08:00", data.finalWakeTime)
        assertNull(data.sleepLatencyMin)
        assertNull(data.nightAwakeMin)
        val bytes = BackupArchiveCodec.encode(copy.buildBackup("0.7.0"))
        val exported = BackupArchiveCodec.decodeAndValidate(bytes) as ArchiveDecodeResult.Valid
        assertEquals(data, exported.archive.nights.single().data)
        assertEquals(41, CsvProjection.projectActive(exported.archive.nights, day).lines().first().split(',').size)
        assertTrue(CsvProjection.projectActive(exported.archive.nights, day).contains("coffee;knee"))
        System.getenv("DIARY_V2_SAMPLE")?.let { java.nio.file.Files.write(java.nio.file.Path.of(it), bytes, java.nio.file.StandardOpenOption.CREATE_NEW) }
        assertEquals("fair", data.sleepQuality)
    }

    @Test fun backfillNeverOverwritesAndEarlierDateNeedsExplicitAgreement() = runBlocking {
        val a = repo().backfill(day, answers, false) as SaveNightResult.Saved
        assertNull(a.night.sessionId)
        assertTrue(repo().backfill(day, emptyWorkData(), false) is SaveNightResult.Unchanged)
        assertTrue(repo().backfill(day.minusDays(2), answers, false) is SaveNightResult.Invalid)
        assertTrue(repo().backfill(day.minusDays(2), answers, true) is SaveNightResult.Saved)
        assertEquals(3, store.nights.getValue(day.toString()).data.entryNo)
        assertEquals("work", store.nights.getValue(day.toString()).data.bedtimeReason)
        assertTrue(store.captures.isEmpty())
    }

    @Test fun exclusiveAndMissingAreDistinct() {
        val choices = Experience.sleepDifficulties
        assertEquals("onset", Experience.toggle("none","onset",choices))
        assertEquals("onset;early", Experience.toggle("early","onset",choices))
        assertEquals("unclear", Experience.toggle("early;resleep","unclear",choices))
        assertNull(Experience.toggle("none","none",choices))
        assertFalse(Experience.validMulti("none;early",choices))
        assertFalse(Experience.validMulti("x",choices))
    }

    @Test fun reminderAcrossMidnight() = runBlocking {
        val s = ReminderSettings(bedtimeMinute = 35)
        val before = at.minusSeconds(7200).toEpochMilli()
        val a = ReminderPolicy.plan(repo().snapshot(),s,ReminderLedger(),before).alarms.single()
        assertEquals("A:2026-12-24", a.occurrenceKey)
        assertEquals("00:35", epochMsToContractHHMM(a.triggerAtMs))
        assertNotNull(ReminderPolicy.decideTrigger(a.kind,a.occurrenceKey,a.triggerAtMs,
            repo().snapshot(),s,ReminderLedger(),a.triggerAtMs).notification)
        repo().requestStartAttempt()
        assertNull(ReminderPolicy.decideTrigger(a.kind,a.occurrenceKey,a.triggerAtMs,
            repo().snapshot(),s,ReminderLedger(),a.triggerAtMs).notification)
    }

    @Test fun cancelKeepsExistingRecordAndDoesNotCancelNewSession() = runBlocking {
        repo().backfill(day, answers, false)
        val pending = (repo().markWake() as MarkWakeResult.Candidate).session
        assertTrue(repo().cancelPending(pending.sessionId))
        assertEquals(1, repo().snapshot().nights.size)
        assertTrue(repo().requestStartAttempt(day.plusDays(1)) is StartAttemptResult.Started)
        assertFalse(repo().cancelPending(pending.sessionId))
        assertTrue(repo().snapshot().phase is DiaryPhase.Sleeping)
    }
}
