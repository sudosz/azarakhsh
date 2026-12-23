package io.github.sudosz.azarakhsh

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

@Composable
internal fun ManageHomes(
    w: Words,
    state: Household,
    update: (Household) -> Unit,
    chooseBill: (Int?) -> Unit,
    reminders: (Int) -> Unit,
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
        key(index, home.billId) {
            val title = home.label(w, index)
            var rename by remember { mutableStateOf(false) }
            var remove by remember { mutableStateOf(false) }
            Panel {
                Column(
                    Modifier.fillMaxWidth().clickable { reminders(index) }.padding(16.dp, 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        home.billId?.let {
                            Text("•••• " + w.num(it.takeLast(4)), color = colors.onSurfaceVariant)
                        }
                    }
                    home.issue?.let { Text(w.describe(it), color = colors.error, fontSize = 13.sp) }
                    home.lastBackgroundSync?.let { at ->
                        Text(
                            "${w.backgroundSync} · ${w.date(tehranDate(at))} ${w.time(at)}",
                            color = colors.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
                Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton({ reminders(index) }, Modifier.weight(1f)) { Text(w.reminders) }
                    TextButton({ rename = true }, Modifier.weight(1f)) { Text(w.rename) }
                    TextButton({ remove = true }, Modifier.weight(1f)) {
                        Text(w.remove, color = colors.error)
                    }
                }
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
}
