package com.fieldos.feature.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.offline.OfflineTasks
import com.fieldos.core.workforce.Presence
import com.fieldos.core.workforce.Shift
import com.fieldos.core.workforce.WorkforceApi
import com.fieldos.core.workorders.DisplayTimeZone
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderFilter
import com.fieldos.feature.workorders.TaskAction
import com.fieldos.feature.workorders.TaskGroup
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class TodayState(
    /** The job to do now: work already started first, then the nearest SLA. */
    val next: WorkOrder? = null,
    val others: List<WorkOrder> = emptyList(),
    /** Today's working hours; null = none set (always on shift) or a day off. */
    val shift: Shift? = null,
    val presence: Presence? = null,
    /** The technician's team's vehicle (Figma: Mobile · Bugün · Ekip aracı); null = none assigned. */
    val vehicle: com.fieldos.core.vehicles.Vehicle? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
) {
    val primary: TaskAction? get() = next?.status?.let(TaskAction::primaryFor)
}

/** Figma: Mobile · Bugün — the technician's start screen. */
class TodayViewModel(
    private val tasks: OfflineTasks,
    private val workforce: WorkforceApi,
    private val me: () -> String?,
    private val changes: WorkOrderChanges,
    private val vehicles: com.fieldos.core.vehicles.VehiclesApi,
) : ViewModel() {
    private val state = MutableStateFlow(TodayState())
    val uiState: StateFlow<TodayState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh() } }
    }

    @OptIn(ExperimentalTime::class)
    fun refresh() {
        viewModelScope.launch {
            val statuses = (TaskGroup.InProgress.statuses + TaskGroup.Next.statuses)
            runCatching { tasks.list(WorkOrderFilter(statuses = statuses), limit = 100) }
                .onSuccess { items ->
                    val sorted = items.sortedWith(compareBy({ ORDER.indexOf(it.status).let { i -> if (i < 0) ORDER.size else i } }, { it.slaDueAt }))
                    state.update { it.copy(next = sorted.firstOrNull(), others = sorted.drop(1), loading = false, error = null) }
                }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = e.messageRes()) } }
            // Shift and presence are extras: without a connection the screen still shows the jobs.
            val uid = me() ?: return@launch
            val member = runCatching { workforce.member(uid).member }.getOrNull() ?: return@launch
            val today = Clock.System.now().toLocalDateTime(DisplayTimeZone).dayOfWeek.ordinal // Monday = 0
            state.update { it.copy(shift = member.schedule.getOrNull(today), presence = member.presence) }
            val team = member.teamId ?: return@launch
            runCatching { vehicles.list() }.onSuccess { list ->
                val mine = list.filter { it.teamId == team && it.status != com.fieldos.core.vehicles.VehicleStatus.Inactive }
                state.update { it.copy(vehicle = mine.firstOrNull()) }
            }
        }
    }

    /** The next card's main button; completing opens the task screen (checklist and photos live there). */
    fun advance(onOpen: (String) -> Unit, openMaps: (WorkOrder) -> Unit) {
        val wo = state.value.next ?: return
        val action = state.value.primary ?: return onOpen(wo.id)
        if (action == TaskAction.Complete) return onOpen(wo.id)
        if (state.value.busy) return
        if (action == TaskAction.StartRoute) openMaps(wo)
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { tasks.transition(wo, action.target, null) }
                .onSuccess { changes.notifyChanged(); state.update { it.copy(busy = false) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(busy = false, error = e.messageRes()) }; refresh() }
        }
    }

    private companion object {
        // Work in hand before work waiting.
        val ORDER = listOf(
            WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.ON_THE_WAY, WorkOrderStatus.BLOCKED,
            WorkOrderStatus.ACCEPTED, WorkOrderStatus.ASSIGNED,
        )
    }
}
