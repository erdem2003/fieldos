package com.fieldos.core.settings

import com.fieldos.core.network.ApiClient
import com.fieldos.core.session.Role
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Profile(
    val uid: String,
    @SerialName("display_name") val displayName: String,
    val email: String? = null,
    val role: Role? = null,
    val phone: String? = null,
    @SerialName("photo_version") val photoVersion: Long? = null,
    val disabled: Boolean = false,
)

@Serializable
data class OrgSettings(
    val name: String,
    @SerialName("time_zone") val timeZone: String = "Europe/Istanbul",
    /** CRITICAL, HIGH, MEDIUM, LOW → hours. */
    @SerialName("sla_hours") val slaHours: Map<String, Int> = emptyMap(),
    @SerialName("location_interval_seconds") val locationIntervalSeconds: Int = 30,
    @SerialName("location_retention_days") val locationRetentionDays: Int = 7,
    @SerialName("logo_version") val logoVersion: Long? = null,
    /** Read-only: current offset of [timeZone] (the web build has no time-zone database). */
    @SerialName("utc_offset_minutes") val utcOffsetMinutes: Int? = null,
)

@Serializable
data class PendingInvite(
    val code: String,
    val email: String,
    val role: Role? = null,
    @SerialName("expires_at") val expiresAtIso: String,
)

@Serializable
data class Users(val users: List<Profile> = emptyList(), val invites: List<PendingInvite> = emptyList())

/** Figma: Ayarlar. Images are JPEG/PNG bytes; the server stores a 256 px square JPEG. */
interface SettingsApi {
    suspend fun profile(): Profile
    suspend fun updateProfile(displayName: String, phone: String?): Profile
    suspend fun uploadPhoto(bytes: ByteArray, mimeType: String): Profile
    suspend fun removePhoto(): Profile
    suspend fun org(): OrgSettings
    suspend fun updateOrg(settings: OrgSettings): OrgSettings
    suspend fun uploadLogo(bytes: ByteArray, mimeType: String): OrgSettings
    suspend fun removeLogo(): OrgSettings
    suspend fun users(): Users
    suspend fun setRole(uid: String, role: Role): Profile
    suspend fun setDisabled(uid: String, disabled: Boolean, reason: String? = null): Profile
    suspend fun cancelInvite(code: String)
    /** Bytes of `/v1/members/{uid}/photo` or `/v1/organization/logo` (versioned by the caller). */
    suspend fun image(path: String): ByteArray
}

class HttpSettingsApi(private val api: ApiClient) : SettingsApi {
    override suspend fun profile(): Profile = api.send { url("v1/me/profile") }.body()
    override suspend fun updateProfile(displayName: String, phone: String?): Profile =
        api.send { method = HttpMethod.Put; url("v1/me/profile"); setBody(ProfileBody(displayName, phone)) }.body()
    override suspend fun uploadPhoto(bytes: ByteArray, mimeType: String): Profile = api.send {
        method = HttpMethod.Put; url("v1/me/photo"); contentType(ContentType.parse(mimeType)); setBody(bytes)
    }.body()
    override suspend fun removePhoto(): Profile = api.send { method = HttpMethod.Delete; url("v1/me/photo") }.body()
    override suspend fun org(): OrgSettings = api.send { url("v1/organization/settings") }.body()
    override suspend fun updateOrg(settings: OrgSettings): OrgSettings =
        api.send { method = HttpMethod.Put; url("v1/organization/settings"); setBody(settings) }.body()
    override suspend fun uploadLogo(bytes: ByteArray, mimeType: String): OrgSettings = api.send {
        method = HttpMethod.Put; url("v1/organization/logo"); contentType(ContentType.parse(mimeType)); setBody(bytes)
    }.body()
    override suspend fun removeLogo(): OrgSettings = api.send { method = HttpMethod.Delete; url("v1/organization/logo") }.body()
    override suspend fun users(): Users = api.send { url("v1/admin/users") }.body()
    override suspend fun setRole(uid: String, role: Role): Profile =
        api.send { method = HttpMethod.Put; url("v1/admin/users/$uid/role"); setBody(RoleBody(role)) }.body()
    override suspend fun setDisabled(uid: String, disabled: Boolean, reason: String?): Profile =
        api.send { method = HttpMethod.Put; url("v1/admin/users/$uid/disabled"); setBody(DisabledBody(disabled, reason)) }.body()
    override suspend fun cancelInvite(code: String) {
        api.send { method = HttpMethod.Delete; url("v1/admin/invites/$code") }
    }
    override suspend fun image(path: String): ByteArray = api.send { url(path) }.readRawBytes()
}

@Serializable
private data class ProfileBody(@SerialName("display_name") val displayName: String, val phone: String?)

@Serializable
private data class RoleBody(val role: Role)

@Serializable
private data class DisabledBody(val disabled: Boolean, val reason: String? = null)
