package com.fieldos.feature.assets

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.core.workorders.ddMMhhmm
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime

/** Figma: Ekipman / Mobile · Tara. Opens the scanner right away; a code can also be typed. */
@Composable
fun ScanScreen(onCode: (String) -> Unit) {
    val c = FosTheme.colors
    var manual by rememberSaveable { mutableStateOf("") }
    var cancelled by remember { mutableStateOf(false) }
    val scan = rememberQrScanner { text -> if (text.isNullOrBlank()) cancelled = true else onCode(text) }
    LaunchedEffect(scan) { scan?.invoke() }
    Column(
        Modifier.fillMaxSize().background(c.bgCanvas).verticalScroll(rememberScrollState()).padding(FosTheme.space.s24),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16, Alignment.CenterVertically),
    ) {
        Box(Modifier.size(72.dp).background(c.bgBrandSubtle, CircleShape), contentAlignment = Alignment.Center) { FosIcon(FosIcons.Scan, tint = c.iconBrand, size = 32.dp) }
        Text(stringResource(Res.string.scan_title), style = FosTheme.typography.h2, color = c.textPrimary)
        Text(stringResource(if (scan != null) Res.string.scan_hint else Res.string.scan_manual_only), style = FosTheme.typography.body, color = c.textSecondary, textAlign = TextAlign.Center)
        if (scan != null) FosButton(stringResource(if (cancelled) Res.string.scan_again else Res.string.scan_start), { cancelled = false; scan() }, Modifier.fillMaxWidth(), icon = FosIcons.Scan)
        FosDivider()
        FosTextField(manual, { manual = it.uppercase() }, stringResource(Res.string.scan_manual), Modifier.fillMaxWidth(), placeholder = "A-7QK2M")
        FosButton(stringResource(Res.string.scan_open), { onCode(manual) }, Modifier.fillMaxWidth(), style = FosButtonStyle.Secondary, enabled = manual.isNotBlank())
    }
}

/** Figma: Ekipman / Mobile · Ekipman (taranan) and Arıza bildir. */
@OptIn(ExperimentalTime::class)
@Composable
fun MobileAssetScreen(viewModel: AssetDetailViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    val detail = state.detail
    Column(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Row(Modifier.fillMaxWidth().padding(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Text(detail?.asset?.code.orEmpty(), style = FosTheme.typography.mono, color = c.textSecondary)
        }
        if (detail == null) {
            Box(Modifier.fillMaxSize().padding(FosTheme.space.s16), contentAlignment = Alignment.Center) {
                if (state.loading) FosSkeletonList(rows = 3)
                else FosStateBlock(FosStateType.Error, stringResource(Res.string.scan_not_found_title), stringResource(state.error ?: Res.string.error_unknown)) {
                    FosButton(stringResource(Res.string.scan_again), onBack, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                }
            }
            return@Column
        }
        val a = detail.asset
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    AssetStatusBadge(a.status)
                    Text(a.category, style = FosTheme.typography.caption, color = c.textTertiary)
                }
                Text(a.name, style = FosTheme.typography.h2, color = c.textPrimary)
                if (a.address.isNotBlank()) Text(listOfNotNull(a.address, a.region).joinToString(", "), style = FosTheme.typography.body, color = c.textSecondary)
            }
            state.opened?.let { FosBanner(stringResource(Res.string.asset_fault_sent, it.number), FosBannerTone.Info) }
            state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
            MobileCard(Res.string.asset_info) {
                Kv(stringResource(Res.string.asset_field_serial), a.serial ?: "—")
                Kv(stringResource(Res.string.asset_field_model), a.model ?: "—")
                Kv(stringResource(Res.string.asset_field_next), listOfNotNull(a.nextMaintenanceAt?.display(), maintenanceHint(a)?.first).joinToString(" · ").ifEmpty { "—" })
                Kv(stringResource(Res.string.asset_field_warranty), a.warrantyUntil?.display() ?: "—")
            }
            val photos = state.files.filter { it.isPhoto }
            val pickPhoto = com.fieldos.core.settings.rememberImagePicker { img -> viewModel.addFile(img.bytes, img.mimeType, "") }
            MobileCard(Res.string.asset_files_photos) {
                if (photos.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    photos.forEach { f -> com.fieldos.feature.inspections.PhotoTile(com.fieldos.core.assets.assetFilePath(a.id, f.id), 96.dp) }
                }
                if (pickPhoto != null) FosButton(
                    stringResource(if (state.uploading) Res.string.asset_files_uploading else Res.string.asset_files_add_photo), pickPhoto,
                    Modifier.fillMaxWidth(), style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Camera, enabled = !state.uploading,
                )
            }
            val open = detail.workOrders.filter { !it.status.isTerminal }
            if (open.isNotEmpty()) MobileCard(Res.string.asset_open_work) { open.forEach { WorkLine("${it.number} · ${it.title}", it.status.label()) } }
            val done = detail.workOrders.filter { it.status == WorkOrderStatus.COMPLETED }.take(3)
            if (done.isNotEmpty()) MobileCard(Res.string.asset_recent_work) { done.forEach { WorkLine("${it.number} · ${it.title}", "${it.createdAt.ddMMhhmm()} · ${it.status.label()}") } }
        }
        Box(Modifier.fillMaxWidth().background(c.bgSurface).padding(FosTheme.space.s16)) {
            FosButton(stringResource(Res.string.asset_report_fault), { viewModel.showReport(true) }, Modifier.fillMaxWidth(), enabled = !state.busy)
        }
    }
    val asset = detail?.asset
    if (state.reporting && asset != null) {
        Dialog(onDismissRequest = { viewModel.showReport(false) }) {
            FosCard(Modifier.widthIn(max = 420.dp)) {
                Column(Modifier.padding(FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                    Text(stringResource(Res.string.asset_fault_title), style = FosTheme.typography.h3, color = c.textPrimary)
                    FaultForm(asset, state.busy, { viewModel.showReport(false) }, viewModel::reportFault)
                }
            }
        }
    }
}

@Composable
private fun MobileCard(title: org.jetbrains.compose.resources.StringResource, content: @Composable ColumnScope.() -> Unit) {
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Text(stringResource(title).uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
            content()
        }
    }
}

@Composable
private fun Kv(key: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(key, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary)
        Text(value, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
    }
}

@Composable
private fun WorkLine(title: String, sub: String) {
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
        Text(title, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
        Text(sub, style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
    }
}
