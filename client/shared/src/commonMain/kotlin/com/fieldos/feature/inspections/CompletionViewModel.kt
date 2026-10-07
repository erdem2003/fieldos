package com.fieldos.feature.inspections

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.inspections.ChecklistTemplate
import com.fieldos.core.inspections.CompletionReport
import com.fieldos.core.inspections.InspectionsApi
import com.fieldos.core.network.ApiException
import com.fieldos.core.settings.PickedImage
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.complete_invalid
import org.jetbrains.compose.resources.StringResource

data class CompletionState(
    val template: ChecklistTemplate? = null,
    val report: CompletionReport? = null,
    val checked: Set<String> = emptySet(),
    val note: String = "",
    val loading: Boolean = true,
    /** A photo is uploading or the report is being sent. */
    val busy: Boolean = false,
    val error: StringResource? = null,
    val done: Boolean = false,
) {
    val photoIds: List<String> get() = report?.photoIds.orEmpty()
    val minPhotos: Int get() = template?.minPhotos ?: 0
    val allChecked: Boolean get() = template?.items.orEmpty().all { it in checked }
    val canSend: Boolean get() = !busy && allChecked && photoIds.size >= minPhotos && note.isNotBlank()
}

/** Figma: Mobile · İşi tamamla — checklist, photos and the note, then the job goes to review. */
class CompletionViewModel(
    val workOrderId: String,
    private val api: InspectionsApi,
    private val changes: WorkOrderChanges,
    private val tasks: com.fieldos.core.offline.OfflineTasks,
) : ViewModel() {
    private val state = MutableStateFlow(CompletionState())
    val uiState: StateFlow<CompletionState> = state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { tasks.checklist(workOrderId) }
                .onSuccess { c ->
                    // A job sent back from review keeps what was filled in before.
                    val previous = c.report?.items.orEmpty().filter { it.done }.map { it.text }.toSet()
                    state.update { it.copy(template = c.template, report = c.report, checked = previous, note = c.report?.note.orEmpty(), loading = false) }
                }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun toggle(item: String) = state.update { s -> s.copy(checked = if (item in s.checked) s.checked - item else s.checked + item) }

    fun editNote(text: String) = state.update { it.copy(note = text.take(4000)) }

    fun addPhoto(image: PickedImage) = act { api.addPhoto(workOrderId, image.bytes, image.mimeType).also { r -> state.update { it.copy(report = r) } } }

    fun removePhoto(photoId: String) = act { api.removePhoto(workOrderId, photoId).also { r -> state.update { it.copy(report = r) } } }

    fun send() {
        val s = state.value
        if (!s.canSend) return
        act {
            // Without a connection this is queued and sent later (photos are already uploaded).
            tasks.complete(tasks.get(workOrderId), s.template?.items.orEmpty().filter { it in s.checked }, s.note.trim())
            state.update { it.copy(done = true) }
            changes.notifyChanged()
        }
    }

    private fun act(block: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { state.update { it.copy(busy = false) } }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    state.update { it.copy(busy = false, error = if (e is ApiException.Server && e.status == 422) Res.string.complete_invalid else e.messageRes()) }
                }
        }
    }
}
