package com.shifttracker.app.share

import android.Manifest
import android.accounts.Account
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.OperationApplicationException
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.database.SQLException
import android.net.Uri
import android.os.Bundle
import android.os.RemoteException
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.util.Log
import androidx.core.content.ContextCompat
import com.shifttracker.app.R
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.domain.CoworkerShift
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.domain.SharedEvent
import com.shifttracker.app.domain.SharedPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** How this phone takes part in a shared calendar. */
data class Sharing(
    val calendarId: Long,
    val calendarName: String,
    /** What the co-worker sees in front of each shift. */
    val name: String,
    /** Marks the events of this phone, so that nobody else's are ever changed. */
    val ownerId: String,
)

/** The user's own Google calendar, in which the app also shows the shifts. */
data class OwnCalendar(val calendarId: Long, val account: String)

data class CalendarChoice(val id: Long, val name: String, val account: String)

/** What the schedule shows of the others. */
data class SharedView(
    val isOn: Boolean = false,
    /** Sharing is on, but the calendar cannot be reached. */
    val isPaused: Boolean = false,
    val shifts: List<CoworkerShift> = emptyList(),
)

/**
 * Shares the schedule through a calendar that the user and a co-worker both have on their phones.
 *
 * The app only talks to Android's calendar storage. The calendar account, usually Google's, carries
 * the changes from one phone to the other, so no server of our own is needed. Each phone writes its
 * own shifts and only reads the rest.
 */
