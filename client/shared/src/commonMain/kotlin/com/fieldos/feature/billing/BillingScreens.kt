package com.fieldos.feature.billing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fieldos.core.billing.Billing
import com.fieldos.core.billing.BillingApi
import com.fieldos.core.billing.BillingPlan
import com.fieldos.core.workorders.DisplayTimeZone
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

data class BillingState(
    val billing: Billing? = null,
    val busy: Boolean = false,
    val error: StringResource? = null,
    val notice: StringResource? = null,
    /** URL to open in the browser (Stripe Checkout or portal), consumed by the screen. */
    val open: String? = null,
)

/** Figma: Ayarlar · Abonelik. The plan changes only when Stripe's webhook reaches the server. */
class BillingViewModel(private val api: BillingApi) : ViewModel() {
    private val state = MutableStateFlow(BillingState())
    val uiState: StateFlow<BillingState> = state.asStateFlow()
    private var watch: Job? = null

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            runCatching { api.billing() }
                .onSuccess { b -> state.update { it.copy(billing = b, error = null) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(error = e.messageRes()) } }
        }
    }

    fun choose(plan: String) = act { api.checkout(plan).also { url -> if (url == null) state.update { it.copy(notice = Res.string.bill_switched) } } }
    fun manage() = act { api.portal() }
    fun opened() = state.update { it.copy(open = null) }

    private fun act(block: suspend () -> String?) {
        if (state.value.busy) return
        val before = state.value.billing?.plan
        state.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { url ->
                    state.update { it.copy(busy = false, open = url, notice = it.notice ?: if (url != null) Res.string.bill_opened else null) }
                    watchFor(before)
                }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(busy = false, error = e.messageRes()) } }
        }
    }

    /** Payment happens in another tab: poll for a while so the new plan shows up by itself. */
    private fun watchFor(before: String?) {
        watch?.cancel()
        watch = viewModelScope.launch {
            repeat(36) {
                delay(5_000)
                val b = runCatching { api.billing() }.getOrNull() ?: return@repeat
                state.update { it.copy(billing = b) }
                if (b.plan != before) {
                    state.update { it.copy(notice = Res.string.bill_updated) }
                    return@launch
                }
            }
        }
    }
}

@Composable
fun BillingSection(vm: BillingViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    LaunchedEffect(state.open) { state.open?.let { uri.openUri(it); vm.opened() } }
    val c = FosTheme.colors
    state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    state.notice?.let { FosBanner(stringResource(it), FosBannerTone.Info) }
    val b = state.billing ?: run { FosSkeletonList(rows = 3); return }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(FosTheme.radius.md)).background(c.bgWarningSubtle).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12)) {
        Text(stringResource(if (b.configured) Res.string.bill_test_note else Res.string.bill_not_configured), style = FosTheme.typography.bodySmall, color = c.textPrimary)
    }
    if (b.readOnly) FosBanner(stringResource(Res.string.error_read_only), FosBannerTone.Error)
    if (b.status == "past_due") FosBanner(stringResource(Res.string.bill_past_due), FosBannerTone.Error)
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.bill_current, stringResource(planName(b.plan))), style = FosTheme.typography.title, color = c.textPrimary, modifier = Modifier.weight(1f))
                if (b.hasPaymentMethod) FosButton(stringResource(Res.string.bill_manage), vm::manage, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy && b.configured)
            }
            Text(currentLine(b), style = FosTheme.typography.bodySmall, color = c.textSecondary)
            Usage(stringResource(Res.string.bill_users), b.users, b.limits.users)
            Usage(stringResource(Res.string.bill_assets), b.assets, b.limits.assets)
            Usage(stringResource(Res.string.bill_ai), b.aiToday, b.limits.aiDaily)
        }
    }
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s24, vertical = FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Text(stringResource(Res.string.bill_plans), style = FosTheme.typography.title, color = c.textPrimary)
            Text(stringResource(Res.string.bill_plans_sub), style = FosTheme.typography.bodySmall, color = c.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                b.plans.forEach { p -> PlanCard(p, current = p.id == b.plan, enabled = !state.busy && b.configured, Modifier.weight(1f)) { vm.choose(p.id) } }
            }
        }
    }
    Text(stringResource(Res.string.bill_footer), style = FosTheme.typography.caption, color = c.textTertiary)
}

