package com.fieldos.feature.messaging

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fieldos.core.messaging.ChatMessage
import com.fieldos.core.messaging.ChatThread
import com.fieldos.core.messaging.Conversation
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.workorders.DisplayTimeZone
import com.fieldos.core.workorders.hhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.initials
import fieldos.shared.generated.resources.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Thread list row (Figma: Mesajlar / thread list, mobile Sohbetler). */
@OptIn(ExperimentalTime::class)
@Composable
fun ConversationRow(conv: Conversation, selected: Boolean, me: String?, onClick: () -> Unit) {
    val c = FosTheme.colors
    Row(
        Modifier.fillMaxWidth().background(if (selected) c.bgBrandSubtle else c.bgSurface)
            .selectable(selected, role = Role.Button, onClick = onClick)
            .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (conv.isTeam) FosAvatar(conv.title.initials())
        else Box(Modifier.size(36.dp).background(c.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.md)), contentAlignment = Alignment.Center) {
            FosIcon(FosIcons.Doc, tint = c.iconDefault, size = 18.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Text(conv.title, Modifier.weight(1f), style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                conv.lastAt?.let { Text(shortTime(it), style = FosTheme.typography.monoSmall, color = c.textTertiary) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Text(lastLine(conv, me), Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (conv.unread > 0) FosCountBadge(conv.unread)
            }
        }
    }
}

@Composable
private fun lastLine(conv: Conversation, me: String?): String {
    val text = conv.lastText ?: return stringResource(Res.string.msg_no_messages)
    return when {
        conv.lastSystem -> text
        conv.lastSenderUid == me -> stringResource(Res.string.msg_you_prefix, text)
        conv.lastSenderName != null -> "${conv.lastSenderName.split(' ').first()}: $text"
        else -> text
    }
}

/**
 * Messages oldest first with day separators, system lines as chips and a read receipt under the
 * newest own message. Stays scrolled to the newest message as messages arrive.
 */
@OptIn(ExperimentalTime::class)
@Composable
fun MessageList(thread: ChatThread, me: String?, hasOlder: Boolean, onOlder: () -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    val c = FosTheme.colors
    val messages = thread.messages
    val listState = rememberLazyListState()
    val lastOwn = messages.lastOrNull { it.senderUid == me }?.seq
    // Newest message stays in view when one arrives and when the keyboard shrinks the list.
    val viewport = listState.layoutInfo.viewportSize.height
    LaunchedEffect(messages.lastOrNull()?.seq, viewport) { if (messages.isNotEmpty()) listState.scrollToItem(messages.size + 1) }
    LazyColumn(
        modifier.background(c.bgCanvas),
        state = listState,
        contentPadding = PaddingValues(horizontal = if (compact) FosTheme.space.s16 else FosTheme.space.s24, vertical = FosTheme.space.s16),
        verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
    ) {
        item {
            if (hasOlder) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                FosButton(stringResource(Res.string.msg_older), onOlder, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
            }
            else if (messages.isEmpty()) Text(
                stringResource(Res.string.msg_empty_thread), Modifier.fillMaxWidth().padding(top = FosTheme.space.s24),
                style = FosTheme.typography.bodySmall, color = c.textTertiary, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        items(messages.size, key = { messages[it].seq }) { i ->
            val m = messages[i]
            val day = m.at.toLocalDateTime(DisplayTimeZone).date
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                if (i == 0 || messages[i - 1].at.toLocalDateTime(DisplayTimeZone).date != day) Chip(dayLabel(day))
                when {
                    m.isSystem -> Chip(systemText(m), time = m.at.hhmm())
                    m.senderUid == me -> OwnBubble(m, thread.conversation.id, if (m.seq == lastOwn) receipt(thread, m, me, compact) else null)
                    else -> OtherBubble(m, thread.conversation.id, thread.names[m.senderUid], thread.photos[m.senderUid])
                }
            }
        }
        item { Spacer(Modifier.size(1.dp)) }
    }
}

@Composable
private fun Chip(text: String, time: String? = null) {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            Modifier.background(c.bgSurface, RoundedCornerShape(50)).border(1.dp, c.borderDefault, RoundedCornerShape(50))
                .padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s4),
            style = FosTheme.typography.caption, color = c.textSecondary,
        )
        time?.let { Text(it, style = FosTheme.typography.monoSmall, color = c.textTertiary) }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun OwnBubble(m: ChatMessage, conversationId: String, receipt: String?) {
    val c = FosTheme.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        m.photoId?.let { PhotoBubble(conversationId, it) }
        if (m.text.isNotBlank()) Text(
            m.text,
            Modifier.widthIn(max = 460.dp).background(c.bgBrand, RoundedCornerShape(FosTheme.radius.lg)).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
            style = FosTheme.typography.body, color = c.textOnBrand,
        )
        Text(listOfNotNull(m.at.hhmm(), receipt).joinToString(" · "), style = FosTheme.typography.monoSmall, color = c.textTertiary)
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun OtherBubble(m: ChatMessage, conversationId: String, name: String?, photo: Long?) {
    val c = FosTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.Bottom) {
        com.fieldos.core.settings.MemberAvatar(m.senderUid.orEmpty(), name ?: "?", photo, size = FosAvatarSize.Small)
        Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            Text(name ?: stringResource(Res.string.someone), style = FosTheme.typography.caption, color = c.textSecondary)
            m.photoId?.let { PhotoBubble(conversationId, it) }
            if (m.text.isNotBlank()) Text(
                m.text,
                Modifier.widthIn(max = 460.dp).background(c.bgSurface, RoundedCornerShape(FosTheme.radius.lg))
                    .border(1.dp, c.borderDefault, RoundedCornerShape(FosTheme.radius.lg)).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
                style = FosTheme.typography.body, color = c.textPrimary,
            )
            Text(m.at.hhmm(), style = FosTheme.typography.monoSmall, color = c.textTertiary)
        }
    }
}

/** A photo message (Figma: Mobile · Ekip sohbeti · Fotoğraf). */
@Composable
private fun PhotoBubble(conversationId: String, photoId: String) {
    com.fieldos.feature.inspections.PhotoTile(com.fieldos.core.messaging.messagePhotoPath(conversationId, photoId), 220.dp)
}

/** “2 kişi okudu” (web) / “Okundu” (mobile): others whose read marker reached the message. */
@Composable
private fun receipt(thread: ChatThread, m: ChatMessage, me: String?, compact: Boolean): String? {
    val readers = thread.reads.count { it.uid != me && it.seq >= m.seq }
    if (readers == 0) return null
    return if (compact) stringResource(Res.string.msg_read) else stringResource(Res.string.msg_read_by, readers)
}

/** System lines are rendered from their event so they follow the app language. */
@Composable
fun systemText(m: ChatMessage): String {
    val number = m.event["number"].orEmpty()
    return when (m.event["type"]) {
        "created" -> stringResource(Res.string.msg_sys_created, number)
        "assigned" -> stringResource(Res.string.msg_sys_assigned, number)
        "status" -> m.event["status"]?.let { s -> runCatching { WorkOrderStatus.valueOf(s) }.getOrNull() }
            ?.let { stringResource(Res.string.msg_sys_status, number, it.label()) } ?: m.text
        else -> m.text
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun dayLabel(day: LocalDate): String {
    val today = Clock.System.now().toLocalDateTime(DisplayTimeZone).date
    return when {
        day == today -> stringResource(Res.string.msg_today)
        day.toEpochDays() == today.toEpochDays() - 1 -> stringResource(Res.string.msg_yesterday)
        else -> "${day.day.toString().padStart(2, '0')}.${(day.month.ordinal + 1).toString().padStart(2, '0')}.${day.year}"
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun shortTime(at: Instant): String {
    val today = Clock.System.now().toLocalDateTime(DisplayTimeZone).date
    val d = at.toLocalDateTime(DisplayTimeZone).date
    return when {
        d == today -> at.hhmm()
        d.toEpochDays() == today.toEpochDays() - 1 -> stringResource(Res.string.msg_yesterday)
        else -> "${d.day.toString().padStart(2, '0')}.${(d.month.ordinal + 1).toString().padStart(2, '0')}"
    }
}

/** Message box + send button. Enter sends on web; Shift+Enter adds a line. */
@Composable
fun Composer(
    draft: String, placeholder: String, sending: Boolean, onChange: (String) -> Unit, onSend: () -> Unit,
    modifier: Modifier = Modifier, compact: Boolean = false,
    /** Photo picker; null hides the camera button (no picker on this platform). */
    onAttach: (() -> Unit)? = null,
) {
    val c = FosTheme.colors
    val shape = RoundedCornerShape(if (compact) 22.dp else FosTheme.radius.md)
    Row(
        modifier.fillMaxWidth().background(c.bgSurface).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onAttach != null) FosIconButton(FosIcons.Camera, stringResource(Res.string.msg_attach_photo), onAttach, style = FosButtonStyle.Secondary, enabled = !sending)
        BasicTextField(
            value = draft,
            onValueChange = { if (it.length <= 2000) onChange(it) },
            textStyle = FosTheme.typography.body.copy(color = c.textPrimary),
            cursorBrush = SolidColor(c.borderFocus),
            maxLines = 5,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() }),
            modifier = Modifier.weight(1f).heightIn(min = 40.dp)
                .background(c.bgCanvas, shape).border(1.dp, c.borderInput, shape)
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && !e.isShiftPressed) { onSend(); true } else false
                },
            decorationBox = { inner ->
                Box(Modifier.padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8), contentAlignment = Alignment.CenterStart) {
                    if (draft.isEmpty()) Text(placeholder, style = FosTheme.typography.body, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (compact) FosIconButton(FosIcons.Send, stringResource(Res.string.msg_send), onSend, style = FosButtonStyle.Primary, enabled = !sending && draft.isNotBlank())
        else FosButton(stringResource(Res.string.msg_send), onSend, icon = FosIcons.Send, enabled = !sending && draft.isNotBlank())
    }
}
