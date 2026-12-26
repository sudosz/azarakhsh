package io.github.sudosz.azarakhsh

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Outcome of a user-initiated system document export. */
enum class CalendarExportResult {
    SAVED,
    CANCELLED,
    FAILED,
}

internal const val CALENDAR_FILE_NAME = "azarakhsh-outages.ics"
internal const val ICS_MAX_LINE_OCTETS = 75

internal data class CalendarSnapshot(val fileName: String, val content: String)

internal data class UpcomingOutageWindow(val start: Long, val end: Long)

/**
 * Selects the fresh, valid, formattable upcoming or currently active windows for one home from the
 * latest schedule, collapsing duplicate time ranges and sorting by start then end. Shared by
 * calendar export and family text sharing so both use the same eligibility rules.
 */
internal fun Household.upcomingOutageWindows(
    placeIndex: Int,
    now: Long,
): List<UpcomingOutageWindow>? {
    val place = places.getOrNull(placeIndex) ?: return null
    val manual = place.useManual
    if (!manual && (offline || place.issue != null)) return null
    val selected = place.effectiveFeed(now)
    if (!manual && selected.stale(now)) return null
    val schedule = selected.schedule ?: return null
    if (!schedule.isValid()) return null

    val seen = HashSet<Pair<Long, Long>>()
    val windows = ArrayList<UpcomingOutageWindow>()
    for (outage in schedule.outages) {
        if (outage.end <= now) continue
        if (!outage.hasValidWindow() || outage.start < schedule.from || outage.end > schedule.until)
            continue
        if (!seen.add(outage.start to outage.end)) continue
        if (formatIcsUtc(outage.start) == null || formatIcsUtc(outage.end) == null) return null
        windows += UpcomingOutageWindow(outage.start, outage.end)
    }
    if (windows.isEmpty()) return null
    windows.sortWith(compareBy<UpcomingOutageWindow> { it.start }.thenBy { it.end })
    return windows
}

private data class CalendarWindow(
    val start: Long,
    val end: Long,
    val startStamp: String,
    val endStamp: String,
)

/**
 * Builds a one-time RFC 5545 calendar snapshot for one selected home. Only a fresh, valid schedule
 * with upcoming or currently active windows is accepted; duplicates collapse by time range and
 * private identifiers never enter the file, filenames or event UIDs.
 */
internal fun Household.calendarSnapshot(placeIndex: Int, now: Long): CalendarSnapshot? {
    val stamp = formatIcsUtc(now) ?: return null
    val selected = upcomingOutageWindows(placeIndex, now) ?: return null
    val windows = ArrayList<CalendarWindow>()
    for (window in selected) {
        val startStamp = formatIcsUtc(window.start) ?: return null
        val endStamp = formatIcsUtc(window.end) ?: return null
        windows += CalendarWindow(window.start, window.end, startStamp, endStamp)
    }

    val words = Words(language)
    val manual = places.getOrNull(placeIndex)?.useManual == true
    val summary = escapeIcsText(words.calendarEventSummary(demo, manual))
    val description = escapeIcsText(words.calendarEventDescription(demo, manual))
    val lines = ArrayList<String>()
    lines += "BEGIN:VCALENDAR"
    lines += "VERSION:2.0"
    lines += "PRODID:-//Azarakhsh//Outage Snapshot//EN"
    lines += "CALSCALE:GREGORIAN"
    lines += "METHOD:PUBLISH"
    for (window in windows) {
        lines += "BEGIN:VEVENT"
        lines += "UID:azarakhsh-${window.start}-${window.end}@azarakhsh.invalid"
        lines += "DTSTAMP:$stamp"
        lines += "DTSTART:${window.startStamp}"
        lines += "DTEND:${window.endStamp}"
        lines += "SUMMARY:$summary"
        lines += "DESCRIPTION:$description"
        lines += "TRANSP:TRANSPARENT"
        lines += "END:VEVENT"
    }
    lines += "END:VCALENDAR"
    val content = lines.joinToString(separator = "\r\n", postfix = "\r\n") { foldIcsLine(it) }
    return CalendarSnapshot(CALENDAR_FILE_NAME, content)
}