@Composable
private fun PlanCard(p: BillingPlan, current: Boolean, enabled: Boolean, modifier: Modifier, onChoose: () -> Unit) {
    val c = FosTheme.colors
    FosCard(modifier, borderColor = if (current) c.borderBrand else c.borderDefault) {
        Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            Text(stringResource(planName(p.id)), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
            Text(price(p.priceMinor), style = FosTheme.typography.h3, color = c.textPrimary)
            listOf(
                p.users?.let { stringResource(Res.string.bill_users_n, it) } ?: stringResource(Res.string.bill_users_unlimited),
                p.assets?.let { stringResource(Res.string.bill_assets_n, it) } ?: stringResource(Res.string.bill_assets_unlimited),
                stringResource(Res.string.bill_ai_n, p.aiDaily),
                stringResource(extra(p.id)),
            ).forEach { Text("✓ $it", style = FosTheme.typography.bodySmall, color = c.textSecondary) }
            FosButton(
                stringResource(if (current) Res.string.bill_current_btn else Res.string.bill_choose),
                onChoose,
                Modifier.fillMaxWidth(),
                style = if (current) FosButtonStyle.Secondary else FosButtonStyle.Primary,
                size = FosButtonSize.Small,
                enabled = enabled && !current,
            )
        }
    }
}

@Composable
private fun Usage(label: String, used: Int, limit: Int?) {
    val c = FosTheme.colors
    val ratio = if (limit == null || limit == 0) 0f else (used.toFloat() / limit).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
        Row {
            Text(label, style = FosTheme.typography.bodySmall, color = c.textPrimary, modifier = Modifier.weight(1f))
            Text(if (limit == null) "$used / ${stringResource(Res.string.bill_unlimited)}" else "$used / $limit", style = FosTheme.typography.bodySmall, color = c.textSecondary)
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.trackDefault)) {
            Box(Modifier.fillMaxWidth(ratio).height(6.dp).clip(RoundedCornerShape(3.dp)).background(if (ratio > 0.85f) c.priorityHigh else c.bgBrand))
        }
    }
}

@Composable
private fun currentLine(b: Billing): String {
    val parts = mutableListOf<String>()
    val price = b.plans.firstOrNull { it.id == b.plan }?.priceMinor
    if (price != null) parts += price(price)
    when {
        b.plan == "trial" && b.readOnly -> parts += stringResource(Res.string.bill_trial_over)
        b.plan == "trial" -> b.trialEndsAtIso?.let { parts += stringResource(Res.string.bill_trial_ends, date(it)) }
        b.cancelAtPeriodEnd -> b.periodEndIso?.let { parts += stringResource(Res.string.bill_ends, date(it)) }
        else -> b.periodEndIso?.let { parts += stringResource(Res.string.bill_next, date(it)) }
    }
    return parts.joinToString(" · ").replaceFirstChar { it.uppercase() }
}

@Composable
private fun price(minor: Int): String {
    val sep = stringResource(Res.string.bill_group_sep)
    val whole = (minor / 100).toString().reversed().chunked(3).joinToString(sep).reversed()
    return stringResource(Res.string.bill_price, whole)
}

@OptIn(kotlin.time.ExperimentalTime::class)
private fun date(iso: String): String {
    val d = Instant.parse(iso).toLocalDateTime(DisplayTimeZone).date
    return "${d.day.toString().padStart(2, '0')}.${d.month.ordinal.plus(1).toString().padStart(2, '0')}.${d.year}"
}

fun planName(id: String): StringResource = when (id) {
    "starter" -> Res.string.plan_starter
    "pro" -> Res.string.plan_pro
    "enterprise" -> Res.string.plan_enterprise
    else -> Res.string.plan_trial
}

private fun extra(id: String): StringResource = when (id) {
    "starter" -> Res.string.bill_extra_starter
    "pro" -> Res.string.bill_extra_pro
    else -> Res.string.bill_extra_enterprise
}
