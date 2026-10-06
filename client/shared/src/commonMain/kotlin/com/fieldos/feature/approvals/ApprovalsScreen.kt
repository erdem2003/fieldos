package com.fieldos.feature.approvals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.dashboard.PendingItem
import com.fieldos.core.dashboard.PendingKind
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.hhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.HistoryRow
import com.fieldos.feature.workorders.ReasonDialog
import com.fieldos.feature.workorders.durationText
import com.fieldos.feature.workorders.initials
import com.fieldos.feature.workorders.rememberNow
import com.fieldos.feature.workorders.slaColor
import com.fieldos.feature.workorders.slaText
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Figma: Onay bekleyenler — the supervisor's decision inbox (list + detail). */
@OptIn(ExperimentalTime::class)
@Composable
fun ApprovalsScreen(viewModel: ApprovalsViewModel, onOpenWorkOrder: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    val c = FosTheme.colors
    Column(
        Modifier.fillMaxSize().padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24),
        verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            Text(stringResource(Res.string.nav_approvals), style = FosTheme.typography.h1, color = c.textPrimary)
            val total = state.count(ApprovalTab.All)
            Text(
                if (state.data != null && total == 0) stringResource(Res.string.appr_none) else stringResource(Res.string.appr_subtitle, total),
                style = FosTheme.typography.body, color = c.textSecondary,
            )
        }
        Tabs(state, viewModel::selectTab)
        val data = state.data
        when {
            data == null && state.loading -> FosSkeletonList(modifier = Modifier.widthIn(max = 720.dp))
            data == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(state.error ?: Res.string.error_unknown)) {
                    FosButton(stringResource(Res.string.action_retry), { viewModel.refresh() }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
                }
            }
            state.visible.isEmpty() -> FosCard(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    FosStateBlock(
                        FosStateType.Empty,
                        stringResource(Res.string.appr_empty_title),
                        stringResource(if (state.tab == ApprovalTab.All) Res.string.appr_empty_body else Res.string.appr_empty_tab),
                    )
                }
            }
            else -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
                val selected = state.selected
                FosCard(Modifier.width(420.dp).fillMaxHeight()) {
                    LazyColumn {
                        items(state.visible, key = { it.workOrder.id }) { item ->
                            DecisionRow(item, item.workOrder.id == selected?.workOrder?.id, state, now) { viewModel.select(item) }
                            FosDivider()
                        }
                    }
                }
                if (selected != null) Detail(selected, state, now, viewModel, onOpenWorkOrder, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
    val selected = state.selected
    when (state.dialog) {
        ApprovalDialog.SendBack -> if (selected != null) SendBackDialog(selected, teamName(state, selected), state.busy, { viewModel.openDialog(null) }, viewModel::sendBack)
        ApprovalDialog.Cancel -> ReasonDialog(stringResource(Res.string.reason_title_cancel), requireReason = true, busy = state.busy, onDismiss = { viewModel.openDialog(null) }) {
            viewModel.cancel(it.orEmpty())
        }
        null -> Unit
    }
}