class SharedCalendar(
    private val context: Context,
    private val database: AppDatabase,
    private val settings: SettingsStore,
) {
    private val resolver: ContentResolver = context.contentResolver
    private val lock = Mutex()

    /** Counts up when access to the calendar may have changed. */
    private val refreshes = MutableStateFlow(0)

    val hasAccess: Boolean
        get() = PERMISSIONS.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    private val calendarChanges: Flow<Unit> = refreshes.flatMapLatest { observed() }
        // One synchronisation reports many changes in a row.
        .debounce { if (it) CHANGE_PAUSE_MILLIS else 0L }
        .map { }
        .conflate()

    /** The calendars that could be shared, or null without access. */
    val choices: Flow<List<CalendarChoice>?> =
        calendarChanges.map { if (hasAccess) sharedCalendars() else null }.flowOn(Dispatchers.IO)

    val view: Flow<SharedView> = combine(settings.sharing, calendarChanges) { sharing, _ ->
        when {
            sharing == null -> SharedView()
            !canUse(sharing.calendarId) -> SharedView(isOn = true, isPaused = true)
            else -> SharedView(isOn = true, shifts = othersShifts(sharing))
        }
    }.flowOn(Dispatchers.IO)

    /** True while the user's own calendar is chosen but cannot be reached. */
    val isOwnPaused: Flow<Boolean> = combine(settings.ownCalendar, calendarChanges) { own, _ ->
        own != null && !canUse(own.calendarId)
    }.flowOn(Dispatchers.IO)

    /** The main calendar of every Google account on the phone, or null without access. */
    suspend fun mainCalendars(): List<CalendarChoice>? = withContext(Dispatchers.IO) {
        if (hasAccess) calendars(GOOGLE).filter { it.isMain }.map { it.calendar } else null
    }

    suspend fun startOwn(calendar: CalendarChoice) {
        // Nothing may be left behind in a calendar chosen before.
        stopOwn()
        settings.setOwnCalendar(OwnCalendar(calendar.id, calendar.account))
        refresh()
    }

    /** Takes the coming shifts out of the user's own calendar. */
    suspend fun stopOwn() = lock.withLock {
        val own = settings.ownCalendar.first() ?: return@withLock
        withContext(Dispatchers.IO) {
            if (canUse(own.calendarId)) guarded { apply(own.calendarId, OWN_TAG, emptyList(), Instant.now()) }
        }
        settings.setOwnCalendar(null)
    }

    /** Fetches what is new and sends what is not in the calendar yet. */
    suspend fun refresh() {
        refreshes.update { it + 1 }
        push()
        withContext(Dispatchers.IO) {
            listOfNotNull(settings.sharing.first()?.calendarId, settings.ownCalendar.first()?.calendarId)
                .forEach(::requestSync)
        }
    }

    /** Whoever already uses [name] in the calendar. It may be the user, on an earlier phone. */
    suspend fun ownerOf(name: String, calendarId: Long): String? = withContext(Dispatchers.IO) {
        if (!hasAccess) return@withContext null
        query(
            Events.CONTENT_URI,
            arrayOf(Events.TITLE, Events.DESCRIPTION),
            "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0 AND ${Events.DESCRIPTION} LIKE ?",
            arrayOf(calendarId.toString(), "%$TAG%"),
        ) { it.getString(0).orEmpty() to it.getString(1).orEmpty() }
            .firstOrNull { (title, _) -> SharedPlan.nameIn(title).equals(name, ignoreCase = true) }
            ?.let { (_, text) -> OWNER.find(text)?.groupValues?.get(1) }
    }

    /** @param ownerId of the user's earlier events, to go on with them. */
    suspend fun start(calendar: CalendarChoice, name: String, ownerId: String? = null) {
        val owner = ownerId ?: UUID.randomUUID().toString().take(OWNER_LENGTH)
        withContext(Dispatchers.IO) {
            // A calendar that was just shared is often not kept up to date on the phone yet.
            guarded {
                resolver.update(
                    ContentUris.withAppendedId(Calendars.CONTENT_URI, calendar.id),
                    ContentValues().apply {
                        put(Calendars.SYNC_EVENTS, 1)
                        put(Calendars.VISIBLE, 1)
                    },
                    null,
                    null,
                )
            }
        }
        settings.setSharing(Sharing(calendar.id, calendar.name, name, owner))
        refresh()
    }

    /** Takes the user's coming shifts out of the calendar. The co-worker's stay. */
    suspend fun stop() {
        lock.withLock {
            val sharing = settings.sharing.first() ?: return
            withContext(Dispatchers.IO) {
                if (canUse(sharing.calendarId)) {
                    guarded { apply(sharing.calendarId, TAG + sharing.ownerId, emptyList(), Instant.now()) }
                }
            }
            settings.setSharing(null)
        }
    }

    /** Brings the user's shifts in the calendar in line with the schedule. Safe to call at any time. */
    suspend fun push(now: Instant = Instant.now()) = lock.withLock {
        val sharing = settings.sharing.first()
        val own = settings.ownCalendar.first()
        if (sharing == null && own == null) return@withLock
        withContext(Dispatchers.IO) {
            if (!hasAccess) return@withContext
            val zone = ZoneId.systemDefault()
            val today = now.atZone(zone).toLocalDate()
            val shifts = ScheduleCalendar.between(
                database.weeklyShifts(),
                database.plannedShifts().all(),
                today,
                today.plusWeeks(WEEKS_AHEAD),
                zone,
            )
            val names = database.workplaces().all().associate { it.id to it.name }
            if (sharing != null && canUse(sharing.calendarId)) guarded {
                val wanted = SharedPlan.mine(shifts, now) { SharedPlan.title(sharing.name, names[it]) }
                apply(sharing.calendarId, TAG + sharing.ownerId, wanted, now)
            }
            if (own != null && canUse(own.calendarId)) guarded {
                val unnamed = context.getString(R.string.own_calendar_event)
                apply(own.calendarId, OWN_TAG, SharedPlan.mine(shifts, now) { names[it] ?: unnamed }, now)
            }
        }
    }

    /** @param tag marks the events that are this app's to change. */
    private fun apply(calendarId: Long, tag: String, wanted: List<SharedEvent>, now: Instant) {
        val existing = queryOrNull(
            Events.CONTENT_URI,
            arrayOf(Events._ID, Events.TITLE, Events.DTSTART, Events.DTEND),
            "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0 AND ${Events.DTSTART} > ? " +
                "AND ${Events.DESCRIPTION} LIKE ?",
            arrayOf(calendarId.toString(), now.toEpochMilli().toString(), "%$tag%"),
        ) {
            it.getLong(0) to SharedEvent(
                it.getString(1).orEmpty(),
                Instant.ofEpochMilli(it.getLong(2)),
                Instant.ofEpochMilli(it.getLong(3)),
            )
            // Not knowing what is there, adding everything would only create copies.
        }?.toMap() ?: return
        val changes = SharedPlan.changes(existing, wanted)
        val note = context.getString(R.string.calendar_event_note) + "\n"
        val operations = changes.remove.map {
            ContentProviderOperation.newDelete(ContentUris.withAppendedId(Events.CONTENT_URI, it)).build()
        } + changes.add.map { event ->
            ContentProviderOperation.newInsert(Events.CONTENT_URI)
                .withValue(Events.CALENDAR_ID, calendarId)
                .withValue(Events.TITLE, event.title)
                .withValue(Events.DESCRIPTION, note + tag)
                .withValue(Events.DTSTART, event.start.toEpochMilli())
                .withValue(Events.DTEND, event.end.toEpochMilli())
                .withValue(Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
                .build()
        }
        // Android refuses more than 500 at once.
        operations.chunked(BATCH_SIZE)
            .forEach { resolver.applyBatch(CalendarContract.AUTHORITY, ArrayList(it)) }
    }

    /** Everything in the calendar that this phone did not write, also what was added by hand. */
    private fun othersShifts(sharing: Sharing): List<CoworkerShift> {
        val zone = ZoneId.systemDefault()
        val from = LocalDate.now().minusWeeks(6)
        val to = LocalDate.now().plusYears(1)
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from.atStartOfDay(zone).toInstant().toEpochMilli())
            ContentUris.appendId(it, to.atStartOfDay(zone).toInstant().toEpochMilli())
        }.build()
        return query(
            uri,
            arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.DESCRIPTION),
            "${Instances.CALENDAR_ID} = ?",
            arrayOf(sharing.calendarId.toString()),
        ) { row ->
            if (row.getString(4).orEmpty().contains(TAG + sharing.ownerId)) return@query emptyList()
            val title = row.getString(0).orEmpty()
            val begin = Instant.ofEpochMilli(row.getLong(1))
            val end = Instant.ofEpochMilli(row.getLong(2))
            if (row.getInt(3) == 1) {
                // Whole days are kept in UTC, and the end is the day after the last one.
                val first = begin.atZone(ZoneOffset.UTC).toLocalDate()
                val last = end.atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
                generateSequence(first) { it.plusDays(1) }
                    .takeWhile { it <= maxOf(first, last) && it <= to }
                    .map { CoworkerShift(title, it, null, null) }
                    .toList()
            } else {
                val start = begin.atZone(zone)
                listOf(
                    CoworkerShift(
                        title,
                        start.toLocalDate(),
                        start.toLocalTime(),
                        end.atZone(zone).toLocalTime(),
                    ),
                )
            }
        }.flatten().sortedWith(compareBy({ it.date }, { it.startTime ?: java.time.LocalTime.MIN }))
    }

    /** Without the user's own main calendar, which holds private events and which nobody else sees. */
    private fun sharedCalendars(): List<CalendarChoice> =
        calendars().filterNot { it.isMain }.map { it.calendar }

    private class Found(val calendar: CalendarChoice, val isMain: Boolean, val type: String?)

    /** Every calendar that may be written to and is kept online. */
    private fun calendars(type: String? = null): List<Found> = query(
        Calendars.CONTENT_URI,
        arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.OWNER_ACCOUNT, Calendars.ACCOUNT_TYPE),
        "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR} " +
            "AND ${Calendars.ACCOUNT_TYPE} != ?",
        arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL),
    ) {
        val calendar = CalendarChoice(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty())
        Found(calendar, calendar.account.equals(it.getString(3), ignoreCase = true), it.getString(4))
    }
        .filter { type == null || it.type == type }
        .sortedBy { it.calendar.name.lowercase() }

    private fun canUse(calendarId: Long): Boolean = hasAccess && query(
        ContentUris.withAppendedId(Calendars.CONTENT_URI, calendarId),
        arrayOf(Calendars.CALENDAR_ACCESS_LEVEL),
        null,
        null,
    ) { it.getInt(0) }.any { it >= Calendars.CAL_ACCESS_CONTRIBUTOR }

    /** Asks the calendar account to exchange changes now instead of at its next turn. */
    private fun requestSync(calendarId: Long) {
        if (!hasAccess) return
        val account = query(
            ContentUris.withAppendedId(Calendars.CONTENT_URI, calendarId),
            arrayOf(Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE),
            null,
            null,
        ) { Account(it.getString(0), it.getString(1)) }.firstOrNull() ?: return
        guarded {
            ContentResolver.requestSync(
                account,
                CalendarContract.AUTHORITY,
                Bundle().apply { putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true) },
            )
        }
    }

    /** False at first, then true for every change. */
    private fun observed(): Flow<Boolean> = callbackFlow {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(true)
            }
        }
        send(false)
        if (hasAccess) {
            guarded { resolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer) }
        }
        awaitClose { resolver.unregisterContentObserver(observer) }
    }

    private fun <T> query(
        uri: Uri,
        columns: Array<String>,
        where: String?,
        values: Array<String>?,
        read: (Cursor) -> T,
    ): List<T> = queryOrNull(uri, columns, where, values, read).orEmpty()

    /** Null if the calendar did not answer. */
    private fun <T> queryOrNull(
        uri: Uri,
        columns: Array<String>,
        where: String?,
        values: Array<String>?,
        read: (Cursor) -> T,
    ): List<T>? = guarded {
        resolver.query(uri, columns, where, values, null)?.use { cursor ->
            buildList { while (cursor.moveToNext()) add(read(cursor)) }
        }
    }

    /** Access can be withdrawn and accounts removed at any moment. The next refresh tries again. */
    private fun <T> guarded(action: () -> T): T? = try {
        action()
    } catch (e: SecurityException) {
        failed(e)
    } catch (e: IllegalArgumentException) {
        failed(e)
    } catch (e: RemoteException) {
        failed(e)
    } catch (e: OperationApplicationException) {
        failed(e)
    } catch (e: SQLException) {
        failed(e)
    }

    private fun failed(e: Exception): Nothing? {
        Log.w("SharedCalendar", "The calendar did not answer", e)
        return null
    }

    companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        private const val BATCH_SIZE = 100
        private const val WEEKS_AHEAD = 13L
        private const val CHANGE_PAUSE_MILLIS = 400L
        private const val OWNER_LENGTH = 8
        internal const val TAG = "shift-tracker:"

        /** The same on every phone, so that a new one goes on with the events of the old one. */
        internal const val OWN_TAG = "shift-tracker-own"
        internal const val GOOGLE = "com.google"
        private val OWNER = Regex("$TAG([0-9a-f]{$OWNER_LENGTH})")
    }
}
