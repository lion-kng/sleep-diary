package com.sleepdiary.app.data

import com.sleepdiary.app.data.local.entity.CaptureEntity
import com.sleepdiary.app.data.local.entity.SessionStates
import com.sleepdiary.app.data.local.entity.toDomain
import com.sleepdiary.app.domain.IssueSeverity
import com.sleepdiary.app.domain.classifyA
import com.sleepdiary.app.domain.classifyB
import com.sleepdiary.app.domain.filled
import com.sleepdiary.app.domain.isComplete
import com.sleepdiary.app.domain.mainNetSleep
import com.sleepdiary.app.domain.validateCapture
import com.sleepdiary.app.domain.withDerived
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

private class MutableClock(var now: Instant) : Clock() {
    override fun instant(): Instant = now
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = this
    fun set(isoInstant: String) { now = Instant.parse(isoInstant) }
}

class DiaryRepositoryTest {
    private lateinit var store: InMemoryDiaryStore
    private lateinit var clock: MutableClock
    private lateinit var repo: DiaryRepository

    @Before
    fun setup() {
        store = InMemoryDiaryStore()
        clock = MutableClock(Instant.parse("2026-12-22T22:30:00+08:00"))
        repo = DiaryRepository(store, clock)
    }

    private fun assertCapturesValid(captures: List<CaptureEntity> = store.captures) {
        captures.forEachIndexed { index, capture ->
            val errors = validateCapture(capture.toDomain()).filter { it.severity == IssueSeverity.ERROR }
            assertTrue("capture[$index] invalid: $errors", errors.isEmpty())
            val parsedEpoch = capture.occurredEpochMs
            assertEquals(parsedEpoch, capture.occurredEpochMs)
        }
    }

    private fun completeBWork() = emptyWorkData().copy(
        firstSleepyTime = "00:10",
        postponeReason = "busy_but_sleepy",
        postponeDetail = "刷手机、回消息",
        workStopTime = "23:40",
        phoneStopTime = "00:55",
        bedTime = "00:50",
        sleepLatencyMin = 25,
        nightAwakeMin = 15,
        restless = "none",
        finalWakeReason = "alarm",
        wantSleepMore = "yes",
        leaveBedTime = "08:15",
        morningResleepMin = 0,
        sleepiness0To10 = 7,
        kneePain = "mild",
        lastNightStatus = "as_usual",
        caffeineLastTime = "14:30",
        daylightFirstTime = "08:40",
        notes = null,
    )

    @Test
    fun idle_draft_start_and_repeatedStart_requiresExplicitUpdate() = runBlocking {
        val idle = repo.snapshot()
        assertTrue(idle.phase is DiaryPhase.Idle)
        assertEquals(LocalDate.of(2026, 12, 23), idle.planningDate)
        assertNull(idle.draft)

        repo.saveDraft("2026-12-23", "baseline", "must", "08:15", "23:50")
        val draft = repo.snapshot()
        assertEquals("baseline", draft.draft!!.phase)
        assertEquals("08:15", draft.draft!!.latestOutOfBed)

        val started = repo.requestStartAttempt() as StartAttemptResult.Started
        assertEquals("2026-12-23", started.session.targetWakeDate)
        assertEquals("2026-12-23", started.session.draftTargetWakeDate)
        assertEquals(0, store.nights.size)
        assertEquals(listOf("attempt_started"), store.captures.map { it.kind })
        assertCapturesValid()
        val firstCapture = store.captures.single()
        val firstSessionId = started.session.sessionId

        clock.set("2026-12-22T22:31:10+08:00")
        val again = repo.requestStartAttempt()
        val prompt = again as StartAttemptResult.UpdateAttemptPrompt
        assertEquals(firstSessionId, prompt.session.sessionId)
        assertEquals(started.session.attemptStartedAtMs, prompt.session.attemptStartedAtMs)
        assertEquals(1, store.sessions.size)
        assertEquals(1, store.captures.size)
        assertEquals(0, store.nights.size)

        val updated = repo.confirmUpdateAttempt()!!
        assertEquals(firstSessionId, updated.sessionId)
        assertEquals(clock.millis(), updated.attemptStartedAtMs)
        assertEquals(listOf("attempt_started", "attempt_updated"), store.captures.map { it.kind })
        assertNull(store.captures.last().refCaptureId)
        assertCapturesValid()
        assertEquals(DiaryPhase.Sleeping::class, repo.snapshot().phase::class)
    }

