package com.fieldos.core.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkOrderStatusTest {

    @Test
    fun happyPathIsAllowed() {
        val path = listOf(
            WorkOrderStatus.CREATED, WorkOrderStatus.ASSIGNED, WorkOrderStatus.ACCEPTED,
            WorkOrderStatus.ON_THE_WAY, WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.PENDING_REVIEW,
            WorkOrderStatus.COMPLETED,
        )
        path.zipWithNext().forEach { (from, to) -> assertTrue(from.canTransitionTo(to), "$from -> $to") }
    }

    @Test
    fun cannotSkipSteps() {
        assertFalse(WorkOrderStatus.CREATED.canTransitionTo(WorkOrderStatus.IN_PROGRESS))
        assertFalse(WorkOrderStatus.ASSIGNED.canTransitionTo(WorkOrderStatus.COMPLETED))
    }

    @Test
    fun terminalStatesHaveNoExit() {
        WorkOrderStatus.entries.forEach {
            assertFalse(WorkOrderStatus.COMPLETED.canTransitionTo(it))
            assertFalse(WorkOrderStatus.CANCELLED.canTransitionTo(it))
        }
    }

    @Test
    fun reviewCanBeSentBack() {
        assertTrue(WorkOrderStatus.PENDING_REVIEW.canTransitionTo(WorkOrderStatus.IN_PROGRESS))
    }
}
