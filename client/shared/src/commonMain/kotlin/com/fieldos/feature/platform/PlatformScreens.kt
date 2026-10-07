package com.fieldos.feature.platform

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fieldos.core.platform.HealthCheck
import com.fieldos.core.platform.PLANS
import com.fieldos.core.platform.PlatformApi
import com.fieldos.core.platform.PlatformOrg
import com.fieldos.core.session.SessionManager
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workforce.FilterMenu
import com.fieldos.feature.workforce.WorkforceDialog
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

enum class OrgTab { All, Trial, Paid, Suspended }

data class PlatformState(
    val orgs: List<PlatformOrg> = emptyList(),
    val tab: OrgTab = OrgTab.All,
    val query: String = "",
    val plan: String? = null,
    val selected: PlatformOrg? = null,
    val health: List<HealthCheck> = emptyList(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
) {
    fun count(tab: OrgTab) = orgs.count { it.matches(tab) }
    val visible: List<PlatformOrg>
        get() {
            val q = query.trim().lowercase()
            return orgs.filter { o ->
                o.matches(tab) && (plan == null || o.plan == plan) &&
                    (q.isEmpty() || o.name.lowercase().contains(q) || o.adminEmail.orEmpty().lowercase().contains(q))
            }
        }
}

private fun PlatformOrg.matches(tab: OrgTab) = when (tab) {
    OrgTab.All -> true
    OrgTab.Trial -> plan == "trial" && !suspended
    OrgTab.Paid -> plan != "trial" && !suspended
    OrgTab.Suspended -> suspended
}

/** Figma: Süper Admin — companies and system health. */
class PlatformViewModel(private val api: PlatformApi) : ViewModel() {
    private val state = MutableStateFlow(PlatformState())
    val uiState: StateFlow<PlatformState> = state.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            runCatching { api.organizations() }
                .onSuccess { o -> state.update { it.copy(orgs = o, loading = false, error = null) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun loadHealth() {
        viewModelScope.launch {
            runCatching { api.health() }.onSuccess { h -> state.update { it.copy(health = h) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(error = e.messageRes()) } }
        }
    }

    fun selectTab(t: OrgTab) = state.update { it.copy(tab = t) }
    fun search(q: String) = state.update { it.copy(query = q) }
    fun filterPlan(p: String?) = state.update { it.copy(plan = p) }

    fun open(org: PlatformOrg?) {
        state.update { it.copy(selected = org, error = null) }
        org ?: return
        viewModelScope.launch { runCatching { api.organization(org.id) }.onSuccess { d -> state.update { s -> if (s.selected?.id == d.id) s.copy(selected = d) else s } } }
    }

    fun setSuspended(suspended: Boolean) = act { api.setSuspended(it, suspended) }
    fun setPlan(plan: String) = act { api.setPlan(it, plan) }

    private fun act(block: suspend (String) -> PlatformOrg) {
        val id = state.value.selected?.id ?: return
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { block(id) }
                .onSuccess { o -> state.update { s -> s.copy(busy = false, selected = o, orgs = s.orgs.map { if (it.id == o.id) o.copy(aiQuestionsToday = null) else it }) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(busy = false, error = e.messageRes()) } }
        }
    }
}

private enum class PlatformPage { Companies, Health }

@Composable
fun PlatformShell() {
    val vm = koinViewModel<PlatformViewModel>()
    var page by remember { mutableStateOf(PlatformPage.Companies) }
    val c = FosTheme.colors
    val session = koinInject<SessionManager>()
    Row(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Column(Modifier.width(248.dp).fillMaxHeight().background(c.bgSurface).padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Row(Modifier.padding(start = FosTheme.space.s8, bottom = FosTheme.space.s16), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(26.dp).background(c.bgBrand, RoundedCornerShape(FosTheme.radius.md)), contentAlignment = Alignment.Center) {
                    Text("F", style = FosTheme.typography.title, color = c.textOnBrand)
                }
                Text(stringResource(Res.string.app_name), style = FosTheme.typography.h3, color = c.textPrimary)
            }
            Text(stringResource(Res.string.plat_section).uppercase(), Modifier.padding(start = FosTheme.space.s12, top = FosTheme.space.s16, bottom = FosTheme.space.s4), style = FosTheme.typography.overline, color = c.textTertiary)
            val state by vm.uiState.collectAsStateWithLifecycle()
            FosNavItem(FosIcons.Grid, stringResource(Res.string.plat_companies), page == PlatformPage.Companies, { page = PlatformPage.Companies },
                trailing = { Text(state.orgs.size.toString(), style = FosTheme.typography.caption, color = c.textTertiary) })
            FosNavItem(FosIcons.Sync, stringResource(Res.string.plat_health), page == PlatformPage.Health, { page = PlatformPage.Health; vm.loadHealth() })
            Spacer(Modifier.weight(1f))
            FosNavItem(FosIcons.Close, stringResource(Res.string.set_sign_out), false, session::signOut)
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.borderDefault))
        Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
            when (page) {
                PlatformPage.Companies -> Companies(vm)
                PlatformPage.Health -> Health(vm)
            }
        }
    }
}

