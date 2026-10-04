package com.fieldos.app

import com.fieldos.designsystem.icon.FosIcons
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

enum class NavGroup(val title: StringResource) {
    Operations(Res.string.nav_group_operations),
    Resources(Res.string.nav_group_resources),
    Intelligence(Res.string.nav_group_intelligence),
}

/** Web/tablet information architecture (docs/INFORMATION_ARCHITECTURE.md). */
enum class WebDestination(val icon: DrawableResource, val label: StringResource, val group: NavGroup?) {
    Dashboard(FosIcons.Grid, Res.string.nav_dashboard, NavGroup.Operations),
    OperationsMap(FosIcons.Map, Res.string.nav_operations_map, NavGroup.Operations),
    WorkOrders(FosIcons.List, Res.string.nav_work_orders, NavGroup.Operations),
    Approvals(FosIcons.Inbox, Res.string.nav_approvals, NavGroup.Operations),
    Messages(FosIcons.Message, Res.string.nav_messages, NavGroup.Operations),
    Teams(FosIcons.Users, Res.string.nav_teams, NavGroup.Resources),
    Employees(FosIcons.User, Res.string.nav_employees, NavGroup.Resources),
    Assets(FosIcons.Box, Res.string.nav_assets, NavGroup.Resources),
    Vehicles(FosIcons.Truck, Res.string.nav_vehicles, NavGroup.Resources),
    Assistant(FosIcons.Sparkle, Res.string.nav_ai_assistant, NavGroup.Intelligence),
    Reports(FosIcons.Chart, Res.string.nav_reports, NavGroup.Intelligence),
    Settings(FosIcons.Settings, Res.string.nav_settings, null),
    Components(FosIcons.Layers, Res.string.nav_components, null),
}

/** Mobile (field technician) information architecture. */
enum class MobileDestination(val icon: DrawableResource, val label: StringResource, val primary: Boolean = false) {
    Today(FosIcons.Home, Res.string.tab_today),
    Tasks(FosIcons.List, Res.string.tab_tasks),
    Scan(FosIcons.Scan, Res.string.tab_scan, primary = true),
    Map(FosIcons.Map, Res.string.tab_map),
    Profile(FosIcons.User, Res.string.tab_profile),
}
