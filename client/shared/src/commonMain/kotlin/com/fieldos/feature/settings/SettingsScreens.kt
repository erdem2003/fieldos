package com.fieldos.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role as A11yRole
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.session.Role
import com.fieldos.core.settings.MemberAvatar
import com.fieldos.core.settings.OrgLogo
import com.fieldos.core.settings.OrgSettings
import com.fieldos.core.settings.Profile
import com.fieldos.core.settings.ThemeMode
import com.fieldos.core.settings.rememberImagePicker
import com.fieldos.core.roles.mayGrant
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.notifications.NotificationsViewModel
import com.fieldos.feature.notifications.PrefsDialog
import com.fieldos.feature.workforce.FilterMenu
import com.fieldos.feature.workforce.WorkforceDialog
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Figma: Ayarlar / Web · Ayarlar (Profil, Organizasyon, Kullanıcılar ve roller, Dil ve görünüm, Abonelik). */
@Composable
fun SettingsScreen(viewModel: SettingsViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Text(stringResource(Res.string.nav_settings), style = FosTheme.typography.h1, color = c.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
            Column(Modifier.width(220.dp), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                state.sections.forEach { s ->
                    val selected = state.section == s
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(FosTheme.radius.md)).background(if (selected) c.bgBrandSubtle else c.bgCanvas)
                            .selectable(selected, interactionSource = null, indication = null, role = A11yRole.Tab) { viewModel.select(s) }
                            .padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8),
                    ) {
                        Text(stringResource(s.title()), style = if (selected) FosTheme.typography.bodyStrong else FosTheme.typography.body, color = if (selected) c.textBrand else c.textPrimary)
                        Text(sectionHint(s, state), style = FosTheme.typography.caption, color = c.textTertiary)
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
                state.notice?.let { FosBanner(stringResource(it), FosBannerTone.Info) }
                when (state.section) {
                    SettingsSection.Profile -> ProfileSection(state, viewModel)
                    SettingsSection.Organization -> state.org?.let { OrganizationSection(it, state, viewModel) } ?: FosSkeletonList(rows = 3)
                    SettingsSection.Checklists -> com.fieldos.feature.inspections.ChecklistTemplatesSection(org.koin.compose.viewmodel.koinViewModel())
                    SettingsSection.Users -> UsersSection(state, viewModel)
                    SettingsSection.Roles -> RolesSection(org.koin.compose.viewmodel.koinViewModel())
                    SettingsSection.Audit -> AuditSection(org.koin.compose.viewmodel.koinViewModel())
                    SettingsSection.Appearance -> AppearanceSection(state, viewModel)
                    SettingsSection.EmailReports -> com.fieldos.feature.reports.EmailReportsSection(org.koin.compose.viewmodel.koinViewModel())
                    SettingsSection.Billing -> com.fieldos.feature.billing.BillingSection(org.koin.compose.viewmodel.koinViewModel())
                }
            }
        }
    }
}

private fun SettingsSection.title(): StringResource = when (this) {
    SettingsSection.Profile -> Res.string.set_profile
    SettingsSection.Organization -> Res.string.set_org
    SettingsSection.Checklists -> Res.string.tpl_title_short
    SettingsSection.Users -> Res.string.set_users
    SettingsSection.Roles -> Res.string.rl_title
    SettingsSection.Audit -> Res.string.al_title
    SettingsSection.Appearance -> Res.string.set_appearance
    SettingsSection.EmailReports -> Res.string.ers_title
    SettingsSection.Billing -> Res.string.bill_title
}

@Composable
private fun sectionHint(s: SettingsSection, state: SettingsState): String = when (s) {
    SettingsSection.Profile -> stringResource(Res.string.set_profile_hint)
    SettingsSection.Organization -> stringResource(Res.string.set_org_hint)
    SettingsSection.Checklists -> stringResource(Res.string.tpl_section_hint)
    SettingsSection.Users -> stringResource(Res.string.set_users_hint, state.users?.users?.size ?: 0, state.users?.invites?.size ?: 0)
    SettingsSection.Roles -> stringResource(Res.string.rl_hint, com.fieldos.core.roles.companyRoles().size)
    SettingsSection.Audit -> stringResource(Res.string.al_hint)
    SettingsSection.Appearance -> "${languageLabel(state.language)} · ${stringResource(state.theme.label())}"
    SettingsSection.EmailReports -> stringResource(Res.string.ers_hint)
    SettingsSection.Billing -> stringResource(Res.string.bill_hint)
}

