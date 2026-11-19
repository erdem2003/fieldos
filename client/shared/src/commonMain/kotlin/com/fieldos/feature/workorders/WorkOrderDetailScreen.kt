package com.fieldos.feature.workorders

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.workorders.Member
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrderEvent
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.core.workorders.hhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime

/** Figma: Work Orders / Web · İş emri detayı. */
@OptIn(ExperimentalTime::class)
@Composable
fun WorkOrderDetailScreen(viewModel: WorkOrderDetailViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    var tab by remember { mutableStateOf(DetailTab.Summary) }
    val wo = state.workOrder
    if (wo == null) {
        Box(Modifier.fillMaxSize().padding(FosTheme.space.s32), contentAlignment = Alignment.Center) {
            if (state.loading) FosSkeletonList(modifier = Modifier.widthIn(max = 640.dp))
            else FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(state.error ?: Res.string.error_unknown)) {
                FosButton(stringResource(Res.string.action_retry), viewModel::load, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosButton(stringResource(Res.string.wo_breadcrumb), onBack, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.ChevronLeft)
            Text("/", style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary)
            Text(wo.number, style = FosTheme.typography.mono, color = FosTheme.colors.textSecondary)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    FosPriority(wo.priority)
                    FosStatusBadge(wo.status)
                    val source = when (wo.source) { "customer" -> Res.string.source_customer; "field" -> Res.string.source_field; else -> Res.string.source_operations }
                    Text(stringResource(Res.string.wo_category_source, wo.category, stringResource(source)), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
                }
                Text(wo.title, style = FosTheme.typography.h1, color = FosTheme.colors.textPrimary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                state.actions.forEach { action ->
                    val (label, style) = when (action) {
                        SupervisorAction.Cancel -> Res.string.wo_cancel to FosButtonStyle.Danger
                        SupervisorAction.SendBack -> Res.string.wo_send_back to FosButtonStyle.Secondary
                        SupervisorAction.Approve -> Res.string.wo_approve to FosButtonStyle.Primary
                    }
                    FosButton(stringResource(label), { viewModel.request(action) }, style = style, size = FosButtonSize.Small, enabled = !state.busy)
                }
                FosButton(stringResource(Res.string.wo_message), { tab = DetailTab.Chat }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Message)
                if (state.canAssign) FosButton(stringResource(if (wo.teamId == null) Res.string.wo_assign else Res.string.wo_reassign), { viewModel.openAssign(true) }, size = FosButtonSize.Small, icon = FosIcons.Users, enabled = !state.busy)
            }
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        FosCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16)) { StatusStepper(wo.status, showLabels = true) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                DetailTabs(tab, state) { tab = it }
                when (tab) {
                    DetailTab.Summary -> {
                        Section(Res.string.wo_description) {
                            Text(wo.description.ifBlank { stringResource(Res.string.wo_no_description) }, style = FosTheme.typography.body, color = FosTheme.colors.textSecondary)
                        }
                        state.ai?.let { ai -> AiSummaryCard(ai) { viewModel.summarize(androidx.compose.ui.text.intl.Locale.current.language.takeIf { it == "en" } ?: "tr") } }
                        state.customer?.let { x -> com.fieldos.feature.customers.CustomerExtrasCard(wo.id, x, showPhotos = false) }
                        com.fieldos.feature.stock.WorkOrderMaterialsCard(wo.id)
                        Section(Res.string.wo_recent) {
                            state.history.asReversed().take(RecentEvents).forEach { e -> HistoryRow(e, state.members[e.actorUid]) }
                        }
                    }
                    DetailTab.Checklist -> state.report?.let { r ->
                        com.fieldos.feature.inspections.CompletionReportCard(wo.id, r, r.submittedBy?.let { uid -> state.members[uid]?.displayName }, showPhotos = false)
                    } ?: EmptyNote(Res.string.wo_checklist_empty)
                    DetailTab.Attachments -> Attachments(wo.id, state)
                    DetailTab.History -> Section(Res.string.wo_tab_history) {
                        state.history.asReversed().forEach { e -> HistoryRow(e, state.members[e.actorUid]) }
                    }
                    DetailTab.Chat -> WorkOrderChat(wo.id)
                }
            }
            Column(Modifier.width(360.dp), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                Section(Res.string.wo_sla, overline = true) {
                    if (!wo.status.isTerminal) Text(slaText(wo.slaDueAt, now), style = FosTheme.typography.kpi, color = slaColor(wo.slaDueAt, now))
                    else Text(wo.status.label(), style = FosTheme.typography.kpi, color = FosTheme.colors.textSecondary)
                    KeyValue(stringResource(Res.string.wo_target), wo.slaDueAt.ddMMhhmm())
                }
                Section(Res.string.wo_assignment, overline = true) {
                    KeyValue(stringResource(Res.string.wo_team), state.team?.name ?: stringResource(Res.string.wo_unassigned))
                    wo.assigneeIds.forEach { uid -> PersonRow(state.members[uid]) }
                }
                Section(if (state.asset != null) Res.string.wo_location_asset else Res.string.wo_location, overline = true) {
                    Text(wo.location.address, style = FosTheme.typography.body, color = FosTheme.colors.textPrimary)
                    wo.location.region?.let { KeyValue(stringResource(Res.string.wiz_field_region), it) }
                    state.asset?.asset?.let { a ->
                        KeyValue(stringResource(Res.string.wo_asset), "${a.code} · ${a.name}")
                        a.lastMaintenanceAt?.let { d -> KeyValue(stringResource(Res.string.wo_asset_last_maintenance), "${d.day.toString().padStart(2, '0')}.${d.month.ordinal.plus(1).toString().padStart(2, '0')}.${d.year}") }
                    }
                }
            }
        }
    }
    state.pendingAction?.let { action ->
        val title = when (action) {
            SupervisorAction.Cancel -> Res.string.reason_title_cancel
            SupervisorAction.SendBack -> Res.string.reason_title_send_back
            SupervisorAction.Approve -> Res.string.wo_approve
        }
        ReasonDialog(stringResource(title), requireReason = action.needsReason, busy = state.busy, onDismiss = { viewModel.request(null) }) { viewModel.perform(action, it) }
    }
    if (state.assigning) AssignDialog(state.teams, state.team, state.busy, onDismiss = { viewModel.openAssign(false) }, onAssign = viewModel::assign)
}

