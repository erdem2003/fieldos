package com.fieldos.core.inspections

import com.fieldos.core.network.ApiClient
import com.fieldos.core.workorders.WorkOrder
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Checklist for one category (Figma: Ayarlar · Kontrol listeleri). "Genel" applies when no category matches. */
@Serializable
data class ChecklistTemplate(
    val category: String,
    val items: List<String>,
    @SerialName("min_photos") val minPhotos: Int = 0,
)

@Serializable
data class CheckItem(val text: String, val done: Boolean)

/** What the technician filled in (Figma: İşi tamamla, Tamamlama raporu). */
@Serializable
data class CompletionReport(
    @SerialName("template_category") val templateCategory: String? = null,
    val items: List<CheckItem> = emptyList(),
    val note: String = "",
    @SerialName("photo_ids") val photoIds: List<String> = emptyList(),
    @SerialName("submitted_by") val submittedBy: String? = null,
    @SerialName("submitted_at") val submittedAtIso: String? = null,
)

@Serializable
data class Checklist(val template: ChecklistTemplate? = null, val report: CompletionReport? = null)

/** Photos need the session token, so screens load them through the image cache. */
fun completionPhotoPath(workOrderId: String, photoId: String) = "v1/work-orders/$workOrderId/photos/$photoId"

interface InspectionsApi {
    suspend fun templates(): List<ChecklistTemplate>
    suspend fun saveTemplates(templates: List<ChecklistTemplate>): List<ChecklistTemplate>
    suspend fun checklist(workOrderId: String): Checklist
    suspend fun addPhoto(workOrderId: String, bytes: ByteArray, mimeType: String): CompletionReport
    suspend fun removePhoto(workOrderId: String, photoId: String): CompletionReport
    suspend fun complete(workOrderId: String, checked: List<String>, note: String): WorkOrder
}

class HttpInspectionsApi(private val api: ApiClient) : InspectionsApi {
    override suspend fun templates(): List<ChecklistTemplate> =
        api.send { url("v1/checklist-templates") }.body<TemplatesBody>().templates
    override suspend fun saveTemplates(templates: List<ChecklistTemplate>): List<ChecklistTemplate> =
        api.send { method = HttpMethod.Put; url("v1/checklist-templates"); setBody(TemplatesBody(templates)) }.body<TemplatesBody>().templates
    override suspend fun checklist(workOrderId: String): Checklist = api.send { url("v1/work-orders/$workOrderId/checklist") }.body()
    override suspend fun addPhoto(workOrderId: String, bytes: ByteArray, mimeType: String): CompletionReport = api.send {
        method = HttpMethod.Post; url("v1/work-orders/$workOrderId/photos"); contentType(ContentType.parse(mimeType)); setBody(bytes)
    }.body()
    override suspend fun removePhoto(workOrderId: String, photoId: String): CompletionReport =
        api.send { method = HttpMethod.Delete; url("v1/work-orders/$workOrderId/photos/$photoId") }.body()
    override suspend fun complete(workOrderId: String, checked: List<String>, note: String): WorkOrder =
        api.send { method = HttpMethod.Post; url("v1/work-orders/$workOrderId/complete"); setBody(CompleteBody(checked, note)) }.body()
}

@Serializable
private data class TemplatesBody(val templates: List<ChecklistTemplate>)

@Serializable
private data class CompleteBody(val checked: List<String>, val note: String)
