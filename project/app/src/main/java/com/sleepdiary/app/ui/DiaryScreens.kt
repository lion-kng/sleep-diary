package com.sleepdiary.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sleepdiary.app.data.local.entity.NightEntity
import com.sleepdiary.app.domain.estimateOnset
import com.sleepdiary.app.domain.executionFacts
import com.sleepdiary.app.domain.filled
import com.sleepdiary.app.domain.firstWeekFacts
import com.sleepdiary.app.domain.groupKnown
import com.sleepdiary.app.domain.groupOfNight
import com.sleepdiary.app.domain.groupDisplayLabel
import com.sleepdiary.app.domain.isComplete
import com.sleepdiary.app.domain.mainNetSleep
import com.sleepdiary.app.domain.missingCompletenessFields
import com.sleepdiary.app.domain.NightGroup
import com.sleepdiary.app.domain.NightData

@Composable
fun ScreenSurface(content: @Composable () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                content()
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordFacts(night: NightEntity) {
    val data = night.data
    val isFilled = filled(data)
    val isGroupKnown = groupKnown(data)
    val complete = isComplete(data)
    val group = groupOfNight(data)
    val missing = missingCompletenessFields(data)
    val onset = estimateOnset(data)
    val net = mainNetSleep(data)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FactPill(if (isFilled) "字段已填" else "字段待补", highlighted = isFilled)
        FactPill(if (complete) "完整夜" else "非完整夜", highlighted = complete)
        FactPill(if (isGroupKnown) "组别可定" else "组别未定", highlighted = isGroupKnown)
        FactPill("A：${trinaryLabel(data.caseA)}", highlighted = data.caseA == "yes")
        FactPill("B：${trinaryLabel(data.caseB)}", highlighted = data.caseB == "yes")
    }
    val groupText = when (group) {
        NightGroup.Free -> "自由"
        is NightGroup.MustBucket -> "必须早起 · ${group.label}"
        null -> "组别未定"
    }
    Text(
        "第 ${data.entryNo} 天 · ${phaseLabel(data.phase)} · $groupText",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        FactLine("估计入睡", onset ?: "—", Modifier.weight(1f))
        FactLine("主睡净睡", net?.let { if (it < 0) "$it 分钟（请核对）" else "$it 分钟" } ?: "—", Modifier.weight(1f))
    }
    if (missing.isNotEmpty()) {
        Text(
            "缺项：${missing.joinToString("、") { FIELD_LABELS[it] ?: it }}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (isFilled && !isGroupKnown) {
        Text(
            "字段都有回答（含“不清楚”），但组别还不能确定；不会把未知当作“否”。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FactLine(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

fun trinaryLabel(value: String): String = when (value) {
    "yes" -> "是"
    "no" -> "否"
    else -> "未知"
}

@Composable
fun HistoryScreen(state: DiaryUiState, viewModel: DiaryViewModel, onOpen: (String) -> Unit, onResetStart: () -> Unit) {
    var adding by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (adding) {
        BackfillScreen(viewModel, state, { adding = false }, onOpen)
        return
    }
    val nights = remember(state.nights) { state.activeNights.sortedByDescending { it.data.wakeDate } }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SectionTitle("睡眠记录  ·  ${nights.size} 晚", "按醒来日期排列，点开修改")
                    }
                    TextButton(onClick = { adding = true }) { Text("＋ 补记") }
                }
            }
            if (nights.isEmpty()) item {
                DiaryCard { Text("还没有记录。睡醒后在首页保存，第一晚就会出现在这里。") }
            }
            itemsIndexed(nights, key = { _, night -> night.data.wakeDate }) { index, night ->
                val date = night.data.wakeLocalDate()
                if (index == 0 || nights[index - 1].data.wakeDate.take(7) != night.data.wakeDate.take(7)) {
                    Text("${date.year}年${date.monthValue}月", Modifier.padding(bottom = 8.dp, top = 4.dp),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                NightRow(night.data) { onOpen(night.data.wakeDate) }
            }
            item {
                TextButton(onClick = onResetStart) { Text("日记起始日  ${state.diaryStartDate ?: "未设置"}  ›") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactsOverviewCard(records: List<NightData>) {
    val facts = remember(records) { firstWeekFacts(records) }
    val execution = remember(records) { executionFacts(records) }
    DiaryCard(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)) {
        SectionTitle("分组统计", "统计日记开始后的前 7 天")
        if (facts.groups.isEmpty()) {
            Text("第 1 周还没有可确定组别的记录。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                facts.groups.forEach { group ->
                    FactPill("${groupDisplayLabel(group.group)}：完整 ${group.completeNights} / 共 ${group.totalNights} 夜")
                }
            }
            when {
                facts.maxCompleteNights == 0 -> Text("尚无任何组有完整夜计数。", style = MaterialTheme.typography.bodyMedium)
                facts.isTie -> Text(
                    "完整夜最多并列：${facts.leadingGroups.joinToString("、") { groupDisplayLabel(it) }}（各 ${facts.maxCompleteNights} 夜）。",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                facts.hasUniqueGroupWithAtLeastThreeCompleteNights -> Text(
                    "完整夜最多：${groupDisplayLabel(facts.leadingGroups.single())}（${facts.maxCompleteNights} 夜，至少 3 夜）。",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                else -> Text(
                    "完整夜最多：${groupDisplayLabel(facts.leadingGroups.single())}（${facts.maxCompleteNights} 夜；未达到 3 个完整夜）。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Text(
            "实际执行 ${execution.done} 夜 · 跳过 ${execution.skipped} 夜 · 照常 ${execution.asUsual} 夜",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        Text(
            "以上计数不代表疗效，也不自动选组或判定趋势。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun NightDetailScreen(viewModel: DiaryViewModel, night: NightEntity?, wakeDate: String, onBack: () -> Unit) {
    ScreenSurface {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ 返回") }
            Text(wakeDate, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("自动保存", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        if (night == null || night.deletedAtMs != null) {
            Text("这条记录已删除或不存在。")
        } else {
            val data = night.data
            fun update(edit: (NightData) -> NightData) = viewModel.editNight(wakeDate, edit)
            fun edit(value: NightData) = update { value }
            EditTimes(data, ::edit)
            AnswerEditor(data, ::edit)
            ExpandCard("高级记录 · 旧版字段") {
                ValidatedNumberField("原先估计的入睡用时（分钟）", data.sleepLatencyMin) { n -> update { it.copy(sleepLatencyMin = n) } }
                ValidatedNumberField("原先估计的夜间清醒（分钟）", data.nightAwakeMin) { n -> update { it.copy(nightAwakeMin = n) } }
                NightEditor(data, ::edit)
                ExpandCard("旧版统计") { RecordFacts(night) }
            }
            TextButton(onClick = { viewModel.askDelete(wakeDate) }, modifier = Modifier.fillMaxWidth()) {
                Text("删除这条记录", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun LoadingScreen() {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
}
