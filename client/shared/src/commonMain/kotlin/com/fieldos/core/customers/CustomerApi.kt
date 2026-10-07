package com.fieldos.core.customers

import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Customer-facing progress (Figma: Talep detayı · Durum). */
@Serializable
enum class RequestStep {
    @SerialName("received") Received,
    @SerialName("assigned") Assigned,
    @SerialName("on_the_way") OnTheWay,
    @SerialName("in_progress") InProgress,
    @SerialName("completed") Completed,
    @SerialName("cancelled") Cancelled,
}

@Serializable
data class StepAt(val step: RequestStep, @SerialName("at") val atIso: String? = null)

/** A customer's request as they see it — never technicians, internal chat or field photos. */
@Serializable
data class CustomerRequest(
    val id: String,
    val number: String,
    val title: String,
    val description: String = "",
    val address: String = "",
    val urgent: Boolean = false,
    val step: RequestStep,
    val steps: List<StepAt> = emptyList(),
    @SerialName("due_at") val dueAtIso: String,
    @SerialName("created_at") val createdAtIso: String,
    @SerialName("team_name") val teamName: String? = null,
    @SerialName("completion_note") val completionNote: String? = null,
    @SerialName("photo_ids") val photoIds: List<String> = emptyList(),
    val rating: Int? = null,
    val comment: String? = null,
) {
    val open: Boolean get() = step != RequestStep.Completed && step != RequestStep.Cancelled
}

/** Customer extras on a work order, for the company side. */
@Serializable
data class RequestExtras(
    val urgent: Boolean = false,
    @SerialName("photo_ids") val photoIds: List<String> = emptyList(),
    val rating: Int? = null,
    val comment: String? = null,
)

fun requestPhotoPath(requestId: String, photoId: String) = "v1/customer-photos/$requestId/$photoId"

interface CustomerApi {
    suspend fun mine(): List<CustomerRequest>
    suspend fun get(id: String): CustomerRequest
    suspend fun create(title: String, description: String, address: String, urgent: Boolean): CustomerRequest
    suspend fun addPhoto(id: String, bytes: ByteArray, mimeType: String): CustomerRequest
    suspend fun rate(id: String, stars: Int, comment: String?): CustomerRequest
    /** Company side: null for work orders that are not customer requests. */
    suspend fun extras(workOrderId: String): RequestExtras?
}

class HttpCustomerApi(private val api: ApiClient) : CustomerApi {
    override suspend fun mine(): List<CustomerRequest> = api.send { url("v1/customer/requests") }.body()
    override suspend fun get(id: String): CustomerRequest = api.send { url("v1/customer/requests/$id") }.body()
    override suspend fun create(title: String, description: String, address: String, urgent: Boolean): CustomerRequest =
        api.send { method = HttpMethod.Post; url("v1/customer/requests"); setBody(NewRequest(title, description, address, urgent)) }.body()
    override suspend fun addPhoto(id: String, bytes: ByteArray, mimeType: String): CustomerRequest = api.send {
        method = HttpMethod.Post; url("v1/customer/requests/$id/photos"); contentType(ContentType.parse(mimeType)); setBody(bytes)
    }.body()
    override suspend fun rate(id: String, stars: Int, comment: String?): CustomerRequest =
        api.send { method = HttpMethod.Post; url("v1/customer/requests/$id/rating"); setBody(Rating(stars, comment)) }.body()
    override suspend fun extras(workOrderId: String): RequestExtras? =
        api.send { url("v1/work-orders/$workOrderId/customer") }.body<RequestExtras?>()
}

@Serializable
private data class NewRequest(val title: String, val description: String, val address: String, val urgent: Boolean)

@Serializable
private data class Rating(val stars: Int, val comment: String?)
