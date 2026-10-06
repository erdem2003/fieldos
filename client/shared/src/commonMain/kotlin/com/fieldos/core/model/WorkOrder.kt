package com.fieldos.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class Priority { CRITICAL, HIGH, MEDIUM, LOW }

/**
 * Work order lifecycle. The server is authoritative; the client uses [canTransitionTo] only to
 * decide which actions to offer and to reject obviously invalid offline transitions early.
 */
@Serializable
enum class WorkOrderStatus {
    CREATED, ASSIGNED, ACCEPTED, ON_THE_WAY, IN_PROGRESS, PENDING_REVIEW, COMPLETED,
    CANCELLED, REJECTED, BLOCKED;

    val isTerminal: Boolean get() = this == COMPLETED || this == CANCELLED

    fun canTransitionTo(target: WorkOrderStatus): Boolean = target in allowedTransitions.getValue(this)

    companion object {
        private val allowedTransitions: Map<WorkOrderStatus, Set<WorkOrderStatus>> = mapOf(
            CREATED to setOf(ASSIGNED, CANCELLED),
            ASSIGNED to setOf(ACCEPTED, REJECTED, ASSIGNED, CANCELLED),
            ACCEPTED to setOf(ON_THE_WAY, BLOCKED, CANCELLED),
            ON_THE_WAY to setOf(IN_PROGRESS, BLOCKED, CANCELLED),
            IN_PROGRESS to setOf(PENDING_REVIEW, BLOCKED, CANCELLED),
            PENDING_REVIEW to setOf(COMPLETED, IN_PROGRESS),
            BLOCKED to setOf(ACCEPTED, ON_THE_WAY, IN_PROGRESS, ASSIGNED, CANCELLED),
            REJECTED to setOf(ASSIGNED, CANCELLED),
            COMPLETED to emptySet(),
            CANCELLED to emptySet(),
        )
    }
}