@Composable
private fun Companies(vm: PlatformViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        Text(stringResource(Res.string.plat_companies), style = FosTheme.typography.h1, color = c.textPrimary)
        Text(stringResource(Res.string.plat_summary, state.orgs.size, state.count(OrgTab.Suspended)), style = FosTheme.typography.body, color = c.textSecondary)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        OrgTab.entries.forEach { tab ->
            val selected = state.tab == tab
            val label = when (tab) { OrgTab.All -> Res.string.plat_tab_all; OrgTab.Trial -> Res.string.plat_tab_trial; OrgTab.Paid -> Res.string.plat_tab_paid; OrgTab.Suspended -> Res.string.plat_tab_suspended }
            Column(Modifier.width(IntrinsicSize.Max).selectable(selected, role = Role.Tab) { vm.selectTab(tab) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Text(stringResource(label, state.count(tab)), style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal), color = if (selected) c.textPrimary else c.textTertiary)
                Box(Modifier.height(2.dp).fillMaxWidth().background(if (selected) c.bgBrand else Color.Transparent))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
        FosSearchField(state.query, vm::search, stringResource(Res.string.plat_search), Modifier.width(320.dp), shortcut = null)
        FilterMenu(Res.string.plat_filter_plan, state.plan, PLANS, { planLabel(it) }, onSelect = vm::filterPlan)
    }
    state.error?.takeIf { state.selected == null }?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    if (state.loading) { FosSkeletonList(); return }
    FosCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().background(c.bgSurfaceSubtle).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s8)) {
            listOf(Res.string.plat_col_company to 320.dp, Res.string.plat_col_plan to 140.dp, Res.string.plat_col_users to 120.dp, Res.string.plat_col_status to 140.dp)
                .forEach { (l, w) -> Text(stringResource(l).uppercase(), Modifier.width(w), style = FosTheme.typography.overline, color = c.textTertiary) }
            Text(stringResource(Res.string.plat_col_activity).uppercase(), Modifier.weight(1f), style = FosTheme.typography.overline, color = c.textTertiary)
        }
        FosDivider()
        LazyColumn {
            items(state.visible, key = { it.id }) { o -> OrgRow(o) { vm.open(o) }; FosDivider() }
        }
    }
    state.selected?.let { OrgDialog(it, state, vm) }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun OrgRow(o: PlatformOrg, onClick: () -> Unit) {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(320.dp).padding(end = FosTheme.space.s12)) {
            Text(o.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(o.adminEmail, o.sector).joinToString(" · "), style = FosTheme.typography.monoSmall, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(planLabel(o.plan), Modifier.width(140.dp), style = FosTheme.typography.body, color = c.textSecondary)
        Text(o.users.toString(), Modifier.width(120.dp), style = FosTheme.typography.body, color = c.textSecondary)
        Box(Modifier.width(140.dp)) { OrgStatusBadge(o) }
        Column(Modifier.weight(1f)) {
            Text(o.lastActivityIso?.let { Instant.parse(it).ddMMhhmm() } ?: "—", style = FosTheme.typography.body, color = c.textPrimary)
            Text(stringResource(Res.string.plat_counts, o.openWorkOrders, o.assets), style = FosTheme.typography.caption, color = c.textTertiary)
        }
    }
}

@Composable
private fun OrgStatusBadge(o: PlatformOrg) = when {
    o.suspended -> FosBadge(stringResource(Res.string.plat_suspended), FosBadgeTone.Critical)
    o.plan == "trial" -> FosBadge(stringResource(Res.string.plat_trial), FosBadgeTone.Warning)
    else -> FosBadge(stringResource(Res.string.plat_active), FosBadgeTone.Success)
}

@Composable
private fun planLabel(plan: String): String = stringResource(
    when (plan) { "starter" -> Res.string.plan_starter; "pro" -> Res.string.plan_pro; "enterprise" -> Res.string.plan_enterprise; else -> Res.string.plan_trial },
)

