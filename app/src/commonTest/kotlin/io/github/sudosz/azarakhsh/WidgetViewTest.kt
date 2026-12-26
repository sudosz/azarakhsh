package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate

class WidgetViewTest {
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day0 = LocalDate(2026, 7, 11)
    private val day1 = LocalDate(2026, 7, 12)
    private val day2 = LocalDate(2026, 7, 13)
    private val startOfDay = dayStart(day0)
    private val nextDay = dayStart(day1)
    private val now = startOfDay + 17 * hour
    private val checked = startOfDay + 16 * hour

    private fun place(
        outages: List<Outage>,
        status: SyncStatus = SyncStatus.FRESH,
        checkedAt: Long = checked,
        from: Long = startOfDay,
        until: Long = dayStart(day2),
        name: String = "Private villa",
        account: Account? = Account(token = "SECRET-TOKEN-123", bill = "1234567890123"),
    ) =
        Place(
            feed = Feed(Schedule(1, checkedAt, from, until, outages), status),
            name = name,
            account = account,
        )

    private fun state(
        places: List<Place>,
        language: Language = Language.EN,
        offline: Boolean = false,
        demo: Boolean = false,
    ) =
        Household(
            language = language,
            places = places,
            offline = offline,
            demo = demo,
        )

    private fun assertNoPrivateData(view: WidgetView, vararg secrets: String) {
        val rendered =
            listOfNotNull(
                    view.title,
                    view.demo,
                    view.headline,
                    view.status,
                    view.checked,
                    view.description,
                )
                .joinToString("\n")
        secrets.forEach { secret -> assertFalse(rendered.contains(secret), rendered) }
    }

