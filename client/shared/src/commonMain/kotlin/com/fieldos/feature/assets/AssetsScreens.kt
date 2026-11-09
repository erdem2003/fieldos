package com.fieldos.feature.assets

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.assets.Asset
import com.fieldos.core.assets.AssetInput
import com.fieldos.core.assets.AssetStatus
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workforce.FilterMenu
import com.fieldos.feature.workforce.WorkforceDialog
import com.fieldos.core.workorders.ddMMhhmm
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime

private val ColName = 300.dp
private val ColCategory = 150.dp
private val ColRegion = 140.dp
private val ColStatus = 140.dp
private val ColNext = 200.dp

/** Figma: Ekipman / Web · Ekipman listesi. */
@Composable
fun AssetsScreen(viewModel: AssetsViewModel, onOpen: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.nav_assets), style = FosTheme.typography.h1, color = c.textPrimary)
                Text(
                    stringResource(Res.string.asset_summary, state.assets.size, state.count(AssetTab.Due), state.count(AssetTab.Overdue)),
                    style = FosTheme.typography.body, color = c.textSecondary,
                )
            }
            FosButton(stringResource(Res.string.asset_categories), { viewModel.editCategories(true) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
            if (canPrintLabels) FosButton(
                stringResource(Res.string.asset_print_labels), { printAssetLabels(state.visible.map { it.name to it.code }) },
                style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = state.visible.isNotEmpty(),
            )
            FosButton(stringResource(Res.string.asset_new), { viewModel.edit(AssetsState.NEW) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
            AssetTab.entries.forEach { tab ->
                val selected = state.tab == tab
                val label = when (tab) {
                    AssetTab.All -> Res.string.asset_tab_all
                    AssetTab.Due -> Res.string.asset_tab_due
                    AssetTab.Overdue -> Res.string.asset_tab_overdue
                    AssetTab.Faulty -> Res.string.asset_tab_faulty
                }
                Column(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).selectable(selected, role = Role.Tab) { viewModel.selectTab(tab) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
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
            FosSearchField(state.query, viewModel::search, stringResource(Res.string.asset_search), Modifier.width(320.dp), shortcut = null)
            FilterMenu(Res.string.asset_filter_category, state.category, state.categories.ifEmpty { state.assets.map { it.category }.distinct().sorted() }, { it }, onSelect = viewModel::filterCategory)
            FilterMenu(Res.string.asset_filter_status, state.status, AssetStatus.entries, { stringResource(it.labelRes()) }, onSelect = viewModel::filterStatus)
            FilterMenu(Res.string.asset_filter_region, state.region, state.regions, { it }, onSelect = viewModel::filterRegion)
        }
        state.error?.takeIf { state.editing == null && !state.editingCategories }?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        when {
            state.loading && state.assets.isEmpty() -> FosSkeletonList(modifier = Modifier.widthIn(max = 720.dp))
            state.assets.isEmpty() -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                FosStateBlock(FosStateType.Empty, stringResource(Res.string.asset_empty_title), stringResource(Res.string.asset_empty_body)) {
                    FosButton(stringResource(Res.string.asset_new), { viewModel.edit(AssetsState.NEW) }, size = FosButtonSize.Small, icon = FosIcons.Plus)
                }
            }
            else -> FosCard(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                HeaderRow()
                FosDivider()
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(state.visible, key = { it.id }) { a ->
                        AssetRow(a) { onOpen(a.id) }
                        FosDivider()
                    }
                }
                Text(
                    if (state.visible.isEmpty()) stringResource(Res.string.asset_no_match) else stringResource(Res.string.asset_footer, state.visible.size, state.assets.size),
                    Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12), style = FosTheme.typography.caption, color = c.textTertiary,
                )
            }
        }
    }
    state.editing?.let { AssetFormDialog(it, state, viewModel) }
    if (state.editingCategories) CategoriesDialog(state, viewModel)
}

@Composable
private fun HeaderRow() {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth().background(c.bgSurfaceSubtle).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s8)) {
        listOf(Res.string.asset_col_asset to ColName, Res.string.asset_col_category to ColCategory, Res.string.asset_col_region to ColRegion, Res.string.asset_col_status to ColStatus, Res.string.asset_col_next to ColNext)
            .forEach { (label, w) -> Text(stringResource(label).uppercase(), Modifier.width(w), style = FosTheme.typography.overline, color = c.textTertiary) }
        Text(stringResource(Res.string.asset_col_open).uppercase(), Modifier.weight(1f), style = FosTheme.typography.overline, color = c.textTertiary)
    }
}

