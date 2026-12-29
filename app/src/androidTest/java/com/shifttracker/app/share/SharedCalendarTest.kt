package com.shifttracker.app.share

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.container
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Uses the phone's real calendar storage, with a calendar of its own. Deletes the app's data. */
class SharedCalendarTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val app = context.container
    private val resolver = context.contentResolver
    private lateinit var calendar: CalendarChoice
    private val tomorrow = LocalDate.now().plusDays(1)

    private fun asAccount(uri: Uri): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, "test")
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    @Before
    fun createCalendar() = runBlocking {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        SharedCalendar.PERMISSIONS.forEach { automation.grantRuntimePermission(context.packageName, it) }
        app.eraser.eraseEverything()
        val uri = checkNotNull(
            resolver.insert(
                asAccount(Calendars.CONTENT_URI),
                ContentValues().apply {
                    put(Calendars.ACCOUNT_NAME, "test")
                    put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                    put(Calendars.NAME, "Shifts")
                    put(Calendars.CALENDAR_DISPLAY_NAME, "Shifts")
                    put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
                    put(Calendars.OWNER_ACCOUNT, "test")
                    put(Calendars.SYNC_EVENTS, 1)
                },
            ),
        )
        calendar = CalendarChoice(ContentUris.parseId(uri), "Shifts", "test")
    }

    @After
    fun cleanUp() = runBlocking {
        app.eraser.eraseEverything()
        resolver.delete(asAccount(ContentUris.withAppendedId(Calendars.CONTENT_URI, calendar.id)), null, null)
        Unit
    }

    private fun titles(): List<String> = buildList {
        resolver.query(
            Events.CONTENT_URI,
            arrayOf(Events.TITLE),
            "${Events.CALENDAR_ID} = ${calendar.id} AND ${Events.DELETED} = 0",
            null,
            Events.DTSTART,
        )!!.use { while (it.moveToNext()) add(it.getString(0)) }
    }

    private fun addForCoworker(day: LocalDate) {
        val start = day.atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        resolver.insert(
            Events.CONTENT_URI,
            ContentValues().apply {
                put(Events.CALENDAR_ID, calendar.id)
                put(Events.TITLE, "Alex · Cafe")
                put(Events.DESCRIPTION, SharedCalendar.TAG + "0a1b2c3d")
                put(Events.DTSTART, start)
                put(Events.DTEND, start + 3_600_000)
                put(Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
            },
        )
    }

    private fun plan(id: Long = 0, day: LocalDate = tomorrow) = PlannedShift(
        id = id,
        workplaceId = null,
        date = day,
        startTime = LocalTime.of(9, 0),
        endTime = LocalTime.of(17, 0),
    )

    @Test
    fun both_see_each_other_and_change_only_their_own() = runBlocking<Unit> {
        addForCoworker(tomorrow)
        app.shared.start(calendar, "Sam")
        val id = app.plans.save(plan())
        app.shared.push()
        app.shared.push()
        assertThat(titles()).containsExactly("Alex · Cafe", "Sam")

        // Only the other person's shift is theirs.
        val view = app.shared.view.first { it.isOn }
        assertThat(view.isPaused).isFalse()
        assertThat(view.shifts.map { it.title to it.date }).containsExactly("Alex · Cafe" to tomorrow)
        assertThat(view.shifts.single().startTime).isEqualTo(LocalTime.of(8, 0))

        app.plans.delete(id)
        app.shared.push()
        assertThat(titles()).containsExactly("Alex · Cafe")
    }

    @Test
    fun weekly_shifts_and_days_off_are_shared() = runBlocking<Unit> {
        val cafe = app.workplaces.save(Workplace(name = "Cafe", latitude = 1.0, longitude = 1.0), null)
        val schedule = app.workplaces.saveSchedule(
            Schedule(
                workplaceId = cafe,
                days = DayOfWeek.entries.toSet(),
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(17, 0),
                firstDate = tomorrow,
                lastDate = tomorrow.plusDays(4),
            ),
        )
        app.shared.start(calendar, "Sam")
        assertThat(titles()).isEqualTo(List(5) { "Sam · Cafe" })
        app.workplaces.setSkipped(schedule, tomorrow.plusDays(1), true)
        app.shared.push()
        assertThat(titles()).hasSize(4)
    }

    @Test
    fun stopping_removes_only_my_shifts() = runBlocking<Unit> {
        addForCoworker(tomorrow)
        app.plans.save(plan())
        app.shared.start(calendar, "Sam")
        assertThat(titles()).hasSize(2)
        assertThat(app.shared.ownerOf("alex", calendar.id)).isEqualTo("0a1b2c3d")
        assertThat(app.shared.ownerOf("Kim", calendar.id)).isNull()

        app.shared.stop()
        assertThat(titles()).containsExactly("Alex · Cafe")
        assertThat(app.settings.sharing.first()).isNull()
    }

    @Test
    fun a_missing_calendar_pauses_sharing() = runBlocking<Unit> {
        app.shared.start(calendar.copy(id = 999_999), "Sam")
        assertThat(app.shared.view.first { it.isOn }.isPaused).isTrue()
    }
}
