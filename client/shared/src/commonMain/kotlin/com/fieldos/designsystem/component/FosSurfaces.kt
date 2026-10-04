package com.fieldos.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme

/** Bordered, shadowless surface used for cards and list containers (radius lg, 1dp border). */
@Composable
fun FosCard(
    modifier: Modifier = Modifier,
    borderColor: Color = FosTheme.colors.borderDefault,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(FosTheme.radius.lg)
    Column(
        modifier.background(FosTheme.colors.bgSurface, shape).border(FosTheme.stroke.default, borderColor, shape),
        content = content,
    )
}

/** 1dp hairline divider. */
@Composable
fun FosDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(FosTheme.colors.borderDefault))
}

enum class FosKpiTone { Default, Critical, Success }

/** Figma: Data Display / KPI Cell. A value always ships with context ([delta]). */
@Composable
fun RowScope.FosKpiCell(label: String, value: String, delta: String, tone: FosKpiTone = FosKpiTone.Default) {
    val c = FosTheme.colors
    Column(
        Modifier.weight(1f).padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16),
        verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4),
    ) {
        Text(label, style = FosTheme.typography.bodySmall, color = c.textSecondary)
        Text(value, style = FosTheme.typography.kpi, color = if (tone == FosKpiTone.Critical) c.textDanger else c.textPrimary)
        Text(delta, style = FosTheme.typography.caption, color = when (tone) {
            FosKpiTone.Default -> c.textTertiary
            FosKpiTone.Critical -> c.textDanger
            FosKpiTone.Success -> c.textSuccess
        })
    }
}

enum class FosStateType { Empty, Error, Offline }

/** Figma: Feedback States / State Block. Copy must tell the user what to do next. */
@Composable
fun FosStateBlock(
    type: FosStateType,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = FosTheme.colors
    val (icon, tint, bg) = when (type) {
        FosStateType.Empty -> Triple(FosIcons.List, c.iconMuted, c.bgSurfaceSubtle)
        FosStateType.Error -> Triple(FosIcons.Alert, c.priorityCritical, c.bgDangerSubtle)
        FosStateType.Offline -> Triple(FosIcons.WifiOff, c.priorityHigh, c.bgWarningSubtle)
    }
    FosCard(modifier.widthIn(max = 420.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s40),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
        ) {
            Box(Modifier.size(48.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) { FosIcon(icon, tint, size = 22.dp) }
            Text(title, style = FosTheme.typography.title, color = c.textPrimary, textAlign = TextAlign.Center)
            Text(description, style = FosTheme.typography.bodySmall, color = c.textSecondary, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), content = actions)
        }
    }
}

/** Figma: Feedback States / State Block, Loading variant (skeleton rows instead of a spinner). */
@Composable
fun FosSkeletonList(rows: Int = 4, modifier: Modifier = Modifier) {
    val track = FosTheme.colors.trackDefault
    val shape = RoundedCornerShape(3.dp)
    FosCard(modifier) {
        Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            repeat(rows) { i ->
                Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    Box(Modifier.size(64.dp, 10.dp).background(track, shape))
                    Box(Modifier.size(listOf(260, 220, 240, 200)[i % 4].dp, 14.dp).background(track, shape))
                    Box(Modifier.size(180.dp, 10.dp).background(track, shape))
                }
            }
        }
    }
}

enum class FosBannerTone { Offline, Info, Error }

/** Figma: Feedback States / Banner. */
@Composable
fun FosBanner(message: String, tone: FosBannerTone, modifier: Modifier = Modifier) {
    val c = FosTheme.colors
    val (icon, tint, bg) = when (tone) {
        FosBannerTone.Offline -> Triple(FosIcons.WifiOff, c.priorityHigh, c.bgWarningSubtle)
        FosBannerTone.Info -> Triple(FosIcons.Sync, c.iconBrand, c.bgBrandSubtle)
        FosBannerTone.Error -> Triple(FosIcons.Alert, c.priorityCritical, c.bgDangerSubtle)
    }
    Row(
        modifier.fillMaxWidth().background(bg).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s8),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FosIcon(icon, tint, size = 16.dp)
        Text(message, style = FosTheme.typography.bodySmall, color = c.textPrimary)
    }
}
