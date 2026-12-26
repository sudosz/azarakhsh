package io.github.sudosz.azarakhsh

import kotlin.test.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class EscalationTest {
    private open class BaseDevice : Platform {
        var data: String? = null
        override val canConnect = true

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun enabled() = true

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day0 = LocalDate(2026, 7, 11)
    private val day = dayStart(day0)
    private val nextDay = dayStart(LocalDate(2026, 7, 12))
    private val base = day + 16 * hour
    private val start = day + 18 * hour
    private val end = day + 19 * hour
    private val earlier30 = start - 30 * minute
    private val final5 = start - 5 * minute
    private val bill = "1234567890123"
    private val outage = Outage("home", start, end)
    private val schedule = Schedule(1, base, day, nextDay, listOf(outage))
    private val en = Words(Language.EN)

    private fun place(
        offsets: Set<Int> = setOf(30, 5),
        finalEscalation: Boolean = false,
        finalAlarm: Boolean = false,
        account: Account? = Account("SECRET-TOKEN", bill),
        feed: Feed = Feed(schedule, SyncStatus.FRESH),
        issue: FetchIssue? = null,
        reminderStyle: ReminderStyle = ReminderStyle.NORMAL,
        remindAtEnd: Boolean = false,
        eveningBriefing: Boolean = false,
        quietStart: Int? = null,
        quietEnd: Int? = null,
        pausedUntil: Long? = null,
        showCountdown: Boolean = false,
        name: String = "Home",
    ) =
        Place(
            feed,
            offsets = offsets,
            account = account,
            name = name,
            issue = issue,
            reminderStyle = reminderStyle,
            remindAtEnd = remindAtEnd,
            eveningBriefing = eveningBriefing,
            quietStart = quietStart,
            quietEnd = quietEnd,
            pausedUntil = pausedUntil,
            showCountdown = showCountdown,
            finalEscalation = finalEscalation,
            finalAlarm = finalAlarm,
        )

    private fun household(
        place: Place = place(finalEscalation = true),
        places: List<Place> = listOf(place),
        notify: Boolean = true,
        offline: Boolean = false,
        demo: Boolean = false,
    ) =
        Household(
            language = Language.EN,
            places = places,
            notify = notify,
            offline = offline,
            demo = demo,
        )

    private fun alertAt(state: Household, index: Int = 0, at: Long = final5): Alert =
        state.alerts(at).first { it.id.startsWith("$index-") && it.at == at }

    @Test
    fun optInDefaultsOffPersistsPerConnectedHomeAndIsOptional() {
        assertFalse(Place(Feed()).finalEscalation)
        assertFalse(Place(Feed()).finalAlarm)
        val baseDevice = BaseDevice()
        assertFalse(baseDevice.finalEscalationSupported)
        assertEquals(emptyList(), baseDevice.readyAcknowledgements())
        val sampleWindow = EscalationWindow(0, bill, start, end, final5, "sample")
        assertFalse(baseDevice.acknowledgeReady(0, sampleWindow))

        val legacy =
            load(BaseDevice().apply { data = """{"language":"TR","places":[{"feed":{}}]}""" })
        assertFalse(legacy.places.single().finalEscalation)
        assertFalse(legacy.places.single().finalAlarm)

        val first =
            place(finalEscalation = false, offsets = setOf(15, 5), name = "First")
                .copy(
                    reminderStyle = ReminderStyle.SILENT,
                    quietStart = 22 * 60,
                    quietEnd = 7 * 60,
                    pausedUntil = base + hour,
                    showCountdown = true,
                    allowSnooze = true,
                    batteryHint = true,
                    historyEnabled = true,
                    chargingLossClue = true,
                    taskerEvent = true,
                )
        val second =
            place(
                account = Account("OTHER-TOKEN", "9999999999999"),
                finalEscalation = false,
                name = "Second",
            )
        val initial =
            Household(
                language = Language.TR,
                light = true,
                places = listOf(first, second),
                notify = true,
                theme = ThemeMode.LIGHT,
            )
        assertFalse(initial.places[0].finalEscalation)
        assertFalse(initial.places[1].finalEscalation)
        val enabled = initial.withFinalEscalation(0, true)
        assertEquals(first.copy(finalEscalation = true), enabled.places[0])
        assertEquals(second, enabled.places[1])
        assertEquals(initial.language, enabled.language)
        assertEquals(initial.theme, enabled.theme)
        assertTrue(enabled.places[0].historyEnabled)
        assertTrue(enabled.places[0].chargingLossClue)
        assertTrue(enabled.places[0].taskerEvent)
        assertSame(enabled, enabled.withFinalEscalation(0, true))
        assertSame(initial, initial.withFinalEscalation(0, false))
        assertSame(initial, initial.withFinalEscalation(-1, true))
        assertSame(initial, initial.withFinalEscalation(2, true))
        val disabled = enabled.withFinalEscalation(0, false)
        assertFalse(disabled.places[0].finalEscalation)
        assertTrue(disabled.places[0].taskerEvent)
        assertEquals(second, disabled.places[1])
        val both = enabled.withFinalEscalation(1, true)
        assertTrue(both.places[0].finalEscalation)
        assertTrue(both.places[1].finalEscalation)
        assertTrue(both.places[0].taskerEvent)

        val alarm = both.withFinalAlarm(0, true)
        assertTrue(alarm.places[0].finalEscalation)
        assertTrue(alarm.places[0].finalAlarm)
        assertFalse(alarm.places[1].finalAlarm)
        assertSame(alarm, alarm.withFinalAlarm(0, true))
        assertEquals(both, alarm.withFinalAlarm(0, false))
        assertSame(both, both.withFinalAlarm(-1, true))
        assertSame(both, both.withFinalAlarm(2, true))
        assertSame(initial, initial.withFinalAlarm(0, true))
        val alarmOffEscalation = alarm.withFinalEscalation(0, false)
        assertFalse(alarmOffEscalation.places[0].finalEscalation)
        assertFalse(alarmOffEscalation.places[0].finalAlarm)
        val strayOff =
            alarm.copy(
                places =
                    listOf(
                        alarm.places[0].copy(finalEscalation = false, finalAlarm = true),
                        alarm.places[1],
                    ),
            )
        val reenabled = strayOff.withFinalEscalation(0, true)
        assertTrue(reenabled.places[0].finalEscalation)
        assertFalse(reenabled.places[0].finalAlarm)
        val demoBoth = both.copy(demo = true)
        assertSame(demoBoth, demoBoth.withFinalAlarm(0, true))
        val offlineBoth = both.copy(offline = true)
        assertSame(offlineBoth, offlineBoth.withFinalAlarm(0, true))
        val disconnectedBoth =
            both.copy(places = listOf(both.places[0].copy(account = null), both.places[1]))
        assertSame(disconnectedBoth, disconnectedBoth.withFinalAlarm(0, true))

        val device = BaseDevice()
        save(device, alarm)
        val restored = load(device)
        assertTrue(restored.places[0].finalEscalation)
        assertTrue(restored.places[0].finalAlarm)
        assertTrue(restored.places[1].finalEscalation)
        assertFalse(restored.places[1].finalAlarm)
        val roundTripped = Json.decodeFromString<Household>(Json.encodeToString(alarm))
        assertTrue(roundTripped.places[0].finalEscalation)
        assertTrue(roundTripped.places[0].finalAlarm)
        assertFalse(roundTripped.places[1].finalAlarm)
        assertEquals(Json.encodeToString(alarm), Json.encodeToString(roundTripped))

        val demo = initial.copy(demo = true)
        val offline = initial.copy(offline = true)
        val disconnected = initial.copy(places = listOf(first.copy(account = null), second))
        assertSame(demo, demo.withFinalEscalation(0, true))
        assertSame(offline, offline.withFinalEscalation(0, true))
        assertSame(disconnected, disconnected.withFinalEscalation(0, true))
        assertFalse(both.copy(demo = true).withFinalEscalation(0, false).places[0].finalEscalation)

        val incoming =
            Place(
                feed = Feed(schedule.copy(revision = 2), SyncStatus.FRESH),
                account = Account("new-token", bill),
                name = "Incoming title",
            )
        val reconnected = Household(places = listOf(alarm.places[0])).withHomes(listOf(incoming))
        assertTrue(reconnected.places.single().finalEscalation)
        assertTrue(reconnected.places.single().finalAlarm)
        assertEquals("First", reconnected.places.single().name)
    }

    @Test
    fun boundedFinalAlarmRequiresOptInSupportedApiAudibleChannelAndDnd() {
        val state = household(place = place(finalEscalation = true, finalAlarm = true))
        val alert = alertAt(state, at = final5)
        val decision =
            state.escalationDecision(
                alert,
                final5,
                TaskerPostSource.SCHEDULED_REMINDER,
                emptyList(),
            )
        assertEquals(EscalationOutcome.ESCALATE, decision.outcome)
        val timeout =
            assertNotNull(
                state.finalAlarmTimeoutMs(
                    alert = alert,
                    now = final5,
                    source = TaskerPostSource.SCHEDULED_REMINDER,
                    style = ReminderStyle.NORMAL,
                    decision = decision,
                    platformSupportsTimeout = true,
                    baseChannelAudible = true,
                    finalChannelAudible = true,
                    dndAllowsAlarm = true,
                ),
            )
        assertEquals(FINAL_ALARM_MAX_TIMEOUT_MS, timeout)

        // Timing is bounded by 60s and never rings past the scheduled outage start.
        assertEquals(60_000L, finalAlarmWindowTimeoutMs(start - 5 * minute, start))
        assertEquals(60_000L, finalAlarmWindowTimeoutMs(start - 60_001L, start))
        assertEquals(60_000L, finalAlarmWindowTimeoutMs(start - 60_000L, start))
        assertEquals(30_000L, finalAlarmWindowTimeoutMs(start - 30_000L, start))
        assertEquals(1L, finalAlarmWindowTimeoutMs(start - 1L, start))
        assertNull(finalAlarmWindowTimeoutMs(start, start))
        assertNull(finalAlarmWindowTimeoutMs(start + 1, start))

        assertTrue(finalAlarmTimeoutVerified(60_000L, 60_000L))
        assertTrue(finalAlarmTimeoutVerified(15_000L, 15_000L))
        assertTrue(finalAlarmTimeoutVerified(30_000L, 25_000L))
        assertTrue(finalAlarmTimeoutVerified(1L, 1L))
        assertFalse(finalAlarmTimeoutVerified(null, 30_000L))
        assertFalse(finalAlarmTimeoutVerified(0L, 0L))
        assertFalse(finalAlarmTimeoutVerified(-1L, 1_000L))
        assertFalse(finalAlarmTimeoutVerified(60_001L, 60_000L))
        assertFalse(finalAlarmTimeoutVerified(60_000L, 0L))
        assertFalse(finalAlarmTimeoutVerified(60_000L, -1L))
        assertFalse(finalAlarmTimeoutVerified(60_000L, 60_001L))
        assertFalse(finalAlarmTimeoutVerified(15_000L, 60_000L))
        val lateAlert =
            state.finalAlarmTimeoutMs(
                alert = alert,
                now = start - 1L,
                source = TaskerPostSource.SCHEDULED_REMINDER,
                style = ReminderStyle.NORMAL,
                decision =
                    state.escalationDecision(
                        alert,
                        start - 1L,
                        TaskerPostSource.SCHEDULED_REMINDER,
                        emptyList(),
                    ),
                platformSupportsTimeout = true,
                baseChannelAudible = true,
                finalChannelAudible = true,
                dndAllowsAlarm = true,
            )
        assertEquals(1L, lateAlert)

        // Unsupported API, DND, silence/vibration, inaudible channels, opt-out and acknowledgements
        // fail closed while preserving the existing escalation path.
        fun timeoutFor(
            target: Household = state,
            targetAlert: Alert = alert,
            now: Long = final5,
            source: TaskerPostSource = TaskerPostSource.SCHEDULED_REMINDER,
            style: ReminderStyle = ReminderStyle.NORMAL,
            acks: List<ReadyAck> = emptyList(),
            platformSupportsTimeout: Boolean = true,
            baseAudible: Boolean = true,
            finalAudible: Boolean = true,
            dndAllowsAlarm: Boolean = true,
        ) =
            target.finalAlarmTimeoutMs(
                alert = targetAlert,
                now = now,
                source = source,
                style = style,
                decision = target.escalationDecision(targetAlert, now, source, acks),
                platformSupportsTimeout = platformSupportsTimeout,
                baseChannelAudible = baseAudible,
                finalChannelAudible = finalAudible,
                dndAllowsAlarm = dndAllowsAlarm,
            )

        assertNull(timeoutFor(platformSupportsTimeout = false))
        assertNull(timeoutFor(dndAllowsAlarm = false))
        assertNull(timeoutFor(style = ReminderStyle.SILENT))
        assertNull(timeoutFor(style = ReminderStyle.VIBRATE))
        assertNull(timeoutFor(baseAudible = false))
        assertNull(timeoutFor(finalAudible = false))
        assertNull(timeoutFor(source = TaskerPostSource.SNOOZE))
        assertNull(timeoutFor(target = state.withFinalAlarm(0, false)))
        assertNull(timeoutFor(target = state.withFinalEscalation(0, false)))
        assertNull(timeoutFor(target = state.copy(offline = true)))
        assertNull(timeoutFor(target = state.copy(notify = false)))
        assertNull(timeoutFor(target = state.withQuietHours(0, 17 * 60 + 55, 18 * 60)))
        assertNull(timeoutFor(target = state.withPausedUntil(0, final5 + 1)))
        assertNull(
            timeoutFor(
                target =
                    state.copy(
                        places =
                            listOf(
                                state.places.single().copy(account = null),
                            ),
                    ),
            ),
        )
        val ack = ReadyAck(bill, start, end, base)
        assertNull(timeoutFor(acks = listOf(ack)))
        assertTrue(
            canUseFinalReminderChannel(decision, ReminderStyle.NORMAL, true, true),
        )

        // An active countdown owns timeoutAfter; keep the existing countdown escalation instead.
        val countdownState =
            household(
                place =
                    place(
                        finalEscalation = true,
                        finalAlarm = true,
                        showCountdown = true,
                    ),
            )
        val countdownAlert = alertAt(countdownState, at = final5)
        val countdownDecision =
            countdownState.escalationDecision(
                countdownAlert,
                final5,
                TaskerPostSource.SCHEDULED_REMINDER,
                emptyList(),
            )
        assertEquals(EscalationOutcome.ESCALATE, countdownDecision.outcome)
        assertTrue(canUseFinalReminderChannel(countdownDecision, ReminderStyle.NORMAL, true, true))
        assertNull(
            countdownState.finalAlarmTimeoutMs(
                alert = countdownAlert,
                now = final5,
                source = TaskerPostSource.SCHEDULED_REMINDER,
                style = ReminderStyle.NORMAL,
                decision = countdownDecision,
                platformSupportsTimeout = true,
                baseChannelAudible = true,
                finalChannelAudible = true,
                dndAllowsAlarm = true,
            ),
        )

        val zeroState =
            household(place = place(offsets = setOf(0), finalEscalation = true, finalAlarm = true))
        val zeroAlert = alertAt(zeroState, at = start)
        assertEquals(
            EscalationOutcome.NONE,
            zeroState
                .escalationDecision(
                    zeroAlert,
                    start,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertNull(
            zeroState.finalAlarmTimeoutMs(
                alert = zeroAlert,
                now = start,
                source = TaskerPostSource.SCHEDULED_REMINDER,
                style = ReminderStyle.NORMAL,
                decision =
                    zeroState.escalationDecision(
                        zeroAlert,
                        start,
                        TaskerPostSource.SCHEDULED_REMINDER,
                        emptyList(),
                    ),
                platformSupportsTimeout = true,
                baseChannelAudible = true,
                finalChannelAudible = true,
                dndAllowsAlarm = true,
            ),
        )

        // Defense-in-depth: even with a fabricated ESCALATE decision, ineligible states fail
        // closed.
        val fabricated = EscalationDecision(EscalationOutcome.ESCALATE)
        fun fabricatedTimeout(
            target: Household = state,
            targetAlert: Alert = alert,
            now: Long = final5,
        ) =
            target.finalAlarmTimeoutMs(
                alert = targetAlert,
                now = now,
                source = TaskerPostSource.SCHEDULED_REMINDER,
                style = ReminderStyle.NORMAL,
                decision = fabricated,
                platformSupportsTimeout = true,
                baseChannelAudible = true,
                finalChannelAudible = true,
                dndAllowsAlarm = true,
            )

        assertNull(fabricatedTimeout(now = final5 - 1))
        assertNull(fabricatedTimeout(now = final5 + ESCALATION_MAX_LATENESS_MS))
        assertNull(fabricatedTimeout(target = state.copy(demo = true)))
        assertNull(fabricatedTimeout(target = state.copy(offline = true)))
        assertNull(fabricatedTimeout(target = state.copy(notify = false)))
        assertNull(
            fabricatedTimeout(
                target = state.copy(places = listOf(state.places.single().copy(account = null))),
            ),
        )
        assertNull(
            fabricatedTimeout(
                target =
                    state.copy(
                        places =
                            listOf(
                                state.places.single().copy(feed = Feed(schedule, SyncStatus.STALE)),
                            ),
                    ),
            ),
        )
        assertNull(
            fabricatedTimeout(
                target =
                    state.copy(
                        places = listOf(state.places.single().copy(issue = FetchIssue.NETWORK)),
                    ),
            ),
        )
        assertNull(fabricatedTimeout(target = state.withQuietHours(0, 17 * 60 + 55, 18 * 60)))
        assertNull(fabricatedTimeout(target = state.withPausedUntil(0, final5 + 1)))
        assertNull(fabricatedTimeout(targetAlert = alertAt(state, at = earlier30)))
        val dupA = Outage("dup-a", start, end)
        val dupB = Outage("dup-b", start, end)
        val dupState =
            household(
                place =
                    place(
                        finalEscalation = true,
                        finalAlarm = true,
                        feed =
                            Feed(
                                schedule.copy(outages = listOf(dupB, dupA)),
                                SyncStatus.FRESH,
                            ),
                    ),
            )
        val dupBAlert =
            dupState.alerts(final5).single { it.at == final5 && it.id.contains("dup-b") }
        assertNull(fabricatedTimeout(target = dupState, targetAlert = dupBAlert))
        val dupAAlert =
            dupState.alerts(final5).single { it.at == final5 && it.id.contains("dup-a") }
        assertEquals(60_000L, fabricatedTimeout(target = dupState, targetAlert = dupAAlert))
    }

    @Test
    fun activeBoundedFinalAlarmReconcilesAndCancelsWhenInvalidated() {
        val state = household(place = place(finalEscalation = true, finalAlarm = true))
        val alert = alertAt(state, at = final5)
        fun valid(
            target: Household? = state,
            alertId: String? = alert.id,
            alertAt: Long = alert.at,
            placeCount: Int = 1,
            now: Long = final5 + 20_000L,
            acks: List<ReadyAck> = emptyList(),
            platformSupportsTimeout: Boolean = true,
            baseAudible: Boolean = true,
            finalAudible: Boolean = true,
            dndAllowsAlarm: Boolean = true,
        ) =
            target.finalAlarmStillValid(
                alertId = alertId,
                alertAt = alertAt,
                postedPlaceCount = placeCount,
                now = now,
                acks = acks,
                platformSupportsTimeout = platformSupportsTimeout,
                baseChannelAudible = baseAudible,
                finalChannelAudible = finalAudible,
                dndAllowsAlarm = dndAllowsAlarm,
            )

        assertTrue(valid())
        assertFalse(valid(target = null))
        assertFalse(valid(alertId = null))
        assertFalse(valid(alertId = ""))
        assertFalse(valid(alertAt = Long.MIN_VALUE))
        assertFalse(valid(placeCount = 0))
        assertFalse(valid(placeCount = 2))
        assertFalse(valid(target = state.withFinalAlarm(0, false)))
        assertFalse(valid(target = state.withFinalEscalation(0, false)))
        assertFalse(valid(target = state.copy(notify = false)))
        assertFalse(valid(target = state.copy(offline = true)))
        assertFalse(valid(target = state.copy(demo = true)))
        assertFalse(valid(target = state.withReminderStyle(0, ReminderStyle.SILENT)))
        assertFalse(valid(target = state.withReminderStyle(0, ReminderStyle.VIBRATE)))
        assertFalse(valid(target = state.withCountdown(0, true)))
        assertFalse(valid(target = state.withQuietHours(0, 17 * 60 + 55, 18 * 60)))
        assertFalse(valid(target = state.withPausedUntil(0, final5 + 30_000L)))
        assertFalse(valid(platformSupportsTimeout = false))
        assertFalse(valid(baseAudible = false))
        assertFalse(valid(finalAudible = false))
        assertFalse(valid(dndAllowsAlarm = false))
        assertFalse(valid(acks = listOf(ReadyAck(bill, start, end, base))))
        assertFalse(valid(now = start))
        assertFalse(valid(now = final5 + ESCALATION_MAX_LATENESS_MS))
        assertFalse(
            valid(
                target =
                    state.copy(
                        places =
                            listOf(
                                state.places.single().copy(feed = Feed(schedule, SyncStatus.STALE)),
                            ),
                    ),
            ),
        )
        assertFalse(
            valid(
                target =
                    state.copy(
                        places =
                            listOf(
                                state.places
                                    .single()
                                    .copy(
                                        feed =
                                            Feed(
                                                schedule.copy(outages = emptyList()),
                                                SyncStatus.FRESH,
                                            ),
                                    ),
                            ),
                    ),
            ),
        )
        assertFalse(
            valid(
                target =
                    state.copy(
                        places = listOf(state.places.single().copy(issue = FetchIssue.NETWORK)),
                    ),
            ),
        )
        assertFalse(
            valid(
                target = state.copy(places = listOf(state.places.single().copy(account = null))),
            ),
        )
    }

    @Test
    fun localizedCopyExplainsControlsAndHonestLimitations() {
        val titles = Language.entries.map { Words(it).finalEscalationTitle }
        val notes = Language.entries.map { Words(it).finalEscalationNote }
        val actions = Language.entries.map { Words(it).readyAction }
        val labels = Language.entries.map { Words(it).finalEscalationLimits }
        val next = Language.entries.map { Words(it).readyNextWindow }
        val acknowledged = Language.entries.map { Words(it).readyAcknowledged }
        val none = Language.entries.map { Words(it).readyNone }
        val failures = Language.entries.map { Words(it).readyFailure }
        val alarmTitles = Language.entries.map { Words(it).finalAlarmTitle }
        val alarmNotes = Language.entries.map { Words(it).finalAlarmNote }
        val alarmStops = Language.entries.map { Words(it).finalAlarmStopAction }
        val alarmConflicts = Language.entries.map { Words(it).finalAlarmCountdownConflict }
        listOf(
                titles,
                notes,
                actions,
                labels,
                next,
                acknowledged,
                none,
                failures,
                alarmTitles,
                alarmNotes,
                alarmStops,
                alarmConflicts,
            )
            .forEach { values ->
                values.forEach { assertTrue(it.isNotBlank()) }
                assertEquals(3, values.toSet().size)
            }
        assertTrue(en.finalEscalationNote.contains("off by default"))
        assertTrue(en.finalEscalationNote.contains("positive lead time"))
        assertTrue(en.finalEscalationNote.contains("separate audible channel"))
        assertTrue(en.finalEscalationNote.contains("Do Not Disturb"))
        assertTrue(en.finalEscalationNote.contains("silent"))
        assertTrue(en.finalEscalationNote.contains("vibrate"))
        assertTrue(en.finalEscalationNote.contains("blocked"))
        assertTrue(en.finalEscalationNote.contains("no full-screen"))
        assertTrue(en.finalEscalationNote.contains("looping"))
        assertTrue(en.finalEscalationNote.contains("no extra permission"))
        assertTrue(en.finalEscalationLimits.contains("suppresses only escalation"))
        assertTrue(en.finalEscalationLimits.contains("ordinary reminders still arrive"))
        assertTrue(en.finalEscalationLimits.contains("other windows or homes are unaffected"))
        assertTrue(en.finalEscalationLimits.contains("not proof of display"))
        assertTrue(en.readyFailure.contains("changed"))
        assertTrue(en.readyFailure.contains("refresh"))
        assertTrue(Words(Language.FA).readyFailure.contains("تازه‌سازی"))
        assertTrue(Words(Language.TR).readyFailure.contains("yenileyin"))
        assertEquals("I’m ready", en.readyAction)
        assertEquals("آماده‌ام", Words(Language.FA).readyAction)
        assertEquals("Hazırım", Words(Language.TR).readyAction)
        assertTrue(Words(Language.FA).finalEscalationNote.contains("مزاحم‌نشو"))
        assertTrue(Words(Language.FA).finalEscalationNote.contains("پیش‌فرض"))
        assertTrue(Words(Language.TR).finalEscalationNote.contains("Rahatsız Etmeyin"))
        assertTrue(Words(Language.TR).finalEscalationNote.contains("varsayılan"))
        assertTrue(en.finalAlarmNote.contains("Off by default"))
        assertTrue(en.finalAlarmNote.contains("60 seconds"))
        assertTrue(en.finalAlarmNote.contains("Do Not Disturb"))
        assertTrue(en.finalAlarmNote.contains("Silent"))
        assertTrue(en.finalAlarmNote.contains("vibrate"))
        assertTrue(en.finalAlarmNote.contains("blocked"))
        assertTrue(en.finalAlarmNote.contains("countdown to start"))
        assertTrue(en.finalAlarmNote.contains("no full-screen"))
        assertTrue(en.finalAlarmNote.contains("background service"))
        assertTrue(en.finalAlarmNote.contains("new permission"))
        assertTrue(en.finalAlarmNote.contains("timeout"))
        assertTrue(en.finalAlarmNote.contains("dismissed"))
        assertTrue(en.finalAlarmNote.contains("Stop alarm"))
        assertTrue(en.finalAlarmNote.contains("ready"))
        assertTrue(en.finalAlarmNote.contains("before it arrives"))
        assertEquals("Stop alarm", en.finalAlarmStopAction)
        assertEquals("توقف زنگ", Words(Language.FA).finalAlarmStopAction)
        assertEquals("Alarmı durdur", Words(Language.TR).finalAlarmStopAction)
        assertTrue(en.finalAlarmCountdownConflict.contains("Countdown to start"))
        assertTrue(en.finalAlarmCountdownConflict.contains("ordinary final escalation"))
        assertTrue(Words(Language.FA).finalAlarmCountdownConflict.contains("شمارش معکوس تا شروع"))
        assertTrue(Words(Language.TR).finalAlarmCountdownConflict.contains("Başlangıca geri sayım"))
        assertTrue(Words(Language.FA).finalAlarmNote.contains("مزاحم‌نشو"))
        assertTrue(Words(Language.FA).finalAlarmNote.contains("پیش‌فرض"))
        assertTrue(Words(Language.FA).finalAlarmNote.contains("توقف زنگ"))
        assertTrue(Words(Language.FA).finalAlarmNote.contains("شمارش معکوس تا شروع"))
        assertTrue(Words(Language.TR).finalAlarmNote.contains("Rahatsız Etmeyin"))
        assertTrue(Words(Language.TR).finalAlarmNote.contains("Varsayılan"))
        assertTrue(Words(Language.TR).finalAlarmNote.contains("Alarmı durdur"))
        assertTrue(Words(Language.TR).finalAlarmNote.contains("başlangıca geri sayım"))
    }

    @Test
    fun finalPositiveLeadReminderAloneEscalatesWithFreshPreStartTiming() {
        val state = household()
        val finalAlert = alertAt(state, at = final5)
        val blockerAlert = alertAt(state, at = earlier30)

        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(
                    blockerAlert,
                    earlier30,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(
                    blockerAlert,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.ESCALATE,
            state
                .escalationDecision(
                    finalAlert,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.ESCALATE,
            state
                .escalationDecision(
                    finalAlert,
                    final5 + 1,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(
                    finalAlert,
                    final5 - 1,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(
                    finalAlert,
                    start,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(
                    finalAlert,
                    start + 1,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.ESCALATE,
            state
                .escalationDecision(
                    finalAlert.copy(title = "Tampered", body = "99:99"),
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(
                    finalAlert.copy(id = "0-other"),
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(
                    finalAlert.copy(id = "9-${finalAlert.id}"),
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(
                    finalAlert.copy(at = final5 + 1),
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(finalAlert, final5, TaskerPostSource.SNOOZE, emptyList())
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(finalAlert, final5, TaskerPostSource.TEST, emptyList())
                .outcome,
        )

        val only30 = household(place = place(offsets = setOf(30), finalEscalation = true))
        val alert30 = alertAt(only30, at = earlier30)
        assertEquals(
            EscalationOutcome.ESCALATE,
            only30
                .escalationDecision(
                    alert30,
                    earlier30,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertNull(only30.pendingEscalationWindow(0, earlier30))
        assertNotNull(only30.pendingEscalationWindow(0, base))
        val justBeforeFiveMinutesLate = earlier30 + ESCALATION_MAX_LATENESS_MS - 1
        val exactlyFiveMinutesLate = earlier30 + ESCALATION_MAX_LATENESS_MS
        assertTrue(exactlyFiveMinutesLate < start)
        assertEquals(
            EscalationOutcome.ESCALATE,
            only30
                .escalationDecision(
                    alert30,
                    justBeforeFiveMinutesLate,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            only30
                .escalationDecision(
                    alert30,
                    exactlyFiveMinutesLate,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            only30
                .escalationDecision(
                    alert30,
                    exactlyFiveMinutesLate,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    listOf(ReadyAck(bill, start, end, base)),
                )
                .outcome,
        )

        val fiveAndZero = household(place = place(offsets = setOf(5, 0), finalEscalation = true))
        assertEquals(
            EscalationOutcome.ESCALATE,
            fiveAndZero
                .escalationDecision(
                    alertAt(fiveAndZero, at = final5),
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        val zero = household(place = place(offsets = setOf(0), finalEscalation = true))
        val zeroAlert = alertAt(zero, at = start)
        assertEquals(
            EscalationOutcome.NONE,
            zero
                .escalationDecision(
                    zeroAlert,
                    start,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertNull(zero.places.single().finalPositiveLeadReminder(start, end))
        assertNull(zero.pendingEscalationWindow(0, earlier30))

        val negative = household(place = place(offsets = setOf(-5, 10), finalEscalation = true))
        val negativeAlert = alertAt(negative, at = start - 10 * minute)
        assertEquals(
            EscalationOutcome.ESCALATE,
            negative
                .escalationDecision(
                    negativeAlert,
                    start - 10 * minute,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )

        val duplicateA = Outage("dup-a", start, end)
        val duplicateB = Outage("dup-b", start, end)
        val duplicateState =
            household(
                place =
                    place(
                        finalEscalation = true,
                        feed =
                            Feed(
                                schedule.copy(outages = listOf(duplicateB, duplicateA)),
                                SyncStatus.FRESH,
                            ),
                    ),
            )
        val duplicateAlerts =
            duplicateState.alerts(final5).filter { it.at == final5 && it.id.startsWith("0-") }
        assertEquals(2, duplicateAlerts.size)
        val canonical = duplicateAlerts.single { it.id.contains("dup-a") }
        val duplicate = duplicateAlerts.single { it.id.contains("dup-b") }
        assertEquals(
            EscalationOutcome.ESCALATE,
            duplicateState
                .escalationDecision(
                    canonical,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            duplicateState
                .escalationDecision(
                    duplicate,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
    }

    @Test
    fun excludesStaleOfflineDemoDisconnectedQuietPausedIssueAndOptOut() {
        val state = household()
        val alert = alertAt(state, at = final5)
        val blocked =
            listOf(
                state.withFinalEscalation(0, false),
                state.copy(notify = false),
                state.copy(offline = true),
                state.copy(demo = true),
                state.copy(places = listOf(place(finalEscalation = true, account = null))),
                state.copy(
                    places =
                        listOf(
                            place(
                                finalEscalation = true,
                                feed = Feed(schedule, SyncStatus.STALE),
                            ),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            place(
                                finalEscalation = true,
                                feed = Feed(schedule, SyncStatus.EXPIRED),
                            ),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            place(
                                finalEscalation = true,
                                feed = Feed(schedule, SyncStatus.UNKNOWN),
                            ),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            place(
                                finalEscalation = true,
                                feed = Feed(schedule, SyncStatus.REVOKED),
                            ),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            place(
                                finalEscalation = true,
                                feed =
                                    Feed(
                                        schedule.copy(checkedAt = final5 - STALE_MS),
                                        SyncStatus.FRESH,
                                    ),
                            ),
                        ),
                ),
                state.copy(
                    places =
                        listOf(
                            place(finalEscalation = true, issue = FetchIssue.NETWORK),
                        ),
                ),
                state.withQuietHours(0, 17 * 60 + 55, 18 * 60),
                state.withPausedUntil(0, final5 + 1),
            )
        blocked.forEach { target ->
            val decision =
                target.escalationDecision(
                    alert,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
            assertEquals(EscalationOutcome.NONE, decision.outcome)
        }
        assertNull(state.withFinalEscalation(0, false).pendingEscalationWindow(0, base))
        assertNull(
            state
                .copy(
                    places =
                        listOf(
                            place(finalEscalation = true, feed = Feed(schedule, SyncStatus.STALE)),
                        ),
                )
                .pendingEscalationWindow(0, base),
        )
        assertNull(
            state
                .copy(places = listOf(place(finalEscalation = true, account = null)))
                .pendingEscalationWindow(0, base),
        )
        assertNull(
            state.withQuietHours(0, 17 * 60 + 55, 18 * 60).pendingEscalationWindow(0, base),
        )
        assertNull(
            state.withPausedUntil(0, final5 + 1).pendingEscalationWindow(0, base),
        )
        // Quiet only at the actual post time 17:56 (reminder time 17:55 is allowed).
        val quietNow = state.withQuietHours(0, 17 * 60 + 56, 18 * 60)
        assertEquals(
            EscalationOutcome.NONE,
            quietNow
                .escalationDecision(
                    alert,
                    final5 + minute,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.ESCALATE,
            state
                .escalationDecision(
                    alert,
                    final5 + minute,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )

        val justFresh =
            state.copy(
                places =
                    listOf(
                        place(
                            finalEscalation = true,
                            feed =
                                Feed(
                                    schedule.copy(checkedAt = final5 - STALE_MS + 1),
                                    SyncStatus.FRESH,
                                ),
                        ),
                    ),
            )
        assertEquals(
            EscalationOutcome.ESCALATE,
            justFresh
                .escalationDecision(alert, final5, TaskerPostSource.SCHEDULED_REMINDER, emptyList())
                .outcome,
        )
        assertEquals(
            EscalationOutcome.ESCALATE,
            state
                .withPausedUntil(0, final5)
                .escalationDecision(alert, final5, TaskerPostSource.SCHEDULED_REMINDER, emptyList())
                .outcome,
        )

        val moved =
            state.copy(
                places =
                    listOf(
                        place(
                            finalEscalation = true,
                            feed =
                                Feed(
                                    schedule.copy(
                                        revision = 2,
                                        outages = listOf(Outage("moved", start + hour, end + hour)),
                                    ),
                                    SyncStatus.FRESH,
                                ),
                        ),
                    ),
            )
        assertEquals(
            EscalationOutcome.NONE,
            moved
                .escalationDecision(alert, final5, TaskerPostSource.SCHEDULED_REMINDER, emptyList())
                .outcome,
        )

        val pending = assertNotNull(state.pendingEscalationWindow(0, base))
        assertEquals(bill, pending.billId)
        assertEquals(start, pending.start)
        assertEquals(end, pending.end)
        assertEquals(final5, pending.finalAt)
        assertEquals("home:$start:$end:5", pending.reminderId)
        assertNull(state.pendingEscalationWindow(0, final5))
        assertNotNull(state.pendingEscalationWindow(0, final5 - 1))
        assertNull(state.pendingEscalationWindow(-1, base))
        assertNull(state.pendingEscalationWindow(1, base))
    }

    @Test
    fun endBriefingTestSnoozeAndStylesNeverUseTheFinalChannel() {
        val state = household()
        val finalAlert = alertAt(state, at = final5)
        val decision =
            state.escalationDecision(
                finalAlert,
                final5,
                TaskerPostSource.SCHEDULED_REMINDER,
                emptyList(),
            )
        assertEquals(EscalationOutcome.ESCALATE, decision.outcome)
        assertTrue(canUseFinalReminderChannel(decision, ReminderStyle.NORMAL, true, true))
        assertFalse(canUseFinalReminderChannel(decision, ReminderStyle.SILENT, true, true))
        assertFalse(canUseFinalReminderChannel(decision, ReminderStyle.VIBRATE, true, true))
        assertFalse(canUseFinalReminderChannel(decision, ReminderStyle.NORMAL, false, true))
        assertFalse(canUseFinalReminderChannel(decision, ReminderStyle.NORMAL, true, false))
        assertFalse(canUseFinalReminderChannel(decision, ReminderStyle.NORMAL, false, false))
        assertFalse(
            canUseFinalReminderChannel(
                EscalationDecision(
                    EscalationOutcome.ACKNOWLEDGED,
                    ReadyAck(bill, start, end, base),
                ),
                ReminderStyle.NORMAL,
                true,
                true,
            ),
        )
        assertFalse(
            canUseFinalReminderChannel(
                EscalationDecision(EscalationOutcome.NONE),
                ReminderStyle.NORMAL,
                true,
                true,
            ),
        )

        assertTrue(notificationChannelAudible(3, true))
        assertTrue(notificationChannelAudible(4, true))
        assertTrue(notificationChannelAudible(5, true))
        assertFalse(notificationChannelAudible(1, true))
        assertFalse(notificationChannelAudible(2, true))
        assertFalse(notificationChannelAudible(3, false))
        assertFalse(notificationChannelAudible(4, false))
        assertFalse(notificationChannelAudible(5, false))
        assertFalse(notificationChannelAudible(3, null))
        assertFalse(notificationChannelAudible(null, true))
        assertFalse(notificationChannelAudible(0, true))
        assertFalse(notificationChannelAudible(-1000, true))
        assertFalse(notificationChannelAudible(-1, true))
        assertFalse(notificationChannelAudible(6, true))
        assertFalse(notificationChannelAudible(Int.MIN_VALUE, true))

        val endSchedule = schedule.copy(checkedAt = end - hour)
        val endPlace =
            place(
                finalEscalation = true,
                offsets = emptySet(),
                remindAtEnd = true,
                feed = Feed(endSchedule, SyncStatus.FRESH),
            )
        val endState = household(place = endPlace)
        val endAlert = endState.alerts(end).single { it.id.contains(":end") }
        assertEquals(
            EscalationOutcome.NONE,
            endState
                .escalationDecision(endAlert, end, TaskerPostSource.SCHEDULED_REMINDER, emptyList())
                .outcome,
        )

        val tomorrow = Outage("tomorrow", nextDay + 10 * hour, nextDay + 12 * hour)
        val briefingAt = eveningBriefingAt(day0)
        val briefingSchedule =
            Schedule(1, day + 19 * hour, day, nextDay + 13 * hour, listOf(tomorrow))
        val briefingState =
            household(
                place =
                    place(
                        finalEscalation = true,
                        eveningBriefing = true,
                        feed = Feed(briefingSchedule, SyncStatus.FRESH),
                    ),
            )
        val briefingAlert = briefingState.alerts(briefingAt).single { it.id.contains("briefing:") }
        assertEquals(
            EscalationOutcome.NONE,
            briefingState
                .escalationDecision(
                    briefingAlert,
                    briefingAt,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )

        val demo =
            Household(language = Language.EN)
                .simulate(base)
                .withFinalEscalation(0, true)
                .copy(notify = true, testAt = base + minute)
        assertFalse(demo.places[0].finalEscalation)
        val testAlert = demo.alerts(base).single { it.id == "demo-test" }
        assertEquals(
            EscalationOutcome.NONE,
            demo
                .escalationDecision(
                    testAlert,
                    base + minute,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    emptyList(),
                )
                .outcome,
        )
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(finalAlert, final5, TaskerPostSource.SNOOZE, emptyList())
                .outcome,
        )
    }

    @Test
    fun earlierAckSuppressesOnlyEscalationForSpecificHomeAndWindow() {
        val state = household()
        val window = assertNotNull(state.pendingEscalationWindow(0, base))
        assertNull(state.recordReadyAck(0, emptyList(), final5))

        val recorded = assertNotNull(state.recordReadyAck(0, emptyList(), base))
        assertEquals(1, recorded.size)
        val ack = recorded.single()
        assertEquals(ReadyAck(bill, start, end, base), ack)
        assertEquals(recorded, state.recordReadyAck(0, recorded, base))
        val json = Json.encodeToString(ack)
        assertFalse(json.contains("SECRET-TOKEN"))
        assertEquals(ack, Json.decodeFromString<ReadyAck>(json))

        val finalAlert = alertAt(state, at = final5)
        val decision =
            state.escalationDecision(
                finalAlert,
                final5,
                TaskerPostSource.SCHEDULED_REMINDER,
                recorded,
            )
        assertEquals(EscalationOutcome.ACKNOWLEDGED, decision.outcome)
        assertEquals(ack, decision.ack)
        assertFalse(canUseFinalReminderChannel(decision, ReminderStyle.NORMAL, true, true))

        // Ordinary reminders and earlier reminders are unaffected by the acknowledgement.
        val withFeatureOff = household(place = place(finalEscalation = false))
        assertEquals(withFeatureOff.alerts(earlier30), state.alerts(earlier30))
        assertEquals(withFeatureOff.alerts(final5), state.alerts(final5))
        assertTrue(state.alerts(final5).any { it.id == finalAlert.id && it.at == finalAlert.at })
        assertEquals(
            EscalationOutcome.NONE,
            state
                .escalationDecision(
                    alertAt(state, at = earlier30),
                    earlier30,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    recorded,
                )
                .outcome,
        )

        val consumed = state.reconcileReadyAcks(recorded, final5 + 1, consumed = ack)
        assertTrue(consumed.isEmpty())
        assertEquals(
            EscalationOutcome.ESCALATE,
            state
                .escalationDecision(
                    finalAlert,
                    final5 + 1,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    consumed,
                )
                .outcome,
        )

        // An acknowledgement is immutable and cannot be retargeted to another home.
        val wrongHome = listOf(ack.copy(billId = "9999999999999"))
        assertEquals(
            EscalationOutcome.ESCALATE,
            state
                .escalationDecision(
                    finalAlert,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    wrongHome,
                )
                .outcome,
        )
        val lateAck = listOf(ack.copy(recordedAt = final5))
        assertEquals(
            EscalationOutcome.ESCALATE,
            state
                .escalationDecision(
                    finalAlert,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    lateAck,
                )
                .outcome,
        )

        // A second window in another home is unaffected, including after reordering homes.
        val secondStart = day + 20 * hour
        val secondEnd = day + 21 * hour
        val twoSchedules =
            Schedule(
                1,
                base + hour,
                day,
                nextDay,
                listOf(outage, Outage("other", secondStart, secondEnd)),
            )
        val firstHome = place(finalEscalation = true, feed = Feed(twoSchedules, SyncStatus.FRESH))
        val secondHome =
            place(
                account = Account("OTHER-TOKEN", "9999999999999"),
                finalEscalation = true,
                feed = Feed(twoSchedules, SyncStatus.FRESH),
                name = "Other",
            )
        val both = household(places = listOf(firstHome, secondHome), notify = true)
        val firstWindow = assertNotNull(both.pendingEscalationWindow(0, base))
        val firstAck = assertNotNull(both.recordReadyAck(0, emptyList(), base)).single()
        val firstFinal = alertAt(both, index = 0, at = final5)
        assertEquals(
            EscalationOutcome.ACKNOWLEDGED,
            both
                .escalationDecision(
                    firstFinal,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    listOf(firstAck),
                )
                .outcome,
        )
        val secondFinal = alertAt(both, index = 0, at = secondStart - 5 * minute)
        assertEquals(
            EscalationOutcome.ESCALATE,
            both
                .escalationDecision(
                    secondFinal,
                    secondStart - 5 * minute,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    listOf(firstAck),
                )
                .outcome,
        )
        val otherHomeAlert = alertAt(both, index = 1, at = final5)
        assertEquals(
            EscalationOutcome.ESCALATE,
            both
                .escalationDecision(
                    otherHomeAlert,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    listOf(firstAck),
                )
                .outcome,
        )
        val reordered = both.copy(places = listOf(secondHome, firstHome))
        assertEquals(firstHome.billId, firstWindow.billId)
        val reorderedWindow = assertNotNull(reordered.pendingEscalationWindow(1, base))
        assertEquals(firstAck, reordered.matchingReadyAck(reorderedWindow, listOf(firstAck)))
        val reorderedFirstAlert = alertAt(reordered, index = 1, at = final5)
        assertEquals(
            EscalationOutcome.ACKNOWLEDGED,
            reordered
                .escalationDecision(
                    reorderedFirstAlert,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    listOf(firstAck),
                )
                .outcome,
        )
        val reorderedSecondAlert = alertAt(reordered, index = 0, at = final5)
        assertEquals(
            EscalationOutcome.ESCALATE,
            reordered
                .escalationDecision(
                    reorderedSecondAlert,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    listOf(firstAck),
                )
                .outcome,
        )
    }

    @Test
    fun readyAckRequiresExactShownHomeWindowAndFinalReminder() {
        val state = household()
        val shown = assertNotNull(state.pendingEscalationWindow(0, base))
        val recorded = assertNotNull(state.recordReadyAck(0, shown, emptyList(), base))
        assertEquals(ReadyAck(bill, start, end, base), recorded.single())
        assertTrue(state.matchesShownEscalationWindow(0, shown, base))
        assertFalse(state.matchesShownEscalationWindow(1, shown, base))
        assertFalse(state.matchesShownEscalationWindow(0, shown, final5))

        assertNull(state.recordReadyAck(1, shown, emptyList(), base))
        assertNull(state.recordReadyAck(0, shown.copy(placeIndex = 1), emptyList(), base))
        assertNull(
            state.recordReadyAck(0, shown.copy(billId = "9999999999999"), emptyList(), base),
        )
        assertNull(
            state.recordReadyAck(
                0,
                shown.copy(finalAt = shown.finalAt - 1),
                emptyList(),
                base,
            ),
        )
        assertNull(
            state.recordReadyAck(0, shown.copy(reminderId = "other"), emptyList(), base),
        )
        assertNull(state.recordReadyAck(0, shown, emptyList(), final5))

        val swappedAccount =
            state.copy(
                places =
                    listOf(
                        state.places
                            .single()
                            .copy(
                                account = Account("OTHER-TOKEN", "9999999999999"),
                                billId = "9999999999999",
                            ),
                    ),
            )
        assertNull(swappedAccount.recordReadyAck(0, shown, emptyList(), base))
        assertFalse(swappedAccount.matchesShownEscalationWindow(0, shown, base))
        val swappedWindow = assertNotNull(swappedAccount.pendingEscalationWindow(0, base))
        assertEquals("9999999999999", swappedWindow.billId)
        assertNotEquals(shown, swappedWindow)

        val movedOutage = Outage("moved", start + hour, end + hour)
        val moved =
            state.copy(
                places =
                    listOf(
                        place(
                            finalEscalation = true,
                            feed =
                                Feed(
                                    schedule.copy(revision = 2, outages = listOf(movedOutage)),
                                    SyncStatus.FRESH,
                                ),
                        ),
                    ),
            )
        assertNull(moved.recordReadyAck(0, shown, emptyList(), base))
        val movedWindow = assertNotNull(moved.pendingEscalationWindow(0, base))
        assertNotEquals(shown, movedWindow)
        assertNotNull(moved.recordReadyAck(0, movedWindow, emptyList(), base))

        val changedFinal =
            state.copy(places = listOf(place(offsets = setOf(30, 10), finalEscalation = true)))
        assertNull(changedFinal.recordReadyAck(0, shown, emptyList(), base))
        val changedFinalWindow = assertNotNull(changedFinal.pendingEscalationWindow(0, base))
        assertEquals(start, changedFinalWindow.start)
        assertEquals(end, changedFinalWindow.end)
        assertNotEquals(shown.finalAt, changedFinalWindow.finalAt)
        assertNotEquals(shown.reminderId, changedFinalWindow.reminderId)
        assertNotNull(changedFinal.recordReadyAck(0, changedFinalWindow, emptyList(), base))
    }

    @Test
    fun audibleFinalRouteRejectsSilencedBlockedAndUnknownChannelSettings() {
        val decision = EscalationDecision(EscalationOutcome.ESCALATE)
        val normalAudible = notificationChannelAudible(4, true)
        val finalAudible = notificationChannelAudible(4, true)
        assertTrue(
            canUseFinalReminderChannel(decision, ReminderStyle.NORMAL, normalAudible, finalAudible),
        )
        assertFalse(
            canUseFinalReminderChannel(
                decision,
                ReminderStyle.NORMAL,
                notificationChannelAudible(2, true),
                finalAudible,
            ),
        )
        assertFalse(
            canUseFinalReminderChannel(
                decision,
                ReminderStyle.NORMAL,
                notificationChannelAudible(1, true),
                finalAudible,
            ),
        )
        assertFalse(
            canUseFinalReminderChannel(
                decision,
                ReminderStyle.NORMAL,
                notificationChannelAudible(4, false),
                finalAudible,
            ),
        )
        assertFalse(
            canUseFinalReminderChannel(
                decision,
                ReminderStyle.NORMAL,
                notificationChannelAudible(null, null),
                finalAudible,
            ),
        )
        assertFalse(
            canUseFinalReminderChannel(
                decision,
                ReminderStyle.NORMAL,
                notificationChannelAudible(0, true),
                finalAudible,
            ),
        )
        assertFalse(
            canUseFinalReminderChannel(
                decision,
                ReminderStyle.NORMAL,
                normalAudible,
                notificationChannelAudible(2, true),
            ),
        )
        assertFalse(
            canUseFinalReminderChannel(
                decision,
                ReminderStyle.NORMAL,
                normalAudible,
                notificationChannelAudible(4, false),
            ),
        )
        assertFalse(
            canUseFinalReminderChannel(
                decision,
                ReminderStyle.NORMAL,
                normalAudible,
                notificationChannelAudible(null, null),
            ),
        )
        assertFalse(
            canUseFinalReminderChannel(
                decision,
                ReminderStyle.NORMAL,
                normalAudible,
                notificationChannelAudible(0, true),
            ),
        )
    }

    @Test
    fun ackStorageIsBoundedPrunedAndRemovedWhenObsolete() {
        val state = household()
        val ack = ReadyAck(bill, start, end, base)
        assertEquals(listOf(ack), state.prunedReadyAcks(listOf(ack), base))
        assertEquals(1, state.reconcileReadyAcks(listOf(ack), base).size)
        assertEquals(0, state.reconcileReadyAcks(listOf(ack), base, consumed = ack).size)

        // Started, malformed, quiet-final, removed-home, disconnected and opted-out records prune.
        assertTrue(state.prunedReadyAcks(listOf(ack), start).isEmpty())
        assertTrue(state.prunedReadyAcks(listOf(ack.copy(recordedAt = final5)), base).isEmpty())
        assertTrue(
            state.prunedReadyAcks(listOf(ack.copy(recordedAt = base + 1)), base - 1).isEmpty(),
        )
        assertTrue(state.prunedReadyAcks(listOf(ack.copy(billId = "")), base).isEmpty())
        assertTrue(
            state.prunedReadyAcks(listOf(ack.copy(start = end, end = start)), base).isEmpty(),
        )
        val quiet = state.withQuietHours(0, 17 * 60 + 55, 18 * 60)
        assertTrue(quiet.prunedReadyAcks(listOf(ack), base).isEmpty())
        assertTrue(
            state
                .copy(places = listOf(place(finalEscalation = true, account = null)))
                .prunedReadyAcks(listOf(ack), base)
                .isEmpty(),
        )
        assertTrue(
            state.copy(places = emptyList()).prunedReadyAcks(listOf(ack), base).isEmpty(),
        )
        assertTrue(
            state.withFinalEscalation(0, false).prunedReadyAcks(listOf(ack), base).isEmpty(),
        )
        val cancelled =
            state.copy(
                places =
                    listOf(
                        place(
                            finalEscalation = true,
                            feed = Feed(schedule.copy(outages = emptyList()), SyncStatus.FRESH),
                        ),
                    ),
            )
        assertTrue(cancelled.prunedReadyAcks(listOf(ack), base).isEmpty())
        val stale =
            state.copy(
                places =
                    listOf(place(finalEscalation = true, feed = Feed(schedule, SyncStatus.STALE))),
            )
        assertEquals(listOf(ack), stale.prunedReadyAcks(listOf(ack), base))

        // A stale feed does not make an ack eligible for escalation.
        val staleAlert = alertAt(state, at = final5)
        assertEquals(
            EscalationOutcome.NONE,
            stale
                .escalationDecision(
                    staleAlert,
                    final5,
                    TaskerPostSource.SCHEDULED_REMINDER,
                    listOf(ack),
                )
                .outcome,
        )

        // Duplicates collapse to the earliest immutable record; added records stay per-home.
        val duplicate = listOf(ack.copy(recordedAt = base + 1), ack)
        assertEquals(listOf(ack), state.prunedReadyAcks(duplicate, base))
        val otherBill =
            place(
                account = Account("OTHER-TOKEN", "9999999999999"),
                finalEscalation = true,
                name = "Other",
            )
        val twoHomes = household(places = listOf(place(finalEscalation = true), otherBill))
        val otherAck =
            assertNotNull(
                    twoHomes.recordReadyAck(1, emptyList(), base),
                )
                .single()
        assertEquals("9999999999999", otherAck.billId)
        assertEquals(
            listOf(ack, otherAck)
                .sortedWith(compareBy<ReadyAck> { it.recordedAt }.thenBy { it.billId }),
            twoHomes.prunedReadyAcks(listOf(otherAck, ack), base),
        )

        // Storage is bounded: only the newest READY_ACK_LIMIT valid records survive.
        val manyOutages =
            (0 until 20).map { i ->
                val s = day + 18 * hour + i * 2 * hour
                Outage("many-$i", s, s + hour)
            }
        val manySchedule = Schedule(1, base, day, day + 5 * 24 * hour, manyOutages)
        val manyState =
            household(
                place = place(finalEscalation = true, feed = Feed(manySchedule, SyncStatus.FRESH)),
            )
        val manyAcks = manyOutages.mapIndexed { i, o ->
            ReadyAck(bill, o.start, o.end, base - (20 - i) * minute)
        }
        val bounded = manyState.prunedReadyAcks(manyAcks, base)
        assertEquals(READY_ACK_LIMIT, bounded.size)
        assertTrue(bounded.all { it in manyAcks })
        assertEquals(bounded.size, bounded.toSet().size)

        // Planning with the feature on is unchanged and Tasker gating is not added or removed.
        val offState = household(place = place(finalEscalation = false))
        val onState = household()
        assertEquals(offState.alerts(base), onState.alerts(base))
        val offTasker = household(place = place(finalEscalation = false).copy(taskerEvent = true))
        val onTasker = household(place = place(finalEscalation = true).copy(taskerEvent = true))
        val finalAlert = alertAt(onState, at = final5)
        assertTrue(offTasker.canSendTaskerEvent(finalAlert, final5))
        assertEquals(
            offTasker.canSendTaskerEvent(finalAlert, final5),
            onTasker.canSendTaskerEvent(finalAlert, final5),
        )
    }
}
