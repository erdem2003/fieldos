package com.fieldos.feature.workorders

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.model.Priority
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Figma: Work Orders / Web · İş emirleri. */
@OptIn(ExperimentalTime::class)
@Composable
fun WorkOrderListScreen(viewModel: WorkOrderListViewModel, onOpen: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    Column(Modifier.fillMaxSize().padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            Text(stringResource(Res.string.wo_title), style = FosTheme.typography.h1, color = FosTheme.colors.textPrimary)
            state.summary?.let { Text(stringResource(Res.string.wo_subtitle, it.open), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary) }
        }
        ViewTabs(state, viewModel::selectView)
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosSearchField(state.query, viewModel::search, stringResource(Res.string.wo_search), Modifier.width(320.dp), shortcut = null)
            PriorityFilter(state.priority, viewModel::selectPriority)
        }
        FosCard(Modifier.fillMaxWidth().weight(1f)) {
            HeaderRow()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.loading && state.items.isEmpty() -> FosSkeletonList(modifier = Modifier.padding(FosTheme.space.s16))
                    state.error != null -> Center {
                        FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(state.error!!)) {
                            FosButton(stringResource(Res.string.action_retry), viewModel::refresh, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
                        }
                    }
                    state.visible.isEmpty() -> Center { FosStateBlock(FosStateType.Empty, stringResource(Res.string.wo_empty_title), stringResource(Res.string.wo_empty_body)) }
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(state.visible, key = { it.id }) { wo -> WorkOrderRow(wo, state.teamNames[wo.teamId], now) { onOpen(wo.id) } }
                    }
                }
            }
            FosDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                val first = state.pageIndex * 25 + 1
                Text(
                    if (state.visible.isEmpty()) "" else stringResource(Res.string.wo_page, first, first + state.visible.size - 1),
                    style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    FosButton(stringResource(Res.string.wo_prev), viewModel::previousPage, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.ChevronLeft, enabled = state.pageIndex > 0)
                    FosButton(stringResource(Res.string.wo_next), viewModel::nextPage, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.ChevronRight, enabled = state.hasNext)
                }
            }
        }
    }
}

@Composable
private fun ViewTabs(state: WorkOrderListState, onSelect: (WorkOrderView) -> Unit) {
    val s = state.summary
    val tabs = listOf(
        WorkOrderView.All to (Res.string.wo_tab_all to s?.open),
        WorkOrderView.SlaRisk to (Res.string.wo_tab_sla to s?.slaRisk),
        WorkOrderView.Unassigned to (Res.string.wo_tab_unassigned to s?.unassigned),
        WorkOrderView.PendingReview to (Res.string.wo_tab_review to s?.pendingReview),
        WorkOrderView.Completed to (Res.string.wo_tab_completed to null),
    )
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
            tabs.forEach { (view, labelAndCount) ->
                val (label, count) = labelAndCount
                val selected = view == state.view
                Column(
                    Modifier.selectable(selected, role = Role.Tab, onClick = { onSelect(view) }),
                    verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
                ) {
                    val text = if (count != null) stringResource(Res.string.wo_tab_count, stringResource(label), count) else stringResource(label)
                    Text(text, style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), color = if (selected) FosTheme.colors.textPrimary else FosTheme.colors.textTertiary)
                    Box(Modifier.height(2.dp).width(if (selected) 40.dp else 0.dp).background(FosTheme.colors.bgBrand))
                }
            }
        }
        FosDivider()
    }
}

@Composable
private fun PriorityFilter(selected: Priority?, onSelect: (Priority?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FosButton(
            stringResource(Res.string.wo_filter_priority, selected?.label() ?: stringResource(Res.string.wo_all)),
            { open = !open }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.ChevronDown,
        )
        androidx.compose.material3.DropdownMenu(open, { open = false }, containerColor = FosTheme.colors.bgSurface) {
            (listOf(null) + Priority.entries).forEach { p ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { if (p == null) Text(stringResource(Res.string.wo_all), style = FosTheme.typography.body) else FosPriority(p) },
                    onClick = { onSelect(p); open = false },
                )
            }
        }
    }
}

private val ColRegion = 110.dp
private val ColPriority = 100.dp
private val ColTeam = 120.dp
private val ColStatus = 130.dp
private val ColSla = 170.dp

@Composable
private fun HeaderRow() {
    Row(
        Modifier.fillMaxWidth().background(FosTheme.colors.bgSurfaceSubtle).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s8),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
    ) {
        @Composable
        fun RowScope.h(text: String, width: androidx.compose.ui.unit.Dp?) = Text(
            text, style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary,
            modifier = if (width == null) Modifier.weight(1f) else Modifier.width(width),
        )
        h(stringResource(Res.string.wo_col_work_order), null)
        h(stringResource(Res.string.wo_col_region), ColRegion)
        h(stringResource(Res.string.wo_col_priority), ColPriority)
        h(stringResource(Res.string.wo_col_team), ColTeam)
        h(stringResource(Res.string.wo_col_status), ColStatus)
        h(stringResource(Res.string.wo_col_sla), ColSla)
    }
    FosDivider()
}

/** Figma: Data Display / Work Order Row. */
@OptIn(ExperimentalTime::class)
@Composable
private fun WorkOrderRow(wo: WorkOrder, teamName: String?, now: Instant, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Column(Modifier.fillMaxWidth().background(if (hovered) FosTheme.colors.bgSurfaceSubtle else Color.Transparent).clickable(interaction, null, role = Role.Button, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                Text(wo.number, style = FosTheme.typography.monoSmall, color = FosTheme.colors.textTertiary)
                Text(wo.title, style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(wo.location.region ?: "—", Modifier.width(ColRegion), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary, maxLines = 1)
            Box(Modifier.width(ColPriority)) { FosPriority(wo.priority) }
            Text(
                teamName ?: stringResource(Res.string.wo_unassigned), Modifier.width(ColTeam), style = FosTheme.typography.bodySmall,
                color = if (wo.teamId == null && wo.assigneeIds.isEmpty()) FosTheme.colors.textDanger else FosTheme.colors.textPrimary, maxLines = 1,
            )
            Box(Modifier.width(ColStatus)) { FosStatusBadge(wo.status) }
            Text(
                // The column header already says "remaining"; only overdue items need a suffix.
                when {
                    wo.status.isTerminal -> "—"
                    wo.slaDueAt < now -> slaText(wo.slaDueAt, now)
                    else -> durationText(wo.slaDueAt - now)
                },
                Modifier.width(ColSla),
                style = FosTheme.typography.monoSmall, color = slaColor(wo.slaDueAt, now, wo.status.isTerminal), maxLines = 1,
            )
        }
        FosDivider()
    }
}

@Composable
private fun Center(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(FosTheme.space.s24), contentAlignment = Alignment.Center) { content() }
}
