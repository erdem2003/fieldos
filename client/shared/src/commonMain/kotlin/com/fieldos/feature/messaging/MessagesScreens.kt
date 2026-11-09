package com.fieldos.feature.messaging

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.messaging.ChatThread
import com.fieldos.core.messaging.Conversation
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.initials
import com.fieldos.feature.workorders.rememberNow
import com.fieldos.feature.workorders.slaText
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime

/** Figma: Mesajlar / Web · Mesajlar — thread list, conversation and context panel. */
@Composable
fun MessagesScreen(viewModel: MessagesViewModel, onOpenWorkOrder: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    DisposableEffect(Unit) {
        // Open the most recent conversation; leaving the page stops marking messages read.
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    val requested by com.fieldos.core.notifications.OpenRequests.target.collectAsStateWithLifecycle()
    LaunchedEffect(requested, state.conversations.isNotEmpty()) {
        val target = requested as? com.fieldos.core.notifications.OpenTarget.Conversation ?: return@LaunchedEffect
        if (state.conversations.any { it.id == target.id }) {
            viewModel.open(target.id)
            com.fieldos.core.notifications.OpenRequests.consume()
        }
    }
    val needsSelection = state.selectedId == null && state.conversations.isNotEmpty() && requested == null
    LaunchedEffect(needsSelection) {
        if (needsSelection) viewModel.open(state.visible.firstOrNull()?.id ?: state.conversations.first().id)
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(320.dp).fillMaxHeight().background(c.bgSurface)) {
            Column(Modifier.padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Text(stringResource(Res.string.nav_messages), style = FosTheme.typography.h3, color = c.textPrimary)
                Tabs(state, viewModel::selectTab)
            }
            FosDivider()
            when {
                state.loading && state.conversations.isEmpty() -> FosSkeletonList(rows = 4, modifier = Modifier.padding(FosTheme.space.s16))
                state.visible.isEmpty() -> Text(
                    stringResource(Res.string.msg_empty_list), Modifier.padding(FosTheme.space.s16),
                    style = FosTheme.typography.bodySmall, color = c.textTertiary,
                )
                else -> LazyColumn(Modifier.weight(1f)) {
                    items(state.visible, key = { it.id }) { conv ->
                        ConversationRow(conv, conv.id == state.selectedId, state.me) { viewModel.open(conv.id) }
                        FosDivider()
                    }
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.borderDefault))
        val thread = state.thread
        val conv = state.conversations.firstOrNull { it.id == state.selectedId } ?: thread?.conversation
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (conv == null) {
                Box(Modifier.fillMaxSize().background(c.bgCanvas), contentAlignment = Alignment.Center) {
                    if (!state.loading) FosStateBlock(FosStateType.Empty, stringResource(Res.string.msg_pick_title), stringResource(Res.string.msg_empty_list))
                }
            } else {
                ChatHeader(conv, thread)
                FosDivider()
                state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error, Modifier.padding(FosTheme.space.s12)) }
                if (thread == null) Box(Modifier.weight(1f).fillMaxWidth().background(c.bgCanvas)) { FosSkeletonList(rows = 3, modifier = Modifier.padding(FosTheme.space.s24)) }
                else MessageList(thread, state.me, state.hasOlder, viewModel::loadOlder, Modifier.weight(1f).fillMaxWidth())
                FosDivider()
                Composer(state.draft, stringResource(Res.string.msg_placeholder, conv.title), state.sending, viewModel::updateDraft, viewModel::send, onAttach = com.fieldos.core.settings.rememberImagePicker { viewModel.sendPhoto(it.bytes, it.mimeType) })
            }
        }
        if (conv != null) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(c.borderDefault))
            ContextPanel(conv, thread, onOpenWorkOrder, Modifier.width(280.dp).fillMaxHeight())
        }
    }
}

