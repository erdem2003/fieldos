package com.fieldos.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.fieldos.designsystem.component.FosCountBadge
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
import com.fieldos.core.notifications.OpenRequests
import com.fieldos.core.notifications.OpenTarget
import com.fieldos.core.notifications.RequestNotificationPermission
import com.fieldos.core.settings.AppPreferences
import com.fieldos.feature.approvals.ApprovalsScreen
import com.fieldos.feature.settings.MobileProfileScreen
import com.fieldos.feature.assistant.AssistantScreen
import com.fieldos.feature.assistant.AssistantViewModel
import com.fieldos.feature.vehicles.VehiclesScreen
import com.fieldos.feature.vehicles.VehiclesViewModel
import com.fieldos.feature.settings.SettingsScreen
import com.fieldos.feature.settings.SettingsViewModel
import com.fieldos.feature.reports.ReportsScreen
import com.fieldos.feature.reports.ReportsViewModel
import com.fieldos.feature.assets.AssetDetailScreen
import com.fieldos.feature.assets.AssetDetailViewModel
import com.fieldos.feature.assets.AssetsScreen
import com.fieldos.feature.assets.AssetsViewModel
import com.fieldos.feature.assets.MobileAssetScreen
import com.fieldos.feature.assets.ScanScreen
import com.fieldos.feature.messaging.ChatButton
import com.fieldos.feature.messaging.ChatListScreen
import com.fieldos.feature.messaging.ChatScreen
import com.fieldos.feature.messaging.MessagesScreen
import com.fieldos.feature.messaging.MessagesViewModel
import com.fieldos.feature.approvals.ApprovalsViewModel
import com.fieldos.feature.workorders.CreateWorkOrderViewModel
import com.fieldos.feature.workorders.CreateWorkOrderWizard
import com.fieldos.feature.workorders.TaskDetailScreen
import com.fieldos.feature.workorders.TaskDetailViewModel
import com.fieldos.feature.workorders.TaskListScreen
import com.fieldos.feature.workorders.TaskListViewModel
import com.fieldos.feature.workorders.WorkOrderDetailScreen
import com.fieldos.feature.workorders.WorkOrderDetailViewModel
import com.fieldos.feature.workorders.WorkOrderListScreen
import com.fieldos.feature.workorders.WorkOrderListViewModel
import com.fieldos.feature.dashboard.DashboardScreen
import com.fieldos.core.location.rememberLocationPermissionRequest
import com.fieldos.feature.location.LocationRationaleScreen
import com.fieldos.feature.location.LocationSharingViewModel
import com.fieldos.feature.location.LocationStrip
import com.fieldos.feature.map.OperationsMapScreen
import com.fieldos.feature.notifications.NotificationBell
import com.fieldos.feature.notifications.NotificationPanel
import com.fieldos.feature.notifications.NotificationsScreen
import com.fieldos.feature.notifications.NotificationsViewModel
import com.fieldos.feature.map.OperationsMapViewModel
import com.fieldos.feature.dashboard.DashboardViewModel
import com.fieldos.feature.workforce.EmployeeDetailScreen
import com.fieldos.feature.workforce.EmployeeDetailViewModel
import com.fieldos.feature.workforce.EmployeesScreen
import com.fieldos.feature.workforce.EmployeesViewModel
import com.fieldos.feature.workforce.TeamDetailScreen
import com.fieldos.feature.workforce.TeamDetailViewModel
import com.fieldos.feature.workforce.TeamsScreen
import com.fieldos.feature.workforce.TeamsViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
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
    // Customers get their own small app (Figma: Müşteri portalı), on phone and web alike.
    val session = koinInject<com.fieldos.core.session.SessionManager>().session.collectAsStateWithLifecycle().value
    val me = (session as? com.fieldos.core.session.SessionState.Ready)?.me
    if (me?.isCustomer == true) {
        com.fieldos.feature.customers.CustomerShell()
        return
    }
    // Technicians work from the field app (Bugün, Görevler, Tara, Harita, Profil); on a wide browser it
    // stays a phone-width column instead of the supervisors' web shell, whose pages they may not use.
    if (me?.usesFieldApp == true) {
        Box(Modifier.fillMaxSize().background(FosTheme.colors.bgCanvas), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 480.dp).fillMaxHeight()) { MobileShell() }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(FosTheme.colors.bgCanvas)) {
        when (val layout = shellLayoutFor(maxWidth)) {
            ShellLayout.Compact -> MobileShell()
            else -> WebShell(compactSidebar = layout == ShellLayout.Medium)
        }
    }
}

