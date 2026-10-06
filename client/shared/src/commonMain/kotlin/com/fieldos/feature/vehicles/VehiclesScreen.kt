package com.fieldos.feature.vehicles

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import com.fieldos.core.vehicles.DueKind
import com.fieldos.core.vehicles.DueState
import com.fieldos.core.vehicles.Vehicle
import com.fieldos.core.vehicles.VehicleInput
import com.fieldos.core.vehicles.VehicleStatus
import com.fieldos.core.vehicles.VehicleType
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.assets.display
import com.fieldos.feature.assets.parseDisplayDate
import com.fieldos.feature.assets.today
import com.fieldos.feature.workforce.FilterMenu
import com.fieldos.feature.workforce.WorkforceDialog
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val ColVehicle = 280.dp
private val ColType = 160.dp
private val ColTeam = 220.dp
private val ColStatus = 140.dp

fun VehicleType.labelRes(): StringResource = when (this) {
    VehicleType.Van -> Res.string.veh_type_van
    VehicleType.LightCommercial -> Res.string.veh_type_light_commercial
    VehicleType.Pickup -> Res.string.veh_type_pickup
    VehicleType.CraneTruck -> Res.string.veh_type_crane_truck
    VehicleType.Car -> Res.string.veh_type_car
    VehicleType.Other -> Res.string.veh_type_other
}

fun VehicleStatus.labelRes(): StringResource = when (this) {
    VehicleStatus.Active -> Res.string.veh_status_active
    VehicleStatus.InService -> Res.string.veh_status_in_service
    VehicleStatus.Faulty -> Res.string.veh_status_faulty
    VehicleStatus.Inactive -> Res.string.veh_status_inactive
}

private fun DueKind.labelRes(): StringResource = when (this) {
    DueKind.Inspection -> Res.string.veh_due_inspection
    DueKind.Insurance -> Res.string.veh_due_insurance
    DueKind.Service -> Res.string.veh_due_service
}

@Composable
private fun VehicleStatusBadge(status: VehicleStatus) = FosBadge(
    stringResource(status.labelRes()),
    when (status) {
        VehicleStatus.Active -> FosBadgeTone.Success
        VehicleStatus.InService -> FosBadgeTone.Warning
        VehicleStatus.Faulty -> FosBadgeTone.Critical
        VehicleStatus.Inactive -> FosBadgeTone.Neutral
    },
)

/** "Muayene · 8 gün kaldı" and its color. */
@Composable
private fun dueHint(v: Vehicle): Pair<String, Color>? {
    val at = v.nextDueAt ?: return null
    val kind = stringResource((v.nextDueKind ?: return null).labelRes())
    val days = (at.toEpochDays() - today().toEpochDays()).toInt()
    val c = FosTheme.colors
    return when (v.due) {
        DueState.Overdue -> "$kind · ${stringResource(Res.string.asset_days_late, -days)}" to c.textDanger
        DueState.Due -> "$kind · ${if (days == 0) stringResource(Res.string.asset_due_today) else stringResource(Res.string.asset_days_left, days)}" to c.textWarning
        else -> "$kind · ${stringResource(Res.string.asset_days, days)}" to c.textTertiary
    }
}