@Composable
private fun Tabs(state: MessagesState, onSelect: (ChatTab) -> Unit) {
    val c = FosTheme.colors
    Row(
        Modifier.background(c.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.md)).padding(FosTheme.space.s2),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s2),
    ) {
        ChatTab.entries.forEach { tab ->
            val selected = state.tab == tab
            val label = stringResource(
                when (tab) {
                    ChatTab.All -> Res.string.msg_tab_all
                    ChatTab.Teams -> Res.string.msg_tab_teams
                    ChatTab.WorkOrders -> Res.string.msg_tab_jobs
                },
            )
            val unread = state.unread(tab)
            Text(
                if (unread > 0) "$label · $unread" else label,
                Modifier.background(if (selected) c.bgSurface else c.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.sm))
                    .selectable(selected, role = Role.Tab) { onSelect(tab) }
                    .padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s4),
                style = FosTheme.typography.bodySmall.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                color = if (selected) c.textPrimary else c.textSecondary,
            )
        }
    }
}

@Composable
private fun ChatHeader(conv: Conversation, thread: ChatThread?) {
    val c = FosTheme.colors
    Row(
        Modifier.fillMaxWidth().background(c.bgSurface).padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s12),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val names = conv.participants.mapNotNull { thread?.names?.get(it) }
        if (conv.isTeam) FosAvatarStack(names.take(3).map { it.initials() })
        else Box(Modifier.width(36.dp).height(36.dp).background(c.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.md)), contentAlignment = Alignment.Center) {
            FosIcon(FosIcons.Doc, tint = c.iconDefault, size = 18.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(conv.title, style = FosTheme.typography.title, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (conv.isTeam) stringResource(Res.string.msg_team_chat, names.joinToString(", ").ifEmpty { conv.title })
                else stringResource(Res.string.msg_job_chat, conv.teamName ?: stringResource(Res.string.wo_unassigned)),
                style = FosTheme.typography.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun ContextPanel(conv: Conversation, thread: ChatThread?, onOpenWorkOrder: (String) -> Unit, modifier: Modifier) {
    val c = FosTheme.colors
    val now by rememberNow()
    Column(
        modifier.background(c.bgSurface).verticalScroll(rememberScrollState()).padding(FosTheme.space.s20),
        verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
    ) {
        Text(
            stringResource(if (conv.isTeam) Res.string.msg_section_team else Res.string.msg_section_people).uppercase(),
            style = FosTheme.typography.overline, color = c.textTertiary,
        )
        conv.participants.forEach { uid ->
            val name = thread?.names?.get(uid) ?: return@forEach
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                FosAvatar(name.initials(), size = FosAvatarSize.Small)
                Text(name, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
            }
        }
        conv.workOrder?.let { wo ->
            FosDivider()
            Text(stringResource(Res.string.msg_section_work).uppercase(), style = FosTheme.typography.overline, color = c.textTertiary)
            Column(
                Modifier.fillMaxWidth().border(1.dp, c.borderDefault, RoundedCornerShape(FosTheme.radius.lg)).padding(FosTheme.space.s16),
                verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    FosPriority(wo.priority)
                    Text(wo.number, style = FosTheme.typography.monoSmall, color = c.textTertiary)
                }
                Text(wo.title, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                Text(
                    if (wo.status.isTerminal) wo.status.label() else "${wo.status.label()} · SLA ${slaText(wo.slaDueAt, now)}",
                    style = FosTheme.typography.caption, color = c.textSecondary,
                )
                FosButton(stringResource(Res.string.appr_open_wo), { onOpenWorkOrder(wo.id) }, Modifier.fillMaxWidth(), style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
            }
        }
    }
}

/** Figma: Mesajlar / Mobile · Sohbetler. */
@Composable
fun ChatListScreen(viewModel: MessagesViewModel, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Row(Modifier.fillMaxWidth().padding(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Text(stringResource(Res.string.msg_chats), style = FosTheme.typography.h2, color = c.textPrimary)
        }
        if (state.loading && state.conversations.isEmpty()) {
            FosSkeletonList(rows = 3, modifier = Modifier.padding(FosTheme.space.s16))
            return@Column
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error, Modifier.padding(FosTheme.space.s16)) }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            listOf(Res.string.msg_my_team to state.conversations.filter { it.isTeam }, Res.string.msg_my_jobs to state.conversations.filter { !it.isTeam })
                .filter { it.second.isNotEmpty() }
                .forEach { (title, items) ->
                    Text(stringResource(title).uppercase(), Modifier.padding(top = FosTheme.space.s12), style = FosTheme.typography.overline, color = c.textTertiary)
                    FosCard(Modifier.fillMaxWidth()) {
                        items.forEachIndexed { i, conv ->
                            if (i > 0) FosDivider()
                            ConversationRow(conv, false, state.me) { onOpen(conv.id) }
                        }
                    }
                }
            if (state.conversations.isEmpty()) Text(stringResource(Res.string.msg_empty_list), Modifier.padding(top = FosTheme.space.s16), style = FosTheme.typography.bodySmall, color = c.textTertiary)
            Text(stringResource(Res.string.msg_job_note), Modifier.padding(vertical = FosTheme.space.s12), style = FosTheme.typography.caption, color = c.textTertiary)
        }
    }
}

/** Figma: Mesajlar / Mobile · Ekip sohbeti (and job chats). */
@OptIn(ExperimentalTime::class)
@Composable
fun ChatScreen(viewModel: MessagesViewModel, onBack: () -> Unit, onOpenWorkOrder: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    val now by rememberNow()
    DisposableEffect(state.selectedId) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    val thread = state.thread
    val conv = state.conversations.firstOrNull { it.id == state.selectedId } ?: thread?.conversation
    Column(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Row(Modifier.fillMaxWidth().background(c.bgSurface).padding(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Column(Modifier.weight(1f).padding(start = FosTheme.space.s4)) {
                Text(conv?.title.orEmpty(), style = FosTheme.typography.title, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val names = conv?.participants?.mapNotNull { thread?.names?.get(it)?.split(' ')?.first() }.orEmpty()
                if (names.isNotEmpty()) Text(names.joinToString(", "), style = FosTheme.typography.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        FosDivider()
        conv?.workOrder?.let { wo ->
            Row(
                Modifier.fillMaxWidth().background(c.bgBrandSubtle).clickable(role = Role.Button) { onOpenWorkOrder(wo.id) }
                    .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s8),
                horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FosIcon(FosIcons.Doc, tint = c.iconBrand, size = 16.dp)
                Text(
                    "${wo.number} · ${wo.status.label()}" + if (wo.status.isTerminal) "" else " · SLA ${slaText(wo.slaDueAt, now)}",
                    Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textBrand, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                FosIcon(FosIcons.ArrowRight, tint = c.iconBrand, size = 16.dp)
            }
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error, Modifier.padding(FosTheme.space.s12)) }
        if (thread == null) Box(Modifier.weight(1f).fillMaxWidth()) { FosSkeletonList(rows = 3, modifier = Modifier.padding(FosTheme.space.s16)) }
        else MessageList(thread, state.me, state.hasOlder, viewModel::loadOlder, Modifier.weight(1f).fillMaxWidth(), compact = true)
        FosDivider()
        Composer(state.draft, stringResource(Res.string.msg_placeholder_short), state.sending, viewModel::updateDraft, viewModel::send, compact = true, onAttach = com.fieldos.core.settings.rememberImagePicker { viewModel.sendPhoto(it.bytes, it.mimeType) })
    }
}

/** Mobile tasks header: opens the chat list; badge = unread messages. */
@Composable
fun ChatButton(unread: Int, onClick: () -> Unit) {
    Box {
        FosIconButton(FosIcons.Message, stringResource(Res.string.msg_chats), onClick)
        if (unread > 0) FosCountBadge(unread, Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp))
    }
}
