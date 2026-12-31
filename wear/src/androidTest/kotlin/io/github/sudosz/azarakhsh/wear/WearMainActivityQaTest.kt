package io.github.sudosz.azarakhsh.wear

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented QA against the real [MainActivity] and [WearScreen] using synthetic zero-data
 * fixtures seeded into [WearReminderStore] inside the tested process. Does not imply real pairing.
 */
@RunWith(AndroidJUnit4::class)
class WearMainActivityQaTest {
    @get:Rule val composeRule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext: Context
        get() = instrumentation.targetContext

    private lateinit var snapshot: WearQaEnvironment.DisplaySnapshot
    private val countdownRegex = Regex("""^[0-9۰-۹]+:[0-9۰-۹]{2}(?::[0-9۰-۹]{2})?$""")

    @Before
    fun setUp() {
        snapshot = WearQaEnvironment.snapshot(instrumentation, targetContext.packageName)
        WearQaEnvironment.grantPostNotifications(instrumentation, targetContext.packageName)
    }

    @After
    fun tearDown() {
        WearReminderStore.setConsent(targetContext, false)
        WearQaEnvironment.restore(instrumentation, targetContext.packageName, snapshot)
    }

    @Test
    fun emptyDataLayerDoesNotOverrideSampleAndCountdownTicksLive() {
        WearQaEnvironment.applyRoundViewport(
            instrumentation,
            targetContext,
            diameterDp = 192,
            fontScale = 1.0f,
        )
        val localeSet =
            WearQaEnvironment.setAppLocale(
                instrumentation,
                targetContext.packageName,
                WearLanguage.EN,
            )
        val (enContext, _) =
            WearQaEnvironment.localizedConfigContext(targetContext, WearLanguage.EN, 1.0f, 192)
        val now = System.currentTimeMillis()
        val state =
            WearQaFixtures.stateFor(
                targetContext,
                WearQaFixtures.Scenario.UPCOMING,
                WearLanguage.EN,
                now,
            )
        WearReminderStore.setConsent(targetContext, true)
        assertTrue(WearReminderStore.applyState(targetContext, state, now, notifyTile = false))

        // Verify the real WearData callback only fires for non-null items (empty layer stays put).
        val client = runCatching { Wearable.getDataClient(targetContext) }.getOrNull()
        if (client != null) {
            val resultLatch = CountDownLatch(1)
            val received = AtomicReference<WatchState?>(null)
            val authoritative = AtomicBoolean(false)
            WearData.loadResult(client) { loaded, isAuthoritative ->
                received.set(loaded)
                authoritative.set(isAuthoritative)
                resultLatch.countDown()
            }
            val answered = resultLatch.await(5, TimeUnit.SECONDS)
            if (answered && received.get() == null) {
                val nonNullCallbackCalled = AtomicBoolean(false)
                WearData.load(client) { nonNullCallbackCalled.set(true) }
                SystemClock.sleep(500)
                assertFalse(
                    "WearData.load must not invoke callback on empty Data Layer",
                    nonNullCallbackCalled.get(),
                )
            }
            Log.i(
                TAG,
                "WearData unpaired: answered=$answered authoritative=${authoritative.get()} " +
                    "hasItem=${received.get() != null} (synthetic fixture, no pairing claimed)",
            )
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            SystemClock.sleep(700)
            val expectedBadge =
                if (localeSet) {
                    enContext.getString(R.string.wear_sample_badge)
                } else {
                    targetContext.getString(R.string.wear_sample_badge)
                }
            composeRule.onNodeWithText(expectedBadge, substring = true).assertIsDisplayed()
            val firstCountdown = currentCountdownText()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                val next = runCatching { currentCountdownText() }.getOrNull()
                next != null && next != firstCountdown
            }
            assertNotEquals(firstCountdown, currentCountdownText())
            WearQaEnvironment.captureScreenshot(
                instrumentation,
                targetContext,
                "main_en_192_100_upcoming.png",
            )
        }
    }

    @Test
    fun realMainActivityControlsAndAlertsRowWorkOnEn192dp() {
        WearQaEnvironment.applyRoundViewport(
            instrumentation,
            targetContext,
            diameterDp = 192,
            fontScale = 1.0f,
        )
        val localeSet =
            WearQaEnvironment.setAppLocale(
                instrumentation,
                targetContext.packageName,
                WearLanguage.EN,
            )
        val stringsContext =
            if (localeSet) {
                WearQaEnvironment.localizedConfigContext(targetContext, WearLanguage.EN, 1.0f, 192)
                    .first
            } else {
                targetContext
            }
        val now = System.currentTimeMillis()
        val state =
            WearQaFixtures.stateFor(
                targetContext,
                WearQaFixtures.Scenario.UPCOMING,
                WearLanguage.EN,
                now,
            )
        WearReminderStore.setConsent(targetContext, true)
        assertTrue(WearReminderStore.applyState(targetContext, state, now, notifyTile = false))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val remindersLabel = stringsContext.getString(R.string.wear_open_reminders)
            val alertsLabel = stringsContext.getString(R.string.wear_alerts_short)
            val helpLabel = stringsContext.getString(R.string.wear_reminders_help)
            val helpNote = stringsContext.getString(R.string.wear_reminders_note)

            composeRule
                .onNodeWithContentDescription(remindersLabel)
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()

            assertHorizontalAlertsRow(alertsLabel, helpLabel, isRtl = false)
            WearQaEnvironment.captureScreenshot(
                instrumentation,
                targetContext,
                "main_en_192_100_alerts.png",
            )

            // Exercise the real ToggleButton callback in MainActivity.
            val alertsNode = composeRule.onNodeWithContentDescription(alertsLabel)
            alertsNode.assertIsOn().performClick()
            composeRule.waitForIdle()
            assertFalse(WearReminderStore.consent(targetContext))
            alertsNode.assertIsOff().performClick()
            composeRule.waitForIdle()
            assertTrue(WearReminderStore.consent(targetContext))
            alertsNode.assertIsOn()

            // Navigate to Help and exercise MainActivity's BackHandler chain.
            composeRule
                .onNodeWithContentDescription(helpLabel)
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            composeRule
                .onNodeWithText(helpNote, substring = true)
                .performScrollTo()
                .assertIsDisplayed()

            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            composeRule
                .onNodeWithContentDescription(alertsLabel)
                .performScrollTo()
                .assertIsDisplayed()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            composeRule
                .onNodeWithContentDescription(remindersLabel)
                .performScrollTo()
                .assertIsDisplayed()
        }
    }

    @Test
    fun realMainActivityPersian130Percent192dpStaleAndAlerts() {
        assumeTrue(
            "Per-app locale requires API 33+",
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
        )
        WearQaEnvironment.applyRoundViewport(
            instrumentation,
            targetContext,
            diameterDp = 192,
            fontScale = 1.3f,
        )
        assertTrue(
            WearQaEnvironment.setAppLocale(
                instrumentation,
                targetContext.packageName,
                WearLanguage.FA,
            ),
        )
        val (faContext, _) =
            WearQaEnvironment.localizedConfigContext(targetContext, WearLanguage.FA, 1.3f, 192)
        val now = System.currentTimeMillis()
        val state =
            WearQaFixtures.stateFor(
                targetContext,
                WearQaFixtures.Scenario.STALE,
                WearLanguage.FA,
                now,
            )
        WearReminderStore.setConsent(targetContext, true)
        assertTrue(WearReminderStore.applyState(targetContext, state, now, notifyTile = false))

        ActivityScenario.launch(MainActivity::class.java).use {
            val countdown = currentCountdownText()
            assertTrue(
                "Expected Persian digits in countdown: $countdown",
                countdown.any { it in '۰'..'۹' },
            )
            val remindersLabel = faContext.getString(R.string.wear_open_reminders)
            val alertsLabel = faContext.getString(R.string.wear_alerts_short)
            val helpLabel = faContext.getString(R.string.wear_reminders_help)
            WearQaEnvironment.captureScreenshot(
                instrumentation,
                targetContext,
                "main_fa_192_130_stale.png",
            )

            composeRule
                .onNodeWithContentDescription(remindersLabel)
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()

            assertHorizontalAlertsRow(alertsLabel, helpLabel, isRtl = true)
            WearQaEnvironment.captureScreenshot(
                instrumentation,
                targetContext,
                "main_fa_192_130_alerts.png",
            )
        }
    }

    @Test
    fun realMainActivityLargeRound227dpIfSupported() {
        assumeTrue(
            "Per-app locale requires API 33+",
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
        )
        WearQaEnvironment.applyRoundViewport(
            instrumentation,
            targetContext,
            diameterDp = 227,
            fontScale = 1.3f,
        )
        assertTrue(
            WearQaEnvironment.setAppLocale(
                instrumentation,
                targetContext.packageName,
                WearLanguage.TR,
            ),
        )
        val (trContext, _) =
            WearQaEnvironment.localizedConfigContext(targetContext, WearLanguage.TR, 1.3f, 227)
        val now = System.currentTimeMillis()
        val state =
            WearQaFixtures.stateFor(
                targetContext,
                WearQaFixtures.Scenario.NEAR,
                WearLanguage.TR,
                now,
            )
        WearReminderStore.setConsent(targetContext, true)
        assertTrue(WearReminderStore.applyState(targetContext, state, now, notifyTile = false))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var rootWidthDp = 0f
            scenario.onActivity { activity ->
                val metrics = activity.resources.displayMetrics
                rootWidthDp = metrics.widthPixels / metrics.density
            }
            assumeTrue(
                "Emulator display did not resize to 227dp (got ${rootWidthDp}dp)",
                rootWidthDp >= 225f,
            )
            currentCountdownText()
            WearQaEnvironment.captureScreenshot(
                instrumentation,
                targetContext,
                "main_tr_227_130_near.png",
            )

            val remindersLabel = trContext.getString(R.string.wear_open_reminders)
            val alertsLabel = trContext.getString(R.string.wear_alerts_short)
            val helpLabel = trContext.getString(R.string.wear_reminders_help)
            composeRule
                .onNodeWithContentDescription(remindersLabel)
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()

            assertHorizontalAlertsRow(alertsLabel, helpLabel, isRtl = false)
            WearQaEnvironment.captureScreenshot(
                instrumentation,
                targetContext,
                "main_tr_227_130_alerts.png",
            )
        }
    }

    @Test
    fun wearScreenMatrixCoversLocalesFontScalesViewportsAndStates() {
        val now = System.currentTimeMillis()
        val sizes = listOf(192, 227)
        val scales = listOf(1.0f, 1.3f)
        val scenarios = WearQaFixtures.Scenario.entries

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (language in WearLanguage.entries) {
                for (fontScale in scales) {
                    for (diameterDp in sizes) {
                        val (localizedContext, config) =
                            WearQaEnvironment.localizedConfigContext(
                                targetContext,
                                language,
                                fontScale,
                                diameterDp,
                            )
                        val layoutDirection = WearQaFixtures.layoutDirectionFor(language)
                        val isRtl = language == WearLanguage.FA
                        val alertsLabel = localizedContext.getString(R.string.wear_alerts_short)
                        val helpLabel = localizedContext.getString(R.string.wear_reminders_help)

                        for (sampleScenario in scenarios) {
                            val state =
                                WearQaFixtures.stateFor(
                                    targetContext,
                                    sampleScenario,
                                    language,
                                    now,
                                )
                            renderWearScreen(
                                scenario = scenario,
                                localizedContext = localizedContext,
                                config = config,
                                layoutDirection = layoutDirection,
                                fontScale = fontScale,
                                diameterDp = diameterDp,
                                state = state,
                                now = now,
                                page = WearPage.GLANCE,
                            )
                            verifyScenarioContent(localizedContext, sampleScenario, language)
                            val capture =
                                shouldCaptureGlanceScreenshot(
                                    language,
                                    fontScale,
                                    diameterDp,
                                    sampleScenario,
                                )
                            if (capture) {
                                val pct = (fontScale * 100).toInt()
                                val langTag = language.code.lowercase()
                                val scenarioTag = sampleScenario.name.lowercase()
                                WearQaEnvironment.captureScreenshot(
                                    instrumentation,
                                    targetContext,
                                    "screen_${langTag}_${diameterDp}_${pct}_${scenarioTag}.png",
                                )
                            }
                        }

                        // Verify horizontal Alerts + Help row for every locale/font/viewport tuple.
                        val alertsState =
                            WearQaFixtures.stateFor(
                                targetContext,
                                WearQaFixtures.Scenario.OFFLINE,
                                language,
                                now,
                            )
                        renderWearScreen(
                            scenario = scenario,
                            localizedContext = localizedContext,
                            config = config,
                            layoutDirection = layoutDirection,
                            fontScale = fontScale,
                            diameterDp = diameterDp,
                            state = alertsState,
                            now = now,
                            page = WearPage.REMINDERS,
                        )
                        assertHorizontalAlertsRow(alertsLabel, helpLabel, isRtl = isRtl)
                        if (diameterDp == 192 && fontScale == 1.3f && language != WearLanguage.FA) {
                            WearQaEnvironment.captureScreenshot(
                                instrumentation,
                                targetContext,
                                "screen_${language.code.lowercase()}_192_130_alerts.png",
                            )
                        }
                    }
                }
            }
        }
    }

    private fun renderWearScreen(
        scenario: ActivityScenario<MainActivity>,
        localizedContext: Context,
        config: Configuration,
        layoutDirection: LayoutDirection,
        fontScale: Float,
        diameterDp: Int,
        state: WatchState,
        now: Long,
        page: WearPage,
    ) {
        scenario.onActivity { activity ->
            val baseDensity = activity.resources.displayMetrics.density
            activity.setContent {
                CompositionLocalProvider(
                    LocalContext provides localizedContext,
                    LocalConfiguration provides config,
                    LocalDensity provides Density(density = baseDensity, fontScale = fontScale),
                    LocalLayoutDirection provides layoutDirection,
                ) {
                    Box(
                        modifier = Modifier.requiredSize(diameterDp.dp).background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        WearScreen(
                            state = state,
                            now = now,
                            consent = true,
                            notificationsAllowed = true,
                            onToggle = {},
                            page = page,
                            onNavigate = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun verifyScenarioContent(
        localizedContext: Context,
        scenario: WearQaFixtures.Scenario,
        language: WearLanguage,
    ) {
        when (scenario) {
            WearQaFixtures.Scenario.UPCOMING,
            WearQaFixtures.Scenario.NEAR -> {
                val countdown = currentCountdownText()
                if (language == WearLanguage.FA) {
                    assertTrue(
                        "Expected Persian digits: $countdown",
                        countdown.any { it in '۰'..'۹' },
                    )
                }
            }
            WearQaFixtures.Scenario.ACTIVE -> {
                composeRule
                    .onNodeWithText(localizedContext.getString(R.string.wear_phase_active))
                    .performScrollTo()
                    .assertIsDisplayed()
            }
            WearQaFixtures.Scenario.STALE -> {
                val prefix =
                    localizedContext
                        .getString(R.string.wear_status_stale, "")
                        .substringBefore(" ·")
                        .trim()
                composeRule
                    .onNodeWithText(prefix, substring = true)
                    .performScrollTo()
                    .assertIsDisplayed()
            }
            WearQaFixtures.Scenario.OFFLINE -> {
                val prefix =
                    localizedContext
                        .getString(R.string.wear_status_offline_short)
                        .substringBefore(" ·")
                        .trim()
                composeRule
                    .onNodeWithText(prefix, substring = true)
                    .performScrollTo()
                    .assertIsDisplayed()
            }
            WearQaFixtures.Scenario.MANUAL -> {
                composeRule
                    .onNodeWithText(localizedContext.getString(R.string.wear_manual_badge))
                    .performScrollTo()
                    .assertIsDisplayed()
            }
            WearQaFixtures.Scenario.EMPTY -> {
                composeRule
                    .onNodeWithText(localizedContext.getString(R.string.wear_phase_empty))
                    .performScrollTo()
                    .assertIsDisplayed()
            }
            WearQaFixtures.Scenario.NONE -> {
                composeRule
                    .onNodeWithText(localizedContext.getString(R.string.wear_phase_none))
                    .performScrollTo()
                    .assertIsDisplayed()
            }
            WearQaFixtures.Scenario.ENDED -> {
                composeRule
                    .onNodeWithText(localizedContext.getString(R.string.wear_phase_ended))
                    .performScrollTo()
                    .assertIsDisplayed()
            }
        }
    }

    private fun shouldCaptureGlanceScreenshot(
        language: WearLanguage,
        fontScale: Float,
        diameterDp: Int,
        scenario: WearQaFixtures.Scenario,
    ): Boolean =
        diameterDp == 192 &&
            ((language == WearLanguage.FA &&
                fontScale == 1.3f &&
                scenario in
                    setOf(
                        WearQaFixtures.Scenario.NEAR,
                        WearQaFixtures.Scenario.OFFLINE,
                        WearQaFixtures.Scenario.STALE,
                    )) ||
                (language == WearLanguage.TR &&
                    fontScale == 1.3f &&
                    scenario == WearQaFixtures.Scenario.OFFLINE) ||
                (language == WearLanguage.EN &&
                    fontScale == 1.3f &&
                    scenario == WearQaFixtures.Scenario.STALE))

    private fun assertHorizontalAlertsRow(alertsLabel: String, helpLabel: String, isRtl: Boolean) {
        val alertsBounds =
            composeRule
                .onNodeWithContentDescription(alertsLabel)
                .performScrollTo()
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        val helpBounds =
            composeRule
                .onNodeWithContentDescription(helpLabel)
                .performScrollTo()
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        val rootBounds = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        val density = targetContext.resources.displayMetrics.density
        val yTolerancePx = 4f * density

        assertTrue(
            "Alerts and Help must share a horizontal row: alerts=$alertsBounds help=$helpBounds",
            abs(alertsBounds.center.y - helpBounds.center.y) <= yTolerancePx,
        )
        if (isRtl) {
            assertTrue(
                "In RTL, Help should appear left of Alerts: alerts=$alertsBounds help=$helpBounds",
                helpBounds.right <= alertsBounds.left + 1f,
            )
        } else {
            assertTrue(
                "In LTR, Alerts should appear left of Help: alerts=$alertsBounds help=$helpBounds",
                alertsBounds.right <= helpBounds.left + 1f,
            )
        }
        assertTrue(
            "Alerts clipped horizontally: alerts=$alertsBounds root=$rootBounds",
            alertsBounds.left >= rootBounds.left - 1f &&
                alertsBounds.right <= rootBounds.right + 1f,
        )
        assertTrue(
            "Help clipped horizontally: help=$helpBounds root=$rootBounds",
            helpBounds.left >= rootBounds.left - 1f && helpBounds.right <= rootBounds.right + 1f,
        )
    }

    private fun currentCountdownText(): String {
        val matcher =
            SemanticsMatcher("countdown text") { node ->
                val text =
                    node.config
                        .getOrNull(SemanticsProperties.Text)
                        ?.joinToString("") { it.text }
                        ?.trim()
                        .orEmpty()
                countdownRegex.matches(text)
            } and hasAnyAncestor(hasScrollAction())
        return composeRule
            .onNode(matcher)
            .performScrollTo()
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Text)
            ?.joinToString("") { it.text }
            .orEmpty()
    }

    companion object {
        private const val TAG = "WearQaMain"
    }
}
