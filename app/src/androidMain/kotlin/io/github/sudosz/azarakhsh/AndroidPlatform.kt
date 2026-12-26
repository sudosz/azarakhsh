package io.github.sudosz.azarakhsh

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val householdWriteLock = Any()

class AndroidPlatform(
    context: Context,
    private val activity: Activity? = null,
    private val launchNotificationPermission: (() -> Unit)? = null,
    private val createCalendarFile: ((String, String, (CalendarExportResult) -> Unit) -> Unit)? =
        null,
    private val requestCalendarPermissions: (suspend () -> Boolean)? = null,
) : Platform {
    private val appContext = context.applicationContext
    private val prefs = AndroidPrefs.get(appContext)
    private val calendarBackend: AndroidCalendarSyncBackend by lazy {
        AndroidCalendarSyncBackend(appContext, requestCalendarPermissions ?: { false })
    }

    // Both isolated variants deliberately lack INTERNET, even with a saved synthetic account.
    override val canConnect: Boolean
        get() =
            BuildConfig.BUILD_TYPE != "preview" &&
                BuildConfig.BUILD_TYPE != "acceptance" &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.INTERNET) ==
                    PackageManager.PERMISSION_GRANTED

    override val reminderStylesSupported: Boolean = true

    override val reminderCountdownSupported: Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    override val reminderSnoozeSupported: Boolean = true

    override val batteryHintSupported: Boolean = true

    override val watchRemindersSupported: Boolean = true

    override val calendarExportSupported: Boolean
        get() = createCalendarFile != null

    override fun exportCalendar(
        fileName: String,
        content: String,
        result: (CalendarExportResult) -> Unit,
    ) {
        val create = createCalendarFile
        if (create == null) {
            result(CalendarExportResult.FAILED)
            return
        }
        create(fileName, content, result)
    }

    override val calendarSyncSupported: Boolean
        get() = canConnect

    override fun calendarSyncBackend(): CalendarSyncBackend? =
        if (canConnect) calendarBackend else null

    override val familyShareSupported: Boolean
        get() = activity != null

    override val telegramSendSupported: Boolean
        get() = canConnect

    override val outageHistorySupported: Boolean
        get() = canConnect

    override val chargingLossClueSupported: Boolean
        get() = canConnect && activity is androidx.lifecycle.LifecycleOwner

    override fun observePlugged(
        onPlugged: (Boolean) -> Unit,
        onReset: () -> Unit,
    ): (() -> Unit)? =
        if (chargingLossClueSupported) {
            observePluggedSignal(activity, appContext, onPlugged, onReset)
        } else {
            null
        }

    override val taskerEventSupported: Boolean
        get() = canConnect

    override fun sendTaskerEvent(): Boolean =
        taskerEventSupported && sendTaskerBroadcast(appContext)

    override val finalEscalationSupported: Boolean
        get() = canConnect && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    override fun readyAcknowledgements(): List<ReadyAck> =
        if (finalEscalationSupported) ReadyAckStore.load(appContext) else emptyList()

    override fun acknowledgeReady(index: Int, window: EscalationWindow): Boolean {
        if (!finalEscalationSupported) return false
        val recorded = ReadyAckStore.serialized {
            runCatching {
                    val state = load(this)
                    ReadyAckStore.acknowledge(
                        appContext,
                        state,
                        index,
                        window,
                        System.currentTimeMillis(),
                    )
                }
                .getOrDefault(false)
        }
        if (recorded) {
            // A ready acknowledgement also stops any active insistent escalation alert immediately.
            runCatching { Notifications.cancelReminder(appContext, "$index-${window.reminderId}") }
        }
        return recorded
    }

    override fun sharePlainText(subject: String, text: String): Boolean {
        val host = activity ?: return false
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, text)
            }
        return runCatching { host.startActivity(Intent.createChooser(send, null)) }.isSuccess
    }

    override val approximate: Boolean
        get() =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !(appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                    .canScheduleExactAlarms()

    override fun read(): String? =
        prefs.getString(AndroidPrefs.KEY_STATE, null)?.let {
            checkNotNull(SecureStateStore.unseal(it))
        }

    override fun save(value: String) {
        val sealed = checkNotNull(SecureStateStore.seal(value))
        synchronized(householdWriteLock) {
            prefs.edit { putString(AndroidPrefs.KEY_STATE, sealed) }
        }
        BackgroundRefresh.setEnabled(appContext, canConnect && connected(this))
        WearPublisher.publish(appContext, this)
        runCatching { HomeWidgets.refreshAll(appContext, value) }
    }

    // A background simulation must never restore a disconnected account or undo a newer edit.
    internal fun saveSandboxIfCurrent(expected: Household, updated: Household): Boolean =
        synchronized(householdWriteLock) {
            if (!expected.matchesSandboxSnapshot(load(this))) return@synchronized false
            val sealed =
                SecureStateStore.seal(Json.encodeToString(updated)) ?: return@synchronized false
            prefs.edit().putString(AndroidPrefs.KEY_STATE, sealed).commit()
        }

    override fun schedule(alerts: List<Alert>) {
        AlarmScheduler.schedule(appContext, alerts)
    }

    override fun enabled(): Boolean = Notifications.enabled(appContext)

    override fun requestNotifications() {
        if (enabled()) return
        val host = activity ?: return

        val needsRuntimePermission =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED

        if (needsRuntimePermission) {
            val asked = prefs.getBoolean(AndroidPrefs.KEY_NOTIFICATION_ASKED, false)
            val canAskAgain =
                host.shouldShowRequestPermissionRationale(
                    Manifest.permission.POST_NOTIFICATIONS,
                )
            if (launchNotificationPermission != null && (!asked || canAskAgain)) {
                prefs.edit { putBoolean(AndroidPrefs.KEY_NOTIFICATION_ASKED, true) }
                launchNotificationPermission.invoke()
            } else {
                openNotificationSettings(host)
            }
        } else {
            openNotificationSettings(host)
        }
    }

    override fun test(title: String, body: String) {
        Notifications.postTest(appContext, title, body)
    }

    fun onNotificationPermissionResult() {
        prefs.edit { putBoolean(AndroidPrefs.KEY_NOTIFICATION_ASKED, true) }
    }

    private fun openNotificationSettings(host: Activity) {
        val intent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, appContext.packageName)
            } else {
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", appContext.packageName, null),
                )
            }
        runCatching { host.startActivity(intent) }
    }
}
