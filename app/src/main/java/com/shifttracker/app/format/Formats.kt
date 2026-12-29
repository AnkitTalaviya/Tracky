package com.shifttracker.app.format

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import com.shifttracker.app.R
import com.shifttracker.app.domain.Money
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Currency
import java.util.Locale

/** Shows times, dates and durations the way this phone is set up: language, region, 12 or 24 hours. */
class Formats(
    private val resources: Resources,
    private val is24Hour: Boolean,
    private val locale: Locale,
) {
    private val timePattern = pattern(if (is24Hour) "Hm" else "hm")
    private val hourPattern = if (is24Hour) timePattern else pattern("h")
    private val preciseTimePattern = pattern(if (is24Hour) "Hms" else "hms")
    private val dayPattern = pattern("EEEdMMM")
    private val longDayPattern = pattern("EEEEdMMMM")
    private val dayWithYearPattern = pattern("EEEdMMMyyyy")
    private val dayAndMonthPattern = pattern("dMMM")
    private val fullDatePattern = pattern("dMMMyyyy")
    private val monthPattern = pattern("LLLLyyyy")

    val firstDayOfWeek: DayOfWeek = WeekFields.of(locale).firstDayOfWeek

    /** The seven weekdays in the order this region writes them. */
    val weekdays: List<DayOfWeek> = List(DAYS_PER_WEEK) { firstDayOfWeek.plus(it.toLong()) }

    fun usesTwentyFourHours(): Boolean = is24Hour

    fun time(time: LocalTime): String = timePattern.format(time)

    fun time(instant: Instant, zone: ZoneId): String = timePattern.format(instant.atZone(zone))

    /** A full hour as short as possible, for the labels of a chart. */
    fun hour(time: LocalTime): String = hourPattern.format(time)

    /** With seconds, for the tracking log. */
    fun preciseTime(instant: Instant, zone: ZoneId): String =
        preciseTimePattern.format(instant.atZone(zone))

    fun timeRange(from: LocalTime, to: LocalTime): String =
        resources.getString(R.string.time_range, time(from), time(to))

    /** Just the time if [instant] is today, otherwise the day as well. */
    fun moment(instant: Instant, zone: ZoneId, now: Instant = Instant.now()): String {
        val date = instant.atZone(zone).toLocalDate()
        if (date == now.atZone(zone).toLocalDate()) return time(instant, zone)
        return resources.getString(R.string.day_and_time, day(date), time(instant, zone))
    }

    /** "Mon, 7 Dec", with the year if it is not the current one. */
    fun day(date: LocalDate, today: LocalDate = LocalDate.now()): String =
        (if (date.year == today.year) dayPattern else dayWithYearPattern).format(date)

    /** "Today", "Yesterday", "Tomorrow", or the day. */
    fun relativeDay(date: LocalDate, today: LocalDate = LocalDate.now()): String = when (date) {
        today -> resources.getString(R.string.today)
        today.minusDays(1) -> resources.getString(R.string.yesterday)
        today.plusDays(1) -> resources.getString(R.string.tomorrow)
        else -> day(date, today)
    }

    /** "7 Dec" */
    fun dayAndMonth(date: LocalDate): String = dayAndMonthPattern.format(date)

    fun longDay(date: LocalDate): String = longDayPattern.format(date)

    /** "7 Dec – 13 Dec" */
    fun dateRange(from: LocalDate, to: LocalDate): String = resources.getString(
        R.string.time_range,
        dayAndMonthPattern.format(from),
        dayAndMonthPattern.format(to),
    )

    /** "7 Dec 2026" */
    fun fullDate(date: LocalDate): String = fullDatePattern.format(date)

    /** "December 2026" */
    fun month(date: LocalDate): String = monthPattern.format(date)

    /** "Mon" */
    fun weekday(day: DayOfWeek): String = day.getDisplayName(TextStyle.SHORT_STANDALONE, locale)

    fun weekdayInFull(day: DayOfWeek): String =
        day.getDisplayName(TextStyle.FULL_STANDALONE, locale)

    /** "Mon – Fri", "Mon, Wed, Fri" or "Every day" */
    fun weekdays(days: Set<DayOfWeek>): String {
        if (days.size == DAYS_PER_WEEK) return resources.getString(R.string.every_day)
        val ordered = weekdays.filter { it in days }
        val isRun = ordered.size > 2 &&
            ordered.zipWithNext().all { (day, next) -> day.plus(1) == next }
        return if (isRun) {
            resources.getString(R.string.time_range, weekday(ordered.first()), weekday(ordered.last()))
        } else {
            ordered.joinToString { weekday(it) }
        }
    }

    /** "7 h 45 min" */
    fun duration(duration: Duration): String {
        val minutes = duration.toMinutes()
        val hours = minutes / MINUTES_PER_HOUR
        val rest = minutes % MINUTES_PER_HOUR
        return when {
            hours == 0L -> resources.getString(R.string.duration_minutes, rest)
            rest == 0L -> resources.getString(R.string.duration_hours, hours)
            else -> resources.getString(R.string.duration_hours_minutes, hours, rest)
        }
    }

    /** "7:45", for the narrow columns of a table. */
    fun clockDuration(duration: Duration): String {
        val minutes = duration.toMinutes()
        return "%d:%02d".format(locale, minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
    }

    /** "€1,234.50" */
    fun money(amount: Long, currency: Currency): String =
        NumberFormat.getCurrencyInstance(locale).also {
            it.currency = currency
            it.minimumFractionDigits = Money.digits(currency)
            // An hourly rate may be more precise than the smallest coin.
            it.maximumFractionDigits = maxOf(Money.digits(currency), 3)
        }.format(Money.toDecimal(amount))

    /** "1,234.50", where the currency stands in the heading. */
    fun amount(amount: Long, currency: Currency): String =
        NumberFormat.getNumberInstance(locale).also {
            it.minimumFractionDigits = Money.digits(currency)
            it.maximumFractionDigits = Money.digits(currency)
        }.format(Money.toDecimal(amount))

    fun parseRate(text: String): Long? = Money.parseRate(text, locale)

    fun parsePercent(text: String): Long? = Money.parsePercent(text, locale)

    /** "12.5%" */
    fun percent(percent: Long): String =
        resources.getString(R.string.percent_value, Money.editable(percent, locale))

    fun editableRate(rate: Long): String = Money.editable(rate, locale)

    fun currencyName(currency: Currency): String = resources.getString(
        R.string.currency_with_code,
        currency.getDisplayName(locale),
        currency.currencyCode,
    )

    /** "7 hours 45 minutes", for screen readers. */
    fun spokenDuration(duration: Duration): String {
        val minutes = duration.toMinutes().toInt()
        val hours = minutes / MINUTES_PER_HOUR
        val rest = minutes % MINUTES_PER_HOUR
        val hourText = resources.getQuantityString(R.plurals.hours, hours, hours)
        val minuteText = resources.getQuantityString(R.plurals.minutes, rest, rest)
        return when {
            hours == 0 -> minuteText
            rest == 0 -> hourText
            else -> "$hourText $minuteText"
        }
    }

    private fun pattern(skeleton: String): DateTimeFormatter =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)

    companion object {
        private const val DAYS_PER_WEEK = 7
        private const val MINUTES_PER_HOUR = 60

        fun of(context: Context): Formats {
            val locale = context.resources.configuration.locales[0]
            return Formats(
                context.resources,
                DateFormat.is24HourFormat(context),
                // Android's own settings can set a language without a region.
                if (locale.country.isEmpty()) {
                    AppLanguage.inRegion(locale.language, AppLanguage.phoneLocale(context))
                } else {
                    locale
                },
            )
        }
    }
}