private const val WorkOrderDetailRoute = "workorders/{id}"
private const val TeamDetailRoute = "teams/{id}"
private const val EmployeeDetailRoute = "employees/{id}"
private const val AssetDetailRoute = "assets/{id}"
private const val StockItemRoute = "stock/{id}"

@Composable
private fun WebShell(compactSidebar: Boolean) {
    val nav = rememberNavController()
    val prefs = koinInject<AppPreferences>()
    val me = (koinInject<com.fieldos.core.session.SessionManager>().session.collectAsStateWithLifecycle().value as? com.fieldos.core.session.SessionState.Ready)?.me
    val visible = visibleDestinations(me)
    val start = remember { if (prefs.takeReopenSettings()) WebDestination.Settings else visible.first() }
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    // Detail pages keep their parent section highlighted in the sidebar.
    val current = when (route) {
        WorkOrderDetailRoute -> WebDestination.WorkOrders.name
        TeamDetailRoute -> WebDestination.Teams.name
        EmployeeDetailRoute -> WebDestination.Employees.name
        AssetDetailRoute -> WebDestination.Assets.name
        else -> route
    }
    var wizardOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxSize()) {
        // Unread chat messages next to "Mesajlar" (Figma: Dashboard sidebar).
        val chats = koinViewModel<MessagesViewModel>()
        val unread = chats.uiState.collectAsStateWithLifecycle().value.unreadTotal
        Sidebar(current, compactSidebar, visible, mapOf(WebDestination.Messages to unread)) { dest -> nav.navigateSingleTop(dest.name) }
        Box(Modifier.width(1.dp).fillMaxHeight().background(FosTheme.colors.borderDefault))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            val notifications = koinViewModel<NotificationsViewModel>()
            val ntf by notifications.uiState.collectAsStateWithLifecycle()
            var panelOpen by remember { mutableStateOf(false) }
            val searchRequest = koinInject<com.fieldos.feature.search.WorkOrderSearchRequest>()
            Topbar(
                onNewWorkOrder = { wizardOpen = true },
                onSearchHit = { hit ->
                    when (hit) {
                        is com.fieldos.feature.search.SearchHit.Job -> nav.navigate("workorders/${hit.workOrder.id}")
                        is com.fieldos.feature.search.SearchHit.Equipment -> nav.navigate("assets/${hit.asset.id}")
                        is com.fieldos.feature.search.SearchHit.TeamHit -> nav.navigate("teams/${hit.team.id}")
                        is com.fieldos.feature.search.SearchHit.Person -> nav.navigate("employees/${hit.member.uid}")
                    }
                },
                onAllWorkOrders = { q -> searchRequest.query.value = q; nav.navigateSingleTop(WebDestination.WorkOrders.name) },
            ) { NotificationBell(ntf.unread) { panelOpen = !panelOpen } }
            if (panelOpen) NotificationPanel(ntf, notifications, { panelOpen = false }) { id -> nav.navigate("workorders/$id") }
            NavHost(nav, startDestination = start.name, modifier = Modifier.weight(1f)) {
                WebDestination.entries.forEach { dest ->
                    composable(dest.name) {
                        when (dest) {
                            WebDestination.WorkOrders -> WorkOrderListScreen(koinViewModel<WorkOrderListViewModel>()) { id -> nav.navigate("workorders/$id") }
                            WebDestination.Dashboard -> DashboardScreen(
                                koinViewModel<DashboardViewModel>(),
                                onOpenWorkOrder = { nav.navigate("workorders/$it") },
                                onOpenTeam = { nav.navigate("teams/$it") },
                                onAllTeams = { nav.navigateSingleTop(WebDestination.Teams.name) },
                                onAllPending = { nav.navigateSingleTop(WebDestination.Approvals.name) },
                                onAssets = { nav.navigateSingleTop(WebDestination.Assets.name) },
                                onMessages = { nav.navigateSingleTop(WebDestination.Messages.name) },
                                onVehicles = { nav.navigateSingleTop(WebDestination.Vehicles.name) },
                            )
                            WebDestination.Settings -> SettingsScreen(koinViewModel<SettingsViewModel>())
                            WebDestination.Reports -> ReportsScreen(koinViewModel<ReportsViewModel>()) { nav.navigate("workorders/$it") }
                            WebDestination.Assistant -> AssistantScreen(koinViewModel<AssistantViewModel>(), onOpenWorkOrder = { nav.navigate("workorders/$it") })
                            WebDestination.Vehicles -> VehiclesScreen(koinViewModel<VehiclesViewModel>())
                            WebDestination.Stock -> com.fieldos.feature.stock.StockScreen(koinViewModel<com.fieldos.feature.stock.StockViewModel>()) { nav.navigate("stock/$it") }
                            WebDestination.Assets -> AssetsScreen(koinViewModel<AssetsViewModel>()) { nav.navigate("assets/$it") }
                            WebDestination.Messages -> MessagesScreen(koinViewModel<MessagesViewModel>()) { nav.navigate("workorders/$it") }
                            WebDestination.Approvals -> ApprovalsScreen(koinViewModel<ApprovalsViewModel>()) { nav.navigate("workorders/$it") }
                            WebDestination.OperationsMap -> OperationsMapScreen(koinViewModel<OperationsMapViewModel>()) { nav.navigate("workorders/$it") }
                            WebDestination.Teams -> TeamsScreen(koinViewModel<TeamsViewModel>()) { id -> nav.navigate("teams/$id") }
                            WebDestination.Employees -> EmployeesScreen(koinViewModel<EmployeesViewModel>()) { id -> nav.navigate("employees/$id") }
                        }
                    }
                }
                composable(WorkOrderDetailRoute) { entry ->
                    val id = entry.savedStateHandle.get<String>("id").orEmpty()
                    WorkOrderDetailScreen(koinViewModel<WorkOrderDetailViewModel> { parametersOf(id) }, onBack = { nav.popBackStack() })
                }
                composable(TeamDetailRoute) { entry ->
                    val id = entry.savedStateHandle.get<String>("id").orEmpty()
                    TeamDetailScreen(
                        koinViewModel<TeamDetailViewModel> { parametersOf(id) }, onBack = { nav.popBackStack() },
                        onOpenWorkOrder = { nav.navigate("workorders/$it") }, onOpenMember = { nav.navigate("employees/$it") },
                    )
                }
                composable(StockItemRoute) { entry ->
                    val id = entry.savedStateHandle.get<String>("id").orEmpty()
                    com.fieldos.feature.stock.StockItemScreen(koinViewModel<com.fieldos.feature.stock.StockViewModel>(), id) { nav.popBackStack() }
                }
                composable(AssetDetailRoute) { entry ->
                    val id = entry.savedStateHandle.get<String>("id").orEmpty()
                    AssetDetailScreen(
                        koinViewModel<AssetDetailViewModel>(key = "asset-$id") { parametersOf(id, false) }, koinViewModel<AssetsViewModel>(),
                        onBack = { nav.popBackStack() }, onOpenWorkOrder = { nav.navigate("workorders/$it") },
                    )
                }
                composable(EmployeeDetailRoute) { entry ->
                    val id = entry.savedStateHandle.get<String>("id").orEmpty()
                    EmployeeDetailScreen(
                        koinViewModel<EmployeeDetailViewModel> { parametersOf(id) }, onBack = { nav.popBackStack() },
                        onOpenWorkOrder = { nav.navigate("workorders/$it") },
                    )
                }
            }
        }
    }
    if (wizardOpen) {
        val wizard = koinViewModel<CreateWorkOrderViewModel>()
        val close = { wizardOpen = false; wizard.reset() }
        CreateWorkOrderWizard(wizard, onDismiss = close, onOpen = { id -> close(); nav.navigate("workorders/$id") })
    }
}

