package io.github.sudosz.azarakhsh

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CancellationException

@Composable
internal fun BillPicker(
    w: Words,
    flow: Connection,
    current: String?,
    selected: String,
    enabled: Boolean,
    onExpired: () -> Unit,
    select: (String) -> Unit,
) {
    var choices by remember(flow) { mutableStateOf<List<LinkedBill>?>(null) }
    var failed by remember(flow) { mutableStateOf(false) }
    var attempt by remember(flow) { mutableIntStateOf(0) }
    var manual by remember(flow) { mutableStateOf(false) }
    LaunchedEffect(flow, attempt) {
        try {
            choices = flow.linkedBills()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ExpiredLogin) {
            onExpired()
        } catch (_: Exception) {
            failed = true
            choices = emptyList()
        }
    }

    val bills = choices
    when {
        bills == null ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(w.loadingBills)
            }
        bills.isEmpty() -> {
            Text(if (failed) w.billsUnavailable else w.noBills, color = colors.onSurfaceVariant)
            if (failed)
                TextButton(
                    {
                        failed = false
                        choices = null
                        manual = selected.isNotBlank()
                        attempt++
                    },
                    enabled = enabled,
                ) {
                    Text(w.retry)
                }
        }
        else -> {
            Text(w.billHint, color = colors.onSurfaceVariant)
            Panel {
                Column(Modifier.fillMaxWidth().selectableGroup()) {
                    bills.forEachIndexed { index, bill ->
                        val checked = selected == bill.id && !manual
                        if (index != 0)
                            HorizontalDivider(
                                Modifier.padding(horizontal = 16.dp),
                                color = colors.outlineVariant,
                            )
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .selectable(checked, enabled, Role.RadioButton) {
                                    manual = false
                                    select(bill.id)
                                }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                bill.title?.let { Text(it, fontWeight = FontWeight.Bold) }
                                Text(
                                    "\u2066${w.num(bill.id)}\u2069",
                                    color = if (checked) colors.primary else colors.onSurface,
                                )
                                if (bill.id == current)
                                    Text(
                                        w.currentBill,
                                        color = colors.onSurfaceVariant,
                                        fontSize = 12.sp,
                                    )
                            }
                            RadioButton(checked, onClick = null, enabled = enabled)
                        }
                    }
                }
            }
            if (!manual)
                TextButton(
                    {
                        select("")
                        manual = true
                    },
                    enabled = enabled,
                ) {
                    Text(w.manualBill)
                }
        }
    }
    if (manual || bills?.isEmpty() == true) Field(w.bill, selected, 13, enabled, change = select)
}
