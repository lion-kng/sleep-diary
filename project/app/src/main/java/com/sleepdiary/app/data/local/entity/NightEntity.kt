package com.sleepdiary.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.sleepdiary.app.domain.NightData

/**
 * Durable formal night record. The 32 frozen fields are embedded with their wire/column names;
 * id and session_id are internal identities and never enter the exported `data` object.
 * Timestamps are epoch milliseconds; conversion to ISO RFC3339 is an export concern.
 */
@Entity(
    tableName = "nights",
    indices = [
        Index(value = ["wake_date"], name = "index_nights_wake_date", unique = true),
        Index(value = ["session_id"], name = "index_nights_session_id"),
    ],
)
data class NightEntity(
    @Embedded val data: NightData,
    @ColumnInfo(name = "session_id") val sessionId: String?,
    @ColumnInfo(name = "revision") val revision: Int,
    @ColumnInfo(name = "deleted_at") val deletedAtMs: Long?,
    @ColumnInfo(name = "created_at") val createdAtMs: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMs: Long,
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
)
