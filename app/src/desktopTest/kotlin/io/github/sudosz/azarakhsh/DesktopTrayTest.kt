package io.github.sudosz.azarakhsh

import java.util.prefs.Preferences
import kotlin.test.*
import kotlinx.datetime.LocalDate

class DesktopTrayTest {
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day0 = LocalDate(2026, 7, 11)
    private val day2 = LocalDate(2026, 7, 13)
    private val day = dayStart(day0)
    private val now = day + 17 * hour

    private fun place(
        outages: List<Outage>,
        checkedAt: Long = day + 16 * hour,
        status: SyncStatus = SyncStatus.FRESH,
        name: String = "Private villa",
        account: Account? = Account("SECRET-TOKEN-777", "9998887776665"),
    ) =
        Place(
            feed = Feed(Schedule(1, checkedAt, day, dayStart(day2), outages), status),
            name = name,
            account = account,
        )

    private fun assertPrivateAbsent(text: String, vararg secrets: String) {
        secrets.forEach { secret -> assertFalse(text.contains(secret), text) }
    }

    @Test
    fun trayStatusIsOffByDefaultPersistsOnlyBooleanAndSkipsUnsupported() {
        val prefs =
            Preferences.userRoot().node("io/github/sudosz/azarakhsh-test-tray").apply { clear() }
        try {
            assertFalse(trayStatusEnabled(prefs))
            assertTrue(prefs.keys().isEmpty())

            setTrayStatusEnabled(prefs, true)
            assertTrue(trayStatusEnabled(prefs))
            assertContentEquals(arrayOf(TRAY_STATUS_KEY), prefs.keys())

            setTrayStatusEnabled(prefs, false)
            assertFalse(trayStatusEnabled(prefs))
            assertContentEquals(arrayOf(TRAY_STATUS_KEY), prefs.keys())
        } finally {
            prefs.removeNode()
        }

        val state =
            Household(
                language = Language.EN,
                places = listOf(place(emptyList())),
            )
        assertNull(trayStatusView(state, enabled = false, supported = true, now))
        assertNull(trayStatusView(state, enabled = true, supported = false, now))
        assertNotNull(trayStatusView(state, enabled = true, supported = true, now))
        val empty = trayStatusView(null, enabled = true, supported = true, now)
        assertEquals(Words(Language.FA).noSchedule, empty?.headline)
        assertEquals("Azarakhsh", trayStatusTooltip(null, "Azarakhsh"))
    }

    @Test
    fun trayStatusReusesWidgetViewAndNeverExposesPrivateData() {
        val outage = Outage("private-outage-id", day + 18 * hour, day + 19 * hour)
        val state =
            Household(
                language = Language.EN,
                places = listOf(place(listOf(outage))),
            )
        val view = assertNotNull(trayStatusView(state, true, true, now))
        assertEquals("Home 1 · 11 Jul 2026 \u206618:00\u2069 – \u206619:00\u2069", view.headline)
        assertEquals("Last checked · 11 Jul 2026 16:00", view.checked)
        assertNull(view.status)
        val tooltip = trayStatusTooltip(view, "Azarakhsh")
        assertEquals(view.description, tooltip)
        val lines = trayStatusLines(view)
        assertEquals(listOf(view.headline, view.checked), lines)
        assertPrivateAbsent(
            tooltip + "\n" + lines.joinToString("\n"),
            "Private villa",
            "SECRET-TOKEN-777",
            "9998887776665",
            "private-outage-id",
        )

        assertEquals("نمایش وضعیت خاموشی در سینی", Words(Language.FA).trayStatus)
        assertEquals("Show outage status in tray", Words(Language.EN).trayStatus)
        assertEquals("Kesinti durumunu tepside göster", Words(Language.TR).trayStatus)
    }

    @Test
    fun trayStatusRefreshesAcrossEndAndStaleBoundariesWithoutSavedStateChanges() {
        val checkedAt = day + 16 * hour
        val outage = Outage("aging", day + 17 * hour, day + 18 * hour)
        val state =
            Household(
                language = Language.EN,
                places = listOf(place(listOf(outage), checkedAt = checkedAt)),
            )
        val before = state.copy()

        val shown = assertNotNull(trayStatusView(state, true, true, day + 17 * hour + 30 * minute))
        assertTrue(shown.headline.startsWith("Home 1 · "), shown.headline)
        assertNull(shown.status)

        val ended = assertNotNull(trayStatusView(state, true, true, day + 18 * hour))
        assertEquals("None reported", ended.headline)
        assertNull(ended.status)
        assertEquals("Last checked · 11 Jul 2026 16:00", ended.checked)

        val justFresh = assertNotNull(trayStatusView(state, true, true, checkedAt + STALE_MS - 1))
        assertEquals("None reported", justFresh.headline)
        assertNull(justFresh.status)

        val stale = assertNotNull(trayStatusView(state, true, true, checkedAt + STALE_MS))
        assertEquals("Schedule unavailable", stale.headline)
        assertEquals("Out of date", stale.status)
        assertEquals(
            listOf("Schedule unavailable", "Out of date", "Last checked · 11 Jul 2026 16:00"),
            trayStatusLines(stale),
        )
        assertEquals(stale.description, trayStatusTooltip(stale, "Azarakhsh"))
        assertEquals(before, state)
    }

    @Test
    fun trayStatusMenuLinesIncludeDemoAndOfflineStates() {
        val demo = Household(language = Language.FA).simulate(now)
        val demoView = assertNotNull(trayStatusView(demo, true, true, now))
        assertTrue(trayStatusLines(demoView).contains("دادهٔ نمونه"))

        val outage = Outage("offline", day + 18 * hour, day + 19 * hour)
        val offline =
            Household(
                language = Language.EN,
                places = listOf(place(listOf(outage))),
                offline = true,
            )
        val offlineView = assertNotNull(trayStatusView(offline, true, true, now))
        assertTrue(trayStatusLines(offlineView).contains("Offline"))
        assertNull(trayStatusLines(null).firstOrNull())
    }
}
