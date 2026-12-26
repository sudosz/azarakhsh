package io.github.sudosz.azarakhsh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class CalendarSyncTest {
    private val hour = 3_600_000L
    private val day0 = LocalDate(2026, 7, 11)
    private val day1 = LocalDate(2026, 7, 12)
    private val day2 = LocalDate(2026, 7, 13)
    private val startOfDay = dayStart(day0)
    private val nextDay = dayStart(day1)
    private val now = startOfDay + 17 * hour
    private val checked = startOfDay + 16 * hour
    private val billA = "1234567890123"
    private val billB = "9999999999999"
    private val secretToken = "SECRET-TOKEN-123"
    private val otherToken = "OTHER-TOKEN-456"
    private val selectedCalendar = WritableCalendar(7L, "Family calendar")
    private val secondCalendar = WritableCalendar(9L, "Work calendar")

    private class FakeCalendarBackend(
        initialMapping: CalendarSyncMapping = CalendarSyncMapping(),
    ) : CalendarSyncBackend {
        var permission = true
        var grantOnRequest = false
        var requestCalls = 0
        var writable = mutableListOf<WritableCalendar>()
        var writableCalls = 0
        var writableReturnsNull = false
        val events = linkedMapOf<Long, CalendarEventRecord>()
        var nextEventId = 100L
        private var identityCounter = 0
        var identityOverride: String? = null
        var mappingLoad: CalendarMappingLoad = CalendarMappingLoad.Loaded(initialMapping)
        var failLoadAsCorrupt = false
        var saveCalls = 0
        var failSave = false
        var failRead = false
        var failInsert = false
        var failUpdate = false
        var failDelete = false
        var failNewIdentity = false
        var returnChangedOnUpdate = false
        var returnChangedOnDelete = false
        var beforeUpdateMutation: (() -> Unit)? = null
        var beforeDeleteMutation: (() -> Unit)? = null
        var readCalls = 0
        var insertCalls = 0
        var updateCalls = 0
        var deleteCalls = 0
        val readIds = mutableListOf<Long>()
        val insertedIds = mutableListOf<Long>()
        val updatedIds = mutableListOf<Long>()
        val deletedIds = mutableListOf<Long>()

        fun mapping(): CalendarSyncMapping =
            assertNotNull(mappingLoad as? CalendarMappingLoad.Loaded).mapping

        fun putEvent(
            id: Long,
            calendarId: Long = 7L,
            identity: String = "other-app://event/$id",
            title: String = "Unrelated appointment",
            description: String = "Not created by Azarakhsh",
            start: Long,
            end: Long,
        ) {
            events[id] =
                CalendarEventRecord(
                    calendarId = calendarId,
                    eventId = id,
                    identity = identity,
                    title = title,
                    description = description,
                    start = start,
                    end = end,
                )
        }

        override fun hasCalendarPermission(): Boolean = permission

        override suspend fun requestCalendarPermission(): Boolean {
            requestCalls++
            if (grantOnRequest) permission = true
            return permission
        }

        override fun writableCalendars(): List<WritableCalendar>? {
            writableCalls++
            if (!permission || writableReturnsNull) return null
            return writable.toList()
        }

        override fun readEvent(calendarId: Long, eventId: Long): CalendarEventRead {
            readCalls++
            readIds += eventId
            if (!permission) return CalendarEventRead.PermissionRequired
            if (failRead) return CalendarEventRead.Failed
            val record = events[eventId]
            return if (record != null && record.calendarId == calendarId) {
                CalendarEventRead.Found(record)
            } else {
                CalendarEventRead.Absent
            }
        }

        override fun insertEvent(
            calendarId: Long,
            draft: CalendarEventDraft,
            identity: String,
        ): CalendarInsertResult {
            insertCalls++
            if (!permission) return CalendarInsertResult.PermissionRequired
            if (failInsert) return CalendarInsertResult.Failed
            if (events.keys.any { events[it]?.identity == identity }) {
                return CalendarInsertResult.Failed
            }
            val id = nextEventId++
            events[id] =
                CalendarEventRecord(
                    calendarId = calendarId,
                    eventId = id,
                    identity = identity,
                    title = draft.title,
                    description = draft.description,
                    start = draft.start,
                    end = draft.end,
                )
            insertedIds += id
            return CalendarInsertResult.Inserted(id)
        }

        override fun updateEvent(
            event: CalendarEventRecord,
            draft: CalendarEventDraft,
        ): CalendarWriteResult {
            updateCalls++
            if (!permission) return CalendarWriteResult.PERMISSION_REQUIRED
            if (failUpdate) return CalendarWriteResult.FAILED
            if (returnChangedOnUpdate) return CalendarWriteResult.CHANGED
            beforeUpdateMutation?.invoke()
            val current = events[event.eventId] ?: return CalendarWriteResult.CHANGED
            if (current != event) return CalendarWriteResult.CHANGED
            events[event.eventId] =
                current.copy(
                    title = draft.title,
                    description = draft.description,
                    start = draft.start,
                    end = draft.end,
                )
            updatedIds += event.eventId
            return CalendarWriteResult.OK
        }

        override fun deleteEvent(event: CalendarEventRecord): CalendarWriteResult {
            deleteCalls++
            if (!permission) return CalendarWriteResult.PERMISSION_REQUIRED
            if (failDelete) return CalendarWriteResult.FAILED
            if (returnChangedOnDelete) return CalendarWriteResult.CHANGED
            beforeDeleteMutation?.invoke()
            val current = events[event.eventId] ?: return CalendarWriteResult.CHANGED
            if (current != event) return CalendarWriteResult.CHANGED
            events.remove(event.eventId)
            deletedIds += event.eventId
            return CalendarWriteResult.OK
        }

        override fun loadMapping(): CalendarMappingLoad =
            if (failLoadAsCorrupt) CalendarMappingLoad.Corrupt else mappingLoad

        override fun saveMapping(mapping: CalendarSyncMapping): Boolean {
            saveCalls++
            if (failSave) return false
            mappingLoad = CalendarMappingLoad.Loaded(mapping)
            return true
        }

        override fun newIdentity(): String {
            if (failNewIdentity) error("identity failure")
            identityOverride?.let {
                return it
            }
            identityCounter++
            return "$CALENDAR_SYNC_IDENTITY_PREFIX$identityCounter"
        }
    }

    private class FakePlatform(
        var data: String? = null,
        var calendar: FakeCalendarBackend? = null,
    ) : Platform {
        override val canConnect = true
        override val calendarSyncSupported: Boolean
            get() = calendar != null

        override fun calendarSyncBackend(): CalendarSyncBackend? = calendar

        override fun read(): String? = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun enabled() = true

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private fun place(
        outages: List<Outage>,
        accountBill: String = billA,
        accountToken: String = secretToken,
        name: String = "Private villa",
        status: SyncStatus = SyncStatus.FRESH,
        checkedAt: Long = checked,
        from: Long = startOfDay,
        until: Long = until(),
        issue: FetchIssue? = null,
        account: Account? = Account(accountToken, accountBill),
    ) =
        Place(
            feed = Feed(Schedule(1, checkedAt, from, until, outages), status),
            name = name,
            account = account,
            issue = issue,
        )

    private fun until() = dayStart(day2)

    private fun household(
        places: List<Place>,
        language: Language = Language.EN,
        demo: Boolean = false,
        offline: Boolean = false,
    ) = Household(language = language, places = places, demo = demo, offline = offline)

    private fun sampleOutages() =
        listOf(
            Outage("private-active-id", now - hour, now + hour),
            Outage("private-future-id", startOfDay + 18 * hour, startOfDay + 19 * hour),
            Outage(
                "private-overnight-a",
                startOfDay + 23 * hour,
                nextDay + 4 * hour,
            ),
            Outage(
                "private-overnight-b",
                startOfDay + 23 * hour,
                nextDay + 4 * hour,
            ),
            Outage("private-past-id", startOfDay + 8 * hour, startOfDay + 9 * hour),
        )

    private fun enabledHousehold(
        outages: List<Outage> = sampleOutages(),
        calendar: WritableCalendar = selectedCalendar,
        language: Language = Language.EN,
    ) =
        household(listOf(place(outages)), language = language)
            .withCalendarSyncEnabled(0, calendar.id, calendar.displayName)

    private fun FakeCalendarBackend.withCalendars(vararg calendars: WritableCalendar) {
        writable = calendars.toMutableList()
    }

    private fun FakeCalendarBackend.operationCounts() =
        listOf(readCalls, insertCalls, updateCalls, deleteCalls, writableCalls, requestCalls)

    private fun FakeCalendarBackend.assertNoEventWrites() {
        assertEquals(0, insertCalls)
        assertEquals(0, updateCalls)
        assertEquals(0, deleteCalls)
        assertEquals(0, requestCalls)
    }

    @Test
    fun syncIsDefaultOffAndExplicitPerHomeSelectionIsRequired() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val base =
            household(
                listOf(
                    place(sampleOutages()),
                    place(
                        sampleOutages(),
                        accountBill = billB,
                        accountToken = otherToken,
                        name = "Other home",
                    ),
                ),
            )
        assertFalse(base.places[0].calendarSync)
        assertFalse(base.places[1].calendarSync)
        assertNull(base.places[0].calendarSyncId)
        assertTrue(base.places[0].calendarSyncName.isEmpty())

        val disabledResult = reconcileCalendarSync(base, now, backend)
        assertEquals(CalendarSyncStatus.DISABLED, disabledResult.status)
        assertEquals(0, backend.writableCalls)
        assertEquals(0, backend.readCalls)
        assertEquals(0, backend.insertCalls)
        assertEquals(0, backend.requestCalls)

        val enabled = base.withCalendarSyncEnabled(0, 7L, "  Family calendar  ")
        assertTrue(enabled.places[0].calendarSync)
        assertEquals(7L, enabled.places[0].calendarSyncId)
        assertEquals("Family calendar", enabled.places[0].calendarSyncName)
        assertFalse(enabled.places[1].calendarSync)
        assertEquals(enabled, enabled.withCalendarSyncEnabled(0, 7L, "Family calendar"))

        val off = enabled.withCalendarSyncDisabled(0)
        assertFalse(off.places[0].calendarSync)
        assertNull(off.places[0].calendarSyncId)
        assertTrue(off.places[0].calendarSyncName.isEmpty())
        assertFalse(off.places[1].calendarSync)

        // Demo, offline, disconnected and invalid choices cannot opt in.
        assertEquals(base, base.withCalendarSyncEnabled(-1, 7L, "Family calendar"))
        assertEquals(base, base.withCalendarSyncEnabled(2, 7L, "Family calendar"))
        assertEquals(base, base.withCalendarSyncEnabled(0, -1L, "Family calendar"))
        assertEquals(base, base.withCalendarSyncEnabled(0, 7L, "   "))
        val demo = base.copy(demo = true)
        assertEquals(demo, demo.withCalendarSyncEnabled(0, 7L, "Family calendar"))
        val offline = base.copy(offline = true)
        assertEquals(offline, offline.withCalendarSyncEnabled(0, 7L, "Family calendar"))
        val disconnected = base.copy(places = listOf(base.places[0].copy(account = null)))
        assertEquals(disconnected, disconnected.withCalendarSyncEnabled(0, 7L, "Family calendar"))

        // Runtime permission is requested only through the explicit user-action helper.
        val permissionBackend = FakeCalendarBackend().apply { permission = false }
        assertFalse(requestCalendarAccess(permissionBackend))
        assertEquals(1, permissionBackend.requestCalls)
        assertFalse(permissionBackend.permission)
        permissionBackend.grantOnRequest = true
        assertTrue(requestCalendarAccess(permissionBackend))
        assertEquals(2, permissionBackend.requestCalls)
        assertTrue(permissionBackend.permission)
        assertTrue(requestCalendarAccess(permissionBackend))
        assertEquals(2, permissionBackend.requestCalls)
        assertEquals(
            CalendarSyncStatus.PERMISSION_REQUIRED,
            reconcileCalendarSync(
                    enabled,
                    now,
                    FakeCalendarBackend().apply {
                        permission = false
                        withCalendars(selectedCalendar)
                    },
                    onlyIndex = 0,
                )
                .status,
        )

        // Default platform exposes no calendar sync and preview-like devices stay unsupported.
        val plain = FakePlatform()
        assertFalse(plain.calendarSyncSupported)
        assertNull(plain.calendarSyncBackend())
    }

    @Test
    fun freshScheduleCreatesStableIdempotentEventsWithGenericContent() = runTest {
        val backend =
            FakeCalendarBackend().apply {
                withCalendars(selectedCalendar)
                putEvent(
                    50L,
                    title = "Scheduled power outage",
                    description = "Unrelated same-looking event",
                    start = startOfDay + 18 * hour,
                    end = startOfDay + 19 * hour,
                )
            }
        val state = enabledHousehold()
        val unrelatedBefore = backend.events[50L]
        val words = Words(Language.EN)

        val first = reconcileCalendarSync(state, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 3), first)
        assertEquals(3, backend.insertCalls)
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)
        assertEquals(0, backend.readCalls)
        assertEquals(0, backend.requestCalls)
        assertEquals(listOf(100L, 101L, 102L), backend.insertedIds)
        assertEquals(unrelatedBefore, backend.events[50L])

        val mapping = backend.mapping()
        val home = assertNotNull(mapping.homes[billA])
        assertEquals(7L, home.calendarId)
        assertEquals(3, home.events.size)
        assertEquals(3, home.events.map { it.identity }.toSet().size)
        val records =
            home.events.map { binding ->
                assertNotNull(backend.events[binding.eventId]).also { record ->
                    assertEquals(binding.record(), record)
                    assertEquals(7L, record.calendarId)
                    assertEquals(words.calendarEventSummary(false), record.title)
                    assertEquals(words.calendarSyncEventDescription, record.description)
                    assertTrue(record.identity.startsWith(CALENDAR_SYNC_IDENTITY_PREFIX))
                    val visible = record.title + "\n" + record.description + "\n" + record.identity
                    assertFalse(visible.contains("Private villa"))
                    assertFalse(visible.contains(secretToken))
                    assertFalse(visible.contains(billA))
                    assertFalse(visible.contains("private-"))
                }
                backend.events.getValue(binding.eventId)
            }
        assertEquals(
            listOf(
                now - hour to now + hour,
                startOfDay + 18 * hour to startOfDay + 19 * hour,
                startOfDay + 23 * hour to nextDay + 4 * hour,
            ),
            records.map { it.start to it.end },
        )

        val savesAfterFirst = backend.saveCalls
        val second = reconcileCalendarSync(state, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncResult(CalendarSyncStatus.UP_TO_DATE), second)
        assertEquals(3, backend.insertCalls)
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)
        assertEquals(savesAfterFirst, backend.saveCalls)
        assertEquals(home, backend.mapping().homes[billA])
        assertEquals(3, backend.readCalls)

        val localized = state.copy(language = Language.TR)
        val trWords = Words(Language.TR)
        val updated = reconcileCalendarSync(localized, now, backend, onlyIndex = 0)
        assertEquals(
            CalendarSyncResult(CalendarSyncStatus.SYNCED, updated = 3),
            updated,
        )
        assertEquals(3, backend.insertCalls)
        assertEquals(3, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)
        assertEquals(3, backend.updatedIds.distinct().size)
        assertEquals(home.events.map { it.eventId }.toSet(), backend.updatedIds.toSet())
        for (binding in backend.mapping().homes.getValue(billA).events) {
            val record = backend.events.getValue(binding.eventId)
            assertEquals(trWords.calendarEventSummary(false), record.title)
            assertEquals(trWords.calendarSyncEventDescription, record.description)
            assertEquals(binding.record(), record)
        }
        assertEquals(unrelatedBefore, backend.events[50L])

        val repeated = reconcileCalendarSync(localized, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, repeated.status)
        assertEquals(3, backend.updateCalls)
    }

    @Test
    fun freshAuthoritativeChangesUpdateStableWindowsAndRemoveCanceledOnly() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val w1 = Outage("a", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val w2 = Outage("b", startOfDay + 20 * hour, startOfDay + 21 * hour)
        val w3 = Outage("c", nextDay + 10 * hour, nextDay + 11 * hour)
        val initial = enabledHousehold(listOf(w1, w2, w3))
        assertEquals(
            CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 3),
            reconcileCalendarSync(initial, now, backend, onlyIndex = 0),
        )
        val firstHome = backend.mapping().homes.getValue(billA)
        val idFor = { start: Long ->
            firstHome.events.first { it.start == start }.eventId
        }
        val keptId = idFor(w1.start)
        val shiftedOldId = idFor(w2.start)
        val removedId = idFor(w3.start)
        val keptRecord = backend.events.getValue(keptId)

        val shifted =
            Outage("b", startOfDay + 20 * hour + 1800000, startOfDay + 21 * hour + 1800000)
        val added = Outage("d", nextDay + 12 * hour, nextDay + 13 * hour)
        val next =
            initial
                .copy(
                    places =
                        listOf(
                            place(
                                listOf(w1, shifted, added),
                                status = SyncStatus.FRESH,
                                checkedAt = now,
                            ),
                        ),
                )
                .withCalendarSyncEnabled(0, 7L, "Family calendar")
        val changed = reconcileCalendarSync(next, now, backend, onlyIndex = 0)
        assertEquals(
            CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 2, removed = 2),
            changed,
        )
        assertEquals(listOf(shiftedOldId, removedId).toSet(), backend.deletedIds.toSet())
        assertEquals(0, backend.updateCalls)
        assertEquals(keptRecord, backend.events[keptId])
        assertNull(backend.events[shiftedOldId])
        assertNull(backend.events[removedId])
        val newHome = backend.mapping().homes.getValue(billA)
        assertEquals(3, newHome.events.size)
        assertEquals(keptId, newHome.events.first { it.start == w1.start }.eventId)
        assertTrue(newHome.events.any { it.start == shifted.start && it.end == shifted.end })
        assertTrue(newHome.events.any { it.start == added.start && it.end == added.end })

        // Repeat is idempotent with stable IDs.
        val insertsBefore = backend.insertCalls
        val deletesBefore = backend.deleteCalls
        assertEquals(
            CalendarSyncStatus.UP_TO_DATE,
            reconcileCalendarSync(next, now, backend, onlyIndex = 0).status,
        )
        assertEquals(insertsBefore, backend.insertCalls)
        assertEquals(deletesBefore, backend.deleteCalls)
        assertEquals(newHome, backend.mapping().homes.getValue(billA))
    }

    @Test
    fun freshAuthoritativeCancellationRemovesVerifiedEventsButNotUnrelatedOnes() = runTest {
        val backend =
            FakeCalendarBackend().apply {
                withCalendars(selectedCalendar)
                putEvent(
                    500L,
                    title = "Scheduled power outage",
                    start = startOfDay + 18 * hour,
                    end = startOfDay + 19 * hour,
                )
            }
        val initial =
            enabledHousehold(
                listOf(
                    Outage("private-a", startOfDay + 18 * hour, startOfDay + 19 * hour),
                    Outage("private-b", startOfDay + 20 * hour, startOfDay + 21 * hour),
                ),
            )
        assertEquals(
            CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 2),
            reconcileCalendarSync(initial, now, backend, onlyIndex = 0),
        )
        val appIds = backend.mapping().homes.getValue(billA).events.map { it.eventId }.toSet()
        val unrelatedBefore = backend.events[500L]

        val emptyFresh =
            initial
                .copy(places = listOf(place(emptyList(), checkedAt = now)))
                .withCalendarSyncEnabled(0, 7L, "Family calendar")
        val canceled = reconcileCalendarSync(emptyFresh, now, backend, onlyIndex = 0)
        assertEquals(
            CalendarSyncResult(CalendarSyncStatus.SYNCED, removed = 2),
            canceled,
        )
        assertEquals(appIds, backend.deletedIds.toSet())
        assertTrue(backend.events.keys.none { it in appIds })
        assertEquals(unrelatedBefore, backend.events[500L])
        assertNull(backend.mapping().homes[billA])
        assertEquals(
            CalendarSyncStatus.UP_TO_DATE,
            reconcileCalendarSync(emptyFresh, now, backend, onlyIndex = 0).status,
        )
    }

    @Test
    fun staleIncompleteOfflineDemoAndFailedSchedulesNeverModifyCalendarEvents() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val initial = enabledHousehold()
        assertEquals(
            CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 3),
            reconcileCalendarSync(initial, now, backend, onlyIndex = 0),
        )
        val eventsBefore = backend.events.toMap()
        val mappingBefore = backend.mapping()
        val writesBefore = backend.operationCounts()

        val freshPlace = initial.places[0]
        val schedule = assertNotNull(freshPlace.feed.schedule)
        val variants =
            listOf(
                initial.copy(
                    places = listOf(freshPlace.copy(feed = Feed(schedule, SyncStatus.STALE))),
                ),
                initial.copy(
                    places =
                        listOf(
                            freshPlace.copy(
                                feed =
                                    Feed(
                                        schedule.copy(checkedAt = now - STALE_MS),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                        ),
                ),
                initial.copy(
                    places =
                        listOf(
                            freshPlace.copy(
                                feed = Feed(schedule.copy(until = now), SyncStatus.FRESH),
                            ),
                        ),
                ),
                initial.copy(
                    places = listOf(freshPlace.copy(feed = Feed(schedule, SyncStatus.EXPIRED))),
                ),
                initial.copy(
                    places = listOf(freshPlace.copy(feed = Feed(schedule, SyncStatus.UNKNOWN))),
                ),
                initial.copy(places = listOf(freshPlace.copy(feed = Feed(null, SyncStatus.FRESH)))),
                initial.copy(places = listOf(freshPlace.copy(issue = FetchIssue.PARTIAL))),
                initial.copy(places = listOf(freshPlace.copy(issue = FetchIssue.NETWORK))),
                initial.copy(offline = true),
                initial.copy(demo = true),
                initial.copy(places = listOf(freshPlace.copy(account = null))),
            )
        for (variant in variants) {
            val result = reconcileCalendarSync(variant, now, backend, onlyIndex = 0)
            assertTrue(
                result.status == CalendarSyncStatus.WAITING_FOR_FRESH ||
                    result.status == CalendarSyncStatus.DISABLED,
                "unexpected ${result.status}",
            )
            assertEquals(writesBefore, backend.operationCounts())
            assertEquals(eventsBefore, backend.events)
            assertEquals(mappingBefore, backend.mapping())
        }

        // An invalid schedule or zero window is not authoritative cancellation either.
        val invalid =
            initial.copy(
                places =
                    listOf(
                        freshPlace.copy(
                            feed =
                                Feed(
                                    schedule.copy(outages = listOf(Outage("bad", 10, 5))),
                                    SyncStatus.FRESH,
                                ),
                        ),
                    ),
            )
        assertEquals(
            CalendarSyncStatus.WAITING_FOR_FRESH,
            reconcileCalendarSync(invalid, now, backend, onlyIndex = 0).status,
        )
        assertEquals(eventsBefore, backend.events)
        assertEquals(writesBefore, backend.operationCounts())
    }

    @Test
    fun optOutLeavesEventsAndMappingInPlaceAndReenableResumesIdempotently() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val initial = enabledHousehold()
        reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        val eventsBefore = backend.events.toMap()
        val mappingBefore = backend.mapping()
        val countsBefore = backend.operationCounts()

        val off = initial.withCalendarSyncDisabled(0)
        val result = reconcileCalendarSync(off, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.DISABLED, result.status)
        assertEquals(countsBefore, backend.operationCounts())
        assertEquals(eventsBefore, backend.events)
        assertEquals(mappingBefore, backend.mapping())

        // Automatic pass with only opted-out homes also makes no provider calls.
        assertEquals(
            CalendarSyncStatus.DISABLED,
            reconcileCalendarSync(off, now, backend).status,
        )
        assertEquals(countsBefore, backend.operationCounts())
        assertEquals(eventsBefore, backend.events)

        // Re-enabling the same home and calendar adopts the intact sealed mapping unchanged.
        val reenabled = off.withCalendarSyncEnabled(0, 7L, "Family calendar")
        val resumed = reconcileCalendarSync(reenabled, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, resumed.status)
        assertEquals(eventsBefore, backend.events)
        assertEquals(mappingBefore, backend.mapping())
        assertEquals(countsBefore[1], backend.insertCalls)
        assertEquals(countsBefore[2], backend.updateCalls)
        assertEquals(countsBefore[3], backend.deleteCalls)

        // Disconnecting the account also leaves events and mapping untouched.
        val disconnected = initial.copy(places = listOf(initial.places[0].copy(account = null)))
        val disconnectedCounts = backend.operationCounts()
        val disconnectedResult = reconcileCalendarSync(disconnected, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.DISABLED, disconnectedResult.status)
        assertEquals(disconnectedCounts, backend.operationCounts())
        assertEquals(eventsBefore, backend.events)
        assertEquals(mappingBefore, backend.mapping())
    }

    @Test
    fun userEditedUnrelatedAndDeletedEventsAreNeverTouched() = runTest {
        val backend =
            FakeCalendarBackend().apply {
                withCalendars(selectedCalendar)
                putEvent(
                    500L,
                    title = "Scheduled power outage",
                    start = startOfDay + 18 * hour,
                    end = startOfDay + 19 * hour,
                )
            }
        val w1 = Outage("a", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val w2 = Outage("b", startOfDay + 20 * hour, startOfDay + 21 * hour)
        val initial = enabledHousehold(listOf(w1, w2))
        reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        val home = backend.mapping().homes.getValue(billA)
        val w1Id = home.events.first { it.start == w1.start }.eventId
        val w2Id = home.events.first { it.start == w2.start }.eventId
        val unrelatedBefore = backend.events[500L]
        val insertsAfterFirst = backend.insertCalls

        // User edits the title and time of the W1 event while keeping the app-owned marker.
        val edited =
            backend.events
                .getValue(w1Id)
                .copy(
                    title = "My edited appointment",
                    start = w1.start + 15 * 60_000L,
                    end = w1.end + 15 * 60_000L,
                )
        backend.events[w1Id] = edited
        val sameSchedule = reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, sameSchedule.status)
        assertEquals(edited, backend.events[w1Id])
        assertEquals(insertsAfterFirst, backend.insertCalls)
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)
        assertEquals(home, backend.mapping().homes.getValue(billA))

        // Canceling the edited window must not delete or modify the user-edited event.
        val onlyW2 =
            initial
                .copy(places = listOf(place(listOf(w2), checkedAt = now)))
                .withCalendarSyncEnabled(0, 7L, "Family calendar")
        val canceled = reconcileCalendarSync(onlyW2, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, canceled.status)
        assertEquals(edited, backend.events[w1Id])
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)
        val afterDrop = backend.mapping().homes.getValue(billA)
        assertEquals(listOf(w2Id), afterDrop.events.map { it.eventId })

        // An event whose identity marker changed is foreign; leave it, retire the binding, and
        // suppress the window so no duplicate is created or retried.
        val foreign =
            backend.events
                .getValue(w2Id)
                .copy(
                    identity = "other-app://reused-id",
                    title = "Unrelated reused id",
                )
        backend.events[w2Id] = foreign
        val replaced = reconcileCalendarSync(onlyW2, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, replaced.status)
        assertEquals(foreign, backend.events[w2Id])
        assertEquals(insertsAfterFirst, backend.insertCalls)
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)
        val afterForeign = backend.mapping().homes.getValue(billA)
        assertTrue(afterForeign.events.isEmpty())
        assertEquals(
            listOf(CalendarSuppressedWindow(w2.start, w2.end)),
            afterForeign.suppressed,
        )
        val repeatedForeign = reconcileCalendarSync(onlyW2, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, repeatedForeign.status)
        assertEquals(insertsAfterFirst, backend.insertCalls)
        assertEquals(afterForeign, backend.mapping().homes.getValue(billA))

        // A fresh authoritative empty schedule still never touches edits or foreign rows and
        // retains suppression only for future windows; no events are removed here.
        val emptyFresh =
            onlyW2
                .copy(places = listOf(place(emptyList(), checkedAt = now)))
                .withCalendarSyncEnabled(0, 7L, "Family calendar")
        reconcileCalendarSync(emptyFresh, now, backend, onlyIndex = 0)
        assertEquals(edited, backend.events[w1Id])
        assertEquals(foreign, backend.events[w2Id])
        assertEquals(unrelatedBefore, backend.events[500L])
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)
        val afterEmpty = backend.mapping().homes.getValue(billA)
        assertTrue(afterEmpty.events.isEmpty())
        assertEquals(
            listOf(CalendarSuppressedWindow(w2.start, w2.end)),
            afterEmpty.suppressed,
        )
    }

    @Test
    fun pastMappingsAreRetiredWithoutDeletingPastOrOutOfCoverageEvents() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val past = Outage("past", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val partial = Outage("partial", nextDay + 10 * hour, nextDay + 11 * hour)
        val beyond = Outage("beyond", nextDay + 12 * hour, nextDay + 13 * hour)
        val initial = enabledHousehold(listOf(past, partial, beyond))
        assertEquals(
            CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 3),
            reconcileCalendarSync(initial, now, backend, onlyIndex = 0),
        )
        val oldHome = backend.mapping().homes.getValue(billA)
        val oldRecords =
            oldHome.events.associate { it.eventId to backend.events.getValue(it.eventId) }
        val pastBinding = oldHome.events.first { it.start == past.start }
        val preservedBindings =
            oldHome.events.filter { it.start == partial.start || it.start == beyond.start }
        val readsBefore = backend.readCalls
        val insertsBefore = backend.insertCalls

        val later = startOfDay + 20 * hour
        val coverageUntil = nextDay + 10 * hour + 30 * 60_000L
        val freshWindow = Outage("new", nextDay + 9 * hour, nextDay + 10 * hour)
        val fresh =
            initial
                .copy(
                    places =
                        listOf(
                            place(
                                listOf(freshWindow),
                                checkedAt = later,
                                from = startOfDay,
                                until = coverageUntil,
                            ),
                        ),
                )
                .withCalendarSyncEnabled(0, 7L, "Family calendar")
        val result = reconcileCalendarSync(fresh, later, backend, onlyIndex = 0)
        assertEquals(
            CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 1),
            result,
        )
        assertEquals(0, backend.deleteCalls)
        assertEquals(0, backend.updateCalls)
        assertEquals(insertsBefore + 1, backend.insertCalls)
        // Past and out-of-range future bindings are never read or mutated.
        assertEquals(readsBefore, backend.readCalls)
        for ((id, record) in oldRecords) {
            assertEquals(record, backend.events[id])
        }
        val newHome = backend.mapping().homes.getValue(billA)
        assertTrue(newHome.events.none { it.eventId == pastBinding.eventId })
        for (binding in preservedBindings) {
            assertTrue(binding in newHome.events)
            assertEquals(
                oldRecords.getValue(binding.eventId),
                backend.events.getValue(binding.eventId),
            )
        }
        val createdBinding = newHome.events.single { it.start == freshWindow.start }
        assertEquals(
            Words(Language.EN).calendarEventSummary(false),
            backend.events.getValue(createdBinding.eventId).title,
        )

        val repeat = reconcileCalendarSync(fresh, later, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, repeat.status)
        assertEquals(insertsBefore + 1, backend.insertCalls)
        assertEquals(0, backend.deleteCalls)
        assertEquals(readsBefore + 1, backend.readCalls)
        assertEquals(newHome, backend.mapping().homes.getValue(billA))
    }

    @Test
    fun strippedIdentityAndUserDeletedEventsAreSuppressedWithoutDuplicates() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val w1 = Outage("a", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val w2 = Outage("b", startOfDay + 20 * hour, startOfDay + 21 * hour)
        val initial = enabledHousehold(listOf(w1, w2))
        reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        val firstHome = backend.mapping().homes.getValue(billA)
        val w1Id = firstHome.events.first { it.start == w1.start }.eventId
        val w2Id = firstHome.events.first { it.start == w2.start }.eventId
        val insertsAfterInitial = backend.insertCalls

        // Provider strips CUSTOM_APP_URI: leave the row intact, retire its binding and suppress
        // the window rather than inserting a duplicate.
        val stripped = backend.events.getValue(w1Id).copy(identity = "")
        backend.events[w1Id] = stripped
        val strippedResult = reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, strippedResult.status)
        assertEquals(stripped, backend.events[w1Id])
        assertEquals(insertsAfterInitial, backend.insertCalls)
        assertEquals(0, backend.deleteCalls)
        assertEquals(0, backend.updateCalls)
        val afterStripped = backend.mapping().homes.getValue(billA)
        assertEquals(listOf(w2Id), afterStripped.events.map { it.eventId })
        assertEquals(
            listOf(CalendarSuppressedWindow(w1.start, w1.end)),
            afterStripped.suppressed,
        )
        val repeatedStripped = reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, repeatedStripped.status)
        assertEquals(insertsAfterInitial, backend.insertCalls)
        assertEquals(afterStripped, backend.mapping().homes.getValue(billA))

        // User removes an event: do not recreate it, retain a suppression for that window.
        backend.events.remove(w2Id)
        val removedResult = reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, removedResult.status)
        assertEquals(insertsAfterInitial, backend.insertCalls)
        assertFalse(w2Id in backend.events)
        val afterRemoved = backend.mapping().homes.getValue(billA)
        assertTrue(afterRemoved.events.isEmpty())
        assertEquals(
            listOf(
                CalendarSuppressedWindow(w1.start, w1.end),
                CalendarSuppressedWindow(w2.start, w2.end),
            ),
            afterRemoved.suppressed,
        )
        val repeatedRemoved = reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, repeatedRemoved.status)
        assertEquals(insertsAfterInitial, backend.insertCalls)
        assertTrue(w2Id !in backend.events)
        assertEquals(afterRemoved, backend.mapping().homes.getValue(billA))

        // A genuinely new authoritative window is still created; suppressed windows stay absent.
        val w3 = Outage("c", startOfDay + 22 * hour, startOfDay + 23 * hour)
        val withNew =
            initial
                .copy(places = listOf(place(listOf(w1, w2, w3), checkedAt = now)))
                .withCalendarSyncEnabled(0, 7L, "Family calendar")
        val added = reconcileCalendarSync(withNew, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 1), added)
        assertEquals(insertsAfterInitial + 1, backend.insertCalls)
        assertEquals(stripped, backend.events[w1Id])
        assertTrue(w2Id !in backend.events)
        val finalHome = backend.mapping().homes.getValue(billA)
        assertEquals(1, finalHome.events.size)
        assertEquals(w3.start, finalHome.events.single().start)
        assertEquals(2, finalHome.suppressed.size)
    }

    @Test
    fun unmanagedProviderEditsAndConcurrentMutationGuardLeaveEventsIntact() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val w = Outage("a", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val initial = enabledHousehold(listOf(w))
        reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        val eventId = backend.mapping().homes.getValue(billA).events.single().eventId
        val clean = backend.events.getValue(eventId)
        val inserts = backend.insertCalls

        // Location/reminder/attendee/recurrence/all-day/timezone style edits are represented by
        // providerDetailsUnchanged=false: never overwrite or remove the row.
        val extended = clean.copy(providerDetailsUnchanged = false)
        backend.events[eventId] = extended
        val unchangedRun = reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, unchangedRun.status)
        assertEquals(extended, backend.events[eventId])
        assertEquals(inserts, backend.insertCalls)
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)
        assertEquals(
            listOf(eventId),
            backend.mapping().homes.getValue(billA).events.map { it.eventId },
        )

        val emptyFresh =
            initial
                .copy(places = listOf(place(emptyList(), checkedAt = now)))
                .withCalendarSyncEnabled(0, 7L, "Family calendar")
        val cancelExtended = reconcileCalendarSync(emptyFresh, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, cancelExtended.status)
        assertEquals(extended, backend.events[eventId])
        assertEquals(0, backend.deleteCalls)
        assertNull(backend.mapping().homes[billA])

        // A provider-side edit after app verification but before deletion returns CHANGED; the
        // row stays untouched and only the stale binding is relinquished.
        val deleteBackend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        reconcileCalendarSync(initial, now, deleteBackend, onlyIndex = 0)
        val deleteId = deleteBackend.mapping().homes.getValue(billA).events.single().eventId
        deleteBackend.beforeDeleteMutation = {
            deleteBackend.events[deleteId] =
                deleteBackend.events.getValue(deleteId).copy(providerDetailsUnchanged = false)
        }
        val deleteRace = reconcileCalendarSync(emptyFresh, now, deleteBackend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, deleteRace.status)
        assertEquals(1, deleteBackend.deleteCalls)
        assertTrue(deleteBackend.deletedIds.isEmpty())
        assertFalse(deleteBackend.events.getValue(deleteId).providerDetailsUnchanged)
        assertNull(deleteBackend.mapping().homes[billA])

        // The same race during an update fails closed with the old mapping and event intact.
        val updateBackend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        reconcileCalendarSync(initial, now, updateBackend, onlyIndex = 0)
        val updateBinding = updateBackend.mapping().homes.getValue(billA).events.single()
        val updateRecord = updateBackend.events.getValue(updateBinding.eventId)
        updateBackend.beforeUpdateMutation = {
            updateBackend.events[updateBinding.eventId] =
                updateBackend.events
                    .getValue(updateBinding.eventId)
                    .copy(
                        providerDetailsUnchanged = false,
                    )
        }
        val updateRace =
            reconcileCalendarSync(
                initial.copy(language = Language.TR),
                now,
                updateBackend,
                onlyIndex = 0,
            )
        assertEquals(CalendarSyncStatus.FAILED, updateRace.status)
        assertEquals(1, updateBackend.updateCalls)
        assertTrue(updateBackend.updatedIds.isEmpty())
        assertEquals(
            updateRecord.copy(providerDetailsUnchanged = false),
            updateBackend.events.getValue(updateBinding.eventId),
        )
        assertEquals(updateBinding, updateBackend.mapping().homes.getValue(billA).events.single())
    }

    @Test
    fun perHomeCalendarSelectionSurvivesReconnect() {
        val original =
            WritableCalendar(
                7L,
                "Family calendar",
                "owner@example.com",
                "com.google",
                "owner@example.com",
            )
        val base = household(listOf(place(sampleOutages()))).withCalendarSyncEnabled(0, original)
        val reconnected =
            Place(
                feed =
                    Feed(Schedule(2, now, startOfDay, until(), sampleOutages()), SyncStatus.FRESH),
                account = Account("new-token", billA),
                name = "Private villa",
            )
        val merged = base.withHomes(listOf(reconnected))
        val place = merged.places.single()
        assertTrue(place.calendarSync)
        assertEquals(7L, place.calendarSyncId)
        assertEquals("Family calendar", place.calendarSyncName)
        assertEquals("owner@example.com", place.calendarSyncAccount)
        assertEquals("com.google", place.calendarSyncAccountType)
        assertEquals("owner@example.com", place.calendarSyncOwner)
        assertTrue(place.matchesCalendarSelection(original))
        assertEquals("new-token", place.account?.token)
        assertEquals(billA, place.account?.bill)
    }

    @Test
    fun reusedCalendarIdWithDifferentRecipientIsNotTreatedAsSameDestination() = runTest {
        val original =
            WritableCalendar(
                7L,
                "Family calendar",
                "owner-a@example.com",
                "com.google",
                "owner-a@example.com",
            )
        val reused =
            WritableCalendar(
                7L,
                "Family calendar",
                "owner-b@example.com",
                "com.google",
                "owner-b@example.com",
            )
        val backend = FakeCalendarBackend().apply { withCalendars(original) }
        val state = household(listOf(place(sampleOutages()))).withCalendarSyncEnabled(0, original)
        assertEquals(
            CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 3),
            reconcileCalendarSync(state, now, backend, onlyIndex = 0),
        )
        val oldHome = backend.mapping().homes.getValue(billA)
        assertEquals("owner-a@example.com", oldHome.accountName)
        assertEquals("Family calendar", oldHome.calendarName)
        val oldEvents =
            oldHome.events.associate { it.eventId to backend.events.getValue(it.eventId) }
        val writesBefore =
            listOf(
                backend.readCalls,
                backend.insertCalls,
                backend.updateCalls,
                backend.deleteCalls,
                backend.requestCalls,
            )

        // Same numeric calendar ID now belongs to another recipient; fail closed with no writes.
        backend.withCalendars(reused)
        val blocked = reconcileCalendarSync(state, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.CALENDAR_UNAVAILABLE, blocked.status)
        assertEquals(
            writesBefore,
            listOf(
                backend.readCalls,
                backend.insertCalls,
                backend.updateCalls,
                backend.deleteCalls,
                backend.requestCalls,
            ),
        )
        assertEquals(oldHome, backend.mapping().homes.getValue(billA))
        for ((id, record) in oldEvents) assertEquals(record, backend.events[id])

        // Explicit reselection of the reused destination replaces ownership without reading or
        // touching bindings from the old recipient.
        val reselected = state.withCalendarSyncEnabled(0, reused)
        assertTrue(reselected.places.single().matchesCalendarSelection(reused))
        val readsBefore = backend.readCalls
        val result = reconcileCalendarSync(reselected, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 3), result)
        assertEquals(readsBefore, backend.readCalls)
        assertEquals(0, backend.deleteCalls)
        assertEquals(0, backend.updateCalls)
        for ((id, record) in oldEvents) assertEquals(record, backend.events[id])
        val newHome = backend.mapping().homes.getValue(billA)
        assertEquals(7L, newHome.calendarId)
        assertEquals("owner-b@example.com", newHome.accountName)
        assertEquals("com.google", newHome.accountType)
        assertEquals("owner-b@example.com", newHome.ownerAccount)
        assertEquals("Family calendar", newHome.calendarName)
        assertEquals(3, newHome.events.size)
        assertTrue(newHome.events.none { it.eventId in oldEvents.keys })
    }

    @Test
    fun savedConsentAndDestinationAreRevalidatedBeforeAnyWrites() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val initial = enabledHousehold()
        val platform = FakePlatform(calendar = backend)
        save(platform, initial)
        val disabled = initial.withCalendarSyncDisabled(0)
        save(platform, disabled)
        val beforeDisabled = backend.operationCounts()
        val staleDisabled =
            reconcileCalendarSync(
                initial,
                now,
                backend,
                onlyIndex = 0,
                currentHousehold = { load(platform) },
            )
        assertEquals(CalendarSyncStatus.DISABLED, staleDisabled.status)
        assertEquals(beforeDisabled, backend.operationCounts())
        assertTrue(backend.events.isEmpty())

        val changed = initial.withCalendarSyncEnabled(0, secondCalendar)
        save(platform, changed)
        val beforeChanged = backend.operationCounts()
        val staleChanged =
            reconcileCalendarSync(
                initial,
                now,
                backend,
                onlyIndex = 0,
                currentHousehold = { load(platform) },
            )
        assertEquals(CalendarSyncStatus.FAILED, staleChanged.status)
        assertEquals(beforeChanged, backend.operationCounts())
        assertTrue(backend.events.isEmpty())

        val failedLoad =
            reconcileCalendarSync(
                initial,
                now,
                backend,
                onlyIndex = 0,
                currentHousehold = { error("unreadable current state") },
            )
        assertEquals(CalendarSyncStatus.FAILED, failedLoad.status)
        assertEquals(beforeChanged, backend.operationCounts())

        // Consent can change after provider reads; it is checked again before the first write.
        val raceBackend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        var checks = 0
        val race =
            reconcileCalendarSync(
                initial,
                now,
                raceBackend,
                onlyIndex = 0,
                currentHousehold = {
                    checks++
                    if (checks == 1) initial else disabled
                },
            )
        assertEquals(CalendarSyncStatus.DISABLED, race.status)
        assertEquals(2, checks)
        assertEquals(0, raceBackend.saveCalls)
        assertEquals(0, raceBackend.insertCalls)
        assertEquals(0, raceBackend.updateCalls)
        assertEquals(0, raceBackend.deleteCalls)
        assertTrue(raceBackend.events.isEmpty())

        val autoBackend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val autoBefore = autoBackend.operationCounts()
        val auto =
            reconcileCalendarSync(
                initial,
                now,
                autoBackend,
                currentHousehold = { disabled },
            )
        assertEquals(CalendarSyncStatus.DISABLED, auto.status)
        assertEquals(autoBefore, autoBackend.operationCounts())
    }

    @Test
    fun permissionsUnavailableCalendarsCorruptMappingsAndWriteFailuresFailClosed() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val initial = enabledHousehold()
        reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        val eventsBefore = backend.events.toMap()
        val mappingBefore = backend.mapping()
        val inserts = backend.insertCalls
        val updates = backend.updateCalls
        val deletes = backend.deleteCalls

        backend.permission = false
        val requestsBefore = backend.requestCalls
        val denied = reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.PERMISSION_REQUIRED, denied.status)
        assertEquals(requestsBefore, backend.requestCalls)
        assertEquals(eventsBefore, backend.events)
        assertEquals(mappingBefore, backend.mapping())
        assertEquals(inserts, backend.insertCalls)
        assertEquals(updates, backend.updateCalls)
        assertEquals(deletes, backend.deleteCalls)
        backend.permission = true

        backend.failRead = true
        assertEquals(
            CalendarSyncStatus.FAILED,
            reconcileCalendarSync(initial, now, backend, onlyIndex = 0).status,
        )
        assertEquals(eventsBefore, backend.events)
        assertEquals(mappingBefore, backend.mapping())
        assertEquals(inserts, backend.insertCalls)
        assertEquals(updates, backend.updateCalls)
        assertEquals(deletes, backend.deleteCalls)
        backend.failRead = false

        backend.withCalendars(secondCalendar)
        val unavailable = reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.CALENDAR_UNAVAILABLE, unavailable.status)
        assertEquals(eventsBefore, backend.events)
        assertEquals(mappingBefore, backend.mapping())
        assertEquals(inserts, backend.insertCalls)
        assertEquals(updates, backend.updateCalls)
        assertEquals(deletes, backend.deleteCalls)
        backend.withCalendars(selectedCalendar)

        backend.writableReturnsNull = true
        assertEquals(
            CalendarSyncStatus.FAILED,
            reconcileCalendarSync(initial, now, backend, onlyIndex = 0).status,
        )
        assertEquals(eventsBefore, backend.events)
        backend.writableReturnsNull = false

        backend.mappingLoad = CalendarMappingLoad.Corrupt
        val corruptReadBefore = backend.readCalls
        val corrupt = reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.MAPPING_UNAVAILABLE, corrupt.status)
        assertEquals(corruptReadBefore, backend.readCalls)
        assertEquals(eventsBefore, backend.events)
        assertEquals(inserts, backend.insertCalls)
        assertEquals(updates, backend.updateCalls)
        assertEquals(deletes, backend.deleteCalls)

        val invalidMapping =
            CalendarSyncMapping(
                homes =
                    mapOf(
                        billA to
                            HomeCalendarSync(
                                calendarId = 7L,
                                events =
                                    listOf(
                                        CalendarEventBinding(
                                            calendarId = 7L,
                                            eventId = 100L,
                                            identity = "foreign://not-ours",
                                            title = "x",
                                            description = "y",
                                            start = 1,
                                            end = 2,
                                        ),
                                    ),
                            ),
                    ),
            )
        backend.mappingLoad = CalendarMappingLoad.Loaded(invalidMapping)
        assertEquals(
            CalendarSyncStatus.MAPPING_UNAVAILABLE,
            reconcileCalendarSync(initial, now, backend, onlyIndex = 0).status,
        )
        assertEquals(eventsBefore, backend.events)
        backend.mappingLoad = CalendarMappingLoad.Loaded(mappingBefore)

        // Mapping persist failure after a new insert rolls back only that just-created row.
        val cleanBackend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val fresh =
            enabledHousehold(
                listOf(Outage("x", startOfDay + 18 * hour, startOfDay + 19 * hour)),
            )
        cleanBackend.failSave = true
        val saveFailure = reconcileCalendarSync(fresh, now, cleanBackend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.FAILED, saveFailure.status)
        assertEquals(1, cleanBackend.insertCalls)
        assertEquals(1, cleanBackend.deleteCalls)
        assertTrue(cleanBackend.events.isEmpty())
        assertEquals(CalendarSyncMapping(), cleanBackend.mapping())

        // Insert failure leaves no mapping or events; invalid identity is rejected pre-insert.
        cleanBackend.failSave = false
        cleanBackend.failInsert = true
        assertEquals(
            CalendarSyncStatus.FAILED,
            reconcileCalendarSync(fresh, now, cleanBackend, onlyIndex = 0).status,
        )
        assertTrue(cleanBackend.events.isEmpty())
        assertEquals(CalendarSyncMapping(), cleanBackend.mapping())
        cleanBackend.failInsert = false
        cleanBackend.identityOverride = "not-ours"
        assertEquals(
            CalendarSyncStatus.FAILED,
            reconcileCalendarSync(fresh, now, cleanBackend, onlyIndex = 0).status,
        )
        assertTrue(cleanBackend.events.isEmpty())
        cleanBackend.identityOverride = null

        // A changed row discovered at delete time is relinquished without deletion.
        val raceBackend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val raceInitial =
            enabledHousehold(
                listOf(Outage("x", startOfDay + 18 * hour, startOfDay + 19 * hour)),
            )
        reconcileCalendarSync(raceInitial, now, raceBackend, onlyIndex = 0)
        val raceId = raceBackend.mapping().homes.getValue(billA).events.single().eventId
        val raceRecord = raceBackend.events.getValue(raceId)
        // A user edit discovered during removal leaves the row untouched, drops only the binding.
        raceBackend.events[raceId] = raceRecord.copy(title = "Edited before delete")
        val raceEmpty =
            raceInitial
                .copy(places = listOf(place(emptyList(), checkedAt = now)))
                .withCalendarSyncEnabled(0, 7L, "Family calendar")
        val raceResult = reconcileCalendarSync(raceEmpty, now, raceBackend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, raceResult.status)
        assertEquals("Edited before delete", raceBackend.events.getValue(raceId).title)
        assertTrue(raceBackend.mapping().homes[billA] == null)

        // A provider-side CHANGED result during deletion also leaves the row untouched.
        val changedDelete = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        reconcileCalendarSync(raceInitial, now, changedDelete, onlyIndex = 0)
        val changedDeleteId = changedDelete.mapping().homes.getValue(billA).events.single().eventId
        changedDelete.returnChangedOnDelete = true
        val changedDeleteResult =
            reconcileCalendarSync(raceEmpty, now, changedDelete, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, changedDeleteResult.status)
        assertNotNull(changedDelete.events[changedDeleteId])
        assertTrue(changedDelete.deletedIds.isEmpty())
        assertTrue(changedDelete.mapping().homes[billA] == null)

        // A provider-side CHANGED result during update fails closed with the old mapping intact.
        val changedUpdate = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        reconcileCalendarSync(raceInitial, now, changedUpdate, onlyIndex = 0)
        val updateBinding = changedUpdate.mapping().homes.getValue(billA).events.single()
        val updateRecord = changedUpdate.events.getValue(updateBinding.eventId)
        changedUpdate.returnChangedOnUpdate = true
        val changedUpdateResult =
            reconcileCalendarSync(
                raceInitial.copy(language = Language.TR),
                now,
                changedUpdate,
                onlyIndex = 0,
            )
        assertEquals(CalendarSyncStatus.FAILED, changedUpdateResult.status)
        assertEquals(updateRecord, changedUpdate.events.getValue(updateBinding.eventId))
        assertEquals(
            changedUpdate.mapping().homes.getValue(billA).events.single(),
            updateBinding,
        )
    }

    @Test
    fun selectingAnotherWritableCalendarLeavesOldEventsAndUsesNewMapping() = runTest {
        val backend =
            FakeCalendarBackend().apply { withCalendars(selectedCalendar, secondCalendar) }
        val initial = enabledHousehold()
        reconcileCalendarSync(initial, now, backend, onlyIndex = 0)
        val oldHome = backend.mapping().homes.getValue(billA)
        val oldEvents =
            oldHome.events.associate { it.eventId to backend.events.getValue(it.eventId) }

        val changed =
            initial.withCalendarSyncEnabled(0, secondCalendar.id, secondCalendar.displayName)
        val result = reconcileCalendarSync(changed, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 3), result)
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)
        for ((id, record) in oldEvents) {
            assertEquals(record, backend.events[id])
            assertTrue(id !in backend.readIds)
        }
        val newHome = backend.mapping().homes.getValue(billA)
        assertEquals(secondCalendar.id, newHome.calendarId)
        assertEquals(3, newHome.events.size)
        assertTrue(newHome.events.all { it.calendarId == secondCalendar.id })
        assertTrue(newHome.events.none { it.eventId in oldEvents.keys })
        assertTrue(
            newHome.events.all {
                backend.events.getValue(it.eventId).calendarId == secondCalendar.id
            },
        )

        val again = reconcileCalendarSync(changed, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.UP_TO_DATE, again.status)
        assertEquals(6, backend.insertCalls)

        // A selection that is not writable fails closed without changing old events or mapping.
        val readOnly = changed.withCalendarSyncEnabled(0, 99L, "Read only")
        val unavailable = reconcileCalendarSync(readOnly, now, backend, onlyIndex = 0)
        assertEquals(CalendarSyncStatus.CALENDAR_UNAVAILABLE, unavailable.status)
        assertEquals(newHome, backend.mapping().homes.getValue(billA))
        val stillOld = oldEvents.keys
        for (id in stillOld) assertNotNull(backend.events[id])
    }

    @Test
    fun homesAreIsolatedAndRevokedHomeKeepsExistingEvents() = runTest {
        val backend =
            FakeCalendarBackend().apply { withCalendars(selectedCalendar, secondCalendar) }
        val homeA =
            place(
                listOf(
                    Outage("a1", startOfDay + 18 * hour, startOfDay + 19 * hour),
                    Outage("a2", startOfDay + 20 * hour, startOfDay + 21 * hour),
                ),
            )
        val homeB =
            place(
                listOf(Outage("b1", nextDay + 10 * hour, nextDay + 11 * hour)),
                accountBill = billB,
                accountToken = otherToken,
                name = "Other home",
            )
        val base = household(listOf(homeA, homeB))
        val onlyA = base.withCalendarSyncEnabled(0, 7L, "Family calendar")
        val first = reconcileCalendarSync(onlyA, now, backend)
        assertEquals(CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 2), first)
        assertEquals(setOf(billA), backend.mapping().homes.keys)
        assertTrue(backend.mapping().homes.getValue(billA).events.all { it.calendarId == 7L })

        val both = onlyA.withCalendarSyncEnabled(1, 9L, "Work calendar")
        val second = reconcileCalendarSync(both, now, backend)
        assertEquals(CalendarSyncResult(CalendarSyncStatus.SYNCED, created = 1), second)
        assertEquals(setOf(billA, billB), backend.mapping().homes.keys)
        assertEquals(9L, backend.mapping().homes.getValue(billB).calendarId)
        val bEventId = backend.mapping().homes.getValue(billB).events.single().eventId
        val bEventBefore = backend.events.getValue(bEventId)

        // A fresh change for A touches only A's mapping.
        val aRenamed =
            both.copy(
                places =
                    listOf(
                        both.places[0].copy(
                            feed =
                                Feed(
                                    Schedule(
                                        2,
                                        now,
                                        startOfDay,
                                        until(),
                                        listOf(
                                            Outage(
                                                "a1",
                                                startOfDay + 18 * hour,
                                                startOfDay + 19 * hour,
                                            ),
                                        ),
                                    ),
                                    SyncStatus.FRESH,
                                ),
                        ),
                        both.places[1],
                    ),
            )
        val deletesBefore = backend.deleteCalls
        val third = reconcileCalendarSync(aRenamed, now, backend)
        assertEquals(CalendarSyncResult(CalendarSyncStatus.SYNCED, removed = 1), third)
        assertEquals(deletesBefore + 1, backend.deleteCalls)
        assertEquals(bEventBefore, backend.events[bEventId])
        assertEquals(1, backend.mapping().homes.getValue(billA).events.size)
        assertEquals(1, backend.mapping().homes.getValue(billB).events.size)

        // Revoking B's account keeps B's events and mapping untouched.
        val revokedB =
            aRenamed.copy(
                places = listOf(aRenamed.places[0], aRenamed.places[1].copy(account = null)),
            )
        val countsBefore = backend.operationCounts()
        reconcileCalendarSync(revokedB, now, backend)
        assertEquals(bEventBefore, backend.events[bEventId])
        assertEquals(1, backend.mapping().homes.getValue(billB).events.size)
        assertEquals(countsBefore[1], backend.insertCalls)
        assertEquals(countsBefore[2], backend.updateCalls)
        assertEquals(countsBefore[3], backend.deleteCalls)
    }

    @Test
    fun automaticFreshSyncUsesProductionPathAndNeverRequestsPermission() = runTest {
        val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
        val platform = FakePlatform(calendar = backend)
        val pending =
            place(emptyList(), issue = FetchIssue.PENDING, checkedAt = now).let {
                it.copy(feed = Feed(null, SyncStatus.UNKNOWN))
            }
        val initial = household(listOf(pending)).withCalendarSyncEnabled(0, 7L, "Family calendar")
        assertTrue(initial.places[0].calendarSync)
        save(platform, initial)
        val schedule =
            Schedule(
                1,
                now,
                startOfDay,
                until(),
                listOf(Outage("private-row", startOfDay + 18 * hour, startOfDay + 19 * hour)),
            )
        syncWithFetcher(platform, clock = { now }) { _, _ ->
            FetchResult(Update.Snapshot(schedule))
        }
        assertEquals(1, backend.insertCalls)
        assertEquals(1, backend.events.size)
        assertEquals(0, backend.requestCalls)
        val binding = backend.mapping().homes.getValue(billA).events.single()
        val eventId = binding.eventId
        val eventBefore = backend.events.getValue(eventId)

        // A failed fetch must not delete or change calendar events.
        syncWithFetcher(platform, clock = { now }) { _, _ ->
            FetchResult(Update.Failed, FetchIssue.NETWORK)
        }
        assertEquals(SyncStatus.STALE, load(platform).places.single().feed.status)
        assertEquals(eventBefore, backend.events[eventId])
        assertEquals(1, backend.insertCalls)
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)

        // Incomplete / partial fetch must not delete or create events either.
        val partialSchedule =
            schedule.copy(
                revision = 2,
                checkedAt = now,
                outages =
                    listOf(
                        Outage("private-row", startOfDay + 18 * hour, startOfDay + 19 * hour),
                        Outage("private-new", startOfDay + 20 * hour, startOfDay + 21 * hour),
                    ),
            )
        syncWithFetcher(platform, clock = { now }) { _, _ ->
            FetchResult(Update.Snapshot(partialSchedule, complete = false), FetchIssue.PARTIAL)
        }
        assertEquals(eventBefore, backend.events[eventId])
        assertEquals(1, backend.insertCalls)
        assertEquals(0, backend.updateCalls)
        assertEquals(0, backend.deleteCalls)

        // A complete fresh cancellation is authoritative and removes verified app events.
        val emptyFresh = Schedule(3, now, startOfDay, until(), emptyList())
        syncWithFetcher(platform, clock = { now }) { _, _ ->
            FetchResult(Update.Snapshot(emptyFresh))
        }
        assertNull(backend.events[eventId])
        assertEquals(0, backend.events.size)
        assertNull(backend.mapping().homes[billA])
        assertEquals(1, backend.deleteCalls)
        assertEquals(0, backend.requestCalls)
    }

    @Test
    fun mappingSerializesRoundTripAndRejectsInvalidBindings() {
        val binding =
            CalendarEventBinding(
                calendarId = 7L,
                eventId = 100L,
                identity = "${CALENDAR_SYNC_IDENTITY_PREFIX}round-trip",
                title = "Scheduled power outage",
                description = "Generic description",
                start = startOfDay + 18 * hour,
                end = startOfDay + 19 * hour,
            )
        val suppressed = CalendarSuppressedWindow(startOfDay + 20 * hour, startOfDay + 21 * hour)
        val mapping =
            CalendarSyncMapping(
                homes =
                    mapOf(
                        billA to
                            HomeCalendarSync(
                                calendarId = 7L,
                                events = listOf(binding),
                                suppressed = listOf(suppressed),
                                calendarName = "Family calendar",
                                accountName = "owner@example.com",
                                accountType = "com.google",
                                ownerAccount = "owner@example.com",
                            ),
                    ),
            )
        assertTrue(mapping.isValid())
        val encoded = Json.encodeToString(mapping)
        assertEquals(mapping, Json.decodeFromString<CalendarSyncMapping>(encoded))
        assertFalse(
            mapping
                .copy(
                    homes =
                        mapOf(
                            billA to
                                HomeCalendarSync(
                                    calendarId = 7L,
                                    events = listOf(binding),
                                    suppressed = listOf(suppressed, suppressed),
                                ),
                        ),
                )
                .isValid(),
        )
        assertFalse(
            mapping
                .copy(
                    homes =
                        mapOf(
                            billA to
                                HomeCalendarSync(
                                    calendarId = 7L,
                                    events = listOf(binding),
                                    suppressed =
                                        listOf(
                                            CalendarSuppressedWindow(binding.start, binding.end),
                                        ),
                                ),
                        ),
                )
                .isValid(),
        )
        assertFalse(
            mapping
                .copy(
                    homes =
                        mapOf(
                            billA to
                                HomeCalendarSync(
                                    7L,
                                    listOf(binding.copy(identity = "foreign://event")),
                                ),
                        ),
                )
                .isValid(),
        )
        assertFalse(
            mapping
                .copy(
                    homes =
                        mapOf(
                            billA to
                                HomeCalendarSync(
                                    7L,
                                    listOf(binding, binding.copy(eventId = 101L)),
                                ),
                        ),
                )
                .isValid(),
        )
    }

    @Test
    fun eventDescriptionsAndStatusMessagesAreLocalizedWithoutPrivateData() = runTest {
        val descriptions = mutableSetOf<String>()
        for (language in Language.entries) {
            val backend = FakeCalendarBackend().apply { withCalendars(selectedCalendar) }
            val state = enabledHousehold(language = language)
            reconcileCalendarSync(state, now, backend, onlyIndex = 0)
            val words = Words(language)
            val record = backend.events.values.first()
            assertEquals(words.calendarEventSummary(false), record.title)
            assertEquals(words.calendarSyncEventDescription, record.description)
            descriptions += record.description
            val visible = record.title + "\n" + record.description + "\n" + record.identity
            assertFalse(visible.contains("Private villa"))
            assertFalse(visible.contains(secretToken))
            assertFalse(visible.contains(billA))
            assertFalse(visible.contains("private-"))
            assertFalse(visible.contains(words.sample))
            for (status in CalendarSyncStatus.entries) {
                assertTrue(words.calendarSyncStatusText(status).isNotBlank())
            }
        }
        assertEquals(3, descriptions.size)
    }
}
