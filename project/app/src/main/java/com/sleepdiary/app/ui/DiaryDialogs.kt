package com.sleepdiary.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sleepdiary.app.data.DiaryDialog
import com.sleepdiary.app.data.epochMsToContractDate
import com.sleepdiary.app.data.epochMsToContractHHMM
import java.time.LocalDate

internal fun updateAttemptMessage(oldEpochMs: Long?): String =
    if (oldEpochMs == null) {
        "当前尚无睡前开始时间，是否以现在作为开始时间？"
    } else {
        "上次开始于 ${epochMsToContractDate(oldEpochMs)} ${epochMsToContractHHMM(oldEpochMs)}。要更新为现在吗？默认不会改旧值。"
    }

internal fun updateWakeMessage(oldEpochMs: Long?): String =
    if (oldEpochMs == null) {
        "当前尚无醒来时间，是否以现在作为醒来时间？"
    } else {
        "当前候选是 ${epochMsToContractDate(oldEpochMs)} ${epochMsToContractHHMM(oldEpochMs)}。只有明确确认才替换，不会因重复点击自动改动。"
    }

@Composable
fun DiaryDialogs(viewModel: DiaryViewModel, dialog: DiaryDialog?) {
    if (dialog == null) return
    when (dialog) {
        is DiaryDialog.UpdateAttempt -> AlertDialog(
            onDismissRequest = viewModel::dismissDialog,
            title = { Text(if (dialog.oldEpochMs == null) "尚未记下开始时间" else "开始时间已存在") },
            text = { Text(updateAttemptMessage(dialog.oldEpochMs)) },
            confirmButton = { TextButton(onClick = { viewModel.confirmUpdateAttempt() }) { Text("更新为现在") } },
            dismissButton = { TextButton(onClick = viewModel::dismissDialog) { Text("取消") } },
        )
        is DiaryDialog.UpdateWake -> AlertDialog(
            onDismissRequest = viewModel::dismissDialog,
            title = { Text(if (dialog.oldEpochMs == null) "尚未记下醒来时间" else "候选末醒已存在") },
            text = { Text(updateWakeMessage(dialog.oldEpochMs)) },
            confirmButton = { TextButton(onClick = { viewModel.confirmUpdateCandidateNow() }) { Text("更新为现在") } },
            dismissButton = {
                Row {
                    TextButton(onClick = viewModel::dismissDialog) { Text("取消") }
                    TextButton(onClick = { viewModel.openCandidateTimeEditor() }) { Text("调整时间…") }
                }
            },
        )
        is DiaryDialog.EditWake -> {
            var date by remember(dialog) { mutableStateOf(dialog.date) }
            var time by remember(dialog) { mutableStateOf(dialog.time) }
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                title = { Text("修改醒来时间") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("记录会归到你选的醒来日期。", style = MaterialTheme.typography.bodySmall)
                        ValidatedDateField("醒来日期", date) { date = it }
                        ValidatedTimeField("醒来时间", time, clearable = false) { if (it != null) time = it }
                    }
                },
                confirmButton = { TextButton(onClick = { viewModel.updateCandidateTime(date, time) }) { Text("确定") } },
                dismissButton = { TextButton(onClick = viewModel::dismissDialog) { Text("取消") } },
            )
        }
        is DiaryDialog.StartTargetOccupied -> {
            val suggested = remember(dialog) {
                runCatching { LocalDate.parse(dialog.occupiedWakeDate).plusDays(1).toString() }.getOrDefault("")
            }
            var target by remember(dialog) { mutableStateOf(suggested) }
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                title = { Text("目标醒来日已有记录") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${dialog.occupiedWakeDate} 已有记录。可以去「记录」里修改，或另选醒来日期。", style = MaterialTheme.typography.bodyMedium)
                        ValidatedDateField("新的目标醒来日", target) { target = it }
                    }
                },
                confirmButton = {
                    TextButton(enabled = target.isNotBlank(), onClick = { viewModel.requestStartWithTarget(target) }) {
                        Text("按新目标日开始")
                    }
                },
                dismissButton = { TextButton(onClick = viewModel::dismissDialog) { Text("取消") } },
            )
        }
        is DiaryDialog.EditTarget -> {
            var target by remember(dialog) { mutableStateOf(dialog.currentTarget) }
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                title = { Text("改暂定目标日") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("只改草稿／会话的暂定目标日，不改变正式 wake_date 的规则。最终醒来日期仍取候选末醒的实际合同时区日期；若仍撞键，可再调整末醒时间或取消。", style = MaterialTheme.typography.bodyMedium)
                        ValidatedDateField("新的目标醒日期", target) { target = it }
                    }
                },
                confirmButton = {
                    TextButton(enabled = target.isNotBlank(), onClick = { viewModel.changeTarget(target) }) {
                        Text("保存目标日")
                    }
                },
                dismissButton = { TextButton(onClick = viewModel::dismissDialog) { Text("取消") } },
            )
        }
        is DiaryDialog.Collision -> CollisionDialog(viewModel, dialog)
        is DiaryDialog.DeleteNight -> AlertDialog(
            onDismissRequest = viewModel::dismissDialog,
            title = { Text("删除这条夜间记录？") },
            text = { Text("将从记录列表中移除 ${dialog.wakeDate}。本地保留删除标记，电脑上的备份不受影响。") },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmDelete() }) {
                    Text("删除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissDialog) { Text("取消") } },
        )
        is DiaryDialog.ResetDiaryStart -> {
            var date by remember(dialog) { mutableStateOf(dialog.current.orEmpty()) }
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                title = { Text("重设日记起始日") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("这会重新计算所有记录的天数编号，包括已删除的记录，并更新版本。", style = MaterialTheme.typography.bodyMedium)
                        ValidatedDateField("起始日期", date) { date = it }
                    }
                },
                confirmButton = {
                    TextButton(enabled = date.isNotBlank(), onClick = { viewModel.resetDiaryStartDate(date) }) {
                        Text("确认重设")
                    }
                },
                dismissButton = { TextButton(onClick = viewModel::dismissDialog) { Text("取消") } },
            )
        }
    }
}

