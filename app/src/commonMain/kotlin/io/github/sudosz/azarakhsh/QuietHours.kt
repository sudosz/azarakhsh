package io.github.sudosz.azarakhsh

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

internal const val QUIET_MINUTES_PER_DAY = 24 * 60
internal const val DEFAULT_QUIET_START = 22 * 60
internal const val DEFAULT_QUIET_END = 7 * 60
internal const val PAUSE_SHORT_HOURS = 8
internal const val PAUSE_LONG_HOURS = 24

private const val HOUR_MS = 3_600_000L
private val TEHRAN_CLOCK = TimeZone.of("Asia/Tehran")

internal data class QuietWindow(val start: Int, val end: Int) {
    fun activeAt(minute: Int): Boolean {
        if (minute !in 0 until QUIET_MINUTES_PER_DAY || start == end) return false
        return if (start < end) minute >= start && minute < end else minute >= start || minute < end
    }
}

internal fun tehranMinuteOfDay(epochMs: Long): Int {
    val local = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TEHRAN_CLOCK)
    return local.hour * 60 + local.minute
}

internal fun Place.quietWindow(): QuietWindow? {
    val start = quietStart ?: return null
    val end = quietEnd ?: return null
    if (start !in 0 until QUIET_MINUTES_PER_DAY) return null
    if (end !in 0 until QUIET_MINUTES_PER_DAY) return null
    if (start == end) return null
    return QuietWindow(start, end)
}

internal fun Place.isQuietAt(at: Long): Boolean =
    quietWindow()?.activeAt(tehranMinuteOfDay(at)) == true

internal fun Place.isPausedAt(at: Long): Boolean = pausedUntil?.let { at < it } ?: false

internal fun Place.reminderAllowed(at: Long): Boolean = !isPausedAt(at) && !isQuietAt(at)

/**
 * Planned reminders for this home after applying quiet hours and temporary pause to each reminder's
 * scheduled time. Quiet hours use the Tehran clock; a pause suppresses scheduled times strictly
 * before [Place.pausedUntil], so later reminders remain scheduled and the pause expires
 * automatically while offline.
 */
internal fun Place.scheduledReminders(now: Long): List<Reminder> {
    if (useManual && !manualReminders) return emptyList()
    val source = if (useManual) effectiveFeed(now).forManualPlanning() else feed
    return plan(source, now, offsets).filter { reminderAllowed(it.at) }
}

internal fun Household.withQuietHours(index: Int, start: Int?, end: Int?): Household {
    if (index !in places.indices) return this
    val range =
        if (start == null && end == null) {
            null
        } else if (
            start != null &&
                end != null &&
                start in 0 until QUIET_MINUTES_PER_DAY &&
                end in 0 until QUIET_MINUTES_PER_DAY &&
                start != end
        ) {
            start to end
        } else {
            return this
        }
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(quietStart = range?.first, quietEnd = range?.second)
                else place
            },
    )
}

internal fun Household.withPausedUntil(index: Int, until: Long?): Household {
    if (index !in places.indices) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(pausedUntil = until) else place
            },
    )
}

internal fun Household.pauseReminders(index: Int, now: Long, hours: Int): Household {
    if (hours <= 0 || index !in places.indices) return this
    val duration = hours.toLong() * HOUR_MS
    val until = if (duration > Long.MAX_VALUE - now) Long.MAX_VALUE else now + duration
    return withPausedUntil(index, until)
}

internal fun parseQuietTime(raw: String): Int? {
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
    if (hourText.isEmpty() || hourText.length > 2) return null
    if (minuteText.length != 2) return null
    if (hourText.any { it !in '0'..'9' } || minuteText.any { it !in '0'..'9' }) return null
    val hour = hourText.toIntOrNull() ?: return null
    val minute = minuteText.toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour * 60 + minute
}

internal fun Words.quietClock(minutes: Int): String {
    val value = minutes.coerceIn(0, QUIET_MINUTES_PER_DAY - 1)
    val hour = (value / 60).toString().padStart(2, '0')
    val minute = (value % 60).toString().padStart(2, '0')
    return num("$hour:$minute")
}

