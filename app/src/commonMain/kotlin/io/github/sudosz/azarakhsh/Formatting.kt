package io.github.sudosz.azarakhsh

import kotlinx.datetime.*

private val zone = TimeZone.of("Asia/Tehran")

internal fun Words.place(index: Int) =
    when (index) {
        0 -> home
        1 -> work
        else -> family
    }

internal fun Words.num(value: Any): String {
    val text = value.toString()
    if (language != Language.FA) return text
    return text.map { if (it in '0'..'9') "۰۱۲۳۴۵۶۷۸۹"[it - '0'] else it }.joinToString("")
}

internal fun Words.time(ms: Long): String {
    val local = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone)
    return num(
        local.hour.toString().padStart(2, '0') + ":" + local.minute.toString().padStart(2, '0'),
    )
}

internal fun Words.window(outage: Outage) =
    "\u2066${time(outage.start)}\u2069$to\u2066${time(outage.end)}\u2069"

internal fun Words.dayNumber(date: LocalDate) =
    num(if (language == Language.FA) jalali(date).day else date.dayOfMonth)

internal fun Words.date(date: LocalDate): String {
    val months =
        choose(
                "فروردین اردیبهشت خرداد تیر مرداد شهریور مهر آبان آذر دی بهمن اسفند",
                "Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec",
                "Oca Şub Mar Nis May Haz Tem Ağu Eyl Eki Kas Ara",
            )
            .split(" ")
    return if (language == Language.FA) jalali(date).run { num("$day ${months[month-1]} $year") }
    else "${date.dayOfMonth} ${months[date.monthNumber-1]} ${date.year}"
}

internal fun Words.weekday(d: LocalDate) =
    choose(
            "دوشنبه سه‌شنبه چهارشنبه پنجشنبه جمعه شنبه یکشنبه",
            "Mon Tue Wed Thu Fri Sat Sun",
            "Pzt Sal Çar Per Cum Cmt Paz",
        )
        .split(" ")[d.dayOfWeek.ordinal]
