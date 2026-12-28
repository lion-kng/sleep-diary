package com.sleepdiary.app.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sleepdiary.app.reminders.ReminderKind

@Composable
fun SettingsScreen(viewModel: DiaryViewModel, state: DiaryUiState, onBackup: () -> Unit) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.refreshCapabilities()
        viewModel.refreshRemindersQuietly()
        viewModel.showMessage(
            if (granted) "通知权限已允许；仍受系统和勿扰模式约束" else "未授权：记录仍可用，只是不会显示提醒；可稍后到系统设置开启",
        )
    }
    fun openNotifications() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { viewModel.showMessage("无法打开系统通知设置") }
    }
    fun openAppDetails() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { viewModel.showMessage("无法打开系统应用设置") }
    }
    fun openExactAlarm() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { openAppDetails() }
    }

    ScreenSurface(includeBottomInset = false) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("设置与提醒", modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            TextButton(onClick = onBackup) { Text("导出与备份  ›") }
        }

        DiaryCard {
            SectionTitle("本地提醒", "按北京时间提醒，可分别关闭")
            ReminderToggleRow(
                title = "睡前记录",
                description = "已开始睡觉时不再提醒。",
                checked = state.reminders.eveningAEnabled,
                onChange = { viewModel.setReminderEnabled(ReminderKind.EVENING_A, it) },
            )
            ValidatedTimeField("睡前提醒时间",
                com.sleepdiary.app.domain.minutesOfDayToHHMM(state.reminders.bedtimeMinute),
                clearable = false) { time ->
                time?.let { viewModel.setBedtime(com.sleepdiary.app.domain.parseHHMMMinutes(it)) }
            }
            ReminderToggleRow(
                title = "醒后提醒保存",
                description = "点过「睡醒了」但 30 分钟后仍未保存时提醒一次。",
                checked = state.reminders.wakeEnabled,
                onChange = { viewModel.setReminderEnabled(ReminderKind.WAKE_MORNING, it) },
            )
            Text(
                "提醒只是方便补记，权限被拒、勿扰、系统清理后台或省电策略都可能让它不显示或延后；记录本身不受影响。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        DiaryCard {
            SectionTitle("通知权限与精确闹钟", "所有授权都由用户决定；不绕过勿扰，不申请网络/健康权限")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.notificationPermissionGranted) {
                Text(
                    "尚未授予通知权限（POST_NOTIFICATIONS）。拒绝或不授权不影响记录，但系统不会显示提醒。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("请求通知权限") }
            } else if (!state.appNotificationsEnabled) {
                Text(
                    "系统通知里已关闭本应用通知：记录正常可用，但提醒不会显示。可在系统设置中重新开启。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text("通知权限已允许；实际是否响铃仍受系统通知渠道、勿扰和后台策略影响。", style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedButton(onClick = { openNotifications() }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Text("打开本应用通知设置")
            }
            Spacer(Modifier.height(4.dp))
            when {
                !state.exactAlarmConfigurable ->
                    Text("当前 Android 版本不需要精确闹钟特殊权限。", style = MaterialTheme.typography.bodyMedium)
                state.exactAlarmAllowed ->
                    Text("精确闹钟权限可用：提醒可更接近预定时刻，但仍受勿扰和省电策略约束。", style = MaterialTheme.typography.bodyMedium)
                else ->
                    Text(
                        "未允许精确闹钟：提醒会降级为系统非精确调度，可能延后，不保证准时。这不是记录的前置条件，可继续使用；也可点下方按钮去系统允许。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
            }
            if (state.exactAlarmConfigurable) {
                OutlinedButton(onClick = { openExactAlarm() }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("打开精确闹钟权限设置")
                }
            }
        }

        DiaryCard {
            SectionTitle("vivo / OriginOS 后台可靠性引导", "只能降低被延迟或拦截的概率，不能保证提醒必响")
            Text("1. 系统设置里找到本应用的后台耗电管理，按机型界面允许后台高耗电；如设备提供自启动管理，也可允许本应用自启动。", style = MaterialTheme.typography.bodyMedium)
            Text("2. 最近任务界面可尝试锁定睡眠日记，减少被一键清理；不要把它加入受限制的后台名单。", style = MaterialTheme.typography.bodyMedium)
            Text("3. 重启后系统广播会重排提醒；系统时间/时区变化或应用更新后会取消旧闹钟并按合同时钟重排。手动强行停止应用后，Android 不会自动恢复闹钟，需重新打开 App。", style = MaterialTheme.typography.bodyMedium)
            Text(
                "勿扰模式不被绕过：提醒遵守系统静音设置。通知使用中性锁屏文案，不显示困倦、膝痛、用药或备注正文。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { openAppDetails() }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Text("打开本应用系统设置")
            }
        }

        DiaryCard(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)) {
            SectionTitle("隐私边界")
            Text(
                "提醒只使用中性标题和正文，不把字段值写入通知、日志或文件名。两个提醒全部关闭后，不安排任何本应用提醒；重新开启后只安排未来时点，已消费的会话不会重复补响。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun ReminderToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
