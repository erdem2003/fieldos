package com.fieldos.feature.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import com.fieldos.core.notifications.OpenRequests
import com.fieldos.core.notifications.OpenTarget
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.dashboard.Dashboard
import com.fieldos.core.dashboard.DashboardPeriod
import com.fieldos.core.dashboard.PendingItem
import com.fieldos.core.dashboard.PendingKind
import com.fieldos.core.dashboard.TeamCard
import com.fieldos.core.dashboard.TeamState
import com.fieldos.core.model.Priority
import com.fieldos.core.workorders.DisplayTimeZone
import com.fieldos.core.workorders.hhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.durationText
import com.fieldos.feature.workorders.rememberNow
import com.fieldos.feature.workorders.slaText
import fieldos.shared.generated.resources.*
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

internal val Weekdays = listOf(
    Res.string.wf_day_mon, Res.string.wf_day_tue, Res.string.wf_day_wed, Res.string.wf_day_thu,
    Res.string.wf_day_fri, Res.string.wf_day_sat, Res.string.wf_day_sun,
)
internal val Months = listOf(
    Res.string.month_1, Res.string.month_2, Res.string.month_3, Res.string.month_4, Res.string.month_5, Res.string.month_6,
    Res.string.month_7, Res.string.month_8, Res.string.month_9, Res.string.month_10, Res.string.month_11, Res.string.month_12,
)

/** Figma: Dashboard · Harita · Mesajlar / Web · Dashboard. */
@OptIn(ExperimentalTime::class)
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onOpenWorkOrder: (String) -> Unit,
    onOpenTeam: (String) -> Unit,
    onAllTeams: () -> Unit,
    onAllPending: () -> Unit,
    onAssets: () -> Unit = {},
    onMessages: () -> Unit = {},
    onVehicles: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    val data = state.data
    if (data == null) {
        Box(Modifier.fillMaxSize().padding(FosTheme.space.s32), contentAlignment = Alignment.Center) {
            if (state.loading) FosSkeletonList(modifier = Modifier.widthIn(max = 720.dp))
            else FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(state.error ?: Res.string.error_unknown)) {
                FosButton(stringResource(Res.string.action_retry), { viewModel.refresh() }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
            }
        }
        return
    }
    val c = FosTheme.colors
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24),
        verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Text(dateLine(now), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                Text(summarySentence(data, now), Modifier.widthIn(max = 760.dp), style = FosTheme.typography.h2, color = c.textPrimary)
            }
            FosSegmentedControl(DashboardPeriod.entries, state.period, viewModel::selectPeriod, { periodLabel(it) })
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        FosCard(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                FosKpiCell(stringResource(Res.string.dash_kpi_open), data.open.toString(), stringResource(Res.string.dash_kpi_open_delta))
                KpiDivider()
                FosKpiCell(
                    stringResource(Res.string.dash_kpi_sla), data.slaRisk.toString(), stringResource(Res.string.dash_kpi_sla_delta, data.slaRiskCritical),
                    if (data.slaRisk > 0) FosKpiTone.Critical else FosKpiTone.Default,
                )
                KpiDivider()
                FosKpiCell(stringResource(completedLabel(state.period)), data.completed.toString(), stringResource(Res.string.dash_kpi_done_delta))
                KpiDivider()
                FosKpiCell(
                    stringResource(Res.string.dash_kpi_response),
                    data.avgResponseMinutes?.let { durationText(it.minutes) } ?: "—",
                    stringResource(Res.string.dash_kpi_response_delta),
                )
                KpiDivider()
                FosKpiCell(
                    stringResource(Res.string.dash_kpi_field), "${data.teamsInField} / ${data.teamsTotal}",
                    stringResource(Res.string.dash_kpi_field_delta, data.teamsAvailable), FosKpiTone.Success,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.dash_teams), Modifier.weight(1f), style = FosTheme.typography.title, color = c.textPrimary)
                    FosButton(stringResource(Res.string.dash_all_teams), onAllTeams, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
                }
                if (data.teams.isEmpty()) FosStateBlock(FosStateType.Empty, stringResource(Res.string.wf_teams_empty_title), stringResource(Res.string.wf_teams_empty_body))
                data.teams.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                        row.forEach { card ->
                            TeamCardView(card, state.names, state.phones, Modifier.weight(1f).fillMaxHeight(), { onOpenTeam(card.team.id) }) {
                                OpenRequests.open(OpenTarget.Conversation("team-${card.team.id}"))
                                onMessages()
                            }
                        }
                        repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
            Column(Modifier.width(400.dp), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.dash_pending), style = FosTheme.typography.title, color = c.textPrimary)
                    if (data.pending.isNotEmpty()) FosCountBadge(data.pending.size)
                    Spacer(Modifier.weight(1f))
                    FosButton(stringResource(Res.string.dash_all_pending), onAllPending, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
                }
                FosCard(Modifier.fillMaxWidth()) {
                    if (data.pending.isEmpty()) Text(stringResource(Res.string.dash_pending_empty), Modifier.padding(FosTheme.space.s20), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                    data.pending.forEachIndexed { i, item ->
                        if (i > 0) FosDivider()
                        PendingRow(item, now, state.busyItem == item.workOrder.id, { viewModel.assignSuggested(item) }, { onOpenWorkOrder(item.workOrder.id) })
                    }
                }
                if (data.upkeep.any) UpkeepCard(data.upkeep, onAssets, onVehicles)
            }
        }
    }
}

