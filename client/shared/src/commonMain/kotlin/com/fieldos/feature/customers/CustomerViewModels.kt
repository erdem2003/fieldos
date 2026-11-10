package com.fieldos.feature.customers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.customers.CustomerApi
import com.fieldos.core.customers.CustomerRequest
import com.fieldos.core.settings.PickedImage
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** A request was created or rated; lists reload. */
class CustomerChanges(workOrders: com.fieldos.feature.workorders.WorkOrderChanges? = null) {
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Own changes plus the live stream's work order hints (a team was assigned, is on the way...). */
    val flow: kotlinx.coroutines.flow.Flow<Unit> =
        if (workOrders == null) events else kotlinx.coroutines.flow.merge(events, workOrders.flow)
    fun notifyChanged() { events.tryEmit(Unit) }
}

data class RequestsState(
    val items: List<CustomerRequest> = emptyList(),
    val showClosed: Boolean = false,
    val loading: Boolean = true,
    val error: StringResource? = null,
) {
    val open: List<CustomerRequest> get() = items.filter { it.open }
    val closed: List<CustomerRequest> get() = items.filterNot { it.open }
}

/** Figma: Müşteri · Taleplerim. */
class CustomerRequestsViewModel(private val api: CustomerApi, changes: CustomerChanges) : ViewModel() {
    private val state = MutableStateFlow(RequestsState())
    val uiState: StateFlow<RequestsState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh() } }
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching { api.mine() }
                .onSuccess { r -> state.update { it.copy(items = r, loading = false, error = null) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun showClosed(closed: Boolean) = state.update { it.copy(showClosed = closed) }
}

data class NewRequestState(
    val title: String = "",
    val description: String = "",
    val address: String = "",
    val urgent: Boolean = false,
    val photos: List<PickedImage> = emptyList(),
    val sending: Boolean = false,
    val error: StringResource? = null,
    /** Id of the created request, to open it. */
    val created: String? = null,
) {
    val valid: Boolean get() = title.trim().length >= 3 && address.trim().length >= 3
}

/** Figma: Müşteri · Yeni talep. Photos are sent right after the request is created. */
class NewRequestViewModel(private val api: CustomerApi, private val changes: CustomerChanges) : ViewModel() {
    private val state = MutableStateFlow(NewRequestState())
    val uiState: StateFlow<NewRequestState> = state.asStateFlow()

    fun edit(block: (NewRequestState) -> NewRequestState) = state.update { block(it).copy(error = null) }

    fun addPhoto(image: PickedImage) = state.update { if (it.photos.size < 3) it.copy(photos = it.photos + image) else it }

    fun removePhoto(index: Int) = state.update { it.copy(photos = it.photos.filterIndexed { i, _ -> i != index }) }

    fun send() {
        val s = state.value
        if (!s.valid || s.sending) return
        state.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val created = api.create(s.title.trim(), s.description.trim(), s.address.trim(), s.urgent)
                s.photos.forEach { p -> runCatching { api.addPhoto(created.id, p.bytes, p.mimeType) } }
                created
            }
                .onSuccess { r -> state.value = NewRequestState(address = s.address, created = r.id); changes.notifyChanged() }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(sending = false, error = e.messageRes()) } }
        }
    }

    fun consumeCreated() = state.update { it.copy(created = null) }
}

data class RequestDetailState(
    val request: CustomerRequest? = null,
    val stars: Int = 0,
    val comment: String = "",
    val busy: Boolean = false,
    val error: StringResource? = null,
)

/** Figma: Müşteri · Talep detayı. */
class RequestDetailViewModel(private val id: String, private val api: CustomerApi, private val changes: CustomerChanges) : ViewModel() {
    private val state = MutableStateFlow(RequestDetailState())
    val uiState: StateFlow<RequestDetailState> = state.asStateFlow()

    init {
        load()
        // A team was assigned, is on the way...: the live stream's hints reach this screen too.
        viewModelScope.launch { changes.flow.collect { load() } }
    }

    fun load() {
        viewModelScope.launch {
            runCatching { api.get(id) }
                .onSuccess { r -> state.update { it.copy(request = r, error = null) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(error = e.messageRes()) } }
        }
    }

    fun setStars(stars: Int) = state.update { it.copy(stars = stars) }
    fun editComment(text: String) = state.update { it.copy(comment = text.take(1000)) }

    fun rate() {
        val s = state.value
        if (s.stars !in 1..5 || s.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { api.rate(id, s.stars, s.comment.trim().ifBlank { null }) }
                .onSuccess { r -> state.update { it.copy(request = r, busy = false) }; changes.notifyChanged() }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(busy = false, error = e.messageRes()) } }
        }
    }
}
