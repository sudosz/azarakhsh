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

@Composable
fun Azarakhsh(platform: Platform, resume: Int = 0) {
    val initial = remember { runCatching { load(platform) } }
    var state by remember { mutableStateOf(initial.getOrDefault(Household())) }
    var now by remember { mutableLongStateOf(nowMs()) }
    var tab by remember { mutableIntStateOf(0) }
    var place by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var accountIndex by remember { mutableStateOf<Int?>(null) }
    var reconnect by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(initial.isFailure) }
    val words = Words(state.language)
    val scope = rememberCoroutineScope()
    fun set(value: Household) {
        try {
            save(platform, value)
            state = value
            error = false
            if (place !in state.places.indices) place = 0
            if (state.places.isEmpty()) {
                tab = 0
                reconnect = false
                accountIndex = null
            }
        } catch (e: Exception) {
            error = true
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
                                if (i == 2 || state.offline) p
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
                state = load(platform)
                if (place !in state.places.indices) place = 0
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
    LaunchedEffect(platform, state.places.map { it.billId }) {
        var lastAttempt = 0L
        while (isActive) {
            now = nowMs()
            if (!state.demo && !busy && state.places.isNotEmpty()) {
                val saved = runCatching { load(platform) }.getOrNull()
                if (saved == null) {
                    error = true
                    delay(15000)
                    continue
                }
                state = saved
                if (now - lastAttempt > 3600000 && state.needsRefresh(now)) {
                    lastAttempt = now
                    check()
                }
            }
            delay(15000)
        }
    }
    val theme =
        if (state.light)
            lightColorScheme(
                secondaryContainer = Color(0xffffe5c1),
                onSecondaryContainer = Color(0xff683507),
                primary = Color(0xff884609),
                onPrimary = Color.White,
                background = Color(0xfff6f5f1),
                onBackground = Color(0xff1b1c20),
                surface = Color.White,
                onSurface = Color(0xff1b1c20),
                surfaceVariant = Color(0xffeae7df),
                onSurfaceVariant = Color(0xff585a63),
                outlineVariant = Color(0xffe4e3df),
            )
        else
            darkColorScheme(
                secondaryContainer = Color(0xff49331d),
                onSecondaryContainer = Color(0xffffc367),
                primary = Color(0xffffc367),
                onPrimary = Color(0xff161614),
                background = Color(0xff101113),
                onBackground = Color(0xfff6f6f6),
                surface = Color(0xff1b1d20),
                onSurface = Color(0xfff6f6f6),
                surfaceVariant = Color(0xff25282d),
                onSurfaceVariant = Color(0xffb5b7bd),
                outlineVariant = Color(0xff303236),
            )
    val font = FontFamily(Font(Res.font.vazir_regular), Font(Res.font.vazir_bold, FontWeight.Bold))
    val rtl = state.language == Language.FA
    CompositionLocalProvider(
        LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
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
                            Header(words, now, state.demo, ready) { set(state.copy(language = it)) }
                            if (error) Text(words.invalid, color = colors.error)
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
                                        val current = runCatching { load(platform) }.getOrNull()
                                        if (current == null) {
                                            error = true
                                            return@SignIn
                                        }
                                        set(current.withHomes(connected))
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
                                        CalendarPage(words, state, now) {
                                            place = it
                                            tab = 0
                                        }
                                    2 -> Reminders(words, platform, state, place, now, ::set)
                                    3 ->
                                        Settings(
                                            words,
                                            state,
                                            ::set,
                                            {
                                                accountIndex = it
                                                reconnect = true
                                            },
                                            {
                                                place = it
                                                tab = 2
                                            },
                                        ) {
                                            set(state.reset())
                                            tab = 0
                                            place = 0
                                        }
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
