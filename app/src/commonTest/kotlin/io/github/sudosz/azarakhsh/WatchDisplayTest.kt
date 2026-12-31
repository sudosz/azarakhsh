package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate

class WatchDisplayTest {
    private val hour = 60 * 60_000L
    private val day = dayStart(LocalDate(2026, 7, 11))
    private val now = day + 10 * hour

    private fun providerPlace(
        outages: List<Outage>,
        status: SyncStatus = SyncStatus.FRESH,
        checkedAt: Long = now - 5 * 60_000L,
        until: Long = day + 24 * hour,
        name: String = "Private villa",
        bill: String = "1234567890123",
    ) =
        Place(
            feed =
                Feed(
                    Schedule(
                        revision = 1,
                        checkedAt = checkedAt,
                        from = day,
                        until = until,
                        outages = outages,
                    ),
                    status,
                ),
            name = name,
            account = Account(token = "SECRET-TOKEN", bill = bill),
        )

    @Test
    fun emptyHouseholdEmitsNullPayload() {
        assertNull(Household(language = Language.EN).watchDisplayPayload(now))
    }

    @Test
    fun singleAndMultiHomePayloadsUseGenericNumbersAndNoPrivateFields() {
        val start = now + 2 * hour
        val end = start + 2 * hour
        val single =
            Household(
                language = Language.FA,
                demo = true,
                places = listOf(providerPlace(listOf(Outage("secret-id", start, end)))),
            )
        val singlePayload = single.watchDisplayPayload(now)
        assertNotNull(singlePayload)
        assertEquals(WATCH_DISPLAY_VERSION, singlePayload.version)
        assertEquals(Language.FA, singlePayload.language)
        assertTrue(singlePayload.sample)
        assertEquals(0, singlePayload.homeNumber)
        assertEquals(WatchDisplaySource.PROVIDER, singlePayload.source)
        assertEquals(WatchDisplayStatus.OK, singlePayload.status)
        assertEquals(start, singlePayload.windowStart)
        assertEquals(end, singlePayload.windowEnd)
        assertEquals(now - 5 * 60_000L, singlePayload.checkedAt)
        assertEquals(day + 24 * hour, singlePayload.validUntil)
        val serialized = singlePayload.toString()
        assertFalse(serialized.contains("Private villa"))
        assertFalse(serialized.contains("SECRET-TOKEN"))
        assertFalse(serialized.contains("1234567890123"))
        assertFalse(serialized.contains("secret-id"))

        val secondStart = now + hour
        val secondEnd = secondStart + hour
        val multi =
            Household(
                language = Language.EN,
                places =
                    listOf(
                        providerPlace(listOf(Outage("first", now + 5 * hour, now + 6 * hour))),
                        providerPlace(
                            listOf(Outage("second", secondStart, secondEnd)),
                            name = "Shop",
                        ),
                    ),
            )
        val multiPayload = multi.watchDisplayPayload(now)
        assertNotNull(multiPayload)
        assertEquals(2, multiPayload.homeNumber)
        assertEquals(secondStart, multiPayload.windowStart)
        assertEquals(secondEnd, multiPayload.windowEnd)
        assertTrue(watchSummary(multi, now).startsWith("Home 2 · "))
    }

    @Test
    fun reportsEmptyNoScheduleStaleOfflineAndManualAccurately() {
        val noSchedule = Household(language = Language.EN, places = listOf(Place(feed = Feed())))
        val nonePayload = noSchedule.watchDisplayPayload(now)
        assertNotNull(nonePayload)
        assertEquals(WatchDisplaySource.NONE, nonePayload.source)
        assertEquals(WatchDisplayStatus.NO_SCHEDULE, nonePayload.status)
        assertEquals(0L, nonePayload.checkedAt)
        assertEquals(0L, nonePayload.windowStart)

        val emptyFresh =
            Household(language = Language.TR, places = listOf(providerPlace(emptyList())))
        val emptyPayload = emptyFresh.watchDisplayPayload(now)
        assertNotNull(emptyPayload)
        assertEquals(WatchDisplaySource.PROVIDER, emptyPayload.source)
        assertEquals(WatchDisplayStatus.EMPTY, emptyPayload.status)
        assertEquals(0L, emptyPayload.windowStart)
        assertEquals(0L, emptyPayload.windowEnd)

        val windowStart = now + 30 * 60_000L
        val windowEnd = windowStart + 90 * 60_000L
        val stale =
            Household(
                language = Language.EN,
                places =
                    listOf(
                        providerPlace(
                            listOf(Outage("w1", windowStart, windowEnd)),
                            checkedAt = now - STALE_MS,
                        ),
                    ),
            )
        val stalePayload = stale.watchDisplayPayload(now)
        assertNotNull(stalePayload)
        assertEquals(WatchDisplayStatus.STALE, stalePayload.status)
        assertEquals(windowStart, stalePayload.windowStart)

        val offline = stale.copy(offline = true)
        val offlinePayload = offline.watchDisplayPayload(now)
        assertNotNull(offlinePayload)
        assertEquals(WatchDisplayStatus.OFFLINE, offlinePayload.status)
        assertEquals(windowStart, offlinePayload.windowStart)

        val manual =
            Household(
                language = Language.FA,
                places =
                    listOf(
                        Place(
                            feed = Feed(),
                            useManual = true,
                            manualSchedule =
                                ManualSchedule(
                                    dated =
                                        listOf(
                                            DatedInterval(
                                                "2026-07-11",
                                                ManualInterval(12 * 60, 14 * 60),
                                            ),
                                        ),
                                ),
                        ),
                    ),
            )
        val manualPayload = manual.watchDisplayPayload(now)
        assertNotNull(manualPayload)
        assertEquals(WatchDisplaySource.MANUAL, manualPayload.source)
        assertEquals(WatchDisplayStatus.OK, manualPayload.status)
        assertEquals(0L, manualPayload.checkedAt)
        assertEquals(0L, manualPayload.validUntil)
        assertEquals(day + 12 * hour, manualPayload.windowStart)
        assertEquals(day + 14 * hour, manualPayload.windowEnd)
    }

    @Test
    fun activeWindowAndOutOfRangeHomeNumberAreHandledSafely() {
        val activeStart = now - 15 * 60_000L
        val activeEnd = now + 45 * 60_000L
        val active =
            Household(
                language = Language.EN,
                places = listOf(providerPlace(listOf(Outage("a", activeStart, activeEnd)))),
            )
        val activePayload = active.watchDisplayPayload(now)
        assertNotNull(activePayload)
        assertEquals(activeStart, activePayload.windowStart)
        assertEquals(activeEnd, activePayload.windowEnd)

        val manyPlaces =
            List(101) { idx ->
                providerPlace(
                    if (idx == 100) {
                        listOf(Outage("o", now + hour, now + 2 * hour))
                    } else {
                        emptyList()
                    },
                )
            }
        val capped = Household(language = Language.EN, places = manyPlaces).watchDisplayPayload(now)
        assertNotNull(capped)
        assertEquals(0, capped.homeNumber)
    }
}
