package com.fieldos.feature.assets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.assets.Asset
import com.fieldos.core.assets.AssetDetail
import com.fieldos.core.assets.AssetInput
import com.fieldos.core.assets.AssetStatus
import com.fieldos.core.assets.AssetsApi
import com.fieldos.core.assets.MaintenanceState
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

enum class AssetTab { All, Due, Overdue, Faulty }

data class AssetsState(
    val assets: List<Asset> = emptyList(),
    val categories: List<String> = emptyList(),
    val tab: AssetTab = AssetTab.All,
    val query: String = "",
    val category: String? = null,
    val status: AssetStatus? = null,
    val region: String? = null,
    val loading: Boolean = true,
    val error: StringResource? = null,
    /** null = closed; an asset = editing it; [NEW] = creating. */
    val editing: Asset? = null,
    val editingCategories: Boolean = false,
    val saving: Boolean = false,
) {
    val regions: List<String> get() = assets.mapNotNull { it.region?.takeIf(String::isNotBlank) }.distinct().sorted()

    fun count(tab: AssetTab): Int = assets.count { it.matches(tab) }

    val visible: List<Asset>
        get() {
            val q = query.trim().lowercase()
            return assets.filter { a ->
                a.matches(tab) &&
                    (category == null || a.category == category) &&
                    (status == null || a.status == status) &&
                    (region == null || a.region == region) &&
                    (q.isEmpty() || listOfNotNull(a.name, a.serial, a.address, a.code).any { it.lowercase().contains(q) })
            }
        }

    companion object {
        /** Placeholder for "new asset" in [editing]. */
        val NEW = Asset(id = "", code = "", name = "", category = "")
    }
}

private fun Asset.matches(tab: AssetTab) = when (tab) {
    AssetTab.All -> true
    AssetTab.Due -> maintenance == MaintenanceState.Due
    AssetTab.Overdue -> maintenance == MaintenanceState.Overdue
    AssetTab.Faulty -> status == AssetStatus.Faulty
}

class AssetsViewModel(private val api: AssetsApi, private val changes: WorkOrderChanges) : ViewModel() {
    private val state = MutableStateFlow(AssetsState())
    val uiState: StateFlow<AssetsState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh(silent = true) } }
    }

    fun refresh(silent: Boolean = false) {
        if (!silent) state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val assets = async { api.list() }
                val cats = async { runCatching { api.categories() }.getOrDefault(state.value.categories) }
                state.update { it.copy(assets = assets.await(), categories = cats.await(), loading = false, error = null) }
            }.onFailure { e ->
                if (e is CancellationException) throw e
                state.update { it.copy(loading = false, error = if (silent) it.error else e.messageRes()) }
            }
        }
    }

    fun selectTab(tab: AssetTab) = state.update { it.copy(tab = tab) }
    fun search(q: String) = state.update { it.copy(query = q) }
    fun filterCategory(c: String?) = state.update { it.copy(category = c) }
    fun filterStatus(s: AssetStatus?) = state.update { it.copy(status = s) }
    fun filterRegion(r: String?) = state.update { it.copy(region = r) }

    fun edit(asset: Asset?) = state.update { it.copy(editing = asset, error = null) }
    fun editCategories(open: Boolean) = state.update { it.copy(editingCategories = open, error = null) }

    fun save(input: AssetInput, onSaved: (Asset) -> Unit = {}) {
        val editing = state.value.editing ?: return
        state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            runCatching { if (editing.id.isEmpty()) api.create(input) else api.update(editing.id, input) }
                .onSuccess { saved ->
                    state.update { s -> s.copy(saving = false, editing = null, assets = (s.assets.filterNot { it.id == saved.id } + saved).sortedBy { it.name.lowercase() }) }
                    refresh(silent = true)
                    onSaved(saved)
                }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(saving = false, error = e.messageRes()) } }
        }
    }

    fun saveCategories(categories: List<String>) {
        state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            runCatching { api.setCategories(categories) }
                .onSuccess { cats -> state.update { it.copy(saving = false, editingCategories = false, categories = cats) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(saving = false, error = e.messageRes()) } }
        }
    }
}

data class AssetDetailState(
    val detail: AssetDetail? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
    /** Last work order opened from this screen (maintenance or fault), for the confirmation. */
    val opened: WorkOrder? = null,
    val reporting: Boolean = false,
)

/** Web detail by id, or mobile scan result by code. */
class AssetDetailViewModel(
    private val idOrCode: String,
    private val byCode: Boolean,
    private val api: AssetsApi,
    private val changes: WorkOrderChanges,
) : ViewModel() {
    private val state = MutableStateFlow(AssetDetailState())
    val uiState: StateFlow<AssetDetailState> = state.asStateFlow()

    init {
        load()
        viewModelScope.launch { changes.flow.collect { load(silent = true) } }
    }

    fun load(silent: Boolean = false) {
        if (!silent) state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { state.value.detail?.asset?.id?.let { api.get(it) } ?: if (byCode) api.byCode(idOrCode) else api.get(idOrCode) }
                .onSuccess { d -> state.update { it.copy(detail = d, loading = false, error = null) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = if (silent) it.error else e.messageRes()) } }
        }
    }

    fun openMaintenance() = act { api.openMaintenance(it) }

    fun showReport(open: Boolean) = state.update { it.copy(reporting = open, error = null) }

    fun reportFault(description: String, urgent: Boolean) = act { api.reportFault(it, description.trim(), urgent) }

    fun clearOpened() = state.update { it.copy(opened = null) }

    private fun act(block: suspend (String) -> WorkOrder) {
        val id = state.value.detail?.asset?.id ?: return
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { block(id) }
                .onSuccess { wo ->
                    state.update { it.copy(busy = false, opened = wo, reporting = false) }
                    changes.notifyChanged()
                }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(busy = false, error = e.messageRes()) } }
        }
    }
}
