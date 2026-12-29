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
import com.shifttracker.app.domain.BackupInfo
import com.shifttracker.app.domain.PayPeriod
import com.shifttracker.app.domain.PayRules
import com.shifttracker.app.domain.PaySettings
import com.shifttracker.app.format.AppLanguage
import com.shifttracker.app.model.Appearance
import com.shifttracker.app.model.ArrivalAction
import com.shifttracker.app.model.DepartureAction
import com.shifttracker.app.model.TrackingBlocker
import com.shifttracker.app.model.TrackingSettings
import com.shifttracker.app.plans.DriveFile
import com.shifttracker.app.share.OwnCalendar
import com.shifttracker.app.share.Sharing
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

class SettingsStore(
    private val store: DataStore<Preferences>,
    private val phoneLocale: () -> Locale = Locale::getDefault,
) {

    constructor(context: Context) : this(
        context.applicationContext.preferences,
        // The language chosen for the app says nothing about the currency.
        phoneLocale = { AppLanguage.phoneLocale(context) },
    )

    val settings: Flow<TrackingSettings> = store.data.map(::readSettings).distinctUntilChanged()

    /** Until the user picks a currency, it is the one of the phone's region. */
    val pay: Flow<PaySettings> = store.data.map(::readPay).distinctUntilChanged()

    val appearance: Flow<Appearance> = store.data
        .map { enumOrNull<Appearance>(it[APPEARANCE]) ?: Appearance.SYSTEM }
        .distinctUntilChanged()

    /** Null while the schedule is not shared. */
    val sharing: Flow<Sharing?> = store.data.map { preferences ->
        Sharing(
            calendarId = preferences[SHARE_CALENDAR] ?: return@map null,
            calendarName = preferences[SHARE_CALENDAR_NAME].orEmpty(),
            name = preferences[SHARE_NAME] ?: return@map null,
            ownerId = preferences[SHARE_OWNER] ?: return@map null,
        )
    }.distinctUntilChanged()

    /** Null while the shifts are not shown in the user's own calendar. */
    val ownCalendar: Flow<OwnCalendar?> = store.data.map { preferences ->
        preferences[OWN_CALENDAR]?.let { OwnCalendar(it, preferences[OWN_CALENDAR_ACCOUNT].orEmpty()) }
    }.distinctUntilChanged()

    val backup: Flow<BackupInfo> = store.data.map { preferences ->
        BackupInfo(
            savedAt = preferences[BACKUP_SAVED_AT]?.let(Instant::ofEpochMilli),
            postponedAt = preferences[BACKUP_POSTPONED_AT]?.let(Instant::ofEpochMilli),
        )
    }.distinctUntilChanged()

    /** Null while backups to Google Drive are off. */
    val driveFile: Flow<DriveFile?> = store.data.map { preferences ->
        preferences[DRIVE_FILE]?.let { DriveFile(it, preferences[DRIVE_FAILED] ?: false) }
    }.distinctUntilChanged()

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

    suspend fun setPayRules(rules: PayRules) {
        store.edit { it[PAY_RULES] = rules.toText() }
    }

    suspend fun setPayPeriod(period: PayPeriod) {
        store.edit { it[PAY_PERIOD] = period.toText() }
    }

    suspend fun setCurrency(currency: Currency) {
        store.edit { it[CURRENCY] = currency.currencyCode }
    }

    suspend fun setAppearance(appearance: Appearance) {
        store.edit { it[APPEARANCE] = appearance.name }
    }

    suspend fun setSharing(sharing: Sharing?) {
        store.edit {
            it.putOrRemove(SHARE_CALENDAR, sharing?.calendarId)
            it.putOrRemove(SHARE_CALENDAR_NAME, sharing?.calendarName)
            it.putOrRemove(SHARE_NAME, sharing?.name)
            it.putOrRemove(SHARE_OWNER, sharing?.ownerId)
        }
    }

    suspend fun setOwnCalendar(calendar: OwnCalendar?) {
        store.edit {
            it.putOrRemove(OWN_CALENDAR, calendar?.calendarId)
            it.putOrRemove(OWN_CALENDAR_ACCOUNT, calendar?.account)
        }
    }

    suspend fun setBackupSaved(at: Instant) {
        store.edit { it[BACKUP_SAVED_AT] = at.toEpochMilli() }
    }

    /** Identifies what the file in Google Drive contains. */
    suspend fun driveFingerprint(): String? = store.data.first()[DRIVE_FINGERPRINT]

    /** Starts over with this file, or turns the backup off. */
    suspend fun setDriveFile(uri: String?) {
        store.edit {
            it.putOrRemove(DRIVE_FILE, uri)
            it.remove(DRIVE_FINGERPRINT)
            it.remove(DRIVE_FAILED)
        }
    }

    suspend fun setDriveFailed() {
        store.edit { it[DRIVE_FAILED] = true }
    }

    suspend fun setDriveSaved(fingerprint: String, at: Instant) {
        store.edit {
            it[DRIVE_FINGERPRINT] = fingerprint
            it[BACKUP_SAVED_AT] = at.toEpochMilli()
            it.remove(DRIVE_FAILED)
        }
    }

    suspend fun setBackupPostponed(at: Instant) {
        store.edit { it[BACKUP_POSTPONED_AT] = at.toEpochMilli() }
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
            ?: currencyOrNull { Currency.getInstance(phoneLocale()) }
            ?: Currency.getInstance("USD"),
        rules = preferences[PAY_RULES]?.let(PayRules::parse) ?: PayRules.OFF,
        period = preferences[PAY_PERIOD]?.let(PayPeriod::parse) ?: PayPeriod(),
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
        val PAY_RULES = stringPreferencesKey("pay_rules")
        val PAY_PERIOD = stringPreferencesKey("pay_period")
        val GRACE_MINUTES = intPreferencesKey("grace_minutes")
        val STAY_MINUTES = intPreferencesKey("stay_minutes")
        val ROUNDING_MINUTES = intPreferencesKey("rounding_minutes")
        val HOURLY_RATE = longPreferencesKey("hourly_rate")
        val CURRENCY = stringPreferencesKey("currency")
        val SHARE_CALENDAR = longPreferencesKey("share_calendar")
        val SHARE_CALENDAR_NAME = stringPreferencesKey("share_calendar_name")
        val SHARE_NAME = stringPreferencesKey("share_name")
        val SHARE_OWNER = stringPreferencesKey("share_owner")
        val OWN_CALENDAR = longPreferencesKey("own_calendar")
        val OWN_CALENDAR_ACCOUNT = stringPreferencesKey("own_calendar_account")
        val APPEARANCE = stringPreferencesKey("appearance")
        val BACKUP_SAVED_AT = longPreferencesKey("backup_saved_at")
        val BACKUP_POSTPONED_AT = longPreferencesKey("backup_postponed_at")
        val DRIVE_FILE = stringPreferencesKey("drive_file")
        val DRIVE_FINGERPRINT = stringPreferencesKey("drive_fingerprint")
        val DRIVE_FAILED = booleanPreferencesKey("drive_failed")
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
