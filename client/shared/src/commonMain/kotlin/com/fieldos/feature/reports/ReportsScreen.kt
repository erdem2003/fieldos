package com.fieldos.feature.reports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.reports.Performance
import com.fieldos.core.reports.Report
import com.fieldos.core.reports.ReportCount
import com.fieldos.core.reports.ReportSummary
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.assets.display
import com.fieldos.feature.assets.parseDisplayDate
import com.fieldos.feature.workforce.FilterMenu
import com.fieldos.feature.workforce.WorkforceDialog
import com.fieldos.feature.workorders.durationText
import com.fieldos.feature.workorders.rememberNow
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime

/** Figma: Raporlar / Web · Raporlar. */
@OptIn(ExperimentalTime::class)
@Composable
fun ReportsScreen(viewModel: ReportsViewModel, onOpenWorkOrder: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    val report = state.report
    val allTeams = stringResource(Res.string.rep_all_teams)
    val allRegions = stringResource(Res.string.rep_all_regions)
    val labels = ReportLabels.resolve()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s32, vertical = FosTheme.space.s24), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(stringResource(Res.string.nav_reports), style = FosTheme.typography.h1, color = c.textPrimary)
                Text(
                    listOfNotNull(report?.let { "${it.start.display()} – ${it.end.display()}" }, state.team?.name ?: allTeams, state.region ?: allRegions).joinToString(" · "),
                    style = FosTheme.typography.body, color = c.textSecondary,
                )
            }
            FosSegmentedControl(ReportPeriod.entries, state.period, viewModel::selectPeriod, { stringResource(it.label()) })
            FilterMenu(Res.string.rep_filter_team, state.team, state.teams, { it.name }, onSelect = viewModel::filterTeam)
            FilterMenu(Res.string.rep_filter_region, state.region, state.regions, { it }, onSelect = viewModel::filterRegion)
            if (canExport && report != null) FosButton(stringResource(Res.string.rep_print), { printHtml(printable(report, labels, state.team?.name ?: allTeams, state.region ?: allRegions)) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        if (report == null) {
            if (state.loading) FosSkeletonList(modifier = Modifier.widthIn(max = 720.dp))
            return@Column
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            val s = report.summary
            val p = report.previous
            Kpi(Res.string.rep_kpi_opened, s.opened.toString(), delta(s.opened, p.opened, labels.previous), null)
            Kpi(Res.string.rep_kpi_completed, s.completed.toString(), delta(s.completed, p.completed, labels.previous), good = s.completed >= p.completed)
            Kpi(Res.string.rep_kpi_sla, s.slaMetPct?.let { "%$it" } ?: "—", p.slaMetPct?.let { stringResource(Res.string.rep_prev_pct, "%$it") } ?: labels.noPrevious, good = (s.slaMetPct ?: 0) >= (p.slaMetPct ?: 0))
            Kpi(Res.string.rep_kpi_response, s.avgResponseMinutes?.let { minutesText(it) } ?: "—", stringResource(Res.string.rep_response_hint), null)
            Kpi(Res.string.rep_kpi_completion, s.avgCompletionMinutes?.let { minutesText(it) } ?: "—", stringResource(Res.string.rep_completion_hint), null)
        }
        Card(Res.string.rep_daily) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.CenterVertically) {
                Legend(c.trackDefault, Res.string.rep_opened)
                Legend(c.bgBrand, Res.string.rep_completed)
            }
            DailyChart(report, Modifier.fillMaxWidth().height(160.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val days = report.daily
                val ticks = if (days.size <= 7) days.indices.toList() else (0 until 5).map { it * (days.size - 1) / 4 }
                ticks.forEach { i -> Text(days[i].date.let { "${it.day}.${(it.month.ordinal + 1).toString().padStart(2, '0')}" }, style = FosTheme.typography.monoSmall, color = c.textTertiary) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.Top) {
            PerformanceTable(Res.string.rep_teams, Res.string.rep_col_team, report.teams, showBlocked = true, labels, Modifier.weight(1f))
            PerformanceTable(Res.string.rep_people, Res.string.rep_col_person, report.people, showBlocked = false, labels, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.Top) {
            Distribution(Res.string.rep_categories, report.categories, labels.colCategory, Modifier.weight(1f))
            Distribution(Res.string.rep_assets, report.assets, labels.colAsset, Modifier.weight(1f))
        }
        val now by rememberNow()
        Card(Res.string.rep_overdue, count = report.overdue.size, onCsv = {
            downloadText("geciken-isler.csv", csvOf(listOf(listOf(labels.colNumber, labels.colTitle, labels.colTeam, labels.colLate)) +
                report.overdue.map { w -> listOf(w.number, w.title, teamName(state, w.teamId), minutesText((now - w.slaDueAt).inWholeMinutes.toInt(), labels)) }))
        }) {
            if (report.overdue.isEmpty()) Text(stringResource(Res.string.rep_no_overdue), style = FosTheme.typography.bodySmall, color = c.textTertiary)
            report.overdue.forEach { w ->
                FosDivider()
                Row(
                    Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s8),
                    horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(w.number, style = FosTheme.typography.monoSmall, color = c.textSecondary)
                    Text(w.title, Modifier.weight(1f), style = FosTheme.typography.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(teamName(state, w.teamId), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                    Text(stringResource(Res.string.rep_late, durationText(now - w.slaDueAt)), style = FosTheme.typography.bodySmall, color = c.textDanger)
                    FosButton(stringResource(Res.string.dash_open_work), { onOpenWorkOrder(w.id) }, style = FosButtonStyle.Ghost, size = FosButtonSize.Small, icon = FosIcons.ArrowRight)
                }
            }
        }
        // Figma: Raporlar · Malzeme tüketimi (shown when the company keeps stock).
        com.fieldos.feature.stock.ConsumptionCard()
    }
    if (state.pickingDates) DateRangeDialog(state, viewModel)
}

private fun teamName(state: ReportsState, id: String?) = state.teams.firstOrNull { it.id == id }?.name ?: "—"

private fun ReportPeriod.label(): StringResource = when (this) {
    ReportPeriod.ThisWeek -> Res.string.rep_this_week
    ReportPeriod.ThisMonth -> Res.string.rep_this_month
    ReportPeriod.Last30 -> Res.string.rep_last_30
    ReportPeriod.Custom -> Res.string.rep_custom
}

/** “Önceki dönem: 119 · +8%”. */
private fun delta(now: Int, before: Int, previous: String): String {
    if (before == 0) return "$previous: $before"
    val pct = (now - before) * 100 / before
    return "$previous: $before · ${if (pct >= 0) "+" else ""}$pct%"
}

@Composable
private fun minutesText(minutes: Int): String = durationText(minutes.minutes)

private fun minutesText(minutes: Int, l: ReportLabels): String {
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "$h ${l.hourShort} $m ${l.minuteShort}" else "$m ${l.minuteShort}"
}

@Composable
private fun RowScope.Kpi(title: StringResource, value: String, sub: String, good: Boolean?) {
    val c = FosTheme.colors
    FosCard(Modifier.weight(1f).fillMaxHeight()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            Text(stringResource(title), style = FosTheme.typography.bodySmall, color = c.textSecondary)
            Text(value, style = FosTheme.typography.kpi, color = c.textPrimary, maxLines = 1)
            Text(sub, style = FosTheme.typography.caption, color = when (good) { true -> c.textSuccess; false -> c.textWarning; null -> c.textTertiary })
        }
    }
}

@Composable
private fun Card(title: StringResource, modifier: Modifier = Modifier.fillMaxWidth(), count: Int? = null, onCsv: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    FosCard(modifier) {
        Column(Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(title) + (count?.let { " · $it" } ?: ""), Modifier.weight(1f), style = FosTheme.typography.title, color = FosTheme.colors.textPrimary)
                if (onCsv != null && canExport) FosButton(stringResource(Res.string.rep_csv), onCsv, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
            }
            content()
        }
    }
}

@Composable
private fun Legend(color: Color, label: StringResource) {
    Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, RoundedCornerShape(2.dp)))
        Text(stringResource(label), style = FosTheme.typography.caption, color = FosTheme.colors.textSecondary)
    }
}

