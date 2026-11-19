package com.fieldos.feature.stock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.network.ApiException
import com.fieldos.core.session.SessionManager
import com.fieldos.core.session.SessionState
import com.fieldos.core.stock.Decision
import com.fieldos.core.stock.MoveInput
import com.fieldos.core.stock.StockApi
import com.fieldos.core.stock.StockItem
import com.fieldos.core.stock.StockItemInput
import com.fieldos.core.stock.StockMove
import com.fieldos.core.stock.StockRequest
import com.fieldos.core.stock.StockSummary
import com.fieldos.core.stock.Warehouse
import com.fieldos.core.stock.WarehouseInput
import com.fieldos.core.workforce.WorkforceApi
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.st_error_code_taken
import fieldos.shared.generated.resources.st_error_insufficient
import fieldos.shared.generated.resources.st_error_invalid
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

enum class StockTab { Stock, Requests, Moves, Warehouses }

/** Which dialog is open (Figma: Dialog · Stok hareketi / Talebi onayla / malzeme / depo). */
sealed interface StockDialog {
    data class Move(val kind: String) : StockDialog
    data class Approve(val request: StockRequest) : StockDialog
    data class ItemForm(val item: StockItem?) : StockDialog
    data object NewWarehouse : StockDialog
}

data class StockState(
    val summary: StockSummary = StockSummary(),
    val items: List<StockItem> = emptyList(),
    val warehouses: List<Warehouse> = emptyList(),
    val requests: List<StockRequest> = emptyList(),
    val moves: List<StockMove> = emptyList(),
    val names: Map<String, String> = emptyMap(),
    val tab: StockTab = StockTab.Stock,
    val query: String = "",
    val warehouseId: String? = null,
    val criticalOnly: Boolean = false,
    val requestStatus: String = "pending",
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
    val dialog: StockDialog? = null,
    val canManage: Boolean = false,
    val canApprove: Boolean = false,
    val canCount: Boolean = false,
) {
    val itemsById: Map<String, StockItem> get() = items.associateBy { it.id }
    val warehouseNames: Map<String, String> get() = warehouses.associate { it.id to it.name }
    val pending: Int get() = requests.count { it.status == "pending" }
    val visibleItems: List<StockItem>
        get() = items.filter { i ->
            val q = query.trim().lowercase()
            (q.isEmpty() || i.name.lowercase().contains(q) || i.code.lowercase().contains(q)) &&
                (!criticalOnly || i.status == "critical" || i.status == "empty") &&
                (warehouseId == null || (i.levels[warehouseId] ?: 0.0) > 0 || i.minLevels.containsKey(warehouseId))
        }
    fun qtyIn(item: StockItem, kinds: Set<String>): Double =
        item.levels.filterKeys { id -> warehouses.firstOrNull { it.id == id }?.kind in kinds }.values.sum()
}

/** Error text for stock calls: 409 insufficient stock / code taken, 422 invalid. */
fun Throwable.stockMessage(): StringResource = when {
    this is ApiException.Conflict -> Res.string.st_error_insufficient
    (this as? ApiException.Server)?.status == 422 -> Res.string.st_error_invalid
    else -> messageRes()
}

class StockViewModel(
    private val api: StockApi,
    private val workforce: WorkforceApi,
    session: SessionManager,
) : ViewModel() {
    private val me = (session.session.value as? SessionState.Ready)?.me
    private val state = MutableStateFlow(
        StockState(
            canManage = me?.can("stock.manage") == true,
            canApprove = me?.can("stock.approve") == true,
            canCount = me?.can("stock.count") == true,
        ),
    )
    val uiState: StateFlow<StockState> = state.asStateFlow()

    init { refresh() }

    fun refresh() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val summary = async { api.summary() }
                val items = async { api.items() }
                val whs = async { api.warehouses() }
                val reqs = async { api.requests() }
                val moves = async { runCatching { api.moves(100) }.getOrDefault(emptyList()) }
                val names = async { runCatching { workforce.members().associate { it.uid to it.displayName } }.getOrDefault(emptyMap()) }
                state.update {
                    it.copy(
                        summary = summary.await(), items = items.await(), warehouses = whs.await(), requests = reqs.await(),
                        moves = moves.await(), names = names.await(), loading = false,
                    )
                }
            }.onFailure { e -> state.update { it.copy(loading = false, error = e.stockMessage()) } }
        }
    }

    fun selectTab(t: StockTab) = state.update { it.copy(tab = t) }
    fun search(q: String) = state.update { it.copy(query = q) }
    fun filterWarehouse(id: String?) = state.update { it.copy(warehouseId = id) }
    fun toggleCritical(on: Boolean) = state.update { it.copy(criticalOnly = on) }
    fun filterRequests(status: String) = state.update { it.copy(requestStatus = status) }
    fun open(d: StockDialog?) = state.update { it.copy(dialog = d, error = null) }

    private fun run(block: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { state.update { it.copy(busy = false, dialog = null) }; refresh() }
                .onFailure { e ->
                    val msg = if (e is ApiException.Conflict && state.value.dialog is StockDialog.ItemForm) Res.string.st_error_code_taken else e.stockMessage()
                    state.update { it.copy(busy = false, error = msg) }
                }
        }
    }

    fun record(input: MoveInput) = run { api.record(input) }
    fun decide(request: StockRequest, decision: Decision) = run { api.decide(request.id, decision) }
    fun deliver(request: StockRequest) = run { api.deliver(request.id) }
    fun saveItem(existing: StockItem?, input: StockItemInput) = run { if (existing == null) api.createItem(input) else api.updateItem(existing.id, input) }
    fun createWarehouse(input: WarehouseInput) = run { api.createWarehouse(input) }
}