@Composable
private fun Tabs(state: ApprovalsState, onSelect: (ApprovalTab) -> Unit) {
    val c = FosTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        ApprovalTab.entries.forEach { tab ->
            val selected = state.tab == tab
            val label = when (tab) {
                ApprovalTab.All -> Res.string.appr_tab_all
                ApprovalTab.Review -> Res.string.appr_tab_review
                ApprovalTab.Blocked -> Res.string.appr_tab_blocked
                ApprovalTab.Unassigned -> Res.string.appr_tab_unassigned
            }
            Column(Modifier.width(IntrinsicSize.Max).selectable(selected, role = Role.Tab) { onSelect(tab) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Text(
                    stringResource(label, state.count(tab)),
                    style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (selected) c.textPrimary else c.textTertiary,
                )
                Box(Modifier.height(2.dp).fillMaxWidth().background(if (selected) c.bgBrand else Color.Transparent))
            }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun DecisionRow(item: PendingItem, selected: Boolean, state: ApprovalsState, now: Instant, onClick: () -> Unit) {
    val c = FosTheme.colors
    val wo = item.workOrder
    val team = teamName(state, item)
    val waited = item.since?.let { durationText(now - it) }
    val sla = slaText(wo.slaDueAt, now)
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min)
            .background(if (selected) c.bgBrandSubtle else c.bgSurface)
            .selectable(selected, role = Role.Button, onClick = onClick),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(if (selected) c.borderBrand else Color.Transparent))
        Column(Modifier.weight(1f).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                KindBadge(item.kind)
                Text(wo.number, style = FosTheme.typography.monoSmall, color = c.textSecondary)
                Spacer(Modifier.weight(1f))
                FosPriority(wo.priority)
            }
            Text(wo.title, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when (item.kind) {
                    PendingKind.Review -> stringResource(Res.string.appr_row_review, team ?: "—", waited ?: "—")
                    PendingKind.Blocked -> stringResource(Res.string.appr_row_blocked, team ?: "—", waited ?: "—", sla)
                    PendingKind.Rejected -> stringResource(Res.string.appr_row_rejected, team ?: "—", waited ?: "—")
                    PendingKind.Unassigned -> item.suggestedTeam?.let { stringResource(Res.string.appr_row_suggested, it.name, sla) }
                        ?: stringResource(Res.string.appr_row_sla, sla)
                },
                style = FosTheme.typography.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            item.reason?.takeIf { it.isNotBlank() }?.let {
                Text("“$it”", style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun KindBadge(kind: PendingKind, review: StringResource = Res.string.appr_kind_review) = when (kind) {
    PendingKind.Review -> FosBadge(stringResource(review), FosBadgeTone.Brand)
    PendingKind.Blocked -> FosBadge(stringResource(Res.string.appr_kind_blocked), FosBadgeTone.Critical)
    PendingKind.Unassigned -> FosBadge(stringResource(Res.string.appr_kind_unassigned), FosBadgeTone.Warning)
    PendingKind.Rejected -> FosBadge(stringResource(Res.string.appr_kind_rejected), FosBadgeTone.Warning)
}

@OptIn(ExperimentalTime::class)
@Composable
private fun Detail(
    item: PendingItem,
    state: ApprovalsState,
    now: Instant,
    vm: ApprovalsViewModel,
    onOpenWorkOrder: (String) -> Unit,
    modifier: Modifier,
) {
    val c = FosTheme.colors
    val wo = item.workOrder
    FosCard(modifier) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                KindBadge(item.kind, review = Res.string.appr_badge_review)
                Text(wo.number, style = FosTheme.typography.monoSmall, color = c.textSecondary)
                FosPriority(wo.priority)
                Spacer(Modifier.weight(1f))
                FosButton(stringResource(Res.string.appr_open_wo), { onOpenWorkOrder(wo.id) }, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
            }
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(wo.title, style = FosTheme.typography.h2, color = c.textPrimary)
                val people = teamPeople(state, item)
                Text(
                    listOfNotNull(wo.address.takeIf { it.isNotBlank() }, wo.region, people).joinToString(" · "),
                    style = FosTheme.typography.body, color = c.textSecondary,
                )
            }
            state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
            Facts(item, state, now)
            item.reason?.takeIf { it.isNotBlank() }?.let { reason ->
                Labeled(
                    when (item.kind) {
                        PendingKind.Review -> Res.string.appr_note_review
                        PendingKind.Blocked -> Res.string.appr_note_blocked
                        else -> Res.string.appr_note_rejected
                    },
                ) { Note(item, reason, state) }
            }
            if (item.kind == PendingKind.Unassigned || item.kind == PendingKind.Rejected || state.reassigning) TeamPicker(item, state, vm)
            else if (state.history.isNotEmpty()) Labeled(Res.string.appr_history) {
                state.history.asReversed().forEach { e -> HistoryRow(e, state.members[e.actorUid]) }
            }
        }
        FosDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s16),
            horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val busy = state.busy
            when (item.kind) {
                PendingKind.Review -> {
                    Text(stringResource(Res.string.appr_hint_review), Modifier.weight(1f), style = FosTheme.typography.caption, color = c.textSecondary)
                    FosButton(stringResource(Res.string.appr_send_back), { vm.openDialog(ApprovalDialog.SendBack) }, style = FosButtonStyle.Secondary, enabled = !busy)
                    FosButton(stringResource(Res.string.wo_approve), vm::approve, enabled = !busy)
                }
                PendingKind.Blocked -> {
                    FosButton(stringResource(Res.string.wo_cancel), { vm.openDialog(ApprovalDialog.Cancel) }, style = FosButtonStyle.Danger, enabled = !busy)
                    Spacer(Modifier.weight(1f))
                    if (state.reassigning) FosButton(stringResource(Res.string.action_close), { vm.showReassign(false) }, style = FosButtonStyle.Secondary)
                    else {
                        FosButton(stringResource(Res.string.appr_reassign), { vm.showReassign(true) }, style = FosButtonStyle.Secondary, enabled = !busy)
                        FosButton(stringResource(Res.string.appr_resume), vm::resume, enabled = !busy)
                    }
                }
                PendingKind.Unassigned, PendingKind.Rejected -> {
                    FosButton(stringResource(Res.string.wo_cancel), { vm.openDialog(ApprovalDialog.Cancel) }, style = FosButtonStyle.Danger, enabled = !busy)
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(Res.string.appr_hint_assign), style = FosTheme.typography.caption, color = c.textSecondary)
                }
            }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun Facts(item: PendingItem, state: ApprovalsState, now: Instant) {
    val wo = item.workOrder
    val since = item.since
    val facts: List<Triple<StringResource, String, Color?>> = when (item.kind) {
        PendingKind.Review -> {
            // Time on site: from leaving for the job to sending it for review.
            val start = state.history.firstOrNull { it.toStatus == WorkOrderStatus.ON_THE_WAY || it.toStatus == WorkOrderStatus.IN_PROGRESS }?.at
            listOfNotNull(
                Triple(Res.string.appr_fact_sla, slaText(wo.slaDueAt, now), slaColor(wo.slaDueAt, now)),
                if (start != null && since != null) Triple(Res.string.appr_fact_field, durationText(since - start), null) else null,
                since?.let { Triple(Res.string.appr_fact_sent, stringResource(Res.string.appr_at_ago, it.hhmm(), durationText(now - it)), null) },
            )
        }
        PendingKind.Blocked -> listOfNotNull(
            Triple(Res.string.appr_fact_sla, slaText(wo.slaDueAt, now), slaColor(wo.slaDueAt, now)),
            since?.let { Triple(Res.string.appr_fact_blocked_for, durationText(now - it), null) },
            item.resumeTo?.let { Triple(Res.string.appr_fact_before, it.label(), null) },
        )
        PendingKind.Unassigned, PendingKind.Rejected -> listOf(Triple(Res.string.appr_fact_sla, slaText(wo.slaDueAt, now), slaColor(wo.slaDueAt, now)))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
        facts.forEach { (label, value, color) ->
            Column(
                Modifier.weight(1f).background(FosTheme.colors.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.md))
                    .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
                verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4),
            ) {
                Text(stringResource(label).uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
                Text(value, style = FosTheme.typography.title, color = color ?: FosTheme.colors.textPrimary)
            }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun Note(item: PendingItem, text: String, state: ApprovalsState) {
    val c = FosTheme.colors
    val bg = when (item.kind) {
        PendingKind.Blocked -> c.bgDangerSubtle
        PendingKind.Rejected -> c.bgWarningSubtle
        else -> c.bgSurfaceSubtle
    }
    val author = item.reasonBy?.let { state.members[it]?.displayName }
    Row(
        Modifier.fillMaxWidth().background(bg, RoundedCornerShape(FosTheme.radius.md)).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
    ) {
        FosAvatar((author ?: "?").initials())
        Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Text(listOfNotNull(author, item.since?.hhmm()).joinToString(" · "), style = FosTheme.typography.caption, color = c.textSecondary)
            Text(text, style = FosTheme.typography.body, color = c.textPrimary)
        }
    }
}

@Composable
private fun TeamPicker(item: PendingItem, state: ApprovalsState, vm: ApprovalsViewModel) {
    val c = FosTheme.colors
    val region = item.workOrder.region?.trim()?.lowercase()
    val teams = state.candidates(item)
    Labeled(Res.string.appr_pick_team) {
        if (teams.isEmpty()) Text(stringResource(Res.string.appr_no_teams), style = FosTheme.typography.body, color = c.textSecondary)
        teams.forEach { team ->
            val recommended = team.id == item.suggestedTeam?.id
            val sameRegion = region != null && team.region?.trim()?.lowercase() == region
            val meta = stringResource(
                Res.string.appr_team_meta,
                stringResource(if (sameRegion) Res.string.appr_same_region else Res.string.appr_other_region),
                team.activeWorkOrders,
                team.memberUids.size,
            )
            TeamRow(team, if (recommended) stringResource(Res.string.appr_suggested, meta) else meta, recommended, !state.busy) { vm.assign(team) }
        }
        if (item.workOrder.teamId != null) {
            Text(
                stringResource(if (item.kind == PendingKind.Rejected) Res.string.appr_rejecting_hidden else Res.string.appr_current_hidden),
                style = FosTheme.typography.caption, color = c.textTertiary,
            )
        }
    }
}

@Composable
private fun TeamRow(team: Team, meta: String, recommended: Boolean, enabled: Boolean, onAssign: () -> Unit) {
    val c = FosTheme.colors
    val shape = RoundedCornerShape(FosTheme.radius.md)
    Row(
        Modifier.fillMaxWidth().background(if (recommended) c.bgBrandSubtle else c.bgSurface, shape)
            .border(1.dp, if (recommended) c.borderBrand else c.borderDefault, shape)
            .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FosAvatar(team.name.initials())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Text(team.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
            Text(meta, style = FosTheme.typography.caption, color = if (recommended) c.textBrand else c.textSecondary)
        }
        FosButton(
            stringResource(Res.string.appr_assign), onAssign,
            style = if (recommended) FosButtonStyle.Primary else FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = enabled,
        )
    }
}

@Composable
private fun Labeled(title: StringResource, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
        Text(stringResource(title).uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
        content()
    }
}

/** Figma: Onay bekleyenler / Geri gönder. The note is mandatory and reaches the technician. */
@Composable
private fun SendBackDialog(item: PendingItem, team: String?, busy: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var note by remember { mutableStateOf("") }
    var showError by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        FosCard(Modifier.widthIn(max = 520.dp)) {
            Column(Modifier.padding(FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                Text(stringResource(Res.string.appr_send_back_title), style = FosTheme.typography.h3, color = FosTheme.colors.textPrimary)
                Text(
                    stringResource(Res.string.appr_send_back_body, "${item.workOrder.number} · ${item.workOrder.title}", team ?: "—"),
                    style = FosTheme.typography.body, color = FosTheme.colors.textSecondary,
                )
                FosTextField(
                    note, { note = it; showError = false }, stringResource(Res.string.appr_note_label), Modifier.fillMaxWidth(), singleLine = false,
                    helper = stringResource(Res.string.appr_note_hint), error = if (showError) stringResource(Res.string.reason_required) else null,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.End)) {
                    FosButton(stringResource(Res.string.action_close), onDismiss, style = FosButtonStyle.Secondary)
                    FosButton(stringResource(Res.string.appr_send_back_confirm), { if (note.isBlank()) showError = true else onConfirm(note.trim()) }, enabled = !busy)
                }
            }
        }
    }
}

private fun teamName(state: ApprovalsState, item: PendingItem): String? =
    item.workOrder.teamId?.let { id -> state.teams.firstOrNull { it.id == id }?.name }

/** "Kadıköy Arıza Ekibi (Onur Aydın, Kerem Aksoy)". */
private fun teamPeople(state: ApprovalsState, item: PendingItem): String? {
    val team = item.workOrder.teamId?.let { id -> state.teams.firstOrNull { it.id == id } } ?: return null
    val names = team.memberUids.mapNotNull { state.members[it]?.displayName }
    return if (names.isEmpty()) team.name else "${team.name} (${names.joinToString(", ")})"
}
