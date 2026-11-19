package com.fieldos.core.stock

import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Figma: Depo ve stok. [levels]: warehouse id -> quantity (only warehouses the viewer sees). */
@Serializable
data class StockItem(
    val id: String,
    val code: String,
    val name: String,
    val category: String = "",
    val unit: String = "adet",
    @SerialName("unit_price") val unitPrice: Double? = null,
    @SerialName("min_levels") val minLevels: Map<String, Double> = emptyMap(),
    val active: Boolean = true,
    val levels: Map<String, Double> = emptyMap(),
    val total: Double = 0.0,
    @SerialName("min_total") val minTotal: Double = 0.0,
    /** ok | low | critical | empty | none */
    val status: String = "none",
)

@Serializable
data class StockItemInput(
    val code: String,
    val name: String,
    val category: String = "",
    val unit: String = "adet",
    @SerialName("unit_price") val unitPrice: Double? = null,
    @SerialName("min_levels") val minLevels: Map<String, Double> = emptyMap(),
    val active: Boolean = true,
)

@Serializable
data class Warehouse(
    val id: String,
    val name: String,
    /** main | site | vehicle */
    val kind: String,
    @SerialName("vehicle_id") val vehicleId: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("manager_uid") val managerUid: String? = null,
    val location: String = "",
    val active: Boolean = true,
    val items: Int = 0,
    val value: Double = 0.0,
    val critical: Int = 0,
)

@Serializable
data class WarehouseInput(
    val name: String,
    val kind: String = "main",
    @SerialName("manager_uid") val managerUid: String? = null,
    val location: String = "",
)

@Serializable
data class StockMove(
    val id: String,
    @SerialName("at") val atIso: String,
    /** receipt | issue | transfer | count | use | return */
    val kind: String,
    @SerialName("item_id") val itemId: String,
    val qty: Double,
    @SerialName("by_uid") val byUid: String = "",
    @SerialName("from_wh") val fromWh: String? = null,
    @SerialName("to_wh") val toWh: String? = null,
    @SerialName("work_order_id") val workOrderId: String? = null,
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("doc_no") val docNo: String? = null,
    @SerialName("unit_price") val unitPrice: Double? = null,
    val note: String = "",
)

@Serializable
data class ItemDetail(val item: StockItem, val moves: List<StockMove>)

@Serializable
data class StockLine(
    @SerialName("item_id") val itemId: String,
    val qty: Double,
    @SerialName("unit_price") val unitPrice: Double? = null,
)

@Serializable
data class MoveInput(
    val kind: String,
    @SerialName("warehouse_id") val warehouseId: String,
    @SerialName("to_warehouse_id") val toWarehouseId: String? = null,
    @SerialName("doc_no") val docNo: String? = null,
    val note: String = "",
    val lines: List<StockLine>,
)

@Serializable
data class RequestLine(@SerialName("item_id") val itemId: String, val qty: Double, val approved: Double? = null)

@Serializable
data class StockRequest(
    val id: String,
    val number: String,
    @SerialName("requester_uid") val requesterUid: String,
    @SerialName("source_wh") val sourceWh: String,
    @SerialName("target_wh") val targetWh: String,
    @SerialName("work_order_id") val workOrderId: String? = null,
    val lines: List<RequestLine>,
    /** pending | approved | delivered | rejected | cancelled */
    val status: String,
    val note: String = "",
    @SerialName("created_at") val createdAtIso: String,
    @SerialName("decision_note") val decisionNote: String = "",
)

@Serializable
data class RequestInput(
    @SerialName("source_warehouse_id") val sourceWarehouseId: String,
    @SerialName("target_warehouse_id") val targetWarehouseId: String? = null,
    @SerialName("work_order_id") val workOrderId: String? = null,
    val note: String = "",
    val lines: List<StockLine>,
)

@Serializable
data class Decision(val approve: Boolean, val deliver: Boolean = false, val note: String = "", val lines: List<StockLine> = emptyList())

@Serializable
data class MaterialLine(
    @SerialName("item_id") val itemId: String,
    val name: String,
    val unit: String,
    val qty: Double,
    @SerialName("unit_price") val unitPrice: Double? = null,
    @SerialName("warehouse_id") val warehouseId: String? = null,
)

@Serializable
data class MaterialsInput(@SerialName("warehouse_id") val warehouseId: String? = null, val lines: List<StockLine>)

@Serializable
data class StockSummary(
    val critical: Int = 0,
    val empty: Int = 0,
    @SerialName("pending_requests") val pendingRequests: Int = 0,
    @SerialName("month_consumption") val monthConsumption: Double = 0.0,
    @SerialName("stock_value") val stockValue: Double = 0.0,
)

@Serializable
data class ConsumptionRow(
    val key: String,
    val label: String,
    val qty: Double,
    val unit: String = "",
    @SerialName("work_orders") val workOrders: Int = 0,
    val value: Double = 0.0,
    @SerialName("previous_value") val previousValue: Double = 0.0,
    @SerialName("top_team") val topTeam: String? = null,
)

