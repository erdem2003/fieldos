package com.fieldos.core.notifications

import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
@Serializable
data class AppNotification(
    val id: String,
    /** assigned, sla_warning, sla_overdue, blocked, pending_review, critical_unassigned, returned, cancelled, approved, vehicle_due */
    val type: String,
    val title: String,
    val body: String,
    @SerialName("work_order_id") val workOrderId: String? = null,
    @SerialName("high_priority") val highPriority: Boolean = false,
    @SerialName("created_at") val createdAtIso: String,
    val read: Boolean = false,
) {
    val createdAt: Instant get() = Instant.parse(createdAtIso)
}

@Serializable
data class NotificationPage(val items: List<AppNotification> = emptyList(), val unread: Int = 0)

/** One phone-push toggle per group (Figma: Bildirim tercihleri). */
@Serializable
data class NotificationPrefs(
    val assigned: Boolean = true,
    val sla: Boolean = true,
    @SerialName("blocked_review") val blockedReview: Boolean = true,
    @SerialName("critical_unassigned") val criticalUnassigned: Boolean = true,
    val returned: Boolean = true,
    val messages: Boolean = true,
    /** Vehicle inspection, insurance and service dates. */
    val upkeep: Boolean = true,
)

interface NotificationsApi {
    suspend fun list(): NotificationPage
    /** null = all. */
    suspend fun markRead(ids: List<String>?)
    suspend fun prefs(): NotificationPrefs
    suspend fun setPrefs(prefs: NotificationPrefs): NotificationPrefs
    /** [language]: "tr" / "en", so the server writes this user's notifications in it. */
    suspend fun registerDevice(token: String, language: String? = null)
    suspend fun unregisterDevice(token: String)
}

class HttpNotificationsApi(private val api: ApiClient) : NotificationsApi {
    override suspend fun list(): NotificationPage = api.send { url("v1/notifications") }.body()

    override suspend fun markRead(ids: List<String>?) {
        api.send { method = HttpMethod.Post; url("v1/notifications/read"); setBody(ReadBody(ids)) }
    }

    override suspend fun prefs(): NotificationPrefs = api.send { url("v1/me/notification-prefs") }.body()

    override suspend fun setPrefs(prefs: NotificationPrefs): NotificationPrefs =
        api.send { method = HttpMethod.Put; url("v1/me/notification-prefs"); setBody(prefs) }.body()

    override suspend fun registerDevice(token: String, language: String?) {
        api.send { method = HttpMethod.Post; url("v1/me/devices"); setBody(DeviceBody(token, language)) }
    }

    override suspend fun unregisterDevice(token: String) {
        api.send { method = HttpMethod.Post; url("v1/me/devices/remove"); setBody(DeviceBody(token)) }
    }
}

@Serializable
private data class ReadBody(val ids: List<String>?)

@Serializable
private data class DeviceBody(val token: String, val language: String? = null)
