package com.fieldos.core.assets

import com.fieldos.core.network.ApiClient
import com.fieldos.core.workorders.WorkOrder
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.ContentType
import io.ktor.client.request.parameter
import io.ktor.http.encodeURLPathPart
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class AssetStatus {
    @SerialName("active") Active,
    @SerialName("faulty") Faulty,
    @SerialName("maintenance") Maintenance,
    @SerialName("inactive") Inactive,
}

/** ok | due (within 14 days) | overdue | none (no date). */
@Serializable
enum class MaintenanceState {
    @SerialName("ok") Ok,
    @SerialName("due") Due,
    @SerialName("overdue") Overdue,
    @SerialName("none") None,
}

/** Figma: Ekipman. Dates are calendar days (`yyyy-MM-dd`). */
@Serializable
data class Asset(
    val id: String,
    /** Printed on the QR label, e.g. A-7QK2M. */
    val code: String,
    val name: String,
    val category: String,
    val status: AssetStatus = AssetStatus.Active,
    val serial: String? = null,
    val model: String? = null,
    val address: String = "",
    val region: String? = null,
    @SerialName("installed_at") val installedAt: LocalDate? = null,
    @SerialName("warranty_until") val warrantyUntil: LocalDate? = null,
    @SerialName("maintenance_interval_months") val maintenanceIntervalMonths: Int? = null,
    @SerialName("next_maintenance_at") val nextMaintenanceAt: LocalDate? = null,
    @SerialName("last_maintenance_at") val lastMaintenanceAt: LocalDate? = null,
    @SerialName("last_maintenance_work_order_id") val lastMaintenanceWorkOrderId: String? = null,
    @SerialName("pending_maintenance_work_order_id") val pendingMaintenanceWorkOrderId: String? = null,
    val maintenance: MaintenanceState = MaintenanceState.None,
    @SerialName("open_work_orders") val openWorkOrders: Int = 0,
)

/** Figma: Ekipman detayı · Fotoğraf ve belgeler. kind: photo | pdf. */
@OptIn(kotlin.time.ExperimentalTime::class)
@Serializable
data class AssetFile(
    val id: String,
    val name: String,
    val kind: String,
    val size: Long = 0,
    @SerialName("uploaded_by_name") val uploadedByName: String = "",
    @SerialName("uploaded_at") val uploadedAtIso: String,
) {
    val isPhoto: Boolean get() = kind == "photo"
    val uploadedAt: kotlin.time.Instant get() = kotlin.time.Instant.parse(uploadedAtIso)
}

fun assetFilePath(assetId: String, fileId: String) = "v1/assets/$assetId/files/$fileId"

@Serializable
data class AssetDetail(val asset: Asset, @SerialName("work_orders") val workOrders: List<WorkOrder> = emptyList())

/** Create / edit body. */
@Serializable
data class AssetInput(
    val name: String,
    val category: String,
    val status: AssetStatus = AssetStatus.Active,
    val serial: String? = null,
    val model: String? = null,
    val address: String = "",
    val region: String? = null,
    @SerialName("installed_at") val installedAt: LocalDate? = null,
    @SerialName("warranty_until") val warrantyUntil: LocalDate? = null,
    @SerialName("maintenance_interval_months") val maintenanceIntervalMonths: Int? = null,
    @SerialName("next_maintenance_at") val nextMaintenanceAt: LocalDate? = null,
)

interface AssetsApi {
    suspend fun list(): List<Asset>
    suspend fun get(id: String): AssetDetail
    /** QR scan or typed code. */
    suspend fun byCode(code: String): AssetDetail
    suspend fun create(input: AssetInput): Asset
    suspend fun update(id: String, input: AssetInput): Asset
    suspend fun openMaintenance(id: String): WorkOrder
    suspend fun reportFault(id: String, description: String, urgent: Boolean): WorkOrder
    suspend fun categories(): List<String>
    suspend fun setCategories(categories: List<String>): List<String>
    suspend fun files(id: String): List<AssetFile>
    /** image/jpeg, image/png (anyone who may see the asset) or application/pdf (managers). */
    suspend fun addFile(id: String, bytes: ByteArray, mimeType: String, name: String): AssetFile
    suspend fun fileBytes(id: String, fileId: String): ByteArray
    suspend fun deleteFile(id: String, fileId: String)
}

class HttpAssetsApi(private val api: ApiClient) : AssetsApi {
    override suspend fun list(): List<Asset> = api.send { url("v1/assets") }.body()
    override suspend fun get(id: String): AssetDetail = api.send { url("v1/assets/$id") }.body()
    override suspend fun byCode(code: String): AssetDetail = api.send { url("v1/assets/by-code/${code.trim().encodeURLPathPart()}") }.body()
    override suspend fun create(input: AssetInput): Asset =
        api.send { method = HttpMethod.Post; url("v1/assets"); setBody(input) }.body()
    override suspend fun update(id: String, input: AssetInput): Asset =
        api.send { method = HttpMethod.Put; url("v1/assets/$id"); setBody(input) }.body()
    override suspend fun openMaintenance(id: String): WorkOrder =
        api.send { method = HttpMethod.Post; url("v1/assets/$id/maintenance") }.body()
    override suspend fun reportFault(id: String, description: String, urgent: Boolean): WorkOrder =
        api.send { method = HttpMethod.Post; url("v1/assets/$id/faults"); setBody(FaultBody(description, urgent)) }.body()
    override suspend fun categories(): List<String> = api.send { url("v1/asset-categories") }.body<CategoriesBody>().categories
    override suspend fun setCategories(categories: List<String>): List<String> =
        api.send { method = HttpMethod.Put; url("v1/asset-categories"); setBody(CategoriesBody(categories)) }.body<CategoriesBody>().categories
    override suspend fun files(id: String): List<AssetFile> = api.send { url("v1/assets/$id/files") }.body()
    override suspend fun addFile(id: String, bytes: ByteArray, mimeType: String, name: String): AssetFile =
        api.send {
            method = HttpMethod.Post; url("v1/assets/$id/files"); parameter("name", name)
            contentType(ContentType.parse(mimeType)); setBody(bytes)
        }.body()
    override suspend fun fileBytes(id: String, fileId: String): ByteArray =
        api.send { url(assetFilePath(id, fileId)) }.body()
    override suspend fun deleteFile(id: String, fileId: String) {
        api.send { method = HttpMethod.Delete; url(assetFilePath(id, fileId)) }
    }
}

@Serializable
private data class FaultBody(val description: String, val urgent: Boolean)

@Serializable
private data class CategoriesBody(val categories: List<String>)
