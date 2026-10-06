package com.fieldos.core.vehicles

import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class VehicleType {
    @SerialName("van") Van,
    @SerialName("light_commercial") LightCommercial,
    @SerialName("pickup") Pickup,
    @SerialName("crane_truck") CraneTruck,
    @SerialName("car") Car,
    @SerialName("other") Other,
}

@Serializable
enum class VehicleStatus {
    @SerialName("active") Active,
    @SerialName("in_service") InService,
    @SerialName("faulty") Faulty,
    @SerialName("inactive") Inactive,
}

/** The date that needs attention first. */
@Serializable
enum class DueKind {
    @SerialName("inspection") Inspection,
    @SerialName("insurance") Insurance,
    @SerialName("service") Service,
}

/** ok | due (within 30 days) | overdue | none (no date, or retired). */
@Serializable
enum class DueState {
    @SerialName("ok") Ok,
    @SerialName("due") Due,
    @SerialName("overdue") Overdue,
    @SerialName("none") None,
}

/** Figma: Araçlar. Dates are calendar days (`yyyy-MM-dd`). */
@Serializable
data class Vehicle(
    val id: String,
    val plate: String,
    val type: VehicleType = VehicleType.Other,
    val status: VehicleStatus = VehicleStatus.Active,
    @SerialName("make_model") val makeModel: String? = null,
    val year: Int? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("team_name") val teamName: String? = null,
    @SerialName("inspection_until") val inspectionUntil: LocalDate? = null,
    @SerialName("insurance_until") val insuranceUntil: LocalDate? = null,
    @SerialName("last_service_at") val lastServiceAt: LocalDate? = null,
    @SerialName("next_service_at") val nextServiceAt: LocalDate? = null,
    @SerialName("next_due_kind") val nextDueKind: DueKind? = null,
    @SerialName("next_due_at") val nextDueAt: LocalDate? = null,
    val due: DueState = DueState.None,
)

/** Create / edit body. */
@Serializable
data class VehicleInput(
    val plate: String,
    val type: VehicleType,
    val status: VehicleStatus,
    @SerialName("make_model") val makeModel: String? = null,
    val year: Int? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("inspection_until") val inspectionUntil: LocalDate? = null,
    @SerialName("insurance_until") val insuranceUntil: LocalDate? = null,
    @SerialName("last_service_at") val lastServiceAt: LocalDate? = null,
    @SerialName("next_service_at") val nextServiceAt: LocalDate? = null,
)

interface VehiclesApi {
    suspend fun list(): List<Vehicle>
    suspend fun create(input: VehicleInput): Vehicle
    suspend fun update(id: String, input: VehicleInput): Vehicle
}

class HttpVehiclesApi(private val api: ApiClient) : VehiclesApi {
    override suspend fun list(): List<Vehicle> = api.send { url("v1/vehicles") }.body()
    override suspend fun create(input: VehicleInput): Vehicle =
        api.send { method = HttpMethod.Post; url("v1/vehicles"); setBody(input) }.body()
    override suspend fun update(id: String, input: VehicleInput): Vehicle =
        api.send { method = HttpMethod.Put; url("v1/vehicles/$id"); setBody(input) }.body()
}
