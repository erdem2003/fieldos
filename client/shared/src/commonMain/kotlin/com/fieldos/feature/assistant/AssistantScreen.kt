package com.fieldos.feature.assistant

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.assistant.AssistantAnswer
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.WorkforceDirectory
import com.fieldos.feature.workorders.rememberNow
import com.fieldos.feature.workorders.slaColor
import com.fieldos.feature.workorders.slaText
import fieldos.shared.generated.resources.*
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val Suggestions = listOf(
    Res.string.asst_suggest_overdue, Res.string.asst_suggest_field, Res.string.asst_suggest_assets,
    Res.string.asst_suggest_vehicles, Res.string.asst_suggest_performance, Res.string.asst_suggest_completed,
)

/** Figma: AI Asistan / Web · AI Asistan (ilk açılış, sohbet). */
@Composable
fun AssistantScreen(viewModel: AssistantViewModel, onOpenWorkOrder: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    // Mobile (Figma: Mobile · AI Asistan): back arrow, tighter margins, usage under the title.
    val compact = onBack != null
    Column(
        Modifier.fillMaxSize().background(c.bgCanvas).padding(horizontal = if (compact) FosTheme.space.s16 else FosTheme.space.s32, vertical = if (compact) FosTheme.space.s12 else FosTheme.space.s24),
        verticalArrangement = Arrangement.spacedBy(if (compact) FosTheme.space.s12 else FosTheme.space.s20),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.nav_ai_assistant), style = if (compact) FosTheme.typography.h2 else FosTheme.typography.h1, color = c.textPrimary)
                Text(
                    if (compact && state.limit > 0) stringResource(Res.string.asst_mobile_usage, state.used, state.limit) else stringResource(Res.string.asst_subtitle),
                    style = if (compact) FosTheme.typography.caption else FosTheme.typography.body, color = c.textSecondary,
                )
            }
            if (state.items.isNotEmpty()) FosButton(stringResource(Res.string.asst_new_chat), viewModel::newChat, size = FosButtonSize.Small, icon = FosIcons.Plus)
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 760.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        state.configured == false -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            FosStateBlock(FosStateType.Empty, stringResource(Res.string.asst_off_title), stringResource(Res.string.asst_off_body))
                        }
                        state.items.isEmpty() -> Welcome { viewModel.ask(it) }
                        else -> Conversation(state, onOpenWorkOrder)
                    }
                }
                state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
                Composer(state, viewModel, showFooter = !compact)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Welcome(onAsk: (String) -> Unit) {
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        AiAvatar(48)
        Text(stringResource(Res.string.asst_welcome_title), style = FosTheme.typography.h3, color = c.textPrimary)
        Text(stringResource(Res.string.asst_welcome_body), style = FosTheme.typography.body, color = c.textSecondary, textAlign = TextAlign.Center)
        FlowRow(Modifier.widthIn(max = 600.dp), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Suggestions.forEach { res ->
                val text = stringResource(res)
                Text(
                    text,
                    Modifier.background(c.bgSurface, RoundedCornerShape(18.dp)).border(1.dp, c.borderDefault, RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button) { onAsk(text) }.padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8),
                    style = FosTheme.typography.bodySmall, color = c.textPrimary,
                )
            }
        }
    }
}

@Composable
private fun Conversation(state: AssistantState, onOpenWorkOrder: (String) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(state.items.size, state.asking) { if (state.items.isNotEmpty()) list.animateScrollToItem(state.items.size) }
    LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
        items(state.items) { item ->
            item.question?.let { Question(it) }
            item.answer?.let { AnswerCard(it, onOpenWorkOrder) }
        }
        item {
            if (state.asking) Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                AiAvatar(28)
                Text(stringResource(Res.string.asst_thinking), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary)
            }
        }
    }
}

