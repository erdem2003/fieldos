package com.fieldos.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fieldos.core.network.ApiException
import com.fieldos.core.roles.AuditEntry
import com.fieldos.core.roles.CompanyRole
import com.fieldos.core.roles.PermissionDef
import com.fieldos.core.roles.RoleDraft
import com.fieldos.core.roles.RolesApi
import com.fieldos.core.roles.RolesStore
import com.fieldos.core.session.AppKind
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workforce.FilterMenu
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Swatches offered for a role (Figma: Rol düzenle · Renk). */
val RoleColors = listOf("1D3B5C", "2563EB", "9333EA", "0F766E", "B45309", "0891B2", "475569", "BE185D")
private val Scopes = listOf("all", "team", "own")
private val Apps = listOf(AppKind.Admin, AppKind.Field, AppKind.Customer)

data class RolesState(
    val roles: List<CompanyRole> = emptyList(),
    val catalog: List<PermissionDef> = emptyList(),
    val loading: Boolean = true,
    val editing: RoleDraftState? = null,
    val busy: Boolean = false,
    val error: StringResource? = null,
    val notice: StringResource? = null,
)

/** The role being edited; [id] null = new role. */
data class RoleDraftState(
    val id: String?,
    val name: String,
    val description: String,
    val color: String,
    val app: String,
    val grants: Map<String, String?>,
    val system: Boolean = false,
    val members: Int = 0,
) {
    fun draft() = RoleDraft(name.trim(), description.trim(), color, app, if (app == AppKind.Customer) emptyMap() else grants)
}

/** Figma: Ayarlar · Roller / Rol düzenle. */
class RolesViewModel(private val api: RolesApi, private val store: RolesStore) : ViewModel() {
    private val state = MutableStateFlow(RolesState())
    val uiState: StateFlow<RolesState> = state.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            runCatching { api.roles() to api.permissions() }
                .onSuccess { (roles, catalog) ->
                    store.set(roles)
                    state.update { it.copy(roles = roles, catalog = catalog, loading = false) }
                }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun new() = state.update {
        it.copy(editing = RoleDraftState(null, "", "", RoleColors[1], AppKind.Admin, emptyMap()), error = null, notice = null)
    }

    fun open(role: CompanyRole) = state.update {
        it.copy(
            editing = RoleDraftState(role.id, role.name, role.description, role.color, role.app, role.grants, role.system, role.members),
            error = null, notice = null,
        )
    }

    fun close() = state.update { it.copy(editing = null, error = null) }

    fun edit(change: (RoleDraftState) -> RoleDraftState) = state.update { s -> s.copy(editing = s.editing?.let(change), error = null) }

    fun toggle(p: PermissionDef, on: Boolean) = edit { d ->
        d.copy(grants = if (on) d.grants + (p.key to (if (p.scoped) "all" else null)) else d.grants - p.key)
    }

    fun setScope(key: String, scope: String) = edit { d -> d.copy(grants = d.grants + (key to scope)) }

    fun setGroup(group: String, on: Boolean) = edit { d ->
        val defs = state.value.catalog.filter { it.group == group }
        d.copy(grants = if (on) d.grants + defs.filter { it.key !in d.grants }.associate { it.key to (if (it.scoped) "all" else null) } else d.grants - defs.map { it.key }.toSet())
    }

    fun save() = act(Res.string.rl_saved) {
        val d = state.value.editing ?: return@act
        if (d.id == null) api.create(d.draft()) else api.update(d.id, d.draft())
        state.update { it.copy(editing = null) }
        reload()
    }

    fun delete() = act(Res.string.rl_deleted) {
        val id = state.value.editing?.id ?: return@act
        api.delete(id)
        state.update { it.copy(editing = null) }
        reload()
    }

    fun addExamples() = act(Res.string.rl_examples_added) {
        api.addExamples()
        reload()
    }

    private suspend fun reload() {
        val roles = api.roles()
        store.set(roles)
        state.update { it.copy(roles = roles) }
    }