/** Figma: Dashboard / Bakım ve belgeler; shown only when something is due or overdue. */
@Composable
private fun UpkeepCard(u: com.fieldos.core.dashboard.Upkeep, onAssets: () -> Unit, onVehicles: () -> Unit) {
    val c = FosTheme.colors
    Text(stringResource(Res.string.dash_upkeep), Modifier.padding(top = FosTheme.space.s8), style = FosTheme.typography.title, color = c.textPrimary)
    FosCard(Modifier.fillMaxWidth()) {
        val rows = listOfNotNull(
            Triple(Res.string.dash_upkeep_assets, Res.string.dash_upkeep_assets_late to Res.string.dash_upkeep_assets_due, Triple(u.assetsOverdue, u.assetsDue, Res.string.nav_assets to onAssets))
                .takeIf { u.assetsOverdue + u.assetsDue > 0 },
            Triple(Res.string.dash_upkeep_vehicles, Res.string.dash_upkeep_vehicles_late to Res.string.dash_upkeep_vehicles_due, Triple(u.vehiclesOverdue, u.vehiclesDue, Res.string.nav_vehicles to onVehicles))
                .takeIf { u.vehiclesOverdue + u.vehiclesDue > 0 },
        )
        rows.forEachIndexed { i, (title, texts, counts) ->
            if (i > 0) FosDivider()
            val (late, due, link) = counts
            Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(title), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (late > 0) Text(stringResource(texts.first, late), style = FosTheme.typography.caption, color = c.textDanger)
                        if (late > 0 && due > 0) Text("·", style = FosTheme.typography.caption, color = c.textTertiary)
                        if (due > 0) Text(stringResource(texts.second, due), style = FosTheme.typography.caption, color = c.textSecondary)
                    }
                }
                FosButton(stringResource(link.first), link.second, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
            }
        }
    }
}

@Composable
private fun KpiDivider() = Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = FosTheme.space.s16).background(FosTheme.colors.borderDefault))

@OptIn(ExperimentalTime::class)
@Composable
private fun dateLine(now: Instant): String {
    val t = now.toLocalDateTime(DisplayTimeZone)
    return "${stringResource(Weekdays[t.dayOfWeek.ordinal])}, ${t.day} ${stringResource(Months[t.month.ordinal])} ${t.year} · ${now.hhmm()}"
}

/** "Günaydın Selin. Sahada 3 ekip var, bugün 2 iş tamamlandı — 4 konu kararını bekliyor." with colored numbers. */
@OptIn(ExperimentalTime::class)
@Composable
private fun summarySentence(d: Dashboard, now: Instant): AnnotatedString {
    val hour = now.toLocalDateTime(DisplayTimeZone).hour
    val greeting = stringResource(
        when (hour) { in 5..11 -> Res.string.dash_greeting_morning; in 12..17 -> Res.string.dash_greeting_day; else -> Res.string.dash_greeting_evening },
    )
    val name = d.userName.split(' ').firstOrNull().orEmpty()
    val template = stringResource(Res.string.dash_sentence)
    val values = listOf(d.teamsInField, d.completedToday, d.pending.size)
    val brand = SpanStyle(color = FosTheme.colors.textBrand)
    val danger = SpanStyle(color = FosTheme.colors.textDanger)
    return buildAnnotatedString {
        append(if (name.isEmpty()) "$greeting. " else "$greeting $name. ")
        var last = 0
        Regex("%(\\d)\\\$d").findAll(template).forEach { m ->
            append(template.substring(last, m.range.first))
            val index = m.groupValues[1].toInt() - 1
            withStyle(if (index == 2 && values[2] > 0) danger else brand) { append(values[index].toString()) }
            last = m.range.last + 1
        }
        append(template.substring(last))
    }
}

@Composable
private fun periodLabel(p: DashboardPeriod) = stringResource(
    when (p) { DashboardPeriod.Today -> Res.string.dash_period_today; DashboardPeriod.Week -> Res.string.dash_period_7; DashboardPeriod.Month -> Res.string.dash_period_30 },
)

private fun completedLabel(p: DashboardPeriod): StringResource = when (p) {
    DashboardPeriod.Today -> Res.string.dash_kpi_done_today
    DashboardPeriod.Week -> Res.string.dash_kpi_done_7
    DashboardPeriod.Month -> Res.string.dash_kpi_done_30
}

private fun String.initials(): String = split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }

@Composable
private fun TeamState.badge() = when (this) {
    TeamState.Available -> FosBadge(stringResource(Res.string.dash_state_available), FosBadgeTone.Neutral)
    TeamState.Assigned -> FosBadge(stringResource(Res.string.dash_state_assigned), FosBadgeTone.Neutral)
    TeamState.OnTheWay -> FosBadge(stringResource(Res.string.dash_state_on_the_way), FosBadgeTone.Brand)
    TeamState.InProgress -> FosBadge(stringResource(Res.string.dash_state_in_progress), FosBadgeTone.Success)
    TeamState.Blocked -> FosBadge(stringResource(Res.string.dash_state_blocked), FosBadgeTone.Critical)
}

