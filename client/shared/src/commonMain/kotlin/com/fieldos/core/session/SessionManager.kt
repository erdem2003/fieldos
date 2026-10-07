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

enum class Role {
    @SerialName("super_admin") SuperAdmin,
    @SerialName("company_admin") CompanyAdmin,
    @SerialName("operations_manager") OperationsManager,
    @SerialName("team_leader") TeamLeader,
    @SerialName("field_technician") FieldTechnician,
    @SerialName("customer") Customer,
}

@Serializable
data class Me(
    val uid: String,
    val email: String? = null,
    @SerialName("organization_id") val organizationId: String? = null,
    val role: Role? = null,
)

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