@Composable
private fun languageLabel(code: String?) = when (code) {
    "en" -> "English"
    "tr" -> "Türkçe"
    else -> stringResource(Res.string.set_lang_device)
}

private fun ThemeMode.label(): StringResource = when (this) {
    ThemeMode.Light -> Res.string.set_theme_light
    ThemeMode.Dark -> Res.string.set_theme_dark
    ThemeMode.System -> Res.string.set_theme_system
}

@Composable
fun Role?.label(): String = com.fieldos.core.roles.roleName(this)

@Composable
private fun Card(title: StringResource, sub: StringResource? = null, content: @Composable ColumnScope.() -> Unit) {
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                Text(stringResource(title), style = FosTheme.typography.title, color = FosTheme.colors.textPrimary)
                sub?.let { Text(stringResource(it), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary) }
            }
            content()
        }
    }
}

@Composable
private fun ProfileSection(state: SettingsState, vm: SettingsViewModel) {
    val p = state.profile ?: return FosSkeletonList(rows = 3)
    var name by remember(p.uid, p.displayName) { mutableStateOf(p.displayName) }
    var phone by remember(p.uid, p.phone) { mutableStateOf(p.phone.orEmpty()) }
    val pick = rememberImagePicker(vm::uploadPhoto)
    Card(Res.string.set_profile, Res.string.set_profile_sub) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s20), verticalAlignment = Alignment.CenterVertically) {
            MemberAvatar(p.uid, p.displayName, p.photoVersion, size = FosAvatarSize.XLarge)
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    if (pick != null) FosButton(stringResource(Res.string.set_photo_upload), pick, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy)
                    if (p.photoVersion != null) FosButton(stringResource(Res.string.wf_remove), vm::removePhoto, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy)
                }
                Text(stringResource(Res.string.set_photo_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            FosTextField(name, { name = it }, stringResource(Res.string.set_name), Modifier.weight(1f), error = if (name.isNotEmpty() && name.trim().length < 2) stringResource(Res.string.error_required) else null)
            FosTextField(phone, { phone = it }, stringResource(Res.string.set_phone), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            FosTextField(p.email.orEmpty(), {}, stringResource(Res.string.set_email), Modifier.weight(1f), enabled = false)
            FosTextField(p.role.label(), {}, stringResource(Res.string.set_role), Modifier.weight(1f), enabled = false)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FosButton(stringResource(Res.string.wf_save), { vm.saveProfile(name, phone) }, size = FosButtonSize.Small, enabled = !state.busy && name.trim().length >= 2)
        }
    }
    Card(Res.string.set_security) {
        ActionRow(Res.string.set_password, Res.string.set_password_hint) {
            FosButton(stringResource(Res.string.set_password_button), vm::sendPasswordReset, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy)
        }
        FosDivider()
        ActionRow(Res.string.set_session, Res.string.set_session_hint) {
            FosButton(stringResource(Res.string.set_sign_out), vm::signOut, style = FosButtonStyle.Danger, size = FosButtonSize.Small)
        }
    }
}

@Composable
private fun ActionRow(title: StringResource, hint: StringResource, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Text(stringResource(title), style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
            Text(stringResource(hint), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        }
        action()
    }
}

private val Priorities = listOf("CRITICAL", "HIGH", "MEDIUM", "LOW")

