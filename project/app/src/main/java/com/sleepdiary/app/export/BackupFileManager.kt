package com.sleepdiary.app.export

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.sleepdiary.app.data.DiaryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class ExportArtifact(
    val file: File,
    val fileName: String,
    val byteCount: Long,
    val sha256: String,
)

/**
 * File-level Android delivery boundary. The export bytes come from one repository snapshot; they
 * are fully written to private cache with fsync, read back through the strict archive validator,
 * and only then renamed to the final .zip that FileProvider may expose. No successful status is
 * reported merely because an Intent was launched.
 */
class BackupFileManager(
    private val context: Context,
    private val repository: DiaryRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    companion object {
        /** Grace period for a share recipient to consume the read-only URI. */
        const val SHARE_CACHE_TTL_MS: Long = 120_000
    }

    private val appContext = context.applicationContext
    private val exportDir = File(appContext.cacheDir, "backup_exports")

    suspend fun createExport(): ExportArtifact = withContext(Dispatchers.IO) {
        exportDir.mkdirs()
        cleanupExcept(null)
        val pm = appContext.packageManager
        val versionName = @Suppress("DEPRECATION") pm.getPackageInfo(appContext.packageName, 0).versionName ?: "unknown"
        val archive = repository.buildBackup(versionName)
        val bytes = BackupArchiveCodec.encode(archive)
        val now = clock.millis()
        var fileName: String
        var target: File
        do {
            fileName = BackupArchiveCodec.archiveFileName(now, UUID.randomUUID().toString().replace("-", "").take(8))
            target = File(exportDir, fileName)
        } while (target.exists())
        val temp = File(exportDir, "$fileName.tmp")
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            val readBack = temp.readBytes()
            when (val result = BackupArchiveCodec.decodeAndValidate(readBack)) {
                is ArchiveDecodeResult.Invalid -> throw IOException("Export read-back validation failed: ${result.errors.take(2).joinToString("; ")}")
                is ArchiveDecodeResult.Valid -> Unit
            }
            if (!temp.renameTo(target)) throw IOException("Could not finalize export file")
            ExportArtifact(target, fileName, target.length(), sha256(bytes))
        } catch (e: Exception) {
            temp.delete()
            target.delete()
            throw e
        }
    }

    fun shareUri(artifact: ExportArtifact): Uri =
        FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", artifact.file)

    /** Return true only after the destination stream was closed and its bytes validated as a ZIP. */
    suspend fun saveToUri(uri: Uri, artifact: ExportArtifact): Boolean = withContext(Dispatchers.IO) {
        try {
            val bytes = artifact.file.readBytes()
            val output = appContext.contentResolver.openOutputStream(uri, "w") ?: return@withContext false
            output.use { it.write(bytes); it.flush() }
            val readBack = appContext.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    buffer.write(chunk, 0, n)
                }
                buffer.toByteArray()
            }
            readBack != null && readBack.contentEquals(bytes) && BackupArchiveCodec.decodeAndValidate(readBack) is ArchiveDecodeResult.Valid
        } catch (_: Exception) {
            false
        }
    }

    suspend fun readArchive(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        val input = appContext.contentResolver.openInputStream(uri) ?: throw IOException("无法打开所选 ZIP")
        input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_ARCHIVE_BYTES) throw IOException("文件超过允许的备份大小")
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
    }

    fun cleanupExcept(keep: ExportArtifact?) {
        exportDir.mkdirs()
        exportDir.listFiles()?.forEach { file ->
            if (keep == null || file.name != keep.fileName) file.delete()
        }
    }

    /** Sweep expired private-cache exports left behind by a process death during share. */
    fun cleanupOlderThan(maxAgeMs: Long) {
        exportDir.mkdirs()
        val cutoff = System.currentTimeMillis() - maxAgeMs
        exportDir.listFiles()?.forEach { file -> if (file.lastModified() < cutoff) file.delete() }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
