package io.github.sudosz.azarakhsh.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.delay

private const val LIVE_TICK_MS = 1_000L
private const val AGE_TICK_MS = 30_000L

class MainActivity : ComponentActivity() {
    private var reload by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // Keep navigation across onResume reloads, including notification permission dialogs.
            var pageName by rememberSaveable { mutableStateOf(WearPage.GLANCE.name) }
            val page = WearPage.valueOf(pageName)
            BackHandler(enabled = page != WearPage.GLANCE) {
                pageName = page.back().name
            }
            key(reload) {
                WearRoot(page = page, onNavigate = { pageName = it.name })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        reload++
    }
}

@Composable
private fun WearRoot(page: WearPage, onNavigate: (WearPage) -> Unit) {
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

    val liveCountdown = state.hasLiveCountdown(now)
    LaunchedEffect(Unit) {
        runCatching { WearReminderStore.ensureScheduled(context, System.currentTimeMillis()) }
    }
    LaunchedEffect(liveCountdown) {
        val intervalMs = if (liveCountdown) LIVE_TICK_MS else AGE_TICK_MS
        while (true) {
            delay(intervalMs)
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
        page = page,
        onNavigate = onNavigate,
    )
}