    @Test
    fun freshWindowShowsTehranDateTimeOvernightAndGenericHomeNumber() {
        val overnight = Outage("provider-secret-id", startOfDay + 23 * hour, nextDay + hour)
        val view = widgetView(state(listOf(place(listOf(overnight)))), now)

        assertEquals("Azarakhsh", view.title)
        assertNull(view.demo)
        assertNull(view.status)
        assertEquals(
            "Home 1 · 11 Jul 2026 \u206623:00\u2069 – \u206601:00\u2069 (ends 12 Jul 2026)",
            view.headline,
        )
        assertEquals("Last checked · 11 Jul 2026 16:00", view.checked)
        assertEquals(
            "${view.title} · ${view.headline} · ${view.checked}",
            view.description,
        )
        assertNoPrivateData(
            view,
            "Private villa",
            "SECRET-TOKEN-123",
            "1234567890123",
            "provider-secret-id",
        )

        val sameDay = Outage("same-day", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val sameDayView = widgetView(state(listOf(place(listOf(sameDay)))), now)
        assertEquals(
            "Home 1 · 11 Jul 2026 \u206618:00\u2069 – \u206619:00\u2069",
            sameDayView.headline,
        )
        assertFalse(sameDayView.headline.contains("ends"))
    }

    @Test
    fun localizedPersianTurkishAndDemoLabel() {
        val outage = Outage("localized", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val fa =
            widgetView(
                state(listOf(place(listOf(outage))), language = Language.FA),
                now,
            )
        assertEquals("آذرخش", fa.title)
        assertTrue(fa.headline.startsWith("خانه ۱ · "), fa.headline)
        assertTrue(fa.headline.contains("۱۸:۰۰"), fa.headline)
        assertTrue(fa.headline.contains("۱۹:۰۰"), fa.headline)
        assertTrue(fa.checked!!.startsWith("آخرین بررسی · "), fa.checked)
        assertFalse(fa.headline.contains("Home 1"))
        assertNoPrivateData(fa, "Private villa", "SECRET-TOKEN-123", "1234567890123")

        val tr =
            widgetView(
                state(listOf(place(listOf(outage))), language = Language.TR),
                now,
            )
        assertTrue(tr.headline.startsWith("Ev 1 · "), tr.headline)
        assertTrue(tr.headline.contains("18:00"), tr.headline)
        assertTrue(tr.headline.contains("19:00"), tr.headline)
        assertTrue(tr.checked!!.startsWith("Son kontrol · "), tr.checked)

        val demo = Household(language = Language.EN).simulate(now)
        val demoView = widgetView(demo, now)
        assertEquals("Sample data", demoView.demo)
        assertTrue(demoView.headline.startsWith("Home 1 · "), demoView.headline)
        assertTrue(demoView.description.contains("Sample data"), demoView.description)

        val faDemo = widgetView(demo.copy(language = Language.FA), now)
        assertEquals("دادهٔ نمونه", faDemo.demo)
    }

    @Test
    fun selectionBoundariesMultipleHomesAndStaleBoundary() {
        val endingNow = Outage("ending", now - hour, now)
        val none = widgetView(state(listOf(place(listOf(endingNow)))), now)
        assertEquals("None reported", none.headline)
        assertNull(none.status)

        val startingNow = Outage("starting", now, now + hour)
        val active = widgetView(state(listOf(place(listOf(startingNow)))), now)
        assertTrue(active.headline.startsWith("Home 1 · "), active.headline)
        assertTrue(active.headline.contains("17:00"), active.headline)
        assertTrue(active.headline.contains("18:00"), active.headline)

        val earlier = Outage("earlier", now + hour, now + 2 * hour)
        val later = Outage("later", now + 2 * hour, now + 3 * hour)
        val tied = Outage("tied", now + hour, now + 2 * hour)
        val multi =
            widgetView(
                state(
                    listOf(
                        place(listOf(later), name = "Secret A"),
                        place(listOf(earlier), name = "Secret B"),
                        place(listOf(tied), name = "Secret C"),
                    ),
                ),
                now,
            )
        assertEquals(
            "Home 2 · 11 Jul 2026 \u206618:00\u2069 – \u206619:00\u2069",
            multi.headline,
        )
        assertNoPrivateData(multi, "Secret A", "Secret B", "Secret C")
        assertFalse(multi.headline.contains("Home 1"))
        assertFalse(multi.headline.contains("Home 3"))

        val freshBoundary =
            place(
                listOf(Outage("future", now + hour, now + 2 * hour)),
                checkedAt = now - STALE_MS + 1,
            )
        assertNull(widgetView(state(listOf(freshBoundary)), now).status)
        val staleBoundary =
            freshBoundary.copy(
                feed =
                    freshBoundary.feed.copy(
                        schedule = freshBoundary.feed.schedule!!.copy(checkedAt = now - STALE_MS),
                    ),
            )
        val staleView = widgetView(state(listOf(staleBoundary)), now)
        assertEquals("Out of date", staleView.status)
        assertTrue(staleView.headline.startsWith("Home 1 · "), staleView.headline)

        val emptySchedule = place(emptyList(), checkedAt = now - minute, until = now + hour)
        val beforeExpiry = widgetView(state(listOf(emptySchedule)), now)
        assertEquals("None reported", beforeExpiry.headline)
        assertNull(beforeExpiry.status)
        val atExpiry = widgetView(state(listOf(emptySchedule)), now + hour)
        assertEquals("Schedule unavailable", atExpiry.headline)
        assertEquals("Out of date", atExpiry.status)
    }

    @Test
    fun staleOfflineAndUnavailableVersusNoneAreHonest() {
        val outage = Outage("window", startOfDay + 18 * hour, startOfDay + 19 * hour)

        val staleFeed = place(listOf(outage), checkedAt = now - STALE_MS)
        val stale = widgetView(state(listOf(staleFeed)), now)
        assertTrue(stale.headline.startsWith("Home 1 · "), stale.headline)
        assertEquals("Out of date", stale.status)
        assertEquals("Last checked · 11 Jul 2026 14:00", stale.checked)

        val statusStale = place(listOf(outage), status = SyncStatus.STALE)
        assertEquals("Out of date", widgetView(state(listOf(statusStale)), now).status)

        val freshOffline = place(listOf(outage), checkedAt = now - minute)
        val offline = widgetView(state(listOf(freshOffline), offline = true), now)
        assertTrue(offline.headline.startsWith("Home 1 · "), offline.headline)
        assertEquals("Offline", offline.status)

        val offlineStale = widgetView(state(listOf(staleFeed), offline = true), now)
        assertEquals("Offline · Out of date", offlineStale.status)

        val freshEmpty = place(emptyList(), checkedAt = now - minute)
        val none = widgetView(state(listOf(freshEmpty)), now)
        assertEquals("None reported", none.headline)
        assertNull(none.status)
        assertNotNull(none.checked)

        val staleEmpty = place(emptyList(), checkedAt = now - STALE_MS)
        val unavailableStale = widgetView(state(listOf(staleEmpty)), now)
        assertEquals("Schedule unavailable", unavailableStale.headline)
        assertEquals("Out of date", unavailableStale.status)
        assertEquals("Last checked · 11 Jul 2026 14:00", unavailableStale.checked)

        val offlineEmpty = widgetView(state(listOf(freshEmpty), offline = true), now)
        assertEquals("Schedule unavailable", offlineEmpty.headline)
        assertEquals("Offline", offlineEmpty.status)

        val unknown = Place(Feed(schedule = null, status = SyncStatus.UNKNOWN))
        val unavailable = widgetView(state(listOf(unknown)), now)
        assertEquals("Schedule unavailable", unavailable.headline)
        assertNull(unavailable.status)
        assertNull(unavailable.checked)
        val revoked = Place(Feed(schedule = null, status = SyncStatus.REVOKED))
        assertEquals("Schedule unavailable", widgetView(state(listOf(revoked)), now).headline)

        val mixedAvailable =
            widgetView(
                state(listOf(freshEmpty, staleEmpty)),
                now,
            )
        assertEquals("Schedule unavailable", mixedAvailable.headline)
        assertEquals("Out of date", mixedAvailable.status)

        val mixedMissing =
            widgetView(
                state(listOf(freshEmpty, unknown)),
                now,
            )
        assertEquals("Schedule unavailable", mixedMissing.headline)

        val allFreshEmpty =
            widgetView(
                state(listOf(freshEmpty, freshEmpty.copy(name = "Second"))),
                now,
            )
        assertEquals("None reported", allFreshEmpty.headline)
        assertNull(allFreshEmpty.status)
    }

    @Test
    fun removalAndDisconnectClearHomeAndBoundariesStayDeterministic() {
        val firstOutage = Outage("first-secret", now + hour, now + 2 * hour)
        val secondOutage = Outage("second-secret", now + 2 * hour, now + 3 * hour)
        val first =
            place(
                listOf(firstOutage),
                name = "Private first",
                account = Account("token-first", "1111111111111"),
            )
        val second =
            place(
                listOf(secondOutage),
                name = "Private second",
                account = Account("token-second", "2222222222222"),
            )
        val initial = state(listOf(first, second))
        val initialView = widgetView(initial, now)
        assertTrue(initialView.headline.startsWith("Home 1 · "), initialView.headline)
        assertNoPrivateData(
            initialView,
            "Private first",
            "Private second",
            "token-first",
            "token-second",
            "1111111111111",
            "2222222222222",
            "first-secret",
            "second-secret",
        )

        val removed = state(listOf(second))
        val removedView = widgetView(removed, now)
        assertTrue(removedView.headline.startsWith("Home 1 · "), removedView.headline)
        assertTrue(removedView.headline.contains("19:00"), removedView.headline)
        assertTrue(removedView.headline.contains("20:00"), removedView.headline)
        assertNoPrivateData(
            removedView,
            "Private first",
            "Private second",
            "token-first",
            "token-second",
            "first-secret",
        )

        val disconnected = widgetView(initial.reset(), now)
        assertEquals("Schedule unavailable", disconnected.headline)
        assertNull(disconnected.checked)
        assertNull(disconnected.status)
        assertNoPrivateData(
            disconnected,
            "Private first",
            "Private second",
            "token-first",
            "token-second",
            "1111111111111",
            "2222222222222",
        )

        assertEquals(initialView, widgetView(initial, now))
    }

    @Test
    fun advancingClockWithoutSavedStateChangesCrossesEndAndStaleBoundaries() {
        val checkedAt = startOfDay + 16 * hour
        val outage = Outage("aging", startOfDay + 17 * hour, startOfDay + 18 * hour)
        val state = state(listOf(place(listOf(outage), checkedAt = checkedAt)))
        val unchanged = state.copy()
        val beforeEnd = startOfDay + 17 * hour + 30 * minute
        val atEnd = startOfDay + 18 * hour
        val beforeStale = checkedAt + STALE_MS - 1
        val atStale = checkedAt + STALE_MS

        val shown = widgetView(state, beforeEnd)
        assertTrue(shown.headline.startsWith("Home 1 · "), shown.headline)
        assertNull(shown.status)

        val ended = widgetView(state, atEnd)
        assertEquals("None reported", ended.headline)
        assertNull(ended.status)
        assertEquals("Last checked · 11 Jul 2026 16:00", ended.checked)

        val justFresh = widgetView(state, beforeStale)
        assertEquals("None reported", justFresh.headline)
        assertNull(justFresh.status)
        assertEquals("Last checked · 11 Jul 2026 16:00", justFresh.checked)

        val stale = widgetView(state, atStale)
        assertEquals("Schedule unavailable", stale.headline)
        assertEquals("Out of date", stale.status)
        assertEquals("Last checked · 11 Jul 2026 16:00", stale.checked)

        assertEquals(unchanged, state)
    }

    @Test
    fun allFreshMultiHomeNoWindowReportsOldestRelevantLastCheck() {
        val older = place(emptyList(), checkedAt = startOfDay + 15 * hour, name = "Older")
        val newer = place(emptyList(), checkedAt = startOfDay + 16 * hour, name = "Newer")
        val state = state(listOf(newer, older))
        val justFresh = widgetView(state, startOfDay + 18 * hour - 1)
        assertEquals("None reported", justFresh.headline)
        assertNull(justFresh.status)
        assertEquals("Last checked · 11 Jul 2026 15:00", justFresh.checked)

        val oldestStale = widgetView(state, startOfDay + 18 * hour)
        assertEquals("Schedule unavailable", oldestStale.headline)
        assertEquals("Out of date", oldestStale.status)
        assertEquals("Last checked · 11 Jul 2026 15:00", oldestStale.checked)
    }
}
