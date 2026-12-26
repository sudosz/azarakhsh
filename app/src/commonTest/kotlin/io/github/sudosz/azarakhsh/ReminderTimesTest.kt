package io.github.sudosz.azarakhsh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ReminderTimesTest {
    @Test
    fun presetsMapToFixedOffsetsAndDefaultIsBalanced() {
        assertEquals(setOf(15), ReminderPreset.GENTLE.offsets)
        assertEquals(setOf(30, 5), ReminderPreset.BALANCED.offsets)
        assertEquals(setOf(60, 30, 15, 5), ReminderPreset.EARLY.offsets)
        assertNull(ReminderPreset.CUSTOM.offsets)
        assertEquals(setOf(30, 5), Place(Feed()).offsets)
        assertEquals(ReminderPreset.GENTLE, reminderPreset(setOf(15)))
        assertEquals(ReminderPreset.BALANCED, reminderPreset(setOf(5, 30)))
        assertEquals(ReminderPreset.EARLY, reminderPreset(setOf(60, 30, 15, 5)))
        assertEquals(ReminderPreset.CUSTOM, reminderPreset(emptySet()))
        assertEquals(ReminderPreset.CUSTOM, reminderPreset(setOf(60)))
        assertEquals(ReminderPreset.CUSTOM, reminderPreset(setOf(0)))
        assertEquals(ReminderPreset.CUSTOM, reminderPreset(setOf(30, 5, 0)))
    }

    @Test
    fun parsesCustomMinutesIncludingPersianDigitsAndAtStart() {
        assertEquals(0, parseReminderMinutes("0"))
        assertEquals(0, parseReminderMinutes("۰"))
        assertEquals(1, parseReminderMinutes("1"))
        assertEquals(15, parseReminderMinutes("۱۵"))
        assertEquals(7, parseReminderMinutes(" ۰۰۷ "))
        assertEquals(1440, parseReminderMinutes("1440"))
        assertEquals(1440, parseReminderMinutes("۱۴۴۰"))
        assertEquals(1440, parseReminderMinutes("١٤٤٠"))
        for (invalid in
            listOf(
                "",
                " ",
                "-1",
                "-5",
                "+15",
                "abc",
                "15.5",
                "1.5",
                "1 5",
                "1,440",
                "1441",
                "14401",
                " 14401 ",
                "۱۴۴۱",
                "۱۴۴۰۱",
                "١٤٤١",
                "999999999999999999999",
                "۱۵د",
            )) {
            assertNull(parseReminderMinutes(invalid), invalid)
        }
    }

    @Test
    fun addsAndRemovesCustomMinutesWithoutChangingExistingOffsets() {
        val base = setOf(30, 5)
        assertEquals(setOf(30, 5, 15), added(base, "۱۵"))
        assertEquals(setOf(30, 5, 15), added(base, "15"))
        assertEquals(setOf(30, 5, 15, 0), added(setOf(30, 5, 15), "۰"))
        assertEquals(setOf(0), added(emptySet(), "0"))
        assertEquals(setOf(1440), added(emptySet(), "۱۴۴۰"))
        assertEquals(setOf(30, 5), base)
        assertEquals(ReminderTimeAddition.Invalid, addReminderMinutes(base, "1441"))
        assertEquals(ReminderTimeAddition.Invalid, addReminderMinutes(base, "-5"))
        assertEquals(ReminderTimeAddition.Invalid, addReminderMinutes(base, "1.5"))
        assertEquals(ReminderTimeAddition.Invalid, addReminderMinutes(base, "14401"))
        assertEquals(ReminderTimeAddition.Invalid, addReminderMinutes(base, ""))
        assertEquals(setOf(30, 15), removeReminderMinutes(setOf(30, 5, 15), 5))
        assertEquals(setOf(30, 5, 15), removeReminderMinutes(setOf(30, 5, 15), 1440))
        assertEquals(emptySet(), removeReminderMinutes(setOf(0), 0))
    }

    @Test
    fun customAdditionsCapAtEightDistinctTimesButKeepLegacySetsAndRemoval() {
        var offsets = emptySet<Int>()
        for (minutes in 1..7) {
            offsets = added(offsets, minutes.toString())
        }
        assertEquals(7, offsets.size)
        offsets = added(offsets, "۸")
        assertEquals((1..8).toSet(), offsets)
        assertEquals(
            ReminderTimeAddition.LimitReached,
            addReminderMinutes(offsets, "9"),
        )
        assertEquals(
            ReminderTimeAddition.LimitReached,
            addReminderMinutes(offsets, "۰"),
        )
        assertEquals(
            ReminderTimeAddition.Added(offsets),
            addReminderMinutes(offsets, "8"),
        )
        val seven = removeReminderMinutes(offsets, 8)
        assertEquals((1..7).toSet(), seven)
        assertEquals((1..7).toSet() + 0, added(seven, "0"))
        assertEquals((1..7).toSet() + 9, added(seven, "9"))

        val legacy = (1..10).toSet()
        assertEquals(ReminderTimeAddition.Added(legacy), addReminderMinutes(legacy, "10"))
        assertEquals(
            ReminderTimeAddition.LimitReached,
            addReminderMinutes(legacy, "11"),
        )
        assertEquals(legacy - 1, removeReminderMinutes(legacy, 1))
        val stored =
            Json.decodeFromString<Household>(
                Json.encodeToString(Household(places = listOf(Place(Feed(), offsets = legacy)))),
            )
        assertEquals(legacy, stored.places.single().offsets)
    }

    @Test
    fun householdPresetChangeTouchesOnlyOneHomeAndKeepsOffsetsInStorage() {
        val schedule =
            Schedule(
                1,
                NOW,
                NOW - DAY,
                NOW + 7 * DAY,
                listOf(Outage("o", NOW + 2 * HOUR, NOW + 3 * HOUR)),
            )
        val first =
            Place(
                Feed(schedule, SyncStatus.FRESH),
                offsets = setOf(30, 5),
                account = Account("t1", BILL_A),
                lastBackgroundSync = 7L,
                name = "Villa",
            )
        val second =
            Place(
                Feed(schedule, SyncStatus.FRESH),
                offsets = emptySet(),
                account = Account("t2", BILL_B),
                lastBackgroundSync = 8L,
                name = "Shop",
            )
        val state = Household(language = Language.EN, places = listOf(first, second), notify = true)

        val updated = state.withReminderOffsets(1, assertNotNull(ReminderPreset.EARLY.offsets))
        assertEquals(setOf(30, 5), updated.places[0].offsets)
        assertEquals(setOf(60, 30, 15, 5), updated.places[1].offsets)
        assertEquals("Villa", updated.places[0].name)
        assertEquals(7L, updated.places[0].lastBackgroundSync)
        assertEquals("t2", updated.places[1].account?.token)
        assertEquals(8L, updated.places[1].lastBackgroundSync)
        assertTrue(updated.notify)
        assertEquals(Language.EN, updated.language)

        val cleared = updated.withReminderOffsets(0, emptySet())
        assertEquals(emptySet(), cleared.places[0].offsets)
        assertEquals(setOf(60, 30, 15, 5), cleared.places[1].offsets)
        val restored = Json.decodeFromString<Household>(Json.encodeToString(cleared))
        assertEquals(emptySet(), restored.places[0].offsets)
        assertEquals(setOf(60, 30, 15, 5), restored.places[1].offsets)
        assertEquals("Villa", restored.places[0].name)
        assertEquals(7L, restored.places[0].lastBackgroundSync)

        assertEquals(updated, updated.withReminderOffsets(9, setOf(15)))
        assertEquals(state, state.withReminderOffsets(-1, setOf(15)))
        val legacy = Json.decodeFromString<Household>("""{"places":[{"feed":{}}]}""")
        assertEquals(setOf(30, 5), legacy.places.single().offsets)
        val legacyCustom =
            Json.decodeFromString<Household>("""{"places":[{"feed":{},"offsets":[60]}]}""")
        assertEquals(setOf(60), legacyCustom.places.single().offsets)
        assertEquals(ReminderPreset.CUSTOM, reminderPreset(legacyCustom.places.single().offsets))
        val atStart =
            Json.decodeFromString<Household>(
                Json.encodeToString(state.withReminderOffsets(0, setOf(0))),
            )
        assertEquals(setOf(0), atStart.places[0].offsets)
    }

    @Test
    fun actualAlertsReflectPerHomePresetsEmptySelectionAndAtStartZero() {
        val outage = Outage("o", NOW + 2 * HOUR, NOW + 3 * HOUR)
        val schedule = Schedule(1, NOW, NOW - DAY, NOW + 7 * DAY, listOf(outage))
        val gentle = Place(Feed(schedule, SyncStatus.FRESH), offsets = setOf(15), name = "Gentle")
        val balanced =
            Place(Feed(schedule, SyncStatus.FRESH), offsets = setOf(30, 5), name = "Balanced")
        val silent = Place(Feed(schedule, SyncStatus.FRESH), offsets = emptySet(), name = "Silent")
        val atStart =
            Place(
                Feed(schedule, SyncStatus.FRESH),
                offsets = added(emptySet(), "۰"),
                name = "AtStart",
            )
        val state =
            Household(
                language = Language.EN,
                places = listOf(gentle, balanced, silent, atStart),
                notify = true,
            )

        val alerts = state.alerts(NOW)
        assertEquals(4, alerts.size)
        assertEquals(
            listOf(
                outage.start - 30 * MINUTE,
                outage.start - 15 * MINUTE,
                outage.start - 5 * MINUTE,
                outage.start,
            ),
            alerts.map { it.at },
        )
        assertEquals(
            listOf(
                "1-${outage.id}:${outage.start}:${outage.end}:30",
                "0-${outage.id}:${outage.start}:${outage.end}:15",
                "1-${outage.id}:${outage.start}:${outage.end}:5",
                "3-${outage.id}:${outage.start}:${outage.end}:0",
            ),
            alerts.map { it.id },
        )
        assertTrue(alerts[0].title.endsWith(" · Balanced"))
        assertTrue(alerts[1].title.endsWith(" · Gentle"))
        assertTrue(alerts[2].title.endsWith(" · Balanced"))
        assertTrue(alerts[3].title.endsWith(" · AtStart"))

        val withoutBalanced = state.withReminderOffsets(1, emptySet()).alerts(NOW)
        assertEquals(2, withoutBalanced.size)
        assertTrue(withoutBalanced.none { it.title.endsWith(" · Balanced") })
        assertTrue(withoutBalanced.any { it.at == outage.start - 15 * MINUTE })
        assertTrue(withoutBalanced.any { it.at == outage.start })
    }

    @Test
    fun timingLabelsAreLocalizedForAllLanguages() {
        val languages = Language.entries
        assertEquals(
            3,
            languages.map { Words(it).reminderPresetName(ReminderPreset.GENTLE) }.toSet().size,
        )
        assertEquals(
            3,
            languages.map { Words(it).reminderPresetName(ReminderPreset.BALANCED) }.toSet().size,
        )
        assertEquals(
            3,
            languages.map { Words(it).reminderPresetName(ReminderPreset.EARLY) }.toSet().size,
        )
        assertEquals(
            3,
            languages.map { Words(it).reminderPresetName(ReminderPreset.CUSTOM) }.toSet().size,
        )
        assertEquals(3, languages.map { Words(it).reminderLimit }.toSet().size)
        for (language in languages) {
            val words = Words(language)
            assertEquals(words.reminderAtStart, words.reminderTimeLabel(0))
            assertEquals(words.reminderTimesEmpty, words.reminderSummary(emptySet()))
            assertTrue(words.reminderPresetName(ReminderPreset.GENTLE).isNotBlank())
            assertTrue(words.reminderPresetDetail(ReminderPreset.BALANCED).isNotBlank())
            assertTrue(words.reminderInvalid.isNotBlank())
            assertTrue(words.reminderAdd.isNotBlank())
            assertTrue(words.reminderLimit.contains(words.num(MAX_REMINDER_TIMES)))
            assertTrue(words.reminderCustomHint.contains(words.num(MAX_REMINDER_TIMES)))
        }
        val fa = Words(Language.FA)
        assertEquals("۱۵ دقیقه قبل", fa.reminderTimeLabel(15))
        assertEquals("۳۰+۵", fa.reminderPresetDetail(ReminderPreset.BALANCED))
        assertEquals("۶۰+۳۰+۱۵+۵", fa.reminderPresetDetail(ReminderPreset.EARLY))
        assertEquals("30 min before", Words(Language.EN).reminderTimeLabel(30))
        assertEquals("5 dk önce", Words(Language.TR).reminderTimeLabel(5))
        assertEquals(
            fa.reminderTimeLabel(30) + " · " + fa.reminderTimeLabel(5),
            fa.reminderSummary(setOf(5, 30)),
        )
    }

    private fun added(offsets: Set<Int>, raw: String): Set<Int> =
        assertIs<ReminderTimeAddition.Added>(addReminderMinutes(offsets, raw)).offsets

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val NOW = 1_800_000_000_000L
        const val BILL_A = "1111111111111"
        const val BILL_B = "2222222222222"
    }
}