@Composable
private fun CollisionDialog(viewModel: DiaryViewModel, dialog: DiaryDialog.Collision) {
    val allFields = remember(dialog.changes) { dialog.changes.map { it.field }.toSet() }
    var selected by remember(dialog.expectedRevision, dialog.changes) { mutableStateOf(emptySet<String>()) }
    val allSelected = allFields.isNotEmpty() && selected.size == allFields.size
    val canOverwrite = selected.isNotEmpty()
    AlertDialog(
        onDismissRequest = viewModel::dismissDialog,
        title = { Text("这一天已有记录") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("下面列出这次的变化。只有勾选的内容会覆盖原记录。")
                if (dialog.changes.size >= 2) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            selected = if (allSelected) emptySet() else allFields
                        }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = allSelected, onCheckedChange = null)
                        Text(
                            if (allSelected) "取消全选（共 ${dialog.changes.size} 项）" else "全选（共 ${dialog.changes.size} 项）",
                            modifier = Modifier.padding(start = 6.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (dialog.changes.isEmpty()) {
                        Text(
                            "没有不同的可编辑字段。你可以改醒来日期，或取消本次保存。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    dialog.changes.forEach { change ->
                        val checked = change.field in selected
                        val oldText = formatFieldDisplay(change.field, change.oldDisplay)
                        val newText = formatFieldDisplay(change.field, change.newDisplay)
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                selected = if (checked) selected - change.field else selected + change.field
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Column(modifier = Modifier.padding(start = 6.dp, top = 8.dp)) {
                                Text(FIELD_LABELS[change.field] ?: change.field, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text("已有：$oldText　→　候选：$newText", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = { viewModel.openCandidateTimeEditor() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("改醒来日期")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = canOverwrite, onClick = { viewModel.confirmOverwrite(selected) }) {
                Text(
                    "覆盖所选字段（${selected.size}）",
                    color = if (canOverwrite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = viewModel::dismissDialog) { Text("取消") }
        },
    )
}
