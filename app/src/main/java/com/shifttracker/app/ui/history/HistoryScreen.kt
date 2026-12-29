package com.shifttracker.app.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.domain.ReviewReason
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.export.Period
import com.shifttracker.app.export.reviewLabel
import com.shifttracker.app.model.Shift
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.common.EmptyState
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.MaxContentWidth
import com.shifttracker.app.ui.common.Page
import com.shifttracker.app.ui.common.PageMargin
import com.shifttracker.app.ui.common.PlaceFilter
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.rememberNow
import com.shifttracker.app.ui.theme.figures
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate

data class HistoryState(val shifts: List<Shift>, val rates: PayRates)

class HistoryViewModel(app: AppContainer) : ViewModel() {
    val state = combine(app.database.shifts().observeAll(), app.pay.rates, ::HistoryState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

private enum class Span { WEEK, MONTH, ALL }

@Composable
fun HistoryScreen(
    open: (Screen) -> Unit,
    viewModel: HistoryViewModel = appViewModel(::HistoryViewModel),
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    val now by rememberNow()
    val firstDayOfWeek = LocalFormats.current.firstDayOfWeek
    var onlyDoubtful by rememberSaveable { mutableStateOf(false) }
    /** The place to show, or null for all. See [ShiftHistory.placeKey]. */
    var chosenPlace by rememberSaveable { mutableStateOf<String?>(null) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var span by rememberSaveable { mutableStateOf(Span.MONTH) }
    /** How many weeks or months to go back from the current one. */
    var stepsBack by rememberSaveable { mutableLongStateOf(0) }

    val today = LocalDate.now()
    val period = when (span) {
        Span.WEEK -> Period.week(today.minusWeeks(stepsBack), firstDayOfWeek)
        // From the first of the month, because "a month before the 31st" can skip a month.
        Span.MONTH -> Period.month(today.withDayOfMonth(1).minusMonths(stepsBack))
        Span.ALL -> Period.ALL
    }

    Page(
        title = stringResource(R.string.tab_history),
        actions = {
            if (current?.shifts?.isNotEmpty() == true) {
                IconButton(
                    {
                        open(
                            Screen.Export(
                                period.from?.toEpochDay(),
                                period.to?.toEpochDay(),
                                chosenPlace,
                            ),
                        )
                    },
                ) {
                    Icon(painterResource(R.drawable.ic_share), stringResource(R.string.export_title))
                }
            }
            // Not a floating button: it would cover the figures of the list.
            IconButton({ open(Screen.ShiftEditor()) }) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_shift))
            }
        },
    ) { padding ->
        val state = current ?: return@Page
        val shifts = state.shifts
        val reasons = remember(shifts, now) { ShiftHistory.reviewReasons(shifts, now) }
        // Once the last doubtful shift is fixed, the filter would leave an empty page behind.
        val filtering = onlyDoubtful && reasons.isNotEmpty()
        val places = remember(shifts) { ShiftHistory.placesOf(shifts) }
        // The last shift at the chosen place may have been deleted.
        val place = chosenPlace?.takeIf { key -> places.any { it.key == key } }
        val visible = remember(shifts, reasons, filtering, period, place) {
            shifts.filter {
                if (filtering) {
                    it.id in reasons
                } else {
                    ShiftHistory.dayOf(it) in period &&
                        (place == null || ShiftHistory.placeKey(it) == place)
                }
            }
        }
        // With a single workplace, repeating its name on every row would only be noise.
        val isTable = !filtering && (place != null || places.size == 1)
        val showsPay = state.rates.total(visible, now) != null
        val weeks = remember(visible, now, firstDayOfWeek, newestFirst) {
            ShiftHistory.byWeek(visible, firstDayOfWeek, now, newestFirst)
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(PageMargin, 8.dp, PageMargin, 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (shifts.isEmpty()) {
                    item {
                        EmptyState(
                            icon = R.drawable.ic_history,
                            title = stringResource(R.string.no_shifts),
                            text = stringResource(R.string.no_shifts_text),
                        )
                    }
                    return@LazyColumn
                }
                item(key = "top") {
                    Column(
                        Modifier
                            .widthIn(max = MaxContentWidth)
                            .fillMaxWidth(),
                        Arrangement.spacedBy(12.dp),
                    ) {
                        if (reasons.isNotEmpty()) {
                            DoubtfulFilter(filtering, reasons.size) { onlyDoubtful = !filtering }
                        }
                        if (!filtering) {
                            SpanChoice(span) {
                                span = it
                                stepsBack = 0
                            }
                            if (span != Span.ALL) {
                                PeriodSwitch(span, period, stepsBack) { stepsBack = it }
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!filtering && places.size > 1) {
                                PlaceFilter(places, place, { chosenPlace = it })
                            }
                            // The table is sorted by its heading.
                            if (!isTable) SortChip(newestFirst) { newestFirst = !newestFirst }
                        }
                        if (visible.isNotEmpty() && !isTable) Summary(visible, state.rates, now)
                    }
                }
                if (visible.isEmpty()) {
                    item(key = "none") {
                        Text(
                            stringResource(R.string.no_shifts_in_period),
                            Modifier.padding(vertical = 32.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                    return@LazyColumn
                }
                if (isTable) {
                    val rows = weeks.flatMap { it.days }.flatMap { it.shifts }
                    stickyHeader(key = "header") {
                        PlaceTableHeader(showsPay, newestFirst) { newestFirst = !newestFirst }
                    }
                    itemsIndexed(rows, key = { _, shift -> shift.id }) { index, shift ->
                        PlaceTableRow(
                            shift = shift,
                            rates = state.rates,
                            showsPay = showsPay,
                            reasons = reasons[shift.id].orEmpty(),
                            now = now,
                            isShaded = index % 2 == 1,
                            isLast = index == rows.lastIndex,
                        ) { open(Screen.ShiftEditor(shift.id)) }
                    }
                } else weeks.forEach { week ->
                    item(key = "week-${week.firstDay}") { WeekRow(week, state.rates, now) }
                    val rows = week.days.flatMap { it.shifts }
                    items(rows, key = { it.id }) { shift ->
                        ShiftRow(
                            shift = shift,
                            rates = state.rates,
                            reasons = reasons[shift.id].orEmpty(),
                            now = now,
                            isLast = shift == rows.last(),
                        ) { open(Screen.ShiftEditor(shift.id)) }
                    }
                }
                if (showsPay) {
                    item(key = "note") {
                        Text(
                            stringResource(R.string.pay_note),
                            Modifier
                                .widthIn(max = MaxContentWidth)
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (isTable && visible.isNotEmpty()) PlaceTableTotal(visible, state.rates, now)
        }
    }
}

@Composable
private fun DoubtfulFilter(filtering: Boolean, count: Int, onClick: () -> Unit) = FilterChip(
    selected = filtering,
    onClick = onClick,
    label = { Text(pluralStringResource(R.plurals.shifts_to_check, count, count)) },
    leadingIcon = {
        Icon(
            painterResource(R.drawable.ic_warning),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
        )
    },
)

/** Says which order is in use. A tap turns it around. */
@Composable
private fun SortChip(newestFirst: Boolean, onClick: () -> Unit) = FilterChip(
    selected = false,
    onClick = onClick,
    label = {
        Text(stringResource(if (newestFirst) R.string.newest_first else R.string.oldest_first))
    },
    leadingIcon = {
        Icon(
            painterResource(R.drawable.ic_arrow_back),
            contentDescription = null,
            Modifier
                .size(18.dp)
                .rotate(if (newestFirst) -90f else 90f),
        )
    },
)

@Composable
private fun SpanChoice(selected: Span, onSelect: (Span) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Span.entries.forEachIndexed { index, span ->
            SegmentedButton(
                selected = span == selected,
                onClick = { onSelect(span) },
                shape = SegmentedButtonDefaults.itemShape(index, Span.entries.size),
                icon = {},
            ) {
                Text(
                    stringResource(
                        when (span) {
                            Span.WEEK -> R.string.span_week
                            Span.MONTH -> R.string.span_month
                            Span.ALL -> R.string.span_all
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun PeriodSwitch(span: Span, period: Period, stepsBack: Long, onChange: (Long) -> Unit) {
    val formats = LocalFormats.current
    val from = period.from ?: return
    val to = period.to ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ onChange(stepsBack + 1) }) {
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                stringResource(R.string.earlier),
                Modifier.rotate(180f),
            )
        }
        Text(
            when {
                span == Span.MONTH -> formats.month(from)
                stepsBack == 0L -> stringResource(R.string.this_week)
                else -> formats.dateRange(from, to)
            },
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        IconButton({ onChange(stepsBack - 1) }, enabled = stepsBack > 0) {
            Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.later))
        }
    }
}

@Composable
private fun Summary(shifts: List<Shift>, rates: PayRates, now: Instant) {
    val formats = LocalFormats.current
    val worked = ShiftHistory.total(shifts, now)
    PlainCard {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Figure(
                stringResource(R.string.worked),
                formats.duration(worked),
                formats.spokenDuration(worked),
            )
            rates.total(shifts, now)?.let {
                Figure(stringResource(R.string.pay), formats.money(it, rates.currency))
            }
            Figure(stringResource(R.string.report_shifts), shifts.size.toString())
        }
        val extra = rates.totalExtra(shifts, now)
        if (extra > 0) {
            Text(
                stringResource(R.string.includes_extra, formats.money(extra, rates.currency)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Figure(label: String, value: String, spoken: String = value) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            Modifier.semantics { contentDescription = spoken },
            style = MaterialTheme.typography.figures,
        )
    }
}

@Composable
fun reviewText(reason: ReviewReason): String = stringResource(reviewLabel(reason))