@Composable
private fun Question(text: String) {
    val c = FosTheme.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text, Modifier.widthIn(max = 560.dp).background(c.bgBrand, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
            style = FosTheme.typography.body, color = c.textOnBrand,
        )
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun AnswerCard(a: AssistantAnswer, onOpenWorkOrder: (String) -> Unit) {
    val c = FosTheme.colors
    val now by rememberNow()
    val directory = koinInject<WorkforceDirectory>()
    val teams by androidx.compose.runtime.produceState(emptyMap<String, String>()) { value = directory.teams().associate { it.id to it.name } }
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
        AiAvatar(28)
        Column(
            Modifier.weight(1f).background(c.bgSurface, RoundedCornerShape(12.dp)).border(1.dp, c.borderDefault, RoundedCornerShape(12.dp))
                .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(a.answer, style = FosTheme.typography.body, color = c.textPrimary)
            a.workOrders.forEach { w -> WorkOrderLink(w, teams[w.teamId], now) { onOpenWorkOrder(w.id) } }
            Text(sourceLine(a), style = FosTheme.typography.caption, color = c.textTertiary)
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun WorkOrderLink(w: WorkOrder, team: String?, now: Instant, onClick: () -> Unit) {
    val c = FosTheme.colors
    val terminal = w.status == WorkOrderStatus.COMPLETED || w.status == WorkOrderStatus.CANCELLED
    Row(
        Modifier.fillMaxWidth().background(c.bgSurfaceSubtle, RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(w.number, style = FosTheme.typography.monoSmall, color = c.textTertiary)
        Column(Modifier.weight(1f)) {
            Text(w.title, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${team ?: stringResource(Res.string.veh_unassigned)} · ${w.priority.label()}",
                style = FosTheme.typography.caption, color = c.textSecondary,
            )
        }
        Text(if (terminal) w.status.label() else slaText(w.slaDueAt, now), style = FosTheme.typography.caption, color = slaColor(w.slaDueAt, now, terminal))
    }
}

/** "Kaynak: iş emirleri, ekipler · 21:40 itibarıyla" */
@OptIn(ExperimentalTime::class)
@Composable
private fun sourceLine(a: AssistantAnswer): String {
    val names = a.sources.mapNotNull { sourceRes(it) }.map { stringResource(it) }
    val time = runCatching {
        val t = Instant.parse(a.asOfIso).toLocalDateTime(com.fieldos.core.workorders.DisplayTimeZone)
        "${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
    }.getOrDefault("")
    return if (names.isEmpty()) stringResource(Res.string.asst_no_source, time) else stringResource(Res.string.asst_sources, names.joinToString(", "), time)
}

private fun sourceRes(name: String): StringResource? = when (name) {
    "work_orders" -> Res.string.asst_src_work_orders
    "teams" -> Res.string.asst_src_teams
    "people" -> Res.string.asst_src_people
    "assets" -> Res.string.asst_src_assets
    "vehicles" -> Res.string.asst_src_vehicles
    "performance" -> Res.string.asst_src_performance
    else -> null
}

@Composable
private fun AiAvatar(size: Int) {
    Box(Modifier.size(size.dp).background(FosTheme.colors.bgSurfaceSubtle, CircleShape), contentAlignment = Alignment.Center) {
        FosIcon(FosIcons.Sparkle, FosTheme.colors.iconBrand, size = (size / 2).dp)
    }
}

@Composable
private fun Composer(state: AssistantState, vm: AssistantViewModel, showFooter: Boolean = true) {
    val c = FosTheme.colors
    val enabled = state.configured == true && state.used < state.limit
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().background(c.bgSurface, RoundedCornerShape(10.dp)).border(1.dp, c.borderDefault, RoundedCornerShape(10.dp))
                .padding(start = 2.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            val inputEnabled = enabled && !state.asking
            BasicTextField(
                value = state.draft,
                onValueChange = vm::edit,
                enabled = inputEnabled,
                textStyle = FosTheme.typography.body.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.borderFocus),
                maxLines = 5,
                modifier = Modifier.weight(1f).heightIn(min = 40.dp).onPreviewKeyEvent { e ->
                    // Enter sends; Shift+Enter keeps a new line.
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && !e.isShiftPressed) { vm.ask(); true } else false
                },
                decorationBox = { inner ->
                    Box(Modifier.padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8), contentAlignment = Alignment.CenterStart) {
                        if (state.draft.isEmpty()) Text(stringResource(Res.string.asst_placeholder), style = FosTheme.typography.body, color = c.textTertiary, maxLines = 1)
                        inner()
                    }
                },
            )
            FosButton(stringResource(Res.string.asst_ask), { vm.ask() }, enabled = enabled && !state.asking && state.draft.isNotBlank(), size = FosButtonSize.Small)
        }
        if (showFooter) Text(
            if (state.limit > 0) stringResource(Res.string.asst_footer, state.used, state.limit) else stringResource(Res.string.asst_disclaimer),
            style = FosTheme.typography.caption, color = c.textTertiary,
        )
    }
}
