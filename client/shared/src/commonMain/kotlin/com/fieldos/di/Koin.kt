package com.fieldos.di

import com.fieldos.core.config.ClientConfig
import com.fieldos.core.network.ApiClient
import com.fieldos.core.session.SessionManager
import com.fieldos.feature.auth.AuthFlowViewModel
import com.fieldos.feature.auth.AuthScreen
import com.fieldos.feature.auth.HttpOnboardingApi
import com.fieldos.feature.auth.OnboardingApi
import com.fieldos.core.workorders.HttpWorkOrdersApi
import com.fieldos.core.workorders.WorkOrdersApi
import com.fieldos.feature.workorders.CreateWorkOrderViewModel
import com.fieldos.feature.workorders.TaskDetailViewModel
import com.fieldos.feature.workorders.TaskListViewModel
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.WorkOrderDetailViewModel
import com.fieldos.feature.workorders.WorkOrderListViewModel
import com.fieldos.feature.workorders.WorkforceDirectory
import com.fieldos.core.workforce.HttpWorkforceApi
import com.fieldos.core.dashboard.DashboardApi
import com.fieldos.core.location.HttpLocationApi
import com.fieldos.core.location.LocationApi
import com.fieldos.feature.map.OperationsMapViewModel
import com.fieldos.feature.location.LocationSharingViewModel
import com.fieldos.core.notifications.HttpNotificationsApi
import com.fieldos.core.notifications.NotificationsApi
import com.fieldos.core.notifications.PushRegistration
import com.fieldos.core.realtime.LiveUpdates
import com.fieldos.feature.notifications.NotificationsViewModel
import com.fieldos.core.dashboard.HttpDashboardApi
import com.fieldos.feature.dashboard.DashboardViewModel
import com.fieldos.feature.approvals.ApprovalsViewModel
import com.fieldos.core.messaging.HttpMessagingApi
import com.fieldos.core.assets.AssetsApi
import com.fieldos.core.reports.HttpReportsApi
import com.fieldos.core.reports.ReportsApi
import com.fieldos.feature.reports.ReportsViewModel
import com.fieldos.core.assets.HttpAssetsApi
import com.fieldos.feature.assets.AssetDetailViewModel
import com.fieldos.feature.assets.AssetsViewModel
import com.fieldos.core.messaging.MessagingApi
import com.fieldos.core.session.SessionState
import com.fieldos.feature.messaging.MessagesViewModel
import com.fieldos.core.workforce.WorkforceApi
import com.fieldos.feature.workforce.EmployeeDetailViewModel
import com.fieldos.feature.workforce.EmployeesViewModel
import com.fieldos.feature.workforce.TeamDetailViewModel
import com.fieldos.feature.workforce.TeamsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.KoinAppDeclaration
import org.koin.dsl.module
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Bindings that differ per platform (auth adapter, HTTP engine, session storage). */
expect fun platformModule(): Module

