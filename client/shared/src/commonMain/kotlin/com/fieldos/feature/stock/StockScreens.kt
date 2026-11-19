package com.fieldos.feature.stock

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.stock.Decision
import com.fieldos.core.stock.MoveInput
import com.fieldos.core.stock.StockItem
import com.fieldos.core.stock.StockItemInput
import com.fieldos.core.stock.StockLine
import com.fieldos.core.stock.StockMove
import com.fieldos.core.stock.StockRequest
import com.fieldos.core.stock.Warehouse
import com.fieldos.core.stock.WarehouseInput
import com.fieldos.core.stock.lira
import com.fieldos.core.stock.qty
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workforce.FilterMenu
import com.fieldos.feature.workforce.InfoCard
import com.fieldos.feature.workforce.KeyValueRow
import com.fieldos.feature.workforce.WorkforceDialog
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

// ---- shared bits -------------------------------------------------------------------------------------

@Composable
fun StockStatusBadge(status: String) = when (status) {
    "empty" -> FosBadge(stringResource(Res.string.st_status_empty), FosBadgeTone.Critical)
    "critical" -> FosBadge(stringResource(Res.string.st_status_critical), FosBadgeTone.Critical)
    "low" -> FosBadge(stringResource(Res.string.st_status_low), FosBadgeTone.Warning)
    "ok" -> FosBadge(stringResource(Res.string.st_status_ok), FosBadgeTone.Success)
    else -> FosBadge(stringResource(Res.string.st_status_none), FosBadgeTone.Neutral, showDot = false)
}

/** Status of one warehouse level (same rule as the server). */
fun levelStatus(qty: Double, minimum: Double?): String = when {
    minimum == null || minimum <= 0 -> if (qty > 0) "none" else "empty"
    qty <= 0 -> "empty"
    qty < minimum -> "critical"
    qty < minimum * 1.25 -> "low"
    else -> "ok"
}

fun moveKindLabel(kind: String): StringResource = when (kind) {
    "receipt" -> Res.string.st_kind_receipt
    "issue" -> Res.string.st_kind_issue
    "transfer" -> Res.string.st_kind_transfer
    "count" -> Res.string.st_kind_count
    "use" -> Res.string.st_kind_use
    else -> Res.string.st_kind_return
}

private fun moveTone(kind: String) = when (kind) {
    "receipt" -> FosBadgeTone.Success
    "transfer" -> FosBadgeTone.Brand
    "count" -> FosBadgeTone.Warning
    else -> FosBadgeTone.Neutral
}

fun requestStatusLabel(s: String): StringResource = when (s) {
    "pending" -> Res.string.st_req_pending
    "approved" -> Res.string.st_req_approved
    "delivered" -> Res.string.st_req_delivered
    "rejected" -> Res.string.st_req_rejected
    else -> Res.string.st_req_cancelled
}

@OptIn(ExperimentalTime::class)
private fun time(iso: String) = runCatching { Instant.parse(iso).ddMMhhmm() }.getOrDefault(iso.take(16))

/** "12,5" or "12.5" -> 12.5; null when not a number. */
fun parseQty(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }

@Composable
private fun Tabs(state: StockState, vm: StockViewModel) {
    val c = FosTheme.colors
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
            StockTab.entries.forEach { t ->
                val selected = t == state.tab
                val label = when (t) {
                    StockTab.Stock -> stringResource(Res.string.st_tab_stock)
                    StockTab.Requests -> stringResource(Res.string.st_tab_requests, state.pending)
                    StockTab.Moves -> stringResource(Res.string.st_tab_moves)
                    StockTab.Warehouses -> stringResource(Res.string.st_tab_warehouses, state.warehouses.size)
                }
                Column(Modifier.selectable(selected, role = Role.Tab) { vm.selectTab(t) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    Text(label, style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), color = if (selected) c.textPrimary else c.textTertiary)
                    Box(Modifier.height(2.dp).width(if (selected) 40.dp else 0.dp).background(c.bgBrand))
                }
            }
        }
        FosDivider()
    }
}

// ---- main screen (Figma: Web · Depo · Stok / Talepler / Hareketler / Depolar) -----------------------