@Composable
private fun AssetRow(a: Asset, onClick: () -> Unit) {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(ColName).padding(end = FosTheme.space.s12)) {
            Text(a.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(a.serial ?: a.code, style = FosTheme.typography.monoSmall, color = c.textTertiary, maxLines = 1)
        }
        Text(a.category, Modifier.width(ColCategory), style = FosTheme.typography.body, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(a.region ?: "—", Modifier.width(ColRegion), style = FosTheme.typography.body, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.width(ColStatus)) { AssetStatusBadge(a.status) }
        Column(Modifier.width(ColNext)) {
            Text(a.nextMaintenanceAt?.display() ?: "—", style = FosTheme.typography.body, color = c.textPrimary)
            maintenanceHint(a)?.let { (text, color) -> Text(text, style = FosTheme.typography.caption, color = color) }
        }
        Text(a.openWorkOrders.toString(), Modifier.weight(1f), style = FosTheme.typography.monoSmall, color = if (a.openWorkOrders > 0) c.textPrimary else c.textTertiary)
    }
}

/** Figma: Ekipman / Web · Yeni ekipman (also edit). */
@Composable
fun AssetFormDialog(asset: Asset, state: AssetsState, vm: AssetsViewModel, onSaved: (Asset) -> Unit = {}) {
    val isNew = asset.id.isEmpty()
    var name by remember { mutableStateOf(asset.name) }
    var category by remember { mutableStateOf(asset.category) }
    var status by remember { mutableStateOf(asset.status) }
    var serial by remember { mutableStateOf(asset.serial.orEmpty()) }
    var model by remember { mutableStateOf(asset.model.orEmpty()) }
    var address by remember { mutableStateOf(asset.address) }
    var region by remember { mutableStateOf(asset.region.orEmpty()) }
    var installed by remember { mutableStateOf(asset.installedAt?.display().orEmpty()) }
    var warranty by remember { mutableStateOf(asset.warrantyUntil?.display().orEmpty()) }
    var interval by remember { mutableStateOf(asset.maintenanceIntervalMonths?.toString().orEmpty()) }
    var next by remember { mutableStateOf(asset.nextMaintenanceAt?.display().orEmpty()) }
    var tried by remember { mutableStateOf(false) }
    val required = stringResource(Res.string.error_required)
    val badDate = stringResource(Res.string.asset_bad_date)
    fun dateError(text: String) = if (text.isNotBlank() && parseDisplayDate(text) == null) badDate else null
    val intervalValue = interval.trim().toIntOrNull()
    val intervalError = if (interval.isNotBlank() && (intervalValue == null || intervalValue !in 1..120)) stringResource(Res.string.asset_bad_interval) else null
    WorkforceDialog(
        stringResource(if (isNew) Res.string.asset_new_title else Res.string.asset_edit_title),
        onDismiss = { vm.edit(null) },
        width = 600.dp,
        footer = {
            FosButton(stringResource(Res.string.action_close), { vm.edit(null) }, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.wf_save), {
                tried = true
                val ok = name.isNotBlank() && category.isNotBlank() && intervalError == null &&
                    listOf(installed, warranty, next).all { dateError(it) == null }
                if (ok) vm.save(
                    AssetInput(
                        name = name.trim(), category = category.trim(), status = status,
                        serial = serial.trim().ifBlank { null }, model = model.trim().ifBlank { null },
                        address = address.trim(), region = region.trim().ifBlank { null },
                        installedAt = parseDisplayDate(installed), warrantyUntil = parseDisplayDate(warranty),
                        maintenanceIntervalMonths = intervalValue, nextMaintenanceAt = parseDisplayDate(next),
                    ),
                    onSaved,
                )
            }, enabled = !state.saving)
        },
    ) {
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        FosTextField(name, { name = it }, stringResource(Res.string.asset_field_name), Modifier.fillMaxWidth(), error = if (tried && name.isBlank()) required else null)
        Pair2 {
            Column(Modifier.weight(1f)) {
                FosTextField(category, { category = it }, stringResource(Res.string.asset_field_category), Modifier.fillMaxWidth(), error = if (tried && category.isBlank()) required else null)
                if (state.categories.isNotEmpty() && category.isBlank()) Text(state.categories.joinToString(" · "), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.asset_field_status), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
                FilterMenu(Res.string.asset_status_value, status, AssetStatus.entries, { stringResource(it.labelRes()) }) { it?.let { s -> status = s } }
            }
        }
        Pair2 {
            FosTextField(serial, { serial = it }, stringResource(Res.string.asset_field_serial), Modifier.weight(1f))
            FosTextField(model, { model = it }, stringResource(Res.string.asset_field_model), Modifier.weight(1f))
        }
        Pair2 {
            FosTextField(address, { address = it }, stringResource(Res.string.wiz_field_address), Modifier.weight(2f))
            FosTextField(region, { region = it }, stringResource(Res.string.wiz_field_region), Modifier.weight(1f))
        }
        Pair2 {
            FosTextField(installed, { installed = it }, stringResource(Res.string.asset_field_installed), Modifier.weight(1f), placeholder = "gg.aa.yyyy", error = dateError(installed))
            FosTextField(warranty, { warranty = it }, stringResource(Res.string.asset_field_warranty), Modifier.weight(1f), placeholder = "gg.aa.yyyy", error = dateError(warranty))
        }
        Pair2 {
            FosTextField(interval, { interval = it.filter(Char::isDigit) }, stringResource(Res.string.asset_field_interval), Modifier.weight(1f), error = intervalError)
            FosTextField(next, { next = it }, stringResource(Res.string.asset_field_next), Modifier.weight(1f), placeholder = "gg.aa.yyyy", error = dateError(next), helper = stringResource(Res.string.asset_next_hint))
        }
        if (isNew) Text(stringResource(Res.string.asset_qr_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
    }
}

@Composable
private fun Pair2(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), content = content)

