package io.github.sudosz.azarakhsh

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.*
import io.github.sudosz.azarakhsh.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.*
import org.jetbrains.compose.resources.painterResource

private fun Feed.windows(day: LocalDate) =
    schedule
        ?.outages
        .orEmpty()
        .filter {
            it.start < dayStart(day.plus(1, DateTimeUnit.DAY)) && it.end > dayStart(day)
        }
        .sortedBy { it.start }

@Composable
internal fun Today(
    w: Words,
    state: Household,
    now: Long,
    index: Int,
    busy: Boolean,
    refresh: () -> Unit,
    tab: (Int) -> Unit,
    select: (Int) -> Unit,
    signIn: () -> Unit,
) {
    val place = state.places[index]
    val manual = place.useManual
    val feed = place.effectiveFeed(now)
    val stale = if (manual) false else state.offline || feed.stale(now)
    val day = tehranDate(now)
    val schedule = if (manual) feed.schedule?.takeIf { it.isValid() } else feed.schedule
    val manualUnavailable = manual && schedule == null
    val next = schedule?.outages?.filter { it.end > now }?.minByOrNull { it.start }
    val expired = schedule?.outages?.any { it.end <= now } == true
    Panel {
        Box(Modifier.fillMaxWidth().background(colors.surfaceVariant)) {
            val rtl = w.language == Language.FA
            val darkAppearance = LocalDarkAppearance.current
            Image(
                painterResource(skylineDrawable(darkAppearance)),
                null,
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .scale(if (rtl) 1f else -1f, 1f),
                contentScale = ContentScale.FillWidth,
            )
            Column(Modifier.fillMaxWidth().padding(20.dp, 20.dp, 20.dp, 130.dp)) {
                when {
                    stale -> {
                        if (
                            feed.status == SyncStatus.EXPIRED || place.issue == FetchIssue.SESSION
                        ) {
                            TextButton(onClick = signIn) {
                                Text(
                                    w.expired,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        } else {
                            Heading(if (schedule == null) w.noSchedule else w.stale)
                            Text(place.issue?.let(w::describe) ?: w.unavailable)
                        }
                    }
                    manualUnavailable -> {
                        Heading(w.noSchedule)
                        Text(w.manualTitle, color = colors.onSurfaceVariant)
                    }
                    next == null -> {
                        Heading(place.label(w, index))
                        Text(if (expired) w.expiredDisplayedWindow else w.noUpcomingOutage)
                    }
                    next.start <= now -> Heading(w.current)
                    else -> {
                        Text(
                            w.upcoming.replace("{0}", place.label(w, index)),
                            color = colors.onSurfaceVariant,
                        )
                        val minutes = (next.start - now + 59999) / 60000
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                w.num(minutes / 60),
                                fontSize = 42.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(w.hours)
                            Text(
                                w.num(minutes % 60),
                                fontSize = 42.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(w.minutes)
                        }
                    }
                }
                if (next != null) {
                    val date = tehranDate(next.start)
                    val label = if (date == day) w.today else w.date(date)
                    Text(
                        "$label · ${w.window(next)}",
                        fontWeight = FontWeight.Bold,
                        color = if (stale) colors.onSurfaceVariant else colors.primary,
                    )
                }
            }
        }
        if (!stale && !manualUnavailable) Timeline(w, now, feed.windows(day))
        HorizontalDivider(color = colors.outlineVariant)
        Row(
            Modifier.fillMaxWidth().clickable { tab(2) }.padding(18.dp, 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(painterResource(Res.drawable.ic_bell), null, Modifier.size(21.dp))
            Text(w.reminder, Modifier.weight(1f), fontSize = 14.sp)
            val offsets = place.offsets.sortedDescending().joinToString(", ") { w.num(it) }
            val remindersOn =
                state.notify && offsets.isNotEmpty() && (!manual || place.manualReminders)
            Text(
                if (remindersOn) w.before.replace("{0}", offsets) else w.off,
                fontSize = 14.sp,
            )
            Chevron()
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Heading(w.locations)
        TextButton(onClick = { tab(1) }) {
            Text(w.week)
            Chevron()
        }
    }
    Locations(w, state, day, now, index, select)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (manual) {
            Text(
                w.manualTitle,
                Modifier.weight(1f),
                color = colors.onSurfaceVariant,
                fontSize = 12.sp,
            )
        } else {
            val prefix = if (state.demo) w.sample + " · " else ""
            val last =
                schedule?.let {
                    w.date(tehranDate(it.checkedAt)) + " " + w.time(it.checkedAt)
                } ?: "—"
            Text(
                prefix + w.checked + " " + last,
                Modifier.weight(1f),
                color = colors.onSurfaceVariant,
                fontSize = 12.sp,
            )
            if (feed.status != SyncStatus.EXPIRED && place.issue != FetchIssue.SESSION)
                TextButton(onClick = refresh, enabled = !busy && !state.offline) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp)) else Text(w.refresh)
                }
        }
    }
}

