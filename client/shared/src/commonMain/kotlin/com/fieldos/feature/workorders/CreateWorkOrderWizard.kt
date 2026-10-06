package com.fieldos.feature.workorders

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.model.Priority
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workforce.FilterMenu
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime

private val StepLabels = mapOf(
    WizardStep.Basics to Res.string.wiz_step_basics,
    WizardStep.Location to Res.string.wiz_step_location,
    WizardStep.Priority to Res.string.wiz_step_priority,
    WizardStep.Assignment to Res.string.wiz_step_assignment,
    WizardStep.Attachments to Res.string.wiz_step_attachments,
    WizardStep.Review to Res.string.wiz_step_review,
)

/** Figma: Work Orders / Wizard · 1–7. Opened from "Yeni iş emri". */
@OptIn(ExperimentalTime::class)
@Composable
fun CreateWorkOrderWizard(viewModel: CreateWorkOrderViewModel, onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        FosCard(Modifier.width(960.dp).height(680.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s16), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.wiz_title), style = FosTheme.typography.h3, color = FosTheme.colors.textPrimary)
                FosIconButton(FosIcons.Close, stringResource(Res.string.action_close), onDismiss, style = FosButtonStyle.Ghost)
            }
            FosDivider()
            val created = state.created
            if (created != null) {
                Column(Modifier.weight(1f).fillMaxWidth().padding(FosTheme.space.s32), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(64.dp).background(FosTheme.colors.bgSuccessSubtle, CircleShape), contentAlignment = Alignment.Center) { FosIcon(FosIcons.Check, FosTheme.colors.statusSuccess, size = 32.dp) }
                    Text(stringResource(Res.string.wiz_created, created.number), style = FosTheme.typography.h2, color = FosTheme.colors.textPrimary)
                    Text(
                        state.team?.let { stringResource(Res.string.wiz_created_assigned, it.name, created.slaDueAt.ddMMhhmm()) }
                            ?: stringResource(Res.string.wiz_created_unassigned, created.slaDueAt.ddMMhhmm()),
                        style = FosTheme.typography.body, color = FosTheme.colors.textSecondary, textAlign = TextAlign.Center,
                    )
                }
                FosDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s16), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.End)) {
                    FosButton(stringResource(Res.string.wiz_another), viewModel::reset, style = FosButtonStyle.Secondary, icon = FosIcons.Plus)
                    FosButton(stringResource(Res.string.wiz_open), { onOpen(created.id) })
                }
                return@FosCard
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                StepRail(state.step)
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(FosTheme.space.s32), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
                    when (state.step) {
                        WizardStep.Basics -> Basics(state, viewModel)
                        WizardStep.Location -> Location(state, viewModel)
                        WizardStep.Priority -> PriorityStep(state, viewModel)
                        WizardStep.Assignment -> Assignment(state, viewModel)
                        WizardStep.Attachments -> Attachments()
                        WizardStep.Review -> Review(state)
                    }
                    state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
                }
            }
            FosDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s16), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.End)) {
                if (state.step != WizardStep.Basics) FosButton(stringResource(Res.string.wiz_back), viewModel::back, style = FosButtonStyle.Secondary)
                val last = state.step == WizardStep.Review
                FosButton(
                    stringResource(if (last) Res.string.wiz_create else Res.string.wiz_continue), viewModel::next,
                    icon = if (last) FosIcons.Check else FosIcons.ChevronRight, enabled = !state.submitting,
                )
            }
        }
    }
}

@Composable
private fun StepRail(current: WizardStep) {
    val c = FosTheme.colors
    Column(Modifier.width(220.dp).fillMaxHeight().background(c.bgSurfaceSubtle).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        WizardStep.entries.forEach { step ->
            val done = step.ordinal < current.ordinal
            val now = step == current
            Row(
                Modifier.fillMaxWidth().background(if (now) c.bgBrandSubtle else c.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.md)).padding(FosTheme.space.s8),
                horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(24.dp).background(if (done) c.bgBrand else c.bgSurface, CircleShape)
                        .then(if (!done) Modifier.border(if (now) 2.dp else 1.dp, if (now) c.borderBrand else c.borderStrong, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) FosIcon(FosIcons.Check, c.iconOnBrand, size = 14.dp)
                    else Text((step.ordinal + 1).toString(), style = FosTheme.typography.caption, color = if (now) c.textBrand else c.textTertiary)
                }
                Text(
                    stringResource(StepLabels.getValue(step)), style = FosTheme.typography.body.copy(fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal),
                    color = when { now -> c.textBrand; done -> c.textPrimary; else -> c.textTertiary },
                )
            }
        }
    }
}

@Composable
private fun StepHeader(title: StringResource, sub: StringResource) {
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        Text(stringResource(title), style = FosTheme.typography.h2, color = FosTheme.colors.textPrimary)
        Text(stringResource(sub), style = FosTheme.typography.body, color = FosTheme.colors.textSecondary)
    }
}

