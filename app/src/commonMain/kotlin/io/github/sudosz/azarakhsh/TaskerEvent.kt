package io.github.sudosz.azarakhsh

internal const val TASKER_EVENT_PACKAGE = "net.dinglisch.android.taskerm"
internal const val TASKER_EVENT_ACTION = "io.github.sudosz.azarakhsh.action.TASKER_REMINDER"
internal const val TASKER_EVENT_MAX_LATENESS_MS = 5 * 60_000L

/** Delivery source; only a normal scheduled reminder notification may emit a Tasker event. */
internal enum class TaskerPostSource {
    SCHEDULED_REMINDER,
    SNOOZE,
    TEST,
}

/** Selected notification channel state; only an allowed channel may emit a Tasker event. */
internal enum class TaskerChannelStatus {
    ALLOWED,
    DENIED,
    UNKNOWN,
}

/** Maps Android channel importance (0 none, 1..5 visible) and treats absent/unknown as unknown. */
internal fun taskerChannelStatus(importance: Int?): TaskerChannelStatus =
    when {
        importance == 0 -> TaskerChannelStatus.DENIED
        importance != null && importance in 1..5 -> TaskerChannelStatus.ALLOWED
        else -> TaskerChannelStatus.UNKNOWN
    }

/** Separate per-home opt-in; available only for connected, non-demo, online homes. */
internal fun Household.withTaskerEvent(index: Int, enabled: Boolean): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (place.taskerEvent == enabled) return this
    if (enabled && (demo || offline || place.account == null || place.useManual)) return this
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) p.copy(taskerEvent = enabled) else p
            },
    )
}

/**
 * Production eligibility for the local Tasker event. It never consults alert text: it requires an
 * actual posted notification from a normal scheduled pre-start reminder of an opted-in connected
 * home, with fresh online data and no mute, quiet hours, pause, past start, test, snooze,
 * briefing/end or duplicate window.
 */
internal fun Household.canSendTaskerEvent(
    alert: Alert,
    now: Long,
    source: TaskerPostSource = TaskerPostSource.SCHEDULED_REMINDER,
    posted: Boolean = true,
    channelStatus: TaskerChannelStatus = TaskerChannelStatus.ALLOWED,
): Boolean {
    if (
        !posted ||
            source != TaskerPostSource.SCHEDULED_REMINDER ||
            channelStatus != TaskerChannelStatus.ALLOWED
    ) {
        return false
    }
    if (now < alert.at || now - alert.at >= TASKER_EVENT_MAX_LATENESS_MS) return false
    if (demo || offline || !notify) return false
    val index = alert.id.substringBefore('-').toIntOrNull() ?: return false
    val place = places.getOrNull(index) ?: return false
    if (place.account == null || place.useManual || !place.taskerEvent) return false
    if (place.issue != null || place.feed.stale(now)) return false
    if (!place.reminderAllowed(now)) return false
    val reminders = place.scheduledReminders(alert.at)
    val reminder =
        reminders.firstOrNull { it.at == alert.at && "$index-${it.id}" == alert.id } ?: return false
    if (!place.reminderAllowed(reminder.at)) return false
    if (reminder.kind != ReminderKind.START) return false
    if (reminder.minutes <= 0 || reminder.at >= reminder.outage.start) return false
    if (reminder.outage.start <= now) return false
    val canonical =
        reminders
            .asSequence()
            .filter {
                it.kind == ReminderKind.START &&
                    it.at == reminder.at &&
                    it.outage.start == reminder.outage.start &&
                    it.outage.end == reminder.outage.end &&
                    it.minutes == reminder.minutes
            }
            .minWithOrNull(compareBy<Reminder> { it.outage.id }.thenBy { it.id })
    return canonical?.id == reminder.id
}

/** Routes the fixed event through a platform sender only after all eligibility checks pass. */
internal fun Platform.routeTaskerEvent(
    state: Household,
    alert: Alert,
    now: Long,
    source: TaskerPostSource,
    posted: Boolean,
    channelStatus: TaskerChannelStatus = TaskerChannelStatus.ALLOWED,
): Boolean {
    if (!taskerEventSupported) return false
    if (!state.canSendTaskerEvent(alert, now, source, posted, channelStatus)) return false
    return runCatching { sendTaskerEvent() }.getOrDefault(false)
}

internal val Words.taskerEventTitle
    get() =
        choose(
            "رویداد Intent Received برای Tasker",
            "Tasker Intent Received event",
            "Tasker Intent Received olayı",
        )

internal val Words.taskerEventNote
    get() =
        choose(
            "اختیاری برای خانه‌های متصل Android. با بهترین تلاش: فقط پس از ثبت اعلان یک یادآوری زمان‌بندی‌شدهٔ واجد شرایط پیش از شروع، یک Intent Received فرستاده می‌شود — نه نشانهٔ نمایش اعلان. زمان‌بندی افشا می‌شود: لحظهٔ ثبت اعلان است، نه یک زمان‌بندی جداگانه. گیرنده: \u2066$TASKER_EVENT_PACKAGE\u2069 · کنش: \u2066$TASKER_EVENT_ACTION\u2069. باید در Tasker یک رویداد Intent Received برای همین کنش پیکربندی کنید؛ این برنامه Tasker را پیکربندی یا تغییر نمی‌دهد، فرمانی نمی‌فرستد و دریافت را تضمین نمی‌کند.",
            "Optional for connected Android homes. Best effort: only after an eligible scheduled pre-start reminder notification is submitted does the app send an Intent Received broadcast — not proof the notification was displayed. Timing is disclosed: it follows notification submission, not a separate schedule. Recipient: \u2066$TASKER_EVENT_PACKAGE\u2069 · Action: \u2066$TASKER_EVENT_ACTION\u2069. You must configure Tasker with an Intent Received event for this exact action; the app does not configure or change Tasker, send commands, or guarantee receipt.",
            "Bağlı Android evleri için isteğe bağlıdır. En iyi çaba: yalnızca uygun, başlangıç öncesi planlı bir hatırlatıcı bildirimi gönderime sunulduktan sonra bir Intent Received yayını gönderilir — bildirimin gösterildiğinin kanıtı değildir. Zamanlama açıktır: ayrı bir program değil, bildirim gönderimidir. Alıcı: \u2066$TASKER_EVENT_PACKAGE\u2069 · Eylem: \u2066$TASKER_EVENT_ACTION\u2069. Bu tam eylem için Tasker'da bir Intent Received olayı yapılandırmalısınız; uygulama Tasker'ı yapılandırmaz veya değiştirmez, komut göndermez ve alınmasını garanti etmez.",
        )
