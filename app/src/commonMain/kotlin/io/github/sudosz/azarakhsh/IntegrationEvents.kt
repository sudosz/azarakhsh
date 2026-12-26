package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val INTEGRATION_MAX_LATENESS_MS = 5 * 60_000L
internal const val INTEGRATION_EVENT_TYPE = "planned_reminder"
internal const val PLANNED_REMINDER_PAYLOAD = """{"event":"planned_reminder"}"""
internal const val TELEGRAM_SANDBOX_CHAT_ID = "sandbox"
internal const val INTEGRATION_SANDBOX_MAX_LEN = 512
internal const val INTEGRATION_WEBHOOK_REQUEST_TIMEOUT_MS = 15_000L
internal const val INTEGRATION_WEBHOOK_CONNECT_TIMEOUT_MS = 8_000L
internal const val INTEGRATION_WEBHOOK_SOCKET_TIMEOUT_MS = 15_000L

private val HA_WEBHOOK_PATH_PATTERN = Regex("/api/webhook/[A-Za-z0-9_-]{8,128}")
private val HA_HOSTNAME_PATTERN =
    Regex(
        "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?" +
            "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*",
    )
private val HA_PORT_PATTERN = Regex("[1-9][0-9]{0,4}")
private val HA_IPV4_OCTET_PATTERN = Regex("0|[1-9][0-9]{0,2}")
private val HA_HEX_GROUP_PATTERN = Regex("[0-9A-Fa-f]{1,4}")

@Serializable
internal data class IntegrationSettings(
    val telegramSandbox: Boolean = false,
    val homeAssistantWebhook: Boolean = false,
    val webhookUrl: String = "",
    val lastSandboxAt: Long? = null,
    val lastSandboxPayload: String? = null,
) {
    val webhookValid: Boolean
        get() = validHomeAssistantWebhookUrl(webhookUrl)

    val webhookActive: Boolean
        get() = homeAssistantWebhook && webhookValid

    val anyEnabled: Boolean
        get() = telegramSandbox || webhookActive

    override fun toString(): String =
        "IntegrationSettings(" +
            "telegramSandbox=$telegramSandbox, " +
            "homeAssistantWebhook=$homeAssistantWebhook, " +
            "webhookConfigured=${webhookUrl.isNotBlank()}, " +
            "webhookValid=$webhookValid, " +
            "hasLastSandbox=${lastSandboxAt != null && !lastSandboxPayload.isNullOrBlank()}" +
            ")"
}

internal enum class WebhookSendResult {
    SENT,
    FAILED,
    INVALID,
}

internal interface WebhookTransport {
    suspend fun send(url: String): WebhookSendResult
}

internal data class IntegrationReminder(
    val index: Int,
    val place: Place,
    val reminder: Reminder,
)

internal data class IntegrationDispatchOutcome(
    val sandboxRecorded: Boolean = false,
    val webhookResult: WebhookSendResult? = null,
)

/** Binds a queued integration event to the original home, count, and opted-in destinations. */
internal data class IntegrationBinding(
    val billId: String,
    val placeCount: Int,
    val allowSandbox: Boolean,
    val expectedWebhookUrl: String?,
) {
    override fun toString(): String =
        "IntegrationBinding(" +
            "placeCount=$placeCount, " +
            "allowSandbox=$allowSandbox, " +
            "hasExpectedWebhook=${expectedWebhookUrl != null}" +
            ")"
}

internal fun Place.integrationBillId(): String? =
    billId?.takeIf { it.isNotBlank() } ?: account?.bill?.takeIf { it.isNotBlank() }

private fun Household.matchesBinding(
    eligible: IntegrationReminder,
    binding: IntegrationBinding?,
): Boolean {
    if (binding == null) return true
    if (binding.billId.isBlank() || binding.placeCount <= 0) return false
    if (places.size != binding.placeCount) return false
    return eligible.place.integrationBillId() == binding.billId
}

