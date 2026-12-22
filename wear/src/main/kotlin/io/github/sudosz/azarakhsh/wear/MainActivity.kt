package io.github.sudosz.azarakhsh.wear

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.delay

private const val STALE_AFTER_MS = 3 * 60 * 60 * 1000L
private const val AGE_TICK_MS = 30_000L

private val Background = Color(0xFF15161A)
private val Ink = Color(0xFFF6F6F6)
private val Amber = Color(0xFFFFC367)
private val Muted = Color(0xFFA9AAB2)
private val StaleText = Color(0xFFFFD18A)
private val StaleBackground = Color(0xFF3A2A12)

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
    var state by remember { mutableStateOf(WatchState()) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(AGE_TICK_MS)
            now = System.currentTimeMillis()
        }
    }

    DisposableEffect(Unit) {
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
                state =
                    when {
                        changed != null -> state.merge(changed)
                        result.deleted -> WatchState()
                        else -> state
                    }
                now = System.currentTimeMillis()
            }
        }
        val client = runCatching { Wearable.getDataClient(context) }.getOrNull()
        if (client != null) {
            runCatching { client.addListener(listener) }
            WearData.load(client) { loaded ->
                handler.post {
                    state = state.merge(loaded)
                    now = System.currentTimeMillis()
                }
            }
        }
        onDispose {
            if (client != null) {
                runCatching { client.removeListener(listener) }
            }
        }
    }

    WearSummary(state = state, now = now)
}

@Composable
private fun WearSummary(state: WatchState, now: Long) {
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
            }
        }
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
