package com.fieldos.feature.workforce

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.fieldos.core.session.Role
import com.fieldos.core.workforce.Presence
import com.fieldos.core.workorders.Team
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal fun String.initials(): String = split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }

@Composable
fun Presence.label(): String = stringResource(
    when (this) {
        Presence.InField -> Res.string.wf_presence_in_field
        Presence.Available -> Res.string.wf_presence_available
        Presence.OffShift -> Res.string.wf_presence_off_shift
        Presence.OnLeave -> Res.string.wf_presence_leave
        Presence.Sick -> Res.string.wf_presence_sick
    },
)

fun Presence.tone(): FosBadgeTone = when (this) {
    Presence.InField -> FosBadgeTone.Brand
    Presence.Available -> FosBadgeTone.Success
    Presence.OffShift -> FosBadgeTone.Neutral
    Presence.OnLeave, Presence.Sick -> FosBadgeTone.Warning
}

@Composable
fun PresenceBadge(p: Presence) = FosBadge(p.label(), p.tone())

@Composable
fun TeamLoad.label(): String = stringResource(
    when (this) {
        TeamLoad.Available -> Res.string.wf_load_available
        TeamLoad.Busy -> Res.string.wf_load_busy
        TeamLoad.Overloaded -> Res.string.wf_load_overloaded
    },
)

fun TeamLoad.tone(): FosBadgeTone = when (this) {
    TeamLoad.Available -> FosBadgeTone.Success
    TeamLoad.Busy -> FosBadgeTone.Warning
    TeamLoad.Overloaded -> FosBadgeTone.Critical
}

@Composable
fun TeamLoad.barColor() = when (this) {
    TeamLoad.Available -> FosTheme.colors.statusSuccess
    TeamLoad.Busy -> FosTheme.colors.priorityHigh
    TeamLoad.Overloaded -> FosTheme.colors.priorityCritical
}

@Composable
fun LoadBar(team: Team, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).background(FosTheme.colors.trackDefault, RoundedCornerShape(3.dp))) {
        Box(Modifier.fillMaxWidth(team.loadFraction()).fillMaxHeight().background(team.load().barColor(), RoundedCornerShape(3.dp)))
    }
}

/** "1,3": per-person load with one decimal. */
fun Team.perPersonText(): String {
    val tenths = kotlin.math.round(perPerson() * 10).toInt()
    return "${tenths / 10},${tenths % 10}"
}

@Composable
fun SkillChips(skills: List<String>, modifier: Modifier = Modifier) {
    if (skills.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        skills.forEach { FosBadge(it, FosBadgeTone.Neutral, showDot = false) }
    }
}

/** Overline-titled card used on detail pages. */
@Composable
fun InfoCard(title: String, modifier: Modifier = Modifier, gap: Dp = FosTheme.space.s8, content: @Composable ColumnScope.() -> Unit) {
    FosCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(gap)) {
            Text(title.uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
            content()
        }
    }
}

@Composable
fun KeyValueRow(key: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(key, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        Text(value, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textPrimary)
    }
}

@Composable
fun Breadcrumb(parent: String, current: String, onBack: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
        FosButton(parent, onBack, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.ChevronLeft)
        Text("/   $current", style = FosTheme.typography.bodySmall, color = FosTheme.colors.textTertiary)
    }
}

/** Secondary button with a dropdown of options; null = "all". */
@Composable
fun <T> FilterMenu(
    title: StringResource,
    selected: T?,
    options: List<T>,
    label: @Composable (T) -> String,
    noneLabel: StringResource = Res.string.wo_all,
    /** false: a required choice (no "all" / "none" entry at the top of the menu). */
    allowNone: Boolean = true,
    onSelect: (T?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        FosButton(
            stringResource(title, selected?.let { label(it) } ?: stringResource(noneLabel)),
            { open = !open }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.ChevronDown,
        )
        androidx.compose.material3.DropdownMenu(open, { open = false }, containerColor = FosTheme.colors.bgSurface) {
            ((if (allowNone) listOf(null) else emptyList()) + options).forEach { o ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(if (o == null) stringResource(noneLabel) else label(o), style = FosTheme.typography.body) },
                    onClick = { onSelect(o); open = false },
                )
            }
        }
    }
}

/** Header + scrollable body + footer dialog (Figma: Workforce / dialogs). */
@Composable
fun WorkforceDialog(
    title: String,
    onDismiss: () -> Unit,
    width: Dp = 560.dp,
    footer: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        FosCard(Modifier.widthIn(max = width)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = FosTheme.typography.h3, color = FosTheme.colors.textPrimary)
                FosIconButton(FosIcons.Close, stringResource(Res.string.action_close), onDismiss, style = FosButtonStyle.Ghost)
            }
            FosDivider()
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s20),
                verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16),
                content = content,
            )
            FosDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s12), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.End)) {
                footer()
            }
        }
    }
}

/** Toggleable chip used for skill selection (Figma: ✓ selected / + available). */
@Composable
fun SelectableChip(text: String, selected: Boolean, onToggle: () -> Unit) {
    FosButton(
        text, onToggle, style = if (selected) FosButtonStyle.Primary else FosButtonStyle.Secondary, size = FosButtonSize.Small,
        icon = if (selected) FosIcons.Check else FosIcons.Plus,
    )
}

@Composable
fun roleLabel(role: Role): String = com.fieldos.core.roles.roleName(role)

@Composable
fun HeaderActions(content: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) { content() }
