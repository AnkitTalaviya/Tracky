package com.shifttracker.app.tracking

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.ArrivalAction
import com.shifttracker.app.model.ArrivalReason
import com.shifttracker.app.model.DepartureAction
import com.shifttracker.app.model.EventOutcome
import com.shifttracker.app.model.GeofenceEvent
import com.shifttracker.app.model.PendingEndStage
import com.shifttracker.app.model.Presence
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource
import com.shifttracker.app.model.Transition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutomaticTrackingTest {

    private val bed = EngineTestBed()

    @After
    fun tearDown() = bed.close()

    private fun scenario(block: suspend EngineTestBed.() -> Unit) = runBlocking { bed.block() }

    // ---- Arriving ----

    @Test
    fun arriving_inside_the_window_starts_a_shift_at_the_detected_time() = scenario {
        val office = addWorkplace()
        addSchedule(office)

        val outcome = arrive(office, detected = "Mon 08:57", received = "Mon 08:59")

        val shift = checkNotNull(active())
        assertThat(outcome).isEqualTo(EventOutcome.SHIFT_STARTED)
        assertThat(shift.start).isEqualTo(
            ShiftTime(
                at = time("Mon 08:57"),
                source = TimeSource.AUTOMATIC,
                detectedAt = time("Mon 08:57"),
                receivedAt = time("Mon 08:59"),
            ),
        )
        assertThat(shift.scheduledEnd).isEqualTo(time("Mon 17:00"))
        assertThat(notices).containsExactly("started Office")
    }

    @Test
    fun repeated_arrivals_never_create_a_second_shift() = scenario {
        val office = addWorkplace()
        addSchedule(office)

        arrive(office, "Mon 08:57")
        val again = arrive(office, "Mon 08:57", received = "Mon 08:58")
        val soonAfter = arrive(office, "Mon 08:58")
        val hoursLater = arrive(office, "Mon 10:30")

        assertThat(again).isEqualTo(EventOutcome.IGNORED_REPEATED)
        assertThat(soonAfter).isEqualTo(EventOutcome.IGNORED_REPEATED)
        assertThat(hoursLater).isEqualTo(EventOutcome.IGNORED_ALREADY_ON_SHIFT)
        assertThat(shifts()).hasSize(1)
        assertThat(notices).containsExactly("started Office")
    }

    @Test
    fun arrivals_and_taps_landing_at_the_same_moment_still_make_one_shift() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        setNow("Mon 09:00")

        coroutineScope {
            (1..24).map { index ->
                async(Dispatchers.Default) {
                    if (index % 3 == 0) {
                        engine.clockIn(office)
                    } else {
                        val event = GeofenceEvent(
                            office,
                            Transition.ARRIVED,
                            detectedAt = time("Mon 09:00").plusMillis(index.toLong()),
                            receivedAt = time("Mon 09:00").plusMillis(index.toLong()),
                        )
                        engine.onGeofenceEvents(listOf(event))
                    }
                }
            }.awaitAll()
        }

        assertThat(shifts()).hasSize(1)
    }

    @Test
    fun the_database_itself_refuses_a_second_running_shift() = scenario {
        val running = Shift(
            workplaceId = null,
            workplaceName = null,
            zone = zone,
            start = ShiftTime.manual(time("Mon 09:00")),
            end = null,
            activeSlot = Shift.ACTIVE,
        )
        database.shifts().insert(running)

        assertThrows(Exception::class.java) {
            runBlocking { database.shifts().insert(running) }
        }
        assertThat(shifts()).hasSize(1)
    }

    @Test
    fun without_a_matching_schedule_the_app_only_suggests_a_shift() = scenario {
        val office = addWorkplace()
        addSchedule(office)

        val outcome = arrive(office, "Sat 10:00")

        assertThat(outcome).isEqualTo(EventOutcome.START_SUGGESTED)
        assertThat(shifts()).isEmpty()
        assertThat(notices).containsExactly("start? Office NO_SCHEDULE")
        assertThat(database.tracking().arrival(office)?.arrivedAt).isEqualTo(time("Sat 10:00"))
    }

    @Test
    fun accepting_a_suggestion_records_the_arrival_time_not_the_time_of_the_tap() = scenario {
        val office = addWorkplace()
        arrive(office, "Sat 10:00")
        setNow("Sat 10:40")

        engine.startFromArrival(office)

        assertThat(active()?.start?.at).isEqualTo(time("Sat 10:00"))
        assertThat(active()?.start?.source).isEqualTo(TimeSource.AUTOMATIC)
        assertThat(database.tracking().arrivals()).isEmpty()
    }

    @Test
    fun leaving_withdraws_a_suggestion_nobody_answered() = scenario {
        val office = addWorkplace()
        arrive(office, "Sat 10:00")

        val outcome = leave(office, "Sat 10:20")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_NO_ACTIVE_SHIFT)
        assertThat(database.tracking().arrivals()).isEmpty()
        assertThat(shifts()).isEmpty()
    }

    @Test
    fun with_ask_first_turned_on_nothing_starts_by_itself() = scenario {
        settings = settings.copy(arrivalAction = ArrivalAction.ASK)
        val office = addWorkplace()
        addSchedule(office)

        arrive(office, "Mon 09:00")

        assertThat(shifts()).isEmpty()
        assertThat(notices).containsExactly("start? Office ASK_FIRST")
    }

    @Test
    fun an_arrival_that_was_already_covered_by_a_manual_shift_is_ignored() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        setNow("Mon 09:05")
        engine.clockIn(office)
        setNow("Mon 12:00")
        engine.clockOut()

        val outcome = arrive(office, detected = "Mon 09:01", received = "Mon 12:10")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_ALREADY_RECORDED)
        assertThat(shifts()).hasSize(1)
    }

    @Test
    fun a_report_delivered_very_late_starts_at_the_real_time_and_asks_for_a_check() = scenario {
        val office = addWorkplace()
        addSchedule(office)

        arrive(office, detected = "Mon 09:00", received = "Mon 11:30")

        assertThat(active()?.start?.at).isEqualTo(time("Mon 09:00"))
        assertThat(active()?.start?.needsReview).isTrue()
    }

    @Test
    fun nothing_happens_while_automatic_tracking_is_off() = scenario {
        settings = settings.copy(automaticTracking = false)
        val office = addWorkplace()
        addSchedule(office)

        val outcome = arrive(office, "Mon 09:00")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_TRACKING_OFF)
        assertThat(shifts()).isEmpty()
        assertThat(notices).isEmpty()
    }

    // ---- Leaving and the grace period ----

    @Test
    fun leaving_ends_the_shift_at_the_time_of_leaving_once_the_grace_period_is_over() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")

        leave(office, detected = "Mon 17:02", received = "Mon 17:04")
        assertThat(active()).isNotNull()
        assertThat(wakeUpAt).isEqualTo(time("Mon 17:17"))

        advanceTo("Mon 17:17")

        val shift = shifts().single()
        assertThat(shift.isActive).isFalse()
        assertThat(shift.end).isEqualTo(
            ShiftTime(
                at = time("Mon 17:02"),
                source = TimeSource.AUTOMATIC,
                detectedAt = time("Mon 17:02"),
                receivedAt = time("Mon 17:04"),
            ),
        )
        assertThat(notices).containsExactly("started Office", "ended Office").inOrder()
        assertThat(wakeUpAt).isNull()
    }

    @Test
    fun coming_back_within_the_grace_period_cancels_the_end() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        leave(office, "Mon 12:00")

        val outcome = arrive(office, "Mon 12:14")
        advanceTo("Mon 12:30")

        assertThat(outcome).isEqualTo(EventOutcome.END_CANCELLED)
        assertThat(pendingEnd()).isNull()
        assertThat(active()).isNotNull()
        assertThat(shifts()).hasSize(1)
        assertThat(notices).containsExactly("started Office")
    }

    @Test
    fun coming_back_after_the_grace_period_starts_a_new_shift_even_if_the_alarm_was_late() =
        scenario {
            val office = addWorkplace()
            addSchedule(office)
            arrive(office, "Mon 09:00")
            leave(office, "Mon 12:00")
            wakeUpAt = null // The phone was dozing and the alarm has not gone off yet.

            arrive(office, "Mon 12:45")

            val (morning, afternoon) = shifts()
            assertThat(morning.end?.at).isEqualTo(time("Mon 12:00"))
            assertThat(afternoon.start.at).isEqualTo(time("Mon 12:45"))
            assertThat(afternoon.isActive).isTrue()
        }

    @Test
    fun a_return_in_time_that_is_reported_too_late_reopens_the_shift() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        leave(office, "Mon 12:00")
        advanceTo("Mon 12:15")
        assertThat(active()).isNull()

        val outcome = arrive(office, detected = "Mon 12:08", received = "Mon 12:20")

        assertThat(outcome).isEqualTo(EventOutcome.SHIFT_REOPENED)
        assertThat(shifts()).hasSize(1)
        assertThat(active()?.start?.at).isEqualTo(time("Mon 09:00"))
        assertThat(notices.last()).isEqualTo("resumed Office")
    }

    @Test
    fun an_end_confirmed_by_the_user_is_not_reopened_by_a_late_report() = scenario {
        settings = settings.copy(departureAction = DepartureAction.ASK)
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        val shiftId = checkNotNull(active()).id
        leave(office, "Mon 12:00")
        advanceTo("Mon 12:15")
        engine.confirmEnd(shiftId)

        arrive(office, detected = "Mon 12:08", received = "Mon 12:20")

        assertThat(shifts().first().end?.at).isEqualTo(time("Mon 12:00"))
    }

    @Test
    fun leaving_is_ignored_when_no_shift_is_active() = scenario {
        val office = addWorkplace(presence = Presence.INSIDE)

        val outcome = leave(office, "Mon 17:00")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_NO_ACTIVE_SHIFT)
        assertThat(shifts()).isEmpty()
        assertThat(notices).isEmpty()
    }

    @Test
    fun a_departure_from_before_the_shift_does_not_end_it() = scenario {
        val office = addWorkplace(presence = Presence.INSIDE)
        setNow("Mon 09:00")
        engine.clockIn(office)

        val outcome = leave(office, detected = "Mon 08:50", received = "Mon 09:01")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_BEFORE_SHIFT)
        assertThat(pendingEnd()).isNull()
    }

    @Test
    fun events_delivered_in_the_wrong_order_are_recognised() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        // The user stepped out at 12:00 and was back at 12:05, but the return is reported first.
        arrive(office, detected = "Mon 12:05", received = "Mon 12:06")

        val outcome = leave(office, detected = "Mon 12:00", received = "Mon 12:07")
        advanceTo("Mon 13:00")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_OUT_OF_ORDER)
        assertThat(active()).isNotNull()
        assertThat(pendingEnd()).isNull()
    }

    @Test
    fun a_repeated_departure_does_not_restart_the_grace_period() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        leave(office, "Mon 17:00")

        val outcome = leave(office, detected = "Mon 17:01", received = "Mon 17:02")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_REPEATED)
        assertThat(pendingEnd()?.leftAt).isEqualTo(time("Mon 17:00"))
    }

    @Test
    fun a_departure_reported_after_its_grace_period_leaves_room_for_a_return() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")

        leave(office, detected = "Mon 12:00", received = "Mon 12:30")
        assertThat(active()).isNotNull()
        arrive(office, detected = "Mon 12:10", received = "Mon 12:31")

        assertThat(pendingEnd()).isNull()
        assertThat(shifts()).hasSize(1)
        assertThat(active()).isNotNull()
    }

    @Test
    fun without_a_grace_period_leaving_ends_the_shift_at_once() = scenario {
        settings = settings.copy(graceMinutes = 0)
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")

        leave(office, detected = "Mon 17:00", received = "Mon 17:02")

        assertThat(shifts().single().end?.at).isEqualTo(time("Mon 17:00"))
    }

    // ---- Asking before ending ----

    @Test
    fun in_ask_mode_the_shift_runs_until_the_user_confirms_the_leaving_time() = scenario {
        settings = settings.copy(departureAction = DepartureAction.ASK)
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        val shiftId = checkNotNull(active()).id
        leave(office, "Mon 17:02")
        advanceTo("Mon 17:30")

        assertThat(active()).isNotNull()
        assertThat(pendingEnd()?.stage).isEqualTo(PendingEndStage.WAITING_FOR_ANSWER)
        assertThat(notices).containsExactly("started Office", "ended? Office").inOrder()

        setNow("Mon 21:00")
        engine.confirmEnd(shiftId)

        val shift = shifts().single()
        assertThat(shift.end?.at).isEqualTo(time("Mon 17:02"))
        assertThat(shift.end?.needsReview).isFalse()
    }

    @Test
    fun answering_still_working_keeps_the_shift_and_drops_the_question() = scenario {
        settings = settings.copy(departureAction = DepartureAction.ASK)
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        val shiftId = checkNotNull(active()).id
        leave(office, "Mon 17:02")
        advanceTo("Mon 17:30")

        engine.keepWorking(shiftId)

        assertThat(active()).isNotNull()
        assertThat(pendingEnd()).isNull()
        assertThat(wakeUpAt).isEqualTo(time("Mon 21:00"))
    }

    @Test
    fun coming_back_before_the_question_is_answered_starts_the_next_shift_afterwards() =
        scenario {
            settings = settings.copy(departureAction = DepartureAction.ASK)
            val office = addWorkplace()
            addSchedule(office)
            arrive(office, "Mon 09:00")
            val shiftId = checkNotNull(active()).id
            leave(office, "Mon 12:00")
            advanceTo("Mon 12:15")

            val outcome = arrive(office, "Mon 13:00")
            assertThat(outcome).isEqualTo(EventOutcome.ARRIVAL_HELD)
            setNow("Mon 13:20")
            engine.confirmEnd(shiftId)

            val (morning, afternoon) = shifts()
            assertThat(morning.end?.at).isEqualTo(time("Mon 12:00"))
            assertThat(afternoon.start.at).isEqualTo(time("Mon 13:00"))
            assertThat(afternoon.isActive).isTrue()
        }

    @Test
    fun the_latest_departure_replaces_an_unanswered_question() = scenario {
        settings = settings.copy(departureAction = DepartureAction.ASK)
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        leave(office, "Mon 12:00")
        advanceTo("Mon 12:15")
        arrive(office, "Mon 13:00")

        leave(office, "Mon 17:00")

        assertThat(pendingEnd()?.leftAt).isEqualTo(time("Mon 17:00"))
        assertThat(pendingEnd()?.stage).isEqualTo(PendingEndStage.GRACE_PERIOD)
    }

    // ---- Restarts and interrupted tracking ----

    @Test
    fun after_a_restart_being_at_work_changes_nothing() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        registerAgain(office)
        engine.onDeviceRestarted()

        val outcome = arrive(office, "Mon 11:00")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_REPEATED)
        assertThat(shifts()).hasSize(1)
        assertThat(database.tracking().monitoring(office)?.awaitingFirstReport).isFalse()
    }

    @Test
    fun found_outside_after_a_restart_the_app_asks_and_never_invents_an_end_time() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        registerAgain(office)
        engine.onDeviceRestarted()

        leave(office, "Mon 19:00")
        advanceTo("Mon 19:15")

        assertThat(active()).isNotNull()
        assertThat(pendingEnd()?.departureSeen).isFalse()
        assertThat(pendingEnd()?.stage).isEqualTo(PendingEndStage.WAITING_FOR_ANSWER)
        assertThat(notices).containsExactly("started Office", "ended? Office").inOrder()
    }

    @Test
    fun a_shift_clocked_in_elsewhere_is_left_alone_when_the_phone_is_outside() = scenario {
        val office = addWorkplace(presence = Presence.UNKNOWN, awaitingFirstReport = true)
        setNow("Mon 09:00")
        engine.clockIn(office)

        val outcome = leave(office, "Mon 09:05")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_NOT_SEEN_HERE)
        assertThat(pendingEnd()).isNull()
        assertThat(active()).isNotNull()
    }

    @Test
    fun already_being_there_when_tracking_starts_is_flagged_because_arrival_was_not_seen() =
        scenario {
            val office = addWorkplace(presence = Presence.UNKNOWN, awaitingFirstReport = true)
            addSchedule(office)

            arrive(office, "Mon 10:30")

            assertThat(active()?.start?.needsReview).isTrue()
        }

    @Test
    fun a_grace_period_that_ran_out_while_the_phone_was_off_waits_for_the_first_report() =
        scenario {
            val office = addWorkplace()
            addSchedule(office)
            arrive(office, "Mon 09:00")
            leave(office, "Mon 17:00")
            wakeUpAt = null // Alarms do not survive a restart.
            setNow("Mon 18:00")
            registerAgain(office)

            engine.onDeviceRestarted()

            assertThat(active()).isNotNull()
            assertThat(wakeUpAt).isEqualTo(time("Mon 18:05"))
            advanceTo("Mon 18:05")
            assertThat(shifts().single().end?.at).isEqualTo(time("Mon 17:00"))
        }

    @Test
    fun a_clock_that_was_set_back_does_not_block_tracking() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        leave(office, "Wed 12:00")

        val outcome = arrive(office, "Tue 09:00")

        assertThat(outcome).isEqualTo(EventOutcome.SHIFT_STARTED)
    }

    @Test
    fun switching_tracking_off_stops_a_pending_end_but_keeps_the_shift_running() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        leave(office, "Mon 17:00")

        engine.stopWatching(listOf(office))
        advanceTo("Mon 18:00")

        assertThat(active()).isNotNull()
        assertThat(pendingEnd()).isNull()
    }

    // ---- Forgotten shifts ----

    @Test
    fun a_shift_running_far_past_its_schedule_triggers_one_reminder() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")

        advanceTo("Mon 21:00")
        engine.processDue()
        engine.processDue()

        assertThat(notices).containsExactly("started Office", "still working? Office").inOrder()
        assertThat(active()).isNotNull()
    }

    @Test
    fun after_a_missed_departure_the_next_day_is_not_lost() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        val monday = checkNotNull(active())
        advanceTo("Tue 08:00")

        val outcome = arrive(office, "Tue 08:58")
        assertThat(outcome).isEqualTo(EventOutcome.ARRIVAL_HELD)
        assertThat(notices.last()).isEqualTo("switch? Office to Office")
        setNow("Tue 09:30")
        engine.updateShift(monday.id, monday.toEdit(end = time("Mon 17:10")))

        val (first, second) = shifts()
        assertThat(first.end?.at).isEqualTo(time("Mon 17:10"))
        assertThat(second.start.at).isEqualTo(time("Tue 08:58"))
        assertThat(second.isActive).isTrue()
    }

    // ---- Several workplaces ----

    @Test
    fun arriving_at_the_next_scheduled_workplace_settles_the_first_one_right_away() = scenario {
        val office = addWorkplace("Office")
        val depot = addWorkplace("Depot", latitude = 52.60)
        addSchedule(office, "08:00", "12:00")
        addSchedule(depot, "12:30", "18:00")
        arrive(office, "Mon 08:00")
        leave(office, "Mon 12:00")

        arrive(depot, "Mon 12:10")

        val (morning, afternoon) = shifts()
        assertThat(morning.end?.at).isEqualTo(time("Mon 12:00"))
        assertThat(afternoon.workplaceName).isEqualTo("Depot")
        assertThat(afternoon.start.at).isEqualTo(time("Mon 12:10"))
        assertThat(notices).containsExactly("started Office", "ended Office", "started Depot")
            .inOrder()
    }

    @Test
    fun passing_an_unscheduled_workplace_does_not_end_the_running_shift() = scenario {
        val office = addWorkplace("Office")
        val depot = addWorkplace("Depot", latitude = 52.60)
        addSchedule(office)
        arrive(office, "Mon 09:00")
        leave(office, "Mon 12:00")

        arrive(depot, "Mon 12:05")
        leave(depot, "Mon 12:08")
        arrive(office, "Mon 12:12")

        assertThat(shifts()).hasSize(1)
        assertThat(active()?.workplaceName).isEqualTo("Office")
        assertThat(pendingEnd()).isNull()
    }

    @Test
    fun switching_ends_the_old_shift_when_the_new_workplace_was_reached_and_flags_the_guess() =
        scenario {
            val office = addWorkplace("Office")
            val depot = addWorkplace("Depot", latitude = 52.60)
            addSchedule(office, "08:00", "12:00")
            addSchedule(depot, "13:00", "18:00")
            arrive(office, "Mon 08:00")

            arrive(depot, "Mon 13:00")
            assertThat(notices.last()).isEqualTo("switch? Office to Depot")
            setNow("Mon 13:05")
            engine.switchToArrival(depot)

            val (first, second) = shifts()
            assertThat(first.end?.at).isEqualTo(time("Mon 13:00"))
            assertThat(first.end?.needsReview).isTrue()
            assertThat(second.workplaceName).isEqualTo("Depot")
            assertThat(second.isActive).isTrue()
        }

    @Test
    fun overlapping_workplaces_do_not_nag_about_switching() = scenario {
        val front = addWorkplace("Front gate", latitude = 52.5200)
        val back = addWorkplace("Back gate", latitude = 52.5210)
        addSchedule(front)
        addSchedule(back)

        arrive(front, "Mon 09:00")
        arrive(back, "Mon 09:01")

        assertThat(notices).containsExactly("started Front gate")
        assertThat(shifts()).hasSize(1)
    }

    @Test
    fun leaving_another_workplace_does_not_end_the_shift() = scenario {
        val office = addWorkplace("Office")
        val depot = addWorkplace("Depot", latitude = 52.60, presence = Presence.INSIDE)
        addSchedule(office)
        arrive(office, "Mon 09:00")

        val outcome = leave(depot, "Mon 09:10")

        assertThat(outcome).isEqualTo(EventOutcome.IGNORED_OTHER_WORKPLACE)
        assertThat(pendingEnd()).isNull()
    }

    // ---- Overnight ----

    @Test
    fun an_overnight_shift_crosses_midnight_as_one_shift() = scenario {
        val plant = addWorkplace("Plant")
        addSchedule(plant, "22:00", "06:00")

        arrive(plant, "Mon 21:50")
        leave(plant, "Tue 06:05")
        advanceTo("Tue 06:20")

        val shift = shifts().single()
        assertThat(shift.start.at).isEqualTo(time("Mon 21:50"))
        assertThat(shift.end?.at).isEqualTo(time("Tue 06:05"))
        assertThat(shift.scheduledEnd).isEqualTo(time("Tue 06:00"))
    }

    // ---- Stopping by hand near the edge ----

    @Test
    fun location_flicker_after_clocking_out_only_suggests_it_does_not_restart() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        setNow("Mon 16:50")
        engine.clockOut()
        leave(office, "Mon 16:55")

        arrive(office, "Mon 16:58")

        assertThat(shifts()).hasSize(1)
        assertThat(notices.last()).isEqualTo("start? Office ${ArrivalReason.RECENTLY_STOPPED}")
    }

    @Test
    fun clocking_out_for_lunch_does_not_block_the_afternoon() = scenario {
        val office = addWorkplace()
        addSchedule(office)
        arrive(office, "Mon 09:00")
        setNow("Mon 12:00")
        engine.clockOut()
        leave(office, "Mon 12:02")

        arrive(office, "Mon 12:45")

        assertThat(shifts()).hasSize(2)
        assertThat(active()?.start?.at).isEqualTo(time("Mon 12:45"))
    }

    @Test
    fun undoing_an_automatic_start_removes_it_and_it_does_not_come_back_the_same_day() =
        scenario {
            val office = addWorkplace()
            addSchedule(office)
            arrive(office, "Mon 09:00")

            engine.undoStart(checkNotNull(active()).id)
            leave(office, "Mon 09:30")
            arrive(office, "Mon 10:00")

            assertThat(shifts()).isEmpty()
            assertThat(notices.last()).isEqualTo("start? Office ${ArrivalReason.RECENTLY_STOPPED}")
            leave(office, "Mon 17:00")
            arrive(office, "Tue 09:00")
            assertThat(active()).isNotNull()
        }
}
