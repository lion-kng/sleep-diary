package com.sleepdiary.app.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Continuous calendar-day ordinal; gaps are never renumbered. Caller must reject values < 1. */
fun deriveEntryNo(wakeDate: LocalDate, diaryStartDate: LocalDate): Int =
    ChronoUnit.DAYS.between(diaryStartDate, wakeDate).toInt() + 1

/** Baseline for entry_no<=7, otherwise observe unless the user explicitly chose another phase. */
fun initialPhase(entryNo: Int, explicitChoice: String? = null): String {
    require(entryNo >= 1) { "entry_no must be >= 1" }
    if (explicitChoice != null) {
        require(explicitChoice in EnumValues.PHASES) { "Invalid phase: $explicitChoice" }
        return explicitChoice
    }
    return if (entryNo <= 7) "baseline" else "observe"
}

/** Recomputes all three derived fields in data; B rejects an invalid restless encoding. */
fun withDerived(data: NightData, diaryStartDate: LocalDate): NightData {
    val wake = data.wakeLocalDate()
    return data.copy(
        entryNo = deriveEntryNo(wake, diaryStartDate),
        caseA = classifyA(data).wire,
        caseB = classifyB(data).wire,
    )
}
