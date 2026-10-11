package com.fieldos.feature.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.location.SharingReason
import com.fieldos.core.offline.OfflineTasks
import com.fieldos.core.workforce.Presence
import com.fieldos.core.workorders.DisplayTimeZone
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.hhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.dashboard.Months
import com.fieldos.feature.dashboard.Weekdays
import com.fieldos.feature.workorders.OfflineBanner
import com.fieldos.feature.workorders.icon
import com.fieldos.feature.workorders.label
import com.fieldos.feature.workorders.mapsUrl
import com.fieldos.feature.workorders.rememberNow
import com.fieldos.feature.workorders.slaColor
import com.fieldos.feature.workorders.slaText
import fieldos.shared.generated.resources.*
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlinx.datetime.daysUntil
import org.koin.compose.koinInject
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Figma: Mobile · Bugün. [sharing] is the location policy reason (strip state) for the shift card. */
@OptIn(ExperimentalTime::class)
@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    sharing: SharingReason?,
    actions: @Composable () -> Unit,
    onOpen: (String) -> Unit,
    onAllTasks: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now by rememberNow()
    val c = FosTheme.colors
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxSize().background(c.bgCanvas).verticalScroll(rememberScrollState()).padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val t = now.toLocalDateTime(DisplayTimeZone)
                Text("${stringResource(Weekdays[t.dayOfWeek.ordinal])}, ${t.day} ${stringResource(Months[t.month.ordinal])}", style = FosTheme.typography.bodySmall, color = c.textTertiary)
                Text(stringResource(Res.string.tab_today), style = FosTheme.typography.h2, color = c.textPrimary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) { actions() }
        }
        OfflineBanner()
        // Shown once the member record arrives (it is not kept offline).
        if (state.presence != null) ShiftCard(state, sharing)
        state.error?.takeIf { state.next == null }?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        when {
            state.loading -> FosSkeletonList(rows = 3)
            state.next == null -> FosStateBlock(FosStateType.Empty, stringResource(Res.string.today_empty_title), stringResource(Res.string.today_empty_body))
            else -> {
                val next = state.next!!
                Text(stringResource(Res.string.today_next).uppercase(), style = FosTheme.typography.overline, color = c.textTertiary)
                FosCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                            FosPriority(next.priority)
                            Text(next.number, Modifier.weight(1f), style = FosTheme.typography.monoSmall, color = c.textTertiary)
                            Text(slaText(next.slaDueAt, now), style = FosTheme.typography.caption, color = slaColor(next.slaDueAt, now))
                        }
                        Text(next.title, style = FosTheme.typography.h3, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
                            FosIcon(FosIcons.Pin, c.iconMuted, size = 14.dp)
                            Text(listOfNotNull(next.location.address, next.location.region).joinToString(" · "), style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FosDivider()
                        Row(Modifier.fillMaxWidth().padding(top = FosTheme.space.s4), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                            val action = state.primary
                            if (action != null) FosButton(
                                stringResource(action.label()), { viewModel.advance(onOpen) { uriHandler.openUri(mapsUrl(it)) } },
                                Modifier.weight(1f), icon = action.icon(), enabled = !state.busy,
                            )
                            FosButton(stringResource(Res.string.today_detail), { onOpen(next.id) }, style = FosButtonStyle.Secondary)
                        }
                    }
                }
                if (state.others.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(Res.string.today_list, state.others.size + 1).uppercase(), Modifier.weight(1f), style = FosTheme.typography.overline, color = c.textTertiary)
                        Text(stringResource(Res.string.today_all), Modifier.clickable(role = Role.Button, onClick = onAllTasks), style = FosTheme.typography.bodySmall, color = c.textBrand)
                    }
                    FosCard(Modifier.fillMaxWidth()) {
                        state.others.forEachIndexed { i, wo ->
                            if (i > 0) FosDivider()
                            TaskRow(wo) { onOpen(wo.id) }
                        }
                    }
                }
            }
        }
        state.vehicle?.let { TeamVehicleCard(it) }
        SyncLine()
    }
}

