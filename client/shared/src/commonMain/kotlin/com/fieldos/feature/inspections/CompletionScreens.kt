package com.fieldos.feature.inspections

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.inspections.CompletionReport
import com.fieldos.core.inspections.completionPhotoPath
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.core.settings.rememberImagePicker
import com.fieldos.core.settings.rememberRemoteImage
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Figma: Mobile · İşi tamamla. Replaces the task screen until the report is sent or the user goes back. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun CompleteTaskScreen(viewModel: CompletionViewModel, number: String, onBack: () -> Unit, onDone: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    androidx.compose.ui.backhandler.BackHandler(enabled = true, onBack = onBack)
    LaunchedEffect(state.done) { if (state.done) onDone() }
    val pick = rememberImagePicker { viewModel.addPhoto(it) }
    Column(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Row(Modifier.fillMaxWidth().padding(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Text(stringResource(Res.string.complete_title, number), style = FosTheme.typography.title, color = c.textPrimary)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s8),
            verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16),
        ) {
            state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
            if (state.loading) FosSkeletonList()
            state.template?.let { t ->
                FosCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(stringResource(Res.string.complete_checklist), Modifier.weight(1f), style = FosTheme.typography.title, color = c.textPrimary)
                            val done = t.items.count { it in state.checked }
                            Text("$done / ${t.items.size}", style = FosTheme.typography.monoSmall, color = if (done == t.items.size) c.textSuccess else c.textTertiary)
                        }
                        t.items.forEach { item ->
                            FosCheckbox(item in state.checked, { viewModel.toggle(item) }, item, size = FosCheckboxSize.Large, enabled = !state.busy)
                        }
                    }
                }
            }
            Text(stringResource(Res.string.complete_photos, state.photoIds.size), style = FosTheme.typography.title, color = c.textPrimary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                state.photoIds.forEach { id ->
                    Box {
                        PhotoTile(completionPhotoPath(viewModel.workOrderId, id), 76.dp)
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(2.dp).size(24.dp).background(c.bgSurface, RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button, enabled = !state.busy) { viewModel.removePhoto(id) },
                            contentAlignment = Alignment.Center,
                        ) { FosIcon(FosIcons.Close, c.iconDefault, size = 14.dp) }
                    }
                }
                if (pick != null && state.photoIds.size < 6) {
                    Box(
                        Modifier.size(76.dp).border(1.dp, c.borderStrong, RoundedCornerShape(8.dp)).clickable(role = Role.Button, enabled = !state.busy, onClick = pick),
                        contentAlignment = Alignment.Center,
                    ) { FosIcon(FosIcons.Plus, c.iconMuted, size = 24.dp) }
                }
            }
            if (state.minPhotos > 0) Text(stringResource(Res.string.complete_min_photos, state.minPhotos), style = FosTheme.typography.caption, color = c.textTertiary)
            // Figma: Mobile · İşi tamamla · Malzemeler (out of the team's vehicle stock).
            com.fieldos.feature.stock.UsedMaterialsCard(viewModel.workOrderId)
            FosTextField(
                state.note, viewModel::editNote, stringResource(Res.string.complete_note), Modifier.fillMaxWidth(),
                singleLine = false, helper = stringResource(Res.string.complete_note_hint), enabled = !state.busy,
            )
        }
        Column(Modifier.fillMaxWidth().background(c.bgSurface).navigationBarsPadding().padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            FosButton(stringResource(Res.string.complete_send), viewModel::send, Modifier.fillMaxWidth(), icon = FosIcons.Send, enabled = state.canSend)
            if (!state.loading && !state.canSend && !state.busy) {
                val hint = when {
                    !state.allChecked -> Res.string.complete_hint_checklist
                    state.photoIds.size < state.minPhotos -> Res.string.complete_hint_photos
                    else -> Res.string.complete_hint_note
                }
                Text(stringResource(hint), style = FosTheme.typography.caption, color = c.textTertiary)
            }
        }
    }
}

/** A completion photo loaded with the session token; a grey tile until it arrives. */
@Composable
fun PhotoTile(path: String, size: Dp, modifier: Modifier = Modifier) {
    val image = rememberRemoteImage(path)
    val shape = RoundedCornerShape(8.dp)
    if (image == null) {
        Box(modifier.size(size).background(FosTheme.colors.bgSurfaceSubtle, shape), contentAlignment = Alignment.Center) {
            FosIcon(FosIcons.Camera, FosTheme.colors.iconMuted, size = 20.dp)
        }
    } else {
        Image(image, null, modifier.size(size).clip(shape), contentScale = ContentScale.Crop)
    }
}

/** Figma: Web · İş emri detayı · Tamamlama raporu — what the technician sent for review. */
@OptIn(ExperimentalLayoutApi::class, kotlin.time.ExperimentalTime::class)
@Composable
fun CompletionReportCard(workOrderId: String, report: CompletionReport, submittedBy: String?, showPhotos: Boolean = true) {
    val c = FosTheme.colors
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    report.templateCategory?.let { stringResource(Res.string.report_title_with, it) } ?: stringResource(Res.string.report_title),
                    Modifier.weight(1f), style = FosTheme.typography.title, color = c.textPrimary,
                )
                val at = report.submittedAtIso?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() }
                listOfNotNull(submittedBy, at?.ddMMhhmm()).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = FosTheme.typography.caption, color = c.textTertiary)
                }
            }
            report.items.forEach { item ->
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    FosIcon(if (item.done) FosIcons.Check else FosIcons.Close, if (item.done) c.textSuccess else c.textDanger, size = 16.dp)
                    Text(item.text, style = FosTheme.typography.body, color = c.textPrimary)
                }
            }
            if (report.note.isNotBlank()) {
                Text(stringResource(Res.string.complete_note), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                Text(report.note, style = FosTheme.typography.body, color = c.textSecondary)
            }
            if (showPhotos && report.photoIds.isNotEmpty()) {
                Text(stringResource(Res.string.complete_photos, report.photoIds.size), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                    report.photoIds.forEach { id -> PhotoTile(completionPhotoPath(workOrderId, id), 160.dp) }
                }
            }
        }
    }
}
