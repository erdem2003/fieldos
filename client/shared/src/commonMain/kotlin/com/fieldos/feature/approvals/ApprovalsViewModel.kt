package com.fieldos.feature.approvals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.dashboard.Approvals
import com.fieldos.core.dashboard.DashboardApi
import com.fieldos.core.dashboard.PendingItem
import com.fieldos.core.dashboard.PendingKind
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.workorders.Member
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrderEvent
import com.fieldos.core.workorders.WorkOrdersApi
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

enum class ApprovalTab(val kinds: Set<PendingKind>) {
    All(PendingKind.entries.toSet()),
    Review(setOf(PendingKind.Review)),
    Blocked(setOf(PendingKind.Blocked)),
    Unassigned(setOf(PendingKind.Unassigned, PendingKind.Rejected)),
}

/** Confirmation dialogs that need a note. */
enum class ApprovalDialog { SendBack, Cancel }

data class ApprovalsState(
    val tab: ApprovalTab = ApprovalTab.All,
    val data: Approvals? = null,
    val selectedId: String? = null,
    val history: List<WorkOrderEvent> = emptyList(),
    val members: Map<String, Member> = emptyMap(),
    val teams: List<Team> = emptyList(),
    /** Blocked work: the team picker is open instead of the default actions. */
    val reassigning: Boolean = false,
    val dialog: ApprovalDialog? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
) {
    val visible: List<PendingItem> get() = data?.items.orEmpty().filter { it.kind in tab.kinds }
    val selected: PendingItem? get() = visible.firstOrNull { it.workOrder.id == selectedId } ?: visible.firstOrNull()

    fun count(tab: ApprovalTab): Int = data?.counts?.get(tab.name.lowercase()) ?: 0

    /**
     * Teams that can take [item]: staffed, not the team that rejected it; the server's suggestion
     * first, then same region, then least loaded.
     */
    fun candidates(item: PendingItem): List<Team> {
        val wo = item.workOrder
        val region = wo.region?.trim()?.lowercase()
        return teams
            .filter { it.memberUids.isNotEmpty() && !(item.kind != PendingKind.Unassigned && it.id == wo.teamId) }
            .sortedWith(
                compareBy<Team>(
                    { it.id != item.suggestedTeam?.id },
                    { region == null || it.region?.trim()?.lowercase() != region },
                    { it.activeWorkOrders },
                    { it.name.lowercase() },
                ),
            )
    }
}

class ApprovalsViewModel(
    private val api: DashboardApi,
    private val workOrders: WorkOrdersApi,
    private val changes: WorkOrderChanges,
) : ViewModel() {
    private val state = MutableStateFlow(ApprovalsState())
    val uiState: StateFlow<ApprovalsState> = state.asStateFlow()
    private var loadJob: Job? = null
    private var historyJob: Job? = null

    init {
        refresh()
        // Live updates (SSE) and changes made elsewhere in the app land here.
        viewModelScope.launch { changes.flow.collect { refresh(silent = true) } }
    }

    fun refresh(silent: Boolean = false) {
        if (!silent) state.update { it.copy(loading = true, error = null) }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            runCatching {
                val data = async { api.approvals() }
                val members = async { runCatching { workOrders.members().associateBy { it.uid } }.getOrDefault(state.value.members) }
                val teams = async { runCatching { workOrders.teams() }.getOrDefault(state.value.teams) }
                state.update { it.copy(data = data.await(), members = members.await(), teams = teams.await(), loading = false) }
                loadHistory()
            }.onFailure { e ->
                if (e is CancellationException) throw e
                state.update { it.copy(loading = false, error = e.messageRes()) }
            }
        }
    }

    fun selectTab(tab: ApprovalTab) {
        state.update { it.copy(tab = tab, selectedId = null, reassigning = false, error = null) }
        loadHistory()
    }

    fun select(item: PendingItem) {
        if (item.workOrder.id == state.value.selected?.workOrder?.id) return
        state.update { it.copy(selectedId = item.workOrder.id, history = emptyList(), reassigning = false, error = null) }
        loadHistory()
    }

    fun showReassign(open: Boolean) = state.update { it.copy(reassigning = open, error = null) }

    fun openDialog(dialog: ApprovalDialog?) = state.update { it.copy(dialog = dialog, error = null) }

    fun approve() = act { workOrders.transition(it.workOrder.id, WorkOrderStatus.COMPLETED, expected = it.workOrder.status) }

    fun sendBack(note: String) = act { workOrders.transition(it.workOrder.id, WorkOrderStatus.IN_PROGRESS, expected = it.workOrder.status, reason = note) }

    fun cancel(reason: String) = act { workOrders.transition(it.workOrder.id, WorkOrderStatus.CANCELLED, expected = it.workOrder.status, reason = reason) }

    /** Blocked work continues from the step it was blocked at. */
    fun resume() = act { item ->
        val to = item.resumeTo?.takeIf { WorkOrderStatus.BLOCKED.canTransitionTo(it) } ?: WorkOrderStatus.IN_PROGRESS
        workOrders.transition(item.workOrder.id, to, expected = item.workOrder.status)
    }

    fun assign(team: Team) = act { workOrders.assign(it.workOrder.id, team.id, team.memberUids, it.workOrder.version) }

    private fun act(block: suspend (PendingItem) -> Unit) {
        val item = state.value.selected ?: return
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { block(item) }
                .onSuccess {
                    // The decision leaves the list; the next one in the same tab gets selected.
                    state.update { s ->
                        val data = s.data?.let { d -> d.copy(items = d.items.filterNot { it.workOrder.id == item.workOrder.id }) }
                        s.copy(data = data, busy = false, dialog = null, reassigning = false, selectedId = null, history = emptyList())
                    }
                    loadHistory()
                    changes.notifyChanged()
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    state.update { it.copy(busy = false, error = e.messageRes()) }
                    refresh(silent = true)
                }
        }
    }

    private fun loadHistory() {
        val id = state.value.selected?.workOrder?.id ?: return state.update { it.copy(history = emptyList()) }
        historyJob?.cancel()
        historyJob = viewModelScope.launch {
            runCatching { workOrders.history(id) }
                .onSuccess { h -> if (state.value.selected?.workOrder?.id == id) state.update { it.copy(history = h) } }
                .onFailure { e -> if (e is CancellationException) throw e }
        }
    }
}
