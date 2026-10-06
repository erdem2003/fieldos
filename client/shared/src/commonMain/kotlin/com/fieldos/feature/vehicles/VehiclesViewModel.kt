package com.fieldos.feature.vehicles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.network.ApiException
import com.fieldos.core.vehicles.DueState
import com.fieldos.core.vehicles.Vehicle
import com.fieldos.core.vehicles.VehicleInput
import com.fieldos.core.vehicles.VehicleStatus
import com.fieldos.core.vehicles.VehicleType
import com.fieldos.core.vehicles.VehiclesApi
import com.fieldos.core.workforce.WorkforceApi
import com.fieldos.core.workorders.Team
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.veh_plate_taken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

enum class VehicleTab { All, Due, Overdue, InService }

data class VehiclesState(
    val vehicles: List<Vehicle> = emptyList(),
    val teams: List<Team> = emptyList(),
    val tab: VehicleTab = VehicleTab.All,
    val query: String = "",
    val team: Team? = null,
    val status: VehicleStatus? = null,
    val type: VehicleType? = null,
    val loading: Boolean = true,
    val error: StringResource? = null,
    /** null = closed; a vehicle = editing it; [NEW] = creating. */
    val editing: Vehicle? = null,
    val saving: Boolean = false,
) {
    fun count(tab: VehicleTab): Int = vehicles.count { it.matches(tab) }

    val visible: List<Vehicle>
        get() {
            val q = query.trim().lowercase()
            val compact = q.replace(" ", "")
            return vehicles.filter { v ->
                v.matches(tab) &&
                    (team == null || v.teamId == team.id) &&
                    (status == null || v.status == status) &&
                    (type == null || v.type == type) &&
                    (q.isEmpty() || v.plate.lowercase().replace(" ", "").contains(compact) || v.makeModel.orEmpty().lowercase().contains(q))
            }
        }

    companion object {
        /** Placeholder for "new vehicle" in [editing]. */
        val NEW = Vehicle(id = "", plate = "", type = VehicleType.Van)
    }
}

private fun Vehicle.matches(tab: VehicleTab) = when (tab) {
    VehicleTab.All -> true
    VehicleTab.Due -> due == DueState.Due
    VehicleTab.Overdue -> due == DueState.Overdue
    VehicleTab.InService -> status == VehicleStatus.InService
}

class VehiclesViewModel(private val api: VehiclesApi, private val workforce: WorkforceApi) : ViewModel() {
    private val state = MutableStateFlow(VehiclesState())
    val uiState: StateFlow<VehiclesState> = state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val vehicles = async { api.list() }
                val teams = async { runCatching { workforce.teams() }.getOrDefault(state.value.teams) }
                state.update { it.copy(vehicles = vehicles.await(), teams = teams.await().sortedBy { t -> t.name.lowercase() }, loading = false) }
            }.onFailure { e ->
                if (e is CancellationException) throw e
                state.update { it.copy(loading = false, error = e.messageRes()) }
            }
        }
    }

    fun selectTab(tab: VehicleTab) = state.update { it.copy(tab = tab) }
    fun search(q: String) = state.update { it.copy(query = q) }
    fun filterTeam(t: Team?) = state.update { it.copy(team = t) }
    fun filterStatus(s: VehicleStatus?) = state.update { it.copy(status = s) }
    fun filterType(t: VehicleType?) = state.update { it.copy(type = t) }

    fun edit(vehicle: Vehicle?) = state.update { it.copy(editing = vehicle, error = null) }

    fun save(input: VehicleInput) {
        val editing = state.value.editing ?: return
        if (state.value.saving) return
        state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            runCatching { if (editing.id.isEmpty()) api.create(input) else api.update(editing.id, input) }
                .onSuccess { saved ->
                    state.update { s -> s.copy(saving = false, editing = null, vehicles = (s.vehicles.filterNot { it.id == saved.id } + saved).sortedBy { it.plate }) }
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    // The only conflict here is a plate that is already registered.
                    state.update { it.copy(saving = false, error = if (e is ApiException.Conflict) Res.string.veh_plate_taken else e.messageRes()) }
                }
        }
    }
}
