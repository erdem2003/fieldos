package com.fieldos.feature.stock

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fieldos.core.session.SessionManager
import com.fieldos.core.session.SessionState
import com.fieldos.core.stock.MaterialLine
import com.fieldos.core.stock.MaterialsInput
import com.fieldos.core.stock.RequestInput
import com.fieldos.core.stock.StockApi
import com.fieldos.core.stock.StockItem
import com.fieldos.core.stock.StockLine
import com.fieldos.core.stock.StockRequest
import com.fieldos.core.stock.Warehouse
import com.fieldos.core.stock.lira
import com.fieldos.core.stock.qty
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workforce.FilterMenu
import com.fieldos.feature.workforce.InfoCard
import com.fieldos.feature.workforce.WorkforceDialog
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@Composable
private fun can(permission: String): Boolean =
    (koinInject<SessionManager>().session.value as? SessionState.Ready)?.me?.can(permission) == true

/** − qty + (Figma: Mobile · İşi tamamla · Malzemeler). */
@Composable
fun QtyStepper(value: Double, onChange: (Double) -> Unit, max: Double? = null) {
    val c = FosTheme.colors
    Row(Modifier.border(1.dp, c.borderStrong, RoundedCornerShape(8.dp)), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clickable(role = Role.Button, enabled = value > 0) { onChange((value - 1).coerceAtLeast(0.0)) }, contentAlignment = Alignment.Center) {
            Text("−", style = FosTheme.typography.title, color = c.textBrand)
        }
        Text(value.qty(), Modifier.width(40.dp), style = FosTheme.typography.bodyStrong, color = c.textPrimary, textAlign = TextAlign.Center)
        Box(Modifier.size(36.dp).clickable(role = Role.Button, enabled = max == null || value + 1 <= max) { onChange(value + 1) }, contentAlignment = Alignment.Center) {
            Text("+", style = FosTheme.typography.title, color = c.textBrand)
        }
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) =
    FosCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8), content = content) }

/** Figma: Mobile · İşi tamamla · Malzemeler — what was used, out of the team's vehicle. */
@Composable
fun UsedMaterialsCard(workOrderId: String) {
    if (!can("stock.use")) return
    val api = koinInject<StockApi>()
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<StockItem>>(emptyList()) }
    var van by remember { mutableStateOf<Warehouse?>(null) }
    var saved by remember { mutableStateOf<List<MaterialLine>>(emptyList()) }
    val draft = remember { mutableStateMapOf<String, Double>() }
    var adding by remember { mutableStateOf<StockItem?>(null) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(workOrderId) {
        runCatching {
            items = api.items()
            van = api.warehouses().firstOrNull { it.kind == "vehicle" }
            saved = api.materials(workOrderId)
        }
    }
    val c = FosTheme.colors
    Card {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.st_used_materials), Modifier.weight(1f), style = FosTheme.typography.title, color = c.textPrimary)
            van?.let { Text(it.name, style = FosTheme.typography.caption, color = c.textTertiary) }
        }
        saved.forEach { m ->
            Row(Modifier.fillMaxWidth()) {
                Text(m.name, Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textPrimary)
                Text("${m.qty.qty()} ${m.unit}", style = FosTheme.typography.bodyStrong, color = c.textPrimary)
            }
        }
        draft.keys.toList().forEach { id ->
            val it = items.firstOrNull { x -> x.id == id } ?: return@forEach
            val have = van?.let { w -> it.levels[w.id] } ?: 0.0
            Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Column(Modifier.weight(1f)) {
                    Text(it.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                    Text(
                        if (have > 0) stringResource(Res.string.st_in_van, have.qty(), it.unit) else stringResource(Res.string.st_van_empty),
                        style = FosTheme.typography.caption, color = if (have >= (draft[id] ?: 0.0)) c.textTertiary else c.textDanger,
                    )
                }
                QtyStepper(draft[id] ?: 0.0, { v -> if (v <= 0) draft.remove(id) else draft[id] = v })
            }
        }
        val choices = items.filter { (van?.let { w -> it.levels[w.id] } ?: 0.0) > 0 && it.id !in draft }
        if (choices.isNotEmpty()) FilterMenu(Res.string.st_add_item, adding, choices, { it.name }, noneLabel = Res.string.st_choose) { i -> if (i != null) draft[i.id] = 1.0; adding = null }
        else if (draft.isEmpty() && saved.isEmpty()) Text(stringResource(Res.string.st_van_nothing), style = FosTheme.typography.caption, color = c.textTertiary)
        error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        if (draft.isNotEmpty()) FosButton(stringResource(Res.string.st_save_materials), {
            busy = true
            scope.launch {
                try {
                    saved = api.use(workOrderId, MaterialsInput(null, draft.map { (id, q) -> StockLine(id, q) }))
                    draft.clear()
                    error = null
                    items = api.items()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.stockMessage()
                } finally {
                    busy = false
                }
            }
        }, Modifier.fillMaxWidth(), style = FosButtonStyle.Secondary, icon = FosIcons.Check, enabled = !busy)
        Text(stringResource(Res.string.st_used_hint), style = FosTheme.typography.caption, color = c.textTertiary)
    }
}

