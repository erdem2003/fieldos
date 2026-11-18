package com.fieldos.core.roles

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.network.ApiClient
import com.fieldos.core.session.AppKind
import com.fieldos.core.session.Role
import com.fieldos.core.session.SessionManager
import com.fieldos.core.session.SessionState
import fieldos.shared.generated.resources.*
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/** Figma: Ayarlar · Roller. A company role: a set of permissions, some with a scope. */
@Serializable
data class CompanyRole(
    val id: String,
    val name: String,
    val description: String = "",
    val color: String = "475569",
    val app: String = AppKind.Admin,
    /** Permission key -> scope ("all" | "team" | "own") for scoped permissions, null otherwise. */
    val grants: Map<String, String?> = emptyMap(),
    val system: Boolean = false,
    val members: Int = 0,
) {
    val swatch: Color get() = Color(0xFF000000 or (color.toLongOrNull(16) ?: 0x475569L))
    val isCustomerRole: Boolean get() = app == AppKind.Customer
    /** Field staff: people who share their location in the field (team pickers list them). */
    val isFieldWorker: Boolean get() = "location.share" in grants
}

@Serializable
data class PermissionDef(val key: String, val group: String, val scoped: Boolean = false)

@Serializable
data class RoleDraft(
    val name: String,
    val description: String,
    val color: String,
    val app: String,
    val grants: Map<String, String?>,
)

/** Figma: Ayarlar · Değişiklik kaydı. */
@Serializable
data class AuditEntry(
    val id: String,
    @SerialName("at") val atIso: String,
    val action: String,
    val kind: String,
    @SerialName("actor_uid") val actorUid: String = "",
    @SerialName("actor_name") val actorName: String = "",
    val target: String = "",
    val details: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
)

interface RolesApi {
    suspend fun roles(): List<CompanyRole>
    suspend fun permissions(): List<PermissionDef>
    suspend fun create(draft: RoleDraft): CompanyRole
    suspend fun update(id: String, draft: RoleDraft): CompanyRole
    suspend fun delete(id: String)
    suspend fun addExamples(): List<CompanyRole>
    suspend fun audit(kind: String?, days: Int, beforeIso: String?): List<AuditEntry>
    suspend fun auditCsv(kind: String?, days: Int): ByteArray
}

class HttpRolesApi(private val api: ApiClient) : RolesApi {
    override suspend fun roles(): List<CompanyRole> = api.send { url("v1/roles") }.body()
    override suspend fun permissions(): List<PermissionDef> = api.send { url("v1/permissions") }.body()
    override suspend fun create(draft: RoleDraft): CompanyRole =
        api.send { method = HttpMethod.Post; url("v1/roles"); setBody(draft) }.body()
    override suspend fun update(id: String, draft: RoleDraft): CompanyRole =
        api.send { method = HttpMethod.Put; url("v1/roles/$id"); setBody(draft) }.body()
    override suspend fun delete(id: String) {
        api.send { method = HttpMethod.Delete; url("v1/roles/$id") }
    }
    override suspend fun addExamples(): List<CompanyRole> =
        api.send { method = HttpMethod.Post; url("v1/roles/examples") }.body()
    override suspend fun audit(kind: String?, days: Int, beforeIso: String?): List<AuditEntry> = api.send {
        url("v1/audit"); kind?.let { parameter("kind", it) }; parameter("days", days); beforeIso?.let { parameter("before", it) }
    }.body()
    override suspend fun auditCsv(kind: String?, days: Int): ByteArray = api.send {
        url("v1/audit.csv"); kind?.let { parameter("kind", it) }; parameter("days", days)
    }.readRawBytes()
}

/**
 * The company's roles for labels, colors and pickers across the app. Loaded once per session and
 * refreshed after a role is changed in Settings. Customers never load it (the server refuses).
 */
class RolesStore(private val api: RolesApi, private val session: SessionManager) {
    private val state = MutableStateFlow<List<CompanyRole>>(emptyList())
    val roles: StateFlow<List<CompanyRole>> = state.asStateFlow()
    private var loadedFor: String? = null

    suspend fun ensure() {
        val me = (session.session.value as? SessionState.Ready)?.me ?: return
        if (me.isCustomer || me.organizationId == null || loadedFor == me.uid) return
        refresh()
        loadedFor = me.uid
    }

    suspend fun refresh() {
        try {
            state.value = api.roles()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Labels fall back to the built-in names; nothing else depends on this list.
        }
    }

    fun set(roles: List<CompanyRole>) {
        state.value = roles
    }

    fun find(id: String?): CompanyRole? = id?.let { i -> state.value.firstOrNull { it.id == i } }
}

/** Name of a role id: the company's own name when known, else the built-in label. */
@Composable
fun roleName(role: Role?): String {
    val store = koinInject<RolesStore>()
    LaunchedEffect(Unit) { store.ensure() }
    val roles by store.roles.collectAsStateWithLifecycle()
    roles.firstOrNull { it.id == role?.id }?.let { return it.name }
    return stringResource(
        when (role) {
            Role.SuperAdmin -> Res.string.role_super_admin
            Role.CompanyAdmin -> Res.string.role_company_admin
            Role.OperationsManager -> Res.string.role_operations_manager
            Role.TeamLeader -> Res.string.role_team_leader
            Role.FieldTechnician -> Res.string.role_field_technician
            Role.Customer -> Res.string.role_customer
            else -> Res.string.role_other
        },
    )
}

private val ScopeRank = mapOf("own" to 0, "team" to 1, "all" to 2)

/** Duties that give no power over others; the server does not require them to hand a role out. */
private val Duties = setOf("location.share")

/** May [this] person invite into / assign [role]? Mirrors the server rule (owner role only by owners). */
fun com.fieldos.core.session.Me.mayGrant(role: CompanyRole): Boolean {
    if (isOwner) return true
    if (role.system) return false
    return role.grants.all { (key, scope) ->
        key in Duties || key in permissions && (scope == null || (ScopeRank[permissions[key] ?: "all"] ?: 2) >= (ScopeRank[scope] ?: 2))
    }
}

/** Field staff test using the company's roles (location sharing), built-in ids as fallback. */
@Composable
fun rememberFieldRole(): (Role) -> Boolean {
    val roles = companyRoles()
    return { r -> roles.firstOrNull { it.id == r.id }?.isFieldWorker ?: com.fieldos.feature.workforce.isFieldRole(r) }
}

/** The company's roles, loaded on first use. */
@Composable
fun companyRoles(): List<CompanyRole> {
    val store = koinInject<RolesStore>()
    LaunchedEffect(Unit) { store.ensure() }
    val roles by store.roles.collectAsStateWithLifecycle()
    return roles
}