@Composable
private fun OrganizationSection(org: OrgSettings, state: SettingsState, vm: SettingsViewModel) {
    var name by remember(org) { mutableStateOf(org.name) }
    var zone by remember(org) { mutableStateOf(org.timeZone) }
    val sla = remember(org) { Priorities.associateWith { mutableStateOf((org.slaHours[it] ?: 0).toString()) } }
    var interval by remember(org) { mutableStateOf(org.locationIntervalSeconds.toString()) }
    var retention by remember(org) { mutableStateOf(org.locationRetentionDays.toString()) }
    val pick = rememberImagePicker(vm::uploadLogo)
    fun number(text: String, range: IntRange) = text.trim().toIntOrNull()?.takeIf { it in range }
    val slaValues = Priorities.associateWith { number(sla.getValue(it).value, 1..720) }
    val valid = name.trim().length >= 2 && slaValues.values.all { it != null } && number(interval, 15..600) != null && number(retention, 1..90) != null
    Card(Res.string.set_company, Res.string.set_company_sub) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.CenterVertically) {
            OrgLogo(org.logoVersion, 64.dp)
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    if (pick != null) FosButton(stringResource(Res.string.set_logo_upload), pick, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy)
                    if (org.logoVersion != null) FosButton(stringResource(Res.string.wf_remove), vm::removeLogo, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy)
                }
                Text(stringResource(Res.string.set_logo_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            FosTextField(name, { name = it }, stringResource(Res.string.set_company_name), Modifier.weight(1f))
            FosTextField(zone, { zone = it }, stringResource(Res.string.set_time_zone), Modifier.weight(1f))
        }
    }
    Card(Res.string.set_sla, Res.string.set_sla_sub) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Priorities.forEach { p ->
                val field = sla.getValue(p)
                FosTextField(field.value, { field.value = it.filter(Char::isDigit) }, stringResource(Res.string.set_sla_hours, priorityName(p)), Modifier.weight(1f),
                    error = if (slaValues[p] == null) stringResource(Res.string.set_range, 1, 720) else null)
            }
        }
    }
    Card(Res.string.set_location, Res.string.set_location_sub) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            FosTextField(interval, { interval = it.filter(Char::isDigit) }, stringResource(Res.string.set_interval), Modifier.weight(1f), error = if (number(interval, 15..600) == null) stringResource(Res.string.set_range, 15, 600) else null)
            FosTextField(retention, { retention = it.filter(Char::isDigit) }, stringResource(Res.string.set_retention), Modifier.weight(1f), error = if (number(retention, 1..90) == null) stringResource(Res.string.set_range, 1, 90) else null)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        FosButton(stringResource(Res.string.wf_save), {
            vm.saveOrg(org.copy(name = name.trim(), timeZone = zone.trim(), slaHours = slaValues.mapValues { it.value!! }, locationIntervalSeconds = interval.trim().toInt(), locationRetentionDays = retention.trim().toInt()))
        }, size = FosButtonSize.Small, enabled = valid && !state.busy)
    }
}

@Composable
private fun priorityName(p: String) = stringResource(
    when (p) { "CRITICAL" -> Res.string.priority_critical; "HIGH" -> Res.string.priority_high; "MEDIUM" -> Res.string.priority_medium; else -> Res.string.priority_low },
)


@Composable
private fun UsersSection(state: SettingsState, vm: SettingsViewModel) {
    val users = state.users ?: return FosSkeletonList(rows = 4)
    val me = state.profile?.uid
    val c = FosTheme.colors
    val roles = com.fieldos.core.roles.companyRoles()
    val canAssign = state.me?.can("employees.assign_role") == true
    val canFreeze = state.me?.can("employees.freeze") == true
    var freezing by remember { mutableStateOf<Profile?>(null) }
    freezing?.let { who -> FreezeDialog(who.displayName, { freezing = null }) { reason -> vm.setDisabled(who.uid, true, reason); freezing = null } }
    Card(Res.string.set_users_title, Res.string.set_users_sub) {
        Text(stringResource(Res.string.set_users_count, users.users.size), style = FosTheme.typography.overline, color = c.textTertiary)
        users.users.forEach { u ->
            FosDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                MemberAvatar(u.uid, u.displayName, u.photoVersion, size = FosAvatarSize.Small)
                Column(Modifier.weight(1f)) {
                    Text(u.displayName + if (u.uid == me) " · " + stringResource(Res.string.set_you) else "", style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(u.email.orEmpty(), style = FosTheme.typography.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val current = roles.firstOrNull { it.id == u.role?.id }
                // Same kind only (customers stay customers); only roles this person may hand out.
                val choices = roles.filter { it.isCustomerRole == (current?.isCustomerRole ?: false) && state.me?.mayGrant(it) == true }
                if (u.uid == me || !canAssign || (current != null && state.me?.mayGrant(current) != true)) RoleChip(current, u.role.label())
                else FilterMenu(Res.string.set_role_value, current, choices, { it.name }, noneLabel = Res.string.role_other, allowNone = false) { r -> if (r != null && r.id != u.role?.id) vm.setRole(u.uid, Role(r.id)) }
                FosBadge(stringResource(if (u.disabled) Res.string.set_disabled else Res.string.set_active), if (u.disabled) FosBadgeTone.Neutral else FosBadgeTone.Success)
                if (u.uid != me && canFreeze) FosButton(
                    stringResource(if (u.disabled) Res.string.set_enable else Res.string.set_disable),
                    { if (u.disabled) vm.setDisabled(u.uid, false) else freezing = u },
                    style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy,
                )
            }
        }
    }
    Card(Res.string.set_invites) {
        if (users.invites.isEmpty()) Text(stringResource(Res.string.set_no_invites), style = FosTheme.typography.bodySmall, color = c.textTertiary)
        users.invites.forEach { i ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                Text(i.code, style = FosTheme.typography.mono, color = c.textPrimary)
                Text("${i.role.label()} · ${i.email} · ${i.expiresAtIso.take(10)}", Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                FosButton(stringResource(Res.string.wf_copy_code), { clipboard.setText(androidx.compose.ui.text.AnnotatedString(i.code)) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                FosButton(stringResource(Res.string.wo_cancel), { vm.cancelInvite(i.code) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy)
            }
        }
    }
}

@Composable
private fun AppearanceSection(state: SettingsState, vm: SettingsViewModel) {
    Card(Res.string.set_language, Res.string.set_language_sub) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Choice("Türkçe", state.language == "tr", Modifier.weight(1f)) { vm.setLanguage("tr") }
            Choice("English", state.language == "en", Modifier.weight(1f)) { vm.setLanguage("en") }
            Choice(stringResource(Res.string.set_lang_device), state.language == null, Modifier.weight(1f)) { vm.setLanguage(null) }
        }
    }
    Card(Res.string.set_theme, Res.string.set_theme_sub) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            ThemeMode.entries.forEach { m -> Choice(stringResource(m.label()), state.theme == m, Modifier.weight(1f)) { vm.setTheme(m) } }
        }
        Text(stringResource(Res.string.set_device_only), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = FosTheme.colors
    val shape = RoundedCornerShape(FosTheme.radius.lg)
    Row(
        modifier.background(if (selected) c.bgBrandSubtle else c.bgSurface, shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.borderBrand else c.borderDefault, shape)
            .selectable(selected, role = A11yRole.RadioButton, onClick = onClick)
            .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp).border(if (selected) 5.dp else 1.5.dp, if (selected) c.borderBrand else c.borderInput, RoundedCornerShape(9.dp)))
        Text(label, style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal), color = c.textPrimary)
    }
}

