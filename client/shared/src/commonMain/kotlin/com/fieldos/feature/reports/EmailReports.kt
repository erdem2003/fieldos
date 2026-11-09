package com.fieldos.feature.reports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fieldos.core.network.ApiClient
import com.fieldos.core.network.ApiException
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.*
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** sections: summary, teams, overdue, assets, csv. */
@Serializable
data class ReportSchedule(
    val weekly: Boolean = false,
    val monthly: Boolean = false,
    val recipients: List<String> = emptyList(),
    val sections: List<String> = emptyList(),
    @SerialName("last_sent_at") val lastSentAtIso: String? = null,
    @SerialName("last_sent_count") val lastSentCount: Int = 0,
    /** false: no SMTP on the server, nothing can be sent. */
    val configured: Boolean = false,
)

interface ReportScheduleApi {
    suspend fun get(): ReportSchedule
    suspend fun save(s: ReportSchedule): ReportSchedule
    suspend fun sendSample(): ReportSchedule
}

class HttpReportScheduleApi(private val api: ApiClient) : ReportScheduleApi {
    override suspend fun get(): ReportSchedule = api.send { url("v1/report-schedule") }.body()
    override suspend fun save(s: ReportSchedule): ReportSchedule =
        api.send { method = HttpMethod.Put; url("v1/report-schedule"); setBody(ScheduleBody(s.weekly, s.monthly, s.recipients, s.sections)) }.body()
    override suspend fun sendSample(): ReportSchedule = api.send { method = HttpMethod.Post; url("v1/report-schedule/sample") }.body()
}

@Serializable
private data class ScheduleBody(val weekly: Boolean, val monthly: Boolean, val recipients: List<String>, val sections: List<String>)

data class EmailReportsState(
    val saved: ReportSchedule? = null,
    val draft: ReportSchedule? = null,
    val busy: Boolean = false,
    val error: StringResource? = null,
    val notice: StringResource? = null,
)

private const val MAX_RECIPIENTS = 10
private val EmailPattern = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

/** Figma: Web · Ayarlar · E-posta raporları. */
class EmailReportsViewModel(private val api: ReportScheduleApi) : ViewModel() {
    private val state = MutableStateFlow(EmailReportsState())
    val uiState: StateFlow<EmailReportsState> = state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { api.get() }
                .onSuccess { s -> state.update { it.copy(saved = s, draft = s) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(error = e.messageRes()) } }
        }
    }

    fun edit(change: (ReportSchedule) -> ReportSchedule) = state.update { s -> s.copy(draft = s.draft?.let(change), notice = null, error = null) }

    /** false when the address is not valid or the list is full. */
    fun addRecipient(email: String): Boolean {
        val e = email.trim().lowercase()
        val d = state.value.draft ?: return false
        if (!EmailPattern.matches(e) || d.recipients.size >= MAX_RECIPIENTS) return false
        if (e !in d.recipients) edit { it.copy(recipients = it.recipients + e) }
        return true
    }

    fun save() = act(Res.string.ers_saved) { api.save(it) }

    fun sendSample() = act(Res.string.ers_sample_sent) { api.save(it); api.sendSample() }

    private fun act(done: StringResource, block: suspend (ReportSchedule) -> ReportSchedule) {
        val d = state.value.draft ?: return
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            runCatching { block(d) }
                .onSuccess { s -> state.update { it.copy(busy = false, saved = s, draft = s, notice = done) } }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    val res = when {
                        e is ApiException.Server && e.status == 422 -> Res.string.ers_invalid
                        e is ApiException.Server && e.status in setOf(502, 503) -> Res.string.ers_not_sent
                        else -> e.messageRes()
                    }
                    state.update { it.copy(busy = false, error = res) }
                }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalTime::class)
@Composable
fun EmailReportsSection(vm: EmailReportsViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    state.notice?.let { FosBanner(stringResource(it), FosBannerTone.Info) }
    val d = state.draft ?: run { FosSkeletonList(rows = 3); return }
    if (!d.configured) FosBanner(stringResource(Res.string.ers_not_configured), FosBannerTone.Info)
    Card(Res.string.ers_schedule_title, Res.string.ers_schedule_sub) {
        ToggleRow(Res.string.ers_weekly, Res.string.ers_weekly_sub, d.weekly) { v -> vm.edit { it.copy(weekly = v) } }
        ToggleRow(Res.string.ers_monthly, Res.string.ers_monthly_sub, d.monthly) { v -> vm.edit { it.copy(monthly = v) } }
    }
    Card(Res.string.ers_recipients, null) {
        if (d.recipients.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            d.recipients.forEach { r -> FosButton("$r  ×", { vm.edit { it.copy(recipients = it.recipients - r) } }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small) }
        }
        var input by remember { mutableStateOf("") }
        var invalid by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.Top) {
            FosTextField(input, { input = it; invalid = false }, "ornek@sirket.com", Modifier.weight(1f), error = if (invalid) stringResource(Res.string.ers_invalid_email) else null)
            FosButton(stringResource(Res.string.ers_add), { if (vm.addRecipient(input)) input = "" else invalid = true }, style = FosButtonStyle.Secondary, enabled = input.isNotBlank())
        }
        Text(stringResource(Res.string.ers_recipients_hint), style = FosTheme.typography.caption, color = c.textTertiary)
    }
    Card(Res.string.ers_content, null) {
        listOf(
            "summary" to Res.string.ers_sec_summary, "teams" to Res.string.ers_sec_teams, "overdue" to Res.string.ers_sec_overdue,
            "assets" to Res.string.ers_sec_assets, "csv" to Res.string.ers_sec_csv,
        ).forEach { (key, label) ->
            val on = key in d.sections
            FosCheckbox(on, { vm.edit { s -> s.copy(sections = if (on) s.sections - key else s.sections + key) } }, stringResource(label))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        val last = state.saved?.lastSentAtIso?.let { runCatching { Instant.parse(it) }.getOrNull() }
        Text(
            last?.let { stringResource(Res.string.ers_last_sent, it.ddMMhhmm(), state.saved?.lastSentCount ?: 0) } ?: stringResource(Res.string.ers_never_sent),
            Modifier.weight(1f), style = FosTheme.typography.caption, color = c.textTertiary,
        )
        FosButton(stringResource(Res.string.ers_sample), vm::sendSample, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy && d.configured && d.recipients.isNotEmpty())
        FosButton(stringResource(Res.string.wf_save), vm::save, size = FosButtonSize.Small, enabled = !state.busy && d != state.saved)
    }
}

@Composable
private fun Card(title: StringResource, sub: StringResource?, content: @Composable () -> Unit) {
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Text(stringResource(title), style = FosTheme.typography.title, color = FosTheme.colors.textPrimary)
            sub?.let { Text(stringResource(it), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary) }
            content()
        }
    }
}

@Composable
private fun ToggleRow(title: StringResource, sub: StringResource, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
            Text(stringResource(title), style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
            Text(stringResource(sub), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        }
        FosToggle(on, onChange)
    }
}
