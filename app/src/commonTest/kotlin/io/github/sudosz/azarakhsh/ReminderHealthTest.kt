package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate

class ReminderHealthTest {
    private class FakePlatform(
        private val allowed: Boolean = true,
        override val notificationsSupported: Boolean = true,
        override val approximate: Boolean = false,
    ) : Platform {
        override fun enabled() = allowed

        override fun read(): String? = null

        override fun save(value: String) = Unit

        override fun schedule(alerts: List<Alert>) = Unit

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private val day = dayStart(LocalDate(2026, 7, 11))
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val now = day + 11 * HOUR + 25 * MINUTE
    private val outage = Outage("home", day + 14 * HOUR, day + 16 * HOUR)
    private val schedule = Schedule(1, day + 11 * HOUR, day, nextDay, listOf(outage))
    private val fresh = Place(Feed(schedule, SyncStatus.FRESH), offsets = setOf(30, 5))

    private fun household(
        place: Place = fresh,
        notify: Boolean = true,
        demo: Boolean = false,
        offline: Boolean = false,
        language: Language = Language.EN,
    ) =
        Household(
            language = language,
            places = listOf(place),
            demo = demo,
            offline = offline,
            notify = notify,
        )

    private fun render(
        state: Household = household(),
        platform: Platform = FakePlatform(),
        w: Words = Words(Language.EN),
        index: Int = 0,
        at: Long = now,
    ): List<String> = reminderHealthLines(w, reminderHealth(platform, state, index, at)!!)

    @Test
    fun nextReminderUsesPlanningPathTehranDateAndSelectedHome() {
        val info = reminderHealth(FakePlatform(), household(), 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, info.status)
        assertEquals(day + 13 * HOUR + 30 * MINUTE, info.next?.at)
        assertEquals(30, info.next?.minutes)
        assertEquals(listOf("Next planned reminder · 11 Jul 2026 13:30"), render())

        val secondOutage = Outage("work", nextDay + 10 * HOUR, nextDay + 12 * HOUR)
        val secondSchedule = Schedule(1, day + 11 * HOUR, day, nextDay + DAY, listOf(secondOutage))
        val second = Place(Feed(secondSchedule, SyncStatus.FRESH), offsets = setOf(60, 0))
        val homes = household().copy(places = listOf(fresh, second))

        assertEquals(listOf("Next planned reminder · 11 Jul 2026 13:30"), render(homes))
        assertEquals(
            listOf("Next planned reminder · 12 Jul 2026 09:00"),
            render(homes, index = 1),
        )
    }

    @Test
    fun crossesMidnightAndIncludesZeroOffsetReminder() {
        val nightOutage = Outage("night", nextDay + 15 * MINUTE, nextDay + 2 * HOUR + 15 * MINUTE)
        val nightSchedule =
            Schedule(1, nextDay - 30 * MINUTE, day, nextDay + DAY, listOf(nightOutage))
        val nightPlace = Place(Feed(nightSchedule, SyncStatus.FRESH), offsets = setOf(60, 30, 0))
        val late = nextDay - 30 * MINUTE

        val info = reminderHealth(FakePlatform(), household(place = nightPlace), 0, late)!!
        assertEquals(ReminderHealthStatus.NEXT, info.status)
        assertEquals(nextDay - 15 * MINUTE, info.next?.at)
        assertEquals(30, info.next?.minutes)
        assertEquals(LocalDate(2026, 7, 11), tehranDate(info.next!!.at))
        assertEquals(
            listOf("Next planned reminder · 11 Jul 2026 23:45"),
            render(household(place = nightPlace), at = late),
        )

        val zero = Place(Feed(schedule, SyncStatus.FRESH), offsets = setOf(0))
        assertEquals(
            listOf("Next planned reminder · 11 Jul 2026 14:00"),
            render(household(place = zero)),
        )
    }

    @Test
    fun offUnsupportedAndPermissionStatesAreDistinct() {
        val off = reminderHealth(FakePlatform(allowed = false), household(notify = false), 0, now)!!
        assertEquals(ReminderHealthStatus.OFF, off.status)
        assertEquals(listOf("Reminders are off."), render(household(notify = false)))

        val unsupported = FakePlatform(allowed = false, notificationsSupported = false)
        val unsupportedInfo = reminderHealth(unsupported, household(), 0, now)!!
        assertEquals(ReminderHealthStatus.UNSUPPORTED, unsupportedInfo.status)
        assertEquals(
            listOf("This desktop has no system tray for reminders."),
            render(household(), platform = unsupported),
        )

        val blocked = FakePlatform(allowed = false)
        val permissionInfo = reminderHealth(blocked, household(), 0, now)!!
        assertEquals(ReminderHealthStatus.PERMISSION, permissionInfo.status)
        assertEquals(
            listOf("Notifications are off.", "Next planned reminder · 11 Jul 2026 13:30"),
            render(household(), platform = blocked),
        )

        val staleBlocked = household(place = fresh.copy(feed = Feed(schedule, SyncStatus.STALE)))
        assertEquals(
            listOf(
                "Notifications are off.",
                "Next reminder in saved schedule · 11 Jul 2026 13:30",
                "Out of date",
            ),
            render(staleBlocked, platform = blocked),
        )
    }

    @Test
    fun staleStatesUseSavedScheduleAndDoNotClaimFreshness() {
        val stale = fresh.copy(feed = Feed(schedule, SyncStatus.STALE))
        val info = reminderHealth(FakePlatform(), household(place = stale), 0, now)!!
        assertEquals(ReminderHealthStatus.STALE, info.status)
        assertTrue(info.stale)
        assertEquals(day + 13 * HOUR + 30 * MINUTE, info.next?.at)
        assertEquals(
            listOf("Out of date", "Next reminder in saved schedule · 11 Jul 2026 13:30"),
            render(household(place = stale)),
        )

        val offline = household(place = fresh, demo = true, offline = true)
        assertEquals(
            ReminderHealthStatus.STALE,
            reminderHealth(FakePlatform(), offline, 0, now)?.status,
        )
        assertEquals(
            listOf("Out of date", "Next reminder in saved schedule · 11 Jul 2026 13:30"),
            render(offline),
        )

        val old =
            fresh.copy(feed = Feed(schedule.copy(checkedAt = now - STALE_MS), SyncStatus.FRESH))
        assertEquals(
            ReminderHealthStatus.STALE,
            reminderHealth(FakePlatform(), household(place = old), 0, now)?.status,
        )

        val expired = fresh.copy(feed = Feed(schedule, SyncStatus.EXPIRED))
        assertEquals(
            ReminderHealthStatus.STALE,
            reminderHealth(FakePlatform(), household(place = expired), 0, now)?.status,
        )
        assertEquals(
            listOf("Out of date", "Next reminder in saved schedule · 11 Jul 2026 13:30"),
            render(household(place = expired)),
        )

        val late = day + 17 * HOUR
        val none = reminderHealth(FakePlatform(), household(place = stale), 0, late)!!
        assertEquals(ReminderHealthStatus.STALE, none.status)
        assertNull(none.next)
        assertEquals(
            listOf("Out of date", "No upcoming reminder in the saved schedule."),
            render(household(place = stale), at = late),
        )

        val endedSchedule = schedule.copy(until = day + 12 * HOUR)
        val ended = fresh.copy(feed = Feed(endedSchedule, SyncStatus.FRESH))
        val endedInfo =
            reminderHealth(FakePlatform(), household(place = ended), 0, day + 12 * HOUR)!!
        assertEquals(ReminderHealthStatus.STALE, endedInfo.status)
        assertNull(endedInfo.next)
        assertEquals(
            listOf("Out of date", "No upcoming reminder in the saved schedule."),
            render(household(place = ended), at = day + 12 * HOUR),
        )
    }

    @Test
    fun noTimingAndNoneDueAreDistinct() {
        val unknown = household(place = Place(Feed(), offsets = setOf(30)))
        val unknownInfo = reminderHealth(FakePlatform(), unknown, 0, now)!!
        assertEquals(ReminderHealthStatus.NO_TIMING, unknownInfo.status)
        assertNull(unknownInfo.next)
        assertEquals(listOf("Schedule unavailable"), render(unknown))

        val pending = household(place = Place(Feed(), issue = FetchIssue.PENDING))
        assertEquals(
            ReminderHealthStatus.NO_TIMING,
            reminderHealth(FakePlatform(), pending, 0, now)?.status,
        )
        assertEquals(listOf("Schedule unavailable"), render(pending))

        val unknownWithSchedule =
            household(place = fresh.copy(feed = Feed(schedule, SyncStatus.UNKNOWN)))
        assertEquals(
            ReminderHealthStatus.NO_TIMING,
            reminderHealth(FakePlatform(), unknownWithSchedule, 0, now)?.status,
        )
        assertEquals(listOf("Schedule unavailable"), render(unknownWithSchedule))

        val revoked = household(place = fresh.copy(feed = Feed(schedule, SyncStatus.REVOKED)))
        assertEquals(
            ReminderHealthStatus.NO_TIMING,
            reminderHealth(FakePlatform(), revoked, 0, now)?.status,
        )
        assertEquals(listOf("Schedule unavailable"), render(revoked))

        val noOffsets = household(place = fresh.copy(offsets = emptySet()))
        assertEquals(
            ReminderHealthStatus.NO_TIMING,
            reminderHealth(FakePlatform(), noOffsets, 0, now)?.status,
        )
        assertEquals(listOf("No reminder times selected for this home."), render(noOffsets))

        val negativeOffset = household(place = fresh.copy(offsets = setOf(-5)))
        assertEquals(
            ReminderHealthStatus.NO_TIMING,
            reminderHealth(FakePlatform(), negativeOffset, 0, now)?.status,
        )
        assertEquals(
            listOf("No reminder times selected for this home."),
            render(negativeOffset),
        )

        val noOutages = Schedule(1, now, day, nextDay, emptyList())
        val empty = household(place = Place(Feed(noOutages, SyncStatus.FRESH), offsets = setOf(30)))
        val emptyInfo = reminderHealth(FakePlatform(), empty, 0, now)!!
        assertEquals(ReminderHealthStatus.NONE_DUE, emptyInfo.status)
        assertNull(emptyInfo.next)
        assertEquals(listOf("No upcoming reminder."), render(empty))

        val later = day + 17 * HOUR
        val pastSchedule = Schedule(1, later, day, nextDay, listOf(outage))
        val passed =
            household(place = Place(Feed(pastSchedule, SyncStatus.FRESH), offsets = setOf(30, 5)))
        val passedInfo = reminderHealth(FakePlatform(), passed, 0, later)!!
        assertEquals(ReminderHealthStatus.NONE_DUE, passedInfo.status)
        assertNull(passedInfo.next)
        assertEquals(listOf("No upcoming reminder."), render(passed, at = later))
    }

    @Test
    fun approximateTimingIsLabelledWithoutOverclaimingDelivery() {
        val approximate =
            FakePlatform(allowed = true, notificationsSupported = true, approximate = true)
        assertEquals(
            listOf("Next planned reminder · 11 Jul 2026 13:30 · Approximate"),
            render(platform = approximate),
        )

        val stale = household(place = fresh.copy(feed = Feed(schedule, SyncStatus.STALE)))
        assertEquals(
            listOf(
                "Out of date",
                "Next reminder in saved schedule · 11 Jul 2026 13:30 · Approximate",
            ),
            render(stale, platform = approximate),
        )

        val unsupported =
            FakePlatform(allowed = true, notificationsSupported = false, approximate = true)
        assertEquals(
            listOf("This desktop has no system tray for reminders."),
            render(platform = unsupported),
        )

        val normal = render()
        assertEquals(listOf("Next planned reminder · 11 Jul 2026 13:30"), normal)
        assertTrue(normal.none { it.contains("Approximate") })
        assertTrue(normal.none { it.contains("will notify", ignoreCase = true) })
    }

    @Test
    fun showsRelevantBackgroundSyncForSelectedHome() {
        val synced = fresh.copy(lastBackgroundSync = day + MINUTE)
        val other = fresh.copy(lastBackgroundSync = null)
        val third = fresh.copy(lastBackgroundSync = nextDay + 2 * HOUR + 15 * MINUTE)
        val homes = household().copy(places = listOf(synced, other, third))

        assertEquals(
            listOf(
                "Next planned reminder · 11 Jul 2026 13:30",
                "Last background sync · 11 Jul 2026 00:01",
            ),
            render(homes, index = 0),
        )
        assertEquals(listOf("Next planned reminder · 11 Jul 2026 13:30"), render(homes, index = 1))
        assertEquals(
            listOf(
                "Next planned reminder · 11 Jul 2026 13:30",
                "Last background sync · 12 Jul 2026 02:15",
            ),
            render(homes, index = 2),
        )

        assertEquals(
            listOf("Reminders are off.", "Last background sync · 11 Jul 2026 00:01"),
            render(household(place = synced, notify = false)),
        )
        assertEquals(
            listOf(
                "Out of date",
                "Next reminder in saved schedule · 11 Jul 2026 13:30",
                "Last background sync · 11 Jul 2026 00:01",
            ),
            render(household(place = synced.copy(feed = Feed(schedule, SyncStatus.STALE)))),
        )
    }

    @Test
    fun localizesHealthInPersianEnglishAndTurkish() {
        val en = Words(Language.EN)
        val fa = Words(Language.FA)
        val tr = Words(Language.TR)

        assertEquals(
            listOf("Next planned reminder · 11 Jul 2026 13:30"),
            render(w = en),
        )
        assertEquals(
            listOf("یادآوری برنامه‌ریزی‌شدهٔ بعدی · ۲۰ تیر ۱۴۰۵ ۱۳:۳۰"),
            render(w = fa),
        )
        assertEquals(
            listOf("Sonraki planlı hatırlatma · 11 Tem 2026 13:30"),
            render(w = tr),
        )

        val blocked = FakePlatform(allowed = false)
        assertEquals(
            listOf(
                "اعلان‌ها خاموش‌اند.",
                "یادآوری برنامه‌ریزی‌شدهٔ بعدی · ۲۰ تیر ۱۴۰۵ ۱۳:۳۰",
            ),
            render(w = fa, platform = blocked),
        )
        assertEquals(
            listOf(
                "Bildirimler kapalı.",
                "Sonraki planlı hatırlatma · 11 Tem 2026 13:30",
            ),
            render(w = tr, platform = blocked),
        )

        val noOffsets = household(place = fresh.copy(offsets = emptySet()))
        assertEquals(
            listOf("زمانی برای یادآوری این مکان انتخاب نشده."),
            render(w = fa, state = noOffsets),
        )
        assertEquals(
            listOf("Bu yer için hatırlatma zamanı seçilmedi."),
            render(w = tr, state = noOffsets),
        )

        val stale = household(place = fresh.copy(feed = Feed(schedule, SyncStatus.STALE)))
        assertEquals(
            listOf(
                "برنامه به‌روز نیست",
                "یادآوری بعدی در برنامهٔ ذخیره‌شده · ۲۰ تیر ۱۴۰۵ ۱۳:۳۰",
            ),
            render(w = fa, state = stale),
        )
        assertEquals(
            listOf(
                "Güncel değil",
                "Kayıtlı programdaki sonraki hatırlatma · 11 Tem 2026 13:30",
            ),
            render(w = tr, state = stale),
        )

        val noOutages = Schedule(1, now, day, nextDay, emptyList())
        val none = household(place = Place(Feed(noOutages, SyncStatus.FRESH), offsets = setOf(30)))
        assertEquals(listOf("یادآوری بعدی وجود ندارد."), render(w = fa, state = none))
        assertEquals(listOf("Yaklaşan hatırlatma yok."), render(w = tr, state = none))
    }

    @Test
    fun handlesInvalidIndexDemoOfflineAndPendingTestReminder() {
        assertNull(reminderHealth(FakePlatform(), household(), 1, now))

        val demo = Household(language = Language.EN).simulate(now).copy(notify = true)
        val planned = plan(demo.places[0].feed, now, demo.places[0].offsets).first()
        val demoInfo = reminderHealth(FakePlatform(), demo, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, demoInfo.status)
        assertEquals(planned.at, demoInfo.next?.at)

        assertEquals(
            ReminderHealthStatus.STALE,
            reminderHealth(FakePlatform(), demo.copy(offline = true), 0, now)?.status,
        )

        val withTest = demo.copy(testAt = now + MINUTE)
        val testInfo = reminderHealth(FakePlatform(), withTest, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, testInfo.status)
        assertEquals(planned.at, testInfo.next?.at)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}
