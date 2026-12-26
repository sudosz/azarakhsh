package io.github.sudosz.azarakhsh

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class ReminderHealthStatus {
    UNSUPPORTED,
    OFF,
    PERMISSION,
    STALE,
    NO_TIMING,
    NONE_DUE,
    NEXT,
}

internal data class ReminderHealthInfo(
    val status: ReminderHealthStatus,
    val next: Reminder?,
    val stale: Boolean,
    val approximate: Boolean,
    val lastBackgroundSync: Long?,
    val feedUsable: Boolean,
    val offsetsUsable: Boolean,
    val timingUsable: Boolean,
    val manual: Boolean = false,
    val manualRemindersOff: Boolean = false,
)

private val Words.notificationsOff
    get() = choose("اعلان‌ها خاموش‌اند.", "Notifications are off.", "Bildirimler kapalı.")

private val Words.noReminderTimes
    get() =
        choose(
            "زمانی برای یادآوری این مکان انتخاب نشده.",
            "No reminder times selected for this home.",
            "Bu yer için hatırlatma zamanı seçilmedi.",
        )

private val Words.noUpcoming
    get() =
        choose(
            "یادآوری بعدی وجود ندارد.",
            "No upcoming reminder.",
            "Yaklaşan hatırlatma yok.",
        )

private val Words.noUpcomingSaved
    get() =
        choose(
            "در برنامهٔ ذخیره‌شده یادآوری بعدی وجود ندارد.",
            "No upcoming reminder in the saved schedule.",
            "Kayıtlı programda yaklaşan hatırlatma yok.",
        )

private val Words.nextPlannedReminder
    get() =
        choose(
            "یادآوری برنامه‌ریزی‌شدهٔ بعدی",
            "Next planned reminder",
            "Sonraki planlı hatırlatma",
        )

private val Words.savedNextReminder
    get() =
        choose(
            "یادآوری بعدی در برنامهٔ ذخیره‌شده",
            "Next reminder in saved schedule",
            "Kayıtlı programdaki sonraki hatırlatma",
        )

private val Words.approximateShort
    get() = choose("تقریبی", "Approximate", "Yaklaşık")

/** Resolves the visible reminder state for [index] from the real [Household] and planning path. */
internal fun reminderHealth(
    platform: Platform,
    state: Household,
    index: Int,
    now: Long,
): ReminderHealthInfo? {
    val place = state.places.getOrNull(index) ?: return null
    val manual = place.useManual
    val selected = place.effectiveFeed(now)
    val schedule = selected.schedule
    val feedUsable =
        if (manual) {
            schedule != null && schedule.from < schedule.until && schedule.isValid()
        } else {
            schedule != null &&
                schedule.from < schedule.until &&
                selected.status != SyncStatus.UNKNOWN &&
                selected.status != SyncStatus.REVOKED
        }
    val offsetsUsable = place.offsets.any { it >= 0 }
    val timingUsable = offsetsUsable || place.remindAtEnd || place.eveningBriefing
    val manualRemindersOff = manual && !place.manualReminders
    val next =
        if (feedUsable && timingUsable && !manualRemindersOff) {
            place.scheduledAlerts(now).firstOrNull()
        } else {
            null
        }
    val stale = if (manual) false else state.offline || selected.stale(now)
    val status =
        when {
            !platform.notificationsSupported -> ReminderHealthStatus.UNSUPPORTED
            !state.notify -> ReminderHealthStatus.OFF
            !platform.enabled() -> ReminderHealthStatus.PERMISSION
            !feedUsable || !timingUsable || manualRemindersOff -> ReminderHealthStatus.NO_TIMING
            stale -> ReminderHealthStatus.STALE
            next == null -> ReminderHealthStatus.NONE_DUE
            else -> ReminderHealthStatus.NEXT
        }
    return ReminderHealthInfo(
        status = status,
        next = next,
        stale = stale,
        approximate = platform.approximate,
        lastBackgroundSync = if (manual) null else place.lastBackgroundSync,
        feedUsable = feedUsable,
        offsetsUsable = offsetsUsable,
        timingUsable = timingUsable,
        manual = manual,
        manualRemindersOff = manualRemindersOff,
    )
}

internal fun reminderHealthLines(w: Words, info: ReminderHealthInfo): List<String> {
    val lines = mutableListOf<String>()

    fun nextLine(saved: Boolean) {
        val reminder = info.next ?: return
        val label = if (saved) w.savedNextReminder else w.nextPlannedReminder
        val time = "${w.date(tehranDate(reminder.at))} ${w.time(reminder.at)}"
        val approximate = if (info.approximate) " · ${w.approximateShort}" else ""
        lines += "$label · $time$approximate"
    }

    when (info.status) {
        ReminderHealthStatus.UNSUPPORTED -> lines += w.unsupported
        ReminderHealthStatus.OFF -> lines += w.disabled
        ReminderHealthStatus.PERMISSION -> {
            lines += w.notificationsOff
            if (info.next != null) {
                nextLine(saved = info.stale)
                if (info.stale) lines += w.stale
            } else if (!info.feedUsable) {
                lines += w.noSchedule
            } else if (info.manualRemindersOff) {
                lines += w.manualRemindersOff
            } else if (!info.timingUsable) {
                lines += w.noReminderTimes
            } else if (info.stale) {
                lines += w.noUpcomingSaved
                lines += w.stale
            } else {
                lines += w.noUpcoming
            }
        }
        ReminderHealthStatus.STALE -> {
            lines += w.stale
            if (info.next != null) nextLine(saved = true)
            else if (info.feedUsable && info.timingUsable) lines += w.noUpcomingSaved
        }
        ReminderHealthStatus.NO_TIMING -> {
            lines +=
                when {
                    !info.feedUsable -> w.noSchedule
                    info.manualRemindersOff -> w.manualRemindersOff
                    else -> w.noReminderTimes
                }
        }
        ReminderHealthStatus.NONE_DUE -> lines += w.noUpcoming
        ReminderHealthStatus.NEXT -> nextLine(saved = false)
    }
    if (info.manual) {
        lines += w.manualTitle
    } else {
        info.lastBackgroundSync?.let { at ->
            lines += "${w.backgroundSync} · ${w.date(tehranDate(at))} ${w.time(at)}"
        }
    }
    return lines
}

@Composable
internal fun ReminderHealth(
    w: Words,
    platform: Platform,
    state: Household,
    index: Int,
    now: Long,
) {
    val info = reminderHealth(platform, state, index, now) ?: return
    val lines = reminderHealthLines(w, info)
    if (lines.isEmpty()) return
    Panel {
        Column(
            Modifier.fillMaxWidth().padding(16.dp, 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            lines.forEachIndexed { i, line ->
                Text(
                    line,
                    fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal,
                    color = if (i == 0) colors.onSurface else colors.onSurfaceVariant,
                    fontSize = if (i == 0) 14.sp else 13.sp,
                )
            }
        }
    }
}
