package com.fieldos.feature.workforce

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.workforce.Shift
import com.fieldos.core.workforce.TeamInput
import com.fieldos.core.workforce.WorkforceMember
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.rememberNow
import com.fieldos.feature.workorders.slaColor
import com.fieldos.feature.workorders.slaText
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import com.fieldos.core.roles.rememberFieldRole
import kotlin.time.ExperimentalTime
import kotlinx.datetime.toLocalDateTime

/** Figma: Workforce / Web · Ekipler. */
@OptIn(ExperimentalTime::class)
@Composable
fun TeamsScreen(viewModel: TeamsViewModel, onOpen: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    Column(Modifier.fillMaxSize().padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.wf_teams_title), style = FosTheme.typography.h1, color = FosTheme.colors.textPrimary)
                if (!state.loading) Text(
                    stringResource(Res.string.wf_teams_summary, state.teams.size, state.fieldCount(rememberFieldRole()), state.activeCount),
                    style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary,
                )
            }
            if (state.canManage) HeaderActions {
                FosButton(stringResource(Res.string.wf_skills_button), { viewModel.openSkills(true) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Layers)
                FosButton(stringResource(Res.string.wf_new_team), { viewModel.openEditor(EditorTarget(null)) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosSearchField(state.query, viewModel::search, stringResource(Res.string.wf_teams_search), Modifier.width(320.dp), shortcut = null)
            FilterMenu(Res.string.wf_filter_region, state.region, state.regions, { it }, onSelect = viewModel::filterRegion)
            FilterMenu(Res.string.wf_filter_skill, state.skill, state.skills, { it }, onSelect = viewModel::filterSkill)
        }
        val error = state.error
        when {
            state.loading && state.teams.isEmpty() -> FosSkeletonList(rows = 4)
            error != null && state.teams.isEmpty() -> FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(error)) {
                FosButton(stringResource(Res.string.action_retry), viewModel::refresh, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
            }
            state.teams.isEmpty() -> FosStateBlock(FosStateType.Empty, stringResource(Res.string.wf_teams_empty_title), stringResource(Res.string.wf_teams_empty_body)) {
                if (state.canManage) FosButton(stringResource(Res.string.wf_new_team), { viewModel.openEditor(EditorTarget(null)) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
            }
            else -> LazyVerticalGrid(
                GridCells.Adaptive(420.dp), Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16),
            ) {
                items(state.visible, key = { it.id }) { team ->
                    TeamCard(team, state.members, state.nextByTeam[team.id], now) { onOpen(team.id) }
                }
            }
        }
    }
    state.editor?.let { target ->
        TeamEditorDialog(target.team, state.members.values.toList(), state.teams, state.skills, state.busy, state.error, { viewModel.openEditor(null) }) { input ->
            viewModel.saveTeam(target.team, input)
        }
    }
    if (state.skillsOpen) {
        SkillsDialog(state.skills, state.teams, state.members.values.toList(), state.busy, { viewModel.openSkills(false) }, viewModel::saveSkills)
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun TeamCard(team: Team, members: Map<String, WorkforceMember>, next: WorkOrder?, now: kotlin.time.Instant, onClick: () -> Unit) {
    val c = FosTheme.colors
    val leader = members[team.leaderUid]
    val others = team.memberUids.filter { it != team.leaderUid }.mapNotNull { members[it] }
    FosCard(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) {
        Column(Modifier.padding(FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                    Text(team.name, style = FosTheme.typography.title, color = c.textPrimary)
                    Text(
                        stringResource(Res.string.wf_team_meta, team.region ?: stringResource(Res.string.wf_no_region), team.memberUids.size),
                        style = FosTheme.typography.bodySmall, color = c.textSecondary,
                    )
                }
                FosBadge(team.load().label(), team.load().tone())
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                if (leader != null) {
                    FosAvatar(leader.displayName.initials())
                    Column(Modifier.weight(1f)) {
                        Text(leader.displayName, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                        Text(stringResource(Res.string.wf_team_lead), style = FosTheme.typography.caption, color = c.textTertiary)
                    }
                } else Text(stringResource(Res.string.wf_no_leader), Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
                    others.take(3).forEach { FosAvatar(it.displayName.initials(), size = FosAvatarSize.Small, brand = false) }
                    if (others.size > 3) Text("+${others.size - 3}", style = FosTheme.typography.caption, color = c.textTertiary)
                }
            }
            SkillChips(team.skills)
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(Res.string.wf_active_jobs, team.activeWorkOrders), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                    Text(stringResource(Res.string.wf_per_person, team.perPersonText()), style = FosTheme.typography.caption, color = c.textSecondary)
                }
                LoadBar(team)
            }
            FosDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.wf_next_sla), style = FosTheme.typography.overline, color = c.textTertiary)
                if (next == null) Text(stringResource(Res.string.wf_no_active), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                else Text(
                    "${next.number} · ${next.title} · ${slaText(next.slaDueAt, now)}",
                    style = FosTheme.typography.bodySmall, color = slaColor(next.slaDueAt, now), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Figma: Workforce / Web · Ekip detayı. */
@OptIn(ExperimentalTime::class)
@Composable
fun TeamDetailScreen(viewModel: TeamDetailViewModel, onBack: () -> Unit, onOpenWorkOrder: (String) -> Unit, onOpenMember: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    val team = state.team
    val c = FosTheme.colors
    if (team == null) {
        Box(Modifier.fillMaxSize().padding(FosTheme.space.s32), contentAlignment = Alignment.Center) {
            if (state.loading) FosSkeletonList(modifier = Modifier.widthIn(max = 640.dp))
            else FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(state.error ?: Res.string.error_unknown)) {
                FosButton(stringResource(Res.string.wf_teams_title), onBack, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.ChevronLeft)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Breadcrumb(stringResource(Res.string.wf_teams_title), team.name, onBack)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    FosBadge(team.load().label(), team.load().tone())
                    Text(
                        stringResource(Res.string.wf_team_header, team.region ?: stringResource(Res.string.wf_no_region), state.leader?.displayName ?: "—", team.memberUids.size),
                        style = FosTheme.typography.caption, color = c.textSecondary,
                    )
                }
                Text(team.name, style = FosTheme.typography.h1, color = c.textPrimary)
            }
            if (state.canManage) Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                FosButton(stringResource(Res.string.wf_delete_team), { viewModel.askDelete(true) }, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
                FosButton(stringResource(Res.string.wf_edit), { viewModel.edit(true) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Settings)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                InfoCard(stringResource(Res.string.wf_members_count, state.members.size), gap = 0.dp) {
                    TableHeader(listOf(Res.string.wf_col_employee to null, Res.string.wf_col_status to 110, Res.string.wf_col_shift_today to 120, Res.string.wf_col_active to 60))
                    state.members.forEach { m ->
                        FosDivider()
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenMember(m.uid) }.padding(vertical = FosTheme.space.s8),
                            horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                                com.fieldos.core.settings.MemberAvatar(m.uid, m.displayName, m.photoVersion, brand = m.uid == team.leaderUid)
                                Column {
                                    Text(m.displayName, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                                    Text(if (m.uid == team.leaderUid) stringResource(Res.string.wf_team_lead) else roleLabel(m.role), style = FosTheme.typography.caption, color = c.textSecondary)
                                }
                            }
                            Box(Modifier.width(110.dp)) { PresenceBadge(m.presence) }
                            Text(todayShift(m.schedule), Modifier.width(120.dp), style = FosTheme.typography.mono, color = c.textSecondary)
                            Text(m.activeWorkOrders.toString(), Modifier.width(60.dp), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                        }
                    }
                }
                InfoCard(stringResource(Res.string.wf_active_count, state.active.size), gap = 0.dp) {
                    if (state.active.isEmpty()) Text(stringResource(Res.string.wf_no_active), Modifier.padding(vertical = FosTheme.space.s8), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                    state.active.forEach { wo ->
                        FosDivider()
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenWorkOrder(wo.id) }.padding(vertical = FosTheme.space.s8),
                            horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(wo.number, Modifier.width(72.dp), style = FosTheme.typography.monoSmall, color = c.textTertiary)
                            Text(wo.title, Modifier.weight(1f), style = FosTheme.typography.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Box(Modifier.width(80.dp)) { FosPriority(wo.priority) }
                            Box(Modifier.width(120.dp)) { FosStatusBadge(wo.status) }
                            Text(slaText(wo.slaDueAt, now), Modifier.width(110.dp), style = FosTheme.typography.monoSmall, color = slaColor(wo.slaDueAt, now), maxLines = 1)
                        }
                    }
                }
            }
            Column(Modifier.width(360.dp), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                InfoCard(stringResource(Res.string.wf_load), gap = FosTheme.space.s8) {
                    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.Bottom) {
                        Text(team.activeWorkOrders.toString(), style = FosTheme.typography.kpi, color = c.textPrimary)
                        Text(stringResource(Res.string.wf_load_kpi, team.perPersonText()), Modifier.padding(bottom = FosTheme.space.s4), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                    }
                    LoadBar(team)
                    Text(stringResource(Res.string.wf_load_hint), style = FosTheme.typography.caption, color = c.textTertiary)
                }
                InfoCard(stringResource(Res.string.wf_team_info), gap = FosTheme.space.s8) {
                    KeyValueRow(stringResource(Res.string.wf_region), team.region ?: "—")
                    KeyValueRow(stringResource(Res.string.wf_leader), state.leader?.displayName ?: "—")
                    KeyValueRow(
                        stringResource(Res.string.wf_in_field_today),
                        "${state.members.count { it.presence == com.fieldos.core.workforce.Presence.InField }} / ${state.members.size}",
                    )
                    Text(stringResource(Res.string.wf_skills), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                    if (team.skills.isEmpty()) Text("—", style = FosTheme.typography.bodySmall, color = c.textTertiary) else SkillChips(team.skills)
                }
                InfoCard(stringResource(Res.string.wf_recent_done), gap = FosTheme.space.s8) {
                    if (state.recent.isEmpty()) Text(stringResource(Res.string.wf_none_yet), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                    state.recent.forEach { wo ->
                        Row(Modifier.fillMaxWidth().clickable { onOpenWorkOrder(wo.id) }, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                            Text(wo.number, style = FosTheme.typography.monoSmall, color = c.textTertiary)
                            Text(wo.title, Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(kotlin.time.Instant.parse(wo.updatedAtIso).ddMMhhmm(), style = FosTheme.typography.caption, color = c.textSecondary)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }
    if (state.deleting) DeleteTeamDialog(team, state.members.size, state.active.size, state.busy, state.error, { viewModel.askDelete(false) }, viewModel::delete)
    if (state.editing) {
        TeamEditorDialog(team, state.allMembers, null, state.skills, state.busy, state.error, { viewModel.edit(false) }) { input -> viewModel.saveTeam(team, input) }
    }
}

@Composable
internal fun TableHeader(columns: List<Pair<org.jetbrains.compose.resources.StringResource, Int?>>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = FosTheme.space.s8, bottom = FosTheme.space.s4), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
        columns.forEach { (label, width) ->
            Text(stringResource(label), if (width == null) Modifier.weight(1f) else Modifier.width(width.dp), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        }
    }
}

/** Today's working hours ("08:00–17:00"), "—" when not working today. */
@OptIn(ExperimentalTime::class)
@Composable
internal fun todayShift(schedule: List<Shift?>): String {
    if (schedule.size != 7) return "—"
    val day = kotlin.time.Clock.System.now().toLocalDateTime(com.fieldos.core.workorders.DisplayTimeZone).dayOfWeek.ordinal
    return schedule[day]?.let { "${it.start}–${it.end}" } ?: "—"
}

/** Figma: Workforce / Dialog · Yeni ekip. [teams] is null when editing from the detail page (move hints omitted). */
@Composable
fun TeamEditorDialog(
    existing: Team?,
    members: List<WorkforceMember>,
    teams: List<Team>?,
    skills: List<String>,
    busy: Boolean,
    error: org.jetbrains.compose.resources.StringResource?,
    onDismiss: () -> Unit,
    onSave: (TeamInput) -> Unit,
) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var region by remember { mutableStateOf(existing?.region.orEmpty()) }
    var selectedSkills by remember { mutableStateOf(existing?.skills.orEmpty().toSet()) }
    var selected by remember { mutableStateOf(existing?.memberUids.orEmpty().toSet()) }
    var leader by remember { mutableStateOf(existing?.leaderUid) }
    var nameError by remember { mutableStateOf(false) }
    val teamOf = teams.orEmpty().flatMap { t -> t.memberUids.map { it to t } }.toMap()
    val isField = rememberFieldRole()
    val field = members.filter { isField(it.role) }
    WorkforceDialog(
        stringResource(if (existing == null) Res.string.wf_new_team else Res.string.wf_edit_team), onDismiss,
        footer = {
            FosButton(stringResource(Res.string.wf_cancel), onDismiss, style = FosButtonStyle.Secondary)
            FosButton(
                stringResource(if (existing == null) Res.string.wf_create_team else Res.string.wf_save), {
                    if (name.trim().length < 2) nameError = true
                    else onSave(TeamInput(name.trim(), region.trim().ifBlank { null }, selectedSkills.toList(), leader?.takeIf { it in selected }, selected.toList()))
                }, icon = FosIcons.Check, enabled = !busy,
            )
        },
    ) {
        FosTextField(name, { name = it; nameError = false }, stringResource(Res.string.wf_team_name), Modifier.fillMaxWidth(), error = if (nameError) stringResource(Res.string.error_required) else null)
        FosTextField(region, { region = it }, stringResource(Res.string.wf_region), Modifier.fillMaxWidth(), helper = stringResource(Res.string.wf_region_hint))
        Text(stringResource(Res.string.wf_skills), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        if (skills.isEmpty()) Text(stringResource(Res.string.wf_no_skills_defined), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            skills.forEach { s -> SelectableChip(s, s in selectedSkills) { selectedSkills = if (s in selectedSkills) selectedSkills - s else selectedSkills + s } }
        }
        Text(stringResource(Res.string.wf_members_selected, selected.size), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        FosCard(Modifier.fillMaxWidth()) {
            field.forEachIndexed { i, m ->
                if (i > 0) FosDivider()
                val checked = m.uid in selected
                Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                    FosCheckbox(checked, { on -> selected = if (on) selected + m.uid else selected - m.uid; if (!on && leader == m.uid) leader = null }, "")
                    FosAvatar(m.displayName.initials(), size = FosAvatarSize.Small, brand = false)
                    Column(Modifier.weight(1f)) {
                        Text(m.displayName, style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
                        val other = teamOf[m.uid]?.takeIf { it.id != existing?.id }
                        Text(other?.let { stringResource(Res.string.wf_in_team, it.name) } ?: roleLabel(m.role), style = FosTheme.typography.caption, color = FosTheme.colors.textSecondary)
                    }
                    when {
                        leader == m.uid && checked -> FosBadge(stringResource(Res.string.wf_leader_badge), FosBadgeTone.Brand, showDot = false)
                        checked -> FosButton(stringResource(Res.string.wf_make_leader), { leader = m.uid }, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
                    }
                }
            }
        }
        Text(stringResource(Res.string.wf_one_team_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
}

/** Figma: Workforce / Dialog · Uzmanlıklar. Edits a local copy; saved as a whole. */
@Composable
fun SkillsDialog(skills: List<String>, teams: List<Team>, members: List<WorkforceMember>, busy: Boolean, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var list by remember { mutableStateOf(skills) }
    var draft by remember { mutableStateOf("") }
    val add = { if (draft.isNotBlank() && list.none { it.equals(draft.trim(), true) }) list = (list + draft.trim()).sortedBy { it.lowercase() }; draft = "" }
    WorkforceDialog(
        stringResource(Res.string.wf_skills_button), onDismiss, width = 480.dp,
        footer = {
            FosButton(stringResource(Res.string.wf_cancel), onDismiss, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.wf_save), { onSave(list) }, icon = FosIcons.Check, enabled = !busy && list != skills)
        },
    ) {
        Text(stringResource(Res.string.wf_skills_hint), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.Bottom) {
            FosTextField(draft, { draft = it }, stringResource(Res.string.wf_new_skill), Modifier.weight(1f))
            FosButton(stringResource(Res.string.wf_add), add, style = FosButtonStyle.Secondary, icon = FosIcons.Plus, enabled = draft.isNotBlank())
        }
        FosCard(Modifier.fillMaxWidth()) {
            list.forEachIndexed { i, s ->
                if (i > 0) FosDivider()
                Row(Modifier.fillMaxWidth().padding(start = FosTheme.space.s12), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    Text(s, Modifier.weight(1f), style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
                    Text(
                        stringResource(Res.string.wf_skill_usage, teams.count { s in it.skills }, members.count { s in it.skills }),
                        style = FosTheme.typography.caption, color = FosTheme.colors.textSecondary,
                    )
                    FosIconButton(FosIcons.Close, stringResource(Res.string.wf_remove), { list = list - s }, style = FosButtonStyle.Ghost)
                }
            }
        }
    }
}

/** Figma: Web · Ekip detayı · Ekibi sil — not possible while the team has open work. */
@Composable
private fun DeleteTeamDialog(team: Team, members: Int, openWork: Int, busy: Boolean, error: org.jetbrains.compose.resources.StringResource?, onDismiss: () -> Unit, onDelete: () -> Unit) {
    val c = FosTheme.colors
    WorkforceDialog(stringResource(Res.string.wf_delete_team_title, team.name), onDismiss, width = 460.dp, footer = {
        FosButton(stringResource(Res.string.wf_delete_team_cancel), onDismiss, style = FosButtonStyle.Secondary)
        FosButton(stringResource(Res.string.wf_delete_team), onDelete, style = FosButtonStyle.Danger, enabled = !busy && openWork == 0)
    }) {
        Text(stringResource(Res.string.wf_delete_team_body, members), style = FosTheme.typography.body, color = c.textSecondary)
        if (openWork > 0) FosBanner(stringResource(Res.string.wf_delete_team_blocked, openWork), FosBannerTone.Error)
        error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
}
