package io.github.sudosz.azarakhsh

internal const val BATTERY_HINT_THRESHOLD = 40

internal data class BatteryReading(val percent: Int?, val charging: Boolean)

internal fun Household.withBatteryHint(index: Int, enabled: Boolean): Household {
    if (index !in places.indices || places[index].batteryHint == enabled) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(batteryHint = enabled) else place
            },
    )
}

private fun Household.canShowBatteryHint(alert: Alert, now: Long): Boolean {
    if (demo || !notify || offline) return false
    val index = alert.id.substringBefore('-').toIntOrNull() ?: return false
    val place = places.getOrNull(index) ?: return false
    if (!place.batteryHint || place.selectedIssue != null || place.selectedFeedStale(now)) {
        return false
    }
    val reminder =
        place.scheduledReminders(alert.at).firstOrNull {
            it.at == alert.at && it.kind == ReminderKind.START && "$index-${it.id}" == alert.id
        } ?: return false
    return reminder.at < reminder.outage.start && reminder.outage.start > now
}

/**
 * Builds an optional charging hint for an existing eligible pre-start reminder. [read] is called at
 * most once, only after opt-in and delivery eligibility are confirmed, and its result is used
 * transiently without storage or logging. The hint is omitted when the battery is unavailable,
 * charging, or at least [BATTERY_HINT_THRESHOLD] percent.
 */
internal fun Household.batteryPreparationHint(
    alert: Alert,
    now: Long,
    read: () -> BatteryReading?,
): String? {
    if (!canShowBatteryHint(alert, now)) return null
    val reading = read() ?: return null
    val percent = reading.percent ?: return null
    if (reading.charging || percent !in 0 until BATTERY_HINT_THRESHOLD) return null
    return Words(language).batteryHintBody
}

internal val Words.batteryHintTitle
    get() = choose("نکتهٔ آماده‌سازی باتری", "Battery preparation hint", "Pil hazırlığı ipucu")

internal val Words.batteryHintNote
    get() =
        choose(
            "روی این دستگاه اندروید، اگر باتری زیر ۴۰٪ و در حال شارژ نباشد، به یادآوری‌های پیش از خاموشی توصیهٔ شارژ اضافه می‌کند. فقط هنگام نمایش خوانده می‌شود؛ هشدار اضافه‌ای نمی‌سازد.",
            "Adds a charge reminder to pre-outage alerts when this Android device is under 40% and not charging. Read only at delivery; no extra alarms.",
            "Bu Android cihazda pil %40'ın altında ve şarjda değilse kesinti öncesi hatırlatıcılara şarj uyarısı ekler. Yalnızca gösterim anında okunur; ek alarm oluşturmaz.",
        )

internal val Words.batteryHintBody
    get() =
        choose(
            "باتری زیر ۴۰٪ و در حال شارژ نیست. پیش از خاموشی شارژ کنید.",
            "Battery under 40% and not charging. Charge before the outage.",
            "Pil %40'ın altında ve şarjda değil. Kesintiden önce şarj edin.",
        )
