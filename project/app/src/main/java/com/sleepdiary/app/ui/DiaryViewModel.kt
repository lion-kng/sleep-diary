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
import com.sleepdiary.app.domain.ValidationIssue
import com.sleepdiary.app.domain.forPreviousDay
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

sealed interface NightSaveStatus {
    data object Idle : NightSaveStatus
    data object Saving : NightSaveStatus
    data object Saved : NightSaveStatus
    data class Error(val message: String) : NightSaveStatus
}

data class BackfillDraft(
    val date: String,
    val data: NightData,
) {
    val isDirty: Boolean
        get() = data.copy(wakeDate = "", priorWakeDate = null, entryNo = 1) !=
            NightData.empty(LocalDate.parse(date), 1).copy(wakeDate = "", priorWakeDate = null, entryNo = 1)
}

internal const val EDIT_DEBOUNCE_MS = 500L

/**
 * Separates the cancellable debounce timer from a single serialized in-flight persist coroutine.
 * [flush], [cancelPending], [flushAndRun] and [cancelAndRun] never cancel an active DB write.
 */
internal class SerialDebounceWriter<T>(
    private val scope: CoroutineScope,
    private val debounceMs: Long = EDIT_DEBOUNCE_MS,
    private val persist: suspend (value: T, version: Long, isLatest: () -> Boolean) -> Unit,
    private val onPersistFailure: (value: T, version: Long, error: Exception, isLatest: () -> Boolean) -> Boolean,
) {
    private val lock = Any()
    private val mutex = Mutex()
    private var debounceJob: Job? = null
    private var persistJob: Job? = null
    private var pendingValue: T? = null
    private var pendingVersion: Long = 0L

    var version: Long = 0L
        private set

    fun hasPending(): Boolean = synchronized(lock) { pendingValue != null }

    fun currentPending(): T? = synchronized(lock) { pendingValue }

    fun hasActiveDebounce(): Boolean = synchronized(lock) { debounceJob?.isActive == true }

    fun submit(value: T, debounce: Boolean): Long {
        val (oldDebounce, assignedVersion) = synchronized(lock) {
            val prev = debounceJob
            debounceJob = null
            version += 1L
            val nextVersion = version
            pendingValue = value
            pendingVersion = nextVersion
            prev to nextVersion
        }
        oldDebounce?.cancel()
        if (debounce) {
            val job = scope.launch {
                delay(debounceMs)
                synchronized(lock) {
                    if (debounceJob === coroutineContext[Job]) debounceJob = null
                }
                startDrain()
            }
            synchronized(lock) {
                if (version == assignedVersion && pendingValue != null && !job.isCompleted) {
                    debounceJob = job
                } else {
                    job.cancel()
                }
            }
        } else {
            startDrain()
        }
        return assignedVersion
    }

    /** Cancels only the debounce delay job, never an in-flight persist job, and drains pending. */
    fun flush() {
        val (oldDebounce, shouldDrain) = synchronized(lock) {
            val prev = debounceJob
            debounceJob = null
            prev to (pendingValue != null)
        }
        oldDebounce?.cancel()
        if (shouldDrain) {
            startDrain()
        }
    }

    /**
     * Cancels only the debounce delay job, clears pending data, and advances [version] so any
     * in-flight persist sees `isLatest() == false`.
     */
    fun cancelPending(): Long {
        val (oldDebounce, nextVersion) = synchronized(lock) {
            val prev = debounceJob
            debounceJob = null
            pendingValue = null
            version += 1L
            prev to version
        }
        oldDebounce?.cancel()
        return nextVersion
    }

    /**
     * Cancels the debounce timer, drains pending writes synchronously under [mutex], and runs
     * [block] before releasing [mutex].
     */
    suspend fun <R> flushAndRun(block: suspend () -> R): R {
        val oldDebounce = synchronized(lock) {
            val prev = debounceJob
            debounceJob = null
            prev
        }
        oldDebounce?.cancel()
        return mutex.withLock {
            drainLocked()
            block()
        }
    }

    /**
     * Cancels pending debounce, clears pending data, advances [version], waits for any in-flight
     * persist to settle under [mutex], and then executes [block].
     */
    suspend fun <R> cancelAndRun(block: suspend () -> R): R {
        cancelPending()
        return mutex.withLock {
            block()
        }
    }

    private fun startDrain() {
        synchronized(lock) {
            if (persistJob?.isActive == true || !scope.isActive) return
            val launched = scope.launch {
                var pausedAfterFailure = false
                try {
                    mutex.withLock {
                        pausedAfterFailure = drainLocked()
                    }
                } finally {
                    val shouldRestart = synchronized(lock) {
                        persistJob = null
                        !pausedAfterFailure && pendingValue != null && debounceJob?.isActive != true && scope.isActive
                    }
                    if (shouldRestart) {
                        startDrain()
                    }
                }
            }
            if (!launched.isCompleted) {
                persistJob = launched
            }
        }
    }

    /** Returns true if draining paused after re-queueing a failed item (prevents tight spin). */
    private suspend fun drainLocked(): Boolean {
        while (true) {
            val item = synchronized(lock) {
                val value = pendingValue ?: return false
                val itemVersion = pendingVersion
                pendingValue = null
                value to itemVersion
            }
            val (value, itemVersion) = item
            val isLatest = { synchronized(lock) { version == itemVersion } }
            try {
                persist(value, itemVersion, isLatest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val requeue = onPersistFailure(value, itemVersion, e, isLatest)
                if (requeue) {
                    synchronized(lock) {
                        if (version == itemVersion && pendingValue == null) {
                            pendingValue = value
                            pendingVersion = itemVersion
                        }
                    }
                    return true
                }
            }
        }
    }
}

internal suspend fun executeNightPersist(
    save: suspend () -> SaveNightResult,
    isLatest: () -> Boolean,
    onUpdateLocal: (SaveNightResult, Boolean) -> Unit,
    onStatus: (NightSaveStatus) -> Unit,
    onClearStatus: () -> Unit,
    onMessage: (String) -> Unit,
    onRefreshReminders: suspend () -> Unit,
    onRefreshAll: () -> Unit,
) {
    val result = save()
    val latest = isLatest()
    when (result) {
        is SaveNightResult.Saved -> {
            onUpdateLocal(result, latest)
            if (latest) {
                onStatus(NightSaveStatus.Saved)
                try {
                    onRefreshReminders()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Reminder refresh is best-effort and must not fail a committed save.
                }
            }
        }
        is SaveNightResult.Invalid -> {
            if (latest) {
                val detail = formatValidationIssues(result.issues)
                val errorText = if (detail.isNotBlank()) "尚未保存：$detail" else "尚未保存，请检查填写内容"
                onStatus(NightSaveStatus.Error(errorText))
                onMessage(errorText)
            }
        }
        is SaveNightResult.Unchanged -> {
            onUpdateLocal(result, latest)
            if (latest) {
                onStatus(NightSaveStatus.Saved)
            }
        }
        SaveNightResult.NotFound -> {
            if (latest) {
                onClearStatus()
                onMessage("记录不存在或已删除")
                onRefreshAll()
            }
        }
    }
}

internal fun runExclusiveWorkCommand(
    actionBusy: MutableStateFlow<Boolean>,
    scope: CoroutineScope,
    workWriter: SerialDebounceWriter<NightData>,
    readWork: () -> NightData?,
    action: suspend (NightData?) -> Unit,
): Boolean {
    if (actionBusy.value) return false
    actionBusy.value = true
    scope.launch {
        try {
            workWriter.cancelAndRun {
                action(readWork())
            }
        } finally {
            actionBusy.value = false
        }
    }
    return true
}

internal fun defaultBackfillDate(
    today: LocalDate,
    diaryStartDate: LocalDate?,
    activeWakeDates: Set<String>,
): LocalDate {
    if (diaryStartDate == null) {
        var candidate = today
        repeat(3650) {
            if (candidate.toString() !in activeWakeDates) return candidate
            candidate = candidate.minusDays(1)
        }
        return today
    }
    if (today.isBefore(diaryStartDate)) return today
    var candidate = today
    while (!candidate.isBefore(diaryStartDate)) {
        if (candidate.toString() !in activeWakeDates) return candidate
        candidate = candidate.minusDays(1)
    }
    return today
}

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

    private val _nightSaveStatuses = MutableStateFlow<Map<String, NightSaveStatus>>(emptyMap())
    val nightSaveStatuses: StateFlow<Map<String, NightSaveStatus>> = _nightSaveStatuses.asStateFlow()

    private val _backfillDraft = MutableStateFlow<BackfillDraft?>(null)
    val backfillDraft: StateFlow<BackfillDraft?> = _backfillDraft.asStateFlow()

    private val workWriter = SerialDebounceWriter<NightData>(
        scope = viewModelScope,
        debounceMs = EDIT_DEBOUNCE_MS,
        persist = { toSave, _, _ -> persistPendingWork(toSave) },
        onPersistFailure = { _, _, _, isLatest ->
            if (isLatest()) {
                message("临时草稿保存失败，请稍后重试")
                true
            } else {
                false
            }
        },
    )

    private val nightWriters = mutableMapOf<String, SerialDebounceWriter<NightData>>()

    private fun nightWriter(wakeDate: String): SerialDebounceWriter<NightData> =
        synchronized(nightWriters) {
            nightWriters.getOrPut(wakeDate) {
                SerialDebounceWriter(
                    scope = viewModelScope,
                    debounceMs = EDIT_DEBOUNCE_MS,
                    persist = { toSave, _, isLatest -> persistNightEdit(wakeDate, toSave, isLatest) },
                    onPersistFailure = { _, _, _, isLatest ->
                        if (isLatest()) {
                            _nightSaveStatuses.update { it + (wakeDate to NightSaveStatus.Error("保存失败，请点击重试")) }
                            message("保存失败，请稍后重试")
                        }
                        false
                    },
                )
            }
        }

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

    fun ensureBackfillDraft() {
        if (_backfillDraft.value != null) return
        val current = _state.value
        val today = com.sleepdiary.app.domain.contractToday()
        val startDate = current.diaryStartDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val activeDates = current.activeNights.map { it.data.wakeDate }.toSet()
        val defaultDate = defaultBackfillDate(today, startDate, activeDates)
        _backfillDraft.value = BackfillDraft(
            date = defaultDate.toString(),
            data = NightData.empty(defaultDate, 1),
        )
    }

    fun updateBackfillDate(date: String) {
        val parsed = runCatching { LocalDate.parse(date) }.getOrNull() ?: return
        val current = _backfillDraft.value
        val base = current?.data ?: NightData.empty(parsed, 1)
        _backfillDraft.value = BackfillDraft(
            date = date,
            data = base.copy(wakeDate = date).forPreviousDay(parsed.minusDays(1)),
        )
    }

    fun updateBackfillData(data: NightData) {
        val current = _backfillDraft.value ?: return
        _backfillDraft.value = current.copy(data = data)
    }

    fun clearBackfillDraft() {
        _backfillDraft.value = null
    }

    fun backfill(date: LocalDate, answers: NightData, allowEarlier: Boolean, saved: () -> Unit) {
        launchExclusiveAction {
            runCatching { repository.backfill(date, answers, allowEarlier) }.onSuccess {
                when (it) {
                    is SaveNightResult.Saved -> { _backfillDraft.value = null; refreshSnapshotNow(); saved(); message("已补记 $date") }
                    is SaveNightResult.Unchanged -> message("当天已有记录，未覆盖")
                    is SaveNightResult.Invalid -> {
                        val detail = formatValidationIssues(it.issues)
                        message(if (detail.isNotBlank()) "请检查：$detail" else "请检查醒来日期和填写内容")
                    }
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
                is StartAttemptResult.UpdateAttemptPrompt -> _dialog.value = DiaryDialog.UpdateAttempt(result.session.attemptStartedAtMs)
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
                is StartAttemptResult.UpdateAttemptPrompt -> _dialog.value = DiaryDialog.UpdateAttempt(result.session.attemptStartedAtMs)
                is StartAttemptResult.TargetOccupied -> _dialog.value = DiaryDialog.StartTargetOccupied(result.targetWakeDate)
            }
        }
    }

    fun markWake() {
        launchExclusiveAction {
            when (val result = repository.markWake()) {
                is MarkWakeResult.Candidate -> { _dialog.value = null; refreshSnapshotNow() }
                is MarkWakeResult.UpdateCandidatePrompt ->
                    _dialog.value = DiaryDialog.UpdateWake(result.session.candidateWakeAtMs)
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
            workWriter.cancelAndRun {
                if (repository.cancelPending(sessionId)) {
                    bedtimeAnswers = emptyWork()
                    refreshSnapshotNow()
                    message("已撤销本次打卡，原有日记未变")
                } else refreshSnapshotNow()
            }
        }
    }

    fun revertWake() {
        launchExclusiveAction {
            workWriter.flushAndRun {
                val updated = repository.revertWake()
                if (updated != null) { _dialog.value = null; refreshSnapshotNow(); message("已撤回醒来时间，继续睡吧") }
            }
        }
    }

    fun updateWork(debounce: Boolean = false, transform: (NightData) -> NightData) {
        val newValue = transform(_state.value.workData ?: emptyWork())
        _state.update { it.copy(workData = newValue) }
        workWriter.submit(newValue, debounce)
    }

    private suspend fun persistPendingWork(toSave: NightData) {
        if (repository.saveCandidateWork(toSave)) {
            try {
                reminderCoordinator.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Reminder refresh is best-effort and must not fail a committed work save.
            }
        }
    }

    fun flushWorkEdit() {
        workWriter.flush()
    }

    fun confirmAndSave() {
        runExclusiveWorkCommand(
            actionBusy = _actionBusy,
            scope = viewModelScope,
            workWriter = workWriter,
            readWork = { _state.value.workData },
        ) { work ->
            when (val result = repository.confirmAndSave(workOverride = work)) {
                is ConfirmResult.Recorded -> {
                    _dialog.value = null
                    refreshSnapshotNow()
                    message(if (result.idempotent) "已经保存过，没有重复建记录" else "已保存，可在「记录」里修改")
                }
                is ConfirmResult.Collision -> _dialog.value = DiaryDialog.Collision(result.existing.revision, result.changes)
                is ConfirmResult.EntryBeforeStart -> message("醒来日期 ${result.wakeDate} 早于日记起始日 ${result.diaryStartDate}；请在「记录」中调整起始日")
                is ConfirmResult.Invalid -> message("尚未保存：${formatValidationIssues(result.issues)} 有格式问题")
                ConfirmResult.NoCandidate -> message("当前没有待保存的醒来时间")
            }
        }
    }

    fun confirmOverwrite(selectedFields: Set<String>) {
        val collision = _dialog.value as? DiaryDialog.Collision ?: return
        if (selectedFields.isEmpty()) { message("请至少勾选一个要覆盖的字段"); return }
        runExclusiveWorkCommand(
            actionBusy = _actionBusy,
            scope = viewModelScope,
            workWriter = workWriter,
            readWork = { _state.value.workData },
        ) { work ->
            when (val result = repository.confirmAndSave(
                workOverride = work,
                overwrite = OverwriteRequest(collision.expectedRevision, selectedFields),
            )) {
                is ConfirmResult.Recorded -> { _dialog.value = null; refreshSnapshotNow(); message("按要求覆盖已选字段并保存") }
                is ConfirmResult.Collision -> {
                    _dialog.value = DiaryDialog.Collision(result.existing.revision, result.changes)
                    message("预览已更新，请重新核对所选字段")
                }
                is ConfirmResult.Invalid -> message("尚未保存：${formatValidationIssues(result.issues)} 有格式问题")
                is ConfirmResult.EntryBeforeStart -> message("醒来日期早于日记起始日")
                ConfirmResult.NoCandidate -> message("当前没有待确认的醒来时间")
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

    fun editNight(wakeDate: String, debounce: Boolean = false, transform: (NightData) -> NightData) {
        val existing = _state.value.night(wakeDate) ?: return
        if (existing.deletedAtMs != null) return
        val rawEdited = transform(existing.data)
        updateNightLocally(wakeDate) { it.copy(data = rawEdited) }
        _nightSaveStatuses.update { it + (wakeDate to NightSaveStatus.Saving) }
        nightWriter(wakeDate).submit(rawEdited, debounce)
    }

    private suspend fun persistNightEdit(
        wakeDate: String,
        toSave: NightData,
        isLatest: () -> Boolean,
    ) {
        executeNightPersist(
            save = { repository.saveRecord(wakeDate, toSave) },
            isLatest = isLatest,
            onUpdateLocal = { result, latest ->
                when (result) {
                    is SaveNightResult.Saved -> updateNightLocally(wakeDate) { local ->
                        local.copy(
                            data = if (latest) {
                                local.data.copy(
                                    entryNo = result.night.data.entryNo,
                                    caseA = result.night.data.caseA,
                                    caseB = result.night.data.caseB,
                                )
                            } else {
                                local.data
                            },
                            revision = maxOf(local.revision, result.night.revision),
                            updatedAtMs = maxOf(local.updatedAtMs, result.night.updatedAtMs),
                        )
                    }
                    is SaveNightResult.Unchanged -> updateNightLocally(wakeDate) {
                        it.copy(revision = maxOf(it.revision, result.night.revision))
                    }
                    else -> Unit
                }
            },
            onStatus = { status -> _nightSaveStatuses.update { it + (wakeDate to status) } },
            onClearStatus = { _nightSaveStatuses.update { it - wakeDate } },
            onMessage = ::message,
            onRefreshReminders = { reminderCoordinator.refresh() },
            onRefreshAll = ::refresh,
        )
    }

    fun flushNightEdit(wakeDate: String) {
        val writer = synchronized(nightWriters) { nightWriters[wakeDate] } ?: return
        writer.flush()
    }

    fun flushPendingEdits() {
        val writers = synchronized(nightWriters) { nightWriters.values.toList() }
        writers.forEach { it.flush() }
        flushWorkEdit()
    }

    fun retryNightSave(wakeDate: String) {
        val current = _state.value.night(wakeDate) ?: return
        if (current.deletedAtMs != null) return
        _nightSaveStatuses.update { it + (wakeDate to NightSaveStatus.Saving) }
        nightWriter(wakeDate).submit(current.data, debounce = false)
    }

    fun askDelete(wakeDate: String) { _dialog.value = DiaryDialog.DeleteNight(wakeDate) }

    fun confirmDelete() {
        val dialog = _dialog.value as? DiaryDialog.DeleteNight ?: return
        launchExclusiveAction {
            val writer = nightWriter(dialog.wakeDate)
            val deleted = writer.cancelAndRun {
                _nightSaveStatuses.update { it - dialog.wakeDate }
                repository.deleteNight(dialog.wakeDate)
            }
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
