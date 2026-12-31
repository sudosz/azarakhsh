package io.github.sudosz.azarakhsh.wear

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.android.gms.wearable.Wearable
import com.google.common.util.concurrent.ListenableFuture
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

private const val TILE_RESOURCES_VERSION = "1"
private const val RES_BRAND_MARK = "brand_mark"

private const val COLOR_BLACK = 0xFF000000.toInt()
private const val COLOR_INK = 0xFFF6F6F6.toInt()
private const val COLOR_AMBER = 0xFFFFC367.toInt()
private const val COLOR_MUTED = 0xFFA9AAB2.toInt()
private const val COLOR_STALE_TEXT = 0xFFFFD18A.toInt()

/**
 * Wear OS Tile displaying the next planned outage window and status from Azarakhsh's local Data
 * Layer item. Summaries and display metadata stay in process memory only and are never written to
 * SharedPreferences. Updates rely on bounded Timeline phase transitions plus system freshness
 * intervals (60 s near/active, 15 min upcoming, 60 min idle), which Wear OS may throttle.
 */
class AzarakhshTileService : TileService() {
    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> =
        CallbackToFutureAdapter.getFuture { completer ->
            val appContext = applicationContext
            val completed = AtomicBoolean(false)
            val finish: (WatchState) -> Unit = { state ->
                if (completed.compareAndSet(false, true)) {
                    val now = System.currentTimeMillis()
                    runCatching { buildTile(appContext, state, now, requestParams) }
                        .onSuccess(completer::set)
                        .onFailure(completer::setException)
                }
            }
            val cached =
                runCatching { WearReminderStore.watchState(appContext) }.getOrDefault(WatchState())
            if (cached.hasMessage && cached.displayPayload != null) {
                finish(cached)
                return@getFuture "AzarakhshTileRequest"
            }
            val client = runCatching { Wearable.getDataClient(appContext) }.getOrNull()
            if (client == null) {
                finish(cached)
                return@getFuture "AzarakhshTileRequest"
            }
            WearData.loadResult(client) { loaded, authoritative ->
                val at = System.currentTimeMillis()
                val resolved =
                    when {
                        loaded != null -> {
                            runCatching {
                                WearReminderStore.applyState(
                                    appContext,
                                    loaded,
                                    at,
                                    notifyTile = false,
                                )
                            }
                            runCatching { WearReminderStore.watchState(appContext) }
                                .getOrDefault(loaded)
                        }
                        authoritative -> WatchState()
                        else -> cached
                    }
                finish(resolved)
            }
            "AzarakhshTileRequest"
        }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { completer ->
            val resources =
                ResourceBuilders.Resources.Builder()
                    .setVersion(TILE_RESOURCES_VERSION)
                    .addIdToImageMapping(
                        RES_BRAND_MARK,
                        ResourceBuilders.ImageResource.Builder()
                            .setAndroidResourceByResId(
                                ResourceBuilders.AndroidImageResourceByResId.Builder()
                                    .setResourceId(R.drawable.ic_brand_mark)
                                    .build(),
                            )
                            .build(),
                    )
                    .build()
            completer.set(resources)
            "AzarakhshTileResources"
        }