private fun validIpv6Literal(inner: String): Boolean {
    if (inner.isEmpty() || '.' in inner) return false
    if (inner.count { it == ':' } < 2 || inner.contains(":::")) return false
    val compressed = inner.indexOf("::")
    if (compressed >= 0 && inner.indexOf("::", compressed + 2) >= 0) return false
    val groups =
        if (compressed >= 0) {
            if (inner.startsWith(":") && !inner.startsWith("::")) return false
            if (inner.endsWith(":") && !inner.endsWith("::")) return false
            val left = inner.substring(0, compressed).split(':').filter { it.isNotEmpty() }
            val right = inner.substring(compressed + 2).split(':').filter { it.isNotEmpty() }
            if (left.size + right.size >= 8) return false
            left + List(8 - left.size - right.size) { "0" } + right
        } else {
            val parts = inner.split(':')
            if (parts.size != 8) return false
            parts
        }
    if (groups.any { !HA_HEX_GROUP_PATTERN.matches(it) }) return false
    val numeric = groups.map { it.toInt(16) }
    val allZeroPrefix = numeric.dropLast(1).all { it == 0 }
    if (allZeroPrefix && (numeric.last() == 0 || numeric.last() == 1)) return false
    if (numeric.take(5).all { it == 0 } && (numeric[5] == 0 || numeric[5] == 0xffff)) return false
    if ((numeric[0] and 0xffc0) == 0xfe80) return false
    return true
}

private fun validHostLiteral(host: String): Boolean {
    val lower = host.lowercase()
    if (lower == "localhost" || lower.endsWith(".localhost")) return false
    if (!HA_HOSTNAME_PATTERN.matches(host)) return false
    val labels = lower.split('.')
    if (labels.any { it.length > 63 } || lower.length > 253) return false
    if (labels.all { label -> label.all { it in '0'..'9' } }) {
        if (labels.size != 4) return false
        val octets = labels.map { label ->
            if (!HA_IPV4_OCTET_PATTERN.matches(label)) return false
            label.toIntOrNull()?.takeIf { it in 0..255 } ?: return false
        }
        if (octets[0] == 0 || octets[0] == 127) return false
        if (octets[0] == 169 && octets[1] == 254) return false
    }
    return true
}

/**
 * Validates a user-supplied Home Assistant webhook URL verbatim. Requires lowercase HTTPS, an exact
 * /api/webhook/<secret> path (8..128 ASCII [A-Za-z0-9_-] chars), no
 * userinfo/query/fragment/encoding or whitespace/control chars, a valid port, and rejects loopback,
 * unspecified and link-local hosts.
 */
internal fun validHomeAssistantWebhookUrl(raw: String): Boolean {
    if (raw.isEmpty() || raw.length > 512) return false
    if (raw.any { it.code !in 0x21..0x7e }) return false
    if (!raw.startsWith("https://")) return false
    if ('?' in raw || '#' in raw || '\\' in raw || '%' in raw || '@' in raw) return false
    val rest = raw.removePrefix("https://")
    val slash = rest.indexOf('/')
    if (slash <= 0) return false
    val authority = rest.substring(0, slash)
    val path = rest.substring(slash)
    if (!HA_WEBHOOK_PATH_PATTERN.matches(path)) return false
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        if (close <= 1) return false
        if (!validIpv6Literal(authority.substring(1, close))) return false
        val tail = authority.substring(close + 1)
        if (tail.isNotEmpty()) {
            if (!tail.startsWith(":")) return false
            val portStr = tail.substring(1)
            if (!HA_PORT_PATTERN.matches(portStr)) return false
            val port = portStr.toIntOrNull() ?: return false
            if (port !in 1..65535) return false
        }
        return true
    }
    val colon = authority.indexOf(':')
    val host: String
    if (colon >= 0) {
        if (authority.indexOf(':', colon + 1) >= 0) return false
        host = authority.substring(0, colon)
        val portStr = authority.substring(colon + 1)
        if (!HA_PORT_PATTERN.matches(portStr)) return false
        val port = portStr.toIntOrNull() ?: return false
        if (port !in 1..65535) return false
    } else {
        host = authority
    }
    return validHostLiteral(host)
}

