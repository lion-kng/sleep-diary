package com.sleepdiary.app.export

import com.sleepdiary.app.data.DiaryRepository
import com.sleepdiary.app.data.InMemoryDiaryStore
import com.sleepdiary.app.data.RestoreResult
import com.sleepdiary.app.data.SaveNightResult
import com.sleepdiary.app.data.local.entity.toDomain
import com.sleepdiary.app.data.local.entity.toEntity
import com.sleepdiary.app.domain.CONTRACT_ZONE
import com.sleepdiary.app.domain.CaptureRecord
import com.sleepdiary.app.domain.IssueSeverity
import com.sleepdiary.app.domain.withDerived
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object M4GoldenFixture {
    const val FILE_NAME = "sleep_diary_export_20261222-232000-000_abc123.zip"

    fun archive(): BackupArchiveData {
        val active = GoldenSample.envelope()
        val tombData = withDerived(
            active.data.copy(wakeDate = "2026-12-24", phase = "observe"),
            GoldenSample.diaryStartDate,
        )
        val tombstone = active.copy(
            revision = 2,
            deletedAt = "2026-12-24T09:00:00+08:00",
            data = tombData,
            captures = emptyList(),
            createdAt = "2026-12-24T08:00:00+08:00",
            updatedAt = "2026-12-24T09:00:00+08:00",
        )
        val sessionId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        val occurred = "2026-12-24T23:50:00+08:00"
        val capture = CaptureRecord(
            id = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
            sessionId = sessionId,
            kind = "attempt_started",
            occurredAt = occurred,
            occurredEpochMs = OffsetDateTime.parse(occurred).toInstant().toEpochMilli(),
            offsetMinutes = 480,
            zoneId = "Asia/Shanghai",
            localWall = "2026-12-24T23:50:00",
            recordedAt = "2026-12-24T23:50:02+08:00",
            refCaptureId = null,
        )
        val work = WorkSnapshot(
            schemaVersion = 1,
            draft = WorkDraft("2026-12-25", "observe", "free", null, "23:50"),
            session = WorkSession(
                sessionId = sessionId,
                attemptStartedAt = occurred,
                targetWakeDate = "2026-12-25",
                candidateWakeAt = null,
                workFields = null,
            ),
            captures = listOf(capture),
        )
        return BackupArchiveData(
            meta = BackupMeta(
                schemaVersion = 1,
                metaRevision = 2,
                diaryStartDate = "2026-12-19",
                timezone = "Asia/Shanghai",
                appVersion = "0.5.0-m4",
                exportedAt = "2026-12-22T23:20:00+08:00",
            ),
            nights = listOf(active, tombstone),
            work = work,
        )
    }

    fun zip(): ByteArray = BackupArchiveCodec.encode(archive())
}

