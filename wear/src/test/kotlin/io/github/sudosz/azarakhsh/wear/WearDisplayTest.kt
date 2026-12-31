package io.github.sudosz.azarakhsh.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WearDisplayTest {
    @Test
    fun missingAndClearedStatesDoNotInventContent() {
        assertNull(WatchState().display())
        assertNull(WatchState(summary = "", timestamp = 1).display())
        assertNull(WatchState(summary = "stale", timestamp = 0).display())
    }

    @Test
    fun localizedSummaryRemainsExactWithoutParsingAnOutageTime() {
        val examples =
            listOf(
                "Sample data · Home 2 · 1 Jan 2027 00:13 – 02:13\nChecked 07:40",
                "داده نمونه · خانه ۲ · ۱۲ دی ۱۴۰۵، ۰۰:۱۳ تا ۰۲:۱۳\nبررسی شد ۰۷:۴۰",
                "Örnek veri · Ev 2 · 1 Oca 2027 00:13 – 02:13\nKontrol edildi 07:40",
            )
        examples.forEach { summary ->
            val result = WatchState(summary = summary, timestamp = 1).display()
            assertEquals(summary.substringBefore('\n'), result?.headline)
            assertEquals(summary.substringAfter('\n'), result?.detail)
        }
    }

    @Test
    fun singleAndMultilineStatesPreserveAllNonblankInformation() {
        assertEquals(WearDisplay("No schedule", null), WatchState("No schedule", 1).display())
        assertEquals(
            WearDisplay("Schedule", "Checked\nOffline"),
            WatchState("\nSchedule\n\nChecked\nOffline", 1).display(),
        )
    }

    @Test
    fun backNavigationRemainsWithinWearSettingsAndGlance() {
        assertEquals(WearPage.GLANCE, WearPage.GLANCE.back())
        assertEquals(WearPage.GLANCE, WearPage.REMINDERS.back())
        assertEquals(WearPage.REMINDERS, WearPage.HELP.back())
    }
}