/** Figma: İş emri detayı · Kullanılan malzemeler (web). Approvers can correct the amounts. */
@Composable
fun WorkOrderMaterialsCard(workOrderId: String) {
    if (!can("stock.view") && !can("workorders.approve")) return
    val api = koinInject<StockApi>()
    val scope = rememberCoroutineScope()
    var lines by remember { mutableStateOf<List<MaterialLine>?>(null) }
    var editing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    LaunchedEffect(workOrderId) { lines = runCatching { api.materials(workOrderId) }.getOrDefault(emptyList()) }
    val ls = lines ?: return
    if (ls.isEmpty()) return
    val canFix = can("stock.approve") || can("workorders.approve")
    val c = FosTheme.colors
    InfoCard(stringResource(Res.string.st_used_materials)) {
        ls.forEach { m ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Text(m.name, Modifier.weight(1f), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                Text("${m.qty.qty()} ${m.unit}", Modifier.width(80.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, textAlign = TextAlign.End)
                Text(m.unitPrice?.lira() ?: "—", Modifier.width(80.dp), style = FosTheme.typography.bodySmall, color = c.textSecondary, textAlign = TextAlign.End)
                Text(((m.unitPrice ?: 0.0) * m.qty).lira(), Modifier.width(90.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, textAlign = TextAlign.End)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f))
            Text(stringResource(Res.string.st_total, ls.sumOf { (it.unitPrice ?: 0.0) * it.qty }.lira()), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
        }
        if (canFix) FosButton(stringResource(Res.string.st_correct), { editing = true }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Settings)
        error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
    if (editing) {
        val q = remember { mutableStateMapOf<String, Double>().apply { ls.forEach { put(it.itemId, it.qty) } } }
        WorkforceDialog(stringResource(Res.string.st_correct), { editing = false }, width = 520.dp, footer = {
            FosButton(stringResource(Res.string.wf_cancel), { editing = false }, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.wf_save), {
                scope.launch {
                    runCatching { api.correct(workOrderId, MaterialsInput(null, q.map { (id, v) -> StockLine(id, v) })) }
                        .onSuccess { lines = it; editing = false; error = null }
                        .onFailure { e -> error = e.stockMessage(); editing = false }
                }
            })
        }) {
            ls.forEach { m ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.name, Modifier.weight(1f), style = FosTheme.typography.body, color = c.textPrimary)
                    QtyStepper(q[m.itemId] ?: 0.0, { v -> q[m.itemId] = v })
                }
            }
            Text(stringResource(Res.string.st_correct_hint), style = FosTheme.typography.caption, color = c.textTertiary)
        }
    }
}

// ---- mobile: vehicle stock and material request -----------------------------------------------------

