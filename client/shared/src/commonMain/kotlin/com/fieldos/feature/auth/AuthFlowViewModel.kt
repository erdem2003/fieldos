package com.fieldos.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.auth.AuthError
import com.fieldos.core.auth.AuthException
import com.fieldos.core.auth.AuthService
import com.fieldos.core.network.ApiException
import com.fieldos.core.session.SessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthScreen { Login, ResetPassword, RegisterAccount, RegisterCompany, JoinInvite }

enum class AuthField { Email, Password, FullName, Terms, CompanyName, Sector, TimeZone, InviteCode }

/** User-facing failures; mapped to localized strings in the UI. */
enum class AuthMessage { InvalidCredentials, EmailInUse, WeakPassword, InvalidEmail, UserDisabled, TooManyRequests, Network, InviteInvalid, Unknown }

enum class TeamSize(val apiValue: String, val label: String) { S("1-20", "1–20"), M("21-100", "21–100"), L("101-500", "101–500"), XL("500+", "500+") }

data class AuthUiState(
    val screen: AuthScreen = AuthScreen.Login,
    val email: String = "",
    val password: String = "",
    val fullName: String = "",
    val termsAccepted: Boolean = false,
    val companyName: String = "",
    val sector: String = "",
    val teamSize: TeamSize = TeamSize.M,
    val timeZone: String = "Europe/Istanbul",
    val inviteCode: String = "",
    val invite: InvitePreview? = null,
    val loading: Boolean = false,
    val message: AuthMessage? = null,
    val invalid: Set<AuthField> = emptySet(),
    val resetSent: Boolean = false,
)

object AuthValidation {
    private val emailRegex = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    fun isEmail(value: String) = emailRegex.matches(value.trim())
    /** Product policy: at least 8 characters and one digit (stricter than the Firebase default of 6). */
    fun isStrongPassword(value: String) = value.length >= 8 && value.any(Char::isDigit)
}

class AuthFlowViewModel(
    private val auth: AuthService,
    private val onboarding: OnboardingApi,
    private val session: SessionManager,
    initialScreen: AuthScreen,
) : ViewModel() {

    private val state = MutableStateFlow(AuthUiState(screen = initialScreen))
    val uiState: StateFlow<AuthUiState> = state.asStateFlow()

    fun navigate(screen: AuthScreen) = state.update { it.copy(screen = screen, message = null, invalid = emptySet(), resetSent = false) }

    fun update(transform: (AuthUiState) -> AuthUiState) = state.update { transform(it).copy(message = null) }

    fun signIn() {
        val s = state.value
        val invalid = buildSet {
            if (!AuthValidation.isEmail(s.email)) add(AuthField.Email)
            if (s.password.isEmpty()) add(AuthField.Password)
        }
        if (reject(invalid)) return
        run { auth.signIn(s.email, s.password) }
    }

    fun sendPasswordReset() {
        val s = state.value
        if (reject(if (AuthValidation.isEmail(s.email)) emptySet() else setOf(AuthField.Email))) return
        run {
            // Same confirmation whether or not the address exists (no account enumeration).
            runCatching { auth.sendPasswordReset(s.email) }.onFailure { if (it is AuthException && it.error == AuthError.Network) throw it }
            state.update { it.copy(resetSent = true) }
        }
    }

    fun submitAccount() {
        val s = state.value
        val invalid = buildSet {
            if (s.fullName.isBlank()) add(AuthField.FullName)
            if (!AuthValidation.isEmail(s.email)) add(AuthField.Email)
            if (!AuthValidation.isStrongPassword(s.password)) add(AuthField.Password)
            if (!s.termsAccepted) add(AuthField.Terms)
        }
        if (reject(invalid)) return
        run {
            auth.register(s.email, s.password)
            state.update { it.copy(screen = AuthScreen.RegisterCompany, password = "") }
        }
    }

    fun createCompany() {
        val s = state.value
        val invalid = buildSet {
            if (s.companyName.isBlank()) add(AuthField.CompanyName)
            if (s.sector.isBlank()) add(AuthField.Sector)
            if (s.timeZone.isBlank()) add(AuthField.TimeZone)
        }
        if (reject(invalid)) return
        run {
            onboarding.createOrganization(
                CreateOrganizationRequest(s.companyName.trim(), s.sector.trim(), s.teamSize.apiValue, s.timeZone.trim(), s.fullName.trim()),
            )
            session.refresh()
        }
    }

    fun checkInvite() {
        val s = state.value
        if (reject(if (s.inviteCode.isBlank()) setOf(AuthField.InviteCode) else emptySet())) return
        run {
            val preview = onboarding.previewInvite(s.inviteCode)
            state.update { it.copy(invite = preview, email = preview.email) }
        }
    }

    fun joinWithInvite() {
        val s = state.value
        val invite = s.invite ?: return checkInvite()
        val invalid = buildSet {
            if (s.fullName.isBlank()) add(AuthField.FullName)
            if (!AuthValidation.isStrongPassword(s.password)) add(AuthField.Password)
        }
        if (reject(invalid)) return
        run {
            auth.register(invite.email, s.password)
            onboarding.acceptInvite(s.inviteCode, s.fullName)
            session.refresh()
        }
    }

    private fun reject(invalid: Set<AuthField>): Boolean {
        state.update { it.copy(invalid = invalid, message = null) }
        return invalid.isNotEmpty()
    }

    private fun run(block: suspend () -> Unit) {
        if (state.value.loading) return
        state.update { it.copy(loading = true, message = null) }
        viewModelScope.launch {
            val failure = runCatching { block() }.exceptionOrNull()
            // Shows up in logcat / the browser console; carries the provider error code, never the password.
            if (failure != null) println("FieldOS auth failure: ${failure::class.simpleName}: ${failure.message} cause=${failure.cause}")
            state.update { it.copy(loading = false, message = failure?.toMessage()) }
        }
    }

    private fun Throwable.toMessage(): AuthMessage = when (this) {
        is AuthException -> when (error) {
            AuthError.InvalidCredentials -> AuthMessage.InvalidCredentials
            AuthError.EmailAlreadyInUse -> AuthMessage.EmailInUse
            AuthError.WeakPassword -> AuthMessage.WeakPassword
            AuthError.InvalidEmail -> AuthMessage.InvalidEmail
            AuthError.UserDisabled -> AuthMessage.UserDisabled
            AuthError.TooManyRequests -> AuthMessage.TooManyRequests
            AuthError.Network -> AuthMessage.Network
            AuthError.Unknown -> AuthMessage.Unknown
        }
        is ApiException.NotFound -> AuthMessage.InviteInvalid
        is ApiException.Network -> AuthMessage.Network
        else -> AuthMessage.Unknown
    }
}