@Composable
private fun ShiftCard(state: TodayState, sharing: SharingReason?) {
    val c = FosTheme.colors
    val onShift = state.presence == Presence.InField || state.presence == Presence.Available
    val (dot, label) = when (state.presence) {
        Presence.OnLeave -> c.textTertiary to stringResource(Res.string.today_on_leave)
        Presence.Sick -> c.textTertiary to stringResource(Res.string.today_sick)
        Presence.OffShift -> c.textTertiary to stringResource(Res.string.today_off_shift)
        null -> c.textTertiary to stringResource(Res.string.today_shift_unknown)
        else -> c.statusSuccess to (state.shift?.let { stringResource(Res.string.today_on_shift_hours, it.start, it.end) } ?: stringResource(Res.string.today_on_shift))
    }
    FosCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Spacer(Modifier.size(FosTheme.space.s8))
            Text(label, Modifier.weight(1f), style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1)
            val share = when (sharing) {
                SharingReason.Sharing -> Res.string.today_sharing_on
                SharingReason.Paused -> Res.string.today_sharing_paused
                SharingReason.NoActiveWork -> if (onShift) Res.string.today_sharing_idle else null
                else -> null
            }
            share?.let { Text(stringResource(it), style = FosTheme.typography.caption, color = c.textTertiary) }
        }
    }
}

/** Figma: Mobile · Bugün · Ekip aracı — dates within 30 days (or past) are highlighted. */
@OptIn(ExperimentalTime::class)
@Composable
private fun TeamVehicleCard(v: com.fieldos.core.vehicles.Vehicle) {
    val c = FosTheme.colors
    val today = Clock.System.now().toLocalDateTime(DisplayTimeZone).date
    Text(stringResource(Res.string.today_vehicle).uppercase(), style = FosTheme.typography.overline, color = c.textTertiary)
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Text(v.plate, style = FosTheme.typography.mono, color = c.textPrimary)
                v.makeModel?.let { Text(it, style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            listOfNotNull(
                v.inspectionUntil?.let { Res.string.today_vehicle_inspection to it },
                v.insuranceUntil?.let { Res.string.today_vehicle_insurance to it },
                v.nextServiceAt?.let { Res.string.today_vehicle_service to it },
            ).forEach { (label, date) ->
                val days = today.daysUntil(date)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(label), Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                    val text = date.dmy()
                    when {
                        days < 0 -> FosBadge(stringResource(Res.string.today_vehicle_overdue, text), FosBadgeTone.Critical, showDot = false)
                        days <= 30 -> FosBadge(stringResource(Res.string.today_vehicle_due, days, text), FosBadgeTone.Warning, showDot = false)
                        else -> Text(text, style = FosTheme.typography.bodySmall, color = c.textPrimary)
                    }
                }
            }
        }
    }
}

private fun kotlinx.datetime.LocalDate.dmy() =
    "${day.toString().padStart(2, '0')}.${month.ordinal.plus(1).toString().padStart(2, '0')}.$year"

@OptIn(ExperimentalTime::class)
@Composable
private fun TaskRow(wo: WorkOrder, onClick: () -> Unit) {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Text(wo.number, style = FosTheme.typography.monoSmall, color = c.textTertiary)
                FosPriority(wo.priority)
            }
            Text(wo.title, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(wo.location.region, wo.slaDueAt.hhmm(), wo.status.label()).joinToString(" · "),
                style = FosTheme.typography.caption, color = c.textTertiary,
            )
        }
        FosIcon(FosIcons.ChevronRight, c.iconMuted, size = 16.dp)
    }
}

/** "Son senkron 09:38 · Çevrimiçi" */
@OptIn(ExperimentalTime::class)
@Composable
private fun SyncLine() {
    val offline = koinInject<OfflineTasks>()
    val s by offline.status.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    val at = s.lastOnlineEpochMs?.let { Instant.fromEpochMilliseconds(it).hhmm() } ?: "—"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        FosIcon(FosIcons.Sync, c.iconMuted, size = 14.dp)
        Spacer(Modifier.size(FosTheme.space.s4))
        Text(
            stringResource(Res.string.today_synced, at) + " · " + stringResource(if (s.offline) Res.string.today_offline else Res.string.today_online),
            style = FosTheme.typography.caption, color = c.textTertiary,
        )
    }
}
