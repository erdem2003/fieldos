package com.fieldos.feature.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Figma: Screens / Auth. Web ≥ 840dp: brand panel + form; below: single mobile column. */
@Composable
fun AuthFlowScreen(viewModel: AuthFlowViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize().background(FosTheme.colors.bgSurface)) {
        val width = maxWidth
        if (width >= 840.dp) {
            Row(Modifier.fillMaxSize()) {
                BrandPanel(Modifier.width(if (width >= 1280.dp) 560.dp else 400.dp).fillMaxHeight())
                Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(FosTheme.space.s48), contentAlignment = Alignment.Center) {
                    Column(Modifier.widthIn(max = 400.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
                        AuthContent(state, viewModel, mobile = false)
                    }
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
                    .padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s24),
                verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20),
            ) {
                if (state.screen == AuthScreen.Login) Logo()
                Spacer(Modifier.weight(1f).height(FosTheme.space.s24))
                AuthContent(state, viewModel, mobile = true)
            }
        }
    }
}

/** The auth layout (brand panel on wide screens) for pages outside the sign-in flow, e.g. set password. */
@Composable
fun AuthFrame(content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(FosTheme.colors.bgSurface)) {
        val width = maxWidth
        if (width >= 840.dp) {
            Row(Modifier.fillMaxSize()) {
                BrandPanel(Modifier.width(if (width >= 1280.dp) 560.dp else 400.dp).fillMaxHeight())
                Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(FosTheme.space.s48), contentAlignment = Alignment.Center) {
                    Column(Modifier.widthIn(max = 400.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20), content = content)
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
                    .padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s24),
                verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20),
            ) {
                Logo()
                Spacer(Modifier.height(FosTheme.space.s24))
                content()
            }
        }
    }
}

@Composable
private fun ColumnScope.AuthContent(state: AuthUiState, vm: AuthFlowViewModel, mobile: Boolean) {
    when (state.screen) {
        AuthScreen.Login -> Login(state, vm, mobile)
        AuthScreen.ResetPassword -> ResetPassword(state, vm)
        AuthScreen.RegisterAccount -> RegisterAccount(state, vm)
        AuthScreen.RegisterCompany -> RegisterCompany(state, vm)
        AuthScreen.JoinInvite -> JoinInvite(state, vm)
    }
}

@Composable
private fun ColumnScope.Login(state: AuthUiState, vm: AuthFlowViewModel, mobile: Boolean) {
    Header(Res.string.auth_login_title, if (mobile) Res.string.auth_login_subtitle_mobile else Res.string.auth_login_subtitle_web)
    EmailField(state, vm, Res.string.auth_email)
    FosTextField(
        state.password, { v -> vm.update { it.copy(password = v) } }, stringResource(Res.string.auth_password),
        Modifier.fillMaxWidth(), isPassword = true,
        error = when {
            state.message == AuthMessage.InvalidCredentials -> stringResource(Res.string.error_invalid_credentials)
            AuthField.Password in state.invalid -> stringResource(Res.string.error_required)
            else -> null
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { vm.signIn() }),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        FosButton(stringResource(Res.string.auth_forgot_password), { vm.navigate(AuthScreen.ResetPassword) }, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
    }
    GeneralError(state.message.takeIf { it != AuthMessage.InvalidCredentials })
    FosButton(stringResource(Res.string.auth_sign_in), vm::signIn, Modifier.fillMaxWidth(), enabled = !state.loading)
    if (mobile) {
        OrDivider()
        FosButton(stringResource(Res.string.auth_join_with_code), { vm.navigate(AuthScreen.JoinInvite) }, Modifier.fillMaxWidth(), style = FosButtonStyle.Secondary, icon = FosIcons.Scan)
    } else {
        FosDivider()
        LinkRow(Res.string.auth_no_account, Res.string.auth_create_company_account) { vm.navigate(AuthScreen.RegisterAccount) }
        LinkRow(Res.string.auth_have_invite, Res.string.auth_join_with_code) { vm.navigate(AuthScreen.JoinInvite) }
    }
}

@Composable
private fun ColumnScope.ResetPassword(state: AuthUiState, vm: AuthFlowViewModel) {
    BackLink(Res.string.auth_back_to_login) { vm.navigate(AuthScreen.Login) }
    Header(Res.string.auth_reset_title, Res.string.auth_reset_subtitle)
    EmailField(state, vm, Res.string.auth_email, onDone = vm::sendPasswordReset)
    GeneralError(state.message)
    FosButton(stringResource(Res.string.auth_reset_send), vm::sendPasswordReset, Modifier.fillMaxWidth(), enabled = !state.loading)
    if (state.resetSent) FosBanner(stringResource(Res.string.auth_reset_sent), FosBannerTone.Info, Modifier.background(FosTheme.colors.bgBrandSubtle, RoundedCornerShape(FosTheme.radius.md)))
}

@Composable
private fun ColumnScope.RegisterAccount(state: AuthUiState, vm: AuthFlowViewModel) {
    Stepper(1, Res.string.auth_step_account)
    Header(Res.string.auth_register_title, Res.string.auth_register_subtitle)
    FosTextField(state.fullName, { v -> vm.update { it.copy(fullName = v) } }, stringResource(Res.string.auth_full_name), Modifier.fillMaxWidth(),
        error = requiredError(AuthField.FullName in state.invalid))
    EmailField(state, vm, Res.string.auth_work_email)
    FosTextField(
        state.password, { v -> vm.update { it.copy(password = v) } }, stringResource(Res.string.auth_password), Modifier.fillMaxWidth(),
        isPassword = true, helper = stringResource(Res.string.auth_password_hint),
        error = if (AuthField.Password in state.invalid || state.message == AuthMessage.WeakPassword) stringResource(Res.string.error_weak_password) else null,
    )
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        FosCheckbox(state.termsAccepted, { v -> vm.update { it.copy(termsAccepted = v) } }, stringResource(Res.string.auth_terms))
        if (AuthField.Terms in state.invalid) Text(stringResource(Res.string.error_terms_required), style = FosTheme.typography.caption, color = FosTheme.colors.textDanger)
    }
    GeneralError(state.message.takeIf { it != AuthMessage.WeakPassword })
    FosButton(stringResource(Res.string.auth_continue), vm::submitAccount, Modifier.fillMaxWidth(), enabled = !state.loading)
    LinkRow(Res.string.auth_have_account, Res.string.auth_sign_in) { vm.navigate(AuthScreen.Login) }
}

