package com.sleepdiary.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sleepdiary.app.domain.NightData

val PHASE_OPTIONS: List<Pair<String?, String>> = listOf(
    null to "未定", "baseline" to "基线", "trial02" to "试行02",
    "trial03" to "试行03", "observe" to "仅观察", "review" to "复盘",
)
val MORNING_OPTIONS: List<Pair<String?, String>> = listOf(
    null to "未填", "free" to "自由", "must" to "必须早起", "unclear" to "不清楚",
)
val POSTPONE_OPTIONS: List<Pair<String?, String>> = listOf(
    null to "未填", "none" to "没推迟", "late_sleepy" to "很晚才困",
    "busy_but_sleepy" to "已困但被可挪的事拖住", "other" to "其他", "unclear" to "不清楚",
)
val FINAL_WAKE_REASON_OPTIONS: List<Pair<String?, String>> = listOf(
    null to "未填", "natural" to "自然醒", "alarm" to "闹钟", "noise" to "被吵醒",
    "cold" to "冷醒", "stomach_discomfort" to "肚子不舒服", "other" to "其他",
    "discomfort" to "不适（旧）", "pain" to "疼醒", "choking" to "憋醒", "unclear" to "不清楚",
)
val WANT_MORE_OPTIONS: List<Pair<String?, String>> = listOf(null to "未填", "yes" to "想", "no" to "不想", "unclear" to "不清楚")
val KNEE_OPTIONS: List<Pair<String?, String>> = listOf(null to "未填", "none" to "无", "mild" to "轻", "moderate" to "中", "severe" to "重")
val LAST_NIGHT_OPTIONS: List<Pair<String?, String>> = listOf(null to "未填", "as_usual" to "照常", "done" to "做了", "skipped" to "跳过")

val FIELD_LABELS: Map<String, String> = mapOf(
    "bedtime_sleepiness" to "睡前困意", "mental_activity" to "睡前思绪", "bedtime_reason" to "睡觉时间原因",
    "prior_day_sleepiness" to "白天困倦", "sleep_quality" to "睡眠质量", "rested" to "醒来恢复感",
    "sleep_difficulties" to "睡眠困难", "special_tags" to "特殊情况",
    "entry_no" to "第几天",
    "phase" to "阶段",
    "morning_requirement" to "明早起床要求",
    "latest_out_of_bed" to "最晚离床时间",
    "planned_attempt_time" to "计划开始尝试",
    "first_sleepy_time" to "首次明显困意",
    "postpone_reason" to "推迟原因",
    "postpone_detail" to "推迟细节",
    "work_stop_time" to "停工时间",
    "phone_stop_time" to "停手机时间",
    "bed_time" to "上床时间",
    "attempt_start_time" to "准备入睡",
    "sleep_latency_min" to "估计入睡用时",
    "night_awake_min" to "夜里清醒合计",
    "restless" to "久醒且烦躁",
    "final_wake_time" to "自报醒来",
    "final_wake_reason" to "末醒原因",
    "final_wake_reason_other" to "其他末醒原因",
    "want_sleep_more" to "末醒时还想睡吗",
    "leave_bed_time" to "离床时间",
    "morning_resleep_min" to "上午再睡",
    "sleepiness_0_10" to "14:00 困倦",
    "knee_pain" to "膝痛",
    "med_change" to "用药变化或不适",
    "last_night_status" to "昨晚执行情况",
    "last_night_detail" to "做了哪个试行／跳过原因",
    "case_a" to "A 情形",
    "case_b" to "B 情形",
    "caffeine_last_time" to "末次咖啡因",
    "daylight_first_time" to "首次接触日光",
    "notes" to "备注",
)

fun phaseLabel(value: String?): String = PHASE_OPTIONS.firstOrNull { it.first == value }?.second ?: "未定"
fun morningLabel(value: String?): String = MORNING_OPTIONS.firstOrNull { it.first == value }?.second ?: "未填"
fun postponeLabel(value: String?): String = POSTPONE_OPTIONS.firstOrNull { it.first == value }?.second ?: "未填"
fun finalWakeReasonLabel(value: String?): String = FINAL_WAKE_REASON_OPTIONS.firstOrNull { it.first == value }?.second ?: "未填"
fun wantMoreLabel(value: String?): String = WANT_MORE_OPTIONS.firstOrNull { it.first == value }?.second ?: "未填"
fun kneeLabel(value: String?): String = KNEE_OPTIONS.firstOrNull { it.first == value }?.second ?: "未填"
fun lastNightLabel(value: String?): String = LAST_NIGHT_OPTIONS.firstOrNull { it.first == value }?.second ?: "未填"

/** A-section for NightDraft before a session exists. Saves only to draft, never formal wake_date. */
@Composable
fun DraftForm(form: DraftForm, onChange: (DraftForm) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ValidatedDateField(
            label = "醒来日（目标日）",
            value = form.targetWakeDate,
            onChange = { onChange(form.copy(targetWakeDate = it)) },
            helper = "按醒来日期归档",
        )
        FieldLabel("阶段")
        ChoiceChips(PHASE_OPTIONS, form.phase) { onChange(form.copy(phase = it)) }
        FieldLabel("明早起床要求")
        ChoiceChips(MORNING_OPTIONS, form.morningRequirement) { onChange(form.copy(morningRequirement = it)) }
        if (form.morningRequirement == "must") {
            ValidatedTimeField(
                label = "最晚离床时间",
                value = form.latestOutOfBed,
                onChange = { onChange(form.copy(latestOutOfBed = it)) },
                helper = "选填，用于同组比较",
            )
        }
        ValidatedTimeField(
            label = "计划开始尝试睡觉",
            value = form.plannedAttemptTime,
            onChange = { onChange(form.copy(plannedAttemptTime = it)) },
            helper = "实际时间用首页「准备入睡」记录",
        )
    }
}