/** Figma: Ayarlar / Mobile · Profil. */
@Composable
fun MobileProfileScreen(
    viewModel: SettingsViewModel,
    notifications: NotificationsViewModel,
    teamName: String?,
    /** Supervisors: "Bugün 12 / 50 soru" and the way into the AI assistant (Figma: Mobile · Profil · AI girişi). */
    aiUsage: String? = null,
    onAssistant: (() -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ntf by notifications.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    val p = state.profile
    val pick = rememberImagePicker(viewModel::uploadPhoto)
    var editing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<String?>(null) }
    // Figma: Mobile · Profil · Kişisel bilgiler → Bilgilerim (employees only, not customers).
    var myInfo by remember { mutableStateOf(false) }
    val employee = (org.koin.compose.koinInject<com.fieldos.core.session.SessionManager>().session.value as? com.fieldos.core.session.SessionState.Ready)?.me?.isCustomer == false
    if (myInfo && p != null) {
        com.fieldos.feature.workforce.MyInfoScreen(p.uid) { myInfo = false }
        return
    }
    // Figma: Mobile · Aracımdaki stok (people who see their team's vehicle stock).
    var vanStock by remember { mutableStateOf(false) }
    val seesStock = (org.koin.compose.koinInject<com.fieldos.core.session.SessionManager>().session.value as? com.fieldos.core.session.SessionState.Ready)?.me?.can("stock.view") == true
    if (vanStock) {
        com.fieldos.feature.stock.VehicleStockScreen { vanStock = false }
        return
    }
    Column(Modifier.fillMaxSize().background(c.bgCanvas).verticalScroll(rememberScrollState()).padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
        Text(stringResource(Res.string.set_profile), style = FosTheme.typography.h2, color = c.textPrimary)
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        state.notice?.let { FosBanner(stringResource(it), FosBannerTone.Info) }
        if (p == null) {
            FosSkeletonList(rows = 3)
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.CenterVertically) {
            MemberAvatar(p.uid, p.displayName, p.photoVersion, size = FosAvatarSize.XLarge)
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                Text(p.displayName, style = FosTheme.typography.h3, color = c.textPrimary)
                Text(listOfNotNull(p.role.label(), teamName).joinToString(" · "), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                if (pick != null) Text(
                    stringResource(Res.string.set_photo_change), Modifier.clickable(role = A11yRole.Button, onClick = pick).padding(vertical = FosTheme.space.s4),
                    style = FosTheme.typography.bodyStrong, color = c.textBrand,
                )
            }
        }
        Group(Res.string.set_account) {
            Item(Res.string.set_name, p.displayName) { editing = true }
            Item(Res.string.set_phone, p.phone ?: "—") { editing = true }
            Item(Res.string.set_email, p.email.orEmpty(), last = true)
        }
        if (employee) Group(Res.string.pc_personal) {
            Item(Res.string.pc_my_info, stringResource(Res.string.pc_my_info_value), last = !seesStock) { myInfo = true }
            if (seesStock) Item(Res.string.st_my_van, null, last = true) { vanStock = true }
        }
        if (onAssistant != null) Group(Res.string.set_ai) {
            Item(Res.string.nav_ai_assistant, aiUsage, last = true, onClick = onAssistant)
        }
        Group(Res.string.set_app) {
            Item(Res.string.ntf_prefs_title, null) { notifications.openPrefs(true) }
            Item(Res.string.set_language, languageLabel(state.language)) { picking = "language" }
            Item(Res.string.set_theme, stringResource(state.theme.label()), last = true) { picking = "theme" }
        }
        Group(Res.string.set_security) {
            Item(Res.string.set_password_button, null, onClick = viewModel::sendPasswordReset)
            Item(Res.string.set_sign_out, null, last = true, danger = true, onClick = viewModel::signOut)
        }
    }
    if (editing && p != null) EditProfileDialog(p, state.busy, { editing = false }) { n, ph -> viewModel.saveProfile(n, ph); editing = false }
    when (picking) {
        "language" -> ChoiceDialog(stringResource(Res.string.set_language), listOf("tr" to "Türkçe", "en" to "English", null to stringResource(Res.string.set_lang_device)), state.language, { picking = null }) { viewModel.setLanguage(it); picking = null }
        "theme" -> ChoiceDialog(stringResource(Res.string.set_theme), ThemeMode.entries.map { it to stringResource(it.label()) }, state.theme, { picking = null }) { it?.let(viewModel::setTheme); picking = null }
    }
    if (ntf.prefsOpen) PrefsDialog(ntf, notifications)
}