@Composable
private fun CategoriesDialog(state: AssetsState, vm: AssetsViewModel) {
    val items = remember { mutableStateListOf<String>().apply { addAll(state.categories) } }
    var draft by remember { mutableStateOf("") }
    WorkforceDialog(
        stringResource(Res.string.asset_categories), onDismiss = { vm.editCategories(false) }, width = 480.dp,
        footer = {
            FosButton(stringResource(Res.string.action_close), { vm.editCategories(false) }, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.wf_save), { vm.saveCategories(items.toList()) }, enabled = !state.saving)
        },
    ) {
        Text(stringResource(Res.string.asset_categories_hint), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        items.forEach { cat ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(cat, Modifier.weight(1f), style = FosTheme.typography.body, color = FosTheme.colors.textPrimary)
                FosIconButton(FosIcons.Close, stringResource(Res.string.wf_remove), { items.remove(cat) }, style = FosButtonStyle.Ghost)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.Bottom) {
            FosTextField(draft, { draft = it }, stringResource(Res.string.asset_category_new), Modifier.weight(1f))
            FosButton(stringResource(Res.string.wf_add), {
                val v = draft.trim()
                if (v.isNotEmpty() && v !in items) items += v
                draft = ""
            }, style = FosButtonStyle.Secondary, enabled = draft.isNotBlank())
        }
    }
}

