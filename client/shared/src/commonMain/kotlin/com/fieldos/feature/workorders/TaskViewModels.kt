package com.fieldos.feature.workorders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.model.WorkOrderStatus.ACCEPTED
import com.fieldos.core.model.WorkOrderStatus.ASSIGNED
import com.fieldos.core.model.WorkOrderStatus.BLOCKED
import com.fieldos.core.model.WorkOrderStatus.IN_PROGRESS
import com.fieldos.core.model.WorkOrderStatus.ON_THE_WAY
import com.fieldos.core.model.WorkOrderStatus.PENDING_REVIEW
import com.fieldos.core.network.ApiException
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderFilter
import com.fieldos.core.workorders.WorkOrdersApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import kotlin.time.ExperimentalTime

/** Technician task groups (Figma: Mobile / Görevlerim). */
enum class TaskGroup(val statuses: Set<WorkOrderStatus>) {
    InProgress(setOf(ACCEPTED, ON_THE_WAY, IN_PROGRESS, BLOCKED)),
    Next(setOf(ASSIGNED)),
    Waiting(setOf(PENDING_REVIEW)),
}

data class TaskListState(
    val groups: Map<TaskGroup, List<WorkOrder>> = emptyMap(),
    val loading: Boolean = true,
    val error: StringResource? = null,
) {
    val activeCount: Int get() = (groups[TaskGroup.InProgress].orEmpty() + groups[TaskGroup.Next].orEmpty()).size
    val isEmpty: Boolean get() = groups.values.all { it.isEmpty() }
}

/** The server limits technicians to work orders assigned to them, so no assignee filter is sent. */
class TaskListViewModel(private val api: WorkOrdersApi, changes: WorkOrderChanges) : ViewModel() {
    private val state = MutableStateFlow(TaskListState())
    val uiState: StateFlow<TaskListState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh() } }
    }

    @OptIn(ExperimentalTime::class)
    fun refresh() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val all = TaskGroup.entries.flatMap { it.statuses }.toSet()
            runCatching { api.list(WorkOrderFilter(statuses = all), limit = 100).items }
                .onSuccess { items ->
                    val groups = TaskGroup.entries.associateWith { g -> items.filter { it.status in g.statuses }.sortedBy { it.slaDueAt } }
                    state.update { TaskListState(groups = groups, loading = false) }
                }
                .onFailure { e -> state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }
}

/** Status-driven primary action on the task detail screen. */
enum class TaskAction(val target: WorkOrderStatus) {
    Accept(ACCEPTED), StartRoute(ON_THE_WAY), Arrived(IN_PROGRESS), Complete(PENDING_REVIEW), Resume(IN_PROGRESS);

    companion object {
        fun primaryFor(status: WorkOrderStatus): TaskAction? = when (status) {
            ASSIGNED -> Accept
            ACCEPTED -> StartRoute
            ON_THE_WAY -> Arrived
            IN_PROGRESS -> Complete
            BLOCKED -> Resume
            else -> null
        }
    }
}

enum class TaskSheet { Reject, Block, Complete }

data class TaskDetailState(
    val workOrder: WorkOrder? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
    val sheet: TaskSheet? = null,
) {
    val primary: TaskAction? get() = workOrder?.status?.let(TaskAction::primaryFor)
    val canReject: Boolean get() = workOrder?.status == ASSIGNED
    val canBlock: Boolean get() = workOrder?.status in setOf(ACCEPTED, ON_THE_WAY, IN_PROGRESS)
}

class TaskDetailViewModel(
    private val id: String,
    private val api: WorkOrdersApi,
    private val changes: WorkOrderChanges,
) : ViewModel() {
    private val state = MutableStateFlow(TaskDetailState())
    val uiState: StateFlow<TaskDetailState> = state.asStateFlow()

    init { load() }

    fun load() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { api.get(id) }
                .onSuccess { wo -> state.update { it.copy(workOrder = wo, loading = false) } }
                .onFailure { e -> state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun openSheet(sheet: TaskSheet?) = state.update { it.copy(sheet = sheet, error = null) }

    /** Complete opens the completion form; every other action changes status directly. */
    fun perform(action: TaskAction) {
        if (action == TaskAction.Complete) openSheet(TaskSheet.Complete) else transition(action.target, null)
    }

    fun reject(reason: String) = transition(WorkOrderStatus.REJECTED, reason)
    fun block(reason: String) = transition(BLOCKED, reason)
    fun complete(note: String) = transition(PENDING_REVIEW, note)

    private fun transition(to: WorkOrderStatus, reason: String?) {
        val wo = state.value.workOrder ?: return
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { api.transition(wo.id, to, expected = wo.status, reason = reason?.trim()?.ifBlank { null }) }
                .onSuccess { updated ->
                    state.update { it.copy(workOrder = updated, busy = false, sheet = null) }
                    changes.notifyChanged()
                }
                .onFailure { e ->
                    state.update { it.copy(busy = false, error = e.messageRes()) }
                    if (e is ApiException.Conflict) load()
                }
        }
    }
}