    @Test
    fun wakeOnly_createsSessionWithNullAttempt_revertReferencesOriginalMark_andReconfirmWorks() = runBlocking {
        clock.set("2026-12-23T02:00:00+08:00")
        val first = repo.markWake() as MarkWakeResult.Candidate
        assertNull(first.session.attemptStartedAtMs)
        assertEquals("2026-12-23", first.session.targetWakeDate)
        assertEquals(DiaryPhase.CandidateWake::class, repo.snapshot().phase::class)
        val original = store.captures.single()
        val originalId = original.id
        assertEquals("wake_marked", original.kind)

        val duplicate = repo.markWake() as MarkWakeResult.UpdateCandidatePrompt
        assertEquals(first.session.sessionId, duplicate.session.sessionId)
        assertEquals(1, store.captures.size)
        assertEquals(0, store.nights.size)

        clock.set("2026-12-23T02:03:00+08:00")
        val moved = repo.confirmUpdateCandidate()!!
        assertEquals(clock.millis(), moved.candidateWakeAtMs)
        assertEquals(listOf("wake_marked", "wake_updated"), store.captures.map { it.kind })
        assertEquals(originalId, store.captures.last().refCaptureId)
        assertCapturesValid()

        val reverted = repo.revertWake()!!
        assertEquals(SessionStates.SLEEPING, reverted.state)
        assertNull(reverted.candidateWakeAtMs)
        assertNull(reverted.attemptStartedAtMs)
        assertEquals("wake_reverted", store.captures.last().kind)
        assertEquals(originalId, store.captures.last().refCaptureId)
        assertEquals("wake_marked", store.captures.first().kind)
        assertEquals(originalId, store.captures.first().id)
        assertEquals(0, store.nights.size)
        assertCapturesValid()

        clock.set("2026-12-23T08:12:10+08:00")
        val secondWake = repo.markWake() as MarkWakeResult.Candidate
        assertEquals(first.session.sessionId, secondWake.session.sessionId)
        val newMark = store.captures.last()
        assertEquals("wake_marked", newMark.kind)
        assertTrue(newMark.id != originalId)
        assertNull(newMark.refCaptureId)
        clock.set("2026-12-23T08:12:30+08:00")
        // Empty morning answers are allowed facts; completeness is displayed separately.
        val saved = repo.confirmAndSave() as ConfirmResult.Recorded
        assertFalse(saved.idempotent)
        assertEquals(1, saved.night.revision)
        assertEquals("2026-12-23", saved.night.data.wakeDate)
        assertNull(saved.night.data.attemptStartTime)
        assertEquals("08:12", saved.night.data.finalWakeTime)
        assertEquals("wake_confirmed", store.captures.last().kind)
        assertEquals(newMark.id, store.captures.last().refCaptureId)
        assertEquals(1, store.nights.size)
        assertCapturesValid()

        val repeated = repo.confirmAndSave() as ConfirmResult.Recorded
        assertTrue(repeated.idempotent)
        assertEquals(1, repeated.night.revision)
        assertEquals(1, store.nights.size)
        assertEquals(5, store.captures.size)
    }