@Composable
fun FieldLabel(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
}

@Composable
fun NightEditor(data: NightData, editable: (NightData) -> Unit) {
    ExpandCard("睡前计划") {
        FieldLabel("阶段")
        ChoiceChips(PHASE_OPTIONS, data.phase) { editable(data.copy(phase = it)) }
        FieldLabel("明早起床要求")
        ChoiceChips(MORNING_OPTIONS, data.morningRequirement) { editable(data.copy(morningRequirement = it)) }
        if (data.morningRequirement == "must") {
            ValidatedTimeField(
                label = "最晚离床时间",
                value = data.latestOutOfBed,
                onChange = { editable(data.copy(latestOutOfBed = it)) },
                helper = "选填，用于同组比较",
            )
        }
        ValidatedTimeField(
            label = "计划开始尝试睡觉",
            value = data.plannedAttemptTime,
            onChange = { editable(data.copy(plannedAttemptTime = it)) },
        )
    }
    ExpandCard("睡前活动") {
        TimeOrUnclearField(
            label = "昨晚首次明显困意",
            value = data.firstSleepyTime,
            onChange = { editable(data.copy(firstSleepyTime = it)) },
        )
        FieldLabel("推迟原因")
        ChoiceChips(POSTPONE_OPTIONS, data.postponeReason) { editable(data.copy(postponeReason = it)) }
        if (data.postponeReason == "busy_but_sleepy" || data.postponeReason == "other") {
            DiaryTextField(
                label = if (data.postponeReason == "busy_but_sleepy") "被哪件可挪的事拖住" else "其他推迟原因",
                value = data.postponeDetail,
                onChange = { editable(data.copy(postponeDetail = it)) },
            )
        }
        ValidatedTimeField("停工时间（停下手头的事）", data.workStopTime) { editable(data.copy(workStopTime = it)) }
        ValidatedTimeField("停手机时间", data.phoneStopTime) { editable(data.copy(phoneStopTime = it)) }
        ValidatedTimeField("上床时间", data.bedTime) { editable(data.copy(bedTime = it)) }
    }
    ExpandCard("夜醒与起床") {
        RestlessField(data.restless) { editable(data.copy(restless = it)) }
        FieldLabel("醒来原因")
        ChoiceChips(FINAL_WAKE_REASON_OPTIONS, data.finalWakeReason) { editable(data.copy(finalWakeReason = it)) }
        if (data.finalWakeReason == "other") {
            DiaryTextField("其他末醒原因说明", data.finalWakeReasonOther) { editable(data.copy(finalWakeReasonOther = it)) }
        }
        FieldLabel("醒来时还想睡吗")
        ChoiceChips(WANT_MORE_OPTIONS, data.wantSleepMore) { editable(data.copy(wantSleepMore = it)) }
        ValidatedTimeField("离床时间", data.leaveBedTime) { editable(data.copy(leaveBedTime = it)) }
        ValidatedNumberField(
            label = "上午再睡（分钟）",
            value = data.morningResleepMin,
            onChange = { editable(data.copy(morningResleepMin = it)) },
            helper = "主睡结束后再次睡着的分钟；确定没有再睡填 0。另列，不改末醒",
        )
    }
    ExpandCard("咖啡因、日光与备注") {
        ValidatedTimeField("选填：末次咖啡因", data.caffeineLastTime) { editable(data.copy(caffeineLastTime = it)) }
        ValidatedTimeField("选填：起床后首次接触日光", data.daylightFirstTime) { editable(data.copy(daylightFirstTime = it)) }
        DiaryTextField(
            label = "备注（选填）",
            value = data.notes,
            singleLine = false,
            minLines = 2,
            onChange = { editable(data.copy(notes = it)) },
        )
    }
    ExpandCard("午后补记") {
        FieldLabel("14:00 困倦程度（0 完全不困，10 非常困）")
        ChoiceChips((0..10).map { it to it.toString() }, data.sleepiness0To10) { score ->
            editable(data.copy(sleepiness0To10 = score.takeUnless { it == data.sleepiness0To10 }))
        }
        FieldLabel("膝痛")
        ChoiceChips(KNEE_OPTIONS, data.kneePain) { editable(data.copy(kneePain = it)) }
        DiaryTextField("用药变化或不适（没有变化可留空）", data.medChange) { editable(data.copy(medChange = it)) }
        FieldLabel("昨晚执行情况")
        ChoiceChips(LAST_NIGHT_OPTIONS, data.lastNightStatus) { editable(data.copy(lastNightStatus = it)) }
        if (data.lastNightStatus == "done" || data.lastNightStatus == "skipped") {
            DiaryTextField("做了哪个试行／跳过原因", data.lastNightDetail) { editable(data.copy(lastNightDetail = it)) }
        }
    }
}
