package com.shifttracker.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.shifttracker.app.domain.PaySettings
import com.shifttracker.app.model.ArrivalAction
import com.shifttracker.app.model.DepartureAction
import com.shifttracker.app.model.TrackingBlocker
import com.shifttracker.app.model.TrackingSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.util.Currency
import java.util.Locale

/** Bookkeeping about the geofences registered with Google Play services. */
data class RegistrationInfo(
    /** Identifies the boot and app version the geofences were registered under. */
    val epoch: String? = null,
    val registeredAt: Instant? = null,
    /** Play services error code of the last failed attempt, or null if it went well. */
    val errorCode: Int? = null,
    /** The interruption the user has already been told about. */
    val announcedBlocker: TrackingBlocker? = null,
)

private val Context.preferences: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class SettingsStore(private val store: DataStore<Preferences>) {

    constructor(context: Context) : this(context.applicationContext.preferences)

    val settings: Flow<TrackingSettings> = store.data.map(::readSettings).distinctUntilChanged()

    /** Until the user picks a currency, it is the one of the phone's region. */
    val pay: Flow<PaySettings> = store.data.map(::readPay).distinctUntilChanged()

    val registration: Flow<RegistrationInfo> =
        store.data.map(::readRegistration).distinctUntilChanged()

    suspend fun currentSettings(): TrackingSettings = settings.first()

    suspend fun currentRegistration(): RegistrationInfo = registration.first()

    suspend fun setAutomaticTracking(enabled: Boolean) {
        store.edit { it[AUTOMATIC_TRACKING] = enabled }
    }

    suspend fun setArrivalAction(action: ArrivalAction) {
        store.edit { it[ARRIVAL_ACTION] = action.name }
    }

    suspend fun setDepartureAction(action: DepartureAction) {
        store.edit { it[DEPARTURE_ACTION] = action.name }
    }

    suspend fun setGraceMinutes(minutes: Int) {
        store.edit { it[GRACE_MINUTES] = minutes }
    }

    suspend fun setStayMinutes(minutes: Int) {
        store.edit { it[STAY_MINUTES] = minutes }
    }

    suspend fun setRoundingMinutes(minutes: Int) {
        store.edit { it[ROUNDING_MINUTES] = minutes }
    }

    suspend fun setHourlyRate(rate: Long?) {
        store.edit { it.putOrRemove(HOURLY_RATE, rate) }
    }

    suspend fun setCurrency(currency: Currency) {
        store.edit { it[CURRENCY] = currency.currencyCode }
    }

    suspend fun updateRegistration(change: (RegistrationInfo) -> RegistrationInfo) {
        store.edit { preferences ->
            val updated = change(readRegistration(preferences))
            preferences.putOrRemove(REGISTRATION_EPOCH, updated.epoch)
            preferences.putOrRemove(REGISTERED_AT, updated.registeredAt?.toEpochMilli())
            preferences.putOrRemove(REGISTRATION_ERROR, updated.errorCode)
            preferences.putOrRemove(ANNOUNCED_BLOCKER, updated.announcedBlocker?.name)
        }
    }

    suspend fun clear() {
        store.edit { it.clear() }
    }

    private fun readSettings(preferences: Preferences): TrackingSettings {
        val defaults = TrackingSettings()
        return TrackingSettings(
            automaticTracking = preferences[AUTOMATIC_TRACKING] ?: defaults.automaticTracking,
            arrivalAction = enumOrNull<ArrivalAction>(preferences[ARRIVAL_ACTION])
                ?: defaults.arrivalAction,
            departureAction = enumOrNull<DepartureAction>(preferences[DEPARTURE_ACTION])
                ?: defaults.departureAction,
            graceMinutes = preferences[GRACE_MINUTES] ?: defaults.graceMinutes,
            stayMinutes = preferences[STAY_MINUTES] ?: defaults.stayMinutes,
            roundingMinutes = preferences[ROUNDING_MINUTES] ?: defaults.roundingMinutes,
        )
    }

    private fun readPay(preferences: Preferences) = PaySettings(
        hourlyRate = preferences[HOURLY_RATE],
        currency = currencyOrNull { Currency.getInstance(preferences[CURRENCY]) }
            ?: currencyOrNull { Currency.getInstance(Locale.getDefault()) }
            ?: Currency.getInstance("USD"),
    )

    /** Java throws for unknown codes and for languages set without a region. */
    private fun currencyOrNull(find: () -> Currency?): Currency? = try {
        find()
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: NullPointerException) {
        null
    }

    private fun readRegistration(preferences: Preferences) = RegistrationInfo(
        epoch = preferences[REGISTRATION_EPOCH],
        registeredAt = preferences[REGISTERED_AT]?.let(Instant::ofEpochMilli),
        errorCode = preferences[REGISTRATION_ERROR],
        announcedBlocker = enumOrNull<TrackingBlocker>(preferences[ANNOUNCED_BLOCKER]),
    )

    private companion object {
        val AUTOMATIC_TRACKING = booleanPreferencesKey("automatic_tracking")
        val ARRIVAL_ACTION = stringPreferencesKey("arrival_action")
        val DEPARTURE_ACTION = stringPreferencesKey("departure_action")
        val GRACE_MINUTES = intPreferencesKey("grace_minutes")
        val STAY_MINUTES = intPreferencesKey("stay_minutes")
        val ROUNDING_MINUTES = intPreferencesKey("rounding_minutes")
        val HOURLY_RATE = longPreferencesKey("hourly_rate")
        val CURRENCY = stringPreferencesKey("currency")
        val REGISTRATION_EPOCH = stringPreferencesKey("registration_epoch")
        val REGISTERED_AT = longPreferencesKey("registered_at")
        val REGISTRATION_ERROR = intPreferencesKey("registration_error")
        val ANNOUNCED_BLOCKER = stringPreferencesKey("announced_blocker")
    }
}

/** Null for a missing or unknown name, so a value written by a newer version falls back to the default. */
private inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? =
    enumValues<T>().firstOrNull { it.name == name }

private fun <T> androidx.datastore.preferences.core.MutablePreferences.putOrRemove(
    key: Preferences.Key<T>,
    value: T?,
) {
    if (value == null) remove(key) else set(key, value)
}