internal fun Words.quietRange(start: Int, end: Int): String =
    "\u2066${quietClock(start)}\u2069$to\u2066${quietClock(end)}\u2069"

internal fun quietHoursSummary(w: Words, place: Place, now: Long): String {
    val parts = mutableListOf<String>()
    place.quietWindow()?.let { quiet ->
        parts += "${w.quietShort} ${w.quietRange(quiet.start, quiet.end)}"
    }
    place.pausedUntil
        ?.takeIf { it > now }
        ?.let { until ->
            parts += w.pauseUntilLabel(until)
        }
    return if (parts.isEmpty()) w.off else parts.joinToString(" · ")
}

internal val Words.quietHoursTitle
    get() =
        choose(
            "ساعت‌های سکوت و توقف",
            "Quiet hours and pause",
            "Sessiz saatler ve duraklatma",
        )

internal val Words.quietHoursEnable
    get() = choose("ساعت‌های سکوت", "Quiet hours", "Sessiz saatler")

internal val Words.quietShort
    get() = choose("سکوت", "Quiet hours", "Sessiz saatler")

internal val Words.quietFrom
    get() = choose("از", "From", "Başlangıç")

internal val Words.quietTo
    get() = choose("تا", "To", "Bitiş")

internal val Words.quietApply
    get() = choose("اعمال", "Apply", "Uygula")

internal val Words.quietInvalid
    get() =
        choose(
            "زمان را به شکل ۲۲:۰۰ وارد کنید.",
            "Enter a time such as 22:00.",
            "22:00 gibi bir saat girin.",
        )

internal val Words.quietSame
    get() =
        choose(
            "شروع و پایان نباید یکی باشند.",
            "Start and end must be different.",
            "Başlangıç ve bitiş farklı olmalı.",
        )

internal val Words.quietScope
    get() =
        choose(
            "روی یادآوری‌های برنامه‌ریزی‌شدهٔ خاموشی و اعلان‌های جزئی تغییر برنامه برای این مکان اعمال می‌شود. مکان‌های دیگر، هشدارهای کلی تغییر برنامه و یادآوری آزمایشی تحت تأثیر نیستند. ساعت‌ها به وقت تهران است.",
            "Applies to scheduled outage reminders and detailed schedule-change notices for this home. Other homes, basic schedule-change alerts and test reminders are unaffected. Times use Tehran’s clock.",
            "Bu yerin planlı kesinti hatırlatıcılarına ve ayrıntılı program değişikliği bildirimlerine uygulanır. Diğer yerler, temel program değişikliği uyarıları ve test hatırlatıcıları etkilenmez. Saatler Tahran saatine göredir.",
        )

internal val Words.quietCollapsed
    get() = choose("بسته", "Collapsed", "Daraltıldı")

internal val Words.quietExpanded
    get() = choose("باز", "Expanded", "Genişletildi")

internal val Words.quietExpand
    get() = choose("باز کردن", "Expand", "Genişlet")

internal val Words.quietCollapse
    get() = choose("بستن", "Collapse", "Daralt")

internal val Words.pause8Hours
    get() = choose("توقف ۸ ساعته", "Pause 8h", "8 saat duraklat")

internal val Words.pause24Hours
    get() = choose("توقف ۲۴ ساعته", "Pause 24h", "24 saat duraklat")

internal val Words.resumeReminders
    get() = choose("از سرگیری", "Resume", "Devam et")

internal val Words.pausedUntil
    get() = choose("توقف تا {0}", "Paused until {0}", "{0} tarihine kadar duraklatıldı")

internal fun Words.pauseUntilLabel(until: Long): String =
    pausedUntil.replace("{0}", "${date(tehranDate(until))} ${time(until)}")