    private fun act(done: StringResource, block: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { state.update { it.copy(busy = false, notice = done) } }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    val res = when {
                        e is ApiException.Server && e.status == 409 -> Res.string.rl_conflict
                        e is ApiException.Server && e.status == 403 -> Res.string.rl_forbidden
                        e is ApiException.Server && e.status == 422 -> Res.string.rl_invalid
                        else -> e.messageRes()
                    }
                    state.update { it.copy(busy = false, error = res) }
                }
        }
    }
}

@Composable
fun RolesSection(vm: RolesViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    state.notice?.let { FosBanner(stringResource(it), FosBannerTone.Info) }
    if (state.loading) return FosSkeletonList(rows = 5)
    val editing = state.editing
    if (editing != null) return RoleEditor(editing, state, vm)
    val c = FosTheme.colors
    SettingsCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                Text(stringResource(Res.string.rl_count, state.roles.size), style = FosTheme.typography.title, color = c.textPrimary)
                Text(stringResource(Res.string.rl_sub), style = FosTheme.typography.bodySmall, color = c.textSecondary)
            }
            FosButton(stringResource(Res.string.rl_new), vm::new, size = FosButtonSize.Small, enabled = !state.busy)
        }
        if (state.roles.none { !it.system }) {
            // A new company: only the owner role exists (Figma decision (a)).
            Row(
                Modifier.fillMaxWidth().background(c.bgBrandSubtle, RoundedCornerShape(FosTheme.radius.md)).padding(FosTheme.space.s12),
                horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(Res.string.rl_examples_hint), Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textPrimary)
                FosButton(stringResource(Res.string.rl_examples), vm::addExamples, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy)
            }
        }
        state.roles.forEach { r ->
            FosDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s4), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(r.swatch))
                Column(Modifier.weight(1f)) {
                    Text(r.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (r.description.isNotBlank()) Text(r.description, style = FosTheme.typography.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FosBadge(stringResource(if (r.system) Res.string.rl_system else appLabel(r.app)), if (r.system) FosBadgeTone.Brand else FosBadgeTone.Neutral)
                Text(
                    if (r.system) stringResource(Res.string.rl_all_perms) else stringResource(Res.string.rl_perm_count, r.grants.size),
                    Modifier.width(96.dp), style = FosTheme.typography.bodySmall, color = c.textSecondary, textAlign = TextAlign.End,
                )
                Text(stringResource(Res.string.rl_people, r.members), Modifier.width(64.dp), style = FosTheme.typography.bodySmall, color = c.textSecondary, textAlign = TextAlign.End)
                FosButton(stringResource(if (r.system) Res.string.rl_view else Res.string.rl_edit), { vm.open(r) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
            }
        }
    }
    InfoCard(stringResource(Res.string.rl_owner_rule))
}

@Composable
private fun RoleEditor(d: RoleDraftState, state: RolesState, vm: RolesViewModel) {
    val c = FosTheme.colors
    val readOnly = d.system
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Text(stringResource(Res.string.rl_back), Modifier.clickable(onClick = vm::close), style = FosTheme.typography.bodySmall, color = c.textBrand)
            Text(d.name.ifBlank { stringResource(Res.string.rl_new) }, style = FosTheme.typography.h2, color = c.textPrimary)
        }
        var confirmDelete by remember { mutableStateOf(false) }
        if (d.id != null && !readOnly && d.members == 0) FosButton(stringResource(Res.string.rl_delete), { confirmDelete = true }, style = FosButtonStyle.Danger, size = FosButtonSize.Small, enabled = !state.busy)
        if (confirmDelete) {
            com.fieldos.feature.workforce.WorkforceDialog(
                stringResource(Res.string.rl_delete_title, d.name),
                { confirmDelete = false },
                width = 460.dp,
                footer = {
                    FosButton(stringResource(Res.string.wf_cancel), { confirmDelete = false }, style = FosButtonStyle.Secondary)
                    FosButton(stringResource(Res.string.rl_delete), { confirmDelete = false; vm.delete() }, style = FosButtonStyle.Danger, enabled = !state.busy)
                },
            ) {
                Text(stringResource(Res.string.rl_delete_body), style = FosTheme.typography.body, color = c.textSecondary)
            }
        }
        FosButton(stringResource(if (readOnly) Res.string.rl_close else Res.string.wf_cancel), vm::close, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
        if (!readOnly) FosButton(stringResource(Res.string.wf_save), vm::save, size = FosButtonSize.Small, enabled = !state.busy && d.name.isNotBlank())
    }
    SettingsCard {
        Text(stringResource(Res.string.rl_general), style = FosTheme.typography.title, color = c.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            FosTextField(d.name, { v -> vm.edit { it.copy(name = v.take(40)) } }, stringResource(Res.string.rl_name), Modifier.weight(1f), enabled = !readOnly, helper = stringResource(Res.string.rl_name_help))
            FosTextField(d.description, { v -> vm.edit { it.copy(description = v.take(120)) } }, stringResource(Res.string.rl_description), Modifier.weight(1f), enabled = !readOnly, helper = stringResource(Res.string.rl_description_help))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Text(stringResource(Res.string.rl_color), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    RoleColors.forEach { hex ->
                        val selected = hex.equals(d.color, ignoreCase = true)
                        Box(
                            Modifier.size(22.dp).clip(CircleShape).background(Color(0xFF000000 or hex.toLong(16)))
                                .then(if (selected) Modifier.border(2.dp, c.textPrimary, CircleShape) else Modifier)
                                .clickable(enabled = !readOnly) { vm.edit { it.copy(color = hex) } },
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Text(stringResource(Res.string.rl_app), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                if (readOnly) Text(stringResource(appLabel(d.app)), style = FosTheme.typography.body, color = c.textPrimary)
                else FosSegmentedControl(Apps, d.app, { a -> vm.edit { it.copy(app = a) } }, { stringResource(appLabel(it)) })
                Text(stringResource(Res.string.rl_app_help), style = FosTheme.typography.caption, color = c.textTertiary)
            }
        }
    }
    if (d.app == AppKind.Customer) {
        InfoCard(stringResource(Res.string.rl_customer_app_info))
    } else {
        SettingsCard {
            Text(stringResource(Res.string.rl_perms_title, if (readOnly) state.catalog.size else d.grants.size, state.catalog.size), style = FosTheme.typography.title, color = c.textPrimary)
            Text(stringResource(Res.string.rl_perms_sub), style = FosTheme.typography.bodySmall, color = c.textSecondary)
            state.catalog.groupBy { it.group }.forEach { (group, defs) ->
                val on = defs.count { readOnly || it.key in d.grants }
                FosDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${stringResource(groupLabel(group)).uppercase()} · $on/${defs.size}", Modifier.weight(1f), style = FosTheme.typography.overline, color = c.textSecondary)
                    if (!readOnly) FosButton(
                        stringResource(if (on == defs.size) Res.string.rl_unselect_all else Res.string.rl_select_all),
                        { vm.setGroup(group, on != defs.size) }, style = FosButtonStyle.Ghost, size = FosButtonSize.Small,
                    )
                }
                defs.forEach { p ->
                    val checked = readOnly || p.key in d.grants
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                            FosCheckbox(checked, { on -> if (!readOnly) vm.toggle(p, on) }, stringResource(permLabel(p.key)))
                            permHelp(p.key)?.let { Text(stringResource(it), Modifier.padding(start = 30.dp), style = FosTheme.typography.caption, color = c.textTertiary) }
                        }
                        if (p.scoped && checked) {
                            val scope = if (readOnly) "all" else d.grants[p.key] ?: "all"
                            if (readOnly) Text(stringResource(scopeLabel(scope)), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                            else FilterMenu(Res.string.rl_scope_value, scope, Scopes, { stringResource(scopeLabel(it)) }, noneLabel = Res.string.rl_scope_all, allowNone = false) { s -> vm.setScope(p.key, s ?: "all") }
                        }
                    }
                }
            }
        }
    }
    if (d.members > 0 && !readOnly) InfoCard(stringResource(Res.string.rl_members_warning, d.members), warning = true)
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12), content = content)
    }
}

