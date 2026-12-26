package io.github.sudosz.azarakhsh

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.LocalDate

private enum class ManualError {
    TIME,
    SAME_TIME,
    OVERNIGHT_NEEDED,
    OVERNIGHT_MISMATCH,
    DAYS,
    DATE,
    DUPLICATE_OVERRIDE,
    OVERRIDE_EMPTY,
    DUPLICATE_RULE,
    LIMIT,
    INVALID_SCHEDULE,
}

private data class WeeklyForm(
    val editIndex: Int?,
    val days: Set<Int>,
    val start: String,
    val end: String,
    val overnight: Boolean,
    val error: ManualError? = null,
)

private data class DatedForm(
    val editIndex: Int?,
    val date: String,
    val start: String,
    val end: String,
    val overnight: Boolean,
    val error: ManualError? = null,
)

private data class OverrideForm(
    val editIndex: Int?,
    val date: String,
    val skip: Boolean,
    val intervals: List<ManualInterval>,
    val intervalEdit: Int? = null,
    val start: String = "",
    val end: String = "",
    val overnight: Boolean = false,
    val error: ManualError? = null,
    val intervalError: ManualError? = null,
)

@Composable
internal fun ManualEditor(
    w: Words,
    initial: ManualSchedule,
    onSave: (ManualSchedule) -> Unit,
    onCancel: () -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var weeklyForm by remember(initial) { mutableStateOf<WeeklyForm?>(null) }
    var datedForm by remember(initial) { mutableStateOf<DatedForm?>(null) }
    var overrideForm by remember(initial) { mutableStateOf<OverrideForm?>(null) }
    var saveError by remember(initial) { mutableStateOf<ManualError?>(null) }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    w.manualTitle,
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                    modifier = Modifier.semantics { heading() },
                )
                Text(w.manualIntro, color = colors.onSurfaceVariant, fontSize = 13.sp)
                Text(w.manualTehranNote, color = colors.onSurfaceVariant, fontSize = 12.sp)
            }

            if (draft.weekly.isEmpty() && draft.dated.isEmpty() && draft.overrides.isEmpty()) {
                Panel {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(w.manualEmptyTitle, fontWeight = FontWeight.Bold)
                        Text(
                            w.manualEmptyBody,
                            color = colors.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                }
            }

            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SectionTitle(w.manualWeeklyTitle)
                Text(w.manualWeeklyIntro, color = colors.onSurfaceVariant, fontSize = 13.sp)
                if (draft.weekly.isEmpty()) {
                    Text(w.manualWeeklyEmpty, color = colors.onSurfaceVariant, fontSize = 13.sp)
                }
                draft.weekly.forEachIndexed { index, item ->
                    EntryCard(
                        w = w,
                        title = w.manualWeekdays(item.days),
                        details = listOf(w.manualRange(item.interval)),
                        edit = {
                            saveError = null
                            weeklyForm =
                                WeeklyForm(
                                    editIndex = index,
                                    days = item.days,
                                    start = minuteInput(item.interval.startMinute),
                                    end = minuteInput(item.interval.endMinute),
                                    overnight = item.interval.overnight,
                                )
                        },
                        delete = {
                            saveError = null
                            weeklyForm = null
                            draft =
                                draft.copy(
                                    weekly = draft.weekly.filterIndexed { i, _ -> i != index },
                                )
                        },
                    )
                }
                val form = weeklyForm
                if (form == null) {
                    OutlinedButton(
                        onClick = {
                            saveError = null
                            weeklyForm =
                                WeeklyForm(
                                    editIndex = null,
                                    days = setOf(1, 2, 3, 4, 5, 6, 7),
                                    start = "",
                                    end = "",
                                    overnight = false,
                                )
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(w.manualAddWeekly)
                    }
                } else {
                    Panel {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                if (form.editIndex == null) w.manualAddWeekly
                                else w.manualEditWeekly,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                            )
                            Text(w.manualWeekdaysLabel, fontSize = 13.sp)
                            WeekdayToggles(w, form.days) { day ->
                                saveError = null
                                weeklyForm = weeklyForm?.let { current ->
                                    val next =
                                        if (day in current.days) current.days - day
                                        else current.days + day
                                    current.copy(days = next, error = null)
                                }
                            }
                            IntervalFields(
                                w = w,
                                start = form.start,
                                end = form.end,
                                overnight = form.overnight,
                                error = form.error,
                                changeStart = {
                                    saveError = null
                                    weeklyForm =
                                        weeklyForm?.copy(
                                            start = filterTimeInput(it),
                                            error = null,
                                        )
                                },
                                changeEnd = {
                                    saveError = null
                                    weeklyForm =
                                        weeklyForm?.copy(
                                            end = filterTimeInput(it),
                                            error = null,
                                        )
                                },
                                changeOvernight = {
                                    saveError = null
                                    weeklyForm = weeklyForm?.copy(overnight = it, error = null)
                                },
                            )
                            form.error?.let { FormError(w, it) }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        val current = weeklyForm
                                        if (current != null) {
                                            if (current.days.isEmpty()) {
                                                weeklyForm = current.copy(error = ManualError.DAYS)
                                            } else {
                                                val (interval, error) =
                                                    validateInterval(
                                                        current.start,
                                                        current.end,
                                                        current.overnight,
                                                    )
                                                if (interval == null) {
                                                    weeklyForm =
                                                        current.copy(
                                                            error = error ?: ManualError.TIME,
                                                        )
                                                } else {
                                                    val entry =
                                                        WeeklyInterval(
                                                            days = current.days.sorted().toSet(),
                                                            interval = interval,
                                                        )
                                                    val edit = current.editIndex
                                                    val duplicate =
                                                        draft.weekly.withIndex().any { (i, old) ->
                                                            i != edit && old == entry
                                                        }
                                                    when {
                                                        duplicate ->
                                                            weeklyForm =
                                                                current.copy(
                                                                    error =
                                                                        ManualError.DUPLICATE_RULE,
                                                                )
                                                        edit == null &&
                                                            draft.weekly.size >=
                                                                MAX_MANUAL_WEEKLY_RULES ->
                                                            weeklyForm =
                                                                current.copy(
                                                                    error = ManualError.LIMIT,
                                                                )
                                                        else -> {
                                                            draft =
                                                                if (edit == null) {
                                                                    draft.copy(
                                                                        weekly =
                                                                            draft.weekly + entry,
                                                                    )
                                                                } else {
                                                                    draft.copy(
                                                                        weekly =
                                                                            draft.weekly
                                                                                .mapIndexed { i, old
                                                                                    ->
                                                                                    if (i == edit)
                                                                                        entry
                                                                                    else old
                                                                                },
                                                                    )
                                                                }
                                                            weeklyForm = null
                                                            saveError = null
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        if (form.editIndex == null) w.manualAddInterval
                                        else w.manualUpdateInterval,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { weeklyForm = null },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Text(w.cancel)
                                }
                            }
                        }
                    }
                }
            }

            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SectionTitle(w.manualDatedTitle)
                Text(w.manualDatedIntro, color = colors.onSurfaceVariant, fontSize = 13.sp)
                if (draft.dated.isEmpty()) {
                    Text(w.manualDatedEmpty, color = colors.onSurfaceVariant, fontSize = 13.sp)
                }
                draft.dated.forEachIndexed { index, item ->
                    val parsed = canonicalDate(item.date)
                    EntryCard(
                        w = w,
                        title = parsed?.let { w.manualDisplayDate(it) } ?: item.date,
                        details =
                            listOf(
                                "\u2066${item.date}\u2069",
                                w.manualRange(item.interval),
                            ),
                        edit = {
                            saveError = null
                            datedForm =
                                DatedForm(
                                    editIndex = index,
                                    date = item.date,
                                    start = minuteInput(item.interval.startMinute),
                                    end = minuteInput(item.interval.endMinute),
                                    overnight = item.interval.overnight,
                                )
                        },
                        delete = {
                            saveError = null
                            datedForm = null
                            draft =
                                draft.copy(
                                    dated = draft.dated.filterIndexed { i, _ -> i != index },
                                )
                        },
                    )
                }
                val form = datedForm
                if (form == null) {
                    OutlinedButton(
                        onClick = {
                            saveError = null
                            datedForm =
                                DatedForm(
                                    editIndex = null,
                                    date = "",
                                    start = "",
                                    end = "",
                                    overnight = false,
                                )
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(w.manualAddDated)
                    }
                } else {
                    Panel {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                if (form.editIndex == null) w.manualAddDated else w.manualEditDated,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                            )
                            DateField(
                                w = w,
                                value = form.date,
                                isError = form.error == ManualError.DATE,
                            ) {
                                saveError = null
                                datedForm =
                                    datedForm?.copy(date = filterDateInput(it), error = null)
                            }
                            IntervalFields(
                                w = w,
                                start = form.start,
                                end = form.end,
                                overnight = form.overnight,
                                error = form.error,
                                changeStart = {
                                    saveError = null
                                    datedForm =
                                        datedForm?.copy(
                                            start = filterTimeInput(it),
                                            error = null,
                                        )
                                },
                                changeEnd = {
                                    saveError = null
                                    datedForm =
                                        datedForm?.copy(
                                            end = filterTimeInput(it),
                                            error = null,
                                        )
                                },
                                changeOvernight = {
                                    saveError = null
                                    datedForm = datedForm?.copy(overnight = it, error = null)
                                },
                            )
                            form.error?.let { FormError(w, it) }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        val current = datedForm
                                        if (current != null) {
                                            val parsed = canonicalDate(current.date)
                                            if (parsed == null) {
                                                datedForm = current.copy(error = ManualError.DATE)
                                            } else {
                                                val (interval, error) =
                                                    validateInterval(
                                                        current.start,
                                                        current.end,
                                                        current.overnight,
                                                    )
                                                if (interval == null) {
                                                    datedForm =
                                                        current.copy(
                                                            error = error ?: ManualError.TIME,
                                                        )
                                                } else {
                                                    val entry =
                                                        DatedInterval(
                                                            date = parsed.toString(),
                                                            interval = interval,
                                                        )
                                                    val edit = current.editIndex
                                                    val duplicate =
                                                        draft.dated.withIndex().any { (i, old) ->
                                                            i != edit && old == entry
                                                        }
                                                    when {
                                                        duplicate ->
                                                            datedForm =
                                                                current.copy(
                                                                    error =
                                                                        ManualError.DUPLICATE_RULE,
                                                                )
                                                        edit == null &&
                                                            draft.dated.size >=
                                                                MAX_MANUAL_DATED_RULES ->
                                                            datedForm =
                                                                current.copy(
                                                                    error = ManualError.LIMIT,
                                                                )
                                                        else -> {
                                                            draft =
                                                                if (edit == null) {
                                                                    draft.copy(
                                                                        dated = draft.dated + entry,
                                                                    )
                                                                } else {
                                                                    draft.copy(
                                                                        dated =
                                                                            draft.dated
                                                                                .mapIndexed { i, old
                                                                                    ->
                                                                                    if (i == edit)
                                                                                        entry
                                                                                    else old
                                                                                },
                                                                    )
                                                                }
                                                            datedForm = null
                                                            saveError = null
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        if (form.editIndex == null) w.manualAddInterval
                                        else w.manualUpdateInterval,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { datedForm = null },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Text(w.cancel)
                                }
                            }
                        }
                    }
                }
            }

            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SectionTitle(w.manualOverridesTitle)
                Text(w.manualOverridesIntro, color = colors.onSurfaceVariant, fontSize = 13.sp)
                if (draft.overrides.isEmpty()) {
                    Text(w.manualOverridesEmpty, color = colors.onSurfaceVariant, fontSize = 13.sp)
                }
                draft.overrides.forEachIndexed { index, item ->
                    val parsed = canonicalDate(item.date)
                    val details =
                        if (item.intervals.isEmpty()) {
                            listOf("\u2066${item.date}\u2069", w.manualSkipped)
                        } else {
                            listOf(
                                "\u2066${item.date}\u2069",
                                w.manualOverrideSummary(item.intervals.size),
                            ) + item.intervals.map { w.manualRange(it) }
                        }
                    EntryCard(
                        w = w,
                        title = parsed?.let { w.manualDisplayDate(it) } ?: item.date,
                        details = details,
                        edit = {
                            saveError = null
                            overrideForm =
                                OverrideForm(
                                    editIndex = index,
                                    date = item.date,
                                    skip = item.intervals.isEmpty(),
                                    intervals = item.intervals,
                                )
                        },
                        delete = {
                            saveError = null
                            overrideForm = null
                            draft =
                                draft.copy(
                                    overrides =
                                        draft.overrides.filterIndexed { i, _ -> i != index },
                                )
                        },
                    )
                }
                val form = overrideForm
                if (form == null) {
                    OutlinedButton(
                        onClick = {
                            saveError = null
                            overrideForm =
                                OverrideForm(
                                    editIndex = null,
                                    date = "",
                                    skip = true,
                                    intervals = emptyList(),
                                )
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(w.manualAddOverride)
                    }
                } else {
                    Panel {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                if (form.editIndex == null) w.manualAddOverride
                                else w.manualEditOverride,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                            )
                            DateField(
                                w = w,
                                value = form.date,
                                isError = form.error == ManualError.DATE,
                            ) {
                                saveError = null
                                overrideForm =
                                    overrideForm?.copy(date = filterDateInput(it), error = null)
                            }
                            Row(
                                Modifier.fillMaxWidth().selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ModeChoice(
                                    label = w.manualSkipDay,
                                    selected = form.skip,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    saveError = null
                                    overrideForm =
                                        overrideForm?.copy(
                                            skip = true,
                                            error = null,
                                            intervalError = null,
                                        )
                                }
                                ModeChoice(
                                    label = w.manualReplaceDay,
                                    selected = !form.skip,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    saveError = null
                                    overrideForm =
                                        overrideForm?.copy(
                                            skip = false,
                                            error = null,
                                            intervalError = null,
                                        )
                                }
                            }
                            Text(
                                if (form.skip) w.manualSkipDayNote else w.manualReplaceDayNote,
                                color = colors.onSurfaceVariant,
                                fontSize = 12.sp,
                            )
                            if (!form.skip) {
                                HorizontalDivider(color = colors.outlineVariant)
                                Text(
                                    w.manualReplacementTitle,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                )
                                if (form.intervals.isEmpty()) {
                                    Text(
                                        w.manualReplacementEmpty,
                                        color = colors.onSurfaceVariant,
                                        fontSize = 13.sp,
                                    )
                                }
                                form.intervals.forEachIndexed { intervalIndex, interval ->
                                    OverrideIntervalCard(
                                        w = w,
                                        interval = interval,
                                        edit = {
                                            saveError = null
                                            overrideForm =
                                                overrideForm?.copy(
                                                    intervalEdit = intervalIndex,
                                                    start = minuteInput(interval.startMinute),
                                                    end = minuteInput(interval.endMinute),
                                                    overnight = interval.overnight,
                                                    intervalError = null,
                                                    error = null,
                                                )
                                        },
                                        delete = {
                                            saveError = null
                                            overrideForm = overrideForm?.let { current ->
                                                current.copy(
                                                    intervals =
                                                        current.intervals.filterIndexed { i, _ ->
                                                            i != intervalIndex
                                                        },
                                                    intervalEdit = null,
                                                    start = "",
                                                    end = "",
                                                    overnight = false,
                                                    intervalError = null,
                                                    error = null,
                                                )
                                            }
                                        },
                                    )
                                }
                                IntervalFields(
                                    w = w,
                                    start = form.start,
                                    end = form.end,
                                    overnight = form.overnight,
                                    error = form.intervalError,
                                    changeStart = {
                                        saveError = null
                                        overrideForm =
                                            overrideForm?.copy(
                                                start = filterTimeInput(it),
                                                intervalError = null,
                                            )
                                    },
                                    changeEnd = {
                                        saveError = null
                                        overrideForm =
                                            overrideForm?.copy(
                                                end = filterTimeInput(it),
                                                intervalError = null,
                                            )
                                    },
                                    changeOvernight = {
                                        saveError = null
                                        overrideForm =
                                            overrideForm?.copy(
                                                overnight = it,
                                                intervalError = null,
                                            )
                                    },
                                )
                                form.intervalError?.let { FormError(w, it) }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        onClick = {
                                            val current = overrideForm
                                            if (current != null) {
                                                val (interval, error) =
                                                    validateInterval(
                                                        current.start,
                                                        current.end,
                                                        current.overnight,
                                                    )
                                                if (interval == null) {
                                                    overrideForm =
                                                        current.copy(
                                                            intervalError =
                                                                error ?: ManualError.TIME,
                                                        )
                                                } else {
                                                    val edit = current.intervalEdit
                                                    val duplicate =
                                                        current.intervals.withIndex().any { (i, old)
                                                            ->
                                                            i != edit && old == interval
                                                        }
                                                    when {
                                                        duplicate ->
                                                            overrideForm =
                                                                current.copy(
                                                                    intervalError =
                                                                        ManualError.DUPLICATE_RULE,
                                                                )
                                                        edit == null &&
                                                            current.intervals.size >=
                                                                MAX_MANUAL_OVERRIDE_INTERVALS ->
                                                            overrideForm =
                                                                current.copy(
                                                                    intervalError =
                                                                        ManualError.LIMIT,
                                                                )
                                                        else -> {
                                                            val updated =
                                                                if (edit == null) {
                                                                    current.intervals + interval
                                                                } else {
                                                                    current.intervals.mapIndexed {
                                                                        i,
                                                                        old ->
                                                                        if (i == edit) interval
                                                                        else old
                                                                    }
                                                                }
                                                            overrideForm =
                                                                current.copy(
                                                                    intervals = updated,
                                                                    intervalEdit = null,
                                                                    start = "",
                                                                    end = "",
                                                                    overnight = false,
                                                                    intervalError = null,
                                                                    error = null,
                                                                )
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    ) {
                                        Text(
                                            if (form.intervalEdit == null) w.manualAddInterval
                                            else w.manualUpdateInterval,
                                        )
                                    }
                                    if (form.intervalEdit != null) {
                                        OutlinedButton(
                                            onClick = {
                                                overrideForm =
                                                    overrideForm?.copy(
                                                        intervalEdit = null,
                                                        start = "",
                                                        end = "",
                                                        overnight = false,
                                                        intervalError = null,
                                                    )
                                            },
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                        ) {
                                            Text(w.manualNewInterval)
                                        }
                                    }
                                }
                            }
                            form.error?.let { FormError(w, it) }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        val current = overrideForm
                                        if (current != null) {
                                            val parsed = canonicalDate(current.date)
                                            if (parsed == null) {
                                                overrideForm =
                                                    current.copy(error = ManualError.DATE)
                                            } else {
                                                val canonical = parsed.toString()
                                                val duplicate =
                                                    draft.overrides.withIndex().any { (i, old) ->
                                                        i != current.editIndex &&
                                                            (canonicalDate(old.date)?.toString()
                                                                ?: old.date) == canonical
                                                    }
                                                if (duplicate) {
                                                    overrideForm =
                                                        current.copy(
                                                            error = ManualError.DUPLICATE_OVERRIDE,
                                                        )
                                                } else if (
                                                    !current.skip && current.intervals.isEmpty()
                                                ) {
                                                    overrideForm =
                                                        current.copy(
                                                            error = ManualError.OVERRIDE_EMPTY,
                                                        )
                                                } else if (
                                                    current.editIndex == null &&
                                                        draft.overrides.size >= MAX_MANUAL_OVERRIDES
                                                ) {
                                                    overrideForm =
                                                        current.copy(
                                                            error = ManualError.LIMIT,
                                                        )
                                                } else {
                                                    val entry =
                                                        DayOverride(
                                                            date = canonical,
                                                            intervals =
                                                                if (current.skip) emptyList()
                                                                else current.intervals.toList(),
                                                        )
                                                    val edit = current.editIndex
                                                    draft =
                                                        if (edit == null) {
                                                            draft.copy(
                                                                overrides = draft.overrides + entry,
                                                            )
                                                        } else {
                                                            draft.copy(
                                                                overrides =
                                                                    draft.overrides.mapIndexed {
                                                                        i,
                                                                        old ->
                                                                        if (i == edit) entry
                                                                        else old
                                                                    },
                                                            )
                                                        }
                                                    overrideForm = null
                                                    saveError = null
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Text(w.manualSaveOverride)
                                }
                                OutlinedButton(
                                    onClick = { overrideForm = null },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Text(w.cancel)
                                }
                            }
                        }
                    }
                }
            }

            saveError?.let { FormError(w, it) }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        if (draft.isValid()) {
                            saveError = null
                            onSave(draft)
                        } else {
                            saveError = ManualError.INVALID_SCHEDULE
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                ) {
                    Text(w.manualSave)
                }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                ) {
                    Text(w.cancel)
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun FormError(w: Words, error: ManualError) {
    val text =
        when (error) {
            ManualError.TIME -> w.manualErrorTime
            ManualError.SAME_TIME -> w.manualErrorSameTime
            ManualError.OVERNIGHT_NEEDED -> w.manualErrorOvernightNeeded
            ManualError.OVERNIGHT_MISMATCH -> w.manualErrorOvernightMismatch
            ManualError.DAYS -> w.manualErrorDays
            ManualError.DATE -> w.manualErrorDate
            ManualError.DUPLICATE_OVERRIDE -> w.manualErrorDuplicateOverride
            ManualError.OVERRIDE_EMPTY -> w.manualErrorOverrideEmpty
            ManualError.DUPLICATE_RULE -> w.manualErrorDuplicateRule
            ManualError.LIMIT -> w.manualErrorLimit
            ManualError.INVALID_SCHEDULE -> w.manualErrorInvalidSchedule
        }
    Text(text, color = colors.error, fontSize = 12.sp)
}

@Composable
private fun EntryCard(
    w: Words,
    title: String,
    details: List<String>,
    edit: () -> Unit,
    delete: () -> Unit,
) {
    Panel {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            details.forEach { line ->
                Text(line, color = colors.onSurfaceVariant, fontSize = 13.sp)
            }
            Row(Modifier.fillMaxWidth()) {
                TextButton(
                    onClick = edit,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(w.manualEdit)
                }
                TextButton(
                    onClick = delete,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(w.manualDelete, color = colors.error)
                }
            }
        }
    }
}

@Composable
private fun WeekdayToggles(
    w: Words,
    selected: Set<Int>,
    toggle: (Int) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf(listOf(1, 2, 3, 4), listOf(5, 6, 7)).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEach { day ->
                    val active = day in selected
                    val shape = RoundedCornerShape(12.dp)
                    Box(
                        Modifier.weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .background(
                                if (active) colors.secondaryContainer else colors.surfaceVariant,
                            )
                            .border(
                                1.dp,
                                if (active) colors.primary else Color.Transparent,
                                shape,
                            )
                            .toggleable(value = active, role = Role.Checkbox) { _ ->
                                toggle(day)
                            }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            w.manualWeekday(day),
                            color =
                                if (active) colors.onSecondaryContainer
                                else colors.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                        )
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun IntervalFields(
    w: Words,
    start: String,
    end: String,
    overnight: Boolean,
    error: ManualError?,
    changeStart: (String) -> Unit,
    changeEnd: (String) -> Unit,
    changeOvernight: (Boolean) -> Unit,
) {
    val timeError = error.isTimeError()
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = start,
                onValueChange = changeStart,
                modifier = Modifier.weight(1f),
                label = { Text(w.manualStartTime, fontSize = 12.sp) },
                placeholder = { Text(w.manualStartPlaceholder, fontSize = 12.sp) },
                singleLine = true,
                isError = timeError,
                textStyle =
                    MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
            )
            OutlinedTextField(
                value = end,
                onValueChange = changeEnd,
                modifier = Modifier.weight(1f),
                label = { Text(w.manualEndTime, fontSize = 12.sp) },
                placeholder = { Text(w.manualEndPlaceholder, fontSize = 12.sp) },
                singleLine = true,
                isError = timeError,
                textStyle =
                    MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
            )
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                value = overnight,
                role = Role.Switch,
            ) { on ->
                changeOvernight(on)
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(w.manualOvernight)
                Text(w.manualOvernightNote, color = colors.onSurfaceVariant, fontSize = 12.sp)
            }
            Switch(checked = overnight, onCheckedChange = null)
        }
    }
}

@Composable
private fun DateField(
    w: Words,
    value: String,
    isError: Boolean,
    change: (String) -> Unit,
) {
    val parsed = canonicalDate(value)
    OutlinedTextField(
        value = value,
        onValueChange = change,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(w.manualDateLabel) },
        placeholder = { Text(w.manualDatePlaceholder, fontSize = 12.sp) },
        supportingText = {
            Text(
                if (parsed != null) w.manualDisplayDate(parsed) else w.manualDateHint,
                fontSize = 11.sp,
            )
        },
        singleLine = true,
        isError = isError,
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
    )
}

@Composable
private fun ModeChoice(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    select: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (selected) colors.secondaryContainer else colors.surfaceVariant)
            .border(1.dp, if (selected) colors.primary else Color.Transparent, shape)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = { if (!selected) select() },
            )
            .padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

