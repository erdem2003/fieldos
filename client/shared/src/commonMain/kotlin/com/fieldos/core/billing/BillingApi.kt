package com.fieldos.core.billing

import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A plan's monthly price (minor units, kuruş) and limits; null limit = unlimited. */
@Serializable
data class BillingPlan(
    val id: String,
    @SerialName("price_minor") val priceMinor: Int,
    val users: Int? = null,
    val assets: Int? = null,
    @SerialName("ai_daily") val aiDaily: Int,
)

@Serializable
data class Billing(
    val plan: String,
    val status: String? = null,
    @SerialName("trial_ends_at") val trialEndsAtIso: String? = null,
    @SerialName("period_end") val periodEndIso: String? = null,
    @SerialName("cancel_at_period_end") val cancelAtPeriodEnd: Boolean = false,
    @SerialName("has_payment_method") val hasPaymentMethod: Boolean = false,
    @SerialName("read_only") val readOnly: Boolean = false,
    val configured: Boolean = false,
    @SerialName("test_mode") val testMode: Boolean = true,
    val users: Int = 0,
    val assets: Int = 0,
    @SerialName("ai_today") val aiToday: Int = 0,
    val limits: BillingPlan,
    val plans: List<BillingPlan> = emptyList(),
)

interface BillingApi {
    suspend fun billing(): Billing
    /** Stripe Checkout URL, or null when a running subscription was switched in place. */
    suspend fun checkout(plan: String): String?
    suspend fun portal(): String?
}

class HttpBillingApi(private val api: ApiClient) : BillingApi {
    override suspend fun billing(): Billing = api.send { url("v1/billing") }.body()
    override suspend fun checkout(plan: String): String? =
        api.send { method = HttpMethod.Post; url("v1/billing/checkout"); setBody(PlanIn(plan)) }.body<UrlOut>().url
    override suspend fun portal(): String? =
        api.send { method = HttpMethod.Post; url("v1/billing/portal") }.body<UrlOut>().url
}

@Serializable
private data class PlanIn(val plan: String)

@Serializable
private data class UrlOut(val url: String? = null)
