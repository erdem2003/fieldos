package com.fieldos.feature.workorders

import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiException
import com.fieldos.core.workorders.CreateWorkOrderRequest
import com.fieldos.core.workorders.Member
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderEvent
import com.fieldos.core.workorders.WorkOrderFilter
import com.fieldos.core.workorders.WorkOrderLocation
import com.fieldos.core.workorders.WorkOrderPage
import com.fieldos.core.workorders.WorkOrderSummary
import com.fieldos.core.workorders.WorkOrdersApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal fun workOrder(status: WorkOrderStatus, id: String = "wo-1") = WorkOrder(
    id = id, number = "IE-1001", title = "Trafo arızası", priority = Priority.HIGH, status = status,
    location = WorkOrderLocation("Atatürk Cd. 12"), slaDueAtIso = "2026-10-04T12:00:00Z",
    createdAtIso = "2026-10-04T08:00:00Z", updatedAtIso = "2026-10-04T08:00:00Z",
)

internal class MemoryKeyValueStore : com.fieldos.core.settings.KeyValueStore {
    private val values = mutableMapOf<String, String>()
    override fun get(key: String) = values[key]
    override fun set(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
}

internal class FakeInspectionsApi(private val api: WorkOrdersApi) : com.fieldos.core.inspections.InspectionsApi {
    val completed = mutableListOf<String>()
    override suspend fun templates() = emptyList<com.fieldos.core.inspections.ChecklistTemplate>()
    override suspend fun saveTemplates(templates: List<com.fieldos.core.inspections.ChecklistTemplate>) = templates
    override suspend fun checklist(workOrderId: String) = com.fieldos.core.inspections.Checklist()
    override suspend fun addPhoto(workOrderId: String, bytes: ByteArray, mimeType: String) = com.fieldos.core.inspections.CompletionReport()
    override suspend fun removePhoto(workOrderId: String, photoId: String) = com.fieldos.core.inspections.CompletionReport()
    override suspend fun complete(workOrderId: String, checked: List<String>, note: String): WorkOrder {
        completed += note
        return api.transition(workOrderId, WorkOrderStatus.PENDING_REVIEW, WorkOrderStatus.IN_PROGRESS, note)
    }
}

internal fun offlineTasks(api: WorkOrdersApi, store: MemoryKeyValueStore = MemoryKeyValueStore()) =
    com.fieldos.core.offline.OfflineTasks(api, FakeInspectionsApi(api), store)

internal class FakeWorkOrdersApi : WorkOrdersApi {
    var current = workOrder(WorkOrderStatus.ASSIGNED)
    val created = mutableListOf<CreateWorkOrderRequest>()
    val transitions = mutableListOf<Pair<WorkOrderStatus, String?>>()
    var failNextTransition: Throwable? = null
    val team = Team(id = "t1", name = "Ekip A", memberUids = listOf("u1", "u2"))

    override suspend fun list(filter: WorkOrderFilter, cursor: String?, limit: Int) =
        WorkOrderPage(listOf(current).filter { it.status in filter.statuses })
    override suspend fun summary() = WorkOrderSummary(1, 0, 0, 0)
    override suspend fun get(id: String) = current
    override suspend fun history(id: String) = emptyList<WorkOrderEvent>()
    override suspend fun create(request: CreateWorkOrderRequest): WorkOrder {
        created += request
        return workOrder(if (request.teamId != null) WorkOrderStatus.ASSIGNED else WorkOrderStatus.CREATED, "new")
    }
    override suspend fun assign(id: String, teamId: String?, assigneeIds: List<String>, expectedVersion: Int) = current
    override suspend fun transition(id: String, to: WorkOrderStatus, expected: WorkOrderStatus?, reason: String?): WorkOrder {
        failNextTransition?.let { failNextTransition = null; throw it }
        transitions += to to reason
        current = current.copy(status = to)
        return current
    }
    override suspend fun teams() = listOf(team)
    override suspend fun members() = emptyList<Member>()
}

@OptIn(ExperimentalCoroutinesApi::class)
class WorkOrderViewModelsTest {
    private val api = FakeWorkOrdersApi()
    private val changes = WorkOrderChanges()

    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test
    fun primaryActionFollowsStatus() {
        assertEquals(TaskAction.Accept, TaskAction.primaryFor(WorkOrderStatus.ASSIGNED))
        assertEquals(TaskAction.StartRoute, TaskAction.primaryFor(WorkOrderStatus.ACCEPTED))
        assertEquals(TaskAction.Arrived, TaskAction.primaryFor(WorkOrderStatus.ON_THE_WAY))
        assertEquals(TaskAction.Complete, TaskAction.primaryFor(WorkOrderStatus.IN_PROGRESS))
        assertEquals(TaskAction.Resume, TaskAction.primaryFor(WorkOrderStatus.BLOCKED))
        assertNull(TaskAction.primaryFor(WorkOrderStatus.PENDING_REVIEW))
        // Every offered action must be a valid transition.
        WorkOrderStatus.entries.forEach { s -> TaskAction.primaryFor(s)?.let { assertEquals(true, s.canTransitionTo(it.target), "$s -> $it") } }
    }

    @Test
    fun technicianWalksTheHappyPath() = runTest {
        val vm = TaskDetailViewModel("wo-1", offlineTasks(api), changes)
        vm.perform(TaskAction.Accept)
        vm.perform(TaskAction.StartRoute)
        vm.perform(TaskAction.Arrived)
        assertEquals(WorkOrderStatus.IN_PROGRESS, vm.uiState.value.workOrder?.status)
        vm.perform(TaskAction.Complete) // opens the completion form (checklist, photos, note); no transition yet
        assertEquals(TaskSheet.Complete, vm.uiState.value.sheet)
        assertEquals(WorkOrderStatus.IN_PROGRESS, vm.uiState.value.workOrder?.status)
    }

    @Test
    fun conflictReloadsServerVersion() = runTest {
        val vm = TaskDetailViewModel("wo-1", offlineTasks(api), changes)
        api.failNextTransition = ApiException.Conflict()
        api.current = api.current.copy(status = WorkOrderStatus.CANCELLED)
        vm.perform(TaskAction.Accept)
        assertEquals(WorkOrderStatus.CANCELLED, vm.uiState.value.workOrder?.status)
        assertNull(vm.uiState.value.primary)
    }

    @Test
    fun wizardValidatesAndCreatesWithTeam() = runTest {
        val vm = CreateWorkOrderViewModel(api, WorkforceDirectory(api), changes)
        vm.next()
        assertEquals(setOf(WizardField.Title, WizardField.Category), vm.uiState.value.invalid)
        vm.edit { it.copy(title = "Trafo arızası", category = "Arıza") }
        vm.next()
        assertEquals(WizardStep.Location, vm.uiState.value.step)
        vm.next()
        assertEquals(setOf(WizardField.Address), vm.uiState.value.invalid)
        vm.edit { it.copy(address = "Atatürk Cd. 12", priority = Priority.CRITICAL, team = api.team) }
        repeat(4) { vm.next() } // location → priority → assignment → attachments → review
        assertEquals(WizardStep.Review, vm.uiState.value.step)
        vm.next()
        assertEquals("new", vm.uiState.value.created?.id)
        val request = api.created.single()
        assertEquals("t1", request.teamId)
        assertEquals(listOf("u1", "u2"), request.assigneeIds)
        assertEquals(Priority.CRITICAL, request.priority)
    }
}