@Composable
private fun ColumnScope.RegisterCompany(state: AuthUiState, vm: AuthFlowViewModel) {
    Stepper(2, Res.string.auth_step_company)
    Header(Res.string.auth_company_title, Res.string.auth_company_subtitle)
    FosTextField(state.companyName, { v -> vm.update { it.copy(companyName = v) } }, stringResource(Res.string.auth_company_name), Modifier.fillMaxWidth(),
        error = requiredError(AuthField.CompanyName in state.invalid))
    FosTextField(state.sector, { v -> vm.update { it.copy(sector = v) } }, stringResource(Res.string.auth_sector), Modifier.fillMaxWidth(),
        error = requiredError(AuthField.Sector in state.invalid))
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        Text(stringResource(Res.string.auth_team_size), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        FosSegmentedControl(TeamSize.entries, state.teamSize, { v -> vm.update { it.copy(teamSize = v) } }, { it.label })
    }
    FosTextField(state.timeZone, { v -> vm.update { it.copy(timeZone = v) } }, stringResource(Res.string.auth_time_zone), Modifier.fillMaxWidth(),
        error = requiredError(AuthField.TimeZone in state.invalid))
    GeneralError(state.message)
    FosButton(stringResource(Res.string.auth_create_company), vm::createCompany, Modifier.fillMaxWidth(), enabled = !state.loading)
    Text(stringResource(Res.string.auth_plan_later), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
}

@Composable
private fun ColumnScope.JoinInvite(state: AuthUiState, vm: AuthFlowViewModel) {
    BackLink(Res.string.auth_back) { vm.navigate(AuthScreen.Login) }
    Header(Res.string.auth_join_title, Res.string.auth_join_subtitle)
    FosTextField(
        state.inviteCode, { v -> vm.update { it.copy(inviteCode = v.uppercase(), invite = null) } }, stringResource(Res.string.auth_invite_code), Modifier.fillMaxWidth(),
        error = when {
            AuthField.InviteCode in state.invalid -> stringResource(Res.string.error_required)
            state.message == AuthMessage.InviteInvalid -> stringResource(Res.string.error_invite_invalid)
            else -> null
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { vm.checkInvite() }),
    )
    val invite = state.invite
    if (invite == null) {
        GeneralError(state.message.takeIf { it != AuthMessage.InviteInvalid })
        FosButton(stringResource(Res.string.auth_check_code), vm::checkInvite, Modifier.fillMaxWidth(), style = FosButtonStyle.Secondary, enabled = !state.loading)
        return
    }
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().background(FosTheme.colors.bgSurfaceSubtle).padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                FosAvatar(invite.organizationName.initials(), size = FosAvatarSize.Large)
                Column {
                    Text(invite.organizationName, style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
                    Text(invite.teamName?.let { stringResource(Res.string.auth_invited_by, it, invite.invitedBy) } ?: stringResource(Res.string.auth_invited_by_only, invite.invitedBy), style = FosTheme.typography.caption, color = FosTheme.colors.textSecondary)
                }
            }
            FosBadge(stringResource(Res.string.auth_role, invite.roleName ?: invite.role.id), FosBadgeTone.Brand)
        }
    }
    FosTextField(state.fullName, { v -> vm.update { it.copy(fullName = v) } }, stringResource(Res.string.auth_full_name), Modifier.fillMaxWidth(),
        helper = stringResource(Res.string.auth_full_name_hint), error = requiredError(AuthField.FullName in state.invalid))
    FosTextField(invite.email, {}, stringResource(Res.string.auth_email), Modifier.fillMaxWidth(), enabled = false, helper = stringResource(Res.string.auth_invite_sent_to))
    FosTextField(
        state.password, { v -> vm.update { it.copy(password = v) } }, stringResource(Res.string.auth_set_password), Modifier.fillMaxWidth(),
        isPassword = true, helper = stringResource(Res.string.auth_password_hint),
        error = if (AuthField.Password in state.invalid || state.message == AuthMessage.WeakPassword) stringResource(Res.string.error_weak_password) else null,
    )
    GeneralError(state.message.takeIf { it != AuthMessage.WeakPassword })
    FosButton(stringResource(Res.string.auth_join_submit), vm::joinWithInvite, Modifier.fillMaxWidth(), enabled = !state.loading)
}