@OptIn(ExperimentalTime::class)
val coreModule = module {
    single<() -> Long> { { Clock.System.now().toEpochMilliseconds() } }
    single { ApiClient(ClientConfig.API_BASE_URL, get(), get()) }
    single { SessionManager(get(), get(), CoroutineScope(SupervisorJob())) }
    single<OnboardingApi> { HttpOnboardingApi(get()) }
    viewModel { (initial: AuthScreen) -> AuthFlowViewModel(get(), get(), get(), initial) }

    single<WorkOrdersApi> { HttpWorkOrdersApi(get()) }
    single { WorkforceDirectory(get()) }
    single { WorkOrderChanges() }
    single { com.fieldos.feature.search.WorkOrderSearchRequest() }
    viewModel { WorkOrderListViewModel(get(), get(), get(), get()) }
    viewModel { com.fieldos.feature.search.GlobalSearchViewModel(get(), get(), get()) }
    viewModel { (id: String) -> WorkOrderDetailViewModel(id, get(), get(), get(), get(), get(), get(), get()) }
    viewModel { (id: String) -> com.fieldos.feature.inspections.CompletionViewModel(id, get(), get(), get()) }
    viewModel { com.fieldos.feature.inspections.ChecklistTemplatesViewModel(get()) }
    viewModel { CreateWorkOrderViewModel(get(), get(), get(), assets = { get<AssetsApi>().list() }) }
    single {
        val changes = get<com.fieldos.feature.workorders.WorkOrderChanges>()
        com.fieldos.core.offline.OfflineTasks(get(), get(), get()) { changes.notifyChanged() }
    }
    viewModel { TaskListViewModel(get(), get()) }
    viewModel { com.fieldos.feature.map.MobileMapViewModel(get(), get()) }
    viewModel { com.fieldos.feature.today.TodayViewModel(get(), get(), me = { (get<SessionManager>().session.value as? SessionState.Ready)?.me?.uid }, get(), get()) }
    viewModel { (id: String) -> TaskDetailViewModel(id, get(), get()) }

    single<WorkforceApi> { HttpWorkforceApi(get()) }
    single<DashboardApi> { HttpDashboardApi(get()) }
    single<LocationApi> { HttpLocationApi(get()) }
    viewModel { OperationsMapViewModel(get(), get(), get(), get()) }
    viewModel { LocationSharingViewModel(get(), get(), get()) }
    single<NotificationsApi> { HttpNotificationsApi(get()) }
    single { LiveUpdates(get(), get()) }
    single {
        val prefs = get<com.fieldos.core.settings.AppPreferences>()
        PushRegistration(get(), get()) { prefs.languageCode.value ?: androidx.compose.ui.text.intl.Locale.current.language.takeIf { it == "en" } ?: "tr" }
    }
    viewModel { NotificationsViewModel(get(), get()) }
    viewModel { DashboardViewModel(get(), get(), get(), get()) }
    viewModel { ApprovalsViewModel(get(), get(), get()) }
    single<MessagingApi> { HttpMessagingApi(get()) }
    single<AssetsApi> { HttpAssetsApi(get()) }
    single<com.fieldos.core.platform.PlatformApi> { com.fieldos.core.platform.HttpPlatformApi(get()) }
    single<com.fieldos.core.billing.BillingApi> { com.fieldos.core.billing.HttpBillingApi(get()) }
    single<com.fieldos.feature.reports.ReportScheduleApi> { com.fieldos.feature.reports.HttpReportScheduleApi(get()) }
    viewModel { com.fieldos.feature.reports.EmailReportsViewModel(get()) }
    viewModel { com.fieldos.feature.billing.BillingViewModel(get()) }
    viewModel { com.fieldos.feature.platform.PlatformViewModel(get()) }
    single<com.fieldos.core.customers.CustomerApi> { com.fieldos.core.customers.HttpCustomerApi(get()) }
    single { com.fieldos.feature.customers.CustomerChanges(get()) }
    viewModel { com.fieldos.feature.customers.CustomerRequestsViewModel(get(), get()) }
    viewModel { com.fieldos.feature.customers.NewRequestViewModel(get(), get()) }
    viewModel { (id: String) -> com.fieldos.feature.customers.RequestDetailViewModel(id, get(), get()) }
    single<com.fieldos.core.inspections.InspectionsApi> { com.fieldos.core.inspections.HttpInspectionsApi(get()) }
    single<com.fieldos.core.assistant.AssistantApi> { com.fieldos.core.assistant.HttpAssistantApi(get()) }
    single<com.fieldos.core.vehicles.VehiclesApi> { com.fieldos.core.vehicles.HttpVehiclesApi(get()) }
    single<ReportsApi> { HttpReportsApi(get()) }
    single<com.fieldos.core.settings.SettingsApi> { com.fieldos.core.settings.HttpSettingsApi(get()) }
    single<com.fieldos.core.roles.RolesApi> { com.fieldos.core.roles.HttpRolesApi(get()) }
    single<com.fieldos.core.people.PeopleApi> { com.fieldos.core.people.HttpPeopleApi(get()) }
    single { com.fieldos.core.roles.RolesStore(get(), get()) }
    viewModel { com.fieldos.feature.settings.RolesViewModel(get(), get()) }
    viewModel { com.fieldos.feature.settings.AuditViewModel(get()) }
    single { com.fieldos.core.settings.AppPreferences(get()) }
    single { com.fieldos.core.settings.ImageCache(get()) }
    viewModel { com.fieldos.feature.settings.SettingsViewModel(get(), get(), get(), get()) }
    viewModel { ReportsViewModel(get(), get(), today = { com.fieldos.feature.assets.today() }) }
    viewModel { AssetsViewModel(get(), get()) }
    viewModel { com.fieldos.feature.assistant.AssistantViewModel(get()) }
    viewModel { com.fieldos.feature.vehicles.VehiclesViewModel(get(), get()) }
    single<com.fieldos.core.stock.StockApi> { com.fieldos.core.stock.HttpStockApi(get()) }
    viewModel { com.fieldos.feature.stock.StockViewModel(get(), get(), get()) }
    viewModel { (idOrCode: String, byCode: Boolean) ->
        val me = (get<SessionManager>().session.value as? SessionState.Ready)?.me
        AssetDetailViewModel(idOrCode, byCode, get(), get(), canManage = me?.can("assets.manage") == true)
    }
    viewModel { MessagesViewModel(get(), get<LiveUpdates>().messageHints, get(), me = { (get<SessionManager>().session.value as? SessionState.Ready)?.me?.uid }) }
    viewModel { TeamsViewModel(get(), get(), get(), get()) }
    viewModel { (id: String) -> TeamDetailViewModel(id, get(), get(), get(), get()) }
    viewModel { EmployeesViewModel(get(), get(), get(), get()) }
    viewModel { (uid: String) -> EmployeeDetailViewModel(uid, get(), get(), get()) }
    viewModel { (uid: String) -> com.fieldos.feature.workforce.PersonCardViewModel(uid, get()) }
}

/** Starts DI once per process. Platform entry points pass their own extras (e.g. Android context). */
fun initKoin(appDeclaration: KoinAppDeclaration = {}) {
    startKoin {
        appDeclaration()
        modules(coreModule, platformModule())
    }
}
