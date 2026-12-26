package io.github.sudosz.azarakhsh

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import io.github.sudosz.azarakhsh.resources.*
import java.awt.SystemTray
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.jetbrains.compose.resources.painterResource

private class DesktopPlatform(private val tray: TrayState, private val supported: Boolean) :
    Platform {
    private val storage = Preferences.userRoot().node("io/github/sudosz/azarakhsh")
    private val timer = Executors.newSingleThreadScheduledExecutor {
        Thread(it, "reminders").apply { isDaemon = true }
    }
    private var tasks = emptyList<java.util.concurrent.ScheduledFuture<*>>()
    // Keep the provider session only in memory. Persist schedules and settings without credentials.
    private var session: String? = null
    override val canConnect = true
    override val notificationsSupported = supported
    var language by mutableStateOf(runCatching { load(this).language }.getOrDefault(Language.FA))
    var trayStatus by mutableStateOf(supported && trayStatusEnabled(storage))
        private set

    var trayView by
        mutableStateOf(
            trayStatusView(runCatching { load(this) }.getOrNull(), trayStatus, supported, nowMs()),
        )
        private set

    override fun read(): String? = session ?: storage.get("home", null)

    override fun save(value: String) {
        val state = kotlinx.serialization.json.Json.decodeFromString<Household>(value)
        val local =
            if (state.demo) value
            else
                kotlinx.serialization.json.Json.encodeToString(
                    Household.serializer(),
                    state.copy(
                        places =
                            state.places.map {
                                it.copy(
                                    account = null,
                                    billId = null,
                                    name = "",
                                    feed = it.feed.copy(status = SyncStatus.EXPIRED),
                                )
                            },
                    ),
                )
        storage.put("home", local)
        storage.flush()
        session = value
        language = state.language
        trayView = trayStatusView(state, trayStatus, supported, nowMs())
    }

    fun changeTrayStatus(enabled: Boolean) {
        if (!supported) return
        setTrayStatusEnabled(storage, enabled)
        trayStatus = enabled
        refreshTray()
    }

    fun refreshTray(now: Long = nowMs()) {
        if (!supported || !trayStatus) {
            trayView = null
            return
        }
        trayView = trayStatusView(runCatching { load(this) }.getOrNull(), true, true, now)
    }

    override fun enabled() = supported

    override fun requestNotifications() = Unit

    override fun test(title: String, body: String) {
        if (supported) tray.sendNotification(Notification(title, body))
    }

    override fun schedule(alerts: List<Alert>) {
        tasks.forEach { it.cancel(false) }
        tasks = alerts.map { alert ->
            timer.schedule(
                { test(alert.title, alert.body) },
                alert.at - nowMs(),
                TimeUnit.MILLISECONDS,
            )
        }
    }
}

fun main() = application {
    val tray = rememberTrayState()
    val available = remember { SystemTray.isSupported() }
    val platform = remember { DesktopPlatform(tray, available) }
    var visible by remember { mutableStateOf(true) }
    val icon = painterResource(Res.drawable.bolt)
    if (available) {
        val status = platform.trayView
        Tray(
            icon,
            tray,
            trayStatusTooltip(
                if (platform.trayStatus) status else null,
                Words(platform.language).app,
            ),
            onAction = { visible = true },
            menu = {
                Item("Azarakhsh", onClick = { visible = true })
                if (platform.trayStatus && status != null) {
                    Separator()
                    trayStatusLines(status).forEach { line ->
                        Item(line, enabled = false, onClick = {})
                    }
                }
                Separator()
                CheckboxItem(
                    Words(platform.language).trayStatus,
                    platform.trayStatus,
                ) { on ->
                    platform.changeTrayStatus(on)
                }
                Item(Words(platform.language).quit, onClick = ::exitApplication)
            },
        )
    }
    LaunchedEffect(available, platform.trayStatus) {
        if (!available || !platform.trayStatus) return@LaunchedEffect
        while (isActive) {
            platform.refreshTray()
            delay(TRAY_REFRESH_MS)
        }
    }
    Window(
        visible = visible,
        title = "Azarakhsh",
        icon = icon,
        state = rememberWindowState(width = 475.dp, height = 884.dp),
        onCloseRequest = { if (available) visible = false else exitApplication() },
    ) {
        Azarakhsh(platform)
    }
}
