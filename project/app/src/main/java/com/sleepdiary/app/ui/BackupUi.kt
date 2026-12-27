package com.sleepdiary.app.ui

import android.net.Uri

data class RestorePreview(
    val fileName: String,
    val nightCount: Int,
    val activeNightCount: Int,
    val tombstoneCount: Int,
    val captureCount: Int,
    val draftCount: Int,
    val sessionCount: Int,
    val metaRevision: Int,
    val willReplaceExisting: Boolean,
    val existingNightCount: Int,
)

sealed interface BackupEvent {
    data class RequestSave(val suggestedName: String) : BackupEvent
    data class ShareZip(val uri: Uri, val fileName: String) : BackupEvent
}
