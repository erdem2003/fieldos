package com.fieldos.feature.workorders

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.network.ApiException
import com.fieldos.core.workorders.Member
import com.fieldos.core.workorders.SlaState
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrdersApi
import com.fieldos.core.workorders.hoursMinutes
import com.fieldos.core.workorders.slaState
import com.fieldos.designsystem.component.label
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Current time, refreshed every 30 s so SLA countdowns stay current without per-frame work. */
@OptIn(ExperimentalTime::class)
@Composable
fun rememberNow(): State<Instant> {
    val now = remember { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now.value = Clock.System.now()
        }
    }
    return now
}

@Composable
fun durationText(d: Duration): String {
    val (days, hours, minutes) = d.hoursMinutes()
    return when {
        days > 0 -> stringResource(Res.string.dur_days_hours, days.toInt(), hours.toInt())
        hours > 0 -> stringResource(Res.string.dur_hours_minutes, hours.toInt(), minutes.toInt())
        else -> stringResource(Res.string.dur_minutes, minutes.toInt())
    }
}

/** "1 sa 12 dk kaldı" / "25 dk gecikti". */
@OptIn(ExperimentalTime::class)
@Composable
fun slaText(due: Instant, now: Instant): String {
    val remaining = due - now
    val d = durationText(remaining)
    return if (remaining.isNegative()) stringResource(Res.string.sla_overdue, d) else stringResource(Res.string.sla_left, d)
}

@OptIn(ExperimentalTime::class)
@Composable
fun slaColor(due: Instant, now: Instant, terminal: Boolean = false): Color = when {
    terminal -> FosTheme.colors.textTertiary
    else -> when (slaState(due - now)) {
        SlaState.Overdue, SlaState.AtRisk -> FosTheme.colors.textDanger
        SlaState.Ok -> FosTheme.colors.textSecondary
    }
}

private val StepperStatuses = listOf(
    WorkOrderStatus.CREATED, WorkOrderStatus.ASSIGNED, WorkOrderStatus.ACCEPTED, WorkOrderStatus.ON_THE_WAY,
    WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.PENDING_REVIEW, WorkOrderStatus.COMPLETED,
)

/** Position of a status on the happy path (blocked/rejected keep the last reached step). */
fun WorkOrderStatus.stepIndex(): Int = when (this) {
    WorkOrderStatus.REJECTED -> 1
    WorkOrderStatus.BLOCKED -> 4
    WorkOrderStatus.CANCELLED -> 0
    else -> StepperStatuses.indexOf(this)
}

/** Seven-segment lifecycle bar (Figma: work order detail). */
@Composable
fun StatusStepper(status: WorkOrderStatus, modifier: Modifier = Modifier, showLabels: Boolean = false) {
    val current = status.stepIndex()
    val c = FosTheme.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            StepperStatuses.indices.forEach { i ->
                val color = when {
                    status == WorkOrderStatus.BLOCKED && i == current -> c.priorityCritical
                    i < current || (i == current && status == WorkOrderStatus.COMPLETED) -> c.bgBrand
                    i == current -> c.priorityHigh
                    else -> c.trackDefault
                }
                Box(Modifier.weight(1f).height(4.dp).background(color, RoundedCornerShape(2.dp)))
            }
        }
        if (showLabels) {
            Row(Modifier.fillMaxWidth()) {
                StepperStatuses.forEachIndexed { i, s ->
                    Text(
                        s.label(), Modifier.weight(1f), style = FosTheme.typography.caption,
                        color = if (i <= current) c.textPrimary else c.textTertiary, maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Maps API failures to user-facing messages. */
fun Throwable.messageRes(): StringResource = when (this) {
    is ApiException.Conflict -> Res.string.error_conflict
    is ApiException.PaymentRequired -> if (readOnly) Res.string.error_read_only else Res.string.error_plan_limit
    is ApiException.Forbidden -> Res.string.error_not_allowed
    is ApiException.Network -> Res.string.error_network
    else -> Res.string.error_unknown
}

/** Team and member names for display, loaded once per session and shared by all screens. */
class WorkforceDirectory(private val api: WorkOrdersApi) {
    private val lock = Mutex()
    private var teams: List<Team>? = null
    private var members: Map<String, Member>? = null

    // Failures are not cached, so names appear once the API is reachable again.
    suspend fun teams(refresh: Boolean = false): List<Team> = lock.withLock {
        if (refresh || teams == null) runCatching { api.teams() }.onSuccess { teams = it }
        teams ?: emptyList()
    }

    suspend fun members(): Map<String, Member> = lock.withLock {
        if (members == null) runCatching { api.members().associateBy { it.uid } }.onSuccess { members = it }
        members ?: emptyMap()
    }
}

/** In-process signal that work orders changed (created, assigned, moved) so open lists reload. */
class WorkOrderChanges {
    private val events = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val flow: kotlinx.coroutines.flow.SharedFlow<Unit> get() = events
    fun notifyChanged() { events.tryEmit(Unit) }
}
