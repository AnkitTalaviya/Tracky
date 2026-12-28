package com.shifttracker.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.ui.home.CLOCK_BUTTON_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Clocks in and out in the real app, without any permission. Deletes the app's data. */
@RunWith(AndroidJUnit4::class)
class ManualClockTest {

    @get:Rule
    val screen = createAndroidComposeRule<MainActivity>()

    private val container =
        ApplicationProvider.getApplicationContext<android.content.Context>().container

    @Before
    @After
    fun erase() = runBlocking { container.eraser.eraseEverything() }

    private fun waitFor(text: String) =
        screen.waitUntil(10_000) {
            screen.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }

    @Test
    fun clocking_in_and_out_records_one_shift_and_can_be_undone() {
        waitFor("Off shift")
        screen.onNodeWithTag(CLOCK_BUTTON_TAG).performClick()
        waitFor("On shift")
        screen.onNodeWithTag(CLOCK_BUTTON_TAG).performClick()
        waitFor("Off shift")
        screen.onNodeWithTag(CLOCK_BUTTON_TAG).assertIsDisplayed()

        val shift = runBlocking { container.database.shifts().all() }.single()
        assertThat(shift.isActive).isFalse()
        assertThat(shift.end).isNotNull()

        waitFor("Undo")
        screen.waitUntil(20_000) {
            screen.onAllNodes(hasText("Clocked out", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        screen.onNodeWithText("Undo").performClick()
        waitFor("On shift")
    }
}
