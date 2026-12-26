package io.github.sudosz.azarakhsh

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal const val MAX_REMINDER_MINUTES = 1440
internal const val MAX_REMINDER_TIMES = 8

internal enum class ReminderPreset(val offsets: Set<Int>?) {
    GENTLE(setOf(15)),
    BALANCED(setOf(30, 5)),
    EARLY(setOf(60, 30, 15, 5)),
    CUSTOM(null),
}

internal fun reminderPreset(offsets: Set<Int>): ReminderPreset =
    when (offsets) {
        setOf(15) -> ReminderPreset.GENTLE
        setOf(30, 5) -> ReminderPreset.BALANCED
        setOf(60, 30, 15, 5) -> ReminderPreset.EARLY
        else -> ReminderPreset.CUSTOM
    }

internal fun parseReminderMinutes(raw: String): Int? {
    val normalized = digits(raw.trim())
    if (normalized.isEmpty() || normalized.any { it !in '0'..'9' }) return null
    val minutes = normalized.toIntOrNull() ?: return null
    return minutes.takeIf { it in 0..MAX_REMINDER_MINUTES }
}

internal sealed interface ReminderTimeAddition {
    data class Added(val offsets: Set<Int>) : ReminderTimeAddition

    data object Invalid : ReminderTimeAddition

    data object LimitReached : ReminderTimeAddition
}

internal fun addReminderMinutes(offsets: Set<Int>, raw: String): ReminderTimeAddition {
    val minutes = parseReminderMinutes(raw) ?: return ReminderTimeAddition.Invalid
    if (minutes in offsets) return ReminderTimeAddition.Added(offsets)
    if (offsets.size >= MAX_REMINDER_TIMES) return ReminderTimeAddition.LimitReached
    return ReminderTimeAddition.Added(offsets + minutes)
}

internal fun removeReminderMinutes(offsets: Set<Int>, minutes: Int): Set<Int> = offsets - minutes

internal fun Household.withReminderOffsets(index: Int, offsets: Set<Int>): Household {
    if (index !in places.indices) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(offsets = offsets) else place
            },
    )
}

internal val Words.reminderPresetGentle
    get() = choose("آرام", "Gentle", "Yumuşak")

internal val Words.reminderPresetBalanced
    get() = choose("متعادل", "Balanced", "Dengeli")

internal val Words.reminderPresetEarly
    get() = choose("زودهنگام", "Early", "Erken")

internal val Words.reminderPresetCustom
    get() = choose("سفارشی", "Custom", "Özel")

internal val Words.reminderAtStart
    get() = choose("در شروع خاموشی", "At outage start", "Kesinti başlangıcında")

internal val Words.reminderTimesEmpty
    get() =
        choose(
            "هیچ زمانی انتخاب نشده است.",
            "No reminder times selected.",
            "Hatırlatma süresi seçilmedi.",
        )

internal val Words.reminderCustomHint
    get() =
        choose(
                "زمان‌های سفارشی (دقیقه قبل، ۰ یعنی شروع خاموشی، حداکثر {0} زمان)",
                "Custom times (minutes before, 0 = outage start, up to {0})",
                "Özel süreler (dakika önce, 0 = kesinti başlangıcı, en fazla {0})",
            )
            .replace("{0}", num(MAX_REMINDER_TIMES))

internal val Words.reminderCustomInput
    get() = choose("دقیقه قبل", "Minutes before", "Dakika önce")

internal val Words.reminderAdd
    get() = choose("افزودن", "Add", "Ekle")

internal val Words.reminderInvalid
    get() =
        choose(
            "عددی از ۰ تا ۱۴۴۰ دقیقه وارد کنید.",
            "Enter a whole number from 0 to 1440.",
            "0 ile 1440 arasında bir tam sayı girin.",
        )

internal val Words.reminderLimit
    get() =
        choose(
                "حداکثر {0} زمان یادآوری برای هر مکان مجاز است.",
                "You can add up to {0} reminder times per place.",
                "Her yer için en fazla {0} hatırlatma süresi ekleyebilirsiniz.",
            )
            .replace("{0}", num(MAX_REMINDER_TIMES))

internal fun Words.reminderPresetName(preset: ReminderPreset): String =
    when (preset) {
        ReminderPreset.GENTLE -> reminderPresetGentle
        ReminderPreset.BALANCED -> reminderPresetBalanced
        ReminderPreset.EARLY -> reminderPresetEarly
        ReminderPreset.CUSTOM -> reminderPresetCustom
    }

