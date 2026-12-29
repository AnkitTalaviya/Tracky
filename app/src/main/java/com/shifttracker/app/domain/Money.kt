package com.shifttracker.app.domain

import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.Workplace
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Currency
import java.util.Locale

/**
 * Amounts are whole thousandths of the currency's main unit: 15.50 is stored as 15500.
 *
 * That fits every currency, whether it has no decimals or three, and avoids floating-point errors.
 */
object Money {
    private const val DECIMALS = 3
    private const val MINUTES_PER_HOUR = 60L

    /** Catches slips of the finger, while leaving room for currencies with large numbers. */
    private val HIGHEST_RATE = BigDecimal(10_000_000)

    fun toDecimal(amount: Long): BigDecimal = BigDecimal.valueOf(amount, DECIMALS)

    fun fromDecimal(value: BigDecimal): Long =
        value.setScale(DECIMALS, RoundingMode.HALF_UP).unscaledValue().longValueExact()

    /** Rounded to what can be paid out in [currency], so that totals match the rows above them. */
    fun pay(hourlyRate: Long, worked: Duration, currency: Currency): Long {
        val exact = toDecimal(hourlyRate)
            .multiply(BigDecimal(worked.toMinutes()))
            .divide(BigDecimal(MINUTES_PER_HOUR), digits(currency), RoundingMode.HALF_UP)
        return fromDecimal(exact)
    }

    /** What [percent], in thousandths of a percent, of [amount] comes to. */
    fun percentOf(amount: Long, percent: Long, currency: Currency): Long = fromDecimal(
        toDecimal(amount).multiply(toDecimal(percent)).movePointLeft(2)
            .setScale(digits(currency), RoundingMode.HALF_UP),
    )

    /** What [pay] comes to for each hour [worked]. Null if no time was worked. */
    fun perHour(pay: Long, worked: Duration, currency: Currency): Long? {
        val minutes = worked.toMinutes().takeIf { it > 0 } ?: return null
        return fromDecimal(
            toDecimal(pay).multiply(BigDecimal(MINUTES_PER_HOUR))
                .divide(BigDecimal(minutes), digits(currency), RoundingMode.HALF_UP),
        )
    }

    /** To what can be paid out in [currency]. */
    fun rounded(amount: Long, currency: Currency): Long =
        fromDecimal(toDecimal(amount).setScale(digits(currency), RoundingMode.HALF_UP))

    fun digits(currency: Currency): Int = currency.defaultFractionDigits.coerceIn(0, DECIMALS)

    /**
     * Reads a rate typed by the user, with a point or a comma. Null if it is not a valid amount.
     *
     * "1,500" is refused where the comma separates thousands: reading it as 1.5 would be a costly
     * misunderstanding.
     */
    fun parseRate(text: String, locale: Locale): Long? {
        val digits = text.trim()
        val separator = digits.firstOrNull { it == '.' || it == ',' }
        if (separator != null) {
            val decimals = digits.substringAfter(separator)
            val localSeparator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
            if (decimals.length == DECIMALS && separator != localSeparator) return null
        }
        if (!RATE.matches(digits)) return null
        val value = digits.replace(',', '.').toBigDecimalOrNull() ?: return null
        if (value.signum() <= 0 || value > HIGHEST_RATE) return null
        return fromDecimal(value)
    }

    /** The rate as it is typed into a field, for example "15.5". */
    fun editable(rate: Long, locale: Locale): String = toDecimal(rate).stripTrailingZeros()
        .toPlainString()
        .replace('.', DecimalFormatSymbols.getInstance(locale).decimalSeparator)

    /** Reads a percentage typed by the user. Null if it is not between 0 and 1000. */
    fun parsePercent(text: String, locale: Locale): Long? =
        parseRate(text, locale)?.takeIf { it <= HIGHEST_PERCENT }

    private const val HIGHEST_PERCENT = 1_000_000L

    private val RATE = Regex("""[0-9]{1,9}([.,][0-9]{1,3})?""")
}

/** The user's standard rate and currency. */
data class PaySettings(
    val hourlyRate: Long?,
    val currency: Currency,
    val rules: PayRules = PayRules.OFF,
    val period: PayPeriod = PayPeriod(),
)

