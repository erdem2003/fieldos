package com.fieldos.core.offline

import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiException
import com.fieldos.core.workorders.WorkOrderFilter
import com.fieldos.feature.workorders.FakeInspectionsApi
import com.fieldos.feature.workorders.FakeWorkOrdersApi
import com.fieldos.feature.workorders.MemoryKeyValueStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Wraps the fake API so tests can cut the connection. */
private class Flaky(val inner: FakeWorkOrdersApi) : com.fieldos.core.workorders.WorkOrdersApi by inner {
    var down = false
    private fun check() { if (down) throw ApiException.Network(RuntimeException("no route")) }
    override suspend fun list(filter: WorkOrderFilter, cursor: String?, limit: Int) = check().let { inner.list(filter, cursor, limit) }
    override suspend fun get(id: String) = check().let { inner.get(id) }
    override suspend fun transition(id: String, to: WorkOrderStatus, expected: WorkOrderStatus?, reason: String?) =
        check().let { inner.transition(id, to, expected, reason) }
}

class OfflineTasksTest {
    private val fake = FakeWorkOrdersApi()
    private val api = Flaky(fake)
    private val tasks = OfflineTasks(api, FakeInspectionsApi(api), MemoryKeyValueStore())
    private val all = WorkOrderFilter(statuses = WorkOrderStatus.entries.toSet())

    @Test
    fun savedTasksOpenWithoutAConnection() = runTest {
        tasks.list(all, 100)
        api.down = true
        assertEquals(listOf("wo-1"), tasks.list(all, 100).map { it.id })
        assertEquals(WorkOrderStatus.ASSIGNED, tasks.get("wo-1").status)
        assertTrue(tasks.status.value.offline)
    }

    @Test
    fun offlineChangesAreQueuedAndSentInOrder() = runTest {
        val wo = tasks.get("wo-1")
        api.down = true
        val accepted = tasks.transition(wo, WorkOrderStatus.ACCEPTED, null)
        val onTheWay = tasks.transition(accepted, WorkOrderStatus.ON_THE_WAY, null)
        assertEquals(WorkOrderStatus.ON_THE_WAY, onTheWay.status) // shown right away
        assertEquals(2, tasks.status.value.pending)
        api.down = false
        tasks.sync()
        assertEquals(listOf(WorkOrderStatus.ACCEPTED, WorkOrderStatus.ON_THE_WAY), fake.transitions.map { it.first })
        assertEquals(0, tasks.status.value.pending)
    }

    @Test
    fun serverWinsWhenTheJobChangedMeanwhile() = runTest {
        val wo = tasks.get("wo-1")
        api.down = true
        tasks.transition(wo, WorkOrderStatus.ACCEPTED, null)
        api.down = false
        fake.failNextTransition = ApiException.Conflict()
        fake.current = fake.current.copy(status = WorkOrderStatus.CANCELLED)
        tasks.sync()
        assertEquals(1, tasks.status.value.dropped)
        assertEquals(WorkOrderStatus.CANCELLED, tasks.get("wo-1").status)
    }
}
