package com.shifttracker.app.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.export.dayOffLabel
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.DayOffKind
import com.shifttracker.app.pay.DayOffPlan
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.ConfirmDialog
import com.shifttracker.app.ui.common.DateField
import com.shifttracker.app.ui.common.DropdownField
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.OptionDialog
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.guardedBack
import com.shifttracker.app.ui.common.jsonSaver
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.LocalDate

@Serializable
private data class DayOffForm(
    val fromDay: Long,
    val toDay: Long,
    val kind: DayOffKind = DayOffKind.VACATION,
    /** Null as long as the usual hours of the day apply. */
    val minutes: Int? = null,
    val workplaceId: Long? = null,
    /** Until then, the workplace of the shift on that day applies. */
    val isWorkplaceChosen: Boolean = false,
) {
    val from: LocalDate get() = LocalDate.ofEpochDay(fromDay)
    val to: LocalDate get() = LocalDate.ofEpochDay(toDay)
}

class DayOffEditorViewModel(private val app: AppContainer) : ViewModel() {
    val workplaces = app.workplaces.all
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val rates = app.pay.rates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun load(id: Long): DayOff? = app.daysOff.get(id)

    suspend fun together(day: DayOff): List<DayOff> = app.daysOff.together(day)

    suspend fun plan(from: LocalDate, to: LocalDate): DayOffPlan = app.daysOff.plan(from, to)

    fun add(days: List<LocalDate>, kind: DayOffKind, paidMinutes: Int, workplaceId: Long?) {
        app.scope.launch { app.daysOff.add(days, kind, paidMinutes, workplaceId) }
    }

    fun update(day: DayOff) {
        app.scope.launch { app.daysOff.update(day) }
    }

    fun delete(days: List<DayOff>) {
        app.scope.launch { app.daysOff.delete(days) }
    }
}

private const val USUAL_MINUTES = 8 * 60
private val HOUR_CHOICES = (0..24).map { it * 30 }

