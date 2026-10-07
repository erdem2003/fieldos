package com.fieldos.feature.workorders

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.hhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import io.ktor.http.encodeURLParameter
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime

private val GroupTitles = mapOf(
    TaskGroup.InProgress to Res.string.tasks_in_progress,
    TaskGroup.Next to Res.string.tasks_next,
    TaskGroup.Waiting to Res.string.tasks_waiting,
)

/** Figma: Mobile / Görevlerim. */
@OptIn(ExperimentalTime::class)
@Composable
fun TaskListScreen(viewModel: TaskListViewModel, bell: @Composable () -> Unit = {}, onOpen: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    Column(Modifier.fillMaxSize().background(FosTheme.colors.bgCanvas)) {
        Row(Modifier.fillMaxWidth().padding(FosTheme.space.s16), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(stringResource(Res.string.tasks_title), style = FosTheme.typography.h2, color = FosTheme.colors.textPrimary)
                if (!state.loading) Text(stringResource(Res.string.tasks_active, state.activeCount), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                FosIconButton(FosIcons.Sync, stringResource(Res.string.action_retry), viewModel::refresh, style = FosButtonStyle.Ghost)
                bell()
            }
        }
        OfflineBanner()
        val error = state.error
        when {
            state.loading && state.isEmpty -> FosSkeletonList(rows = 5, modifier = Modifier.padding(horizontal = FosTheme.space.s16))
            error != null && state.isEmpty -> FosStateBlock(FosStateType.Error, stringResource(error), "", Modifier.padding(FosTheme.space.s16)) {
                FosButton(stringResource(Res.string.action_retry), viewModel::refresh, style = FosButtonStyle.Secondary)
            }
            state.isEmpty -> FosStateBlock(FosStateType.Empty, stringResource(Res.string.tasks_empty_title), stringResource(Res.string.tasks_empty_body), Modifier.padding(FosTheme.space.s16))
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = FosTheme.space.s16, end = FosTheme.space.s16, bottom = FosTheme.space.s24),
                verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
            ) {
                TaskGroup.entries.forEach { group ->
                    val items = state.groups[group].orEmpty()
                    if (items.isEmpty()) return@forEach
                    item(key = group.name) {
                        Text(
                            stringResource(GroupTitles.getValue(group)), Modifier.padding(top = FosTheme.space.s12),
                            style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary,
                        )
                    }
                    items(items, key = { it.id }) { wo -> TaskCard(wo, now, highlighted = group == TaskGroup.InProgress) { onOpen(wo.id) } }
                }
            }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun TaskCard(wo: WorkOrder, now: kotlin.time.Instant, highlighted: Boolean, onClick: () -> Unit) {
    val c = FosTheme.colors
    FosCard(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
        borderColor = if (highlighted) c.borderBrand else c.borderDefault,
    ) {
        Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(wo.number, style = FosTheme.typography.monoSmall, color = c.textTertiary)
                FosStatusBadge(wo.status)
            }
            Text(wo.title, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
                FosIcon(FosIcons.Pin, c.iconMuted, size = 14.dp)
                Text(wo.location.address, style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                FosPriority(wo.priority)
                Text(
                    slaText(wo.slaDueAt, now), style = FosTheme.typography.caption,
                    color = slaColor(wo.slaDueAt, now, terminal = wo.status == WorkOrderStatus.PENDING_REVIEW),
                )
            }
            if (highlighted) StatusStepper(wo.status)
        }
    }
}

