package com.fieldos.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.fieldos.designsystem.component.FosButton
import com.fieldos.designsystem.component.FosButtonSize
import com.fieldos.designsystem.component.FosDivider
import com.fieldos.designsystem.component.FosIconButton
import com.fieldos.designsystem.component.FosMobileTabBar
import com.fieldos.designsystem.component.FosNavItem
import com.fieldos.designsystem.component.FosSearchField
import com.fieldos.designsystem.component.FosTab
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.gallery.ComponentGalleryScreen
import com.fieldos.feature.placeholder.PlaceholderScreen
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Window size classes from DESIGN_SYSTEM.md → Responsive shells. */
enum class ShellLayout { Expanded, Medium, Compact }

fun shellLayoutFor(width: Dp): ShellLayout = when {
    width >= 1280.dp -> ShellLayout.Expanded
    width >= 840.dp -> ShellLayout.Medium
    else -> ShellLayout.Compact
}

@Composable
fun AppShell() {
    BoxWithConstraints(Modifier.fillMaxSize().background(FosTheme.colors.bgCanvas)) {
        when (val layout = shellLayoutFor(maxWidth)) {
            ShellLayout.Compact -> MobileShell()
            else -> WebShell(compactSidebar = layout == ShellLayout.Medium)
        }
    }
}

@Composable
private fun WebShell(compactSidebar: Boolean) {
    val nav = rememberNavController()
    val current = nav.currentBackStackEntryAsState().value?.destination?.route
    Row(Modifier.fillMaxSize()) {
        Sidebar(current, compactSidebar) { dest -> nav.navigateSingleTop(dest.name) }
        Box(Modifier.width(1.dp).fillMaxHeight().background(FosTheme.colors.borderDefault))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Topbar()
            NavHost(nav, startDestination = WebDestination.Components.name, modifier = Modifier.weight(1f)) {
                WebDestination.entries.forEach { dest ->
                    composable(dest.name) {
                        if (dest == WebDestination.Components) ComponentGalleryScreen()
                        else PlaceholderScreen(stringResource(dest.label))
                    }
                }
            }
        }
    }
}

@Composable
private fun Sidebar(currentRoute: String?, compact: Boolean, onNavigate: (WebDestination) -> Unit) {
    val c = FosTheme.colors
    Column(
        Modifier.fillMaxHeight().width(if (compact) 64.dp else 248.dp).background(c.bgSurface)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (compact) FosTheme.space.s8 else FosTheme.space.s12, vertical = FosTheme.space.s20),
        verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2),
        horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Row(
            Modifier.padding(start = if (compact) 0.dp else FosTheme.space.s8, bottom = FosTheme.space.s16),
            horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(26.dp).background(c.bgBrand, RoundedCornerShape(FosTheme.radius.md)), contentAlignment = Alignment.Center) {
                Text("F", style = FosTheme.typography.title, color = c.textOnBrand)
            }
            if (!compact) Text(stringResource(Res.string.app_name), style = FosTheme.typography.h3, color = c.textPrimary)
        }
        NavGroup.entries.forEach { group ->
            if (!compact) {
                Text(
                    stringResource(group.title).uppercase(),
                    style = FosTheme.typography.overline,
                    color = c.textTertiary,
                    modifier = Modifier.padding(start = FosTheme.space.s12, top = FosTheme.space.s16, bottom = FosTheme.space.s4),
                )
            } else {
                Spacer(Modifier.height(FosTheme.space.s12))
            }
            WebDestination.entries.filter { it.group == group }.forEach { dest ->
                FosNavItem(dest.icon, stringResource(dest.label), currentRoute == dest.name, { onNavigate(dest) }, compact = compact)
            }
        }
        Spacer(Modifier.weight(1f).height(FosTheme.space.s24))
        WebDestination.entries.filter { it.group == null }.forEach { dest ->
            FosNavItem(dest.icon, stringResource(dest.label), currentRoute == dest.name, { onNavigate(dest) }, compact = compact)
        }
    }
}

@Composable
private fun Topbar() {
    var query by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().background(FosTheme.colors.bgSurface)) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(horizontal = FosTheme.space.s32),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FosSearchField(query, { query = it }, stringResource(Res.string.search_placeholder), Modifier.widthIn(max = 380.dp).weight(1f, fill = false))
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                FosIconButton(FosIcons.Bell, contentDescription = stringResource(Res.string.notifications), onClick = {})
                FosButton(stringResource(Res.string.action_new_work_order), onClick = {}, icon = FosIcons.Plus, size = FosButtonSize.Small)
            }
        }
        FosDivider()
    }
}

@Composable
private fun MobileShell() {
    var selected by remember { mutableStateOf(MobileDestination.Today) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (selected == MobileDestination.Profile) ComponentGalleryScreen()
            else PlaceholderScreen(stringResource(selected.label))
        }
        FosMobileTabBar(
            tabs = MobileDestination.entries.map { FosTab(it.icon, stringResource(it.label), it.primary) },
            selectedIndex = selected.ordinal,
            onSelect = { selected = MobileDestination.entries[it] },
        )
    }
}

private fun NavHostController.navigateSingleTop(route: String) = navigate(route) {
    launchSingleTop = true
    popUpTo(graph.startDestinationId) { saveState = true }
    restoreState = true
}