/** Figma: Mobile · Aracımdaki stok (+ Taleplerim) and Mobile · Malzeme talebi. */
@Composable
fun VehicleStockScreen(onBack: () -> Unit) {
    val api = koinInject<StockApi>()
    var items by remember { mutableStateOf<List<StockItem>>(emptyList()) }
    var whs by remember { mutableStateOf<List<Warehouse>>(emptyList()) }
    var requests by remember { mutableStateOf<List<StockRequest>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var requesting by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) {
        runCatching {
            items = api.items(); whs = api.warehouses(); requests = api.requests()
        }
        loading = false
    }
    val van = whs.firstOrNull { it.kind == "vehicle" }
    if (requesting) {
        MaterialRequestScreen(items, whs, van, onBack = { requesting = false }) { requesting = false; reload++ }
        return
    }
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Row(Modifier.fillMaxWidth().padding(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Text(van?.let { stringResource(Res.string.st_my_van_title, it.name) } ?: stringResource(Res.string.st_my_van), style = FosTheme.typography.title, color = c.textPrimary)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            if (loading) FosSkeletonList()
            else if (van == null) FosBanner(stringResource(Res.string.st_no_van), FosBannerTone.Info)
            else {
                val mine = items.filter { (it.levels[van.id] ?: 0.0) != 0.0 || it.minLevels.containsKey(van.id) }
                val crit = mine.count { levelStatus(it.levels[van.id] ?: 0.0, it.minLevels[van.id]) in setOf("critical", "empty") }
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    if (crit > 0) FosBadge(stringResource(Res.string.st_critical_count, crit), FosBadgeTone.Critical)
                    Text(stringResource(Res.string.st_van_kinds, mine.size), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                }
                Card {
                    if (mine.isEmpty()) Text(stringResource(Res.string.st_van_nothing), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                    mine.forEachIndexed { i, it ->
                        if (i > 0) FosDivider()
                        val q = it.levels[van.id] ?: 0.0
                        val st = levelStatus(q, it.minLevels[van.id])
                        Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(it.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                                it.minLevels[van.id]?.let { m -> Text(stringResource(Res.string.st_min_value, m.qty()), style = FosTheme.typography.caption, color = c.textTertiary) }
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                                Text("${q.qty()} ${it.unit}", style = FosTheme.typography.bodyStrong, color = if (st == "critical" || st == "empty") c.textDanger else c.textPrimary)
                                StockStatusBadge(st)
                            }
                        }
                    }
                }
            }
            if (requests.isNotEmpty()) Card {
                Text(stringResource(Res.string.st_my_requests), style = FosTheme.typography.title, color = c.textPrimary)
                requests.take(5).forEach { r ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${r.number} · " + r.lines.joinToString { l -> "${items.firstOrNull { it.id == l.itemId }?.name ?: "?"} × ${(l.approved ?: l.qty).qty()}" }, style = FosTheme.typography.bodySmall, color = c.textPrimary)
                            Text(whs.firstOrNull { it.id == r.sourceWh }?.name.orEmpty(), style = FosTheme.typography.caption, color = c.textTertiary)
                        }
                        FosBadge(stringResource(requestStatusLabel(r.status)), when (r.status) { "pending" -> FosBadgeTone.Warning; "delivered" -> FosBadgeTone.Success; "rejected" -> FosBadgeTone.Critical; else -> FosBadgeTone.Neutral })
                    }
                }
            }
        }
        if (van != null && can("stock.request")) Column(Modifier.fillMaxWidth().background(c.bgSurface).navigationBarsPadding().padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            FosButton(stringResource(Res.string.st_request_material), { requesting = true }, Modifier.fillMaxWidth(), icon = FosIcons.Plus)
            Text(stringResource(Res.string.st_request_hint), style = FosTheme.typography.caption, color = c.textTertiary)
        }
    }
}

