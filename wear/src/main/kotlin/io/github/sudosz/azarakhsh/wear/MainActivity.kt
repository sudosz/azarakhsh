package io.github.sudosz.azarakhsh.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Switch
import androidx.wear.compose.material.Text
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.Wearable
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

private const val STALE_AFTER_MS = 3 * 60 * 60 * 1000L
private const val AGE_TICK_MS = 30_000L

private val Background = Color(0xFF15161A)
private val Ink = Color(0xFFF6F6F6)
private val Amber = Color(0xFFFFC367)
private val Muted = Color(0xFFA9AAB2)
private val StaleText = Color(0xFFFFD18A)
private val StaleBackground = Color(0xFF3A2A12)
private val PanelBackground = Color(0xFF22242A)

private val HeaderStyle =
    TextStyle(fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
private val BodyStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp)
private val LabelStyle = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)

class MainActivity : ComponentActivity() {
    private var reload by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            key(reload) {
                WearRoot()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        reload++
    }
}

@Composable
private fun WearRoot() {
    val context = LocalContext.current.applicationContext
    val handler = remember { Handler(Looper.getMainLooper()) }
    val client = remember { runCatching { Wearable.getDataClient(context) }.getOrNull() }
    var state by remember {
        mutableStateOf(
            runCatching { WearReminderStore.watchState(context) }.getOrDefault(WatchState()),
        )
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var consent by remember {
        mutableStateOf(runCatching { WearReminderStore.consent(context) }.getOrDefault(false))
    }
    var notificationsAllowed by remember {
        mutableStateOf(
            runCatching { WearReminderStore.notificationsEnabled(context) }.getOrDefault(false),
        )
    }
    val reloadLatest: () -> Unit = {
        val dataClient = client
        if (dataClient != null) {
            WearData.load(dataClient) { loaded ->
                handler.post {
                    val at = System.currentTimeMillis()
                    runCatching {
                        WearReminderStore.applyLatestOnConsent(context, loaded, at)
                    }
                    state =
                        runCatching { WearReminderStore.watchState(context) }.getOrDefault(state)
                    notificationsAllowed =
                        runCatching { WearReminderStore.notificationsEnabled(context) }
                            .getOrDefault(notificationsAllowed)
                    now = at
                }
            }
        }
    }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsAllowed =
                runCatching { WearReminderStore.notificationsEnabled(context) }.getOrDefault(false)
            if (granted) {
                consent = true
                runCatching { WearReminderStore.setConsent(context, true) }
                reloadLatest()
            }
            now = System.currentTimeMillis()
        }

    LaunchedEffect(Unit) {
        runCatching { WearReminderStore.ensureScheduled(context, System.currentTimeMillis()) }
        while (true) {
            delay(AGE_TICK_MS)
            now = System.currentTimeMillis()
        }
    }

    DisposableEffect(client) {
        val listener = DataClient.OnDataChangedListener { events ->
            val result =
                try {
                    WearData.fromEvents(events)
                } catch (_: Exception) {
                    EventsResult(newest = null, deleted = false)
                } finally {
                    events.release()
                }
            val changed = result.newest
            handler.post {
                val at = System.currentTimeMillis()
                runCatching {
                    when {
                        changed != null -> WearReminderStore.applyState(context, changed, at)
                        result.deleted -> WearReminderStore.clear(context)
                    }
                }
                state = runCatching { WearReminderStore.watchState(context) }.getOrDefault(state)
                notificationsAllowed =
                    runCatching { WearReminderStore.notificationsEnabled(context) }
                        .getOrDefault(notificationsAllowed)
                now = at
            }
        }
        if (client != null) {
            runCatching { client.addListener(listener) }
            WearData.load(client) { loaded ->
                handler.post {
                    val at = System.currentTimeMillis()
                    runCatching { WearReminderStore.applyState(context, loaded, at) }
                    state =
                        runCatching { WearReminderStore.watchState(context) }.getOrDefault(state)
                    now = at
                }
            }
        }
        onDispose {
            if (client != null) {
                runCatching { client.removeListener(listener) }
            }
        }
    }

    val toggle: (Boolean) -> Unit = { on ->
        if (!on) {
            consent = false
            runCatching { WearReminderStore.setConsent(context, false) }
            notificationsAllowed =
                runCatching { WearReminderStore.notificationsEnabled(context) }.getOrDefault(false)
        } else if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            consent = true
            runCatching { WearReminderStore.setConsent(context, true) }
            notificationsAllowed =
                runCatching { WearReminderStore.notificationsEnabled(context) }.getOrDefault(false)
            reloadLatest()
        }
        now = System.currentTimeMillis()
    }

    WearScreen(
        state = state,
        now = now,
        consent = consent,
        notificationsAllowed = notificationsAllowed,
        onToggle = toggle,
    )
}

@Composable
private fun WearScreen(
    state: WatchState,
    now: Long,
    consent: Boolean,
    notificationsAllowed: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val stale = state.hasMessage && now - state.timestamp >= STALE_AFTER_MS

    MaterialTheme {
        Box(
            modifier =
                Modifier.fillMaxSize()
                    .background(Background)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.wear_header),
                    color = Amber,
                    style = HeaderStyle,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.wear_subtitle),
                    color = Muted,
                    style = LabelStyle,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))

                when {
                    !state.hasMessage ->
                        Text(
                            text = stringResource(R.string.wear_waiting),
                            color = Ink,
                            style = BodyStyle,
                            textAlign = TextAlign.Center,
                        )

                    !state.hasSummary ->
                        Text(
                            text = stringResource(R.string.wear_cleared),
                            color = Ink,
                            style = BodyStyle,
                            textAlign = TextAlign.Center,
                        )

                    else -> {
                        Text(
                            text = state.summary.orEmpty(),
                            color = Ink,
                            style = BodyStyle,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = ageLabel(now, state.timestamp),
                            color = Muted,
                            style = LabelStyle,
                            textAlign = TextAlign.Center,
                        )
                        if (stale) {
                            Text(
                                text = stringResource(R.string.wear_stale),
                                color = StaleText,
                                style = LabelStyle,
                                textAlign = TextAlign.Center,
                                modifier =
                                    Modifier.background(StaleBackground, RoundedCornerShape(50))
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                WearReminderPanel(
                    state = state,
                    now = now,
                    consent = consent,
                    notificationsAllowed = notificationsAllowed,
                    onToggle = onToggle,
                )
            }
        }
    }
}

@Composable
private fun WearReminderPanel(
    state: WatchState,
    now: Long,
    consent: Boolean,
    notificationsAllowed: Boolean,
    onToggle: (Boolean) -> Unit,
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

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .background(PanelBackground, RoundedCornerShape(18.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .toggleable(value = consent, role = Role.Switch, onValueChange = onToggle)
                    .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.wear_reminders_title),
                color = Ink,
                style =
                    TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.weight(1f),
            )
            Switch(checked = consent, onCheckedChange = null)
        }
        Text(
            text = stringResource(R.string.wear_reminders_note),
            color = Muted,
            style = LabelStyle,
            textAlign = TextAlign.Center,
        )
        if (status != null) {
            Text(
                text = status,
                color = if (!notificationsAllowed) StaleText else Amber,
                style = LabelStyle,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun formatWatchTime(context: Context, at: Long): String {
    val locale = context.resources.configuration.locales[0]
    val date = DateFormat.getDateInstance(DateFormat.SHORT, locale).format(Date(at))
    val time = DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(Date(at))
    return "$date $time"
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
