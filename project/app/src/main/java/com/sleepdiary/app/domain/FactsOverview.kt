package com.sleepdiary.app.domain

data class GroupCompleteCount(
    val group: NightGroup,
    val completeNights: Int,
    val totalNights: Int,
)

data class FirstWeekFacts(
    val groups: List<GroupCompleteCount>,
    val maxCompleteNights: Int,
    val leadingGroups: List<NightGroup>,
    val isTie: Boolean,
    val hasUniqueGroupWithAtLeastThreeCompleteNights: Boolean,
)

data class ExecutionFacts(
    val done: Int,
    val skipped: Int,
    val asUsual: Int,
)

/**
 * v1.0 §7.1 facts only. First week = entry_no 1..7 (deleted nights must be excluded by caller).
 * Counts complete nights per known group; ties are reported, never resolved into a suggestion.
 */
fun firstWeekFacts(records: List<NightData>): FirstWeekFacts {
    val firstWeek = records.filter { it.entryNo in 1..7 }
    val known = firstWeek.mapNotNull { data -> groupOfNight(data)?.let { it to data } }
    val groups = known.groupBy({ it.first }, { it.second }).map { (group, nights) ->
        GroupCompleteCount(
            group = group,
            completeNights = nights.count(::isComplete),
            totalNights = nights.size,
        )
    }.sortedBy { groupSortKey(it.group) }
    val max = groups.maxOfOrNull { it.completeNights } ?: 0
    val leaders = if (max == 0) emptyList() else groups.filter { it.completeNights == max }.map { it.group }
    val tie = leaders.size > 1
    return FirstWeekFacts(
        groups = groups,
        maxCompleteNights = max,
        leadingGroups = leaders,
        isTie = tie,
        hasUniqueGroupWithAtLeastThreeCompleteNights = max >= 3 && !tie,
    )
}

/** Counts explicit execution statuses across active records; as_usual is shown separately. */
fun executionFacts(records: List<NightData>): ExecutionFacts = ExecutionFacts(
    done = records.count { it.lastNightStatus == "done" },
    skipped = records.count { it.lastNightStatus == "skipped" },
    asUsual = records.count { it.lastNightStatus == "as_usual" },
)

fun groupDisplayLabel(group: NightGroup): String = when (group) {
    NightGroup.Free -> "自由"
    is NightGroup.MustBucket -> "必须早起 ${group.label}"
}

private fun groupSortKey(group: NightGroup): String = when (group) {
    NightGroup.Free -> "0"
    is NightGroup.MustBucket -> "1:${group.startMinute.toString().padStart(4, '0')}"
}
