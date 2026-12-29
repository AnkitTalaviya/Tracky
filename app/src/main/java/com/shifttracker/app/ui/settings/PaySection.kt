package com.shifttracker.app.ui.settings

import com.shifttracker.app.export.extraReasonLabel
import com.shifttracker.app.domain.ExtraReason
import com.shifttracker.app.domain.PayPeriod
import com.shifttracker.app.domain.PayRules
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.export.ExportFormat
import com.shifttracker.app.export.Period
import com.shifttracker.app.plans.DriveBackup
import com.shifttracker.app.plans.DriveResult
import com.shifttracker.app.plans.ImportPreview
import com.shifttracker.app.plans.PlanContents
import com.shifttracker.app.plans.PlanFileException
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.common.ChoiceDialog
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.RateField
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.SectionTitle
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.isRateValid
import com.shifttracker.app.ui.export.ExportViewModel
import com.shifttracker.app.ui.export.rememberFileActions
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.ZoneId
import java.util.Currency

class PayViewModel(private val app: AppContainer) : ViewModel() {
    val workplaces = app.workplaces.all
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val backup = app.settings.backup
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val driveFile = app.settings.driveFile
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun startDrive(file: Uri): DriveResult =
        app.scope.async { app.driveBackup.start(file) }.await()

    suspend fun stopDrive() = app.scope.async { app.driveBackup.stop() }.await()

    val rates = app.pay.rates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setRate(rate: Long?, keepEarlierPay: Boolean) {
        app.scope.launch { app.pay.setStandardRate(rate, keepEarlierPay) }
    }

    fun setRules(rules: PayRules, keepEarlierPay: Boolean) {
        app.scope.launch { app.pay.setRules(rules, keepEarlierPay) }
    }

    fun setPeriod(period: PayPeriod) {
        app.scope.launch { app.pay.setPeriod(period) }
    }

    fun setCurrency(currency: Currency) {
        app.scope.launch { app.pay.setCurrency(currency) }
    }

    /** Throws if the file cannot be read or is not a plan. */
    suspend fun preview(file: Uri): ImportPreview = app.planTransfer.preview(file)

    suspend fun import(contents: PlanContents) =
        app.scope.async { app.planTransfer.import(contents) }.await()
}

/** In use today and common enough to choose from. The phone's own currency is always added. */
private val CURRENCIES = listOf(
    "AED", "ARS", "AUD", "BDT", "BGN", "BRL", "CAD", "CHF", "CLP", "CNY", "COP", "CZK", "DKK", "EGP",
    "EUR", "GBP", "HKD", "HUF", "IDR", "ILS", "INR", "ISK", "JPY", "KES", "KRW", "KWD", "LKR", "MAD",
    "MXN", "MYR", "NGN", "NOK", "NPR", "NZD", "PEN", "PHP", "PKR", "PLN", "QAR", "RON", "RSD", "SAR",
    "SEK", "SGD", "THB", "TRY", "TWD", "TZS", "UAH", "USD", "VND", "ZAR",
)

private enum class PayDialog { RATE, CURRENCY, PERIOD }

