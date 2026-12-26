package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val TELEGRAM_API_ORIGIN = "https://api.telegram.org"
internal const val TELEGRAM_REQUEST_TIMEOUT_MS = 15_000L
internal const val TELEGRAM_CONNECT_TIMEOUT_MS = 8_000L
internal const val TELEGRAM_SOCKET_TIMEOUT_MS = 15_000L

private val TELEGRAM_TOKEN_PATTERN = Regex("[0-9]{1,20}:[A-Za-z0-9_-]{1,128}")
private val TELEGRAM_CHAT_ID_PATTERN = Regex("-?[0-9]{1,19}")

internal enum class TelegramSendResult {
    SENT,
    FAILED,
    INVALID,
}

internal sealed interface TelegramSendOutcome {
    data object Sent : TelegramSendOutcome

    data class Changed(val snapshot: FamilyShareSnapshot) : TelegramSendOutcome

    data object Unavailable : TelegramSendOutcome

    data object InvalidInput : TelegramSendOutcome

    data object Failed : TelegramSendOutcome
}

internal interface TelegramTransport {
    suspend fun send(token: String, chatId: String, text: String): TelegramSendResult
}

internal fun validTelegramToken(token: String): Boolean = TELEGRAM_TOKEN_PATTERN.matches(token)

internal fun validTelegramChatId(chatId: String): Boolean {
    if (!TELEGRAM_CHAT_ID_PATTERN.matches(chatId)) return false
    val value = chatId.toLongOrNull() ?: return false
    return value != 0L && value.toString() == chatId
}

/**
 * Holds the raw, verbatim dialog edits. Unsupported pastes are never filtered, truncated or
 * replaced with a previous value; they simply stay invalid and disable sending.
 */
internal data class TelegramDraft(val token: String = "", val chatId: String = "") {
    val tokenValid: Boolean
        get() = validTelegramToken(token)

    val chatIdValid: Boolean
        get() = validTelegramChatId(chatId)

    val canSend: Boolean
        get() = tokenValid && chatIdValid

    fun editToken(value: String): TelegramDraft = copy(token = value)

    fun editChatId(value: String): TelegramDraft = copy(chatId = value)

    override fun toString(): String =
        "TelegramDraft(tokenValid=$tokenValid, chatIdValid=$chatIdValid)"
}

/** Dedicated Telegram client: fixed HTTPS origin, no redirects, timeout, and no retry plugin. */
internal fun HttpClientConfig<*>.configureTelegramClient() {
    expectSuccess = false
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = TELEGRAM_REQUEST_TIMEOUT_MS
        connectTimeoutMillis = TELEGRAM_CONNECT_TIMEOUT_MS
        socketTimeoutMillis = TELEGRAM_SOCKET_TIMEOUT_MS
    }
}

