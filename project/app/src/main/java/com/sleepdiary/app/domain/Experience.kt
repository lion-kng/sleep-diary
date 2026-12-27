package com.sleepdiary.app.domain

import java.time.LocalDate

object Experience {
    val bedtimeSleepiness = linkedMapOf(
        "awake" to "不困", "slight" to "有点困", "sleepy" to "比较困", "very" to "很困", "dozing" to "快睡着"
    )
    val mentalActivity = linkedMapOf(
        "relaxed" to "很放松", "calm" to "平静", "active" to "有点活跃", "racing" to "停不下来"
    )
    val bedtimeReason = linkedMapOf(
        "usual" to "照常", "not_sleepy" to "之前不困", "phone" to "刷手机", "work" to "学习工作", "other" to "其他"
    )
    val priorDaySleepiness = linkedMapOf(
        "alert" to "精神好", "sometimes" to "偶尔困", "often" to "明显困", "impaired" to "影响做事"
    )
    val sleepQuality = linkedMapOf(
        "awful" to "很差", "poor" to "较差", "fair" to "一般", "good" to "不错", "great" to "很好"
    )
    val rested = linkedMapOf(
        "exhausted" to "很疲惫", "tired" to "还很累", "fair" to "一般", "fresh" to "清醒", "energized" to "精力足"
    )
    val sleepDifficulties = linkedMapOf(
        "none" to "没有", "onset" to "难入睡", "resleep" to "难再睡", "early" to "早醒", "unclear" to "记不清"
    )
    val specialTags = linkedMapOf(
        "coffee" to "下午咖啡", "tea" to "晚上喝茶", "alcohol" to "饮酒", "snack" to "夜宵", "anxious" to "焦虑", "stress" to "压力大", "low" to "情绪低落", "excited" to "特别兴奋", "knee" to "膝盖疼", "pain" to "其他疼痛", "ill" to "生病", "medication" to "用药变化", "noise" to "噪音", "hot" to "太热", "cold" to "太冷", "away" to "换地方睡", "scroll" to "长时间刷手机", "deadline" to "熬夜赶任务"
    )
    val requirement = linkedMapOf("free" to "自然醒", "must" to "必须早起", "unclear" to "不确定")
    val wake = linkedMapOf(
        "natural" to "自然醒",
        "alarm" to "闹钟",
        "noise" to "被吵醒",
        "cold" to "冷醒",
        "stomach_discomfort" to "肚子不舒服",
        "other" to "其他",
    )
    val legacyWake = linkedMapOf(
        "discomfort" to "不适（旧）",
        "pain" to "疼醒",
        "choking" to "憋醒",
        "unclear" to "不清楚",
    )
    val exclusive = setOf("none", "unclear")

    fun wakeChoicesFor(current: String?): Map<String, String> =
        if (current != null && current in legacyWake) wake + (current to legacyWake.getValue(current)) else wake

    fun toggle(raw: String?, value: String, choices: Map<String, String>): String? {
        require(value in choices)
        val selected = raw?.split(';')?.toMutableSet() ?: mutableSetOf()
        if (!selected.remove(value)) {
            if (value in exclusive) selected.clear() else selected.removeAll(exclusive)
            selected.add(value)
        }
        return choices.keys.filter { it in selected }.joinToString(";").ifEmpty { null }
    }

    fun validMulti(raw: String?, options: Map<String, String>): Boolean {
        if (raw == null) return true
        val parts = raw.split(';')
        return parts.all { it in options } && parts.size == parts.distinct().size &&
            (parts.size == 1 || parts.none { it in exclusive })
    }
}

// The day being rated is the waking day before this sleep, even after midnight.
fun NightData.forPreviousDay(date: LocalDate): NightData =
    copy(priorWakeDate = priorDaySleepiness?.let { date.toString() })