/** Figma: Web · İş emri detayı — Özet / Kontrol listesi / Ekler / Geçmiş / Sohbet. */
private enum class DetailTab { Summary, Checklist, Attachments, History, Chat }

private const val RecentEvents = 5

@Composable
private fun DetailTabs(selected: DetailTab, state: WorkOrderDetailState, onSelect: (DetailTab) -> Unit) {
    val c = FosTheme.colors
    val report = state.report
    val attachments = (report?.photoIds?.size ?: 0) + (state.customer?.photoIds?.size ?: 0)
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        DetailTab.entries.forEach { t ->
            val label = when (t) {
                DetailTab.Summary -> stringResource(Res.string.wo_tab_summary)
                DetailTab.Checklist -> if (report != null && report.items.isNotEmpty()) stringResource(Res.string.wo_tab_checklist_n, report.items.count { it.done }, report.items.size) else stringResource(Res.string.wo_tab_checklist)
                DetailTab.Attachments -> if (attachments > 0) stringResource(Res.string.wo_tab_attachments_n, attachments) else stringResource(Res.string.wo_tab_attachments)
                DetailTab.History -> stringResource(Res.string.wo_tab_history)
                DetailTab.Chat -> stringResource(Res.string.wo_tab_chat)
            }
            val on = t == selected
            Column(Modifier.width(IntrinsicSize.Max).selectable(on, role = Role.Tab) { onSelect(t) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Text(label, style = FosTheme.typography.body.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal), color = if (on) c.textPrimary else c.textTertiary)
                Box(Modifier.height(2.dp).fillMaxWidth().background(if (on) c.bgBrand else Color.Transparent))
            }
        }
    }
}

