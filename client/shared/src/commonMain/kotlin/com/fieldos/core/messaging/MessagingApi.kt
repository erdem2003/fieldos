package com.fieldos.core.messaging

import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.ContentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
@Serializable
data class ChatWorkOrder(
    val id: String,
    val number: String,
    val title: String,
    val status: WorkOrderStatus,
    val priority: Priority,
    @SerialName("sla_due_at") val slaDueAtIso: String,
    @SerialName("team_id") val teamId: String? = null,
) {
    val slaDueAt: Instant get() = Instant.parse(slaDueAtIso)
}

/** Figma: Mesajlar. `team-{teamId}` or `wo-{workOrderId}`. */
@OptIn(ExperimentalTime::class)
@Serializable
data class Conversation(
    val id: String,
    /** team | work_order */
    val kind: String,
    val title: String,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("team_name") val teamName: String? = null,
    @SerialName("work_order") val workOrder: ChatWorkOrder? = null,
    val participants: List<String> = emptyList(),
    val unread: Int = 0,
    val seq: Int = 0,
    @SerialName("last_text") val lastText: String? = null,
    @SerialName("last_sender_uid") val lastSenderUid: String? = null,
    @SerialName("last_sender_name") val lastSenderName: String? = null,
    @SerialName("last_system") val lastSystem: Boolean = false,
    @SerialName("last_at") val lastAtIso: String? = null,
) {
    val isTeam: Boolean get() = kind == "team"
    val lastAt: Instant? get() = lastAtIso?.let(Instant::parse)
}

/** A person's message, or a system line when [senderUid] is null (work order change in [event]). */
@OptIn(ExperimentalTime::class)
@Serializable
data class ChatMessage(
    val seq: Int,
    @SerialName("sender_uid") val senderUid: String? = null,
    val text: String,
    @SerialName("at") val atIso: String,
    /** System lines: type (created | assigned | status), status, number, workOrderId, teamId. */
    val event: Map<String, String> = emptyMap(),
    /** Photo message (Figma: Mobile · Ekip sohbeti · Fotoğraf); [text] is then the caption. */
    @SerialName("photo_id") val photoId: String? = null,
) {
    val at: Instant get() = Instant.parse(atIso)
    val isSystem: Boolean get() = senderUid == null
}

@Serializable
data class ReadMarker(val uid: String, val seq: Int)

@Serializable
data class ChatThread(
    val conversation: Conversation,
    val messages: List<ChatMessage> = emptyList(),
    val reads: List<ReadMarker> = emptyList(),
    val names: Map<String, String> = emptyMap(),
    /** uid → photo version for MemberAvatar. */
    val photos: Map<String, Long> = emptyMap(),
)

fun messagePhotoPath(conversationId: String, photoId: String) = "v1/conversations/$conversationId/photos/$photoId"

interface MessagingApi {
    suspend fun conversations(): List<Conversation>
    suspend fun thread(id: String, before: Int? = null): ChatThread
    /** [clientId] makes a resend after a timeout safe: the server stores the message once. */
    suspend fun send(id: String, text: String, clientId: String? = null): ChatMessage
    suspend fun markRead(id: String)
    suspend fun sendPhoto(id: String, bytes: ByteArray, mimeType: String, caption: String, clientId: String? = null): ChatMessage
}

class HttpMessagingApi(private val api: ApiClient) : MessagingApi {
    override suspend fun conversations(): List<Conversation> = api.send { url("v1/conversations") }.body()

    override suspend fun thread(id: String, before: Int?): ChatThread = api.send {
        url("v1/conversations/$id/messages")
        before?.let { parameter("before", it) }
    }.body()

    override suspend fun send(id: String, text: String, clientId: String?): ChatMessage =
        api.send { method = HttpMethod.Post; url("v1/conversations/$id/messages"); setBody(SendBody(text, clientId)) }.body()

    override suspend fun sendPhoto(id: String, bytes: ByteArray, mimeType: String, caption: String, clientId: String?): ChatMessage =
        api.send {
            method = HttpMethod.Post; url("v1/conversations/$id/photos")
            if (caption.isNotBlank()) parameter("caption", caption)
            clientId?.let { parameter("client_id", it) }
            contentType(ContentType.parse(mimeType)); setBody(bytes)
        }.body()

    override suspend fun markRead(id: String) {
        api.send { method = HttpMethod.Post; url("v1/conversations/$id/read") }
    }
}

@Serializable
private data class SendBody(val text: String, @SerialName("client_id") val clientId: String? = null)
