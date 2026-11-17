package com.fieldos.core.session

import com.fieldos.core.auth.AuthService
import com.fieldos.core.auth.AuthUser
import com.fieldos.core.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.url
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A company role id. Every company defines its own roles; the constants are the built-in ids
 * (the historic roles, still the defaults). What a person may do comes from [Me.permissions].
 */
@Serializable
@kotlin.jvm.JvmInline
value class Role(val id: String) {
    companion object {
        val SuperAdmin = Role("super_admin")
        /** The owner role ("Şirket sahibi"): every permission, cannot be edited. */
        val CompanyAdmin = Role("company_admin")
        val OperationsManager = Role("operations_manager")
        val TeamLeader = Role("team_leader")
        val FieldTechnician = Role("field_technician")
        val Customer = Role("customer")
    }
}

/** Which app a role's members use: the management panel, the field app or the customer portal. */
object AppKind {
    const val Admin = "admin"
    const val Field = "field"
    const val Customer = "customer"
}

@Serializable
data class Me(
    val uid: String,
    val email: String? = null,
    @SerialName("organization_id") val organizationId: String? = null,
    val role: Role? = null,
    @SerialName("role_name") val roleName: String? = null,
    val app: String? = null,
    /** Permission key -> scope ("all" | "team" | "own") for scoped permissions, null otherwise. */
    val permissions: Map<String, String?> = emptyMap(),
    @SerialName("super_admin") val superAdmin: Boolean = false,
) {
    fun can(permission: String): Boolean = permission in permissions
    fun scope(permission: String): String? = if (permission in permissions) permissions[permission] ?: "all" else null
    val isOwner: Boolean get() = role == Role.CompanyAdmin
    val isCustomer: Boolean get() = app == AppKind.Customer
    /** Field app on the web too (phone-width column). */
    val usesFieldApp: Boolean get() = app == AppKind.Field
}

sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    /** Signed in to Firebase but not yet a member of any organization (finish company setup). */
    data class NeedsOrganization(val user: AuthUser) : SessionState
    data class Ready(val user: AuthUser, val me: Me) : SessionState
    /** Signed in but the backend could not be reached; the UI offers a retry. */
    data class Unavailable(val user: AuthUser) : SessionState
}

/** Combines Firebase sign-in state with the backend view of the user (tenant and role). */
class SessionManager(
    private val auth: AuthService,
    private val api: ApiClient,
    private val scope: CoroutineScope,
) {
    private val state = MutableStateFlow<SessionState>(SessionState.Loading)
    val session: StateFlow<SessionState> = state.asStateFlow()

    init {
        scope.launch { auth.currentUser.collect { resolve(it) } }
    }

    /** Re-reads tenant/role, e.g. after creating an organization or accepting an invite. */
    fun refresh() {
        scope.launch {
            auth.idToken(forceRefresh = true)
            resolve(auth.currentUser.value)
        }
    }

    private val signOutHooks = mutableListOf<suspend () -> Unit>()

    /** Runs before signing out while the old token still works (e.g. unregister the push token). */
    fun onSignOut(hook: suspend () -> Unit) {
        signOutHooks += hook
    }

    fun signOut() {
        scope.launch {
            signOutHooks.forEach { runCatching { it() } }
            auth.signOut()
        }
    }

    private suspend fun resolve(user: AuthUser?) {
        if (user == null) {
            state.value = SessionState.SignedOut
            return
        }
        state.value = try {
            val me: Me = api.send { url("v1/me") }.body()
            // The platform owner belongs to no company and goes straight to platform administration.
            if (me.organizationId == null && me.role != Role.SuperAdmin) SessionState.NeedsOrganization(user) else SessionState.Ready(user, me)
        } catch (e: Exception) {
            SessionState.Unavailable(user)
        }
    }
}