/** Dedicated webhook client config: no redirects, bounded timeouts and no retry plugin. */
internal fun HttpClientConfig<*>.configureWebhookClient() {
    expectSuccess = false
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = INTEGRATION_WEBHOOK_REQUEST_TIMEOUT_MS
        connectTimeoutMillis = INTEGRATION_WEBHOOK_CONNECT_TIMEOUT_MS
        socketTimeoutMillis = INTEGRATION_WEBHOOK_SOCKET_TIMEOUT_MS
    }
}

internal class HomeAssistantWebhookClient(private val client: HttpClient) : WebhookTransport {
    override suspend fun send(url: String): WebhookSendResult {
        if (!validHomeAssistantWebhookUrl(url)) return WebhookSendResult.INVALID
        val response =
            try {
                client.post(url) {
                    contentType(ContentType.Application.Json)
                    setBody(PLANNED_REMINDER_PAYLOAD)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return WebhookSendResult.FAILED
            }
        return if (response.status.isSuccess()) WebhookSendResult.SENT else WebhookSendResult.FAILED
    }
}

internal fun Household.withTelegramSandbox(index: Int, enabled: Boolean): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (place.integrations.telegramSandbox == enabled) return this
    if (enabled && (demo || offline || place.account == null || place.useManual)) return this
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    p.copy(integrations = p.integrations.copy(telegramSandbox = enabled))
                } else {
                    p
                }
            },
    )
}

internal fun Household.withWebhookUrl(index: Int, raw: String): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (place.useManual) return this
    if (raw.isEmpty()) {
        if (place.integrations.webhookUrl.isEmpty() && !place.integrations.homeAssistantWebhook) {
            return this
        }
        return copy(
            places =
                places.mapIndexed { i, p ->
                    if (i == index) {
                        p.copy(
                            integrations =
                                p.integrations.copy(
                                    webhookUrl = "",
                                    homeAssistantWebhook = false,
                                ),
                        )
                    } else {
                        p
                    }
                },
        )
    }
    if (!validHomeAssistantWebhookUrl(raw)) return this
    if (raw == place.integrations.webhookUrl) return this
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    // Require explicit re-enable after changing the webhook endpoint.
                    p.copy(
                        integrations =
                            p.integrations.copy(
                                webhookUrl = raw,
                                homeAssistantWebhook = false,
                            ),
                    )
                } else {
                    p
                }
            },
    )
}

internal fun Household.withHomeAssistantWebhook(index: Int, enabled: Boolean): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (place.integrations.homeAssistantWebhook == enabled) return this
    if (
        enabled &&
            (demo ||
                offline ||
                place.account == null ||
                place.useManual ||
                !place.integrations.webhookValid)
    ) {
        return this
    }
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    p.copy(integrations = p.integrations.copy(homeAssistantWebhook = enabled))
                } else {
                    p
                }
            },
    )
}

internal fun Household.withLastTelegramSandbox(
    index: Int,
    at: Long,
    payload: String,
): Household {
    if (demo || offline || index !in places.indices) return this
    if (payload.isBlank() || payload.length > INTEGRATION_SANDBOX_MAX_LEN) return this
    val place = places[index]
    if (place.account == null || place.useManual || !place.integrations.telegramSandbox) return this
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    p.copy(
                        integrations =
                            p.integrations.copy(
                                lastSandboxAt = at,
                                lastSandboxPayload = payload,
                            ),
                    )
                } else {
                    p
                }
            },
    )
}

internal fun Household.clearTelegramSandbox(index: Int): Household {
    if (index !in places.indices) return this
    val place = places[index]
    if (place.integrations.lastSandboxAt == null && place.integrations.lastSandboxPayload == null) {
        return this
    }
    return copy(
        places =
            places.mapIndexed { i, p ->
                if (i == index) {
                    p.copy(
                        integrations =
                            p.integrations.copy(
                                lastSandboxAt = null,
                                lastSandboxPayload = null,
                            ),
                    )
                } else {
                    p
                }
            },
    )
}