@Composable
private fun InfoCard(text: String, warning: Boolean = false) {
    val c = FosTheme.colors
    Box(Modifier.fillMaxWidth().background(if (warning) c.bgWarningSubtle else c.bgBrandSubtle, RoundedCornerShape(FosTheme.radius.md)).padding(FosTheme.space.s16)) {
        Text(text, style = FosTheme.typography.bodySmall, color = c.textPrimary)
    }
}

fun appLabel(app: String): StringResource = when (app) {
    AppKind.Field -> Res.string.app_field
    AppKind.Customer -> Res.string.app_customer
    else -> Res.string.app_admin
}

fun scopeLabel(scope: String): StringResource = when (scope) {
    "team" -> Res.string.rl_scope_team
    "own" -> Res.string.rl_scope_own
    else -> Res.string.rl_scope_all
}

fun groupLabel(group: String): StringResource = when (group) {
    "employees" -> Res.string.pg_employees
    "roles" -> Res.string.pg_roles
    "teams" -> Res.string.pg_teams
    "workorders" -> Res.string.pg_workorders
    "assets" -> Res.string.pg_assets
    "vehicles" -> Res.string.pg_vehicles
    "stock" -> Res.string.pg_stock
    "map" -> Res.string.pg_map
    "messages" -> Res.string.pg_messages
    "reports" -> Res.string.pg_reports
    "settings" -> Res.string.pg_settings
    "assistant" -> Res.string.pg_assistant
    else -> Res.string.pg_other
}