@Composable
private fun Group(title: StringResource, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
        Text(stringResource(title).uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
        FosCard(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun Item(title: StringResource, value: String?, last: Boolean = false, danger: Boolean = false, onClick: (() -> Unit)? = null) {
    val c = FosTheme.colors
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = A11yRole.Button, onClick = onClick) else Modifier)
            .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s16),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(title), Modifier.weight(1f), style = FosTheme.typography.body, color = if (danger) c.textDanger else c.textPrimary)
        value?.let { Text(it, style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (onClick != null && !danger) com.fieldos.designsystem.icon.FosIcon(FosIcons.ChevronRight, tint = c.iconMuted, size = 16.dp)
    }
    if (!last) FosDivider()
}

@Composable
private fun EditProfileDialog(p: Profile, busy: Boolean, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf(p.displayName) }
    var phone by remember { mutableStateOf(p.phone.orEmpty()) }
    WorkforceDialog(stringResource(Res.string.set_account), onDismiss, width = 420.dp, footer = {
        FosButton(stringResource(Res.string.action_close), onDismiss, style = FosButtonStyle.Secondary)
        FosButton(stringResource(Res.string.wf_save), { onSave(name, phone) }, enabled = !busy && name.trim().length >= 2)
    }) {
        FosTextField(name, { name = it }, stringResource(Res.string.set_name), Modifier.fillMaxWidth())
        FosTextField(phone, { phone = it }, stringResource(Res.string.set_phone), Modifier.fillMaxWidth())
    }
}

@Composable
private fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        FosCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Text(title, style = FosTheme.typography.h3, color = FosTheme.colors.textPrimary)
                Spacer(Modifier.height(FosTheme.space.s4))
                options.forEach { (value, label) -> Choice(label, value == selected, Modifier.fillMaxWidth()) { onPick(value) } }
            }
        }
    }
}

/** A role with its color dot (Figma: Kullanıcılar · Rol ata). */
@Composable
fun RoleChip(role: com.fieldos.core.roles.CompanyRole?, fallback: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(role?.swatch ?: FosTheme.colors.borderStrong))
        Text(role?.name ?: fallback, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
    }
}

/** Freezing asks for an optional reason; it is kept in the change log (Figma: Değişiklik kaydı). */
@Composable
private fun FreezeDialog(name: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var reason by remember { mutableStateOf("") }
    WorkforceDialog(
        stringResource(Res.string.set_freeze_title, name), onDismiss,
        footer = {
            FosButton(stringResource(Res.string.wf_cancel), onDismiss, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.set_disable), { onConfirm(reason) }, style = FosButtonStyle.Danger)
        },
    ) {
        Text(stringResource(Res.string.set_freeze_body), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        FosTextField(reason, { if (it.length <= 200) reason = it }, stringResource(Res.string.set_freeze_reason), Modifier.fillMaxWidth())
    }
}
