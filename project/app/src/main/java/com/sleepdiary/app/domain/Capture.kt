package com.sleepdiary.app.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

object CaptureKinds {
    val ALL = setOf(
        "attempt_started",
        "attempt_updated",
        "wake_marked",
        "wake_updated",
        "wake_reverted",
        "wake_confirmed",
    )
    val REQUIRING_REFERENCE = setOf("wake_reverted", "wake_confirmed", "wake_updated")
}

/** Complete v1.0 §6.2 capture wire object; declaration order is the serialized key order. */
@Serializable
data class CaptureRecord(
    @SerialName("id") val id: String,
    @SerialName("session_id") val sessionId: String,
    @SerialName("kind") val kind: String,
    @SerialName("occurred_at") val occurredAt: String,
    @SerialName("occurred_epoch_ms") val occurredEpochMs: Long,
    @SerialName("offset_minutes") val offsetMinutes: Int,
    @SerialName("zone_id") val zoneId: String,
    @SerialName("local_wall") val localWall: String,
    @SerialName("recorded_at") val recordedAt: String,
    @SerialName("ref_capture_id") val refCaptureId: String?,
)

/** Validates the fields and internal time equivalences of one capture (not cross references). */
fun validateCapture(record: CaptureRecord): List<ValidationIssue> {
    val issues = mutableListOf<ValidationIssue>()
    fun error(path: String, message: String) { issues += ValidationIssue(path, message) }

    if (!isUuidV4(record.id)) error("id", "capture id must be a UUID v4")
    if (!isUuidV4(record.sessionId)) error("session_id", "session_id must be a UUID v4")
    if (record.kind !in CaptureKinds.ALL) error("kind", "unknown capture kind: ${record.kind}")
    if (record.zoneId != CONTRACT_ZONE_TEXT) error("zone_id", "v1 capture zone_id must be $CONTRACT_ZONE_TEXT")
    if (!OCCURRED_WITH_SECONDS.matches(record.occurredAt)) {
        error("occurred_at", "occurred_at must be RFC3339 with offset and seconds")
    }
    if (!LOCAL_WALL_WITH_SECONDS.matches(record.localWall)) {
        error("local_wall", "local_wall must contain local date/time including seconds")
    }

    val occurred = try {
        OffsetDateTime.parse(record.occurredAt)
    } catch (_: DateTimeParseException) {
        error("occurred_at", "occurred_at must be RFC3339 with offset and seconds")
        null
    }
    if (occurred != null) {
        if (occurred.offset.totalSeconds / 60 != record.offsetMinutes) {
            error("offset_minutes", "offset_minutes does not match occurred_at offset")
        }
        if (occurred.toInstant().toEpochMilli() != record.occurredEpochMs) {
            error("occurred_epoch_ms", "occurred_epoch_ms does not equal occurred_at instant")
        }
        val local = try {
            LocalDateTime.parse(record.localWall)
        } catch (_: DateTimeParseException) {
            error("local_wall", "local_wall must contain local date/time including seconds")
            null
        }
        if (local != null && local != occurred.toLocalDateTime()) {
            error("local_wall", "local_wall does not match occurred_at clock fields")
        }
    }
    try {
        OffsetDateTime.parse(record.recordedAt)
    } catch (_: DateTimeParseException) {
        error("recorded_at", "recorded_at must be RFC3339 with offset")
    }
    if (record.refCaptureId != null && !isUuidV4(record.refCaptureId)) {
        error("ref_capture_id", "ref_capture_id must be a UUID v4 or null")
    }
    if (record.kind in CaptureKinds.REQUIRING_REFERENCE && record.refCaptureId == null) {
        error("ref_capture_id", "${record.kind} requires ref_capture_id")
    }
    if (record.kind !in CaptureKinds.REQUIRING_REFERENCE && record.refCaptureId != null) {
        error("ref_capture_id", "${record.kind} must have ref_capture_id=null")
    }
    return issues
}

private val OCCURRED_WITH_SECONDS = Regex(
    """^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:\d{2})$""",
)
private val LOCAL_WALL_WITH_SECONDS = Regex(
    """^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?$""",
)
