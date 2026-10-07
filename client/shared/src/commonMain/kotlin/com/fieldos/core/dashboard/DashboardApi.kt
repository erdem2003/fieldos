package com.fieldos.core.dashboard

import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.url
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@Serializable
enum class DashboardPeriod {
    @SerialName("today") Today,
    @SerialName("7d") Week,
    @SerialName("30d") Month,
}

@OptIn(ExperimentalTime::class)
@Serializable
data class WorkRef(
    val id: String,
    val number: String,
    val title: String,
    val status: WorkOrderStatus,
    val priority: Priority,
    val region: String? = null,
    val address: String = "",
    @SerialName("sla_due_at") val slaDueAtIso: String,
    val version: Int = 1,
    @SerialName("team_id") val teamId: String? = null,
) {
    val slaDueAt: Instant get() = Instant.parse(slaDueAtIso)
}

@Serializable
data class TeamRef(
    val id: String,
    val name: String,
    val region: String? = null,
    @SerialName("leader_uid") val leaderUid: String? = null,
    @SerialName("member_uids") val memberUids: List<String> = emptyList(),
    @SerialName("active_work_orders") val activeWorkOrders: Int = 0,
)

@Serializable
enum class TeamState {
    @SerialName("available") Available,
    @SerialName("assigned") Assigned,
    @SerialName("on_the_way") OnTheWay,
    @SerialName("in_progress") InProgress,
    @SerialName("blocked") Blocked,
}

@Serializable
data class TeamCard(
    val team: TeamRef,
    val state: TeamState,
    val current: WorkRef? = null,
    @SerialName("done_today") val doneToday: Int = 0,
    @SerialName("planned_today") val plannedToday: Int = 0,
)

@Serializable
enum class PendingKind {
    @SerialName("unassigned") Unassigned,
    @SerialName("rejected") Rejected,
    @SerialName("blocked") Blocked,
    @SerialName("review") Review,
}

@OptIn(ExperimentalTime::class)
@Serializable
data class PendingItem(
    val kind: PendingKind,
    @SerialName("work_order") val workOrder: WorkRef,
    /** Block / reject reason, or the technician's note when sent for review. */
    val reason: String? = null,
    @SerialName("suggested_team") val suggestedTeam: TeamRef? = null,
    @SerialName("reason_by") val reasonBy: String? = null,
    @SerialName("since") val sinceIso: String? = null,
    /** Blocked work: the step it continues from. */
    @SerialName("resume_to") val resumeTo: WorkOrderStatus? = null,
) {
    val since: Instant? get() = sinceIso?.let(Instant::parse)
}

/** Figma: Onay bekleyenler. Counts: `all`, `review`, `blocked`, `unassigned` (rejected included). */
@Serializable
data class Approvals(val counts: Map<String, Int> = emptyMap(), val items: List<PendingItem> = emptyList())

@Serializable
data class Dashboard(
    @SerialName("user_name") val userName: String = "",
    val period: DashboardPeriod,
    val open: Int,
    @SerialName("sla_risk") val slaRisk: Int,
    @SerialName("sla_risk_critical") val slaRiskCritical: Int,
    val completed: Int,
    @SerialName("completed_today") val completedToday: Int = 0,
    @SerialName("avg_response_minutes") val avgResponseMinutes: Int? = null,
    @SerialName("teams_in_field") val teamsInField: Int,
    @SerialName("teams_total") val teamsTotal: Int,
    @SerialName("teams_available") val teamsAvailable: Int,
    val teams: List<TeamCard> = emptyList(),
    val pending: List<PendingItem> = emptyList(),
    val upkeep: Upkeep = Upkeep(),
)

/** Figma: Dashboard / Bakım ve belgeler. Equipment within 14 days, vehicles within 30 days count as due. */
@Serializable
data class Upkeep(
    @SerialName("assets_overdue") val assetsOverdue: Int = 0,
    @SerialName("assets_due") val assetsDue: Int = 0,
    @SerialName("vehicles_overdue") val vehiclesOverdue: Int = 0,
    @SerialName("vehicles_due") val vehiclesDue: Int = 0,
) {
    val any: Boolean get() = assetsOverdue + assetsDue + vehiclesOverdue + vehiclesDue > 0
}

interface DashboardApi {
    suspend fun dashboard(period: DashboardPeriod): Dashboard
    suspend fun approvals(): Approvals
}

class HttpDashboardApi(private val api: ApiClient) : DashboardApi {
    override suspend fun dashboard(period: DashboardPeriod): Dashboard = api.send {
        url("v1/dashboard")
        parameter("period", when (period) { DashboardPeriod.Today -> "today"; DashboardPeriod.Week -> "7d"; DashboardPeriod.Month -> "30d" })
    }.body()

    override suspend fun approvals(): Approvals = api.send { url("v1/approvals") }.body()
}
