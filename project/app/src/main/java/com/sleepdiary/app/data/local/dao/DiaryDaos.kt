package com.sleepdiary.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.sleepdiary.app.data.local.entity.CaptureEntity
import com.sleepdiary.app.data.local.entity.MetaEntity
import com.sleepdiary.app.data.local.entity.NightDraftEntity
import com.sleepdiary.app.data.local.entity.NightEntity
import com.sleepdiary.app.data.local.entity.SleepSessionEntity

@Dao
interface NightDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(night: NightEntity): Long

    @Update
    suspend fun update(night: NightEntity): Int

    @Query("SELECT * FROM nights WHERE wake_date = :wakeDate LIMIT 1")
    suspend fun findByWakeDate(wakeDate: String): NightEntity?

    @Query("SELECT * FROM nights WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): NightEntity?

    @Query("SELECT * FROM nights WHERE session_id = :sessionId LIMIT 1")
    suspend fun findBySessionId(sessionId: String): NightEntity?

    @Query("SELECT * FROM nights WHERE deleted_at IS NULL ORDER BY wake_date ASC")
    suspend fun activeNights(): List<NightEntity>

    @Query("SELECT * FROM nights ORDER BY wake_date ASC")
    suspend fun allNightsIncludingTombstones(): List<NightEntity>

    @Query("DELETE FROM nights")
    suspend fun clear()
}

@Dao
interface CaptureDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(capture: CaptureEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(captures: List<CaptureEntity>)

    /** Insertion order is the append-only audit order; UUIDs are not sortable. */
    @Query("SELECT * FROM captures ORDER BY rowid ASC")
    suspend fun allInAppendOrder(): List<CaptureEntity>

    @Query("SELECT * FROM captures WHERE session_id = :sessionId ORDER BY rowid ASC")
    suspend fun forSessionInAppendOrder(sessionId: String): List<CaptureEntity>

    @Query("SELECT * FROM captures WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): CaptureEntity?

    @Query("DELETE FROM captures")
    suspend fun clear()
}

@Dao
interface NightDraftDao {
    @Upsert
    suspend fun upsert(draft: NightDraftEntity)

    @Query("SELECT * FROM night_drafts WHERE target_wake_date = :targetWakeDate LIMIT 1")
    suspend fun find(targetWakeDate: String): NightDraftEntity?

    @Query("SELECT * FROM night_drafts ORDER BY target_wake_date ASC")
    suspend fun all(): List<NightDraftEntity>

    @Query("DELETE FROM night_drafts WHERE target_wake_date = :targetWakeDate")
    suspend fun delete(targetWakeDate: String)

    @Query("DELETE FROM night_drafts")
    suspend fun clear()
}

@Dao
interface SleepSessionDao {
    @Upsert
    suspend fun upsert(session: SleepSessionEntity)

    @Query(
        "SELECT * FROM sleep_sessions WHERE session_id = :sessionId LIMIT 1",
    )
    suspend fun find(sessionId: String): SleepSessionEntity?

    @Query("SELECT * FROM sleep_sessions ORDER BY created_at ASC")
    suspend fun all(): List<SleepSessionEntity>

    @Query("SELECT * FROM sleep_sessions ORDER BY rowid DESC LIMIT 1")
    suspend fun latest(): SleepSessionEntity?

    @Query("DELETE FROM sleep_sessions")
    suspend fun clear()
}

@Dao
interface MetaDao {
    @Upsert
    suspend fun upsert(meta: MetaEntity)

    @Query("SELECT * FROM app_meta WHERE id = ${MetaEntity.SINGLETON_ID} LIMIT 1")
    suspend fun get(): MetaEntity?

    @Query("DELETE FROM app_meta")
    suspend fun clear()
}
