package com.shifttracker.app.pay

import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.domain.PayRates
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.util.Currency

/** The hourly rates in force. Rates of single workplaces are saved with the workplace. */
class PayRepository(private val database: AppDatabase, private val settings: SettingsStore) {

    val rates: Flow<PayRates> =
        combine(settings.pay, database.workplaces().observeAll(), ::PayRates)

    suspend fun currentRates(): PayRates = rates.first()

    /** @param keepEarlierPay recorded shifts go on being paid at the rate that applied until now. */
    suspend fun setStandardRate(rate: Long?, keepEarlierPay: Boolean) {
        val old = settings.pay.first().hourlyRate
        if (old != null && old != rate && keepEarlierPay) database.shifts().keepStandardRate(old)
        settings.setHourlyRate(rate)
    }

    suspend fun setCurrency(currency: Currency) = settings.setCurrency(currency)
}
