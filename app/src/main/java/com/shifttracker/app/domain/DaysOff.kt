package com.shifttracker.app.domain

import java.time.DayOfWeek
import java.time.LocalDate

object DaysOff {
    private const val LONGEST = 366L

    /**
     * The days that count when someone is off from [from] to [to]: a single day always, otherwise the
     * days with a shift, or Monday to Friday if there are none.
     */
    fun counted(from: LocalDate, to: LocalDate, workdays: Set<LocalDate>): List<LocalDate> {
        if (to <= from) return listOf(from)
        val days = generateSequence(from) { it.plusDays(1) }
            .takeWhile { it <= to && it < from.plusDays(LONGEST) }.toList()
        return days.filter { it in workdays }
            .ifEmpty { days.filter { it.dayOfWeek < DayOfWeek.SATURDAY } }
            .ifEmpty { days }
    }
}
