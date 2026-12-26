package io.github.sudosz.azarakhsh

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.BaseColumns
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.ExtendedProperties
import android.provider.CalendarContract.Reminders
import androidx.core.content.ContextCompat
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Sealed, app-private mapping of home bill IDs to calendar events created by this app. */
internal object CalendarSyncStore {
    private val lock = Any()

    fun <T> serialized(block: () -> T): T = synchronized(lock) { block() }

    fun load(context: Context): CalendarMappingLoad = serialized {
        val raw =
            AndroidPrefs.get(context).getString(AndroidPrefs.KEY_CALENDAR_SYNC, null)
                ?: return@serialized CalendarMappingLoad.Loaded(CalendarSyncMapping())
        val json = SecureStateStore.unseal(raw) ?: return@serialized CalendarMappingLoad.Corrupt
        val mapping =
            try {
                Json.decodeFromString<CalendarSyncMapping>(json)
            } catch (_: Exception) {
                return@serialized CalendarMappingLoad.Corrupt
            }
        CalendarMappingLoad.Loaded(mapping)
    }

    fun save(context: Context, mapping: CalendarSyncMapping): Boolean = serialized {
        if (!mapping.isValid()) return@serialized false
        val json =
            try {
                Json.encodeToString(mapping)
            } catch (_: Exception) {
                return@serialized false
            }
        val sealed = SecureStateStore.seal(json) ?: return@serialized false
        AndroidPrefs.get(context).edit().putString(AndroidPrefs.KEY_CALENDAR_SYNC, sealed).commit()
    }
}

/**
 * CalendarContract adapter. Every provider mutation is preceded by a fresh read verifying the
 * app-owned identity marker and all fields last written; reads/writes require both runtime calendar
 * permissions and are only invoked off the main thread by the shared reconciliation engine.
 */
