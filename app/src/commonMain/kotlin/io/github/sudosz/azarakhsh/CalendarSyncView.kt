package io.github.sudosz.azarakhsh

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Small per-home opt-in calendar sync panel. Permission is requested only inside explicit button
 * actions; opting out persists only the preference and never touches calendar events.
 */
@Composable
internal fun CalendarSyncPanel(
    w: Words,
    platform: Platform,
    state: Household,
    index: Int,
    update: (Household) -> Unit,
) {
    if (!platform.calendarSyncSupported) return
    if (state.demo || state.offline) return
    val place = state.places.getOrNull(index) ?: return
    if (place.account == null || place.useManual) return
    key(index, place.billId) {
        val currentState by rememberUpdatedState(state)
        var busy by remember { mutableStateOf(false) }
        var calendars by remember { mutableStateOf<List<WritableCalendar>?>(null) }
        var outcome by remember { mutableStateOf<CalendarSyncResult?>(null) }
        var noWritable by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()

        fun clearFeedback() {
            outcome = null
            noWritable = false
        }

        fun chooseCalendar() {
            if (busy) return
            busy = true
            clearFeedback()
            scope.launch {
                try {
                    val backend = platform.calendarSyncBackend()
                    if (backend == null) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                        return@launch
                    }
                    val granted = requestCalendarAccess(backend)
                    if (!granted) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.PERMISSION_REQUIRED)
                        return@launch
                    }
                    val list = listWritableCalendars(backend)
                    if (list == null) {
                        outcome =
                            CalendarSyncResult(
                                if (!backend.hasCalendarPermission())
                                    CalendarSyncStatus.PERMISSION_REQUIRED
                                else CalendarSyncStatus.FAILED,
                            )
                    } else if (list.isEmpty()) {
                        noWritable = true
                    } else {
                        calendars = list
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                } finally {
                    busy = false
                }
            }
        }

        fun syncNow() {
            if (busy) return
            busy = true
            clearFeedback()
            val key = place.calendarSyncKey()
            val selectedId = place.calendarSyncId
            scope.launch {
                try {
                    val backend = platform.calendarSyncBackend()
                    if (backend == null || key == null || selectedId == null) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                        return@launch
                    }
                    val granted = requestCalendarAccess(backend)
                    if (!granted) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.PERMISSION_REQUIRED)
                        return@launch
                    }
                    val latest = loadLatestHousehold(platform)
                    if (latest == null) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                        return@launch
                    }
                    val latestIndex = latest.places.indexOfFirst { it.calendarSyncKey() == key }
                    val latestPlace = latest.places.getOrNull(latestIndex)
                    if (latestIndex < 0 || latestPlace == null || !latestPlace.calendarSync) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.DISABLED)
                        return@launch
                    }
                    if (
                        latestPlace.calendarSyncId != selectedId ||
                            !latestPlace.hasSameCalendarSelection(place)
                    ) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                        return@launch
                    }
                    outcome =
                        reconcileCalendarSync(
                            latest,
                            nowMs(),
                            backend,
                            onlyIndex = latestIndex,
                            currentHousehold = { load(platform) },
                        )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                } finally {
                    busy = false
                }
            }
        }

        fun selectCalendar(calendar: WritableCalendar) {
            calendars = null
            if (busy) return
            val next = currentState.withCalendarSyncEnabled(index, calendar)
            if (next == currentState) {
                outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                return
            }
            val key = place.calendarSyncKey()
            update(next)
            busy = true
            clearFeedback()
            scope.launch {
                try {
                    val backend = platform.calendarSyncBackend()
                    if (backend == null || key == null) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                        return@launch
                    }
                    val latest = loadLatestHousehold(platform)
                    if (latest == null) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                        return@launch
                    }
                    val latestIndex = latest.places.indexOfFirst { it.calendarSyncKey() == key }
                    val latestPlace = latest.places.getOrNull(latestIndex)
                    if (
                        latestIndex < 0 ||
                            latestPlace == null ||
                            !latestPlace.calendarSync ||
                            !latestPlace.matchesCalendarSelection(calendar)
                    ) {
                        outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                        return@launch
                    }
                    outcome =
                        reconcileCalendarSync(
                            latest,
                            nowMs(),
                            backend,
                            onlyIndex = latestIndex,
                            currentHousehold = { load(platform) },
                        )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    outcome = CalendarSyncResult(CalendarSyncStatus.FAILED)
                } finally {
                    busy = false
                }
            }
        }

        Panel {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    w.calendarSyncTitle.replace("{0}", place.label(w, index)),
                    fontWeight = FontWeight.Bold,
                )
                Text(w.calendarSyncNote, color = colors.onSurfaceVariant, fontSize = 12.sp)
                if (place.calendarSync) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = !busy) {
                                calendars = null
                                clearFeedback()
                                update(currentState.withCalendarSyncDisabled(index))
                                outcome = CalendarSyncResult(CalendarSyncStatus.DISABLED)
                            }
                            .heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(w.calendarSyncEnableLabel, fontSize = 13.sp)
                            if (place.calendarSyncName.isNotBlank()) {
                                Text(
                                    w.calendarSyncSelected.replace("{0}", place.calendarSyncName),
                                    color = colors.onSurfaceVariant,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        Switch(checked = true, onCheckedChange = null, enabled = !busy)
                    }
                    OutlinedButton(
                        onClick = { syncNow() },
                        enabled = !busy,
                        modifier = Modifier.heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text(w.calendarSyncNow, fontSize = 13.sp)
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = { chooseCalendar() },
                        enabled = !busy,
                        modifier = Modifier.heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text(w.calendarSyncChoose, fontSize = 13.sp)
                        }
                    }
                }
                val result = outcome
                val message =
                    when {
                        result != null -> w.calendarSyncStatusText(result.status)
                        noWritable -> w.calendarSyncNoWritable
                        else -> null
                    }
                if (message != null) {
                    val error =
                        noWritable ||
                            result?.status == CalendarSyncStatus.PERMISSION_REQUIRED ||
                            result?.status == CalendarSyncStatus.CALENDAR_UNAVAILABLE ||
                            result?.status == CalendarSyncStatus.MAPPING_UNAVAILABLE ||
                            result?.status == CalendarSyncStatus.FAILED
                    Text(
                        message,
                        color =
                            when {
                                error -> colors.error
                                result?.status == CalendarSyncStatus.SYNCED -> colors.primary
                                else -> colors.onSurfaceVariant
                            },
                        fontSize = 12.sp,
                    )
                }
            }
        }
        val options = calendars
        if (options != null) {
            AlertDialog(
                onDismissRequest = { if (!busy) calendars = null },
                title = { Text(w.calendarSyncChooseTitle) },
                text = {
                    Column(
                        Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        options.forEach { calendar ->
                            OutlinedButton(
                                onClick = { selectCalendar(calendar) },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                            ) {
                                Text(calendar.displayName, fontSize = 13.sp)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { calendars = null }, enabled = !busy) {
                        Text(w.cancel)
                    }
                },
            )
        }
    }
}

private suspend fun loadLatestHousehold(platform: Platform): Household? =
    withContext(Dispatchers.Default) {
        try {
            load(platform)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
