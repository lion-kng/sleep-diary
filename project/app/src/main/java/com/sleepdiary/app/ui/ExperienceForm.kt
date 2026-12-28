package com.sleepdiary.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sleepdiary.app.domain.*
import java.time.LocalDate

@Composable
private fun Question(
    title: String,
    options: Map<String, String>,
    current: String?,
    multi: Boolean = false,
    columns: Int = options.size.coerceAtLeast(1),
    change: (String?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val colCount = columns.coerceAtLeast(1)
    val rows = options.entries.toList().chunked(colCount)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (row in rows) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((value, label) in row) {
                        val active = current?.split(';')?.contains(value) == true
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) colors.primary else colors.surfaceVariant,
                            contentColor = if (active) colors.onPrimary else colors.onSurface,
                        ) {
                            Box(Modifier.selectable(active,
                                role = if (multi) Role.Checkbox else Role.RadioButton,
                                onClick = { change(when {
                                    multi -> Experience.toggle(current, value, options)
                                    active -> null
                                    else -> value
                                }) }
                            ).heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                                Text(label, textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 17.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                            }
                        }
                    }
                    repeat(colCount - row.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
fun BedtimeQuestions(data: NightData, day: LocalDate, edit: (NightData) -> Unit) {
    Question("现在有多困？", Experience.bedtimeSleepiness, data.bedtimeSleepiness) {
        edit(data.copy(bedtimeSleepiness = it))
    }
    Question("脑子能静下来吗？", Experience.mentalActivity, data.mentalActivity) {
        edit(data.copy(mentalActivity = it))
    }
    Question("为什么这个时间睡？", Experience.bedtimeReason, data.bedtimeReason) {
        edit(data.copy(bedtimeReason = it))
    }
    Question("睡醒后需要早起吗？", Experience.requirement, data.morningRequirement) {
        edit(data.copy(morningRequirement = it))
    }
    Question("${day.monthValue} 月 ${day.dayOfMonth} 日白天困不困？", Experience.priorDaySleepiness, data.priorDaySleepiness) {
        edit(data.copy(priorDaySleepiness = it).forPreviousDay(day))
    }
}

@Composable
fun MorningQuestions(data: NightData, edit: (NightData) -> Unit) {
    Question("昨晚睡得怎么样？", Experience.sleepQuality, data.sleepQuality) {
        edit(data.copy(sleepQuality = it))
    }
    Question("醒来后恢复得怎么样？", Experience.rested, data.rested) {
        edit(data.copy(rested = it))
    }
    val wakeChoices = Experience.wakeChoicesFor(data.finalWakeReason)
    Question("怎么醒的？", wakeChoices, data.finalWakeReason, columns = 3) { edit(data.copy(finalWakeReason = it)) }
    Question("睡眠困难  ·  可多选", Experience.sleepDifficulties, data.sleepDifficulties, true) {
        edit(data.copy(sleepDifficulties = it))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExtraAnswers(data: NightData, edit: (NightData) -> Unit, onTextEdit: (NightData) -> Unit = edit) {
    val count = data.specialTags?.split(';')?.count { it.isNotBlank() } ?: 0
    ExpandCard(if (count == 0) "特殊情况与备注" else "特殊情况 · 已选 $count 项") {
        val groups = listOf("饮食" to 4, "心情" to 4, "身体" to 4, "环境" to 4, "行为" to 2)
        var offset = 0
        for ((name, size) in groups) {
            FieldLabel(name)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Experience.specialTags.entries.drop(offset).take(size).forEach { (value, label) ->
                    FilterChip(
                        selected = data.specialTags?.split(';')?.contains(value) == true,
                        onClick = { edit(data.copy(specialTags = Experience.toggle(data.specialTags, value, Experience.specialTags))) },
                        label = { Text(label) },
                    )
                }
            }
            offset += size
        }
        DiaryTextField("备注（选填）", data.notes, singleLine = false, minLines = 2) { onTextEdit(data.copy(notes = it)) }
    }
}

@Composable
fun FormBlock(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun BedtimeForm(viewModel: DiaryViewModel, day: LocalDate, cancel: () -> Unit) {
    val data = viewModel.bedtimeAnswers
    val actionBusy by viewModel.actionBusy.collectAsState()
    BackHandler(onBack = cancel)
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                TextButton(onClick = cancel, enabled = !actionBusy) { Text("‹ 返回") }
                Text("睡前感受", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("均可跳过", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FormBlock { BedtimeQuestions(data, day, viewModel::changeBedtime) }
                ExtraAnswers(data, viewModel::changeBedtime)
                Spacer(Modifier.height(4.dp))
            }
            Button(
                onClick = viewModel::startAttempt,
                enabled = !actionBusy,
                modifier = Modifier.padding(vertical = 10.dp).fillMaxWidth().heightIn(min = 54.dp),
            ) {
                Text("开始睡觉  ·  记下此刻", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
fun EditTimes(data: NightData, edit: (NightData) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ValidatedTimeField("准备入睡", data.attemptStartTime, Modifier.weight(1f)) {
            edit(data.copy(attemptStartTime = it))
        }
        ValidatedTimeField("自报醒来", data.finalWakeTime, Modifier.weight(1f)) {
            edit(data.copy(finalWakeTime = it))
        }
    }
}

@Composable
fun AnswerEditor(data: NightData, edit: (NightData) -> Unit, onTextEdit: (NightData) -> Unit = edit) {
    FormBlock {
        SectionTitle("睡前感受")
        BedtimeQuestions(data, data.priorWakeDate?.let(LocalDate::parse) ?: data.wakeLocalDate().minusDays(1), edit)
    }
    FormBlock {
        SectionTitle("醒来感受")
        MorningQuestions(data, edit)
    }
    ExtraAnswers(data, edit, onTextEdit)
}

@Composable
fun BackfillScreen(viewModel: DiaryViewModel, state: DiaryUiState, close: () -> Unit, open: (String) -> Unit) {
    val actionBusy by viewModel.actionBusy.collectAsState()
    val storedDraft by viewModel.backfillDraft.collectAsState()
    LaunchedEffect(Unit) { viewModel.ensureBackfillDraft() }
    val today = contractToday()
    val draft = storedDraft ?: run {
        val startDate = state.diaryStartDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val activeDates = state.activeNights.map { it.data.wakeDate }.toSet()
        val fallbackDate = defaultBackfillDate(today, startDate, activeDates)
        BackfillDraft(date = fallbackDate.toString(), data = NightData.empty(fallbackDate, 1))
    }
    val date = draft.date
    val day = LocalDate.parse(date)
    val data = draft.data
    val activeExisting = state.night(date)?.takeIf { it.deletedAtMs == null }
    val earlier = state.diaryStartDate?.let { date < it } == true
    var confirmEarlier by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var pendingOpenDate by remember { mutableStateOf<String?>(null) }

    fun save() = viewModel.backfill(day, data, earlier, close)
    fun requestClose() {
        if (draft.isDirty) {
            pendingOpenDate = null
            confirmDiscard = true
        } else {
            viewModel.clearBackfillDraft()
            close()
        }
    }
    fun requestOpenExisting(targetDate: String) {
        if (draft.isDirty) {
            pendingOpenDate = targetDate
            confirmDiscard = true
        } else {
            viewModel.clearBackfillDraft()
            close()
            open(targetDate)
        }
    }

    BackHandler(onBack = ::requestClose)
    ScreenSurface(includeBottomInset = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ::requestClose, enabled = !actionBusy) { Text("‹ 取消") }
            Text("补记一晚", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Button(
                onClick = { if (earlier) confirmEarlier = true else save() },
                enabled = !actionBusy && activeExisting == null && day <= today,
            ) {
                Text("保存")
            }
        }
        ValidatedDateField("醒来日期", date) {
            viewModel.updateBackfillDate(it)
        }
        when {
            day > today -> Text("请选择今天或以前的日期。", color = MaterialTheme.colorScheme.error)
            activeExisting != null -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { requestOpenExisting(date) }) { Text("这一天已记录，打开修改  ›") }
                Text(
                    "点开后可直接编辑这一晚的记录，也可以在上方改选其他未记录的日期。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                EditTimes(data) { viewModel.updateBackfillData(it) }
                AnswerEditor(data, edit = { viewModel.updateBackfillData(it) })
                Button(
                    onClick = { if (earlier) confirmEarlier = true else save() },
                    enabled = !actionBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("保存补记")
                }
            }
        }
    }
    if (confirmEarlier) AlertDialog(
        onDismissRequest = { confirmEarlier = false },
        title = { Text("把日记起始日提前到 $date？") },
        text = { Text("这会重新计算后续记录的天数编号，保留原来的时间和答案。") },
        confirmButton = { TextButton(onClick = { confirmEarlier = false; save() }) { Text("提前并保存") } },
        dismissButton = { TextButton(onClick = { confirmEarlier = false }) { Text("取消") } },
    )
    if (confirmDiscard) AlertDialog(
        onDismissRequest = { confirmDiscard = false; pendingOpenDate = null },
        title = { Text("放弃本次补记？") },
        text = { Text("已填写的时间和感受不会保存。") },
        confirmButton = {
            TextButton(onClick = {
                val target = pendingOpenDate
                confirmDiscard = false
                pendingOpenDate = null
                viewModel.clearBackfillDraft()
                close()
                if (target != null) open(target)
            }) {
                Text("放弃", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = { confirmDiscard = false; pendingOpenDate = null }) { Text("继续填写") }
        },
    )
}
