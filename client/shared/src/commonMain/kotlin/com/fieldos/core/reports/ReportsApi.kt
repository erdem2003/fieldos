package com.fieldos.core.reports

import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.url
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@Serializable
data class ReportSummary(
    val opened: Int = 0,
    val completed: Int = 0,
    @SerialName("sla_met_pct") val slaMetPct: Int? = null,
    @SerialName("avg_response_minutes") val avgResponseMinutes: Int? = null,
    @SerialName("avg_completion_minutes") val avgCompletionMinutes: Int? = null,
)

@Serializable
data class ReportDay(val date: LocalDate, val opened: Int, val completed: Int)

@Serializable
data class Performance(
    val id: String,
    val name: String,
    val completed: Int = 0,
    @SerialName("sla_met_pct") val slaMetPct: Int? = null,
    @SerialName("avg_completion_minutes") val avgCompletionMinutes: Int? = null,
    val blocked: Int = 0,
)

@Serializable
data class ReportCount(val id: String? = null, val name: String, val count: Int)

@OptIn(ExperimentalTime::class)
@Serializable
data class OverdueWork(
    val id: String,
    val number: String,
    val title: String,
    val status: WorkOrderStatus,
    val priority: Priority,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("sla_due_at") val slaDueAtIso: String,
) {
    val slaDueAt: Instant get() = Instant.parse(slaDueAtIso)
}

/** Figma: Raporlar. */
@Serializable
data class Report(
    val start: LocalDate,
    val end: LocalDate,
    val summary: ReportSummary,
    val previous: ReportSummary,
    val daily: List<ReportDay> = emptyList(),
    val teams: List<Performance> = emptyList(),
    val people: List<Performance> = emptyList(),
    val categories: List<ReportCount> = emptyList(),
    val assets: List<ReportCount> = emptyList(),
    val overdue: List<OverdueWork> = emptyList(),
)

interface ReportsApi {
    suspend fun report(start: LocalDate, end: LocalDate, teamId: String? = null, region: String? = null): Report
}

class HttpReportsApi(private val api: ApiClient) : ReportsApi {
    override suspend fun report(start: LocalDate, end: LocalDate, teamId: String?, region: String?): Report = api.send {
        url("v1/reports")
        parameter("from", start.toString())
        parameter("to", end.toString())
        teamId?.let { parameter("team_id", it) }
        region?.let { parameter("region", it) }
    }.body()
}
