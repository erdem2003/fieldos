package com.fieldos.feature.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.fieldos.core.notifications.AppNotification
import com.fieldos.core.notifications.NotificationPrefs
import com.fieldos.core.workorders.DisplayTimeZone
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workforce.WorkforceDialog
import com.fieldos.feature.workorders.durationText
import com.fieldos.feature.workorders.rememberNow
import fieldos.shared.generated.resources.*
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private data class TypeStyle(val icon: DrawableResource, val bg: Color, val fg: Color)

@Composable
private fun AppNotification.style(): TypeStyle {
    val c = FosTheme.colors
    return when (type) {
        "critical_unassigned" -> TypeStyle(FosIcons.Alert, c.bgDangerSubtle, c.priorityCritical)
        "assigned" -> if (highPriority) TypeStyle(FosIcons.List, c.bgDangerSubtle, c.priorityCritical) else TypeStyle(FosIcons.List, c.bgBrandSubtle, c.iconBrand)
        "sla_warning", "sla_overdue" -> TypeStyle(FosIcons.Clock, c.bgWarningSubtle, c.priorityHigh)
        "blocked" -> TypeStyle(FosIcons.Alert, c.bgWarningSubtle, c.priorityHigh)
        "returned" -> TypeStyle(FosIcons.ChevronLeft, c.bgWarningSubtle, c.priorityHigh)
        "pending_review" -> TypeStyle(FosIcons.Check, c.bgBrandSubtle, c.iconBrand)
        "approved" -> TypeStyle(FosIcons.Check, c.bgSuccessSubtle, c.statusSuccess)
        "vehicle_due" -> if (highPriority) TypeStyle(FosIcons.Truck, c.bgDangerSubtle, c.priorityCritical) else TypeStyle(FosIcons.Truck, c.bgWarningSubtle, c.priorityHigh)
        else -> TypeStyle(FosIcons.Close, c.bgSurfaceSubtle, c.iconMuted)
    }
}

/** Bell with an unread count (top bar on web, task list header on mobile). */
@Composable
fun NotificationBell(unread: Int, onClick: () -> Unit) {
    Box {
        FosIconButton(FosIcons.Bell, stringResource(Res.string.notifications), onClick)
        if (unread > 0) FosCountBadge(unread, Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp))
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun whenText(at: Instant, now: Instant): String {
    val age = now - at
    val today = now.toLocalDateTime(DisplayTimeZone).date == at.toLocalDateTime(DisplayTimeZone).date
    return when {
        age.inWholeMinutes < 1 -> stringResource(Res.string.map_just_now)
        today -> durationText(age)
        else -> at.ddMMhhmm()
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun NotificationRow(n: AppNotification, now: Instant, onClick: () -> Unit) {
    val c = FosTheme.colors
    val s = n.style()
    Row(
        Modifier.fillMaxWidth().background(if (n.read) c.bgSurface else c.bgSurfaceSubtle).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
    ) {
        Box(Modifier.size(32.dp).background(s.bg, CircleShape), contentAlignment = Alignment.Center) { FosIcon(s.icon, s.fg, size = 18.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                Text(n.title, Modifier.weight(1f), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                Text(whenText(n.createdAt, now), style = FosTheme.typography.caption, color = c.textTertiary)
            }
            Text(n.body, style = FosTheme.typography.bodySmall, color = c.textSecondary)
        }
        if (!n.read) Box(Modifier.padding(top = FosTheme.space.s4).size(8.dp).background(c.bgBrand, CircleShape))
    }
}

/** Grouped list (Today / Earlier) shared by the web panel and the mobile screen. */
@OptIn(ExperimentalTime::class)
@Composable
fun ColumnScope.NotificationList(state: NotificationsState, onOpen: (AppNotification) -> Unit) {
    val now by rememberNow()
    val c = FosTheme.colors
    if (state.visible.isEmpty()) {
        Text(
            stringResource(if (state.loading) Res.string.ntf_loading else Res.string.ntf_empty),
            Modifier.padding(FosTheme.space.s20), style = FosTheme.typography.bodySmall, color = c.textTertiary,
        )
        return
    }
    val today = now.toLocalDateTime(DisplayTimeZone).date
    val (todays, earlier) = state.visible.partition { it.createdAt.toLocalDateTime(DisplayTimeZone).date == today }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        listOf(Res.string.ntf_today to todays, Res.string.ntf_earlier to earlier).forEach { (label, items) ->
            if (items.isEmpty()) return@forEach
            Text(
                stringResource(label).uppercase(), Modifier.padding(start = FosTheme.space.s16, top = FosTheme.space.s12, bottom = FosTheme.space.s4),
                style = FosTheme.typography.overline, color = c.textTertiary,
            )
            items.forEach { n -> NotificationRow(n, now) { onOpen(n) } }
        }
    }
}

@Composable
private fun Tabs(state: NotificationsState, onUnreadOnly: (Boolean) -> Unit) {
    val c = FosTheme.colors
    Column {
        Row(Modifier.padding(horizontal = FosTheme.space.s16), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s20)) {
            listOf(false to stringResource(Res.string.ntf_all), true to stringResource(Res.string.ntf_unread, state.unread)).forEach { (only, label) ->
                val selected = state.unreadOnly == only
                Column(Modifier.selectable(selected, role = Role.Tab) { onUnreadOnly(only) }, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    Text(label, style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal), color = if (selected) c.textPrimary else c.textTertiary)
                    Box(Modifier.height(2.dp).width(if (selected) 32.dp else 0.dp).background(c.bgBrand))
                }
            }
        }
        FosDivider()
    }
}

/** Figma: Bildirimler / Web · Bildirim paneli (anchored under the bell). */
@Composable
fun NotificationPanel(state: NotificationsState, vm: NotificationsViewModel, onDismiss: () -> Unit, onOpenWorkOrder: (String) -> Unit) {
    Popup(alignment = Alignment.TopEnd, offset = IntOffset(0, 120), onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        FosCard(Modifier.padding(end = FosTheme.space.s32).width(420.dp).heightIn(max = 620.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = FosTheme.space.s16, end = FosTheme.space.s8, top = FosTheme.space.s12, bottom = FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.ntf_title), Modifier.weight(1f), style = FosTheme.typography.h3, color = FosTheme.colors.textPrimary)
                FosButton(stringResource(Res.string.ntf_mark_all), vm::markAllRead, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.CheckDouble, enabled = state.unread > 0)
                FosIconButton(FosIcons.Settings, stringResource(Res.string.ntf_prefs_title), { vm.openPrefs(true) }, style = FosButtonStyle.Ghost)
            }
            Tabs(state, vm::showUnreadOnly)
            NotificationList(state) { n ->
                vm.open(n)
                n.workOrderId?.let { onDismiss(); onOpenWorkOrder(it) }
            }
            FosDivider()
            Text(stringResource(Res.string.ntf_footer), Modifier.fillMaxWidth().padding(FosTheme.space.s12), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        }
    }
    if (state.prefsOpen) PrefsDialog(state, vm)
}