    private fun buildTile(
        context: Context,
        state: WatchState,
        now: Long,
        requestParams: RequestBuilders.TileRequest,
    ): TileBuilders.Tile {
        val device = requestParams.deviceConfiguration
        val isRound = device.screenShape == DeviceParametersBuilders.SCREEN_SHAPE_ROUND
        val insets =
            wearSafeInsets(
                widthDp = device.screenWidthDp.toFloat(),
                heightDp = device.screenHeightDp.toFloat(),
                isRound = isRound,
                fontScale = device.fontScale,
            )
        val segments = buildTileTimeline(state, now)
        val timelineBuilder = TimelineBuilders.Timeline.Builder()
        for (segment in segments) {
            val root = buildRoot(context, state, segment.sampleAtMs, insets)
            timelineBuilder.addTimelineEntry(
                TimelineBuilders.TimelineEntry.Builder()
                    .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(root).build())
                    .setValidity(
                        TimelineBuilders.TimeInterval.Builder()
                            .setStartMillis(segment.startMs)
                            .setEndMillis(segment.endMs)
                            .build(),
                    )
                    .build(),
            )
        }
        return TileBuilders.Tile.Builder()
            .setResourcesVersion(TILE_RESOURCES_VERSION)
            .setFreshnessIntervalMillis(tileFreshnessIntervalMs(state, now))
            .setTileTimeline(timelineBuilder.build())
            .build()
    }

    private fun buildRoot(
        context: Context,
        state: WatchState,
        at: Long,
        insets: WearInsets,
    ): LayoutElementBuilders.LayoutElement {
        val openApp =
            ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(
                    ActionBuilders.AndroidActivity.Builder()
                        .setPackageName(context.packageName)
                        .setClassName(MainActivity::class.java.name)
                        .build(),
                )
                .build()
        val modifiers =
            ModifiersBuilders.Modifiers.Builder()
                .setBackground(
                    ModifiersBuilders.Background.Builder()
                        .setColor(ColorBuilders.argb(COLOR_BLACK))
                        .build(),
                )
                .setPadding(
                    ModifiersBuilders.Padding.Builder()
                        .setStart(DimensionBuilders.dp(insets.horizontalDp))
                        .setEnd(DimensionBuilders.dp(insets.horizontalDp))
                        .setTop(DimensionBuilders.dp(insets.topDp))
                        .setBottom(DimensionBuilders.dp(insets.bottomDp))
                        .build(),
                )
                .setClickable(
                    ModifiersBuilders.Clickable.Builder()
                        .setId("open_app")
                        .setOnClick(openApp)
                        .build(),
                )
                .build()
        val column =
            LayoutElementBuilders.Column.Builder()
                .setWidth(DimensionBuilders.expand())
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        val model = state.glanceModel(at)
        val legacy = state.display()
        when {
            model != null -> addStructuredContent(context, column, model, at)
            legacy != null -> addLegacyContent(context, column, legacy, state, at)
            else -> addEmptyContent(context, column, state.hasMessage)
        }
        return LayoutElementBuilders.Box.Builder()
            .setWidth(DimensionBuilders.expand())
            .setHeight(DimensionBuilders.expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(modifiers)
            .addContent(column.build())
            .build()
    }

    private fun addStructuredContent(
        context: Context,
        column: LayoutElementBuilders.Column.Builder,
        model: WearGlanceModel,
        at: Long,
    ) {
        column.addContent(brandMark(18f))
        column.addContent(spacer(4f))
        val meta = buildList {
            if (model.sample) add(context.getString(R.string.wear_sample_badge))
            if (model.homeNumber > 0) {
                add(context.getString(R.string.wear_home_number, model.homeNumber))
            }
        }
        if (meta.isNotEmpty()) {
            column.addContent(tileText(meta.joinToString(" · "), 11f, COLOR_MUTED, 1))
            column.addContent(spacer(2f))
        }
        when (model.phase) {
            WearOutagePhase.UPCOMING,
            WearOutagePhase.NEAR -> {
                val near = model.phase == WearOutagePhase.NEAR
                column.addContent(
                    tileText(
                        context.getString(
                            if (near) R.string.wear_phase_near else R.string.wear_phase_upcoming,
                        ),
                        12f,
                        if (near) COLOR_AMBER else COLOR_MUTED,
                        2,
                    ),
                )
                column.addContent(spacer(2f))
                column.addContent(
                    tileText(
                        formatCountdown(model.remainingMs, model.language, includeSeconds = false),
                        20f,
                        if (near) COLOR_AMBER else COLOR_INK,
                        1,
                        bold = true,
                    ),
                )
                column.addContent(spacer(2f))
                column.addContent(
                    tileText(
                        formatRange(context, model.windowStart, model.windowEnd),
                        12f,
                        COLOR_MUTED,
                        1,
                    ),
                )
            }
            WearOutagePhase.ACTIVE -> {
                column.addContent(
                    tileText(
                        context.getString(R.string.wear_tile_active_short),
                        15f,
                        COLOR_AMBER,
                        1,
                        bold = true,
                    ),
                )
                column.addContent(spacer(2f))
                column.addContent(
                    tileText(
                        context.getString(
                            R.string.wear_active_remaining,
                            formatCountdown(
                                model.remainingMs,
                                model.language,
                                includeSeconds = false,
                            ),
                        ),
                        13f,
                        COLOR_INK,
                        2,
                    ),
                )
            }
            WearOutagePhase.ENDED -> {
                column.addContent(
                    tileText(
                        context.getString(R.string.wear_phase_ended),
                        15f,
                        COLOR_INK,
                        1,
                        bold = true,
                    ),
                )
                column.addContent(spacer(2f))
                column.addContent(
                    tileText(
                        context.getString(R.string.wear_phase_ended_note),
                        12f,
                        COLOR_MUTED,
                        2,
                    ),
                )
            }
            WearOutagePhase.EMPTY -> {
                column.addContent(
                    tileText(
                        context.getString(R.string.wear_phase_empty),
                        15f,
                        COLOR_INK,
                        2,
                        bold = true,
                    ),
                )
            }
            WearOutagePhase.NONE -> {
                column.addContent(
                    tileText(
                        context.getString(R.string.wear_phase_none),
                        15f,
                        COLOR_INK,
                        2,
                        bold = true,
                    ),
                )
            }
        }
        column.addContent(spacer(4f))
        val freshnessText =
            when (model.freshness) {
                WearFreshness.FRESH -> context.getString(R.string.wear_display_fresh)
                WearFreshness.STALE -> context.getString(R.string.wear_display_stale)
                WearFreshness.OFFLINE -> context.getString(R.string.wear_display_offline)
                WearFreshness.MANUAL -> context.getString(R.string.wear_manual_badge)
                WearFreshness.NONE -> context.getString(R.string.wear_tile_open_hint)
            }
        val freshnessColor =
            if (
                model.freshness == WearFreshness.STALE || model.freshness == WearFreshness.OFFLINE
            ) {
                COLOR_STALE_TEXT
            } else {
                COLOR_MUTED
            }
        column.addContent(tileText(freshnessText, 11f, freshnessColor, 2))
    }

    private fun addLegacyContent(
        context: Context,
        column: LayoutElementBuilders.Column.Builder,
        display: WearDisplay,
        state: WatchState,
        at: Long,
    ) {
        column.addContent(brandMark(18f))
        column.addContent(spacer(4f))
        column.addContent(tileText(display.headline, 14f, COLOR_INK, 2, bold = true))
        val stale = at - state.timestamp >= WEAR_STALE_AFTER_MS
        column.addContent(spacer(4f))
        column.addContent(
            tileText(
                context.getString(
                    if (stale) R.string.wear_display_stale else R.string.wear_tile_open_hint,
                ),
                11f,
                if (stale) COLOR_STALE_TEXT else COLOR_MUTED,
                2,
            ),
        )
    }

    private fun addEmptyContent(
        context: Context,
        column: LayoutElementBuilders.Column.Builder,
        cleared: Boolean,
    ) {
        column.addContent(brandMark(22f))
        column.addContent(spacer(6f))
        column.addContent(
            tileText(
                context.getString(
                    if (cleared) R.string.wear_glance_cleared else R.string.wear_glance_connect,
                ),
                15f,
                COLOR_INK,
                2,
                bold = true,
            ),
        )
        column.addContent(spacer(2f))
        column.addContent(
            tileText(context.getString(R.string.wear_glance_phone), 12f, COLOR_MUTED, 2),
        )
    }

    private fun brandMark(sizeDp: Float): LayoutElementBuilders.Image =
        LayoutElementBuilders.Image.Builder()
            .setResourceId(RES_BRAND_MARK)
            .setWidth(DimensionBuilders.dp(sizeDp))
            .setHeight(DimensionBuilders.dp(sizeDp))
            .build()

    private fun spacer(heightDp: Float): LayoutElementBuilders.Spacer =
        LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(heightDp)).build()

    private fun tileText(
        value: String,
        sizeSp: Float,
        color: Int,
        maxLines: Int,
        bold: Boolean = false,
    ): LayoutElementBuilders.Text =
        LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(maxLines)
            .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
            .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder()
                    .setSize(DimensionBuilders.sp(sizeSp))
                    .setWeight(
                        if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD
                        else LayoutElementBuilders.FONT_WEIGHT_NORMAL,
                    )
                    .setColor(ColorBuilders.argb(color))
                    .build(),
            )
            .build()

    private fun formatRange(context: Context, start: Long, end: Long): String {
        val locale = context.resources.configuration.locales[0]
        val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT, locale)
        return "${timeFormat.format(Date(start))} – ${timeFormat.format(Date(end))}"
    }
}
