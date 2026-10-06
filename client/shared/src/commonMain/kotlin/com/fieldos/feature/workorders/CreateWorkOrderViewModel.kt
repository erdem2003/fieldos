package com.fieldos.feature.workorders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.assets.Asset
import com.fieldos.core.model.Priority
import com.fieldos.core.workorders.CreateWorkOrderRequest
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderLocation
import com.fieldos.core.workorders.WorkOrdersApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

enum class WizardStep { Basics, Location, Priority, Assignment, Attachments, Review }

enum class WizardField { Title, Category, Address }

data class CreateWorkOrderState(
    val step: WizardStep = WizardStep.Basics,
    val title: String = "",
    val category: String = "",
    val description: String = "",
    val address: String = "",
    val region: String = "",
    val priority: Priority = Priority.MEDIUM,
    /** Optional: the asset the work is about (fills category and address). */
    val asset: Asset? = null,
    val assets: List<Asset> = emptyList(),
    val teams: List<Team> = emptyList(),
    /** null = do not assign yet. */
    val team: Team? = null,
    val invalid: Set<WizardField> = emptySet(),
    val submitting: Boolean = false,
    val error: StringResource? = null,
    val created: WorkOrder? = null,
)

class CreateWorkOrderViewModel(
    private val api: WorkOrdersApi,
    private val directory: WorkforceDirectory,
    private val changes: WorkOrderChanges,
    private val assets: suspend () -> List<Asset> = { emptyList() },
) : ViewModel() {

    private val state = MutableStateFlow(CreateWorkOrderState())
    val uiState: StateFlow<CreateWorkOrderState> = state.asStateFlow()

    init {
        viewModelScope.launch {
            val teams = directory.teams(refresh = true) // least busy first (server order)
            state.update { it.copy(teams = teams) }
        }
        viewModelScope.launch {
            val list = runCatching { assets() }.getOrDefault(emptyList())
            state.update { it.copy(assets = list) }
        }
    }

    fun edit(transform: (CreateWorkOrderState) -> CreateWorkOrderState) = state.update { transform(it).copy(error = null) }

    /** Picking an asset fills empty category and location fields from it. */
    fun selectAsset(asset: Asset?) = state.update { s ->
        if (asset == null) s.copy(asset = null)
        else s.copy(
            asset = asset,
            category = s.category.ifBlank { asset.category },
            address = s.address.ifBlank { asset.address },
            region = s.region.ifBlank { asset.region.orEmpty() },
            error = null,
        )
    }

    fun next() {
        val s = state.value
        val invalid = when (s.step) {
            WizardStep.Basics -> buildSet {
                if (s.title.trim().length < 3) add(WizardField.Title)
                if (s.category.trim().length < 2) add(WizardField.Category)
            }
            WizardStep.Location -> if (s.address.trim().length < 3) setOf(WizardField.Address) else emptySet()
            else -> emptySet()
        }
        state.update { it.copy(invalid = invalid) }
        if (invalid.isNotEmpty()) return
        if (s.step == WizardStep.Review) submit()
        else state.update { it.copy(step = WizardStep.entries[s.step.ordinal + 1]) }
    }

    fun back() = state.update { s -> s.copy(step = WizardStep.entries[(s.step.ordinal - 1).coerceAtLeast(0)], invalid = emptySet()) }

    fun reset() = state.update { CreateWorkOrderState(teams = it.teams) }

    private fun submit() {
        val s = state.value
        if (s.submitting) return
        state.update { it.copy(submitting = true, error = null) }
        viewModelScope.launch {
            runCatching {
                api.create(
                    CreateWorkOrderRequest(
                        title = s.title.trim(),
                        description = s.description.trim(),
                        category = s.category.trim(),
                        priority = s.priority,
                        location = WorkOrderLocation(s.address.trim(), s.region.trim().ifBlank { null }),
                        teamId = s.team?.id,
                        assigneeIds = s.team?.memberUids ?: emptyList(),
                        assetId = s.asset?.id,
                    ),
                )
            }.onSuccess { wo ->
                state.update { it.copy(submitting = false, created = wo) }
                changes.notifyChanged()
            }
                .onFailure { e -> state.update { it.copy(submitting = false, error = e.messageRes()) } }
        }
    }
}
