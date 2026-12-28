package com.shifttracker.app.tracking

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.domain.EndChoice
import com.shifttracker.app.domain.ShiftEdit
import com.shifttracker.app.model.ChangeKind
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.TimeSource
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant

/** The editor's starting point for an existing shift. */
internal fun Shift.toEdit(
    start: Instant = this.start.at,
    end: Instant? = this.end?.at,
    workplaceId: Long? = this.workplaceId,
    notes: String = this.notes,
) = ShiftEdit(
    workplaceId = workplaceId,
    start = start,
    end = when {
        end != null -> EndChoice.At(end)
        isActive -> EndChoice.StillRunning
        else -> EndChoice.Unknown
    },
    notes = notes,
)

@RunWith(AndroidJUnit4::class)
class ManualTrackingTest {

    private val bed = EngineTestBed()

    @After
    fun tearDown() = bed.close()

    private fun scenario(block: suspend EngineTestBed.() -> Unit) = runBlocking { bed.block() }

    @Test
    fun clocking_in_and_out_works_without_any_workplace() = scenario {
        setNow("Mon 09:00")
        engine.clockIn(workplaceId = null)
        setNow("Mon 17:30")
        engine.clockOut()

        val shift = shifts().single()
        assertThat(shift.start.source).isEqualTo(TimeSource.MANUAL)
        assertThat(shift.end?.source).isEqualTo(TimeSource.MANUAL)
        assertThat(shift.duration(time("Tue 00:00"))).isEqualTo(Duration.ofMinutes(510))
        assertThat(notices).isEmpty()
    }

    @Test
    fun a_second_clock_in_is_refused_while_a_shift_is_running() = scenario {
        engine.clockIn(null)

        assertThat(engine.clockIn(null)).isNull()
        assertThat(shifts()).hasSize(1)
    }

    @Test
    fun clocking_out_without_a_shift_does_nothing() = scenario {
        assertThat(engine.clockOut()).isNull()
        assertThat(shifts()).isEmpty()
    }

    @Test
    fun manual_tracking_works_while_automatic_tracking_is_off() = scenario {
        settings = settings.copy(automaticTracking = false)
        val office = addWorkplace()

        engine.clockIn(office)

        assertThat(active()?.workplaceName).isEqualTo("Office")
    }

    @Test
    fun clocking_out_during_the_grace_period_uses_the_time_of_the_tap() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        leave(office, "Mon 17:00")
        setNow("Mon 17:08")

        engine.clockOut()

