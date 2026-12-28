package com.sleepdiary.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sleepdiary.app.data.*
import com.sleepdiary.app.domain.*
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayFormat = DateTimeFormatter.ofPattern("M月d日  E", Locale.CHINA)

internal fun sleepSummary(data: NightData): String {
    val minutes = mainNetSleep(data) ?: return when {
        data.attemptStartTime == null -> "未记睡前时间"
        data.finalWakeTime == null -> "未记醒来时间"
        else -> "已记时间"
    }
    return when {
        minutes < 0 -> "请核对时间"
        minutes < 60 -> "约 ${minutes} 分钟"
        minutes % 60 == 0 -> "约 ${minutes / 60} 小时"
        else -> "约 ${minutes / 60} 小时 ${minutes % 60} 分"
    }
}

internal fun hasWakeAnswers(data: NightData?): Boolean {
    if (data == null) return false
    return listOfNotNull(
        data.sleepQuality,
        data.rested,
        data.finalWakeReason,
        data.finalWakeReasonOther,
        data.sleepDifficulties,
        data.specialTags,
        data.notes,
        data.wantSleepMore,
        data.leaveBedTime,
        data.restless,
    ).any { it.isNotBlank() } ||
        data.sleepLatencyMin != null ||
        data.nightAwakeMin != null ||
        data.morningResleepMin != null
}

