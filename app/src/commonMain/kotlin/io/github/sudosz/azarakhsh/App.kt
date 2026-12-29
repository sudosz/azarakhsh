package io.github.sudosz.azarakhsh

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import io.github.sudosz.azarakhsh.resources.*
import kotlinx.coroutines.*
import org.jetbrains.compose.resources.*

internal val colors
    @Composable get() = MaterialTheme.colorScheme

private data class ManualEditorTarget(val index: Int?)

@Composable
fun Azarakhsh(platform: Platform, resume: Int = 0) {
    val initial = remember { readHousehold(platform) }
    var state by remember {
        mutableStateOf(
            (initial as? HouseholdRead.Loaded)?.value ?: Household(theme = ThemeMode.SYSTEM),
        )
    }
    var now by remember { mutableLongStateOf(nowMs()) }
    var tab by remember { mutableIntStateOf(0) }
    var place by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var accountIndex by remember { mutableStateOf<Int?>(null) }
    var reconnect by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(initial is HouseholdRead.Failed) }
    var loadFailed by remember { mutableStateOf(initial is HouseholdRead.Failed) }
    var manualEditor by remember { mutableStateOf<ManualEditorTarget?>(null) }
    var pendingManualUse by remember { mutableStateOf<Pair<Int, ManualSchedule>?>(null) }
    var pendingSaveFailed by remember { mutableStateOf(false) }
    var scheduleWarning by remember { mutableStateOf(false) }
    val words = Words(state.language)
    val scope = rememberCoroutineScope()

    // A failed load blocks every write until a later read succeeds, so a transient read error can
    // never persist an empty household over real saved data.
    fun set(value: Household): Boolean {
        if (loadFailed) {
            error = true
            return false
        }
        return try {
            scheduleWarning = saveInteractive(platform, value) == SaveOutcome.SCHEDULING_FAILED
            state = value
            error = false
            if (place !in state.places.indices) place = 0
            if (state.places.isEmpty()) {
                tab = 0
                reconnect = false
                accountIndex = null
                manualEditor = null
                pendingManualUse = null
            }
            true
        } catch (e: Exception) {
            error = true
            false
        }
    }
    suspend fun check(onlyBill: String? = null) {
        if (busy) return
        busy = true
        try {
            if (state.demo) {
                set(
                    state.copy(
                        places =
                            state.places.mapIndexed { i, p ->
                                if (i == 2 || state.offline || p.useManual) p
                                else
                                    p.copy(
                                        feed =
                                            p.feed.copy(
                                                schedule =
                                                    p.feed.schedule?.copy(checkedAt = nowMs()),
                                            ),
                                    )
                            },
                    ),
                )
            } else {
                sync(platform, onlyBill = onlyBill)
                when (val current = readHousehold(platform)) {
                    is HouseholdRead.Loaded -> {
                        loadFailed = false
                        state = current.value
                        if (place !in state.places.indices) place = 0
                    }
                    is HouseholdRead.Absent -> error = true
                    else -> {
                        // A failed read blocks writes and keeps the retry loop running.
                        error = true
                        loadFailed = true
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        } finally {
            busy = false
        }
    }
    LaunchedEffect(platform, resume) {
        runCatching { refresh(platform) }.onFailure { error = true }
    }
    LaunchedEffect(platform, state.places.map { it.billId }, loadFailed) {
        var lastAttempt = 0L
        while (isActive) {
            now = nowMs()
            if (!state.demo && !busy && (state.places.isNotEmpty() || loadFailed)) {
                when (val read = runCatching { readHousehold(platform) }.getOrNull()) {
                    is HouseholdRead.Loaded -> {
                        loadFailed = false
                        error = false
                        state = read.value
                        if (now - lastAttempt > 3600000 && state.needsRefresh(now)) {
                            lastAttempt = now
                            check()
                        }
                    }
                    is HouseholdRead.Absent -> {
                        // Nothing persisted yet: the empty first-run state is real and writable.
                        loadFailed = false
                        error = false
                    }
                    else -> {
                        // Transient read error: keep retrying, never treat it as empty.
                        loadFailed = true
                        error = true
                        delay(15000)
                        continue
                    }
                }
            }
            delay(15000)
        }
    }
    val darkAppearance = resolvedDarkAppearance(state.theme)
    val theme = appColorScheme(darkAppearance)
    val font = FontFamily(Font(Res.font.vazir_regular), Font(Res.font.vazir_bold, FontWeight.Bold))
    val rtl = state.language == Language.FA
    CompositionLocalProvider(
        LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
        LocalDarkAppearance provides darkAppearance,
    ) {
        MaterialTheme(
            colorScheme = theme,
            typography =
                Typography(
                    bodyLarge = TextStyle(fontFamily = font, fontSize = 15.sp),
                    bodyMedium = TextStyle(fontFamily = font, fontSize = 14.sp),
                    bodySmall = TextStyle(fontFamily = font, fontSize = 12.sp),
                    labelMedium = TextStyle(fontFamily = font, fontSize = 12.sp),
                    labelSmall = TextStyle(fontFamily = font, fontSize = 11.sp),
                    labelLarge =
                        TextStyle(
                            fontFamily = font,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                ),
        ) {
            Surface(Modifier.fillMaxSize(), color = colors.background) {
                val editorTarget = manualEditor
                if (editorTarget != null) {
                    val editorPlace = editorTarget.index?.let { state.places.getOrNull(it) }
                    val initial = editorPlace?.manualSchedule ?: ManualSchedule()
                    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                        key(editorTarget.index == null, editorTarget.index) {
                            ManualEditor(
                                w = words,
                                initial = initial,
                                onSave = { schedule ->
                                    val index = editorTarget.index
                                    if (index == null) {
                                        val next = state.addManualHome("", schedule)
                                        if (next !== state && set(next)) {
                                            place = next.places.lastIndex
                                            tab = 0
                                            manualEditor = null
                                            true
                                        } else {
                                            false
                                        }
                                    } else {
                                        val currentPlace = state.places.getOrNull(index)
                                        if (currentPlace == null) {
                                            // Never close the editor over an unsaved draft.
                                            false
                                        } else if (!currentPlace.useManual) {
                                            pendingManualUse = index to schedule
                                            true
                                        } else {
                                            val saved =
                                                set(state.withManualSchedule(index, schedule))
                                            if (saved) {
                                                place = index
                                                manualEditor = null
                                            }
                                            saved
                                        }
                                    }
                                },
                                onCancel = {
                                    manualEditor = null
                                    pendingManualUse = null
                                    pendingSaveFailed = false
                                },
                            )
                        }
                    }
                    val pending = pendingManualUse
                    if (pending != null) {
                        AlertDialog(
                            onDismissRequest = {
                                pendingManualUse = null
                                pendingSaveFailed = false
                            },
                            title = { Text(words.manualUseTitle) },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(words.manualUseBody)
                                    if (pendingSaveFailed) {
                                        Text(
                                            words.manualSaveFailed,
                                            color = colors.error,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        val applied =
                                            state.withManualSchedule(pending.first, pending.second)
                                        if (applied !== state) {
                                            if (set(applied)) {
                                                place = pending.first
                                                pendingManualUse = null
                                                manualEditor = null
                                                pendingSaveFailed = false
                                            } else {
                                                pendingSaveFailed = true
                                            }
                                        } else {
                                            // Nothing was applied: keep the dialog and the draft.
                                            pendingSaveFailed = true
                                        }
                                    },
                                ) {
                                    Text(words.manualUseConfirm)
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = {
                                        pendingManualUse = null
                                        pendingSaveFailed = false
                                    },
                                ) {
                                    Text(words.cancel)
                                }
                            },
                        )
                    }
                } else {
                    Column(
                        Modifier.safeDrawingPadding().imePadding(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val selected = state.places.getOrNull(place)
                        val ready = selected != null && !reconnect
                        key(tab, ready) {
                            val scroll = rememberScrollState()
                            Column(
                                Modifier.weight(1f)
                                    .widthIn(max = 520.dp)
                                    .fillMaxWidth()
                                    .verticalScroll(scroll)
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Header(words, now, state.demo, ready) {
                                    set(state.copy(language = it))
                                }
                                if (error) Text(words.invalid, color = colors.error)
                                if (scheduleWarning) {
                                    Text(words.remindersNotScheduled, color = colors.error)
                                }
                                if (!ready) {
                                    SignIn(
                                        words,
                                        platform.canConnect,
                                        reconnect,
                                        { reconnect = false },
                                        accountIndex?.let { state.places.getOrNull(it)?.account },
                                        { set(state.simulate(nowMs())) },
                                        state.places,
                                        { connected ->
                                            val base = readHousehold(platform).orEmptyIfAbsent()
                                            if (base == null) {
                                                error = true
                                                loadFailed = true
                                                return@SignIn
                                            }
                                            loadFailed = false
                                            set(base.withHomes(connected))
                                            if (error) return@SignIn
                                            place =
                                                state.places
                                                    .indexOfFirst {
                                                        it.billId == connected.first().billId
                                                    }
                                                    .coerceAtLeast(0)
                                            tab = 0
                                            reconnect = false
                                        },
                                    )
                                } else {
                                    when (tab) {
                                        0 ->
                                            Today(
                                                words,
                                                state,
                                                now,
                                                place,
                                                busy,
                                                { scope.launch { check(selected?.billId) } },
                                                { tab = it },
                                                { place = it },
                                                {
                                                    accountIndex = null
                                                    reconnect = true
                                                },
                                            )
                                        1 ->
                                            CalendarPage(
                                                words,
                                                platform,
                                                state,
                                                now,
                                                place,
                                                ::set,
                                            ) {
                                                place = it
                                                tab = 0
                                            }
                                        2 ->
                                            Reminders(words, platform, state, place, now, ::set) {
                                                manualEditor = ManualEditorTarget(it)
                                            }
                                        3 ->
                                            Settings(
                                                w = words,
                                                state = state,
                                                update = ::set,
                                                chooseBill = {
                                                    accountIndex = it
                                                    reconnect = true
                                                },
                                                reminders = {
                                                    place = it
                                                    tab = 2
                                                },
                                                clear = {
                                                    set(state.reset())
                                                    tab = 0
                                                    place = 0
                                                },
                                                openManual = {
                                                    manualEditor = ManualEditorTarget(it)
                                                },
                                            )
                                    }
                                }
                            }
                        }
                        if (ready) Tabs(words, tab) { tab = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(
    w: Words,
    now: Long,
    demo: Boolean,
    ready: Boolean,
    language: (Language) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(Res.drawable.bolt), null, Modifier.size(33.dp), tint = colors.primary)
        Spacer(Modifier.width(8.dp))
        Text(w.app, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 22.sp)
        if (!ready) {
            LanguageMenu(w, language)
            return@Row
        }
        if (demo)
            Text(
                w.sample,
                Modifier.padding(horizontal = 8.dp),
                color = colors.primary,
                fontSize = 12.sp,
            )
        val today = tehranDate(now)
        Text(
            w.weekday(today) + " · " + w.date(today),
            color = colors.onSurfaceVariant,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun Tabs(w: Words, tab: Int, select: (Int) -> Unit) {
    val icons =
        listOf(
            Res.drawable.ic_home,
            Res.drawable.ic_calendar,
            Res.drawable.ic_bell,
            Res.drawable.ic_sliders,
        )
    HorizontalDivider(color = colors.outlineVariant)
    Row(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
        listOf(w.today, w.calendar, w.reminders, w.settings).forEachIndexed { i, name ->
            val tint = if (tab == i) colors.onBackground else colors.onSurfaceVariant
            Column(
                Modifier.weight(1f).clickable { select(i) }.padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(painterResource(icons[i]), null, Modifier.size(23.dp), tint = tint)
                Text(
                    name,
                    color = tint,
                    fontSize = 12.sp,
                    fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal,
                )
                Spacer(
                    Modifier.size(16.dp, 3.dp)
                        .background(if (tab == i) colors.primary else Color.Transparent),
                )
            }
        }
    }
}

@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surface),
        content = content,
    )
}

@Composable
internal fun Heading(text: String) = Text(text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
