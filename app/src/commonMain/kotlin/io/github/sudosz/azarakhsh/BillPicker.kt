package io.github.sudosz.azarakhsh

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

@Composable
internal fun BillPicker(
    w: Words,
    flow: Connection,
    saved: List<Place>,
    busy: Boolean,
    setBusy: (Boolean) -> Unit,
    onExpired: () -> Unit,
    connect: (List<Place>) -> Unit,
) {
    var choices by remember { mutableStateOf<List<LinkedBill>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var added by remember { mutableStateOf(emptyList<LinkedBill>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var failures by remember { mutableStateOf(emptyMap<String, FetchIssue>()) }
    var ready by remember { mutableStateOf(emptyMap<String, Place>()) }
    val scope = rememberCoroutineScope()
    val latestConnect by rememberUpdatedState(connect)
    LaunchedEffect(flow, attempt) {
        try {
            choices = flow.linkedBills()
        } catch (e: CancellationException) {
            throw e
        } catch (_: ExpiredLogin) {
            onExpired()
        } catch (_: Exception) {
            failed = true
            choices = emptyList()
        }
    }
    val linked = choices
    if (linked == null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(w.loadingBills)
        }
        return
    }
    if (linked.isEmpty()) {
        Text(if (failed) w.billsUnavailable else w.noBills, color = colors.onSurfaceVariant)
        if (failed)
            TextButton(
                {
                    failed = false
                    choices = null
                    attempt++
                },
                enabled = !busy,
            ) {
                Text(w.retry)
            }
    }
    val bills = (linked + added).distinctBy { it.id }
    if (bills.isNotEmpty()) {
        val all = bills.map { it.id }.toSet()
        if (bills.size > 1)
            CheckRow(selected.containsAll(all), !busy, { selected = if (it) all else emptySet() }) {
                Text(
                    w.selectAll + " · " + w.num(selected.size) + "/" + w.num(bills.size),
                    fontWeight = FontWeight.Bold,
                )
            }
        Panel {
            bills.forEachIndexed { index, bill ->
                val checked = bill.id in selected
                if (index != 0)
                    HorizontalDivider(
                        Modifier.padding(horizontal = 16.dp),
                        color = colors.outlineVariant,
                    )
                CheckRow(
                    checked,
                    !busy,
                    { selected = if (it) selected + bill.id else selected - bill.id },
                ) {
                    val stored = saved.find { it.billId == bill.id }
                    (stored?.name?.ifBlank { null } ?: bill.title)?.let {
                        Text(it, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "\u2066${w.num(bill.id)}\u2069",
                        color = if (checked) colors.primary else colors.onSurface,
                    )
                    when {
                        checked && bill.id in failures ->
                            Text(w.describe(failures.getValue(bill.id)), color = colors.error)
                        checked && bill.id in ready -> Text(w.ready, color = colors.primary)
                        stored != null ->
                            Text(w.currentBill, color = colors.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
        }
    }
    if (manual || linked.isEmpty()) {
        Field(w.bill, input, 13, !busy) { input = it }
        TextButton(
            {
                added = added + LinkedBill(input, null)
                selected = selected + input
                input = ""
                manual = false
            },
            enabled = !busy && billPattern.matches(input),
        ) {
            Text(w.choose("افزودن به فهرست", "Add to list", "Listeye ekle"))
        }
    } else TextButton({ manual = true }, enabled = !busy) { Text(w.manualBill) }
    val usable = ready.filterKeys { it in selected }.values.toList()
    val pending = bills.filter { it.id in selected && it.id !in ready }
    val canSubmit = !busy && selected.isNotEmpty() && input.isEmpty()
    Button(
        {
            if (pending.isEmpty()) latestConnect(usable)
            else {
                setBusy(true)
                scope.launch {
                    try {
                        val batch =
                            flow.connectSelected(pending.associate { it.id to it.title.orEmpty() })
                        if (flow.stage == Connection.Stage.PHONE) onExpired()
                        else {
                            ready = ready + batch.homes.associateBy { requireNotNull(it.billId) }
                            failures = batch.failures
                            if (failures.isEmpty()) latestConnect(usable + batch.homes)
                        }
                    } finally {
                        setBusy(false)
                    }
                }
            }
        },
        Modifier.fillMaxWidth().heightIn(min = 50.dp),
        enabled = canSubmit,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp))
        else
            Text(
                if (pending.any { it.id in failures }) w.retry
                else w.addBills + " · " + w.num(selected.size),
            )
    }
    val deferred = flow.pendingHomes(pending.map { it.id }.toSet())
    if (deferred.isNotEmpty() && deferred.none { home -> saved.any { it.billId == home.billId } }) {
        OutlinedButton(
            { latestConnect(usable + deferred) },
            Modifier.fillMaxWidth(),
            enabled = canSubmit,
        ) {
            Text(w.savePending)
        }
        Text(w.pendingHint, color = colors.onSurfaceVariant, fontSize = 13.sp)
    }
    if (usable.isNotEmpty() && pending.isNotEmpty())
        OutlinedButton({ connect(usable) }, Modifier.fillMaxWidth(), enabled = canSubmit) {
            Text(w.saveReady + " · " + w.num(usable.size))
        }
}

@Composable
private fun CheckRow(
    checked: Boolean,
    enabled: Boolean,
    toggle: (Boolean) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 54.dp)
            .toggleable(checked, enabled, Role.Checkbox, toggle)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), content = content)
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
    }
}
