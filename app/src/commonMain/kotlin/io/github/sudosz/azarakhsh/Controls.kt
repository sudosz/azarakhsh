package io.github.sudosz.azarakhsh

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

@Composable
private fun Languages(w: Words, change: (Language) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Language.entries.forEach { lang ->
            FilterChip(
                selected = w.language == lang,
                onClick = { change(lang) },
                label = { Text(lang.label) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            )
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    length: Int,
    enabled: Boolean,
    secret: Boolean = false,
    change: (String) -> Unit,
) {
    OutlinedTextField(
        value,
        { change(digits(it).filter { c -> c in '0'..'9' }.take(length)) },
        Modifier.fillMaxWidth(),
        label = { Text(label) },
        enabled = enabled,
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = if (secret) KeyboardType.NumberPassword else KeyboardType.Number,
            ),
        visualTransformation =
            if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
internal fun SignIn(
    w: Words,
    available: Boolean,
    reconnect: Boolean,
    cancel: () -> Unit,
    language: (Language) -> Unit,
    demo: () -> Unit,
    connect: (Place) -> Unit,
) {
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var bill by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf(Connection.Stage.PHONE) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val browser = LocalUriHandler.current
    Languages(w, language)
    if (!available) {
        Heading(w.app)
        Text(w.demoWarning)
        Button(demo, Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text(w.demo) }
        return
    }
    val flow = remember { Connection(provider) }
    Heading(w.connect)
    Text(w.intro)
    when (stage) {
        Connection.Stage.PHONE -> {
            Field(w.phone, phone, 11, !busy) { phone = it }
            Text(w.notice, color = colors.onSurfaceVariant, fontSize = 13.sp)
        }
        Connection.Stage.CODE -> {
            Field(w.code, code, 8, !busy, secret = true) { code = it }
            Field(w.bill, bill, 13, !busy) { bill = it }
        }
        Connection.Stage.SCHEDULE -> Unit
    }
    if (stage != Connection.Stage.PHONE) {
        TextButton(
            {
                flow.reset()
                stage = flow.stage
                code = ""
                bill = ""
                error = false
            },
            enabled = !busy,
        ) {
            Text(w.change)
        }
    }
    if (error) Text(w.connectionError(stage), color = colors.error)
    val valid =
        when (stage) {
            Connection.Stage.PHONE -> phone.length == 11 && phone.startsWith("09")
            Connection.Stage.CODE -> code.length in 4..8 && bill.length == 13
            Connection.Stage.SCHEDULE -> true
        }
    Button(
        onClick = {
            busy = true
            error = false
            scope.launch {
                try {
                    if (stage == Connection.Stage.PHONE) {
                        flow.request(phone)
                    } else {
                        val home = flow.connect(code, bill)
                        if (home == null) error = true else connect(home)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = true
                } finally {
                    stage = flow.stage
                    if (stage != Connection.Stage.CODE) code = ""
                    busy = false
                }
            }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        enabled = valid && !busy,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp))
        else
            Text(
                when (stage) {
                    Connection.Stage.PHONE -> w.send
                    Connection.Stage.CODE -> w.connect
                    Connection.Stage.SCHEDULE -> w.refresh
                },
            )
    }
    OutlinedButton(
        if (reconnect) cancel else demo,
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        enabled = !busy,
    ) {
        Text(if (reconnect) w.cancel else w.demo)
    }
    var browserError by remember { mutableStateOf(false) }
    TextButton({
        browserError =
            runCatching { browser.openUri("https://bargheman.com/profile/blackout/my-blackouts") }
                .isFailure
    }) {
        Text(w.open)
    }
    if (browserError) Text(w.browserError, color = colors.error)
}

@Composable
private fun Toggle(
    title: String,
    checked: Boolean,
    detail: String? = null,
    change: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable { change(!checked) }.padding(16.dp, 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            detail?.let { Text(it, color = colors.onSurfaceVariant, fontSize = 13.sp) }
        }
        Switch(checked, change)
    }
}

@Composable
internal fun Reminders(
    w: Words,
    platform: Platform,
    state: Household,
    index: Int,
    now: Long,
    update: (Household) -> Unit,
) {
    val place = state.places[index]
    val next = place.feed.schedule?.outages?.filter { it.start > now }?.minByOrNull { it.start }
    Heading(w.reminderTitle.replace("{0}", w.place(index)))
    if (state.demo) Text(w.demoWarning, color = colors.primary)
    Text(w.prompt)
    Panel {
        listOf(60, 30, 15, 5).forEach { minutes ->
            val time = next?.let { w.time(it.start - minutes * 60000L) }
            Toggle(w.before.replace("{0}", w.num(minutes)), minutes in place.offsets, time) { on ->
                val offsets = if (on) place.offsets + minutes else place.offsets - minutes
                update(
                    state.copy(
                        places =
                            state.places.toMutableList().apply {
                                set(index, place.copy(offsets = offsets))
                            },
                    ),
                )
            }
        }
    }
    if (!platform.notificationsSupported) {
        Text(w.unsupported)
        return
    }
    Panel {
        Toggle(w.reminders, state.notify) { on ->
            update(state.copy(notify = on, testAt = null))
            if (on && !platform.enabled()) platform.requestNotifications()
        }
    }
    if (platform.approximate) Text(w.approximate, color = colors.onSurfaceVariant)
    if (!platform.enabled()) {
        OutlinedButton(platform::requestNotifications) { Text(w.enable) }
    } else {
        if (state.demo && state.notify) {
            val pending = (state.testAt ?: 0L) > now
            Button({
                update(state.copy(testAt = if (pending) null else nowMs() + 60_000))
            }) {
                Text(if (pending) w.cancelTest else w.testLater)
            }
            if (pending) Text(w.testHint)
        }
        OutlinedButton({ platform.test(w.app, w.testBody) }) { Text(w.test) }
    }
}

@Composable
internal fun Settings(w: Words, state: Household, update: (Household) -> Unit, clear: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Heading(w.settings)
    Text(w.languageTitle)
    Languages(w) { update(state.copy(language = it)) }
    Panel {
        Toggle(w.light, state.light) { update(state.copy(light = it)) }
        if (state.demo)
            Toggle(w.offline, state.offline, w.demoWarning) { update(state.copy(offline = it)) }
    }
    if (!state.demo) {
        state.places.firstOrNull()?.lastBackgroundSync?.let { at ->
            Text(
                "${w.backgroundSync} · ${w.date(tehranDate(at))} ${w.time(at)}",
                color = colors.onSurfaceVariant,
                fontSize = 13.sp,
            )
        }
    }
    Text(w.credit.replace("{0}", "sudosz") + " · GPL-3.0-only", color = colors.onSurfaceVariant)
    Text("Vazirmatn · SIL OFL 1.1", color = colors.onSurfaceVariant, fontSize = 13.sp)
    TextButton({ confirm = true }) { Text(w.disconnect, color = colors.error) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(w.disconnect) },
            text = { Text(w.confirm) },
            confirmButton = { TextButton(clear) { Text(w.disconnect) } },
            dismissButton = { TextButton({ confirm = false }) { Text(w.cancel) } },
        )
    }
}