@Composable
private fun DailyChart(report: Report, modifier: Modifier) {
    val opened = FosTheme.colors.trackDefault
    val done = FosTheme.colors.bgBrand
    val days = report.daily
    val max = (days.maxOfOrNull { maxOf(it.opened, it.completed) } ?: 0).coerceAtLeast(1)
    Canvas(modifier) {
        if (days.isEmpty()) return@Canvas
        val slot = size.width / days.size
        val bar = (slot * 0.36f).coerceAtMost(18.dp.toPx())
        days.forEachIndexed { i, d ->
            val x = i * slot + (slot - bar * 2 - 2.dp.toPx()) / 2
            val h1 = size.height * d.opened / max
            val h2 = size.height * d.completed / max
            drawRoundRect(opened, Offset(x, size.height - h1), Size(bar, h1), CornerRadius(2.dp.toPx()))
            drawRoundRect(done, Offset(x + bar + 2.dp.toPx(), size.height - h2), Size(bar, h2), CornerRadius(2.dp.toPx()))
        }
    }
}

@Composable
private fun PerformanceTable(title: StringResource, firstCol: StringResource, rows: List<Performance>, showBlocked: Boolean, labels: ReportLabels, modifier: Modifier) {
    val c = FosTheme.colors
    val cols = listOfNotNull(Res.string.rep_col_completed, Res.string.rep_col_sla, Res.string.rep_col_avg, if (showBlocked) Res.string.rep_col_blocked else null)
    val first = stringResource(firstCol)
    Card(title, modifier, onCsv = {
        downloadText(
            (if (showBlocked) "ekip-performansi" else "calisan-performansi") + ".csv",
            csvOf(listOf(listOf(first, labels.colCompleted, labels.colSla, labels.colAvg) + (if (showBlocked) listOf(labels.colBlocked) else emptyList())) +
                rows.map { p -> listOf(p.name, p.completed.toString(), p.slaMetPct?.let { "%$it" } ?: "", p.avgCompletionMinutes?.let { minutesText(it, labels) } ?: "") + (if (showBlocked) listOf(p.blocked.toString()) else emptyList()) }),
        )
    }) {
        Row(Modifier.fillMaxWidth()) {
            Text(first.uppercase(), Modifier.weight(1f), style = FosTheme.typography.overline, color = c.textTertiary)
            cols.forEach { Text(stringResource(it).uppercase(), Modifier.width(ColW(it)), style = FosTheme.typography.overline, color = c.textTertiary, textAlign = TextAlign.End) }
        }
        if (rows.isEmpty()) Text(stringResource(Res.string.rep_no_data), style = FosTheme.typography.bodySmall, color = c.textTertiary)
        rows.forEach { p ->
            FosDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, Modifier.weight(1f), style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.completed.toString(), Modifier.width(ColW(Res.string.rep_col_completed)), style = FosTheme.typography.body, color = c.textSecondary, textAlign = TextAlign.End)
                Text(
                    p.slaMetPct?.let { "%$it" } ?: "—", Modifier.width(ColW(Res.string.rep_col_sla)), style = FosTheme.typography.body, textAlign = TextAlign.End,
                    color = when { p.slaMetPct == null -> c.textTertiary; p.slaMetPct >= 90 -> c.textSuccess; p.slaMetPct >= 80 -> c.textWarning; else -> c.textDanger },
                )
                Text(p.avgCompletionMinutes?.let { minutesText(it) } ?: "—", Modifier.width(ColW(Res.string.rep_col_avg)), style = FosTheme.typography.body, color = c.textSecondary, textAlign = TextAlign.End)
                if (showBlocked) Text(p.blocked.toString(), Modifier.width(ColW(Res.string.rep_col_blocked)), style = FosTheme.typography.body, color = if (p.blocked > 0) c.textDanger else c.textSecondary, textAlign = TextAlign.End)
            }
        }
    }
}