/** Figma: Bildirimler / Mobile · Bildirimler. */
@Composable
fun NotificationsScreen(state: NotificationsState, vm: NotificationsViewModel, onBack: () -> Unit, onOpenWorkOrder: (String) -> Unit) {
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Row(Modifier.fillMaxWidth().padding(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Text(stringResource(Res.string.ntf_title), Modifier.weight(1f), style = FosTheme.typography.h2, color = c.textPrimary)
            if (state.unread > 0) FosIconButton(FosIcons.CheckDouble, stringResource(Res.string.ntf_mark_all), vm::markAllRead, style = FosButtonStyle.Ghost)
            FosIconButton(FosIcons.Settings, stringResource(Res.string.ntf_prefs_title), { vm.openPrefs(true) }, style = FosButtonStyle.Ghost)
        }
        Tabs(state, vm::showUnreadOnly)
        Column(Modifier.weight(1f).background(c.bgSurface)) {
            NotificationList(state) { n ->
                vm.open(n)
                n.workOrderId?.let(onOpenWorkOrder)
            }
        }
    }
    if (state.prefsOpen) PrefsDialog(state, vm)
}

@Composable
fun PrefsDialog(state: NotificationsState, vm: NotificationsViewModel) {
    val initial = state.prefs ?: NotificationPrefs()
    var prefs by remember(state.prefs) { mutableStateOf(initial) }
    WorkforceDialog(
        stringResource(Res.string.ntf_prefs_title), { vm.openPrefs(false) }, width = 520.dp,
        footer = {
            FosButton(stringResource(Res.string.wf_cancel), { vm.openPrefs(false) }, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.wf_save), { vm.savePrefs(prefs) }, icon = FosIcons.Check, enabled = !state.saving && state.prefs != null)
        },
    ) {
        Text(stringResource(Res.string.ntf_prefs_body), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        val rows: List<Triple<Pair<StringResource, StringResource>, Boolean, (Boolean) -> NotificationPrefs>> = listOf(
            Triple(Res.string.ntf_pref_assigned to Res.string.ntf_pref_assigned_hint, prefs.assigned) { v -> prefs.copy(assigned = v) },
            Triple(Res.string.ntf_pref_sla to Res.string.ntf_pref_sla_hint, prefs.sla) { v -> prefs.copy(sla = v) },
            Triple(Res.string.ntf_pref_blocked to Res.string.ntf_pref_blocked_hint, prefs.blockedReview) { v -> prefs.copy(blockedReview = v) },
            Triple(Res.string.ntf_pref_critical to Res.string.ntf_pref_critical_hint, prefs.criticalUnassigned) { v -> prefs.copy(criticalUnassigned = v) },
            Triple(Res.string.ntf_pref_returned to Res.string.ntf_pref_returned_hint, prefs.returned) { v -> prefs.copy(returned = v) },
            Triple(Res.string.ntf_pref_messages to Res.string.ntf_pref_messages_hint, prefs.messages) { v -> prefs.copy(messages = v) },
            Triple(Res.string.ntf_pref_upkeep to Res.string.ntf_pref_upkeep_hint, prefs.upkeep) { v -> prefs.copy(upkeep = v) },
        )
        rows.forEachIndexed { i, (labels, on, set) ->
            if (i > 0) FosDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(labels.first), style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
                    Text(stringResource(labels.second), style = FosTheme.typography.caption, color = FosTheme.colors.textSecondary)
                }
                FosToggle(on, { prefs = set(it) })
            }
        }
    }
}