/** Formats epoch milliseconds as an RFC 5545 UTC DATE-TIME value, or null outside year 0..9999. */
internal fun formatIcsUtc(epochMillis: Long): String? {
    val local =
        runCatching {
            Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.UTC)
        }
            .getOrNull() ?: return null
    if (local.year !in 0..9999) return null
    return buildString(16) {
        append(local.year.toString().padStart(4, '0'))
        append(local.monthNumber.toString().padStart(2, '0'))
        append(local.dayOfMonth.toString().padStart(2, '0'))
        append('T')
        append(local.hour.toString().padStart(2, '0'))
        append(local.minute.toString().padStart(2, '0'))
        append(local.second.toString().padStart(2, '0'))
        append('Z')
    }
}

/** Escapes an RFC 5545 TEXT value and removes invalid control characters. */
internal fun escapeIcsText(value: String): String =
    buildString(value.length) {
        var index = 0
        while (index < value.length) {
            when (val c = value[index]) {
                '\\' -> append("\\\\")
                ';' -> append("\\;")
                ',' -> append("\\,")
                '\r' -> {
                    if (index + 1 < value.length && value[index + 1] == '\n') index++
                    append("\\n")
                }
                '\n' -> append("\\n")
                else ->
                    if (c == '\u0000' || (c < ' ' && c != '\t') || c == '\u007f') {
                        // RFC 5545 TEXT has no raw control characters; skip them.
                    } else {
                        append(c)
                    }
            }
            index++
        }
    }

/**
 * Folds one logical RFC 5545 content line to at most [ICS_MAX_LINE_OCTETS] UTF-8 bytes per physical
 * line. Continuation lines begin with one space (74 content octets) and multi-byte code points are
 * never split.
 */
internal fun foldIcsLine(line: String): String {
    val folded = StringBuilder(line.length + 16)
    var index = 0
    var used = 0
    var limit = ICS_MAX_LINE_OCTETS
    while (index < line.length) {
        val current = line[index].code
        val paired =
            current in 0xD800..0xDBFF &&
                index + 1 < line.length &&
                line[index + 1].code in 0xDC00..0xDFFF
        val chars = if (paired) 2 else 1
        val codePoint =
            if (paired) {
                0x10000 + ((current - 0xD800) shl 10) + (line[index + 1].code - 0xDC00)
            } else {
                current
            }
        val octets =
            when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
        if (used + octets > limit) {
            folded.append("\r\n ")
            used = 0
            limit = ICS_MAX_LINE_OCTETS - 1
        }
        folded.append(line, index, index + chars)
        index += chars
        used += octets
    }
    return folded.toString()
}

internal fun Words.calendarEventSummary(isDemo: Boolean, manual: Boolean = false): String {
    val base =
        if (manual) {
            choose(
                "خاموشی برنامهٔ دستی",
                "Manual schedule outage",
                "Elle girilen program kesintisi",
            )
        } else {
            choose(
                "خاموشی برنامه‌ریزی‌شدهٔ برق",
                "Scheduled power outage",
                "Planlı elektrik kesintisi",
            )
        }
    return if (isDemo) "$sample · $base" else base
}

