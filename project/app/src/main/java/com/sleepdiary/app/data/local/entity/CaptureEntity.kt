package com.sleepdiary.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.sleepdiary.app.domain.CaptureRecord

/**
 * Append-only audit event. Columns mirror the complete v1.0 §6.2 capture schema one-to-one.
 * DAO exposes INSERT/SELECT only; SQLite triggers added by SleepDiaryDatabase also reject
 * UPDATE and DELETE. Ordering for export is SQLite insertion (rowid) order.
 */
@Entity(
    tableName = "captures",
    indices = [
        Index(value = ["session_id"], name = "index_captures_session_id"),
        Index(value = ["ref_capture_id"], name = "index_captures_ref_id"),
    ],
)
data class CaptureEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: String,
    @ColumnInfo(name = "occurred_epoch_ms") val occurredEpochMs: Long,
    @ColumnInfo(name = "offset_minutes") val offsetMinutes: Int,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    @ColumnInfo(name = "local_wall") val localWall: String,
    @ColumnInfo(name = "recorded_at") val recordedAt: String,
    @ColumnInfo(name = "ref_capture_id") val refCaptureId: String?,
)

fun CaptureEntity.toDomain(): CaptureRecord = CaptureRecord(
    id = id,
    sessionId = sessionId,
    kind = kind,
    occurredAt = occurredAt,
    occurredEpochMs = occurredEpochMs,
    offsetMinutes = offsetMinutes,
    zoneId = zoneId,
    localWall = localWall,
    recordedAt = recordedAt,
    refCaptureId = refCaptureId,
)

fun CaptureRecord.toEntity(): CaptureEntity = CaptureEntity(
    id = id,
    sessionId = sessionId,
    kind = kind,
    occurredAt = occurredAt,
    occurredEpochMs = occurredEpochMs,
    offsetMinutes = offsetMinutes,
    zoneId = zoneId,
    localWall = localWall,
    recordedAt = recordedAt,
    refCaptureId = refCaptureId,
)