/** Figma: Mobile / Görev detayı. The primary action follows the status; reject/block need a reason. */
@OptIn(ExperimentalTime::class)
@Composable
fun TaskDetailScreen(viewModel: TaskDetailViewModel, onBack: () -> Unit, onChat: (() -> Unit)? = null) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val completing = state.workOrder?.takeIf { state.sheet == TaskSheet.Complete }
    if (completing != null) {
        com.fieldos.feature.inspections.CompleteTaskScreen(
            org.koin.compose.viewmodel.koinViewModel(key = "complete-${completing.id}") { org.koin.core.parameter.parametersOf(completing.id) },
            completing.number,
            onBack = { viewModel.openSheet(null) },
            onDone = { viewModel.openSheet(null); viewModel.load() },
        )
        return
    }
    val now by rememberNow()
    val uriHandler = LocalUriHandler.current
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Row(Modifier.fillMaxWidth().padding(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Text(state.workOrder?.number.orEmpty(), Modifier.weight(1f), style = FosTheme.typography.mono, color = c.textSecondary)
            if (onChat != null) FosButton(stringResource(Res.string.msg_open_chat), onChat, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.Message)
        }
        OfflineBanner()
        val wo = state.workOrder
        val error = state.error
        if (wo == null) {
            if (state.loading) FosSkeletonList(rows = 4, modifier = Modifier.padding(FosTheme.space.s16))
            else FosStateBlock(FosStateType.Error, stringResource(error ?: Res.string.error_unknown), "", Modifier.padding(FosTheme.space.s16)) {
                FosButton(stringResource(Res.string.action_retry), viewModel::load, style = FosButtonStyle.Secondary)
            }
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                FosStatusBadge(wo.status)
                FosPriority(wo.priority)
            }
            Text(wo.title, style = FosTheme.typography.h2, color = c.textPrimary)
            StatusStepper(wo.status)
            FosCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                    InfoLine(FosIcons.Pin, listOfNotNull(wo.location.address, wo.location.region).joinToString(" · "))
                    InfoLine(
                        FosIcons.Clock,
                        stringResource(Res.string.task_sla, wo.slaDueAt.hhmm(), slaText(wo.slaDueAt, now)),
                        color = slaColor(wo.slaDueAt, now, terminal = wo.status.isTerminal || wo.status == WorkOrderStatus.PENDING_REVIEW),
                    )
                    if (wo.category.isNotBlank()) InfoLine(FosIcons.Layers, wo.category)
                }
            }
            if (wo.description.isNotBlank()) Text(wo.description, style = FosTheme.typography.body, color = c.textSecondary)
            when (wo.status) {
                WorkOrderStatus.PENDING_REVIEW -> FosBanner(stringResource(Res.string.task_waiting_review), FosBannerTone.Info)
                WorkOrderStatus.COMPLETED, WorkOrderStatus.CANCELLED, WorkOrderStatus.REJECTED -> FosBanner(stringResource(Res.string.task_done), FosBannerTone.Info)
                else -> {}
            }
            error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        }
        val primary = state.primary
        if (primary != null) {
            FosDivider()
            Column(Modifier.fillMaxWidth().background(c.bgSurface).padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Text(stringResource(Res.string.task_next_step), style = FosTheme.typography.caption, color = c.textTertiary)
                FosButton(
                    stringResource(primary.label()), {
                        if (primary == TaskAction.StartRoute) uriHandler.openUri(mapsUrl(wo))
                        viewModel.perform(primary)
                    },
                    Modifier.fillMaxWidth(), icon = primary.icon(), enabled = !state.busy,
                )
                if (state.canReject) FosButton(stringResource(Res.string.task_reject), { viewModel.openSheet(TaskSheet.Reject) }, Modifier.fillMaxWidth(), style = FosButtonStyle.Secondary)
                if (state.canBlock) FosButton(stringResource(Res.string.task_report_block), { viewModel.openSheet(TaskSheet.Block) }, Modifier.fillMaxWidth(), style = FosButtonStyle.Ghost, icon = FosIcons.Alert)
            }
        }
    }
    when (state.sheet) {
        TaskSheet.Reject -> ReasonDialog(stringResource(Res.string.reject_title), requireReason = true, busy = state.busy, onDismiss = { viewModel.openSheet(null) }) { viewModel.reject(it.orEmpty()) }
        TaskSheet.Block -> BlockDialog(state.busy, onDismiss = { viewModel.openSheet(null) }, onConfirm = viewModel::block)
        TaskSheet.Complete, null -> {}
    }
}