    @Test
    fun fullAtoBCFlow_onlyExplicitConfirmCreatesCompleteNight_andConfirmIsIdempotent() = runBlocking {
        clock.set("2026-12-22T22:30:00+08:00")
        repo.saveDraft("2026-12-23", "baseline", "must", "08:15", "23:50")
        clock.set("2026-12-22T23:50:00+08:00")
        val started = repo.requestStartAttempt() as StartAttemptResult.Started
        assertEquals(clock.millis(), started.session.attemptStartedAtMs)
        assertEquals("2026-12-23", started.session.targetWakeDate)
        assertFalse(repo.saveCandidateWork(emptyWorkData())) // SLEEPING has no candidate yet
        assertEquals(DiaryPhase.Sleeping::class, repo.snapshot().phase::class)

        clock.set("2026-12-23T08:12:10+08:00")
        repo.markWake() as MarkWakeResult.Candidate
        assertEquals(0, store.nights.size) // candidate is not a formal night
        assertTrue(repo.saveCandidateWork(completeBWork()))
        val snapshot = repo.snapshot()
        val candidate = snapshot.phase as DiaryPhase.CandidateWake
        assertEquals("00:10", snapshot.workData!!.firstSleepyTime)
        assertEquals(0, store.nights.size) // auto-saved work is still not formal
        assertEquals(clock.millis(), candidate.candidateWakeAtMs)

        clock.set("2026-12-23T08:12:30+08:00")
        val saved = repo.confirmAndSave() as ConfirmResult.Recorded
        assertFalse(saved.idempotent)
        val night = saved.night
        assertEquals(1, night.revision)
        assertEquals("2026-12-23", night.data.wakeDate)
        assertEquals(1, night.data.entryNo)
        assertEquals("23:50", night.data.attemptStartTime)
        assertEquals("08:12", night.data.finalWakeTime)
        assertEquals("08:15", night.data.latestOutOfBed)
        assertEquals("23:50", night.data.plannedAttemptTime)
        assertEquals("baseline", night.data.phase)
        assertEquals("yes", night.data.caseA)
        assertEquals("no", night.data.caseB)
        assertEquals("yes", classifyA(night.data).wire)
        assertEquals("no", classifyB(night.data).wire)
        assertTrue(filled(night.data))
        assertTrue(isComplete(night.data))
        assertEquals(462, mainNetSleep(night.data))
        assertEquals(0, store.drafts.size)
        assertEquals(started.session.sessionId, night.sessionId)
        assertEquals(SessionStates.RECORDED, store.sessions.getValue(started.session.sessionId).state)
        assertNull(store.sessions.getValue(started.session.sessionId).workFieldsJson)
        assertEquals(listOf("attempt_started", "wake_marked", "wake_confirmed"), store.captures.map { it.kind })
        assertEquals(store.captures[1].id, store.captures[2].refCaptureId)
        assertCapturesValid()
        assertEquals("2026-12-23", store.meta!!.diaryStartDate)
        assertEquals(1, store.meta!!.metaRevision)

        val recorded = repo.snapshot()
        assertEquals(1, recorded.nights.size)
        assertEquals("2026-12-23", (recorded.phase as DiaryPhase.Recorded).night.data.wakeDate)
        val again = repo.confirmAndSave() as ConfirmResult.Recorded
        assertTrue(again.idempotent)
        assertEquals(1, again.night.revision)
        assertEquals(1, store.nights.size)
        assertEquals(3, store.captures.size)
        assertEquals(462, mainNetSleep(again.night.data))
    }