class BackupArchiveTest {
    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) result[entry.name] = zip.readBytes()
            }
        }
        return result
    }

    private fun rawZip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun goldenArchive_encodesExpectedEntries_andDecodesValid() {
        val bytes = M4GoldenFixture.zip()
        val files = zipEntries(bytes)
        assertEquals(
            setOf(
                "meta.json", "nights/2026-12-23.json", "nights/2026-12-24.json",
                "exports/sleep_diary.csv", "work/in_progress.json",
            ),
            files.keys,
        )
        val csv = files.getValue("exports/sleep_diary.csv").toString(Charsets.UTF_8)
        assertTrue(csv.startsWith(CsvProjection.BOM))
        assertTrue(csv.contains("2026-12-23"))
        assertFalse("tombstone must not be projected into active CSV", csv.contains("2026-12-24"))
        val result = BackupArchiveCodec.decodeAndValidate(bytes) as ArchiveDecodeResult.Valid
        assertEquals(2, result.archive.nights.size)
        assertEquals(1, result.archive.nights.count { it.deletedAt != null })
        assertEquals(2, result.archive.meta.metaRevision)
        assertEquals(1, result.archive.work!!.captures.size)
        assertEquals("2026-12-25", result.archive.work!!.session!!.targetWakeDate)
        assertArrayEquals(bytes, BackupArchiveCodec.encode(result.archive))
    }

    @Test
    fun invalidSchemaDerivedFieldAndTruncationAreRejected() {
        val invalidSchema = M4GoldenFixture.archive().copy(meta = M4GoldenFixture.archive().meta.copy(schemaVersion = 3))
        val schemaResult = BackupArchiveCodec.decodeAndValidate(BackupArchiveCodec.encode(invalidSchema)) as ArchiveDecodeResult.Invalid
        assertTrue(schemaResult.errors.any { it.contains("schema_version") })

        val badData = M4GoldenFixture.archive().let { a ->
            a.copy(nights = a.nights.mapIndexed { i, n -> if (i == 0) n.copy(data = n.data.copy(caseA = "no")) else n })
        }
        val derived = BackupArchiveCodec.decodeAndValidate(BackupArchiveCodec.encode(badData)) as ArchiveDecodeResult.Invalid
        assertTrue(derived.errors.any { it.contains("case_a") })
        assertTrue(BackupArchiveCodec.decodeAndValidate(M4GoldenFixture.zip().copyOf(100)) is ArchiveDecodeResult.Invalid)
        assertTrue(BackupArchiveCodec.decodeAndValidate(ByteArray(0)) is ArchiveDecodeResult.Invalid)
    }

    @Test
    fun goldenArchive_fixtureCanBeWrittenByTheAppCodecForPcEndToEnd() {
        val outDir = System.getenv("SLEEP_DIARY_M4_OUT")?.takeIf { it.isNotBlank() } ?: return
        val dir = File(outDir).apply { mkdirs() }
        val output = File(dir, M4GoldenFixture.FILE_NAME)
        output.writeBytes(M4GoldenFixture.zip())
        val decoded = BackupArchiveCodec.decodeAndValidate(output.readBytes())
        assertTrue(decoded is ArchiveDecodeResult.Valid)
        assertEquals(2, (decoded as ArchiveDecodeResult.Valid).archive.nights.size)
    }

    @Test
    fun zipSafety_pathTraversalUnknownEntryAndZipBombLimitsAreRejected() {
        val valid = zipEntries(M4GoldenFixture.zip())
        val traversal = rawZip(mapOf("meta.json" to valid.getValue("meta.json"), "../evil.txt" to "x".toByteArray()))
        val traversalResult = BackupArchiveCodec.decodeAndValidate(traversal) as ArchiveDecodeResult.Invalid
        assertTrue(traversalResult.errors.any { it.contains("unsafe ZIP path") })
        val absolute = rawZip(mapOf("meta.json" to valid.getValue("meta.json"), "/tmp/evil.txt" to "x".toByteArray()))
        assertTrue((BackupArchiveCodec.decodeAndValidate(absolute) as ArchiveDecodeResult.Invalid).errors.any { it.contains("unsafe") })
        val unknownEntry = rawZip(valid + ("unexpected.bin" to ByteArray(3)))
        assertTrue((BackupArchiveCodec.decodeAndValidate(unknownEntry) as ArchiveDecodeResult.Invalid).errors.any { it.contains("unexpected archive entry") })

        val huge = rawZip(mapOf("meta.json" to ByteArray((MAX_ARCHIVE_ENTRY_BYTES + 1).toInt())))
        val hugeResult = BackupArchiveCodec.decodeAndValidate(huge) as ArchiveDecodeResult.Invalid
        assertTrue(hugeResult.errors.any { it.contains("too large") })
    }

    @Test
    fun archiveFileName_hasTimestampMillisecondAndRandomSuffix_notJustSecond() {
        val now = Instant.parse("2026-12-22T23:20:00.123+08:00").toEpochMilli()
        val a = BackupArchiveCodec.archiveFileName(now, "abc123")
        val b = BackupArchiveCodec.archiveFileName(now, "def456")
        assertEquals("sleep_diary_export_20261222-232000-123_abc123.zip", a)
        assertTrue(a != b)
    }

    @Test
    fun restoreToEmpty_storePreservesRevisionsTimestampsCaptures_editsContinueAboveRevision() = runBlocking {
        val store = InMemoryDiaryStore()
        val repo = DiaryRepository(store, Clock.fixed(Instant.parse("2026-12-23T10:00:00+08:00"), ZoneOffset.UTC))
        val archive = M4GoldenFixture.archive()
        val restored = repo.restoreBackup(archive, false) as RestoreResult.Restored
        assertEquals(2, restored.counts.nights)
        assertEquals(1, restored.counts.tombstones)
        assertEquals(6, restored.counts.captures)
        assertEquals(1, restored.counts.drafts)
        assertEquals(1, restored.counts.sessions)
        assertEquals(2, store.nights.size)
        assertEquals(3, store.nights.getValue("2026-12-23").revision)
        assertEquals(2, store.nights.getValue("2026-12-24").revision)
        assertNotNull(store.nights.getValue("2026-12-24").deletedAtMs)
        assertNull(store.nights.getValue("2026-12-23").deletedAtMs)
        assertEquals(5, store.nights.getValue("2026-12-23").data.let { restoreData -> restoreData.entryNo })
        assertEquals(5, store.capturesForSession(GoldenSample.envelope().captures.first().sessionId).size)
        assertEquals(1, store.capturesForSession("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb").size)
        assertEquals("2026-12-19", store.meta!!.diaryStartDate)
        assertEquals(2, store.meta!!.metaRevision)
        assertEquals(1, store.drafts.size)
        assertEquals("2026-12-25", store.drafts.getValue("2026-12-25").targetWakeDate)
        assertEquals("2026-12-25", store.sessions.getValue("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb").targetWakeDate)

        val before = store.nights.getValue("2026-12-23")
        val afterEdit = repo.saveRecord("2026-12-23", before.data.copy(notes = "续编 after restore")) as SaveNightResult.Saved
        assertEquals(4, afterEdit.night.revision)
        assertEquals(before.createdAtMs, afterEdit.night.createdAtMs)
        assertEquals("续编 after restore", afterEdit.night.data.notes)

        // Another identical restore is a cleared/reinserted snapshot; revisions remain those of the backup.
        val replaced = repo.restoreBackup(archive, true) as RestoreResult.Restored
        assertEquals(2, replaced.counts.nights)
        assertEquals(3, store.nights.getValue("2026-12-23").revision)
        assertEquals(2, store.nights.getValue("2026-12-24").revision)
        assertEquals(6, store.captures.size)
        assertNull(store.nights.getValue("2026-12-23").data.notes)
    }

    @Test
    fun restore_requiresConfirmationOnNonEmpty_failedTransactionLeavesOriginalUntouched() = runBlocking {
        val store = InMemoryDiaryStore()
        val repo = DiaryRepository(store, Clock.fixed(Instant.parse("2026-12-23T10:00:00+08:00"), ZoneOffset.UTC))
        repo.restoreBackup(M4GoldenFixture.archive(), false)
        val original = store.nights.getValue("2026-12-23").copy(revision = 99)
        store.updateNight(store.nights.getValue("2026-12-23").copy(revision = 99))
        val archive = M4GoldenFixture.archive()
        val needs = repo.restoreBackup(archive, false) as RestoreResult.NeedsConfirmation
        assertEquals(2, needs.existingNights)
        assertEquals(99, store.nights.getValue("2026-12-23").revision)

        store.failOnNightInsertNumber = 1
        val failed = runCatching { repo.restoreBackup(archive, true) }
        assertTrue(failed.isFailure)
        store.failOnNightInsertNumber = null
        assertEquals(99, store.nights.getValue("2026-12-23").revision)
        assertEquals(2, store.nights.size)
        assertEquals(6, store.captures.size)
        assertEquals(1, store.drafts.size)
        assertEquals(1, store.sessions.size)
        assertEquals(2, store.meta!!.metaRevision)
        assertEquals("original revision survives rollback", original.revision, store.nights.getValue("2026-12-23").revision)
    }

    @Test
    fun repositoryBuildBackup_roundTripsRestoredSample_withAllCapturesAndCurrentRevision() = runBlocking {
        val store = InMemoryDiaryStore()
        val repo = DiaryRepository(store)
        repo.restoreBackup(M4GoldenFixture.archive(), false)
        val backup = repo.buildBackup("dev-test")
        assertEquals("dev-test", backup.meta.appVersion)
        assertEquals("2026-12-19", backup.meta.diaryStartDate)
        assertEquals(2, backup.nights.size)
        assertEquals(3, backup.nights.first { it.data.wakeDate == "2026-12-23" }.revision)
        assertEquals(1, backup.nights.count { it.deletedAt != null })
        assertEquals(5, backup.nights.first { it.data.wakeDate == "2026-12-23" }.captures.size)
        assertEquals("2026-12-25", backup.work?.session?.targetWakeDate)
        val result = BackupArchiveCodec.decodeAndValidate(BackupArchiveCodec.encode(backup)) as ArchiveDecodeResult.Valid
        assertEquals(2, result.archive.nights.size)
    }

    @Test
    fun backupAfterExplicitTombstoneRestore_keepsPriorSessionAuditCaptures() = runBlocking {
        val store = InMemoryDiaryStore()
        val repo = DiaryRepository(store)
        repo.restoreBackup(M4GoldenFixture.archive(), false)
        val active = store.nights.getValue("2026-12-23")
        val priorSession = active.sessionId!!
        val newSession = "cccccccc-cccc-4ccc-8ccc-cccccccccccc"
        store.updateNight(
            active.copy(
                sessionId = newSession,
                revision = 4,
                deletedAtMs = null,
                data = active.data.copy(notes = "after tombstone resurrection"),
            ),
        )
        store.appendCapture(
            GoldenSample.envelope().captures.first().toEntity().copy(
                id = "dddddddd-dddd-4ddd-8ddd-dddddddddddd",
                sessionId = newSession,
                kind = "wake_confirmed",
                occurredEpochMs = Instant.parse("2026-12-23T17:18:05.047+08:00").toEpochMilli(),
                refCaptureId = null,
            ),
        )
        val backup = repo.buildBackup("dev-test")
        val exported = backup.nights.single { it.data.wakeDate == "2026-12-23" }
        assertEquals(4, exported.revision)
        assertEquals(6, exported.captures.size) // 5 original-session captures + 1 newly confirming session
        assertEquals(setOf(priorSession, newSession), exported.captures.map { it.sessionId }.toSet())

        // Restoring and re-exporting must preserve both the original and reviving sessions' captures.
        val restoredStore = InMemoryDiaryStore()
        val restoredRepo = DiaryRepository(restoredStore)
        restoredRepo.restoreBackup(backup, false)
        assertEquals(newSession, restoredStore.nights.getValue("2026-12-23").sessionId)
        val reExported = restoredRepo.buildBackup("dev-test").nights.single { it.data.wakeDate == "2026-12-23" }
        assertEquals(6, reExported.captures.size)
        assertEquals(setOf(priorSession, newSession), reExported.captures.map { it.sessionId }.toSet())
    }
}