@Composable
private fun OverrideIntervalCard(
    w: Words,
    interval: ManualInterval,
    edit: () -> Unit,
    delete: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(w.manualRange(interval), fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(
                onClick = edit,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(w.manualEdit, fontSize = 12.sp)
            }
            TextButton(
                onClick = delete,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(w.manualDelete, color = colors.error, fontSize = 12.sp)
            }
        }
    }
}

private fun ManualError?.isTimeError(): Boolean =
    this == ManualError.TIME ||
        this == ManualError.SAME_TIME ||
        this == ManualError.OVERNIGHT_NEEDED ||
        this == ManualError.OVERNIGHT_MISMATCH

private fun minuteInput(minute: Int): String =
    "${(minute / 60).toString().padStart(2, '0')}:${(minute % 60).toString().padStart(2, '0')}"

private fun filterTimeInput(raw: String): String =
    digits(raw).filter { it in '0'..'9' || it == ':' }.take(5)

private fun filterDateInput(raw: String): String =
    digits(raw).filter { it in '0'..'9' || it == '-' }.take(10)

private fun parseMinuteInput(raw: String, allowEndOfDay: Boolean): Int? {
    val text = digits(raw.trim())
    val parts =
        when {
            ':' in text -> text.split(':')
            text.length == 4 && text.all { it in '0'..'9' } ->
                listOf(text.substring(0, 2), text.substring(2))
            else -> return null
        }
    if (parts.size != 2) return null
    val hourText = parts[0]
    val minuteText = parts[1]
    if (hourText.length !in 1..2 || minuteText.length != 2) return null
    if (hourText.any { it !in '0'..'9' } || minuteText.any { it !in '0'..'9' }) return null
    val hour = hourText.toIntOrNull() ?: return null
    val minute = minuteText.toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) {
        if (allowEndOfDay && hour == 24 && minute == 0) return 24 * 60
        return null
    }
    return hour * 60 + minute
}

