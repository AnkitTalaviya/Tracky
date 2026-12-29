package com.shifttracker.app.ui.export

import com.shifttracker.app.ui.history.daysOffText
import com.shifttracker.app.domain.PayPeriod
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.export.ExportFormat
import com.shifttracker.app.export.Period
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.DateField
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.PlaceFilter
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.rememberNow
import com.shifttracker.app.ui.history.HistoryState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate

class ExportViewModel(private val app: AppContainer) : ViewModel() {
    val state = combine(app.database.shifts().observeAll(), app.pay.rates, app.daysOff.all, ::HistoryState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** False if the file could not be written. */
    suspend fun save(
        format: ExportFormat,
        file: Uri,
        period: Period,
        placeKey: String?,
        includesPay: Boolean,
    ): Boolean = app.scope.async {
        try {
            app.exporter.export(format, file, period, placeKey, includesPay)
            true
        } catch (_: IOException) {
            false
        }
    }.await()

    /** Null if the file could not be written. */
    suspend fun share(
        format: ExportFormat,
        period: Period,
        placeKey: String?,
        includesPay: Boolean,
    ): Uri? = app.scope.async {
        try {
            app.exporter.fileToShare(format, period, placeKey, includesPay)
        } catch (_: IOException) {
            null
        }
    }.await()
}

private val HISTORY_FORMATS =
    listOf(ExportFormat.PDF, ExportFormat.EXCEL, ExportFormat.CSV, ExportFormat.JSON)

@Composable
fun ExportScreen(
    initial: Period,
    initialPlace: String?,
    onClose: () -> Unit,
    viewModel: ExportViewModel = appViewModel(::ExportViewModel),
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    val now by rememberNow()
    val snackbar = remember { SnackbarHostState() }
    var fromDay by rememberSaveable { mutableStateOf(initial.from?.toEpochDay()) }
    var toDay by rememberSaveable { mutableStateOf(initial.to?.toEpochDay()) }
    var chosenPlace by rememberSaveable { mutableStateOf(initialPlace) }
    // Off, so that nobody sends their pay along without meaning to.
    var includesPay by rememberSaveable { mutableStateOf(false) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.PDF) }
    val period = Period(fromDay?.let(LocalDate::ofEpochDay), toDay?.let(LocalDate::ofEpochDay))

