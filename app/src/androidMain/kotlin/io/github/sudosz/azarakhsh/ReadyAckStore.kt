package io.github.sudosz.azarakhsh

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Encrypted store for bounded, immutable "I'm ready" acknowledgements. Callers serialize compound
 * read/modify/write work through [serialized]. No block acquires AlarmScheduler or SnoozeStore
 * locks from inside this lock, keeping the ordering AlarmScheduler -> ReadyAckStore and SnoozeStore
 * (delivery) -> ReadyAckStore.
 */
internal object ReadyAckStore {
    private const val TAG = "AzarakhshReadyAck"
    private val lock = Any()

    fun <T> serialized(block: () -> T): T = synchronized(lock) { block() }

    fun load(context: Context): List<ReadyAck> = serialized {
        val sealed =
            AndroidPrefs.get(context).getString(AndroidPrefs.KEY_READY_ACKS, null)
                ?: return@serialized emptyList()
        val raw = SecureStateStore.unseal(sealed) ?: return@serialized emptyList()
        try {
            Json.decodeFromString<List<ReadyAck>>(raw).takeLast(READY_ACK_LIMIT)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(context: Context, acks: List<ReadyAck>): Boolean = serialized {
        val sealed = SecureStateStore.seal(Json.encodeToString(acks.takeLast(READY_ACK_LIMIT)))
        if (sealed == null) {
            Log.e(TAG, "Local acknowledgement encryption failed; acknowledgement was not persisted")
            return@serialized false
        }
        AndroidPrefs.get(context).edit { putString(AndroidPrefs.KEY_READY_ACKS, sealed) }
        true
    }

    /** Prunes obsolete acknowledgements and optionally consumes one delivered record. */
    fun reconcile(
        context: Context,
        state: Household,
        now: Long,
        consumed: ReadyAck? = null,
    ): Unit = serialized {
        val current = load(context)
        val kept = state.reconcileReadyAcks(current, now, consumed)
        if (kept != current) save(context, kept)
    }

    /** Revalidates the shown window against the saved household and records one earlier ack. */
    fun acknowledge(
        context: Context,
        state: Household,
        index: Int,
        window: EscalationWindow,
        now: Long,
    ): Boolean = serialized {
        val current = load(context)
        val kept = state.prunedReadyAcks(current, now)
        val updated = state.recordReadyAck(index, window, kept, now)
        if (updated == null) {
            if (kept != current) save(context, kept)
            return@serialized false
        }
        if (updated != current && !save(context, updated)) return@serialized false
        true
    }
}