// ---- building blocks

@Composable
private fun EmailField(state: AuthUiState, vm: AuthFlowViewModel, label: StringResource, onDone: (() -> Unit)? = null) {
    FosTextField(
        state.email, { v -> vm.update { it.copy(email = v) } }, stringResource(label), Modifier.fillMaxWidth(),
        placeholder = stringResource(Res.string.auth_email_placeholder),
        error = when {
            AuthField.Email in state.invalid -> stringResource(Res.string.error_invalid_email)
            state.message == AuthMessage.EmailInUse -> stringResource(Res.string.error_email_in_use)
            else -> null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
    )
}

@Composable
private fun Header(title: StringResource, subtitle: StringResource) {
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
        Text(stringResource(title), style = FosTheme.typography.h1, color = FosTheme.colors.textPrimary)
        Text(stringResource(subtitle), style = FosTheme.typography.body, color = FosTheme.colors.textSecondary)
    }
}

@Composable
private fun Stepper(step: Int, label: StringResource) {
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
        Text(stringResource(label), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            repeat(2) { i ->
                Box(Modifier.weight(1f).height(4.dp).background(if (i < step) FosTheme.colors.bgBrand else FosTheme.colors.trackDefault, RoundedCornerShape(2.dp)))
            }
        }
    }
}

@Composable
private fun BackLink(label: StringResource, onClick: () -> Unit) {
    FosButton(stringResource(label), onClick, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.ChevronLeft)
}

@Composable
private fun LinkRow(prompt: StringResource, action: StringResource, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(prompt), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        FosButton(stringResource(action), onClick, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
    }
}

@Composable
private fun OrDivider() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
        FosDivider(Modifier.weight(1f))
        Text(stringResource(Res.string.auth_or), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        FosDivider(Modifier.weight(1f))
    }
}

@Composable
private fun GeneralError(message: AuthMessage?) {
    val res = when (message) {
        null, AuthMessage.InvalidCredentials, AuthMessage.EmailInUse -> return
        AuthMessage.WeakPassword -> Res.string.error_weak_password
        AuthMessage.InvalidEmail -> Res.string.error_invalid_email
        AuthMessage.UserDisabled -> Res.string.error_user_disabled
        AuthMessage.TooManyRequests -> Res.string.error_too_many_requests
        AuthMessage.Network -> Res.string.error_network
        AuthMessage.InviteInvalid -> Res.string.error_invite_invalid
        AuthMessage.Unknown -> Res.string.error_unknown
    }
    FosBanner(stringResource(res), if (message == AuthMessage.Network) FosBannerTone.Offline else FosBannerTone.Error)
}

@Composable
private fun requiredError(invalid: Boolean): String? = if (invalid) stringResource(Res.string.error_required) else null

@Composable
private fun Logo(onBrand: Boolean = false) {
    val c = FosTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).background(if (onBrand) c.bgSurface else c.bgBrand, RoundedCornerShape(FosTheme.radius.md)), contentAlignment = Alignment.Center) {
            Text("F", style = FosTheme.typography.title, color = if (onBrand) c.textBrand else c.textOnBrand)
        }
        Text(stringResource(Res.string.app_name), style = FosTheme.typography.h3, color = if (onBrand) c.textOnBrand else c.textPrimary)
    }
}

@Composable
private fun BrandPanel(modifier: Modifier) {
    val c = FosTheme.colors
    Column(modifier.background(c.bgBrand).padding(FosTheme.space.s64), verticalArrangement = Arrangement.SpaceBetween) {
        Logo(onBrand = true)
        Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
            Text(stringResource(Res.string.auth_brand_headline), style = FosTheme.typography.display, color = c.textOnBrand)
            listOf(Res.string.auth_brand_point_1, Res.string.auth_brand_point_2, Res.string.auth_brand_point_3).forEach {
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                    FosIcon(FosIcons.Check, tint = c.iconOnBrand, size = 18.dp)
                    Text(stringResource(it), style = FosTheme.typography.bodyLarge, color = c.textOnBrand)
                }
            }
        }
        Text(stringResource(Res.string.auth_copyright), style = FosTheme.typography.caption, color = c.textOnBrand)
    }
}


private fun String.initials(): String = split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
