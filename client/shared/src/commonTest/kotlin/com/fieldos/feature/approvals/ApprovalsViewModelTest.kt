package com.fieldos.feature.approvals

import com.fieldos.core.dashboard.Approvals
import com.fieldos.core.dashboard.Dashboard
import com.fieldos.core.dashboard.DashboardApi
import com.fieldos.core.dashboard.DashboardPeriod
import com.fieldos.core.dashboard.PendingItem
import com.fieldos.core.dashboard.PendingKind
import com.fieldos.core.dashboard.TeamRef
import com.fieldos.core.dashboard.WorkRef
import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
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
import com.fieldos.feature.workorders.WorkOrderChanges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private fun ref(id: String, status: WorkOrderStatus, teamId: String? = null) = WorkRef(
    id = id, number = "WO-$id", title = "İş $id", status = status, priority = Priority.HIGH,
    region = "Kadıköy", slaDueAtIso = "2026-10-05T18:00:00Z", teamId = teamId,
)

private class FakeApis : DashboardApi, WorkOrdersApi {
    var items = listOf(
        PendingItem(PendingKind.Blocked, ref("1", WorkOrderStatus.BLOCKED, "t1"), reason = "Parça yok", resumeTo = WorkOrderStatus.ACCEPTED),
        PendingItem(PendingKind.Review, ref("2", WorkOrderStatus.PENDING_REVIEW, "t1"), reason = "Bitti"),
        PendingItem(PendingKind.Rejected, ref("3", WorkOrderStatus.REJECTED, "t1"), suggestedTeam = TeamRef("t3", "Ataşehir")),
    )
    val transitions = mutableListOf<Triple<String, WorkOrderStatus, String?>>()
    val assigned = mutableListOf<Pair<String, String?>>()
    val teamList = listOf(
        Team("t1", "Kadıköy Arıza", region = "Kadıköy", memberUids = listOf("u1"), activeWorkOrders = 0),
        Team("t2", "Kadıköy Bakım", region = "Kadıköy", memberUids = listOf("u2"), activeWorkOrders = 3),
        Team("t3", "Ataşehir", region = "Ataşehir", memberUids = listOf("u3"), activeWorkOrders = 5),
        Team("t4", "Boş ekip", region = "Kadıköy"),
        Team("t5", "Moda", region = "Kadıköy", memberUids = listOf("u5"), activeWorkOrders = 1),
    )

    private fun remove(id: String) { items = items.filterNot { it.workOrder.id == id } }

    override suspend fun dashboard(period: DashboardPeriod): Dashboard = error("unused")
    override suspend fun approvals() = Approvals(mapOf("all" to items.size), items)
    override suspend fun list(filter: WorkOrderFilter, cursor: String?, limit: Int) = WorkOrderPage(emptyList())
    override suspend fun summary() = WorkOrderSummary(0, 0, 0, 0)
    override suspend fun get(id: String): WorkOrder = error("unused")
    override suspend fun history(id: String) = emptyList<WorkOrderEvent>()
    override suspend fun create(request: CreateWorkOrderRequest): WorkOrder = error("unused")
    override suspend fun assign(id: String, teamId: String?, assigneeIds: List<String>, expectedVersion: Int): WorkOrder {
        assigned += id to teamId
        remove(id)
        return stub(id, WorkOrderStatus.ASSIGNED)
    }
    override suspend fun transition(id: String, to: WorkOrderStatus, expected: WorkOrderStatus?, reason: String?): WorkOrder {
        transitions += Triple(id, to, reason)
        remove(id)
        return stub(id, to)
    }
    override suspend fun teams() = teamList
    override suspend fun members() = emptyList<Member>()

    private fun stub(id: String, status: WorkOrderStatus) = WorkOrder(
        id = id, number = "WO-$id", title = "İş", priority = Priority.HIGH, status = status,
        location = WorkOrderLocation("Moda"), slaDueAtIso = "2026-10-05T18:00:00Z",
        createdAtIso = "2026-10-05T08:00:00Z", updatedAtIso = "2026-10-05T08:00:00Z",
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class ApprovalsViewModelTest {
    private val api = FakeApis()

    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun vm() = ApprovalsViewModel(api, api, WorkOrderChanges())

    @Test
    fun tabsFilterByKindAndRejectedCountsAsUnassigned() {
        val vm = vm()
        assertEquals(listOf("1", "2", "3"), vm.uiState.value.visible.map { it.workOrder.id })
        vm.selectTab(ApprovalTab.Unassigned)
        assertEquals(listOf("3"), vm.uiState.value.visible.map { it.workOrder.id })
        assertEquals("3", vm.uiState.value.selected?.workOrder?.id)
    }

    @Test
    fun candidatesPutSuggestionFirstThenSameRegionAndSkipTheRejectingAndEmptyTeams() {
        val vm = vm()
        val rejected = vm.uiState.value.visible.last()
        assertEquals(listOf("t3", "t5", "t2"), vm.uiState.value.candidates(rejected).map { it.id })
    }

    @Test
    fun blockedWorkResumesAtTheStepItStoppedAndTheNextDecisionIsSelected() {
        val vm = vm()
        vm.resume()
        assertEquals(Triple("1", WorkOrderStatus.ACCEPTED, null), api.transitions.single())
        assertEquals("2", vm.uiState.value.selected?.workOrder?.id)
    }

    @Test
    fun sendBackCarriesTheNoteAndAssignUsesTheChosenTeam() {
        val vm = vm()
        vm.select(vm.uiState.value.visible[1])
        vm.sendBack("Fotoğraf eksik")
        assertEquals(Triple("2", WorkOrderStatus.IN_PROGRESS, "Fotoğraf eksik"), api.transitions.single())
        vm.selectTab(ApprovalTab.Unassigned)
        vm.assign(api.teamList[1])
        assertEquals(listOf<Pair<String, String?>>("3" to "t2"), api.assigned)
    }
}
