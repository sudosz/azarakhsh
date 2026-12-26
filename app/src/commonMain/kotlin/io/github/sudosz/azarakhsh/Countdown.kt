package io.github.sudosz.azarakhsh

internal data class CountdownTiming(val target: Long, val remainingMs: Long)

internal fun Household.withCountdown(index: Int, enabled: Boolean): Household {
    if (index !in places.indices || places[index].showCountdown == enabled) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(showCountdown = enabled) else place
            },
    )
}

/**
 * Returns the scheduled outage start to count down to for [alert], or null when this household no
 * longer authoritatively plans that alert as an eligible reminder. The target always comes from the
 * matching planned [Reminder], never from alert or provider text.
 */
internal fun Household.countdownTarget(alert: Alert, now: Long): Long? {
    if (!notify || offline) return null
    val index = alert.id.substringBefore('-').toIntOrNull() ?: return null
    val place = places.getOrNull(index) ?: return null
    if (!place.showCountdown || place.feed.stale(now)) return null
    val reminder =
        place.scheduledReminders(alert.at).firstOrNull {
            it.at == alert.at && "$index-${it.id}" == alert.id
        } ?: return null
    return reminder.outage.start.takeIf { it > now }
}

internal fun countdownTiming(target: Long?, now: Long): CountdownTiming? =
    if (target == null || target <= now) null else CountdownTiming(target, target - now)

internal val Words.countdownTitle
    get() = choose("شمارش معکوس تا شروع", "Countdown to start", "Başlangıca geri sayım")

internal val Words.countdownNote
    get() =
        choose(
            "روی یادآوری‌های زمان‌بندی‌شدهٔ این خانه نمایش داده می‌شود و در شروع خاموشی پایان می‌یابد.",
            "Shown on this home’s scheduled reminders and ends at the outage start.",
            "Bu evin planlı hatırlatıcılarında gösterilir ve kesinti başlangıcında biter.",
        )
