package com.fieldos.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.dashboard.Dashboard
import com.fieldos.core.dashboard.DashboardApi
import com.fieldos.core.dashboard.DashboardPeriod
import com.fieldos.core.dashboard.PendingItem
import com.fieldos.core.workforce.WorkforceApi
import com.fieldos.core.workorders.WorkOrdersApi
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

data class DashboardState(
    val period: DashboardPeriod = DashboardPeriod.Today,
    val data: Dashboard? = null,
    /** uid → display name, for avatars on team cards. */
    val names: Map<String, String> = emptyMap(),
    /** uid → phone number (Settings / Profil), for the "Ara" button. */
    val phones: Map<String, String> = emptyMap(),
    val loading: Boolean = true,
    val busyItem: String? = null,
    val error: StringResource? = null,
)

class DashboardViewModel(
    private val api: DashboardApi,
    private val workforce: WorkforceApi,
    private val workOrders: WorkOrdersApi,
    private val changes: WorkOrderChanges,
) : ViewModel() {
    private val state = MutableStateFlow(DashboardState())
    val uiState: StateFlow<DashboardState> = state.asStateFlow()
    private var loadJob: Job? = null

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh() } }
        // Live enough for an operations screen until push updates exist.
        viewModelScope.launch {
            while (isActive) {
                delay(60_000)
                refresh(silent = true)
            }
        }
    }

    fun selectPeriod(period: DashboardPeriod) {
        state.update { it.copy(period = period) }
        refresh()
    }

    fun refresh(silent: Boolean = false) {
        if (!silent) state.update { it.copy(loading = true, error = null) }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            runCatching {
                val data = async { api.dashboard(state.value.period) }
                val members = async { runCatching { workforce.members() }.getOrNull() }
                val people = members.await()
                state.update { s ->
                    s.copy(
                        data = data.await(),
                        names = people?.associate { it.uid to it.displayName } ?: s.names,
                        phones = people?.mapNotNull { m -> m.phone?.takeIf { it.isNotBlank() }?.let { m.uid to it } }?.toMap() ?: s.phones,
                        loading = false, error = null,
                    )
                }
            }.onFailure { e ->
                if (e is CancellationException) throw e // superseded by a newer refresh
                if (!silent) state.update { it.copy(loading = false, error = e.messageRes()) }
            }
        }
    }

    /** "Assign suggested team" on an unassigned work order. */
    fun assignSuggested(item: PendingItem) {
        val team = item.suggestedTeam ?: return
        if (state.value.busyItem != null) return
        state.update { it.copy(busyItem = item.workOrder.id, error = null) }
        viewModelScope.launch {
            runCatching { workOrders.assign(item.workOrder.id, team.id, team.memberUids, item.workOrder.version) }
                .onSuccess { state.update { it.copy(busyItem = null) }; changes.notifyChanged() }
                .onFailure { e -> state.update { it.copy(busyItem = null, error = e.messageRes()) }; refresh(silent = true) }
        }
    }
}