/** Vacation, sick leave or a public holiday: one day or many at once. With an [id], a saved day. */
@Composable
fun DayOffEditorScreen(
    id: Long?,
    day: LocalDate?,
    onClose: () -> Unit,
    viewModel: DayOffEditorViewModel = appViewModel(::DayOffEditorViewModel),
) {
    val formats = LocalFormats.current
    val workplaces by viewModel.workplaces.collectAsStateWithLifecycle()
    val rates by viewModel.rates.collectAsStateWithLifecycle()
    var saved by remember { mutableStateOf<DayOff?>(null) }
    var together by remember { mutableStateOf(emptyList<DayOff>()) }
    var original by rememberSaveable(stateSaver = jsonSaver()) {
        mutableStateOf(
            if (id != null) null
            else (day ?: LocalDate.now()).toEpochDay().let { DayOffForm(it, it) },
        )
    }
    var edited by rememberSaveable(stateSaver = jsonSaver()) { mutableStateOf<DayOffForm?>(original) }
    LaunchedEffect(id) {
        if (id == null) return@LaunchedEffect
        val loaded = viewModel.load(id) ?: return@LaunchedEffect onClose()
        saved = loaded
        together = viewModel.together(loaded)
        if (original != null) return@LaunchedEffect
        val date = loaded.date.toEpochDay()
        original = DayOffForm(date, date, loaded.kind, loaded.paidMinutes, loaded.workplaceId, true)
        edited = original
    }

    val form = edited
    var plan by remember { mutableStateOf<DayOffPlan?>(null) }
    LaunchedEffect(form?.fromDay, form?.toDay) {
        if (form != null) plan = viewModel.plan(form.from, form.to)
    }

    val places = workplaces.orEmpty()
    val workplaceId = when {
        form?.isWorkplaceChosen == true -> form.workplaceId
        else -> plan?.usualWorkplaceId ?: places.singleOrNull()?.id
    }
    val minutes = form?.minutes ?: plan?.usualMinutes ?: USUAL_MINUTES
    val back = guardedBack(edited != original, onClose)
    var askDelete by rememberSaveable { mutableStateOf(false) }
    val isReady = plan != null && workplaces != null && (id == null || saved != null)

    ColumnPage(
        title = stringResource(if (id == null) R.string.add_day_off else R.string.edit_day_off),
        onBack = back,
        actions = {
            if (id != null) {
                IconButton({ askDelete = true }, enabled = saved != null) {
                    Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.delete_day_off))
                }
            }
            TextButton(
                enabled = isReady,
                onClick = {
                    val chosen = form ?: return@TextButton
                    val old = saved
                    if (old == null) {
                        viewModel.add(plan?.days.orEmpty(), chosen.kind, minutes, workplaceId)
                    } else {
                        viewModel.update(
                            old.copy(
                                date = chosen.from,
                                kind = chosen.kind,
                                paidMinutes = minutes,
                                workplaceId = workplaceId,
                            ),
                        )
                    }
                    onClose()
                },
            ) { Text(stringResource(R.string.save)) }
        },
    ) {
        if (form == null || !isReady) return@ColumnPage
        PlainCard {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DayOffKind.entries.forEach { kind ->
                    FilterChip(
                        selected = form.kind == kind,
                        onClick = { edited = form.copy(kind = kind) },
                        label = { Text(stringResource(dayOffLabel(kind))) },
                    )
                }
            }
            if (id != null) {
                DateField(stringResource(R.string.report_date), form.from, {
                    edited = form.copy(fromDay = it.toEpochDay(), toDay = it.toEpochDay())
                }, Modifier.fillMaxWidth())
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DateField(stringResource(R.string.off_first_day), form.from, {
                        val first = it.toEpochDay()
                        // A single day stays one. Of several, the last one stays unless it is too early.
                        val last = if (form.fromDay == form.toDay) first else maxOf(first, form.toDay)
                        edited = form.copy(fromDay = first, toDay = last)
                    }, Modifier.weight(1f))
                    DateField(stringResource(R.string.off_last_day), form.to, {
                        val last = it.toEpochDay()
                        edited = form.copy(fromDay = minOf(form.fromDay, last), toDay = last)
                    }, Modifier.weight(1f))
                }
            }
        }
        PlainCard {
            val unpaid = stringResource(R.string.off_unpaid)
            DropdownField(
                label = stringResource(R.string.off_paid_hours),
                options = (HOUR_CHOICES + minutes).distinct().sorted(),
                selected = minutes,
                text = { if (it == 0) unpaid else formats.duration(Duration.ofMinutes(it.toLong())) },
                onSelect = { edited = form.copy(minutes = it) },
                modifier = Modifier.fillMaxWidth(),
            )
            if (places.size > 1) {
                val none = stringResource(R.string.no_workplace)
                DropdownField(
                    label = stringResource(R.string.workplace),
                    options = places.map { it.id } + null,
                    selected = workplaceId,
                    text = { chosen -> places.firstOrNull { it.id == chosen }?.name ?: none },
                    onSelect = { edited = form.copy(workplaceId = it, isWorkplaceChosen = true) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val days = plan?.days.orEmpty()
            val example = DayOff(
                date = form.from, kind = form.kind, paidMinutes = minutes, workplaceId = workplaceId,
                workplaceName = null,
                hourlyRate = saved?.takeIf { it.workplaceId == workplaceId }?.hourlyRate,
            )
            val pay = rates?.let { it.total(days.map { date -> example.copy(date = date) }) }
            Text(
                listOfNotNull(
                    pluralStringResource(R.plurals.days_off_count, days.size, days.size),
                    formats.duration(example.paid.multipliedBy(days.size.toLong())).takeIf { minutes > 0 },
                    rates?.let { now -> pay?.takeIf { minutes > 0 }?.let { formats.money(it, now.currency) } },
                ).joinToString(" · "),
                style = MaterialTheme.typography.titleMedium,
            )
            if (form.toDay > form.fromDay) Hint(stringResource(R.string.off_counted))
        }
        val removed = plan?.shiftsToRemove.orEmpty().size
        if (removed > 0) {
            Text(
                pluralStringResource(R.plurals.off_removes_shifts, removed, removed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        val worked = plan?.workedDays ?: 0
        if (worked > 0 && minutes > 0) {
            Text(
                pluralStringResource(R.plurals.off_also_worked, worked, worked),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Hint(stringResource(R.string.off_hint))
    }

    val shown = saved
    if (askDelete && shown != null) {
        if (together.size > 1) {
            OptionDialog(
                title = stringResource(R.string.delete_day_off_title),
                text = stringResource(R.string.delete_day_off_text),
                options = listOf(
                    stringResource(R.string.delete_this_day, formats.day(shown.date)) to {
                        viewModel.delete(listOf(shown))
                        onClose()
                    },
                    pluralStringResource(R.plurals.delete_all_days, together.size, together.size) to {
                        viewModel.delete(together)
                        onClose()
                    },
                ),
                onDismiss = { askDelete = false },
            )
        } else {
            ConfirmDialog(
                title = stringResource(R.string.delete_day_off_title),
                text = stringResource(R.string.delete_day_off_text),
                confirmLabel = stringResource(R.string.delete),
                onConfirm = {
                    viewModel.delete(listOf(shown))
                    onClose()
                },
                onDismiss = { askDelete = false },
            )
        }
    }
}

@Composable
private fun Hint(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)
