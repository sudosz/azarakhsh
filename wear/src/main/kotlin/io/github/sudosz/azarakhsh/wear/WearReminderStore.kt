package io.github.sudosz.azarakhsh.wear

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit

/**
 * Stores only the watch reminder consent flag, an ordering timestamp tombstone and (after the
 * watch's own opt-in) the validated reminder plan. Summaries and legacy plaintext summary keys are
 * never persisted: display text is kept in process memory and refreshed from the Wear Data Layer.
 * Reminder payloads received before opt-in are not persisted; enabling consent reloads the latest
 * Data Layer item. Revoking consent cancels alarms/notifications and wipes the plan while retaining
 * the timestamp tombstone so older payloads cannot resurrect reminders.
 */
internal object WearReminderStore {
    private const val PREFS = "wear_reminders"
    private const val KEY_TIMESTAMP = "timestamp"
    private const val KEY_PLAN = "plan"
    private const val KEY_CONSENT = "consent"
    private const val LEGACY_KEY_SUMMARY = "summary"
    private const val ACTION_REMINDER = "io.github.sudosz.azarakhsh.wear.action.REMINDER"
    const val EXTRA_AT = "io.github.sudosz.azarakhsh.wear.extra.AT"
    const val EXTRA_KIND = "io.github.sudosz.azarakhsh.wear.extra.KIND"
    private const val CHANNEL_ID = "wear_outage_reminders"
    private const val NOTIFICATION_TAG = "azarakhsh.wear.reminder"

    // Display state only: summaries are never written to SharedPreferences.
    private var memorySummary: String? = null
    private var memoryTimestamp: Long = 0L

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun cleanupLegacy(prefs: SharedPreferences, consent: Boolean) {
        val removeOldSummary = prefs.contains(LEGACY_KEY_SUMMARY)
        val removeUnconsentedPlan = !consent && prefs.contains(KEY_PLAN)
        if (!removeOldSummary && !removeUnconsentedPlan) return
        prefs.edit(commit = true) {
            if (removeOldSummary) remove(LEGACY_KEY_SUMMARY)
            if (removeUnconsentedPlan) remove(KEY_PLAN)
        }
    }

    private fun readPersisted(context: Context, consent: Boolean): WearPersistedState {
        val prefs = prefs(context)
        cleanupLegacy(prefs, consent)
        val timestamp = prefs.getLong(KEY_TIMESTAMP, 0L)
        val storedPlan =
            if (consent && timestamp > 0L) {
                prefs.getString(KEY_PLAN, null)?.let(::decodeWearPlan)
            } else {
                null
            }
        return WearPersistencePolicy.read(consent, timestamp, storedPlan)
    }

    private fun readRawPersisted(context: Context): WearPersistedState {
        val prefs = prefs(context)
        val timestamp = prefs.getLong(KEY_TIMESTAMP, 0L)
        val storedPlan =
            if (timestamp > 0L) {
                prefs.getString(KEY_PLAN, null)?.let(::decodeWearPlan)
            } else {
                null
            }
        return WearPersistedState(
            timestamp = if (timestamp > 0L) timestamp else 0L,
            plan = storedPlan ?: WearReminderPlan.DISABLED,
        )
    }

    private fun writePersisted(
        context: Context,
        state: WearPersistedState,
        consent: Boolean,
    ) {
        prefs(context).edit(commit = true) {
            remove(LEGACY_KEY_SUMMARY)
            if (state.timestamp > 0L) {
                putLong(KEY_TIMESTAMP, state.timestamp)
                if (consent && state.plan.enabled) {
                    putString(KEY_PLAN, encodeWearPlan(state.plan))
                } else {
                    remove(KEY_PLAN)
                }
            } else {
                remove(KEY_TIMESTAMP)
                remove(KEY_PLAN)
            }
        }
    }

    @Synchronized
    fun watchState(context: Context): WatchState {
        val consent = consent(context)
        val persisted = readPersisted(context, consent)
        return WatchState(
            summary = memorySummary,
            timestamp = memoryTimestamp,
            plan = if (consent) persisted.plan else WearReminderPlan.DISABLED,
        )
    }

    @Synchronized
    fun consent(context: Context): Boolean = prefs(context).getBoolean(KEY_CONSENT, false)

