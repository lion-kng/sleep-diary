package com.sleepdiary.app.data

/** Explicit user-decision prompts. No dialog action is inferred from a normal field save. */
sealed interface DiaryDialog {
    data class UpdateAttempt(val oldEpochMs: Long) : DiaryDialog
    data class UpdateWake(val oldEpochMs: Long) : DiaryDialog
    data class EditWake(val date: String, val time: String) : DiaryDialog
    data class StartTargetOccupied(val occupiedWakeDate: String) : DiaryDialog
    data class EditTarget(val sessionId: String, val currentTarget: String) : DiaryDialog
    data class Collision(
        val expectedRevision: Int,
        val changes: List<NightFieldChange>,
    ) : DiaryDialog
    data class Tombstone(val wakeDate: String, val revision: Int) : DiaryDialog
    data class DeleteNight(val wakeDate: String) : DiaryDialog
    data class ResetDiaryStart(val current: String?) : DiaryDialog
}
