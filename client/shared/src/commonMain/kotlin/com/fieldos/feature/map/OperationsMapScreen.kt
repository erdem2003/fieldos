package com.fieldos.feature.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.location.LiveMember
import com.fieldos.core.workorders.SlaState
import com.fieldos.core.workorders.slaState
import com.fieldos.core.location.MapWorkOrder
import com.fieldos.core.model.Priority
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workforce.FilterMenu
import com.fieldos.feature.workorders.durationText
import com.fieldos.feature.workorders.rememberNow
import com.fieldos.feature.workorders.slaColor
import com.fieldos.feature.workorders.slaText
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

internal fun Color.hex(): String = "#" + (toArgb() and 0xFFFFFF).toString(16).padStart(6, '0')

private fun String.initials(): String = split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }

/** Figma: Dashboard · Harita · Mesajlar / Web · Operasyon Haritası. */
@OptIn(ExperimentalTime::class)
@Composable
fun OperationsMapScreen(viewModel: OperationsMapViewModel, onOpenWorkOrder: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    val c = FosTheme.colors
    val markers = mapMarkers(state, now)
    val legend = listOf(
        LegendItem(c.priorityCritical.hex(), Priority.CRITICAL.label()),
        LegendItem(c.priorityHigh.hex(), Priority.HIGH.label()),
        LegendItem(c.priorityMedium.hex(), Priority.MEDIUM.label()),
        LegendItem(c.priorityLow.hex(), Priority.LOW.label()),
        LegendItem(c.bgBrand.hex(), stringResource(Res.string.map_legend_team), square = true),
    )
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(400.dp).fillMaxHeight().background(c.bgSurface)) {
            Column(Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                    Text(stringResource(Res.string.map_title), style = FosTheme.typography.h3, color = c.textPrimary)
                    Text(
                        stringResource(Res.string.map_subtitle, state.workOrders.size, state.teamsInField),
                        style = FosTheme.typography.bodySmall, color = c.textSecondary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    FilterMenu(Res.string.wo_filter_priority, state.priority, Priority.entries, { it.label() }, onSelect = viewModel::filterPriority)
                    FilterMenu(Res.string.wf_filter_team, state.teams.firstOrNull { it.id == state.teamId }, state.teams, { it.name }) { viewModel.filterTeam(it?.id) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
                    MapTab.entries.forEach { tab ->
                        val selected = tab == state.tab
                        Column(Modifier.selectable(selected, role = Role.Tab) { viewModel.selectTab(tab) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                            Text(
                                stringResource(
                                    if (tab == MapTab.WorkOrders) Res.string.map_tab_work else Res.string.map_tab_teams,
                                    if (tab == MapTab.WorkOrders) state.workOrders.size else state.liveTeams.size,
                                ),
                                style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                                color = if (selected) c.textPrimary else c.textTertiary,
                            )
                            Box(Modifier.height(2.dp).width(if (selected) 40.dp else 0.dp).background(c.bgBrand))
                        }
                    }
                }
            }
            FosDivider()
            val error = state.error
            when {
                state.loading && state.snapshot.workOrders.isEmpty() -> FosSkeletonList(rows = 6, modifier = Modifier.padding(FosTheme.space.s16))
                error != null -> FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(error), Modifier.padding(FosTheme.space.s16)) {
                    FosButton(stringResource(Res.string.action_retry), { viewModel.refresh() }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
                }
                state.tab == MapTab.WorkOrders -> LazyColumn(Modifier.fillMaxSize()) {
                    items(state.workOrders, key = { it.id }) { wo ->
                        WorkRow(wo, state.teamNames[wo.teamId], now, state.selected == "wo:${wo.id}") { viewModel.focus("wo:${wo.id}") }
                        FosDivider()
                    }
                    if (state.unmapped > 0) item {
                        Text(stringResource(Res.string.map_unmapped, state.unmapped), Modifier.padding(FosTheme.space.s16), style = FosTheme.typography.caption, color = c.textTertiary)
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(state.liveTeams, key = { it.team.id }) { lt ->
                        TeamRow(lt, state.snapshot.workOrders, now, lt.members.any { state.selected == "m:${it.uid}" }) {
                            lt.members.firstOrNull()?.let { viewModel.focus("m:${it.uid}") }
                        }
                        FosDivider()
                    }
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.borderDefault))
        OpsMap(
            markers, state.selected, state.focusTick, legend,
            onSelect = viewModel::select,
            onOpen = { key -> key.removePrefix("wo:").let(onOpenWorkOrder) },
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun WorkRow(wo: MapWorkOrder, team: String?, now: Instant, selected: Boolean, onClick: () -> Unit) {
    val c = FosTheme.colors
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(if (selected) c.bgBrandSubtle else c.bgSurface).clickable(role = Role.Button, onClick = onClick),
    ) {
        Box(Modifier.padding(vertical = FosTheme.space.s8).width(3.dp).fillMaxHeight().background(wo.priority.color()))
        Column(Modifier.weight(1f).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(wo.number, style = FosTheme.typography.monoSmall, color = c.textTertiary)
                Text(slaText(wo.slaDueAt, now), style = FosTheme.typography.monoSmall, color = slaColor(wo.slaDueAt, now))
            }
            Text(wo.title, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(wo.region, team ?: stringResource(Res.string.wo_unassigned), wo.status.label()).joinToString(" · ") +
                    if (wo.lat == null) " · " + stringResource(Res.string.map_no_location) else "",
                style = FosTheme.typography.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun TeamRow(team: LiveTeam, work: List<MapWorkOrder>, now: Instant, selected: Boolean, onClick: () -> Unit) {
    val c = FosTheme.colors
    val newest = team.members.firstOrNull()
    val job = newest?.currentWorkId?.let { id -> work.firstOrNull { it.id == id } }
    Row(
        Modifier.fillMaxWidth().background(if (selected) c.bgBrandSubtle else c.bgSurface).clickable(enabled = newest != null, role = Role.Button, onClick = onClick)
            .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically,
    ) {
        FosAvatar(team.team.name.initials(), brand = team.inField)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Text(team.team.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
            Text(
                when {
                    newest == null -> stringResource(Res.string.map_team_no_position)
                    job != null -> "${job.number} · ${job.title}"
                    else -> stringResource(Res.string.map_team_idle)
                },
                style = FosTheme.typography.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (newest != null) Text(
            seenText(now - newest.at),
            style = FosTheme.typography.caption, color = if (newest.stale) c.textTertiary else c.textSuccess,
        )
    }
}

/** Markers + popup cards built from the live snapshot (strings resolved here, HTML-escaped). */
@OptIn(ExperimentalTime::class)
@Composable
private fun mapMarkers(state: OperationsMapState, now: Instant): List<MapMarker> {
    val c = FosTheme.colors
    val openLabel = stringResource(Res.string.map_open_job)
    val unassigned = stringResource(Res.string.wo_unassigned)
    val work = state.workOrders.filter { it.lat != null && it.lng != null }.map { wo ->
        val team = state.teamNames[wo.teamId] ?: unassigned
        MapMarker(
            key = "wo:${wo.id}", kind = MapMarker.Kind.WorkOrder, lat = wo.lat!!, lng = wo.lng!!, color = wo.priority.color().hex(),
            popupHtml = "<div class=\"fos-pop-title\">${wo.number} · ${wo.title.html()}</div>" +
                "<div class=\"fos-pop-sub\">${listOfNotNull(wo.address, wo.region).joinToString(" · ").html()}</div>" +
                "<div class=\"fos-pop-meta\">${team.html()} · ${wo.status.label().html()} · SLA ${slaText(wo.slaDueAt, now).html()}</div>" +
                "<button data-open=\"wo:${wo.id}\">${openLabel.html()} →</button>",
        )
    }
    val members = state.members.map { m -> memberMarker(m, state, now, openLabel) }
    return work + members
}

@OptIn(ExperimentalTime::class)
@Composable
private fun memberMarker(m: LiveMember, state: OperationsMapState, now: Instant, openLabel: String): MapMarker {
    val c = FosTheme.colors
    val team = state.teamNames[m.teamId]
    val job = m.currentWorkId?.let { id -> state.snapshot.workOrders.firstOrNull { it.id == id } }
    val seen = seenText(now - m.at)
    val status = when {
        m.paused -> stringResource(Res.string.map_paused)
        m.stale -> stringResource(Res.string.map_stale)
        else -> stringResource(Res.string.map_live)
    }
    return MapMarker(
        key = "m:${m.uid}", kind = MapMarker.Kind.Member, lat = m.lat, lng = m.lng, color = c.bgBrand.hex(),
        label = (team ?: m.displayName).initials(), faded = m.stale,
        popupHtml = "<div class=\"fos-pop-title\">${(team ?: m.displayName).html()}</div>" +
            "<div class=\"fos-pop-sub\">${m.displayName.html()}</div>" +
            (job?.let { "<div class=\"fos-pop-job\">${it.number} · ${it.title.html()}<br><span${if (slaState(it.slaDueAt - now) == SlaState.Ok) "" else " class=\"late\""}>${it.status.label().html()} · SLA ${slaText(it.slaDueAt, now).html()}</span></div>" } ?: "") +
            "<div class=\"fos-pop-meta\">${status.html()} · ${seen.html()}</div>" +
            (job?.let { "<button data-open=\"wo:${it.id}\">${openLabel.html()} →</button>" } ?: ""),
    )
}

@Composable
private fun seenText(age: kotlin.time.Duration): String =
    if (age.inWholeMinutes < 1) stringResource(Res.string.map_just_now) else stringResource(Res.string.map_seen_ago, durationText(age))
