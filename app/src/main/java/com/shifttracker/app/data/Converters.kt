package com.shifttracker.app.data

import androidx.room3.ColumnTypeConverter
import com.shifttracker.app.domain.PayRules
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * How java.time values are stored.
 *
 * Moments are UTC epoch milliseconds, so they stay correct through daylight-saving and time-zone
 * changes. Schedule times are minutes after local midnight.
 */
class Converters {
    @ColumnTypeConverter
    fun instantToMillis(value: Instant?): Long? = value?.toEpochMilli()

    @ColumnTypeConverter
    fun millisToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)

    @ColumnTypeConverter
    fun timeToMinutes(value: LocalTime): Int = value.toSecondOfDay() / SECONDS_PER_MINUTE

    @ColumnTypeConverter
    fun minutesToTime(value: Int): LocalTime =
        LocalTime.ofSecondOfDay(value.toLong() * SECONDS_PER_MINUTE)

    @ColumnTypeConverter
    fun zoneToId(value: ZoneId): String = value.id

    @ColumnTypeConverter
    fun idToZone(value: String): ZoneId = ZoneId.of(value)

    @ColumnTypeConverter
    fun optionalDateToEpochDay(value: LocalDate?): Long? = value?.toEpochDay()

    @ColumnTypeConverter
    fun epochDayToOptionalDate(value: Long?): LocalDate? = value?.let(LocalDate::ofEpochDay)

    /** Days since 1970, separated by commas. */
    @ColumnTypeConverter
    fun datesToText(value: Set<LocalDate>): String =
        value.map { it.toEpochDay() }.sorted().joinToString(",")

    @ColumnTypeConverter
    fun textToDates(value: String): Set<LocalDate> = value.split(",").filter { it.isNotEmpty() }
        .mapTo(mutableSetOf()) { LocalDate.ofEpochDay(it.toLong()) }

    @ColumnTypeConverter
    fun rulesToText(value: PayRules?): String? = value?.toText()

    @ColumnTypeConverter
    fun textToRules(value: String?): PayRules? = value?.let(PayRules::parse)

    /** Monday is bit 0, Sunday is bit 6. */
    @ColumnTypeConverter
    fun daysToMask(value: Set<DayOfWeek>): Int =
        value.fold(0) { mask, day -> mask or (1 shl day.ordinal) }

    @ColumnTypeConverter
    fun maskToDays(value: Int): Set<DayOfWeek> =
        DayOfWeek.entries.filterTo(mutableSetOf()) { value and (1 shl it.ordinal) != 0 }

    private companion object {
        const val SECONDS_PER_MINUTE = 60
    }
}
