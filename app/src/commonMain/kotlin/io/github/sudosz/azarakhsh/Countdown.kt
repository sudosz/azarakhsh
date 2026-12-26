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

internal fun Household.withWindowCountdown(index: Int, enabled: Boolean): Household {
    if (index !in places.indices || places[index].showWindowCountdown == enabled) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(showWindowCountdown = enabled) else place
            },
    )
}

/**
 * Returns the countdown target for [alert], or null when this household no longer authoritatively
 * plans that alert as an eligible reminder. Pre-start reminders may count down to the outage start
 * when [Place.showCountdown] is enabled; at-start (offset 0) reminders may separately count down to
 * the scheduled outage end while inside a fresh window when [Place.showWindowCountdown] is enabled.
 * Targets always come from the matching planned [Reminder], never from alert or provider text.
 */
internal fun Household.countdownTarget(alert: Alert, now: Long): Long? =
    startCountdownTarget(alert, now) ?: windowCountdownTarget(alert, now)

private fun Household.startCountdownTarget(alert: Alert, now: Long): Long? {
    if (!notify || offline) return null
    val index = alert.id.substringBefore('-').toIntOrNull() ?: return null
    val place = places.getOrNull(index) ?: return null
    if (!place.showCountdown || place.selectedFeedStale(now)) return null
    val reminder =
        place.scheduledReminders(alert.at).firstOrNull {
            it.at == alert.at && "$index-${it.id}" == alert.id
        } ?: return null
    return reminder.outage.start.takeIf { it > now }
}

/**
 * Returns the scheduled outage end for an authoritative, fresh at-start reminder while [now] is in
 * its scheduled window [start, end), or null otherwise. Demo/test, missing 0-offset, revised,
 * stale/expired, issue-bearing, muted, quiet, paused, end and briefing alerts are excluded without
 * consulting alert text. The countdown ends at the scheduled end and never proves outage state.
 */
internal fun Household.windowCountdownTarget(alert: Alert, now: Long): Long? {
    if (demo || !notify || offline) return null
    val index = alert.id.substringBefore('-').toIntOrNull() ?: return null
    val place = places.getOrNull(index) ?: return null
    if (!place.showWindowCountdown || place.selectedIssue != null || place.selectedFeedStale(now)) {
        return null
    }
    val reminder =
        place.scheduledReminders(alert.at).firstOrNull {
            it.at == alert.at && "$index-${it.id}" == alert.id
        } ?: return null
    if (reminder.kind != ReminderKind.START || reminder.minutes != 0) return null
    val outage = reminder.outage
    if (reminder.at != outage.start || alert.at != outage.start) return null
    if (now < outage.start || now >= outage.end) return null
    return outage.end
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

internal val Words.windowCountdownTitle
    get() =
        choose(
            "شمارش معکوس تا پایان زمان‌بندی‌شده",
            "Countdown to scheduled end",
            "Planlanan bitişe geri sayım",
        )

internal val Words.windowCountdownNote
    get() =
        choose(
                "فعال‌سازی جداگانه. فقط روی یادآوری‌های «در شروع خاموشی» کار می‌کند؛ در زمان‌های یادآوری {0} (شروع خاموشی) را اضافه کنید. در طول بازهٔ زمان‌بندی‌شده تا پایان برنامه‌ریزی‌شده می‌شمارد و هرگز شروع خاموشی یا بازگشت برق را تأیید نمی‌کند.",
                "Separate opt-in. Works only on at-start reminders: add {0} (at outage start) under reminder times. During the scheduled window it counts down to the scheduled end and never confirms the outage started or power was restored.",
                "Ayrı isteğe bağlıdır. Yalnızca başlangıç anı hatırlatıcılarında çalışır: hatırlatma sürelerine {0} (kesinti başlangıcı) ekleyin. Planlanan aralık boyunca planlanan bitişe geri sayar ve kesintinin başladığını veya elektriğin geri geldiğini asla onaylamaz.",
            )
            .replace("{0}", num(0))

internal val Words.windowCountdownNeedsZero
    get() =
        choose(
                "یادآوری «در شروع خاموشی» تنظیم نشده است. برای استفاده از این شمارش معکوس، در زمان‌های یادآوری {0} (شروع خاموشی) را اضافه کنید.",
                "No at-start reminder is set. Add {0} (at outage start) under reminder times to use this countdown.",
                "Başlangıç anı hatırlatıcısı ayarlı değil. Bu geri sayımı kullanmak için hatırlatma sürelerine {0} (kesinti başlangıcı) ekleyin.",
            )
            .replace("{0}", num(0))