fun permLabel(key: String): StringResource = when (key) {
    "employees.view" -> Res.string.p_employees_view
    "employees.invite" -> Res.string.p_employees_invite
    "employees.freeze" -> Res.string.p_employees_freeze
    "employees.position" -> Res.string.p_employees_position
    "employees.assign_role" -> Res.string.p_employees_assign_role
    "employees.contact" -> Res.string.p_employees_contact
    "employees.sensitive" -> Res.string.p_employees_sensitive
    "roles.manage" -> Res.string.p_roles_manage
    "audit.view" -> Res.string.p_audit_view
    "teams.view" -> Res.string.p_teams_view
    "teams.manage" -> Res.string.p_teams_manage
    "teams.members" -> Res.string.p_teams_members
    "workorders.view" -> Res.string.p_workorders_view
    "workorders.create" -> Res.string.p_workorders_create
    "workorders.assign" -> Res.string.p_workorders_assign
    "workorders.approve" -> Res.string.p_workorders_approve
    "workorders.cancel" -> Res.string.p_workorders_cancel
    "workorders.work" -> Res.string.p_workorders_work
    "workorders.report" -> Res.string.p_workorders_report
    "assets.view" -> Res.string.p_assets_view
    "assets.manage" -> Res.string.p_assets_manage
    "checklists.manage" -> Res.string.p_checklists_manage
    "vehicles.view" -> Res.string.p_vehicles_view
    "vehicles.manage" -> Res.string.p_vehicles_manage
    "stock.view" -> Res.string.p_stock_view
    "stock.manage" -> Res.string.p_stock_manage
    "stock.request" -> Res.string.p_stock_request
    "stock.approve" -> Res.string.p_stock_approve
    "stock.use" -> Res.string.p_stock_use
    "stock.count" -> Res.string.p_stock_count
    "location.view" -> Res.string.p_location_view
    "location.share" -> Res.string.p_location_share
    "messages.use" -> Res.string.p_messages_use
    "messages.all" -> Res.string.p_messages_all
    "dashboard.view" -> Res.string.p_dashboard_view
    "reports.view" -> Res.string.p_reports_view
    "reports.schedule" -> Res.string.p_reports_schedule
    "settings.org" -> Res.string.p_settings_org
    "billing.manage" -> Res.string.p_billing_manage
    "assistant.use" -> Res.string.p_assistant_use
    else -> Res.string.p_unknown
}

private fun permHelp(key: String): StringResource? = when (key) {
    "employees.view" -> Res.string.ph_employees_view
    "employees.invite" -> Res.string.ph_employees_invite
    "employees.freeze" -> Res.string.ph_employees_freeze
    "employees.assign_role" -> Res.string.ph_employees_assign_role
    "employees.contact" -> Res.string.ph_employees_contact
    "employees.sensitive" -> Res.string.ph_employees_sensitive
    "workorders.view" -> Res.string.ph_workorders_view
    "workorders.work" -> Res.string.ph_workorders_work
    "workorders.report" -> Res.string.ph_workorders_report
    "location.share" -> Res.string.ph_location_share
    "stock.view" -> Res.string.ph_stock_view
    "stock.approve" -> Res.string.ph_stock_approve
    "stock.use" -> Res.string.ph_stock_use
    "messages.all" -> Res.string.ph_messages_all
    else -> null
}

