package com.sleepdiary.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A-section draft keyed by its tentative target wake date; never a formal wake_date row. */
@Entity(tableName = "night_drafts")
data class NightDraftEntity(
    @PrimaryKey @ColumnInfo(name = "target_wake_date") val targetWakeDate: String,
    @ColumnInfo(name = "phase") val phase: String?,
    @ColumnInfo(name = "morning_requirement") val morningRequirement: String?,
    @ColumnInfo(name = "latest_out_of_bed") val latestOutOfBed: String?,
    @ColumnInfo(name = "planned_attempt_time") val plannedAttemptTime: String?,
    @ColumnInfo(name = "created_at") val createdAtMs: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMs: Long,
)

object SessionStates {
    const val SLEEPING = "SLEEPING"
    const val CANDIDATE_WAKE = "CANDIDATE_WAKE"
    const val RECORDED = "RECORDED"
}

/**
 * Minimal persistent in-progress session for the M2 state machine. Nullable attempt anchor is the
 * frozen "only wake marked" path. work_fields_json is a draft JSON blob, never canonical NightData.
 */
@Entity(
    tableName = "sleep_sessions",
    indices = [Index(value = ["target_wake_date"], name = "index_sessions_target_wake_date")],
)
data class SleepSessionEntity(
    @PrimaryKey @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "attempt_started_at") val attemptStartedAtMs: Long?,
    @ColumnInfo(name = "target_wake_date") val targetWakeDate: String,
    @ColumnInfo(name = "draft_target_wake_date") val draftTargetWakeDate: String?,
    @ColumnInfo(name = "candidate_wake_at") val candidateWakeAtMs: Long?,
    @ColumnInfo(name = "state") val state: String,
    @ColumnInfo(name = "work_fields_json") val workFieldsJson: String?,
    @ColumnInfo(name = "created_at") val createdAtMs: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMs: Long,
)

/** Single-row app metadata. meta_revision is independent from every night revision. */
@Entity(tableName = "app_meta")
data class MetaEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    @ColumnInfo(name = "schema_version") val schemaVersion: Int = 1,
    @ColumnInfo(name = "meta_revision") val metaRevision: Int,
    @ColumnInfo(name = "diary_start_date") val diaryStartDate: String?,
    @ColumnInfo(name = "timezone") val timezone: String = "Asia/Shanghai",
    @ColumnInfo(name = "created_at") val createdAtMs: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMs: Long,
) {
    companion object {
        const val SINGLETON_ID: Int = 1
    }
}