@Composable
private fun InfoLine(icon: org.jetbrains.compose.resources.DrawableResource, text: String, color: androidx.compose.ui.graphics.Color = FosTheme.colors.textPrimary) {
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
        FosIcon(icon, FosTheme.colors.iconMuted, size = 16.dp)
        Text(text, style = FosTheme.typography.body, color = color)
    }
}

internal fun TaskAction.label() = when (this) {
    TaskAction.Accept -> Res.string.task_accept
    TaskAction.StartRoute -> Res.string.task_start_route
    TaskAction.Arrived -> Res.string.task_arrived
    TaskAction.Complete -> Res.string.task_complete
    TaskAction.Resume -> Res.string.task_resume
}

internal fun TaskAction.icon() = when (this) {
    TaskAction.StartRoute -> FosIcons.Navigation
    TaskAction.Complete -> FosIcons.CheckDouble
    else -> FosIcons.Check
}

/** Navigation is handed off to the platform's maps app (Google Maps URL works on every target). */
internal fun mapsUrl(wo: WorkOrder): String {
    val lat = wo.location.lat
    val lng = wo.location.lng
    val destination = if (lat != null && lng != null) "$lat,$lng" else wo.location.address
    return "https://www.google.com/maps/dir/?api=1&destination=${destination.encodeURLParameter()}"
}

@Composable
private fun BlockDialog(busy: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val presets = listOf(Res.string.block_access, Res.string.block_material, Res.string.block_safety)
    var selected by remember { mutableStateOf<Int?>(null) } // index into presets, or presets.size for "other"
    var other by remember { mutableStateOf("") }
    val presetTexts = presets.map { stringResource(it) }
    Dialog(onDismissRequest = onDismiss) {
        FosCard(Modifier.widthIn(max = 440.dp)) {
            Column(Modifier.padding(FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Text(stringResource(Res.string.block_title), style = FosTheme.typography.h3, color = FosTheme.colors.textPrimary)
                Text(stringResource(Res.string.block_body), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
                (presetTexts + stringResource(Res.string.block_other)).forEachIndexed { i, text ->
                    OptionCard(selected == i, { selected = i }) {
                        Text(text, style = FosTheme.typography.body, color = FosTheme.colors.textPrimary)
                    }
                }
                if (selected == presets.size) FosTextField(other, { other = it }, stringResource(Res.string.reason_label), Modifier.fillMaxWidth(), singleLine = false)
                val reason = selected?.let { if (it < presets.size) presetTexts[it] else other.trim() }.orEmpty()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.End)) {
                    FosButton(stringResource(Res.string.action_close), onDismiss, style = FosButtonStyle.Secondary)
                    FosButton(stringResource(Res.string.action_confirm), { onConfirm(reason) }, style = FosButtonStyle.Danger, enabled = !busy && reason.isNotBlank())
                }
            }
        }
    }
}



/** Figma: Feedback States / Offline — shown on the technician's task screens. */
@Composable
fun OfflineBanner() {
    val offline = org.koin.compose.koinInject<com.fieldos.core.offline.OfflineTasks>()
    val s by offline.status.collectAsStateWithLifecycle()
    when {
        s.offline -> FosBanner(
            if (s.pending > 0) stringResource(Res.string.offline_pending, s.pending) else stringResource(Res.string.offline_cached),
            FosBannerTone.Offline,
        )
        s.pending > 0 -> FosBanner(stringResource(Res.string.offline_sending, s.pending), FosBannerTone.Info)
        s.dropped > 0 -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FosBanner(stringResource(Res.string.offline_dropped, s.dropped), FosBannerTone.Error, Modifier.weight(1f))
            FosIconButton(FosIcons.Close, stringResource(Res.string.action_close), offline::dismissDropped, style = FosButtonStyle.Ghost)
        }
    }
}
