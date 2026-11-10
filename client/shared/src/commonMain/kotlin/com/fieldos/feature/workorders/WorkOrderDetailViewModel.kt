package com.fieldos.feature.workorders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiException
import com.fieldos.core.workorders.Member
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderEvent
import com.fieldos.core.workorders.WorkOrdersApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import fieldos.shared.generated.resources.wo_ai_limit
import fieldos.shared.generated.resources.Res
import org.jetbrains.compose.resources.StringResource

/** Supervisor actions offered on the web detail page; each opens a confirmation with a reason when needed. */
enum class SupervisorAction(val target: WorkOrderStatus, val needsReason: Boolean) {
    Cancel(WorkOrderStatus.CANCELLED, true),
    Approve(WorkOrderStatus.COMPLETED, false),
    SendBack(WorkOrderStatus.IN_PROGRESS, true),
}

data class WorkOrderDetailState(
    val workOrder: WorkOrder? = null,
    val history: List<WorkOrderEvent> = emptyList(),
    val teams: List<Team> = emptyList(),
    val members: Map<String, Member> = emptyMap(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
    val pendingAction: SupervisorAction? = null,
    val assigning: Boolean = false,
    /** What the technician sent for review (Figma: Tamamlama raporu); null until submitted. */
    val report: com.fieldos.core.inspections.CompletionReport? = null,
    /** Set for customer requests (Figma: Müşteri portalı). */
    val customer: com.fieldos.core.customers.RequestExtras? = null,
    /** The work order's equipment (Figma: Konum ve ekipman); null when it has none. */
    val asset: com.fieldos.core.assets.AssetDetail? = null,
    /** null = AI not set up (card hidden); see [AiSummaryState]. */
    val ai: AiSummaryState? = null,
) {
    val team: Team? get() = teams.firstOrNull { it.id == workOrder?.teamId }
    val actions: List<SupervisorAction>
        get() = workOrder?.let { wo -> SupervisorAction.entries.filter { wo.status.canTransitionTo(it.target) } } ?: emptyList()
    val canAssign: Boolean get() = workOrder?.status?.canTransitionTo(WorkOrderStatus.ASSIGNED) == true
}

data class AiSummaryState(val text: String? = null, val loading: Boolean = false, val error: StringResource? = null)

class WorkOrderDetailViewModel(
    private val id: String,
    private val api: WorkOrdersApi,
    private val directory: WorkforceDirectory,
    private val changes: WorkOrderChanges,
    private val inspections: com.fieldos.core.inspections.InspectionsApi? = null,
    private val customers: com.fieldos.core.customers.CustomerApi? = null,
    private val assets: com.fieldos.core.assets.AssetsApi? = null,
    private val assistant: com.fieldos.core.assistant.AssistantApi? = null,
) : ViewModel() {

    private val state = MutableStateFlow(WorkOrderDetailState())
    val uiState: StateFlow<WorkOrderDetailState> = state.asStateFlow()

    init {
        load()
        // Someone else moved the job (technician accepted, another manager approved): refresh in place.
        viewModelScope.launch { changes.flow.collect { refreshQuietly() } }
        viewModelScope.launch {
            val configured = assistant?.let { runCatching { it.status().configured }.getOrNull() } == true
            if (configured) state.update { it.copy(ai = it.ai ?: AiSummaryState()) }
        }
        viewModelScope.launch {
            val teams = directory.teams()
            val members = directory.members()
            state.update { it.copy(teams = teams, members = members) }
        }
    }

    fun load() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { api.get(id) to api.history(id) }
                .onSuccess { (wo, history) -> state.update { it.copy(workOrder = wo, history = history, loading = false) } }
                .onFailure { e -> state.update { it.copy(loading = false, error = e.messageRes()) } }
            val report = inspections?.let { runCatching { it.checklist(id).report }.getOrNull() }
            state.update { it.copy(report = report?.takeIf { r -> r.submittedAtIso != null }) }
            state.value.workOrder?.assetId?.let { assetId ->
                val asset = assets?.let { runCatching { it.get(assetId) }.getOrNull() }
                state.update { it.copy(asset = asset) }
            }
            if (state.value.workOrder?.source == "customer") {
                val extras = customers?.let { runCatching { it.extras(id) }.getOrNull() }
                state.update { it.copy(customer = extras) }
            }
        }
    }

    /** Asked for on demand: each new summary is one AI question of the day. */
    fun summarize(language: String) {
        val ai = state.value.ai ?: return
        val api = assistant ?: return
        if (ai.loading) return
        state.update { it.copy(ai = ai.copy(loading = true, error = null)) }
        viewModelScope.launch {
            runCatching { api.summarize(id, language) }
                .onSuccess { s -> state.update { it.copy(ai = AiSummaryState(text = s.summary)) } }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    val res = if (e is ApiException.Server && e.status == 429) Res.string.wo_ai_limit else e.messageRes()
                    state.update { it.copy(ai = AiSummaryState(error = res)) }
                }
        }
    }

    private fun refreshQuietly() {
        if (state.value.busy) return
        viewModelScope.launch {
            runCatching { api.get(id) to api.history(id) }
                .onSuccess { (wo, history) -> state.update { it.copy(workOrder = wo, history = history) } }
            val report = inspections?.let { runCatching { it.checklist(id).report }.getOrNull() }
            if (report?.submittedAtIso != null) state.update { it.copy(report = report) }
        }
    }

    fun request(action: SupervisorAction?) = state.update { it.copy(pendingAction = action, error = null) }

    fun openAssign(open: Boolean) = state.update { it.copy(assigning = open, error = null) }

    fun perform(action: SupervisorAction, reason: String?) {
        val wo = state.value.workOrder ?: return
        mutate { api.transition(wo.id, action.target, expected = wo.status, reason = reason?.takeIf { it.isNotBlank() }) }
    }

    fun assign(team: Team) {
        val wo = state.value.workOrder ?: return
        mutate { api.assign(wo.id, team.id, team.memberUids, wo.version) }
    }

    private fun mutate(block: suspend () -> WorkOrder) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { wo ->
                    val history = runCatching { api.history(wo.id) }.getOrDefault(state.value.history)
                    state.update { it.copy(workOrder = wo, history = history, busy = false, pendingAction = null, assigning = false) }
                    changes.notifyChanged()
                }
                .onFailure { e ->
                    state.update { it.copy(busy = false, error = e.messageRes(), pendingAction = null, assigning = false) }
                    // Someone else changed it (or an offline client did): show the server's current version.
                    if (e is ApiException.Conflict) load()
                }
        }
    }
}
