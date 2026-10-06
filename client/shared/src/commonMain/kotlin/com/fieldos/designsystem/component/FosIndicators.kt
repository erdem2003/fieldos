package com.fieldos.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource

enum class FosBadgeTone { Neutral, Brand, Critical, Warning, Success }

/** Figma: Badges & Indicators / Badge. Status is always text + optional dot, never color alone. */
@Composable
fun FosBadge(text: String, tone: FosBadgeTone, modifier: Modifier = Modifier, showDot: Boolean = true) {
    val c = FosTheme.colors
    val (bg, fg, dot) = when (tone) {
        FosBadgeTone.Neutral -> Triple(c.bgSurfaceSubtle, c.textSecondary, c.iconMuted)
        FosBadgeTone.Brand -> Triple(c.bgBrandSubtle, c.textBrand, c.iconBrand)
        FosBadgeTone.Critical -> Triple(c.bgDangerSubtle, c.textDanger, c.priorityCritical)
        FosBadgeTone.Warning -> Triple(c.bgWarningSubtle, c.textWarning, c.priorityHigh)
        FosBadgeTone.Success -> Triple(c.bgSuccessSubtle, c.textSuccess, c.statusSuccess)
    }
    val shape = RoundedCornerShape(FosTheme.radius.sm)
    Row(
        modifier = modifier
            .background(bg, shape)
            .then(if (tone == FosBadgeTone.Neutral) Modifier.border(FosTheme.stroke.default, c.borderDefault, shape) else Modifier)
            .padding(horizontal = FosTheme.space.s8, vertical = FosTheme.space.s2),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showDot) Box(Modifier.size(6.dp).background(dot, CircleShape))
        Text(text, style = FosTheme.typography.caption.copy(fontWeight = FontWeight.Medium), color = fg, maxLines = 1)
    }
}

/** Maps a work order status to the badge tone used across the product. */
fun WorkOrderStatus.badgeTone(): FosBadgeTone = when (this) {
    WorkOrderStatus.CREATED, WorkOrderStatus.ASSIGNED, WorkOrderStatus.CANCELLED -> FosBadgeTone.Neutral
    WorkOrderStatus.ACCEPTED, WorkOrderStatus.ON_THE_WAY -> FosBadgeTone.Brand
    WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.COMPLETED -> FosBadgeTone.Success
    WorkOrderStatus.PENDING_REVIEW -> FosBadgeTone.Warning
    WorkOrderStatus.BLOCKED, WorkOrderStatus.REJECTED -> FosBadgeTone.Critical
}

@Composable
fun WorkOrderStatus.label(): String = stringResource(
    when (this) {
        WorkOrderStatus.CREATED -> Res.string.status_created
        WorkOrderStatus.ASSIGNED -> Res.string.status_assigned
        WorkOrderStatus.ACCEPTED -> Res.string.status_accepted
        WorkOrderStatus.ON_THE_WAY -> Res.string.status_on_the_way
        WorkOrderStatus.IN_PROGRESS -> Res.string.status_in_progress
        WorkOrderStatus.PENDING_REVIEW -> Res.string.status_pending_review
        WorkOrderStatus.COMPLETED -> Res.string.status_completed
        WorkOrderStatus.CANCELLED -> Res.string.status_cancelled
        WorkOrderStatus.REJECTED -> Res.string.status_rejected
        WorkOrderStatus.BLOCKED -> Res.string.status_blocked
    },
)

@Composable
fun FosStatusBadge(status: WorkOrderStatus, modifier: Modifier = Modifier) =
    FosBadge(status.label(), status.badgeTone(), modifier)

@Composable
fun Priority.color(): Color = when (this) {
    Priority.CRITICAL -> FosTheme.colors.priorityCritical
    Priority.HIGH -> FosTheme.colors.priorityHigh
    Priority.MEDIUM -> FosTheme.colors.priorityMedium
    Priority.LOW -> FosTheme.colors.priorityLow
}

@Composable
fun Priority.label(): String = stringResource(
    when (this) {
        Priority.CRITICAL -> Res.string.priority_critical
        Priority.HIGH -> Res.string.priority_high
        Priority.MEDIUM -> Res.string.priority_medium
        Priority.LOW -> Res.string.priority_low
    },
)

/** Figma: Badges & Indicators / Priority. */
@Composable
fun FosPriority(priority: Priority, modifier: Modifier = Modifier) {
    val text = when (priority) {
        Priority.CRITICAL -> FosTheme.colors.textDanger
        Priority.HIGH -> FosTheme.colors.textWarning
        Priority.MEDIUM -> FosTheme.colors.textBrand
        Priority.LOW -> FosTheme.colors.textSecondary
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(priority.color(), CircleShape))
        Text(priority.label(), style = FosTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), color = text)
    }
}

enum class FosAvatarSize(val dp: Dp) { Small(24.dp), Medium(32.dp), Large(40.dp), XLarge(72.dp) }

/** Figma: Badges & Indicators / Avatar. */
@Composable
fun FosAvatar(initials: String, modifier: Modifier = Modifier, size: FosAvatarSize = FosAvatarSize.Medium, brand: Boolean = true) {
    val c = FosTheme.colors
    Box(
        modifier = modifier
            .size(size.dp)
            .border(2.dp, c.bgSurface, CircleShape)
            .padding(1.dp)
            .background(if (brand) c.bgBrand else c.bgBrandSubtle, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val style = when (size) {
            FosAvatarSize.XLarge -> FosTheme.typography.h3
            FosAvatarSize.Large -> FosTheme.typography.bodySmall
            else -> FosTheme.typography.caption
        }
        Text(initials, style = style.copy(fontWeight = FontWeight.SemiBold), color = if (brand) c.textOnBrand else c.textBrand)
    }
}

/** Overlapping avatars for team members. */
@Composable
fun FosAvatarStack(initials: List<String>, modifier: Modifier = Modifier, size: FosAvatarSize = FosAvatarSize.Medium) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
        // First member on top, as in the Figma team stacks.
        initials.forEachIndexed { i, it -> FosAvatar(it, Modifier.zIndex((initials.size - i).toFloat()), size = size) }
    }
}

/** Figma: Badges & Indicators / Count Badge. */
@Composable
fun FosCountBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.background(FosTheme.colors.bgBrand, CircleShape).padding(horizontal = FosTheme.space.s8, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(count.toString(), style = FosTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold), color = FosTheme.colors.textOnBrand)
    }
}
