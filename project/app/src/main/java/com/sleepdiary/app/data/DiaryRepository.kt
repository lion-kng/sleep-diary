package com.sleepdiary.app.data

import com.sleepdiary.app.data.local.DiaryStore
import com.sleepdiary.app.data.local.entity.CaptureEntity
import com.sleepdiary.app.data.local.entity.toDomain
import com.sleepdiary.app.data.local.entity.toEntity
import com.sleepdiary.app.data.local.entity.MetaEntity
import com.sleepdiary.app.data.local.entity.NightDraftEntity
import com.sleepdiary.app.data.local.entity.NightEntity
import com.sleepdiary.app.data.local.entity.SessionStates
import com.sleepdiary.app.data.local.entity.SleepSessionEntity
import com.sleepdiary.app.domain.CONTRACT_ZONE
import com.sleepdiary.app.domain.CONTRACT_ZONE_TEXT
import com.sleepdiary.app.domain.IssueSeverity
import com.sleepdiary.app.domain.NightData
import com.sleepdiary.app.domain.forPreviousDay
import com.sleepdiary.app.domain.ValidationIssue
import com.sleepdiary.app.domain.formatEpochMs
import com.sleepdiary.app.domain.formatLocalWall
import com.sleepdiary.app.domain.normalizeUserTextFields
import com.sleepdiary.app.domain.targetWakeDateAt
import com.sleepdiary.app.domain.validateData
import com.sleepdiary.app.domain.withDerived
import com.sleepdiary.app.export.BackupArchiveData
import com.sleepdiary.app.export.BackupMeta
import com.sleepdiary.app.export.BACKUP_SCHEMA_VERSION
import com.sleepdiary.app.export.NightEnvelope
import com.sleepdiary.app.export.WorkDraft
import com.sleepdiary.app.export.WorkSession
import com.sleepdiary.app.export.WorkSnapshot
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

sealed interface DiaryPhase {
    data object Idle : DiaryPhase
    data class Sleeping(val session: SleepSessionEntity) : DiaryPhase
    data class CandidateWake(val session: SleepSessionEntity, val candidateWakeAtMs: Long) : DiaryPhase
    data class Recorded(val session: SleepSessionEntity, val night: NightEntity) : DiaryPhase
}

data class DiarySnapshot(
    val phase: DiaryPhase,
    val planningDate: LocalDate,
    val draft: NightDraftEntity?,
    val workData: NightData?,
    val nights: List<NightEntity>,
    val diaryStartDate: LocalDate?,
    val metaRevision: Int,
    val drafts: List<NightDraftEntity> = emptyList(),
)

sealed interface StartAttemptResult {
    data class Started(val session: SleepSessionEntity) : StartAttemptResult
    data class UpdateAttemptPrompt(val session: SleepSessionEntity) : StartAttemptResult
    data class TargetOccupied(val targetWakeDate: String, val tombstone: Boolean) : StartAttemptResult
}

sealed interface MarkWakeResult {
    data class Candidate(val session: SleepSessionEntity) : MarkWakeResult
    data class UpdateCandidatePrompt(val session: SleepSessionEntity) : MarkWakeResult
}

data class NightFieldChange(
    val field: String,
    val oldDisplay: String,
    val newDisplay: String,
)

data class OverwriteRequest(
    val expectedRevision: Int,
    val fields: Set<String>,
)

sealed interface ConfirmResult {
    data class Recorded(val night: NightEntity, val idempotent: Boolean) : ConfirmResult
    data class Collision(
        val existing: NightEntity,
        val candidateData: NightData,
        val changes: List<NightFieldChange>,
    ) : ConfirmResult
    data class TombstoneExists(val existing: NightEntity, val candidateData: NightData) : ConfirmResult
    data class EntryBeforeStart(val wakeDate: LocalDate, val diaryStartDate: LocalDate) : ConfirmResult
    data class Invalid(val issues: List<ValidationIssue>) : ConfirmResult
    data object NoCandidate : ConfirmResult
}

sealed interface SaveNightResult {
    data class Saved(val night: NightEntity) : SaveNightResult
    data class Unchanged(val night: NightEntity) : SaveNightResult
    data class Invalid(val issues: List<ValidationIssue>) : SaveNightResult
    data object NotFound : SaveNightResult
}

data class RestoreCounts(
    val nights: Int,
    val tombstones: Int,
    val captures: Int,
    val drafts: Int,
    val sessions: Int,
)

sealed interface RestoreResult {
    data class NeedsConfirmation(val existingNights: Int, val existingDrafts: Int, val existingSessions: Int) : RestoreResult
    data class Restored(val counts: RestoreCounts) : RestoreResult
}