internal fun Words.reminderPresetDetail(preset: ReminderPreset): String =
    when (preset) {
        ReminderPreset.GENTLE -> num(15)
        ReminderPreset.BALANCED -> num("30+5")
        ReminderPreset.EARLY -> num("60+30+15+5")
        ReminderPreset.CUSTOM -> "…"
    }

internal fun Words.reminderTimeLabel(minutes: Int): String =
    if (minutes == 0) reminderAtStart else before.replace("{0}", num(minutes))

internal fun Words.reminderSummary(offsets: Set<Int>): String =
    if (offsets.isEmpty()) reminderTimesEmpty
    else offsets.sortedDescending().joinToString(" · ") { reminderTimeLabel(it) }

@Composable
internal fun ReminderTimes(
    w: Words,
    state: Household,
    index: Int,
    update: (Household) -> Unit,
) {
    val place = state.places.getOrNull(index) ?: return
    val active = reminderPreset(place.offsets)
    var customOpen by remember(index, place.billId) { mutableStateOf(false) }
    var input by remember(index, place.billId) { mutableStateOf("") }
    var inputError by remember(index, place.billId) { mutableStateOf<ReminderInputError?>(null) }

    fun apply(offsets: Set<Int>) {
        update(state.withReminderOffsets(index, offsets))
    }

    Panel {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ReminderPreset.entries.chunked(2).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { preset ->
                            val selected =
                                if (preset == ReminderPreset.CUSTOM) {
                                    customOpen || active == ReminderPreset.CUSTOM
                                } else {
                                    !customOpen && active == preset
                                }
                            PresetButton(
                                label = w.reminderPresetName(preset),
                                detail = w.reminderPresetDetail(preset),
                                selected = selected,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (preset == ReminderPreset.CUSTOM) {
                                    customOpen = !customOpen
                                    inputError = null
                                } else {
                                    val offsets = preset.offsets
                                    if (offsets != null) {
                                        apply(offsets)
                                        customOpen = false
                                        input = ""
                                        inputError = null
                                    }
                                }
                            }
                        }
                        repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            if (!customOpen) {
                Text(
                    w.reminderSummary(place.offsets),
                    color = colors.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            } else {
                HorizontalDivider(color = colors.outlineVariant)
                Text(w.reminderCustomHint, color = colors.onSurfaceVariant, fontSize = 12.sp)
                val offsets = place.offsets.sortedDescending()
                if (offsets.isEmpty()) {
                    Text(w.reminderTimesEmpty, color = colors.onSurfaceVariant, fontSize = 13.sp)
                } else {
                    offsets.chunked(2).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            row.forEach { minutes ->
                                OutlinedButton(
                                    onClick = {
                                        apply(removeReminderMinutes(place.offsets, minutes))
                                        inputError = null
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding =
                                        PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        w.reminderTimeLabel(minutes) + " ×",
                                        fontSize = 12.sp,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { raw ->
                            input = raw
                            inputError = null
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text(w.reminderCustomInput, fontSize = 12.sp) },
                        singleLine = true,
                        isError = inputError != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Button(
                        onClick = {
                            when (val result = addReminderMinutes(place.offsets, input)) {
                                is ReminderTimeAddition.Added -> {
                                    apply(result.offsets)
                                    input = ""
                                    inputError = null
                                }
                                ReminderTimeAddition.Invalid ->
                                    inputError = ReminderInputError.INVALID
                                ReminderTimeAddition.LimitReached ->
                                    inputError = ReminderInputError.LIMIT
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(w.reminderAdd)
                    }
                }
                val error = inputError
                if (error != null) {
                    Text(
                        when (error) {
                            ReminderInputError.INVALID -> w.reminderInvalid
                            ReminderInputError.LIMIT -> w.reminderLimit
                        },
                        color = colors.error,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

private enum class ReminderInputError {
    INVALID,
    LIMIT,
}

@Composable
private fun PresetButton(
    label: String,
    detail: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val background = if (selected) colors.secondaryContainer else colors.surfaceVariant
    val foreground = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    Column(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            label,
            color = foreground,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
        )
        Text(detail, color = foreground, fontSize = 10.sp, textAlign = TextAlign.Center)
    }
}