/** Figma: Ekipman / Web · Ekipman detayı. */
@OptIn(ExperimentalTime::class)
@Composable
fun AssetDetailScreen(viewModel: AssetDetailViewModel, list: AssetsViewModel, onBack: () -> Unit, onOpenWorkOrder: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState by list.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    val detail = state.detail
    if (detail == null) {
        Box(Modifier.fillMaxSize().padding(FosTheme.space.s32), contentAlignment = Alignment.Center) {
            if (state.loading) FosSkeletonList(modifier = Modifier.widthIn(max = 640.dp))
            else FosStateBlock(FosStateType.Error, stringResource(Res.string.state_error_title), stringResource(state.error ?: Res.string.error_unknown)) {
                FosButton(stringResource(Res.string.action_retry), { viewModel.load() }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
            }
        }
        return
    }
    val a = detail.asset
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosButton(stringResource(Res.string.nav_assets), onBack, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.ChevronLeft)
            Text("/", style = FosTheme.typography.bodySmall, color = c.textTertiary)
            Text(a.serial ?: a.code, style = FosTheme.typography.mono, color = c.textSecondary)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    AssetStatusBadge(a.status)
                    Text(listOfNotNull(a.category, a.region).joinToString(" · "), style = FosTheme.typography.caption, color = c.textTertiary)
                }
                Text(a.name, style = FosTheme.typography.h1, color = c.textPrimary)
            }
            if (canPrintLabels) FosButton(stringResource(Res.string.asset_qr_label), { printAssetLabels(listOf(a.name to a.code)) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
            FosButton(stringResource(Res.string.wf_edit), { list.edit(a) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
            FosButton(stringResource(Res.string.asset_open_fault), { viewModel.showReport(true) }, size = FosButtonSize.Small, icon = FosIcons.Plus, enabled = !state.busy)
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        state.opened?.let { wo ->
            FosBanner(stringResource(Res.string.asset_opened, wo.number), FosBannerTone.Info)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                Section(Res.string.asset_info) {
                    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s32)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                            KeyValue(stringResource(Res.string.asset_field_serial), a.serial ?: "—")
                            KeyValue(stringResource(Res.string.asset_field_model), a.model ?: "—")
                            KeyValue(stringResource(Res.string.asset_field_installed), a.installedAt?.display() ?: "—")
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                            KeyValue(stringResource(Res.string.asset_field_warranty), a.warrantyUntil?.display() ?: "—")
                            KeyValue(stringResource(Res.string.wiz_field_address), a.address.ifBlank { "—" })
                            KeyValue(stringResource(Res.string.asset_field_code), a.code)
                        }
                    }
                }
                AssetFilesCard(a.id, state, viewModel)
                Section(Res.string.asset_history, count = detail.workOrders.size) {
                    if (detail.workOrders.isEmpty()) Text(stringResource(Res.string.asset_no_history), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                    detail.workOrders.forEach { wo ->
                        FosDivider()
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenWorkOrder(wo.id) }.padding(vertical = FosTheme.space.s8), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                            Text(wo.number, style = FosTheme.typography.monoSmall, color = c.textSecondary)
                            Text(wo.title, Modifier.weight(1f), style = FosTheme.typography.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            FosPriority(wo.priority)
                            FosStatusBadge(wo.status)
                            Text(wo.createdAt.ddMMhhmm(), style = FosTheme.typography.monoSmall, color = c.textTertiary)
                        }
                    }
                }
            }
            Column(Modifier.width(360.dp), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                Section(Res.string.asset_maintenance) {
                    Text(a.nextMaintenanceAt?.display() ?: "—", style = FosTheme.typography.kpi, color = c.textPrimary)
                    maintenanceHint(a)?.let { (text, color) -> Text(stringResource(Res.string.asset_next_label, text), style = FosTheme.typography.caption, color = color) }
                    KeyValue(stringResource(Res.string.asset_field_interval), a.maintenanceIntervalMonths?.let { stringResource(Res.string.asset_months, it) } ?: "—")
                    KeyValue(stringResource(Res.string.asset_last_maintenance), a.lastMaintenanceAt?.display() ?: "—")
                    val pending = a.pendingMaintenanceWorkOrderId
                    if (pending != null) FosButton(stringResource(Res.string.asset_open_pending), { onOpenWorkOrder(pending) }, Modifier.fillMaxWidth(), style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
                    else FosButton(stringResource(Res.string.asset_open_maintenance), viewModel::openMaintenance, Modifier.fillMaxWidth(), style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy)
                    if (a.maintenanceIntervalMonths != null) Text(stringResource(Res.string.asset_maintenance_hint, a.maintenanceIntervalMonths), style = FosTheme.typography.caption, color = c.textTertiary)
                }
                if (canPrintLabels) Section(Res.string.asset_qr_label) {
                    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.CenterVertically) {
                        QrImage(assetQrPayload(a.code))
                        Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                            Text(stringResource(Res.string.asset_code_value, a.code), style = FosTheme.typography.monoSmall, color = c.textSecondary)
                            Text(stringResource(Res.string.asset_qr_scan_hint), style = FosTheme.typography.caption, color = c.textTertiary)
                            FosButton(stringResource(Res.string.asset_print), { printAssetLabels(listOf(a.name to a.code)) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                        }
                    }
                }
            }
        }
    }
    listState.editing?.let { AssetFormDialog(it, listState, list) { viewModel.load(silent = true) } }
    if (state.reporting) FaultDialog(a, state.busy, { viewModel.showReport(false) }, viewModel::reportFault)
}

@Composable
private fun Section(title: org.jetbrains.compose.resources.StringResource, count: Int? = null, content: @Composable ColumnScope.() -> Unit) {
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Text((stringResource(title) + (count?.let { " · $it" } ?: "")).uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
            content()
        }
    }
}