    @Synchronized
    fun setConsent(context: Context, enabled: Boolean) {
        if (enabled) {
            val hadConsent = consent(context)
            prefs(context).edit(commit = true) {
                putBoolean(KEY_CONSENT, true)
                remove(LEGACY_KEY_SUMMARY)
                // Never retain a payload received while opt-in was off; reload latest instead.
                if (!hadConsent) remove(KEY_PLAN)
            }
            reconcileScheduling(context, System.currentTimeMillis())
            return
        }
        val current = readRawPersisted(context)
        prefs(context).edit(commit = true) { putBoolean(KEY_CONSENT, false) }
        cancelAlarms(context, current.plan)
        writePersisted(context, WearPersistencePolicy.revocation(current), consent = false)
        cancelActiveNotifications(context)
    }

    fun notificationsEnabled(context: Context): Boolean {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @Synchronized
    fun applyState(context: Context, incoming: WatchState, now: Long): Boolean {
        val consent = consent(context)
        val persisted = readPersisted(context, consent)
        var changed = false
        val updated = WearPersistencePolicy.apply(persisted, consent, incoming)
        val nextPersisted =
            if (updated != null) {
                cancelAlarms(context, persisted.plan)
                writePersisted(context, updated, consent = true)
                if (!updated.plan.enabled) cancelActiveNotifications(context)
                changed = true
                updated
            } else {
                persisted
            }
        if (acceptWearDisplay(memoryTimestamp, persisted.timestamp, incoming)) {
            memorySummary = incoming.summary ?: ""
            memoryTimestamp = incoming.timestamp
            changed = true
        }
        if (consent) {
            scheduleAlarms(
                context,
                WearWatchStoreState(nextPersisted.timestamp, memorySummary, nextPersisted.plan),
                now,
            )
        }
        return changed
    }

    /**
     * Called when the watch UI enables consent and reloads the authoritative latest Data Layer
     * item. Equal to a revocation/clear tombstone is allowed so a still-current plan is restored;
     * older payloads stay rejected by the ordering tombstone.
     */
    @Synchronized
    fun applyLatestOnConsent(context: Context, latest: WatchState, now: Long): Boolean {
        val consent = consent(context)
        val persisted = readPersisted(context, consent)
        var changed = false
        val restored =
            WearPersistencePolicy.restoreLatestOnConsent(persisted, consent, latest)?.let { state ->
                // Prune obsolete times so an equal-timestamp reload cannot restore past reminders.
                val pruned =
                    WearWatchStoreState(state.timestamp, memorySummary, state.plan).prune(now).plan
                state.copy(plan = pruned)
            }
        val nextPersisted =
            if (restored != null) {
                cancelAlarms(context, persisted.plan)
                writePersisted(context, restored, consent = true)
                if (!restored.plan.enabled) cancelActiveNotifications(context)
                changed = true
                restored
            } else {
                persisted
            }
        if (acceptWearDisplay(memoryTimestamp, persisted.timestamp, latest)) {
            memorySummary = latest.summary ?: ""
            memoryTimestamp = latest.timestamp
            changed = true
        }
        if (consent) {
            scheduleAlarms(
                context,
                WearWatchStoreState(nextPersisted.timestamp, memorySummary, nextPersisted.plan),
                now,
            )
        }
        return changed
    }

    @Synchronized
    fun clear(context: Context) {
        val consent = consent(context)
        val persisted = readPersisted(context, consent)
        cancelAlarms(context, persisted.plan)
        if (consent) {
            writePersisted(context, WearPersistencePolicy.cleared(persisted), consent = true)
        }
        cancelActiveNotifications(context)
        val displayTimestamp = maxOf(memoryTimestamp, persisted.timestamp)
        if (displayTimestamp > 0L) {
            memorySummary = ""
            memoryTimestamp = displayTimestamp
        }
    }

    @Synchronized
    fun reconcileScheduling(context: Context, now: Long) {
        val consent = consent(context)
        val persisted = readPersisted(context, consent)
        if (!consent) return
        val current = WearWatchStoreState(persisted.timestamp, memorySummary, persisted.plan)
        val pruned = current.prune(now)
        cancelAlarms(context, persisted.plan)
        if (pruned.plan != persisted.plan) {
            writePersisted(context, persisted.copy(plan = pruned.plan), consent = true)
        }
        if (persisted.plan.enabled && !pruned.plan.enabled) cancelActiveNotifications(context)
        scheduleAlarms(context, pruned, now)
    }

    /**
     * Called when the watch UI resumes: keeps already-pending alarms (so an inexact alarm that is
     * running late is not dropped), schedules future reminders only if consent and notification
     * permission still allow delivery, and cancels them otherwise.
     */
    @Synchronized
    fun ensureScheduled(context: Context, now: Long) {
        val consent = consent(context)
        val persisted = readPersisted(context, consent)
        val current = WearWatchStoreState(persisted.timestamp, memorySummary, persisted.plan)
        if (
            WearReminderPolicy.shouldSchedule(
                watchConsent = consent,
                notificationsEnabled = notificationsEnabled(context),
                planEnabled = persisted.plan.enabled,
            )
        ) {
            scheduleAlarms(context, current, now)
        } else {
            cancelAlarms(context, persisted.plan)
        }
    }

    @Synchronized
    fun due(context: Context, at: Long, kind: WearReminderKind, now: Long): WearDueReminder? {
        if (!consent(context)) return null
        val persisted = readPersisted(context, true)
        val current = WearWatchStoreState(persisted.timestamp, memorySummary, persisted.plan)
        return when (val decision = current.deliver(at, kind, now)) {
            WearDeliveryDecision.Ignored,
            WearDeliveryDecision.Early -> null

            is WearDeliveryDecision.LateDropped -> {
                writePersisted(
                    context,
                    persisted.copy(plan = decision.nextState.plan),
                    consent = true,
                )
                null
            }

            is WearDeliveryDecision.Deliver -> {
                writePersisted(
                    context,
                    persisted.copy(plan = decision.due.nextState.plan),
                    consent = true,
                )
                decision.due
            }
        }
    }

    private fun scheduleAlarms(context: Context, state: WearWatchStoreState, now: Long) {
        if (
            !WearReminderPolicy.shouldSchedule(
                watchConsent = consent(context),
                notificationsEnabled = notificationsEnabled(context),
                planEnabled = state.plan.enabled,
            )
        ) {
            return
        }
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (reminder in state.active(now)) {
            val pending =
                reminderPendingIntent(
                    context,
                    reminder,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ) ?: continue
            runCatching {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.at, pending)
            }
        }
    }

