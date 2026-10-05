package com.fieldos.feature.location

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.fieldos.core.location.SharingReason
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.durationText
import com.fieldos.feature.workorders.rememberNow
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime

/** Figma: Canlı konum / green “sharing” or orange “paused” strip above the task screens. */
@OptIn(ExperimentalTime::class)
@Composable
fun LocationStrip(state: LocationSharingState, onPause: (Boolean) -> Unit) {
    val reason = state.strip ?: return
    val c = FosTheme.colors
    val paused = reason == SharingReason.Paused
    val now = rememberNow().value
    Row(
        Modifier.fillMaxWidth().background(if (paused) c.bgWarningSubtle else c.bgSuccessSubtle).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s8),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(if (paused) c.priorityHigh else c.statusSuccess, CircleShape))
        Text(
            if (paused) stringResource(Res.string.loc_paused, state.policy?.pausedAt?.let { durationText(now - it) } ?: "")
            else stringResource(Res.string.loc_sharing_no_shift),
            Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = if (paused) c.textWarning else c.textSuccess,
        )
        Text(
            stringResource(if (paused) Res.string.loc_resume else Res.string.loc_pause),
            Modifier.clickable(enabled = !state.busy, role = Role.Button) { onPause(!paused) }.padding(FosTheme.space.s4),
            style = FosTheme.typography.bodyStrong, color = c.textBrand,
        )
    }
}

/** Figma: Canlı konum / Mobile · Konum izni. Shown before the system permission prompt. */
@Composable
fun LocationRationaleScreen(onAllow: () -> Unit, onLater: () -> Unit) {
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().background(c.bgCanvas)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s32),
            verticalArrangement = Arrangement.spacedBy(FosTheme.space.s20),
        ) {
            Box(Modifier.size(56.dp).background(c.bgBrandSubtle, CircleShape), contentAlignment = Alignment.Center) {
                FosIcon(FosIcons.Pin, c.iconBrand, size = 28.dp)
            }
            Text(stringResource(Res.string.loc_perm_title), style = FosTheme.typography.h1, color = c.textPrimary)
            Text(stringResource(Res.string.loc_perm_body), style = FosTheme.typography.body, color = c.textSecondary)
            FosCard(Modifier.fillMaxWidth()) {
                listOf<Pair<StringResource, StringResource>>(
                    Res.string.loc_perm_when to Res.string.loc_perm_when_body,
                    Res.string.loc_perm_who to Res.string.loc_perm_who_body,
                    Res.string.loc_perm_how to Res.string.loc_perm_how_body,
                    Res.string.loc_perm_control to Res.string.loc_perm_control_body,
                ).forEachIndexed { i, (title, body) ->
                    if (i > 0) FosDivider()
                    Column(Modifier.padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
                        Text(stringResource(title), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                        Text(stringResource(body), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Text(stringResource(Res.string.loc_perm_hint), style = FosTheme.typography.caption, color = c.textTertiary)
            FosButton(stringResource(Res.string.loc_perm_allow), onAllow, Modifier.fillMaxWidth(), icon = FosIcons.Pin)
            FosButton(stringResource(Res.string.loc_perm_later), onLater, Modifier.fillMaxWidth(), style = FosButtonStyle.Ghost)
        }
    }
}
