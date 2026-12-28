package com.shifttracker.app.tracking

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.domain.EndChoice
import com.shifttracker.app.domain.ShiftEdit
import com.shifttracker.app.model.ArrivalAction
import com.shifttracker.app.model.EventOutcome
import com.shifttracker.app.model.TimeSource
import com.shifttracker.app.model.TrackingSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** Working or just shopping? With the settings the app comes with. */
@RunWith(AndroidJUnit4::class)
class MinimumStayTest {

    private val bed = EngineTestBed()

    @After
    fun tearDown() = bed.close()

    private fun scenario(block: suspend EngineTestBed.() -> Unit) = runBlocking<Unit> {
        bed.settings = TrackingSettings(automaticTracking = true)
        bed.block()
    }

    @Test
    fun a_short_visit_is_forgotten_without_a_word() = scenario {
        val shop = addWorkplace("Shop")

        assertThat(arrive(shop, "Mon 10:50")).isEqualTo(EventOutcome.ARRIVAL_WAITING)
        leave(shop, "Mon 11:20")
        advanceTo("Mon 13:00")

        assertThat(notices).isEmpty()
        assertThat(shifts()).isEmpty()
        assertThat(database.tracking().visits()).isEmpty()
        assertThat(wakeUpAt).isNull()
    }

    @Test
    fun after_50_minutes_the_nearest_hour_is_offered() = scenario {
        val shop = addWorkplace("Shop")
        arrive(shop, "Mon 10:50")
        assertThat(wakeUpAt).isEqualTo(time("Mon 11:40"))

        advanceTo("Mon 11:40")
        assertThat(notices).containsExactly("start? Shop ASK_FIRST")
        assertThat(offered).isEqualTo(time("Mon 11:00"))
        engine.startFromArrival(shop, offered)

        val start = checkNotNull(active()).start
        assertThat(start.at).isEqualTo(time("Mon 11:00"))
        assertThat(start.detectedAt).isEqualTo(time("Mon 10:50"))
        assertThat(start.source).isEqualTo(TimeSource.AUTOMATIC)
    }

    @Test
    fun the_user_can_pick_another_start_but_not_a_future_one() = scenario {
        val shop = addWorkplace("Shop")
        arrive(shop, "Mon 10:50")
        advanceTo("Mon 11:40")

        assertThat(engine.startFromArrivalAt(shop, time("Mon 12:00"))).isNull()
        engine.startFromArrivalAt(shop, time("Mon 11:15"))

        assertThat(active()?.start?.at).isEqualTo(time("Mon 11:15"))
        assertThat(active()?.start?.source).isEqualTo(TimeSource.MANUAL)
        assertThat(active()?.start?.detectedAt).isEqualTo(time("Mon 10:50"))
    }

    @Test
    fun stepping_outside_does_not_restart_the_stay() = scenario {
        val shop = addWorkplace("Shop")
        arrive(shop, "Mon 10:50")
        leave(shop, "Mon 11:20")
        arrive(shop, "Mon 11:27")

        assertThat(wakeUpAt).isEqualTo(time("Mon 11:40"))
        advanceTo("Mon 11:40")
        assertThat(offered).isEqualTo(time("Mon 11:00"))
        assertThat(database.tracking().visits()).isEmpty()
    }

    @Test
    fun saying_not_working_ends_the_matter() = scenario {
        val shop = addWorkplace("Shop")
        arrive(shop, "Mon 10:50")
        advanceTo("Mon 11:40")

        engine.dismissArrival(shop)
        leave(shop, "Mon 13:00")
        advanceTo("Mon 14:00")

        assertThat(notices).containsExactly("start? Shop ASK_FIRST")
        assertThat(shifts()).isEmpty()
    }

    @Test
    fun leaving_asks_with_the_nearest_hour_or_a_custom_time() = scenario {
        val shop = addWorkplace("Shop")
        arrive(shop, "Mon 10:50")
        advanceTo("Mon 11:40")
        val id = checkNotNull(engine.startFromArrival(shop, offered)).id

        leave(shop, "Mon 19:10")
        assertThat(wakeUpAt).isEqualTo(time("Mon 19:25"))
        advanceTo("Mon 19:25")
        assertThat(notices.last()).isEqualTo("ended? Shop")
        assertThat(offered).isEqualTo(time("Mon 19:00"))
        assertThat(active()).isNotNull()

        assertThat(engine.endAt(id, time("Mon 10:00"))).isNull()
        engine.endAt(id, time("Mon 18:45"))
        val end = shifts().single().end
        assertThat(end?.at).isEqualTo(time("Mon 18:45"))
        assertThat(end?.detectedAt).isEqualTo(time("Mon 19:10"))
    }

