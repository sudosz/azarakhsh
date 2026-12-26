package io.github.sudosz.azarakhsh

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val KEY_INTEGRATION_EVENTS = "integration_events_sealed"
private const val INTEGRATION_WORK_TAG = "azarakhsh-integration"
private const val INTEGRATION_WORK_PREFIX = "azarakhsh.integration."
private const val MAX_PENDING_EVENTS = 16
private const val MAX_HANDLED_EVENTS = 32

@Serializable
private data class PendingIntegrationEvent(
    val key: String,
    val alertId: String,
    val alertAt: Long,
    val billId: String,
    val placeCount: Int,
    val allowSandbox: Boolean,
    val expectedWebhookUrl: String? = null,
    val queuedAt: Long,
)

@Serializable
private data class HandledIntegrationEvent(
    val alertId: String,
    val alertAt: Long,
    val expiresAt: Long,
)

@Serializable
private data class IntegrationEventQueue(
    val pending: List<PendingIntegrationEvent> = emptyList(),
    val handled: List<HandledIntegrationEvent> = emptyList(),
)

private object IntegrationEventStore {
    private val lock = Any()

    /** Returns an empty queue only when absent; unreadable or corrupt sealed state fails closed. */
    private fun loadLocked(context: Context): IntegrationEventQueue? {
        val prefs = runCatching { AndroidPrefs.get(context) }.getOrNull() ?: return null
        val hasKey =
            runCatching { prefs.contains(KEY_INTEGRATION_EVENTS) }.getOrNull() ?: return null
        if (!hasKey) return IntegrationEventQueue()
        val sealed =
            runCatching { prefs.getString(KEY_INTEGRATION_EVENTS, null) }.getOrNull() ?: return null
        val raw = SecureStateStore.unseal(sealed) ?: return null
        return runCatching { Json.decodeFromString<IntegrationEventQueue>(raw) }.getOrNull()
    }

    private fun saveLocked(context: Context, queue: IntegrationEventQueue): Boolean = runCatching {
        val sealed = SecureStateStore.seal(Json.encodeToString(queue)) ?: return@runCatching false
        AndroidPrefs.get(context).edit().putString(KEY_INTEGRATION_EVENTS, sealed).commit()
    }
        .getOrDefault(false)

    private fun IntegrationEventQueue.pruned(now: Long): IntegrationEventQueue =
        IntegrationEventQueue(
            pending =
                pending.filter {
                    now >= it.alertAt &&
                        now - it.alertAt < INTEGRATION_MAX_LATENESS_MS &&
                        now - it.queuedAt < INTEGRATION_MAX_LATENESS_MS
                },
            handled = handled.filter { it.expiresAt > now },
        )

    fun enqueue(
        context: Context,
        alertId: String,
        alertAt: Long,
        binding: IntegrationBinding,
        now: Long,
    ): String? =
        synchronized(lock) {
            val current = loadLocked(context)?.pruned(now) ?: return@synchronized null
            val alreadyQueued =
                current.pending.any { it.alertId == alertId && it.alertAt == alertAt }
            val alreadyHandled =
                current.handled.any { it.alertId == alertId && it.alertAt == alertAt }
            if (alreadyQueued || alreadyHandled) return@synchronized null
            val key = UUID.randomUUID().toString()
            val entry =
                PendingIntegrationEvent(
                    key = key,
                    alertId = alertId,
                    alertAt = alertAt,
                    billId = binding.billId,
                    placeCount = binding.placeCount,
                    allowSandbox = binding.allowSandbox,
                    expectedWebhookUrl = binding.expectedWebhookUrl,
                    queuedAt = now,
                )
            val next =
                current.copy(
                    pending = (current.pending + entry).takeLast(MAX_PENDING_EVENTS),
                    handled = current.handled.takeLast(MAX_HANDLED_EVENTS),
                )
            if (saveLocked(context, next)) key else null
        }

    fun removePending(context: Context, key: String, now: Long) {
        synchronized(lock) {
            val current = loadLocked(context)?.pruned(now) ?: return@synchronized
            val remaining = current.pending.filterNot { it.key == key }
            if (remaining.size != current.pending.size) {
                saveLocked(context, current.copy(pending = remaining))
            }
        }
    }

    /**
     * Durably commits consumption before returning so an event cannot be replayed or duplicated.
     */
    fun consume(context: Context, key: String, now: Long): PendingIntegrationEvent? =
        synchronized(lock) {
            val current = loadLocked(context)?.pruned(now) ?: return@synchronized null
            val entry = current.pending.firstOrNull { it.key == key } ?: return@synchronized null
            val marker =
                HandledIntegrationEvent(
                    alertId = entry.alertId,
                    alertAt = entry.alertAt,
                    expiresAt = entry.alertAt + INTEGRATION_MAX_LATENESS_MS,
                )
            val next =
                current.copy(
                    pending = current.pending.filterNot { it.key == key },
                    handled = (current.handled + marker).takeLast(MAX_HANDLED_EVENTS),
                )
            if (saveLocked(context, next)) entry else null
        }
}

