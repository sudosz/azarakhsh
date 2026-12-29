@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.sudosz.azarakhsh

import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter

private const val TEST_ID = "azarakhsh.test"

/** Swift Keychain callbacks registered before the first Compose invocation. */
interface IosStateStore {
    /** One atomic keychain read under a single lock: absent, loaded or failed. */
    fun readState(): IosStateRead

    fun save(value: String): Boolean
}

/** Result of a single atomic keychain read; [payload] is null when absent or failed. */
class IosStateRead(val payload: String?, val failed: Boolean)

/** Completion callback for a background sync pass. */
interface IosSyncCallback {
    fun onSyncFinished(success: Boolean)
}

/**
 * iOS platform: state comes from the Swift Keychain store, local alerts from UserNotifications. No
 * provider credentials in NSUserDefaults, no private APIs.
 */
object IosPlatform : Platform {
    private var store: IosStateStore? = null
    private val center = UNUserNotificationCenter.currentNotificationCenter()

    fun configure(store: IosStateStore) {
        this.store = store
        checkAuthorization()
    }

    // Provider sync is enabled only after the Swift Keychain store is registered.
    override val canConnect: Boolean
        get() = store != null

    override val approximate: Boolean
        get() = false

    // Null means the keychain genuinely has no saved state; anything else throws so a failed
    // read is never mistaken for an absent first-run state.
    override fun read(): String? {
        val s = store ?: throw IllegalStateException("iOS state store is not configured")
        val read = s.readState()
        if (read.failed) throw IllegalStateException("iOS keychain read failed")
        return read.payload
    }

    override fun save(value: String) {
        check(store?.save(value) == true)
    }

    override fun schedule(alerts: List<Alert>) {
        center.removeAllPendingNotificationRequests()
        val now = Clock.System.now().toEpochMilliseconds()
        for (alert in alerts.take(60)) {
            val seconds = ((alert.at - now).coerceAtLeast(1_000L)) / 1000.0
            val content = UNMutableNotificationContent()
            content.setTitle(alert.title)
            content.setBody(alert.body)
            content.setSound(UNNotificationSound.defaultSound)
            val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(seconds, false)
            val request = UNNotificationRequest.requestWithIdentifier(alert.id, content, trigger)
            center.addNotificationRequest(request, null)
        }
    }

    private val authorized = mutableStateOf(false)

    override fun enabled() = authorized.value

    fun checkAuthorization() {
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val status = settings?.authorizationStatus
            authorized.value =
                status == UNAuthorizationStatusAuthorized ||
                    status == UNAuthorizationStatusProvisional ||
                    status == UNAuthorizationStatusEphemeral
        }
    }

    override fun requestNotifications() {
        center.requestAuthorizationWithOptions(
            UNAuthorizationOptionAlert or UNAuthorizationOptionBadge or UNAuthorizationOptionSound,
        ) { granted, _ ->
            authorized.value = granted
            if (granted) {
                iosScope.launch {
                    // Recompute from saved state so newly permitted alerts are queued.
                    runCatching { refresh(IosPlatform) }
                }
            }
        }
    }

    override fun test(title: String, body: String) {
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val status = settings?.authorizationStatus
            val allowed =
                status == UNAuthorizationStatusAuthorized ||
                    status == UNAuthorizationStatusProvisional ||
                    status == UNAuthorizationStatusEphemeral
            if (!allowed) return@getNotificationSettingsWithCompletionHandler
            val content = UNMutableNotificationContent()
            content.setTitle(title)
            content.setBody(body)
            content.setSound(UNNotificationSound.defaultSound)
            val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(1.0, false)
            val request = UNNotificationRequest.requestWithIdentifier(TEST_ID, content, trigger)
            center.addNotificationRequest(request, null)
        }
    }
}

private val iosScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

fun syncIos(callback: IosSyncCallback) {
    iosScope.launch {
        val success = runCatching {
            sync(IosPlatform, background = true)
            load(IosPlatform).places.none { it.feed.status == SyncStatus.STALE }
        }
            .getOrDefault(false)
        callback.onSyncFinished(success)
    }
}

fun refreshIos() {
    IosPlatform.checkAuthorization()
    runCatching { refresh(IosPlatform) }
}

fun watchSummaryIos(): String = runCatching { watchSummary(IosPlatform) }.getOrDefault("")

fun watchStatusIos(): String = runCatching {
    val state = load(IosPlatform)
    val feed = state.watchHome(nowMs())?.feed ?: return@runCatching "UNKNOWN"
    when {
        feed.status != SyncStatus.FRESH -> feed.status.name
        state.offline || feed.stale(nowMs()) -> "STALE"
        else -> "FRESH"
    }
}
    .getOrDefault("UNKNOWN")
