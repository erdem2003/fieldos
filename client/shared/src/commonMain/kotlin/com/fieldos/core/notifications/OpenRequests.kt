package com.fieldos.core.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Something a tapped notification wants to show. */
sealed interface OpenTarget {
    data class WorkOrder(val id: String) : OpenTarget
    data class Conversation(val id: String) : OpenTarget
}

/** Hand-off from the platform (notification tap) to the UI, which consumes it once. */
object OpenRequests {
    private val pending = MutableStateFlow<OpenTarget?>(null)
    val target: StateFlow<OpenTarget?> = pending.asStateFlow()

    fun open(target: OpenTarget) { pending.value = target }

    fun consume() { pending.value = null }

    /** Push data keys (FCM `data`): conversationId wins over workOrderId. */
    fun fromPushData(conversationId: String?, workOrderId: String?): OpenTarget? = when {
        !conversationId.isNullOrBlank() -> OpenTarget.Conversation(conversationId)
        !workOrderId.isNullOrBlank() -> OpenTarget.WorkOrder(workOrderId)
        else -> null
    }
}