/**
 * Production eligibility for optional Telegram sandbox and Home Assistant webhook routing. Mirrors
 * Tasker gating without inspecting alert text: connected, online, non-demo, opted-in home with a
 * fresh schedule, allowed channel, timely posted pre-start START reminder and duplicate collapse.
 */
internal fun Household.eligibleIntegrationReminder(
    alert: Alert,
    now: Long,
    source: TaskerPostSource = TaskerPostSource.SCHEDULED_REMINDER,
    posted: Boolean = true,
    channelStatus: TaskerChannelStatus = TaskerChannelStatus.ALLOWED,
): IntegrationReminder? {
    if (
        !posted ||
            source != TaskerPostSource.SCHEDULED_REMINDER ||
            channelStatus != TaskerChannelStatus.ALLOWED
    ) {
        return null
    }
    if (now < alert.at || now - alert.at >= INTEGRATION_MAX_LATENESS_MS) return null
    if (demo || offline || !notify) return null
    val index = alert.id.substringBefore('-').toIntOrNull() ?: return null
    val place = places.getOrNull(index) ?: return null
    if (place.account == null || place.useManual || !place.integrations.anyEnabled) return null
    if (place.issue != null || place.feed.stale(now)) return null
    if (!place.reminderAllowed(now)) return null
    val reminders = place.scheduledReminders(alert.at)
    val reminder =
        reminders.firstOrNull { it.at == alert.at && "$index-${it.id}" == alert.id } ?: return null
    if (!place.reminderAllowed(reminder.at)) return null
    if (reminder.kind != ReminderKind.START) return null
    if (reminder.minutes <= 0 || reminder.at >= reminder.outage.start) return null
    if (reminder.outage.start <= now) return null
    val canonical =
        reminders
            .asSequence()
            .filter {
                it.kind == ReminderKind.START &&
                    it.at == reminder.at &&
                    it.outage.start == reminder.outage.start &&
                    it.outage.end == reminder.outage.end &&
                    it.minutes == reminder.minutes
            }
            .minWithOrNull(compareBy<Reminder> { it.outage.id }.thenBy { it.id })
    if (canonical?.id != reminder.id) return null
    return IntegrationReminder(index, place, reminder)
}

/**
 * Builds the exact generic Telegram bot sendMessage JSON structure for local simulation only.
 * Contains no home name, bill ID, account token, provider ID, outage ID or real chat ID.
 */
internal fun buildTelegramSandboxPayload(language: Language, reminder: Reminder): String {
    val words = Words(language)
    val text =
        listOf(
                words.integrationGenericTitle,
                words.before.replace("{0}", words.num(reminder.minutes)) +
                    " · " +
                    words.familyShareWindow(reminder.outage.start, reminder.outage.end),
                words.familyShareTimeZone,
                words.integrationSandboxTag,
            )
            .joinToString("\n")
    return buildJsonObject {
        put("chat_id", TELEGRAM_SANDBOX_CHAT_ID)
        put("text", text)
    }
        .toString()
}

/** Account uses reference identity; compare the persisted snapshot, not deserialized objects. */
internal fun Household.matchesSandboxSnapshot(current: Household): Boolean =
    Json.encodeToString(this) == Json.encodeToString(current)

/**
 * Re-reads sealed household state immediately before recording a local Telegram sandbox result
 * and/or sending the single fixed generic Home Assistant webhook event. When [binding] is supplied,
 * dispatch stays bound to the original home bill, place count, and exact opted-in destinations, and
 * rechecks everything after sandbox persistence. Never retries or logs.
 */