/** Hourly rate and currency, and moving them to another phone together with the schedule. */
@Composable
fun PaySection(
    open: (Screen) -> Unit,
    snackbar: SnackbarHostState,
    viewModel: PayViewModel = appViewModel(::PayViewModel),
    files: ExportViewModel = appViewModel(::ExportViewModel),
) {
    val rates = viewModel.rates.collectAsStateWithLifecycle().value ?: return
    val workplaces by viewModel.workplaces.collectAsStateWithLifecycle()
    val backup by viewModel.backup.collectAsStateWithLifecycle()
    val formats = LocalFormats.current
    var dialog by rememberSaveable { mutableStateOf<PayDialog?>(null) }
    val actions = rememberFileActions(files, snackbar)

    SectionTitle(stringResource(R.string.pay))
    RowGroup(
        listOf(
            GroupRow(
                title = stringResource(R.string.hourly_rate),
                detail = stringResource(R.string.hourly_rate_text),
                icon = R.drawable.ic_payments,
                value = rates.standard?.let { formats.money(it, rates.currency) }
                    ?: stringResource(R.string.not_set),
                onClick = { dialog = PayDialog.RATE },
            ),
        ) + workplaces.map { place ->
            GroupRow(
                title = place.name,
                detail = stringResource(
                    if (place.hourlyRate == null) R.string.uses_usual_rate else R.string.own_rate,
                ),
                value = rates.usualRate(place.id)?.let { formats.money(it, rates.currency) }
                    ?: stringResource(R.string.not_set),
                onClick = { open(Screen.WorkplaceEditor(place.id)) },
            )
        } + listOf(
            GroupRow(
                title = stringResource(R.string.auto_extra),
                detail = rulesText(rates.rules),
                onClick = { open(Screen.ExtraPay) },
            ),
            GroupRow(
                title = stringResource(R.string.pay_period),
                detail = payPeriodText(rates.period.kind),
                onClick = { dialog = PayDialog.PERIOD },
            ),
            GroupRow(
                title = stringResource(R.string.currency),
                detail = formats.currencyName(rates.currency),
                onClick = { dialog = PayDialog.CURRENCY },
            ),
        ),
    )
    SectionTitle(stringResource(R.string.backup))
    RowGroup(
        listOf(
            driveRow(viewModel, snackbar),
            GroupRow(
                stringResource(R.string.backup_save),
                backup?.savedAt?.let {
                    stringResource(R.string.backup_last, formats.moment(it, ZoneId.systemDefault()))
                } ?: stringResource(R.string.backup_never),
                R.drawable.ic_download,
                onClick = { actions.save(ExportFormat.BACKUP, Period.ALL, null, true) },
            ),
            GroupRow(
                stringResource(R.string.backup_restore),
                stringResource(R.string.backup_restore_text),
                R.drawable.ic_history,
                onClick = rememberImport(viewModel, snackbar),
            ),
            GroupRow(
                stringResource(R.string.plan_send),
                stringResource(R.string.plan_send_text),
                R.drawable.ic_share,
                onClick = { actions.share(ExportFormat.PLAN, Period.ALL, null, true) },
            ),
        ),
    )

    when (dialog) {
        null -> Unit
        PayDialog.PERIOD -> PayPeriodDialog(rates.period, viewModel::setPeriod) { dialog = null }
        PayDialog.RATE -> RateDialog(rates, viewModel::setRate) { dialog = null }
        PayDialog.CURRENCY -> ChoiceDialog(
            title = stringResource(R.string.currency),
            options = remember(rates.currency) {
                (CURRENCIES.map(Currency::getInstance) + rates.currency).distinct()
                    .sortedBy(formats::currencyName)
            },
            selected = rates.currency,
            label = { formats.currencyName(it) },
            onSelect = viewModel::setCurrency,
            onDismiss = { dialog = null },
        )
    }
}

/** "Night work +25%, Sunday work +50%" */
@Composable
private fun rulesText(rules: PayRules): String {
    val formats = LocalFormats.current
    return ExtraReason.entries.mapNotNull { reason ->
        rules.percentOf(reason)?.let { stringResource(extraReasonLabel(reason)) + " +" + formats.percent(it) }
    }.joinToString().ifEmpty { stringResource(R.string.auto_extra_off) }
}

/** A switch. Turning it on asks once where in Google Drive the file should be. */
@Composable
private fun driveRow(viewModel: PayViewModel, snackbar: SnackbarHostState): GroupRow {
    val file by viewModel.driveFile.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.BACKUP.mimeType),
    ) { chosen ->
        if (chosen == null) return@rememberLauncherForActivityResult
        scope.launch {
            val message = when (viewModel.startDrive(chosen)) {
                DriveResult.SAVED -> R.string.drive_started
                DriveResult.NOT_DRIVE -> R.string.drive_wrong_place
                DriveResult.HAS_OTHER_SHIFTS -> R.string.drive_other_shifts
                DriveResult.FAILED -> R.string.drive_not_started
            }
            snackbar.showSnackbar(resources.getString(message))
        }
    }
    val failed = file?.hasFailed == true
    return GroupRow(
        title = stringResource(R.string.drive_backup),
        detail = stringResource(
            when {
                failed -> R.string.drive_failed
                file != null -> R.string.drive_on
                else -> R.string.drive_off
            },
        ),
        icon = R.drawable.ic_upload,
        checked = file != null,
        isWarning = failed,
        onClick = {
            if (file == null) {
                picker.launch(DriveBackup.FILE_NAME)
            } else {
                scope.launch {
                    viewModel.stopDrive()
                    snackbar.showSnackbar(resources.getString(R.string.drive_stopped))
                }
            }
        },
    )
}