    private fun cancelAlarms(context: Context, plan: WearReminderPlan) {
        if (!plan.enabled) return
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (reminder in plan.reminders) {
            val pending =
                reminderPendingIntent(
                    context,
                    reminder,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                ) ?: continue
            runCatching { manager.cancel(pending) }
            pending.cancel()
        }
    }

    private fun reminderPendingIntent(
        context: Context,
        reminder: WearReminder,
        flags: Int,
    ): PendingIntent? {
        val intent =
            Intent(context, WearReminderReceiver::class.java).apply {
                action = ACTION_REMINDER
                data =
                    Uri.Builder()
                        .scheme("azarakhsh-wear")
                        .authority("reminder")
                        .appendPath(reminder.kind.code.toString())
                        .appendPath(reminder.at.toString())
                        .build()
                putExtra(EXTRA_AT, reminder.at)
                putExtra(EXTRA_KIND, reminder.kind.code)
            }
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }

    @SuppressLint("MissingPermission")
    internal fun post(context: Context, due: WearDueReminder) {
        if (!notificationsEnabled(context)) return
        ensureChannel(context)
        val title = WearReminderText.title(due.language, due.reminder.kind, due.sample)
        val body = WearReminderText.body(due.language, due.reminder.kind)
        val openApp =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setWhen(due.reminder.at)
                .setShowWhen(true)
                .setContentIntent(openApp)
                .build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(NOTIFICATION_TAG, notificationId(due.reminder), notification)
        }
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        // Never recreate or edit an existing channel; the user may have tuned or disabled it.
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.wear_channel_name),
                    NotificationManager.IMPORTANCE_HIGH,
                )
                .apply {
                    description = context.getString(R.string.wear_channel_description)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    setShowBadge(true)
                }
        manager.createNotificationChannel(channel)
    }

    private fun notificationId(reminder: WearReminder): Int {
        val mixed = reminder.at xor (reminder.at ushr 32) xor reminder.kind.code.toLong()
        val hash = mixed.hashCode() and 0x7fffffff
        return if (hash == 0) 1 else hash
    }

    private fun cancelActiveNotifications(context: Context) {
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            for (status in manager.activeNotifications) {
                if (status.tag == NOTIFICATION_TAG) manager.cancel(status.tag, status.id)
            }
        }
    }
}
