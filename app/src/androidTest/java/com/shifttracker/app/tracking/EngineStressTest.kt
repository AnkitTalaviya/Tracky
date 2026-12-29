package com.shifttracker.app.tracking

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.shifttracker.app.domain.EndChoice
import com.shifttracker.app.domain.PaySettings
import com.shifttracker.app.domain.ShiftEdit
import com.shifttracker.app.model.ArrivalAction
import com.shifttracker.app.model.DepartureAction
import com.shifttracker.app.plans.PlanContents
import com.shifttracker.app.plans.PlanFile
import com.shifttracker.app.plans.SavedShift
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.Currency
import kotlin.random.Random

/** Throws everything at the engine in random order. Whatever happens, the records must make sense. */
@RunWith(AndroidJUnit4::class)
class EngineStressTest {
    private val bed = EngineTestBed()

    @After
    fun close() = bed.close()

    private fun text(minute: Int): String {
        val day = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[minute / 1440 % 7]
        return "%s%s %02d:%02d".format(day, if (minute >= 10_080) "+1" else "", minute % 1440 / 60, minute % 60)
    }

    private suspend fun check(seed: Int, step: Int, now: Instant) {
        val shifts = bed.shifts()
        val label = "seed $seed step $step"
        assertWithMessage(label).that(shifts.count { it.isActive }).isAtMost(1)
        for (shift in shifts) {
            assertWithMessage(label).that(shift.start.at).isAtMost(now)
            shift.end?.let {
                assertWithMessage(label).that(it.at).isAtLeast(shift.start.at)
                assertWithMessage(label).that(it.at).isAtMost(now)
                assertWithMessage(label).that(shift.isActive).isFalse()
            }
        }
        bed.pendingEnd()?.let { assertWithMessage(label).that(it.shiftId).isEqualTo(bed.active()?.id) }
    }

    private fun play(seed: Int) = runBlocking {
        val random = Random(seed)
        val places = listOf(bed.addWorkplace("Cafe"), bed.addWorkplace("Bar", latitude = 52.6))
        bed.addSchedule(places[0])
        bed.addSchedule(places[1], start = "20:00", end = "03:00")
        var minute = 360
        repeat(220) { step ->
            minute = minOf(minute + random.nextInt(0, 160), 20_159)
            bed.advanceTo(text(minute))
            val now = bed.time(text(minute))
            val place = places.random(random)
            val any = bed.shifts().randomOrNull(random)
            val past = now.minusSeconds(60L * random.nextInt(0, 700))
            when (random.nextInt(18)) {
                0, 1, 2, 3 -> bed.arrive(place, text(maxOf(0, minute - random.nextInt(25))), text(minute))
                4, 5, 6, 7 -> bed.leave(place, text(maxOf(0, minute - random.nextInt(25))), text(minute))
                8 -> bed.engine.clockIn(place)
                9 -> bed.engine.clockOut()
                10 -> bed.engine.startFromArrival(place)
                11 -> bed.engine.switchToArrival(place)
                12 -> any?.let {
                    if (random.nextBoolean()) bed.engine.confirmEnd(it.id, past) else bed.engine.endAt(it.id, past)
                }

                13 -> any?.let { if (random.nextBoolean()) bed.engine.undoEnd(it.id) else bed.engine.undoStart(it.id) }
                14 -> any?.let {
                    val end = listOf(EndChoice.At(now), EndChoice.StillRunning, EndChoice.Unknown).random(random)
                    val edit = ShiftEdit(place, past, end, "n$step")
                    if (edit.problem(now) == null) bed.engine.updateShift(it.id, edit)
                }

                15 -> bed.database.tracking().visits().firstOrNull()?.let {
                    if (random.nextBoolean()) bed.engine.recordVisit(it.id) else bed.engine.dismissVisit(it.id)
                }

                16 -> any?.let { if (random.nextInt(3) == 0) bed.engine.deleteShift(it.id) else bed.engine.keepWorking(it.id) }
                else -> {
                    bed.engine.onDeviceRestarted()
                    bed.settings = bed.settings.copy(
                        arrivalAction = ArrivalAction.entries.random(random),
                        departureAction = DepartureAction.entries.random(random),
                        stayMinutes = listOf(0, 50).random(random),
                        roundingMinutes = listOf(0, 15, 60).random(random),
                    )
                }
            }
            check(seed, step, now)
        }
        val changes = bed.database.shifts().allChanges().groupBy { it.shiftId }
        val saved = bed.shifts().filter { !it.isActive }.map { SavedShift(it, changes[it.id].orEmpty()) }
        assertThat(saved).isNotEmpty()
        val contents = PlanContents(
            PaySettings(null, Currency.getInstance("EUR")), bed.database.workplaces().all(),
            emptyList(), emptyList(), saved,
        )
        assertThat(PlanFile.read(PlanFile.write(contents, Instant.EPOCH)).shifts).hasSize(saved.size)
    }

    @Test fun two_random_weeks_a() = play(1)
    @Test fun two_random_weeks_b() = play(2)
    @Test fun two_random_weeks_c() = play(3)
    @Test fun two_random_weeks_d() = play(4)
    @Test fun two_random_weeks_e() = play(5)
    @Test fun two_random_weeks_f() = play(6)

    @Test
    fun many_taps_at_once_start_and_end_a_single_shift() = runBlocking<Unit> {
        val place = bed.addWorkplace()
        withContext(Dispatchers.Default) {
            repeat(5) { round ->
                val started = List(30) { async { bed.engine.clockIn(place) } }.awaitAll()
                assertThat(started.filterNotNull()).hasSize(1)
                val ended = List(30) { async { bed.engine.clockOut() } }.awaitAll()
                assertThat(ended.filterNotNull()).hasSize(1)
                assertThat(bed.shifts()).hasSize(round + 1)
            }
            List(60) { index ->
                async { if (index % 2 == 0) bed.engine.clockIn(place) else bed.engine.clockOut() }
            }.awaitAll()
        }
        assertThat(bed.shifts().count { it.isActive }).isAtMost(1)
    }

    @Test
    fun an_end_that_came_while_editing_never_lies_before_the_new_start() = runBlocking<Unit> {
        val place = bed.addWorkplace()
        bed.setNow("Mon 09:00")
        val shift = checkNotNull(bed.engine.clockIn(place))
        bed.setNow("Mon 10:00")
        bed.engine.clockOut()
        bed.setNow("Mon 12:00")
        fun edit(start: String) = ShiftEdit(place, bed.time(start), EndChoice.StillRunning, "")

        bed.engine.updateShift(shift.id, edit("Mon 09:30"))
        assertThat(bed.shifts().single().end?.at).isEqualTo(bed.time("Mon 10:00"))
        bed.engine.updateShift(shift.id, edit("Mon 11:00"))
        assertThat(bed.shifts().single().isEndMissing).isTrue()
    }
}
