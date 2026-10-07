package com.fieldos.core.offline

import com.fieldos.core.inspections.Checklist
import com.fieldos.core.inspections.InspectionsApi
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiException
import com.fieldos.core.settings.KeyValueStore
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderFilter
import com.fieldos.core.workorders.WorkOrderPage
import com.fieldos.core.workorders.WorkOrdersApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A change made without a connection, sent in order when the server is reachable again. */
@Serializable
data class PendingChange(
    val workOrderId: String,
    /** Status the job had on this phone when the change was made; the server rejects it if that moved on. */
    val expected: WorkOrderStatus,
    val to: WorkOrderStatus,
    val reason: String? = null,
    /** Set for "Onaya gönder": ticked checklist items (photos must already be uploaded). */
    val checked: List<String>? = null,
)

data class OfflineState(
    /** The last request failed for lack of a connection. */
    val offline: Boolean = false,
    val pending: Int = 0,
    /** Changes the server refused after reconnecting (the job had changed meanwhile); its state now shows. */
    val dropped: Int = 0,
    /** Last time the server answered (Figma: Bugün · "Son senkron"). */
    val lastOnlineEpochMs: Long? = null,
)

/**
 * Offline support for the technician's tasks (Figma: Feedback States / Offline, İşi tamamla).
 * Tasks seen online are kept on the phone; status changes and "Onaya gönder" made offline are queued
 * and replayed in order. The server stays authoritative: a queued change that no longer fits is dropped
 * and the server's state shown. Photos need a connection.
 */
class OfflineTasks(
    private val api: WorkOrdersApi,
    private val inspections: InspectionsApi,
    private val store: KeyValueStore,
    private val onSynced: () -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()
    private val state = MutableStateFlow(OfflineState(pending = loadQueue().size))
    val status: StateFlow<OfflineState> = state.asStateFlow()

    // ---- reads ---------------------------------------------------------------------------------

    suspend fun list(filter: WorkOrderFilter, limit: Int): List<WorkOrder> = online(
        { api.list(filter, limit = limit).items.also { items -> items.forEach(::cache); store.set(TASKS, json.encodeToString(items.map { it.id })) } },
        { cachedTasks().filter { filter.statuses.isEmpty() || it.status in filter.statuses } },
    )

    suspend fun get(id: String): WorkOrder = online({ api.get(id).also(::cache) }, { cached(id) ?: throw it })

    /** The checklist of a job (kept so the completion form opens without a connection). */
    suspend fun checklist(id: String): Checklist = online(
        { inspections.checklist(id).also { store.set(CHECKLIST + id, json.encodeToString(it)) } },
        { store.get(CHECKLIST + id)?.let { s -> runCatching { json.decodeFromString<Checklist>(s) }.getOrNull() } ?: throw it },
    )

    // ---- writes --------------------------------------------------------------------------------

    suspend fun transition(wo: WorkOrder, to: WorkOrderStatus, reason: String?): WorkOrder =
        write(wo, PendingChange(wo.id, wo.status, to, reason)) { api.transition(wo.id, to, expected = wo.status, reason = reason) }

    suspend fun complete(wo: WorkOrder, checked: List<String>, note: String): WorkOrder =
        write(wo, PendingChange(wo.id, wo.status, WorkOrderStatus.PENDING_REVIEW, note, checked)) { inspections.complete(wo.id, checked, note) }

    /** Sends queued changes in order; stops at the first one that still lacks a connection. */
    suspend fun sync() = lock.withLock {
        var queue = loadQueue()
        if (queue.isEmpty()) return@withLock
        var dropped = 0
        while (queue.isNotEmpty()) {
            val change = queue.first()
            try {
                val saved = if (change.checked != null) inspections.complete(change.workOrderId, change.checked, change.reason.orEmpty())
                else api.transition(change.workOrderId, change.to, expected = change.expected, reason = change.reason)
                cache(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException.Network) {
                state.update { it.copy(offline = true, pending = queue.size) }
                return@withLock
            } catch (_: Throwable) {
                // Conflict or a rule the server enforces (e.g. the job was reassigned): its state wins.
                dropped += queue.count { it.workOrderId == change.workOrderId }
                queue = queue.filterNot { it.workOrderId == change.workOrderId }
                runCatching { api.get(change.workOrderId) }.getOrNull()?.let(::cache)
                saveQueue(queue)
                continue
            }
            queue = queue.drop(1)
            saveQueue(queue)
        }
        state.update { it.copy(offline = false, pending = 0, dropped = it.dropped + dropped) }
        onSynced()
    }

    fun dismissDropped() = state.update { it.copy(dropped = 0) }

    /** Signing out must not leave one person's jobs (or their queued changes) for the next. */
    fun clear() {
        cachedIds().forEach { store.set(WO + it, null); store.set(CHECKLIST + it, null) }
        store.set(TASKS, null)
        store.set(QUEUE, null)
        state.value = OfflineState()
    }

    // ---- internals -----------------------------------------------------------------------------

    private suspend fun <T> online(call: suspend () -> T, fallback: (ApiException.Network) -> T): T = try {
        call().also {
            state.update { s -> s.copy(offline = false, lastOnlineEpochMs = nowMs()) }
            if (state.value.pending > 0) sync()
        }
    } catch (e: ApiException.Network) {
        state.update { it.copy(offline = true) }
        fallback(e)
    }

    private suspend fun write(wo: WorkOrder, change: PendingChange, call: suspend () -> WorkOrder): WorkOrder {
        // Queued changes for this job go first, so they arrive in the order they were made.
        if (loadQueue().none { it.workOrderId == wo.id }) {
            try {
                return call().also { cache(it); state.update { s -> s.copy(offline = false) } }
            } catch (e: ApiException.Network) {
                state.update { it.copy(offline = true) }
            }
        }
        val queue = loadQueue() + change
        saveQueue(queue)
        val local = wo.copy(status = change.to)
        cache(local)
        return local
    }

    private fun cache(wo: WorkOrder) {
        store.set(WO + wo.id, json.encodeToString(wo))
        val ids = cachedIds()
        if (wo.id !in ids) store.set(TASKS, json.encodeToString(ids + wo.id))
    }

    private fun cached(id: String): WorkOrder? = store.get(WO + id)?.let { runCatching { json.decodeFromString<WorkOrder>(it) }.getOrNull() }

    private fun cachedIds(): List<String> = store.get(TASKS)?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }.orEmpty()

    private fun cachedTasks(): List<WorkOrder> = cachedIds().mapNotNull(::cached)

    private fun loadQueue(): List<PendingChange> =
        store.get(QUEUE)?.let { runCatching { json.decodeFromString<List<PendingChange>>(it) }.getOrNull() }.orEmpty()

    private fun saveQueue(queue: List<PendingChange>) {
        store.set(QUEUE, if (queue.isEmpty()) null else json.encodeToString(queue))
        state.update { it.copy(pending = queue.size) }
    }

    private companion object {
        const val TASKS = "fieldos.offline.tasks"
        const val QUEUE = "fieldos.offline.queue"
        const val WO = "fieldos.offline.wo."
        const val CHECKLIST = "fieldos.offline.checklist."
    }
}

@OptIn(kotlin.time.ExperimentalTime::class)
private fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
