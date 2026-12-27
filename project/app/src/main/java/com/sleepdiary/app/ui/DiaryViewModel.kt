package com.sleepdiary.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sleepdiary.app.data.ConfirmResult
import com.sleepdiary.app.data.DiaryDialog
import com.sleepdiary.app.data.DiaryPhase
import com.sleepdiary.app.data.DiaryRepository
import com.sleepdiary.app.data.DiarySnapshot
import com.sleepdiary.app.data.MarkWakeResult
import com.sleepdiary.app.data.OverwriteRequest
import com.sleepdiary.app.data.SaveNightResult
import com.sleepdiary.app.data.RestoreResult
import com.sleepdiary.app.data.StartAttemptResult
import com.sleepdiary.app.data.contractDateTimeToEpochMs
import com.sleepdiary.app.data.local.entity.NightEntity
import com.sleepdiary.app.domain.NightData
import com.sleepdiary.app.domain.parseHHMM
import com.sleepdiary.app.export.ArchiveDecodeResult
import com.sleepdiary.app.export.BackupArchiveCodec
import com.sleepdiary.app.export.BackupArchiveData
import com.sleepdiary.app.export.BackupFileManager
import com.sleepdiary.app.export.ExportArtifact
import com.sleepdiary.app.reminders.AlarmReminderScheduler
import com.sleepdiary.app.reminders.ReminderCoordinator
import com.sleepdiary.app.reminders.ReminderKind
import com.sleepdiary.app.reminders.ReminderRuntime
import com.sleepdiary.app.reminders.ReminderSettings
import com.sleepdiary.app.reminders.ReminderSettingsStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class DraftForm(
    val targetWakeDate: String = "",
    val phase: String? = null,
    val morningRequirement: String? = null,
    val latestOutOfBed: String? = null,
    val plannedAttemptTime: String? = null,
)

data class DiaryUiState(
    val loading: Boolean = true,
    val phase: DiaryPhase = DiaryPhase.Idle,
    val planningDate: String = "",
    val draft: DraftForm = DraftForm(),
    val hasDraft: Boolean = false,
    val workData: NightData? = null,
    val nights: List<NightEntity> = emptyList(),
    val diaryStartDate: String? = null,
    val metaRevision: Int = 0,
    val reminders: ReminderSettings = ReminderSettings(),
    val notificationPermissionGranted: Boolean = true,
    val appNotificationsEnabled: Boolean = true,
    val exactAlarmAllowed: Boolean = true,
    val exactAlarmConfigurable: Boolean = false,
) {
    val activeNights: List<NightEntity> get() = nights.filter { it.deletedAtMs == null }

    fun night(wakeDate: String): NightEntity? = nights.firstOrNull { it.data.wakeDate == wakeDate }
}

/**
 * A deliberately small observable facade. The repository owns every business invariant; the
 * ViewModel only holds editable copies (so text input is not reset mid-keystroke), launches
 * commands, refreshes after state transitions and surfaces explicit dialogs for confirmations.
 */