    ColumnPage(stringResource(R.string.export_title), onBack = onClose, snackbar = snackbar) {
        val state = current ?: return@ColumnPage
        val daysOff = state.daysOff.filter { it.date <= LocalDate.now() }
        val days = state.shifts.map(ShiftHistory::dayOf) + daysOff.map { it.date }
        val places = ShiftHistory.placesOf(state.shifts)
        val place = chosenPlace?.takeIf { key -> places.any { it.key == key } }
        val chosen = state.shifts.filter {
            ShiftHistory.dayOf(it) in period &&
                (place == null || ShiftHistory.placeKey(it) == place)
        }

        val chosenOff = daysOff.filter {
            it.date in period && (place == null || ShiftHistory.placeKey(it) == place)
        }
        // A CSV file lists shifts only.
        val hasContent = chosen.isNotEmpty() || (chosenOff.isNotEmpty() && format != ExportFormat.CSV)

        PlainCard {
            Text(stringResource(R.string.export_period), style = MaterialTheme.typography.titleMedium)
            QuickPeriods(period, state.rates.period) {
                fromDay = it.from?.toEpochDay()
                toDay = it.to?.toEpochDay()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val today = LocalDate.now()
                DateField(
                    stringResource(R.string.export_from),
                    period.from ?: days.minOrNull() ?: today,
                    {
                        fromDay = it.toEpochDay()
                        if (toDay != null && it.toEpochDay() > toDay!!) toDay = it.toEpochDay()
                    },
                    Modifier.weight(1f),
                )
                DateField(
                    stringResource(R.string.export_to),
                    period.to ?: days.maxOrNull() ?: today,
                    {
                        toDay = it.toEpochDay()
                        if (fromDay != null && it.toEpochDay() < fromDay!!) fromDay = it.toEpochDay()
                    },
                    Modifier.weight(1f),
                )
            }
            if (places.size > 1) PlaceFilter(places, place, { chosenPlace = it })
            val formats = LocalFormats.current
            Text(
                listOfNotNull(
                    pluralStringResource(R.plurals.shift_count, chosen.size, chosen.size),
                    formats.duration(ShiftHistory.total(chosen, now)),
                    state.rates.total(chosen, chosenOff, now)?.takeIf { includesPay }
                        ?.let { formats.money(it, state.rates.currency) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
            )
            daysOffText(chosenOff, state.rates, showsPay = false)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
        RowGroup(
            listOf(
                GroupRow(
                    title = stringResource(R.string.include_pay),
                    detail = stringResource(R.string.include_pay_text),
                    icon = R.drawable.ic_payments,
                    checked = includesPay,
                    onClick = { includesPay = !includesPay },
                ),
            ),
        )
        FormatChoice(format) { format = it }

        val actions = rememberFileActions(viewModel, snackbar)
        Button(
            { actions.share(format, period, place, includesPay) },
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
            enabled = hasContent,
        ) {
            Icon(painterResource(R.drawable.ic_share), contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.export_send))
        }
        OutlinedButton(
            { actions.save(format, period, place, includesPay) },
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
            enabled = hasContent,
        ) {
            Icon(painterResource(R.drawable.ic_download), contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.export_save))
        }
        Text(
            stringResource(
                if (includesPay) R.string.export_privacy_pay else R.string.export_privacy,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun QuickPeriods(period: Period, payPeriod: PayPeriod, onSelect: (Period) -> Unit) {
    val firstDay = LocalFormats.current.firstDayOfWeek
    val today = LocalDate.now()
    val payPeriods = if (!payPeriod.isCustom) emptyList() else listOf(
        R.string.this_pay_period to payPeriod.at(today),
        R.string.last_pay_period to payPeriod.at(today, -1),
    )
    val choices = payPeriods + listOf(
        R.string.this_week to Period.week(today, firstDay),
        R.string.last_week to Period.week(today.minusWeeks(1), firstDay),
        R.string.this_month to Period.month(today),
        R.string.last_month to Period.month(today.withDayOfMonth(1).minusMonths(1)),
        R.string.this_year to Period.year(today),
        R.string.last_year to Period.year(today.withDayOfYear(1).minusYears(1)),
        R.string.span_all to Period.ALL,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (label, choice) ->
            FilterChip(
                selected = choice == period,
                onClick = { onSelect(choice) },
                label = { Text(stringResource(label)) },
            )
        }
    }
}

@Composable
private fun FormatChoice(selected: ExportFormat, onSelect: (ExportFormat) -> Unit) {
    PlainCard {
        Text(stringResource(R.string.export_format), style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup()) {
            HISTORY_FORMATS.forEach { format ->
                val (name, text) = when (format) {
                    ExportFormat.PDF -> R.string.format_pdf to R.string.format_pdf_text
                    ExportFormat.EXCEL -> R.string.format_excel to R.string.format_excel_text
                    ExportFormat.CSV -> R.string.format_csv to R.string.format_csv_text
                    else -> R.string.format_json to R.string.format_json_text
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .selectable(format == selected, role = Role.RadioButton) {
                            onSelect(format)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(format == selected, onClick = null)
                    Column(Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp)) {
                        Text(stringResource(name), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(text),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

class FileActions(
    val save: (ExportFormat, Period, placeKey: String?, includesPay: Boolean) -> Unit,
    val share: (ExportFormat, Period, placeKey: String?, includesPay: Boolean) -> Unit,
)

/**
 * Saves a file where the user chooses, or hands it to the share sheet. Android's file picker decides
 * where a saved file goes, so no storage permission is needed.
 */
@Composable
fun rememberFileActions(viewModel: ExportViewModel, snackbar: SnackbarHostState): FileActions {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    // The picker can outlive the app's process, so what it was opened for has to be saved.
    var format by rememberSaveable { mutableStateOf(ExportFormat.PDF) }
    var fromDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var toDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var placeKey by rememberSaveable { mutableStateOf<String?>(null) }
    var includesPay by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(CreateFile()) { file ->
        if (file == null) return@rememberLauncherForActivityResult
        val period = Period(fromDay?.let(LocalDate::ofEpochDay), toDay?.let(LocalDate::ofEpochDay))
        scope.launch {
            val saved = viewModel.save(format, file, period, placeKey, includesPay)
            snackbar.showSnackbar(
                resources.getString(if (saved) R.string.file_saved else R.string.export_failed),
            )
        }
    }
    return FileActions(
        save = { chosen, period, place, withPay ->
            format = chosen
            placeKey = place
            includesPay = withPay
            fromDay = period.from?.toEpochDay()
            toDay = period.to?.toEpochDay()
            picker.launch(chosen)
        },
        share = { chosen, period, place, withPay ->
            scope.shareFile(context, viewModel, chosen, period, place, withPay) {
                snackbar.showSnackbar(resources.getString(R.string.share_failed))
            }
        },
    )
}

/** Like Android's own contract, except that each file brings its own type. */
private class CreateFile : androidx.activity.result.contract.ActivityResultContract<ExportFormat, Uri?>() {
    override fun createIntent(context: Context, input: ExportFormat): Intent =
        ActivityResultContracts.CreateDocument(input.mimeType)
            .createIntent(context, input.fileName(LocalDate.now()))

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent.takeIf { resultCode == android.app.Activity.RESULT_OK }?.data
}

private fun CoroutineScope.shareFile(
    context: Context,
    viewModel: ExportViewModel,
    format: ExportFormat,
    period: Period,
    placeKey: String?,
    includesPay: Boolean,
    onFailure: suspend () -> Unit,
) = launch {
    val file = viewModel.share(format, period, placeKey, includesPay) ?: return@launch onFailure()
    val name = format.fileName(LocalDate.now())
    val send = Intent(Intent.ACTION_SEND)
        .setType(format.mimeType)
        .putExtra(Intent.EXTRA_STREAM, file)
        .putExtra(Intent.EXTRA_SUBJECT, name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The share sheet shows a preview only if the file is here as well.
    send.clipData = ClipData.newUri(context.contentResolver, name, file)
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (_: ActivityNotFoundException) {
        onFailure()
    }
}
