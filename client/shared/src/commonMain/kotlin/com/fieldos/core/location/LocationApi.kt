package com.fieldos.core.location

import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Why the phone is (not) sharing; mirrors the server's location policy. */
@Serializable
enum class SharingReason {
    @SerialName("sharing") Sharing,
    @SerialName("paused") Paused,
    @SerialName("off_shift") OffShift,
    @SerialName("on_leave") OnLeave,
    @SerialName("no_active_work") NoActiveWork,
    @SerialName("not_field_role") NotFieldRole,
}

@OptIn(ExperimentalTime::class)
@Serializable
data class LocationPolicy(
    @SerialName("should_share") val shouldShare: Boolean,
    val reason: SharingReason,
    @SerialName("interval_seconds") val intervalSeconds: Int = 30,
    @SerialName("paused_at") val pausedAtIso: String? = null,
) {
    val pausedAt: Instant? get() = pausedAtIso?.let(Instant::parse)
}

@Serializable
data class LocationFix(
    val lat: Double,
    val lng: Double,
    @SerialName("accuracy_m") val accuracyM: Double? = null,
    /** ISO-8601; null = server time. */
    val at: String? = null,
)

@OptIn(ExperimentalTime::class)
@Serializable
data class LiveMember(
    val uid: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("team_id") val teamId: String? = null,
    val lat: Double,
    val lng: Double,
    @SerialName("accuracy_m") val accuracyM: Double? = null,
    @SerialName("at") val atIso: String,
    val stale: Boolean = false,
    val paused: Boolean = false,
    @SerialName("current_work_id") val currentWorkId: String? = null,
) {
    val at: Instant get() = Instant.parse(atIso)
}

@OptIn(ExperimentalTime::class)
@Serializable
data class MapWorkOrder(
    val id: String,
    val number: String,
    val title: String,
    val status: WorkOrderStatus,
    val priority: Priority,
    val region: String? = null,
    val address: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("assignee_ids") val assigneeIds: List<String> = emptyList(),
    @SerialName("sla_due_at") val slaDueAtIso: String,
) {
    val slaDueAt: Instant get() = Instant.parse(slaDueAtIso)
}

@Serializable
data class LiveSnapshot(
    val members: List<LiveMember> = emptyList(),
    @SerialName("work_orders") val workOrders: List<MapWorkOrder> = emptyList(),
)

interface LocationApi {
    suspend fun policy(): LocationPolicy
    /** Throws [com.fieldos.core.network.ApiException.Conflict] when sharing must stop. */
    suspend fun report(fix: LocationFix): LocationPolicy
    suspend fun pause(paused: Boolean): LocationPolicy
    suspend fun live(): LiveSnapshot
}

class HttpLocationApi(private val api: ApiClient) : LocationApi {
    override suspend fun policy(): LocationPolicy = api.send { url("v1/me/location-policy") }.body()

    override suspend fun report(fix: LocationFix): LocationPolicy =
        api.send { method = HttpMethod.Post; url("v1/me/location"); setBody(fix) }.body()

    override suspend fun pause(paused: Boolean): LocationPolicy =
        api.send { method = HttpMethod.Post; url("v1/me/location/pause"); setBody(PauseBody(paused)) }.body()

    override suspend fun live(): LiveSnapshot = api.send { url("v1/live") }.body()
}

@Serializable
private data class PauseBody(val paused: Boolean)