@Composable
internal fun QuietHours(
    w: Words,
    state: Household,
    index: Int,
    now: Long,
    update: (Household) -> Unit,
) {
    val place = state.places.getOrNull(index) ?: return
    var expanded by remember(index, place.billId) { mutableStateOf(false) }
    val quiet = place.quietWindow()
    val activePause = place.pausedUntil?.takeIf { it > now }
    val summary = quietHoursSummary(w, place, now)
    var startInput by
        remember(index, place.billId, place.quietStart, w.language) {
            mutableStateOf(w.quietClock(place.quietStart ?: DEFAULT_QUIET_START))
        }
    var endInput by
        remember(index, place.billId, place.quietEnd, w.language) {
            mutableStateOf(w.quietClock(place.quietEnd ?: DEFAULT_QUIET_END))
        }
    var error by remember(index, place.billId) { mutableStateOf<QuietTimeError?>(null) }

    Panel {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(onClickLabel = if (expanded) w.quietCollapse else w.quietExpand) {
                        expanded = !expanded
                    }
                    .semantics {
                        role = Role.Button
                        stateDescription = if (expanded) w.quietExpanded else w.quietCollapsed
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(w.quietHoursTitle, fontWeight = FontWeight.Bold)
                    Text(summary, color = colors.onSurfaceVariant, fontSize = 13.sp)
                }
                Text(
                    if (expanded) "▾" else "▸",
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            if (expanded) {
                HorizontalDivider(color = colors.outlineVariant)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                            value = quiet != null,
                            role = Role.Switch,
                        ) { on ->
                            error = null
                            if (on) {
                                update(
                                    state.withQuietHours(
                                        index,
                                        DEFAULT_QUIET_START,
                                        DEFAULT_QUIET_END,
                                    ),
                                )
                                startInput = w.quietClock(DEFAULT_QUIET_START)
                                endInput = w.quietClock(DEFAULT_QUIET_END)
                            } else {
                                update(state.withQuietHours(index, null, null))
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(w.quietHoursEnable, Modifier.weight(1f))
                        Switch(checked = quiet != null, onCheckedChange = null)
                    }
                    if (quiet != null) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = startInput,
                                onValueChange = {
                                    startInput = it
                                    error = null
                                },
                                modifier = Modifier.weight(1f),
                                label = { Text(w.quietFrom, fontSize = 12.sp) },
                                singleLine = true,
                                isError = error != null,
                            )
                            OutlinedTextField(
                                value = endInput,
                                onValueChange = {
                                    endInput = it
                                    error = null
                                },
                                modifier = Modifier.weight(1f),
                                label = { Text(w.quietTo, fontSize = 12.sp) },
                                singleLine = true,
                                isError = error != null,
                            )
                        }
                        val currentError = error
                        if (currentError != null) {
                            Text(
                                when (currentError) {
                                    QuietTimeError.INVALID -> w.quietInvalid
                                    QuietTimeError.SAME -> w.quietSame
                                },
                                color = colors.error,
                                fontSize = 12.sp,
                            )
                        }
                        Button(
                            onClick = {
                                val start = parseQuietTime(startInput)
                                val end = parseQuietTime(endInput)
                                error =
                                    when {
                                        start == null || end == null -> QuietTimeError.INVALID
                                        start == end -> QuietTimeError.SAME
                                        else -> null
                                    }
                                if (start != null && end != null && start != end) {
                                    update(state.withQuietHours(index, start, end))
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(w.quietApply)
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                    if (activePause != null) {
                        Text(
                            w.pauseUntilLabel(activePause),
                            color = colors.primary,
                            fontSize = 13.sp,
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                update(state.pauseReminders(index, now, PAUSE_SHORT_HOURS))
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(w.pause8Hours, fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                        OutlinedButton(
                            onClick = {
                                update(state.pauseReminders(index, now, PAUSE_LONG_HOURS))
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(w.pause24Hours, fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }
                    if (activePause != null) {
                        OutlinedButton(
                            onClick = { update(state.withPausedUntil(index, null)) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(w.resumeReminders)
                        }
                    }
                    Text(w.quietScope, color = colors.onSurfaceVariant, fontSize = 12.sp)
                }
            }
        }
    }
}

private enum class QuietTimeError {
    INVALID,
    SAME,
}
