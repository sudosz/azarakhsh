package io.github.sudosz.azarakhsh

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*

@Composable
internal fun ManageHomes(
    w: Words,
    state: Household,
    update: (Household) -> Unit,
    chooseBill: (Int?) -> Unit,
    reminders: (Int) -> Unit,
    openManual: (Int?) -> Unit,
) {
    val accounts =
        state.places.indices
            .filter { state.places[it].account != null }
            .distinctBy { state.places[it].account?.token }
    accounts.forEach { i ->
        val label =
            if (accounts.size == 1) w.myBills else w.myBills + " · " + state.places[i].label(w, i)
        OutlinedButton({ chooseBill(i) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(label)
        }
    }
    TextButton({ chooseBill(null) }) { Text(if (accounts.isEmpty()) w.connect else w.addAccount) }
    Heading(w.locations)
    Text(w.manageHint, color = colors.onSurfaceVariant)
    state.places.forEachIndexed { index, home ->
        key(index, home.billId, home.useManual, home.manualSchedule) {
            val title = home.label(w, index)
            var rename by remember { mutableStateOf(false) }
            var remove by remember { mutableStateOf(false) }
            var confirmManual by remember { mutableStateOf(false) }
            Panel {
                Column(
                    Modifier.fillMaxWidth().clickable { reminders(index) }.padding(16.dp, 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        if (home.useManual) {
                            Text(
                                w.manualTitle,
                                color = colors.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    home.billId?.let { bill ->
                        Text(
                            "${w.billIdLabel}: \u2068$bill\u2069",
                            color = colors.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                    if (!home.useManual) {
                        home.issue?.let {
                            Text(w.describe(it), color = colors.error, fontSize = 13.sp)
                        }
                        home.lastBackgroundSync?.let { at ->
                            Text(
                                "${w.backgroundSync} · ${w.date(tehranDate(at))} ${w.time(at)}",
                                color = colors.onSurfaceVariant,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                if (home.useManual || home.manualSchedule != null || home.account != null) {
                    HorizontalDivider(color = colors.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (home.useManual || home.manualSchedule != null) {
                            TextButton(
                                onClick = { openManual(index) },
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    if (home.manualSchedule == null) w.manualSetUp
                                    else w.manualEditSchedule,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        } else {
                            TextButton(
                                onClick = { openManual(index) },
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    w.manualSetUp,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        if (!home.useManual && home.manualSchedule != null) {
                            TextButton(
                                onClick = { confirmManual = true },
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    w.manualUseConfirm,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        } else if (home.useManual && home.account != null) {
                            TextButton(
                                onClick = { update(state.withProviderSchedule(index)) },
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    w.manualUseProvider,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(
                        { reminders(index) },
                        Modifier.weight(1f).heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        Text(w.reminders, fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                    TextButton(
                        { rename = true },
                        Modifier.weight(1f).heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        Text(w.rename, fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                    TextButton(
                        { remove = true },
                        Modifier.weight(1f).heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        Text(
                            w.remove,
                            color = colors.error,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            if (confirmManual) {
                val schedule = home.manualSchedule
                AlertDialog(
                    onDismissRequest = { confirmManual = false },
                    title = { Text(w.manualUseTitle) },
                    text = { Text(w.manualUseBody) },
                    confirmButton = {
                        TextButton(
                            {
                                if (schedule != null) {
                                    update(state.withManualSchedule(index, schedule))
                                }
                                confirmManual = false
                            },
                            enabled = schedule != null,
                        ) {
                            Text(w.manualUseConfirm)
                        }
                    },
                    dismissButton = {
                        TextButton({ confirmManual = false }) { Text(w.cancel) }
                    },
                )
            }
            if (rename) {
                var name by remember { mutableStateOf(home.name.ifBlank { title }) }
                AlertDialog(
                    onDismissRequest = { rename = false },
                    title = { Text(w.rename) },
                    text = {
                        OutlinedTextField(
                            name,
                            {
                                name =
                                    it.filterNot { c ->
                                            c.isISOControl() ||
                                                c.category == CharCategory.FORMAT && c != '\u200c'
                                        }
                                        .take(60)
                            },
                            label = { Text(w.placeName) },
                            singleLine = true,
                        )
                    },
                    confirmButton = {
                        TextButton(
                            {
                                val places = state.places.toMutableList()
                                places[index] = home.copy(name = name.trim())
                                update(state.copy(places = places))
                                rename = false
                            },
                            enabled = name.isNotBlank(),
                        ) {
                            Text(w.saveName)
                        }
                    },
                    dismissButton = { TextButton({ rename = false }) { Text(w.cancel) } },
                )
            }
            if (remove)
                AlertDialog(
                    onDismissRequest = { remove = false },
                    title = { Text(title) },
                    text = { Text(w.removeHint) },
                    confirmButton = {
                        TextButton({
                            remove = false
                            update(state.removeHome(index))
                        }) {
                            Text(w.remove, color = colors.error)
                        }
                    },
                    dismissButton = { TextButton({ remove = false }) { Text(w.cancel) } },
                )
        }
    }
    OutlinedButton(
        onClick = { openManual(null) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(w.manualAddHome, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}