    @Test
    fun collision_returnsPreviewAndOnlyExplicitSelectedFieldsAreOverwritten() = runBlocking {
        // First create an existing Dec-24 record through the normal only-wake path.
        clock.set("2026-12-24T08:30:00+08:00")
        repo.markWake()
        repo.saveCandidateWork(emptyWorkData().copy(notes = "原记录"))
        val original = (repo.confirmAndSave() as ConfirmResult.Recorded).night
        assertEquals(1, original.revision)
        assertEquals("2026-12-24", store.meta!!.diaryStartDate)

        // Clock moves to Dec-23 10:00 (<noon): tentative target is Dec-23, which is free.
        clock.set("2026-12-23T10:00:00+08:00")
        assertEquals(DiaryPhase.Recorded::class, repo.snapshot().phase::class)
        val newSession = (repo.requestStartAttempt() as StartAttemptResult.Started).session
        assertTrue(newSession.sessionId != original.sessionId)
        assertEquals("2026-12-23", newSession.targetWakeDate)

        // Actual final wake is Dec-24 08:00 -> actual wake_date collides with existing Dec-24 row.
        clock.set("2026-12-24T07:30:00+08:00")
        repo.markWake()
        repo.saveCandidateWork(emptyWorkData().copy(notes = "候选新备注", firstSleepyTime = "00:10"))
        val collision = repo.confirmAndSave() as ConfirmResult.Collision
        assertEquals(original.id, collision.existing.id)
        assertEquals("2026-12-24", collision.existing.data.wakeDate)
        assertEquals(1, collision.existing.revision)
        assertEquals(
            listOf("attempt_start_time", "final_wake_time", "first_sleepy_time", "notes"),
            collision.changes.map { it.field }.sortedBy { it },
        )
        assertEquals("原记录", collision.existing.data.notes)
        assertNull(collision.existing.data.firstSleepyTime)
        assertEquals("候选新备注", collision.candidateData.notes)
        // No implicit write: still one record at rev 1 and the session remains a candidate.
        assertEquals(1, store.nights.size)
        assertEquals(1, store.nights.getValue("2026-12-24").revision)
        assertEquals("原记录", store.nights.getValue("2026-12-24").data.notes)
        assertEquals(SessionStates.CANDIDATE_WAKE, store.latestSession()!!.state)
        assertEquals(listOf("attempt_started", "wake_marked"), store.capturesForSession(newSession.sessionId).map { it.kind })

        // Stale expected revision is rejected as another collision with no write.
        val stale = repo.confirmAndSave(overwrite = OverwriteRequest(0, setOf("notes"))) as ConfirmResult.Collision
        assertEquals(original.id, stale.existing.id)
        assertEquals(1, store.nights.getValue("2026-12-24").revision)

        val overwritten = repo.confirmAndSave(overwrite = OverwriteRequest(1, setOf("notes"))) as ConfirmResult.Recorded
        assertFalse(overwritten.idempotent)
        assertEquals(2, overwritten.night.revision)
        assertEquals("候选新备注", overwritten.night.data.notes)
        assertNull(overwritten.night.data.firstSleepyTime) // not selected, not merged
        assertEquals("2026-12-24", overwritten.night.data.wakeDate)
        assertEquals(newSession.sessionId, overwritten.night.sessionId)
        assertEquals(1, store.nights.size)
        assertEquals(SessionStates.RECORDED, store.latestSession()!!.state)
        assertEquals("wake_confirmed", store.captures.last().kind)
        assertCapturesValid()
        val repeat = repo.confirmAndSave() as ConfirmResult.Recorded
        assertTrue(repeat.idempotent)
        assertEquals(2, repeat.night.revision)
    }

    @Test
    fun tombstone_canBeRevivedByConfirmAndSave_withMonotonicRevisionAndNewData() = runBlocking {
        clock.set("2026-12-24T08:30:00+08:00")
        repo.markWake()
        repo.saveCandidateWork(emptyWorkData().copy(notes = "已删除的旧记录"))
        val original = (repo.confirmAndSave() as ConfirmResult.Recorded).night
        val oldSessionId = original.sessionId
        assertEquals(1, original.revision)
        clock.set("2026-12-24T09:00:00+08:00")
        assertTrue(repo.deleteNight("2026-12-24"))
        assertFalse(repo.deleteNight("2026-12-24"))
        val tomb = store.nights.getValue("2026-12-24")
        assertEquals(2, tomb.revision)
        assertEquals(clock.millis(), tomb.deletedAtMs)
        assertEquals(oldSessionId, tomb.sessionId)
        assertTrue(repo.snapshot().phase is DiaryPhase.Idle)

        clock.set("2026-12-24T10:00:00+08:00")
        val newSession = (repo.markWake() as MarkWakeResult.Candidate).session
        repo.saveCandidateWork(emptyWorkData().copy(notes = "重新记录的新内容"))
        val revived = repo.confirmAndSave() as ConfirmResult.Recorded
        assertFalse(revived.idempotent)
        assertEquals(3, revived.night.revision)
        assertNull(revived.night.deletedAtMs)
        assertEquals("重新记录的新内容", revived.night.data.notes)
        assertEquals(clock.millis(), revived.night.updatedAtMs)
        assertEquals(original.createdAtMs, revived.night.createdAtMs)
        assertEquals(original.id, revived.night.id)
        assertEquals(newSession.sessionId, revived.night.sessionId)
        assertEquals("2026-12-24", revived.night.data.wakeDate)
        assertEquals(1, revived.night.data.entryNo)
        assertEquals(SessionStates.RECORDED, store.latestSession()!!.state)
        assertEquals("wake_confirmed", store.captures.last().kind)
        assertTrue(repo.snapshot().phase is DiaryPhase.Recorded)
        assertEquals(listOf("2026-12-24"), repo.snapshot().nights.filter { it.deletedAtMs == null }.map { it.data.wakeDate })
        assertCapturesValid()
    }

