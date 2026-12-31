package io.github.sudosz.azarakhsh.wear

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.manager.TileUiClient
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies the real [AzarakhshTileService] from the same in-process [WearReminderStore] cache and
 * renders it with the official [TileUiClient] renderer. Does not claim system tile-carousel
 * placement verification or real phone pairing.
 */
@RunWith(AndroidJUnit4::class)
class AzarakhshTileServiceQaTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext: Context
        get() = instrumentation.targetContext

    private lateinit var snapshot: WearQaEnvironment.DisplaySnapshot

    @Before
    fun setUp() {
        snapshot = WearQaEnvironment.snapshot(instrumentation, targetContext.packageName)
    }

    @After
    fun tearDown() {
        WearReminderStore.setConsent(targetContext, false)
        WearQaEnvironment.restore(instrumentation, targetContext.packageName, snapshot)
    }

    @Test
    fun tileServiceBuildsValidTimelinesAndResourcesFromTestCache() {
        val service = instantiateAttachedTileService()
        val now = System.currentTimeMillis()
        val scenarios = WearQaFixtures.Scenario.entries

        for (diameterDp in listOf(192, 227)) {
            for (fontScale in listOf(1.0f, 1.3f)) {
                val device =
                    DeviceParametersBuilders.DeviceParameters.Builder()
                        .setDevicePlatform(DeviceParametersBuilders.DEVICE_PLATFORM_WEAR_OS)
                        .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
                        .setScreenDensity(2.0f)
                        .setScreenWidthDp(diameterDp)
                        .setScreenHeightDp(diameterDp)
                        .setFontScale(fontScale)
                        .build()

                val resourcesRequest =
                    RequestBuilders.ResourcesRequest.Builder()
                        .setVersion("1")
                        .setDeviceConfiguration(device)
                        .build()
                val resources = invokeTileResourcesRequest(service, resourcesRequest)
                assertEquals("1", resources.version)
                assertTrue(resources.idToImageMapping.containsKey("brand_mark"))

                for (scenario in scenarios) {
                    val state =
                        WearQaFixtures.stateFor(targetContext, scenario, WearLanguage.EN, now)
                    assertTrue(
                        WearReminderStore.applyState(targetContext, state, now, notifyTile = false),
                    )
                    val tileRequest =
                        RequestBuilders.TileRequest.Builder()
                            .setDeviceConfiguration(device)
                            .build()
                    val tile = invokeTileRequest(service, tileRequest)
                    assertEquals("1", tile.resourcesVersion)
                    assertEquals(
                        tileFreshnessIntervalMs(state, now),
                        tile.freshnessIntervalMillis,
                    )

                    val entries = tile.tileTimeline?.timelineEntries.orEmpty()
                    assertTrue(
                        "Tile timeline out of bounds for $scenario: ${entries.size}",
                        entries.size in 1..WEAR_TILE_MAX_ENTRIES,
                    )
                    for (index in 0 until entries.lastIndex) {
                        val currentEnd = entries[index].validity?.endMillis ?: 0L
                        val nextStart = entries[index + 1].validity?.startMillis ?: 0L
                        assertEquals(currentEnd, nextStart)
                    }

                    val root = entries.first().layout?.root
                    assertNotNull("Missing tile root for $scenario", root)
                    val launch = (root as? LayoutElementBuilders.Box)?.modifiers?.clickable?.onClick
                    val activity = (launch as? ActionBuilders.LaunchAction)?.androidActivity
                    assertEquals(targetContext.packageName, activity?.packageName)
                    assertEquals(MainActivity::class.java.name, activity?.className)

                    val texts = collectTexts(root)
                    assertTrue("Tile rendered no text for $scenario", texts.isNotEmpty())
                    val expectedSnippet = expectedTileText(scenario)
                    assertTrue(
                        "Expected '$expectedSnippet' in tile texts $texts for $scenario",
                        texts.any { it.contains(expectedSnippet) },
                    )
                }
            }
        }
    }

    @Test
    fun tileUiClientRendersRealTileServiceOnEn192dp() {
        WearQaEnvironment.applyRoundViewport(
            instrumentation,
            targetContext,
            diameterDp = 192,
            fontScale = 1.0f,
        )
        WearQaEnvironment.setAppLocale(instrumentation, targetContext.packageName, WearLanguage.EN)
        val now = System.currentTimeMillis()
        val state =
            WearQaFixtures.stateFor(
                targetContext,
                WearQaFixtures.Scenario.UPCOMING,
                WearLanguage.EN,
                now,
            )
        assertTrue(WearReminderStore.applyState(targetContext, state, now, notifyTile = false))
        renderWithTileUiClient(diameterDp = 192, screenshotName = "tile_en_192_100_upcoming.png")
    }

    @Test
    fun tileUiClientRendersRealTileServiceOnFa130Percent192dp() {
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
        val now = System.currentTimeMillis()
        val state =
            WearQaFixtures.stateFor(
                targetContext,
                WearQaFixtures.Scenario.STALE,
                WearLanguage.FA,
                now,
            )
        assertTrue(WearReminderStore.applyState(targetContext, state, now, notifyTile = false))
        renderWithTileUiClient(diameterDp = 192, screenshotName = "tile_fa_192_130_stale.png")
    }

    @Test
    fun tileUiClientRendersRealTileServiceOnTr130Percent227dpIfSupported() {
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
        val now = System.currentTimeMillis()
        val state =
            WearQaFixtures.stateFor(
                targetContext,
                WearQaFixtures.Scenario.NEAR,
                WearLanguage.TR,
                now,
            )
        assertTrue(WearReminderStore.applyState(targetContext, state, now, notifyTile = false))
        renderWithTileUiClient(
            diameterDp = 227,
            screenshotName = "tile_tr_227_130_near.png",
            requireViewport = true,
        )
    }

    private fun renderWithTileUiClient(
        diameterDp: Int,
        screenshotName: String,
        requireViewport: Boolean = false,
    ) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var client: TileUiClient? = null
            var container: FrameLayout? = null
            var containerWidthDp = 0f
            try {
                scenario.onActivity { activity ->
                    val density = activity.resources.displayMetrics.density
                    containerWidthDp = activity.resources.displayMetrics.widthPixels / density
                    val sizePx = (diameterDp * density).roundToInt()
                    val outer =
                        FrameLayout(activity).apply {
                            setBackgroundColor(Color.BLACK)
                            layoutParams =
                                ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                        }
                    val tileBox =
                        FrameLayout(activity).apply {
                            setBackgroundColor(Color.BLACK)
                            layoutParams = FrameLayout.LayoutParams(sizePx, sizePx, Gravity.CENTER)
                        }
                    outer.addView(tileBox)
                    activity.setContentView(outer)
                    container = tileBox
                    if (!requireViewport || containerWidthDp >= 225f) {
                        val uiClient =
                            TileUiClient(
                                activity,
                                ComponentName(activity, AzarakhshTileService::class.java),
                                tileBox,
                            )
                        client = uiClient
                        uiClient.connect()
                    }
                }
                if (requireViewport) {
                    assumeTrue(
                        "Display did not resize to ${diameterDp}dp (got ${containerWidthDp}dp)",
                        containerWidthDp >= 225f,
                    )
                }
                val tileBox = requireNotNull(container)
                val deadline = SystemClock.elapsedRealtime() + 8_000L
                var rendered = false
                while (SystemClock.elapsedRealtime() < deadline) {
                    var childCount = 0
                    var hasSizedView = false
                    scenario.onActivity {
                        childCount = tileBox.childCount
                        hasSizedView = hasMeasuredDescendant(tileBox)
                    }
                    if (childCount > 0 && hasSizedView) {
                        rendered = true
                        break
                    }
                    SystemClock.sleep(100)
                }
                assertTrue(
                    "TileUiClient did not render AzarakhshTileService into container",
                    rendered,
                )
                WearQaEnvironment.captureScreenshot(instrumentation, targetContext, screenshotName)
            } finally {
                scenario.onActivity { client?.close() }
            }
        }
    }

    private fun instantiateAttachedTileService(): AzarakhshTileService {
        val service = AzarakhshTileService()
        val attach =
            ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        attach.isAccessible = true
        attach.invoke(service, targetContext)
        return service
    }

    private fun invokeTileRequest(
        service: AzarakhshTileService,
        request: RequestBuilders.TileRequest,
    ): TileBuilders.Tile {
        val method =
            AzarakhshTileService::class.java.getDeclaredMethod(
                "onTileRequest",
                RequestBuilders.TileRequest::class.java,
            )
        method.isAccessible = true
        val future =
            method.invoke(service, request) as? ListenableFuture<*>
                ?: throw AssertionError("onTileRequest did not return a ListenableFuture")
        val result = future.get(5, TimeUnit.SECONDS)
        return result as? TileBuilders.Tile
            ?: throw AssertionError("onTileRequest returned unexpected type: ${result?.javaClass}")
    }

    private fun invokeTileResourcesRequest(
        service: AzarakhshTileService,
        request: RequestBuilders.ResourcesRequest,
    ): ResourceBuilders.Resources {
        val method =
            AzarakhshTileService::class.java.getDeclaredMethod(
                "onTileResourcesRequest",
                RequestBuilders.ResourcesRequest::class.java,
            )
        method.isAccessible = true
        val future =
            method.invoke(service, request) as? ListenableFuture<*>
                ?: throw AssertionError("onTileResourcesRequest did not return a ListenableFuture")
        val result = future.get(5, TimeUnit.SECONDS)
        return result as? ResourceBuilders.Resources
            ?: throw AssertionError(
                "onTileResourcesRequest returned unexpected type: ${result?.javaClass}",
            )
    }

    private fun expectedTileText(scenario: WearQaFixtures.Scenario): String =
        targetContext.getString(
            when (scenario) {
                WearQaFixtures.Scenario.UPCOMING -> R.string.wear_phase_upcoming
                WearQaFixtures.Scenario.NEAR -> R.string.wear_phase_near
                WearQaFixtures.Scenario.ACTIVE -> R.string.wear_tile_active_short
                WearQaFixtures.Scenario.STALE -> R.string.wear_display_stale
                WearQaFixtures.Scenario.OFFLINE -> R.string.wear_display_offline
                WearQaFixtures.Scenario.MANUAL -> R.string.wear_manual_badge
                WearQaFixtures.Scenario.EMPTY -> R.string.wear_phase_empty
                WearQaFixtures.Scenario.NONE -> R.string.wear_phase_none
                WearQaFixtures.Scenario.ENDED -> R.string.wear_phase_ended
            },
        )

    private fun collectTexts(element: LayoutElementBuilders.LayoutElement?): List<String> {
        val out = mutableListOf<String>()
        fun visit(node: LayoutElementBuilders.LayoutElement?) {
            when (node) {
                is LayoutElementBuilders.Text -> node.text?.value?.let(out::add)
                is LayoutElementBuilders.Box -> node.contents.forEach(::visit)
                is LayoutElementBuilders.Column -> node.contents.forEach(::visit)
                is LayoutElementBuilders.Row -> node.contents.forEach(::visit)
            }
        }
        visit(element)
        return out
    }

    private fun hasMeasuredDescendant(view: View): Boolean {
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index)
                if (child.width > 0 && child.height > 0) return true
                if (hasMeasuredDescendant(child)) return true
            }
        }
        return false
    }
}
