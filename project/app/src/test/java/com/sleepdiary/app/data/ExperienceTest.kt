package com.sleepdiary.app.data

import com.sleepdiary.app.domain.*
import com.sleepdiary.app.export.*
import com.sleepdiary.app.reminders.*
import com.sleepdiary.app.ui.finalWakeReasonLabel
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

    @Test fun wakeOptionsSplitDiscomfortAndPreserveLegacyReadEchoAndRoundTrip() = runBlocking {
        assertEquals(
            listOf(
                "natural" to "自然醒",
                "alarm" to "闹钟",
                "noise" to "被吵醒",
                "cold" to "冷醒",
                "stomach_discomfort" to "肚子不舒服",
                "other" to "其他",
            ),
            Experience.wake.entries.map { it.key to it.value },
        )
        assertEquals(Experience.wake, Experience.wakeChoicesFor(null))
        assertEquals(Experience.wake, Experience.wakeChoicesFor("cold"))
        assertEquals(Experience.wake, Experience.wakeChoicesFor("stomach_discomfort"))

        val legacyChoices = Experience.wakeChoicesFor("discomfort")
        assertEquals(7, legacyChoices.size)
        assertEquals("不适（旧）", legacyChoices["discomfort"])
        assertEquals("疼醒", Experience.wakeChoicesFor("pain")["pain"])
        assertEquals("憋醒", Experience.wakeChoicesFor("choking")["choking"])
        assertEquals("不清楚", Experience.wakeChoicesFor("unclear")["unclear"])

        assertEquals("冷醒", finalWakeReasonLabel("cold"))
        assertEquals("肚子不舒服", finalWakeReasonLabel("stomach_discomfort"))
        assertEquals("不适（旧）", finalWakeReasonLabel("discomfort"))

        val r = repo()
        assertTrue(r.backfill(day.minusDays(2), answers.copy(finalWakeReason = "discomfort"), true) is SaveNightResult.Saved)
        assertTrue(r.backfill(day.minusDays(1), answers.copy(finalWakeReason = "cold"), false) is SaveNightResult.Saved)
        assertTrue(r.backfill(day, answers.copy(finalWakeReason = "stomach_discomfort"), false) is SaveNightResult.Saved)

        val bytes = BackupArchiveCodec.encode(r.buildBackup("0.7.3"))
        val decoded = BackupArchiveCodec.decodeAndValidate(bytes) as ArchiveDecodeResult.Valid
        assertEquals(
            mapOf(
                day.minusDays(2).toString() to "discomfort",
                day.minusDays(1).toString() to "cold",
                day.toString() to "stomach_discomfort",
            ),
            decoded.archive.nights.associate { it.data.wakeDate to it.data.finalWakeReason },
        )
        val csv = CsvProjection.projectActive(decoded.archive.nights, day.minusDays(2))
        assertTrue(csv.contains(",discomfort,"))
        assertTrue(csv.contains(",cold,"))
        assertTrue(csv.contains(",stomach_discomfort,"))

        val restoredRepo = DiaryRepository(InMemoryDiaryStore(), Clock.fixed(at, ZoneOffset.UTC))
        assertTrue(restoredRepo.restoreBackup(decoded.archive, false) is RestoreResult.Restored)
        val legacyNight = restoredRepo.snapshot().nights.first { it.data.wakeDate == day.minusDays(2).toString() }
        assertEquals("discomfort", legacyNight.data.finalWakeReason)
        val updated = restoredRepo.saveRecord(
            legacyNight.data.wakeDate,
            legacyNight.data.copy(finalWakeReason = "stomach_discomfort"),
        ) as SaveNightResult.Saved
        assertEquals("stomach_discomfort", updated.night.data.finalWakeReason)
    }

    @Test fun backfillInvalidRestlessReturnsInvalidInsteadOfThrowing() = runBlocking {
        val result = repo().backfill(day, answers.copy(restless = "not_a_valid_restless"), false)
        assertTrue(result is SaveNightResult.Invalid)
        assertEquals("restless", (result as SaveNightResult.Invalid).issues.single().path)
        assertTrue(store.nights.isEmpty())
    }

    @Test fun backfillRevivesTombstoneWithMonotonicRevision_whileActiveNightRemainsProtected() = runBlocking {
        val first = repo(0).backfill(day, answers.copy(notes = "初版补记"), false) as SaveNightResult.Saved
        assertEquals(1, first.night.revision)
        // Active night is still protected from silent overwrite.
        assertTrue(repo(60).backfill(day, answers.copy(notes = "不应覆盖有效记录"), false) is SaveNightResult.Unchanged)

        assertTrue(repo(120).deleteNight(day.toString()))
        val tomb = store.nights.getValue(day.toString())
        assertEquals(2, tomb.revision)
        assertNotNull(tomb.deletedAtMs)

        val revived = repo(180).backfill(day, answers.copy(sleepQuality = "great", notes = "删除后重新补记"), false) as SaveNightResult.Saved
        assertEquals(3, revived.night.revision)
        assertNull(revived.night.deletedAtMs)
        assertNull(revived.night.sessionId)
        assertEquals(first.night.id, revived.night.id)
        assertEquals(first.night.createdAtMs, revived.night.createdAtMs)
        assertEquals("great", revived.night.data.sleepQuality)
        assertEquals("删除后重新补记", revived.night.data.notes)
        assertEquals("2026-12-23", revived.night.data.priorWakeDate)
        assertEquals(1, store.nights.size)
        assertTrue(store.captures.isEmpty())

        val bytes = BackupArchiveCodec.encode(repo(240).buildBackup("0.7.4"))
        val decoded = BackupArchiveCodec.decodeAndValidate(bytes) as ArchiveDecodeResult.Valid
        val exported = decoded.archive.nights.single()
        assertEquals(3, exported.revision)
        assertNull(exported.deletedAt)
        assertEquals("删除后重新补记", exported.data.notes)
    }
}
