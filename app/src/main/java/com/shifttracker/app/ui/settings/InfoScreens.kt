package com.shifttracker.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.model.EventOutcome
import com.shifttracker.app.model.LogKind
import com.shifttracker.app.model.TrackingBlocker
import com.shifttracker.app.model.TrackingLogEntry
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.EmptyState
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.MaxContentWidth
import com.shifttracker.app.ui.common.Page
import com.shifttracker.app.ui.common.PageMargin
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.blockerText
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import java.time.ZoneId

@Composable
fun HowItWorksScreen(open: (Screen) -> Unit, onClose: () -> Unit) {
    ColumnPage(stringResource(R.string.how_it_works), onBack = onClose) {
        Paragraph(R.string.info_how, R.string.info_how_text)
        Paragraph(R.string.info_late, R.string.info_late_text)
        Paragraph(R.string.info_fails, R.string.info_fails_text)
        Paragraph(R.string.info_estimates, R.string.info_estimates_text)
        Paragraph(R.string.info_privacy, R.string.info_privacy_text)
        TextButton({ open(Screen.TrackingLog) }) { Text(stringResource(R.string.tracking_log)) }
    }
}

@Composable
private fun Paragraph(title: Int, text: Int) {
    PlainCard {
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
    }
}

class TrackingLogViewModel(app: AppContainer) : ViewModel() {
    val entries = app.database.tracking().observeLog()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun TrackingLogScreen(
    onClose: () -> Unit,
    viewModel: TrackingLogViewModel = appViewModel(::TrackingLogViewModel),
) {
    val current by viewModel.entries.collectAsStateWithLifecycle()
    Page(stringResource(R.string.tracking_log), onBack = onClose) { padding ->
        val entries = current ?: return@Page
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(PageMargin),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (entries.isEmpty()) {
                item {
                    EmptyState(
                        R.drawable.ic_history,
                        stringResource(R.string.log_empty),
                        stringResource(R.string.log_empty_text),
                    )
                }
            } else {
                item {
                    Text(
                        stringResource(R.string.log_text),
                        Modifier
                            .widthIn(max = MaxContentWidth)
                            .fillMaxWidth(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(entries, key = { it.id }) { LogRow(it) }
        }
    }
}

@Composable
private fun LogRow(entry: TrackingLogEntry) {
    val formats = LocalFormats.current
    val zone = ZoneId.systemDefault()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val name = entry.workplaceName.orEmpty()
    val isEvent = entry.kind == LogKind.ARRIVED || entry.kind == LogKind.LEFT
    Column(
        Modifier
            .widthIn(max = MaxContentWidth)
            .fillMaxWidth(),
        Arrangement.spacedBy(2.dp),
    ) {
        Text(
            when (entry.kind) {
                LogKind.ARRIVED -> stringResource(R.string.log_arrived, name)
                LogKind.LEFT -> stringResource(R.string.log_left, name)
                LogKind.WATCHING_STARTED -> stringResource(R.string.log_started)
                LogKind.WATCHING_INTERRUPTED -> stringResource(R.string.log_interrupted)
            },
            style = MaterialTheme.typography.titleMedium,
        )
        val explanation = entry.outcome?.let { stringResource(outcomeText(it)) }
            ?: TrackingBlocker.entries.firstOrNull { it.name == entry.detail }
                ?.let { blockerText(it) }
        explanation?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        val day = formats.day(entry.receivedAt.atZone(zone).toLocalDate())
        Text(
            if (isEvent) {
                stringResource(
                    R.string.event_times,
                    formats.day(entry.detectedAt.atZone(zone).toLocalDate()),
                    formats.preciseTime(entry.detectedAt, zone),
                    formats.preciseTime(entry.receivedAt, zone),
                )
            } else {
                stringResource(
                    R.string.day_and_time,
                    day,
                    formats.preciseTime(entry.receivedAt, zone),
                )
            },
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
    }
}

private fun outcomeText(outcome: EventOutcome): Int = when (outcome) {
    EventOutcome.SHIFT_STARTED -> R.string.outcome_started
    EventOutcome.START_SUGGESTED -> R.string.outcome_suggested
    EventOutcome.ARRIVAL_WAITING -> R.string.outcome_waiting
    EventOutcome.ARRIVAL_HELD -> R.string.outcome_held
    EventOutcome.END_CANCELLED -> R.string.outcome_end_cancelled
    EventOutcome.SHIFT_REOPENED -> R.string.outcome_reopened
    EventOutcome.GRACE_STARTED -> R.string.outcome_grace
    EventOutcome.IGNORED_REPEATED -> R.string.outcome_repeated
    EventOutcome.IGNORED_OUT_OF_ORDER -> R.string.outcome_out_of_order
    EventOutcome.IGNORED_ALREADY_ON_SHIFT -> R.string.outcome_already_on_shift
    EventOutcome.IGNORED_ALREADY_RECORDED -> R.string.outcome_already_recorded
    EventOutcome.IGNORED_NO_ACTIVE_SHIFT -> R.string.outcome_no_shift
    EventOutcome.IGNORED_OTHER_WORKPLACE -> R.string.outcome_other_workplace
    EventOutcome.IGNORED_BEFORE_SHIFT -> R.string.outcome_before_shift
    EventOutcome.IGNORED_NOT_SEEN_HERE -> R.string.outcome_not_seen
    EventOutcome.IGNORED_TRACKING_OFF -> R.string.outcome_tracking_off
}

@Composable
fun LicencesScreen(onClose: () -> Unit) {
    val resources = LocalResources.current
    val fontLicence = remember(resources) {
        resources.openRawResource(R.raw.barlow_font_licence).bufferedReader().use { it.readText() }
    }
    ColumnPage(stringResource(R.string.licences), onBack = onClose) {
        Text(
            stringResource(R.string.licences_text),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(fontLicence, style = MaterialTheme.typography.bodySmall)
    }
}
