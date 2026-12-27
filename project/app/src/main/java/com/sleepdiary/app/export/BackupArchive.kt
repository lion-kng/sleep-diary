package com.sleepdiary.app.export

import com.sleepdiary.app.domain.CaptureKinds
import com.sleepdiary.app.domain.CaptureRecord
import com.sleepdiary.app.domain.CONTRACT_ZONE_TEXT
import com.sleepdiary.app.domain.IssueSeverity
import com.sleepdiary.app.domain.isUuidV4
import com.sleepdiary.app.domain.validateCapture
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupMeta(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("meta_revision") val metaRevision: Int,
    @SerialName("diary_start_date") val diaryStartDate: String?,
    @SerialName("timezone") val timezone: String,
    @SerialName("app_version") val appVersion: String,
    @SerialName("exported_at") val exportedAt: String,
)

@Serializable
data class WorkDraft(
    @SerialName("target_wake_date") val targetWakeDate: String,
    @SerialName("phase") val phase: String?,
    @SerialName("morning_requirement") val morningRequirement: String?,
    @SerialName("latest_out_of_bed") val latestOutOfBed: String?,
    @SerialName("planned_attempt_time") val plannedAttemptTime: String?,
)

@Serializable
data class WorkSession(
    @SerialName("session_id") val sessionId: String,
    @SerialName("attempt_started_at") val attemptStartedAt: String?,
    @SerialName("target_wake_date") val targetWakeDate: String,
    @SerialName("candidate_wake_at") val candidateWakeAt: String?,
    @SerialName("work_fields") val workFields: JsonObject?,
)

@Serializable
data class WorkSnapshot(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("draft") val draft: WorkDraft?,
    @SerialName("session") val session: WorkSession?,
    @SerialName("captures") val captures: List<CaptureRecord>,
)

data class BackupArchiveData(
    val meta: BackupMeta,
    val nights: List<NightEnvelope>,
    val work: WorkSnapshot?,
)

sealed interface ArchiveDecodeResult {
    data class Valid(val archive: BackupArchiveData) : ArchiveDecodeResult
    data class Invalid(val errors: List<String>) : ArchiveDecodeResult
}

internal const val BACKUP_SCHEMA_VERSION = 2
const val MAX_ARCHIVE_BYTES: Long = 64L * 1024 * 1024
const val MAX_ARCHIVE_ENTRY_BYTES: Long = 16L * 1024 * 1024
const val MAX_ARCHIVE_TOTAL_BYTES: Long = 64L * 1024 * 1024
const val MAX_ARCHIVE_ENTRIES: Int = 10_000

/**
 * Pure ZIP snapshot codec shared by the Android exporter and JVM tests. Archive order is stable;
 * `exports/sleep_diary.csv` is never used as a source of truth on read/restore.
 */
object BackupArchiveCodec {
    private val json = Json { encodeDefaults = true; explicitNulls = true; ignoreUnknownKeys = false }
    private val pretty = Json(from = json) { prettyPrint = true }
    private val nightName = Regex("""nights/(\d{4}-\d{2}-\d{2})\.json""")

