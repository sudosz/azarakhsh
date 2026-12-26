package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ScheduleChangesTest {
    private class Device(initial: String? = null, var allowed: Boolean = true) : Platform {
        var data: String? = initial
        var alerts = emptyList<Alert>()
        var notifications = mutableListOf<Pair<String, String>>()
        override val canConnect = true

        override fun enabled() = allowed

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) {
            this.alerts = alerts
        }

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) {
            notifications += title to body
        }
    }

    private val base = nowMs()
    private val en = Words(Language.EN)

    private fun schedule(
        revision: Long,
        outages: List<Outage>,
        checkedAt: Long = base - 30 * MINUTE,
        from: Long = base - DAY,
        until: Long = base + 7 * DAY,
    ) = Schedule(revision, checkedAt, from, until, outages)

    private fun freshPlace(
        name: String,
        feed: Feed,
        detailed: Boolean = true,
        bill: String = BILL_A,
        token: String = "secret-token",
        quietStart: Int? = null,
        quietEnd: Int? = null,
        pausedUntil: Long? = null,
        offsets: Set<Int> = setOf(30, 5),
    ) =
        Place(
            feed,
            offsets = offsets,
            account = Account(token, bill),
            name = name,
            quietStart = quietStart,
            quietEnd = quietEnd,
            pausedUntil = pausedUntil,
            detailedChangeNotices = detailed,
        )

    @Test
    fun detailedChangeNoticesDefaultOffPersistAndTogglePerHome() {
        assertFalse(Place(Feed()).detailedChangeNotices)
        val legacy = load(Device("""{"language":"TR","places":[{"feed":{}}]}"""))
        assertFalse(legacy.places.single().detailedChangeNotices)
        assertEquals(Language.TR, legacy.language)

        val outage = Outage("old-1", base + 2 * HOUR, base + 4 * HOUR)
        val first =
            freshPlace(
                    name = "First",
                    feed = Feed(schedule(1, listOf(outage)), SyncStatus.FRESH),
                    detailed = true,
                    quietStart = 22 * 60,
                    quietEnd = 7 * 60,
                    pausedUntil = base - 2 * HOUR,
                    offsets = setOf(15, 5),
                )
                .copy(
                    reminderStyle = ReminderStyle.VIBRATE,
                    showCountdown = true,
                    allowSnooze = true,
                    remindAtEnd = true,
                    eveningBriefing = true,
                )
        val second = freshPlace(name = "Second", feed = Feed(), detailed = false, bill = BILL_B)
        val state =
            Household(
                language = Language.TR,
                light = true,
                places = listOf(first, second),
                notify = true,
                theme = ThemeMode.LIGHT,
            )
        val device = Device()
        save(device, state)
        val restored = load(device)
        assertEquals(state.language, restored.language)
        assertEquals(state.light, restored.light)
        assertEquals(state.theme, restored.theme)
        assertEquals(state.notify, restored.notify)
        assertEquals(2, restored.places.size)
        assertEquals(first.copy(account = null), restored.places[0].copy(account = null))
        assertEquals(second.copy(account = null), restored.places[1].copy(account = null))
        assertEquals("secret-token", restored.places[0].account?.token)
        assertEquals(BILL_A, restored.places[0].account?.bill)
        assertEquals("secret-token", restored.places[1].account?.token)
        assertEquals(BILL_B, restored.places[1].account?.bill)
        assertTrue(restored.places[0].detailedChangeNotices)
        assertFalse(restored.places[1].detailedChangeNotices)
        val json = Json.encodeToString(state)
        val roundTrip = Json.decodeFromString<Household>(json)
        assertEquals(json, Json.encodeToString(roundTrip))
        assertTrue(roundTrip.places[0].detailedChangeNotices)
        assertFalse(roundTrip.places[1].detailedChangeNotices)

        val disabled = state.withDetailedChangeNotices(0, false)
        assertEquals(first.copy(detailedChangeNotices = false), disabled.places[0])
        assertEquals(second, disabled.places[1])
        assertSame(disabled, disabled.withDetailedChangeNotices(0, false))
        assertSame(state, state.withDetailedChangeNotices(-1, false))
        assertSame(state, state.withDetailedChangeNotices(2, false))
        assertEquals(state, disabled.withDetailedChangeNotices(0, true))
        val enabled = disabled.withDetailedChangeNotices(1, true)
        assertEquals(second.copy(detailedChangeNotices = true), enabled.places[1])
        assertEquals(first.copy(detailedChangeNotices = false), enabled.places[0])
    }

    @Test
    fun disabledDetailedNoticesPreserveGenericScheduleChangeAlert() = runTest {
        val device = Device()
        val old = Outage("old", base + 2 * HOUR, base + 4 * HOUR)
        val place =
            freshPlace(
                name = "Villa",
                feed = Feed(schedule(1, listOf(old)), SyncStatus.FRESH),
                detailed = false,
            )
        save(device, Household(language = Language.EN, places = listOf(place), notify = true))
        val moved = old.copy(start = base + 3 * HOUR, end = base + 5 * HOUR)
        syncWithFetcher(device) { _, _ ->
            FetchResult(Update.Snapshot(schedule(2, listOf(moved), checkedAt = base)))
        }

        assertEquals(listOf(en.changeAlert to en.changed), device.notifications)
        assertFalse(load(device).places.single().detailedChangeNotices)
        assertEquals(SyncStatus.FRESH, load(device).places.single().feed.status)
    }

    @Test
    fun acceptedCompleteChangeDescribesMovedAndCanceledWindowsWithoutIds() = runTest {
        val device = Device()
        val unchanged = Outage("2026-07-11-9", base + 10 * HOUR, base + 12 * HOUR)
        val movedOld = Outage("2026-07-11-1", base + 2 * HOUR, base + 4 * HOUR)
        val canceled = Outage("2026-07-11-2", base + 6 * HOUR, base + 8 * HOUR)
        val place =
            freshPlace(
                name = "Villa",
                feed = Feed(schedule(1, listOf(unchanged, movedOld, canceled)), SyncStatus.FRESH),
                detailed = true,
            )
        save(device, Household(language = Language.EN, places = listOf(place), notify = true))
        val movedNew = movedOld.copy(start = base + 3 * HOUR, end = base + 5 * HOUR)
        val incoming = schedule(2, listOf(unchanged, movedNew), checkedAt = base)
        syncWithFetcher(device) { _, _ -> FetchResult(Update.Snapshot(incoming)) }

        val expected =
            listOf(en.changeMoved(movedOld, movedNew), en.changeCanceled(canceled))
                .joinToString(
                    " · ",
                )
        assertEquals(
            listOf("${en.changeAlert} · ${en.changePlace(0)}" to expected),
            device.notifications,
        )
        val (title, body) = device.notifications.single()
        for (forbidden in listOf(movedOld.id, canceled.id, unchanged.id, BILL_A, "secret-token")) {
            assertFalse(title.contains(forbidden), forbidden)
            assertFalse(body.contains(forbidden), forbidden)
        }
        assertFalse(body.contains(en.changeWindow(unchanged)))
        assertEquals(incoming, load(device).places.single().feed.schedule)
    }

    @Test
    fun acceptedCompleteChangeDescribesAddedWindow() = runTest {
        val device = Device()
        val kept = Outage("keep", base + 2 * HOUR, base + 4 * HOUR)
        val place =
            freshPlace(
                name = "Home",
                feed = Feed(schedule(1, listOf(kept)), SyncStatus.FRESH),
                detailed = true,
            )
        save(device, Household(language = Language.EN, places = listOf(place), notify = true))
        val added = Outage("added", base + 26 * HOUR, base + 28 * HOUR)
        syncWithFetcher(device) { _, _ ->
            FetchResult(Update.Snapshot(schedule(2, listOf(kept, added), checkedAt = base)))
        }

        assertEquals(
            listOf("${en.changeAlert} · ${en.changePlace(0)}" to en.changeAdded(added)),
            device.notifications,
        )
    }

    @Test
    fun uncertainIdChangesUseNeutralWordingAndSameWindowsDoNotNotify() = runTest {
        val old = Outage("provider-old", base + 2 * HOUR, base + 4 * HOUR)
        val changed = Outage("provider-new", base + 3 * HOUR, base + 5 * HOUR)
        val device = Device()
        save(
            device,
            Household(
                language = Language.EN,
                places =
                    listOf(
                        freshPlace(
                            name = "Home",
                            feed = Feed(schedule(1, listOf(old)), SyncStatus.FRESH),
                            detailed = true,
                        ),
                    ),
                notify = true,
            ),
        )
        syncWithFetcher(device) { _, _ ->
            FetchResult(Update.Snapshot(schedule(2, listOf(changed), checkedAt = base)))
        }

        assertEquals(
            listOf("${en.changeAlert} · ${en.changePlace(0)}" to en.changed),
            device.notifications,
        )
        val body = device.notifications.single().second
        for (forbidden in
            listOf(
                en.changeWindow(old),
                en.changeWindow(changed),
                "Moved:",
                "Added:",
                "Canceled:",
                "provider-old",
                "provider-new",
            )) {
            assertFalse(body.contains(forbidden), forbidden)
        }

        val sameWindowNewId = old.copy(id = "provider-renamed")
        val second = Device()
        save(
            second,
            Household(
                language = Language.EN,
                places =
                    listOf(
                        freshPlace(
                            name = "Home",
                            feed = Feed(schedule(1, listOf(old)), SyncStatus.FRESH),
                            detailed = true,
                        ),
                    ),
                notify = true,
            ),
        )
        syncWithFetcher(second) { _, _ ->
            FetchResult(Update.Snapshot(schedule(2, listOf(sameWindowNewId), checkedAt = base)))
        }
        assertTrue(second.notifications.isEmpty())
    }

    @Test
    fun sameDataRefreshAndMetadataOnlyChangesDoNotNotify() = runTest {
        val first = Outage("first", base + 2 * HOUR, base + 4 * HOUR)
        val second = Outage("second", base + 6 * HOUR, base + 8 * HOUR)
        val device = Device()
        save(
            device,
            Household(
                language = Language.EN,
                places =
                    listOf(
                        freshPlace(
                            name = "Villa",
                            feed = Feed(schedule(1, listOf(first, second)), SyncStatus.FRESH),
                            detailed = true,
                        ),
                    ),
                notify = true,
            ),
        )
        syncWithFetcher(device) { _, _ ->
            FetchResult(Update.Snapshot(schedule(4, listOf(second, first), checkedAt = base)))
        }

        assertTrue(device.notifications.isEmpty())
        assertEquals(4L, load(device).places.single().feed.schedule?.revision)
    }

    @Test
    fun unsafeOrIncompleteDataNeverEmitsDetailedChange() = runTest {
        val old = Outage("old", base + 2 * HOUR, base + 4 * HOUR)
        val moved = old.copy(start = base + 3 * HOUR, end = base + 5 * HOUR)
        val oldFeed = Feed(schedule(2, listOf(old)), SyncStatus.FRESH)
        val incoming = schedule(3, listOf(moved), checkedAt = base)

        fun deviceWith(feed: Feed = oldFeed): Device =
            Device().also { device ->
                save(
                    device,
                    Household(
                        language = Language.EN,
                        places = listOf(freshPlace(name = "Villa", feed = feed)),
                        notify = true,
                    ),
                )
            }

        val pending = Device()
        save(
            pending,
            Household(
                language = Language.EN,
                places =
                    listOf(
                        Place(
                            Feed(),
                            account = Account("secret-token", BILL_A),
                            name = "Villa",
                            issue = FetchIssue.PENDING,
                            detailedChangeNotices = true,
                        ),
                    ),
                notify = true,
            ),
        )
        syncWithFetcher(pending) { _, _ -> FetchResult(Update.Snapshot(incoming)) }
        assertTrue(pending.notifications.isEmpty())
        assertEquals(SyncStatus.FRESH, load(pending).places.single().feed.status)

        val failed = deviceWith()
        syncWithFetcher(failed) { _, _ -> FetchResult(Update.Failed, FetchIssue.NETWORK) }
        assertTrue(failed.notifications.isEmpty())
        assertEquals(SyncStatus.STALE, load(failed).places.single().feed.status)

        val partial = deviceWith()
        syncWithFetcher(partial) { _, _ ->
            FetchResult(Update.Snapshot(incoming, complete = true), FetchIssue.PARTIAL)
        }
        assertTrue(partial.notifications.isEmpty())
        assertEquals(SyncStatus.STALE, load(partial).places.single().feed.status)

        val incomplete = deviceWith()
        syncWithFetcher(incomplete) { _, _ ->
            FetchResult(Update.Snapshot(incoming, complete = false))
        }
        assertTrue(incomplete.notifications.isEmpty())

        val older = deviceWith()
        syncWithFetcher(older) { _, _ ->
            FetchResult(Update.Snapshot(incoming.copy(revision = 1)))
        }
        assertTrue(older.notifications.isEmpty())
        assertEquals(oldFeed.schedule, load(older).places.single().feed.schedule)

        val invalid = deviceWith()
        syncWithFetcher(invalid) { _, _ ->
            FetchResult(
                Update.Snapshot(
                    incoming.copy(from = base + DAY, until = base + DAY),
                ),
            )
        }
        assertTrue(invalid.notifications.isEmpty())
        assertEquals(oldFeed.schedule, load(invalid).places.single().feed.schedule)

        val staleBaseline = deviceWith(Feed(oldFeed.schedule, SyncStatus.STALE))
        syncWithFetcher(staleBaseline) { _, _ -> FetchResult(Update.Snapshot(incoming)) }
        assertTrue(staleBaseline.notifications.isEmpty())
        assertEquals(SyncStatus.FRESH, load(staleBaseline).places.single().feed.status)

        val agedSchedule = schedule(2, listOf(old), checkedAt = base - STALE_MS - HOUR)
        val agedBaseline = deviceWith(Feed(agedSchedule, SyncStatus.FRESH))
        syncWithFetcher(agedBaseline) { _, _ -> FetchResult(Update.Snapshot(incoming)) }
        assertTrue(agedBaseline.notifications.isEmpty())

        val expired = deviceWith()
        syncWithFetcher(expired) { _, _ -> FetchResult(Update.Expired, FetchIssue.SESSION) }
        assertTrue(expired.notifications.isEmpty())
        assertEquals(SyncStatus.EXPIRED, load(expired).places.single().feed.status)

        val revoked = deviceWith()
        syncWithFetcher(revoked) { _, _ -> FetchResult(Update.Revoked) }
        assertTrue(revoked.notifications.isEmpty())
        assertTrue(load(revoked).places.isEmpty())
    }

    @Test
    fun missingCoverageAndExpiredPastWindowsNeverImplyCancellation() = runTest {
        val past = Outage("past", base - 3 * HOUR, base - HOUR)
        val kept = Outage("kept", base + 5 * HOUR, base + 7 * HOUR)
        val expiredDevice = Device()
        save(
            expiredDevice,
            Household(
                language = Language.EN,
                places =
                    listOf(
                        freshPlace(
                            name = "Villa",
                            feed = Feed(schedule(1, listOf(past, kept)), SyncStatus.FRESH),
                        ),
                    ),
                notify = true,
            ),
        )
        syncWithFetcher(expiredDevice) { _, _ ->
            FetchResult(Update.Snapshot(schedule(2, listOf(kept), checkedAt = base)))
        }
        assertTrue(expiredDevice.notifications.isEmpty())
        assertEquals(
            listOf(kept),
            load(expiredDevice).places.single().feed.schedule?.outages,
        )

        val outside = Outage("outside", base + 5 * DAY, base + 5 * DAY + 2 * HOUR)
        val boundary = Outage("boundary", base + 2 * DAY - 2 * HOUR, base + 2 * DAY + 2 * HOUR)
        val trailingDevice = Device()
        save(
            trailingDevice,
            Household(
                language = Language.EN,
                places =
                    listOf(
                        freshPlace(
                            name = "Villa",
                            feed =
                                Feed(
                                    schedule(1, listOf(outside, boundary)),
                                    SyncStatus.FRESH,
                                ),
                        ),
                    ),
                notify = true,
            ),
        )
        syncWithFetcher(trailingDevice) { _, _ ->
            FetchResult(
                Update.Snapshot(
                    schedule(2, emptyList(), checkedAt = base, until = base + 2 * DAY),
                ),
            )
        }
        assertTrue(trailingDevice.notifications.isEmpty())
        val trailingSaved = assertNotNull(load(trailingDevice).places.single().feed.schedule)
        assertTrue(outside in trailingSaved.outages)
        assertFalse(boundary in trailingSaved.outages)

        val leading = Outage("leading", base + 12 * HOUR, base + 2 * DAY)
        val leadingDevice = Device()
        save(
            leadingDevice,
            Household(
                language = Language.EN,
                places =
                    listOf(
                        freshPlace(
                            name = "Villa",
                            feed = Feed(schedule(1, listOf(leading)), SyncStatus.FRESH),
                        ),
                    ),
                notify = true,
            ),
        )
        syncWithFetcher(leadingDevice) { _, _ ->
            FetchResult(
                Update.Snapshot(
                    schedule(
                        2,
                        emptyList(),
                        checkedAt = base,
                        from = base + DAY,
                        until = base + 8 * DAY,
                    ),
                ),
            )
        }
        assertTrue(leadingDevice.notifications.isEmpty())
        assertTrue(load(leadingDevice).places.single().feed.schedule?.outages.isNullOrEmpty())
    }

    @Test
    fun detailedNoticesRespectQuietHoursPauseAndNotificationSettings() = runTest {
        val old = Outage("old", base + 2 * HOUR, base + 4 * HOUR)
        val moved = old.copy(start = base + 3 * HOUR, end = base + 5 * HOUR)
        val oldFeed = Feed(schedule(1, listOf(old)), SyncStatus.FRESH)
        val incoming = schedule(2, listOf(moved), checkedAt = base)
        val minute = tehranMinuteOfDay(base)
        val quietEnd = (minute + 720) % QUIET_MINUTES_PER_DAY

        fun deviceWith(
            place: Place,
            notify: Boolean = true,
            allowed: Boolean = true,
        ): Device =
            Device(allowed = allowed).also { device ->
                save(
                    device,
                    Household(language = Language.EN, places = listOf(place), notify = notify),
                )
            }

        val quiet =
            deviceWith(
                freshPlace(
                    name = "Villa",
                    feed = oldFeed,
                    quietStart = minute,
                    quietEnd = quietEnd,
                ),
            )
        syncWithFetcher(quiet) { _, _ -> FetchResult(Update.Snapshot(incoming)) }
        assertTrue(quiet.notifications.isEmpty())
        val savedQuiet = load(quiet).places.single()
        assertEquals(minute, savedQuiet.quietStart)
        assertEquals(quietEnd, savedQuiet.quietEnd)
        assertEquals(SyncStatus.FRESH, savedQuiet.feed.status)

        val paused =
            deviceWith(
                freshPlace(name = "Villa", feed = oldFeed, pausedUntil = base + HOUR),
            )
        syncWithFetcher(paused) { _, _ -> FetchResult(Update.Snapshot(incoming)) }
        assertTrue(paused.notifications.isEmpty())

        val resumed =
            deviceWith(
                freshPlace(name = "Villa", feed = oldFeed, pausedUntil = base - HOUR),
            )
        syncWithFetcher(resumed) { _, _ -> FetchResult(Update.Snapshot(incoming)) }
        assertEquals(
            listOf("${en.changeAlert} · ${en.changePlace(0)}" to en.changeMoved(old, moved)),
            resumed.notifications,
        )

        val muted = deviceWith(freshPlace(name = "Villa", feed = oldFeed), notify = false)
        syncWithFetcher(muted) { _, _ -> FetchResult(Update.Snapshot(incoming)) }
        assertTrue(muted.notifications.isEmpty())

        val disabled = deviceWith(freshPlace(name = "Villa", feed = oldFeed), allowed = false)
        syncWithFetcher(disabled) { _, _ -> FetchResult(Update.Snapshot(incoming)) }
        assertTrue(disabled.notifications.isEmpty())

        val generic =
            deviceWith(
                freshPlace(
                    name = "Villa",
                    feed = oldFeed,
                    detailed = false,
                    quietStart = minute,
                    quietEnd = quietEnd,
                    pausedUntil = base + HOUR,
                ),
            )
        syncWithFetcher(generic) { _, _ -> FetchResult(Update.Snapshot(incoming)) }
        assertEquals(listOf(en.changeAlert to en.changed), generic.notifications)
    }

    @Test
    fun mixedHomesAggregateIntoOneNoticeWithoutSpam() = runTest {
        val moveOld = Outage("a-old", base + 2 * HOUR, base + 4 * HOUR)
        val moveNew = moveOld.copy(start = base + 3 * HOUR, end = base + 5 * HOUR)
        val canceled = Outage("b-old", base + 6 * HOUR, base + 8 * HOUR)
        val genericOld = Outage("c-old", base + 2 * HOUR, base + 4 * HOUR)
        val genericNew = Outage("c-new", base + 5 * HOUR, base + 7 * HOUR)
        val quietOld = Outage("d-old", base + 2 * HOUR, base + 4 * HOUR)
        val quietNew = quietOld.copy(start = base + 3 * HOUR, end = base + 5 * HOUR)
        val minute = tehranMinuteOfDay(base)
        val places =
            listOf(
                freshPlace(
                    name = "Villa",
                    bill = BILL_A,
                    feed = Feed(schedule(1, listOf(moveOld)), SyncStatus.FRESH),
                ),
                freshPlace(
                    name = "Work",
                    bill = BILL_B,
                    feed = Feed(schedule(1, listOf(canceled)), SyncStatus.FRESH),
                ),
                freshPlace(
                    name = "Shop",
                    bill = BILL_C,
                    feed = Feed(schedule(1, listOf(genericOld)), SyncStatus.FRESH),
                    detailed = false,
                ),
                freshPlace(
                    name = "Quiet",
                    bill = BILL_D,
                    feed = Feed(schedule(1, listOf(quietOld)), SyncStatus.FRESH),
                    quietStart = minute,
                    quietEnd = (minute + 720) % QUIET_MINUTES_PER_DAY,
                ),
            )
        val device = Device()
        save(device, Household(language = Language.EN, places = places, notify = true))
        syncWithFetcher(device) { account, _ ->
            when (account.bill) {
                BILL_A ->
                    FetchResult(Update.Snapshot(schedule(2, listOf(moveNew), checkedAt = base)))
                BILL_B -> FetchResult(Update.Snapshot(schedule(2, emptyList(), checkedAt = base)))
                BILL_C ->
                    FetchResult(
                        Update.Snapshot(schedule(2, listOf(genericNew), checkedAt = base)),
                    )
                BILL_D ->
                    FetchResult(
                        Update.Snapshot(schedule(2, listOf(quietNew), checkedAt = base)),
                    )
                else -> error("unexpected account")
            }
        }

        val expected =
            listOf(
                    "${en.changePlace(0)} · ${en.changeMoved(moveOld, moveNew)}",
                    "${en.changePlace(1)} · ${en.changeCanceled(canceled)}",
                    en.changed,
                )
                .joinToString("\n")
        assertEquals(listOf(en.changeAlert to expected), device.notifications)
        assertEquals(4, load(device).places.size)
        assertTrue(load(device).places.all { it.feed.status == SyncStatus.FRESH })
        assertTrue(load(device).places.all { it.feed.schedule?.checkedAt == base })
        val text = device.notifications.single().let { it.first + "\n" + it.second }
        for (forbidden in
            listOf(
                "a-old",
                "b-old",
                "c-old",
                "c-new",
                "d-old",
                BILL_A,
                BILL_B,
                BILL_C,
                BILL_D,
                "secret-token",
            )) {
            assertFalse(text.contains(forbidden), forbidden)
        }
    }

    @Test
    fun mixedNoticesUseGenericLabelsAndHideProviderSourcedData() = runTest {
        val providerA = "Provider title $BILL_A token-a"
        val providerB = "Provider title $BILL_B token-b"
        val providerC = "Provider title $BILL_C token-c"
        val providerD = "Provider title $BILL_D token-d"
        val moveOld = Outage("a-old", base + 2 * HOUR, base + 4 * HOUR)
        val moveNew = moveOld.copy(start = base + 3 * HOUR, end = base + 5 * HOUR)
        val kept = Outage("b-kept", base + 10 * HOUR, base + 12 * HOUR)
        val added = Outage("b-added", base + 26 * HOUR, base + 28 * HOUR)
        val genericOldC = Outage("c-old", base + 6 * HOUR, base + 8 * HOUR)
        val genericNewC = genericOldC.copy(start = base + 7 * HOUR, end = base + 9 * HOUR)
        val genericOldD = Outage("d-old", base + 16 * HOUR, base + 18 * HOUR)
        val genericNewD = Outage("d-new", base + 17 * HOUR, base + 19 * HOUR)
        val places =
            listOf(
                freshPlace(
                    name = providerA,
                    bill = BILL_A,
                    token = "token-a",
                    feed = Feed(schedule(1, listOf(moveOld)), SyncStatus.FRESH),
                    detailed = true,
                ),
                freshPlace(
                    name = providerB,
                    bill = BILL_B,
                    token = "token-b",
                    feed = Feed(schedule(1, listOf(kept)), SyncStatus.FRESH),
                    detailed = true,
                ),
                freshPlace(
                    name = providerC,
                    bill = BILL_C,
                    token = "token-c",
                    feed = Feed(schedule(1, listOf(genericOldC)), SyncStatus.FRESH),
                    detailed = false,
                ),
                freshPlace(
                    name = providerD,
                    bill = BILL_D,
                    token = "token-d",
                    feed = Feed(schedule(1, listOf(genericOldD)), SyncStatus.FRESH),
                    detailed = false,
                ),
            )
        val device = Device()
        save(device, Household(language = Language.EN, places = places, notify = true))
        syncWithFetcher(device) { account, _ ->
            when (account.bill) {
                BILL_A ->
                    FetchResult(Update.Snapshot(schedule(2, listOf(moveNew), checkedAt = base)))
                BILL_B ->
                    FetchResult(
                        Update.Snapshot(schedule(2, listOf(kept, added), checkedAt = base)),
                    )
                BILL_C ->
                    FetchResult(
                        Update.Snapshot(schedule(2, listOf(genericNewC), checkedAt = base)),
                    )
                BILL_D ->
                    FetchResult(
                        Update.Snapshot(schedule(2, listOf(genericNewD), checkedAt = base)),
                    )
                else -> error("unexpected account")
            }
        }

        val notification = device.notifications.single()
        assertEquals(en.changeAlert, notification.first)
        val lines = notification.second.lines()
        assertEquals(
            listOf(
                "${en.changePlace(0)} · ${en.changeMoved(moveOld, moveNew)}",
                "${en.changePlace(1)} · ${en.changeAdded(added)}",
                en.changed,
            ),
            lines,
        )
        assertEquals(1, lines.count { it == en.changed })
        assertEquals("Home 1", en.changePlace(0))
        assertEquals("خانه ۱", Words(Language.FA).changePlace(0))
        assertEquals("Ev 1", Words(Language.TR).changePlace(0))
        val text = notification.first + "\n" + notification.second
        for (forbidden in
            listOf(
                providerA,
                providerB,
                providerC,
                providerD,
                "Provider title",
                BILL_A,
                BILL_B,
                BILL_C,
                BILL_D,
                "token-a",
                "token-b",
                "token-c",
                "token-d",
                moveOld.id,
                moveNew.id,
                added.id,
                genericOldC.id,
                genericNewC.id,
                genericOldD.id,
                genericNewD.id,
                en.changeWindow(genericOldC),
                en.changeWindow(genericNewC),
                en.changeWindow(genericOldD),
                en.changeWindow(genericNewD),
                en.changePlace(2),
                en.changePlace(3),
            )) {
            assertFalse(text.contains(forbidden), forbidden)
        }
    }

    @Test
    fun syncUsesPerRequestTimesAndCompletionTimeAcrossQuietBoundary() = runTest {
        val day = dayStart(LocalDate(2026, 7, 11))
        val start = day + 23 * HOUR + 59 * MINUTE
        val from = start - DAY
        val until = start + 7 * DAY
        var now = start
        val oldA = Outage("a-old", day + 2 * DAY + 10 * HOUR, day + 2 * DAY + 12 * HOUR)
        val newA = oldA.copy(start = oldA.start + HOUR, end = oldA.end + HOUR)
        val oldB = Outage("b-old", day + 2 * DAY + 14 * HOUR, day + 2 * DAY + 16 * HOUR)
        val newB = oldB.copy(start = oldB.start + HOUR, end = oldB.end + HOUR)
        val places =
            listOf(
                freshPlace(
                    name = "First secret",
                    bill = BILL_A,
                    token = "token-a",
                    feed =
                        Feed(
                            schedule(
                                1,
                                listOf(oldA),
                                checkedAt = start - 10 * MINUTE,
                                from = from,
                                until = until,
                            ),
                            SyncStatus.FRESH,
                        ),
                    quietStart = 0,
                    quietEnd = 7 * 60,
                ),
                freshPlace(
                    name = "Second secret",
                    bill = BILL_B,
                    token = "token-b",
                    feed =
                        Feed(
                            schedule(
                                1,
                                listOf(oldB),
                                checkedAt = start - 10 * MINUTE,
                                from = from,
                                until = until,
                            ),
                            SyncStatus.FRESH,
                        ),
                    quietStart = 0,
                    quietEnd = 7 * 60,
                ),
            )
        val device = Device()
        save(device, Household(language = Language.EN, places = places, notify = true))
        val seen = mutableListOf<Long>()
        syncWithFetcher(device, clock = { now }) { account, at ->
            seen += at
            now += MINUTE
            val updated =
                when (account.bill) {
                    BILL_A -> newA
                    BILL_B -> newB
                    else -> error("unexpected account")
                }
            FetchResult(
                Update.Snapshot(
                    schedule(2, listOf(updated), checkedAt = now, from = from, until = until),
                ),
            )
        }

        assertEquals(listOf(start, start + MINUTE), seen)
        assertEquals(start + 2 * MINUTE, now)
        assertTrue(device.notifications.isEmpty())
        val saved = load(device).places
        assertEquals(2, saved.size)
        assertTrue(saved.all { it.feed.status == SyncStatus.FRESH })
        assertEquals(listOf(newA, newB), saved.map { it.feed.schedule?.outages?.single() })
    }

    @Test
    fun completionTimeAllowsNoticeWhenQuietHoursEndDuringSync() = runTest {
        val day = dayStart(LocalDate(2026, 7, 11))
        val start = day + 6 * HOUR + 59 * MINUTE
        val from = start - DAY
        val until = start + 7 * DAY
        var now = start
        val old = Outage("old", day + 12 * HOUR, day + 14 * HOUR)
        val moved = old.copy(start = day + 13 * HOUR, end = day + 15 * HOUR)
        val place =
            freshPlace(
                name = "Provider title $BILL_A token-a",
                bill = BILL_A,
                token = "token-a",
                feed =
                    Feed(
                        schedule(
                            1,
                            listOf(old),
                            checkedAt = start - 10 * MINUTE,
                            from = from,
                            until = until,
                        ),
                        SyncStatus.FRESH,
                    ),
                quietStart = 0,
                quietEnd = 7 * 60,
            )
        val device = Device()
        save(device, Household(language = Language.EN, places = listOf(place), notify = true))
        syncWithFetcher(device, clock = { now }) { _, at ->
            assertEquals(start, at)
            now += 2 * MINUTE
            FetchResult(
                Update.Snapshot(
                    schedule(2, listOf(moved), checkedAt = now, from = from, until = until),
                ),
            )
        }

        assertEquals(
            listOf(
                "${en.changeAlert} · ${en.changePlace(0)}" to en.changeMoved(old, moved),
            ),
            device.notifications,
        )
    }

    @Test
    fun completionTimeControlsFreshnessForDetailedChange() = runTest {
        val day = dayStart(LocalDate(2026, 7, 11))
        val start = day + 12 * HOUR
        val from = start - DAY
        val until = start + 7 * DAY
        val old = Outage("old", day + 14 * HOUR, day + 16 * HOUR)
        val moved = old.copy(start = day + 15 * HOUR, end = day + 17 * HOUR)
        val freshBaseline =
            Feed(
                schedule(
                    1,
                    listOf(old),
                    checkedAt = start - 10 * MINUTE,
                    from = from,
                    until = until,
                ),
                SyncStatus.FRESH,
            )

        fun deviceWith(feed: Feed): Device =
            Device().also { device ->
                save(
                    device,
                    Household(
                        language = Language.EN,
                        places = listOf(freshPlace(name = "Villa", feed = feed)),
                        notify = true,
                    ),
                )
            }

        var now = start
        val staleIncoming = deviceWith(freshBaseline)
        syncWithFetcher(staleIncoming, clock = { now }) { _, at ->
            assertEquals(start, at)
            now += 10 * MINUTE
            FetchResult(
                Update.Snapshot(
                    schedule(
                        2,
                        listOf(moved),
                        checkedAt = start - 2 * HOUR - 55 * MINUTE,
                        from = from,
                        until = until,
                    ),
                ),
            )
        }
        assertTrue(staleIncoming.notifications.isEmpty())
        assertEquals(2L, load(staleIncoming).places.single().feed.schedule?.revision)

        now = start
        val agedBaseline =
            deviceWith(
                Feed(
                    schedule(
                        1,
                        listOf(old),
                        checkedAt = start - 2 * HOUR - 55 * MINUTE,
                        from = from,
                        until = until,
                    ),
                    SyncStatus.FRESH,
                ),
            )
        syncWithFetcher(agedBaseline, clock = { now }) { _, at ->
            assertEquals(start, at)
            now += 10 * MINUTE
            FetchResult(
                Update.Snapshot(
                    schedule(2, listOf(moved), checkedAt = start, from = from, until = until),
                ),
            )
        }
        assertTrue(agedBaseline.notifications.isEmpty())
        assertEquals(2L, load(agedBaseline).places.single().feed.schedule?.revision)
    }

    @Test
    fun noticesAndToggleCopyAreLocalizedWithoutIds() = runTest {
        val fixedDay = dayStart(LocalDate(2026, 7, 11))
        val outage = Outage("provider-77", fixedDay + 14 * HOUR, fixedDay + 16 * HOUR)
        val movedTo = outage.copy(start = fixedDay + 15 * HOUR, end = fixedDay + 17 * HOUR)
        val overnight = Outage("provider-78", fixedDay + 23 * HOUR, fixedDay + 25 * HOUR)
        for (language in Language.entries) {
            val words = Words(language)
            assertTrue(words.changeDetailsTitle.isNotBlank())
            assertTrue(words.changeDetailsNote.isNotBlank())
            assertTrue(words.changePlace(0).contains(words.num(1)))
            assertTrue(words.changePlace(1).contains(words.num(2)))
            for (text in
                listOf(
                    words.changeMoved(outage, movedTo),
                    words.changeAdded(outage),
                    words.changeCanceled(outage),
                )) {
                assertTrue(text.isNotBlank())
                assertFalse(text.contains(outage.id))
                assertTrue(text.contains(words.changeWindow(outage)))
            }
            assertTrue(
                words.changeWindow(overnight).contains(words.date(tehranDate(overnight.end))),
            )
        }
        for (selector in
            listOf<(Words) -> String>(
                { it.changeDetailsTitle },
                { it.changeDetailsNote },
                { it.changePlace(0) },
                { it.changePlace(1) },
                { it.changeAdded(outage) },
                { it.changeMoved(outage, movedTo) },
                { it.changeCanceled(outage) },
                { it.changeWindow(outage) },
            )) {
            val values = Language.entries.map { selector(Words(it)) }
            assertEquals(3, values.toSet().size, values.toString())
        }

        val fixedEn = Words(Language.EN)
        assertEquals(
            "11 Jul 2026 ${fixedEn.window(outage)}",
            fixedEn.changeWindow(outage),
        )
        assertTrue(fixedEn.changeMoved(outage, movedTo).startsWith("Moved:"))
        assertTrue(fixedEn.changeAdded(outage).startsWith("Added:"))
        assertTrue(fixedEn.changeCanceled(outage).startsWith("Canceled:"))
        assertTrue(
            fixedEn.changeWindow(overnight).contains("(ends 12 Jul 2026)"),
        )

        val old = Outage("old", base + 2 * HOUR, base + 4 * HOUR)
        val moved = old.copy(start = base + 3 * HOUR, end = base + 5 * HOUR)
        for (language in Language.entries) {
            val words = Words(language)
            val device = Device()
            save(
                device,
                Household(
                    language = language,
                    places =
                        listOf(
                            freshPlace(
                                name = "",
                                feed = Feed(schedule(1, listOf(old)), SyncStatus.FRESH),
                            ),
                        ),
                    notify = true,
                ),
            )
            syncWithFetcher(device) { _, _ ->
                FetchResult(Update.Snapshot(schedule(2, listOf(moved), checkedAt = base)))
            }
            assertEquals(
                listOf(
                    "${words.changeAlert} · ${words.changePlace(0)}" to
                        words.changeMoved(old, moved),
                ),
                device.notifications,
            )
        }
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val BILL_A = "1111111111111"
        const val BILL_B = "2222222222222"
        const val BILL_C = "3333333333333"
        const val BILL_D = "4444444444444"
    }
}