// ---- change log -----------------------------------------------------------------------------------

data class AuditState(
    val entries: List<AuditEntry> = emptyList(),
    val kind: String? = null,
    val days: Int = 30,
    val loading: Boolean = true,
    val more: Boolean = false,
    val error: StringResource? = null,
)

private const val AUDIT_PAGE = 50

/** Figma: Ayarlar · Değişiklik kaydı. */
class AuditViewModel(private val api: RolesApi) : ViewModel() {
    private val state = MutableStateFlow(AuditState())
    val uiState: StateFlow<AuditState> = state.asStateFlow()

    init {
        load(reset = true)
    }

    fun setKind(kind: String?) {
        state.update { it.copy(kind = kind) }
        load(reset = true)
    }

    fun setDays(days: Int) {
        state.update { it.copy(days = days) }
        load(reset = true)
    }

    fun more() = load(reset = false)

    fun downloadCsv() {
        viewModelScope.launch {
            runCatching { api.auditCsv(state.value.kind, state.value.days) }
                .onSuccess { com.fieldos.core.files.downloadBytes("degisiklik-kaydi.csv", it, "text/csv") }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(error = e.messageRes()) } }
        }
    }

    private fun load(reset: Boolean) {
        val s = state.value
        val before = if (reset) null else s.entries.lastOrNull()?.atIso
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { api.audit(s.kind, s.days, before) }
                .onSuccess { page ->
                    state.update { it.copy(entries = if (reset) page else it.entries + page, loading = false, more = page.size >= AUDIT_PAGE) }
                }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }
}

private val AuditKinds = listOf("role", "assignment", "account", "invite", "profile")
private val AuditDays = listOf(7, 30, 90, 365)

@Composable
fun AuditSection(vm: AuditViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    SettingsCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                Text(stringResource(Res.string.al_title), style = FosTheme.typography.title, color = c.textPrimary)
                Text(stringResource(Res.string.al_sub), style = FosTheme.typography.bodySmall, color = c.textSecondary)
            }
            FilterMenu(Res.string.al_kind_value, state.kind, AuditKinds, { stringResource(kindLabel(it)) }, noneLabel = Res.string.wo_all) { vm.setKind(it) }
            FilterMenu(Res.string.al_days_value, state.days, AuditDays, { stringResource(Res.string.al_days, it) }, noneLabel = Res.string.al_days_30, allowNone = false) { vm.setDays(it ?: 30) }
            FosButton(stringResource(Res.string.al_csv), vm::downloadCsv, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
        }
        if (state.loading && state.entries.isEmpty()) FosSkeletonList(rows = 4)
        else if (state.entries.isEmpty()) Text(stringResource(Res.string.al_empty), style = FosTheme.typography.bodySmall, color = c.textTertiary)
        state.entries.forEach { e ->
            FosDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.Top) {
                Text(auditTime(e.atIso), Modifier.width(88.dp), style = FosTheme.typography.mono, color = c.textSecondary)
                FosAvatar(e.actorName.initials(), size = FosAvatarSize.Small)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                        Text(e.actorName, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                        Text(actionText(e), style = FosTheme.typography.body, color = c.textPrimary)
                    }
                    AuditDetails(e)
                }
                FosBadge(stringResource(kindLabel(e.kind)), when (e.kind) { "account" -> FosBadgeTone.Warning; "invite" -> FosBadgeTone.Neutral; else -> FosBadgeTone.Brand })
            }
        }
        if (state.more) FosButton(stringResource(Res.string.al_more), vm::more, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.loading)
    }
}

private fun String.initials(): String = split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "?" }

/** "17.11 14:32" in the company's display offset. */
@OptIn(kotlin.time.ExperimentalTime::class)
private fun auditTime(iso: String): String =
    runCatching { kotlin.time.Instant.parse(iso).ddMMhhmm() }.getOrDefault(iso.take(16))

