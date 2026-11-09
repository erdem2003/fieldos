package com.fieldos.core.workforce

import com.fieldos.core.network.ApiClient
import com.fieldos.core.session.Role
import com.fieldos.core.workorders.Team
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Computed by the server from leave, working hours and active work. */
@Serializable
enum class Presence {
    @SerialName("in_field") InField,
    @SerialName("available") Available,
    @SerialName("off_shift") OffShift,
    @SerialName("on_leave") OnLeave,
    @SerialName("sick") Sick,
}

@Serializable
enum class AvailabilityMode {
    @SerialName("schedule") Schedule,
    @SerialName("leave") Leave,
    @SerialName("sick") Sick,
}

/** "HH:MM" times; an end at or before the start means the shift ends after midnight. */
@Serializable
data class Shift(val start: String, val end: String)

@OptIn(ExperimentalTime::class)
@Serializable
data class WorkforceMember(
    val uid: String,
    @SerialName("display_name") val displayName: String,
    val email: String? = null,
    val role: Role,
    val skills: List<String> = emptyList(),
    /** Monday first; empty = no working hours set (always on shift). */
    val schedule: List<Shift?> = emptyList(),
    val availability: AvailabilityMode = AvailabilityMode.Schedule,
    @SerialName("availability_until") val availabilityUntilIso: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("active_work_orders") val activeWorkOrders: Int = 0,
    val presence: Presence = Presence.Available,
    val phone: String? = null,
    /** Set when the member uploaded a photo (Settings); see MemberAvatar. */
    @SerialName("photo_version") val photoVersion: Long? = null,
) {
    val availabilityUntil: Instant? get() = availabilityUntilIso?.let(Instant::parse)
}

@Serializable
data class WeekStats(
    val completed: Int,
    val active: Int,
    @SerialName("avg_completion_minutes") val avgCompletionMinutes: Int? = null,
    @SerialName("sla_met_ratio") val slaMetRatio: Double? = null,
)

@OptIn(ExperimentalTime::class)
@Serializable
data class WorkSummary(
    val id: String,
    val number: String,
    val title: String,
    val status: com.fieldos.core.model.WorkOrderStatus,
    @SerialName("updated_at") val updatedAtIso: String,
) {
    val updatedAt: Instant get() = Instant.parse(updatedAtIso)
}

@Serializable
data class MemberDetail(val member: WorkforceMember, val week: WeekStats, val history: List<WorkSummary>)

@Serializable
data class MemberUpdate(
    val skills: List<String>? = null,
    val schedule: List<Shift?>? = null,
    val availability: AvailabilityMode? = null,
    @SerialName("availability_until") val availabilityUntilIso: String? = null,
)

@Serializable
data class TeamInput(
    val name: String,
    val region: String?,
    val skills: List<String>,
    @SerialName("leader_uid") val leaderUid: String?,
    @SerialName("member_uids") val memberUids: List<String>,
)

@OptIn(ExperimentalTime::class)
@Serializable
data class PendingInvite(
    val code: String,
    val email: String,
    val role: Role,
    @SerialName("team_name") val teamName: String? = null,
    @SerialName("expires_at") val expiresAtIso: String,
) {
    val expiresAt: Instant get() = Instant.parse(expiresAtIso)
}

@Serializable
data class InviteRequest(
    val email: String,
    val role: Role,
    @SerialName("team_id") val teamId: String? = null,
)

@Serializable
data class CreatedInvite(val code: String, @SerialName("expires_at") val expiresAtIso: String)

interface WorkforceApi {
    suspend fun members(): List<WorkforceMember>
    suspend fun member(uid: String): MemberDetail
    suspend fun updateMember(uid: String, update: MemberUpdate): WorkforceMember
    suspend fun teams(): List<Team>
    suspend fun createTeam(input: TeamInput): Team
    suspend fun updateTeam(id: String, input: TeamInput): Team
    /** 409 while the team has open work orders. */
    suspend fun deleteTeam(id: String)
    suspend fun skills(): List<String>
    suspend fun setSkills(skills: List<String>): List<String>
    suspend fun invites(organizationId: String): List<PendingInvite>
    suspend fun invite(organizationId: String, request: InviteRequest): CreatedInvite
}

class HttpWorkforceApi(private val api: ApiClient) : WorkforceApi {
    override suspend fun members(): List<WorkforceMember> = api.send { url("v1/members") }.body()

    override suspend fun member(uid: String): MemberDetail = api.send { url("v1/members/$uid") }.body()

    override suspend fun updateMember(uid: String, update: MemberUpdate): WorkforceMember =
        api.send { method = HttpMethod.Patch; url("v1/members/$uid"); setBody(update) }.body()

    override suspend fun teams(): List<Team> = api.send { url("v1/teams") }.body()

    override suspend fun createTeam(input: TeamInput): Team =
        api.send { method = HttpMethod.Post; url("v1/teams"); setBody(input) }.body()

    override suspend fun updateTeam(id: String, input: TeamInput): Team =
        api.send { method = HttpMethod.Put; url("v1/teams/$id"); setBody(input) }.body()

    override suspend fun deleteTeam(id: String) {
        api.send { method = HttpMethod.Delete; url("v1/teams/$id") }
    }

    override suspend fun skills(): List<String> = api.send { url("v1/skills") }.body()

    override suspend fun setSkills(skills: List<String>): List<String> =
        api.send { method = HttpMethod.Put; url("v1/skills"); setBody(SkillsBody(skills)) }.body()

    override suspend fun invites(organizationId: String): List<PendingInvite> =
        api.send { url("v1/organizations/$organizationId/invites") }.body()

    override suspend fun invite(organizationId: String, request: InviteRequest): CreatedInvite =
        api.send { method = HttpMethod.Post; url("v1/organizations/$organizationId/invites"); setBody(request) }.body()
}

@Serializable
private data class SkillsBody(val skills: List<String>)