/** Controlled M2 command layer: every operation takes the repository mutex and one DB transaction. */
class DiaryRepository(
    private val store: DiaryStore,
    private val clock: Clock = Clock.systemUTC(),
    private val zone: ZoneId = CONTRACT_ZONE,
) {
    private val mutex = Mutex()
    private val workJson = Json {
        encodeDefaults = true
        explicitNulls = true
        ignoreUnknownKeys = true
    }

    suspend fun snapshot(): DiarySnapshot = mutex.withLock {
        store.transaction {
            val latest = latestSession()
            val nowDate = clock.instant().asContractDate()
            val meta = getMeta()
            val startDate = meta?.diaryStartDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val allDrafts = allDrafts()
            when {
                latest == null -> idleSnapshot(nowDate, null, meta, startDate)
                latest.state == SessionStates.SLEEPING -> {
                    val draft = draftFor(latest, nowDate)
                    DiarySnapshot(
                        phase = DiaryPhase.Sleeping(latest),
                        planningDate = LocalDate.parse(latest.targetWakeDate),
                        draft = draft,
                        workData = latest.workFieldsJson?.let(::decodeWork),
                        nights = allNights(),
                        diaryStartDate = startDate,
                        metaRevision = meta?.metaRevision ?: 0,
                        drafts = allDrafts,
                    )
                }
                latest.state == SessionStates.CANDIDATE_WAKE -> {
                    val candidateAt = latest.candidateWakeAtMs
                    if (candidateAt == null) {
                        idleSnapshot(nowDate, null, meta, startDate)
                    } else {
                        DiarySnapshot(
                            phase = DiaryPhase.CandidateWake(latest, candidateAt),
                            planningDate = LocalDate.parse(latest.targetWakeDate),
                            draft = draftFor(latest, nowDate),
                            workData = decodeWork(latest.workFieldsJson),
                            nights = allNights(),
                            diaryStartDate = startDate,
                            metaRevision = meta?.metaRevision ?: 0,
                            drafts = allDrafts,
                        )
                    }
                }
                latest.state == SessionStates.RECORDED -> {
                    val night = findNightBySessionId(latest.sessionId)
                    if (night != null && night.deletedAtMs == null) {
                        DiarySnapshot(
                            phase = DiaryPhase.Recorded(latest, night),
                            planningDate = planningDateForRecorded(nowDate),
                            draft = getDraft(planningDateForRecorded(nowDate).toString()),
                            workData = null,
                            nights = allNights(),
                            diaryStartDate = startDate,
                            metaRevision = meta?.metaRevision ?: 0,
                            drafts = allDrafts,
                        )
                    } else {
                        idleSnapshot(nowDate, null, meta, startDate)
                    }
                }
                else -> idleSnapshot(nowDate, null, meta, startDate)
            }
        }
    }

    private suspend fun DiaryStore.idleSnapshot(
        nowDate: LocalDate,
        ignored: Unit? = null,
        meta: MetaEntity?,
        startDate: LocalDate?,
    ): DiarySnapshot {
        val planned = targetWakeDateAt(clock.instant(), zone)
        return DiarySnapshot(
            phase = DiaryPhase.Idle,
            planningDate = planned,
            draft = getDraft(planned.toString()),
            workData = null,
            nights = allNights(),
            diaryStartDate = startDate,
            metaRevision = meta?.metaRevision ?: 0,
            drafts = allDrafts(),
        )
    }

    private suspend fun DiaryStore.draftFor(session: SleepSessionEntity, nowDate: LocalDate): NightDraftEntity? =
        getDraft(session.draftTargetWakeDate ?: session.targetWakeDate)
            ?: getDraft(session.targetWakeDate)
            ?: getDraft(nowDate.toString())

    private fun planningDateForRecorded(today: LocalDate): LocalDate {
        // After recording a wake-up, "tonight" means the next wake date; at/after noon the same
        // contract rule already gives tomorrow, before noon we explicitly advance to tomorrow.
        val now = clock.instant().asContractOffset()
        return if (now.toLocalDate() == today && now.toLocalTime().isBefore(LocalTime.NOON)) today.plusDays(1)
        else targetWakeDateAt(clock.instant(), zone)
    }

    suspend fun saveDraft(
        targetWakeDate: String,
        phase: String?,
        morningRequirement: String?,
        latestOutOfBed: String?,
        plannedAttemptTime: String?,
        previousTargetDate: String? = null,
    ): NightDraftEntity = mutex.withLock {
        val target = LocalDate.parse(targetWakeDate)
        val nowMs = clock.millis()
        store.transaction {
            if (previousTargetDate != null && previousTargetDate != targetWakeDate) deleteDraft(previousTargetDate)
            val old = getDraft(targetWakeDate)
            val draft = NightDraftEntity(
                targetWakeDate = target.toString(),
                phase = normalizeOptional(phase),
                morningRequirement = normalizeOptional(morningRequirement),
                latestOutOfBed = normalizeOptional(latestOutOfBed),
                plannedAttemptTime = normalizeOptional(plannedAttemptTime),
                createdAtMs = old?.createdAtMs ?: nowMs,
                updatedAtMs = nowMs,
            )
            saveDraft(draft)
            draft
        }
    }

    suspend fun requestStartAttempt(targetOverride: LocalDate? = null, answers: NightData? = null): StartAttemptResult = mutex.withLock {
        val nowMs = clock.millis()
        val target = targetOverride ?: targetWakeDateAt(clock.instant(), zone)
        store.transaction {
            val latest = latestSession()
            if (latest != null && (latest.state == SessionStates.SLEEPING || latest.state == SessionStates.CANDIDATE_WAKE)) {
                return@transaction StartAttemptResult.UpdateAttemptPrompt(latest)
            }
            val existing = findNight(target.toString())
            if (existing != null) {
                return@transaction StartAttemptResult.TargetOccupied(target.toString(), existing.deletedAtMs != null)
            }
            val sessionId = UUID.randomUUID().toString()
            val draft = getDraft(target.toString())
            val session = SleepSessionEntity(
                sessionId = sessionId,
                attemptStartedAtMs = nowMs,
                targetWakeDate = target.toString(),
                draftTargetWakeDate = draft?.targetWakeDate,
                candidateWakeAtMs = null,
                state = SessionStates.SLEEPING,
                workFieldsJson = answers?.let { workJson.encodeToString(it.copy(wakeDate = target.toString()).forPreviousDay(target.minusDays(1))) },
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
            )
            saveSession(session)
            appendCapture(newCapture(sessionId, "attempt_started", null, nowMs))
            StartAttemptResult.Started(session)
        }
    }

    /** Explicit confirmation after the UI showed the old start time. Never called implicitly. */
    suspend fun confirmUpdateAttempt(): SleepSessionEntity? = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val latest = latestSession() ?: return@transaction null
            if (latest.state != SessionStates.SLEEPING && latest.state != SessionStates.CANDIDATE_WAKE) {
                return@transaction null
            }
            val updated = latest.copy(attemptStartedAtMs = nowMs, updatedAtMs = nowMs)
            saveSession(updated)
            appendCapture(newCapture(latest.sessionId, "attempt_updated", null, nowMs))
            updated
        }
    }

    suspend fun markWake(): MarkWakeResult = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val latest = latestSession()
            when {
                latest != null && latest.state == SessionStates.CANDIDATE_WAKE ->
                    MarkWakeResult.UpdateCandidatePrompt(latest)
                latest != null && latest.state == SessionStates.SLEEPING -> {
                    val updated = latest.copy(
                        candidateWakeAtMs = nowMs,
                        state = SessionStates.CANDIDATE_WAKE,
                        updatedAtMs = nowMs,
                    )
                    saveSession(updated)
                    appendCapture(newCapture(updated.sessionId, "wake_marked", null, nowMs))
                    MarkWakeResult.Candidate(updated)
                }
                else -> {
                    val candidateDate = clock.instant().asContractDate()
                    val draft = getDraft(candidateDate.toString())
                    val session = SleepSessionEntity(
                        sessionId = UUID.randomUUID().toString(),
                        attemptStartedAtMs = null,
                        targetWakeDate = candidateDate.toString(),
                        draftTargetWakeDate = draft?.targetWakeDate,
                        candidateWakeAtMs = nowMs,
                        state = SessionStates.CANDIDATE_WAKE,
                        workFieldsJson = null,
                        createdAtMs = nowMs,
                        updatedAtMs = nowMs,
                    )
                    saveSession(session)
                    appendCapture(newCapture(session.sessionId, "wake_marked", null, nowMs))
                    MarkWakeResult.Candidate(session)
                }
            }
        }
    }

    suspend fun confirmUpdateCandidate(): SleepSessionEntity? = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val latest = latestSession() ?: return@transaction null
            if (latest.state != SessionStates.CANDIDATE_WAKE) return@transaction null
            val ref = activeWakeMarkedReference(latest.sessionId) ?: return@transaction null
            val updated = latest.copy(candidateWakeAtMs = nowMs, updatedAtMs = nowMs)
            saveSession(updated)
            appendCapture(newCapture(latest.sessionId, "wake_updated", ref, nowMs))
            updated
        }
    }

    /**
     * Replace the candidate wake time with an explicitly entered instant (the UI's date/time dialog).
     * Same append-only wake_updated event as a confirmed "now" update; no business field is derived
     * from captures.
     */
    suspend fun updateCandidateWakeAt(explicitEpochMs: Long): SleepSessionEntity? = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val latest = latestSession() ?: return@transaction null
            if (latest.state != SessionStates.CANDIDATE_WAKE) return@transaction null
            val ref = activeWakeMarkedReference(latest.sessionId) ?: return@transaction null
            val updated = latest.copy(candidateWakeAtMs = explicitEpochMs, updatedAtMs = nowMs)
            saveSession(updated)
            appendCapture(newCapture(latest.sessionId, "wake_updated", ref, nowMs, occurredMs = explicitEpochMs))
            updated
        }
    }

    // A cancellation closes only the explicitly selected unconfirmed session. Its audit stays local.
    suspend fun cancelPending(sessionId: String): Boolean = mutex.withLock {
        store.transaction {
            val session = latestSession() ?: return@transaction false
            if (session.sessionId != sessionId ||
                session.state !in setOf(SessionStates.SLEEPING, SessionStates.CANDIDATE_WAKE))
                return@transaction false
            saveSession(session.copy(state = "CANCELLED", updatedAtMs = clock.millis()))
            true
        }
    }

    suspend fun revertWake(): SleepSessionEntity? = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val latest = latestSession() ?: return@transaction null
            if (latest.state != SessionStates.CANDIDATE_WAKE) return@transaction null
            val ref = activeWakeMarkedReference(latest.sessionId) ?: return@transaction null
            val updated = latest.copy(
                candidateWakeAtMs = null,
                state = SessionStates.SLEEPING,
                updatedAtMs = nowMs,
            )
            saveSession(updated)
            appendCapture(newCapture(latest.sessionId, "wake_reverted", ref, nowMs))
            updated
        }
    }

    suspend fun saveCandidateWork(work: NightData): Boolean = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val latest = latestSession()
            if (latest == null || latest.state != SessionStates.CANDIDATE_WAKE) return@transaction false
            saveSession(latest.copy(workFieldsJson = workJson.encodeToString(work), updatedAtMs = nowMs))
            true
        }
    }

    /**
     * Only explicit confirm creates formal data. If the actual wake_date collides with an existing
     * active record, no write happens and a changed-field preview is returned. If the caller passes
     * [overwrite], only the selected mutable field keys from the candidate are applied; no implicit
     * field-by-field merge exists. Tombstones always require restoreTombstone instead.
     */
    suspend fun confirmAndSave(
        workOverride: NightData? = null,
        overwrite: OverwriteRequest? = null,
    ): ConfirmResult = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val latest = latestSession() ?: return@transaction ConfirmResult.NoCandidate
            if (latest.state == SessionStates.RECORDED) {
                val night = findNightBySessionId(latest.sessionId)
                return@transaction if (night != null) {
                    ConfirmResult.Recorded(night, idempotent = true)
                } else {
                    ConfirmResult.NoCandidate
                }
            }
            if (latest.state != SessionStates.CANDIDATE_WAKE) return@transaction ConfirmResult.NoCandidate
            val candidateAt = latest.candidateWakeAtMs ?: return@transaction ConfirmResult.NoCandidate
            var session = latest
            if (workOverride != null) {
                session = session.copy(workFieldsJson = workJson.encodeToString(workOverride))
                saveSession(session)
            }
            val draft = session.draftTargetWakeDate?.let { getDraft(it) } ?: getDraft(session.targetWakeDate)
            val wakeDate = Instant.ofEpochMilli(candidateAt).atZone(zone).toLocalDate()
            val wakeDateText = wakeDate.toString()
            val candidateData = buildCandidateData(session, draft, wakeDate)
            val meta = getMeta()
            val startDate = meta?.diaryStartDate?.let { LocalDate.parse(it) } ?: wakeDate
            if (wakeDate.isBefore(startDate)) {
                return@transaction ConfirmResult.EntryBeforeStart(wakeDate, startDate)
            }
            val normalizedCandidate = try {
                withDerived(normalizeUserTextFields(candidateData), startDate)
            } catch (e: IllegalArgumentException) {
                return@transaction ConfirmResult.Invalid(
                    listOf(ValidationIssue("restless", e.message ?: "Invalid restless value")),
                )
            }
            val validationErrors = validateData(normalizedCandidate, startDate).filter { it.severity == IssueSeverity.ERROR }
            if (validationErrors.isNotEmpty()) return@transaction ConfirmResult.Invalid(validationErrors)

            val existing = findNight(wakeDateText)
            val ref = activeWakeMarkedReference(session.sessionId)
            if (existing != null) {
                if (existing.deletedAtMs != null) {
                    return@transaction ConfirmResult.TombstoneExists(existing, normalizedCandidate)
                }
                val changes = diffMutableFields(existing.data, normalizedCandidate)
                if (overwrite == null) {
                    return@transaction ConfirmResult.Collision(existing, normalizedCandidate, changes)
                }
                val acceptedOverwrite: OverwriteRequest = overwrite
                if (acceptedOverwrite.expectedRevision != existing.revision || acceptedOverwrite.fields.isEmpty() ||
                    !acceptedOverwrite.fields.all { it in MUTABLE_FIELD_KEYS }
                ) {
                    return@transaction ConfirmResult.Collision(existing.copy(revision = existing.revision), normalizedCandidate, changes)
                }
                val mergedRaw = applySelectedFields(existing.data, normalizedCandidate, acceptedOverwrite.fields)
                val merged = try {
                    withDerived(normalizeUserTextFields(mergedRaw), startDate)
                } catch (e: IllegalArgumentException) {
                    return@transaction ConfirmResult.Invalid(
                        listOf(ValidationIssue("restless", e.message ?: "Invalid restless value")),
                    )
                }
                val mergedErrors = validateData(merged, startDate).filter { it.severity == IssueSeverity.ERROR }
                if (mergedErrors.isNotEmpty()) return@transaction ConfirmResult.Invalid(mergedErrors)
                if (merged == existing.data) {
                    return@transaction ConfirmResult.Collision(existing, normalizedCandidate, changes)
                }
                val updated = existing.copy(
                    data = merged,
                    sessionId = session.sessionId,
                    revision = existing.revision + 1,
                    updatedAtMs = nowMs,
                )
                updateNight(updated)
                markRecorded(session, ref, nowMs)
                if (draft != null) deleteDraft(draft.targetWakeDate)
                return@transaction ConfirmResult.Recorded(updated, idempotent = false)
            }

            var updatedMeta = meta
            if (meta?.diaryStartDate == null) {
                val base = meta ?: MetaEntity(metaRevision = 0, diaryStartDate = null, createdAtMs = nowMs, updatedAtMs = nowMs)
                updatedMeta = base.copy(
                    diaryStartDate = wakeDateText,
                    metaRevision = base.metaRevision + 1,
                    updatedAtMs = nowMs,
                )
                saveMeta(updatedMeta)
            }
            val night = NightEntity(
                data = normalizedCandidate,
                sessionId = session.sessionId,
                revision = 1,
                deletedAtMs = null,
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
            )
            val id = insertNight(night)
            val inserted = night.copy(id = id)
            markRecorded(session, ref, nowMs)
            if (draft != null) deleteDraft(draft.targetWakeDate)
            ConfirmResult.Recorded(inserted, idempotent = false)
        }
    }

    /** Explicit user resurrection of a same-date tombstone: keeps its stored data, undeletes. */
    suspend fun restoreTombstone(expectedRevision: Int): ConfirmResult = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val latest = latestSession() ?: return@transaction ConfirmResult.NoCandidate
            if (latest.state == SessionStates.RECORDED) {
                val existingIdempotent = findNightBySessionId(latest.sessionId)
                if (existingIdempotent != null) return@transaction ConfirmResult.Recorded(existingIdempotent, true)
            }
            if (latest.state != SessionStates.CANDIDATE_WAKE) return@transaction ConfirmResult.NoCandidate
            val candidateAt = latest.candidateWakeAtMs ?: return@transaction ConfirmResult.NoCandidate
            val wakeDate = Instant.ofEpochMilli(candidateAt).atZone(zone).toLocalDate().toString()
            val existing = findNight(wakeDate) ?: return@transaction ConfirmResult.NoCandidate
            if (existing.deletedAtMs == null) return@transaction ConfirmResult.NoCandidate
            if (existing.revision != expectedRevision) {
                return@transaction ConfirmResult.TombstoneExists(existing, buildCandidateData(latest, null, LocalDate.parse(wakeDate)))
            }
            val restored = existing.copy(
                sessionId = latest.sessionId,
                deletedAtMs = null,
                revision = existing.revision + 1,
                updatedAtMs = nowMs,
            )
            updateNight(restored)
            val ref = activeWakeMarkedReference(latest.sessionId)
            saveSession(
                latest.copy(
                    state = SessionStates.RECORDED,
                    workFieldsJson = null,
                    draftTargetWakeDate = null,
                    updatedAtMs = nowMs,
                ),
            )
            appendCapture(newCapture(latest.sessionId, "wake_confirmed", ref, nowMs))
            latest.draftTargetWakeDate?.let { deleteDraft(it) }
            ConfirmResult.Recorded(restored, idempotent = false)
        }
    }

    suspend fun saveRecord(wakeDate: String, edited: NightData): SaveNightResult = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val existing = findNight(wakeDate) ?: return@transaction SaveNightResult.NotFound
            if (existing.deletedAtMs != null) return@transaction SaveNightResult.NotFound
            val meta = getMeta()
            val start = meta?.diaryStartDate?.let { LocalDate.parse(it) } ?: existing.data.wakeLocalDate()
            val normalized = normalizeUserTextFields(edited.copy(wakeDate = existing.data.wakeDate))
            val derived = try {
                withDerived(normalized, start)
            } catch (e: IllegalArgumentException) {
                return@transaction SaveNightResult.Invalid(
                    listOf(ValidationIssue("restless", e.message ?: "Invalid restless value")),
                )
            }
            val errors = validateData(derived, start).filter { it.severity == IssueSeverity.ERROR }
            if (errors.isNotEmpty()) return@transaction SaveNightResult.Invalid(errors)
            if (derived == existing.data) return@transaction SaveNightResult.Unchanged(existing)
            val updated = existing.copy(data = derived, revision = existing.revision + 1, updatedAtMs = nowMs)
            updateNight(updated)
            SaveNightResult.Saved(updated)
        }
    }

    suspend fun deleteNight(wakeDate: String): Boolean = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val existing = findNight(wakeDate) ?: return@transaction false
            if (existing.deletedAtMs != null) return@transaction false
            updateNight(existing.copy(deletedAtMs = nowMs, revision = existing.revision + 1, updatedAtMs = nowMs))
            true
        }
    }

    /**
     * Explicit diary-start-date reset: recomputes entry_no for every affected night (tombstones
     * included) and bumps each changed night's revision plus the independent meta_revision.
     */
    suspend fun resetDiaryStartDate(newStart: LocalDate): Int = mutex.withLock {
        store.transaction { moveStart(newStart, clock.millis()) }
    }

    private suspend fun DiaryStore.moveStart(newStart: LocalDate, nowMs: Long): Int {
            val old = getMeta()
            if (old?.diaryStartDate == newStart.toString()) return 0
            val all = allNights()
            val earliest = all.minOfOrNull { it.data.wakeLocalDate() }
            if (earliest != null && newStart.isAfter(earliest)) {
                throw IllegalArgumentException("Diary start cannot be later than the earliest night ($earliest)")
            }
            val base = old ?: MetaEntity(metaRevision = 0, diaryStartDate = null, createdAtMs = nowMs, updatedAtMs = nowMs)
            saveMeta(
                base.copy(
                    diaryStartDate = newStart.toString(),
                    metaRevision = base.metaRevision + 1,
                    updatedAtMs = nowMs,
                ),
            )
            var changed = 0
            for (night in all) {
                val derived = withDerived(night.data, newStart)
                if (derived != night.data) {
                    updateNight(night.copy(data = derived, revision = night.revision + 1, updatedAtMs = nowMs))
                    changed++
                }
            }
            return changed
    }

    /** Backfill has no invented captures or times and never replaces an existing date. */
    suspend fun backfill(day: LocalDate, input: NightData, allowEarlier: Boolean): SaveNightResult = mutex.withLock {
        store.transaction {
            val now = clock.millis()
            val oldStart = getMeta()?.diaryStartDate?.let(LocalDate::parse)
            val existing = findNight(day.toString())
            if (existing != null) return@transaction SaveNightResult.Unchanged(existing)
            if (day > clock.instant().asContractDate() || (oldStart != null && day < oldStart && !allowEarlier))
                return@transaction SaveNightResult.Invalid(listOf(ValidationIssue("wake_date", "check date")))
            val start = minOf(oldStart ?: day, day)
            val data = try {
                withDerived(
                    normalizeUserTextFields(input.copy(wakeDate = day.toString()).forPreviousDay(day.minusDays(1))),
                    start,
                )
            } catch (e: IllegalArgumentException) {
                return@transaction SaveNightResult.Invalid(
                    listOf(ValidationIssue("restless", e.message ?: "Invalid restless value")),
                )
            }
            val errors = validateData(data, start).filter { it.severity == IssueSeverity.ERROR }
            if (errors.isNotEmpty()) return@transaction SaveNightResult.Invalid(errors)
            if (start != oldStart) moveStart(start, now)
            val night = NightEntity(data, null, 1, null, now, now)
            SaveNightResult.Saved(night.copy(id = insertNight(night)))
        }
    }

    suspend fun changeTargetWakeDate(sessionId: String, newTarget: LocalDate): Boolean = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val session = getSession(sessionId) ?: return@transaction false
            if (session.state != SessionStates.SLEEPING && session.state != SessionStates.CANDIDATE_WAKE) {
                return@transaction false
            }
            val draft = getDraft(newTarget.toString())
            saveSession(
                session.copy(
                    targetWakeDate = newTarget.toString(),
                    draftTargetWakeDate = draft?.targetWakeDate,
                    updatedAtMs = nowMs,
                ),
            )
            true
        }
    }

    /**
     * Reads every exported object inside one committed DB snapshot. Includes tombstone envelopes,
     * captures by session, and the one minimal in-progress work object when present.
     */
    suspend fun buildBackup(appVersion: String): BackupArchiveData = mutex.withLock {
        store.transaction {
            val nowMs = clock.millis()
            val meta = getMeta()
            val capturesAll = allCaptures()
            val nights = allNights().map { night ->
                // A collision overwrite or explicit tombstone resurrection records a new confirming
                // session, while the record's original wake_confirmed capture still pins the
                // original session to createdAt. Export both sessions' append-only audit captures;
                // otherwise a fresh backup would silently omit the earlier history after recovery.
                val originalSessions = capturesAll.filter {
                    it.kind == "wake_confirmed" && it.occurredEpochMs == night.createdAtMs
                }.mapTo(mutableSetOf()) { it.sessionId }
                val sessionIds = originalSessions.apply { night.sessionId?.let { add(it) } }
                val captures = capturesAll.filter { it.sessionId in sessionIds }.map { it.toDomain() }
                NightEnvelope(
                    schemaVersion = BACKUP_SCHEMA_VERSION,
                    recordType = "night",
                    revision = night.revision,
                    deletedAt = night.deletedAtMs?.let { formatEpochMs(it, zone) },
                    data = night.data,
                    captures = captures,
                    createdAt = formatEpochMs(night.createdAtMs, zone),
                    updatedAt = formatEpochMs(night.updatedAtMs, zone),
                )
            }
            val latest = latestSession()
            val active = latest?.takeIf { it.state == SessionStates.SLEEPING || it.state == SessionStates.CANDIDATE_WAKE }
            val draft = active?.let {
                it.draftTargetWakeDate?.let { target -> getDraft(target) } ?: getDraft(it.targetWakeDate)
            } ?: allDrafts().maxByOrNull { it.targetWakeDate }
            val work = if (active == null && draft == null) {
                null
            } else {
                WorkSnapshot(
                    schemaVersion = BACKUP_SCHEMA_VERSION,
                    draft = draft?.let {
                        WorkDraft(
                            targetWakeDate = it.targetWakeDate,
                            phase = it.phase,
                            morningRequirement = it.morningRequirement,
                            latestOutOfBed = it.latestOutOfBed,
                            plannedAttemptTime = it.plannedAttemptTime,
                        )
                    },
                    session = active?.let {
                        val fields = it.workFieldsJson?.let { raw ->
                            runCatching { workJson.parseToJsonElement(raw).jsonObject }.getOrNull()
                        }
                        WorkSession(
                            sessionId = it.sessionId,
                            attemptStartedAt = it.attemptStartedAtMs?.let { ms -> formatEpochMs(ms, zone) },
                            targetWakeDate = it.targetWakeDate,
                            candidateWakeAt = it.candidateWakeAtMs?.let { ms -> formatEpochMs(ms, zone) },
                            workFields = fields,
                        )
                    },
                    captures = active?.let { capturesForSession(it.sessionId).map { c -> c.toDomain() } }.orEmpty(),
                )
            }
            BackupArchiveData(
                meta = BackupMeta(
                    schemaVersion = BACKUP_SCHEMA_VERSION,
                    metaRevision = meta?.metaRevision ?: 0,
                    diaryStartDate = meta?.diaryStartDate,
                    timezone = CONTRACT_ZONE_TEXT,
                    appVersion = appVersion,
                    exportedAt = formatEpochMs(nowMs, zone),
                ),
                nights = nights.sortedBy { it.data.wakeDate },
                work = work,
            )
        }
    }

    /**
     * Restore is a transaction: non-empty local data is never replaced without explicit approval.
     * Revisions, tombstones, captures and creation timestamps are preserved, so later edits continue
     * above the restored revision. This intentionally does not restore optional trial_plan.json
     * because v1 has no trial-plan storage/UI; the archive parser still validates its version.
     */
    suspend fun restoreBackup(archive: BackupArchiveData, replaceExisting: Boolean): RestoreResult = mutex.withLock {
        val nowMs = clock.millis()
        store.transaction {
            val existingNights = allNights().size
            val existingDrafts = allDrafts().size
            val existingSessions = allSessions().size
            val nonEmpty = existingNights + existingDrafts + existingSessions > 0
            if (nonEmpty && !replaceExisting) {
                return@transaction RestoreResult.NeedsConfirmation(existingNights, existingDrafts, existingSessions)
            }
            if (nonEmpty) clearAllForRestore()
            val exportedAtMs = OffsetDateTime.parse(archive.meta.exportedAt).toInstant().toEpochMilli()
            saveMeta(
                MetaEntity(
                    schemaVersion = archive.meta.schemaVersion,
                    metaRevision = archive.meta.metaRevision,
                    diaryStartDate = archive.meta.diaryStartDate,
                    timezone = archive.meta.timezone,
                    createdAtMs = exportedAtMs,
                    updatedAtMs = exportedAtMs,
                ),
            )
            for (envelope in archive.nights) {
                val deletedMs = envelope.deletedAt?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() }
                insertNight(
                    NightEntity(
                        data = envelope.data,
                        sessionId = envelope.captures.firstOrNull()?.sessionId,
                        revision = envelope.revision,
                        deletedAtMs = deletedMs,
                        createdAtMs = OffsetDateTime.parse(envelope.createdAt).toInstant().toEpochMilli(),
                        updatedAtMs = OffsetDateTime.parse(envelope.updatedAt).toInstant().toEpochMilli(),
                        id = 0,
                    ),
                )
                for (capture in envelope.captures) appendCapture(capture.toEntity())
            }
            val work = archive.work
            if (work != null) {
                work.draft?.let { d ->
                    saveDraft(
                        NightDraftEntity(
                            targetWakeDate = d.targetWakeDate,
                            phase = d.phase,
                            morningRequirement = d.morningRequirement,
                            latestOutOfBed = d.latestOutOfBed,
                            plannedAttemptTime = d.plannedAttemptTime,
                            createdAtMs = exportedAtMs,
                            updatedAtMs = exportedAtMs,
                        ),
                    )
                }
                work.session?.let { s ->
                    val state = if (s.candidateWakeAt != null) SessionStates.CANDIDATE_WAKE else SessionStates.SLEEPING
                    saveSession(
                        SleepSessionEntity(
                            sessionId = s.sessionId,
                            attemptStartedAtMs = s.attemptStartedAt?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() },
                            targetWakeDate = s.targetWakeDate,
                            draftTargetWakeDate = work.draft?.targetWakeDate,
                            candidateWakeAtMs = s.candidateWakeAt?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() },
                            state = state,
                            workFieldsJson = s.workFields?.toString(),
                            createdAtMs = exportedAtMs,
                            updatedAtMs = exportedAtMs,
                        ),
                    )
                }
                for (capture in work.captures) appendCapture(capture.toEntity())
            }
            RestoreResult.Restored(
                RestoreCounts(
                    nights = archive.nights.size,
                    tombstones = archive.nights.count { it.deletedAt != null },
                    captures = archive.nights.sumOf { it.captures.size } + archive.work?.captures.orEmpty().size,
                    drafts = if (archive.work?.draft != null) 1 else 0,
                    sessions = if (archive.work?.session != null) 1 else 0,
                ),
            )
        }
    }

    private suspend fun DiaryStore.markRecorded(
        session: SleepSessionEntity,
        ref: String?,
        nowMs: Long,
    ) {
        saveSession(
            session.copy(
                state = SessionStates.RECORDED,
                workFieldsJson = null,
                draftTargetWakeDate = null,
                updatedAtMs = nowMs,
            ),
        )
        appendCapture(newCapture(session.sessionId, "wake_confirmed", ref, nowMs))
    }

    private suspend fun DiaryStore.activeWakeMarkedReference(sessionId: String): String? {
        val captures = capturesForSession(sessionId)
        for (capture in captures.asReversed()) {
            when (capture.kind) {
                "wake_marked" -> return capture.id
                "wake_updated" -> return capture.refCaptureId
            }
        }
        return null
    }

    private fun buildCandidateData(
        session: SleepSessionEntity,
        draft: NightDraftEntity?,
        wakeDate: LocalDate,
    ): NightData {
        val work = decodeWork(session.workFieldsJson)
        val wakeMs = session.candidateWakeAtMs
        val attemptClock = session.attemptStartedAtMs?.let { formatClockHHMM(it) }
        val wakeClock = wakeMs?.let { formatClockHHMM(it) }
        val data = work.copy(
            wakeDate = wakeDate.toString(), entryNo = 1,
            phase = draft?.phase,
            morningRequirement = if (work.morningRequirement != null || work.wakeDate != "1970-01-01") work.morningRequirement else draft?.morningRequirement,
            latestOutOfBed = draft?.latestOutOfBed,
            plannedAttemptTime = draft?.plannedAttemptTime,
            firstSleepyTime = work.firstSleepyTime,
            postponeReason = work.postponeReason,
            postponeDetail = work.postponeDetail,
            workStopTime = work.workStopTime,
            phoneStopTime = work.phoneStopTime,
            bedTime = work.bedTime,
            attemptStartTime = attemptClock,
            sleepLatencyMin = work.sleepLatencyMin,
            nightAwakeMin = work.nightAwakeMin,
            restless = work.restless,
            finalWakeTime = wakeClock,
            finalWakeReason = work.finalWakeReason,
            finalWakeReasonOther = work.finalWakeReasonOther,
            wantSleepMore = work.wantSleepMore,
            leaveBedTime = work.leaveBedTime,
            morningResleepMin = work.morningResleepMin,
            sleepiness0To10 = work.sleepiness0To10,
            kneePain = work.kneePain,
            medChange = work.medChange,
            lastNightStatus = work.lastNightStatus,
            lastNightDetail = work.lastNightDetail,
            caffeineLastTime = work.caffeineLastTime,
            daylightFirstTime = work.daylightFirstTime,
            notes = work.notes,
        )
        return data
    }

    private fun decodeWork(raw: String?): NightData {
        if (raw.isNullOrBlank()) return NightData.empty(LocalDate.of(1970, 1, 1), 1)
        return runCatching { workJson.decodeFromString(NightData.serializer(), raw) }
            .getOrElse { NightData.empty(LocalDate.of(1970, 1, 1), 1) }
    }

    private fun Instant.asContractOffset() = atZone(zone).toOffsetDateTime()
    private fun Instant.asContractDate(): LocalDate = atZone(zone).toLocalDate()
    private fun formatClockHHMM(epochMs: Long): String {
        val local = Instant.ofEpochMilli(epochMs).atZone(zone)
        return String.format(java.util.Locale.ROOT, "%02d:%02d", local.hour, local.minute)
    }

    private fun newCapture(
        sessionId: String,
        kind: String,
        refCaptureId: String?,
        recordedMs: Long,
        occurredMs: Long = recordedMs,
    ): CaptureEntity {
        val instant = Instant.ofEpochMilli(occurredMs)
        val offset = zone.rules.getOffset(instant).totalSeconds / 60
        return CaptureEntity(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            kind = kind,
            occurredAt = formatEpochMs(occurredMs, zone),
            occurredEpochMs = occurredMs,
            offsetMinutes = offset,
            zoneId = CONTRACT_ZONE_TEXT,
            localWall = formatLocalWall(occurredMs, zone),
            recordedAt = formatEpochMs(recordedMs, zone),
            refCaptureId = refCaptureId,
        )
    }

    private fun normalizeOptional(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        /** The editable/source columns; derived entry/case and identity wake_date are excluded. */
        val MUTABLE_FIELD_KEYS: List<String> = listOf(
            "phase", "morning_requirement", "latest_out_of_bed", "planned_attempt_time",
            "first_sleepy_time", "postpone_reason", "postpone_detail", "work_stop_time",
            "phone_stop_time", "bed_time", "attempt_start_time", "sleep_latency_min",
            "night_awake_min", "restless", "final_wake_time", "final_wake_reason",
            "final_wake_reason_other", "want_sleep_more", "leave_bed_time", "morning_resleep_min",
            "sleepiness_0_10", "knee_pain", "med_change", "last_night_status", "last_night_detail",
            "caffeine_last_time", "daylight_first_time", "notes",
        ) + com.sleepdiary.app.domain.EXPERIENCE_COLUMNS
        private val fieldJson = Json { encodeDefaults = true; explicitNulls = true }

        fun diffMutableFields(old: NightData, new: NightData): List<NightFieldChange> {
            val oldObj = fieldJson.encodeToJsonElement(NightData.serializer(), old).jsonObject
            val newObj = fieldJson.encodeToJsonElement(NightData.serializer(), new).jsonObject
            return MUTABLE_FIELD_KEYS.mapNotNull { key ->
                val a = oldObj.getValue(key)
                val b = newObj.getValue(key)
                if (a != b && key != "prior_wake_date") NightFieldChange(key, displayValue(a), displayValue(b)) else null
            }
        }

        fun applySelectedFields(existing: NightData, candidate: NightData, fields: Set<String>): NightData {
            require(fields.isNotEmpty() && fields.all { it in MUTABLE_FIELD_KEYS })
            val oldObj = fieldJson.encodeToJsonElement(NightData.serializer(), existing).jsonObject
            val newObj = fieldJson.encodeToJsonElement(NightData.serializer(), candidate).jsonObject
            val merged = buildMap<String, JsonElement> {
                for (key in oldObj.keys) put(key, if (key in fields || (key == "prior_wake_date" && "prior_day_sleepiness" in fields)) newObj.getValue(key) else oldObj.getValue(key))
            }
            return fieldJson.decodeFromJsonElement(NightData.serializer(), JsonObject(merged))
        }

        private fun displayValue(value: JsonElement): String = when {
            value is JsonNull -> "未填"
            value is JsonPrimitive -> value.contentOrNull?.let { if (value.isString) it else it } ?: "未填"
            else -> value.toString()
        }
    }
}

/** Empty work draft used by the candidate form until the user enters B fields. */
fun emptyWorkData(): NightData = NightData.empty(LocalDate.of(1970, 1, 1), 1)

/** Convert an explicitly edited contract-local date/time (seconds zero) to an epoch millisecond. */
fun contractDateTimeToEpochMs(date: String, time: String, zone: ZoneId = CONTRACT_ZONE): Long {
    val local = LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(time))
    return local.atZone(zone).toInstant().toEpochMilli()
}

fun epochMsToContractDate(epochMs: Long, zone: ZoneId = CONTRACT_ZONE): String =
    Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate().toString()

fun epochMsToContractHHMM(epochMs: Long, zone: ZoneId = CONTRACT_ZONE): String {
    val local = Instant.ofEpochMilli(epochMs).atZone(zone)
    return String.format(java.util.Locale.ROOT, "%02d:%02d", local.hour, local.minute)
}