/** Figma: Araçlar / Web · Araç listesi. */
@Composable
fun VehiclesScreen(viewModel: VehiclesViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.nav_vehicles), style = FosTheme.typography.h1, color = c.textPrimary)
                Text(
                    stringResource(Res.string.veh_summary, state.vehicles.size, state.count(VehicleTab.Due), state.count(VehicleTab.Overdue)),
                    style = FosTheme.typography.body, color = c.textSecondary,
                )
            }
            FosButton(stringResource(Res.string.veh_new), { viewModel.edit(VehiclesState.NEW) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
            VehicleTab.entries.forEach { tab ->
                val selected = state.tab == tab
                val label = when (tab) {
                    VehicleTab.All -> Res.string.veh_tab_all
                    VehicleTab.Due -> Res.string.veh_tab_due
                    VehicleTab.Overdue -> Res.string.veh_tab_overdue
                    VehicleTab.InService -> Res.string.veh_tab_in_service
                }
                Column(Modifier.width(IntrinsicSize.Max).selectable(selected, role = Role.Tab) { viewModel.selectTab(tab) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    Text(
                        stringResource(label, state.count(tab)),
                        style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                        color = if (selected) c.textPrimary else c.textTertiary,
                    )
                    Box(Modifier.height(2.dp).fillMaxWidth().background(if (selected) c.bgBrand else Color.Transparent))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosSearchField(state.query, viewModel::search, stringResource(Res.string.veh_search), Modifier.width(320.dp), shortcut = null)
            FilterMenu(Res.string.veh_filter_team, state.team, state.teams, { it.name }, onSelect = viewModel::filterTeam)
            FilterMenu(Res.string.asset_filter_status, state.status, VehicleStatus.entries, { stringResource(it.labelRes()) }, onSelect = viewModel::filterStatus)
            FilterMenu(Res.string.veh_filter_type, state.type, VehicleType.entries, { stringResource(it.labelRes()) }, onSelect = viewModel::filterType)
        }
        state.error?.takeIf { state.editing == null }?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        when {
            state.loading && state.vehicles.isEmpty() -> FosSkeletonList(modifier = Modifier.widthIn(max = 720.dp))
            state.vehicles.isEmpty() -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                FosStateBlock(FosStateType.Empty, stringResource(Res.string.veh_empty_title), stringResource(Res.string.veh_empty_body)) {
                    FosButton(stringResource(Res.string.veh_new), { viewModel.edit(VehiclesState.NEW) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
                }
            }
            else -> FosCard(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                HeaderRow()
                FosDivider()
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(state.visible, key = { it.id }) { v ->
                        VehicleRow(v) { viewModel.edit(v) }
                        FosDivider()
                    }
                }
                Text(
                    if (state.visible.isEmpty()) stringResource(Res.string.asset_no_match) else stringResource(Res.string.veh_footer, state.visible.size, state.vehicles.size),
                    Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12), style = FosTheme.typography.caption, color = c.textTertiary,
                )
            }
        }
    }
    state.editing?.let { VehicleFormDialog(it, state, viewModel) }
}

@Composable
private fun HeaderRow() {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth().background(c.bgSurfaceSubtle).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s8)) {
        listOf(Res.string.veh_col_vehicle to ColVehicle, Res.string.veh_col_type to ColType, Res.string.veh_col_team to ColTeam, Res.string.asset_col_status to ColStatus)
            .forEach { (label, w) -> Text(stringResource(label).uppercase(), Modifier.width(w), style = FosTheme.typography.overline, color = c.textTertiary) }
        Text(stringResource(Res.string.veh_col_next).uppercase(), Modifier.weight(1f), style = FosTheme.typography.overline, color = c.textTertiary)
    }
}

@Composable
private fun VehicleRow(v: Vehicle, onClick: () -> Unit) {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(ColVehicle).padding(end = FosTheme.space.s12)) {
            Text(v.plate, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1)
            val sub = listOfNotNull(v.makeModel, v.year?.toString()).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = FosTheme.typography.monoSmall, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(stringResource(v.type.labelRes()), Modifier.width(ColType), style = FosTheme.typography.body, color = c.textSecondary, maxLines = 1)
        Text(
            v.teamName ?: stringResource(Res.string.veh_unassigned), Modifier.width(ColTeam).padding(end = FosTheme.space.s12),
            style = FosTheme.typography.body, color = if (v.teamName == null) c.textTertiary else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.width(ColStatus)) { VehicleStatusBadge(v.status) }
        Column(Modifier.weight(1f)) {
            Text(v.nextDueAt?.display() ?: "—", style = FosTheme.typography.body, color = c.textPrimary)
            dueHint(v)?.let { (text, color) -> Text(text, style = FosTheme.typography.caption, color = color) }
        }
    }
}

