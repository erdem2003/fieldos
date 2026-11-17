package com.fieldos.feature.auth

import com.fieldos.core.network.ApiClient
import com.fieldos.core.session.Role
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class CreateOrganizationRequest(
    val name: String,
    val sector: String,
    @SerialName("team_size") val teamSize: String,
    @SerialName("time_zone") val timeZone: String,
    @SerialName("admin_name") val adminName: String,
)

@Serializable
data class CreateOrganizationResponse(@SerialName("organization_id") val organizationId: String)

@Serializable
data class InvitePreview(
    @SerialName("organization_name") val organizationName: String,
    @SerialName("team_name") val teamName: String? = null,
    @SerialName("invited_by") val invitedBy: String,
    val role: Role,
    @SerialName("role_name") val roleName: String? = null,
    val app: String? = null,
    val email: String,
)

interface OnboardingApi {
    suspend fun createOrganization(request: CreateOrganizationRequest): CreateOrganizationResponse
    suspend fun previewInvite(code: String): InvitePreview
    suspend fun acceptInvite(code: String, displayName: String)
}

class HttpOnboardingApi(private val api: ApiClient) : OnboardingApi {
    override suspend fun createOrganization(request: CreateOrganizationRequest): CreateOrganizationResponse =
        api.send { method = HttpMethod.Post; url("v1/organizations"); setBody(request) }.body()

    override suspend fun previewInvite(code: String): InvitePreview =
        api.send { url("v1/invites/${code.trim().uppercase()}") }.body()

    override suspend fun acceptInvite(code: String, displayName: String) {
        api.send {
            method = HttpMethod.Post
            url("v1/invites/${code.trim().uppercase()}/accept")
            setBody(AcceptInviteRequest(displayName.trim()))
        }
    }
}

@Serializable
private data class AcceptInviteRequest(@SerialName("display_name") val displayName: String)