private fun kindLabel(kind: String): StringResource = when (kind) {
    "role" -> Res.string.al_kind_role
    "assignment" -> Res.string.al_kind_assignment
    "account" -> Res.string.al_kind_account
    "profile" -> Res.string.al_kind_profile
    else -> Res.string.al_kind_invite
}

private fun AuditEntry.text(key: String): String? = (details[key] as? JsonPrimitive)?.contentOrNull
private fun AuditEntry.list(key: String): List<String> = (details[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

@Composable
private fun actionText(e: AuditEntry): String = when (e.action) {
    "role.created" -> stringResource(Res.string.al_role_created, e.target)
    "role.updated" -> stringResource(Res.string.al_role_updated, e.target)
    "role.deleted" -> stringResource(Res.string.al_role_deleted, e.target)
    "role.examples" -> stringResource(Res.string.al_role_examples)
    "user.role" -> stringResource(Res.string.al_user_role, e.target)
    "user.frozen" -> stringResource(Res.string.al_user_frozen, e.target)
    "user.unfrozen" -> stringResource(Res.string.al_user_unfrozen, e.target)
    "invite.created" -> stringResource(Res.string.al_invite_created, e.target)
    "invite.cancelled" -> stringResource(Res.string.al_invite_cancelled, e.target)
    "invite.accepted" -> stringResource(Res.string.al_invite_accepted)
    "organization.created" -> stringResource(Res.string.al_org_created)
    "account.created" -> stringResource(Res.string.al_account_created, e.target)
    "account.password_link" -> stringResource(Res.string.al_password_link, e.target)
    "profile.updated" -> stringResource(Res.string.al_profile_updated, e.target)
    "profile.national_id_viewed" -> stringResource(Res.string.al_national_id_viewed, e.target)
    "profile.document_added" -> stringResource(Res.string.al_document_added, e.target, e.text("document").orEmpty())
    "profile.document_opened" -> stringResource(Res.string.al_document_opened, e.target, e.text("document").orEmpty())
    "profile.document_deleted" -> stringResource(Res.string.al_document_deleted, e.target, e.text("document").orEmpty())
    else -> e.action
}

@Composable
private fun AuditDetails(e: AuditEntry) {
    val c = FosTheme.colors
    val small = FosTheme.typography.bodySmall
    when (e.action) {
        "role.updated" -> {
            e.list("added").forEach { Text("+ " + stringResource(permLabel(it)), style = small, color = c.textSuccess) }
            e.list("removed").forEach { Text("− " + stringResource(permLabel(it)), style = small, color = c.textDanger) }
            e.text("renamed_from")?.let { Text(stringResource(Res.string.al_renamed_from, it), style = small, color = c.textSecondary) }
        }
        "role.created" -> Text(stringResource(Res.string.rl_perm_count, e.text("permissions")?.toIntOrNull() ?: 0) + " · " + stringResource(appLabel(e.text("app") ?: "admin")), style = small, color = c.textSecondary)
        "role.examples" -> Text(e.list("roles").joinToString(", "), style = small, color = c.textSecondary)
        "user.role" -> Text("${e.text("from").orEmpty()} → ${e.text("to").orEmpty()}", style = small, color = c.textSecondary)
        "user.frozen", "user.unfrozen" -> e.text("reason")?.let { Text(stringResource(Res.string.al_reason, it), style = small, color = c.textSecondary) }
        "profile.updated" -> {
            val names = mapOf(
                "work" to stringResource(Res.string.pc_work), "contact" to stringResource(Res.string.pc_contact),
                "emergency" to stringResource(Res.string.pc_emergency), "sensitive" to stringResource(Res.string.pc_identity),
            )
            Text(e.text("sections").orEmpty().split(", ").mapNotNull { names[it] }.joinToString(" · "), style = small, color = c.textSecondary)
        }
        "account.created" -> Text(listOfNotNull(e.text("role"), e.text("email")).joinToString(" · "), style = small, color = c.textSecondary)
        "invite.created" -> Text(listOfNotNull(e.text("role")?.let { stringResource(Res.string.al_invite_role, it) }, e.text("team")?.takeIf { it.isNotBlank() }).joinToString(" · "), style = small, color = c.textSecondary)
        else -> Unit
    }
}