interface StockApi {
    suspend fun summary(): StockSummary
    suspend fun items(): List<StockItem>
    suspend fun item(id: String): ItemDetail
    suspend fun createItem(input: StockItemInput): StockItem
    suspend fun updateItem(id: String, input: StockItemInput): StockItem
    suspend fun warehouses(): List<Warehouse>
    suspend fun createWarehouse(input: WarehouseInput): Warehouse
    suspend fun record(input: MoveInput): List<StockMove>
    suspend fun moves(limit: Int = 100): List<StockMove>
    suspend fun requests(status: String? = null): List<StockRequest>
    suspend fun createRequest(input: RequestInput): StockRequest
    suspend fun decide(id: String, decision: Decision): StockRequest
    suspend fun cancel(id: String): StockRequest
    suspend fun deliver(id: String): StockRequest
    suspend fun materials(workOrderId: String): List<MaterialLine>
    suspend fun use(workOrderId: String, input: MaterialsInput): List<MaterialLine>
    suspend fun correct(workOrderId: String, input: MaterialsInput): List<MaterialLine>
    suspend fun consumption(month: String?, group: String): List<ConsumptionRow>
    suspend fun consumptionCsv(month: String?, group: String): ByteArray
}

class HttpStockApi(private val api: ApiClient) : StockApi {
    override suspend fun summary(): StockSummary = api.send { url("v1/stock/summary") }.body()
    override suspend fun items(): List<StockItem> = api.send { url("v1/stock/items") }.body()
    override suspend fun item(id: String): ItemDetail = api.send { url("v1/stock/items/$id") }.body()
    override suspend fun createItem(input: StockItemInput): StockItem =
        api.send { method = HttpMethod.Post; url("v1/stock/items"); setBody(input) }.body()
    override suspend fun updateItem(id: String, input: StockItemInput): StockItem =
        api.send { method = HttpMethod.Put; url("v1/stock/items/$id"); setBody(input) }.body()
    override suspend fun warehouses(): List<Warehouse> = api.send { url("v1/stock/warehouses") }.body()
    override suspend fun createWarehouse(input: WarehouseInput): Warehouse =
        api.send { method = HttpMethod.Post; url("v1/stock/warehouses"); setBody(input) }.body()
    override suspend fun record(input: MoveInput): List<StockMove> =
        api.send { method = HttpMethod.Post; url("v1/stock/moves"); setBody(input) }.body()
    override suspend fun moves(limit: Int): List<StockMove> = api.send { url("v1/stock/moves"); parameter("limit", limit) }.body()
    override suspend fun requests(status: String?): List<StockRequest> =
        api.send { url("v1/stock/requests"); status?.let { parameter("status", it) } }.body()
    override suspend fun createRequest(input: RequestInput): StockRequest =
        api.send { method = HttpMethod.Post; url("v1/stock/requests"); setBody(input) }.body()
    override suspend fun decide(id: String, decision: Decision): StockRequest =
        api.send { method = HttpMethod.Post; url("v1/stock/requests/$id/decision"); setBody(decision) }.body()
    override suspend fun deliver(id: String): StockRequest =
        api.send { method = HttpMethod.Post; url("v1/stock/requests/$id/deliver") }.body()
    override suspend fun cancel(id: String): StockRequest =
        api.send { method = HttpMethod.Post; url("v1/stock/requests/$id/cancel") }.body()
    override suspend fun materials(workOrderId: String): List<MaterialLine> = api.send { url("v1/work-orders/$workOrderId/materials") }.body()
    override suspend fun use(workOrderId: String, input: MaterialsInput): List<MaterialLine> =
        api.send { method = HttpMethod.Post; url("v1/work-orders/$workOrderId/materials"); setBody(input) }.body()
    override suspend fun correct(workOrderId: String, input: MaterialsInput): List<MaterialLine> =
        api.send { method = HttpMethod.Put; url("v1/work-orders/$workOrderId/materials"); setBody(input) }.body()
    override suspend fun consumption(month: String?, group: String): List<ConsumptionRow> =
        api.send { url("v1/stock/consumption"); month?.let { parameter("month", it) }; parameter("group", group) }.body()
    override suspend fun consumptionCsv(month: String?, group: String): ByteArray =
        api.send { url("v1/stock/consumption.csv"); month?.let { parameter("month", it) }; parameter("group", group) }.readRawBytes()
}

/** "12", "2,5" — quantities without trailing zeros, Turkish decimal comma. */
fun Double.qty(): String {
    val r = kotlin.math.round(this * 1000) / 1000
    return if (r == kotlin.math.floor(r)) r.toLong().toString() else r.toString().replace('.', ',')
}

/** "₺1.850" for whole liras, "₺312,50" with kuruş. */
fun Double.lira(): String {
    val cents = kotlin.math.round(kotlin.math.abs(this) * 100).toLong()
    val digits = (cents / 100).toString().reversed().chunked(3).joinToString(".").reversed()
    val kurus = cents % 100
    return (if (this < 0 && cents > 0) "−₺" else "₺") + digits + if (kurus == 0L) "" else "," + kurus.toString().padStart(2, '0')
}