/** Figma: "AI özeti" — written on request (each one is an AI question of the day). */
@Composable
private fun AiSummaryCard(ai: AiSummaryState, onSummarize: () -> Unit) {
    val c = FosTheme.colors
    Column(
        Modifier.fillMaxWidth().background(c.bgBrandSubtle, RoundedCornerShape(FosTheme.radius.md)).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
        verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            com.fieldos.designsystem.icon.FosIcon(FosIcons.Sparkle, c.iconBrand, size = 14.dp)
            Text(stringResource(Res.string.wo_ai_title), Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textSecondary)
            if (ai.text == null) FosButton(stringResource(if (ai.loading) Res.string.wo_ai_working else Res.string.wo_ai_make), onSummarize, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, enabled = !ai.loading)
        }
        when {
            ai.text != null -> Text(ai.text, style = FosTheme.typography.body, color = c.textPrimary)
            ai.error != null -> Text(stringResource(ai.error), style = FosTheme.typography.bodySmall, color = c.textDanger)
            else -> Text(stringResource(Res.string.wo_ai_hint), style = FosTheme.typography.bodySmall, color = c.textTertiary)
        }
    }
}

@Composable
private fun EmptyNote(text: StringResource) {
    FosCard(Modifier.fillMaxWidth()) {
        Text(stringResource(text), Modifier.padding(FosTheme.space.s20), style = FosTheme.typography.body, color = FosTheme.colors.textTertiary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Attachments(workOrderId: String, state: WorkOrderDetailState) {
    val field = state.report?.photoIds.orEmpty()
    val customer = state.customer?.photoIds.orEmpty()
    if (field.isEmpty() && customer.isEmpty()) return EmptyNote(Res.string.wo_attachments_empty)
    if (field.isNotEmpty()) Section(Res.string.wo_att_field) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            field.forEach { id -> com.fieldos.feature.inspections.PhotoTile(com.fieldos.core.inspections.completionPhotoPath(workOrderId, id), 160.dp) }
        }
    }
    if (customer.isNotEmpty()) Section(Res.string.wo_att_customer) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            customer.forEach { id -> com.fieldos.feature.inspections.PhotoTile(com.fieldos.core.customers.requestPhotoPath(workOrderId, id), 160.dp) }
        }
    }
}

/** The job's own chat (`wo-{id}`), with its own view model so the Messages page keeps its selection. */
@Composable
private fun WorkOrderChat(workOrderId: String) {
    val vm: com.fieldos.feature.messaging.MessagesViewModel = org.koin.compose.viewmodel.koinViewModel(key = "wo-chat-$workOrderId")
    val state by vm.uiState.collectAsStateWithLifecycle()
    DisposableEffect(workOrderId) {
        vm.open("wo-$workOrderId")
        onDispose { vm.setVisible(false) }
    }
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.height(560.dp)) {
            state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error, Modifier.padding(FosTheme.space.s12)) }
            val thread = state.thread
            if (thread == null) Box(Modifier.weight(1f).fillMaxWidth()) { FosSkeletonList(rows = 3, modifier = Modifier.padding(FosTheme.space.s16)) }
            else com.fieldos.feature.messaging.MessageList(thread, state.me, state.hasOlder, vm::loadOlder, Modifier.weight(1f).fillMaxWidth())
            FosDivider()
            com.fieldos.feature.messaging.Composer(state.draft, stringResource(Res.string.msg_placeholder_short), state.sending, vm::updateDraft, vm::send, onAttach = com.fieldos.core.settings.rememberImagePicker { vm.sendPhoto(it.bytes, it.mimeType) })
        }
    }
}

@Composable
private fun Section(title: StringResource, overline: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            if (overline) Text(stringResource(title).uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
            else Text(stringResource(title), style = FosTheme.typography.title, color = FosTheme.colors.textPrimary)
            content()
        }
    }
}

@Composable
private fun KeyValue(key: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(key, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary)
        Text(value, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
    }
}