private fun canonicalDate(raw: String): LocalDate? {
    val text = digits(raw.trim())
    if (text.length != 10) return null
    if (text[4] != '-' || text[7] != '-') return null
    if (
        text
            .filterIndexed { index, _ -> index != 4 && index != 7 }
            .any {
                it !in '0'..'9'
            }
    ) {
        return null
    }
    val date = runCatching { LocalDate.parse(text) }.getOrNull() ?: return null
    if (date.year !in 1..9999 || date.toString() != text) return null
    return date
}

private fun validateInterval(
    startRaw: String,
    endRaw: String,
    overnight: Boolean,
): Pair<ManualInterval?, ManualError?> {
    val start = parseMinuteInput(startRaw, allowEndOfDay = false) ?: return null to ManualError.TIME
    val end = parseMinuteInput(endRaw, allowEndOfDay = true) ?: return null to ManualError.TIME
    if (start == end) return null to ManualError.SAME_TIME
    if (!overnight && end < start) return null to ManualError.OVERNIGHT_NEEDED
    if (overnight && end > start) return null to ManualError.OVERNIGHT_MISMATCH
    return ManualInterval(startMinute = start, endMinute = end, overnight = overnight) to null
}

private fun Words.manualDisplayDate(value: LocalDate): String = runCatching {
    date(value)
}
    .getOrDefault(value.toString())
