package com.fieldos.feature.workforce

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.ktor.http.encodeURLParameter
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.session.Role as UserRole
import com.fieldos.core.roles.mayGrant
import com.fieldos.core.workforce.AvailabilityMode
import com.fieldos.core.workforce.CreatedInvite
import com.fieldos.core.workforce.InviteRequest
import com.fieldos.core.workforce.Shift
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val TabLabels = mapOf(
    EmployeeTab.All to Res.string.wf_tab_all,
    EmployeeTab.InField to Res.string.wf_tab_in_field,
    EmployeeTab.Available to Res.string.wf_tab_available,
    EmployeeTab.OffShift to Res.string.wf_tab_off,
    EmployeeTab.Away to Res.string.wf_tab_away,
)

/** Roles a manager can invite from this page (admins are invited by company admins only; server enforces). */

/** Figma: Workforce / Web · Çalışanlar. */
@OptIn(ExperimentalTime::class)
@Composable
fun EmployeesScreen(viewModel: EmployeesViewModel, onOpen: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.wf_employees_title), style = FosTheme.typography.h1, color = c.textPrimary)
                if (!state.loading) Text(
                    stringResource(Res.string.wf_employees_summary, state.members.size, state.teams.size, state.count(EmployeeTab.InField)),
                    style = FosTheme.typography.bodySmall, color = c.textSecondary,
                )
            }
            if (state.canManage) FosButton(stringResource(Res.string.pc_add_employee), { viewModel.openInvite(true) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
        }
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
                EmployeeTab.entries.forEach { tab ->
                    val selected = tab == state.tab
                    Column(Modifier.selectable(selected, role = Role.Tab) { viewModel.selectTab(tab) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                        Text(
                            stringResource(Res.string.wo_tab_count, stringResource(TabLabels.getValue(tab)), state.count(tab)),
                            style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                            color = if (selected) c.textPrimary else c.textTertiary,
                        )
                        Box(Modifier.height(2.dp).width(if (selected) 40.dp else 0.dp).background(c.bgBrand))
                    }
                }
            }
            FosDivider()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosSearchField(state.query, viewModel::search, stringResource(Res.string.wf_employees_search), Modifier.width(320.dp), shortcut = null)
            FilterMenu(Res.string.wf_filter_role, state.role, com.fieldos.core.roles.companyRoles().filter { !it.isCustomerRole }.map { UserRole(it.id) }, { roleLabel(it) }, onSelect = viewModel::filterRole)
            FilterMenu(Res.string.wf_filter_team, state.teams.firstOrNull { it.id == state.teamId }, state.teams, { it.name }) { viewModel.filterTeam(it?.id) }
        }
        FosCard(Modifier.fillMaxWidth().weight(1f)) {
            TableHeader(
                listOf(
                    Res.string.wf_col_employee to null, Res.string.wf_col_role to 130, Res.string.wf_col_team to 160,
                    Res.string.wf_col_skills to 180, Res.string.wf_col_status to 110, Res.string.wf_col_shift to 110, Res.string.wf_col_active to 60,
                ),
                Modifier.background(c.bgSurfaceSubtle).padding(horizontal = FosTheme.space.s20),
            )
            val error = state.error
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.loading && state.members.isEmpty() -> FosSkeletonList(modifier = Modifier.padding(FosTheme.space.s16))
                    error != null && state.members.isEmpty() -> FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(error), Modifier.align(Alignment.Center)) {
                        FosButton(stringResource(Res.string.action_retry), viewModel::refresh, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
                    }
                    state.visible.isEmpty() -> FosStateBlock(FosStateType.Empty, stringResource(Res.string.wf_employees_empty), "", Modifier.align(Alignment.Center))
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(state.visible, key = { it.uid }) { m ->
                            FosDivider()
                            Row(
                                Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(m.uid) }.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s8),
                                horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                                    com.fieldos.core.settings.MemberAvatar(m.uid, m.displayName, m.photoVersion, brand = m.role == UserRole.TeamLeader)
                                    Column {
                                        Text(m.displayName, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1)
                                        Text(m.email.orEmpty(), style = FosTheme.typography.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Text(roleLabel(m.role), Modifier.width(130.dp), style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1)
                                Text(state.teamNames[m.teamId] ?: "—", Modifier.width(160.dp), style = FosTheme.typography.bodySmall, color = if (m.teamId == null) c.textTertiary else c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(m.skills.joinToString(" · ").ifEmpty { "—" }, Modifier.width(180.dp), style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Box(Modifier.width(110.dp)) { PresenceBadge(m.presence) }
                                Text(todayShift(m.schedule), Modifier.width(110.dp), style = FosTheme.typography.monoSmall, color = c.textSecondary)
                                Text(m.activeWorkOrders.toString(), Modifier.width(60.dp), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                            }
                        }
                    }
                }
            }
        }
        if (state.canManage && state.invites.isNotEmpty()) PendingInvites(state)
    }
    if (state.inviteOpen) InviteDialog(state, viewModel)
}

