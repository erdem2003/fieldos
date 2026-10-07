package com.fieldos.core.platform

import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A company as the platform owner sees it: numbers and account state only. */
@Serializable
data class PlatformOrg(
    val id: String,
    val name: String,
    val sector: String? = null,
    @SerialName("team_size") val teamSize: String? = null,
    @SerialName("created_at") val createdAtIso: String? = null,
    @SerialName("admin_email") val adminEmail: String? = null,
    val plan: String = "trial",
    val suspended: Boolean = false,
    val users: Int = 0,
    @SerialName("open_work_orders") val openWorkOrders: Int = 0,
    val assets: Int = 0,
    @SerialName("last_activity") val lastActivityIso: String? = null,
    @SerialName("ai_questions_today") val aiQuestionsToday: Int? = null,
)

/** name: api | firestore | auth | push | live | ai; state: ok | warning | not_configured | down. */
@Serializable
data class HealthCheck(val name: String, val ok: Boolean, val state: String, val detail: String = "")

val PLANS = listOf("trial", "starter", "pro", "enterprise")

interface PlatformApi {
    suspend fun organizations(): List<PlatformOrg>
    suspend fun organization(id: String): PlatformOrg
    suspend fun setSuspended(id: String, suspended: Boolean): PlatformOrg
    suspend fun setPlan(id: String, plan: String): PlatformOrg
    suspend fun health(): List<HealthCheck>
}

class HttpPlatformApi(private val api: ApiClient) : PlatformApi {
    override suspend fun organizations(): List<PlatformOrg> = api.send { url("v1/platform/organizations") }.body()
    override suspend fun organization(id: String): PlatformOrg = api.send { url("v1/platform/organizations/$id") }.body()
    override suspend fun setSuspended(id: String, suspended: Boolean): PlatformOrg =
        api.send { method = HttpMethod.Put; url("v1/platform/organizations/$id/suspended"); setBody(Suspend(suspended)) }.body()
    override suspend fun setPlan(id: String, plan: String): PlatformOrg =
        api.send { method = HttpMethod.Put; url("v1/platform/organizations/$id/plan"); setBody(Plan(plan)) }.body()
    override suspend fun health(): List<HealthCheck> = api.send { url("v1/platform/health") }.body()
}

@Serializable
private data class Suspend(val suspended: Boolean)

@Serializable
private data class Plan(val plan: String)