@OptIn(ExperimentalTime::class)
@Composable
private fun OrgDialog(o: PlatformOrg, state: PlatformState, vm: PlatformViewModel) {
    val c = FosTheme.colors
    WorkforceDialog(
        o.name, onDismiss = { vm.open(null) }, width = 600.dp,
        footer = {
            FosButton(
                stringResource(if (o.suspended) Res.string.plat_reopen else Res.string.plat_suspend), { vm.setSuspended(!o.suspended) },
                style = if (o.suspended) FosButtonStyle.Secondary else FosButtonStyle.Danger, enabled = !state.busy,
            )
            FosButton(stringResource(Res.string.action_close), { vm.open(null) }, style = FosButtonStyle.Secondary)
        },
    ) {
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        Text(
            listOfNotNull(o.sector, o.teamSize, o.createdAtIso?.let { stringResource(Res.string.plat_created, Instant.parse(it).ddMMhhmm()) }, o.adminEmail).joinToString(" · "),
            style = FosTheme.typography.caption, color = c.textTertiary,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Kpi(stringResource(Res.string.plat_kpi_users), o.users.toString(), Modifier.weight(1f))
            Kpi(stringResource(Res.string.plat_kpi_open), o.openWorkOrders.toString(), Modifier.weight(1f))
            Kpi(stringResource(Res.string.plat_kpi_assets), o.assets.toString(), Modifier.weight(1f))
            Kpi(stringResource(Res.string.plat_kpi_ai), o.aiQuestionsToday?.toString() ?: "…", Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Text(stringResource(Res.string.plat_plan), Modifier.weight(1f), style = FosTheme.typography.body, color = c.textPrimary)
            FilterMenu(Res.string.asset_status_value, o.plan, PLANS, { planLabel(it) }) { it?.let(vm::setPlan) }
        }
        Text(stringResource(Res.string.plat_privacy), style = FosTheme.typography.caption, color = c.textTertiary)
    }
}

@Composable
private fun Kpi(label: String, value: String, modifier: Modifier) {
    FosCard(modifier) {
        Column(Modifier.padding(FosTheme.space.s12)) {
            Text(label, style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
            Text(value, style = FosTheme.typography.title, color = FosTheme.colors.textPrimary)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Health(vm: PlatformViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.plat_health), Modifier.weight(1f), style = FosTheme.typography.h1, color = c.textPrimary)
        FosButton(stringResource(Res.string.action_retry), vm::loadHealth, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
    }
    if (state.health.isEmpty()) { FosSkeletonList(rows = 3); return }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
        state.health.forEach { h ->
            FosCard(Modifier.width(360.dp)) {
                Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                        val color = if (h.ok) c.textSuccess else if (h.state == "down") c.textDanger else c.textWarning
                        Box(Modifier.size(10.dp).background(color, CircleShape))
                        Text(stringResource(serviceName(h.name)), Modifier.weight(1f), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                        Text(stringResource(stateLabel(h.state)), style = FosTheme.typography.caption, color = color)
                    }
                    healthDetail(h)?.let { Text(it, style = FosTheme.typography.caption, color = c.textTertiary) }
                }
            }
        }
    }
}

private fun serviceName(name: String): StringResource = when (name) {
    "api" -> Res.string.plat_svc_api; "firestore" -> Res.string.plat_svc_firestore; "auth" -> Res.string.plat_svc_auth
    "push" -> Res.string.plat_svc_push; "live" -> Res.string.plat_svc_live; else -> Res.string.plat_svc_ai
}

private fun stateLabel(state: String): StringResource = when (state) {
    "ok" -> Res.string.plat_state_ok; "warning" -> Res.string.plat_state_warning; "not_configured" -> Res.string.plat_state_not_configured; else -> Res.string.plat_state_down
}

@Composable
private fun healthDetail(h: HealthCheck): String? = when (h.name) {
    "firestore" -> if (h.ok) stringResource(Res.string.plat_detail_latency, h.detail) else h.detail
    "push" -> stringResource(Res.string.plat_detail_push, h.detail.toIntOrNull() ?: 0)
    "live" -> stringResource(if (h.detail == "redis") Res.string.plat_detail_live_redis else Res.string.plat_detail_live_memory)
    "ai" -> if (h.ok) null else stringResource(Res.string.plat_detail_ai)
    else -> h.detail.ifBlank { null }
}
