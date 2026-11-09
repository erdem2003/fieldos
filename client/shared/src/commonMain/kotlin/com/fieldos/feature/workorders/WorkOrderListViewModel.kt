package com.fieldos.feature.workorders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.workorders.SlaState
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderFilter
import com.fieldos.core.workorders.WorkOrderSummary
import com.fieldos.core.workorders.WorkOrdersApi
import com.fieldos.core.workorders.slaState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Saved views of the list (Figma: Work Orders / tabs). */
enum class WorkOrderView(val statuses: Set<WorkOrderStatus>) {
    All(WorkOrderStatus.entries.filterNot { it.isTerminal }.toSet()),
    SlaRisk(WorkOrderStatus.entries.filterNot { it.isTerminal }.toSet()),
    Unassigned(setOf(WorkOrderStatus.CREATED)),
    PendingReview(setOf(WorkOrderStatus.PENDING_REVIEW)),
    Completed(setOf(WorkOrderStatus.COMPLETED)),
}

data class WorkOrderListState(
    val view: WorkOrderView = WorkOrderView.All,
    val priority: Priority? = null,
    val query: String = "",
    val items: List<WorkOrder> = emptyList(),
    val pageIndex: Int = 0,
    val hasNext: Boolean = false,
    val summary: WorkOrderSummary? = null,
    val teamNames: Map<String, String> = emptyMap(),
    val loading: Boolean = true,
    val error: StringResource? = null,
) {
    /** The server searches ([query]); results are already filtered. */
    val visible: List<WorkOrder> get() = items
}

@OptIn(ExperimentalTime::class)
class WorkOrderListViewModel(
    private val api: WorkOrdersApi,
    private val directory: WorkforceDirectory,
    private val changes: WorkOrderChanges,
    /** "Tüm iş emri sonuçları" from the top bar search. */
    private val searchRequest: com.fieldos.feature.search.WorkOrderSearchRequest? = null,
) : ViewModel() {

    private val state = MutableStateFlow(WorkOrderListState())
    val uiState: StateFlow<WorkOrderListState> = state.asStateFlow()

    /** cursors[i] is the cursor that loads page i (page 0 has none). */
    private val cursors = mutableListOf<String?>(null)
    private var loadJob: Job? = null

    init {
        refresh()
        viewModelScope.launch {
            val names = directory.teams().associate { it.id to it.name }
            state.update { it.copy(teamNames = names) }
        }
        viewModelScope.launch { changes.flow.collect { refresh() } }
        searchRequest?.let { r ->
            viewModelScope.launch {
                r.query.collect { q -> if (q != null) { r.query.value = null; state.update { it.copy(view = WorkOrderView.All) }; search(q) } }
            }
        }
    }

    fun selectView(view: WorkOrderView) {
        state.update { it.copy(view = view) }
        refresh()
    }

    fun selectPriority(priority: Priority?) {
        state.update { it.copy(priority = priority) }
        refresh()
    }

    private var searchJob: Job? = null

    /** Searches on the server once typing pauses. */
    fun search(query: String) {
        state.update { it.copy(query = query) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(300)
            cursors.clear()
            cursors += null
            load(0)
        }
    }

    fun refresh() {
        cursors.clear()
        cursors += null
        load(0)
        viewModelScope.launch { runCatching { api.summary() }.onSuccess { s -> state.update { it.copy(summary = s) } } }
    }

    fun nextPage() = load(state.value.pageIndex + 1)

    fun previousPage() = load((state.value.pageIndex - 1).coerceAtLeast(0))

    private fun load(page: Int) {
        if (page >= cursors.size) return
        loadJob?.cancel()
        state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            val s = state.value
            runCatching { api.list(WorkOrderFilter(s.view.statuses, s.priority, text = s.query.trim().ifEmpty { null }), cursors[page]) }
                .onSuccess { result ->
                    if (page + 1 == cursors.size) cursors += result.nextCursor
                    else cursors[page + 1] = result.nextCursor
                    val items = if (s.view == WorkOrderView.SlaRisk) {
                        val now = Clock.System.now()
                        result.items.filter { slaState(it.slaDueAt - now) != SlaState.Ok }
                    } else result.items
                    state.update { it.copy(items = items, pageIndex = page, hasNext = result.nextCursor != null, loading = false) }
                }
                // A newer load cancelled this one (e.g. a live update): not an error.
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }
}
