package com.sleepdiary.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun BackupScreen(viewModel: DiaryViewModel, busy: Boolean, onBack: () -> Unit, onChooseRestore: () -> Unit) {
    ScreenSurface {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ 设置") }
            Text("导出与备份", modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        DiaryCard {
            SectionTitle("生成完整备份 ZIP", "一次导出取自同一已提交数据库快照")
            Text(
                "内容：meta.json、nights/<醒来日>.json（全部当前最高 revision，含墓碑）、exports/sleep_diary.csv（仅未删除）、存在未确认工作稿时 work/in_progress.json。v1 不包含自动同步。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "ZIP 为未加密明文，含睡眠与健康信息。没有网络权限不等于导出后不出设备；分享即交给所选接收方，接收方 App 可能有网络权限，请优先另存为本机文件。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            if (busy) {
                Text("正在处理，请稍候…", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            Button(
                onClick = viewModel::requestSaveBackup,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("另存为 ZIP（推荐）") }
            FilledTonalButton(
                onClick = viewModel::requestShareBackup,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("分享 ZIP…") }
            Text(
                "流程：生成完整临时包 → 强制落盘并读回严格校验 → 才重命名为最终 ZIP/交给系统。取消或失败不会提示已成功。分享面板最多只能确认已交给系统，不能确认对方已保存；另存需写入并读回校验通过才显示“已保存到所选位置”。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        DiaryCard(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)) {
            SectionTitle("从 ZIP 恢复", "校验通过后由你明确确认才写入")
            Text(
                "恢复会保留备份中的 revision、deleted_at、captures、created_at。空库可直接导入；已有本地数据时必须先预览并明确确认替换，失败事务不伤原库。重复恢复同一包是幂等的，之后新编辑从恢复的修订续编。",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "旧备份回滚提示：用较旧备份恢复会把本地内容退回到当时的修订；电脑端已导入过的更高修订不会因导入旧备份而回退，后续请确认以哪一端为准。恢复前如需要，先另存当前 ZIP。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onChooseRestore,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("选择备份 ZIP 并预览…") }
        }

        DiaryCard {
            SectionTitle("导出边界与隐私")
            Text("导出/备份只读取本地数据库，不改原始健康数据、不回写输入。文件校验失败不会交付，取消另存会清理临时包。提醒/通知不在此页面传输；App 仍未申请 INTERNET、健康、位置等权限。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun RestorePreviewDialog(viewModel: DiaryViewModel, preview: RestorePreview) {
    AlertDialog(
        onDismissRequest = viewModel::cancelRestorePreview,
        title = { Text("核对备份内容") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(preview.fileName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text("已通过 schema、字段类型/枚举、派生重算、capture 引用、ZIP 安全校验。")
                Text("夜晚：${preview.nightCount}（未删除 ${preview.activeNightCount}／墓碑 ${preview.tombstoneCount}）")
                Text("captures：${preview.captureCount}　·　工作稿：${preview.draftCount} 个草稿、${preview.sessionCount} 个进行中会话")
                Text("meta_revision：${preview.metaRevision}")
                if (preview.willReplaceExisting) {
                    Text(
                        "本地已有 ${preview.existingNightCount} 条夜晚记录（含墓碑）。继续将用该备份替换当前本地全部数据；如果备份较旧，这是一次本地回滚。电脑端已收到的更高修订不会因此回退。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Text("本地为空，将完整导入该备份。", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "此操作不恢复可选 trial_plan.json（v1 尚无试行计划存储/界面）。整包校验或数据库写入失败时不会留下半恢复状态。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.confirmRestore() }) {
                Text(
                    if (preview.willReplaceExisting) "确认替换本地数据" else "确认恢复到空库",
                    color = if (preview.willReplaceExisting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = { TextButton(onClick = viewModel::cancelRestorePreview) { Text("取消") } },
    )
}
