package io.github.sudosz.azarakhsh.wear

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleButton
import java.text.DateFormat
import java.util.Date

private const val STALE_AFTER_MS = WEAR_STALE_AFTER_MS

private val Background = Color.Black
private val Ink = Color(0xFFF6F6F6)
private val Amber = Color(0xFFFFC367)
private val Muted = Color(0xFFA9AAB2)
private val StaleText = Color(0xFFFFD18A)
private val StaleBackground = Color(0xFF3A2A12)
private val PanelBackground = Color(0xFF25262A)

/** Sizes use the actual dp viewport; sp still honors the user's system font scale. */
private data class WearScale(val small: Boolean, val contentWidthDp: Float) {
    val countdown =
        TextStyle(
            fontSize = if (small) 22.sp else 26.sp,
            lineHeight = if (small) 26.sp else 30.sp,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
        )
    val hero = TextStyle(
        fontSize = if (small) 16.sp else 18.sp,
        lineHeight = if (small) 19.sp else 21.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val body = TextStyle(
        fontSize = if (small) 13.sp else 14.sp,
        lineHeight = if (small) 16.sp else 17.sp,
    )
    val label = TextStyle(
        fontSize = if (small) 12.sp else 13.sp,
        lineHeight = if (small) 15.sp else 16.sp,
    )
    val markSize = if (small) 22.dp else 26.dp
}

@Composable
internal fun WearScreen(
    state: WatchState,
    now: Long,
    consent: Boolean,
    notificationsAllowed: Boolean,
    onToggle: (Boolean) -> Unit,
    page: WearPage,
    onNavigate: (WearPage) -> Unit,
) {
    MaterialTheme(
        colors =
            Colors(
                primary = Amber,
                secondary = Amber,
                background = Background,
                surface = PanelBackground,
                onPrimary = Background,
                onSecondary = Background,
                onBackground = Ink,
                onSurface = Ink,
                onSurfaceVariant = Muted,
            ),
    ) {
        key(page) {
            WearPageLayout(page = page) { scale ->
                when (page) {
                    WearPage.GLANCE ->
                        WearGlance(state, now, consent, scale) { onNavigate(WearPage.REMINDERS) }
                    WearPage.REMINDERS ->
                        WearReminderSettings(
                            state,
                            now,
                            consent,
                            notificationsAllowed,
                            onToggle,
                            scale,
                            onHelp = { onNavigate(WearPage.HELP) },
                        )
                    WearPage.HELP -> WearReminderHelp(scale) { onNavigate(WearPage.REMINDERS) }
                }
            }
        }
    }
}

/** Keep content within the round safe area; scroll rather than truncate at large font scales. */
@Composable
private fun WearPageLayout(page: WearPage, content: @Composable ColumnScope.(WearScale) -> Unit) {
    val scroll = rememberScrollState()
    val isRound = LocalConfiguration.current.isScreenRound
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxSize().background(Background)) {
        val insets =
            wearSafeInsets(
                widthDp = maxWidth.value,
                heightDp = maxHeight.value,
                isRound = isRound,
                fontScale = fontScale,
            )
        val contentWidthDp = (maxWidth.value - insets.horizontalDp * 2f).coerceAtLeast(0f)
        val scale = WearScale(minOf(maxWidth, maxHeight) < 225.dp, contentWidthDp)
        val minimumContentHeight =
            (maxHeight - insets.topDp.dp - insets.bottomDp.dp).coerceAtLeast(0.dp)
        Scaffold(
            timeText = { TimeText(modifier = Modifier.padding(top = 4.dp)) },
            positionIndicator = {
                if (scroll.maxValue > 0 && scroll.maxValue != Int.MAX_VALUE) {
                    PositionIndicator(scrollState = scroll)
                }
            },
        ) {
            Column(
                modifier =
                    Modifier.fillMaxSize()
                        .verticalScroll(scroll)
                        .padding(
                            start = insets.horizontalDp.dp,
                            top = insets.topDp.dp,
                            end = insets.horizontalDp.dp,
                            bottom = insets.bottomDp.dp,
                        )
                        .heightIn(min = minimumContentHeight),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement =
                    if (page == WearPage.HELP) {
                        Arrangement.spacedBy(8.dp)
                    } else {
                        Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
                    },
            ) { content(scale) }
        }
    }
}