@Composable
private fun Sidebar(currentRoute: String?, compact: Boolean, visible: List<WebDestination>, counts: Map<WebDestination, Int>, onNavigate: (WebDestination) -> Unit) {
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
        if (!compact) SidebarCompany()
        NavGroup.entries.filter { g -> visible.any { it.group == g } }.forEach { group ->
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
            visible.filter { it.group == group }.forEach { dest ->
                val count = counts[dest] ?: 0
                FosNavItem(
                    dest.icon, stringResource(dest.label), currentRoute == dest.name, { onNavigate(dest) }, compact = compact,
                    trailing = if (count > 0 && !compact) ({ FosCountBadge(count) }) else null,
                )
            }
        }
        Spacer(Modifier.weight(1f).height(FosTheme.space.s24))
        WebDestination.entries.filter { it.group == null }.forEach { dest ->
            FosNavItem(dest.icon, stringResource(dest.label), currentRoute == dest.name, { onNavigate(dest) }, compact = compact)
        }
        if (!compact) SidebarUser { onNavigate(WebDestination.Settings) }
    }
}

/** Figma: Web · Dashboard sidebar — the company (one per account, so no switcher). */
@Composable
private fun SidebarCompany() {
    val api = koinInject<com.fieldos.core.settings.SettingsApi>()
    val org = androidx.compose.runtime.produceState<com.fieldos.core.settings.OrgSettings?>(null) { value = runCatching { api.org() }.getOrNull() }.value ?: return
    val c = FosTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(bottom = FosTheme.space.s8).background(c.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.md))
            .padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically,
    ) {
        com.fieldos.core.settings.OrgLogo(org.logoVersion, 28.dp)
        Text(org.name, Modifier.weight(1f), style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** Figma: Web · Dashboard sidebar — who is signed in; opens Settings. */
@Composable
private fun SidebarUser(onClick: () -> Unit) {
    val api = koinInject<com.fieldos.core.settings.SettingsApi>()
    val me = androidx.compose.runtime.produceState<com.fieldos.core.settings.Profile?>(null) { value = runCatching { api.profile() }.getOrNull() }.value ?: return
    val c = FosTheme.colors
    FosDivider(Modifier.padding(vertical = FosTheme.space.s8))
    Row(
        Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = FosTheme.space.s8, vertical = FosTheme.space.s4),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically,
    ) {
        com.fieldos.core.settings.MemberAvatar(me.uid, me.displayName, me.photoVersion)
        Column(Modifier.weight(1f)) {
            Text(me.displayName, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1)
            me.role?.let { Text(com.fieldos.feature.workforce.roleLabel(it), style = FosTheme.typography.caption, color = c.textTertiary, maxLines = 1) }
        }
    }
}

@Composable
private fun Topbar(onNewWorkOrder: () -> Unit, onSearchHit: (com.fieldos.feature.search.SearchHit) -> Unit, onAllWorkOrders: (String) -> Unit, bell: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(FosTheme.colors.bgSurface)) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(horizontal = FosTheme.space.s32),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            com.fieldos.feature.search.GlobalSearch(
                koinViewModel(), stringResource(Res.string.search_placeholder), Modifier.widthIn(max = 380.dp).weight(1f, fill = false),
                onOpen = onSearchHit, onAllWorkOrders = onAllWorkOrders,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                bell()
                FosButton(stringResource(Res.string.action_new_work_order), onClick = onNewWorkOrder, icon = FosIcons.Plus, size = FosButtonSize.Small)
            }
        }
        FosDivider()
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun MobileShell() {
    // Pushes (new task, SLA, messages) are only shown with this permission on Android 13+.
    RequestNotificationPermission()
    val prefs = koinInject<AppPreferences>()
    var selected by remember { mutableStateOf(if (prefs.takeReopenSettings()) MobileDestination.Profile else MobileDestination.Today) }
    var openTask by remember { mutableStateOf<String?>(null) }
    var showNotifications by remember { mutableStateOf(false) }
    // Chats: the list (from the tasks header) and an open conversation (from the list or a task).
    var showChats by remember { mutableStateOf(false) }
    var chatOpen by remember { mutableStateOf(false) }
    var scannedCode by remember { mutableStateOf<String?>(null) }
    var showAssistant by remember { mutableStateOf(false) }
    // Supervisor tools (assistant, team board) follow the role's permissions; the server checks them too.
    val me = (koinInject<com.fieldos.core.session.SessionManager>().session.collectAsStateWithLifecycle().value as? com.fieldos.core.session.SessionState.Ready)?.me
    val messages = koinViewModel<MessagesViewModel>()
    val msg by messages.uiState.collectAsStateWithLifecycle()
    val notifications = koinViewModel<NotificationsViewModel>()
    val ntf by notifications.uiState.collectAsStateWithLifecycle()
    val location = koinViewModel<LocationSharingViewModel>()
    val sharing by location.uiState.collectAsStateWithLifecycle()
    val askPermission = rememberLocationPermissionRequest(location::permissionResult)
    if (sharing.showRationale) {
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) { LocationRationaleScreen(onAllow = askPermission, onLater = location::decline) }
        return
    }
    // imePadding: the keyboard shrinks the screen instead of pushing it (chat composer, forms).
    // A tapped notification opens its job or chat.
    val openTarget by OpenRequests.target.collectAsStateWithLifecycle()
    LaunchedEffect(openTarget) {
        when (val t = openTarget) {
            is OpenTarget.WorkOrder -> { showChats = false; chatOpen = false; showNotifications = false; selected = MobileDestination.Tasks; openTask = t.id }
            is OpenTarget.Conversation -> { showNotifications = false; messages.open(t.id); chatOpen = true }
            null -> return@LaunchedEffect
        }
        OpenRequests.consume()
    }
    // System back steps out of the innermost open screen instead of leaving the app.
    val canGoBack = chatOpen || showChats || showNotifications || showAssistant || openTask != null || scannedCode != null
    BackHandler(enabled = canGoBack) {
        when {
            chatOpen -> { chatOpen = false; messages.open(null) }
            showChats -> showChats = false
            showNotifications -> showNotifications = false
            showAssistant -> showAssistant = false
            scannedCode != null -> scannedCode = null
            else -> openTask = null
        }
    }
    // Without the tab bar (open chat) the composer must also clear the system navigation bar.
    val bottomInsets = if (chatOpen) WindowInsets.ime.union(WindowInsets.navigationBars) else WindowInsets.ime
    Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(bottomInsets)) {
        LocationStrip(sharing, location::setPaused)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val taskId = openTask
            when {
                chatOpen -> ChatScreen(messages, onBack = { chatOpen = false; messages.open(null) }) { id ->
                    chatOpen = false; showChats = false; selected = MobileDestination.Tasks; openTask = id
                }
                showChats -> ChatListScreen(messages, onBack = { showChats = false }) { id -> messages.open(id); chatOpen = true }
                showNotifications -> NotificationsScreen(ntf, notifications, onBack = { showNotifications = false }) { id ->
                    showNotifications = false
                    selected = MobileDestination.Tasks
                    openTask = id
                }
                selected == MobileDestination.Tasks && taskId != null ->
                    TaskDetailScreen(
                        koinViewModel<TaskDetailViewModel>(key = "task-$taskId") { parametersOf(taskId) },
                        onBack = { openTask = null },
                        onChat = { messages.open("wo-$taskId"); chatOpen = true },
                    )
                selected == MobileDestination.Tasks -> {
                    val tasks = koinViewModel<TaskListViewModel>()
                    TaskListScreen(tasks, bell = {
                        ChatButton(msg.unreadTotal) { showChats = true }
                        NotificationBell(ntf.unread) { showNotifications = true }
                    }) { id -> openTask = id }
                }
                selected == MobileDestination.Scan -> scannedCode?.let { code ->
                    MobileAssetScreen(koinViewModel<AssetDetailViewModel>(key = "scan-$code") { parametersOf(code, true) }, onBack = { scannedCode = null })
                } ?: ScanScreen { scannedCode = it.trim() }
                selected == MobileDestination.Today -> com.fieldos.feature.today.TodayScreen(
                    koinViewModel<com.fieldos.feature.today.TodayViewModel>(),
                    sharing = sharing.policy?.reason,
                    actions = {
                        ChatButton(msg.unreadTotal) { showChats = true }
                        NotificationBell(ntf.unread) { showNotifications = true }
                    },
                    onOpen = { id -> selected = MobileDestination.Tasks; openTask = id },
                    onAllTasks = { selected = MobileDestination.Tasks },
                )
                selected == MobileDestination.Map -> com.fieldos.feature.map.MobileMapScreen(
                    koinViewModel<com.fieldos.feature.map.MobileMapViewModel>(),
                    sharing = sharing.policy?.reason,
                    onOpen = { id -> selected = MobileDestination.Tasks; openTask = id },
                )
                selected == MobileDestination.Profile && showAssistant -> com.fieldos.feature.assistant.AssistantScreen(
                    koinViewModel<com.fieldos.feature.assistant.AssistantViewModel>(),
                    onOpenWorkOrder = { id -> showAssistant = false; selected = MobileDestination.Tasks; openTask = id },
                    onBack = { showAssistant = false },
                )
                selected == MobileDestination.Profile -> if (me?.can("assistant.use") == true) {
                    val ai by koinViewModel<com.fieldos.feature.assistant.AssistantViewModel>().uiState.collectAsStateWithLifecycle()
                    MobileProfileScreen(
                        koinViewModel<SettingsViewModel>(), notifications, teamName = null,
                        aiUsage = if (ai.limit > 0) stringResource(Res.string.asst_mobile_usage, ai.used, ai.limit) else null,
                        onAssistant = { showAssistant = true },
                    )
                } else MobileProfileScreen(koinViewModel<SettingsViewModel>(), notifications, teamName = null)
            }
        }
        // A conversation is full screen (Figma: Mobile · Ekip sohbeti).
        // The keyboard needs the room (completion form, chat); the tab bar returns when it closes.
        val keyboardOpen = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
        if (!chatOpen && !keyboardOpen) FosMobileTabBar(
            tabs = MobileDestination.entries.map { FosTab(it.icon, stringResource(it.label), it.primary) },
            selectedIndex = selected.ordinal,
            onSelect = { selected = MobileDestination.entries[it] },
        )
    }
}

/** Sidebar navigation: always the section's own page (not a detail opened from it earlier). */
private fun NavHostController.navigateSingleTop(route: String) = navigate(route) {
    launchSingleTop = true
    popUpTo(graph.startDestinationId)
}