private val integrationWebhookClient: WebhookTransport by lazy {
    HomeAssistantWebhookClient(
        HttpClient(OkHttp) {
            configureWebhookClient()
            engine {
                config {
                    retryOnConnectionFailure(false)
                    followRedirects(false)
                    followSslRedirects(false)
                }
            }
        },
    )
}

private object NoopWebhookTransport : WebhookTransport {
    override suspend fun send(url: String): WebhookSendResult = WebhookSendResult.INVALID
}

private object LazyWebhookTransport : WebhookTransport {
    override suspend fun send(url: String): WebhookSendResult = integrationWebhookClient.send(url)
}

/**
 * Enqueues one background integration dispatch after a scheduled pre-start reminder notification
 * has posted on an allowed channel for a connected home. Only a random opaque event key is placed
 * in WorkManager Data; bill ID, alert ID, route flags and webhook URL stay in sealed preferences.
 */
fun enqueueIntegration(context: Context, alert: Alert) {
    runCatching {
        val appContext = context.applicationContext
        val platform = AndroidPlatform(appContext)
        if (!platform.canConnect || !Notifications.enabled(appContext)) return
        val now = System.currentTimeMillis()
        val state = load(platform)
        val eligible =
            state.eligibleIntegrationReminder(
                alert = alert,
                now = now,
                source = TaskerPostSource.SCHEDULED_REMINDER,
                posted = true,
                channelStatus = TaskerChannelStatus.ALLOWED,
            ) ?: return
        val billId = eligible.place.integrationBillId() ?: return
        val allowSandbox = eligible.place.integrations.telegramSandbox
        val expectedWebhookUrl =
            eligible.place.integrations.webhookUrl.takeIf {
                eligible.place.integrations.webhookActive
            }
        if (!allowSandbox && expectedWebhookUrl == null) return
        val binding =
            IntegrationBinding(
                billId = billId,
                placeCount = state.places.size,
                allowSandbox = allowSandbox,
                expectedWebhookUrl = expectedWebhookUrl,
            )
        val key =
            IntegrationEventStore.enqueue(
                context = appContext,
                alertId = alert.id,
                alertAt = alert.at,
                binding = binding,
                now = now,
            ) ?: return
        val builder =
            OneTimeWorkRequest.Builder(IntegrationWorker::class.java)
                .setInputData(workDataOf(IntegrationWorker.KEY_EVENT to key))
                .addTag(INTEGRATION_WORK_TAG)
        if (expectedWebhookUrl != null) {
            builder.setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
            )
        }
        val enqueued = runCatching {
            WorkManager.getInstance(appContext)
                .enqueueUniqueWork(
                    "$INTEGRATION_WORK_PREFIX$key",
                    ExistingWorkPolicy.KEEP,
                    builder.build(),
                )
        }
            .isSuccess
        if (!enqueued) {
            IntegrationEventStore.removePending(appContext, key, now)
        }
    }
}

/**
 * Single-shot worker that durably consumes an opaque event key, checks notification permission,
 * re-reads sealed household state bound to the original home and opted-in destinations, and runs
 * local sandbox simulation and/or a dedicated no-redirect/no-retry webhook POST with no logs.
 */
class IntegrationWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val key =
            inputData.getString(KEY_EVENT)?.takeIf { it.isNotBlank() } ?: return Result.success()
        val appContext = applicationContext
        val now = System.currentTimeMillis()
        val event = IntegrationEventStore.consume(appContext, key, now) ?: return Result.success()
        val platform = AndroidPlatform(appContext)
        if (!platform.canConnect || !Notifications.enabled(appContext)) return Result.success()
        val binding =
            IntegrationBinding(
                billId = event.billId,
                placeCount = event.placeCount,
                allowSandbox = event.allowSandbox,
                expectedWebhookUrl = event.expectedWebhookUrl,
            )
        val transport =
            if (event.expectedWebhookUrl != null) LazyWebhookTransport else NoopWebhookTransport
        return try {
            val outcome =
                dispatchIntegrationReminder(
                    platform = platform,
                    webhookTransport = transport,
                    alert = Alert(event.alertId, event.alertAt, "", ""),
                    now = now,
                    source = TaskerPostSource.SCHEDULED_REMINDER,
                    posted = true,
                    channelStatus = TaskerChannelStatus.ALLOWED,
                    binding = binding,
                    saveSandbox = platform::saveSandboxIfCurrent,
                )
            if (
                outcome.webhookResult == WebhookSendResult.FAILED ||
                    outcome.webhookResult == WebhookSendResult.INVALID
            ) {
                Result.failure()
            } else {
                Result.success()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.failure()
        }
    }

    companion object {
        internal const val KEY_EVENT = "event_key"
    }
}
