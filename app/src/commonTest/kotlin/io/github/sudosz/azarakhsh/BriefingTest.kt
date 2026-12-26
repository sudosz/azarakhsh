package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class BriefingTest {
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
    private val date = LocalDate(2026, 7, 11)
    private val nextDate = LocalDate(2026, 7, 12)
    private val dayAfterDate = LocalDate(2026, 7, 13)
    private val day = dayStart(date)
    private val nextDay = dayStart(nextDate)
    private val dayAfter = dayStart(dayAfterDate)
    private val now = day + 10 * hour
    private val checkedAt = day + 9 * hour
    private val briefingAt = eveningBriefingAt(date)
    private val nextBriefingAt = eveningBriefingAt(nextDate)
    private val morning = Outage("tomorrow-morning", nextDay + 9 * hour, nextDay + 11 * hour)
    private val overnight = Outage("tomorrow-overnight", nextDay + 23 * hour, dayAfter + hour)
    private val todayOvernight = Outage("today-overnight", day + 21 * hour, nextDay + 2 * hour)
    private val dayAfterOutage = Outage("after", dayAfter + 10 * hour, dayAfter + 12 * hour)

    private fun feed(
        outages: List<Outage> = listOf(morning, overnight),
        checkedAt: Long = this.checkedAt,
        revision: Long = 1,
        status: SyncStatus = SyncStatus.FRESH,
        from: Long = day,
        until: Long = dayAfter + 12 * hour,
    ) = Feed(Schedule(revision, checkedAt, from, until, outages), status)

    private fun place(
        eveningBriefing: Boolean = true,
        remindAtEnd: Boolean = false,
        offsets: Set<Int> = emptySet(),
        style: ReminderStyle = ReminderStyle.NORMAL,
        name: String = "Home",
        allowSnooze: Boolean = false,
        countdown: Boolean = false,
        feed: Feed = feed(),
    ) =
        Place(
            feed,
            offsets = offsets,
            name = name,
            reminderStyle = style,
            showCountdown = countdown,
            allowSnooze = allowSnooze,
            remindAtEnd = remindAtEnd,
            eveningBriefing = eveningBriefing,
        )

    private fun household(
        place: Place = place(),
        notify: Boolean = true,
        offline: Boolean = false,
        places: List<Place> = listOf(place),
        language: Language = Language.EN,
        demo: Boolean = false,
    ) =
        Household(
            language = language,
            places = places,
            demo = demo,
            notify = notify,
            offline = offline,
        )

    private fun briefingAlerts(state: Household, at: Long = now): List<Alert> =
        state.alerts(at).filter { it.id.substringAfter('-').startsWith(BRIEFING_REMINDER_PREFIX) }

    private fun briefingId(at: Long = briefingAt) = "0-$BRIEFING_REMINDER_PREFIX$at"

    @Test
    fun defaultsLegacyPersistenceAndPerHomeOptInPreserveSettings() {
        assertFalse(Place(Feed()).eveningBriefing)
        val legacy = load(Device("""{"language":"TR","places":[{"feed":{}}]}"""))
        assertFalse(legacy.places.single().eveningBriefing)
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
                    eveningBriefing = true,
                )
        val second = place(style = ReminderStyle.VIBRATE, name = "Second", eveningBriefing = false)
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
        assertTrue(restored.places[0].eveningBriefing)
        assertFalse(restored.places[1].eveningBriefing)
        assertEquals(state, Json.decodeFromString<Household>(Json.encodeToString(state)))

        val disabled = state.withEveningBriefing(0, false)
        assertEquals(first.copy(eveningBriefing = false), disabled.places[0])
        assertEquals(second, disabled.places[1])
        assertEquals(Language.TR, disabled.language)
        assertEquals(ThemeMode.LIGHT, disabled.theme)
        assertEquals(ReminderStyle.SILENT, disabled.places[0].reminderStyle)
        assertTrue(disabled.places[0].remindAtEnd)
        assertTrue(disabled.places[0].showCountdown)
        assertTrue(disabled.places[0].allowSnooze)
        assertEquals(first.quietStart, disabled.places[0].quietStart)
        assertEquals(first.pausedUntil, disabled.places[0].pausedUntil)
        assertEquals(state, disabled.withEveningBriefing(0, true))
        assertSame(disabled, disabled.withEveningBriefing(0, false))
        assertSame(state, state.withEveningBriefing(-1, false))
        assertSame(state, state.withEveningBriefing(2, false))

        val enabled = state.withEveningBriefing(1, true)
        assertEquals(second.copy(eveningBriefing = true), enabled.places[1])
        assertEquals(first, enabled.places[0])
    }

    @Test
    fun briefingAt20TehranCoversTomorrowStartsSortedDedupedWithOvernightClarity() {
        val duplicateSameId = morning.copy()
        val duplicateOtherId = morning.copy(id = "another-morning")
        val mixedOrder =
            household(
                place =
                    place(
                        offsets = emptySet(),
                        feed =
                            feed(
                                listOf(
                                    todayOvernight,
                                    overnight,
                                    duplicateSameId,
                                    duplicateOtherId,
                                    morning,
                                ),
                            ),
                    ),
            )
        val alerts = mixedOrder.alerts(now)
        assertEquals(1, alerts.size)
        val alert = alerts.single()
        assertEquals(briefingId(), alert.id)
        assertEquals(briefingAt, alert.at)
        assertEquals("20:00", Words(Language.EN).time(alert.at))
        assertEquals(date, tehranDate(alert.at))
        assertEquals("Tomorrow’s scheduled outages · Home", alert.title)

        val en = Words(Language.EN)
        val expected = listOf(morning, overnight)
        assertEquals(en.briefingBody(expected, stale = false), alert.body)
        assertEquals("Tomorrow: 2 scheduled outages", en.briefingCount(2))
        assertTrue(alert.body.contains("Tomorrow: 2 scheduled outages"))
        val morningWindow = en.briefingWindow(morning)
        val overnightWindow = en.briefingWindow(overnight)
        assertFalse(morningWindow.contains(en.briefingEnds))
        assertTrue(morningWindow.contains("09:00") && morningWindow.contains("11:00"))
        assertTrue(overnightWindow.contains("23:00") && overnightWindow.contains("01:00"))
        assertTrue(
            overnightWindow.contains(
                "(${en.briefingEnds} ${en.date(tehranDate(overnight.end))})",
            ),
        )
        assertTrue(
            alert.body.indexOf(morningWindow) < alert.body.indexOf(overnightWindow),
        )
        assertFalse(alert.body.contains(en.briefingWindow(todayOvernight)))
        assertFalse(alert.body.contains(en.stale))

        val reversed =
            household(
                place =
                    place(
                        offsets = emptySet(),
                        feed = feed(listOf(morning, duplicateOtherId, overnight, todayOvernight)),
                    ),
            )
        assertEquals(alert, reversed.alerts(now).single())

        val withOffsetsAndEnd =
            household(
                place =
                    place(
                        offsets = setOf(30, 5),
                        remindAtEnd = true,
                        feed = feed(listOf(todayOvernight, overnight, morning)),
                    ),
            )
        assertEquals(alert, briefingAlerts(withOffsetsAndEnd).single())
        assertTrue(withOffsetsAndEnd.alerts(now).any { it.id.endsWith(":end") })
        val negative =
            household(
                place = place(offsets = setOf(-5), feed = feed(listOf(morning, overnight))),
            )
        assertEquals(alert, negative.alerts(now).single())
    }

    @Test
    fun oneBriefingPerDayHandlesBoundariesAndAvoidsEmptyBriefings() {
        val twoDays =
            household(
                place = place(offsets = emptySet(), feed = feed(listOf(morning, dayAfterOutage))),
            )
        val briefings = briefingAlerts(twoDays)
        assertEquals(
            listOf(briefingId(briefingAt), briefingId(nextBriefingAt)),
            briefings.map { it.id },
        )
        assertEquals(listOf(briefingAt, nextBriefingAt), briefings.map { it.at })
        val en = Words(Language.EN)
        assertTrue(briefings[0].body.contains(en.briefingCount(1)))
        assertTrue(briefings[1].body.contains(en.briefingWindow(dayAfterOutage)))
        assertEquals(1, briefings.count { it.at == briefingAt })
        assertEquals(1, briefings.count { it.at == nextBriefingAt })

        val midnightStart = Outage("midnight", nextDay, nextDay + hour)
        val nextMidnightStart = Outage("next-midnight", dayAfter, dayAfter + 2 * hour)
        val boundaries =
            household(
                place =
                    place(
                        offsets = emptySet(),
                        feed = feed(listOf(nextMidnightStart, midnightStart)),
                    ),
            )
        val boundaryBriefings = briefingAlerts(boundaries)
        assertEquals(
            listOf(briefingAt, nextBriefingAt),
            boundaryBriefings.map { it.at },
        )
        assertTrue(boundaryBriefings[0].body.contains(en.briefingWindow(midnightStart)))
        assertFalse(boundaryBriefings[0].body.contains(en.briefingWindow(nextMidnightStart)))
        assertTrue(boundaryBriefings[1].body.contains(en.briefingWindow(nextMidnightStart)))

        val singleDay = household(place = place(offsets = emptySet(), feed = feed(listOf(morning))))
        assertTrue(briefingAlerts(singleDay, at = briefingAt - 1).isNotEmpty())
        assertTrue(briefingAlerts(singleDay, at = briefingAt).isNotEmpty())
        assertTrue(briefingAlerts(singleDay, at = briefingAt + 1).isEmpty())
        assertTrue(singleDay.alerts(briefingAt).single { it.at == briefingAt }.id == briefingId())

        assertTrue(
            household(place = place(offsets = emptySet(), feed = feed(emptyList())))
                .alerts(now)
                .isEmpty(),
        )
        assertTrue(
            household(place = place(offsets = emptySet(), feed = feed(listOf(todayOvernight))))
                .alerts(now)
                .isEmpty(),
        )
        val invalidWindow = Outage("bad", nextDay + 10 * hour, nextDay + 10 * hour)
        assertTrue(
            household(place = place(offsets = emptySet(), feed = feed(listOf(invalidWindow))))
                .alerts(now)
                .isEmpty(),
        )
        val outsideCoverage = Outage("outside", nextDay + 10 * hour, dayAfter + 20 * hour)
        assertTrue(
            household(place = place(offsets = emptySet(), feed = feed(listOf(outsideCoverage))))
                .alerts(now)
                .isEmpty(),
        )
        assertTrue(
            household(
                    place = place(offsets = emptySet(), feed = feed(status = SyncStatus.UNKNOWN)),
                )
                .alerts(now)
                .isEmpty(),
        )
        assertTrue(
            household(
                    place = place(offsets = emptySet(), feed = feed(status = SyncStatus.REVOKED)),
                )
                .alerts(now)
                .isEmpty(),
        )
        assertTrue(
            household(place = place(offsets = emptySet(), feed = feed(from = day, until = day)))
                .alerts(now)
                .isEmpty(),
        )

        val firstHome = place(name = "First", offsets = emptySet(), feed = feed(listOf(morning)))
        val secondHome =
            place(
                name = "Second",
                eveningBriefing = false,
                offsets = emptySet(),
                feed = feed(listOf(morning)),
            )
        val homes = household(places = listOf(firstHome, secondHome))
        assertEquals(listOf(briefingId()), briefingAlerts(homes).map { it.id })
        assertEquals("Tomorrow’s scheduled outages · First", briefingAlerts(homes).single().title)
        val bothHomes = homes.withEveningBriefing(1, true)
        assertEquals(
            listOf(briefingId(), "1-$BRIEFING_REMINDER_PREFIX$briefingAt"),
            briefingAlerts(bothHomes).map { it.id },
        )
        assertEquals(
            "Tomorrow’s scheduled outages · Second",
            briefingAlerts(bothHomes).single { it.id.startsWith("1-") }.title,
        )
        val onlySecond = homes.withEveningBriefing(0, false).withEveningBriefing(1, true)
        assertEquals(
            listOf("1-$BRIEFING_REMINDER_PREFIX$briefingAt"),
            briefingAlerts(onlySecond).map { it.id },
        )
    }

    @Test
    fun revisionsOptOutCancellationRecoveryStyleAndNoSnoozeOrCountdown() {
        val freshFeed = { outages: List<Outage>, revision: Long ->
            feed(outages = outages, checkedAt = briefingAt - hour, revision = revision)
        }
        val state =
            household(
                place =
                    place(
                        offsets = emptySet(),
                        feed = freshFeed(listOf(morning), 1),
                    ),
            )
        val queuedNow = briefingAt - 10 * minute
        val queued = state.alerts(queuedNow).single()
        assertEquals(briefingId(), queued.id)
        assertEquals(briefingAt, queued.at)

        assertTrue(state.dueAlerts(listOf(queued), briefingAt).isEmpty())
        assertEquals(listOf(queued), state.dueAlerts(listOf(queued), briefingAt + 1_000))
        assertTrue(state.dueAlerts(listOf(queued), briefingAt + 5 * minute).isEmpty())

        val revised =
            state.copy(
                places =
                    listOf(
                        place(
                            offsets = emptySet(),
                            feed = freshFeed(listOf(morning, overnight), 2),
                        ),
                    ),
            )
        val updated = revised.alerts(queuedNow).single()
        assertEquals(queued.id, updated.id)
        assertEquals(queued.at, updated.at)
        assertEquals(queued.title, updated.title)
        val en = Words(Language.EN)
        assertTrue(updated.body.contains(en.briefingCount(2)))
        assertTrue(updated.body.contains(en.briefingWindow(overnight)))

        val removedOne =
            revised.copy(
                places =
                    listOf(
                        place(
                            offsets = emptySet(),
                            feed = freshFeed(listOf(morning), 3),
                        ),
                    ),
            )
        val narrowed = removedOne.alerts(queuedNow).single()
        assertEquals(queued.id, narrowed.id)
        assertTrue(narrowed.body.contains(en.briefingCount(1)))

        val canceled =
            state.copy(
                places =
                    listOf(
                        place(
                            offsets = emptySet(),
                            feed = freshFeed(emptyList(), 4),
                        ),
                    ),
            )
        assertTrue(canceled.alerts(queuedNow).isEmpty())
        assertTrue(canceled.dueAlerts(listOf(queued), briefingAt + 1_000).isEmpty())

        val moved =
            state.copy(
                places =
                    listOf(
                        place(
                            offsets = emptySet(),
                            feed = freshFeed(listOf(dayAfterOutage), 5),
                        ),
                    ),
            )
        val movedBriefing = moved.alerts(queuedNow).single()
        assertEquals("0-$BRIEFING_REMINDER_PREFIX$nextBriefingAt", movedBriefing.id)
        assertEquals(nextBriefingAt, movedBriefing.at)
        assertTrue(moved.alerts(queuedNow).none { it.id == queued.id })
        assertTrue(moved.dueAlerts(listOf(queued), briefingAt + 1_000).isEmpty())

        val optedOut = state.withEveningBriefing(0, false)
        assertTrue(optedOut.alerts(queuedNow).isEmpty())
        assertTrue(optedOut.dueAlerts(listOf(queued), briefingAt + 1_000).isEmpty())
        val muted = state.copy(notify = false)
        assertTrue(muted.alerts(queuedNow).isEmpty())
        assertTrue(muted.dueAlerts(listOf(queued), briefingAt + 1_000).isEmpty())
        val chained = state.withEveningBriefing(0, false).withEveningBriefing(0, true)
        assertEquals(listOf(queued), chained.alerts(queuedNow))

        val styled = state.withReminderStyle(0, ReminderStyle.VIBRATE)
        assertEquals(ReminderStyle.VIBRATE, styled.reminderStyleForAlert(queued.id))
        assertEquals(queued, styled.alerts(queuedNow).single())
        val silent = styled.withReminderStyle(0, ReminderStyle.SILENT)
        assertEquals(ReminderStyle.SILENT, silent.reminderStyleForAlert(queued.id))

        val media =
            state.copy(
                places =
                    listOf(
                        place(
                            offsets = setOf(30, 5),
                            allowSnooze = true,
                            countdown = true,
                            feed = freshFeed(listOf(morning), 1),
                        ),
                    ),
            )
        val briefingAlert = briefingAlerts(media, at = queuedNow).single()
        assertNull(media.countdownTarget(briefingAlert, queuedNow))
        assertNull(media.countdownTarget(briefingAlert, briefingAt))
        assertNull(media.planSnooze(briefingAlert, queuedNow))
        assertNull(media.planSnooze(briefingAlert, briefingAt))
        assertFalse(media.canOfferSnooze(briefingAlert, queuedNow))

        val paused =
            state.copy(
                places =
                    listOf(
                        place(
                                offsets = emptySet(),
                                feed = freshFeed(listOf(morning), 1),
                            )
                            .copy(pausedUntil = briefingAt + minute),
                    ),
            )
        assertTrue(paused.dueAlerts(listOf(queued), briefingAt + 1_000).isEmpty())
        val quiet =
            state.copy(
                places =
                    listOf(
                        place(
                                offsets = emptySet(),
                                feed = freshFeed(listOf(morning), 1),
                            )
                            .copy(quietStart = 20 * 60, quietEnd = 21 * 60),
                    ),
            )
        assertTrue(quiet.dueAlerts(listOf(queued), briefingAt + 1_000).isEmpty())

        val skewed =
            state.copy(
                places =
                    listOf(
                        place(
                            offsets = emptySet(),
                            feed = feed(listOf(morning), checkedAt = briefingAt - 4 * hour),
                        ),
                    ),
            )
        val staleRecovered = skewed.dueAlerts(listOf(queued), briefingAt + 1_000).single()
        assertTrue(staleRecovered.body.contains(en.stale))
    }

    @Test
    fun quietHoursAndPauseApplyAtBriefingTimeAndPauseExpiresPerDay() {
        val quietAtStart =
            household(
                place =
                    place(
                            offsets = emptySet(),
                            feed = feed(listOf(morning)),
                        )
                        .copy(quietStart = 20 * 60, quietEnd = 21 * 60),
            )
        assertTrue(quietAtStart.alerts(now).isEmpty())

        val quietEndsAtBriefing =
            household(
                place =
                    place(
                            offsets = emptySet(),
                            feed = feed(listOf(morning)),
                        )
                        .copy(quietStart = 19 * 60, quietEnd = 20 * 60),
            )
        assertEquals(listOf(briefingId()), briefingAlerts(quietEndsAtBriefing).map { it.id })

        val pausedPast =
            household(
                place =
                    place(
                            offsets = emptySet(),
                            feed = feed(listOf(morning)),
                        )
                        .copy(pausedUntil = briefingAt + minute),
            )
        assertTrue(pausedPast.alerts(now).isEmpty())

        val pausedAtBoundary =
            household(
                place =
                    place(
                            offsets = emptySet(),
                            feed = feed(listOf(morning)),
                        )
                        .copy(pausedUntil = briefingAt),
            )
        assertEquals(listOf(briefingId()), briefingAlerts(pausedAtBoundary).map { it.id })

        val pauseExpires =
            household(
                place =
                    place(
                            offsets = emptySet(),
                            feed = feed(listOf(morning, dayAfterOutage)),
                        )
                        .copy(pausedUntil = nextDay + 12 * hour),
            )
        assertEquals(
            listOf("0-$BRIEFING_REMINDER_PREFIX$nextBriefingAt"),
            briefingAlerts(pauseExpires).map { it.id },
        )
    }

    @Test
    fun staleQualifierAndLocalizedOutput() {
        val en = Words(Language.EN)
        for (language in Language.entries) {
            val w = Words(language)
            val state =
                household(
                    place =
                        place(
                            offsets = emptySet(),
                            feed = feed(listOf(morning, overnight)),
                        ),
                    language = language,
                )
            val alert = briefingAlerts(state).single()
            assertEquals("${w.tomorrowOutagesTitle} · Home", alert.title)
            assertEquals(w.briefingBody(listOf(morning, overnight), stale = false), alert.body)
            assertTrue(alert.body.contains(w.briefingCount(2)))
            assertTrue(alert.body.contains(w.briefingWindow(morning)))
            assertTrue(alert.body.contains(w.briefingWindow(overnight)))
            assertTrue(alert.body.contains(w.briefingEnds))
            assertTrue(alert.body.contains(w.date(tehranDate(overnight.end))))
            assertFalse(alert.body.contains(w.stale))

            val demo =
                household(
                    place = place(offsets = emptySet(), feed = feed(listOf(morning, overnight))),
                    language = language,
                    demo = true,
                )
            assertEquals(
                "${w.sample} · ${w.tomorrowOutagesTitle} · Home",
                briefingAlerts(demo).single().title,
            )
        }
        for (values in
            listOf(
                Language.entries.map { Words(it).eveningBriefingTitle },
                Language.entries.map { Words(it).eveningBriefingNote },
                Language.entries.map { Words(it).tomorrowOutagesTitle },
                Language.entries.map { Words(it).briefingEnds },
                Language.entries.map { Words(it).briefingCount(2) },
            )) {
            assertEquals(3, values.toSet().size)
        }
        assertEquals("Tomorrow: 1 scheduled outage", en.briefingCount(1))
        assertEquals("Tomorrow: 2 scheduled outages", en.briefingCount(2))
        assertTrue(Words(Language.FA).briefingCount(2).contains("۲"))

        val staleStatus =
            household(place = place(offsets = emptySet(), feed = feed(status = SyncStatus.STALE)))
        assertEquals(
            "${en.stale} · ${en.briefingCount(2)} · ${en.briefingWindow(morning)} · ${en.briefingWindow(overnight)}",
            briefingAlerts(staleStatus).single().body,
        )
        val expired =
            household(place = place(offsets = emptySet(), feed = feed(status = SyncStatus.EXPIRED)))
        assertTrue(briefingAlerts(expired).single().body.startsWith("${en.stale} · "))
        val offline = household(place = place(offsets = emptySet()), offline = true)
        assertTrue(briefingAlerts(offline).single().body.startsWith("${en.stale} · "))

        val oldNow =
            household(
                place =
                    place(
                        offsets = emptySet(),
                        feed = feed(listOf(morning), checkedAt = now - STALE_MS),
                    ),
            )
        assertTrue(briefingAlerts(oldNow).single().body.startsWith("${en.stale} · "))

        val freshAtBriefing =
            household(
                place =
                    place(
                        offsets = emptySet(),
                        feed = feed(listOf(morning), checkedAt = briefingAt - 2 * hour),
                    ),
            )
        assertFalse(
            briefingAlerts(freshAtBriefing, at = briefingAt).single().body.contains(en.stale),
        )
        val oldAtBriefing =
            household(
                place =
                    place(
                        offsets = emptySet(),
                        feed = feed(listOf(morning), checkedAt = briefingAt - 4 * hour),
                    ),
            )
        assertTrue(
            briefingAlerts(oldAtBriefing, at = briefingAt)
                .single()
                .body
                .startsWith("${en.stale} · "),
        )
    }

    @Test
    fun healthPreviewUsesSharedAlertsIncludingBriefingOnlyAndEarliest() {
        val platform = FakePlatform()
        val briefingOnly =
            household(place = place(offsets = emptySet(), feed = feed(listOf(morning))))
        val info = reminderHealth(platform, briefingOnly, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, info.status)
        assertTrue(info.timingUsable)
        assertFalse(info.offsetsUsable)
        assertEquals(briefingAt, info.next?.at)
        assertEquals(ReminderKind.BRIEFING, info.next?.kind)
        assertEquals(listOf(morning), info.next?.outages)
        assertEquals(
            listOf("Next planned reminder · 11 Jul 2026 20:00"),
            reminderHealthLines(en(), info),
        )
        assertEquals(
            briefingId(),
            briefingOnly.alerts(now).single().id,
        )

        val freshStarts =
            household(
                place =
                    place(
                        offsets = setOf(30, 5),
                        feed = feed(listOf(morning), checkedAt = day + 18 * hour),
                    ),
            )
        val beforeBriefing = reminderHealth(platform, freshStarts, 0, now)!!
        assertEquals(ReminderHealthStatus.NEXT, beforeBriefing.status)
        assertEquals(briefingAt, beforeBriefing.next?.at)
        assertEquals(ReminderKind.BRIEFING, beforeBriefing.next?.kind)
        assertEquals(briefingAt, freshStarts.alerts(now).minOf { it.at })

        val afterBriefing = briefingAt + 1
        val later = reminderHealth(platform, freshStarts, 0, afterBriefing)!!
        assertEquals(ReminderHealthStatus.NEXT, later.status)
        assertEquals(nextDay + 8 * hour + 30 * minute, later.next?.at)
        assertEquals(ReminderKind.START, later.next?.kind)
        assertEquals(
            nextDay + 8 * hour + 30 * minute,
            freshStarts.alerts(afterBriefing).minOf { it.at },
        )

        val todayOutage = Outage("today", day + 18 * hour, day + 21 * hour)
        val mixed =
            household(
                place =
                    place(
                        offsets = emptySet(),
                        remindAtEnd = true,
                        feed = feed(listOf(todayOutage, morning), checkedAt = day + 18 * hour),
                    ),
            )
        val mixedInfo = reminderHealth(platform, mixed, 0, now)!!
        assertEquals(briefingAt, mixedInfo.next?.at)
        assertEquals(ReminderKind.BRIEFING, mixedInfo.next?.kind)
        val afterMixInfo = reminderHealth(platform, mixed, 0, briefingAt + 1)!!
        assertEquals(day + 21 * hour, afterMixInfo.next?.at)
        assertEquals(ReminderKind.END, afterMixInfo.next?.kind)

        val quiet =
            household(
                place =
                    place(
                            offsets = emptySet(),
                            feed = feed(listOf(morning)),
                        )
                        .copy(quietStart = 20 * 60, quietEnd = 21 * 60),
            )
        val quietInfo = reminderHealth(platform, quiet, 0, now)!!
        assertEquals(ReminderHealthStatus.NONE_DUE, quietInfo.status)
        assertTrue(quietInfo.timingUsable)
        assertNull(quietInfo.next)
        assertTrue(quiet.alerts(now).isEmpty())

        val paused =
            household(
                place =
                    place(
                            offsets = emptySet(),
                            feed = feed(listOf(morning)),
                        )
                        .copy(pausedUntil = briefingAt + minute),
            )
        assertEquals(
            ReminderHealthStatus.NONE_DUE,
            reminderHealth(platform, paused, 0, now)?.status,
        )
        assertTrue(paused.alerts(now).isEmpty())

        val stale =
            household(
                place =
                    place(
                        offsets = emptySet(),
                        feed = feed(listOf(morning), status = SyncStatus.STALE),
                    ),
            )
        val staleInfo = reminderHealth(platform, stale, 0, now)!!
        assertEquals(ReminderHealthStatus.STALE, staleInfo.status)
        assertEquals(briefingAt, staleInfo.next?.at)
        assertEquals(
            listOf(
                "Out of date",
                "Next reminder in saved schedule · 11 Jul 2026 20:00",
            ),
            reminderHealthLines(en(), staleInfo),
        )

        val none = household(place = place(offsets = emptySet(), feed = feed(emptyList())))
        val noneInfo = reminderHealth(platform, none, 0, now)!!
        assertEquals(ReminderHealthStatus.NONE_DUE, noneInfo.status)
        assertTrue(noneInfo.timingUsable)
        assertNull(noneInfo.next)
        assertTrue(none.alerts(now).isEmpty())

        val off = household(place = place(eveningBriefing = false, offsets = emptySet()))
        assertEquals(
            ReminderHealthStatus.NO_TIMING,
            reminderHealth(platform, off, 0, now)?.status,
        )

        val firstHome = place(name = "First", offsets = emptySet(), feed = feed(listOf(morning)))
        val secondHome =
            place(
                name = "Second",
                eveningBriefing = false,
                offsets = setOf(30, 5),
                feed = feed(listOf(morning)),
            )
        val homes = household(places = listOf(firstHome, secondHome))
        val allAlerts = homes.alerts(now)
        for (index in 0..1) {
            val homeInfo = reminderHealth(platform, homes, index, now)!!
            assertEquals(
                allAlerts.filter { it.id.startsWith("$index-") }.minOfOrNull { it.at },
                homeInfo.next?.at,
                "home $index",
            )
        }
    }

    private fun en() = Words(Language.EN)
}