@Composable
fun TodayScreen(
    viewModel: DiaryViewModel,
    state: DiaryUiState,
    onOpen: (String) -> Unit,
    onStartPreparing: () -> Unit = {},
) {
    val phase = state.phase
    val waking = phase as? DiaryPhase.CandidateWake
    val sleeping = phase as? DiaryPhase.Sleeping
    val now by produceState(contractNow()) {
        while (true) {
            value = contractNow()
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    val today = now.toLocalDate()
    val recent = remember(state.nights) { state.activeNights.maxByOrNull { it.data.wakeDate }?.data }
    val recordedToday = state.night(today.toString())?.takeIf { it.deletedAtMs == null }
    val start = (sleeping?.session ?: waking?.session)?.attemptStartedAtMs?.let { epochMsToContractHHMM(it) }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                .padding(horizontal = if (waking == null) 20.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp, start = if (waking == null) 0.dp else 8.dp, end = if (waking == null) 0.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("睡眠日记", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(today.format(dayFormat), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (waking == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val leftLabel = if (sleeping != null) "已入睡" else "准备入睡"
                        val rightLabel = if (sleeping == null && recordedToday != null) "查看今天" else "睡醒了"
                        ActionTile(true, Modifier.weight(1f), false, leftLabel) {
                            if (sleeping != null) viewModel.startAttempt() else onStartPreparing()
                        }
                        ActionTile(false, Modifier.weight(1f), false, rightLabel) {
                            if (sleeping == null && recordedToday != null) onOpen(recordedToday.data.wakeDate) else viewModel.markWake()
                        }
                    }
                }
            }
            key(phase::class) {
                Column(
                    Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(top = 16.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    val pending = (waking?.session ?: sleeping?.session)?.sessionId
                    if (waking != null) {
                        WakeForm(viewModel, state.workData ?: emptyWorkData(), waking.candidateWakeAtMs, start)
                    } else {
                        Surface(shape = RoundedCornerShape(26.dp), color = Color(0xFF252655)) {
                            Box(Modifier.fillMaxWidth().heightIn(min = 164.dp)) {
                                NightSky(Modifier.matchParentSize())
                                Column(Modifier.padding(horizontal = 22.dp, vertical = 22.dp)) {
                                    Text(if (sleeping == null) "现在" else "正在记录", color = Color(0xFFDDDAFF),
                                        style = MaterialTheme.typography.bodyMedium)
                                    Text(formatHHMM(now.toLocalTime()), color = Color.White, fontSize = 44.sp,
                                        lineHeight = 56.sp, fontWeight = FontWeight.SemiBold)
                                    Text(when {
                                        sleeping != null && start != null -> "$start 开始，醒来后点「睡醒了」"
                                        sleeping != null -> "醒来后点「睡醒了」"
                                        recordedToday != null -> "今天的记录已保存"
                                        else -> "点上方按钮，记下此刻"
                                    }, color = Color.White, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        if (recent != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionTitle("最近一晚")
                                NightRow(recent) { onOpen(recent.wakeDate) }
                            }
                        } else if (sleeping == null) {
                            DiaryCard {
                                SectionTitle("第一晚", "睡前点「准备入睡」，选好感受再点「开始睡觉」。醒来点「睡醒了」再保存。忘了记睡前时间也能单独记醒来。")
                            }
                        }

                    }
                    if (pending != null) {
                        var cancelling by remember { mutableStateOf(false) }
                        TextButton(onClick = { cancelling = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("误触了？撤销本次打卡")
                        }
                        if (cancelling) AlertDialog(
                            onDismissRequest = { cancelling = false },
                            title = { Text("撤销本次打卡？") },
                            text = { Text("这次未保存的时间和回答将退出首页，不会加入日记。以前保存的记录不会改变。") },
                            confirmButton = { TextButton(onClick = {
                                cancelling = false
                                viewModel.cancelPending(pending)
                            }) { Text("撤销本次") } },
                            dismissButton = { TextButton(onClick = { cancelling = false }) { Text("返回") } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionTile(bedtime: Boolean, modifier: Modifier, compact: Boolean, label: String, onTap: () -> Unit) {
    Surface(onClick = onTap, modifier = modifier, shape = RoundedCornerShape(22.dp),
        color = if (bedtime) Color(0xFF51489C) else Color(0xFFFFD9A8),
        contentColor = if (bedtime) Color.White else Color(0xFF603717)) {
        Row(Modifier.heightIn(min = if (compact) 56.dp else 82.dp).padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(bedtime)
            Text(label,
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun WakeForm(viewModel: DiaryViewModel, data: NightData, ms: Long, start: String?) {
    val actionBusy by viewModel.actionBusy.collectAsState()
    var confirmingRevert by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { viewModel.flushWorkEdit() }
    }
    CompositionLocalProvider(LocalFlushEdits provides viewModel::flushWorkEdit) {
        FormBlock {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${epochMsToContractHHMM(ms)} 醒来", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("${epochMsToContractDate(ms)} · ${start?.let { "$it 开始" } ?: "睡前时间可后补"}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = viewModel::openCandidateTimeEditor, enabled = !actionBusy) { Text("改时间") }
            }
            MorningQuestions(data) { value -> viewModel.updateWork { value } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = {
                        if (hasWakeAnswers(data)) confirmingRevert = true else viewModel.revertWake()
                    },
                    enabled = !actionBusy,
                ) { Text("继续睡") }
                Button(
                    onClick = viewModel::confirmAndSave,
                    enabled = !actionBusy,
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                ) {
                    Text("保存这一晚", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        ExtraAnswers(
            data = data,
            edit = { value -> viewModel.updateWork { value } },
            onTextEdit = { value -> viewModel.updateWork(debounce = true) { value } },
        )
    }
    if (confirmingRevert) AlertDialog(
        onDismissRequest = { confirmingRevert = false },
        title = { Text("继续睡？") },
        text = { Text("已填写的内容会暂时保留，不会丢失。再次点「睡醒了」可以继续编辑并保存。") },
        confirmButton = {
            TextButton(onClick = {
                confirmingRevert = false
                viewModel.revertWake()
            }) { Text("继续睡") }
        },
        dismissButton = {
            TextButton(onClick = { confirmingRevert = false }) { Text("取消") }
        },
    )
}


@Composable
fun NightRow(data: NightData, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    DiaryCard(Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(data.wakeLocalDate().format(dayFormat), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            Text("查看  ›", color = colors.primary, style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            for ((name, time) in listOf("准备入睡" to data.attemptStartTime, "自报醒来" to data.finalWakeTime)) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    Text(time ?: "--:--", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        val bedtime = listOfNotNull(Experience.bedtimeSleepiness[data.bedtimeSleepiness],
            Experience.mentalActivity[data.mentalActivity], Experience.bedtimeReason[data.bedtimeReason])
        val morning = listOfNotNull(Experience.sleepQuality[data.sleepQuality], Experience.rested[data.rested],
            data.finalWakeReason?.let { finalWakeReasonLabel(it) })
        if (bedtime.isNotEmpty()) Text("睡前   " + bedtime.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        if (morning.isNotEmpty()) Text("醒来   " + morning.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        val tagsText = data.specialTags
            ?.split(';')
            ?.mapNotNull { Experience.specialTags[it] }
            ?.joinToString("  ·  ")
            .orEmpty()
        if (tagsText.isNotEmpty()) Text(tagsText, style = MaterialTheme.typography.bodySmall, color = colors.primary)
    }
}

@Composable
fun ExpandCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    DiaryCard {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.heightIn(min = 38.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(if (open) "收起  −" else "展开  ＋", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
        if (open) content()
    }
}