        assertThat(shifts().single().end?.at).isEqualTo(time("Mon 17:08"))
        assertThat(pendingEnd()).isNull()
        assertThat(wakeUpAt).isNull()
    }

    @Test
    fun undoing_a_clock_out_resumes_the_same_shift() = scenario {
        setNow("Mon 09:00")
        engine.clockIn(null)
        setNow("Mon 12:00")
        val ended = checkNotNull(engine.clockOut())

        assertThat(engine.undoEnd(ended.id)).isTrue()

        assertThat(active()?.id).isEqualTo(ended.id)
        assertThat(active()?.end).isNull()
    }

    @Test
    fun an_end_cannot_be_undone_once_another_shift_is_running() = scenario {
        engine.clockIn(null)
        val ended = checkNotNull(engine.clockOut())
        engine.clockIn(null)

        assertThat(engine.undoEnd(ended.id)).isFalse()
        assertThat(shifts().count { it.isActive }).isEqualTo(1)
    }

    @Test
    fun correcting_an_automatic_time_keeps_the_original_event_times_and_records_the_change() =
        scenario {
            val office = addWorkplace()
            addSchedule(office)
            arrive(office, detected = "Mon 09:04", received = "Mon 09:06")
            leave(office, "Mon 17:00")
            advanceTo("Mon 17:15")
            val shift = shifts().single()

            engine.updateShift(shift.id, shift.toEdit(start = time("Mon 08:55"), notes = "Early"))

            val edited = shifts().single()
            assertThat(edited.start.at).isEqualTo(time("Mon 08:55"))
            assertThat(edited.start.source).isEqualTo(TimeSource.MANUAL)
            assertThat(edited.start.detectedAt).isEqualTo(time("Mon 09:04"))
            assertThat(edited.start.receivedAt).isEqualTo(time("Mon 09:06"))
            assertThat(edited.end?.source).isEqualTo(TimeSource.AUTOMATIC)
            val changes = database.shifts().changesOf(shift.id)
            assertThat(changes.map { it.kind })
                .containsExactly(ChangeKind.CREATED, ChangeKind.START, ChangeKind.NOTES).inOrder()
            assertThat(changes[1].oldValue).isEqualTo(time("Mon 09:04").toString())
            assertThat(changes[1].newValue).isEqualTo(time("Mon 08:55").toString())
        }

    @Test
    fun an_edited_end_is_not_reopened_by_a_late_return_report() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        leave(office, "Mon 12:00")
        advanceTo("Mon 12:15")
        val shift = shifts().single()
        engine.updateShift(shift.id, shift.toEdit(end = time("Mon 12:03")))

        arrive(office, detected = "Mon 12:08", received = "Mon 12:20")

        assertThat(shifts().first().end?.at).isEqualTo(time("Mon 12:03"))
    }

    @Test
    fun a_shift_can_be_closed_without_knowing_when_it_ended() = scenario {
        setNow("Mon 09:00")
        val shift = checkNotNull(engine.clockIn(null))
        setNow("Tue 09:00")

        engine.updateShift(shift.id, shift.toEdit().copy(end = EndChoice.Unknown))

        val closed = shifts().single()
        assertThat(closed.isEndMissing).isTrue()
        assertThat(closed.duration(time("Tue 12:00"))).isNull()
        assertThat(engine.clockIn(null)).isNotNull()
    }

    @Test
    fun saving_an_old_view_of_a_running_shift_keeps_the_end_recorded_since() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        val opened = checkNotNull(active())
        leave(office, "Mon 17:00")
        advanceTo("Mon 17:15")

        engine.updateShift(opened.id, opened.toEdit(notes = "Written meanwhile"))

        assertThat(shifts().single().end?.at).isEqualTo(time("Mon 17:00"))
        assertThat(shifts().single().notes).isEqualTo("Written meanwhile")
    }

    @Test
    fun a_missing_shift_can_be_added_next_to_the_running_one() = scenario {
        setNow("Tue 09:00")
        engine.clockIn(null)

        engine.addShift(
            ShiftEdit(null, time("Mon 09:00"), EndChoice.At(time("Mon 17:00")), notes = " Forgot "),
        )

        assertThat(shifts()).hasSize(2)
        assertThat(shifts().first().notes).isEqualTo("Forgot")
        assertThat(shifts().count { it.isActive }).isEqualTo(1)
    }

    @Test
    fun deleting_a_workplace_keeps_its_shifts_and_their_name() = scenario {
        val office = addWorkplace()
        engine.clockIn(office)

        database.workplaces().delete(office)

        assertThat(active()?.workplaceId).isNull()
        assertThat(active()?.workplaceName).isEqualTo("Office")
        val shift = checkNotNull(active())
        engine.updateShift(shift.id, shift.toEdit(notes = "Kept"))
        assertThat(active()?.workplaceName).isEqualTo("Office")
    }

    @Test
    fun deleting_a_shift_removes_its_history_too() = scenario {
        engine.clockIn(null)
        val shift = checkNotNull(engine.clockOut())

        engine.deleteShift(shift.id)

        assertThat(shifts()).isEmpty()
        assertThat(database.shifts().allChanges()).isEmpty()
    }

    @Test
    fun confirming_doubtful_times_clears_the_flag_and_nothing_else() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, detected = "Mon 09:00", received = "Mon 11:00")
        val before = checkNotNull(active())

        engine.confirmTimes(before.id)

        assertThat(active()).isEqualTo(before.copy(start = before.start.copy(needsReview = false)))
    }

    @Test
    fun moving_the_start_past_a_pending_departure_drops_that_departure() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        leave(office, "Mon 09:20")
        val shift = checkNotNull(active())

        engine.updateShift(shift.id, shift.toEdit(start = time("Mon 09:25")))

        assertThat(pendingEnd()).isNull()
        assertThat(active()).isNotNull()
    }
}
