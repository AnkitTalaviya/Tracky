package com.shifttracker.app.plans

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.EventOutcome
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.tracking.EngineTestBed
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Reminders on a real database. The week starts on Monday 7 December 2026, as in the test bed. */
@RunWith(AndroidJUnit4::class)
class PlanRepositoryTest {
    private val bed = EngineTestBed()
    private var now = bed.time("Mon 06:00")
    private var alarm: Pair<Instant, ReminderKind>? = null
    private val shown = mutableListOf<String>()

    private val clock = object : Clock() {
        override fun getZone(): ZoneId = bed.zone
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }
    private val plans = PlanRepository(
        bed.database,
        object : ReminderAlarm {
            override fun set(at: Instant, kind: ReminderKind) {
                alarm = at to kind
            }

            override fun cancel() {
                alarm = null
            }
        },
        object : ReminderNotifier {
            override fun remind(planned: PlannedShift, workplaceName: String?) {
                shown += "${planned.date.dayOfMonth} $workplaceName ${planned.reminderKind}"
            }

            override fun clearReminder(plannedId: Long) = Unit
        },
        clock,
        currentZone = { bed.zone },
    )

    @After
    fun close() = bed.close()

    private fun plan(
        day: Int,
        minutes: Int? = 60,
        kind: ReminderKind = ReminderKind.NOTIFICATION,
        workplaceId: Long? = null,
    ) = PlannedShift(
        workplaceId = workplaceId,
        date = LocalDate.of(2026, 12, day),
        startTime = LocalTime.of(9, 0),
        endTime = LocalTime.of(17, 0),
        reminderMinutes = minutes,
        reminderKind = kind,
    )

    @Test
    fun each_reminder_comes_once_and_the_next_one_is_armed() = runBlocking {
        val office = bed.addWorkplace()
        plans.save(plan(9, kind = ReminderKind.ALARM))
        plans.save(plan(8, workplaceId = office))
        plans.save(plan(7, minutes = null))
        assertThat(alarm).isEqualTo(bed.time("Tue 08:00") to ReminderKind.NOTIFICATION)

        now = bed.time("Tue 08:00")
        repeat(3) { plans.syncReminders() }
        assertThat(shown).containsExactly("8 Office NOTIFICATION")
        assertThat(alarm).isEqualTo(bed.time("Wed 08:00") to ReminderKind.ALARM)

        now = bed.time("Wed 08:00")
        plans.syncReminders()
        assertThat(shown).containsExactly("8 Office NOTIFICATION", "9 null ALARM").inOrder()
        assertThat(alarm).isNull()
    }

    @Test
    fun a_missed_reminder_is_made_up_only_until_the_shift_ends() = runBlocking<Unit> {
        plans.save(plan(8))
        plans.save(plan(9))
        // The phone was off from Monday until Wednesday noon.
        now = bed.time("Wed 12:00")
        plans.syncReminders()
        assertThat(shown).containsExactly("9 null NOTIFICATION")
    }

    @Test
    fun saving_after_the_reminder_time_stays_quiet_and_moving_the_shift_arms_it_again() = runBlocking {
        now = bed.time("Mon 08:30")
        val id = plans.save(plan(7))
        assertThat(shown).isEmpty()
        assertThat(alarm).isNull()

        plans.save(checkNotNull(plans.get(id)).copy(date = LocalDate.of(2026, 12, 8)))
        assertThat(alarm?.first).isEqualTo(bed.time("Tue 08:00"))
        plans.delete(id)
        assertThat(alarm).isNull()
    }

    @Test
    fun each_of_several_shifts_added_at_once_gets_its_own_reminder() = runBlocking<Unit> {
        now = bed.time("Mon 08:30")
        plans.addAll(listOf(plan(7), plan(9), plan(8)))
        assertThat(bed.database.plannedShifts().all().map { it.date.dayOfMonth }).containsExactly(7, 8, 9).inOrder()
        // The one for Monday would have been at 08:00.
        assertThat(shown).isEmpty()
        assertThat(alarm?.first).isEqualTo(bed.time("Tue 08:00"))
        now = bed.time("Tue 08:00")
        plans.syncReminders()
        assertThat(shown).hasSize(1)
        assertThat(alarm?.first).isEqualTo(bed.time("Wed 08:00"))
    }

    @Test
    fun arriving_for_a_planned_shift_starts_it() = runBlocking {
        val office = bed.addWorkplace()
        plans.save(plan(12, workplaceId = office))
        assertThat(bed.arrive(office, "Fri 09:00")).isEqualTo(EventOutcome.START_SUGGESTED)
        bed.leave(office, "Fri 12:00")
        assertThat(bed.arrive(office, "Sat 08:55")).isEqualTo(EventOutcome.SHIFT_STARTED)
        assertThat(bed.active()?.scheduledEnd).isEqualTo(bed.time("Sat 17:00"))
    }

    @Test
    fun a_plan_outlives_its_workplace() = runBlocking {
        val office = bed.addWorkplace()
        val id = plans.save(plan(12, workplaceId = office))
        bed.database.workplaces().delete(office)
        assertThat(plans.get(id)?.workplaceId).isNull()
    }
}