@Composable
private fun MaterialRequestScreen(items: List<StockItem>, whs: List<Warehouse>, van: Warehouse?, onBack: () -> Unit, onSent: () -> Unit) {
    val api = koinInject<StockApi>()
    val scope = rememberCoroutineScope()
    val depots = whs.filter { it.kind != "vehicle" }
    var source by remember { mutableStateOf(depots.firstOrNull()) }
    val draft = remember { mutableStateMapOf<String, Double>() }
    var adding by remember { mutableStateOf<StockItem?>(null) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Row(Modifier.fillMaxWidth().padding(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Text(stringResource(Res.string.st_request_material), style = FosTheme.typography.title, color = c.textPrimary)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            van?.let { Text(stringResource(Res.string.st_req_to, it.name), style = FosTheme.typography.bodySmall, color = c.textSecondary) }
            Text(stringResource(Res.string.st_from), style = FosTheme.typography.bodySmall, color = c.textSecondary)
            FilterMenu(Res.string.st_value, source, depots, { it.name }, allowNone = false) { if (it != null) source = it }
            Card {
                Text(stringResource(Res.string.st_col_item), style = FosTheme.typography.title, color = c.textPrimary)
                draft.keys.toList().forEach { id ->
                    val it = items.firstOrNull { x -> x.id == id } ?: return@forEach
                    val have = source?.let { s -> it.levels[s.id] } ?: 0.0
                    Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                        Column(Modifier.weight(1f)) {
                            Text(it.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                            Text(stringResource(Res.string.st_in_warehouse_named, source?.name.orEmpty(), have.qty(), it.unit), style = FosTheme.typography.caption, color = c.textTertiary)
                        }
                        QtyStepper(draft[id] ?: 0.0, { v -> if (v <= 0) draft.remove(id) else draft[id] = v })
                    }
                }
                FilterMenu(Res.string.st_add_item, adding, items.filter { it.id !in draft }, { it.name }, noneLabel = Res.string.st_choose) { i -> if (i != null) draft[i.id] = 1.0; adding = null }
            }
            FosTextField(note, { note = it.take(200) }, stringResource(Res.string.st_note), Modifier.fillMaxWidth())
            error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        }
        Column(Modifier.fillMaxWidth().background(c.bgSurface).navigationBarsPadding().padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            FosButton(stringResource(Res.string.st_send_request), {
                val src = source ?: return@FosButton
                busy = true
                scope.launch {
                    runCatching { api.createRequest(RequestInput(src.id, van?.id, null, note.trim(), draft.map { (id, q) -> StockLine(id, q) })) }
                        .onSuccess { onSent() }
                        .onFailure { e -> error = e.stockMessage() }
                    busy = false
                }
            }, Modifier.fillMaxWidth(), icon = FosIcons.Send, enabled = !busy && source != null && draft.isNotEmpty())
            Text(stringResource(Res.string.st_request_sent_hint), style = FosTheme.typography.caption, color = c.textTertiary)
        }
    }
}

// ---- reports: consumption (Figma: Raporlar · Malzeme tüketimi) --------------------------------------

private val Groups = listOf("item", "team", "work_order")

@Composable
fun ConsumptionCard() {
    if (!can("stock.view")) return
    val api = koinInject<StockApi>()
    val scope = rememberCoroutineScope()
    var group by remember { mutableStateOf("item") }
    var rows by remember { mutableStateOf<List<com.fieldos.core.stock.ConsumptionRow>?>(null) }
    LaunchedEffect(group) { rows = runCatching { api.consumption(null, group) }.getOrNull() }
    val rs = rows ?: return
    val c = FosTheme.colors
    InfoCard(stringResource(Res.string.st_consumption_title)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosSegmentedControl(Groups, group, { group = it }, { g ->
                stringResource(when (g) { "item" -> Res.string.st_group_item; "team" -> Res.string.st_group_team; else -> Res.string.st_group_wo })
            })
            Box(Modifier.weight(1f))
            if (com.fieldos.core.files.canDownloadFiles) FosButton(stringResource(Res.string.st_csv), {
                scope.launch { runCatching { api.consumptionCsv(null, group) }.onSuccess { b -> com.fieldos.core.files.downloadBytes("malzeme-tuketimi.csv", b, "text/csv") } }
            }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Doc)
        }
        if (rs.isEmpty()) Text(stringResource(Res.string.st_no_consumption), style = FosTheme.typography.bodySmall, color = c.textTertiary)
        rs.forEach { r ->
            FosDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s8), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Text(r.label, Modifier.weight(1f), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                if (group == "item") Text("${r.qty.qty()} ${r.unit}", Modifier.width(100.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, textAlign = TextAlign.End)
                Text(stringResource(Res.string.st_wo_count, r.workOrders), Modifier.width(90.dp), style = FosTheme.typography.bodySmall, color = c.textSecondary, textAlign = TextAlign.End)
                if (group == "item") Text(r.topTeam ?: "—", Modifier.width(160.dp), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                Text(r.value.lira(), Modifier.width(100.dp), style = FosTheme.typography.bodySmall, color = c.textPrimary, textAlign = TextAlign.End)
                val change = if (r.previousValue > 0) ((r.value - r.previousValue) / r.previousValue * 100).let { kotlin.math.round(it).toInt() } else null
                Text(change?.let { (if (it > 0) "+" else if (it < 0) "−" else "") + kotlin.math.abs(it) + "%" } ?: "—", Modifier.width(70.dp), style = FosTheme.typography.bodySmall, color = c.textSecondary, textAlign = TextAlign.End)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f))
            Text(stringResource(Res.string.st_total, rs.sumOf { it.value }.lira()), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
        }
    }
}