    @Test
    fun an_end_rounded_up_is_only_offered_once_it_has_passed() = scenario {
        val shop = addWorkplace("Shop")
        setNow("Mon 09:00")
        val id = checkNotNull(engine.clockIn(shop)).id
        arrive(shop, "Mon 09:01")

        leave(shop, "Mon 17:35")
        advanceTo("Mon 18:00")

        assertThat(offered).isEqualTo(time("Mon 18:00"))
        engine.confirmEnd(id, offered)
        assertThat(shifts().single().end?.at).isEqualTo(time("Mon 18:00"))
    }

    @Test
    fun a_long_stay_nobody_answered_for_can_be_added_as_a_whole() = scenario {
        val shop = addWorkplace("Shop")
        arrive(shop, "Mon 10:50")
        advanceTo("Mon 11:40")
        leave(shop, "Mon 19:10")
        advanceTo("Mon 19:25")

        assertThat(notices).containsExactly("start? Shop ASK_FIRST", "worked? Shop").inOrder()
        engine.recordVisit(database.tracking().visits().single().id)

        val shift = shifts().single()
        assertThat(shift.isActive).isFalse()
        assertThat(shift.start.at).isEqualTo(time("Mon 11:00"))
        assertThat(shift.end?.at).isEqualTo(time("Mon 19:00"))
        assertThat(shift.end?.detectedAt).isEqualTo(time("Mon 19:10"))
        assertThat(database.tracking().visits()).isEmpty()
    }

    @Test
    fun a_visit_already_covered_by_a_shift_is_not_asked_about() = scenario {
        val shop = addWorkplace("Shop")
        arrive(shop, "Mon 10:50")
        leave(shop, "Mon 12:00")
        setNow("Mon 12:05")
        engine.addShift(
            ShiftEdit(
                shop,
                time("Mon 11:00"),
                EndChoice.At(time("Mon 12:00")),
                notes = "",
            ),
        )
        advanceTo("Mon 12:30")

        assertThat(notices).containsExactly("start? Shop ASK_FIRST")
        assertThat(database.tracking().visits()).isEmpty()
    }

    @Test
    fun a_break_shorter_than_the_rounding_does_not_lose_the_second_shift() = scenario {
        val shop = addWorkplace("Shop")
        setNow("Mon 09:00")
        val id = checkNotNull(engine.clockIn(shop)).id
        arrive(shop, "Mon 09:01")
        leave(shop, "Mon 12:35")
        advanceTo("Mon 13:00")
        engine.confirmEnd(id, offered)

        arrive(shop, detected = "Mon 12:55", received = "Mon 13:01")
        advanceTo("Mon 13:45")

        assertThat(notices.last()).isEqualTo("start? Shop ASK_FIRST")
        assertThat(offered).isEqualTo(time("Mon 13:00"))
    }

    @Test
    fun an_end_never_confirmed_does_not_swallow_the_next_day() = scenario {
        val shop = addWorkplace("Shop")
        setNow("Mon 09:00")
        engine.clockIn(shop)
        arrive(shop, "Mon 09:01")
        leave(shop, "Mon 17:10")
        advanceTo("Mon 17:25")

        arrive(shop, "Tue 08:55")
        advanceTo("Tue 09:45")

        val monday = shifts().single()
        assertThat(monday.end?.at).isEqualTo(time("Mon 17:00"))
        assertThat(monday.end?.needsReview).isTrue()
        assertThat(notices.last()).isEqualTo("start? Shop ASK_FIRST")
        assertThat(offered).isEqualTo(time("Tue 09:00"))
    }

    @Test
    fun a_scheduled_shift_can_still_start_by_itself_after_the_stay() = scenario {
        settings = settings.copy(arrivalAction = ArrivalAction.START_AUTOMATICALLY)
        val shop = addWorkplace("Shop")
        addSchedule(shop)
        arrive(shop, "Mon 08:52")
        assertThat(shifts()).isEmpty()

        advanceTo("Mon 09:42")

        assertThat(active()?.start?.at).isEqualTo(time("Mon 09:00"))
        assertThat(notices).containsExactly("started Shop")
    }

    @Test
    fun a_waiting_stay_survives_a_restart() = scenario {
        val shop = addWorkplace("Shop")
        arrive(shop, "Mon 10:50")
        wakeUpAt = null
        setNow("Mon 12:00")
        registerAgain(shop)
        engine.onDeviceRestarted()
        assertThat(wakeUpAt).isEqualTo(time("Mon 12:05"))

        arrive(shop, "Mon 12:02")
        advanceTo("Mon 12:05")

        assertThat(notices).containsExactly("start? Shop ASK_FIRST")
        assertThat(offered).isEqualTo(time("Mon 11:00"))
    }
}
