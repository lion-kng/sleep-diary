package com.sleepdiary.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.DialogInterface
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Surface
import com.sleepdiary.app.domain.contractNow
import com.sleepdiary.app.domain.contractToday
import com.sleepdiary.app.domain.parseHHMM
import com.sleepdiary.app.domain.formatHHMM
import java.time.LocalTime
import java.time.LocalDate

val LocalFlushEdits = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
fun DiaryCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
fun SectionTitle(text: String, supporting: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (supporting != null) {
            Text(text = supporting, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun FactPill(text: String, highlighted: Boolean = false) {
    val container = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val content = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    androidx.compose.material3.Surface(color = container, contentColor = content, shape = RoundedCornerShape(50)) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(
    options: List<Pair<T, String>>,
    selected: T,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
fun ValidatedTimeField(
    label: String,
    value: String?,
    modifier: Modifier = Modifier,
    helper: String? = null,
    clearable: Boolean = true,
    onChange: (String?) -> Unit,
) {
    val context = LocalContext.current
    val currentChange by rememberUpdatedState(onChange)
    PickerField(label, value, modifier, helper) {
        val time = value?.let(::parseHHMM) ?: contractNow().toLocalTime()
        TimePickerDialog(context, { _, hour, minute ->
            currentChange(formatHHMM(LocalTime.of(hour, minute)))
        }, time.hour, time.minute, true).apply {
            if (value != null && clearable) {
                setButton(DialogInterface.BUTTON_NEUTRAL, "清空") { _, _ -> currentChange(null) }
            }
        }.show()
    }
}

@Composable
fun ValidatedDateField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    helper: String? = null,
    onChange: (String) -> Unit,
) {
    val context = LocalContext.current
    val currentChange by rememberUpdatedState(onChange)
    PickerField(label, value, modifier, helper) {
        val date = runCatching { LocalDate.parse(value) }.getOrElse { contractToday() }
        DatePickerDialog(context, { _, year, month, day ->
            currentChange(LocalDate.of(year, month + 1, day).toString())
        }, date.year, date.monthValue - 1, date.dayOfMonth).show()
    }
}

@Composable
private fun PickerField(
    label: String, value: String?, modifier: Modifier, helper: String?, pick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        Surface(
            onClick = pick,
            modifier = Modifier.fillMaxWidth(),
            color = colors.surfaceVariant.copy(alpha = .64f),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Text("${value?.takeIf { it.isNotBlank() } ?: "选择"}  ›", color = colors.primary,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
        if (!helper.isNullOrBlank()) Text(helper, style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
fun ValidatedNumberField(
    label: String,
    value: Int?,
    modifier: Modifier = Modifier,
    range: IntRange? = null,
    helper: String? = null,
    onChange: (Int?) -> Unit,
) {
    val flushEdits = LocalFlushEdits.current
    var hadFocus by remember { mutableStateOf(false) }
    var text by remember(value) { mutableStateOf(value?.toString().orEmpty()) }
    val parsed = text.toIntOrNull()
    val invalid = text.isNotBlank() && (parsed == null || (range != null && parsed !in range))
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val filtered = raw.filter { it.isDigit() }.take(5)
            text = filtered
            val number = filtered.toIntOrNull()
            if (filtered.isBlank()) {
                onChange(null)
            } else if (number != null && (range == null || number in range)) {
                onChange(number)
            }
        },
        modifier = modifier.fillMaxWidth().onFocusChanged { focusState ->
            if (hadFocus && !focusState.isFocused) flushEdits()
            hadFocus = focusState.isFocused
        },
        singleLine = true,
        label = { Text(label) },
        isError = invalid,
        supportingText = when {
            invalid -> ({ Text(if (range != null) "请输入 ${range.first}–${range.last} 的整数" else "请输入非负整数") })
            helper != null -> ({ Text(helper) })
            else -> null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
fun DiaryTextField(
    label: String,
    value: String?,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    helper: String? = null,
    onChange: (String?) -> Unit,
) {
    val flushEdits = LocalFlushEdits.current
    var hadFocus by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value.orEmpty(),
        onValueChange = { onChange(it.ifEmpty { null }) },
        modifier = modifier.fillMaxWidth().onFocusChanged { focusState ->
            if (hadFocus && !focusState.isFocused) flushEdits()
            hadFocus = focusState.isFocused
        },
        singleLine = singleLine,
        minLines = minLines,
        label = { Text(label) },
        supportingText = helper?.let { { Text(it) } },
    )
}

@Composable
fun TimeOrUnclearField(
    label: String,
    value: String?,
    modifier: Modifier = Modifier,
    helper: String? = null,
    onChange: (String?) -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ChoiceChips(
            options = listOf(false to "填写时间", true to "不清楚"),
            selected = value == "unclear",
            onSelect = { unclear -> if (unclear != (value == "unclear")) onChange(if (unclear) "unclear" else null) },
        )
        if (value != "unclear") {
            ValidatedTimeField(label = label, value = value, onChange = onChange, helper = helper)
        } else {
            Text(
                text = "$label：不清楚（不会当作“没有”）",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RestlessField(value: String?, modifier: Modifier = Modifier, onChange: (String?) -> Unit) {
    val selected = value?.split(";")?.toSet().orEmpty()
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("久醒且烦躁（可多选；短醒仍困不算）", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "pre_sleep" to "入睡前",
                "night_wanted_sleep" to "夜里仍想睡",
                "none" to "无",
                "unclear" to "不清楚",
            ).forEach { (token, label) ->
                FilterChip(
                    selected = token in selected,
                    onClick = { onChange(toggleRestless(value, token)) },
                    label = { Text(label) },
                )
            }
        }
    }
}

/** Pure toggle preserving exactly the six canonical restless strings. */
fun toggleRestless(current: String?, token: String): String? {
    require(token in setOf("pre_sleep", "night_wanted_sleep", "none", "unclear"))
    if (token == "none" || token == "unclear") return if (current == token) null else token
    if (current == null || current == "none" || current == "unclear") return token
    val selected = current.split(";").filter { it.isNotEmpty() }.toMutableSet()
    if (!selected.add(token)) selected.remove(token)
    return when {
        selected.isEmpty() -> null
        "pre_sleep" in selected && "night_wanted_sleep" in selected -> "pre_sleep;night_wanted_sleep"
        "pre_sleep" in selected -> "pre_sleep"
        "night_wanted_sleep" in selected -> "night_wanted_sleep"
        else -> null
    }
}
