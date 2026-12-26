package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SnoozeTest {
    private class Device(
        initial: String? = null,
        override val reminderSnoozeSupported: Boolean = false,
    ) : Platform {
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

    private val hour = 60 * 60_000L
    private val minute = 60_000L
    private val day = dayStart(LocalDate(2026, 7, 11))
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val base = day + 16 * hour
    private val alertAt = day + 17 * hour + 30 * minute
    private val target = day + 18 * hour
    private val dueAt = alertAt + SNOOZE_DELAY_MS
    private val outage = Outage("home", target, day + 19 * hour)
    private val schedule = Schedule(1, base, day, nextDay, listOf(outage))

    private fun place(
        allowSnooze: Boolean = true,
        style: ReminderStyle = ReminderStyle.NORMAL,
        name: String = "Home",
        countdown: Boolean = false,
    ) =
        Place(
            Feed(schedule, SyncStatus.FRESH),
            offsets = setOf(30, 5),
            name = name,
            reminderStyle = style,
            showCountdown = countdown,
            allowSnooze = allowSnooze,
        )

    private fun household(
        place: Place = place(),
        notify: Boolean = true,
        offline: Boolean = false,
        places: List<Place> = listOf(place),
    ) =
        Household(
            language = Language.EN,
            places = places,
            notify = notify,
            offline = offline,
        )

    private fun alert(state: Household, at: Long = alertAt) =
        state.alerts(alertAt).single { it.id.startsWith("0-") && it.at == at }

    @Test
    fun defaultsLegacyPersistenceAndPerHomeOptInPreserveSettings() {
        assertFalse(Place(Feed()).allowSnooze)
        assertFalse(Device().reminderSnoozeSupported)
        assertTrue(Device(reminderSnoozeSupported = true).reminderSnoozeSupported)

        val legacy = load(Device("""{"language":"TR","places":[{"feed":{}}]}"""))
        assertFalse(legacy.places.single().allowSnooze)
        assertEquals(Language.TR, legacy.language)

        val first =
            place(style = ReminderStyle.SILENT, name = "First", countdown = true)
                .copy(
                    offsets = setOf(15, 5),
                    quietStart = 22 * 60,
                    quietEnd = 7 * 60,
                    pausedUntil = base - hour,
                )
        val second = place(allowSnooze = false, style = ReminderStyle.VIBRATE, name = "Second")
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
        assertTrue(restored.places[0].allowSnooze)
        assertFalse(restored.places[1].allowSnooze)
        assertEquals(state, Json.decodeFromString<Household>(Json.encodeToString(state)))

        val disabled = state.withSnooze(0, false)
        assertEquals(first.copy(allowSnooze = false), disabled.places[0])
        assertEquals(second, disabled.places[1])
        assertEquals(Language.TR, disabled.language)
        assertEquals(ThemeMode.LIGHT, disabled.theme)
        assertEquals(ReminderStyle.SILENT, disabled.places[0].reminderStyle)
        assertTrue(disabled.places[0].showCountdown)
        assertEquals(first.quietStart, disabled.places[0].quietStart)
        assertEquals(first.pausedUntil, disabled.places[0].pausedUntil)
        assertEquals(state, disabled.withSnooze(0, true))
        assertSame(disabled, disabled.withSnooze(0, false))
        assertSame(state, state.withSnooze(-1, false))
        assertSame(state, state.withSnooze(2, false))

        val enabled = state.withSnooze(1, true)
        assertEquals(second.copy(allowSnooze = true), enabled.places[1])
        assertEquals(first, enabled.places[0])

        val record = SnoozeRecord("0-reminder", alertAt, target, dueAt, pending = false)
        assertEquals(record, Json.decodeFromString<SnoozeRecord>(Json.encodeToString(record)))
        val pending = record.copy(pending = true)
        assertEquals(pending, Json.decodeFromString<SnoozeRecord>(Json.encodeToString(pending)))
    }

    @Test
    fun actionAndToggleLabelsAreLocalizedForPersianEnglishAndTurkish() {
        assertEquals("۵ دقیقه تعویق", Words(Language.FA).snoozeAction)
        assertEquals("Snooze 5 min", Words(Language.EN).snoozeAction)
        assertEquals("5 dk ertele", Words(Language.TR).snoozeAction)
        assertEquals("تعویق ۵ دقیقه‌ای", Words(Language.FA).snoozeTitle)
        assertEquals("5-minute snooze", Words(Language.EN).snoozeTitle)
        assertEquals("5 dakikalık erteleme", Words(Language.TR).snoozeTitle)
        assertTrue(Words(Language.FA).snoozeNote.isNotBlank())
        assertTrue(Words(Language.EN).snoozeNote.isNotBlank())
        assertTrue(Words(Language.TR).snoozeNote.isNotBlank())
    }

    @Test
    fun plansExactlyFiveMinutesFromCurrentMatchingReminderAndSkipsTests() {
        val state = household()
        val scheduled = alert(state)
        val record = state.planSnooze(Alert(scheduled.id, scheduled.at, "", ""), alertAt)
        assertEquals(SnoozeRecord(scheduled.id, alertAt, target, dueAt, true), record)
        assertEquals(5 * minute, record!!.dueAt - alertAt)
        assertEquals(SNOOZE_DELAY_MS, record.dueAt - alertAt)
        assertTrue(state.canOfferSnooze(scheduled, alertAt))

        val tampered =
            scheduled.copy(
                title = "Fake · 00:00 · 123456",
                body = "Starts ${target + hour}",
            )
        assertEquals(record, state.planSnooze(tampered, alertAt))
        assertNull(state.planSnooze(scheduled.copy(id = scheduled.id + "x"), alertAt))
        assertNull(state.planSnooze(scheduled.copy(at = scheduled.at + 1), alertAt))
        assertNull(state.planSnooze(Alert("demo-test", alertAt, "Sample", "Test"), alertAt))

        val demo =
            Household(language = Language.EN)
                .simulate(base)
                .withSnooze(0, true)
                .copy(notify = true, testAt = base + minute)
        val testAlert = demo.alerts(base).single { it.id == "demo-test" }
        assertFalse(demo.canOfferSnooze(testAlert, base))
        assertNull(demo.planSnooze(testAlert, base))

        val fiveMinute = alert(state, day + 17 * hour + 55 * minute)
        assertFalse(state.canOfferSnooze(fiveMinute, day + 17 * hour + 55 * minute))
        assertNull(state.planSnooze(fiveMinute, day + 17 * hour + 55 * minute))

        assertNull(state.planSnooze(scheduled, target - SNOOZE_DELAY_MS))
        assertNotNull(state.planSnooze(scheduled, target - SNOOZE_DELAY_MS - 1))
        assertNull(state.planSnooze(scheduled, target))
        assertNull(state.planSnooze(scheduled, target + 1))
    }

    @Test
    fun clickValidationRejectsUnavailableStaleCanceledDisconnectedMutedAndQuietPause() {
        val state = household()
        val scheduled = alert(state)
        val record = state.planSnooze(scheduled, alertAt)
        assertNotNull(record)

        assertNull(state.withSnooze(0, false).planSnooze(scheduled, alertAt))
        assertNull(state.copy(notify = false).planSnooze(scheduled, alertAt))
        assertNull(state.copy(offline = true).planSnooze(scheduled, alertAt))
        assertNull(
            state
                .copy(places = listOf(place().copy(feed = Feed(schedule, SyncStatus.STALE))))
                .planSnooze(scheduled, alertAt),
        )
        assertNull(
            state
                .copy(
                    places =
                        listOf(
                            place()
                                .copy(
                                    feed =
                                        Feed(
                                            schedule.copy(checkedAt = alertAt - STALE_MS),
                                            SyncStatus.FRESH,
                                        ),
                                ),
                        ),
                )
                .planSnooze(scheduled, alertAt),
        )
        assertNull(state.removeHome(0).planSnooze(scheduled, alertAt))
        assertNull(state.reset().planSnooze(scheduled, alertAt))

        val canceled =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, outages = emptyList()),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertNull(canceled.planSnooze(scheduled, alertAt))
        val moved =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(
                                            revision = 2,
                                            outages =
                                                listOf(
                                                    Outage(
                                                        outage.id,
                                                        target + hour,
                                                        target + 2 * hour,
                                                    ),
                                                ),
                                        ),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertNull(moved.planSnooze(scheduled, alertAt))

        assertNull(state.withQuietHours(0, 17 * 60, 18 * 60).planSnooze(scheduled, alertAt))
        assertNull(
            state.withQuietHours(0, 17 * 60 + 35, 17 * 60 + 40).planSnooze(scheduled, alertAt),
        )
        assertEquals(
            record,
            state.withQuietHours(0, 17 * 60 + 36, 17 * 60 + 40).planSnooze(scheduled, alertAt),
        )
        assertNull(state.withPausedUntil(0, alertAt + 1).planSnooze(scheduled, alertAt))
    }

    @Test
    fun deliveryRevalidatesCurrentScheduleTimingQuietPauseAndUsesCurrentSettings() {
        val state = household()
        val scheduled = alert(state)
        val record = state.planSnooze(scheduled, alertAt)
        assertNotNull(record)

        assertNull(state.deliverSnooze(record, dueAt - 1))
        assertEquals(scheduled, state.deliverSnooze(record, dueAt))
        assertNull(state.deliverSnooze(record, target))
        assertNull(state.deliverSnooze(record, target + 1))
        assertEquals(scheduled, state.deliverSnooze(record, target - 1))
        assertNull(state.deliverSnooze(record.copy(targetStart = target + 1), dueAt))
        assertFalse(state.deliverSnooze(record, dueAt)!!.title.isEmpty())

        assertNull(state.copy(notify = false).deliverSnooze(record, dueAt))
        assertNull(state.copy(offline = true).deliverSnooze(record, dueAt))
        assertNull(state.withSnooze(0, false).deliverSnooze(record, dueAt))
        assertNull(state.removeHome(0).deliverSnooze(record, dueAt))
        assertNull(state.reset().deliverSnooze(record, dueAt))
        assertNull(
            state
                .copy(places = listOf(place().copy(feed = Feed(schedule, SyncStatus.STALE))))
                .deliverSnooze(record, dueAt),
        )
        assertNull(
            state
                .copy(
                    places =
                        listOf(
                            place()
                                .copy(
                                    feed =
                                        Feed(
                                            schedule.copy(checkedAt = dueAt - STALE_MS),
                                            SyncStatus.FRESH,
                                        ),
                                ),
                        ),
                )
                .deliverSnooze(record, dueAt),
        )
        assertNull(
            state.withQuietHours(0, 17 * 60 + 35, 17 * 60 + 40).deliverSnooze(record, dueAt),
        )
        assertNull(
            state.withQuietHours(0, 17 * 60, 18 * 60).deliverSnooze(record, dueAt),
        )
        assertNull(state.withPausedUntil(0, dueAt + 1).deliverSnooze(record, dueAt))

        val canceled =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, outages = emptyList()),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertNull(canceled.deliverSnooze(record, dueAt))
        val moved =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(
                                            revision = 2,
                                            outages =
                                                listOf(
                                                    Outage(
                                                        outage.id,
                                                        target + hour,
                                                        target + 2 * hour,
                                                    ),
                                                ),
                                        ),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertNull(moved.deliverSnooze(record, dueAt))

        val resaved =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, checkedAt = base + hour),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertEquals(scheduled, resaved.deliverSnooze(record, dueAt))

        val renamed =
            state.copy(
                language = Language.TR,
                places =
                    listOf(
                        place(
                            style = ReminderStyle.VIBRATE,
                            name = "Renamed",
                            countdown = true,
                        ),
                    ),
            )
        val expected = renamed.alerts(alertAt).single { it.id == scheduled.id }
        val delivered = renamed.deliverSnooze(record, dueAt)
        assertEquals(expected, delivered)
        assertEquals(ReminderStyle.VIBRATE, renamed.reminderStyleForAlert(delivered!!.id))
        assertEquals(target, renamed.countdownTarget(delivered, dueAt))
    }

    @Test
    fun replayIsRejectedAndConsumedOrExpiredRecordsPruneCleanly() {
        val state = household()
        val scheduled = alert(state)
        val record = state.planSnooze(scheduled, alertAt)
        assertNotNull(record)

        assertNull(state.planSnooze(scheduled, alertAt, listOf(record)))
        val consumed = listOf(record).consume(record.alertId, record.alertAt, dueAt)
        assertEquals(1, consumed.size)
        assertFalse(consumed.single().pending)
        assertNull(state.planSnooze(scheduled, dueAt, consumed))
        assertNull(state.deliverSnooze(consumed.single(), dueAt))
        assertNull(state.deliverSnooze(record.copy(pending = false), dueAt))

        assertTrue(listOf(record).pruned(target).isEmpty())
        assertEquals(1, listOf(record).pruned(target - 1).size)
        assertTrue(listOf(record).consume(record.alertId, record.alertAt, target).isEmpty())
    }

    @Test
    fun acceptedSyncPreservesOptInAndDeliveryUsesRevisedSchedule() = runTest {
        val bill = "1".repeat(13)
        val device = Device()
        val state = household(place = place().copy(account = Account("sample", bill)))
        save(device, state)
        val scheduled = alert(state)
        val record = state.planSnooze(scheduled, alertAt)
        assertNotNull(record)

        val same = schedule.copy(revision = 2, checkedAt = base + minute)
        syncWithFetcher(device) { _, _ -> FetchResult(Update.Snapshot(same)) }
        val synced = load(device)
        assertTrue(synced.places.single().allowSnooze)
        assertEquals(scheduled.id, synced.deliverSnooze(record, dueAt)?.id)

        val movedOutage = Outage(outage.id, target + hour, target + 2 * hour)
        val moved =
            schedule.copy(
                revision = 3,
                checkedAt = base + 2 * minute,
                outages = listOf(movedOutage),
            )
        syncWithFetcher(device) { _, _ -> FetchResult(Update.Snapshot(moved)) }
        assertNull(load(device).deliverSnooze(record, dueAt))
    }

    @Test
    fun optInIsPerHomeAndOtherRemindersStaySnoozable() {
        val first = place(allowSnooze = true, name = "First")
        val second = place(allowSnooze = false, style = ReminderStyle.SILENT, name = "Second")
        val state = household(places = listOf(first, second))
        val firstAlert = state.alerts(alertAt).single { it.id.startsWith("0-") && it.at == alertAt }
        val secondAlert =
            state.alerts(alertAt).single { it.id.startsWith("1-") && it.at == alertAt }
        val firstRecord = state.planSnooze(firstAlert, alertAt)
        assertNotNull(firstRecord)
        assertNull(state.planSnooze(secondAlert, alertAt))

        val enabled = state.withSnooze(1, true)
        val secondRecord = enabled.planSnooze(secondAlert, alertAt)
        assertNotNull(secondRecord)
        assertEquals(firstRecord.copy(), enabled.planSnooze(firstAlert, alertAt, emptyList()))
        assertNull(enabled.planSnooze(firstAlert, alertAt, listOf(firstRecord)))
        assertNotNull(enabled.planSnooze(secondAlert, alertAt, listOf(firstRecord)))
        assertEquals(
            ReminderStyle.SILENT,
            enabled.reminderStyleForAlert(secondRecord!!.alertId),
        )
    }

    @Test
    fun reconciliationClearsInvalidRecordsAndDisableThenEnableDoesNotResurrect() {
        val state = household()
        val scheduled = alert(state)
        val record = state.planSnooze(scheduled, alertAt)
        assertNotNull(record)
        val now = alertAt + minute

        var stored = listOf(record)
        assertEquals(record, state.reconcileSnoozes(stored, now).single())
        val disabled = state.withSnooze(0, false)
        stored = disabled.reconcileSnoozes(stored, now)
        assertTrue(stored.isEmpty())
        val reenabled = disabled.withSnooze(0, true)
        stored = reenabled.reconcileSnoozes(stored, alertAt + 2 * minute)
        assertTrue(stored.isEmpty())
        assertTrue(reenabled.restorableSnoozes(stored, alertAt + 3 * minute).isEmpty())

        val records = listOf(record)
        assertTrue(state.copy(notify = false).reconcileSnoozes(records, now).isEmpty())
        assertTrue(state.copy(offline = true).reconcileSnoozes(records, now).isEmpty())
        assertTrue(state.removeHome(0).reconcileSnoozes(records, now).isEmpty())
        assertTrue(state.reset().reconcileSnoozes(records, now).isEmpty())
        assertTrue(
            state
                .copy(places = listOf(place().copy(feed = Feed(schedule, SyncStatus.STALE))))
                .reconcileSnoozes(records, now)
                .isEmpty(),
        )
        assertTrue(
            state
                .withQuietHours(0, 17 * 60 + 35, 17 * 60 + 40)
                .reconcileSnoozes(records, now)
                .isEmpty(),
        )
        assertTrue(
            state.withPausedUntil(0, dueAt + 1).reconcileSnoozes(records, now).isEmpty(),
        )
        assertTrue(state.reconcileSnoozes(records, target).isEmpty())

        val sameRevision =
            state.copy(
                places =
                    listOf(
                        place()
                            .copy(
                                feed =
                                    Feed(
                                        schedule.copy(revision = 2, checkedAt = base + minute),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertEquals(record, sameRevision.reconcileSnoozes(records, now).single())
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
                                            checkedAt = base + 2 * minute,
                                            outages =
                                                listOf(
                                                    Outage(
                                                        outage.id,
                                                        target + hour,
                                                        target + 2 * hour,
                                                    ),
                                                ),
                                        ),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                    ),
            )
        assertTrue(moved.reconcileSnoozes(records, now).isEmpty())

        val retuned =
            state.copy(
                language = Language.TR,
                places =
                    listOf(
                        place(style = ReminderStyle.VIBRATE, name = "Renamed", countdown = true),
                    ),
            )
        assertEquals(record, retuned.reconcileSnoozes(records, now).single())

        assertEquals(record, state.restorableSnoozes(records, dueAt - 1).single())
        assertTrue(state.restorableSnoozes(records, dueAt).isEmpty())
    }

    @Test
    fun snoozeDoesNotDuplicateExistingPlannedReminderAtDueAt() {
        val colliding = place().copy(offsets = setOf(30, 25))
        val state = household(place = colliding)
        val scheduled = alert(state)
        assertEquals(dueAt, scheduled.at + SNOOZE_DELAY_MS)
        assertNull(state.planSnooze(scheduled, alertAt))
        assertFalse(state.canOfferSnooze(scheduled, alertAt))

        val base = household()
        val record = base.planSnooze(alert(base), alertAt)
        assertNotNull(record)
        assertNull(state.deliverSnooze(record, dueAt))
        assertTrue(state.reconcileSnoozes(listOf(record), alertAt + minute).isEmpty())

        val other = Outage("other", target + 5 * minute, target + hour)
        val otherSchedule = schedule.copy(outages = listOf(outage, other))
        val otherState =
            household(place = place().copy(feed = Feed(otherSchedule, SyncStatus.FRESH)))
        assertNull(otherState.planSnooze(scheduled, alertAt))
        assertNull(otherState.deliverSnooze(record, dueAt))
    }

    @Test
    fun reconciliationIsolatesHomesAndHomeChangesInvalidateOldIds() {
        val first = place(allowSnooze = true, name = "First")
        val second = place(allowSnooze = true, style = ReminderStyle.SILENT, name = "Second")
        val state = household(places = listOf(first, second))
        val firstAlert = state.alerts(alertAt).single { it.id.startsWith("0-") && it.at == alertAt }
        val secondAlert =
            state.alerts(alertAt).single { it.id.startsWith("1-") && it.at == alertAt }
        val firstRecord = state.planSnooze(firstAlert, alertAt)
        val secondRecord = state.planSnooze(secondAlert, alertAt)
        assertNotNull(firstRecord)
        assertNotNull(secondRecord)
        val records = listOf(firstRecord, secondRecord)

        assertEquals(
            listOf(secondRecord),
            state.withSnooze(0, false).reconcileSnoozes(records, alertAt + minute),
        )
        val movedSecond =
            state.copy(
                places =
                    listOf(
                        first,
                        second.copy(
                            feed =
                                Feed(
                                    schedule.copy(
                                        revision = 2,
                                        outages =
                                            listOf(
                                                Outage(
                                                    outage.id,
                                                    target + hour,
                                                    target + 2 * hour,
                                                ),
                                            ),
                                    ),
                                    SyncStatus.FRESH,
                                ),
                        ),
                    ),
            )
        assertEquals(
            listOf(firstRecord),
            movedSecond.reconcileSnoozes(records, alertAt + minute),
        )
        assertTrue(state.removeHome(0).reconcileSnoozes(records, alertAt + minute).isEmpty())
        assertTrue(
            state
                .copy(places = listOf(first, second, place(name = "Third")))
                .reconcileSnoozes(records, alertAt + minute)
                .isEmpty(),
        )
    }

    @Test
    fun consumedReplayMarkerSurvivesValidReconcileAndClearsOnInvalidation() {
        val state = household()
        val record = state.planSnooze(alert(state), alertAt)
        assertNotNull(record)
        val consumed = listOf(record).consume(record.alertId, record.alertAt, dueAt)
        assertEquals(consumed, state.reconcileSnoozes(consumed, dueAt))
        assertTrue(state.restorableSnoozes(consumed, dueAt).isEmpty())
        assertTrue(state.reconcileSnoozes(consumed, target).isEmpty())
        assertTrue(state.withSnooze(0, false).reconcileSnoozes(consumed, dueAt).isEmpty())
        assertNull(
            state.deliverSnooze(
                record.copy(pending = false),
                dueAt,
            ),
        )
        assertNull(
            state.planSnooze(alert(state), alertAt + minute, consumed),
        )
    }
}
