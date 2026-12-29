package com.shifttracker.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import com.shifttracker.app.OpenRequest
import com.shifttracker.app.R
import kotlinx.serialization.Serializable

@Serializable
sealed interface Screen : NavKey {
    @Serializable
    data object Home : Screen

    @Serializable
    data object Workplaces : Screen

    @Serializable
    data object Schedule : Screen

    @Serializable
    data object History : Screen

    @Serializable
    data object Settings : Screen

    /** A null ID on an editor means a new entry. */
    @Serializable
    data class WorkplaceEditor(val id: Long? = null) : Screen

    @Serializable
    data class ScheduleEditor(val id: Long) : Screen

    @Serializable
    data class ShiftEditor(val id: Long? = null) : Screen

    /**
     * A shift to come. Without an [id], a new one on [day], counted from 1970.
     *
     * [repeats] suggests a weekly shift. [replaces] is a weekly shift that has other hours on [day].
     */
    @Serializable
    data class PlanEditor(
        val id: Long? = null,
        val day: Long? = null,
        val repeats: Boolean = false,
        val replaces: Long? = null,
    ) : Screen

    /** Without an [id], a new day off that begins on [day], counted from 1970. */
    @Serializable
    data class DayOffEditor(val id: Long? = null, val day: Long? = null) : Screen

    /** New shifts on as many days as wanted. [day] is chosen from the start, [month] is any day in it. */
    @Serializable
    data class AddShifts(val month: Long, val day: Long? = null) : Screen

    @Serializable
    data object ExtraPay : Screen

    @Serializable
    data object ShareSchedule : Screen

    /** The days to begin with, counted from 1970. Null means no limit. */
    @Serializable
    data class Export(
        val fromDay: Long? = null,
        val toDay: Long? = null,
        /** Only shifts from this place. See [com.shifttracker.app.domain.ShiftHistory.placeKey]. */
        val placeKey: String? = null,
    ) : Screen

    @Serializable
    data object TrackingSetup : Screen

    @Serializable
    data object HowItWorks : Screen

    @Serializable
    data object TrackingLog : Screen

    @Serializable
    data object Licences : Screen
}

enum class Tab(
    val root: Screen,
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
    @param:DrawableRes val selectedIcon: Int,
) {
    HOME(Screen.Home, R.string.tab_home, R.drawable.ic_home, R.drawable.ic_home_filled),
    WORKPLACES(
        Screen.Workplaces,
        R.string.tab_workplaces,
        R.drawable.ic_work,
        R.drawable.ic_work_filled,
    ),
    SCHEDULE(
        Screen.Schedule,
        R.string.tab_schedule,
        R.drawable.ic_calendar_month,
        R.drawable.ic_calendar_month_filled,
    ),
    HISTORY(
        Screen.History,
        R.string.tab_history,
        R.drawable.ic_history,
        R.drawable.ic_history_filled,
    ),
    SETTINGS(
        Screen.Settings,
        R.string.tab_settings,
        R.drawable.ic_settings,
        R.drawable.ic_settings_filled,
    ),
}

/** Every tab keeps its own stack of screens, so switching tabs never loses your place. */
@Stable
class Navigator(
    val stacks: Map<Tab, NavBackStack<NavKey>>,
    tabState: MutableState<Tab>,
) {
    var tab by tabState
        private set

    /** A time the Home screen should ask for, because a notification button led here. */
    var customTime by mutableStateOf<OpenRequest.CustomTime?>(null)

    private val stack get() = stacks.getValue(tab)

    val isAtTabRoot: Boolean
        get() = stack.size == 1

    /** Back from any tab leads to Home first, and leaves the app from there. */
    val tabsInUse: List<Tab>
        get() = if (tab == Tab.HOME) listOf(Tab.HOME) else listOf(Tab.HOME, tab)

    fun select(tab: Tab) {
        if (tab == this.tab) popToRoot() else this.tab = tab
    }

    fun open(screen: Screen) {
        if (stack.last() != screen) stack.add(screen)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex) else tab = Tab.HOME
    }

    fun handle(request: OpenRequest) {
        tab = if (request is OpenRequest.Shift) Tab.HISTORY else Tab.HOME
        popToRoot()
        when (request) {
            OpenRequest.Home -> Unit
            is OpenRequest.CustomTime -> customTime = request
            OpenRequest.TrackingSetup -> open(Screen.TrackingSetup)
            is OpenRequest.Shift -> open(Screen.ShiftEditor(request.id))
        }
    }

    private fun popToRoot() {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }
}

@Composable
fun rememberNavigator(): Navigator {
    val tab = rememberSaveable { mutableStateOf(Tab.HOME) }
    val stacks = Tab.entries.associateWith { rememberNavBackStack(it.root) }
    return remember { Navigator(stacks, tab) }
}
