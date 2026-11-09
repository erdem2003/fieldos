package com.fieldos.core.workorders

import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@Serializable
data class WorkOrderLocation(
    val address: String,
    val region: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
)

@OptIn(ExperimentalTime::class)
@Serializable
data class WorkOrder(
    val id: String,
    val number: String,
    val title: String,
    val description: String = "",
    val category: String = "",
    val priority: Priority,
    val status: WorkOrderStatus,
    val location: WorkOrderLocation,
    @SerialName("sla_due_at") val slaDueAtIso: String,
    @SerialName("created_at") val createdAtIso: String,
    @SerialName("updated_at") val updatedAtIso: String,
    val source: String = "operations",
    @SerialName("asset_id") val assetId: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("assignee_ids") val assigneeIds: List<String> = emptyList(),
    val version: Int = 1,
) {
    val slaDueAt: Instant get() = Instant.parse(slaDueAtIso)
    val createdAt: Instant get() = Instant.parse(createdAtIso)
}

@Serializable
data class WorkOrderPage(val items: List<WorkOrder>, @SerialName("next_cursor") val nextCursor: String? = null)

@Serializable
data class WorkOrderSummary(
    val open: Int,
    @SerialName("sla_risk") val slaRisk: Int,
    val unassigned: Int,
    @SerialName("pending_review") val pendingReview: Int,
)

@OptIn(ExperimentalTime::class)
@Serializable
data class WorkOrderEvent(
    val type: String,
    @SerialName("actor_uid") val actorUid: String,
    @SerialName("at") val atIso: String,
    @SerialName("from_status") val fromStatus: WorkOrderStatus? = null,
    @SerialName("to_status") val toStatus: WorkOrderStatus? = null,
    val reason: String? = null,
) {
    val at: Instant get() = Instant.parse(atIso)
}

@Serializable
data class CreateWorkOrderRequest(
    val title: String,
    val description: String,
    val category: String,
    val priority: Priority,
    val location: WorkOrderLocation,
    @SerialName("sla_due_at") val slaDueAtIso: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("assignee_ids") val assigneeIds: List<String> = emptyList(),
    @SerialName("asset_id") val assetId: String? = null,
)

@Serializable
data class Member(
    val uid: String,
    @SerialName("display_name") val displayName: String,
    val email: String? = null,
    val role: String,
)

@Serializable
data class Team(
    val id: String,
    val name: String,
    val region: String? = null,
    val skills: List<String> = emptyList(),
    @SerialName("leader_uid") val leaderUid: String? = null,
    @SerialName("member_uids") val memberUids: List<String> = emptyList(),
    @SerialName("active_work_orders") val activeWorkOrders: Int = 0,
)

data class WorkOrderFilter(
    val statuses: Set<WorkOrderStatus> = emptySet(),
    val priority: Priority? = null,
    val teamId: String? = null,
    /** Server-side search (number, title, category, address, region); one page, no cursor. */
    val text: String? = null,
)

/** FieldOS work order and workforce endpoints (see API.md). */
interface WorkOrdersApi {
    suspend fun list(filter: WorkOrderFilter, cursor: String? = null, limit: Int = 25): WorkOrderPage
    suspend fun summary(): WorkOrderSummary
    suspend fun get(id: String): WorkOrder
    suspend fun history(id: String): List<WorkOrderEvent>
    suspend fun create(request: CreateWorkOrderRequest): WorkOrder
    suspend fun assign(id: String, teamId: String?, assigneeIds: List<String>, expectedVersion: Int): WorkOrder
    suspend fun transition(id: String, to: WorkOrderStatus, expected: WorkOrderStatus?, reason: String? = null): WorkOrder
    suspend fun teams(): List<Team>
    suspend fun members(): List<Member>
}

class HttpWorkOrdersApi(private val api: ApiClient) : WorkOrdersApi {
    override suspend fun list(filter: WorkOrderFilter, cursor: String?, limit: Int): WorkOrderPage =
        api.send {
            url("v1/work-orders")
            filter.statuses.forEach { parameter("status", it.name) }
            filter.priority?.let { parameter("priority", it.name) }
            filter.teamId?.let { parameter("team_id", it) }
            filter.text?.takeIf { it.isNotBlank() }?.let { parameter("q", it.trim()) }
            cursor?.let { parameter("cursor", it) }
            parameter("limit", limit)
        }.body()

    override suspend fun summary(): WorkOrderSummary = api.send { url("v1/work-orders/summary") }.body()

    override suspend fun get(id: String): WorkOrder = api.send { url("v1/work-orders/$id") }.body()

    override suspend fun history(id: String): List<WorkOrderEvent> = api.send { url("v1/work-orders/$id/history") }.body()

    override suspend fun create(request: CreateWorkOrderRequest): WorkOrder =
        api.send { method = HttpMethod.Post; url("v1/work-orders"); setBody(request) }.body()

    override suspend fun assign(id: String, teamId: String?, assigneeIds: List<String>, expectedVersion: Int): WorkOrder =
        api.send {
            method = HttpMethod.Post
            url("v1/work-orders/$id/assign")
            setBody(AssignBody(teamId, assigneeIds, expectedVersion))
        }.body()

    override suspend fun transition(id: String, to: WorkOrderStatus, expected: WorkOrderStatus?, reason: String?): WorkOrder =
        api.send {
            method = HttpMethod.Post
            url("v1/work-orders/$id/transitions")
            setBody(TransitionBody(to, expected, reason))
        }.body()

    override suspend fun teams(): List<Team> = api.send { url("v1/teams") }.body()

    override suspend fun members(): List<Member> = api.send { url("v1/members") }.body()
}

@Serializable
private data class AssignBody(
    @SerialName("team_id") val teamId: String?,
    @SerialName("assignee_ids") val assigneeIds: List<String>,
    @SerialName("expected_version") val expectedVersion: Int,
)

@Serializable
private data class TransitionBody(
    val to: WorkOrderStatus,
    @SerialName("expected_status") val expectedStatus: WorkOrderStatus?,
    val reason: String?,
)
