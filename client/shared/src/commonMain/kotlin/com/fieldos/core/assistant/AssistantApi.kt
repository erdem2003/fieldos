package com.fieldos.core.assistant

import com.fieldos.core.network.ApiClient
import com.fieldos.core.workorders.WorkOrder
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One turn of the conversation; the browser keeps the history and sends it with each question. */
@Serializable
data class AssistantTurn(val role: String, val content: String)

@Serializable
data class AssistantAnswer(
    val answer: String,
    /** Work orders the answer mentions by number (WO-0019), for links. */
    @SerialName("work_orders") val workOrders: List<WorkOrder> = emptyList(),
    /** work_orders | teams | people | assets | vehicles | performance */
    val sources: List<String> = emptyList(),
    @SerialName("as_of") val asOfIso: String,
    val used: Int,
    val limit: Int,
)

@Serializable
data class AssistantStatus(val configured: Boolean, val used: Int, val limit: Int)

/** Figma: Web · İş emri detayı, "AI özeti". */
@Serializable
data class WorkOrderAiSummary(val summary: String, @SerialName("as_of") val asOfIso: String, val used: Int, val limit: Int)

interface AssistantApi {
    suspend fun status(): AssistantStatus
    suspend fun ask(turns: List<AssistantTurn>): AssistantAnswer
    /** One question of the daily limit; the server reuses it until the work order changes. */
    suspend fun summarize(workOrderId: String, language: String): WorkOrderAiSummary
}

class HttpAssistantApi(private val api: ApiClient) : AssistantApi {
    override suspend fun status(): AssistantStatus = api.send { url("v1/assistant/status") }.body()
    override suspend fun summarize(workOrderId: String, language: String): WorkOrderAiSummary =
        api.send { method = HttpMethod.Post; url("v1/assistant/work-orders/$workOrderId/summary?lang=$language") }.body()
    override suspend fun ask(turns: List<AssistantTurn>): AssistantAnswer =
        api.send { method = HttpMethod.Post; url("v1/assistant/ask"); setBody(AskBody(turns)) }.body()
}

@Serializable
private data class AskBody(val messages: List<AssistantTurn>)
