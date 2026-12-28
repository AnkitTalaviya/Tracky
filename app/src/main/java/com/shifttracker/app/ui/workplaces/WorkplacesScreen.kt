package com.shifttracker.app.ui.workplaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.model.Presence
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.tracking.TrackingStatus
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.EmptyState
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.cardContainer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class WorkplacesState(val workplaces: List<Workplace>, val tracking: TrackingStatus)

class WorkplacesViewModel(private val app: AppContainer) : ViewModel() {
    val state = combine(app.workplaces.all, app.trackingStatus.status, ::WorkplacesState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Registering a geofence takes a moment and must finish even if the user moves on.
    fun setEnabled(id: Long, enabled: Boolean) {
        app.scope.launch { app.workplaces.setEnabled(id, enabled) }
    }
}

@Composable
fun WorkplacesScreen(
    open: (Screen) -> Unit,
    viewModel: WorkplacesViewModel = appViewModel(::WorkplacesViewModel),
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    ColumnPage(
        title = stringResource(R.string.tab_workplaces),
        spacing = 8,
        actions = {
            IconButton({ open(Screen.WorkplaceEditor()) }) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_workplace))
            }
        },
    ) {
        val state = current ?: return@ColumnPage
        if (state.workplaces.isEmpty()) {
            EmptyState(
                icon = R.drawable.ic_location_on,
                title = stringResource(R.string.no_workplaces),
                text = stringResource(R.string.no_workplaces_text),
                action = CardAction(stringResource(R.string.add_workplace)) {
                    open(Screen.WorkplaceEditor())
                },
            )
        }
        state.workplaces.forEach { workplace ->
            WorkplaceCard(
                workplace,
                state.tracking,
                onClick = { open(Screen.WorkplaceEditor(workplace.id)) },
                onEnabledChange = { viewModel.setEnabled(workplace.id, it) },
            )
        }
    }
}

@Composable
private fun WorkplaceCard(
    workplace: Workplace,
    tracking: TrackingStatus,
    onClick: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
) {
    val isWatched = workplace.enabled && workplace.id in tracking.watched
    val scheme = MaterialTheme.colorScheme
    val (icon, color, status) = when {
        !workplace.enabled ->
            Triple(R.drawable.ic_location_off, scheme.onSurfaceVariant, R.string.place_not_watched)

        !tracking.enabled ->
            Triple(R.drawable.ic_location_off, scheme.onSurfaceVariant, R.string.place_tracking_off)

        isWatched && tracking.presence[workplace.id] == Presence.INSIDE ->
            Triple(R.drawable.ic_check_circle, scheme.primary, R.string.place_watched_here)

        isWatched -> Triple(R.drawable.ic_check_circle, scheme.primary, R.string.place_watched)
        else -> Triple(R.drawable.ic_warning, scheme.tertiary, R.string.place_blocked)
    }
    Surface(onClick, shape = MaterialTheme.shapes.large, color = scheme.cardContainer) {
        Row(
            Modifier.padding(16.dp),
            Arrangement.spacedBy(16.dp),
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(workplace.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.radius_meters, workplace.radiusMeters),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
                Row(Modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Icon(painterResource(icon), contentDescription = null, tint = color)
                    Text(stringResource(status), style = MaterialTheme.typography.bodyMedium)
                }
            }
            val label = stringResource(R.string.watch_place, workplace.name)
            Switch(
                workplace.enabled,
                onEnabledChange,
                Modifier.semantics { contentDescription = label },
            )
        }
    }
}