    @Test
    fun deleteSameDay_thenStartAttemptAndConfirmSave_revivesTombstoneWithMonotonicRevision() = runBlocking {
        clock.set("2026-12-28T07:30:00+08:00")
        repo.markWake()
        repo.saveCandidateWork(emptyWorkData().copy(notes = "旧记录", sleepQuality = "poor"))
        val original = (repo.confirmAndSave() as ConfirmResult.Recorded).night
        assertEquals("2026-12-28", original.data.wakeDate)
        assertEquals(1, original.revision)

        clock.set("2026-12-28T08:00:00+08:00")
        assertTrue(repo.deleteNight("2026-12-28"))
        assertTrue(repo.snapshot().nights.none { it.deletedAtMs == null && it.data.wakeDate == "2026-12-28" })
        assertTrue(repo.snapshot().phase is DiaryPhase.Idle)

        // Before noon on 2026-12-28, targetWakeDateAt is 2026-12-28 (tombstone only): startAttempt must succeed.
        clock.set("2026-12-28T09:00:00+08:00")
        repo.saveDraft("2026-12-28", "observe", "free", null, "09:00")
        val started = repo.requestStartAttempt(
            answers = emptyWorkData().copy(bedtimeSleepiness = "sleepy", notes = "重新开始睡"),
        ) as StartAttemptResult.Started
        assertEquals("2026-12-28", started.session.targetWakeDate)
        assertEquals(DiaryPhase.Sleeping::class, repo.snapshot().phase::class)

        clock.set("2026-12-28T11:15:00+08:00")
        repo.markWake() as MarkWakeResult.Candidate
        val work = repo.snapshot().workData!!
        repo.saveCandidateWork(work.copy(sleepQuality = "good", rested = "fresh", notes = "删除后重记"))
        val revived = repo.confirmAndSave() as ConfirmResult.Recorded
        assertFalse(revived.idempotent)
        assertEquals("2026-12-28", revived.night.data.wakeDate)
        assertEquals(3, revived.night.revision)
        assertNull(revived.night.deletedAtMs)
        assertEquals(original.id, revived.night.id)
        assertEquals(original.createdAtMs, revived.night.createdAtMs)
        assertEquals(started.session.sessionId, revived.night.sessionId)
        assertEquals("09:00", revived.night.data.attemptStartTime)
        assertEquals("11:15", revived.night.data.finalWakeTime)
        assertEquals("sleepy", revived.night.data.bedtimeSleepiness)
        assertEquals("good", revived.night.data.sleepQuality)
        assertEquals("删除后重记", revived.night.data.notes)
        assertEquals(0, store.drafts.size)
        assertEquals(1, store.nights.size)
        assertEquals(listOf("2026-12-28"), repo.snapshot().nights.filter { it.deletedAtMs == null }.map { it.data.wakeDate })
        assertCapturesValid()
    }

