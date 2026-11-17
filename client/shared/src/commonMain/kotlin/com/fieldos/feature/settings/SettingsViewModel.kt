package com.fieldos.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.auth.AuthService
import com.fieldos.core.session.Me
import com.fieldos.core.session.Role
import com.fieldos.core.session.SessionManager
import com.fieldos.core.session.SessionState
import com.fieldos.core.settings.AppPreferences
import com.fieldos.core.settings.OrgSettings
import com.fieldos.core.settings.PickedImage
import com.fieldos.core.settings.Profile
import com.fieldos.core.settings.SettingsApi
import com.fieldos.core.settings.ThemeMode
import com.fieldos.core.settings.Users
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.set_saved
import fieldos.shared.generated.resources.set_reset_sent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** [permissions]: shown when the role has any of them (empty = everyone). */
enum class SettingsSection(val permissions: List<String> = emptyList()) {
    Profile,
    Organization(listOf("settings.org")),
    Checklists(listOf("checklists.manage")),
    Users(listOf("employees.assign_role", "employees.freeze", "employees.invite")),
    Roles(listOf("roles.manage")),
    Audit(listOf("audit.view")),
    Appearance,
    EmailReports(listOf("reports.schedule")),
    Billing(listOf("billing.manage")),
}

data class SettingsState(
    val section: SettingsSection = SettingsSection.Profile,
    val profile: Profile? = null,
    val org: OrgSettings? = null,
    val users: Users? = null,
    val me: Me? = null,
    val theme: ThemeMode = ThemeMode.Light,
    val language: String? = null,
    val busy: Boolean = false,
    val error: StringResource? = null,
    /** Short confirmation (saved, reset e-mail sent). */
    val notice: StringResource? = null,
) {
    /** Sections this person's role opens (the server enforces the same permissions). */
    fun canSee(section: SettingsSection): Boolean = section.permissions.isEmpty() || section.permissions.any { me?.can(it) == true }
    val sections: List<SettingsSection> get() = SettingsSection.entries.filter(::canSee)
}

class SettingsViewModel(
    private val api: SettingsApi,
    private val prefs: AppPreferences,
    private val session: SessionManager,
    private val auth: AuthService,
) : ViewModel() {
    private val state = MutableStateFlow(
        SettingsState(
            section = if (prefs.takeReopenAppearance()) SettingsSection.Appearance else SettingsSection.Profile,
            me = (session.session.value as? SessionState.Ready)?.me,
            theme = prefs.themeMode.value,
            language = prefs.languageCode.value,
        ),
    )
    val uiState: StateFlow<SettingsState> = state.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            run { api.profile() }?.let { p -> state.update { it.copy(profile = p) } }
            // Everyone sees the company name and logo; settings.org may change them.
            runCatching { api.org() }.onSuccess { o -> state.update { it.copy(org = o) } }
            if (state.value.canSee(SettingsSection.Users)) run { api.users() }?.let { u -> state.update { it.copy(users = u) } }
        }
    }

    fun select(section: SettingsSection) = state.update { it.copy(section = section, error = null, notice = null) }

    fun saveProfile(name: String, phone: String) = act { api.updateProfile(name.trim(), phone.trim().ifBlank { null }).also { p -> state.update { it.copy(profile = p) } } }

    fun uploadPhoto(image: PickedImage) = act(notice = null) { api.uploadPhoto(image.bytes, image.mimeType).also { p -> state.update { it.copy(profile = p) } } }

    fun removePhoto() = act(notice = null) { api.removePhoto().also { p -> state.update { it.copy(profile = p) } } }

    fun sendPasswordReset() {
        val email = state.value.profile?.email ?: return
        act(notice = Res.string.set_reset_sent) { auth.sendPasswordReset(email) }
    }

    fun signOut() = session.signOut()

    fun saveOrg(org: OrgSettings) = act {
        api.updateOrg(org).also { o ->
            state.update { it.copy(org = o) }
            o.utcOffsetMinutes?.let { com.fieldos.core.workorders.setDisplayOffset(it) }
        }
    }

    fun uploadLogo(image: PickedImage) = act(notice = null) { api.uploadLogo(image.bytes, image.mimeType).also { o -> state.update { it.copy(org = o) } } }

    fun removeLogo() = act(notice = null) { api.removeLogo().also { o -> state.update { it.copy(org = o) } } }

    fun setRole(uid: String, role: Role) = act { replaceUser(api.setRole(uid, role)) }

    fun setDisabled(uid: String, disabled: Boolean, reason: String? = null) =
        act(notice = null) { replaceUser(api.setDisabled(uid, disabled, reason?.trim()?.ifBlank { null })) }

    fun cancelInvite(code: String) = act(notice = null) {
        api.cancelInvite(code)
        state.update { s -> s.copy(users = s.users?.let { u -> u.copy(invites = u.invites.filterNot { it.code == code }) }) }
    }

    fun setTheme(mode: ThemeMode) {
        prefs.setTheme(mode)
        state.update { it.copy(theme = mode) }
    }

    fun setLanguage(code: String?) {
        prefs.setLanguage(code)
        state.update { it.copy(language = code) }
    }

    private fun replaceUser(p: Profile) =
        state.update { s -> s.copy(users = s.users?.let { u -> u.copy(users = u.users.map { if (it.uid == p.uid) p else it }) }) }

    private fun act(notice: StringResource? = Res.string.set_saved, block: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess {
                    state.update { it.copy(busy = false, notice = notice) }
                    if (notice != null) {
                        delay(3_000)
                        state.update { if (it.notice == notice) it.copy(notice = null) else it }
                    }
                }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(busy = false, error = e.messageRes()) } }
        }
    }

    private suspend fun <T> run(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        state.update { it.copy(error = e.messageRes()) }
        null
    }
}
