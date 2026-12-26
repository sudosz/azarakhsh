package io.github.sudosz.azarakhsh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

class CalendarExportTest {
    private val hour = 3_600_000L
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
        issue: FetchIssue? = null,
        name: String = "Private villa",
        account: Account? = Account(token = "SECRET-TOKEN-123", bill = "1234567890123"),
    ) =
        Place(
            feed = Feed(Schedule(1, checkedAt, from, until, outages), status),
            name = name,
            account = account,
            issue = issue,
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

    private fun CalendarSnapshot.logicalLines(): List<String> =
        content.replace("\r\n ", "").removeSuffix("\r\n").split("\r\n")

    private fun CalendarSnapshot.physicalLines(): List<String> =
        content.removeSuffix("\r\n").split("\r\n")

    private fun CalendarSnapshot.events(): List<List<String>> {
        val events = mutableListOf<List<String>>()
        var current: MutableList<String>? = null
        for (line in logicalLines()) {
            when (line) {
                "BEGIN:VEVENT" -> current = mutableListOf()
                "END:VEVENT" -> {
                    val event = current ?: error("END:VEVENT without BEGIN:VEVENT")
                    events += event
                    current = null
                }
                else -> current?.add(line)
            }
        }
        assertNull(current)
        return events
    }

    private fun assertIcsShape(snapshot: CalendarSnapshot) {
        val content = snapshot.content
        assertTrue(content.startsWith("BEGIN:VCALENDAR\r\n"))
        assertTrue(content.endsWith("END:VCALENDAR\r\n"))
        assertTrue(content.contains("\r\nVERSION:2.0\r\n"))
        assertTrue(content.contains("\r\nPRODID:"))
        assertFalse(content.contains("\n\n"))
        val physical = snapshot.physicalLines()
        assertTrue(physical.isNotEmpty())
        for (line in physical) {
            assertTrue(line.isNotEmpty())
            assertFalse(line.contains('\n'), line)
            assertFalse(line.contains('\r'), line)
            assertTrue(
                line.encodeToByteArray().size <= ICS_MAX_LINE_OCTETS,
                "line too long: ${line.encodeToByteArray().size}",
            )
            assertEquals(line, line.encodeToByteArray().decodeToString())
        }
        val unfolded = content.replace("\r\n ", "")
        val withoutEnd = unfolded.removeSuffix("\r\n")
        assertFalse(withoutEnd.replace("\r\n", "").contains('\n'))
        assertFalse(withoutEnd.replace("\r\n", "").contains('\r'))
        assertFalse(content.contains("BEGIN:VALARM"))
        assertFalse(content.contains("TRIGGER"))
        assertFalse(content.contains("ACTION:"))
    }

    @Test
    fun exportsSelectedHomeFreshUpcomingWindowsAsUtcTransparentSnapshot() {
        val active = Outage("private-active-id", now - hour, now + hour)
        val future = Outage("private-future-id", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val overnight = Outage("private-overnight-a", startOfDay + 23 * hour, nextDay + 4 * hour)
        val overnightDuplicate =
            Outage("private-overnight-b", startOfDay + 23 * hour, nextDay + 4 * hour)
        val ended = Outage("private-ended-id", startOfDay + 15 * hour, now)
        val old = Outage("private-old-id", startOfDay + 8 * hour, startOfDay + 9 * hour)
        val selected =
            place(
                listOf(overnight, old, future, ended, overnightDuplicate, active),
                name = "Private villa",
            )
        val otherWindow = Outage("other-secret-id", startOfDay + 20 * hour, startOfDay + 21 * hour)
        val other =
            place(
                listOf(otherWindow),
                name = "Other home",
                account = Account(token = "OTHER-TOKEN-456", bill = "9999999999999"),
            )
        val household = state(listOf(selected, other))

        val snapshot = household.calendarSnapshot(0, now)
        assertNotNull(snapshot)
        assertEquals(CALENDAR_FILE_NAME, snapshot.fileName)
        assertIcsShape(snapshot)

        val events = snapshot.events()
        assertEquals(3, events.size)
        assertEquals(
            listOf(
                "DTSTART:20260711T123000Z",
                "DTSTART:20260711T143000Z",
                "DTSTART:20260711T193000Z",
            ),
            events.map { event -> event.first { it.startsWith("DTSTART:") } },
        )
        assertEquals(
            listOf(
                "DTEND:20260711T143000Z",
                "DTEND:20260711T153000Z",
                "DTEND:20260712T003000Z",
            ),
            events.map { event -> event.first { it.startsWith("DTEND:") } },
        )
        for (event in events) {
            assertTrue(event.contains("DTSTAMP:20260711T133000Z"))
            assertTrue(event.contains("TRANSP:TRANSPARENT"))
            assertTrue(event.any { it.startsWith("UID:") })
            assertTrue(event.contains("SUMMARY:Scheduled power outage"))
            assertTrue(event.any { it.startsWith("DESCRIPTION:") })
        }
        // Duplicate overnight windows collapse, while a same-boundary distinct window survives.
        assertEquals(
            1,
            events.count { it.contains("DTSTART:20260711T193000Z") },
        )
        assertTrue(events[0].contains("DTSTART:20260711T123000Z"))
        assertTrue(events[0].contains("SUMMARY:Scheduled power outage"))
        // The other home is never mixed into this selected-home snapshot.
        assertFalse(snapshot.content.contains("20260711T163000Z"))

        val rendered = snapshot.fileName + "\n" + snapshot.content
        val secrets =
            listOf(
                "Private villa",
                "SECRET-TOKEN-123",
                "1234567890123",
                "private-active-id",
                "private-future-id",
                "private-overnight-a",
                "private-overnight-b",
                "private-ended-id",
                "private-old-id",
                "Other home",
                "OTHER-TOKEN-456",
                "9999999999999",
                "other-secret-id",
            )
        secrets.forEach { secret -> assertFalse(rendered.contains(secret), rendered) }
        val selectedUid = "azarakhsh-${active.start}-${active.end}@azarakhsh.invalid"
        assertTrue(events[0].contains("UID:$selectedUid"))

        val otherSnapshot = household.calendarSnapshot(1, now)
        assertNotNull(otherSnapshot)
        assertEquals(1, otherSnapshot.events().size)
        assertTrue(otherSnapshot.content.contains("DTSTART:20260711T163000Z"))
        assertFalse(otherSnapshot.content.contains("20260711T123000Z"))
        assertFalse(otherSnapshot.content.contains(selected.name))
        assertFalse(otherSnapshot.content.contains("SECRET-TOKEN-123"))
    }

    @Test
    fun localizesEventCopyAndMarksDemoSnapshots() {
        val outage = Outage("localized-id", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val home = place(listOf(outage))
        val summaries = mutableSetOf<String>()
        for (language in Language.entries) {
            val snapshot = state(listOf(home), language = language).calendarSnapshot(0, now)
            assertNotNull(snapshot)
            assertIcsShape(snapshot)
            val event = snapshot.events().single()
            val summary = event.first { it.startsWith("SUMMARY:") }
            val description = event.first { it.startsWith("DESCRIPTION:") }
            val words = Words(language)
            assertEquals("SUMMARY:" + escapeIcsText(words.calendarEventSummary(false)), summary)
            assertEquals(
                "DESCRIPTION:" + escapeIcsText(words.calendarEventDescription(false)),
                description,
            )
            assertTrue(event.contains("DTSTART:20260711T143000Z"))
            assertTrue(event.contains("DTEND:20260711T153000Z"))
            assertFalse(summary.contains(words.sample))
            assertFalse(description.contains(words.sample))
            summaries += summary
        }
        assertEquals(3, summaries.size)
        assertTrue(summaries.any { it.contains("Scheduled power outage") })
        assertTrue(summaries.any { it.contains("خاموشی") })
        assertTrue(summaries.any { it.contains("Planlı elektrik kesintisi") })

        val demoSnapshot =
            state(listOf(home), language = Language.FA, demo = true).calendarSnapshot(0, now)
        assertNotNull(demoSnapshot)
        assertIcsShape(demoSnapshot)
        val demoEvent = demoSnapshot.events().single()
        val demoWords = Words(Language.FA)
        val demoSummary = demoEvent.first { it.startsWith("SUMMARY:") }
        val demoDescription = demoEvent.first { it.startsWith("DESCRIPTION:") }
        assertEquals(
            "SUMMARY:" + escapeIcsText(demoWords.calendarEventSummary(true)),
            demoSummary,
        )
        assertEquals(
            "DESCRIPTION:" + escapeIcsText(demoWords.calendarEventDescription(true)),
            demoDescription,
        )
        assertTrue(demoSummary.contains(demoWords.sample))
        assertTrue(demoDescription.contains(demoWords.sample))

        val simulated = Household(language = Language.EN).simulate(now)
        val simulatedSnapshot = simulated.calendarSnapshot(0, now)
        assertNotNull(simulatedSnapshot)
        val simulatedEvents = simulatedSnapshot.events()
        assertTrue(simulatedEvents.isNotEmpty())
        assertTrue(
            simulatedEvents.all { event ->
                event.any { it.startsWith("SUMMARY:") && it.contains("Sample data") } &&
                    event.any { it.startsWith("DESCRIPTION:") && it.contains("Sample data") }
            },
        )
    }

    @Test
    fun rejectsInvalidStaleOfflineAndEmptySchedules() {
        val future = Outage("future-id", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val fresh = place(listOf(future))
        val household = state(listOf(fresh))
        assertNotNull(household.calendarSnapshot(0, now))
        assertNull(household.calendarSnapshot(-1, now))
        assertNull(household.calendarSnapshot(1, now))
        assertNull(state(listOf(fresh), offline = true).calendarSnapshot(0, now))
        assertNull(
            state(listOf(fresh.copy(issue = FetchIssue.PARTIAL))).calendarSnapshot(0, now),
        )
        for (status in
            listOf(SyncStatus.STALE, SyncStatus.UNKNOWN, SyncStatus.EXPIRED, SyncStatus.REVOKED)) {
            assertNull(
                state(listOf(place(listOf(future), status = status))).calendarSnapshot(0, now),
            )
        }
        assertNull(
            state(listOf(Place(feed = Feed(null, SyncStatus.FRESH)))).calendarSnapshot(0, now),
        )

        // Freshness boundary: checkedAt age must be strictly less than STALE_MS.
        assertNull(
            state(listOf(place(listOf(future), checkedAt = now - STALE_MS)))
                .calendarSnapshot(0, now),
        )
        assertNotNull(
            state(listOf(place(listOf(future), checkedAt = now - STALE_MS + 1)))
                .calendarSnapshot(0, now),
        )

        // Coverage must extend beyond now; only upcoming/live windows remain exportable.
        val until = startOfDay + 20 * hour
        val ending = Outage("until-window", until - hour, until)
        val atUntil = place(listOf(ending), checkedAt = until - hour, until = until)
        assertNotNull(state(listOf(atUntil)).calendarSnapshot(0, until - 1))
        assertNull(state(listOf(atUntil)).calendarSnapshot(0, until))

        assertNull(state(listOf(place(emptyList()))).calendarSnapshot(0, now))
        assertNull(
            state(
                    listOf(
                        place(listOf(Outage("past", startOfDay + 8 * hour, startOfDay + 9 * hour))),
                    ),
                )
                .calendarSnapshot(0, now),
        )
        assertNull(
            state(listOf(place(listOf(Outage("ended-now", startOfDay + 16 * hour, now)))))
                .calendarSnapshot(0, now),
        )
        assertNull(
            state(
                    listOf(
                        place(
                            listOf(future),
                            from = startOfDay + 20 * hour,
                            until = startOfDay + 20 * hour,
                        ),
                    ),
                )
                .calendarSnapshot(0, now),
        )
        assertNull(
            state(
                    listOf(
                        place(
                            listOf(Outage("bad", startOfDay + 18 * hour, startOfDay + 18 * hour)),
                        ),
                    ),
                )
                .calendarSnapshot(0, now),
        )
        assertNull(
            state(
                    listOf(
                        place(
                            listOf(future),
                            from = startOfDay + 19 * hour,
                            until = dayStart(day2),
                        ),
                    ),
                )
                .calendarSnapshot(0, now),
        )
        assertNull(
            state(
                    listOf(
                        place(listOf(future), until = startOfDay + 18 * hour + 30 * 60_000L),
                    ),
                )
                .calendarSnapshot(0, now),
        )
        val extreme = Outage("extreme", Long.MAX_VALUE - hour, Long.MAX_VALUE)
        val extremePlace =
            place(
                listOf(extreme),
                checkedAt = now,
                from = 0L,
                until = Long.MAX_VALUE,
            )
        assertNull(state(listOf(extremePlace)).calendarSnapshot(0, now))
        assertNull(formatIcsUtc(Long.MAX_VALUE))
        assertNull(formatIcsUtc(Long.MIN_VALUE))
    }

    @Test
    fun escapingFoldingAndIcsStructureAreRfc5545Safe() {
        assertEquals(
            "A\\,B\\;C\\\\D\\nE\\nF\\nG\tH",
            escapeIcsText("A,B;C\\D\nE\r\nF\rG\u0000\tH"),
        )
        val longLine = "DESCRIPTION:" + "سلام, دنیا; 😀 ".repeat(12) + "پایان"
        val folded = foldIcsLine(longLine)
        assertTrue(folded.contains("\r\n "))
        assertEquals(longLine, folded.replace("\r\n ", ""))
        val parts = folded.split("\r\n")
        assertTrue(parts.size > 1)
        for ((index, part) in parts.withIndex()) {
            assertTrue(part.encodeToByteArray().size <= ICS_MAX_LINE_OCTETS)
            if (index > 0) assertTrue(part.startsWith(" "))
            assertFalse(part.contains('\uFFFD'))
            assertEquals(part, part.encodeToByteArray().decodeToString())
        }

        val outage = Outage("secret-id", startOfDay + 18 * hour, startOfDay + 19 * hour)
        val snapshot =
            state(listOf(place(listOf(outage))), language = Language.EN).calendarSnapshot(0, now)
        assertNotNull(snapshot)
        assertIcsShape(snapshot)
        assertTrue(snapshot.physicalLines().size > snapshot.logicalLines().size)
        val event = snapshot.events().single()
        val description = event.first { it.startsWith("DESCRIPTION:") }
        assertEquals(
            "DESCRIPTION:" + escapeIcsText(Words(Language.EN).calendarEventDescription(false)),
            description,
        )
        // Production text contains a comma and semicolon that must be escaped in TEXT values.
        assertTrue(description.contains("\\,"), description)
        assertTrue(description.contains("\\;"), description)
        assertFalse(description.contains("snapshot, not"), description)
    }
}
