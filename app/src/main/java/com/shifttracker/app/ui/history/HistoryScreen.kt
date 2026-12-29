package com.shifttracker.app.ui.history

import java.time.Duration
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.export.dayOffLabel
import com.shifttracker.app.domain.PayPeriod
import com.shifttracker.app.domain.HistoryRow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.BackHandler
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
import com.shifttracker.app.ui.common.PeriodHeader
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

data class HistoryState(
    val shifts: List<Shift>,
    val rates: PayRates,
    val daysOff: List<DayOff>,
)

class HistoryViewModel(app: AppContainer) : ViewModel() {
    val state = combine(app.database.shifts().observeAll(), app.pay.rates, app.daysOff.all, ::HistoryState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** [MONTH] stands for the pay period if the user has chosen another one than the month. */
private enum class Span { WEEK, MONTH, YEAR, ALL }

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

    /** Null while not searching. A search looks at all times and places. */
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(query != null) { query = null }

    val today = LocalDate.now()
    val payPeriod = current?.rates?.period ?: PayPeriod()
    val period = if (query != null) Period.ALL else when (span) {
        Span.WEEK -> Period.week(today.minusWeeks(stepsBack), firstDayOfWeek)
        Span.MONTH -> payPeriod.at(today, -stepsBack)
        Span.YEAR -> Period.year(today.withDayOfYear(1).minusYears(stepsBack))
        Span.ALL -> Period.ALL
    }

    Page(
        title = stringResource(R.string.tab_history),
        actions = {
            if (current?.let { it.shifts.isNotEmpty() || it.daysOff.isNotEmpty() } == true) {
                IconButton({ query = if (query == null) "" else null }) {
                    Icon(
                        painterResource(if (query == null) R.drawable.ic_search else R.drawable.ic_close),
                        stringResource(if (query == null) R.string.search else R.string.search_close),
                    )
                }
                IconButton(
                    {
                        open(
                            Screen.Export(
                                period.from?.toEpochDay(),
                                period.to?.toEpochDay(),
                                chosenPlace.takeIf { query == null },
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
        // Like shifts still to come, later days off belong in the schedule only.
        val daysOff = remember(state.daysOff, today) { state.daysOff.filter { it.date <= today } }
        val reasons = remember(shifts, now) { ShiftHistory.reviewReasons(shifts, now) }
        // Once the last doubtful shift is fixed, the filter would leave an empty page behind.
        val filtering = onlyDoubtful && reasons.isNotEmpty() && query == null
        val places = remember(shifts) { ShiftHistory.placesOf(shifts) }
        // The last shift at the chosen place may have been deleted.
        val place = chosenPlace?.takeIf { key -> places.any { it.key == key } }
        val formats = LocalFormats.current
        val resources = LocalResources.current
        fun found(text: String, day: LocalDate) = ShiftHistory.matches(
            query.orEmpty(),
            "$text ${formats.longDay(day)} ${formats.fullDate(day)} ${formats.month(day)}",
        )
        val visibleOff = remember(daysOff, filtering, period, place, query, formats) {
            daysOff.filter {
                when {
                    filtering -> false
                    query != null ->
                        found(resources.getString(dayOffLabel(it.kind)) + " " + it.workplaceName.orEmpty(), it.date)

                    else -> it.date in period && (place == null || ShiftHistory.placeKey(it) == place)
                }
            }
        }
        val visible = remember(shifts, reasons, filtering, period, place, query, formats) {
            shifts.filter {
                if (query != null) {
                    found("${it.workplaceName.orEmpty()} ${it.notes}", ShiftHistory.dayOf(it))
                } else if (filtering) {
                    it.id in reasons
                } else {
                    ShiftHistory.dayOf(it) in period &&
                        (place == null || ShiftHistory.placeKey(it) == place)
                }
            }
        }
        // With a single workplace, repeating its name on every row would only be noise.
        val isTable = !filtering && query == null && (place != null || places.size == 1)
        val showsPay = state.rates.total(visible, visibleOff, now) != null
        val weeks = remember(visible, visibleOff, now, firstDayOfWeek, newestFirst) {
            ShiftHistory.byWeek(visible, firstDayOfWeek, now, newestFirst, visibleOff)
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
                if (shifts.isEmpty() && daysOff.isEmpty()) {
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
                        query?.let { text -> SearchField(text) { query = it } }
                        if (reasons.isNotEmpty() && query == null) {
                            DoubtfulFilter(filtering, reasons.size) { onlyDoubtful = !filtering }
                        }
                        if (!filtering && query == null) {
                            SpanChoice(span, payPeriod.isCustom) {
                                span = it
                                stepsBack = 0
                            }
                            if (span != Span.ALL) {
                                PeriodSwitch(span, period, payPeriod.isCustom, stepsBack) { stepsBack = it }
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!filtering && query == null && places.size > 1) {
                                PlaceFilter(places, place, { chosenPlace = it })
                            }
                            // The table is sorted by its heading.
                            if (!isTable) SortChip(newestFirst) { newestFirst = !newestFirst }
                        }
                        if ((visible.isNotEmpty() || visibleOff.isNotEmpty()) && !isTable) {
                            Summary(visible, visibleOff, state.rates, now)
                        }
                    }
                }
                if (visible.isEmpty() && visibleOff.isEmpty()) {
                    item(key = "none") {
                        Text(
                            stringResource(
                                if (query != null) R.string.search_empty else R.string.no_shifts_in_period,
                            ),
                            Modifier.padding(vertical = 32.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                    return@LazyColumn
                }
                if (isTable) {
                    val rows = weeks.flatMap { it.days }.flatMap { it.rows }
                    stickyHeader(key = "header") {
                        PlaceTableHeader(showsPay, newestFirst) { newestFirst = !newestFirst }
                    }
                    itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                        if (row is HistoryRow.Off) {
                            PlaceTableOffRow(
                                day = row.day,
                                rates = state.rates,
                                showsPay = showsPay,
                                isShaded = index % 2 == 1,
                                isLast = index == rows.lastIndex,
                            ) { open(Screen.DayOffEditor(row.day.id)) }
                        }
                        val shift = (row as? HistoryRow.Worked)?.shift ?: return@itemsIndexed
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
                    val rows = week.days.flatMap { it.rows }
                    items(rows, key = { it.key }) { row ->
                        if (row is HistoryRow.Off) {
                            DayOffRow(row.day, state.rates, isLast = row == rows.last()) {
                                open(Screen.DayOffEditor(row.day.id))
                            }
                        }
                        val shift = (row as? HistoryRow.Worked)?.shift ?: return@items
                        ShiftRow(
                            shift = shift,
                            rates = state.rates,
                            reasons = reasons[shift.id].orEmpty(),
                            now = now,
                            isLast = row == rows.last(),
                            // Shows why the search found it.
                            showsNotes = query != null,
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
            if (isTable && (visible.isNotEmpty() || visibleOff.isNotEmpty())) {
                PlaceTableTotal(visible, visibleOff, state.rates, now)
            }
        }
    }
}

private val HistoryRow.key: String
    get() = when (this) {
        is HistoryRow.Worked -> "shift-${shift.id}"
        is HistoryRow.Off -> "off-${day.id}"
    }

@Composable
private fun SearchField(text: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.search_hint)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus),
    )
}

/** "2 days off · 16 h paid · €248.00", or null if there are none. */
@Composable
fun daysOffText(daysOff: List<DayOff>, rates: PayRates, showsPay: Boolean = true): String? {
    if (daysOff.isEmpty()) return null
    val formats = LocalFormats.current
    val paid = daysOff.fold(Duration.ZERO) { sum, day -> sum + day.paid }
    return listOfNotNull(
        pluralStringResource(R.plurals.days_off_count, daysOff.size, daysOff.size),
        if (paid.isZero) null else stringResource(R.string.off_paid, formats.duration(paid)),
        rates.total(daysOff)?.takeIf { showsPay && it > 0 }?.let { formats.money(it, rates.currency) },
    ).joinToString(" · ")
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
private fun SpanChoice(selected: Span, hasPayPeriod: Boolean, onSelect: (Span) -> Unit) {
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
                            Span.MONTH ->
                                if (hasPayPeriod) R.string.span_pay_period else R.string.span_month

                            Span.YEAR -> R.string.span_year
                            Span.ALL -> R.string.span_all
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PeriodSwitch(
    span: Span,
    period: Period,
    hasPayPeriod: Boolean,
    stepsBack: Long,
    onChange: (Long) -> Unit,
) {
    val formats = LocalFormats.current
    val from = period.from ?: return
    val to = period.to ?: return
    PeriodHeader(
        title = when {
            span == Span.YEAR -> from.year.toString()
            span == Span.MONTH && !hasPayPeriod -> formats.month(from)
            span == Span.WEEK && stepsBack == 0L -> stringResource(R.string.this_week)
            else -> formats.dateRange(from, to)
        },
        onEarlier = { onChange(stepsBack + 1) },
        onLater = if (stepsBack > 0) ({ onChange(stepsBack - 1) }) else null,
    )
}

@Composable
private fun Summary(shifts: List<Shift>, daysOff: List<DayOff>, rates: PayRates, now: Instant) {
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
            rates.total(shifts, daysOff, now)?.let {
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
        daysOffText(daysOff, rates)?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.tertiary,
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