    @Test
    fun saveRecord_isRevisionControlled_normalizesInput_keepsNegativeRaw_andRejectsInvalid() = runBlocking {
        clock.set("2026-12-24T08:30:00+08:00")
        repo.markWake()
        val saved = (repo.confirmAndSave() as ConfirmResult.Recorded).night
        assertEquals(1, saved.revision)
        val originalId = saved.id
        val createdAt = saved.createdAtMs

        clock.set("2026-12-24T09:00:00+08:00")
        val edited = saved.data.copy(
            notes = "  edited note  ",
            restless = "pre_sleep",
            firstSleepyTime = "00:10",
            postponeReason = "busy_but_sleepy",
            morningRequirement = "must",
            latestOutOfBed = "08:15",
            phase = "baseline",
            finalWakeReason = "alarm",
            wantSleepMore = "yes",
            attemptStartTime = "08:00",
            sleepLatencyMin = 25,
            nightAwakeMin = 15,
            sleepiness0To10 = 7,
            kneePain = "mild",
            lastNightStatus = "as_usual",
            leaveBedTime = "08:15",
        )
        val firstSave = repo.saveRecord("2026-12-24", edited) as SaveNightResult.Saved
        assertEquals(2, firstSave.night.revision)
        assertEquals(clock.millis(), firstSave.night.updatedAtMs)
        assertEquals(createdAt, firstSave.night.createdAtMs)
        assertEquals(originalId, firstSave.night.id)
        assertEquals("edited note", firstSave.night.data.notes)
        assertEquals("yes", firstSave.night.data.caseB)
        assertTrue(isComplete(firstSave.night.data))
        assertEquals(1, store.nights.size)

        val same = repo.saveRecord("2026-12-24", firstSave.night.data) as SaveNightResult.Unchanged
        assertEquals(2, same.night.revision)
        assertEquals(2, store.nights.getValue("2026-12-24").revision)

        val invalid = repo.saveRecord("2026-12-24", firstSave.night.data.copy(restless = "pre_sleep;none")) as SaveNightResult.Invalid
        assertTrue(invalid.issues.any { it.path == "restless" })
        assertEquals(2, store.nights.getValue("2026-12-24").revision)
        assertEquals("pre_sleep", store.nights.getValue("2026-12-24").data.restless)

        clock.set("2026-12-24T09:05:00+08:00")
        val negative = repo.saveRecord(
            "2026-12-24",
            firstSave.night.data.copy(attemptStartTime = "08:00", sleepLatencyMin = 0, finalWakeTime = "06:00", nightAwakeMin = 120, leaveBedTime = null),
        ) as SaveNightResult.Saved
        assertEquals(3, negative.night.revision)
        assertEquals(-240, mainNetSleep(negative.night.data))
        assertFalse(negative.night.data.notes.isNullOrBlank())
        assertTrue(repo.saveRecord("2026-12-25", negative.night.data) is SaveNightResult.NotFound)

        clock.set("2026-12-24T09:10:00+08:00")
        assertTrue(repo.deleteNight("2026-12-24"))
        val deleted = store.nights.getValue("2026-12-24")
        assertEquals(4, deleted.revision)
        assertEquals(clock.millis(), deleted.deletedAtMs)
        assertFalse(repo.deleteNight("2026-12-24"))
        assertTrue(repo.saveRecord("2026-12-24", negative.night.data) is SaveNightResult.NotFound)
    }

    @Test
    fun newNightAfterRecorded_createsSecondSession_notSecondRecordForSameDate() = runBlocking {
        clock.set("2026-12-24T08:30:00+08:00")
        repo.markWake()
        val first = (repo.confirmAndSave() as ConfirmResult.Recorded).night
        assertEquals(1, store.sessions.size)
        // After breakfast before noon planning target is tomorrow; start is allowed because Dec-25 is free.
        clock.set("2026-12-24T22:50:00+08:00")
        val started = repo.requestStartAttempt() as StartAttemptResult.Started
        assertEquals("2026-12-25", started.session.targetWakeDate)
        assertTrue(started.session.sessionId != first.sessionId)
        assertEquals(2, store.sessions.size)
        assertEquals(1, store.nights.size)
        assertEquals(SessionStates.SLEEPING, store.latestSession()!!.state)
        assertEquals(DiaryPhase.Sleeping::class, repo.snapshot().phase::class)
    }

