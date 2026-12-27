package com.sleepdiary.app.domain

/** Input-layer text rule: trim; an empty/blank result becomes null. Canonical data stays trimmed. */
fun normalizeUserText(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }

fun normalizeUserTextFields(data: NightData): NightData = data.copy(
    postponeDetail = normalizeUserText(data.postponeDetail),
    finalWakeReasonOther = normalizeUserText(data.finalWakeReasonOther),
    medChange = normalizeUserText(data.medChange),
    lastNightDetail = normalizeUserText(data.lastNightDetail),
    notes = normalizeUserText(data.notes),
)
