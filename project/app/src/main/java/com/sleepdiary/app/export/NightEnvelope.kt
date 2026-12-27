package com.sleepdiary.app.export

import com.sleepdiary.app.domain.CaptureRecord
import com.sleepdiary.app.domain.IssueSeverity
import com.sleepdiary.app.domain.NightData
import com.sleepdiary.app.domain.ValidationIssue
import com.sleepdiary.app.domain.validateCapture
import com.sleepdiary.app.domain.validateData
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

const val NIGHT_SCHEMA_VERSION: Int = 2

/** Exact outer envelope from v1.0 §6.2. No default values: every key is required on read. */
@Serializable
data class NightEnvelope(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("record_type") val recordType: String,
    @SerialName("revision") val revision: Int,
    @SerialName("deleted_at") val deletedAt: String?,
    @SerialName("data") val data: NightData,
    @SerialName("captures") val captures: List<CaptureRecord>,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
)

/** Structural and cross-reference validation for one authoritative night JSON object. */
fun validateEnvelope(envelope: NightEnvelope, diaryStartDate: LocalDate): List<ValidationIssue> {
    val issues = mutableListOf<ValidationIssue>()
    fun error(path: String, message: String) { issues += ValidationIssue(path, message) }

    if (envelope.schemaVersion !in 1..NIGHT_SCHEMA_VERSION) {
        error("schema_version", "Unsupported primary schema_version ${envelope.schemaVersion}; expected $NIGHT_SCHEMA_VERSION")
    }
    if (envelope.recordType != "night") error("record_type", "record_type must be night")
    if (envelope.revision < 1) error("revision", "revision must be >= 1")

    fun checkTimestamp(path: String, value: String?): OffsetDateTime? {
        if (value == null) return null
        return try {
            OffsetDateTime.parse(value)
        } catch (_: DateTimeParseException) {
            error(path, "$path must be RFC3339 with offset")
            null
        }
    }

    val createdAt = checkTimestamp("created_at", envelope.createdAt)
    val updatedAt = checkTimestamp("updated_at", envelope.updatedAt)
    checkTimestamp("deleted_at", envelope.deletedAt)
    if (createdAt != null && updatedAt != null && updatedAt.isBefore(createdAt)) {
        error("updated_at", "updated_at must not be before created_at")
    }

    issues += validateData(envelope.data, diaryStartDate)

    val capturesById = linkedMapOf<String, CaptureRecord>()
    for ((index, capture) in envelope.captures.withIndex()) {
        val prefix = "captures[$index]"
        val captureIssues = validateCapture(capture)
        issues.addAll(captureIssues.map { it.copy(path = "$prefix.${it.path}") })
        if (capturesById.put(capture.id, capture) != null) error("$prefix.id", "duplicate capture id ${capture.id}")
    }
    for ((index, capture) in envelope.captures.withIndex()) {
        val refId = capture.refCaptureId ?: continue
        val referenced = capturesById[refId]
        val prefix = "captures[$index].ref_capture_id"
        if (referenced == null) {
            error(prefix, "reference $refId does not exist in this night")
        } else {
            if (referenced.id == capture.id) error(prefix, "a capture cannot reference itself")
            if (referenced.sessionId != capture.sessionId) error(prefix, "reference belongs to another session")
            val targetKind = referenced.kind
            if (targetKind != "wake_marked") {
                error(prefix, "${capture.kind} must reference a wake_marked event, got $targetKind")
            }
        }
    }

    return issues
}

fun List<ValidationIssue>.hasErrors(): Boolean = any { it.severity == IssueSeverity.ERROR }

fun List<ValidationIssue>.onlyErrors(): List<ValidationIssue> = filter { it.severity == IssueSeverity.ERROR }