    @Test
    fun targetDateOccupied_blocksNewSession_andChangeTargetLinksAnotherDraft() = runBlocking {
        clock.set("2026-12-24T08:30:00+08:00")
        repo.markWake()
        val night = (repo.confirmAndSave() as ConfirmResult.Recorded).night
        assertEquals("2026-12-24", night.data.wakeDate)
        // Before noon on Dec-24 target would be Dec-24 which already has an active record.
        clock.set("2026-12-24T10:00:00+08:00")
        val blocked = repo.requestStartAttempt() as StartAttemptResult.TargetOccupied
        assertEquals("2026-12-24", blocked.targetWakeDate)
        assertFalse(blocked.tombstone)
        assertEquals(1, store.sessions.size)
        assertTrue(repo.snapshot().phase is DiaryPhase.Recorded)

        // A later night can start normally and its tentative target may be explicitly changed.
        clock.set("2026-12-25T00:20:00+08:00")
        repo.saveDraft("2026-12-26", "observe", "free", null, "00:00")
        repo.saveDraft("2026-12-25", "observe", "free", null, "00:00")
        val started = repo.requestStartAttempt() as StartAttemptResult.Started
        assertEquals("2026-12-25", started.session.targetWakeDate)
        assertTrue(repo.changeTargetWakeDate(started.session.sessionId, LocalDate.of(2026, 12, 26)))
        val changed = repo.snapshot().phase as DiaryPhase.Sleeping
        assertEquals("2026-12-26", changed.session.targetWakeDate)
        assertEquals("2026-12-26", changed.session.draftTargetWakeDate)
        assertEquals("2026-12-26", repo.snapshot().draft!!.targetWakeDate)
        assertEquals(listOf("attempt_started"), store.capturesForSession(started.session.sessionId).map { it.kind })
    }

    @Test
    fun explicitDiaryStartReset_recomputesAllNightsAndTombstones_andBumpsMetaRevision() = runBlocking {
        clock.set("2026-12-24T08:30:00+08:00")
        repo.markWake()
        val first = (repo.confirmAndSave() as ConfirmResult.Recorded).night
        assertEquals(1, first.data.entryNo)
        assertEquals("2026-12-24", store.meta!!.diaryStartDate)
        assertEquals(1, store.meta!!.metaRevision)

        clock.set("2026-12-25T08:30:00+08:00")
        repo.markWake()
        val second = (repo.confirmAndSave() as ConfirmResult.Recorded).night
        assertEquals(2, second.data.entryNo)
        assertEquals(1, store.meta!!.metaRevision)
        assertTrue(repo.deleteNight("2026-12-25"))
        clock.set("2026-12-25T09:00:00+08:00")
        val secondTomb = store.nights.getValue("2026-12-25")
        assertEquals(2, secondTomb.revision)
        // Same start is a no-op; moving the start later than the earliest night would create
        // non-positive entry_no values and must be rejected before any write.
        assertEquals(0, repo.resetDiaryStartDate(LocalDate.of(2026, 12, 24)))
        assertEquals(1, store.meta!!.metaRevision)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repo.resetDiaryStartDate(LocalDate.of(2026, 12, 26)) }
        }
        assertEquals("2026-12-24", store.meta!!.diaryStartDate)
        assertEquals(1, store.meta!!.metaRevision)

        val changed = repo.resetDiaryStartDate(LocalDate.of(2026, 12, 23))
        assertEquals(2, changed)
        val firstAfter = store.nights.getValue("2026-12-24")
        val tombAfter = store.nights.getValue("2026-12-25")
        assertEquals(2, firstAfter.data.entryNo)
        assertEquals(2, firstAfter.revision)
        assertEquals(3, tombAfter.data.entryNo)
        assertEquals(3, tombAfter.revision)
        assertNotNull(tombAfter.deletedAtMs) // tombstone remains deleted
        assertEquals("2026-12-23", store.meta!!.diaryStartDate)
        assertEquals(2, store.meta!!.metaRevision)

        // Dec-23 has no formal row yet, and the reset start is Dec-23 -> entry 1 is legal.
        repo.saveDraft("2026-12-23", "baseline", "free", null, "00:00")
        repo.requestStartAttempt(LocalDate.of(2026, 12, 23)) as StartAttemptResult.Started
        clock.set("2026-12-23T00:10:00+08:00")
        repo.markWake() as MarkWakeResult.Candidate
        val third = repo.confirmAndSave() as ConfirmResult.Recorded
        assertEquals("2026-12-23", third.night.data.wakeDate)
        assertEquals(1, third.night.data.entryNo)
        assertEquals("2026-12-23", store.meta!!.diaryStartDate)
    }
}
