package io.github.sudosz.azarakhsh

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

@Composable
internal fun Field(
    label: String,
    value: String,
    length: Int,
    enabled: Boolean,
    secret: Boolean = false,
    change: (String) -> Unit,
) {
    OutlinedTextField(
        value,
        {
            val normalized = digits(it).filter { c -> c in '0'..'9' }
            if (normalized.length <= length) change(normalized)
        },
        Modifier.fillMaxWidth(),
        label = { Text(label, fontFamily = MaterialTheme.typography.bodyLarge.fontFamily) },
        shape = RoundedCornerShape(16.dp),
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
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
    existing: Account?,
    demo: () -> Unit,
    saved: List<Place>,
    connect: (List<Place>) -> Unit,
) {
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var expired by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val browser = LocalUriHandler.current
    if (!available) {
        Heading(w.app)
        Text(w.demoWarning)
        Button(demo, Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text(w.demo) }
        return
    }
    val flow = remember { Connection(provider, existing) }
    var stage by remember { mutableStateOf(flow.stage) }
    Heading(
        when (stage) {
            Connection.Stage.PHONE -> w.connect
            Connection.Stage.CODE -> w.verifyCode
            Connection.Stage.BILL -> w.pickBill
        },
    )
    when (stage) {
        Connection.Stage.PHONE -> {
            Text(w.intro)
            Field(w.phone, phone, 11, !busy) { phone = it }
            Text(w.notice, color = colors.onSurfaceVariant, fontSize = 13.sp)
        }
        Connection.Stage.CODE -> {
            Field(w.code, code, 8, !busy, secret = true) { code = it }
        }
        Connection.Stage.BILL ->
            BillPicker(
                w,
                flow,
                saved,
                busy,
                { busy = it },
                {
                    stage = flow.stage
                    expired = true
                },
                connect,
            )
    }
    if (stage != Connection.Stage.PHONE) {
        TextButton(
            {
                flow.reset()
                stage = flow.stage
                code = ""
                error = false
            },
            enabled = !busy,
        ) {
            Text(w.change)
        }
    }
    if (expired) Text(w.expired, color = colors.error)
    else if (error) Text(w.connectionError(stage), color = colors.error)
    if (stage != Connection.Stage.BILL) {
        val valid =
            when (stage) {
                Connection.Stage.PHONE -> phone.length == 11 && phone.startsWith("09")
                Connection.Stage.CODE -> code.length in 4..8
                Connection.Stage.BILL -> false
            }
        Button(
            onClick = {
                expired = false
                busy = true
                error = false
                scope.launch {
                    try {
                        when (stage) {
                            Connection.Stage.PHONE -> flow.request(phone)
                            Connection.Stage.CODE -> flow.verify(code)
                            Connection.Stage.BILL -> Unit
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
                        Connection.Stage.CODE -> w.verifyCode
                        Connection.Stage.BILL -> w.addBills
                    },
                )
        }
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
    openManual: (Int?) -> Unit,
) {
    val place = state.places[index]
    Heading(w.reminderTitle.replace("{0}", place.label(w, index)))
    if (state.demo) Text(w.demoWarning, color = colors.primary)
    Text(w.prompt)
    ReminderTimes(w, state, index, update)
    ManualRemindersPanel(w, state, index, place, update, openManual)
    if (!platform.notificationsSupported) {
        Text(w.unsupported)
        return
    }
    Panel {
        Toggle(
            if (state.places.size > 1 && !state.demo) w.allReminders else w.reminders,
            state.notify,
        ) { on ->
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
    QuietHours(w, state, index, now, update)

    Text(
        w.advancedRemindersTitle,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        modifier = Modifier.padding(top = 4.dp),
    )
    AdvancedSubsection(w, w.advancedAlertsSection) {
        Panel {
            Toggle(w.changeDetailsTitle, place.detailedChangeNotices, w.changeDetailsNote) { on ->
                update(state.withDetailedChangeNotices(index, on))
            }
        }
        Panel {
            Toggle(w.endReminderTitle, place.remindAtEnd, w.endReminderNote) { on ->
                update(state.withEndReminder(index, on))
            }
        }
        Panel {
            Toggle(w.eveningBriefingTitle, place.eveningBriefing, w.eveningBriefingNote) { on ->
                update(state.withEveningBriefing(index, on))
            }
        }
    }

    val hasTimingControls =
        platform.reminderStylesSupported ||
            platform.reminderCountdownSupported ||
            platform.reminderSnoozeSupported ||
            platform.batteryHintSupported
    if (hasTimingControls) {
        AdvancedSubsection(w, w.advancedTimingSection) {
            if (platform.reminderStylesSupported) {
                ReminderStylePicker(w, place.reminderStyle) {
                    update(state.withReminderStyle(index, it))
                }
            }
            if (platform.reminderCountdownSupported) {
                Panel {
                    Toggle(w.countdownTitle, place.showCountdown, w.countdownNote) { on ->
                        update(state.withCountdown(index, on))
                    }
                }
                Panel {
                    Toggle(
                        w.windowCountdownTitle,
                        place.showWindowCountdown,
                        w.windowCountdownNote,
                    ) { on ->
                        update(state.withWindowCountdown(index, on))
                    }
                    if (place.showWindowCountdown && 0 !in place.offsets) {
                        Text(
                            w.windowCountdownNeedsZero,
                            color = colors.error,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        )
                    }
                }
            }
            if (platform.reminderSnoozeSupported) {
                Panel {
                    Toggle(w.snoozeTitle, place.allowSnooze, w.snoozeNote) { on ->
                        update(state.withSnooze(index, on))
                    }
                }
            }
            if (platform.batteryHintSupported) {
                Panel {
                    Toggle(w.batteryHintTitle, place.batteryHint, w.batteryHintNote) { on ->
                        update(state.withBatteryHint(index, on))
                    }
                }
            }
        }
    }

    val providerActive = place.account != null && !place.useManual
    val showIntegrations = platform.taskerEventSupported && !state.demo && providerActive
    val showTasker =
        platform.taskerEventSupported && !state.demo && !state.offline && providerActive
    val showEscalation =
        platform.finalEscalationSupported && !state.demo && !state.offline && providerActive
    val hasAutomationControls =
        platform.watchRemindersSupported || showIntegrations || showTasker || showEscalation
    if (hasAutomationControls) {
        AdvancedSubsection(w, w.advancedAutomationSection) {
            if (platform.watchRemindersSupported) {
                Panel {
                    Toggle(w.watchRemindersTitle, state.watchReminders, w.watchRemindersNote) { on
                        ->
                        update(state.withWatchReminders(on))
                    }
                }
                if (state.watchReminders) {
                    Panel {
                        Toggle(
                            w.watchMirrorSuppressionTitle,
                            state.suppressWatchMirroring,
                            w.watchMirrorSuppressionNote,
                        ) { on ->
                            update(state.copy(suppressWatchMirroring = on))
                        }
                    }
                }
            }
            if (showIntegrations) {
                IntegrationPanel(w, state, index, update)
            }
            if (showTasker) {
                Panel {
                    Toggle(w.taskerEventTitle, place.taskerEvent, w.taskerEventNote) { on ->
                        update(state.withTaskerEvent(index, on))
                    }
                }
            }
            if (showEscalation) {
                Panel {
                    Toggle(
                        w.finalEscalationTitle,
                        place.finalEscalation,
                        w.finalEscalationNote,
                    ) { on ->
                        update(state.withFinalEscalation(index, on))
                    }
                }
                if (place.finalEscalation) {
                    Panel {
                        Toggle(w.finalAlarmTitle, place.finalAlarm, w.finalAlarmNote) { on ->
                            update(state.withFinalAlarm(index, on))
                        }
                        if (place.finalAlarm && place.showCountdown) {
                            Text(
                                w.finalAlarmCountdownConflict,
                                color = colors.error,
                                fontSize = 12.sp,
                                modifier =
                                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                            )
                        }
                    }
                    FinalEscalationReady(w, platform, state, index, now)
                }
            }
        }
    }
    ReminderHealth(w, platform, state, index, now)
}

@Composable
private fun ManualRemindersPanel(
    w: Words,
    state: Household,
    index: Int,
    place: Place,
    update: (Household) -> Unit,
    openManual: (Int?) -> Unit,
) {
    if (!place.useManual && place.manualSchedule == null) return
    Panel {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(w.manualTitle, fontWeight = FontWeight.Bold)
            if (place.useManual) {
                Toggle(
                    w.manualRemindersTitle,
                    place.manualReminders,
                    w.manualRemindersNote,
                ) { on ->
                    update(state.withManualReminders(index, on))
                }
            }
            OutlinedButton(
                onClick = { openManual(index) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    if (place.manualSchedule == null) w.manualSetUp else w.manualEditSchedule,
                )
            }
        }
    }
}

@Composable
private fun AdvancedSubsection(
    w: Words,
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Panel {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(
                        onClickLabel = if (expanded) w.advancedCollapse else w.advancedExpand,
                    ) {
                        expanded = !expanded
                    }
                    .semantics {
                        role = Role.Button
                        stateDescription = if (expanded) w.advancedExpanded else w.advancedCollapsed
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold)
                }
                Text(
                    if (expanded) "▾" else "▸",
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            if (expanded) {
                HorizontalDivider(color = colors.outlineVariant)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun FinalEscalationReady(
    w: Words,
    platform: Platform,
    state: Household,
    index: Int,
    now: Long,
) {
    val place = state.places.getOrNull(index) ?: return
    var revision by remember { mutableStateOf(0) }
    val acks =
        remember(revision, now, place.billId, place.feed, place.finalEscalation) {
            platform.readyAcknowledgements()
        }
    val window = state.pendingEscalationWindow(index, now)
    val ack = window?.let { state.matchingReadyAck(it, acks) }
    var failed by
        remember(index, place.billId, place.feed, place.finalEscalation, window) {
            mutableStateOf(false)
        }
    Panel {
        Column(
            Modifier.fillMaxWidth().padding(16.dp, 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (window == null) {
                Text(w.readyNone, color = colors.onSurfaceVariant, fontSize = 13.sp)
            } else {
                val windowText =
                    "${w.date(tehranDate(window.start))} " +
                        w.window(Outage("", window.start, window.end))
                Text(
                    w.readyNextWindow.replace("{0}", windowText),
                    color = colors.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                if (ack != null) {
                    Text(w.readyAcknowledged, color = colors.primary, fontSize = 13.sp)
                } else {
                    Button(
                        onClick = {
                            failed = !platform.acknowledgeReady(index, window)
                            revision++
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(w.readyAction)
                    }
                    if (failed) Text(w.readyFailure, color = colors.error, fontSize = 13.sp)
                }
            }
            Text(w.finalEscalationLimits, color = colors.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun Settings(
    w: Words,
    state: Household,
    update: (Household) -> Unit,
    chooseBill: (Int?) -> Unit,
    reminders: (Int) -> Unit,
    clear: () -> Unit,
    openManual: (Int?) -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    Heading(w.settings)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(w.languageTitle, Modifier.weight(1f))
        LanguageMenu(w) { update(state.copy(language = it)) }
    }
    if (!state.demo) ManageHomes(w, state, update, chooseBill, reminders, openManual)
    Panel {
        ThemePicker(w, state.theme) { update(state.withTheme(it)) }
        if (state.demo) {
            HorizontalDivider(color = colors.outlineVariant)
            Toggle(w.offline, state.offline, w.demoWarning) { update(state.copy(offline = it)) }
        }
    }
    SettingsCredit()
    OutlinedButton(
        onClick = { confirm = true },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
        border = BorderStroke(1.dp, colors.error),
    ) {
        Text(
            w.disconnect,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(w.disconnect) },
            text = { Text(w.confirm) },
            confirmButton = {
                TextButton(clear) { Text(w.disconnect, color = colors.error) }
            },
            dismissButton = { TextButton({ confirm = false }) { Text(w.cancel) } },
        )
    }
}

/** Keeps Latin attribution lines centered and Bidi-correct in every interface direction. */
@Composable
private fun SettingsCredit() {
    val linkStyles =
        TextLinkStyles(
            style =
                SpanStyle(
                    color = colors.primary,
                    fontWeight = FontWeight.Bold,
                    textDecoration = TextDecoration.Underline,
                ),
        )
    val latinCentered = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            settingsCreditAnnotatedString(linkStyles),
            Modifier.fillMaxWidth(),
            color = colors.onSurfaceVariant,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            style = latinCentered,
        )
        Text(
            SETTINGS_CODE_LICENSE,
            Modifier.fillMaxWidth(),
            color = colors.onSurfaceVariant,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            style = latinCentered,
        )
        Text(
            SETTINGS_FONT_LICENSE,
            Modifier.fillMaxWidth(),
            color = colors.onSurfaceVariant,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            style = latinCentered,
        )
    }
}

internal fun settingsCreditAnnotatedString(linkStyles: TextLinkStyles? = null): AnnotatedString =
    buildAnnotatedString {
        append(SETTINGS_CREDIT_PREFIX)
        withLink(LinkAnnotation.Url(SETTINGS_AUTHOR_URL, linkStyles)) {
            append(SETTINGS_AUTHOR)
        }
    }