@Composable
private fun Timeline(w: Words, now: Long, windows: List<Outage>) {
    val start = dayStart(tehranDate(now))
    val mark = colors.onSurface
    val active = colors.primary
    val gray = colors.onSurfaceVariant.copy(alpha = .45f)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(Modifier.padding(20.dp, 12.dp)) {
            Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                val step = 1800000L
                repeat(48) { i ->
                    val t = start + i * step
                    val planned = windows.any { it.start < t + step && it.end > t }
                    val x = (i + .5f) * size.width / 48
                    val height = (if (planned) 12 else if (i % 2 == 0) 9 else 6).dp.toPx()
                    drawLine(
                        if (planned) active else gray,
                        Offset(x, center.y - height),
                        Offset(x, center.y + height),
                        3.dp.toPx(),
                    )
                }
                val x = size.width * ((now - start) / 86400000f)
                drawLine(mark, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                drawCircle(mark, 3.dp.toPx(), Offset(x, 3.dp.toPx()))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00:00", "06:00", "12:00", "18:00", "24:00").forEach {
                    Text(w.num(it), color = colors.onSurfaceVariant, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun Chevron() {
    Icon(
        painterResource(Res.drawable.ic_back),
        null,
        Modifier.size(17.dp)
            .scale(if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f, 1f),
    )
}

@Composable
private fun Locations(
    w: Words,
    state: Household,
    day: LocalDate,
    now: Long,
    selected: Int,
    select: (Int) -> Unit,
) {
    val icons = listOf(Res.drawable.ic_home, Res.drawable.ic_work, Res.drawable.ic_heart)
    Panel {
        state.places.forEachIndexed { index, place ->
            if (index > 0)
                HorizontalDivider(
                    Modifier.padding(horizontal = 16.dp),
                    color = colors.outlineVariant,
                )
            val manual = place.useManual
            val f = place.effectiveFeed(now)
            val schedule = if (manual) f.schedule?.takeIf { it.isValid() } else f.schedule
            val outdated = if (manual) false else state.offline || f.stale(now)
            val windows = if (schedule == null) emptyList() else f.windows(day)
            val covered =
                schedule?.let {
                    dayStart(day) >= it.from && dayStart(day.plus(1, DateTimeUnit.DAY)) <= it.until
                } == true
            val label =
                when {
                    manual && schedule == null -> w.noSchedule
                    outdated -> w.stale
                    windows.isEmpty() && !covered -> w.noSchedule
                    windows.isEmpty() -> if (manual) w.noUpcomingOutage else w.empty
                    windows.all { it.end <= now } -> w.expiredDisplayedWindow
                    else -> windows.joinToString("\n") { w.window(it) }
                }
            Row(
                Modifier.fillMaxWidth().clickable { select(index) }.padding(16.dp, 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painterResource(if (state.demo) icons[index] else icons.first()),
                    null,
                    Modifier.size(22.dp),
                    tint = if (selected == index) colors.primary else colors.onSurfaceVariant,
                )
                Text(place.label(w, index), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text(
                    label,
                    Modifier.widthIn(max = 160.dp),
                    fontSize = 13.sp,
                    color =
                        if (!outdated && windows.any { it.end > now }) colors.primary
                        else colors.onSurfaceVariant,
                )
                Chevron()
            }
        }
    }
}

@Composable
internal fun CalendarPage(
    w: Words,
    platform: Platform,
    state: Household,
    now: Long,
    index: Int,
    update: (Household) -> Unit,
    select: (Int) -> Unit,
) {
    val first = tehranDate(now)
    var day by remember(first) { mutableStateOf(first) }
    Heading(w.week)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(7) { i ->
            val date = first.plus(i, DateTimeUnit.DAY)
            val tint = if (day == date) colors.background else colors.onBackground
            Column(
                Modifier.weight(1f)
                    .background(
                        if (day == date) colors.onBackground else Color.Transparent,
                        RoundedCornerShape(16.dp),
                    )
                    .clickable { day = date }
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    w.weekday(date).take(if (w.language == Language.FA) 1 else 3),
                    color = tint,
                    fontSize = 12.sp,
                )
                Text(w.dayNumber(date), fontWeight = FontWeight.Bold, color = tint)
                val marked =
                    state.places.any { place ->
                        val f = place.effectiveFeed(now)
                        val usable =
                            if (place.useManual) f.schedule?.isValid() == true
                            else !state.offline && !f.stale(now)
                        usable && f.windows(date).isNotEmpty()
                    }
                Text(
                    if (marked) "•" else " ",
                    color = if (day == date) tint else colors.primary,
                )
            }
        }
    }
    Heading(w.weekday(day) + " · " + w.date(day))
    Locations(w, state, day, now, index, select)
    if (platform.calendarExportSupported) {
        CalendarSnapshotExport(w, platform, state, index, now)
    }
    if (platform.calendarSyncSupported) {
        CalendarSyncPanel(w, platform, state, index, update)
    }
    if (platform.familyShareSupported) {
        FamilyShare(w, platform, state, index, now)
    }
    if (
        platform.telegramSendSupported &&
            !state.demo &&
            !state.offline &&
            state.places.getOrNull(index)?.let { it.account != null && !it.useManual } == true
    ) {
        TelegramSend(w, platform, state, index, now)
    }
    OutageHistoryPanel(w, platform, state, index, now, update)
    Text("Asia/Tehran", color = colors.onSurfaceVariant, fontSize = 13.sp)
}

@Composable
private fun FamilyShare(
    w: Words,
    platform: Platform,
    state: Household,
    index: Int,
    now: Long,
) {
    val place = state.places.getOrNull(index) ?: return
    key(index, place.billId) {
        val available =
            remember(state, index, now) {
                state.familyShareSnapshot(index, now) != null
            }
        var preview by remember { mutableStateOf<FamilyShareSnapshot?>(null) }
        var changed by remember { mutableStateOf(false) }
        var openFailed by remember { mutableStateOf(false) }
        var unavailable by remember { mutableStateOf(false) }
        var confirming by remember { mutableStateOf(false) }
        var confirmJob by remember { mutableStateOf<Job?>(null) }
        var generation by remember { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()
        fun dismiss() {
            generation++
            confirmJob?.cancel()
            confirmJob = null
            confirming = false
            preview = null
            changed = false
            openFailed = false
        }
        LaunchedEffect(available) {
            if (available) unavailable = false
        }
        Panel {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    w.familyShareTitle.replace("{0}", place.label(w, index)),
                    fontWeight = FontWeight.Bold,
                )
                Text(w.familyShareNote, color = colors.onSurfaceVariant, fontSize = 12.sp)
                OutlinedButton(
                    onClick = {
                        val snapshot = runCatching {
                            state.familyShareSnapshot(index, nowMs())
                        }
                            .getOrNull()
                        dismiss()
                        if (snapshot == null) {
                            unavailable = true
                        } else {
                            preview = snapshot
                            unavailable = false
                        }
                    },
                    enabled = available,
                    modifier = Modifier.heightIn(min = 44.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(w.familyShareAction, fontSize = 13.sp)
                }
                if (unavailable || !available) {
                    Text(
                        w.familyShareUnavailable,
                        color = if (unavailable) colors.error else colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        val current = preview
        if (current != null) {
            AlertDialog(
                onDismissRequest = { dismiss() },
                title = { Text(w.familyShareDialogTitle) },
                text = {
                    Column(
                        Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (changed) {
                            Text(w.familyShareChanged, color = colors.primary, fontSize = 12.sp)
                        }
                        if (openFailed) {
                            Text(w.familyShareOpenFailed, color = colors.error, fontSize = 12.sp)
                        }
                        Text(current.text, fontSize = 13.sp)
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (confirming) return@TextButton
                            val request = preview ?: return@TextButton
                            val token = ++generation
                            confirming = true
                            openFailed = false
                            confirmJob?.cancel()
                            confirmJob = scope.launch {
                                val review =
                                    try {
                                        confirmFamilyShare(platform, request, index, nowMs())
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        FamilyShareReview.Unavailable
                                    }
                                if (!isActive || token != generation) return@launch
                                confirming = false
                                confirmJob = null
                                when (review) {
                                    FamilyShareReview.Unavailable -> {
                                        dismiss()
                                        unavailable = true
                                    }
                                    is FamilyShareReview.Changed -> {
                                        preview = review.snapshot
                                        changed = true
                                        unavailable = false
                                    }
                                    is FamilyShareReview.Ready -> {
                                        val started = runCatching {
                                            platform.sharePlainText(
                                                review.snapshot.subject,
                                                review.snapshot.text,
                                            )
                                        }
                                            .getOrDefault(false)
                                        if (started) {
                                            dismiss()
                                            unavailable = false
                                        } else {
                                            openFailed = true
                                        }
                                    }
                                }
                            }
                        },
                        enabled = !confirming,
                    ) {
                        if (confirming) {
                            CircularProgressIndicator(
                                Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text(w.familyShareConfirm)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { dismiss() }) { Text(w.cancel) }
                },
            )
        }
    }
}

@Composable
private fun TelegramSend(
    w: Words,
    platform: Platform,
    state: Household,
    index: Int,
    now: Long,
) {
    val place = state.places.getOrNull(index) ?: return
    key(index, place.billId) {
        val available =
            remember(state, index, now) {
                state.familyShareSnapshot(index, now) != null
            }
        var preview by remember { mutableStateOf<FamilyShareSnapshot?>(null) }
        // Raw credentials stay in transient dialog state only; never filtered or saved.
        var draft by remember { mutableStateOf(TelegramDraft()) }
        var sending by remember { mutableStateOf(false) }
        var sendJob by remember { mutableStateOf<Job?>(null) }
        var generation by remember { mutableIntStateOf(0) }
        var changed by remember { mutableStateOf(false) }
        var invalid by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var unavailable by remember { mutableStateOf(false) }
        var sent by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        fun clearDialog() {
            generation++
            sendJob?.cancel()
            sendJob = null
            sending = false
            draft = TelegramDraft()
            preview = null
            changed = false
            invalid = false
            failed = false
        }
        LaunchedEffect(available) {
            if (available) unavailable = false
        }
        Panel {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(w.telegramTitle, fontWeight = FontWeight.Bold)
                Text(w.telegramNote, color = colors.onSurfaceVariant, fontSize = 12.sp)
                OutlinedButton(
                    onClick = {
                        val snapshot = runCatching {
                            state.familyShareSnapshot(index, nowMs())
                        }
                            .getOrNull()
                        clearDialog()
                        sent = false
                        if (snapshot == null) {
                            unavailable = true
                        } else {
                            draft = TelegramDraft()
                            preview = snapshot
                            unavailable = false
                        }
                    },
                    enabled = available && !sending,
                    modifier = Modifier.heightIn(min = 44.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(w.telegramAction, fontSize = 13.sp)
                }
                when {
                    sent -> Text(w.telegramSent, color = colors.primary, fontSize = 12.sp)
                    unavailable || !available ->
                        Text(
                            w.telegramUnavailable,
                            color = if (unavailable) colors.error else colors.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                }
            }
        }
        val current = preview
        if (current != null) {
            val invalidInput =
                (draft.token.isNotEmpty() && !draft.tokenValid) ||
                    (draft.chatId.isNotEmpty() && !draft.chatIdValid)
            AlertDialog(
                onDismissRequest = { if (!sending) clearDialog() },
                title = { Text(w.telegramTitle) },
                text = {
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (changed) {
                            Text(w.telegramChanged, color = colors.primary, fontSize = 12.sp)
                        }
                        Text(w.telegramPreview, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Text(current.text, fontSize = 13.sp)
                        OutlinedTextField(
                            value = draft.token,
                            onValueChange = { input ->
                                draft = draft.editToken(input)
                                invalid = false
                                failed = false
                            },
                            Modifier.fillMaxWidth(),
                            label = { Text(w.telegramToken, fontSize = 12.sp) },
                            maxLines = 3,
                            isError = draft.token.isNotEmpty() && !draft.tokenValid,
                            enabled = !sending,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            textStyle = MaterialTheme.typography.bodyLarge,
                        )
                        OutlinedTextField(
                            value = draft.chatId,
                            onValueChange = { input ->
                                draft = draft.editChatId(input)
                                invalid = false
                                failed = false
                            },
                            Modifier.fillMaxWidth(),
                            label = { Text(w.telegramChatId, fontSize = 12.sp) },
                            maxLines = 3,
                            isError = draft.chatId.isNotEmpty() && !draft.chatIdValid,
                            enabled = !sending,
                            visualTransformation = VisualTransformation.None,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                            textStyle =
                                MaterialTheme.typography.bodyLarge.copy(
                                    textDirection = TextDirection.Ltr,
                                ),
                        )
                        if (draft.chatIdValid) {
                            Text(
                                w.telegramRecipientLabel(draft.chatId),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                            )
                        }
                        if (invalid || invalidInput) {
                            Text(w.telegramInvalid, color = colors.error, fontSize = 12.sp)
                        }
                        if (failed) {
                            Text(w.telegramFailed, color = colors.error, fontSize = 12.sp)
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (sending) return@Button
                            val request = preview ?: return@Button
                            val requested = draft
                            if (!requested.canSend) {
                                invalid = true
                                failed = false
                                return@Button
                            }
                            invalid = false
                            failed = false
                            changed = false
                            val ticket = ++generation
                            sending = true
                            sendJob?.cancel()
                            sendJob = scope.launch {
                                val outcome =
                                    try {
                                        sendTelegramDraft(
                                            platform,
                                            telegramBot,
                                            request,
                                            index,
                                            requested,
                                            nowMs(),
                                        )
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        TelegramSendOutcome.Failed
                                    }
                                if (!isActive || ticket != generation) return@launch
                                sending = false
                                sendJob = null
                                when (outcome) {
                                    TelegramSendOutcome.Sent -> {
                                        sent = true
                                        unavailable = false
                                        clearDialog()
                                    }
                                    TelegramSendOutcome.Unavailable -> {
                                        clearDialog()
                                        unavailable = true
                                    }
                                    TelegramSendOutcome.InvalidInput -> {
                                        invalid = true
                                    }
                                    TelegramSendOutcome.Failed -> {
                                        failed = true
                                    }
                                    is TelegramSendOutcome.Changed -> {
                                        preview = outcome.snapshot
                                        changed = true
                                    }
                                }
                            }
                        },
                        enabled = !sending && draft.canSend,
                    ) {
                        if (sending) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text(w.telegramSend)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { clearDialog() }, enabled = !sending) {
                        Text(w.cancel)
                    }
                },
            )
        }
    }
}

@Composable
private fun CalendarSnapshotExport(
    w: Words,
    platform: Platform,
    state: Household,
    index: Int,
    now: Long,
) {
    val place = state.places.getOrNull(index) ?: return
    val available = remember(state, index, now) { state.calendarSnapshot(index, now) != null }
    var exporting by remember(index, place.billId) { mutableStateOf(false) }
    var outcome by remember(index, place.billId) { mutableStateOf<CalendarExportResult?>(null) }
    var unavailable by remember(index, place.billId) { mutableStateOf(false) }
    Panel {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                w.calendarExportTitle.replace("{0}", place.label(w, index)),
                fontWeight = FontWeight.Bold,
            )
            Text(
                if (place.useManual) w.calendarExportManualNote else w.calendarExportNote,
                color = colors.onSurfaceVariant,
                fontSize = 12.sp,
            )
            OutlinedButton(
                onClick = {
                    val snapshot = runCatching {
                        state.calendarSnapshot(index, nowMs())
                    }
                        .getOrNull()
                    if (snapshot == null) {
                        unavailable = true
                        outcome = null
                    } else {
                        unavailable = false
                        outcome = null
                        exporting = true
                        val started = runCatching {
                            platform.exportCalendar(snapshot.fileName, snapshot.content) { result ->
                                exporting = false
                                outcome = result
                            }
                        }
                            .isSuccess
                        if (!started) {
                            exporting = false
                            outcome = CalendarExportResult.FAILED
                        }
                    }
                },
                enabled = available && !exporting,
                modifier = Modifier.heightIn(min = 44.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(w.calendarExportAction, fontSize = 13.sp)
            }
            val status =
                when {
                    outcome == CalendarExportResult.SAVED -> w.calendarExportSaved
                    outcome == CalendarExportResult.CANCELLED -> w.calendarExportCancelled
                    outcome == CalendarExportResult.FAILED -> w.calendarExportFailed
                    unavailable || !available -> w.calendarExportUnavailable
                    else -> null
                }
            if (status != null) {
                Text(
                    status,
                    color =
                        when {
                            outcome == CalendarExportResult.FAILED -> colors.error
                            outcome == CalendarExportResult.SAVED -> colors.primary
                            else -> colors.onSurfaceVariant
                        },
                    fontSize = 12.sp,
                )
            }
        }
    }
}