@Composable
private fun TeamCardView(
    card: TeamCard,
    names: Map<String, String>,
    phones: Map<String, String>,
    modifier: Modifier,
    onClick: () -> Unit,
    onMessage: () -> Unit,
) {
    val c = FosTheme.colors
    val uriHandler = LocalUriHandler.current
    // The leader answers for the team; without a leader number, the first member who has one.
    val phone = (listOfNotNull(card.team.leaderUid) + card.team.memberUids).firstNotNullOfOrNull { phones[it] }
    val blocked = card.state == TeamState.Blocked
    FosCard(modifier.clickable(role = Role.Button, onClick = onClick), borderColor = if (blocked) c.borderDanger else c.borderDefault) {
        Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                FosAvatarStack(card.team.memberUids.take(3).map { (names[it] ?: "?").initials() }, Modifier.weight(1f), size = FosAvatarSize.Small)
                if (card.team.memberUids.isEmpty()) FosBadge(stringResource(Res.string.dash_state_no_members), FosBadgeTone.Neutral)
                else card.state.badge()
            }
            Text(card.team.name, style = FosTheme.typography.title, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val current = card.current
            Text(
                current?.let { "${it.number} · ${it.title}" } ?: stringResource(Res.string.dash_no_current),
                style = FosTheme.typography.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    val total = card.plannedToday.coerceAtLeast(1)
                    repeat(total.coerceAtMost(8)) { i ->
                        val filled = i < card.doneToday * total.coerceAtMost(8) / total
                        Box(Modifier.weight(1f).height(4.dp).background(if (blocked) c.priorityCritical else if (filled) c.bgBrand else c.trackDefault, RoundedCornerShape(2.dp)))
                    }
                }
                Text("${card.doneToday} / ${card.plannedToday}", style = FosTheme.typography.monoSmall, color = c.textSecondary)
            }
            Row(Modifier.fillMaxWidth().padding(top = FosTheme.space.s4), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                FosButton(
                    stringResource(Res.string.dash_call), { phone?.let { uriHandler.openUri("tel:" + it.filter { ch -> ch.isDigit() || ch == '+' }) } },
                    Modifier.weight(1f), style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Phone, enabled = phone != null,
                )
                FosButton(stringResource(Res.string.dash_message), onMessage, Modifier.weight(1f), style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Message)
            }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun PendingRow(item: PendingItem, now: Instant, busy: Boolean, onAssign: () -> Unit, onOpen: () -> Unit) {
    val c = FosTheme.colors
    val wo = item.workOrder
    val accent = when {
        item.kind in setOf(PendingKind.Unassigned, PendingKind.Rejected) && wo.priority == Priority.CRITICAL -> c.priorityCritical
        item.kind == PendingKind.Blocked -> c.priorityHigh
        else -> c.bgBrand
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
        Column(Modifier.weight(1f).padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Text(
                when (item.kind) {
                    PendingKind.Unassigned -> wo.title
                    PendingKind.Rejected -> stringResource(Res.string.dash_pending_rejected_title, wo.title)
                    PendingKind.Blocked -> stringResource(Res.string.dash_pending_blocked_title, wo.title)
                    PendingKind.Review -> stringResource(Res.string.dash_pending_review_title, wo.number)
                },
                style = FosTheme.typography.bodyStrong, color = c.textPrimary,
            )
            val sla = slaText(wo.slaDueAt, now)
            Text(
                when (item.kind) {
                    PendingKind.Unassigned -> item.suggestedTeam?.let { stringResource(Res.string.dash_pending_unassigned, wo.number, sla, it.name) }
                        ?: stringResource(Res.string.dash_pending_unassigned_no_team, wo.number, sla)
                    PendingKind.Rejected -> stringResource(Res.string.dash_pending_blocked, wo.number, item.reason ?: "—")
                    PendingKind.Blocked -> stringResource(Res.string.dash_pending_blocked, wo.number, item.reason ?: "—")
                    PendingKind.Review -> item.reason?.let { stringResource(Res.string.dash_pending_review_note, wo.title, it) } ?: wo.title
                },
                style = FosTheme.typography.bodySmall, color = c.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                when (item.kind) {
                    PendingKind.Unassigned, PendingKind.Rejected -> {
                        item.suggestedTeam?.let {
                            FosButton(stringResource(Res.string.dash_assign_team, it.name), onAssign, size = FosButtonSize.Small, enabled = !busy)
                        }
                        FosButton(stringResource(Res.string.dash_other_teams), onOpen, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                    }
                    PendingKind.Blocked -> FosButton(stringResource(Res.string.dash_open_work), onOpen, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
                    PendingKind.Review -> FosButton(stringResource(Res.string.dash_review), onOpen, size = FosButtonSize.Small, icon = FosIcons.Check)
                }
            }
        }
    }
}
