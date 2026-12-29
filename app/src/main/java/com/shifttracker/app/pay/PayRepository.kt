package com.shifttracker.app.pay

import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.domain.PayPeriod
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.domain.PayRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.Currency

/** The hourly rates in force. Rates of single workplaces are saved with the workplace. */
class PayRepository(private val database: AppDatabase, private val settings: SettingsStore) {

    val rates: Flow<PayRates> =
        combine(settings.pay, database.workplaces().observeAll(), ::PayRates)

    suspend fun currentRates(): PayRates = rates.first()

    /** @param keepEarlierPay recorded shifts go on being paid at the rate that applied until now. */
    suspend fun setStandardRate(rate: Long?, keepEarlierPay: Boolean) {
        val old = settings.pay.first().hourlyRate
        if (old != null && old != rate && keepEarlierPay) {
            database.shifts().keepStandardRate(old)
            database.daysOff().keepStandardRate(old, LocalDate.now())
        }
        settings.setHourlyRate(rate)
    }

    /** @param keepEarlierPay the rules until now go on applying to the shifts recorded so far. */
    suspend fun setRules(rules: PayRules, keepEarlierPay: Boolean) {
        val old = settings.pay.first().rules
        if (old != rules && keepEarlierPay) database.shifts().keepRules(old)
        settings.setPayRules(rules)
    }

    suspend fun setPeriod(period: PayPeriod) = settings.setPayPeriod(period)

    suspend fun setCurrency(currency: Currency) = settings.setCurrency(currency)
}
