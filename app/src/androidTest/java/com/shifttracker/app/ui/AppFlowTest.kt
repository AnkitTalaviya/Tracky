package com.shifttracker.app.ui

import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.MainActivity
import com.shifttracker.app.R
import com.shifttracker.app.container
import com.shifttracker.app.domain.PayRules
import com.shifttracker.app.format.AppLanguage
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.Appearance
import com.shifttracker.app.model.DayOffKind
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.Workplace
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Uses the app like a person does, from tap to database. Deletes the app's data. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    @get:Rule
    val screen = createAndroidComposeRule<MainActivity>()
    private val app by lazy { screen.activity.applicationContext.container }

    private val tabs = listOf(R.string.tab_workplaces, R.string.tab_schedule, R.string.tab_history, R.string.tab_settings, R.string.tab_home)

    @Before
    @After
    fun erase() = runBlocking { app.eraser.eraseEverything() }

    private fun text(@StringRes id: Int) = screen.activity.getString(id)

    private fun waitFor(matcher: SemanticsMatcher) = screen.waitUntilAtLeastOneExists(matcher, 10_000)

    private fun tab(@StringRes id: Int) {
        val matcher = hasText(text(id)) and isSelectable()
        waitFor(matcher)
        screen.onNode(matcher).performClick()
    }

    private fun tap(label: String) {
        val matcher = hasText(label) and hasClickAction()
        waitFor(matcher)
        screen.onAllNodes(matcher).onFirst().performClick()
    }

    private fun addPlace(name: String) = runBlocking {
        app.database.workplaces().insert(Workplace(name = name, latitude = 1.0, longitude = 2.0, hourlyRate = 10_000))
    }

    @Test
    fun clocking_in_and_out_ends_up_in_the_history() {
        addPlace("Corner Cafe")
        tap(text(R.string.clock_in))
        waitFor(hasText(text(R.string.clock_out)) and hasClickAction())
        assertThat(runBlocking { app.database.shifts().active() }).isNotNull()
        tap(text(R.string.clock_out))
        waitFor(hasText(text(R.string.clock_in)) and hasClickAction())
        val shift = runBlocking { app.database.shifts().all() }.single()
        assertThat(shift.isActive).isFalse()
        assertThat(shift.workplaceName).isEqualTo("Corner Cafe")
        tab(R.string.tab_history)
        waitFor(hasText("1 shift", substring = true))
    }

    @Test
    fun two_shifts_at_the_same_time_are_marked_in_the_schedule() {
        val places = listOf(addPlace("Cafe"), addPlace("Bar"))
        runBlocking {
            places.forEach {
                app.plans.save(PlannedShift(workplaceId = it, date = LocalDate.now(), startTime = LocalTime.of(23, 0), endTime = LocalTime.of(23, 59)))
            }
        }
        tab(R.string.tab_schedule)
        waitFor(hasText(text(R.string.review_overlaps), substring = true))
    }

    @Test
    fun a_day_off_is_entered_from_the_schedule_and_paid_in_the_history() {
        addPlace("Cafe")
        tab(R.string.tab_schedule)
        tap(text(R.string.day_off))
        // A free day that is over leads straight to the form, because no shift can be planned on it.
        screen.waitForIdle()
        if (screen.onAllNodesWithText(text(R.string.add_off_option)).fetchSemanticsNodes().isNotEmpty()) {
            tap(text(R.string.add_off_option))
        }
        tap(text(R.string.off_sick))
        tap(text(R.string.save))
        screen.waitUntil(10_000) { runBlocking { app.database.daysOff().all().size == 1 } }
        val day = runBlocking { app.database.daysOff().all() }.single()
        assertThat(day.kind).isEqualTo(DayOffKind.SICK)
        assertThat(day.paidMinutes).isEqualTo(480)
        runBlocking { app.daysOff.update(day.copy(date = LocalDate.now())) }
        tab(R.string.tab_history)
        waitFor(hasText(text(R.string.off_sick)))
        waitFor(hasText("80.00", substring = true) or hasText("80,00", substring = true))
    }

    @Test
    fun one_tap_on_plus_adds_the_same_shift_to_several_days() {
        val place = addPlace("Cafe")
        val month = LocalDate.now().withDayOfMonth(1).plusMonths(1)
        val days = listOf(3L, 4L, 11L, 20L).map(month::plusDays)
        tab(R.string.tab_schedule)
        val plus = hasContentDescription(text(R.string.add_shifts))
        waitFor(plus)
        screen.onNode(plus).performClick()
        // Nothing is chosen for the user, not even today.
        waitFor(hasText(text(R.string.save)) and isNotEnabled())
        screen.onNode(hasContentDescription(text(R.string.later))).performClick()
        val formats = Formats.of(screen.activity)
        for (day in days + days[1]) {
            screen.onNode(hasContentDescription(formats.day(day))).performScrollTo().performClick()
        }
        tap(text(R.string.save))
        val expected = days - days[1]
        screen.waitUntil(10_000) { runBlocking { app.database.plannedShifts().all().size == expected.size } }
        val saved = runBlocking { app.database.plannedShifts().all() }
        assertThat(saved.map { it.date }).containsExactlyElementsIn(expected).inOrder()
        assertThat(saved.map { Triple(it.workplaceId, it.startTime, it.endTime) }.toSet())
            .containsExactly(Triple(place, LocalTime.of(9, 0), LocalTime.of(17, 0)))
    }

    @Test
    fun the_search_finds_a_note_from_years_ago() {
        val place = addPlace("Cafe")
        runBlocking {
            for ((date, note) in listOf("2021-02-03" to "Swapped with Kim", "2022-05-06" to "Inventory")) {
                val start = Instant.parse(date + "T08:00:00Z")
                app.database.shifts().insert(
                    Shift(
                        workplaceId = place, workplaceName = "Cafe", zone = ZoneId.of("UTC"), activeSlot = null,
                        start = ShiftTime.manual(start), end = ShiftTime.manual(start.plusSeconds(3600)), notes = note,
                    ),
                )
            }
        }
        tab(R.string.tab_history)
        val search = hasContentDescription(text(R.string.search))
        waitFor(search)
        screen.onNode(search).performClick()
        waitFor(hasSetTextAction())
        screen.onNode(hasSetTextAction()).performTextInput("kim")
        waitFor(hasText("Swapped with Kim"))
        screen.waitUntil(10_000) { screen.onAllNodesWithText("Inventory").fetchSemanticsNodes().isEmpty() }
        screen.onNode(hasSetTextAction()).performTextInput("x")
        waitFor(hasText(text(R.string.search_empty)))
    }

    @Test
    fun extra_pay_for_sundays_is_switched_on_in_the_settings() {
        tab(R.string.tab_settings)
        waitFor(hasText(text(R.string.auto_extra)))
        screen.onAllNodesWithText(text(R.string.auto_extra)).onFirst().performScrollTo().performClick()
        tap(text(R.string.extra_sunday))
        waitFor(hasSetTextAction())
        // Without a percentage there is nothing to save.
        screen.onNode(hasText(text(R.string.save)) and hasClickAction()).assertIsNotEnabled()
        screen.onNode(hasSetTextAction()).performTextInput("50")
        tap(text(R.string.save))
        screen.waitUntil(10_000) {
            runBlocking { app.pay.currentRates().rules == PayRules(sundayPercent = 50_000) }
        }
    }

    @Test
    fun every_tab_survives_rotation_and_both_colour_schemes() {
        addPlace("Cafe")
        for (appearance in listOf(Appearance.DARK, Appearance.LIGHT)) {
            runBlocking { app.settings.setAppearance(appearance) }
            for (tab in tabs) {
                tab(tab)
                screen.activityRule.scenario.recreate()
                waitFor(hasText(text(tab)) and isSelectable())
            }
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 33)
    fun choosing_german_changes_the_texts_but_not_the_currency() {
        val currency = runBlocking { app.settings.pay.first().currency }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            tab(R.string.tab_settings)
            tap(text(R.string.language))
            tap("Deutsch")
            waitFor(hasText("Einstellungen") and isSelectable())
            assertThat(AppLanguage.chosen(context)).isEqualTo(AppLanguage.GERMAN)
            assertThat(runBlocking { app.settings.pay.first().currency }).isEqualTo(currency)
            // Notifications and the widget take their texts from here.
            screen.waitUntil(10_000) { context.applicationContext.getString(R.string.clock_in) == "Einstempeln" }
            screen.onNode(hasText("Start") and isSelectable()).performClick()
            tap("Einstempeln")
            waitFor(hasText("Ausstempeln") and hasClickAction())
        } finally {
            AppLanguage.choose(context, AppLanguage.SYSTEM)
            screen.waitUntil(10_000) { context.applicationContext.getString(R.string.clock_in) != "Einstempeln" }
        }
    }

    @Test
    fun a_link_to_a_shift_that_does_not_exist_does_no_harm() {
        for (link in listOf("shifttracker:shift/424242", "shifttracker:time/END/424242", "shifttracker:time/VISIT/-1")) {
            screen.activityRule.scenario.onActivity {
                val original = it.intent
                InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
                    it,
                    Intent(it, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(link)),
                )
                // The test finds its activity again by the intent that opened it.
                it.intent = original
            }
            screen.waitForIdle()
        }
        tab(R.string.tab_history)
        waitFor(hasText(text(R.string.tab_history)) and isSelectable())
    }

    @Test
    fun delete_all_data_asks_first_and_then_deletes_everything() {
        addPlace("Cafe")
        runBlocking { app.engine.clockIn(null) }
        tab(R.string.tab_settings)
        waitFor(hasText(text(R.string.erase_all)))
        screen.onAllNodesWithText(text(R.string.erase_all)).onFirst().performScrollTo().performClick()
        waitFor(hasText(text(R.string.erase_confirm)))
        assertThat(runBlocking { app.database.shifts().all() }).hasSize(1)
        tap(text(R.string.erase_confirm))
        screen.waitUntil(10_000) {
            runBlocking { app.database.shifts().all().isEmpty() && app.database.workplaces().all().isEmpty() }
        }
    }
}