@Composable
private fun PersonRow(member: Member?) {
    if (member == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        FosAvatar(member.displayName.initials())
        Column {
            Text(member.displayName, style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
            member.email?.let { Text(it, style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary) }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
internal fun HistoryRow(e: WorkOrderEvent, actor: Member?) {
    val name = actor?.displayName ?: stringResource(Res.string.someone)
    val text = when {
        e.type == "created" -> stringResource(Res.string.event_created, name)
        e.type == "assigned" -> stringResource(Res.string.event_assigned, name)
        e.toStatus != null -> stringResource(Res.string.event_status, name, e.toStatus.label())
        else -> name
    }
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.Top) {
        Text(e.at.hhmm(), style = FosTheme.typography.monoSmall, color = FosTheme.colors.textTertiary)
        Column {
            Text(text, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
            e.reason?.let { Text(it, style = FosTheme.typography.caption, color = FosTheme.colors.textSecondary) }
        }
    }
}

/** Confirmation with an optional or mandatory reason (cancel, send back, approve). */
@Composable
fun ReasonDialog(title: String, requireReason: Boolean, busy: Boolean, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    var reason by remember { mutableStateOf("") }
    var showError by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        FosCard(Modifier.widthIn(max = 440.dp)) {
            Column(Modifier.padding(FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                Text(title, style = FosTheme.typography.h3, color = FosTheme.colors.textPrimary)
                if (requireReason) {
                    FosTextField(reason, { reason = it; showError = false }, stringResource(Res.string.reason_label), Modifier.fillMaxWidth(), singleLine = false,
                        error = if (showError) stringResource(Res.string.reason_required) else null)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.End)) {
                    FosButton(stringResource(Res.string.action_close), onDismiss, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                    FosButton(stringResource(Res.string.action_confirm), {
                        if (requireReason && reason.isBlank()) showError = true else onConfirm(reason)
                    }, size = FosButtonSize.Small, enabled = !busy)
                }
            }
        }
    }
}

@Composable
private fun AssignDialog(teams: List<Team>, current: Team?, busy: Boolean, onDismiss: () -> Unit, onAssign: (Team) -> Unit) {
    var selected by remember { mutableStateOf(current) }
    Dialog(onDismissRequest = onDismiss) {
        FosCard(Modifier.widthIn(max = 480.dp)) {
            Column(Modifier.padding(FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Text(stringResource(Res.string.assign_title), style = FosTheme.typography.h3, color = FosTheme.colors.textPrimary)
                if (teams.isEmpty()) Text(stringResource(Res.string.wiz_no_teams), style = FosTheme.typography.body, color = FosTheme.colors.textSecondary)
                teams.forEach { t -> TeamOption(t, selected?.id == t.id) { selected = t } }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.End)) {
                    FosButton(stringResource(Res.string.action_close), onDismiss, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                    FosButton(stringResource(Res.string.wo_assign), { selected?.let(onAssign) }, size = FosButtonSize.Small, enabled = !busy && selected != null)
                }
            }
        }
    }
}

/** Selectable team card (Figma: wizard step 4). */
@Composable
fun TeamOption(team: Team, selected: Boolean, onClick: () -> Unit) {
    OptionCard(selected, onClick) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Text(team.name, style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
            Text(
                listOfNotNull(team.region, team.skills.takeIf { it.isNotEmpty() }?.joinToString(", "), stringResource(Res.string.wiz_team_load, team.activeWorkOrders)).joinToString(" · "),
                style = FosTheme.typography.caption, color = FosTheme.colors.textSecondary,
            )
        }
        if (team.activeWorkOrders == 0) FosBadge(stringResource(Res.string.wiz_team_available), FosBadgeTone.Success)
        else if (team.activeWorkOrders >= 5) FosBadge(stringResource(Res.string.wiz_team_busy), FosBadgeTone.Critical)
    }
}

/** Radio-style card used for priority, team and reason choices. */
@Composable
fun OptionCard(selected: Boolean, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val c = FosTheme.colors
    val shape = RoundedCornerShape(FosTheme.radius.lg)
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) c.bgBrandSubtle else c.bgSurface, shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.borderBrand else c.borderDefault, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(18.dp).height(18.dp)
                .border(if (selected) 5.dp else 1.5.dp, if (selected) c.borderBrand else c.borderInput, RoundedCornerShape(9.dp)),
        )
        content()
    }
}

internal fun String.initials(): String = split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
