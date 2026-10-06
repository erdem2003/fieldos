package com.fieldos.core.realtime

import com.fieldos.core.network.ApiClient
import com.fieldos.feature.workorders.WorkOrderChanges
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.coroutineScope
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps one Server-Sent Events connection to `/v1/stream` while signed in and turns its hints into
 * the app's existing refresh signals: work order changes reload lists, dashboard and map; location
 * and notification hints have their own flows. Reconnects with backoff.
 */
class LiveUpdates(private val api: ApiClient, private val changes: WorkOrderChanges) {
    private val location = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val notifications = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private val connectedState = MutableStateFlow(false)

    val locationHints: SharedFlow<Unit> get() = location
    val notificationHints: SharedFlow<Unit> get() = notifications
    /** Conversation id of a new message or read marker; empty after a reconnect (reload everything). */
    val messageHints: SharedFlow<String> get() = messages
    /** True while the stream is open; screens can relax their fallback polling. */
    val connected: StateFlow<Boolean> = connectedState.asStateFlow()

    /** Runs until cancelled (call from the signed-in scope). */
    suspend fun run() = coroutineScope {
        var backoff = 2.seconds
        var pendingChange: Job? = null
        while (true) {
            try {
                api.events("v1/stream") { type, data ->
                    connectedState.value = true
                    backoff = 2.seconds
                    when (type) {
                        // Several changes often arrive together (e.g. assign + accept): coalesce.
                        "work_order" -> if (pendingChange?.isActive != true) pendingChange = launch {
                            delay(300.milliseconds)
                            changes.notifyChanged()
                        }
                        "location" -> location.tryEmit(Unit)
                        "notifications" -> notifications.tryEmit(Unit)
                        "message", "message_read" -> messages.tryEmit(conversationId(data))
                    }
                }
            } catch (e: CancellationException) {
                connectedState.value = false
                throw e
            } catch (_: Throwable) {
                // Dropped or refused: fall through to reconnect.
            }
            connectedState.value = false
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(30.seconds)
            // Anything may have changed while disconnected.
            changes.notifyChanged()
            notifications.tryEmit(Unit)
            messages.tryEmit("")
        }
    }

    private fun conversationId(data: String): String = runCatching {
        ApiClient.ApiJson.parseToJsonElement(data).jsonObject["conversation_id"]?.jsonPrimitive?.content
    }.getOrNull().orEmpty()
}