/** Finds out what each shift pays. A shift's own rate wins, then its workplace's, then the standard. */
data class PayRates(
    val currency: Currency,
    val standard: Long?,
    val byWorkplace: Map<Long, Long>,
    /** Today's rules for automatic extra pay. */
    val rules: PayRules = PayRules.OFF,
    val period: PayPeriod = PayPeriod(),
) {
    constructor(settings: PaySettings, workplaces: List<Workplace>) : this(
        currency = settings.currency,
        standard = settings.hourlyRate,
        byWorkplace = workplaces.mapNotNull { place -> place.hourlyRate?.let { place.id to it } }
            .toMap(),
        rules = settings.rules,
        period = settings.period,
    )

    fun usualRate(workplaceId: Long?): Long? = byWorkplace[workplaceId] ?: standard

    fun rateOf(shift: Shift): Long? = shift.hourlyRate ?: usualRate(shift.workplaceId)

    fun rateOf(day: DayOff): Long? = day.hourlyRate ?: usualRate(day.workplaceId)

    fun rulesOf(shift: Shift): PayRules = shift.payRules ?: rules

    /** Null if there is no rate. */
    fun payOf(day: DayOff): Long? = rateOf(day)?.let { Money.pay(it, day.paid, currency) }

    /** Hours times rate. Null if there is no rate, or the shift has no known end. */
    fun basePayOf(shift: Shift, now: Instant): Long? {
        val rate = rateOf(shift) ?: return null
        val worked = shift.duration(now) ?: return null
        return Money.pay(rate, worked, currency)
    }

    /** What [rules] add at [rate]. Each line is rounded, so that a total matches the lines above it. */
    fun automaticExtras(
        rules: PayRules,
        rate: Long,
        start: Instant,
        end: Instant,
        worked: Duration,
        zone: ZoneId,
    ): List<AutomaticExtra> = rules.coveredTime(start, end, worked, zone).mapNotNull { (reason, time) ->
        val percent = rules.percentOf(reason) ?: return@mapNotNull null
        AutomaticExtra(reason, time, percent, Money.percentOf(Money.pay(rate, time, currency), percent, currency))
    }

    fun automaticExtrasOf(shift: Shift, now: Instant): List<AutomaticExtra> {
        val worked = shift.duration(now) ?: return emptyList()
        val rate = rateOf(shift) ?: return emptyList()
        return automaticExtras(rulesOf(shift), rate, shift.start.at, shift.end?.at ?: now, worked, shift.zone)
    }

    /** All extra pay of a shift. Null if it has none, or if it cannot be worked out. */
    fun extraOf(shift: Shift, now: Instant): Long? = listOfNotNull(
        enteredExtraOf(shift, now),
        automaticExtrasOf(shift, now).takeIf { it.isNotEmpty() }?.sumOf { it.amount },
    ).takeIf { it.isNotEmpty() }?.sum()

    /** The extra pay typed in for this shift alone. */
    private fun enteredExtraOf(shift: Shift, now: Instant): Long? {
        if (shift.duration(now) == null) return null
        return shift.extraAmount?.let { Money.rounded(it, currency) } ?: shift.extraPercent?.let { percent ->
            basePayOf(shift, now)?.let { Money.percentOf(it, percent, currency) }
        }
    }

    /** Everything earned with a shift. Null if nothing is known about its pay. */
    fun payOf(shift: Shift, now: Instant): Long? =
        listOfNotNull(basePayOf(shift, now), extraOf(shift, now)).takeIf { it.isNotEmpty() }?.sum()

    /** Null if none of the shifts has a rate. Nothing earned must not look like an unknown rate. */
    fun total(shifts: List<Shift>, now: Instant): Long? =
        shifts.mapNotNull { payOf(it, now) }.takeIf { it.isNotEmpty() }?.sum()

    /** The same for days off. */
    fun total(daysOff: List<DayOff>): Long? =
        daysOff.mapNotNull(::payOf).takeIf { it.isNotEmpty() }?.sum()

    fun total(shifts: List<Shift>, daysOff: List<DayOff>, now: Instant): Long? =
        listOfNotNull(total(shifts, now), total(daysOff)).takeIf { it.isNotEmpty() }?.sum()

    fun totalExtra(shifts: List<Shift>, now: Instant): Long =
        shifts.sumOf { extraOf(it, now) ?: 0 }
}
