package io.github.sudosz.azarakhsh

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Per-home optional controls for the local Telegram sandbox simulation and the single-shot Home
 * Assistant HTTPS webhook route. No live test button, token field or MQTT broker config.
 */
@Composable
internal fun IntegrationPanel(
    w: Words,
    state: Household,
    index: Int,
    update: (Household) -> Unit,
) {
    if (state.demo || state.offline) return
    val place = state.places.getOrNull(index) ?: return
    if (place.account == null || place.useManual) return
    key(index, place.billId) {
        val settings = place.integrations
        var urlDraft by
            remember(index, place.billId, settings.webhookUrl) {
                mutableStateOf(settings.webhookUrl)
            }
        val draftDirty = urlDraft != settings.webhookUrl
        val draftValid = urlDraft.isEmpty() || validHomeAssistantWebhookUrl(urlDraft)
        val canToggleWebhook =
            settings.homeAssistantWebhook || (!draftDirty && settings.webhookValid)

        Panel {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(w.integrationTitle, fontWeight = FontWeight.Bold)

                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            update(state.withTelegramSandbox(index, !settings.telegramSandbox))
                        }
                        .heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(w.integrationSandboxTitle, fontSize = 14.sp)
                        Text(
                            w.integrationSandboxNote,
                            color = colors.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = settings.telegramSandbox,
                        onCheckedChange = { on -> update(state.withTelegramSandbox(index, on)) },
                    )
                }

                val lastAt = settings.lastSandboxAt
                val lastPayload = settings.lastSandboxPayload
                if (lastAt != null && !lastPayload.isNullOrBlank()) {
                    Column(
                        Modifier.fillMaxWidth()
                            .background(colors.surfaceVariant, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            w.integrationSandboxLast.replace(
                                "{0}",
                                "${w.date(tehranDate(lastAt))} ${w.time(lastAt)}",
                            ),
                            color = colors.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            lastPayload,
                            style =
                                MaterialTheme.typography.bodySmall.copy(
                                    textDirection = TextDirection.Ltr,
                                ),
                            color = colors.onSurfaceVariant,
                        )
                        TextButton({ update(state.clearTelegramSandbox(index)) }) {
                            Text(w.integrationSandboxClear, color = colors.error, fontSize = 12.sp)
                        }
                    }
                } else {
                    Text(
                        w.integrationSandboxEmpty,
                        color = colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }

                HorizontalDivider(color = colors.outlineVariant)

                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = canToggleWebhook) {
                            update(
                                state.withHomeAssistantWebhook(
                                    index,
                                    !settings.homeAssistantWebhook,
                                ),
                            )
                        }
                        .heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(w.integrationWebhookTitle, fontSize = 14.sp)
                        Text(
                            w.integrationWebhookNote,
                            color = colors.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = settings.homeAssistantWebhook,
                        onCheckedChange = { on ->
                            update(state.withHomeAssistantWebhook(index, on))
                        },
                        enabled = canToggleWebhook,
                    )
                }

                OutlinedTextField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            w.integrationWebhookUrlLabel,
                            fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
                        )
                    },
                    shape = RoundedCornerShape(16.dp),
                    textStyle =
                        MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
                    singleLine = true,
                    isError = urlDraft.isNotEmpty() && !validHomeAssistantWebhookUrl(urlDraft),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                )
                if (urlDraft.isNotEmpty() && !validHomeAssistantWebhookUrl(urlDraft)) {
                    Text(w.integrationWebhookInvalid, color = colors.error, fontSize = 12.sp)
                } else if (draftDirty) {
                    Text(
                        w.integrationWebhookUnsaved,
                        color = colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { update(state.withWebhookUrl(index, urlDraft)) },
                        enabled = draftDirty && draftValid,
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    ) {
                        Text(w.integrationSaveUrl)
                    }
                    if (settings.webhookUrl.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { update(state.withWebhookUrl(index, "")) },
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Text(w.remove, color = colors.error)
                        }
                    }
                }
            }
        }
    }
}
