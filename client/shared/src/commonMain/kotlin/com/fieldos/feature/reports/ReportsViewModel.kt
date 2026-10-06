package com.fieldos.feature.reports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.reports.Report
import com.fieldos.core.reports.ReportsApi
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrdersApi
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.StringResource

enum class ReportPeriod { ThisWeek, ThisMonth, Last30, Custom }

/** Inclusive date range for a period, ending today. */
fun ReportPeriod.range(today: LocalDate, custom: Pair<LocalDate, LocalDate>?): Pair<LocalDate, LocalDate> = when (this) {
    ReportPeriod.ThisWeek -> today.minus(DatePeriod(days = today.dayOfWeek.ordinal - DayOfWeek.MONDAY.ordinal)) to today
    ReportPeriod.ThisMonth -> LocalDate(today.year, today.month, 1) to today
    ReportPeriod.Last30 -> today.minus(DatePeriod(days = 29)) to today
    ReportPeriod.Custom -> custom ?: (today.minus(DatePeriod(days = 29)) to today)
}

data class ReportsState(
    val period: ReportPeriod = ReportPeriod.ThisMonth,
    val custom: Pair<LocalDate, LocalDate>? = null,
    val team: Team? = null,
    val region: String? = null,
    val teams: List<Team> = emptyList(),
    val report: Report? = null,
    val loading: Boolean = true,
    val error: StringResource? = null,
    val pickingDates: Boolean = false,
) {
    val regions: List<String> get() = teams.mapNotNull { it.region?.takeIf(String::isNotBlank) }.distinct().sorted()
}

class ReportsViewModel(
    private val api: ReportsApi,
    private val workOrders: WorkOrdersApi,
    private val today: () -> LocalDate,
) : ViewModel() {
    private val state = MutableStateFlow(ReportsState())
    val uiState: StateFlow<ReportsState> = state.asStateFlow()
    private var job: Job? = null

    init {
        viewModelScope.launch { runCatching { workOrders.teams() }.onSuccess { t -> state.update { it.copy(teams = t) } } }
        load()
    }

    fun selectPeriod(period: ReportPeriod) {
        if (period == ReportPeriod.Custom) return state.update { it.copy(pickingDates = true) }
        state.update { it.copy(period = period) }
        load()
    }

    fun pickDates(open: Boolean) = state.update { it.copy(pickingDates = open) }

    fun setCustom(start: LocalDate, end: LocalDate) {
        state.update { it.copy(period = ReportPeriod.Custom, custom = if (end < start) end to start else start to end, pickingDates = false) }
        load()
    }

    fun filterTeam(team: Team?) { state.update { it.copy(team = team) }; load() }
    fun filterRegion(region: String?) { state.update { it.copy(region = region) }; load() }

    fun load() {
        val s = state.value
        val (start, end) = s.period.range(today(), s.custom)
        state.update { it.copy(loading = true, error = null) }
        job?.cancel()
        job = viewModelScope.launch {
            runCatching { api.report(start, end, s.team?.id, s.region) }
                .onSuccess { r -> state.update { it.copy(report = r, loading = false) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }
}
