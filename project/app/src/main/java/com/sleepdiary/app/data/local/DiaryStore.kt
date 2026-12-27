package com.sleepdiary.app.data.local

import androidx.room.withTransaction
import com.sleepdiary.app.data.local.entity.CaptureEntity
import com.sleepdiary.app.data.local.entity.MetaEntity
import com.sleepdiary.app.data.local.entity.NightDraftEntity
import com.sleepdiary.app.data.local.entity.NightEntity
import com.sleepdiary.app.data.local.entity.SleepSessionEntity

/**
 * Narrow persistence surface used by DiaryRepository. Keeping it an interface lets the complete
 * command/state machine be exercised as fast JVM tests with an in-memory implementation; Room
 * remains the production implementation, wrapping every command in one real DB transaction.
 */
interface DiaryStore {
    suspend fun <T> transaction(block: suspend DiaryStore.() -> T): T

    suspend fun latestSession(): SleepSessionEntity?
    suspend fun allSessions(): List<SleepSessionEntity>
    suspend fun getSession(sessionId: String): SleepSessionEntity?
    suspend fun saveSession(session: SleepSessionEntity)

    suspend fun getDraft(targetWakeDate: String): NightDraftEntity?
    suspend fun allDrafts(): List<NightDraftEntity>
    suspend fun saveDraft(draft: NightDraftEntity)
    suspend fun deleteDraft(targetWakeDate: String)

    suspend fun findNight(wakeDate: String): NightEntity?
    suspend fun findNightBySessionId(sessionId: String): NightEntity?
    suspend fun insertNight(night: NightEntity): Long
    suspend fun updateNight(night: NightEntity)
    suspend fun allNights(): List<NightEntity>

    suspend fun appendCapture(capture: CaptureEntity)
    suspend fun allCaptures(): List<CaptureEntity>
    suspend fun capturesForSession(sessionId: String): List<CaptureEntity>

    suspend fun getMeta(): MetaEntity?
    suspend fun saveMeta(meta: MetaEntity)

    /** Explicit restore-only reset. Normal app flows never delete nights/captures. */
    suspend fun clearAllForRestore()
}

class RoomDiaryStore(private val database: SleepDiaryDatabase) : DiaryStore {
    override suspend fun <T> transaction(block: suspend DiaryStore.() -> T): T =
        database.withTransaction { block() }

    override suspend fun latestSession(): SleepSessionEntity? = database.sleepSessionDao().latest()
    override suspend fun allSessions(): List<SleepSessionEntity> = database.sleepSessionDao().all()
    override suspend fun getSession(sessionId: String): SleepSessionEntity? =
        database.sleepSessionDao().find(sessionId)
    override suspend fun saveSession(session: SleepSessionEntity) =
        database.sleepSessionDao().upsert(session)

    override suspend fun getDraft(targetWakeDate: String): NightDraftEntity? =
        database.nightDraftDao().find(targetWakeDate)
    override suspend fun allDrafts(): List<NightDraftEntity> = database.nightDraftDao().all()
    override suspend fun saveDraft(draft: NightDraftEntity) = database.nightDraftDao().upsert(draft)
    override suspend fun deleteDraft(targetWakeDate: String) = database.nightDraftDao().delete(targetWakeDate)

    override suspend fun findNight(wakeDate: String): NightEntity? = database.nightDao().findByWakeDate(wakeDate)
    override suspend fun findNightBySessionId(sessionId: String): NightEntity? =
        database.nightDao().findBySessionId(sessionId)
    override suspend fun insertNight(night: NightEntity): Long = database.nightDao().insert(night)
    override suspend fun updateNight(night: NightEntity) { database.nightDao().update(night) }
    override suspend fun allNights(): List<NightEntity> = database.nightDao().allNightsIncludingTombstones()

    override suspend fun appendCapture(capture: CaptureEntity) = database.captureDao().insert(capture)
    override suspend fun allCaptures(): List<CaptureEntity> = database.captureDao().allInAppendOrder()
    override suspend fun capturesForSession(sessionId: String): List<CaptureEntity> =
        database.captureDao().forSessionInAppendOrder(sessionId)

    override suspend fun getMeta(): MetaEntity? = database.metaDao().get()
    override suspend fun saveMeta(meta: MetaEntity) = database.metaDao().upsert(meta)

    override suspend fun clearAllForRestore() {
        val sqlite = database.openHelper.writableDatabase
        sqlite.execSQL("DROP TRIGGER IF EXISTS captures_no_delete")
        try {
            database.captureDao().clear()
            database.nightDao().clear()
            database.nightDraftDao().clear()
            database.sleepSessionDao().clear()
            database.metaDao().clear()
        } finally {
            sqlite.execSQL(
                "CREATE TRIGGER IF NOT EXISTS captures_no_delete BEFORE DELETE ON captures " +
                    "BEGIN SELECT RAISE(ABORT, 'captures are append-only: DELETE forbidden'); END",
            )
        }
    }
}
