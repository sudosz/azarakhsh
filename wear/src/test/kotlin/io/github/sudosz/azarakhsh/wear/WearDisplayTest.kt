package io.github.sudosz.azarakhsh.wear

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun roundSafeInsetsKeepAllFourCornersInsideTheBezel() {
        listOf(192f, 200f, 213f, 225f, 227f, 240f).forEach { diameter ->
            val radius = (diameter / 2f).toDouble()
            listOf(1.0f, 1.3f, 1.5f).forEach { fontScale ->
                val insets =
                    wearSafeInsets(
                        widthDp = diameter,
                        heightDp = diameter,
                        isRound = true,
                        fontScale = fontScale,
                    )
                val halfWidth = (diameter / 2f - insets.horizontalDp).toDouble()
                val topOffset = (diameter / 2f - insets.topDp).toDouble()
                val bottomOffset = (diameter / 2f - insets.bottomDp).toDouble()
                assertTrue(
                    "top corner escaped ${diameter}dp @ $fontScale",
                    hypot(halfWidth, topOffset) < radius,
                )
                assertTrue(
                    "bottom corner escaped ${diameter}dp @ $fontScale",
                    hypot(halfWidth, bottomOffset) < radius,
                )
            }
        }
    }

    @Test
    fun safeInsetsAdaptToFontScaleSquareScreensAndInvalidInputs() {
        val smallNormal = wearSafeInsets(192f, 192f, isRound = true, fontScale = 1.0f)
        assertEquals(28.8, smallNormal.horizontalDp.toDouble(), 0.01)
        assertEquals(28.8, smallNormal.topDp.toDouble(), 0.01)
        assertEquals(28.8, smallNormal.bottomDp.toDouble(), 0.01)

        val smallLargeFont = wearSafeInsets(192f, 192f, isRound = true, fontScale = 1.3f)
        assertEquals(32.6, smallLargeFont.topDp.toDouble(), 0.01)
        assertEquals(28.8, smallLargeFont.bottomDp.toDouble(), 0.01)

        val largeNormalFont = wearSafeInsets(227f, 227f, isRound = true, fontScale = 1.3f)
        assertEquals(34.05, largeNormalFont.horizontalDp.toDouble(), 0.01)
        assertEquals(34.05, largeNormalFont.topDp.toDouble(), 0.01)

        val square = wearSafeInsets(192f, 192f, isRound = false, fontScale = 1.0f)
        assertTrue(square.horizontalDp < smallNormal.horizontalDp)
        assertTrue(square.bottomDp < smallNormal.bottomDp)
        assertEquals(26.0, square.topDp.toDouble(), 0.01)

        val invalid = wearSafeInsets(-10f, 0f, isRound = true, fontScale = Float.NaN)
        assertEquals(0.0, invalid.horizontalDp.toDouble(), 0.01)
        assertEquals(0.0, invalid.topDp.toDouble(), 0.01)
        assertEquals(0.0, invalid.bottomDp.toDouble(), 0.01)
    }

    @Test
    fun horizontalActionRowFitsRoundSizesAndFallsBackWhenNarrow() {
        listOf(192f, 227f).forEach { diameter ->
            listOf(1.0f, 1.3f).forEach { fontScale ->
                val insets = wearSafeInsets(diameter, diameter, isRound = true, fontScale)
                val usableWidth = diameter - insets.horizontalDp * 2f
                assertTrue(
                    "pair should fit ${diameter}dp @ $fontScale",
                    shouldUseHorizontalActionRow(usableWidth),
                )
                val sideMargin = (usableWidth - WEAR_ACTION_PAIR_WIDTH_DP) / 2f
                assertTrue(sideMargin >= WEAR_ACTION_GAP_DP)
                val bottomOffset = (diameter / 2f - insets.bottomDp).toDouble()
                val halfPair = (WEAR_ACTION_PAIR_WIDTH_DP / 2f).toDouble()
                assertTrue(hypot(halfPair, bottomOffset) < (diameter / 2f).toDouble())
            }
        }
        assertTrue(shouldUseHorizontalActionRow(WEAR_ACTION_PAIR_WIDTH_DP))
        assertFalse(shouldUseHorizontalActionRow(WEAR_ACTION_PAIR_WIDTH_DP - 0.1f))
        val narrow = wearSafeInsets(150f, 150f, isRound = true, fontScale = 1.0f)
        assertFalse(shouldUseHorizontalActionRow(150f - narrow.horizontalDp * 2f))
        assertFalse(shouldUseHorizontalActionRow(Float.NaN))
        assertFalse(shouldUseHorizontalActionRow(-10f))
        assertFalse(shouldUseHorizontalActionRow(Float.POSITIVE_INFINITY))
    }
}
