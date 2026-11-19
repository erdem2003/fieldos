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
/** [permission]: the page is shown only to people whose role has it (null = everyone). */
enum class WebDestination(val icon: DrawableResource, val label: StringResource, val group: NavGroup?, val permission: String? = null) {
    Dashboard(FosIcons.Grid, Res.string.nav_dashboard, NavGroup.Operations, "dashboard.view"),
    OperationsMap(FosIcons.Map, Res.string.nav_operations_map, NavGroup.Operations, "location.view"),
    WorkOrders(FosIcons.List, Res.string.nav_work_orders, NavGroup.Operations, "workorders.view"),
    Approvals(FosIcons.Inbox, Res.string.nav_approvals, NavGroup.Operations, "workorders.approve"),
    Messages(FosIcons.Message, Res.string.nav_messages, NavGroup.Operations, "messages.use"),
    Teams(FosIcons.Users, Res.string.nav_teams, NavGroup.Resources, "teams.view"),
    Employees(FosIcons.User, Res.string.nav_employees, NavGroup.Resources, "employees.view"),
    Assets(FosIcons.Box, Res.string.nav_assets, NavGroup.Resources, "assets.view"),
    Vehicles(FosIcons.Truck, Res.string.nav_vehicles, NavGroup.Resources, "vehicles.view"),
    Stock(FosIcons.Box, Res.string.nav_stock, NavGroup.Resources, "stock.view"),
    Assistant(FosIcons.Sparkle, Res.string.nav_ai_assistant, NavGroup.Intelligence, "assistant.use"),
    Reports(FosIcons.Chart, Res.string.nav_reports, NavGroup.Intelligence, "reports.view"),
    Settings(FosIcons.Settings, Res.string.nav_settings, null),
}

/** Pages [me] may open, in sidebar order. */
fun visibleDestinations(me: com.fieldos.core.session.Me?): List<WebDestination> =
    WebDestination.entries.filter { it.permission == null || me?.can(it.permission) == true }

/** Mobile (field technician) information architecture. */
enum class MobileDestination(val icon: DrawableResource, val label: StringResource, val primary: Boolean = false) {
    Today(FosIcons.Home, Res.string.tab_today),
    Tasks(FosIcons.List, Res.string.tab_tasks),
    Scan(FosIcons.Scan, Res.string.tab_scan, primary = true),
    Map(FosIcons.Map, Res.string.tab_map),
    Profile(FosIcons.User, Res.string.tab_profile),
}