internal class AndroidCalendarSyncBackend(
    context: Context,
    private val requestPermission: suspend () -> Boolean,
) : CalendarSyncBackend {
    private val appContext = context.applicationContext
    private val resolver: ContentResolver
        get() = appContext.contentResolver

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) ==
            PackageManager.PERMISSION_GRANTED

    override fun hasCalendarPermission(): Boolean =
        granted(Manifest.permission.READ_CALENDAR) && granted(Manifest.permission.WRITE_CALENDAR)

    override suspend fun requestCalendarPermission(): Boolean {
        if (hasCalendarPermission()) return true
        val result =
            try {
                requestPermission()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        return result && hasCalendarPermission()
    }

    override fun writableCalendars(): List<WritableCalendar>? {
        if (!hasCalendarPermission()) return null
        return try {
            val projection =
                arrayOf(
                    Calendars._ID,
                    Calendars.CALENDAR_DISPLAY_NAME,
                    Calendars.CALENDAR_ACCESS_LEVEL,
                    Calendars.ACCOUNT_NAME,
                    Calendars.ACCOUNT_TYPE,
                    Calendars.OWNER_ACCOUNT,
                )
            val selection = "${Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
            val args = arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
            val found = ArrayList<WritableCalendar>()
            resolver
                .query(
                    Calendars.CONTENT_URI,
                    projection,
                    selection,
                    args,
                    "${Calendars._ID} ASC",
                )
                ?.use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow(Calendars._ID)
                    val nameIndex = cursor.getColumnIndexOrThrow(Calendars.CALENDAR_DISPLAY_NAME)
                    val accessIndex = cursor.getColumnIndexOrThrow(Calendars.CALENDAR_ACCESS_LEVEL)
                    val accountIndex = cursor.getColumnIndexOrThrow(Calendars.ACCOUNT_NAME)
                    val typeIndex = cursor.getColumnIndexOrThrow(Calendars.ACCOUNT_TYPE)
                    val ownerIndex = cursor.getColumnIndexOrThrow(Calendars.OWNER_ACCOUNT)
                    while (cursor.moveToNext()) {
                        if (cursor.isNull(idIndex) || cursor.isNull(accessIndex)) continue
                        val id = cursor.getLong(idIndex)
                        if (
                            id < 0 || cursor.getInt(accessIndex) < Calendars.CAL_ACCESS_CONTRIBUTOR
                        ) {
                            continue
                        }
                        val name =
                            cursor.getString(nameIndex)?.trim().orEmpty().ifEmpty { "Calendar" }
                        val account =
                            if (cursor.isNull(accountIndex)) ""
                            else cursor.getString(accountIndex)?.trim().orEmpty()
                        val type =
                            if (cursor.isNull(typeIndex)) ""
                            else cursor.getString(typeIndex)?.trim().orEmpty()
                        val owner =
                            if (cursor.isNull(ownerIndex)) ""
                            else cursor.getString(ownerIndex)?.trim().orEmpty()
                        found += WritableCalendar(id, name, account, type, owner)
                    }
                } ?: return null
            found.distinctBy { it.id }
        } catch (_: Exception) {
            null
        }
    }

    private enum class RelatedRowState {
        NONE,
        PRESENT,
        UNKNOWN,
    }

    private fun relatedRowState(eventId: Long): RelatedRowState {
        val tables =
            listOf(
                Reminders.CONTENT_URI to Reminders.EVENT_ID,
                Attendees.CONTENT_URI to Attendees.EVENT_ID,
                ExtendedProperties.CONTENT_URI to ExtendedProperties.EVENT_ID,
            )
        return try {
            for ((uri, column) in tables) {
                val cursor =
                    resolver.query(
                        uri,
                        arrayOf(BaseColumns._ID),
                        "$column = ?",
                        arrayOf(eventId.toString()),
                        null,
                    ) ?: return RelatedRowState.UNKNOWN
                val present = cursor.use { it.moveToFirst() }
                if (present) return RelatedRowState.PRESENT
            }
            RelatedRowState.NONE
        } catch (permission: SecurityException) {
            throw permission
        } catch (_: Exception) {
            RelatedRowState.UNKNOWN
        }
    }

    override fun readEvent(calendarId: Long, eventId: Long): CalendarEventRead {
        if (!hasCalendarPermission()) return CalendarEventRead.PermissionRequired
        return try {
            val projection =
                arrayOf(
                    Events._ID,
                    Events.CALENDAR_ID,
                    Events.CUSTOM_APP_URI,
                    Events.CUSTOM_APP_PACKAGE,
                    Events.TITLE,
                    Events.DESCRIPTION,
                    Events.DTSTART,
                    Events.DTEND,
                    Events.ALL_DAY,
                    Events.EVENT_TIMEZONE,
                    Events.EVENT_END_TIMEZONE,
                    Events.DURATION,
                    Events.RRULE,
                    Events.RDATE,
                    Events.EXRULE,
                    Events.EXDATE,
                    Events.EVENT_LOCATION,
                    Events.ORGANIZER,
                    Events.ORIGINAL_ID,
                    Events.HAS_ALARM,
                    Events.HAS_ATTENDEE_DATA,
                    Events.HAS_EXTENDED_PROPERTIES,
                    Events.STATUS,
                    Events.ACCESS_LEVEL,
                    Events.AVAILABILITY,
                )
            val found =
                resolver
                    .query(
                        Events.CONTENT_URI,
                        projection,
                        "${Events._ID} = ? AND ${Events.CALENDAR_ID} = ?",
                        arrayOf(eventId.toString(), calendarId.toString()),
                        null,
                    )
                    ?.use { cursor ->
                        if (!cursor.moveToFirst()) return CalendarEventRead.Absent
                        val idIndex = cursor.getColumnIndexOrThrow(Events._ID)
                        val calendarIndex = cursor.getColumnIndexOrThrow(Events.CALENDAR_ID)
                        if (cursor.isNull(idIndex) || cursor.isNull(calendarIndex)) {
                            return CalendarEventRead.Failed
                        }
                        fun text(column: String): String {
                            val index = cursor.getColumnIndexOrThrow(column)
                            return if (cursor.isNull(index)) ""
                            else cursor.getString(index).orEmpty()
                        }
                        fun intOr(column: String, fallback: Int): Int {
                            val index = cursor.getColumnIndexOrThrow(column)
                            return if (cursor.isNull(index)) fallback else cursor.getInt(index)
                        }
                        val startIndex = cursor.getColumnIndexOrThrow(Events.DTSTART)
                        val endIndex = cursor.getColumnIndexOrThrow(Events.DTEND)
                        val extraFields =
                            cursor.isNull(startIndex) ||
                                cursor.isNull(endIndex) ||
                                intOr(Events.ALL_DAY, 0) != 0 ||
                                text(Events.EVENT_TIMEZONE) != "UTC" ||
                                text(Events.EVENT_END_TIMEZONE).isNotEmpty() ||
                                text(Events.DURATION).isNotEmpty() ||
                                text(Events.RRULE).isNotEmpty() ||
                                text(Events.RDATE).isNotEmpty() ||
                                text(Events.EXRULE).isNotEmpty() ||
                                text(Events.EXDATE).isNotEmpty() ||
                                text(Events.EVENT_LOCATION).isNotEmpty() ||
                                text(Events.CUSTOM_APP_PACKAGE).isNotEmpty() ||
                                text(Events.ORGANIZER).isNotEmpty() ||
                                text(Events.ORIGINAL_ID).isNotEmpty() ||
                                intOr(Events.HAS_ALARM, 0) != 0 ||
                                intOr(Events.HAS_ATTENDEE_DATA, 0) != 0 ||
                                intOr(Events.HAS_EXTENDED_PROPERTIES, 0) != 0 ||
                                intOr(Events.STATUS, Events.STATUS_CONFIRMED) !=
                                    Events.STATUS_CONFIRMED ||
                                intOr(Events.ACCESS_LEVEL, Events.ACCESS_DEFAULT) !=
                                    Events.ACCESS_DEFAULT ||
                                intOr(Events.AVAILABILITY, Events.AVAILABILITY_BUSY) !=
                                    Events.AVAILABILITY_BUSY
                        val record =
                            CalendarEventRecord(
                                calendarId = cursor.getLong(calendarIndex),
                                eventId = cursor.getLong(idIndex),
                                identity = text(Events.CUSTOM_APP_URI),
                                title = text(Events.TITLE),
                                description = text(Events.DESCRIPTION),
                                start =
                                    if (cursor.isNull(startIndex)) 0L
                                    else cursor.getLong(startIndex),
                                end = if (cursor.isNull(endIndex)) 0L else cursor.getLong(endIndex),
                                providerDetailsUnchanged = !extraFields,
                            )
                        record
                    } ?: return CalendarEventRead.Failed
            if (!found.providerDetailsUnchanged) return CalendarEventRead.Found(found)
            return when (relatedRowState(eventId)) {
                RelatedRowState.NONE -> CalendarEventRead.Found(found)
                RelatedRowState.PRESENT ->
                    CalendarEventRead.Found(found.copy(providerDetailsUnchanged = false))
                RelatedRowState.UNKNOWN -> CalendarEventRead.Failed
            }
        } catch (_: SecurityException) {
            if (!hasCalendarPermission()) CalendarEventRead.PermissionRequired
            else CalendarEventRead.Failed
        } catch (_: Exception) {
            CalendarEventRead.Failed
        }
    }

    override fun insertEvent(
        calendarId: Long,
        draft: CalendarEventDraft,
        identity: String,
    ): CalendarInsertResult {
        if (!hasCalendarPermission()) return CalendarInsertResult.PermissionRequired
        if (
            calendarId < 0 ||
                !identity.startsWith(CALENDAR_SYNC_IDENTITY_PREFIX) ||
                identity.length <= CALENDAR_SYNC_IDENTITY_PREFIX.length ||
                draft.title.isBlank() ||
                draft.description.isBlank() ||
                draft.start >= draft.end
        ) {
            return CalendarInsertResult.Failed
        }
        return try {
            val values =
                ContentValues().apply {
                    put(Events.CALENDAR_ID, calendarId)
                    put(Events.TITLE, draft.title)
                    put(Events.DESCRIPTION, draft.description)
                    put(Events.DTSTART, draft.start)
                    put(Events.DTEND, draft.end)
                    put(Events.ALL_DAY, 0)
                    put(Events.EVENT_TIMEZONE, "UTC")
                    put(Events.STATUS, Events.STATUS_CONFIRMED)
                    put(Events.ACCESS_LEVEL, Events.ACCESS_DEFAULT)
                    put(Events.AVAILABILITY, Events.AVAILABILITY_BUSY)
                    put(Events.CUSTOM_APP_URI, identity)
                }
            val uri =
                resolver.insert(Events.CONTENT_URI, values) ?: return CalendarInsertResult.Failed
            val eventId = ContentUris.parseId(uri)
            if (eventId <= 0) CalendarInsertResult.Failed
            else CalendarInsertResult.Inserted(eventId)
        } catch (_: SecurityException) {
            if (!hasCalendarPermission()) CalendarInsertResult.PermissionRequired
            else CalendarInsertResult.Failed
        } catch (_: Exception) {
            CalendarInsertResult.Failed
        }
    }

    private enum class VerifyResult {
        MATCHES,
        CHANGED,
        PERMISSION_REQUIRED,
        FAILED,
    }

    private fun verifyUnchanged(expected: CalendarEventRecord): VerifyResult =
        when (val read = readEvent(expected.calendarId, expected.eventId)) {
            CalendarEventRead.PermissionRequired -> VerifyResult.PERMISSION_REQUIRED
            CalendarEventRead.Failed -> VerifyResult.FAILED
            CalendarEventRead.Absent -> VerifyResult.CHANGED
            is CalendarEventRead.Found ->
                if (read.event == expected) VerifyResult.MATCHES else VerifyResult.CHANGED
        }

    private fun relatedWriteGuard(eventId: Long): CalendarWriteResult? =
        try {
            when (relatedRowState(eventId)) {
                RelatedRowState.NONE -> null
                RelatedRowState.PRESENT -> CalendarWriteResult.CHANGED
                RelatedRowState.UNKNOWN -> CalendarWriteResult.FAILED
            }
        } catch (_: SecurityException) {
            if (!hasCalendarPermission()) CalendarWriteResult.PERMISSION_REQUIRED
            else CalendarWriteResult.FAILED
        } catch (_: Exception) {
            CalendarWriteResult.FAILED
        }

    // Re-checks every stored field and each unmanaged field/flag inside the provider mutation
    // itself so a concurrent edit between verifyUnchanged() and the write cannot be overwritten
    // or removed. Related reminder/attendee/extended-property rows are checked just before it.
    private val guardSelection =
        "${Events._ID} = ? AND ${Events.CALENDAR_ID} = ? AND ${Events.CUSTOM_APP_URI} = ? AND " +
            "${Events.TITLE} = ? AND ${Events.DESCRIPTION} = ? AND " +
            "${Events.DTSTART} = ? AND ${Events.DTEND} = ? AND " +
            "COALESCE(${Events.ALL_DAY}, 0) = 0 AND " +
            "${Events.EVENT_TIMEZONE} = 'UTC' AND " +
            "COALESCE(${Events.EVENT_END_TIMEZONE}, '') = '' AND " +
            "COALESCE(${Events.DURATION}, '') = '' AND " +
            "COALESCE(${Events.RRULE}, '') = '' AND " +
            "COALESCE(${Events.RDATE}, '') = '' AND " +
            "COALESCE(${Events.EXRULE}, '') = '' AND " +
            "COALESCE(${Events.EXDATE}, '') = '' AND " +
            "COALESCE(${Events.EVENT_LOCATION}, '') = '' AND " +
            "COALESCE(${Events.CUSTOM_APP_PACKAGE}, '') = '' AND " +
            "COALESCE(${Events.ORGANIZER}, '') = '' AND " +
            "COALESCE(${Events.ORIGINAL_ID}, '') = '' AND " +
            "COALESCE(${Events.HAS_ALARM}, 0) = 0 AND " +
            "COALESCE(${Events.HAS_ATTENDEE_DATA}, 0) = 0 AND " +
            "COALESCE(${Events.HAS_EXTENDED_PROPERTIES}, 0) = 0 AND " +
            "COALESCE(${Events.STATUS}, ${Events.STATUS_CONFIRMED}) = " +
            "${Events.STATUS_CONFIRMED} AND " +
            "COALESCE(${Events.ACCESS_LEVEL}, ${Events.ACCESS_DEFAULT}) = " +
            "${Events.ACCESS_DEFAULT} AND " +
            "COALESCE(${Events.AVAILABILITY}, ${Events.AVAILABILITY_BUSY}) = " +
            "${Events.AVAILABILITY_BUSY}"

    private fun guardArgs(event: CalendarEventRecord) =
        arrayOf(
            event.eventId.toString(),
            event.calendarId.toString(),
            event.identity,
            event.title,
            event.description,
            event.start.toString(),
            event.end.toString(),
        )

    override fun updateEvent(
        event: CalendarEventRecord,
        draft: CalendarEventDraft,
    ): CalendarWriteResult {
        if (!hasCalendarPermission()) return CalendarWriteResult.PERMISSION_REQUIRED
        if (draft.title.isBlank() || draft.description.isBlank() || draft.start >= draft.end) {
            return CalendarWriteResult.FAILED
        }
        when (verifyUnchanged(event)) {
            VerifyResult.PERMISSION_REQUIRED -> return CalendarWriteResult.PERMISSION_REQUIRED
            VerifyResult.FAILED -> return CalendarWriteResult.FAILED
            VerifyResult.CHANGED -> return CalendarWriteResult.CHANGED
            VerifyResult.MATCHES -> Unit
        }
        relatedWriteGuard(event.eventId)?.let {
            return it
        }
        return try {
            val values =
                ContentValues().apply {
                    put(Events.TITLE, draft.title)
                    put(Events.DESCRIPTION, draft.description)
                    put(Events.DTSTART, draft.start)
                    put(Events.DTEND, draft.end)
                    put(Events.ALL_DAY, 0)
                    put(Events.EVENT_TIMEZONE, "UTC")
                    put(Events.STATUS, Events.STATUS_CONFIRMED)
                    put(Events.ACCESS_LEVEL, Events.ACCESS_DEFAULT)
                    put(Events.AVAILABILITY, Events.AVAILABILITY_BUSY)
                }
            val rows =
                resolver.update(
                    Events.CONTENT_URI,
                    values,
                    guardSelection,
                    guardArgs(event),
                )
            when {
                rows == 1 -> CalendarWriteResult.OK
                rows == 0 -> CalendarWriteResult.CHANGED
                else -> CalendarWriteResult.FAILED
            }
        } catch (_: SecurityException) {
            if (!hasCalendarPermission()) CalendarWriteResult.PERMISSION_REQUIRED
            else CalendarWriteResult.FAILED
        } catch (_: Exception) {
            CalendarWriteResult.FAILED
        }
    }

    override fun deleteEvent(event: CalendarEventRecord): CalendarWriteResult {
        if (!hasCalendarPermission()) return CalendarWriteResult.PERMISSION_REQUIRED
        when (verifyUnchanged(event)) {
            VerifyResult.PERMISSION_REQUIRED -> return CalendarWriteResult.PERMISSION_REQUIRED
            VerifyResult.FAILED -> return CalendarWriteResult.FAILED
            VerifyResult.CHANGED -> return CalendarWriteResult.CHANGED
            VerifyResult.MATCHES -> Unit
        }
        relatedWriteGuard(event.eventId)?.let {
            return it
        }
        return try {
            val rows = resolver.delete(Events.CONTENT_URI, guardSelection, guardArgs(event))
            when {
                rows == 1 -> CalendarWriteResult.OK
                rows == 0 -> CalendarWriteResult.CHANGED
                else -> CalendarWriteResult.FAILED
            }
        } catch (_: SecurityException) {
            if (!hasCalendarPermission()) CalendarWriteResult.PERMISSION_REQUIRED
            else CalendarWriteResult.FAILED
        } catch (_: Exception) {
            CalendarWriteResult.FAILED
        }
    }

    override fun loadMapping(): CalendarMappingLoad = CalendarSyncStore.load(appContext)

    override fun saveMapping(mapping: CalendarSyncMapping): Boolean =
        CalendarSyncStore.save(appContext, mapping)

    override fun newIdentity(): String = "$CALENDAR_SYNC_IDENTITY_PREFIX${UUID.randomUUID()}"
}
