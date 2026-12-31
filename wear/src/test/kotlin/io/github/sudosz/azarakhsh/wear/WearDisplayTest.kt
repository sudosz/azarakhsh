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

    @Test
    fun structuredDisplayValidatesStrictlyAndRejectsInvalidCombinations() {
        val now = 1_700_000_000_000L
        val valid =
            WearDisplayPayload.fromPayload(
                version = WEAR_DISPLAY_VERSION,
                language = "FA",
                sample = true,
                homeNumber = 2,
                source = WearDisplaySource.PROVIDER.code,
                status = WearDisplayStatus.OK.code,
                checkedAt = now - 60_000L,
                validUntil = now + 3_600_000L,
                windowStart = now + 1_800_000L,
                windowEnd = now + 5_400_000L,
            )
        assertEquals(2, valid?.homeNumber)
        assertEquals(true, valid?.hasWindow)

        val invalid =
            listOf(
                WearDisplayPayload.fromPayload(2, "EN", false, 0, 1, 2, now, now + 1, now, now + 1),
                WearDisplayPayload.fromPayload(1, "XX", false, 0, 1, 2, now, now + 1, now, now + 1),
                WearDisplayPayload.fromPayload(
                    1,
                    "EN",
                    false,
                    -1,
                    1,
                    2,
                    now,
                    now + 1,
                    now,
                    now + 1,
                ),
                WearDisplayPayload.fromPayload(
                    1,
                    "EN",
                    false,
                    100,
                    1,
                    2,
                    now,
                    now + 1,
                    now,
                    now + 1,
                ),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 9, 2, now, now + 1, now, now + 1),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 1, 9, now, now + 1, now, now + 1),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 1, 2, -1L, 0L, now, now + 1),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 1, 2, now, 0L, now, now),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 1, 2, now, 0L, now, 0L),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 1, 2, now, 0L, 0L, 0L),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 1, 1, now, 0L, now, now + 1),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 0, 1, 0L, 0L, 0L, 0L),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 0, 0, now, 0L, 0L, 0L),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 2, 3, 0L, 0L, 0L, 0L),
                WearDisplayPayload.fromPayload(1, "EN", false, 0, 2, 2, now, 0L, now, now + 1),
            )
        invalid.forEachIndexed { idx, candidate -> assertNull("invalid #$idx", candidate) }
    }

    @Test
    fun glanceModelTracksFreshnessPhasesAndFallsBackWithoutStructuredData() {
        val now = 1_700_000_000_000L
        val minute = 60_000L
        val hour = 60 * minute

        // Old phone (no displayPayload) falls back cleanly to summary text with no countdown.
        val legacy = WatchState(summary = "Home 2 · Soon\nChecked 08:00", timestamp = now)
        assertNull(legacy.glanceModel(now))
        assertFalse(legacy.hasLiveCountdown(now))

        val payload =
            WearDisplayPayload(
                language = WearLanguage.EN,
                sample = false,
                homeNumber = 1,
                source = WearDisplaySource.PROVIDER,
                status = WearDisplayStatus.OK,
                checkedAt = now - 5 * minute,
                validUntil = now + 12 * hour,
                windowStart = now + 90 * minute,
                windowEnd = now + 150 * minute,
            )
        val upcomingState = WatchState("fallback", now, displayPayload = payload)
        val upcoming = upcomingState.glanceModel(now)
        assertEquals(WearFreshness.FRESH, upcoming?.freshness)
        assertEquals(WearOutagePhase.UPCOMING, upcoming?.phase)
        assertEquals(90 * minute, upcoming?.remainingMs)
        assertTrue(upcomingState.hasLiveCountdown(now))

        val near = upcomingState.glanceModel(now + 30 * minute)
        assertEquals(WearOutagePhase.NEAR, near?.phase)
        assertEquals(60 * minute, near?.remainingMs)

        val active = upcomingState.glanceModel(now + 100 * minute)
        assertEquals(WearOutagePhase.ACTIVE, active?.phase)
        assertEquals(50 * minute, active?.remainingMs)

        val ended = upcomingState.glanceModel(now + 150 * minute)
        assertEquals(WearOutagePhase.ENDED, ended?.phase)
        assertEquals(0L, ended?.remainingMs)
        assertFalse(upcomingState.hasLiveCountdown(now + 150 * minute))

        // validUntil expiry marks provider snapshot stale even if checked recently.
        val expiring =
            WatchState(
                "fallback",
                now,
                displayPayload = payload.copy(validUntil = now + 10 * minute),
            )
        assertEquals(WearFreshness.STALE, expiring.glanceModel(now + 10 * minute)?.freshness)

        // Offline status preserves window while clearly flagging offline freshness.
        val offline =
            WatchState(
                "fallback",
                now,
                displayPayload = payload.copy(status = WearDisplayStatus.OFFLINE),
            )
        assertEquals(WearFreshness.OFFLINE, offline.glanceModel(now)?.freshness)
        assertEquals(WearOutagePhase.UPCOMING, offline.glanceModel(now)?.phase)

        // Manual schedule is never marked stale/offline and carries no provider check time.
        val manual =
            WatchState(
                "fallback",
                now - 5 * hour,
                displayPayload =
                    payload.copy(
                        source = WearDisplaySource.MANUAL,
                        checkedAt = 0L,
                        validUntil = 0L,
                    ),
            )
        assertEquals(WearFreshness.MANUAL, manual.glanceModel(now)?.freshness)

        // Stale without window must report NONE rather than falsely claiming EMPTY.
        val staleNoWindow =
            WatchState(
                "fallback",
                now,
                displayPayload =
                    payload.copy(
                        status = WearDisplayStatus.STALE,
                        windowStart = 0L,
                        windowEnd = 0L,
                    ),
            )
        assertEquals(WearFreshness.STALE, staleNoWindow.glanceModel(now)?.freshness)
        assertEquals(WearOutagePhase.NONE, staleNoWindow.glanceModel(now)?.phase)

        // Offline reminder plan remains intact independently of stale display freshness.
        val armedPlan =
            WearReminderPlan(
                enabled = true,
                language = WearLanguage.EN,
                sample = false,
                reminders = listOf(WearReminder(now + 60 * minute, WearReminderKind.SOON)),
            )
        val staleArmed =
            WatchState(
                "fallback",
                now - 4 * hour,
                plan = armedPlan,
                displayPayload = payload,
            )
        assertEquals(WearFreshness.STALE, staleArmed.glanceModel(now)?.freshness)
        assertTrue(staleArmed.plan.enabled)
        assertEquals(1, staleArmed.plan.reminders.size)
    }

    @Test
    fun countdownFormattingAndTileTimelineRespectLocaleAndBounds() {
        val minute = 60_000L
        assertEquals("05:42", formatCountdown(5 * minute + 42_000L, WearLanguage.EN))
        assertEquals("۰۵:۴۲", formatCountdown(5 * minute + 42_000L, WearLanguage.FA))
        assertEquals("1:05:00", formatCountdown(65 * minute, WearLanguage.TR))
        assertEquals("۱ س ۵ د", formatCountdown(65 * minute, WearLanguage.FA, false))
        assertEquals("5 dk", formatCountdown(5 * minute, WearLanguage.TR, false))
        assertEquals("00:01", formatCountdown(200L, WearLanguage.EN))
        assertEquals("00:00", formatCountdown(-100L, WearLanguage.EN))

        val now = 1_700_000_000_000L
        val farPayload =
            WearDisplayPayload(
                language = WearLanguage.EN,
                sample = false,
                homeNumber = 0,
                source = WearDisplaySource.PROVIDER,
                status = WearDisplayStatus.OK,
                checkedAt = now,
                validUntil = now + 24 * 60 * minute,
                windowStart = now + 90 * minute,
                windowEnd = now + 150 * minute,
            )
        val farState = WatchState("s", now, displayPayload = farPayload)
        val farTimeline = buildTileTimeline(farState, now)
        assertEquals(4, farTimeline.size)
        assertEquals(now, farTimeline.first().startMs)
        assertEquals(now + 30 * minute, farTimeline[0].endMs)
        assertEquals(now + 90 * minute, farTimeline[1].endMs)
        assertEquals(now + 150 * minute, farTimeline[2].endMs)
        assertEquals(15 * minute, tileFreshnessIntervalMs(farState, now))
        assertEquals(minute, tileFreshnessIntervalMs(farState, now + 45 * minute))

        val nearState =
            WatchState(
                "s",
                now,
                displayPayload = farPayload.copy(windowStart = now + 45 * minute),
            )
        val nearTimeline = buildTileTimeline(nearState, now)
        assertTrue(nearTimeline.size in 2..WEAR_TILE_MAX_ENTRIES)
        for (i in 0 until nearTimeline.lastIndex) {
            assertEquals(nearTimeline[i].endMs, nearTimeline[i + 1].startMs)
            assertTrue(nearTimeline[i].endMs > nearTimeline[i].startMs)
        }
        assertEquals(60 * minute, tileFreshnessIntervalMs(WatchState(), now))
    }
}