internal class TelegramClient(private val client: HttpClient) : TelegramTransport {
    override suspend fun send(
        token: String,
        chatId: String,
        text: String,
    ): TelegramSendResult {
        if (!validTelegramToken(token) || !validTelegramChatId(chatId) || text.isBlank()) {
            return TelegramSendResult.INVALID
        }
        val response =
            try {
                client.post("$TELEGRAM_API_ORIGIN/bot$token/sendMessage") {
                    contentType(ContentType.Application.Json)
                    accept(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("chat_id", chatId)
                            put("text", text)
                        }
                            .toString(),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return TelegramSendResult.FAILED
            }
        val statusOk = response.status.isSuccess()
        val body =
            try {
                response.bodyAsText()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return TelegramSendResult.FAILED
            }
        if (!statusOk) return TelegramSendResult.FAILED
        val ok =
            try {
                val flag =
                    (Json.parseToJsonElement(body) as? JsonObject)?.get("ok") as? JsonPrimitive
                flag != null && !flag.isString && flag.booleanOrNull == true
            } catch (_: Exception) {
                false
            }
        return if (ok) TelegramSendResult.SENT else TelegramSendResult.FAILED
    }
}

internal expect fun telegramHttpClient(): HttpClient

internal val telegramBot: TelegramTransport by lazy {
    TelegramClient(telegramHttpClient())
}

/** Validates the verbatim draft before one explicit send; invalid edits never reach transport. */
internal suspend fun sendTelegramDraft(
    platform: Platform,
    transport: TelegramTransport,
    preview: FamilyShareSnapshot,
    placeIndex: Int,
    draft: TelegramDraft,
    now: Long,
): TelegramSendOutcome {
    if (!platform.telegramSendSupported) return TelegramSendOutcome.Unavailable
    if (!draft.canSend) return TelegramSendOutcome.InvalidInput
    return sendTelegramSnapshot(
        platform,
        transport,
        preview,
        placeIndex,
        draft.token,
        draft.chatId,
        now,
    )
}

/**
 * Re-reads the saved household off the main thread immediately before one explicit Telegram send,
 * requires a connected non-demo Android household, and only sends the reviewed family snapshot.
 */
internal suspend fun sendTelegramSnapshot(
    platform: Platform,
    transport: TelegramTransport,
    preview: FamilyShareSnapshot,
    placeIndex: Int,
    token: String,
    chatId: String,
    now: Long,
): TelegramSendOutcome {
    if (!platform.telegramSendSupported) return TelegramSendOutcome.Unavailable
    if (!validTelegramToken(token) || !validTelegramChatId(chatId)) {
        return TelegramSendOutcome.InvalidInput
    }
    return withContext(Dispatchers.IO) {
        val saved =
            try {
                load(platform)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withContext TelegramSendOutcome.Unavailable
            }
        if (saved.demo || saved.offline || saved.places.getOrNull(placeIndex)?.account == null) {
            return@withContext TelegramSendOutcome.Unavailable
        }
        when (val review = saved.revalidateFamilyShare(preview, placeIndex, now)) {
            FamilyShareReview.Unavailable -> TelegramSendOutcome.Unavailable
            is FamilyShareReview.Changed -> TelegramSendOutcome.Changed(review.snapshot)
            is FamilyShareReview.Ready -> {
                val result =
                    try {
                        transport.send(token, chatId, review.snapshot.text)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        TelegramSendResult.FAILED
                    }
                when (result) {
                    TelegramSendResult.SENT -> TelegramSendOutcome.Sent
                    TelegramSendResult.FAILED -> TelegramSendOutcome.Failed
                    TelegramSendResult.INVALID -> TelegramSendOutcome.InvalidInput
                }
            }
        }
    }
}

internal val Words.telegramAction
    get() = choose("ارسال با ربات تلگرام…", "Send via Telegram bot…", "Telegram botuyla gönder…")

internal val Words.telegramTitle
    get() = choose("ارسال به تلگرام", "Send to Telegram", "Telegram'a gönder")

internal val Words.telegramNote
    get() =
        choose(
            "متن بررسی‌شدهٔ خاموشی را یک‌بار با ربات شخصی تلگرام شما می‌فرستد. توکن ربات پوشیده و فقط در حافظه نگه داشته می‌شود و ذخیره نمی‌شود؛ نام مکان، شناسهٔ قبض، حساب ارائه‌دهنده یا دادهٔ مشترک فرستاده نمی‌شود.",
            "Sends the reviewed outage text once through your personal Telegram bot. The bot token is masked, kept in memory only and never saved; no home name, bill ID, provider account or subscriber data is sent.",
            "İncelenen kesinti metnini kişisel Telegram botunuz üzerinden bir kez gönderir. Bot belirteci maskelenir, yalnızca bellekte tutulur ve hiç kaydedilmez; ev adı, fatura no., sağlayıcı hesabı veya abone verisi gönderilmez.",
        )

internal val Words.telegramToken
    get() =
        choose("توکن ربات (ذخیره نمی‌شود)", "Bot token (not saved)", "Bot belirteci (kaydedilmez)")

internal val Words.telegramChatId
    get() = choose("شناسهٔ عددی چت", "Numeric chat ID", "Sayısal sohbet kimliği")

internal val Words.telegramRecipient
    get() = choose("شناسهٔ چت گیرنده: {0}", "Recipient chat ID: {0}", "Alıcı sohbet kimliği: {0}")

/** Isolates the exact ASCII signed ID so RTL text cannot reorder its sign or digits. */
internal fun Words.telegramRecipientLabel(chatId: String): String =
    telegramRecipient.replace("{0}", "\u2066$chatId\u2069")

internal val Words.telegramPreview
    get() = choose("پیش‌نمایش پیام", "Message preview", "Mesaj önizlemesi")

internal val Words.telegramSend
    get() = choose("ارسال به تلگرام", "Send to Telegram", "Telegram'a gönder")

internal val Words.telegramInvalid
    get() =
        choose(
            "توکن ربات و شناسهٔ عددی چت معتبر وارد کنید.",
            "Enter a valid bot token and numeric chat ID.",
            "Geçerli bir bot belirteci ve sayısal sohbet kimliği girin.",
        )

internal val Words.telegramChanged
    get() =
        choose(
            "برنامه تغییر کرد. پیش‌نمایش به‌روز شد؛ پیش از ارسال دوباره بررسی کنید.",
            "The schedule changed. Preview updated—review it again before sending.",
            "Program değişti. Önizleme güncellendi; göndermeden önce yeniden inceleyin.",
        )

internal val Words.telegramSent
    get() =
        choose(
            "تلگرام ارسال پیام را تأیید کرد.",
            "Telegram confirmed the message was sent.",
            "Telegram mesajın gönderildiğini doğruladı.",
        )

internal val Words.telegramFailed
    get() =
        choose(
            "تحویل به تلگرام تأیید نشد. ممکن است پیام فرستاده شده باشد؛ پیش از تلاش دوباره تلگرام را بررسی کنید.",
            "Delivery to Telegram is unconfirmed. The message may have been sent—check Telegram before trying again.",
            "Telegram'a teslim doğrulanamadı. Mesaj gönderilmiş olabilir; yeniden denemeden önce Telegram'ı kontrol edin.",
        )

internal val Words.telegramUnavailable
    get() =
        choose(
            "ارسال به تلگرام فقط برای خانهٔ متصل با برنامهٔ تازه و بررسی‌شده فعال است.",
            "Telegram send is available only for a connected home with a fresh reviewed schedule.",
            "Telegram gönderimi yalnızca güncel ve incelenmiş programı olan bağlı bir ev için kullanılabilir.",
        )