    fun encode(archive: BackupArchiveData): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            put("meta.json", pretty.encodeToString(BackupMeta.serializer(), archive.meta).toByteArray(Charsets.UTF_8))
            for (night in archive.nights.sortedBy { it.data.wakeDate }) {
                put("nights/${night.data.wakeDate}.json", NightJson.encodePretty(night).toByteArray(Charsets.UTF_8))
            }
            val start = archive.meta.diaryStartDate?.let(LocalDate::parse)
            val csv = CsvProjection.projectActive(archive.nights, start ?: LocalDate.of(1970, 1, 1), archive.meta.schemaVersion)
            put("exports/sleep_diary.csv", csv.toByteArray(Charsets.UTF_8))
            archive.work?.let { work ->
                put("work/in_progress.json", pretty.encodeToString(WorkSnapshot.serializer(), work).toByteArray(Charsets.UTF_8))
            }
        }
        return out.toByteArray()
    }

    fun decodeAndValidate(bytes: ByteArray): ArchiveDecodeResult {
        if (bytes.isEmpty()) return ArchiveDecodeResult.Invalid(listOf("archive is empty"))
        if (bytes.size > MAX_ARCHIVE_BYTES) return ArchiveDecodeResult.Invalid(listOf("archive exceeds maximum compressed size"))
        val files = linkedMapOf<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var count = 0
                var total = 0L
                while (true) {
                    val entry = zip.nextEntry ?: break
                    count++
                    if (count > MAX_ARCHIVE_ENTRIES) return ArchiveDecodeResult.Invalid(listOf("too many ZIP entries"))
                    val name = entry.name
                    if (entry.isDirectory) {
                        if (!safeDirectoryName(name)) return ArchiveDecodeResult.Invalid(listOf("unsafe ZIP directory path: $name"))
                        continue
                    }
                    val nameIssue = unsafeNameReason(name)
                    if (nameIssue != null) return ArchiveDecodeResult.Invalid(listOf("$nameIssue: $name"))
                    if (name in files) return ArchiveDecodeResult.Invalid(listOf("duplicate ZIP entry: $name"))
                    if (name != "meta.json" && name != "exports/sleep_diary.csv" && name != "trial_plan.json" &&
                        name != "work/in_progress.json" && !nightName.matches(name)
                    ) {
                        return ArchiveDecodeResult.Invalid(listOf("unexpected archive entry: $name"))
                    }
                    val bytesOut = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var entryBytes = 0L
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        total += read
                        if (entryBytes > MAX_ARCHIVE_ENTRY_BYTES) return ArchiveDecodeResult.Invalid(listOf("entry too large: $name"))
                        if (total > MAX_ARCHIVE_TOTAL_BYTES) return ArchiveDecodeResult.Invalid(listOf("uncompressed archive too large"))
                        bytesOut.write(buffer, 0, read)
                    }
                    files[name] = bytesOut.toByteArray()
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            return ArchiveDecodeResult.Invalid(listOf("invalid ZIP: ${e.javaClass.simpleName}"))
        }
        val errors = mutableListOf<String>()
        val metaBytes = files["meta.json"]
        if (metaBytes == null) {
            errors += "missing meta.json"
            return ArchiveDecodeResult.Invalid(errors)
        }
        if ("exports/sleep_diary.csv" !in files) errors += "missing exports/sleep_diary.csv"
        val meta = try {
            json.decodeFromString(BackupMeta.serializer(), metaBytes.toString(Charsets.UTF_8))
        } catch (_: SerializationException) {
            errors += "meta.json has missing/extra keys or wrong types"
            return ArchiveDecodeResult.Invalid(errors)
        } catch (_: IllegalArgumentException) {
            errors += "meta.json is not valid JSON"
            return ArchiveDecodeResult.Invalid(errors)
        }
        if (meta.schemaVersion !in 1..BACKUP_SCHEMA_VERSION) errors += "unsupported meta schema_version ${meta.schemaVersion}"
        if (meta.metaRevision < 0) errors += "meta_revision must be >= 0"
        if (meta.timezone != CONTRACT_ZONE_TEXT) errors += "meta timezone must be $CONTRACT_ZONE_TEXT"
        if (meta.appVersion.isBlank()) errors += "app_version must not be empty"
        try { OffsetDateTime.parse(meta.exportedAt) } catch (_: DateTimeParseException) { errors += "exported_at must be RFC3339" }
        val startDate = meta.diaryStartDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (meta.diaryStartDate != null && startDate == null) errors += "diary_start_date must be YYYY-MM-DD"

        val nights = mutableListOf<NightEnvelope>()
        for ((name, bytes) in files) {
            val match = nightName.matchEntire(name) ?: continue
            val envelope = try {
                NightJson.decode(bytes.toString(Charsets.UTF_8))
            } catch (_: Exception) {
                errors += "$name: JSON missing/extra keys or wrong scalar type"
                continue
            }
            if (envelope.schemaVersion != meta.schemaVersion) errors += "Night schema mismatch"
            if (envelope.data.wakeDate != match.groupValues[1]) errors += "$name: filename does not match data.wake_date"
            if (startDate == null) {
                errors += "$name: diary_start_date is required when nights exist"
            } else {
                errors += validateEnvelope(envelope, startDate).filter { it.severity == IssueSeverity.ERROR }.map { "$name: ${it.path}: ${it.message}" }
            }
            nights += envelope
        }
        if (nights.map { it.data.wakeDate }.toSet().size != nights.size) errors += "duplicate wake_date night files"
        if (nights.isNotEmpty() && startDate == null) errors += "nights present without diary_start_date"

        val captureIds = mutableSetOf<String>()
        for (night in nights) {
            for (capture in night.captures) {
                if (!captureIds.add(capture.id)) errors += "capture id repeated across archive: ${capture.id}"
            }
        }
        val workBytes = files["work/in_progress.json"]
        val work = if (workBytes != null) {
            val parsed = try {
                json.decodeFromString(WorkSnapshot.serializer(), workBytes.toString(Charsets.UTF_8))
            } catch (_: Exception) {
                errors += "work/in_progress.json has missing/extra keys or wrong types"
                null
            }
            if (parsed != null) {
                if (parsed.schemaVersion != meta.schemaVersion) errors += "Work schema mismatch"
                errors += validateWork(parsed)
                for (capture in parsed.captures) {
                    if (!captureIds.add(capture.id)) errors += "capture id repeated across archive: ${capture.id}"
                }
            }
            parsed
        } else {
            null
        }
        files["trial_plan.json"]?.let { planBytes ->
            val obj = runCatching { json.parseToJsonElement(planBytes.toString(Charsets.UTF_8)) as? JsonObject }.getOrNull()
            val schema = obj?.get("schema_version")?.toString()?.toIntOrNull()
            val rev = obj?.get("plan_revision")?.toString()?.toIntOrNull()
            if (obj == null || schema != 1 || rev == null || rev < 0) {
                errors += "trial_plan.json has unsupported/incomplete version fields"
            }
        }
        return if (errors.isEmpty()) ArchiveDecodeResult.Valid(BackupArchiveData(meta, nights.sortedBy { it.data.wakeDate }, work))
        else ArchiveDecodeResult.Invalid(errors)
    }

    private fun validateWork(work: WorkSnapshot): List<String> {
        val errors = mutableListOf<String>()
        if (work.schemaVersion !in 1..BACKUP_SCHEMA_VERSION) errors += "unsupported work schema"
        if (work.draft?.targetWakeDate?.let { runCatching { LocalDate.parse(it) }.isSuccess } == false) errors += "work draft target_wake_date invalid"
        val session = work.session
        if (session != null) {
            if (!isUuidV4(session.sessionId)) errors += "work session_id must be UUID v4"
            if (runCatching { LocalDate.parse(session.targetWakeDate) }.isFailure) errors += "work target_wake_date invalid"
            session.attemptStartedAt?.let { if (runCatching { OffsetDateTime.parse(it) }.isFailure) errors += "work attempt_started_at invalid" }
            session.candidateWakeAt?.let { if (runCatching { OffsetDateTime.parse(it) }.isFailure) errors += "work candidate_wake_at invalid" }
        } else if (work.captures.isNotEmpty()) {
            errors += "work captures present without session"
        }
        val byId = work.captures.associateBy { it.id }
        for ((index, capture) in work.captures.withIndex()) {
            errors += validateCapture(capture).filter { it.severity == IssueSeverity.ERROR }.map { "work.captures[$index].${it.path}: ${it.message}" }
            if (session == null || capture.sessionId != session.sessionId) errors += "work capture belongs to another/missing session: ${capture.id}"
            val ref = capture.refCaptureId
            if (ref != null) {
                val target = byId[ref]
                if (target == null) errors += "work capture reference missing: $ref"
                else if (target.kind != "wake_marked") errors += "work capture reference must target wake_marked: $ref"
            }
            if (capture.kind in CaptureKinds.REQUIRING_REFERENCE && ref == null) errors += "work capture missing required reference: ${capture.kind}"
        }
        return errors
    }

    private fun unsafeNameReason(name: String): String? {
        if (name.isEmpty() || name.length > 240) return "invalid ZIP path length"
        if (name.startsWith("/") || name.startsWith("\\") || name.contains('\\') || name.contains('\u0000')) return "unsafe ZIP path"
        if (Regex("^[A-Za-z]:").containsMatchIn(name)) return "unsafe ZIP drive path"
        if (name.split('/').any { it.isEmpty() || it == "." || it == ".." }) return "unsafe ZIP path segment"
        return null
    }

    private fun safeDirectoryName(name: String): Boolean {
        if (!name.endsWith("/")) return false
        val without = name.dropLast(1)
        if (without.isEmpty()) return false
        return unsafeNameReason(without) == null
    }

    fun archiveFileName(nowMs: Long, randomSuffix: String, zone: java.time.ZoneId = com.sleepdiary.app.domain.CONTRACT_ZONE): String {
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT)
            .format(Instant.ofEpochMilli(nowMs).atZone(zone))
        val clean = randomSuffix.filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT).take(8).ifEmpty { "export" }
        return "sleep_diary_export_${stamp}_$clean.zip"
    }
}