/** Figma: Araçlar / Web · Yeni araç (also edit). */
@Composable
private fun VehicleFormDialog(vehicle: Vehicle, state: VehiclesState, vm: VehiclesViewModel) {
    val isNew = vehicle.id.isEmpty()
    var plate by remember { mutableStateOf(vehicle.plate) }
    var type by remember { mutableStateOf(vehicle.type) }
    var status by remember { mutableStateOf(vehicle.status) }
    var makeModel by remember { mutableStateOf(vehicle.makeModel.orEmpty()) }
    var year by remember { mutableStateOf(vehicle.year?.toString().orEmpty()) }
    var teamId by remember { mutableStateOf(vehicle.teamId) }
    var inspection by remember { mutableStateOf(vehicle.inspectionUntil?.display().orEmpty()) }
    var insurance by remember { mutableStateOf(vehicle.insuranceUntil?.display().orEmpty()) }
    var lastService by remember { mutableStateOf(vehicle.lastServiceAt?.display().orEmpty()) }
    var nextService by remember { mutableStateOf(vehicle.nextServiceAt?.display().orEmpty()) }
    var tried by remember { mutableStateOf(false) }
    val required = stringResource(Res.string.error_required)
    val badDate = stringResource(Res.string.asset_bad_date)
    fun dateError(text: String) = if (text.isNotBlank() && parseDisplayDate(text) == null) badDate else null
    val yearValue = year.trim().toIntOrNull()
    val yearError = if (year.isNotBlank() && (yearValue == null || yearValue !in 1950..today().year + 1)) stringResource(Res.string.veh_bad_year) else null
    WorkforceDialog(
        stringResource(if (isNew) Res.string.veh_new_title else Res.string.veh_edit_title),
        onDismiss = { vm.edit(null) },
        width = 600.dp,
        footer = {
            FosButton(stringResource(Res.string.action_close), { vm.edit(null) }, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.wf_save), {
                tried = true
                val dates = listOf(inspection, insurance, lastService, nextService)
                if (plate.isNotBlank() && yearError == null && dates.all { dateError(it) == null }) vm.save(
                    VehicleInput(
                        plate = plate.trim(), type = type, status = status,
                        makeModel = makeModel.trim().ifBlank { null }, year = yearValue, teamId = teamId,
                        inspectionUntil = parseDisplayDate(inspection), insuranceUntil = parseDisplayDate(insurance),
                        lastServiceAt = parseDisplayDate(lastService), nextServiceAt = parseDisplayDate(nextService),
                    ),
                )
            }, enabled = !state.saving)
        },
    ) {
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        FosTextField(plate, { plate = it.uppercase() }, stringResource(Res.string.veh_field_plate), Modifier.fillMaxWidth(), placeholder = "34 ABC 123", error = if (tried && plate.isBlank()) required else null)
        Pair2 {
            Labeled(stringResource(Res.string.veh_field_type)) {
                FilterMenu(Res.string.asset_status_value, type, VehicleType.entries, { stringResource(it.labelRes()) }) { it?.let { t -> type = t } }
            }
            Labeled(stringResource(Res.string.asset_field_status)) {
                FilterMenu(Res.string.asset_status_value, status, VehicleStatus.entries, { stringResource(it.labelRes()) }) { it?.let { s -> status = s } }
            }
        }
        Pair2 {
            FosTextField(makeModel, { makeModel = it }, stringResource(Res.string.veh_field_make_model), Modifier.weight(1f))
            FosTextField(year, { year = it.filter(Char::isDigit).take(4) }, stringResource(Res.string.veh_field_year), Modifier.weight(1f), error = yearError)
        }
        Labeled(stringResource(Res.string.veh_field_team)) {
            FilterMenu(
                Res.string.asset_status_value, state.teams.firstOrNull { it.id == teamId }, state.teams, { it.name },
                noneLabel = Res.string.veh_unassigned,
            ) { teamId = it?.id }
        }
        Pair2 {
            FosTextField(inspection, { inspection = it }, stringResource(Res.string.veh_field_inspection), Modifier.weight(1f), placeholder = "gg.aa.yyyy", error = dateError(inspection))
            FosTextField(insurance, { insurance = it }, stringResource(Res.string.veh_field_insurance), Modifier.weight(1f), placeholder = "gg.aa.yyyy", error = dateError(insurance))
        }
        Pair2 {
            FosTextField(lastService, { lastService = it }, stringResource(Res.string.veh_field_last_service), Modifier.weight(1f), placeholder = "gg.aa.yyyy", error = dateError(lastService))
            FosTextField(nextService, { nextService = it }, stringResource(Res.string.veh_field_next_service), Modifier.weight(1f), placeholder = "gg.aa.yyyy", error = dateError(nextService))
        }
        Text(stringResource(Res.string.veh_form_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
    }
}

@Composable
private fun RowScope.Labeled(label: String, content: @Composable () -> Unit) =
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        Text(label, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        content()
    }

@Composable
private fun Labeled(label: String, content: @Composable () -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        Text(label, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        content()
    }

@Composable
private fun Pair2(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), content = content)