@Composable
private fun required(invalid: Boolean): String? = if (invalid) stringResource(Res.string.error_required) else null

@Composable
private fun ColumnScope.Basics(s: CreateWorkOrderState, vm: CreateWorkOrderViewModel) {
    StepHeader(Res.string.wiz_basics_title, Res.string.wiz_basics_sub)
    FosTextField(s.title, { v -> vm.edit { it.copy(title = v) } }, stringResource(Res.string.wiz_field_title), Modifier.fillMaxWidth(), error = required(WizardField.Title in s.invalid))
    if (s.assets.isNotEmpty()) {
        FilterMenu(Res.string.wiz_field_asset, s.asset, s.assets, { "${it.name} · ${it.code}" }, noneLabel = Res.string.wiz_no_asset, onSelect = vm::selectAsset)
    }
    FosTextField(s.category, { v -> vm.edit { it.copy(category = v) } }, stringResource(Res.string.wiz_field_category), Modifier.fillMaxWidth(), error = required(WizardField.Category in s.invalid))
    FosTextField(s.description, { v -> vm.edit { it.copy(description = v) } }, stringResource(Res.string.wiz_field_description), Modifier.fillMaxWidth(), singleLine = false, helper = stringResource(Res.string.wiz_description_hint))
}

@Composable
private fun ColumnScope.Location(s: CreateWorkOrderState, vm: CreateWorkOrderViewModel) {
    StepHeader(Res.string.wiz_location_title, Res.string.wiz_location_sub)
    FosTextField(s.address, { v -> vm.edit { it.copy(address = v) } }, stringResource(Res.string.wiz_field_address), Modifier.fillMaxWidth(), error = required(WizardField.Address in s.invalid))
    FosTextField(s.region, { v -> vm.edit { it.copy(region = v) } }, stringResource(Res.string.wiz_field_region), Modifier.fillMaxWidth())
}

@Composable
private fun ColumnScope.PriorityStep(s: CreateWorkOrderState, vm: CreateWorkOrderViewModel) {
    StepHeader(Res.string.wiz_priority_title, Res.string.wiz_priority_sub)
    listOf(
        Priority.CRITICAL to Res.string.wiz_sla_critical, Priority.HIGH to Res.string.wiz_sla_high,
        Priority.MEDIUM to Res.string.wiz_sla_medium, Priority.LOW to Res.string.wiz_sla_low,
    ).forEach { (p, desc) ->
        OptionCard(s.priority == p, { vm.edit { it.copy(priority = p) } }) {
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                FosPriority(p)
                Text(stringResource(desc), style = FosTheme.typography.caption, color = FosTheme.colors.textSecondary)
            }
        }
    }
}

@Composable
private fun ColumnScope.Assignment(s: CreateWorkOrderState, vm: CreateWorkOrderViewModel) {
    StepHeader(Res.string.wiz_assignment_title, Res.string.wiz_assignment_sub)
    if (s.teams.isEmpty()) Text(stringResource(Res.string.wiz_no_teams), style = FosTheme.typography.body, color = FosTheme.colors.textSecondary)
    s.teams.forEach { t -> TeamOption(t, s.team?.id == t.id) { vm.edit { it.copy(team = t) } } }
    OptionCard(s.team == null, { vm.edit { it.copy(team = null) } }) {
        Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Text(stringResource(Res.string.wiz_no_assignment), style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
            Text(stringResource(Res.string.wiz_no_assignment_sub), style = FosTheme.typography.caption, color = FosTheme.colors.textSecondary)
        }
    }
}

@Composable
private fun ColumnScope.Attachments() {
    StepHeader(Res.string.wiz_attachments_title, Res.string.wiz_attachments_sub)
    FosBanner(stringResource(Res.string.wiz_attachments_later), FosBannerTone.Info)
}

@Composable
private fun ColumnScope.Review(s: CreateWorkOrderState) {
    StepHeader(Res.string.wiz_review_title, Res.string.wiz_review_sub)
    FosCard(Modifier.fillMaxWidth()) {
        listOf(
            Res.string.wiz_field_title to s.title,
            Res.string.wiz_field_category to s.category,
            Res.string.wiz_field_address to listOf(s.address, s.region).filter { it.isNotBlank() }.joinToString(" · "),
            Res.string.wiz_step_priority to null,
            Res.string.wiz_step_assignment to (s.team?.name ?: stringResource(Res.string.wiz_no_assignment)),
        ).forEachIndexed { i, (k, v) ->
            if (i > 0) FosDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s8), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(k), Modifier.width(140.dp), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary)
                if (v == null) FosPriority(s.priority) else Text(v, style = FosTheme.typography.body, color = FosTheme.colors.textPrimary)
            }
        }
    }
}