@Composable
fun StockScreen(vm: StockViewModel, onOpenItem: (String) -> Unit) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.st_title), style = FosTheme.typography.h1, color = c.textPrimary)
                if (!state.loading) Text(
                    stringResource(Res.string.st_summary, state.warehouses.size, state.items.size, state.summary.critical),
                    style = FosTheme.typography.bodySmall, color = c.textSecondary,
                )
            }
            if (state.canCount && !state.canManage) FosButton(stringResource(Res.string.st_kind_count), { vm.open(StockDialog.Move("count")) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Checklist)
            if (state.canManage) {
                if (state.tab == StockTab.Warehouses) FosButton(stringResource(Res.string.st_new_warehouse), { vm.open(StockDialog.NewWarehouse) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
                else {
                    FosButton(stringResource(Res.string.st_new_item), { vm.open(StockDialog.ItemForm(null)) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Plus)
                    FosButton(stringResource(Res.string.st_kind_transfer), { vm.open(StockDialog.Move("transfer")) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
                    FosButton(stringResource(Res.string.st_receipt), { vm.open(StockDialog.Move("receipt")) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
                }
            }
        }
        Tabs(state, vm)
        if (state.dialog == null) state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        when {
            state.loading && state.items.isEmpty() && state.warehouses.isEmpty() -> FosSkeletonList()
            state.tab == StockTab.Stock -> StockTabContent(state, vm, onOpenItem)
            state.tab == StockTab.Requests -> RequestsTab(state, vm)
            state.tab == StockTab.Moves -> MovesTab(state)
            else -> WarehousesTab(state, vm)
        }
    }
    when (val d = state.dialog) {
        is StockDialog.Move -> MoveDialog(state, d.kind, vm)
        is StockDialog.Approve -> ApproveDialog(state, d.request, vm)
        is StockDialog.ItemForm -> ItemDialog(state, d.item, vm)
        StockDialog.NewWarehouse -> WarehouseDialog(state, vm)
        null -> Unit
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.StockTabContent(state: StockState, vm: StockViewModel, onOpenItem: (String) -> Unit) {
    val c = FosTheme.colors
    FosCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            val s = state.summary
            FosKpiCell(stringResource(Res.string.st_kpi_critical), s.critical.toString(), stringResource(Res.string.st_kpi_empty, s.empty), if (s.critical > 0) FosKpiTone.Critical else FosKpiTone.Default)
            FosKpiCell(stringResource(Res.string.st_kpi_pending), s.pendingRequests.toString(), stringResource(Res.string.st_kpi_pending_hint))
            FosKpiCell(stringResource(Res.string.st_kpi_month), s.monthConsumption.lira(), stringResource(Res.string.st_kpi_month_hint))
            FosKpiCell(stringResource(Res.string.st_kpi_value), s.stockValue.lira(), stringResource(Res.string.st_kpi_value_hint, state.warehouses.size))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
        FosSearchField(state.query, vm::search, stringResource(Res.string.st_search), Modifier.width(320.dp), shortcut = null)
        FilterMenu(Res.string.st_filter_warehouse, state.warehouses.firstOrNull { it.id == state.warehouseId }, state.warehouses, { it.name }) { vm.filterWarehouse(it?.id) }
        Row(Modifier.padding(start = FosTheme.space.s8), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosToggle(state.criticalOnly, vm::toggleCritical)
            Text(stringResource(Res.string.st_critical_only), style = FosTheme.typography.bodySmall, color = c.textSecondary)
        }
    }
    FosCard(Modifier.fillMaxWidth().weight(1f)) {
        val cols = listOf(
            Res.string.st_col_item to null, Res.string.st_col_category to 120, Res.string.st_col_unit to 60, Res.string.st_col_depots to 100,
            Res.string.st_col_vehicles to 90, Res.string.st_col_total to 80, Res.string.st_col_min to 100, Res.string.st_col_status to 110,
        )
        Row(Modifier.fillMaxWidth().background(c.bgSurfaceSubtle).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s8), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            cols.forEachIndexed { i, (label, w) ->
                Text(stringResource(label), if (w == null) Modifier.weight(1f) else Modifier.width(w.dp), style = FosTheme.typography.caption, color = c.textTertiary, textAlign = if (i in 3..6) TextAlign.End else TextAlign.Start)
            }
        }
        val rows = state.visibleItems
        if (rows.isEmpty()) Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            FosStateBlock(FosStateType.Empty, stringResource(Res.string.st_empty_title), stringResource(if (state.items.isEmpty()) Res.string.st_empty_body else Res.string.st_empty_filtered))
        } else LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(rows, key = { it.id }) { it ->
                FosDivider()
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenItem(it.id) }.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12),
                    horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(it.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(it.code, style = FosTheme.typography.monoSmall, color = c.textTertiary)
                    }
                    Text(it.category.ifBlank { "—" }, Modifier.width(120.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, maxLines = 1)
                    Text(it.unit, Modifier.width(60.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary)
                    Text(state.qtyIn(it, setOf("main", "site")).qty(), Modifier.width(100.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, textAlign = TextAlign.End)
                    Text(state.qtyIn(it, setOf("vehicle")).qty(), Modifier.width(90.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, textAlign = TextAlign.End)
                    Text(it.total.qty(), Modifier.width(80.dp), style = FosTheme.typography.bodyStrong, color = if (it.status == "critical" || it.status == "empty") c.textDanger else c.textPrimary, textAlign = TextAlign.End)
                    Text(if (it.minTotal > 0) it.minTotal.qty() else "—", Modifier.width(100.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, textAlign = TextAlign.End)
                    Box(Modifier.width(110.dp)) { StockStatusBadge(it.status) }
                }
            }
        }
    }
    Text(stringResource(Res.string.st_table_hint), style = FosTheme.typography.caption, color = c.textTertiary)
}

@Composable
private fun RequestsTab(state: StockState, vm: StockViewModel) {
    val c = FosTheme.colors
    val statuses = listOf("pending", "approved", "delivered", "rejected")
    FosSegmentedControl(statuses, state.requestStatus, vm::filterRequests, { s ->
        val n = state.requests.count { it.status == s }
        if (n > 0 && s != "rejected") stringResource(Res.string.st_count_label, stringResource(requestStatusLabel(s)), n) else stringResource(requestStatusLabel(s))
    })
    val rows = state.requests.filter { it.status == state.requestStatus }
    FosCard(Modifier.fillMaxWidth()) {
        if (rows.isEmpty()) Box(Modifier.fillMaxWidth().padding(FosTheme.space.s32), contentAlignment = Alignment.Center) {
            Text(stringResource(Res.string.st_no_requests), style = FosTheme.typography.bodySmall, color = c.textTertiary)
        }
        rows.forEachIndexed { i, r ->
            if (i > 0) FosDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                Text(r.number, Modifier.width(80.dp), style = FosTheme.typography.monoSmall, color = c.textTertiary)
                Text(state.names[r.requesterUid] ?: "—", Modifier.width(160.dp), style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1)
                Text(stringResource(Res.string.st_req_to, state.warehouseNames[r.targetWh] ?: "—"), Modifier.width(180.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, maxLines = 1)
                Text(
                    r.lines.joinToString("\n") { l -> "${state.itemsById[l.itemId]?.name ?: "?"} × ${(l.approved ?: l.qty).qty()}" },
                    Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textPrimary,
                )
                Text(state.warehouseNames[r.sourceWh] ?: "—", Modifier.width(150.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, maxLines = 1)
                Text(time(r.createdAtIso), Modifier.width(90.dp), style = FosTheme.typography.caption, color = c.textTertiary)
                Box(Modifier.width(150.dp), contentAlignment = Alignment.CenterEnd) {
                    if (r.status == "pending" && state.canApprove) Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                        FosButton(stringResource(Res.string.st_reject), { vm.decide(r, Decision(approve = false)) }, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, enabled = !state.busy)
                        FosButton(stringResource(Res.string.st_review), { vm.open(StockDialog.Approve(r)) }, size = FosButtonSize.Small)
                    } else if (r.status == "approved" && state.canApprove) {
                        FosButton(stringResource(Res.string.st_deliver), { vm.deliver(r) }, size = FosButtonSize.Small, enabled = !state.busy)
                    } else FosBadge(stringResource(requestStatusLabel(r.status)), if (r.status == "delivered") FosBadgeTone.Success else FosBadgeTone.Neutral)
                }
            }
        }
    }
    Text(stringResource(Res.string.st_requests_hint), style = FosTheme.typography.caption, color = c.textTertiary)
}

@Composable
private fun MovesTab(state: StockState) {
    val c = FosTheme.colors
    FosCard(Modifier.fillMaxWidth()) {
        if (state.moves.isEmpty()) Box(Modifier.fillMaxWidth().padding(FosTheme.space.s32), contentAlignment = Alignment.Center) {
            Text(stringResource(Res.string.st_no_moves), style = FosTheme.typography.bodySmall, color = c.textTertiary)
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            state.moves.forEachIndexed { i, m ->
                if (i > 0) FosDivider()
                MoveRow(m, state.itemsById[m.itemId]?.name, state, Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s8))
            }
        }
    }
}

@Composable
private fun MoveRow(m: StockMove, itemName: String?, state: StockState, modifier: Modifier = Modifier) {
    val c = FosTheme.colors
    val wh = state.warehouseNames
    val where = when {
        m.fromWh != null && m.toWh != null -> "${wh[m.fromWh] ?: "?"} → ${wh[m.toWh] ?: "?"}"
        else -> wh[m.toWh ?: m.fromWh] ?: "—"
    }
    val out = m.toWh == null
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        Text(time(m.atIso), Modifier.width(90.dp), style = FosTheme.typography.monoSmall, color = c.textTertiary)
        Box(Modifier.width(90.dp)) { FosBadge(stringResource(moveKindLabel(m.kind)), moveTone(m.kind), showDot = false) }
        Column(Modifier.weight(1f)) {
            Text(listOfNotNull(itemName, m.docNo, m.note.takeIf { it.isNotBlank() }).joinToString(" · ").ifEmpty { "—" }, style = FosTheme.typography.bodySmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$where · ${state.names[m.byUid] ?: "—"}", style = FosTheme.typography.caption, color = c.textTertiary, maxLines = 1)
        }
        Text((if (out) "−" else "") + m.qty.qty(), Modifier.width(60.dp), style = FosTheme.typography.bodyStrong, color = if (out) c.textDanger else c.textSuccess, textAlign = TextAlign.End)
    }
}

@Composable
private fun WarehousesTab(state: StockState, vm: StockViewModel) {
    val c = FosTheme.colors
    if (state.warehouses.isEmpty()) FosCard(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().padding(FosTheme.space.s32), contentAlignment = Alignment.Center) {
            FosStateBlock(FosStateType.Empty, stringResource(Res.string.st_no_warehouses), stringResource(Res.string.st_no_warehouses_body))
        }
    }
    FlowRow(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16), maxItemsInEachRow = 2) {
        state.warehouses.forEach { w ->
            FosCard(Modifier.weight(1f)) {
                Column(Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).background(c.bgBrandSubtle, RoundedCornerShape(FosTheme.radius.md)), contentAlignment = Alignment.Center) {
                            FosIcon(if (w.kind == "vehicle") FosIcons.Truck else FosIcons.Box, c.iconBrand, size = 20.dp)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(w.name, style = FosTheme.typography.title, color = c.textPrimary)
                            Text(
                                listOfNotNull(w.location.takeIf { it.isNotBlank() }, stringResource(kindLabel(w.kind))).joinToString(" · "),
                                style = FosTheme.typography.bodySmall, color = c.textSecondary,
                            )
                        }
                        if (w.critical > 0) FosBadge(stringResource(Res.string.st_critical_count, w.critical), FosBadgeTone.Critical)
                        else FosBadge(stringResource(Res.string.st_stock_ok), FosBadgeTone.Success)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
                        listOf(
                            stringResource(Res.string.st_manager) to (state.names[w.managerUid] ?: "—"),
                            stringResource(Res.string.st_item_kinds) to w.items.toString(),
                            stringResource(Res.string.st_kpi_value) to w.value.lira(),
                        ).forEach { (k, v) ->
                            Column(Modifier.weight(1f)) {
                                Text(k, style = FosTheme.typography.caption, color = c.textTertiary)
                                Text(v, style = FosTheme.typography.body, color = c.textPrimary)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                        FosButton(stringResource(Res.string.st_see_stock), { vm.filterWarehouse(w.id); vm.selectTab(StockTab.Stock) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                        if (state.canCount) FosButton(stringResource(Res.string.st_start_count), { vm.filterWarehouse(w.id); vm.open(StockDialog.Move("count")) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Checklist)
                    }
                }
            }
        }
    }
    Text(stringResource(Res.string.st_vehicle_hint), style = FosTheme.typography.caption, color = c.textTertiary)
}

fun kindLabel(kind: String): StringResource = when (kind) {
    "main" -> Res.string.st_wh_main
    "site" -> Res.string.st_wh_site
    else -> Res.string.st_wh_vehicle
}

// ---- dialogs -----------------------------------------------------------------------------------------

private class LineDraft(val itemId: String, qty: String, price: String) {
    var qty by mutableStateOf(qty)
    var price by mutableStateOf(price)
}

@Composable
private fun QtyField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "") =
    FosTextField(value, { v -> onChange(v.filter { it.isDigit() || it == ',' || it == '.' }.take(10)) }, "", modifier, placeholder = placeholder)

/** Figma: Dialog · Stok hareketi — receipt, transfer or stock-take count. */
@Composable
private fun MoveDialog(state: StockState, initialKind: String, vm: StockViewModel) {
    val kinds = buildList { if (state.canManage) { add("receipt"); add("transfer"); add("issue") }; if (state.canCount) add("count") }
    var kind by remember { mutableStateOf(initialKind.takeIf { it in kinds } ?: kinds.first()) }
    var from by remember { mutableStateOf(state.warehouses.firstOrNull { it.id == state.warehouseId } ?: state.warehouses.firstOrNull { it.kind == "main" } ?: state.warehouses.firstOrNull()) }
    var to by remember { mutableStateOf<Warehouse?>(null) }
    var doc by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf<LineDraft>() }
    var adding by remember { mutableStateOf<StockItem?>(null) }
    val valid = from != null && lines.isNotEmpty() && lines.all { parseQty(it.qty) != null && (kind == "count" || (parseQty(it.qty) ?: 0.0) > 0) } &&
        (kind != "transfer" || (to != null && to?.id != from?.id))
    val total = lines.sumOf { (parseQty(it.qty) ?: 0.0) * (parseQty(it.price) ?: 0.0) }
    WorkforceDialog(stringResource(Res.string.st_move_title), { vm.open(null) }, width = 680.dp, footer = {
        FosButton(stringResource(Res.string.wf_cancel), { vm.open(null) }, style = FosButtonStyle.Secondary)
        FosButton(stringResource(Res.string.st_save_move), {
            vm.record(
                MoveInput(
                    kind, from!!.id, to?.id.takeIf { kind == "transfer" }, doc.trim().ifEmpty { null }, note.trim(),
                    lines.map { StockLine(it.itemId, parseQty(it.qty) ?: 0.0, parseQty(it.price).takeIf { kind == "receipt" }) },
                ),
            )
        }, icon = FosIcons.Check, enabled = valid && !state.busy)
    }) {
        if (kinds.size > 1) FosSegmentedControl(kinds, kind, { kind = it }, { stringResource(moveKindLabel(it)) })
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.Bottom) {
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(if (kind == "transfer") Res.string.st_from else Res.string.st_warehouse), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
                FilterMenu(Res.string.st_value, from, state.warehouses, { it.name }, allowNone = false) { if (it != null) from = it }
            }
            if (kind == "transfer") Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.st_to), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
                FilterMenu(Res.string.st_value, to, state.warehouses.filter { it.id != from?.id }, { it.name }, noneLabel = Res.string.st_choose) { to = it }
            }
            if (kind == "receipt") FosTextField(doc, { doc = it.take(40) }, stringResource(Res.string.st_doc_no), Modifier.weight(1f), placeholder = stringResource(Res.string.st_doc_hint))
        }
        Column(Modifier.fillMaxWidth().background(FosTheme.colors.bgSurface, RoundedCornerShape(FosTheme.radius.md))) {
            Row(Modifier.fillMaxWidth().background(FosTheme.colors.bgSurfaceSubtle).padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Text(stringResource(Res.string.st_col_item), Modifier.weight(1f), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
                Text(stringResource(if (kind == "count") Res.string.st_counted else Res.string.st_qty), Modifier.width(100.dp), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
                if (kind == "receipt") Text(stringResource(Res.string.st_unit_price), Modifier.width(110.dp), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
                Box(Modifier.width(32.dp))
            }
            lines.forEach { ln ->
                val it = state.itemsById[ln.itemId]
                FosDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s4), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${it?.name} · ${it?.code}", style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary, maxLines = 1)
                        val have = from?.let { w -> it?.levels?.get(w.id) } ?: 0.0
                        Text(stringResource(Res.string.st_in_warehouse, have.qty(), it?.unit.orEmpty()), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
                    }
                    QtyField(ln.qty, { ln.qty = it }, Modifier.width(100.dp))
                    if (kind == "receipt") QtyField(ln.price, { ln.price = it }, Modifier.width(110.dp), placeholder = "₺")
                    FosIconButton(FosIcons.Close, stringResource(Res.string.action_close), { lines.remove(ln) }, style = FosButtonStyle.Ghost)
                }
            }
        }
        val choices = state.items.filter { i -> lines.none { it.itemId == i.id } }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FilterMenu(Res.string.st_add_item, adding, choices, { "${it.name} · ${it.code}" }, noneLabel = Res.string.st_choose) { i ->
                if (i != null) lines.add(LineDraft(i.id, "", i.unitPrice?.qty().orEmpty()))
                adding = null
            }
        }
        if (kind == "receipt" && total > 0) Text(stringResource(Res.string.st_total, total.lira()), style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
        FosTextField(note, { note = it.take(200) }, stringResource(Res.string.st_note), Modifier.fillMaxWidth())
        Box(Modifier.fillMaxWidth().background(FosTheme.colors.bgBrandSubtle, RoundedCornerShape(FosTheme.radius.md)).padding(FosTheme.space.s12)) {
            Text(stringResource(Res.string.st_move_info), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
}

/** Figma: Dialog · Talebi onayla. */
@Composable
private fun ApproveDialog(state: StockState, r: StockRequest, vm: StockViewModel) {
    val give = remember { r.lines.associate { it.itemId to mutableStateOf(it.qty.qty()) } }
    var note by remember { mutableStateOf("") }
    val parsed = r.lines.map { l -> l.itemId to parseQty(give.getValue(l.itemId).value) }
    val valid = parsed.all { (id, q) -> q != null && q <= (r.lines.first { it.itemId == id }.qty) } && parsed.any { (it.second ?: 0.0) > 0 }
    val src = r.sourceWh
    fun decision(deliver: Boolean) = Decision(true, deliver, note.trim(), parsed.map { (id, q) -> StockLine(id, q ?: 0.0) })
    WorkforceDialog(stringResource(Res.string.st_request_title, r.number), { vm.open(null) }, width = 640.dp, footer = {
        FosButton(stringResource(Res.string.st_reject), { vm.decide(r, Decision(false, note = note.trim())) }, style = FosButtonStyle.Danger, enabled = !state.busy)
        FosButton(stringResource(Res.string.st_approve_only), { vm.decide(r, decision(false)) }, style = FosButtonStyle.Secondary, enabled = valid && !state.busy)
        FosButton(stringResource(Res.string.st_approve_deliver), { vm.decide(r, decision(true)) }, icon = FosIcons.Check, enabled = valid && !state.busy)
    }) {
        Text(
            listOfNotNull(state.names[r.requesterUid], stringResource(Res.string.st_req_to, state.warehouseNames[r.targetWh] ?: "—"), time(r.createdAtIso)).joinToString(" · "),
            style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary,
        )
        KeyValueRow(stringResource(Res.string.st_from), state.warehouseNames[src] ?: "—")
        if (r.note.isNotBlank()) Text("“${r.note}”", style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        Column {
            Row(Modifier.fillMaxWidth().background(FosTheme.colors.bgSurfaceSubtle).padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                listOf(Res.string.st_col_item to null, Res.string.st_requested to 80, Res.string.st_in_depot to 80, Res.string.st_to_give to 110).forEach { (l, w) ->
                    Text(stringResource(l), if (w == null) Modifier.weight(1f) else Modifier.width(w.dp), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
                }
            }
            r.lines.forEach { l ->
                val it = state.itemsById[l.itemId]
                val have = it?.levels?.get(src) ?: 0.0
                FosDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s4), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                    Text(it?.name ?: "?", Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
                    Text(l.qty.qty(), Modifier.width(80.dp), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
                    Text(have.qty(), Modifier.width(80.dp), style = FosTheme.typography.bodySmall, color = if (have < l.qty) FosTheme.colors.textDanger else FosTheme.colors.textPrimary)
                    QtyField(give.getValue(l.itemId).value, { v -> give.getValue(l.itemId).value = v }, Modifier.width(110.dp))
                }
            }
        }
        FosTextField(note, { note = it.take(200) }, stringResource(Res.string.st_note_to_requester), Modifier.fillMaxWidth())
        Box(Modifier.fillMaxWidth().background(FosTheme.colors.bgBrandSubtle, RoundedCornerShape(FosTheme.radius.md)).padding(FosTheme.space.s12)) {
            Text(stringResource(Res.string.st_approve_info), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
}

private val Units = listOf("adet", "m", "kg", "lt", "rulo", "paket", "kutu", "set")

@Composable
private fun ItemDialog(state: StockState, item: StockItem?, vm: StockViewModel) {
    var code by remember { mutableStateOf(item?.code.orEmpty()) }
    var name by remember { mutableStateOf(item?.name.orEmpty()) }
    var category by remember { mutableStateOf(item?.category.orEmpty()) }
    var unit by remember { mutableStateOf(item?.unit ?: "adet") }
    var price by remember { mutableStateOf(item?.unitPrice?.qty().orEmpty()) }
    val mins = remember { state.warehouses.associate { w -> w.id to mutableStateOf(item?.minLevels?.get(w.id)?.qty().orEmpty()) } }
    val valid = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,29}$").matches(code.trim()) && name.isNotBlank() &&
        (price.isBlank() || parseQty(price) != null) && mins.values.all { it.value.isBlank() || parseQty(it.value) != null }
    WorkforceDialog(stringResource(if (item == null) Res.string.st_new_item else Res.string.st_edit_item), { vm.open(null) }, width = 640.dp, footer = {
        FosButton(stringResource(Res.string.wf_cancel), { vm.open(null) }, style = FosButtonStyle.Secondary)
        FosButton(stringResource(Res.string.wf_save), {
            vm.saveItem(
                item,
                StockItemInput(
                    code.trim(), name.trim(), category.trim(), unit, parseQty(price).takeIf { price.isNotBlank() },
                    mins.mapNotNull { (id, v) -> parseQty(v.value)?.takeIf { it > 0 }?.let { id to it } }.toMap(), item?.active ?: true,
                ),
            )
        }, enabled = valid && !state.busy)
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            FosTextField(code, { code = it.uppercase().take(30) }, stringResource(Res.string.st_code), Modifier.weight(1f), placeholder = "KSC-016")
            FosTextField(name, { name = it.take(80) }, stringResource(Res.string.st_name), Modifier.weight(2f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.Bottom) {
            FosTextField(category, { category = it.take(40) }, stringResource(Res.string.st_col_category), Modifier.weight(1f))
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.st_col_unit), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
                FilterMenu(Res.string.st_value, unit, Units, { it }, allowNone = false) { if (it != null) unit = it }
            }
            FosTextField(price, { price = it.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(12) }, stringResource(Res.string.st_unit_price_optional), Modifier.weight(1f), placeholder = "₺")
        }
        Text(stringResource(Res.string.st_min_levels).uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
        state.warehouses.forEach { w ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                Text(w.name, Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
                QtyField(mins.getValue(w.id).value, { v -> mins.getValue(w.id).value = v }, Modifier.width(110.dp), placeholder = "—")
            }
        }
        Text(stringResource(Res.string.st_min_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
}

@Composable
private fun WarehouseDialog(state: StockState, vm: StockViewModel) {
    var name by remember { mutableStateOf("") }
    var site by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf("") }
    var manager by remember { mutableStateOf<Pair<String, String>?>(null) }
    WorkforceDialog(stringResource(Res.string.st_new_warehouse), { vm.open(null) }, width = 520.dp, footer = {
        FosButton(stringResource(Res.string.wf_cancel), { vm.open(null) }, style = FosButtonStyle.Secondary)
        FosButton(stringResource(Res.string.wf_save), { vm.createWarehouse(WarehouseInput(name.trim(), if (site) "site" else "main", manager?.first, location.trim())) }, enabled = name.isNotBlank() && !state.busy)
    }) {
        FosTextField(name, { name = it.take(60) }, stringResource(Res.string.st_name), Modifier.fillMaxWidth())
        FosSegmentedControl(listOf(false, true), site, { site = it }, { stringResource(if (it) Res.string.st_wh_site else Res.string.st_wh_main) })
        FosTextField(location, { location = it.take(120) }, stringResource(Res.string.st_location), Modifier.fillMaxWidth())
        Text(stringResource(Res.string.st_manager), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        FilterMenu(Res.string.st_value, manager, state.names.toList().sortedBy { it.second }, { it.second }, noneLabel = Res.string.st_choose) { manager = it }
        Text(stringResource(Res.string.st_manager_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        Text(stringResource(Res.string.st_vehicle_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
}

// ---- item detail (Figma: Web · Depo · Malzeme detayı) ------------------------------------------------

@Composable
fun StockItemScreen(vm: StockViewModel, itemId: String, onBack: () -> Unit) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val api = org.koin.compose.koinInject<com.fieldos.core.stock.StockApi>()
    var detail by remember { mutableStateOf<com.fieldos.core.stock.ItemDetail?>(null) }
    androidx.compose.runtime.LaunchedEffect(itemId, state.items) { detail = runCatching { api.item(itemId) }.getOrNull() }
    val c = FosTheme.colors
    val d = detail
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        com.fieldos.feature.workforce.Breadcrumb(stringResource(Res.string.st_title), d?.item?.name.orEmpty(), onBack)
        if (d == null) { FosSkeletonList(); return@Column }
        val it = d.item
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(it.name, style = FosTheme.typography.h1, color = c.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    StockStatusBadge(it.status)
                    Text(listOfNotNull(it.code, it.category.takeIf { c -> c.isNotBlank() }, it.unit, it.unitPrice?.let { p -> stringResource(Res.string.st_price_value, p.lira()) }).joinToString(" · "), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                }
            }
            if (state.canManage) {
                FosButton(stringResource(Res.string.pc_edit), { vm.open(StockDialog.ItemForm(state.itemsById[it.id] ?: it)) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Settings)
                FosButton(stringResource(Res.string.st_kind_transfer), { vm.open(StockDialog.Move("transfer")) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
                FosButton(stringResource(Res.string.st_receipt), { vm.open(StockDialog.Move("receipt")) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                InfoCard(stringResource(Res.string.st_by_warehouse), gap = 0.dp) {
                    state.warehouses.filter { w -> (it.levels[w.id] ?: 0.0) != 0.0 || it.minLevels.containsKey(w.id) }.forEach { w ->
                        val q = it.levels[w.id] ?: 0.0
                        val st = levelStatus(q, it.minLevels[w.id])
                        Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s8), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                            Text(w.name, Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textPrimary)
                            Text(q.qty(), Modifier.width(80.dp), style = FosTheme.typography.bodyStrong, color = if (st == "critical" || st == "empty") c.textDanger else c.textPrimary)
                            Text(it.minLevels[w.id]?.qty() ?: "—", Modifier.width(80.dp), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                            Box(Modifier.width(100.dp)) { StockStatusBadge(st) }
                        }
                        FosDivider()
                    }
                }
                InfoCard(stringResource(Res.string.st_tab_moves), gap = 0.dp) {
                    if (d.moves.isEmpty()) Text(stringResource(Res.string.st_no_moves), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                    d.moves.forEach { m -> MoveRow(m, null, state, Modifier.padding(vertical = FosTheme.space.s8)) }
                }
            }
            Column(Modifier.width(360.dp), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                InfoCard(stringResource(Res.string.st_overview)) {
                    KeyValueRow(stringResource(Res.string.st_col_total), "${it.total.qty()} ${it.unit}")
                    KeyValueRow(stringResource(Res.string.st_col_min), if (it.minTotal > 0) "${it.minTotal.qty()} ${it.unit}" else "—")
                    KeyValueRow(stringResource(Res.string.st_kpi_value), ((it.unitPrice ?: 0.0) * it.total).lira())
                    val used = d.moves.filter { m -> m.kind == "use" }.sumOf { m -> m.qty } - d.moves.filter { m -> m.kind == "return" }.sumOf { m -> m.qty }
                    KeyValueRow(stringResource(Res.string.st_used_recent), "${used.qty()} ${it.unit}")
                }
                val pend = state.requests.filter { r -> r.status == "pending" && r.lines.any { l -> l.itemId == it.id } }
                if (pend.isNotEmpty()) InfoCard(stringResource(Res.string.st_pending_requests)) {
                    pend.forEach { r ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                            Text(r.number, style = FosTheme.typography.monoSmall, color = c.textTertiary)
                            Text(state.names[r.requesterUid] ?: "—", Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textPrimary)
                            Text(r.lines.first { l -> l.itemId == it.id }.qty.qty() + " " + it.unit, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                        }
                    }
                }
            }
        }
    }
    when (val dlg = state.dialog) {
        is StockDialog.Move -> MoveDialog(state, dlg.kind, vm)
        is StockDialog.ItemForm -> ItemDialog(state, dlg.item, vm)
        else -> Unit
    }
}