class DiaryViewModel(
    private val appContext: Context,
    private val repository: DiaryRepository,
    private val reminderCoordinator: ReminderCoordinator,
    private val reminderSettingsStore: ReminderSettingsStore,
    private val backupFileManager: BackupFileManager,
) : ViewModel() {
    private val _state = MutableStateFlow(DiaryUiState())
    val state: StateFlow<DiaryUiState> = _state.asStateFlow()

    private val _dialog = MutableStateFlow<DiaryDialog?>(null)
    val dialog: StateFlow<DiaryDialog?> = _dialog.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val _backupBusy = MutableStateFlow(false)
    val backupBusy: StateFlow<Boolean> = _backupBusy.asStateFlow()

    private val _actionBusy = MutableStateFlow(false)
    val actionBusy: StateFlow<Boolean> = _actionBusy.asStateFlow()

    private val _restorePreview = MutableStateFlow<RestorePreview?>(null)
    val restorePreview: StateFlow<RestorePreview?> = _restorePreview.asStateFlow()

    private val _backupEvents = MutableSharedFlow<BackupEvent>(extraBufferCapacity = 4)
    val backupEvents: SharedFlow<BackupEvent> = _backupEvents.asSharedFlow()
    private var pendingExport: ExportArtifact? = null
    private var pendingRestoreArchive: BackupArchiveData? = null
    private var shareCleanupJob: Job? = null

    init {
        backupFileManager.cleanupOlderThan(BackupFileManager.SHARE_CACHE_TTL_MS)
        refreshCapabilities()
        viewModelScope.launch {
            reminderSettingsStore.settingsFlow.collect { settings ->
                _state.update { it.copy(reminders = settings) }
            }
        }
        refresh()
    }

    private fun message(text: String) { _events.tryEmit(text) }

    private fun launchExclusiveAction(block: suspend () -> Unit) {
        if (_actionBusy.value) return
        _actionBusy.value = true
        viewModelScope.launch {
            try {
                block()
            } finally {
                _actionBusy.value = false
            }
        }
    }

    private suspend fun refreshSnapshotNow() {
        runCatching { repository.snapshot() }
            .onSuccess { snapshot ->
                applySnapshot(snapshot)
                refreshRemindersQuietly()
            }
            .onFailure { message("读取本地记录失败：${it.javaClass.simpleName}") }
    }

    fun refresh() {
        viewModelScope.launch { refreshSnapshotNow() }
    }

    /** Called from Activity.onResume: permission state may have changed while away. */
    fun onAppResumed() {
        refreshCapabilities()
        refreshRemindersQuietly()
    }

    fun refreshCapabilities() {
        val notifications = appContext.getSystemService(NotificationManager::class.java)
        val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val exactScheduler = AlarmReminderScheduler(appContext)
        _state.update {
            it.copy(
                notificationPermissionGranted = runtimeGranted,
                appNotificationsEnabled = notifications.areNotificationsEnabled(),
                exactAlarmAllowed = exactScheduler.canScheduleExactAlarms(),
                exactAlarmConfigurable = exactScheduler.canUseExactAlarmPermission(),
            )
        }
    }

    fun refreshRemindersQuietly() {
        viewModelScope.launch { runCatching { reminderCoordinator.refresh() } }
    }

    fun setBedtime(minute: Int) {
        viewModelScope.launch {
            runCatching {
                reminderSettingsStore.setBedtime(minute)
                reminderCoordinator.refresh()
            }.onFailure { message("提醒时间保存失败") }
        }
    }

    fun backfill(date: LocalDate, answers: NightData, allowEarlier: Boolean, saved: () -> Unit) {
        launchExclusiveAction {
            runCatching { repository.backfill(date, answers, allowEarlier) }.onSuccess {
                when (it) {
                    is SaveNightResult.Saved -> { refreshSnapshotNow(); saved(); message("已补记 $date") }
                    is SaveNightResult.Unchanged -> message("当天已有记录或删除标记，未覆盖")
                    is SaveNightResult.Invalid -> message("请检查醒来日期和填写内容")
                    else -> message("补记失败")
                }
            }.onFailure { message("补记失败，原记录未改变") }
        }
    }

    fun setReminderEnabled(kind: ReminderKind, enabled: Boolean) {
        _state.update { state ->
            val updated = when (kind) {
                ReminderKind.EVENING_A -> state.reminders.copy(eveningAEnabled = enabled)
                ReminderKind.WAKE_MORNING -> state.reminders.copy(wakeEnabled = enabled)
                ReminderKind.AFTERNOON_C -> state.reminders.copy(afternoonCEnabled = enabled)
            }
            state.copy(reminders = updated)
        }
        viewModelScope.launch {
            runCatching {
                reminderSettingsStore.setEnabled(kind, enabled)
                reminderCoordinator.refresh()
            }.onFailure { message("提醒设置保存失败") }
        }
    }

    private fun applySnapshot(snapshot: DiarySnapshot) {
        val phase = snapshot.phase
        val currentDraft = snapshot.draft
        _state.value = DiaryUiState(
            loading = false,
            phase = phase,
            planningDate = snapshot.planningDate.toString(),
            draft = currentDraft?.let {
                DraftForm(it.targetWakeDate, it.phase, it.morningRequirement, it.latestOutOfBed, it.plannedAttemptTime)
            } ?: DraftForm(targetWakeDate = snapshot.planningDate.toString()),
            hasDraft = currentDraft != null,
            workData = snapshot.workData ?: if (phase is DiaryPhase.CandidateWake) emptyWork() else null,
            nights = snapshot.nights,
            diaryStartDate = snapshot.diaryStartDate?.toString(),
            metaRevision = snapshot.metaRevision,
            reminders = _state.value.reminders,
            notificationPermissionGranted = _state.value.notificationPermissionGranted,
            appNotificationsEnabled = _state.value.appNotificationsEnabled,
            exactAlarmAllowed = _state.value.exactAlarmAllowed,
            exactAlarmConfigurable = _state.value.exactAlarmConfigurable,
        )
    }

    private fun emptyWork(): NightData =
        com.sleepdiary.app.data.emptyWorkData()

    fun dismissDialog() { _dialog.value = null }
    fun showMessage(text: String) { message(text) }

    // ---- A-section draft -------------------------------------------------

    fun updateDraft(form: DraftForm) {
        val previous = _state.value.draft.targetWakeDate
        _state.update { it.copy(draft = form, hasDraft = true) }
        viewModelScope.launch {
            runCatching {
                repository.saveDraft(
                    targetWakeDate = form.targetWakeDate,
                    phase = form.phase,
                    morningRequirement = form.morningRequirement,
                    latestOutOfBed = form.latestOutOfBed,
                    plannedAttemptTime = form.plannedAttemptTime,
                    previousTargetDate = previous.takeIf { _state.value.hasDraft && it != form.targetWakeDate },
                )
            }.onSuccess { refreshRemindersQuietly() }
                .onFailure { message("草稿保存失败，请检查日期格式") }
        }
    }

    // ---- state-machine commands -----------------------------------------

    var bedtimeAnswers by androidx.compose.runtime.mutableStateOf(emptyWork())
        private set

    fun changeBedtime(answers: NightData) { bedtimeAnswers = answers }

    fun startAttempt() {
        launchExclusiveAction {
            val state = _state.value
            // A phone may stay on the home screen overnight. Use the current date at tap time.
            val now = com.sleepdiary.app.domain.contractNow()
            val explicitDraftDate = state.draft.targetWakeDate
                .takeIf { it.isNotBlank() && it != state.planningDate }
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val draftTarget = when {
                explicitDraftDate != null -> explicitDraftDate
                state.night(now.toLocalDate().toString())?.let { it.deletedAtMs == null } == true -> now.toLocalDate().plusDays(1)
                else -> com.sleepdiary.app.domain.targetWakeDateAt(now.toInstant())
            }
            when (val result = repository.requestStartAttempt(draftTarget, bedtimeAnswers)) {
                is StartAttemptResult.Started -> { bedtimeAnswers = emptyWork(); _dialog.value = null; refreshSnapshotNow(); message("已记下睡前时间，晚安") }
                is StartAttemptResult.UpdateAttemptPrompt -> _dialog.value = DiaryDialog.UpdateAttempt(result.session.attemptStartedAtMs ?: 0L)
                is StartAttemptResult.TargetOccupied -> _dialog.value = DiaryDialog.StartTargetOccupied(result.targetWakeDate)
            }
        }
    }

    fun confirmUpdateAttempt() {
        launchExclusiveAction {
            val updated = repository.confirmUpdateAttempt()
            _dialog.value = null
            if (updated != null) { refreshSnapshotNow(); message("开始时间已更新为现在") }
        }
    }

    fun requestStartWithTarget(dateText: String) {
        val target = runCatching { LocalDate.parse(dateText) }.getOrNull()
        if (target == null) { message("日期格式应为 YYYY-MM-DD"); return }
        launchExclusiveAction {
            when (val result = repository.requestStartAttempt(target, bedtimeAnswers)) {
                is StartAttemptResult.Started -> { bedtimeAnswers = emptyWork(); _dialog.value = null; refreshSnapshotNow(); message("已按新目标日开始") }
                is StartAttemptResult.UpdateAttemptPrompt -> _dialog.value = DiaryDialog.UpdateAttempt(result.session.attemptStartedAtMs ?: 0L)
                is StartAttemptResult.TargetOccupied -> _dialog.value = DiaryDialog.StartTargetOccupied(result.targetWakeDate)
            }
        }
    }

    fun markWake() {
        launchExclusiveAction {
            when (val result = repository.markWake()) {
                is MarkWakeResult.Candidate -> { _dialog.value = null; refreshSnapshotNow() }
                is MarkWakeResult.UpdateCandidatePrompt ->
                    _dialog.value = DiaryDialog.UpdateWake(result.session.candidateWakeAtMs ?: 0L)
            }
        }
    }

    fun confirmUpdateCandidateNow() {
        launchExclusiveAction {
            val updated = repository.confirmUpdateCandidate()
            _dialog.value = null
            if (updated != null) { refreshSnapshotNow(); message("醒来时间已更新为现在") }
        }
    }

    fun openCandidateTimeEditor() {
        val phase = _state.value.phase as? DiaryPhase.CandidateWake ?: return
        val ms = phase.candidateWakeAtMs
        val date = com.sleepdiary.app.data.epochMsToContractDate(ms)
        val time = com.sleepdiary.app.data.epochMsToContractHHMM(ms)
        _dialog.value = DiaryDialog.EditWake(date, time)
    }

    fun updateCandidateTime(dateText: String, timeText: String) {
        val date = runCatching { LocalDate.parse(dateText) }.getOrNull()
        val time = parseHHMM(timeText)
        if (date == null || time == null) { message("日期或时间格式不合法"); return }
        val epoch = contractDateTimeToEpochMs(date.toString(), time.format(DateTimeFormatter.ofPattern("HH:mm")))
        launchExclusiveAction {
            val updated = repository.updateCandidateWakeAt(epoch)
            _dialog.value = null
            if (updated != null) { refreshSnapshotNow(); message("醒来时间已改为 $date $timeText") }
        }
    }

    fun cancelPending(sessionId: String) {
        launchExclusiveAction {
            if (repository.cancelPending(sessionId)) {
                bedtimeAnswers = emptyWork()
                refreshSnapshotNow()
                message("已撤销本次打卡，原有日记未变")
            } else refreshSnapshotNow()
        }
    }

    fun revertWake() {
        launchExclusiveAction {
            val updated = repository.revertWake()
            if (updated != null) { _dialog.value = null; refreshSnapshotNow(); message("已撤回醒来时间，继续睡吧") }
        }
    }

    fun updateWork(transform: (NightData) -> NightData) {
        val newValue = transform(_state.value.workData ?: emptyWork())
        _state.update { it.copy(workData = newValue) }
        viewModelScope.launch {
            runCatching {
                if (repository.saveCandidateWork(newValue)) reminderCoordinator.refresh()
            }
        }
    }

    fun confirmAndSave() {
        val work = _state.value.workData
        launchExclusiveAction {
            when (val result = repository.confirmAndSave(workOverride = work)) {
                is ConfirmResult.Recorded -> {
                    _dialog.value = null
                    refreshSnapshotNow()
                    message(if (result.idempotent) "已经保存过，没有重复建记录" else "已保存，可在「记录」里修改")
                }
                is ConfirmResult.Collision -> _dialog.value = DiaryDialog.Collision(result.existing.revision, result.changes)
                is ConfirmResult.TombstoneExists -> _dialog.value = DiaryDialog.Tombstone(result.existing.data.wakeDate, result.existing.revision)
                is ConfirmResult.EntryBeforeStart -> message("醒来日期 ${result.wakeDate} 早于日记起始日 ${result.diaryStartDate}；请在「记录」中调整起始日")
                is ConfirmResult.Invalid -> message("尚未保存：${result.issues.joinToString("；") { it.path }} 有格式问题")
                ConfirmResult.NoCandidate -> message("当前没有待保存的醒来时间")
            }
        }
    }

    fun confirmOverwrite(selectedFields: Set<String>) {
        val collision = _dialog.value as? DiaryDialog.Collision ?: return
        if (selectedFields.isEmpty()) { message("请至少勾选一个要覆盖的字段"); return }
        val work = _state.value.workData
        launchExclusiveAction {
            when (val result = repository.confirmAndSave(
                workOverride = work,
                overwrite = OverwriteRequest(collision.expectedRevision, selectedFields),
            )) {
                is ConfirmResult.Recorded -> { _dialog.value = null; refreshSnapshotNow(); message("按要求覆盖已选字段并保存") }
                is ConfirmResult.Collision -> {
                    _dialog.value = DiaryDialog.Collision(result.existing.revision, result.changes)
                    message("预览已更新，请重新核对所选字段")
                }
                is ConfirmResult.Invalid -> message("尚未保存：${result.issues.joinToString("；") { it.path }} 有格式问题")
                is ConfirmResult.TombstoneExists -> _dialog.value = DiaryDialog.Tombstone(result.existing.data.wakeDate, result.existing.revision)
                is ConfirmResult.EntryBeforeStart -> message("醒来日期早于日记起始日")
                ConfirmResult.NoCandidate -> message("当前没有待确认的醒来时间")
            }
        }
    }

    fun restoreTombstone(revision: Int) {
        launchExclusiveAction {
            when (val result = repository.restoreTombstone(revision)) {
                is ConfirmResult.Recorded -> { _dialog.value = null; refreshSnapshotNow(); message("已恢复该日期的原记录") }
                is ConfirmResult.TombstoneExists -> _dialog.value = DiaryDialog.Tombstone(result.existing.data.wakeDate, result.existing.revision)
                else -> { _dialog.value = null; refreshSnapshotNow(); message("无法恢复，请刷新后重试") }
            }
        }
    }

    fun openCollisionTargetEditor() {
        val phase = _state.value.phase as? DiaryPhase.CandidateWake ?: return
        _dialog.value = DiaryDialog.EditTarget(phase.session.sessionId, phase.session.targetWakeDate)
    }

    fun changeTarget(dateText: String) {
        val session = (_dialog.value as? DiaryDialog.EditTarget) ?: return
        val target = runCatching { LocalDate.parse(dateText) }.getOrNull()
        if (target == null) { message("日期格式应为 YYYY-MM-DD"); return }
        viewModelScope.launch {
            if (repository.changeTargetWakeDate(session.sessionId, target)) {
                _dialog.value = null
                refresh()
                message("目标日已改为 $target；末醒日期仍以候选时刻为准，可继续调整末醒时间")
            } else {
                message("目标日未改；请刷新状态")
            }
        }
    }

    // ---- formal record edits / history ---------------------------------

    private fun updateNightLocally(wakeDate: String, edit: (NightEntity) -> NightEntity) {
        _state.update { state -> state.copy(nights = state.nights.map { if (it.data.wakeDate == wakeDate) edit(it) else it }) }
    }

    fun editNight(wakeDate: String, transform: (NightData) -> NightData) {
        val existing = _state.value.night(wakeDate) ?: return
        val rawEdited = transform(existing.data)
        updateNightLocally(wakeDate) { it.copy(data = rawEdited) }
        viewModelScope.launch {
            when (val result = repository.saveRecord(wakeDate, rawEdited)) {
                is SaveNightResult.Saved -> {
                    updateNightLocally(wakeDate) { local ->
                        local.copy(
                            data = local.data.copy(
                                entryNo = result.night.data.entryNo,
                                caseA = result.night.data.caseA,
                                caseB = result.night.data.caseB,
                            ),
                            revision = result.night.revision,
                            updatedAtMs = result.night.updatedAtMs,
                        )
                    }
                    runCatching { reminderCoordinator.refresh() }
                }
                is SaveNightResult.Invalid -> message("尚未保存：${result.issues.joinToString("；") { it.path }}")
                is SaveNightResult.Unchanged -> {
                    updateNightLocally(wakeDate) { it.copy(revision = result.night.revision) }
                }
                SaveNightResult.NotFound -> { message("记录不存在或已删除"); refresh() }
            }
        }
    }

    fun askDelete(wakeDate: String) { _dialog.value = DiaryDialog.DeleteNight(wakeDate) }

    fun confirmDelete() {
        val dialog = _dialog.value as? DiaryDialog.DeleteNight ?: return
        launchExclusiveAction {
            val deleted = repository.deleteNight(dialog.wakeDate)
            _dialog.value = null
            refreshSnapshotNow()
            message(if (deleted) "已删除 ${dialog.wakeDate}（写入墓碑，保留历史审计）" else "记录已删除或不存在")
        }
    }

    fun resetDiaryStartDate(dateText: String) {
        val newStart = runCatching { LocalDate.parse(dateText) }.getOrNull()
        if (newStart == null) { message("日期格式应为 YYYY-MM-DD"); return }
        viewModelScope.launch {
            val result = runCatching { repository.resetDiaryStartDate(newStart) }
            result.onSuccess { changed ->
                _dialog.value = null
                refresh()
                message("起始日已重设；重算了 $changed 条记录的 entry_no 并升修订")
            }.onFailure { message("重设失败：${it.message ?: "请检查记录数据"}") }
        }
    }

    fun openResetDiaryStart() {
        _dialog.value = DiaryDialog.ResetDiaryStart(_state.value.diaryStartDate)
    }

    // ---- Manual ZIP export / backup / restore ---------------------------

    fun requestSaveBackup() {
        if (_backupBusy.value) return
        shareCleanupJob?.cancel()
        viewModelScope.launch {
            _backupBusy.value = true
            runCatching { backupFileManager.createExport() }
                .onSuccess { artifact ->
                    pendingExport = artifact
                    _backupBusy.value = false
                    _backupEvents.emit(BackupEvent.RequestSave(artifact.fileName))
                }
                .onFailure { e ->
                    _backupBusy.value = false
                    message("备份生成/读回校验失败：${e.message ?: e.javaClass.simpleName}")
                }
        }
    }

    /** Called with null when the system document picker was cancelled. */
    fun completeSaveBackup(uri: Uri?) {
        val artifact = pendingExport ?: return
        if (uri == null) {
            backupFileManager.cleanupExcept(null)
            pendingExport = null
            message("已取消另存；未保留临时包")
            return
        }
        viewModelScope.launch {
            _backupBusy.value = true
            val saved = runCatching { backupFileManager.saveToUri(uri, artifact) }.getOrDefault(false)
            _backupBusy.value = false
            pendingExport = null
            backupFileManager.cleanupExcept(null)
            message(if (saved) "已保存到所选位置；ZIP 校验通过" else "保存失败：未确认目标位置写入完整，请重试")
        }
    }

    fun requestShareBackup() {
        if (_backupBusy.value) return
        shareCleanupJob?.cancel()
        viewModelScope.launch {
            _backupBusy.value = true
            runCatching {
                val artifact = backupFileManager.createExport()
                pendingExport = artifact
                backupFileManager.shareUri(artifact) to artifact.fileName
            }.onSuccess { (uri, name) ->
                _backupBusy.value = false
                _backupEvents.emit(BackupEvent.ShareZip(uri, name))
            }.onFailure { e ->
                _backupBusy.value = false
                message("备份生成/读回校验失败：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Called by the activity-result launcher after the system share chooser returns. */
    fun onShareChooserReturned() {
        val artifact = pendingExport ?: return
        shareCleanupJob?.cancel()
        shareCleanupJob = viewModelScope.launch {
            delay(BackupFileManager.SHARE_CACHE_TTL_MS)
            if (pendingExport === artifact) {
                backupFileManager.cleanupExcept(null)
                pendingExport = null
            }
        }
    }

    fun onShareStartFailed() {
        shareCleanupJob?.cancel()
        pendingExport = null
        backupFileManager.cleanupExcept(null)
    }

    fun inspectBackup(uri: Uri) {
        if (_backupBusy.value) return
        viewModelScope.launch {
            _backupBusy.value = true
            runCatching {
                val bytes = backupFileManager.readArchive(uri)
                val parsed = BackupArchiveCodec.decodeAndValidate(bytes)
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "backup.zip"
                when (parsed) {
                    is ArchiveDecodeResult.Invalid -> {
                        message("备份校验失败：${parsed.errors.take(2).joinToString("；")}")
                        null
                    }
                    is ArchiveDecodeResult.Valid -> {
                        pendingRestoreArchive = parsed.archive
                        val existingNonEmpty = _state.value.nights.isNotEmpty() || _state.value.hasDraft ||
                            _state.value.phase !is DiaryPhase.Idle
                        RestorePreview(
                            fileName = name,
                            nightCount = parsed.archive.nights.size,
                            activeNightCount = parsed.archive.nights.count { it.deletedAt == null },
                            tombstoneCount = parsed.archive.nights.count { it.deletedAt != null },
                            captureCount = parsed.archive.nights.sumOf { it.captures.size } + parsed.archive.work?.captures.orEmpty().size,
                            draftCount = if (parsed.archive.work?.draft != null) 1 else 0,
                            sessionCount = if (parsed.archive.work?.session != null) 1 else 0,
                            metaRevision = parsed.archive.meta.metaRevision,
                            willReplaceExisting = existingNonEmpty,
                            existingNightCount = _state.value.nights.size,
                        )
                    }
                }
            }.onSuccess { preview -> _restorePreview.value = preview }
                .onFailure { message("无法读取备份：${it.message ?: it.javaClass.simpleName}") }
            _backupBusy.value = false
        }
    }

    fun cancelRestorePreview() {
        _restorePreview.value = null
        pendingRestoreArchive = null
    }

    fun confirmRestore() {
        val preview = _restorePreview.value ?: return
        val archive = pendingRestoreArchive ?: return
        if (_backupBusy.value) return
        viewModelScope.launch {
            _backupBusy.value = true
            when (val result = runCatching { repository.restoreBackup(archive, preview.willReplaceExisting) }.getOrNull()) {
                is RestoreResult.Restored -> {
                    _restorePreview.value = null
                    pendingRestoreArchive = null
                    _backupBusy.value = false
                    refresh()
                    message("已恢复 ${result.counts.nights} 夜（含墓碑 ${result.counts.tombstones}）；revision/创建时间/captures 保留")
                }
                is RestoreResult.NeedsConfirmation -> {
                    _backupBusy.value = false
                    message("本地数据已变化，请重新选择 ZIP 并预览后再确认替换")
                    cancelRestorePreview()
                }
                null -> {
                    _backupBusy.value = false
                    message("恢复失败：未写入任何部分，原数据未变")
                }
            }
        }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val appContext = context.applicationContext
                val runtime = ReminderRuntime.components(appContext)
                val backupFileManager = BackupFileManager(appContext, runtime.repository, Clock.systemUTC())
                return DiaryViewModel(
                    appContext,
                    runtime.repository,
                    runtime.coordinator,
                    runtime.settingsStore,
                    backupFileManager,
                ) as T
            }
        }
    }
}
