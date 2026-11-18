package com.fieldos.core.people

import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Figma: Çalışan kartı · İş bilgileri. Dates are ISO (YYYY-MM-DD). */
@Serializable
data class WorkInfo(
    val position: String? = null,
    val department: String? = null,
    @SerialName("employee_no") val employeeNo: String? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("employment_type") val employmentType: String? = null,
    @SerialName("manager_uid") val managerUid: String? = null,
    @SerialName("manager_name") val managerName: String? = null,
)

@Serializable
data class ContactInfo(
    val mobile: String? = null,
    @SerialName("personal_email") val personalEmail: String? = null,
    val address: String? = null,
)

@Serializable
data class EmergencyContact(val name: String? = null, val relation: String? = null, val phone: String? = null)

/** Shown only to employees.sensitive; the identity number itself comes from [PeopleApi.revealNationalId]. */
@Serializable
data class SensitiveInfo(
    @SerialName("has_national_id") val hasNationalId: Boolean = false,
    @SerialName("national_id_last3") val nationalIdLast3: String? = null,
    @SerialName("birth_date") val birthDate: String? = null,
    @SerialName("license_class") val licenseClass: String? = null,
)

@Serializable
data class EmployeeDocument(
    val id: String,
    val title: String,
    @SerialName("expires_on") val expiresOn: String? = null,
    @SerialName("content_type") val contentType: String,
    val size: Int,
    @SerialName("uploaded_at") val uploadedAtIso: String,
    /** valid | expiring | expired | none */
    val status: String,
)

@Serializable
data class PersonCard(
    val uid: String,
    @SerialName("display_name") val displayName: String,
    val email: String? = null,
    val role: String,
    val work: WorkInfo = WorkInfo(),
    val contact: ContactInfo? = null,
    val emergency: EmergencyContact? = null,
    val sensitive: SensitiveInfo? = null,
    val documents: List<EmployeeDocument>? = null,
    @SerialName("documents_total") val documentsTotal: Int = 0,
    @SerialName("documents_expired") val documentsExpired: Int = 0,
    @SerialName("documents_expiring") val documentsExpiring: Int = 0,
    val can: Map<String, Boolean> = emptyMap(),
) {
    fun can(action: String) = can[action] == true
}

/** Sections to change; each one sent replaces that whole section. */
@Serializable
data class CardUpdate(
    val work: Map<String, String?>? = null,
    val contact: Map<String, String?>? = null,
    val emergency: Map<String, String?>? = null,
    val sensitive: Map<String, String?>? = null,
)

@Serializable
data class NewAccount(
    @SerialName("display_name") val displayName: String,
    val email: String,
    val role: String,
    val phone: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    val position: String? = null,
    val department: String? = null,
    @SerialName("send_email") val sendEmail: Boolean = false,
)

@Serializable
data class PasswordLink(
    val uid: String,
    val link: String,
    @SerialName("expires_at") val expiresAtIso: String,
    val emailed: Boolean,
)

@Serializable
data class SetupInfo(
    val email: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("organization_name") val organizationName: String,
    @SerialName("expires_at") val expiresAtIso: String,
)

@Serializable
private data class NationalId(@SerialName("national_id") val nationalId: String? = null)

@Serializable
private data class LinkRequest(@SerialName("send_email") val sendEmail: Boolean)

@Serializable
private data class PasswordBody(val password: String)

interface PeopleApi {
    suspend fun card(uid: String): PersonCard
    suspend fun update(uid: String, change: CardUpdate): PersonCard
    suspend fun revealNationalId(uid: String): String?
    suspend fun addDocument(uid: String, title: String, expiresOn: String?, bytes: ByteArray, mimeType: String): EmployeeDocument
    suspend fun openDocument(uid: String, docId: String): ByteArray
    suspend fun deleteDocument(uid: String, docId: String)
    suspend fun createAccount(organizationId: String, account: NewAccount): PasswordLink
    suspend fun passwordLink(uid: String, sendEmail: Boolean): PasswordLink
    suspend fun setupInfo(token: String): SetupInfo
    suspend fun completeSetup(token: String, password: String)
}

class HttpPeopleApi(private val api: ApiClient) : PeopleApi {
    override suspend fun card(uid: String): PersonCard = api.send { url("v1/people/$uid") }.body()

    override suspend fun update(uid: String, change: CardUpdate): PersonCard =
        api.send { method = HttpMethod.Put; url("v1/people/$uid"); setBody(change) }.body()

    override suspend fun revealNationalId(uid: String): String? =
        api.send { method = HttpMethod.Post; url("v1/people/$uid/national-id") }.body<NationalId>().nationalId

    override suspend fun addDocument(uid: String, title: String, expiresOn: String?, bytes: ByteArray, mimeType: String): EmployeeDocument =
        api.send {
            method = HttpMethod.Post
            url("v1/people/$uid/documents")
            parameter("title", title)
            expiresOn?.let { parameter("expires_on", it) }
            contentType(ContentType.parse(mimeType))
            setBody(bytes)
        }.body()

    override suspend fun openDocument(uid: String, docId: String): ByteArray =
        api.send { url("v1/people/$uid/documents/$docId") }.readRawBytes()

    override suspend fun deleteDocument(uid: String, docId: String) {
        api.send { method = HttpMethod.Delete; url("v1/people/$uid/documents/$docId") }
    }

    override suspend fun createAccount(organizationId: String, account: NewAccount): PasswordLink =
        api.send { method = HttpMethod.Post; url("v1/organizations/$organizationId/accounts"); setBody(account) }.body()

    override suspend fun passwordLink(uid: String, sendEmail: Boolean): PasswordLink =
        api.send { method = HttpMethod.Post; url("v1/people/$uid/password-link"); setBody(LinkRequest(sendEmail)) }.body()

    override suspend fun setupInfo(token: String): SetupInfo = api.send { url("v1/password-setup/$token") }.body()

    override suspend fun completeSetup(token: String, password: String) {
        api.send { method = HttpMethod.Post; url("v1/password-setup/$token"); setBody(PasswordBody(password)) }
    }
}

/** Same rules as the server (shown live on the set-password page). */
object PasswordRules {
    fun longEnough(pw: String) = pw.length >= 8
    fun letterAndDigit(pw: String) = pw.any { it.isLetter() } && pw.any { it.isDigit() }
}