@Composable
private fun RateDialog(
    rates: PayRates,
    onSave: (Long?, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val formats = LocalFormats.current
    var text by rememberSaveable {
        mutableStateOf(rates.standard?.let(formats::editableRate).orEmpty())
    }
    var keepEarlier by rememberSaveable { mutableStateOf(true) }
    val rate = formats.parseRate(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hourly_rate)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RateField(text, { text = it }, rates.currency, stringResource(R.string.rate_none))
                if (rates.standard != null) {
                    KeepEarlierPay(keepEarlier) { keepEarlier = it }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = isRateValid(text),
                onClick = {
                    onSave(rate, keepEarlier)
                    onDismiss()
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** After a raise, earlier shifts keep their pay. After correcting a typing error, they should not. */
@Composable
fun KeepEarlierPay(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(stringResource(R.string.keep_earlier_pay), Modifier.padding(start = 12.dp))
    }
}

/** Reads the chosen file, says what it would change, and changes it only after a confirmation. */
@Composable
private fun rememberImport(viewModel: PayViewModel, snackbar: SnackbarHostState): () -> Unit {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var preview by remember { mutableStateOf<ImportPreview?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file == null) return@rememberLauncherForActivityResult
        scope.launch {
            val problem = try {
                val found = viewModel.preview(file)
                if (found.isEmpty) {
                    R.string.import_nothing
                } else {
                    preview = found
                    null
                }
            } catch (_: PlanFileException) {
                R.string.import_invalid
            } catch (_: IOException) {
                R.string.import_unreadable
            }
            problem?.let { snackbar.showSnackbar(resources.getString(it)) }
        }
    }
    preview?.let { found ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(stringResource(R.string.import_title)) },
            text = { Text(describe(found)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        preview = null
                        scope.launch {
                            viewModel.import(found.contents)
                            snackbar.showSnackbar(resources.getString(R.string.import_done))
                        }
                    },
                ) { Text(stringResource(R.string.import_confirm)) }
            },
            dismissButton = {
                TextButton({ preview = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    // File apps often report JSON files under other types, so the content decides.
    return { picker.launch(arrayOf("*/*")) }
}

@Composable
private fun describe(preview: ImportPreview): String {
    val formats = LocalFormats.current
    val pay = preview.contents.pay
    val additions = listOfNotNull(
        preview.newShifts.takeIf { it > 0 }
            ?.let { pluralStringResource(R.plurals.shift_count, it, it) },
        preview.newWorkplaces.takeIf { it > 0 }
            ?.let { pluralStringResource(R.plurals.import_workplaces, it, it) },
        preview.newSchedules.takeIf { it > 0 }
            ?.let { pluralStringResource(R.plurals.import_schedules, it, it) },
        preview.newPlanned.takeIf { it > 0 }
            ?.let { pluralStringResource(R.plurals.import_planned, it, it) },
        preview.newDaysOff.takeIf { it > 0 }
            ?.let { pluralStringResource(R.plurals.days_off_count, it, it) },
    )
    return listOfNotNull(
        if (additions.isEmpty()) {
            null
        } else {
            stringResource(R.string.import_adds, additions.joinToString("\n") { "• $it" })
        },
        if (preview.contents.hasRates) {
            stringResource(R.string.import_rates, formats.currencyName(pay.currency))
        } else {
            null
        },
        stringResource(R.string.import_keeps),
    ).joinToString("\n\n")
}
