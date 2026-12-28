package com.shifttracker.app.domain

import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.Workplace
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.time.Duration
import java.time.Instant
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

    private val RATE = Regex("""[0-9]{1,9}([.,][0-9]{1,3})?""")
}

/** The user's standard rate and currency. */
data class PaySettings(val hourlyRate: Long?, val currency: Currency)

/** Finds out what each shift pays. A shift's own rate wins, then its workplace's, then the standard. */
data class PayRates(
    val currency: Currency,
    val standard: Long?,
    val byWorkplace: Map<Long, Long>,
) {
    constructor(settings: PaySettings, workplaces: List<Workplace>) : this(
        currency = settings.currency,
        standard = settings.hourlyRate,
        byWorkplace = workplaces.mapNotNull { place -> place.hourlyRate?.let { place.id to it } }
            .toMap(),
    )

    fun usualRate(workplaceId: Long?): Long? = byWorkplace[workplaceId] ?: standard

    fun rateOf(shift: Shift): Long? = shift.hourlyRate ?: usualRate(shift.workplaceId)

    /** Null if there is no rate, or the shift has no known end. */
    fun payOf(shift: Shift, now: Instant): Long? {
        val rate = rateOf(shift) ?: return null
        val worked = shift.duration(now) ?: return null
        return Money.pay(rate, worked, currency)
    }

    /** Null if none of the shifts has a rate. Nothing earned must not look like an unknown rate. */
    fun total(shifts: List<Shift>, now: Instant): Long? =
        shifts.mapNotNull { payOf(it, now) }.takeIf { it.isNotEmpty() }?.sum()
}