@OptIn(ExperimentalTime::class)
@Composable
private fun PendingInvites(state: EmployeesState) {
    val clipboard = LocalClipboardManager.current
    val now = Clock.System.now()
    InfoCard(stringResource(Res.string.wf_pending_invites, state.invites.size), gap = FosTheme.space.s4) {
        state.invites.take(3).forEach { i ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                Text(i.email, Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(roleLabel(i.role), Modifier.width(130.dp), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
                Text(i.teamName ?: "—", Modifier.width(150.dp), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary, maxLines = 1)
                Text(i.code, Modifier.width(110.dp), style = FosTheme.typography.mono, color = FosTheme.colors.textPrimary)
                Text(
                    stringResource(Res.string.wf_days_left, ((i.expiresAt - now).inWholeHours / 24 + 1).toInt()),
                    Modifier.width(80.dp), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary,
                )
                FosButton(stringResource(Res.string.wf_copy_code), { clipboard.setText(AnnotatedString(i.code)) }, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
            }
        }
    }
}

/** Figma: Workforce / Dialog · Çalışan davet et → Davet oluşturuldu. */
@OptIn(ExperimentalTime::class)
@Composable
private fun InviteDialog(state: EmployeesState, vm: EmployeesViewModel) {
    val created = state.created
    if (created != null) return InviteCreatedDialog(created, state.createdFor, state.teamNames, { vm.openInvite(false) }, { vm.openInvite(true) })
    state.account?.let { l -> return PasswordLinkDialog(state.accountName.orEmpty(), l, { vm.openInvite(false) }, { vm.openInvite(true) }, created = true) }
    var email by remember { mutableStateOf("") }
    var customer by remember { mutableStateOf(false) }
    // Figma: Dialog · Çalışan ekle — create the account now (default) or send an invite code.
    var direct by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var position by remember { mutableStateOf("") }
    var department by remember { mutableStateOf("") }
    var sendEmail by remember { mutableStateOf(true) }
    val account = direct && !customer
    var team by remember { mutableStateOf<Team?>(null) }
    var emailError by remember { mutableStateOf(false) }
    // Roles this person may hand out (the server checks the same: nothing above one's own permissions).
    val me = (org.koin.compose.koinInject<com.fieldos.core.session.SessionManager>().session.value as? com.fieldos.core.session.SessionState.Ready)?.me
    val grantable = com.fieldos.core.roles.companyRoles().filter { me?.mayGrant(it) == true }
    val choices = grantable.filter { it.isCustomerRole == customer }
    var picked by remember { mutableStateOf<String?>(null) }
    val role = choices.firstOrNull { it.id == picked } ?: choices.firstOrNull { !it.system } ?: choices.firstOrNull()
    WorkforceDialog(
        stringResource(if (account) Res.string.pc_add_employee else Res.string.wf_invite), { vm.openInvite(false) },
        footer = {
            FosButton(stringResource(Res.string.wf_cancel), { vm.openInvite(false) }, style = FosButtonStyle.Secondary)
            FosButton(stringResource(if (account) Res.string.pc_create_account else Res.string.wf_create_invite), {
                if (!Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(email.trim())) emailError = true
                else if (role != null && account) vm.createAccount(
                    com.fieldos.core.people.NewAccount(
                        name.trim(), email.trim(), role.id, phone.trim().ifEmpty { null }, team?.id,
                        position.trim().ifEmpty { null }, department.trim().ifEmpty { null }, sendEmail,
                    ),
                )
                else if (role != null) vm.invite(InviteRequest(email.trim(), UserRole(role.id), team?.id.takeIf { !customer }))
            }, icon = if (account) FosIcons.Check else FosIcons.Send, enabled = !state.busy && role != null && (!account || name.isNotBlank()))
        },
    ) {
        // Customers report faults from their own small app; they have no employee role and no team.
        Text(stringResource(Res.string.wf_invite_kind), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        FosSegmentedControl(listOf(false, true), customer, { c -> customer = c; picked = null },
            { c -> stringResource(if (c) Res.string.role_customer else Res.string.wf_kind_employee) })
        if (!customer) FosSegmentedControl(listOf(true, false), direct, { direct = it },
            { d -> stringResource(if (d) Res.string.pc_mode_account else Res.string.pc_mode_invite) })
        if (account) Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            FosTextField(name, { name = it.take(80) }, stringResource(Res.string.pc_full_name), Modifier.weight(1f))
            FosTextField(phone, { phone = it.take(20) }, stringResource(Res.string.pc_phone_optional), Modifier.weight(1f))
        }
        FosTextField(email, { email = it; emailError = false }, stringResource(Res.string.wf_email), Modifier.fillMaxWidth(),
            helper = if (account) stringResource(Res.string.pc_email_help) else null,
            error = if (emailError) stringResource(Res.string.error_invalid_email) else null)
        if (choices.isEmpty()) {
            // A new company has only the owner role until roles are created (Settings > Roles).
            FosBanner(stringResource(if (customer) Res.string.rl_no_customer_role else Res.string.rl_no_roles_yet), FosBannerTone.Info)
        } else if (choices.size > 1) {
            Text(stringResource(Res.string.wf_role), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
            FilterMenu(Res.string.set_role_value, role, choices, { it.name }, noneLabel = Res.string.role_other, allowNone = false) { r -> if (r != null) picked = r.id }
        }
        if (!customer) {
            Text(stringResource(Res.string.wf_team_optional), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
            FilterMenu(Res.string.wf_filter_team, team, state.teams, { it.name }, noneLabel = Res.string.wf_no_team) { team = it }
        } else {
            Text(stringResource(Res.string.wf_customer_info), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        }
        if (account) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                FosTextField(position, { position = it.take(80) }, stringResource(Res.string.pc_position_optional), Modifier.weight(1f))
                FosTextField(department, { department = it.take(80) }, stringResource(Res.string.pc_department_optional), Modifier.weight(1f))
            }
            FosCheckbox(sendEmail, { sendEmail = it }, stringResource(Res.string.pc_send_email))
        }
        Box(Modifier.fillMaxWidth().background(FosTheme.colors.bgBrandSubtle, RoundedCornerShape(FosTheme.radius.md)).padding(FosTheme.space.s12)) {
            Text(stringResource(if (account) Res.string.pc_account_info else Res.string.wf_invite_info), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun InviteCreatedDialog(created: CreatedInvite, request: InviteRequest?, teamNames: Map<String, String>, onClose: () -> Unit, onAnother: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var copied by remember { mutableStateOf(false) }
    // No e-mail service (cost decision): the admin's own mail app or WhatsApp sends the code.
    val message = stringResource(Res.string.wf_invite_message, created.code)
    val subject = stringResource(Res.string.wf_invite_subject)
    WorkforceDialog(
        stringResource(Res.string.wf_invite_created), onClose,
        footer = {
            FosButton(stringResource(Res.string.wf_another_invite), onAnother, style = FosButtonStyle.Secondary, icon = FosIcons.Plus)
            FosButton(
                stringResource(if (copied) Res.string.wf_copied else Res.string.wf_copy_code),
                { clipboard.setText(AnnotatedString(created.code)); copied = true }, icon = if (copied) FosIcons.Check else FosIcons.Doc,
            )
        },
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            Box(Modifier.size(56.dp).background(FosTheme.colors.bgSuccessSubtle, CircleShape), contentAlignment = Alignment.Center) {
                FosIcon(FosIcons.Check, FosTheme.colors.statusSuccess, size = 28.dp)
            }
            if (request != null) Text(
                listOfNotNull(request.email, roleLabel(request.role), request.teamId?.let { teamNames[it] }).joinToString(" · "),
                style = FosTheme.typography.body, color = FosTheme.colors.textSecondary, textAlign = TextAlign.Center,
            )
            Box(
                Modifier.background(FosTheme.colors.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.lg))
                    .border(1.dp, FosTheme.colors.borderDefault, RoundedCornerShape(FosTheme.radius.lg)).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12),
            ) { Text(created.code, style = FosTheme.typography.kpi, color = FosTheme.colors.textPrimary) }
            Text(
                stringResource(Res.string.wf_invite_created_hint, Instant.parse(created.expiresAtIso).ddMMhhmm()),
                style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary, textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                FosButton(
                    stringResource(Res.string.wf_send_email),
                    { uriHandler.openUri("mailto:${request?.email.orEmpty()}?subject=${subject.encodeURLParameter()}&body=${message.encodeURLParameter()}") },
                    style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Message,
                )
                FosButton(
                    stringResource(Res.string.wf_send_whatsapp), { uriHandler.openUri("https://wa.me/?text=${message.encodeURLParameter()}") },
                    style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Message,
                )
            }
        }
    }
}

private val DayLabels = listOf(
    Res.string.wf_day_mon, Res.string.wf_day_tue, Res.string.wf_day_wed, Res.string.wf_day_thu,
    Res.string.wf_day_fri, Res.string.wf_day_sat, Res.string.wf_day_sun,
)
private val TimeRegex = Regex("^([01]\\d|2[0-3]):[0-5]\\d$|^24:00$")

/** Figma: Workforce / Web · Çalışan detayı. */
@OptIn(ExperimentalTime::class)
@Composable
fun EmployeeDetailScreen(viewModel: EmployeeDetailViewModel, onBack: () -> Unit, onOpenWorkOrder: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val m = state.member
    val c = FosTheme.colors
    if (m == null) {
        Box(Modifier.fillMaxSize().padding(FosTheme.space.s32), contentAlignment = Alignment.Center) {
            if (state.loading) FosSkeletonList(modifier = Modifier.widthIn(max = 640.dp))
            else FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(state.error ?: Res.string.error_unknown)) {
                FosButton(stringResource(Res.string.action_retry), viewModel::refresh, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
            }
        }
        return
    }
    val detail = state.detail!!
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Breadcrumb(stringResource(Res.string.wf_employees_title), m.displayName, onBack)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.CenterVertically) {
            com.fieldos.core.settings.MemberAvatar(m.uid, m.displayName, m.photoVersion, size = FosAvatarSize.Large, brand = false)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(m.displayName, style = FosTheme.typography.h1, color = c.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    PresenceBadge(m.presence)
                    Text(listOfNotNull(roleLabel(m.role), state.team?.name, m.email).joinToString(" · "), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                }
            }
            if (state.canManage) FosButton(stringResource(Res.string.wf_edit_skills), { viewModel.openSkills(true) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Settings)
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        // Figma: Web · Çalışan kartı — Genel bilgiler · Müsaitlik ve saatler · Görev geçmişi.
        var tab by remember { mutableStateOf(0) }
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
                listOf(Res.string.pc_tab_general, Res.string.pc_tab_availability, Res.string.pc_tab_history).forEachIndexed { i, label ->
                    val selected = i == tab
                    Column(Modifier.selectable(selected, role = Role.Tab) { tab = i }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                        Text(
                            stringResource(label),
                            style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                            color = if (selected) c.textPrimary else c.textTertiary,
                        )
                        Box(Modifier.height(2.dp).width(if (selected) 40.dp else 0.dp).background(c.bgBrand))
                    }
                }
            }
            FosDivider()
        }
        val person = org.koin.compose.viewmodel.koinViewModel<PersonCardViewModel>(key = "person-${m.uid}") { org.koin.core.parameter.parametersOf(m.uid) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                if (tab == 0) PersonInfoCards(person, state.members)
                if (tab == 1) InfoCard(stringResource(Res.string.wf_availability), gap = FosTheme.space.s12) {
                    if (state.canManage) FosSegmentedControl(AvailabilityMode.entries, m.availability, viewModel::chooseAvailability, { it.label() })
                    else PresenceBadge(m.presence)
                    val until = m.availabilityUntil
                    Text(
                        when {
                            m.availability != AvailabilityMode.Schedule && until != null -> stringResource(Res.string.wf_until, until.ddMMhhmm())
                            m.availability != AvailabilityMode.Schedule -> stringResource(Res.string.wf_until_changed)
                            else -> stringResource(Res.string.wf_availability_hint)
                        },
                        style = FosTheme.typography.bodySmall, color = c.textSecondary,
                    )
                }
                if (tab == 1) InfoCard(stringResource(Res.string.wf_weekly_hours), gap = 0.dp) {
                    state.schedule.forEachIndexed { day, shift ->
                        ShiftRow(stringResource(DayLabels[day]), shift, state.canManage) { viewModel.editShift(day, it) }
                    }
                    Text(stringResource(Res.string.wf_tz_hint), Modifier.padding(top = FosTheme.space.s8), style = FosTheme.typography.caption, color = c.textTertiary)
                    val draft = state.scheduleDraft
                    if (draft != null) {
                        val valid = draft.all { s -> s == null || (TimeRegex.matches(s.start) && TimeRegex.matches(s.end) && s.start != s.end) }
                        Row(Modifier.fillMaxWidth().padding(top = FosTheme.space.s12), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.End)) {
                            FosButton(stringResource(Res.string.wf_cancel), viewModel::discardSchedule, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                            FosButton(stringResource(Res.string.wf_save), { viewModel.saveSchedule() }, size = FosButtonSize.Small, icon = FosIcons.Check, enabled = valid && !state.busy)
                        }
                    }
                }
                if (tab == 2) InfoCard(stringResource(Res.string.wf_history)) {
                    if (detail.history.isEmpty()) Text(stringResource(Res.string.wf_none_yet), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                    detail.history.forEach { w ->
                        Row(Modifier.fillMaxWidth().clickable { onOpenWorkOrder(w.id) }, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                            Text(w.number, style = FosTheme.typography.monoSmall, color = c.textTertiary)
                            Text(w.title, Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(w.updatedAt.ddMMhhmm(), style = FosTheme.typography.caption, color = c.textSecondary)
                        }
                    }
                }
            }
            Column(Modifier.width(360.dp), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                AccountActionsCard(person)
                InfoCard(stringResource(Res.string.wf_this_week)) {
                    KeyValueRow(stringResource(Res.string.wf_completed), detail.week.completed.toString())
                    KeyValueRow(stringResource(Res.string.wf_active), detail.week.active.toString())
                    KeyValueRow(stringResource(Res.string.wf_avg_completion), detail.week.avgCompletionMinutes?.let { minutesText(it) } ?: "—")
                    KeyValueRow(stringResource(Res.string.wf_sla_rate), detail.week.slaMetRatio?.let { "%" + kotlin.math.round(it * 100).toInt() } ?: "—")
                }
                InfoCard(stringResource(Res.string.wf_skills)) {
                    if (m.skills.isEmpty()) Text("—", style = FosTheme.typography.bodySmall, color = c.textTertiary) else SkillChips(m.skills)
                    Text(stringResource(Res.string.wf_skills_from_list), style = FosTheme.typography.caption, color = c.textTertiary)
                }
            }
        }
    }
    state.leaveDialog?.let { mode -> LeaveDialog(mode, state.busy, viewModel::closeLeaveDialog) { days -> viewModel.setLeave(mode, days) } }
    if (state.skillsOpen) MemberSkillsDialog(m.skills, state.skills, state.busy, { viewModel.openSkills(false) }, viewModel::saveSkills)
}

@Composable
private fun AvailabilityMode.label(): String = stringResource(
    when (this) {
        AvailabilityMode.Schedule -> Res.string.wf_by_schedule
        AvailabilityMode.Leave -> Res.string.wf_leave
        AvailabilityMode.Sick -> Res.string.wf_sick
    },
)

@Composable
private fun minutesText(total: Int): String =
    if (total >= 60) stringResource(Res.string.dur_hours_minutes, total / 60, total % 60) else stringResource(Res.string.dur_minutes, total)

@Composable
private fun ShiftRow(day: String, shift: Shift?, editable: Boolean, onChange: (Shift?) -> Unit) {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s4), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.CenterVertically) {
        FosToggle(shift != null, { on -> if (editable) onChange(if (on) Shift("08:00", "17:00") else null) })
        Text(day, Modifier.width(120.dp), style = FosTheme.typography.body, color = if (shift != null) c.textPrimary else c.textTertiary)
        when {
            shift == null -> Text(stringResource(Res.string.wf_off), style = FosTheme.typography.mono, color = c.textTertiary)
            editable -> {
                TimeField(shift.start) { onChange(shift.copy(start = it)) }
                Text("–", style = FosTheme.typography.mono, color = c.textSecondary)
                TimeField(shift.end) { onChange(shift.copy(end = it)) }
            }
            else -> Text("${shift.start} – ${shift.end}", style = FosTheme.typography.mono, color = c.textPrimary)
        }
    }
}

@Composable
private fun TimeField(value: String, onChange: (String) -> Unit) {
    val c = FosTheme.colors
    val valid = TimeRegex.matches(value)
    BasicTextField(
        value, { v -> if (v.length <= 5 && v.all { it.isDigit() || it == ':' }) onChange(v) },
        Modifier.width(72.dp).border(1.dp, if (valid) c.borderInput else c.borderDanger, RoundedCornerShape(FosTheme.radius.md))
            .padding(horizontal = FosTheme.space.s8, vertical = FosTheme.space.s4),
        textStyle = FosTheme.typography.mono.copy(color = c.textPrimary), singleLine = true,
    )
}

@Composable
private fun LeaveDialog(mode: AvailabilityMode, busy: Boolean, onDismiss: () -> Unit, onConfirm: (Int?) -> Unit) {
    val options = listOf(1 to Res.string.wf_leave_today, 3 to Res.string.wf_leave_3, 7 to Res.string.wf_leave_7, null to Res.string.wf_leave_open)
    var choice by remember { mutableStateOf<Int?>(1) }
    WorkforceDialog(
        stringResource(Res.string.wf_leave_title, mode.label()), onDismiss, width = 440.dp,
        footer = {
            FosButton(stringResource(Res.string.wf_cancel), onDismiss, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.wf_save), { onConfirm(choice) }, icon = FosIcons.Check, enabled = !busy)
        },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            options.forEach { (days, label) -> SelectableChip(stringResource(label), choice == days) { choice = days } }
        }
        Text(stringResource(Res.string.wf_leave_hint), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
    }
}

@Composable
private fun MemberSkillsDialog(current: List<String>, all: List<String>, busy: Boolean, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var selected by remember { mutableStateOf(current.toSet()) }
    WorkforceDialog(
        stringResource(Res.string.wf_edit_skills), onDismiss, width = 480.dp,
        footer = {
            FosButton(stringResource(Res.string.wf_cancel), onDismiss, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.wf_save), { onSave(all.filter { it in selected }) }, icon = FosIcons.Check, enabled = !busy)
        },
    ) {
        if (all.isEmpty()) Text(stringResource(Res.string.wf_no_skills_defined), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            all.forEach { s -> SelectableChip(s, s in selected) { selected = if (s in selected) selected - s else selected + s } }
        }
    }
}
