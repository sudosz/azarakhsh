package io.github.sudosz.azarakhsh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class PlannerTest {
    private val july11 = dayStart(LocalDate(2026, 7, 11))
    private val july12 = dayStart(LocalDate(2026, 7, 12))
    private val july13 = dayStart(LocalDate(2026, 7, 13))
    private val day = 24 * HOUR

    @Test
    fun planNeedsAUsableSchedule() {
        val outage = Outage("home", july11 + HOUR, july11 + 2 * HOUR)
        val schedule = Schedule(1, july11, july11, july11 + day, listOf(outage))

        assertTrue(plan(Feed(), july11, setOf(30)).isEmpty())
        assertTrue(plan(Feed(null, SyncStatus.FRESH), july11, setOf(30)).isEmpty())
        assertTrue(plan(Feed(schedule, SyncStatus.UNKNOWN), july11, setOf(30)).isEmpty())
        assertTrue(plan(Feed(schedule, SyncStatus.REVOKED), july11, setOf(30)).isEmpty())
    }

    @Test
    fun planBuildsChronologicalRemindersForThe1125Fixture() {
        val outage = Outage("home", july11 + 14 * HOUR, july11 + 16 * HOUR)
        val schedule = Schedule(3, july11 + 11 * HOUR, july11, july11 + day, listOf(outage))
        val feed = Feed(schedule, SyncStatus.FRESH)
        val now = july11 + 11 * HOUR + 25 * MINUTE

        val reminders = plan(feed, now, setOf(5, 30))

        assertEquals(
            listOf(july11 + 13 * HOUR + 30 * MINUTE, july11 + 13 * HOUR + 55 * MINUTE),
            reminders.map { it.at },
        )
        assertEquals(listOf(30, 5), reminders.map { it.minutes })
        assertTrue(reminders.all { it.outage == outage })
        assertEquals(
            listOf("home:${outage.start}:${outage.end}:30", "home:${outage.start}:${outage.end}:5"),
            reminders.map { it.id },
        )
    }

    @Test
    fun planDropsPastRemindersButKeepsTheExactNowBoundary() {
        val outage = Outage("home", july11 + 14 * HOUR, july11 + 16 * HOUR)
        val schedule = Schedule(3, july11, july11, july11 + day, listOf(outage))
        val feed = Feed(schedule, SyncStatus.FRESH)

        val at1340 = plan(feed, july11 + 13 * HOUR + 40 * MINUTE, setOf(5, 30))
        assertEquals(1, at1340.size)
        assertEquals(5, at1340.single().minutes)
        assertEquals(july11 + 13 * HOUR + 55 * MINUTE, at1340.single().at)

        val at1355 = plan(feed, july11 + 13 * HOUR + 55 * MINUTE, setOf(5, 30))
        assertEquals(1, at1355.size)
        assertEquals(5, at1355.single().minutes)

        assertTrue(
            plan(feed, july11 + 13 * HOUR + 55 * MINUTE + 1, setOf(5, 30)).isEmpty(),
        )
    }

    @Test
    fun planKeepsCachedAlertsForStaleAndExpiredFeeds() {
        val outage = Outage("home", july11 + 14 * HOUR, july11 + 16 * HOUR)
        val schedule = Schedule(3, july11, july11, july11 + day, listOf(outage))

        for (status in listOf(SyncStatus.STALE, SyncStatus.EXPIRED)) {
            val reminders = plan(Feed(schedule, status), july11 + 11 * HOUR, setOf(30))
            assertEquals(1, reminders.size)
            assertEquals(july11 + 13 * HOUR + 30 * MINUTE, reminders.single().at)
        }
    }

    @Test
    fun planCrossesMidnightInTehran() {
        val outage =
            Outage(
                "night",
                july12 + 15 * MINUTE,
                july12 + 2 * HOUR + 15 * MINUTE,
            )
        val schedule = Schedule(1, july11, july11, july13, listOf(outage))
        val now = july12 - 30 * MINUTE // 23:30 on 11 July in Tehran

        val reminders = plan(Feed(schedule, SyncStatus.FRESH), now, setOf(0, 30, 60))

        // The 60-minute reminder (23:15) is already past.
        assertEquals(listOf(30, 0), reminders.map { it.minutes })
        val first = reminders.first()
        assertEquals(july12 - 15 * MINUTE, first.at) // 23:45 on 11 July
        assertEquals(LocalDate(2026, 7, 11), tehranDate(first.at))
        assertEquals(LocalDate(2026, 7, 11), tehranDate(july12 - 1))
        assertEquals(LocalDate(2026, 7, 12), tehranDate(outage.start))
        assertEquals(outage.start, reminders.last().at)
    }

    @Test
    fun planHandlesZeroNegativeEmptyOffsetsAndPreCoverageReminderTimes() {
        val outage = Outage("edge", july11 + HOUR, july11 + 2 * HOUR)
        val schedule = Schedule(1, july11, july11, july11 + day, listOf(outage))
        val feed = Feed(schedule, SyncStatus.FRESH)

        val reminders = plan(feed, july11, setOf(0, -5, 60))
        assertEquals(listOf(60, 0), reminders.map { it.minutes })
        assertEquals(listOf(july11, outage.start), reminders.map { it.at })

        assertTrue(plan(feed, july11, emptySet()).isEmpty())
        assertTrue(plan(feed, july11, setOf(-1, -30)).isEmpty())
    }

    @Test
    fun planSkipsInvalidCoverageWindowsAndOutOfCoverageOutages() {
        val valid = Outage("ok", july11 + HOUR, july11 + 2 * HOUR)
        val invalid =
            listOf(
                Outage("zero", july11 + 3 * HOUR, july11 + 3 * HOUR),
                Outage("reversed", july11 + 4 * HOUR, july11 + 3 * HOUR),
                Outage("before", july11 - HOUR, july11 + HOUR),
                Outage("after", july11 + 23 * HOUR, july11 + day + HOUR),
            )
        val schedule = Schedule(1, july11, july11, july11 + day, listOf(valid) + invalid)
        val reminders = plan(Feed(schedule, SyncStatus.FRESH), july11, setOf(15))
        assertEquals(listOf("ok"), reminders.map { it.outage.id })

        val badCoverage = Schedule(2, july11, july11 + day, july11, listOf(valid))
        assertTrue(plan(Feed(badCoverage, SyncStatus.FRESH), july11, setOf(15)).isEmpty())
        val emptyCoverage = Schedule(2, july11, july11, july11, listOf(valid))
        assertTrue(plan(Feed(emptyCoverage, SyncStatus.FRESH), july11, setOf(15)).isEmpty())
    }

    @Test
    fun planProducesStableUniqueIdsAndDeduplicatesIdenticalEntries() {
        val outage = Outage("dup", july11 + 2 * HOUR, july11 + 3 * HOUR)
        val schedule = Schedule(1, july11, july11, july11 + day, listOf(outage, outage))
        val feed = Feed(schedule, SyncStatus.FRESH)

        val reminders = plan(feed, july11, setOf(15, 30))
        assertEquals(2, reminders.size)
        assertEquals(2, reminders.map { it.id }.toSet().size)

        val revised =
            Feed(
                schedule.copy(revision = 2, checkedAt = july11 + HOUR),
                SyncStatus.FRESH,
            )
        assertEquals(
            plan(feed, july11, setOf(15)).map { it.id },
            plan(revised, july11, setOf(15)).map { it.id },
        )
    }

    @Test
    fun reconcileMovesBetweenFreshStaleExpiredAndRevoked() {
        val outage = Outage("home", july11 + HOUR, july11 + 2 * HOUR)
        val schedule = Schedule(1, july11, july11, july11 + day, listOf(outage))
        val fresh = Feed(schedule, SyncStatus.FRESH)

        assertEquals(Feed(schedule, SyncStatus.STALE), reconcile(fresh, Update.Failed))
        assertEquals(Feed(schedule, SyncStatus.EXPIRED), reconcile(fresh, Update.Expired))
        assertEquals(
            Feed(schedule, SyncStatus.EXPIRED),
            reconcile(Feed(schedule, SyncStatus.EXPIRED), Update.Failed),
        )
        assertEquals(Feed(null, SyncStatus.UNKNOWN), reconcile(Feed(), Update.Failed))
        assertEquals(Feed(null, SyncStatus.EXPIRED), reconcile(Feed(), Update.Expired))

        val revoked = reconcile(fresh, Update.Revoked)
        assertEquals(Feed(null, SyncStatus.REVOKED), revoked)
        assertEquals(revoked, reconcile(revoked, Update.Failed))
        assertEquals(revoked, reconcile(revoked, Update.Expired))
        assertEquals(revoked, reconcile(revoked, Update.Snapshot(schedule.copy(revision = 99))))
    }

    @Test
    fun reconcileAcceptsFirstSnapshotAndRejectsOlderOrInvalidOnes() {
        val outage = Outage("home", july11 + HOUR, july11 + 2 * HOUR)
        val first = Schedule(5, july11, july11, july11 + day, listOf(outage))

        val feed = reconcile(Feed(), Update.Snapshot(first))
        assertEquals(Feed(first, SyncStatus.FRESH), feed)

        val older = Schedule(4, july11 + HOUR, july11, july11 + day, emptyList())
        assertEquals(feed, reconcile(feed, Update.Snapshot(older)))

        val invalidInitial = Schedule(1, july11, july11 + day, july11, emptyList())
        assertEquals(Feed(), reconcile(Feed(), Update.Snapshot(invalidInitial)))

        val invalidWindows =
            listOf(
                first.copy(revision = 6, from = july11 + day, until = july11),
                first.copy(revision = 6, from = july11, until = july11),
                first.copy(
                    revision = 6,
                    outages = listOf(Outage("x", july11 + HOUR, july11 + HOUR)),
                ),
                first.copy(
                    revision = 6,
                    outages = listOf(Outage("x", july11 + 2 * HOUR, july11 + HOUR)),
                ),
                first.copy(
                    revision = 6,
                    outages = listOf(Outage("x", july11 - MINUTE, july11 + HOUR)),
                ),
                first.copy(
                    revision = 6,
                    outages = listOf(Outage("x", july11 + 23 * HOUR, july11 + day + MINUTE)),
                ),
            )
        for (bad in invalidWindows) {
            assertEquals(feed, reconcile(feed, Update.Snapshot(bad, complete = true)))
            assertEquals(feed, reconcile(feed, Update.Snapshot(bad, complete = false)))
        }
    }

    @Test
    fun completeSameCoverageSnapshotCancelsOutagesByAbsence() {
        val a = Outage("a", july11 + HOUR, july11 + 2 * HOUR)
        val b = Outage("b", july11 + 3 * HOUR, july11 + 4 * HOUR)
        val cached = Schedule(1, july11, july11, july11 + day, listOf(a, b))
        val incoming = Schedule(2, july11 + 10 * MINUTE, july11, july11 + day, listOf(a))

        val result = reconcile(Feed(cached, SyncStatus.FRESH), Update.Snapshot(incoming))

        assertEquals(Feed(incoming, SyncStatus.FRESH), result)
    }

    @Test
    fun completeAdvancingCoverageSnapshotReplacesScheduleAcrossMidnight() {
        val oldOutage = Outage("old", july11 + 23 * HOUR, july12)
        val newOutage = Outage("new", july12 + HOUR, july12 + 2 * HOUR)
        val cached = Schedule(1, july11, july11, july12, listOf(oldOutage))
        val incoming = Schedule(2, july12, july12, july13, listOf(newOutage))

        val result = reconcile(Feed(cached, SyncStatus.FRESH), Update.Snapshot(incoming))

        assertEquals(Feed(incoming, SyncStatus.FRESH), result)
        assertEquals(listOf("new"), result.schedule!!.outages.map { it.id })
    }

    @Test
    fun completeSnapshotWithRegressingEndPreservesOutagesOutsideItsCoverage() {
        val cached =
            Schedule(
                1,
                july11,
                july11,
                july11 + 3 * day,
                listOf(
                    Outage("a", july11, july12),
                    Outage("b", july12 + 12 * HOUR, july13),
                    Outage("straddle", july11 + 12 * HOUR, july12 + 6 * HOUR),
                    Outage("c", july13 + 12 * HOUR, july11 + 3 * day),
                ),
            )
        val incoming =
            Schedule(
                2,
                july11 + HOUR,
                july12,
                july13 + 12 * HOUR,
                listOf(Outage("d", july12 + 6 * HOUR, july12 + 8 * HOUR)),
            )

        val result =
            reconcile(Feed(cached, SyncStatus.FRESH), Update.Snapshot(incoming, complete = true))

        val merged = result.schedule!!
        assertEquals(SyncStatus.FRESH, result.status)
        assertEquals(2L, merged.revision)
        assertEquals(july11 + HOUR, merged.checkedAt)
        assertEquals(july11, merged.from)
        assertEquals(july11 + 3 * day, merged.until)
        assertEquals(listOf("a", "c", "d"), merged.outages.map { it.id })
    }

    @Test
    fun completeSnapshotWithExpandedCoverageReplacesEverythingInsideIt() {
        val oldOutage = Outage("old", july12 + HOUR, july12 + 2 * HOUR)
        val newOutage = Outage("new", july11 + 3 * HOUR, july11 + 4 * HOUR)
        val cached = Schedule(1, july11, july12, july13, listOf(oldOutage))
        val incoming = Schedule(2, july11 + HOUR, july11, july11 + 3 * day, listOf(newOutage))

        val result =
            reconcile(Feed(cached, SyncStatus.FRESH), Update.Snapshot(incoming, complete = true))

        assertEquals(Feed(incoming, SyncStatus.FRESH), result)
    }

    @Test
    fun partialSnapshotMergesByIdAndNeverCancelsByAbsence() {
        val a = Outage("a", july11 + HOUR, july11 + 2 * HOUR)
        val bOld = Outage("b", july11 + 5 * HOUR, july11 + 6 * HOUR)
        val bNew = Outage("b", july12 + HOUR, july12 + 2 * HOUR)
        val c = Outage("c", july12 + 2 * HOUR, july12 + 4 * HOUR)
        val cached = Schedule(1, july11, july11, july12, listOf(a, bOld))
        val incoming = Schedule(2, july11 + 10 * MINUTE, july12, july13, listOf(bNew, c))

        val result =
            reconcile(Feed(cached, SyncStatus.FRESH), Update.Snapshot(incoming, complete = false))

        val merged = result.schedule!!
        assertEquals(SyncStatus.FRESH, result.status)
        assertEquals(2L, merged.revision)
        assertEquals(july11 + 10 * MINUTE, merged.checkedAt)
        assertEquals(july11, merged.from)
        assertEquals(july13, merged.until)
        assertEquals(listOf(a, bNew, c), merged.outages)

        val emptyPartial = Schedule(2, july11 + 10 * MINUTE, july11, july12, emptyList())
        val unchanged =
            reconcile(
                Feed(cached, SyncStatus.FRESH),
                Update.Snapshot(emptyPartial, complete = false),
            )
        assertEquals(listOf(a, bOld), unchanged.schedule!!.outages)
        assertEquals(july11 + 10 * MINUTE, unchanged.schedule!!.checkedAt)
    }

    @Test
    fun sameRevisionRefreshAndChangedRevisionUpdateThePlan() {
        val now = july11 + 11 * HOUR + 25 * MINUTE
        val oldOutage = Outage("home", july11 + 14 * HOUR, july11 + 16 * HOUR)
        val first = Schedule(7, july11 + 11 * HOUR, july11, july12, listOf(oldOutage))

        var feed = reconcile(Feed(), Update.Snapshot(first))
        val oldPlan = plan(feed, now, setOf(30, 5))
        assertEquals(
            listOf(july11 + 13 * HOUR + 30 * MINUTE, july11 + 13 * HOUR + 55 * MINUTE),
            oldPlan.map { it.at },
        )

        // The same revision arriving again refreshes checkedAt but does not duplicate alerts.
        val duplicate = first.copy(checkedAt = july11 + 11 * HOUR + 10 * MINUTE)
        feed = reconcile(feed, Update.Snapshot(duplicate))
        assertEquals(SyncStatus.FRESH, feed.status)
        assertEquals(july11 + 11 * HOUR + 10 * MINUTE, feed.schedule!!.checkedAt)
        assertEquals(oldPlan.map { it.id }, plan(feed, now, setOf(30, 5)).map { it.id })

        // A changed window arrives with the next revision; old alerts disappear.
        val newOutage = Outage("home", july11 + 15 * HOUR, july11 + 17 * HOUR)
        val changed =
            Schedule(8, july11 + 11 * HOUR + 20 * MINUTE, july11, july12, listOf(newOutage))
        feed = reconcile(feed, Update.Snapshot(changed))

        val newPlan = plan(feed, now, setOf(30, 5))
        assertEquals(
            listOf(july11 + 14 * HOUR + 30 * MINUTE, july11 + 14 * HOUR + 55 * MINUTE),
            newPlan.map { it.at },
        )
        assertTrue(newPlan.none { it.outage == oldOutage })
        val at1440 = plan(feed, july11 + 14 * HOUR + 40 * MINUTE, setOf(30, 5))
        assertEquals(1, at1440.size)
        assertEquals(5, at1440.single().minutes)
    }

    @Test
    fun coreTypesRoundTripThroughJson() {
        val reminder = Reminder("r", 5, Outage("o", 1, 2), 30)
        assertEquals(reminder, Json.decodeFromString<Reminder>(Json.encodeToString(reminder)))

        val feed = Feed(Schedule(3, 20, 10, 30, listOf(Outage("o", 12, 18))), SyncStatus.STALE)
        assertEquals(feed, Json.decodeFromString<Feed>(Json.encodeToString(feed)))

        val updates: List<Update> =
            listOf(
                Update.Snapshot(feed.schedule!!, complete = false),
                Update.Failed,
                Update.Expired,
                Update.Revoked,
            )
        for (update in updates) {
            assertEquals(update, Json.decodeFromString<Update>(Json.encodeToString(update)))
        }
        assertEquals(
            JalaliDate(1405, 4, 20),
            Json.decodeFromString<JalaliDate>(Json.encodeToString(JalaliDate(1405, 4, 20))),
        )
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
