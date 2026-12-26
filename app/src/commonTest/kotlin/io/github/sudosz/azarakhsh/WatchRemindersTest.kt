package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class WatchRemindersTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = dayStart(LocalDate(2026, 7, 11))
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val now = day + 10 * hour

    private fun outage(id: String, start: Long, end: Long) = Outage(id, start, end)

    private fun place(
        outages: List<Outage>,
        offsets: Set<Int> = setOf(30, 5),
        name: String = "Private villa",
        reminderAtEnd: Boolean = false,
        briefing: Boolean = false,
        quietStart: Int? = null,
        quietEnd: Int? = null,
        pausedUntil: Long? = null,
        account: Account? = Account(token = "SECRET-TOKEN-123", bill = "1234567890123"),
    ) =
        Place(
            feed =
                Feed(
                    Schedule(
                        revision = 1,
                        checkedAt = now,
                        from = day,
                        until = day + 5 * 24 * hour,
                        outages = outages,
                    ),
                    SyncStatus.FRESH,
                ),
            offsets = offsets,
            name = name,
            account = account,
            remindAtEnd = reminderAtEnd,
            eveningBriefing = briefing,
            quietStart = quietStart,
            quietEnd = quietEnd,
            pausedUntil = pausedUntil,
        )

    private fun state(
        vararg places: Place,
        notify: Boolean = true,
        watch: Boolean = true,
        language: Language = Language.EN,
        demo: Boolean = false,
        testAt: Long? = null,
        suppress: Boolean = false,
    ) =
        Household(
            language = language,
            places = places.toList(),
            demo = demo,
            notify = notify,
            watchReminders = watch,
            suppressWatchMirroring = suppress,
            testAt = testAt,
        )

    @Test
    fun offByDefaultKeepsPlanDisabledAndSummaryCompatible() {
        val first = outage("private-id", day + 14 * hour, day + 15 * hour)
        val off = state(place(listOf(first)), watch = false)
        assertFalse(Household().watchReminders)
        val plan = off.watchReminderPlan(now)
        assertFalse(plan.enabled)
        assertTrue(plan.reminders.isEmpty())

        val summary = watchSummary(off, now)
        assertTrue(summary.contains("11 Jul 2026"), summary)
        assertEquals(summary, watchSummary(off.copy(watchReminders = true), now))

        val legacy = Json.decodeFromString<Household>("""{"language":"EN","notify":true}""")
        assertFalse(legacy.watchReminders)
        val encoded = Json.encodeToString(off)
        val decoded = Json.decodeFromString<Household>(encoded)
        assertFalse(decoded.watchReminders)
    }

    @Test
    fun planOrdersGenericKindsDeduplicatesAndStaysPrivate() {
        val outage1 = outage("provider-secret-id", day + 12 * hour, day + 13 * hour)
        val outage2 = outage("another-secret", nextDay + 10 * hour, nextDay + 11 * hour)
        val one =
            place(
                listOf(outage2, outage1),
                offsets = setOf(30, 5, 0),
                reminderAtEnd = true,
                briefing = true,
            )
        val duplicate = one.copy(account = Account(token = "OTHER", bill = "9999999999999"))
        val plan = state(one, duplicate).watchReminderPlan(now)

        assertTrue(plan.enabled)
        assertEquals(Language.EN, plan.language)
        assertFalse(plan.sample)
        assertEquals(
            listOf(
                WatchReminder(day + 11 * hour + 30 * minute, WatchReminderKind.SOON),
                WatchReminder(day + 11 * hour + 55 * minute, WatchReminderKind.SOON),
                WatchReminder(day + 12 * hour, WatchReminderKind.START),
                WatchReminder(day + 13 * hour, WatchReminderKind.END),
                WatchReminder(day + 20 * hour, WatchReminderKind.BRIEFING),
                WatchReminder(nextDay + 9 * hour + 30 * minute, WatchReminderKind.SOON),
                WatchReminder(nextDay + 9 * hour + 55 * minute, WatchReminderKind.SOON),
                WatchReminder(nextDay + 10 * hour, WatchReminderKind.START),
                WatchReminder(nextDay + 11 * hour, WatchReminderKind.END),
            ),
            plan.reminders,
        )
        assertEquals(plan.reminders.distinct(), plan.reminders)

        val rendered = plan.toString() + "\n" + watchSummary(state(one), now)
        assertFalse(rendered.contains("SECRET-TOKEN-123"), rendered)
        assertFalse(rendered.contains("1234567890123"), rendered)
        assertFalse(rendered.contains("provider-secret-id"), rendered)
        assertFalse(rendered.contains("another-secret"), rendered)
        // The existing summary keeps its compatibility rules (single home uses no private name).
        assertFalse(rendered.contains("Private villa"), rendered)
    }

    @Test
    fun planSortsSameTimeByKindAndBoundsFutureCount() {
        val endAt = day + 14 * hour
        val before = outage("before", day + 13 * hour, endAt)
        val after = outage("after", endAt, day + 15 * hour)
        val sameTime =
            state(place(listOf(before, after), offsets = setOf(0), reminderAtEnd = true))
                .watchReminderPlan(now)
        val atEnd = sameTime.reminders.filter { it.at == endAt }
        assertEquals(
            listOf(WatchReminderKind.START, WatchReminderKind.END),
            atEnd.map { it.kind },
        )

        val many =
            (0 until 30).map { index ->
                val start = day + 12 * hour + index * hour
                outage("many-$index", start, start + 30 * minute)
            }
        val bounded = state(place(many, offsets = setOf(10))).watchReminderPlan(now)
        assertEquals(WATCH_REMINDER_LIMIT, bounded.reminders.size)
        assertEquals(
            WatchReminder(day + 12 * hour - 10 * minute, WatchReminderKind.SOON),
            bounded.reminders.first(),
        )
        assertEquals(
            WatchReminder(day + 35 * hour - 10 * minute, WatchReminderKind.SOON),
            bounded.reminders.last(),
        )
        assertEquals(
            bounded.reminders.sortedWith(
                compareBy<WatchReminder> { it.at }.thenBy { it.kind.code },
            ),
            bounded.reminders,
        )
    }

    @Test
    fun quietHoursAndPauseFilterEachWatchReminderTime() {
        val window = outage("quiet-window", day + 14 * hour, day + 15 * hour)
        val quiet =
            place(
                listOf(window),
                offsets = setOf(30, 5),
                reminderAtEnd = true,
                quietStart = 13 * 60,
                quietEnd = 14 * 60,
            )
        val quietPlan = state(quiet).watchReminderPlan(now)
        assertEquals(
            listOf(WatchReminder(day + 15 * hour, WatchReminderKind.END)),
            quietPlan.reminders,
        )

        val paused =
            place(
                listOf(window),
                offsets = setOf(30, 5),
                reminderAtEnd = true,
                pausedUntil = day + 14 * hour + 30 * minute,
            )
        val pausedPlan = state(paused).watchReminderPlan(now)
        assertEquals(
            listOf(WatchReminder(day + 15 * hour, WatchReminderKind.END)),
            pausedPlan.reminders,
        )

        val resumed = state(paused.copy(pausedUntil = day + 13 * hour)).watchReminderPlan(now)
        assertEquals(
            listOf(
                WatchReminder(day + 13 * hour + 30 * minute, WatchReminderKind.SOON),
                WatchReminder(day + 13 * hour + 55 * minute, WatchReminderKind.SOON),
                WatchReminder(day + 15 * hour, WatchReminderKind.END),
            ),
            resumed.reminders,
        )
        val quietExpired =
            state(quiet.copy(pausedUntil = null, quietStart = null, quietEnd = null))
                .watchReminderPlan(now)
        assertEquals(3, quietExpired.reminders.size)
    }

    @Test
    fun optInRequiresPhoneRemindersAndExcludesPastAndDemoTest() {
        val past = outage("past", day + 8 * hour, day + 9 * hour)
        val future = outage("future", day + 14 * hour, day + 15 * hour)
        val place = place(listOf(past, future))
        assertTrue(
            state(place, watch = false).watchReminderPlan(now).let {
                !it.enabled && it.reminders.isEmpty()
            },
        )
        assertTrue(
            state(place, notify = false).watchReminderPlan(now).let {
                !it.enabled && it.reminders.isEmpty()
            },
        )
        assertTrue(
            state().watchReminderPlan(now).let { !it.enabled && it.reminders.isEmpty() },
        )

        val enabledPlan = state(place).watchReminderPlan(now)
        assertTrue(enabledPlan.enabled)
        assertTrue(enabledPlan.reminders.all { it.at >= now })
        assertFalse(enabledPlan.reminders.any { it.at <= day + 9 * hour })

        val demoTestAt = now + minute
        val demo =
            state(place, demo = true, testAt = demoTestAt, language = Language.FA)
                .watchReminderPlan(now)
        assertTrue(demo.sample)
        assertEquals(Language.FA, demo.language)
        assertFalse(demo.reminders.any { it.at == demoTestAt })
    }

    @Test
    fun rescheduleAndPreferenceChangesProduceANewProductionPlan() {
        val original = outage("window", day + 14 * hour, day + 15 * hour)
        val moved = outage("window", day + 16 * hour, day + 17 * hour)
        val first = state(place(listOf(original))).watchReminderPlan(now)
        assertTrue(first.reminders.any { it.at == day + 14 * hour - 30 * minute })
        val rescheduled = state(place(listOf(moved))).watchReminderPlan(now)
        assertFalse(rescheduled.reminders.any { it.at == day + 14 * hour - 30 * minute })
        assertTrue(rescheduled.reminders.any { it.at == day + 16 * hour - 30 * minute })

        assertFalse(
            state(place(listOf(original)), watch = false).watchReminderPlan(now).enabled,
        )
        assertFalse(
            state(place(listOf(original)), notify = false).watchReminderPlan(now).enabled,
        )
        val persisted =
            Json.decodeFromString<Household>(
                Json.encodeToString(state(place(listOf(original)))),
            )
        assertTrue(persisted.watchReminders)
        assertFalse(persisted.suppressWatchMirroring)
    }

    @Test
    fun mirrorSuppressionDefaultsOffAndIsSeparatelyOptIn() {
        assertFalse(Household().suppressWatchMirroring)
        val legacy =
            Json.decodeFromString<Household>(
                """{"language":"EN","notify":true,"watchReminders":true}""",
            )
        assertFalse(legacy.suppressWatchMirroring)
        val enabled = state(place(emptyList()), watch = true, suppress = true)
        val roundTripped = Json.decodeFromString<Household>(Json.encodeToString(enabled))
        assertTrue(roundTripped.watchReminders)
        assertTrue(roundTripped.suppressWatchMirroring)

        assertTrue(enabled.withWatchReminders(true).suppressWatchMirroring)
        val disabled = enabled.withWatchReminders(false)
        assertFalse(disabled.watchReminders)
        assertFalse(disabled.suppressWatchMirroring)
        val reenabled = disabled.withWatchReminders(true)
        assertTrue(reenabled.watchReminders)
        assertFalse(reenabled.suppressWatchMirroring)
        assertEquals(enabled.withWatchReminders(false), disabled)
        val stray = enabled.copy(watchReminders = false, suppressWatchMirroring = true)
        assertEquals(reenabled, stray.withWatchReminders(true))
        assertEquals(
            stray.copy(suppressWatchMirroring = false),
            stray.withWatchReminders(false),
        )
    }

    @Test
    fun mirrorSuppressionMatchesOnlyEligibleScheduledPublishedReminders() {
        val start = day + 14 * hour
        val window = outage("window", start, start + hour)
        val base =
            state(
                place(listOf(window), offsets = setOf(30, 5, 0)),
                watch = true,
                suppress = true,
            )
        val plan = base.watchReminderPlan(now)
        assertTrue(plan.enabled)
        val soonAlert = base.alerts(now).single { it.at == start - 30 * minute }
        val startAlert = base.alerts(now).single { it.at == start }
        val scheduled = TaskerPostSource.SCHEDULED_REMINDER

        assertTrue(base.suppressWatchMirror(soonAlert, scheduled, plan))
        assertTrue(base.suppressWatchMirror(startAlert, scheduled, plan))
        assertFalse(base.suppressWatchMirror(startAlert, TaskerPostSource.SNOOZE, plan))
        assertFalse(base.suppressWatchMirror(startAlert, TaskerPostSource.TEST, plan))
        assertFalse(
            base
                .copy(suppressWatchMirroring = false)
                .suppressWatchMirror(startAlert, scheduled, plan),
        )
        assertFalse(
            base.copy(watchReminders = false).suppressWatchMirror(startAlert, scheduled, plan),
        )
        assertFalse(base.copy(notify = false).suppressWatchMirror(startAlert, scheduled, plan))
        assertFalse(base.suppressWatchMirror(startAlert, scheduled, null))
        assertFalse(
            base.suppressWatchMirror(startAlert, scheduled, plan.copy(enabled = false)),
        )
        assertFalse(base.suppressWatchMirror(startAlert, scheduled, plan.copy(sample = true)))
        assertFalse(
            base.suppressWatchMirror(startAlert, scheduled, plan.copy(reminders = emptyList())),
        )
        assertFalse(
            base.suppressWatchMirror(startAlert.copy(at = start + minute), scheduled, plan),
        )
        assertFalse(
            base.suppressWatchMirror(Alert("demo-test", start, "", ""), scheduled, plan),
        )
        assertFalse(
            base.suppressWatchMirror(Alert("0-not-a-reminder", start, "", ""), scheduled, plan),
        )
        val paused =
            base.copy(
                places = listOf(base.places.single().copy(pausedUntil = start + 1)),
            )
        assertFalse(paused.suppressWatchMirror(startAlert, scheduled, plan))
    }

    @Test
    fun mirrorSuppressionChecksKindAndPublishedPlanLimit() {
        val endAt = day + 14 * hour
        val before = outage("before", day + 13 * hour, endAt)
        val after = outage("after", endAt, day + 15 * hour)
        val mixed =
            state(
                place(listOf(before, after), offsets = setOf(0), reminderAtEnd = true),
                watch = true,
                suppress = true,
            )
        val mixedPlan = mixed.watchReminderPlan(now)
        assertEquals(
            listOf(WatchReminderKind.START, WatchReminderKind.END),
            mixedPlan.reminders.filter { it.at == endAt }.map { it.kind },
        )
        val endAtAlerts = mixed.alerts(now).filter { it.at == endAt }
        val endAlert = endAtAlerts.single { it.id.endsWith(":$END_REMINDER_SUFFIX") }
        val startAlert = endAtAlerts.single { !it.id.endsWith(":$END_REMINDER_SUFFIX") }
        val withoutEnd =
            mixedPlan.copy(
                reminders =
                    mixedPlan.reminders.filterNot {
                        it.at == endAt && it.kind == WatchReminderKind.END
                    },
            )
        assertTrue(
            mixed.suppressWatchMirror(
                startAlert,
                TaskerPostSource.SCHEDULED_REMINDER,
                withoutEnd,
            ),
        )
        assertFalse(
            mixed.suppressWatchMirror(
                endAlert,
                TaskerPostSource.SCHEDULED_REMINDER,
                withoutEnd,
            ),
        )
        assertTrue(
            mixed.suppressWatchMirror(
                endAlert,
                TaskerPostSource.SCHEDULED_REMINDER,
                mixedPlan,
            ),
        )

        val manyOutages =
            (0 until 30).map { index ->
                val start = day + 12 * hour + index * hour
                outage("many-$index", start, start + 30 * minute)
            }
        val many = state(place(manyOutages, offsets = setOf(0)), watch = true, suppress = true)
        val limitedPlan = many.watchReminderPlan(now)
        assertEquals(WATCH_REMINDER_LIMIT, limitedPlan.reminders.size)
        val alerts = many.alerts(now).filter { it.id.startsWith("0-") }
        val first = alerts.single { it.at == day + 12 * hour }
        val firstOutside = alerts.single { it.at == day + 12 * hour + 24 * hour }
        assertTrue(
            many.suppressWatchMirror(
                first,
                TaskerPostSource.SCHEDULED_REMINDER,
                limitedPlan,
            ),
        )
        assertTrue(limitedPlan.reminders.none { it.at == firstOutside.at })
        assertFalse(
            many.suppressWatchMirror(
                firstOutside,
                TaskerPostSource.SCHEDULED_REMINDER,
                limitedPlan,
            ),
        )
    }

    @Test
    fun publishedMirrorPlanCodecRoundTripsAndFailsClosed() {
        val plan =
            state(
                    place(listOf(outage("window", day + 14 * hour, day + 15 * hour))),
                    watch = true,
                    language = Language.TR,
                )
                .watchReminderPlan(now)
        val encoded = encodeWatchMirrorPlan(plan)
        assertEquals(plan, decodeWatchMirrorPlan(encoded))
        assertFalse(encoded.contains("Private villa"))
        assertFalse(encoded.contains("SECRET-TOKEN-123"))
        assertFalse(encoded.contains("1234567890123"))
        val empty =
            WatchReminderPlan(
                enabled = true,
                language = Language.FA,
                sample = true,
                reminders = emptyList(),
            )
        assertEquals(empty, decodeWatchMirrorPlan(encodeWatchMirrorPlan(empty)))

        val garbage =
            listOf(
                null,
                "",
                "x",
                "2|EN|0|",
                "1|XX|0|",
                "1|EN|2|",
                "1|EN|0|1000",
                "1|EN|0|1000:",
                "1|EN|0|:0",
                "1|EN|0|abc:0",
                "1|EN|0|0:0",
                "1|EN|0|1000:9",
                "1|EN|0|2000:0,1000:0",
                "1|EN|0|1000:0,1000:0",
                "1|EN|0|1000:1,1000:0",
            )
        garbage.forEachIndexed { index, raw ->
            assertNull(decodeWatchMirrorPlan(raw), "garbage #$index")
        }
        val tooMany =
            "1|EN|0|" + (0 until WATCH_REMINDER_LIMIT + 1).joinToString(",") { "${1000 + it}:0" }
        assertNull(decodeWatchMirrorPlan(tooMany))
    }

    @Test
    fun mirrorSuppressionCopyIsLocalizedForAllLanguages() {
        for (language in Language.entries) {
            val words = Words(language)
            assertTrue(words.watchMirrorSuppressionTitle.isNotBlank())
            assertTrue(words.watchMirrorSuppressionNote.isNotBlank())
            assertTrue(words.watchRemindersNote.isNotBlank())
        }
        assertEquals(
            3,
            Language.entries.map { Words(it).watchMirrorSuppressionTitle }.toSet().size,
        )
        assertEquals(3, Language.entries.map { Words(it).watchMirrorSuppressionNote }.toSet().size)
        assertTrue(
            Words(Language.EN).watchMirrorSuppressionNote.contains("disconnected"),
        )
        assertTrue(
            Words(Language.EN).watchMirrorSuppressionNote.contains("phone alerts"),
        )
    }

    @Test
    fun staleMirrorPublicationCallbacksCannotOverwriteNewerState() {
        val firstOutage = outage("window", day + 14 * hour, day + 15 * hour)
        val movedOutage = outage("window", day + 16 * hour, day + 17 * hour)
        val firstState = state(place(listOf(firstOutage)), watch = true, suppress = true)
        val secondState = state(place(listOf(movedOutage)), watch = true, suppress = true)
        val firstPlan = firstState.watchReminderPlan(now)
        val secondPlan = secondState.watchReminderPlan(now)
        assertNotEquals(firstPlan, secondPlan)

        val gate = WatchMirrorPublicationGate()
        var stored: WatchReminderPlan? = firstPlan
        val staleToken = gate.begin()
        stored = null
        gate.prepare(staleToken, firstState.watchMirrorPersistencePlan(firstPlan))
        val currentToken = gate.begin()
        stored = null
        gate.prepare(currentToken, secondState.watchMirrorPersistencePlan(secondPlan))

        // A stale failure must not clear the current generation's pending plan.
        assertNull(gate.complete(staleToken, success = false))
        assertEquals(secondPlan, gate.complete(currentToken, success = true))
        stored = secondPlan
        // Late success from the old generation and duplicate current completion change nothing.
        assertNull(gate.complete(staleToken, success = true))
        assertNull(gate.complete(currentToken, success = true))
        assertEquals(secondPlan, stored)
    }

    @Test
    fun disabledMirrorSuppressionClearsPlanAndIgnoresLateCallbacks() {
        val window = outage("window", day + 14 * hour, day + 15 * hour)
        val home = place(listOf(window))
        val enabled = state(home, watch = true, suppress = true)
        val plan = enabled.watchReminderPlan(now)
        assertTrue(plan.enabled)
        assertEquals(plan, enabled.watchMirrorPersistencePlan(plan))
        assertNull(state(home, watch = true, suppress = false).watchMirrorPersistencePlan(plan))
        assertNull(state(home, watch = false, suppress = true).watchMirrorPersistencePlan(plan))
        assertNull(state(home, notify = false, suppress = true).watchMirrorPersistencePlan(plan))
        assertNull(enabled.watchMirrorPersistencePlan(plan.copy(enabled = false)))

        val gate = WatchMirrorPublicationGate()
        var stored: WatchReminderPlan? = plan
        val oldToken = gate.begin()
        stored = null
        gate.prepare(oldToken, enabled.watchMirrorPersistencePlan(plan))
        val revoked = enabled.withWatchReminders(false)
        assertFalse(revoked.watchReminders)
        assertFalse(revoked.suppressWatchMirroring)
        val revokedToken = gate.begin()
        stored = null
        gate.prepare(revokedToken, revoked.watchMirrorPersistencePlan(plan))
        assertNull(stored)
        assertNull(gate.complete(oldToken, success = true))
        assertNull(stored)
        assertNull(gate.complete(revokedToken, success = true))
        assertNull(stored)
    }

    @Test
    fun failedMirrorPublicationLeavesNoPlanSoPhoneMirrorsFallback() {
        val start = day + 14 * hour
        val window = outage("window", start, start + hour)
        val active = state(place(listOf(window), offsets = setOf(0)), watch = true, suppress = true)
        val plan = active.watchReminderPlan(now)
        val alert = active.alerts(now).single { it.at == start }
        assertTrue(active.suppressWatchMirror(alert, TaskerPostSource.SCHEDULED_REMINDER, plan))

        val gate = WatchMirrorPublicationGate()
        var stored: WatchReminderPlan? = plan
        val token = gate.begin()
        stored = null
        gate.prepare(token, active.watchMirrorPersistencePlan(plan))
        assertNull(stored)
        assertNull(gate.complete(token, success = false))
        assertNull(gate.complete(token, success = true))
        assertNull(stored)
        assertFalse(active.suppressWatchMirror(alert, TaskerPostSource.SCHEDULED_REMINDER, stored))

        // A stale failure after a newer successful publish does not clear the newer plan.
        val nextToken = gate.begin()
        assertNull(gate.complete(token, success = false))
        gate.prepare(nextToken, active.watchMirrorPersistencePlan(plan))
        assertEquals(plan, gate.complete(nextToken, success = true))
    }
}
