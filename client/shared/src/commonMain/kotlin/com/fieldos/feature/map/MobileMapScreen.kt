package com.fieldos.feature.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fieldos.core.location.SharingReason
import com.fieldos.core.offline.OfflineTasks
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderFilter
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.TaskAction
import com.fieldos.feature.workorders.TaskGroup
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.icon
import com.fieldos.feature.workorders.label
import com.fieldos.feature.workorders.mapsUrl
import com.fieldos.feature.workorders.messageRes
import com.fieldos.feature.workorders.rememberNow
import com.fieldos.feature.workorders.slaColor
import com.fieldos.feature.workorders.slaText
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime

data class MobileMapState(
    val jobs: List<WorkOrder> = emptyList(),
    val selectedId: String? = null,
    val busy: Boolean = false,
    val error: StringResource? = null,
) {
    /** Jobs that can be drawn (the geocoder may not have found every address). */
    val located: List<WorkOrder> get() = jobs.filter { it.location.lat != null && it.location.lng != null }
    val selected: WorkOrder? get() = jobs.firstOrNull { it.id == selectedId }
}

/** Figma: Mobile · Harita — the technician's own open jobs. */
class MobileMapViewModel(private val tasks: OfflineTasks, changes: WorkOrderChanges) : ViewModel() {
    private val state = MutableStateFlow(MobileMapState())
    val uiState: StateFlow<MobileMapState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh() } }
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching { tasks.list(WorkOrderFilter(statuses = TaskGroup.InProgress.statuses + TaskGroup.Next.statuses), limit = 100) }
                .onSuccess { jobs -> state.update { s -> s.copy(jobs = jobs, selectedId = s.selectedId?.takeIf { id -> jobs.any { it.id == id } }, error = null) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(error = e.messageRes()) } }
        }
    }

    fun select(id: String?) = state.update { it.copy(selectedId = id) }

    /** Same next step as the task screen; completing opens the task (checklist and photos live there). */
    fun advance(onOpen: (String) -> Unit, openMaps: (WorkOrder) -> Unit) {
        val wo = state.value.selected ?: return
        val action = TaskAction.primaryFor(wo.status) ?: return onOpen(wo.id)
        if (action == TaskAction.Complete) return onOpen(wo.id)
        if (state.value.busy) return
        if (action == TaskAction.StartRoute) openMaps(wo)
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { tasks.transition(wo, action.target, null) }
                .onSuccess { updated -> state.update { s -> s.copy(busy = false, jobs = s.jobs.map { if (it.id == updated.id) updated else it }) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(busy = false, error = e.messageRes()) } }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
fun MobileMapScreen(viewModel: MobileMapViewModel, sharing: SharingReason?, onOpen: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    val c = FosTheme.colors
    val uriHandler = LocalUriHandler.current
    var focus by remember { mutableIntStateOf(0) }
    val markers = state.located.map { wo ->
        MapMarker(
            key = wo.id, kind = MapMarker.Kind.WorkOrder, lat = wo.location.lat!!, lng = wo.location.lng!!,
            color = when (wo.priority.name) {
                "CRITICAL" -> c.priorityCritical
                "HIGH" -> c.priorityHigh
                "MEDIUM" -> c.priorityMedium
                else -> c.priorityLow
            }.hex(),
        )
    }
    Box(Modifier.fillMaxSize()) {
        OpsMap(markers, state.selectedId, focus, emptyList(), onSelect = viewModel::select, onOpen = {}, modifier = Modifier.fillMaxSize())
        Row(Modifier.padding(FosTheme.space.s16), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Chip(stringResource(Res.string.map_mine, state.jobs.size))
            when (sharing) {
                SharingReason.Sharing -> Chip(stringResource(Res.string.today_sharing_on))
                SharingReason.Paused -> Chip(stringResource(Res.string.today_sharing_paused))
                else -> {}
            }
        }
        val unlocated = state.jobs.size - state.located.size
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
            val wo = state.selected
            if (wo != null) {
                Column(
                    Modifier.fillMaxWidth().background(c.bgSurface, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                        .border(1.dp, c.borderDefault, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                        .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
                    verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                        FosPriority(wo.priority)
                        Text(wo.number, Modifier.weight(1f), style = FosTheme.typography.monoSmall, color = c.textTertiary)
                        Text(slaText(wo.slaDueAt, now), style = FosTheme.typography.caption, color = slaColor(wo.slaDueAt, now))
                        FosIconButton(FosIcons.Close, stringResource(Res.string.action_close), { viewModel.select(null) }, style = FosButtonStyle.Ghost)
                    }
                    Text(wo.title, style = FosTheme.typography.h3, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(wo.location.address, wo.location.region).joinToString(" · "), style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                        TaskAction.primaryFor(wo.status)?.let { action ->
                            FosButton(stringResource(action.label()), { viewModel.advance(onOpen) { uriHandler.openUri(mapsUrl(it)) } }, Modifier.weight(1f), icon = action.icon(), enabled = !state.busy)
                        }
                        FosButton(stringResource(Res.string.today_detail), { onOpen(wo.id) }, style = FosButtonStyle.Secondary)
                    }
                }
            } else if (state.jobs.isNotEmpty()) {
                Text(
                    if (unlocated > 0) stringResource(Res.string.map_hint_unlocated, unlocated) else stringResource(Res.string.map_hint_tap),
                    Modifier.padding(FosTheme.space.s16).background(c.bgSurface, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                    style = FosTheme.typography.caption, color = c.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun Chip(text: String) {
    val c = FosTheme.colors
    Text(
        text,
        Modifier.background(c.bgSurface, RoundedCornerShape(16.dp)).border(1.dp, c.borderDefault, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 7.dp),
        style = FosTheme.typography.bodySmall, color = c.textPrimary,
    )
}
