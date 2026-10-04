package com.fieldos.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.theme.FosColors
import com.fieldos.designsystem.theme.FosTheme
import org.jetbrains.compose.resources.DrawableResource

enum class FosButtonStyle { Primary, Secondary, Danger, Ghost }
enum class FosButtonSize { Medium, Small }

private data class ButtonColors(val bg: Color, val border: Color?, val content: Color)

private fun FosColors.button(style: FosButtonStyle, enabled: Boolean, hovered: Boolean): ButtonColors = when {
    !enabled -> ButtonColors(
        if (style == FosButtonStyle.Ghost) Color.Transparent else bgDisabled,
        if (style == FosButtonStyle.Secondary || style == FosButtonStyle.Danger) borderDefault else null,
        textDisabled,
    )
    style == FosButtonStyle.Primary -> ButtonColors(if (hovered) bgBrandHover else bgBrand, null, textOnBrand)
    style == FosButtonStyle.Secondary -> ButtonColors(if (hovered) bgSurfaceSubtle else bgSurface, if (hovered) borderStrong else borderDefault, textPrimary)
    style == FosButtonStyle.Danger -> ButtonColors(if (hovered) bgDangerSubtle else bgSurface, borderDanger, textDanger)
    else -> ButtonColors(if (hovered) bgBrandSubtle else Color.Transparent, null, textBrand)
}

/**
 * Figma: Buttons / Button and Button Ghost. Medium = 44dp (mobile touch target), Small = 34dp (dense web).
 * Hover and keyboard focus states are derived from the interaction source.
 */
@Composable
fun FosButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: FosButtonStyle = FosButtonStyle.Primary,
    size: FosButtonSize = FosButtonSize.Medium,
    icon: DrawableResource? = null,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val c = FosTheme.colors.button(style, enabled, hovered)
    val shape = RoundedCornerShape(FosTheme.radius.md)
    val medium = size == FosButtonSize.Medium

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = if (medium) 44.dp else 34.dp)
            .then(if (focused) Modifier.border(FosTheme.stroke.focus, FosTheme.colors.borderFocus, shape) else Modifier)
            .clip(shape)
            .background(c.bg)
            .then(if (c.border != null && !focused) Modifier.border(FosTheme.stroke.default, c.border, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (medium) FosTheme.space.s16 else FosTheme.space.s12, vertical = if (medium) FosTheme.space.s12 else FosTheme.space.s8),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) FosIcon(icon, tint = c.content, size = if (medium) 18.dp else 16.dp)
        Text(text, style = if (medium) FosTheme.typography.button else FosTheme.typography.buttonSmall, color = c.content, maxLines = 1)
    }
}

/** Figma: Buttons / Icon Button. Always provide [contentDescription]. */
@Composable
fun FosIconButton(
    icon: DrawableResource,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: FosButtonStyle = FosButtonStyle.Secondary,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val c = FosTheme.colors.button(style, enabled, hovered)
    val shape = RoundedCornerShape(FosTheme.radius.md)
    Row(
        modifier = modifier
            .clip(shape)
            .background(c.bg)
            .then(if (c.border != null) Modifier.border(FosTheme.stroke.default, c.border, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(FosTheme.space.s8),
    ) {
        FosIcon(icon, tint = c.content, contentDescription = contentDescription)
    }
}