@Composable
private fun WearGlance(
    state: WatchState,
    now: Long,
    consent: Boolean,
    scale: WearScale,
    onReminders: () -> Unit,
) {
    val model = state.glanceModel(now)
    val display = state.display()
    val armedCount =
        if (consent && state.plan.enabled) state.plan.reminders.count { it.at > now } else 0
    when {
        model != null -> {
            StructuredGlance(model, now, armedCount, scale)
        }
        display == null -> {
            // The product mark and concise guidance are enough; no duplicate brand and subtitle.
            Image(
                painter = painterResource(R.drawable.ic_brand_mark),
                contentDescription = null,
                modifier = Modifier.size(scale.markSize),
            )
            Text(
                text =
                    stringResource(
                        if (state.hasMessage) R.string.wear_glance_cleared
                        else R.string.wear_glance_connect,
                    ),
                color = Ink,
                style = scale.hero,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.wear_glance_phone),
                color = Muted,
                style = scale.body,
                textAlign = TextAlign.Center,
            )
            if (armedCount > 0) {
                Text(
                    text = stringResource(R.string.wear_offline_alerts_ready, armedCount),
                    color = Muted,
                    style = scale.label,
                    textAlign = TextAlign.Center,
                )
            }
        }
        else -> {
            Text(
                text = display.headline,
                color = Ink,
                style = scale.hero,
                textAlign = TextAlign.Center,
            )
            display.detail?.let { detail ->
                Text(
                    text = detail,
                    color = Muted,
                    style = scale.label,
                    textAlign = TextAlign.Center,
                )
            }
            val stale = now - state.timestamp >= STALE_AFTER_MS
            if (stale) {
                Text(
                    text = stringResource(R.string.wear_stale),
                    color = StaleText,
                    style = scale.label,
                    textAlign = TextAlign.Center,
                    modifier =
                        Modifier.background(StaleBackground, RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            Text(
                text = ageLabel(now, state.timestamp),
                color = Muted,
                style = scale.label,
                textAlign = TextAlign.Center,
            )
            if (armedCount > 0) {
                Text(
                    text = stringResource(R.string.wear_offline_alerts_ready, armedCount),
                    color = Muted,
                    style = scale.label,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
    RoundAction(
        icon = R.drawable.ic_bell,
        label = stringResource(R.string.wear_open_reminders),
        onClick = onReminders,
    )
}

@Composable
private fun StructuredGlance(
    model: WearGlanceModel,
    now: Long,
    armedCount: Int,
    scale: WearScale,
) {
    val context = LocalContext.current
    val metaParts = buildList {
        if (model.sample) add(stringResource(R.string.wear_sample_badge))
        if (model.homeNumber > 0) {
            add(stringResource(R.string.wear_home_number, model.homeNumber))
        }
    }
    if (metaParts.isNotEmpty()) {
        Text(
            text = metaParts.joinToString(" · "),
            color = Muted,
            style = scale.label,
            textAlign = TextAlign.Center,
        )
    }
    when (model.phase) {
        WearOutagePhase.UPCOMING,
        WearOutagePhase.NEAR -> {
            val near = model.phase == WearOutagePhase.NEAR
            Text(
                text =
                    stringResource(
                        if (near) R.string.wear_phase_near else R.string.wear_phase_upcoming,
                    ),
                color = if (near) Amber else Muted,
                style = scale.label,
                textAlign = TextAlign.Center,
            )
            Text(
                text = formatCountdown(model.remainingMs, model.language, includeSeconds = true),
                color = if (near) Amber else Ink,
                style = scale.countdown,
                textAlign = TextAlign.Center,
            )
            Text(
                text = formatWindowRange(context, model.windowStart, model.windowEnd),
                color = Muted,
                style = scale.label,
                textAlign = TextAlign.Center,
            )
        }
        WearOutagePhase.ACTIVE -> {
            Text(
                text = stringResource(R.string.wear_phase_active),
                color = Amber,
                style = scale.hero,
                textAlign = TextAlign.Center,
            )
            Text(
                text =
                    stringResource(
                        R.string.wear_active_remaining,
                        formatCountdown(model.remainingMs, model.language, includeSeconds = true),
                    ),
                color = Ink,
                style = scale.body,
                textAlign = TextAlign.Center,
            )
            Text(
                text = formatWindowRange(context, model.windowStart, model.windowEnd),
                color = Muted,
                style = scale.label,
                textAlign = TextAlign.Center,
            )
        }
        WearOutagePhase.ENDED -> {
            Text(
                text = stringResource(R.string.wear_phase_ended),
                color = Ink,
                style = scale.hero,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.wear_phase_ended_note),
                color = Muted,
                style = scale.label,
                textAlign = TextAlign.Center,
            )
        }
        WearOutagePhase.EMPTY -> {
            Text(
                text = stringResource(R.string.wear_phase_empty),
                color = Ink,
                style = scale.hero,
                textAlign = TextAlign.Center,
            )
        }
        WearOutagePhase.NONE -> {
            Text(
                text = stringResource(R.string.wear_phase_none),
                color = Ink,
                style = scale.hero,
                textAlign = TextAlign.Center,
            )
        }
    }
    val statusText = freshnessBadgeText(model, now)
    val emphasized =
        model.freshness == WearFreshness.STALE || model.freshness == WearFreshness.OFFLINE
    Text(
        text = statusText,
        color = if (emphasized) StaleText else Muted,
        style = scale.label,
        textAlign = TextAlign.Center,
        modifier =
            if (emphasized) {
                Modifier.background(StaleBackground, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            } else {
                Modifier
            },
    )
    if (armedCount > 0) {
        Text(
            text = stringResource(R.string.wear_offline_alerts_ready, armedCount),
            color = Muted,
            style = scale.label,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun freshnessBadgeText(model: WearGlanceModel, now: Long): String {
    val checkedLabel =
        if (model.checkedAt > 0L) shortAgeLabel(now, model.checkedAt)
        else stringResource(R.string.wear_status_time_unknown)
    return when (model.freshness) {
        WearFreshness.FRESH -> stringResource(R.string.wear_status_fresh, checkedLabel)
        WearFreshness.STALE -> stringResource(R.string.wear_status_stale, checkedLabel)
        WearFreshness.OFFLINE ->
            if (model.checkedAt > 0L) {
                stringResource(R.string.wear_status_offline, checkedLabel)
            } else {
                stringResource(R.string.wear_status_offline_short)
            }
        WearFreshness.MANUAL -> stringResource(R.string.wear_manual_badge)
        WearFreshness.NONE ->
            if (model.syncTimestamp > 0L) shortAgeLabel(now, model.syncTimestamp)
            else stringResource(R.string.wear_status_time_unknown)
    }
}

@Composable
private fun displayFreshnessLabel(state: WatchState, now: Long): String {
    val model = state.glanceModel(now)
    if (model != null) {
        return when (model.freshness) {
            WearFreshness.FRESH -> stringResource(R.string.wear_display_fresh)
            WearFreshness.STALE -> stringResource(R.string.wear_display_stale)
            WearFreshness.OFFLINE -> stringResource(R.string.wear_display_offline)
            WearFreshness.MANUAL -> stringResource(R.string.wear_display_manual)
            WearFreshness.NONE -> stringResource(R.string.wear_display_none)
        }
    }
    return when {
        !state.hasSummary -> stringResource(R.string.wear_display_none)
        now - state.timestamp >= STALE_AFTER_MS -> stringResource(R.string.wear_display_stale)
        else -> stringResource(R.string.wear_display_fresh)
    }
}

@Composable
private fun WearReminderSettings(
    state: WatchState,
    now: Long,
    consent: Boolean,
    notificationsAllowed: Boolean,
    onToggle: (Boolean) -> Unit,
    scale: WearScale,
    onHelp: () -> Unit,
) {
    val active =
        if (state.plan.enabled) state.plan.reminders.filter { it.at > now } else emptyList()
    val status =
        when {
            !consent -> null
            !notificationsAllowed -> stringResource(R.string.wear_reminders_permission)
            !state.hasMessage -> stringResource(R.string.wear_reminders_waiting)
            !state.plan.enabled -> stringResource(R.string.wear_reminders_phone_off)
            active.isEmpty() -> stringResource(R.string.wear_reminders_none)
            else ->
                stringResource(
                    R.string.wear_reminders_next,
                    formatWatchTime(LocalContext.current, active.first().at),
                )
        }
    Text(
        text = stringResource(R.string.wear_alerts_short),
        color = Ink,
        style = scale.hero,
        textAlign = TextAlign.Center,
    )
    WearReminderActions(
        consent = consent,
        onToggle = onToggle,
        contentWidthDp = scale.contentWidthDp,
        onHelp = onHelp,
    )
    if (status != null) {
        Text(
            text = status,
            color = if (!notificationsAllowed) StaleText else Muted,
            style = scale.label,
            textAlign = TextAlign.Center,
        )
    }
    if (consent && active.isNotEmpty()) {
        Text(
            text = stringResource(R.string.wear_offline_alerts_ready, active.size),
            color = Muted,
            style = scale.label,
            textAlign = TextAlign.Center,
        )
    }
    Text(
        text = displayFreshnessLabel(state, now),
        color = Muted,
        style = scale.label,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun WearReminderActions(
    consent: Boolean,
    onToggle: (Boolean) -> Unit,
    contentWidthDp: Float,
    onHelp: () -> Unit,
) {
    if (shouldUseHorizontalActionRow(contentWidthDp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement =
                Arrangement.spacedBy(WEAR_ACTION_GAP_DP.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlertsToggleButton(consent = consent, onToggle = onToggle)
            RoundAction(
                icon = R.drawable.ic_help,
                label = stringResource(R.string.wear_reminders_help),
                onClick = onHelp,
            )
        }
    } else {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(WEAR_ACTION_GAP_DP.dp),
        ) {
            AlertsToggleButton(consent = consent, onToggle = onToggle)
            RoundAction(
                icon = R.drawable.ic_help,
                label = stringResource(R.string.wear_reminders_help),
                onClick = onHelp,
            )
        }
    }
}

@Composable
private fun AlertsToggleButton(consent: Boolean, onToggle: (Boolean) -> Unit) {
    // A round native toggle retains checked/unchecked semantics and a large tap target.
    ToggleButton(
        checked = consent,
        onCheckedChange = onToggle,
        modifier = Modifier.size(WEAR_ACTION_BUTTON_DP.dp),
    ) {
        Icon(
            painterResource(if (consent) R.drawable.ic_bell else R.drawable.ic_bell_off),
            contentDescription = stringResource(R.string.wear_alerts_short),
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun WearReminderHelp(scale: WearScale, onBack: () -> Unit) {
    Text(
        text = stringResource(R.string.wear_reminders_help),
        color = Ink,
        style = scale.hero,
        textAlign = TextAlign.Center,
    )
    // Keep every original offline/snooze/duplicate-notification disclosure, off the glance screen.
    Text(
        text = stringResource(R.string.wear_reminders_note),
        color = Muted,
        style = scale.body,
        textAlign = TextAlign.Center,
    )
    RoundAction(R.drawable.ic_back, stringResource(R.string.wear_back), onBack)
}

@Composable
private fun RoundAction(icon: Int, label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.size(WEAR_ACTION_BUTTON_DP.dp),
        colors = ButtonDefaults.secondaryButtonColors(),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            modifier = Modifier.size(22.dp),
        )
    }
}

private fun formatWindowRange(context: Context, start: Long, end: Long): String {
    val locale = context.resources.configuration.locales[0]
    val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT, locale)
    return "${timeFormat.format(Date(start))} – ${timeFormat.format(Date(end))}"
}

private fun formatWatchTime(context: Context, at: Long): String {
    val locale = context.resources.configuration.locales[0]
    val date = DateFormat.getDateInstance(DateFormat.SHORT, locale).format(Date(at))
    val time = DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(Date(at))
    return "$date $time"
}

@Composable
private fun shortAgeLabel(now: Long, timestamp: Long): String {
    val age = (now - timestamp).coerceAtLeast(0L)
    val minutes = age / 60_000L
    val hours = age / 3_600_000L
    return when {
        minutes < 1 -> stringResource(R.string.wear_age_now)
        minutes < 60 -> stringResource(R.string.wear_age_minutes, minutes.toInt())
        hours < 24 -> stringResource(R.string.wear_age_hours, hours.toInt())
        else -> stringResource(R.string.wear_age_days, (age / 86_400_000L).toInt())
    }
}

@Composable
private fun ageLabel(now: Long, timestamp: Long): String {
    val age = (now - timestamp).coerceAtLeast(0L)
    val minutes = age / 60_000L
    val hours = age / 3_600_000L
    return when {
        minutes < 1 -> stringResource(R.string.wear_updated_just_now)
        minutes < 60 -> stringResource(R.string.wear_updated_minutes, minutes.toInt())
        hours < 24 -> stringResource(R.string.wear_updated_hours, hours.toInt())
        else -> stringResource(R.string.wear_updated_days, (age / 86_400_000L).toInt())
    }
}
