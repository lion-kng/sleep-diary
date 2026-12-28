package com.sleepdiary.app.ui

import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import com.sleepdiary.app.data.DiaryPhase
import com.sleepdiary.app.domain.contractNow
import com.sleepdiary.app.domain.targetWakeDateAt
import com.sleepdiary.app.ui.theme.SleepDiaryTheme

@Composable
fun SleepDiaryApp(viewModel: DiaryViewModel) {
    val state by viewModel.state.collectAsState()
    val dialog by viewModel.dialog.collectAsState()
    val backupBusy by viewModel.backupBusy.collectAsState()
    val restorePreview by viewModel.restorePreview.collectAsState()
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(DiaryTab.Today) }
    var selectedWakeDate by rememberSaveable { mutableStateOf<String?>(null) }
    val pages = rememberSaveableStateHolder()
    var backupOpen by rememberSaveable { mutableStateOf(false) }
    var preparingBedtime by rememberSaveable { mutableStateOf(false) }
    var addingBackfill by rememberSaveable { mutableStateOf(false) }

    val waking = state.phase as? DiaryPhase.CandidateWake
    val sleeping = state.phase as? DiaryPhase.Sleeping
    LaunchedEffect(sleeping, waking) {
        if (sleeping != null || waking != null) preparingBedtime = false
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        viewModel.completeSaveBackup(uri)
    }
    val openBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.inspectBackup(uri)
    }
    val shareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.onShareChooserReturned()
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { text -> Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(viewModel) {
        viewModel.backupEvents.collect { event ->
            when (event) {
                is BackupEvent.RequestSave -> saveLauncher.launch(event.suggestedName)
                is BackupEvent.ShareZip -> {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_STREAM, event.uri)
                        clipData = ClipData.newUri(context.contentResolver, event.fileName, event.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(send, "分享备份 ZIP").apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { shareLauncher.launch(chooser) }
                        .onSuccess { Toast.makeText(context, "ZIP 已生成，已交给系统分享；无法确认接收方是否保存", Toast.LENGTH_LONG).show() }
                        .onFailure {
                            viewModel.onShareStartFailed()
                            viewModel.showMessage("无法启动系统分享：未交给任何应用")
                        }
                }
            }
        }
    }
    BackHandler(enabled = selectedWakeDate != null || backupOpen || preparingBedtime || addingBackfill || tab != DiaryTab.Today) {
        when {
            selectedWakeDate != null -> {
                selectedWakeDate?.let(viewModel::flushNightEdit)
                selectedWakeDate = null
            }
            backupOpen -> backupOpen = false
            preparingBedtime -> preparingBedtime = false
            addingBackfill -> addingBackfill = false
            else -> tab = DiaryTab.Today
        }
    }

    val showBottomNav = selectedWakeDate == null && !backupOpen && !preparingBedtime && !addingBackfill

    SleepDiaryTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().imePadding()) {
                Box(Modifier.weight(1f)) {
                    val date = selectedWakeDate
                    when {
                        state.loading -> LoadingScreen()
                        date != null -> NightDetailScreen(viewModel, state.night(date), date) {
                            viewModel.flushNightEdit(date)
                            selectedWakeDate = null
                        }
                        backupOpen -> BackupScreen(
                            viewModel = viewModel,
                            busy = backupBusy,
                            onBack = { backupOpen = false },
                            onChooseRestore = { openBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
                        )
                        preparingBedtime && sleeping == null && waking == null -> {
                            val now = contractNow()
                            val today = now.toLocalDate()
                            val recordedToday = state.night(today.toString())?.takeIf { it.deletedAtMs == null }
                            val target = if (recordedToday != null) today.plusDays(1) else targetWakeDateAt(now.toInstant())
                            BedtimeForm(viewModel, target.minusDays(1)) { preparingBedtime = false }
                        }
                        addingBackfill -> BackfillScreen(
                            viewModel = viewModel,
                            state = state,
                            close = { addingBackfill = false },
                            open = { selectedWakeDate = it },
                        )
                        else -> pages.SaveableStateProvider(tab.name) {
                            when (tab) {
                                DiaryTab.Today -> TodayScreen(
                                    viewModel = viewModel,
                                    state = state,
                                    onOpen = { selectedWakeDate = it },
                                    onStartPreparing = { preparingBedtime = true },
                                )
                                DiaryTab.Records -> HistoryScreen(
                                    viewModel = viewModel,
                                    state = state,
                                    onOpen = { selectedWakeDate = it },
                                    onAddBackfill = {
                                        viewModel.ensureBackfillDraft()
                                        addingBackfill = true
                                    },
                                    onResetStart = viewModel::openResetDiaryStart,
                                )
                                DiaryTab.Settings -> SettingsScreen(viewModel, state) { backupOpen = true }
                            }
                        }
                    }
                }
                if (showBottomNav) DiaryNavigation(tab) { tab = it }
            }
        }
        DiaryDialogs(viewModel, dialog)
        restorePreview?.let { preview -> RestorePreviewDialog(viewModel, preview) }
    }
}
