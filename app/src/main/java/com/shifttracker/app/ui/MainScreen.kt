package com.shifttracker.app.ui

import com.shifttracker.app.ui.settings.ExtraPayScreen
import com.shifttracker.app.ui.schedule.AddShiftsScreen
import com.shifttracker.app.ui.schedule.DayOffEditorScreen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.rememberNavigationSuiteScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.shifttracker.app.OpenRequest
import com.shifttracker.app.export.Period
import com.shifttracker.app.ui.export.ExportScreen
import com.shifttracker.app.ui.history.EditorTarget
import com.shifttracker.app.ui.history.HistoryScreen
import com.shifttracker.app.ui.history.ShiftEditorScreen
import com.shifttracker.app.ui.home.HomeScreen
import com.shifttracker.app.ui.schedule.ScheduleEditorScreen
import com.shifttracker.app.ui.schedule.ScheduleScreen
import com.shifttracker.app.ui.schedule.ShareScreen
import com.shifttracker.app.ui.settings.HowItWorksScreen
import com.shifttracker.app.ui.settings.LicencesScreen
import com.shifttracker.app.ui.settings.SettingsScreen
import com.shifttracker.app.ui.settings.TrackingLogScreen
import com.shifttracker.app.ui.setup.TrackingSetupScreen
import com.shifttracker.app.ui.workplaces.WorkplaceEditorScreen
import com.shifttracker.app.ui.workplaces.WorkplacesScreen
import java.time.LocalDate

@Composable
fun MainScreen(openRequest: OpenRequest?, onRequestHandled: () -> Unit) {
    val navigator = rememberNavigator()
    LaunchedEffect(openRequest) {
        if (openRequest != null) {
            navigator.handle(openRequest)
            onRequestHandled()
        }
    }

    // Editors use the whole screen, so a half-filled form is not left by accident.
    val suiteState = rememberNavigationSuiteScaffoldState()
    LaunchedEffect(navigator.isAtTabRoot) {
        if (navigator.isAtTabRoot) suiteState.show() else suiteState.hide()
    }

    NavigationSuiteScaffold(
        state = suiteState,
        navigationItems = {
            Tab.entries.forEach { tab ->
                val selected = tab == navigator.tab
                NavigationSuiteItem(
                    selected = selected,
                    onClick = { navigator.select(tab) },
                    icon = {
                        Icon(painterResource(if (selected) tab.selectedIcon else tab.icon), null)
                    },
                    label = {
                        Text(
                            stringResource(tab.label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        },
    ) {
        NavDisplay(
            entries = navigator.entries(),
            onBack = navigator::back,
        )
    }
}

@Composable
private fun Navigator.entries(): List<NavEntry<NavKey>> {
    val provider = entryProvider<NavKey> {
        entry<Screen.Home> { 
            HomeScreen(
                open = ::open,
                select = ::select,
                customTime = customTime,
                onCustomTimeHandled = { customTime = null },
            )
        }
        entry<Screen.Workplaces> { WorkplacesScreen(open = ::open) }
        entry<Screen.Schedule> { ScheduleScreen(open = ::open, select = ::select) }
        entry<Screen.History> { HistoryScreen(open = ::open) }
        entry<Screen.Settings> { SettingsScreen(open = ::open) }
        entry<Screen.WorkplaceEditor> { WorkplaceEditorScreen(it.id, onClose = ::back) }
        entry<Screen.ScheduleEditor> { ScheduleEditorScreen(it.id, onClose = ::back) }
        entry<Screen.ShiftEditor> {
            ShiftEditorScreen(it.id?.let(EditorTarget::Recorded) ?: EditorTarget.New, ::back)
        }
        entry<Screen.PlanEditor> {
            ShiftEditorScreen(
                it.id?.let(EditorTarget::Planned) ?: EditorTarget.NewPlan(
                    it.day?.let(LocalDate::ofEpochDay),
                    it.repeats,
                    it.replaces,
                ),
                ::back,
            )
        }
        entry<Screen.AddShifts> {
            AddShiftsScreen(
                day = it.day?.let(LocalDate::ofEpochDay),
                month = LocalDate.ofEpochDay(it.month),
                onRepeat = {
                    back()
                    open(Screen.PlanEditor(repeats = true))
                },
                onClose = ::back,
            )
        }
        entry<Screen.DayOffEditor> {
            DayOffEditorScreen(it.id, it.day?.let(LocalDate::ofEpochDay), onClose = ::back)
        }
        entry<Screen.ExtraPay> { ExtraPayScreen(onClose = ::back) }
        entry<Screen.ShareSchedule> { ShareScreen(onClose = ::back) }
        entry<Screen.Export> {
            val period = Period(it.fromDay?.let(LocalDate::ofEpochDay), it.toDay?.let(LocalDate::ofEpochDay))
            ExportScreen(period, it.placeKey, onClose = ::back)
        }
        entry<Screen.TrackingSetup> { TrackingSetupScreen(open = ::open, onClose = ::back) }
        entry<Screen.HowItWorks> { HowItWorksScreen(open = ::open, onClose = ::back) }
        entry<Screen.TrackingLog> { TrackingLogScreen(onClose = ::back) }
        entry<Screen.Licences> { LicencesScreen(onClose = ::back) }
    }
    val entriesByTab = stacks.mapValues { (_, stack) ->
        rememberDecoratedNavEntries(
            backStack = stack,
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            entryProvider = provider,
        )
    }
    return tabsInUse.flatMap { entriesByTab.getValue(it) }
}