internal suspend fun dispatchIntegrationReminder(
    platform: Platform,
    webhookTransport: WebhookTransport,
    alert: Alert,
    now: Long,
    source: TaskerPostSource = TaskerPostSource.SCHEDULED_REMINDER,
    posted: Boolean = true,
    channelStatus: TaskerChannelStatus = TaskerChannelStatus.ALLOWED,
    binding: IntegrationBinding? = null,
    saveSandbox: (Household, Household) -> Boolean = { _, updated ->
        platform.save(Json.encodeToString(updated))
        true
    },
): IntegrationDispatchOutcome =
    withContext(ioDispatcher) {
        if (!platform.enabled()) return@withContext IntegrationDispatchOutcome()
        if (binding != null && !binding.allowSandbox && binding.expectedWebhookUrl == null) {
            return@withContext IntegrationDispatchOutcome()
        }
        val saved =
            try {
                load(platform)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withContext IntegrationDispatchOutcome()
            }
        val eligible =
            saved.eligibleIntegrationReminder(alert, now, source, posted, channelStatus)
                ?: return@withContext IntegrationDispatchOutcome()
        if (!saved.matchesBinding(eligible, binding)) {
            return@withContext IntegrationDispatchOutcome()
        }
        var attemptedSandbox = false
        var sandboxRecorded = false
        val allowSandbox =
            eligible.place.integrations.telegramSandbox && (binding == null || binding.allowSandbox)
        if (allowSandbox) {
            attemptedSandbox = true
            val payload = buildTelegramSandboxPayload(saved.language, eligible.reminder)
            val updated = saved.withLastTelegramSandbox(eligible.index, now, payload)
            if (updated !== saved) {
                sandboxRecorded =
                    try {
                        saveSandbox(saved, updated)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
            }
        }
        if (!platform.enabled()) {
            return@withContext IntegrationDispatchOutcome(sandboxRecorded = sandboxRecorded)
        }
        val webhookState =
            if (attemptedSandbox) {
                try {
                    load(platform)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@withContext IntegrationDispatchOutcome(sandboxRecorded = sandboxRecorded)
                }
            } else {
                saved
            }
        val webhookEligible =
            webhookState.eligibleIntegrationReminder(alert, now, source, posted, channelStatus)
                ?: return@withContext IntegrationDispatchOutcome(sandboxRecorded = sandboxRecorded)
        if (!webhookState.matchesBinding(webhookEligible, binding)) {
            return@withContext IntegrationDispatchOutcome(sandboxRecorded = sandboxRecorded)
        }
        val currentUrl = webhookEligible.place.integrations.webhookUrl
        val webhookAllowed =
            webhookEligible.place.integrations.webhookActive &&
                (binding == null ||
                    (binding.expectedWebhookUrl != null &&
                        currentUrl == binding.expectedWebhookUrl))
        if (!webhookAllowed) {
            return@withContext IntegrationDispatchOutcome(sandboxRecorded = sandboxRecorded)
        }
        val webhookResult =
            try {
                webhookTransport.send(currentUrl)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                WebhookSendResult.FAILED
            }
        IntegrationDispatchOutcome(
            sandboxRecorded = sandboxRecorded,
            webhookResult = webhookResult,
        )
    }

internal val Words.integrationTitle
    get() =
        choose(
            "مسیرهای خودکار یادآوری",
            "Automatic reminder integrations",
            "Otomatik hatırlatıcı entegrasyonları",
        )

internal val Words.integrationGenericTitle
    get() =
        choose(
            "یادآوری خاموشی برنامه‌ریزی‌شده",
            "Planned outage reminder",
            "Planlı kesinti hatırlatıcısı",
        )

internal val Words.integrationSandboxTitle
    get() =
        choose(
            "شبیه‌سازی محلی تلگرام (Sandbox)",
            "Telegram local sandbox",
            "Telegram yerel sanal alan",
        )

internal val Words.integrationSandboxNote
    get() =
        choose(
            "فقط شبیه‌سازی خودکار محلی با همان ساختار پیام عمومی ربات تلگرام. هیچ توکن، شناسهٔ چت یا اتصال شبکه‌ای استفاده نمی‌شود و هیچ پیامی فرستاده نمی‌شود.",
            "Automatic local simulation only using the same generic Telegram bot message payload. Uses no token, chat ID or network connection, and sends nothing.",
            "Yalnızca aynı genel Telegram bot mesaj yapısını kullanan otomatik yerel benzetimdir. Belirteç, sohbet kimliği veya ağ bağlantısı kullanmaz ve hiçbir şey göndermez.",
        )

internal val Words.integrationSandboxTag
    get() =
        choose(
            "فقط شبیه‌سازی محلی — به تلگرام فرستاده نشد.",
            "Local simulation only — not sent to Telegram.",
            "Yalnızca yerel benzetim — Telegram'a gönderilmedi.",
        )

internal val Words.integrationSandboxEmpty
    get() =
        choose(
            "هنوز هیچ شبیه‌سازی محلی ثبت نشده است.",
            "No local sandbox simulation recorded yet.",
            "Henüz yerel sanal alan benzetimi kaydedilmedi.",
        )

internal val Words.integrationSandboxLast
    get() = choose("آخرین شبیه‌سازی · {0}", "Last simulation · {0}", "Son benzetim · {0}")

internal val Words.integrationSandboxClear
    get() = choose("پاک کردن نتیجه", "Clear result", "Sonucu temizle")

internal val Words.integrationWebhookTitle
    get() =
        choose(
            "وب‌هوک HTTPS خانهٔ هوشمند (Home Assistant)",
            "Home Assistant HTTPS webhook",
            "Home Assistant HTTPS webhook bağlantısı",
        )

internal val Words.integrationWebhookNote
    get() =
        choose(
            "پس از ثبت اعلان یادآوری پیش از شروع واجد شرایط، یک درخواست POST با رویداد عمومی \u2066$INTEGRATION_EVENT_TYPE\u2069 بدون هیچ شناسه‌ای به نشانی \u2066https://…/api/webhook/…\u2069 می‌فرستد. بدون تغییر مسیر، تلاش مجدد یا آزمایش زنده. برای MQTT از خودکارسازی \u2066mqtt.publish\u2069 در Home Assistant استفاده کنید.",
            "After an eligible pre-start reminder notification posts, sends one POST with the generic \u2066$INTEGRATION_EVENT_TYPE\u2069 event and no identifiers to your \u2066https://…/api/webhook/…\u2069 URL. No redirects, retries or live test. Use a Home Assistant \u2066mqtt.publish\u2069 automation for MQTT.",
            "Uygun bir başlangıç öncesi hatırlatıcı bildirimi gönderildikten sonra \u2066https://…/api/webhook/…\u2069 adresinize kimlik içermeyen genel \u2066$INTEGRATION_EVENT_TYPE\u2069 olayıyla tek bir POST gönderir. Yönlendirme, yeniden deneme veya canlı test yok. MQTT için Home Assistant \u2066mqtt.publish\u2069 otomasyonu kullanın.",
        )

internal val Words.integrationWebhookUrlLabel
    get() =
        choose(
            "نشانی وب‌هوک HTTPS (رمزنگاری‌شده و محلی)",
            "HTTPS webhook URL (sealed locally)",
            "HTTPS webhook URL'si (yerel şifreli)",
        )

internal val Words.integrationWebhookInvalid
    get() =
        choose(
            "نشانی معتبر نیست؛ باید \u2066https://host/api/webhook/<secret>\u2069 (حداقل ۸ کاراکتر ASCII، بدون پرس‌وجو، قطعه یا آدرس محلی) باشد.",
            "Invalid URL; must be \u2066https://host/api/webhook/<secret>\u2069 (at least 8 ASCII chars, no query, fragment or loopback host).",
            "Geçersiz URL; \u2066https://host/api/webhook/<secret>\u2069 biçiminde olmalıdır (en az 8 ASCII karakter, sorgu, parça veya loopback yok).",
        )

internal val Words.integrationWebhookUnsaved
    get() =
        choose(
            "تغییرات نشانی ذخیره نشده‌اند؛ برای فعال‌سازی ابتدا ذخیره کنید.",
            "URL changes are unsaved; save before enabling.",
            "URL değişiklikleri kaydedilmedi; etkinleştirmeden önce kaydedin.",
        )

internal val Words.integrationSaveUrl
    get() = choose("ذخیرهٔ نشانی", "Save URL", "URL'yi kaydet")