internal fun Words.calendarEventDescription(isDemo: Boolean, manual: Boolean = false): String {
    val base =
        if (manual) {
            choose(
                "پنجرهٔ خاموشی زمان‌بندی‌شده از برنامهٔ دستی این مکان. نسخهٔ لحظه‌ای، نه همگام‌سازی تقویم؛ با تغییر برنامهٔ دستی به‌روز نمی‌شود.",
                "Planned outage window from this home’s manual schedule. One-time snapshot, not calendar sync; it won’t update when the manual schedule changes.",
                "Bu evin elle girilen programından planlı kesinti aralığı. Tek seferlik anlık görüntü, takvim eşitlemesi değil; elle girilen program değişince güncellenmez.",
            )
        } else {
            choose(
                "پنجرهٔ خاموشی زمان‌بندی‌شده از آخرین برنامهٔ تازه. نسخهٔ لحظه‌ای، نه همگام‌سازی تقویم؛ با تغییر برنامه به‌روز نمی‌شود.",
                "Planned outage window from the last fresh schedule. One-time snapshot, not calendar sync; it won’t update when the schedule changes.",
                "Son güncel programdan planlı kesinti aralığı. Tek seferlik anlık görüntü, takvim eşitlemesi değil; program değişince güncellenmez.",
            )
        }
    return if (isDemo) "$sample · $base" else base
}

internal val Words.calendarExportManualNote
    get() =
        choose(
            "فقط خاموشی‌های برنامهٔ دستی این مکان را به‌صورت یک نسخهٔ لحظه‌ای .ics می‌سازد؛ همگام‌سازی تقویم نیست و با تغییر برنامه به‌روز نمی‌شود. پرونده فقط زمان‌های عمومی خاموشی را دارد: بدون نام مکان، شناسهٔ قبض، توکن یا حساب.",
            "Creates a one-time .ics snapshot of this home’s manual schedule outages; it is not calendar sync and won’t update when the manual schedule changes. The file contains only generic outage times—no home name, bill ID, token or account.",
            "Bu evin elle girilen programındaki kesintilerden tek seferlik bir .ics anlık görüntüsü oluşturur; takvim eşitlemesi değildir ve elle girilen program değişince güncellenmez. Dosya yalnızca genel kesinti saatlerini içerir: ev adı, fatura no., belirteç veya hesap içermez.",
        )

internal val Words.calendarExportTitle
    get() =
        choose(
            "خروجی تقویم · {0}",
            "Calendar export · {0}",
            "Takvim dışa aktarma · {0}",
        )

internal val Words.calendarExportAction
    get() = choose("خروجی .ics", "Export .ics", ".ics dışa aktar")

internal val Words.calendarExportNote
    get() =
        choose(
            "فقط خاموشی‌های تازه و پیش‌روی این مکان را به‌صورت یک نسخهٔ لحظه‌ای .ics می‌سازد؛ همگام‌سازی تقویم نیست و با تغییر برنامه به‌روز نمی‌شود. پرونده فقط زمان‌های عمومی خاموشی را دارد: بدون نام مکان، شناسهٔ قبض، توکن یا حساب.",
            "Creates a one-time .ics snapshot of this home’s fresh upcoming outages; it is not calendar sync and won’t update when the schedule changes. The file contains only generic outage times—no home name, bill ID, token or account.",
            "Bu evin yalnızca güncel ve yaklaşan kesintilerinden tek seferlik bir .ics anlık görüntüsü oluşturur; takvim eşitlemesi değildir ve program değişince güncellenmez. Dosya yalnızca genel kesinti saatlerini içerir: ev adı, fatura no., belirteç veya hesap içermez.",
        )

internal val Words.calendarExportUnavailable
    get() =
        choose(
            "برنامهٔ تازه با خاموشی پیش‌رو لازم است.",
            "Needs a fresh schedule with upcoming outages.",
            "Yaklaşan kesintileri olan güncel bir program gerekli.",
        )

internal val Words.calendarExportSaved
    get() = choose("فایل تقویم ذخیره شد.", "Calendar file saved.", "Takvim dosyası kaydedildi.")

internal val Words.calendarExportCancelled
    get() = choose("خروجی لغو شد.", "Export canceled.", "Dışa aktarma iptal edildi.")

internal val Words.calendarExportFailed
    get() =
        choose(
            "فایل تقویم ذخیره نشد.",
            "Couldn’t save the calendar file.",
            "Takvim dosyası kaydedilemedi.",
        )
