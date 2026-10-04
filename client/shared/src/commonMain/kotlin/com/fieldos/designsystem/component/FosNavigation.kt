package com.fieldos.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.theme.FosTheme
import org.jetbrains.compose.resources.DrawableResource

/**
 * Figma: Navigation / Nav Item. Web sidebar entry. In [compact] mode (840–1279dp) only the icon is
 * shown and [label] becomes its accessible name.
 */
@Composable
fun FosNavItem(
    icon: DrawableResource,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    compact: Boolean = false,
) {
    val c = FosTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(FosTheme.radius.md)
    Row(
        modifier
            .then(if (compact) Modifier else Modifier.fillMaxWidth())
            .background(if (selected) c.bgBrandSubtle else if (hovered) c.bgSurfaceSubtle else Color.Transparent, shape)
            .then(if (focused) Modifier.border(FosTheme.stroke.focus, c.borderFocus, shape) else Modifier)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
            .padding(horizontal = if (compact) FosTheme.space.s8 else FosTheme.space.s12, vertical = FosTheme.space.s8),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FosIcon(icon, tint = if (selected) c.iconBrand else c.textSecondary, size = 18.dp, contentDescription = if (compact) label else null)
        if (!compact) {
            Text(
                label,
                style = FosTheme.typography.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                color = if (selected) c.textBrand else c.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            trailing?.invoke()
        }
    }
}

data class FosTab(val icon: DrawableResource, val label: String, val primary: Boolean = false)

/** Figma: Navigation / Mobile Tab Bar. The [FosTab.primary] tab (QR scan) is rendered as a filled action. */
@Composable
fun FosMobileTabBar(tabs: List<FosTab>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = FosTheme.colors
    Column(modifier.fillMaxWidth().background(c.bgSurface)) {
        FosDivider()
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = FosTheme.space.s8, vertical = FosTheme.space.s4)) {
            tabs.forEachIndexed { index, tab ->
                val selected = index == selectedIndex
                Column(
                    Modifier.weight(1f)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) })
                        .padding(vertical = FosTheme.space.s4),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4),
                ) {
                    if (tab.primary) {
                        Box(Modifier.background(c.bgBrand, RoundedCornerShape(FosTheme.radius.lg)).padding(FosTheme.space.s8)) {
                            FosIcon(tab.icon, tint = c.iconOnBrand, size = 22.dp)
                        }
                    } else {
                        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                            FosIcon(tab.icon, tint = if (selected) c.iconBrand else c.iconMuted, size = 22.dp)
                        }
                    }
                    Text(
                        tab.label,
                        style = FosTheme.typography.caption.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (selected) c.textBrand else c.textTertiary,
                    )
                }
            }
        }
    }
}