@Composable
private fun KeyValue(key: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(key, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary)
        Spacer(Modifier.width(FosTheme.space.s8))
        Text(value, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Fault report (web dialog / mobile sheet share the form). */
@Composable
fun FaultDialog(asset: Asset, busy: Boolean, onDismiss: () -> Unit, onSend: (String, Boolean) -> Unit) {
    WorkforceDialog(
        stringResource(Res.string.asset_fault_title), onDismiss = onDismiss, width = 480.dp,
        footer = {},
    ) { FaultForm(asset, busy, onDismiss, onSend) }
}

@Composable
fun FaultForm(asset: Asset, busy: Boolean, onDismiss: () -> Unit, onSend: (String, Boolean) -> Unit) {
    var text by remember { mutableStateOf("") }
    var urgent by remember { mutableStateOf(false) }
    var tried by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
        Text("${asset.name} · ${asset.code}", style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        FosTextField(
            text, { text = it }, stringResource(Res.string.asset_fault_what), Modifier.fillMaxWidth(), singleLine = false,
            error = if (tried && text.isBlank()) stringResource(Res.string.error_required) else null,
        )
        Text(stringResource(Res.string.asset_fault_urgency).uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
        FosSegmentedControl(listOf(false, true), urgent, { urgent = it }, { stringResource(if (it) Res.string.asset_fault_urgent else Res.string.asset_fault_normal) }, Modifier.fillMaxWidth(), fill = true)
        Text(stringResource(Res.string.asset_fault_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            FosButton(stringResource(Res.string.action_close), onDismiss, Modifier.weight(1f), style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.asset_fault_send), { tried = true; if (text.isNotBlank()) onSend(text, urgent) }, Modifier.weight(1f), enabled = !busy)
        }
    }
}

/** Figma: Web · Ekipman detayı · Fotoğraf ve belgeler. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, kotlin.time.ExperimentalTime::class)
@Composable
private fun AssetFilesCard(assetId: String, state: AssetDetailState, vm: AssetDetailViewModel) {
    val c = FosTheme.colors
    val types = if (state.canManage) listOf("image/jpeg", "image/png", "application/pdf") else listOf("image/jpeg", "image/png")
    val pick = com.fieldos.core.files.rememberFilePicker(types) { f -> vm.addFile(f.bytes, f.mimeType, f.name) }
    val photos = state.files.filter { it.isPhoto }
    val docs = state.files.filterNot { it.isPhoto }
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text((stringResource(Res.string.asset_files_title) + " · ${state.files.size}").uppercase(), Modifier.weight(1f), style = FosTheme.typography.overline, color = c.textTertiary)
                if (pick != null) FosButton(stringResource(if (state.uploading) Res.string.asset_files_uploading else Res.string.asset_files_add), pick, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.uploading)
            }
            if (state.files.isEmpty()) Text(stringResource(Res.string.asset_files_empty), style = FosTheme.typography.bodySmall, color = c.textTertiary)
            if (photos.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                photos.forEach { f ->
                    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                        com.fieldos.feature.inspections.PhotoTile(com.fieldos.core.assets.assetFilePath(assetId, f.id), 140.dp, Modifier.clickable { vm.download(f) })
                        if (state.canManage) Text(stringResource(Res.string.wf_remove), Modifier.clickable { vm.deleteFile(f.id) }, style = FosTheme.typography.caption, color = c.textDanger)
                    }
                }
            }
            docs.forEach { f ->
                Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s4), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                    com.fieldos.designsystem.icon.FosIcon(FosIcons.Doc, c.iconBrand, size = 20.dp)
                    Column(Modifier.weight(1f).clickable(role = Role.Button) { vm.download(f) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                        Text(f.name, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                        Text(listOf("PDF", sizeLabel(f.size), f.uploadedAt.ddMMhhmm(), f.uploadedByName).filter { it.isNotBlank() }.joinToString(" · "), style = FosTheme.typography.caption, color = c.textTertiary)
                    }
                    if (state.canManage) Text(stringResource(Res.string.wf_remove), Modifier.clickable { vm.deleteFile(f.id) }, style = FosTheme.typography.bodySmall, color = c.textDanger)
                }
            }
            Text(stringResource(if (state.canManage) Res.string.asset_files_hint else Res.string.asset_files_hint_photo), style = FosTheme.typography.caption, color = c.textTertiary)
        }
    }
}

internal fun sizeLabel(bytes: Long): String = when {
    bytes >= 1_000_000 -> "${bytes / 100_000 / 10.0} MB".replace('.', ',')
    else -> "${(bytes / 1000).coerceAtLeast(1)} KB"
}
