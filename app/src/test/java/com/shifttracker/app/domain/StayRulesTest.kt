package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.TrackingSettings
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class StayRulesTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val settings = TrackingSettings()

    private fun at(time: String, zone: ZoneId = berlin): Instant =
        LocalDateTime.parse("2026-12-07T$time").atZone(zone).toInstant()

    @Test
    fun the_nearest_full_hour_can_be_before_or_after() {
        assertThat(StayRules.nearest(at("10:50"), 60, berlin)).isEqualTo(at("11:00"))
        assertThat(StayRules.nearest(at("11:10"), 60, berlin)).isEqualTo(at("11:00"))
        assertThat(StayRules.nearest(at("10:30"), 60, berlin)).isEqualTo(at("11:00"))
        assertThat(StayRules.nearest(at("10:29:59"), 60, berlin)).isEqualTo(at("10:00"))
        assertThat(StayRules.nearest(at("23:45"), 60, berlin)).isEqualTo(at("23:00").plusSeconds(3600))
    }

    @Test
    fun other_steps_and_exact_times() {
        assertThat(StayRules.nearest(at("10:50"), 15, berlin)).isEqualTo(at("10:45"))
        assertThat(StayRules.nearest(at("10:50"), 30, berlin)).isEqualTo(at("11:00"))
        assertThat(StayRules.nearest(at("10:50:12"), 0, berlin)).isEqualTo(at("10:50:12"))
    }

    @Test
    fun full_hours_are_local_even_where_the_offset_is_not() {
        val india = ZoneId.of("Asia/Kolkata")
        assertThat(StayRules.nearest(at("10:50", india), 60, india)).isEqualTo(at("11:00", india))
    }

    @Test
    fun a_time_in_the_future_is_never_offered() {
        assertThat(StayRules.startFor(at("10:50"), settings, berlin, now = at("10:55")))
            .isEqualTo(at("10:50"))
        assertThat(StayRules.endFor(at("17:40"), settings, berlin, at("17:55"), at("09:00")))
            .isEqualTo(at("17:40"))
    }

    @Test
    fun an_end_is_never_offered_before_the_start() {
        assertThat(StayRules.endFor(at("11:20"), settings, berlin, at("12:00"), start = at("11:00")))
            .isEqualTo(at("11:20"))
    }

    @Test
    fun a_start_does_not_overlap_the_shift_before() {
        val start =
            StayRules.startFor(at("13:10"), settings, berlin, at("14:00"), previousEnd = at("13:05"))
        assertThat(start).isEqualTo(at("13:05"))
    }

    @Test
    fun the_question_waits_for_the_stay_and_for_the_offered_time() {
        assertThat(StayRules.askAt(at("10:50"), settings, berlin)).isEqualTo(at("11:40"))
        assertThat(StayRules.askAt(at("10:35"), settings.copy(stayMinutes = 10), berlin))
            .isEqualTo(at("11:00"))
        assertThat(StayRules.askAt(at("10:35"), settings.copy(stayMinutes = 0), berlin))
            .isEqualTo(at("10:35"))
    }
}
