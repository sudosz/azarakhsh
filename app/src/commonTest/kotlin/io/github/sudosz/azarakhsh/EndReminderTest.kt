package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class EndReminderTest {
    private class Device(initial: String? = null) : Platform {
        var data: String? = initial
        override val canConnect = true

        override fun enabled() = true

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private class FakePlatform(
        private val allowed: Boolean = true,
        override val notificationsSupported: Boolean = true,
    ) : Platform {
        override fun enabled() = allowed

        override fun read(): String? = null

        override fun save(value: String) = Unit

        override fun schedule(alerts: List<Alert>) = Unit

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = dayStart(LocalDate(2026, 7, 11))
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val now = day + 10 * hour
    private val outage = Outage("home", day + 14 * hour, day + 16 * hour)
    private val checkedAt = day + 9 * hour
    private val schedule = Schedule(1, checkedAt, day, nextDay, listOf(outage))
    private val endId = "0-${outage.id}:${outage.start}:${outage.end}:end"

    private fun place(
        remindAtEnd: Boolean = true,
        style: ReminderStyle = ReminderStyle.NORMAL,
        name: String = "Home",
        offsets: Set<Int> = setOf(30, 5),
        allowSnooze: Boolean = false,
        countdown: Boolean = false,
    ) =
        Place(
            Feed(schedule, SyncStatus.FRESH),
            offsets = offsets,
            name = name,
            reminderStyle = style,
            showCountdown = countdown,
            allowSnooze = allowSnooze,
            remindAtEnd = remindAtEnd,
        )

    private fun household(
        place: Place = place(),
        notify: Boolean = true,
        offline: Boolean = false,
        places: List<Place> = listOf(place),
        language: Language = Language.EN,
    ) =
        Household(
            language = language,
            places = places,
            notify = notify,
            offline = offline,
        )

    private fun endAlert(state: Household = household(), at: Long = now): Alert =
        state.alerts(at).single { it.id.endsWith(":$END_REMINDER_SUFFIX") }

    @Test
    fun defaultsLegacyPersistenceAndPerHomeOptInPreserveSettings() {
        assertFalse(Place(Feed()).remindAtEnd)
        val legacy = load(Device("""{"language":"TR","places":[{"feed":{}}]}"""))
        assertFalse(legacy.places.single().remindAtEnd)
        assertEquals(Language.TR, legacy.language)

        val first =
            place(style = ReminderStyle.SILENT, name = "First", countdown = true)
                .copy(
                    offsets = setOf(15, 5),
                    quietStart = 22 * 60,
                    quietEnd = 7 * 60,
                    pausedUntil = checkedAt - hour,
                    allowSnooze = true,
                    remindAtEnd = true,
                )
        val second = place(remindAtEnd = false, style = ReminderStyle.VIBRATE, name = "Second")
        val state =
            Household(
                language = Language.TR,
                light = true,
                places = listOf(first, second),
                notify = true,
                offline = false,
                theme = ThemeMode.LIGHT,
            )
        val device = Device()
        save(device, state)
        val restored = load(device)
        assertEquals(state, restored)
        assertEquals(first, restored.places[0])
        assertEquals(second, restored.places[1])
        assertTrue(restored.places[0].remindAtEnd)
        assertFalse(restored.places[1].remindAtEnd)
        assertEquals(state, Json.decodeFromString<Household>(Json.encodeToString(state)))

        val disabled = state.withEndReminder(0, false)
        assertEquals(first.copy(remindAtEnd = false), disabled.places[0])
        assertEquals(second, disabled.places[1])
        assertEquals(Language.TR, disabled.language)
        assertEquals(ThemeMode.LIGHT, disabled.theme)
        assertEquals(ReminderStyle.SILENT, disabled.places[0].reminderStyle)
        assertTrue(disabled.places[0].showCountdown)
        assertTrue(disabled.places[0].allowSnooze)
        assertEquals(first.quietStart, disabled.places[0].quietStart)
        assertEquals(first.pausedUntil, disabled.places[0].pausedUntil)
        assertEquals(state, disabled.withEndReminder(0, true))
        assertSame(disabled, disabled.withEndReminder(0, false))
        assertSame(state, state.withEndReminder(-1, false))
        assertSame(state, state.withEndReminder(2, false))

        val enabled = state.withEndReminder(1, true)
        assertEquals(second.copy(remindAtEnd = true), enabled.places[1])
        assertEquals(first, enabled.places[0])
    }

    @Test
    fun alertsAddOneStableEndReminderIndependentlyOfStartOffsets() {
        val base = household(place = place(remindAtEnd = false))
        val ordinary = base.alerts(now)
        assertEquals(2, ordinary.size)
        assertEquals(
            listOf(
                "0-${outage.id}:${outage.start}:${outage.end}:30",
                "0-${outage.id}:${outage.start}:${outage.end}:5",
            ),
            ordinary.map { it.id },
        )
        assertTrue(ordinary.none { it.id.endsWith(":end") })

        val replacement = household(place = place(remindAtEnd = true))
        val alerts = replacement.alerts(now)
        assertEquals(3, alerts.size)
        assertEquals(
            listOf(day + 13 * hour + 30 * minute, day + 13 * hour + 55 * minute, outage.end),
            alerts.map { it.at },
        )
        assertEquals(ordinary, alerts.filterNot { it.id.endsWith(":end") })
        val end = alerts.single { it.id.endsWith(":end") }
        assertEquals(endId, end.id)
        assertEquals(outage.end, end.at)
        assertEquals("Scheduled window ended · Home", end.title)
        val en = Words(Language.EN)
        assertEquals(en.endReminderBody(outage, checkedAt, stale = false), end.body)
        assertTrue(end.body.contains(en.notRestoredProof))
        assertTrue(end.body.contains("Last checked 11 Jul 2026 09:00"))
        assertFalse(end.body.contains(en.stale))

        val changedOffsets =
            household(place = place(remindAtEnd = true, offsets = setOf(15, 0, -5)))
        val changedEnd = changedOffsets.alerts(now).single { it.id.endsWith(":end") }
        assertEquals(end.id, changedEnd.id)
        assertEquals(end.at, changedEnd.at)
        assertEquals(end.body, changedEnd.body)

        val endOnly = household(place = place(remindAtEnd = true, offsets = emptySet()))
        assertEquals(listOf(end), endOnly.alerts(now))
        val negative = household(place = place(remindAtEnd = true, offsets = setOf(-5)))
        assertEquals(listOf(end), negative.alerts(now))

        val off = replacement.withEndReminder(0, false)
        assertEquals(ordinary, off.alerts(now))
    }

    @Test
    fun endReminderDeduplicatesWindowsAndStaysPerHome() {
        val duplicate =
            household(
                place =
                    place()
                        .copy(
                            feed =
                                Feed(
                                    schedule.copy(outages = listOf(outage, outage)),
                                    SyncStatus.FRESH,
                                ),
                        ),
            )
        assertEquals(1, duplicate.alerts(now).count { it.id.endsWith(":end") })

        val otherId = outage.copy(id = "another")
        val firstOrder =
            household(
                place =
                    place()
                        .copy(
                            feed =
                                Feed(
                                    schedule.copy(outages = listOf(outage, otherId)),
                                    SyncStatus.FRESH,
                                ),
                        ),
            )
        val secondOrder =
            household(
                place =
                    place()
                        .copy(
                            feed =
                                Feed(
                                    schedule.copy(outages = listOf(otherId, outage)),
                                    SyncStatus.FRESH,
                                ),
                        ),
            )
        val firstEnds = firstOrder.alerts(now).filter { it.id.endsWith(":end") }
        val secondEnds = secondOrder.alerts(now).filter { it.id.endsWith(":end") }
        assertEquals(1, firstEnds.size)
        assertEquals(firstEnds, secondEnds)
        assertEquals(1, firstOrder.alerts(now).count { it.at == outage.end })

        val first = place(remindAtEnd = true, name = "First")
        val second = place(remindAtEnd = false, name = "Second")
        val homes = household(places = listOf(first, second))
        val alerts = homes.alerts(now)
        assertEquals(1, alerts.count { it.id.endsWith(":end") })
        assertTrue(alerts.single { it.id.endsWith(":end") }.id.startsWith("0-"))
        assertEquals(2, alerts.count { it.id.startsWith("1-") })
        assertEquals(2, alerts.count { it.id.startsWith("0-") && !it.id.endsWith(":end") })
    }

    @Test
    fun wordingIsLocalizedWithDisclaimerCheckedTehranTimeAndStaleContext() {
        val fresh = endAlert(household())
        val en = Words(Language.EN)
        val fa = Words(Language.FA)
        val tr = Words(Language.TR)
        for (w in listOf(fa, en, tr)) {
            assertTrue(w.endReminderTitle.isNotBlank())
            assertTrue(w.endReminderNote.isNotBlank())
            assertTrue(w.scheduledWindowEnded.isNotBlank())
            assertTrue(w.notRestoredProof.isNotBlank())
            assertEquals(
                listOf(
                        w.notRestoredProof,
                        w.window(outage),
                        "${w.checked} ${w.date(tehranDate(checkedAt))} ${w.time(checkedAt)}",
                    )
                    .joinToString(" · "),
                w.endReminderBody(outage, checkedAt, stale = false),
            )
            assertEquals(
                listOf(
                        w.stale,
                        w.notRestoredProof,
                        w.window(outage),
                        "${w.checked} ${w.date(tehranDate(checkedAt))} ${w.time(checkedAt)}",
                    )
                    .joinToString(" · "),
                w.endReminderBody(outage, checkedAt, stale = true),
            )
        }
        assertEquals(3, Language.entries.map { Words(it).endReminderTitle }.toSet().size)
        assertEquals(3, Language.entries.map { Words(it).endReminderNote }.toSet().size)
        assertEquals(3, Language.entries.map { Words(it).scheduledWindowEnded }.toSet().size)
        assertEquals(3, Language.entries.map { Words(it).notRestoredProof }.toSet().size)
        assertEquals("Scheduled window ended · Home", fresh.title)
        assertTrue(fresh.body.contains(en.notRestoredProof))
        assertTrue(
            fresh.body.contains(
                "${en.checked} ${en.date(tehranDate(checkedAt))} ${en.time(checkedAt)}",
            ),
        )
        assertTrue(
            en.endReminderBody(outage, checkedAt, stale = true)
                .startsWith("${en.stale} · ${en.notRestoredProof}"),
        )

        for (language in Language.entries) {
            val state = household(language = language)
            val alert = endAlert(state)
            val w = Words(language)
            assertEquals("${w.scheduledWindowEnded} · Home", alert.title)
            assertTrue(alert.body.contains(w.notRestoredProof))
            assertTrue(
                alert.body.contains(
                    "${w.checked} ${w.date(tehranDate(checkedAt))} ${w.time(checkedAt)}",
                ),
            )
        }
        for (language in Language.entries) {
            val w = Words(language)
            val demo =
                household(place = place(remindAtEnd = true), language = language)
                    .copy(
                        demo = true,
                    )
            assertEquals(
                "${w.sample} · ${w.scheduledWindowEnded} · Home",
                endAlert(demo).title,
            )
        }

        val staleStatus = household(place = place().copy(feed = Feed(schedule, SyncStatus.STALE)))
        assertTrue(endAlert(staleStatus).body.contains(en.stale))
        val expired = household(place = place().copy(feed = Feed(schedule, SyncStatus.EXPIRED)))
        assertTrue(endAlert(expired).body.contains(en.stale))
        val offline = household(offline = true)
        assertTrue(endAlert(offline).body.contains(en.stale))
        val old =
            household(
                place =
                    place()
                        .copy(
                            feed =
                                Feed(schedule.copy(checkedAt = now - STALE_MS), SyncStatus.FRESH),
                        ),
            )
        assertTrue(endAlert(old).body.contains(en.stale))
        val oldAtDelivery =
            household(
                place =
                    place()
                        .copy(
                            feed =
                                Feed(schedule.copy(checkedAt = day + 11 * hour), SyncStatus.FRESH),
                        ),
            )
        assertTrue(endAlert(oldAtDelivery, outage.end).body.contains(en.stale))
    }

    @Test
    fun quietHoursAndPauseApplyAtEndTimeAndPauseExpiresPerReminder() {
        val quietEnd =
            household(
                place = place().copy(quietStart = 15 * 60 + 55, quietEnd = 16 * 60 + 5),
            )
        val quietEndAlerts = quietEnd.alerts(now)
        assertEquals(2, quietEndAlerts.size)
        assertTrue(quietEndAlerts.none { it.id.endsWith(":end") })

        val quietStarts =
            household(
                place = place().copy(quietStart = 13 * 60 + 25, quietEnd = 14 * 60),
            )
        assertEquals(listOf(endId), quietStarts.alerts(now).map { it.id })

        val pausedPastEnd = household(place = place().copy(pausedUntil = outage.end + minute))
        assertTrue(pausedPastEnd.alerts(now).isEmpty())
        val pauseAtBoundary = household(place = place().copy(pausedUntil = outage.end))
        assertEquals(listOf(endId), pauseAtBoundary.alerts(now).map { it.id })
        val pauseExpires =
            household(
                place =
                    place()
                        .copy(
                            feed =
                                Feed(
                                    schedule.copy(
                                        outages =
                                            listOf(
                                                outage,
                                                Outage("later", day + 18 * hour, day + 19 * hour),
                                            ),
                                    ),
                                    SyncStatus.FRESH,
                                ),
                            pausedUntil = day + 18 * hour,
                        ),
            )
        val alertIds = pauseExpires.alerts(now).map { it.id }
        assertTrue(alertIds.none { it.contains(outage.id) && it.endsWith(":end") })
        assertTrue(alertIds.any { it.contains("later") && it.endsWith(":end") })
    }

    @Test
    fun revisionsCancellationsCurrentStyleAndNoSnoozeOrCountdownForEnd() {
        val state =
            household(
                place =
                    place(
                        remindAtEnd = true,
                        style = ReminderStyle.VIBRATE,
                        allowSnooze = true,
                        countdown = true,
                    ),
            )
        val end = endAlert(state)
        assertEquals(endId, end.id)
        assertEquals(ReminderStyle.VIBRATE, state.reminderStyleForAlert(end.id))
        assertNull(state.countdownTarget(end, now))
        assertNull(state.countdownTarget(end, outage.end))
        assertNull(state.planSnooze(end, now))
        assertNull(state.planSnooze(end, outage.end))
        assertFalse(state.canOfferSnooze(end, outage.end))

        val silent = state.withReminderStyle(0, ReminderStyle.SILENT)
        assertEquals(ReminderStyle.SILENT, silent.reminderStyleForAlert(end.id))
        assertEquals(end.id, silent.alerts(now).single { it.id.endsWith(":end") }.id)

        val sameRevision =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, checkedAt = now),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        val updated = sameRevision.alerts(now).single { it.id.endsWith(":end") }
        assertEquals(end.id, updated.id)
        assertEquals(end.at, updated.at)
        assertTrue(updated.body.contains("Last checked 11 Jul 2026 10:00"))

        val movedOutage = Outage(outage.id, outage.start, outage.end + hour)
        val moved =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(
                                            revision = 3,
                                            outages = listOf(movedOutage),
                                        ),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        val movedEnds = moved.alerts(now).filter { it.id.endsWith(":end") }
        assertEquals(1, movedEnds.size)
        assertEquals(day + 17 * hour, movedEnds.single().at)
        assertEquals(
            "0-${movedOutage.id}:${movedOutage.start}:${movedOutage.end}:end",
            movedEnds.single().id,
        )
        assertTrue(moved.alerts(now).none { it.id == end.id })

        val canceled =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 4, outages = emptyList()),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertTrue(canceled.alerts(now).isEmpty())
        assertTrue(state.withEndReminder(0, false).alerts(now).none { it.id.endsWith(":end") })
    }

    @Test
    fun lateRecoveryHandlesEndAlertsWithBoundsAndCurrentState() {
        val near = day + 15 * hour + 30 * minute
        val nearFeed = Feed(schedule.copy(checkedAt = day + 15 * hour), SyncStatus.FRESH)
        val state = household(place = place().copy(feed = nearFeed))
        val queued = state.alerts(near)
        assertEquals(listOf(endId), queued.map { it.id })
        val endAlert = queued.single()
        assertEquals(outage.end, endAlert.at)

        val late = outage.end + 1_000
        assertEquals(listOf(endAlert), state.dueAlerts(queued, late))
        assertTrue(state.dueAlerts(queued, outage.end + 5 * minute).isEmpty())

        val changedStyle = state.withReminderStyle(0, ReminderStyle.SILENT)
        assertEquals(
            ReminderStyle.SILENT,
            changedStyle.reminderStyleForAlert(endAlert.id),
        )
        val paused =
            state.copy(
                places =
                    listOf(
                        place().copy(feed = nearFeed, pausedUntil = outage.end + minute),
                    ),
            )
        assertTrue(paused.dueAlerts(queued, late).isEmpty())
        val quiet =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed = nearFeed,
                                quietStart = 15 * 60 + 55,
                                quietEnd = 16 * 60 + 5,
                            ),
                    ),
            )
        assertTrue(quiet.dueAlerts(queued, late).isEmpty())
        val canceled =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(
                                            checkedAt = day + 15 * hour,
                                            revision = 2,
                                            outages = emptyList(),
                                        ),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertTrue(canceled.dueAlerts(queued, late).isEmpty())
    }

    @Test
    fun healthPreviewTracksEarliestEligibleAlertIncludingEndOnly() {
        val platform = FakePlatform()
        val enabled = household(place = place(remindAtEnd = true))
        val first = reminderHealth(platform, enabled, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, first.status)
        assertEquals(day + 13 * hour + 30 * minute, first.next?.at)
        assertEquals(ReminderKind.START, first.next!!.kind)

        val mid = day + 14 * hour + 30 * minute
        val midInfo = reminderHealth(platform, enabled, 0, mid)!!
        assertEquals(ReminderHealthStatus.STALE, midInfo.status)
        assertEquals(outage.end, midInfo.next?.at)
        assertEquals(ReminderKind.END, midInfo.next!!.kind)
        assertEquals(
            midInfo.next?.at,
            enabled.alerts(mid).filter { it.id.startsWith("0-") }.minOfOrNull { it.at },
        )
        assertEquals(
            listOf(
                "Out of date",
                "Next reminder in saved schedule · 11 Jul 2026 16:00",
            ),
            reminderHealthLines(Words(Language.EN), midInfo),
        )
        val freshMid =
            household(
                place =
                    place(remindAtEnd = true)
                        .copy(
                            feed = Feed(schedule.copy(checkedAt = mid), SyncStatus.FRESH),
                        ),
            )
        val freshMidInfo = reminderHealth(platform, freshMid, 0, mid)!!
        assertEquals(ReminderHealthStatus.NEXT, freshMidInfo.status)
        assertEquals(outage.end, freshMidInfo.next?.at)
        assertEquals(ReminderKind.END, freshMidInfo.next!!.kind)
        assertEquals(
            listOf("Next planned reminder · 11 Jul 2026 16:00"),
            reminderHealthLines(Words(Language.EN), freshMidInfo),
        )

        val endOnly = household(place = place(remindAtEnd = true, offsets = emptySet()))
        val endInfo = reminderHealth(platform, endOnly, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, endInfo.status)
        assertTrue(endInfo.timingUsable)
        assertFalse(endInfo.offsetsUsable)
        assertEquals(outage.end, endInfo.next?.at)
        assertEquals(ReminderKind.END, endInfo.next!!.kind)
        assertEquals(
            endInfo.next?.at,
            endOnly.alerts(now).single { it.id.startsWith("0-") }.at,
        )
        assertEquals(
            listOf("Next planned reminder · 11 Jul 2026 16:00"),
            reminderHealthLines(Words(Language.EN), endInfo),
        )

        val disabled = household(place = place(remindAtEnd = false, offsets = emptySet()))
        val disabledInfo = reminderHealth(platform, disabled, 0, now)!!
        assertEquals(ReminderHealthStatus.NO_TIMING, disabledInfo.status)
        assertNull(disabledInfo.next)
        assertTrue(disabled.alerts(now).isEmpty())

        val negative = household(place = place(remindAtEnd = true, offsets = setOf(-5)))
        assertEquals(outage.end, reminderHealth(platform, negative, 0, now)?.next?.at)

        val quietEnd =
            household(
                place =
                    place(remindAtEnd = true, offsets = emptySet())
                        .copy(
                            quietStart = 15 * 60 + 55,
                            quietEnd = 16 * 60 + 5,
                        ),
            )
        val quietInfo = reminderHealth(platform, quietEnd, 0, now)!!
        assertEquals(ReminderHealthStatus.NONE_DUE, quietInfo.status)
        assertNull(quietInfo.next)
        assertTrue(quietEnd.alerts(now).isEmpty())

        val pausedEnd =
            household(
                place =
                    place(remindAtEnd = true, offsets = emptySet())
                        .copy(
                            pausedUntil = outage.end + minute,
                        ),
            )
        assertEquals(
            ReminderHealthStatus.NONE_DUE,
            reminderHealth(platform, pausedEnd, 0, now)?.status,
        )
        assertTrue(pausedEnd.alerts(now).isEmpty())

        val staleEnd =
            household(
                place =
                    place(remindAtEnd = true, offsets = emptySet())
                        .copy(
                            feed = Feed(schedule, SyncStatus.STALE),
                        ),
            )
        val staleInfo = reminderHealth(platform, staleEnd, 0, now)!!
        assertEquals(ReminderHealthStatus.STALE, staleInfo.status)
        assertEquals(outage.end, staleInfo.next?.at)
        assertEquals(
            listOf(
                "Out of date",
                "Next reminder in saved schedule · 11 Jul 2026 16:00",
            ),
            reminderHealthLines(Words(Language.EN), staleInfo),
        )

        val homes =
            household(
                places =
                    listOf(
                        place(remindAtEnd = true, name = "First"),
                        place(remindAtEnd = false, name = "Second"),
                    ),
            )
        val homeAlerts = homes.alerts(now)
        for (index in 0..1) {
            val info = reminderHealth(platform, homes, index, now)!!
            assertEquals(
                info.next?.at,
                homeAlerts.filter { it.id.startsWith("$index-") }.minOfOrNull { it.at },
                "home $index",
            )
        }
        assertEquals(
            outage.end,
            reminderHealth(platform, homes, 0, mid)?.next?.at,
        )
        val secondHomeMid = reminderHealth(platform, homes, 1, mid)!!
        assertEquals(ReminderHealthStatus.STALE, secondHomeMid.status)
        assertNull(secondHomeMid.next)
        assertTrue(secondHomeMid.feedUsable)
        assertTrue(secondHomeMid.timingUsable)
        assertTrue(homes.alerts(mid).none { it.id.startsWith("1-") })
    }
}
