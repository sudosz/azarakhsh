package io.github.sudosz.azarakhsh

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Compact per-home history panel. Reports are always entered explicitly by the user; the schedule
 * never pre-selects or infers an observed status, and nothing is sent outside local sealed state.
 */
@Composable
internal fun OutageHistoryPanel(
    w: Words,
    platform: Platform,
    state: Household,
    index: Int,
    now: Long,
    update: (Household) -> Unit,
) {
    if (!platform.outageHistorySupported || state.demo || state.offline) return
    val place = state.places.getOrNull(index) ?: return
    if (place.account == null || place.useManual) return
    key(index, place.billId) {
        var confirmClear by remember { mutableStateOf(false) }
        var confirmDisable by remember { mutableStateOf(false) }
        val activeWindow =
            if (platform.chargingLossClueSupported) {
                state.activeChargingLossWindow(index, now)
            } else {
                null
            }
        var clueState by remember { mutableStateOf(ChargingLossState()) }
        val currentState by rememberUpdatedState(state)
        DisposableEffect(platform, activeWindow) {
            clueState = clueState.syncChargingLossWindow(activeWindow)
            val close =
                platform.watchChargingLossClue(
                    household = state,
                    placeIndex = index,
                    now = now,
                    onPlugged = { plugged ->
                        clueState = clueState.onPluggedSignal(currentState, index, nowMs(), plugged)
                    },
                    onReset = { clueState = clueState.resetChargingLoss() },
                )
            onDispose { close?.invoke() }
        }
        val requestToggle: (Boolean) -> Unit = { on ->
            if (state.outageHistoryDisableNeedsConfirmation(index, on)) {
                confirmDisable = true
            } else {
                update(state.withOutageHistoryEnabled(index, on))
            }
        }
        val windows = place.reportableOutageWindows(now)
        val entries =
            place.history.sortedWith(
                compareByDescending<OutageHistoryEntry> { it.start }.thenByDescending { it.end },
            )
        val olderEntries = entries.filter { entry ->
            windows.none { it.start == entry.start && it.end == entry.end }
        }
        Panel {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    w.outageHistoryTitle.replace("{0}", place.label(w, index)),
                    fontWeight = FontWeight.Bold,
                )
                Text(w.outageHistoryNote, color = colors.onSurfaceVariant, fontSize = 12.sp)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { requestToggle(!place.historyEnabled) }
                        .heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(w.outageHistoryEnable, Modifier.weight(1f), fontSize = 13.sp)
                    Switch(
                        checked = place.historyEnabled,
                        onCheckedChange = requestToggle,
                    )
                }
                if (place.historyEnabled) {
                    if (platform.chargingLossClueSupported) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    update(
                                        state.withChargingLossClue(index, !place.chargingLossClue),
                                    )
                                }
                                .heightIn(min = 44.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(w.outageHistoryClueEnable, Modifier.weight(1f), fontSize = 13.sp)
                            Switch(
                                checked = place.chargingLossClue,
                                onCheckedChange = { on ->
                                    update(state.withChargingLossClue(index, on))
                                },
                            )
                        }
                        if (place.chargingLossClue) {
                            Text(
                                w.outageHistoryClueNote,
                                color = colors.onSurfaceVariant,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    if (
                        activeWindow != null &&
                            clueState.window == activeWindow &&
                            clueState.clueVisible
                    ) {
                        Column(
                            Modifier.fillMaxWidth()
                                .background(colors.surfaceVariant, RoundedCornerShape(12.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(w.outageHistoryCluePrompt, fontSize = 12.sp)
                            TextButton({ clueState = clueState.dismissChargingLossClue() }) {
                                Text(
                                    w.outageHistoryClueDismiss,
                                    color = colors.primary,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                    Text(
                        w.outageHistoryWindows,
                        color = colors.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (windows.isEmpty()) {
                        Text(
                            w.outageHistoryNone,
                            color = colors.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    } else {
                        windows.forEach { window ->
                            key(window.start, window.end) {
                                val entry =
                                    place.history.firstOrNull {
                                        it.start == window.start && it.end == window.end
                                    }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        w.familyShareWindow(window.start, window.end),
                                        fontSize = 13.sp,
                                    )
                                    if (entry != null) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                w.outageHistoryReported.replace(
                                                    "{0}",
                                                    w.outageHistoryStatus(entry.status),
                                                ),
                                                Modifier.weight(1f),
                                                color = colors.primary,
                                                fontSize = 12.sp,
                                            )
                                            TextButton({
                                                update(
                                                    state.deleteObservedOutage(
                                                        index,
                                                        window.start,
                                                        window.end,
                                                    ),
                                                )
                                            }) {
                                                Text(
                                                    w.remove,
                                                    color = colors.error,
                                                    fontSize = 12.sp,
                                                )
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                update(
                                                    state.recordObservedOutage(
                                                        index,
                                                        window.start,
                                                        window.end,
                                                        ObservedOutageStatus.OUTAGE,
                                                        nowMs(),
                                                    ),
                                                )
                                            },
                                            enabled = entry?.status != ObservedOutageStatus.OUTAGE,
                                            modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                                            contentPadding =
                                                PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) {
                                            Text(w.outageHistoryOutage, fontSize = 12.sp)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                update(
                                                    state.recordObservedOutage(
                                                        index,
                                                        window.start,
                                                        window.end,
                                                        ObservedOutageStatus.NO_OUTAGE,
                                                        nowMs(),
                                                    ),
                                                )
                                            },
                                            enabled =
                                                entry?.status != ObservedOutageStatus.NO_OUTAGE,
                                            modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                                            contentPadding =
                                                PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) {
                                            Text(w.outageHistoryNoOutage, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (olderEntries.isNotEmpty()) {
                        Text(
                            w.outageHistorySaved,
                            color = colors.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        olderEntries.forEach { entry ->
                            key(entry.start, entry.end) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            w.familyShareWindow(entry.start, entry.end),
                                            fontSize = 13.sp,
                                        )
                                        Text(
                                            w.outageHistoryStatus(entry.status),
                                            color = colors.primary,
                                            fontSize = 12.sp,
                                        )
                                    }
                                    TextButton({
                                        update(
                                            state.deleteObservedOutage(
                                                index,
                                                entry.start,
                                                entry.end,
                                            ),
                                        )
                                    }) {
                                        Text(w.remove, color = colors.error, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    if (entries.isNotEmpty()) {
                        TextButton({ confirmClear = true }) {
                            Text(w.outageHistoryClear, color = colors.error, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        if (confirmDisable) {
            AlertDialog(
                onDismissRequest = { confirmDisable = false },
                title = { Text(w.outageHistoryDisableTitle) },
                text = { Text(w.outageHistoryDisableText) },
                confirmButton = {
                    TextButton({
                        confirmDisable = false
                        update(state.withOutageHistoryEnabled(index, false))
                    }) {
                        Text(w.outageHistoryDisableConfirm, color = colors.error)
                    }
                },
                dismissButton = {
                    TextButton({ confirmDisable = false }) { Text(w.cancel) }
                },
            )
        }
        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text(w.outageHistoryClearTitle) },
                text = { Text(w.outageHistoryClearText) },
                confirmButton = {
                    TextButton({
                        confirmClear = false
                        update(state.clearOutageHistory(index))
                    }) {
                        Text(w.outageHistoryClear, color = colors.error)
                    }
                },
                dismissButton = {
                    TextButton({ confirmClear = false }) { Text(w.cancel) }
                },
            )
        }
    }
}
