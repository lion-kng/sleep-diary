package com.sleepdiary.app.data

import com.sleepdiary.app.data.local.DiaryStore
import com.sleepdiary.app.data.local.entity.CaptureEntity
import com.sleepdiary.app.data.local.entity.MetaEntity
import com.sleepdiary.app.data.local.entity.NightDraftEntity
import com.sleepdiary.app.data.local.entity.NightEntity
import com.sleepdiary.app.data.local.entity.SleepSessionEntity

/** Test double for DiaryStore with simple transactional snapshot/rollback. */
class InMemoryDiaryStore : DiaryStore {
    val sessions = linkedMapOf<String, SleepSessionEntity>()
    val drafts = linkedMapOf<String, NightDraftEntity>()
    val nights = linkedMapOf<String, NightEntity>()
    val captures = mutableListOf<CaptureEntity>()
    var meta: MetaEntity? = null
    /** Test fault injection: throw when the Nth upcoming night insert reaches this counter. */
    var failOnNightInsertNumber: Int? = null
    private var insertAttemptsSinceArmed = 0
    private var nextNightId = 1L

    private data class Backup(
        val sessions: LinkedHashMap<String, SleepSessionEntity>,
        val drafts: LinkedHashMap<String, NightDraftEntity>,
        val nights: LinkedHashMap<String, NightEntity>,
        val captures: MutableList<CaptureEntity>,
        val meta: MetaEntity?,
        val nextNightId: Long,
    )

    override suspend fun <T> transaction(block: suspend DiaryStore.() -> T): T {
        val backup = Backup(
            LinkedHashMap(sessions),
            LinkedHashMap(drafts),
            LinkedHashMap(nights),
            captures.toMutableList(),
            meta,
            nextNightId,
        )
        try {
            return block()
        } catch (t: Throwable) {
            sessions.clear(); sessions.putAll(backup.sessions)
            drafts.clear(); drafts.putAll(backup.drafts)
            nights.clear(); nights.putAll(backup.nights)
            captures.clear(); captures.addAll(backup.captures)
            meta = backup.meta
            nextNightId = backup.nextNightId
            throw t
        }
    }

    override suspend fun latestSession(): SleepSessionEntity? = sessions.values.lastOrNull()
    override suspend fun allSessions(): List<SleepSessionEntity> = sessions.values.toList()
    override suspend fun getSession(sessionId: String): SleepSessionEntity? = sessions[sessionId]
    override suspend fun saveSession(session: SleepSessionEntity) { sessions[session.sessionId] = session }

    override suspend fun getDraft(targetWakeDate: String): NightDraftEntity? = drafts[targetWakeDate]
    override suspend fun allDrafts(): List<NightDraftEntity> = drafts.values.sortedBy { it.targetWakeDate }
    override suspend fun saveDraft(draft: NightDraftEntity) { drafts[draft.targetWakeDate] = draft }
    override suspend fun deleteDraft(targetWakeDate: String) { drafts.remove(targetWakeDate) }

    override suspend fun findNight(wakeDate: String): NightEntity? = nights[wakeDate]
    override suspend fun findNightBySessionId(sessionId: String): NightEntity? =
        nights.values.firstOrNull { it.sessionId == sessionId }
    override suspend fun insertNight(night: NightEntity): Long {
        failOnNightInsertNumber?.let { target ->
            insertAttemptsSinceArmed++
            if (insertAttemptsSinceArmed >= target) throw IllegalStateException("injected night insert failure")
        }
        val id = nextNightId++
        val stored = night.copy(id = id)
        require(!nights.containsKey(night.data.wakeDate)) { "duplicate wake_date" }
        nights[night.data.wakeDate] = stored
        return id
    }
    override suspend fun updateNight(night: NightEntity) { nights[night.data.wakeDate] = night }
    override suspend fun allNights(): List<NightEntity> = nights.values.sortedBy { it.data.wakeDate }

    override suspend fun appendCapture(capture: CaptureEntity) {
        require(captures.none { it.id == capture.id }) { "duplicate capture id" }
        captures += capture
    }
    override suspend fun allCaptures(): List<CaptureEntity> = captures.toList()
    override suspend fun capturesForSession(sessionId: String): List<CaptureEntity> =
        captures.filter { it.sessionId == sessionId }

    override suspend fun getMeta(): MetaEntity? = meta
    override suspend fun saveMeta(meta: MetaEntity) { this.meta = meta }

    override suspend fun clearAllForRestore() {
        sessions.clear()
        drafts.clear()
        nights.clear()
        captures.clear()
        meta = null
        nextNightId = 1L
    }
}
