package com.shifttracker.app.domain

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class ExtraReason { NIGHT, SUNDAY, OVERTIME }

/** Part of a shift that is paid extra by itself. */
data class AutomaticExtra(
    val reason: ExtraReason,
    val time: Duration,
    /** In thousandths of a percent. */
    val percent: Long,
    val amount: Long,
)

/**
 * Extra pay that applies by itself. A percentage of null means that the rule is off.
 *
 * Rules add up: an hour on Sunday night gets both.
 */
data class PayRules(
    val nightPercent: Long? = null,
    val nightFrom: LocalTime = LocalTime.of(22, 0),
    /** At or before [nightFrom], it belongs to the following day. */
    val nightTo: LocalTime = LocalTime.of(6, 0),
    val sundayPercent: Long? = null,
    val overtimePercent: Long? = null,
    /** Work in one shift beyond this is overtime. */
    val overtimeAfterMinutes: Int = 8 * 60,
) {
    val isOff: Boolean get() = nightPercent == null && sundayPercent == null && overtimePercent == null

    fun percentOf(reason: ExtraReason): Long? = when (reason) {
        ExtraReason.NIGHT -> nightPercent
        ExtraReason.SUNDAY -> sundayPercent
        ExtraReason.OVERTIME -> overtimePercent
    }

    /**
     * How much of a shift each rule covers. Nobody records when a break was, so it is taken from the
     * ordinary hours first: no rule covers more than was [worked].
     */
    fun coveredTime(start: Instant, end: Instant, worked: Duration, zone: ZoneId): Map<ExtraReason, Duration> {
        if (isOff) return emptyMap()
        val from = start.truncatedTo(ChronoUnit.MINUTES)
        val to = end.truncatedTo(ChronoUnit.MINUTES)
        val firstDay = from.atZone(zone).toLocalDate().minusDays(1)
        val lastDay = to.atZone(zone).toLocalDate()
        var night = Duration.ZERO
        var sunday = Duration.ZERO
        var day = firstDay
        while (day <= lastDay) {
            val next = day.plusDays(1)
            if (nightPercent != null) {
                val nightEnd = if (nightTo <= nightFrom) next else day
                night += overlap(
                    from, to,
                    day.atTime(nightFrom).atZone(zone).toInstant(),
                    nightEnd.atTime(nightTo).atZone(zone).toInstant(),
                )
            }
            if (sundayPercent != null && day.dayOfWeek == DayOfWeek.SUNDAY) {
                sunday += overlap(from, to, day.atStartOfDay(zone).toInstant(), next.atStartOfDay(zone).toInstant())
            }
            day = next
        }
        val overtime = if (overtimePercent == null) Duration.ZERO
        else worked.minusMinutes(overtimeAfterMinutes.toLong())
        return mapOf(
            ExtraReason.NIGHT to minOf(night, worked),
            ExtraReason.SUNDAY to minOf(sunday, worked),
            ExtraReason.OVERTIME to overtime,
        ).filterValues { it.toMinutes() > 0 }
    }

    private fun overlap(from: Instant, to: Instant, start: Instant, end: Instant): Duration =
        Duration.between(maxOf(from, start), minOf(to, end)).coerceAtLeast(Duration.ZERO)

    /** How the rules are stored, for example "night 25000 22:00 06:00;overtime 50000 480". */
    fun toText(): String = listOfNotNull(
        nightPercent?.let { "night $it $nightFrom $nightTo" },
        sundayPercent?.let { "sunday $it" },
        overtimePercent?.let { "overtime $it $overtimeAfterMinutes" },
    ).joinToString(";").ifEmpty { OFF_TEXT }

    companion object {
        val OFF = PayRules()
        private const val OFF_TEXT = "off"
        private const val HIGHEST_PERCENT = 1_000_000L

        /** Null if [text] does not come from [toText]. */
        fun parse(text: String): PayRules? {
            if (text == OFF_TEXT) return OFF
            var rules = OFF
            return try {
                for (part in text.split(";")) {
                    val words = part.split(" ")
                    val percent = words.getOrNull(1)?.toLongOrNull()?.takeIf { it in 1..HIGHEST_PERCENT }
                        ?: return null
                    rules = when {
                        words[0] == "night" && words.size == 4 -> rules.copy(
                            nightPercent = percent,
                            nightFrom = LocalTime.parse(words[2]),
                            nightTo = LocalTime.parse(words[3]),
                        )

                        words[0] == "sunday" && words.size == 2 -> rules.copy(sundayPercent = percent)
                        words[0] == "overtime" && words.size == 3 -> rules.copy(
                            overtimePercent = percent,
                            overtimeAfterMinutes = words[2].toIntOrNull()?.takeIf { it in 0..24 * 60 }
                                ?: return null,
                        )

                        else -> return null
                    }
                }
                rules
            } catch (_: DateTimeException) {
                null
            }
        }
    }
}
