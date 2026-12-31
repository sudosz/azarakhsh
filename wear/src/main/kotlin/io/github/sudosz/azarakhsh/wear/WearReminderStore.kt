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
import androidx.wear.tiles.TileService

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
    private const val KEY_SNOOZE = "snooze"
    private const val KEY_CONSENT = "consent"
    private const val LEGACY_KEY_SUMMARY = "summary"
    private const val ACTION_REMINDER = "io.github.sudosz.azarakhsh.wear.action.REMINDER"
    const val EXTRA_AT = "io.github.sudosz.azarakhsh.wear.extra.AT"
    const val EXTRA_KIND = "io.github.sudosz.azarakhsh.wear.extra.KIND"
    private const val CHANNEL_ID = "wear_outage_reminders"
    private const val NOTIFICATION_TAG = "azarakhsh.wear.reminder"

    // Display state only: summaries and display metadata are never written to SharedPreferences.
    private var memorySummary: String? = null
    private var memoryDisplay: WearDisplayPayload? = null
    private var memoryTimestamp: Long = 0L

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readSnooze(context: Context): WearSnoozeState =
        decodeWearSnoozeState(prefs(context).getString(KEY_SNOOZE, null))

    private fun writeSnooze(context: Context, state: WearSnoozeState) {
        val prefs = prefs(context)
        if (state.notices.isEmpty() && state.pending.isEmpty()) {
            if (prefs.contains(KEY_SNOOZE)) {
                prefs.edit(commit = true) { remove(KEY_SNOOZE) }
            }
            return
        }
        prefs.edit(commit = true) {
            putString(KEY_SNOOZE, encodeWearSnoozeState(state))
        }
    }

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
            displayPayload = memoryDisplay,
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
            if (!hadConsent) clearSnoozes(context, readSnooze(context))
            reconcileScheduling(context, System.currentTimeMillis())
            return
        }
        val current = readRawPersisted(context)
        prefs(context).edit(commit = true) { putBoolean(KEY_CONSENT, false) }
        cancelAlarms(context, current.plan)
        clearSnoozes(context, readSnooze(context))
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
    fun applyState(
        context: Context,
        incoming: WatchState,
        now: Long,
        notifyTile: Boolean = true,
    ): Boolean {
        val consent = consent(context)
        val persisted = readPersisted(context, consent)
        var changed = false
        val updated = WearPersistencePolicy.apply(persisted, consent, incoming)
        val nextPersisted =
            if (updated != null) {
                cancelAlarms(context, persisted.plan)
                // A newer plan is a replan: cancel every pending snooze and one-time action.
                clearSnoozes(context, readSnooze(context))
                writePersisted(context, updated, consent = true)
                if (!updated.plan.enabled) cancelActiveNotifications(context)
                changed = true
                updated
            } else {
                persisted
            }
        if (acceptWearDisplay(memoryTimestamp, persisted.timestamp, incoming)) {
            memorySummary = incoming.summary ?: ""
            memoryDisplay = incoming.displayPayload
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
        if (changed && notifyTile) requestTileUpdate(context)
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
                if (
                    !consent ||
                        !restored.plan.enabled ||
                        restored.timestamp != persisted.timestamp ||
                        restored.plan != persisted.plan
                ) {
                    clearSnoozes(context, readSnooze(context))
                }
                writePersisted(context, restored, consent = true)
                if (!restored.plan.enabled) cancelActiveNotifications(context)
                changed = true
                restored
            } else {
                persisted
            }
        if (acceptWearDisplay(memoryTimestamp, persisted.timestamp, latest)) {
            memorySummary = latest.summary ?: ""
            memoryDisplay = latest.displayPayload
            memoryTimestamp = latest.timestamp
            changed = true
        }
        if (consent) {
            scheduleAlarms(
                context,
                WearWatchStoreState(nextPersisted.timestamp, memorySummary, nextPersisted.plan),
                now,
            )
            reconcileSnoozes(context, nextPersisted, now)
        }
        if (changed) requestTileUpdate(context)
        return changed
    }

    @Synchronized
    fun clear(context: Context) {
        val consent = consent(context)
        val persisted = readPersisted(context, consent)
        cancelAlarms(context, persisted.plan)
        clearSnoozes(context, readSnooze(context))
        if (consent) {
            writePersisted(context, WearPersistencePolicy.cleared(persisted), consent = true)
        }
        cancelActiveNotifications(context)
        val displayTimestamp = maxOf(memoryTimestamp, persisted.timestamp)
        if (displayTimestamp > 0L) {
            memorySummary = ""
            memoryDisplay = null
            memoryTimestamp = displayTimestamp
        }
        requestTileUpdate(context)
    }

    private fun requestTileUpdate(context: Context) {
        runCatching {
            TileService.getUpdater(context.applicationContext)
                .requestUpdate(AzarakhshTileService::class.java)
        }
    }

    @Synchronized
    fun reconcileScheduling(context: Context, now: Long) {
        val consent = consent(context)
        val persisted = readPersisted(context, consent)
        if (!consent) {
            val snoozes = readSnooze(context)
            if (snoozes != WearSnoozeState.EMPTY) clearSnoozes(context, snoozes)
            return
        }
        val current = WearWatchStoreState(persisted.timestamp, memorySummary, persisted.plan)
        val pruned = current.prune(now)
        val effectivePersisted =
            if (pruned.plan != persisted.plan) {
                persisted.copy(plan = pruned.plan)
            } else {
                persisted
            }
        cancelAlarms(context, persisted.plan)
        if (pruned.plan != persisted.plan) {
            writePersisted(context, effectivePersisted, consent = true)
        }
        if (persisted.plan.enabled && !pruned.plan.enabled) cancelActiveNotifications(context)
        scheduleAlarms(context, pruned, now)
        reconcileSnoozes(context, effectivePersisted, now)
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
            reconcileSnoozes(context, persisted, now)
        } else {
            cancelAlarms(context, persisted.plan)
            val snoozes = readSnooze(context)
            if (!consent || !persisted.plan.enabled) {
                clearSnoozes(context, snoozes)
            } else {
                cancelSnoozeDeliveryAlarms(context, snoozes)
            }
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

    /**
     * Handles the notification's one-time snooze action. A replay, stale plan generation, revoked
     * consent, disabled notifications or missing notice is ignored; a successful action consumes
     * the notice, persists the five-minute follow-up and cancels the original alert.
     */
    @Synchronized
    fun snooze(
        context: Context,
        reminder: WearReminder,
        actionPlanTimestamp: Long,
        now: Long,
    ) {
        val consent = consent(context)
        if (!consent) return
        val persisted = readPersisted(context, true)
        val decision =
            WearSnoozePolicy.schedule(
                state = readSnooze(context),
                planEnabled = persisted.plan.enabled,
                planTimestamp = persisted.timestamp,
                consent = consent,
                notificationsEnabled = notificationsEnabled(context),
                reminder = reminder,
                actionPlanTimestamp = actionPlanTimestamp,
                now = now,
            )
        if (decision !is WearSnoozeDecision.Scheduled) return
        writeSnooze(context, decision.nextState)
        scheduleSnoozeAlarm(context, decision.record)
        WearSnoozeIntents.actionPendingIntent(
                context,
                reminder,
                actionPlanTimestamp,
                PendingIntent.FLAG_NO_CREATE,
            )
            ?.cancel()
        runCatching {
            NotificationManagerCompat.from(context)
                .cancel(NOTIFICATION_TAG, notificationId(reminder))
        }
    }

    /**
     * Handles the five-minute snooze alarm. Delivery is never early and is written as consumed
     * before posting, so duplicate broadcasts cannot post twice; the follow-up has no snooze
     * action, preventing re-snoozing. Too-late or invalidated records are dropped silently.
     */
    @Synchronized
    fun deliverSnooze(
        context: Context,
        reminder: WearReminder,
        actionPlanTimestamp: Long,
        actionDueAt: Long,
        now: Long,
    ) {
        val consent = consent(context)
        if (!consent) return
        val persisted = readPersisted(context, true)
        val notifications = notificationsEnabled(context)
        when (
            val decision =
                WearSnoozePolicy.deliver(
                    state = readSnooze(context),
                    planEnabled = persisted.plan.enabled,
                    planTimestamp = persisted.timestamp,
                    consent = consent,
                    notificationsEnabled = notifications,
                    reminder = reminder,
                    actionPlanTimestamp = actionPlanTimestamp,
                    actionDueAt = actionDueAt,
                    now = now,
                )
        ) {
            WearSnoozeDeliveryDecision.Ignored,
            WearSnoozeDeliveryDecision.Early -> Unit

            is WearSnoozeDeliveryDecision.LateDropped -> {
                writeSnooze(context, decision.nextState)
            }

            is WearSnoozeDeliveryDecision.Deliver -> {
                writeSnooze(context, decision.due.nextState)
                postSnoozed(
                    context,
                    persisted.plan.language,
                    persisted.plan.sample,
                    reminder,
                    decision.due.dueAt,
                )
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

    private fun scheduleSnoozeAlarm(context: Context, record: WearSnoozeRecord) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending =
            WearSnoozeIntents.deliveryPendingIntent(
                context,
                record.reminder,
                record.planTimestamp,
                record.dueAt,
                PendingIntent.FLAG_UPDATE_CURRENT,
            ) ?: return
        runCatching {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, record.dueAt, pending)
        }
    }

    private fun cancelSnoozeDeliveryAlarms(context: Context, state: WearSnoozeState) {
        if (state.pending.isEmpty()) return
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (record in state.pending) {
            val pending =
                WearSnoozeIntents.deliveryPendingIntent(
                    context,
                    record.reminder,
                    record.planTimestamp,
                    record.dueAt,
                    PendingIntent.FLAG_NO_CREATE,
                ) ?: continue
            runCatching { manager.cancel(pending) }
            pending.cancel()
        }
    }

    private fun cancelSnoozeActions(context: Context, notices: List<WearSnoozeNotice>) {
        for (notice in notices) {
            WearSnoozeIntents.actionPendingIntent(
                    context,
                    notice.reminder,
                    notice.planTimestamp,
                    PendingIntent.FLAG_NO_CREATE,
                )
                ?.cancel()
        }
    }

    private fun clearSnoozes(context: Context, state: WearSnoozeState) {
        cancelSnoozeDeliveryAlarms(context, state)
        cancelSnoozeActions(context, state.notices)
        writeSnooze(context, WearSnoozeState.EMPTY)
    }

    private fun reconcileSnoozes(context: Context, persisted: WearPersistedState, now: Long) {
        val before = readSnooze(context)
        val after =
            WearSnoozePolicy.reconcile(
                state = before,
                planEnabled = persisted.plan.enabled,
                planTimestamp = persisted.timestamp,
                consent = true,
                now = now,
            )
        cancelSnoozeDeliveryAlarms(context, before)
        if (after != before) {
            val removedNotices = before.notices.filterNot { it in after.notices }
            cancelSnoozeActions(context, removedNotices)
            writeSnooze(context, after)
        }
        if (
            WearReminderPolicy.shouldSchedule(
                watchConsent = true,
                notificationsEnabled = notificationsEnabled(context),
                planEnabled = persisted.plan.enabled,
            )
        ) {
            after.pending.forEach { scheduleSnoozeAlarm(context, it) }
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
    @Synchronized
    internal fun post(
        context: Context,
        due: WearDueReminder,
        postedAt: Long = System.currentTimeMillis(),
    ) {
        if (!notificationsEnabled(context) || !consent(context)) return
        val persisted = readPersisted(context, true)
        if (persisted.timestamp != due.nextState.timestamp || !persisted.plan.enabled) return
        val snoozeState =
            WearSnoozePolicy.rememberNotice(
                state = readSnooze(context),
                planEnabled = persisted.plan.enabled,
                planTimestamp = persisted.timestamp,
                reminder = due.reminder,
                postedAt = postedAt,
            )
        ensureChannel(context)
        val title = WearReminderText.title(due.language, due.reminder.kind, due.sample)
        val body = WearReminderText.body(due.language, due.reminder.kind)
        val builder =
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
                .setContentIntent(openAppIntent(context))
        if (snoozeState != null) {
            val action =
                WearSnoozeIntents.actionPendingIntent(
                    context,
                    due.reminder,
                    due.nextState.timestamp,
                    PendingIntent.FLAG_UPDATE_CURRENT,
                )
            if (action != null) {
                builder.addAction(
                    R.drawable.ic_launcher,
                    WearReminderText.snoozeAction(due.language),
                    action,
                )
            }
        }
        val posted = runCatching {
            NotificationManagerCompat.from(context)
                .notify(
                    NOTIFICATION_TAG,
                    notificationId(due.reminder),
                    builder.build(),
                )
        }
            .isSuccess
        if (posted && snoozeState != null) {
            writeSnooze(context, snoozeState)
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    private fun postSnoozed(
        context: Context,
        language: WearLanguage,
        sample: Boolean,
        reminder: WearReminder,
        dueAt: Long,
    ) {
        if (!notificationsEnabled(context)) return
        ensureChannel(context)
        val title = WearReminderText.title(language, reminder.kind, sample, snoozed = true)
        val body = WearReminderText.body(language, reminder.kind, snoozed = true)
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
                .setWhen(dueAt)
                .setShowWhen(true)
                .setContentIntent(openAppIntent(context))
                .build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(NOTIFICATION_TAG, notificationId(reminder), notification)
        }
    }

    private fun openAppIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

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