private fun ColW(res: StringResource): Dp = if (res == Res.string.rep_col_blocked) 64.dp else 96.dp

@Composable
private fun Distribution(title: StringResource, items: List<ReportCount>, firstCol: String, modifier: Modifier) {
    val c = FosTheme.colors
    val max = (items.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)
    val count = stringResource(Res.string.rep_col_count)
    Card(title, modifier, onCsv = { downloadText("dagilim.csv", csvOf(listOf(listOf(firstCol, count)) + items.map { listOf(it.name, it.count.toString()) })) }) {
        if (items.isEmpty()) Text(stringResource(Res.string.rep_no_data), style = FosTheme.typography.bodySmall, color = c.textTertiary)
        items.take(8).forEach { item ->
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(item.name, Modifier.weight(1f), style = FosTheme.typography.bodySmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.count.toString(), style = FosTheme.typography.monoSmall, color = c.textSecondary)
                }
                Box(Modifier.fillMaxWidth().height(6.dp).background(c.bgSurfaceSubtle, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth(item.count.toFloat() / max).height(6.dp).background(c.bgBrand, RoundedCornerShape(3.dp)))
                }
            }
        }
    }
}

@Composable
private fun DateRangeDialog(state: ReportsState, vm: ReportsViewModel) {
    val current = state.report
    var from by remember { mutableStateOf(state.custom?.first?.display() ?: current?.start?.display().orEmpty()) }
    var to by remember { mutableStateOf(state.custom?.second?.display() ?: current?.end?.display().orEmpty()) }
    val bad = stringResource(Res.string.asset_bad_date)
    val f = parseDisplayDate(from)
    val t = parseDisplayDate(to)
    WorkforceDialog(
        stringResource(Res.string.rep_custom_title), onDismiss = { vm.pickDates(false) }, width = 420.dp,
        footer = {
            FosButton(stringResource(Res.string.action_close), { vm.pickDates(false) }, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.rep_apply), { if (f != null && t != null) vm.setCustom(f, t) }, enabled = f != null && t != null)
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            FosTextField(from, { from = it }, stringResource(Res.string.rep_from), Modifier.weight(1f), placeholder = "gg.aa.yyyy", error = if (from.isNotBlank() && f == null) bad else null)
            FosTextField(to, { to = it }, stringResource(Res.string.rep_to), Modifier.weight(1f), placeholder = "gg.aa.yyyy", error = if (to.isNotBlank() && t == null) bad else null)
        }
        Text(stringResource(Res.string.rep_custom_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
    }
}

/** Strings needed outside composition (CSV headers, printable report). */
private class ReportLabels(
    val title: String, val previous: String, val noPrevious: String, val hourShort: String, val minuteShort: String,
    val colNumber: String, val colTitle: String, val colTeam: String, val colLate: String, val colCompleted: String,
    val colSla: String, val colAvg: String, val colBlocked: String, val colCategory: String, val colAsset: String,
    val kpis: List<String>, val sections: List<String>, val colPerson: String,
) {
    companion object {
        @Composable
        fun resolve() = ReportLabels(
            stringResource(Res.string.nav_reports), stringResource(Res.string.rep_previous), stringResource(Res.string.rep_no_previous),
            stringResource(Res.string.rep_hour_short), stringResource(Res.string.rep_minute_short),
            stringResource(Res.string.rep_col_number), stringResource(Res.string.rep_col_title), stringResource(Res.string.rep_col_team),
            stringResource(Res.string.rep_col_late), stringResource(Res.string.rep_col_completed), stringResource(Res.string.rep_col_sla),
            stringResource(Res.string.rep_col_avg), stringResource(Res.string.rep_col_blocked), stringResource(Res.string.rep_col_category),
            stringResource(Res.string.rep_col_asset),
            listOf(Res.string.rep_kpi_opened, Res.string.rep_kpi_completed, Res.string.rep_kpi_sla, Res.string.rep_kpi_response, Res.string.rep_kpi_completion).map { stringResource(it) },
            listOf(Res.string.rep_teams, Res.string.rep_people, Res.string.rep_categories, Res.string.rep_assets, Res.string.rep_overdue).map { stringResource(it) },
            stringResource(Res.string.rep_col_person),
        )
    }
}

private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

/** Self-contained HTML version of the report for printing / “Save as PDF”. */
private fun printable(r: Report, l: ReportLabels, team: String, region: String): String {
    fun table(head: List<String>, rows: List<List<String>>) =
        "<table><tr>" + head.joinToString("") { "<th>${esc(it)}</th>" } + "</tr>" +
            rows.joinToString("") { row -> "<tr>" + row.joinToString("") { "<td>${esc(it)}</td>" } + "</tr>" } + "</table>"
    fun perf(p: Performance, blocked: Boolean) = listOf(p.name, p.completed.toString(), p.slaMetPct?.let { "%$it" } ?: "—", p.avgCompletionMinutes?.let { minutesText(it, l) } ?: "—") + (if (blocked) listOf(p.blocked.toString()) else emptyList())
    fun summary(s: ReportSummary) = listOf(s.opened.toString(), s.completed.toString(), s.slaMetPct?.let { "%$it" } ?: "—", s.avgResponseMinutes?.let { minutesText(it, l) } ?: "—", s.avgCompletionMinutes?.let { minutesText(it, l) } ?: "—")
    val body = buildString {
        append("<h1>${esc(l.title)}</h1><p>${r.start.display()} – ${r.end.display()} · ${esc(team)} · ${esc(region)}</p>")
        append(table(listOf("") + l.kpis, listOf(listOf("") + summary(r.summary), listOf(l.previous) + summary(r.previous))))
        append("<h2>${esc(l.sections[0])}</h2>" + table(listOf(l.colTeam, l.colCompleted, l.colSla, l.colAvg, l.colBlocked), r.teams.map { perf(it, true) }))
        append("<h2>${esc(l.sections[1])}</h2>" + table(listOf(l.colPerson, l.colCompleted, l.colSla, l.colAvg), r.people.map { perf(it, false) }))
        append("<h2>${esc(l.sections[2])}</h2>" + table(listOf(l.colCategory, "#"), r.categories.map { listOf(it.name, it.count.toString()) }))
        append("<h2>${esc(l.sections[3])}</h2>" + table(listOf(l.colAsset, "#"), r.assets.map { listOf(it.name, it.count.toString()) }))
        append("<h2>${esc(l.sections[4])}</h2>" + table(listOf(l.colNumber, l.colTitle), r.overdue.map { listOf(it.number, it.title) }))
    }
    return "<!doctype html><html><head><meta charset=\"utf-8\"><title>${esc(l.title)}</title><style>" +
        "body{font-family:'IBM Plex Sans',Arial,sans-serif;margin:14mm;color:#141A23}h1{font-size:20pt;margin:0}h2{font-size:13pt;margin:18px 0 6px}" +
        "p{color:#5B6270}table{border-collapse:collapse;width:100%;font-size:10pt}th,td{border-bottom:1px solid #E4E2DC;padding:4px 6px;text-align:left}" +
        "th{color:#5B6270;font-weight:600}</style></head><body>$body</body></html>"
}
