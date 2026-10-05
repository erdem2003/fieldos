package com.fieldos.feature.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.location.LiveMember
import com.fieldos.core.location.LiveSnapshot
import com.fieldos.core.location.LocationApi
import com.fieldos.core.location.MapWorkOrder
import com.fieldos.core.realtime.LiveUpdates
import com.fieldos.core.model.Priority
import com.fieldos.core.workforce.WorkforceApi
import com.fieldos.core.workorders.Team
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

enum class MapTab { WorkOrders, Teams }

/** A team on the map: its members with a known position, newest fix first. */
data class LiveTeam(val team: Team, val members: List<LiveMember>) {
    val inField: Boolean get() = members.any { !it.stale }
}

data class OperationsMapState(
    val snapshot: LiveSnapshot = LiveSnapshot(),
    val teams: List<Team> = emptyList(),
    val tab: MapTab = MapTab.WorkOrders,
    val priority: Priority? = null,
    val teamId: String? = null,
    /** Map selection: "wo:<id>" or "m:<uid>". */
    val selected: String? = null,
    /** Bumped on list clicks so the map flies to the item even if it was already selected. */
    val focusTick: Int = 0,
    val loading: Boolean = true,
    val error: StringResource? = null,
) {
    val teamNames: Map<String, String> get() = teams.associate { it.id to it.name }
    val workOrders: List<MapWorkOrder>
        get() = snapshot.workOrders
            .filter { (priority == null || it.priority == priority) && (teamId == null || it.teamId == teamId) }
            .sortedBy { it.slaDueAtIso }
    val members: List<LiveMember>
        get() = snapshot.members.filter { teamId == null || it.teamId == teamId }
    val liveTeams: List<LiveTeam>
        get() = teams.filter { teamId == null || it.id == teamId }
            .map { t -> LiveTeam(t, snapshot.members.filter { it.teamId == t.id }.sortedByDescending { it.atIso }) }
            .sortedWith(compareBy({ !it.inField }, { it.team.name.lowercase() }))
    val teamsInField: Int get() = liveTeams.count { it.inField }
    val unmapped: Int get() = workOrders.count { it.lat == null }
}

class OperationsMapViewModel(
    private val api: LocationApi,
    private val workforce: WorkforceApi,
    changes: WorkOrderChanges,
    live: LiveUpdates,
) : ViewModel() {
    private val state = MutableStateFlow(OperationsMapState())
    val uiState: StateFlow<OperationsMapState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh(silent = true) } }
        // Positions arrive as live hints (SSE); several phones report within seconds, so coalesce.
        viewModelScope.launch {
            live.locationHints.collect {
                delay(1_000)
                refresh(silent = true)
            }
        }
        // Fallback when the live stream is down.
        viewModelScope.launch {
            while (isActive) {
                delay(if (live.connected.value) 60_000 else 10_000)
                refresh(silent = true)
            }
        }
    }

    fun refresh(silent: Boolean = false) {
        if (!silent) state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val live = async { api.live() }
                val teams = async { runCatching { workforce.teams() }.getOrDefault(state.value.teams) }
                state.update { it.copy(snapshot = live.await(), teams = teams.await(), loading = false, error = null) }
            }.onFailure { e -> if (!silent || state.value.snapshot.workOrders.isEmpty()) state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun selectTab(tab: MapTab) = state.update { it.copy(tab = tab) }
    fun filterPriority(p: Priority?) = state.update { it.copy(priority = p) }
    fun filterTeam(teamId: String?) = state.update { it.copy(teamId = teamId) }

    /** From the map: select without moving the camera. */
    fun select(key: String?) = state.update { it.copy(selected = key) }

    /** From the list: select and fly there. */
    fun focus(key: String) = state.update { it.copy(selected = key, focusTick = it.focusTick + 1) }
}
