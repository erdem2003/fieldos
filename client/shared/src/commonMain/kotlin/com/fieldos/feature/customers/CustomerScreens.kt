package com.fieldos.feature.customers

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.customers.CustomerRequest
import com.fieldos.core.customers.RequestStep
import com.fieldos.core.settings.rememberImagePicker
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.notifications.NotificationsViewModel
import com.fieldos.feature.settings.MobileProfileScreen
import com.fieldos.feature.settings.SettingsViewModel
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private enum class CustomerTab { Requests, New, Profile }

/** Figma: Müşteri portalı — the whole app for the customer role, on phone and web (a centred column). */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun CustomerShell() {
    var tab by remember { mutableStateOf(CustomerTab.Requests) }
    var open by remember { mutableStateOf<String?>(null) }
    val c = FosTheme.colors
    androidx.compose.ui.backhandler.BackHandler(enabled = open != null || tab != CustomerTab.Requests) {
        if (open != null) open = null else tab = CustomerTab.Requests
    }
    Box(Modifier.fillMaxSize().background(c.bgCanvas), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxHeight().statusBarsPadding().windowInsetsPadding(WindowInsets.ime)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val id = open
                when {
                    id != null -> RequestDetailScreen(koinViewModel(key = "req-$id") { parametersOf(id) }) { open = null }
                    tab == CustomerTab.New -> NewRequestScreen(koinViewModel()) { created -> tab = CustomerTab.Requests; open = created }
                    tab == CustomerTab.Profile -> MobileProfileScreen(koinViewModel<SettingsViewModel>(), koinViewModel<NotificationsViewModel>(), teamName = null)
                    else -> RequestsScreen(koinViewModel()) { open = it }
                }
            }
            if (open == null) FosMobileTabBar(
                tabs = listOf(
                    FosTab(FosIcons.List, stringResource(Res.string.cust_tab_requests)),
                    FosTab(FosIcons.Plus, stringResource(Res.string.cust_tab_new), primary = true),
                    FosTab(FosIcons.User, stringResource(Res.string.tab_profile)),
                ),
                selectedIndex = tab.ordinal,
                onSelect = { tab = CustomerTab.entries[it] },
            )
        }
    }
}

@Composable
private fun RequestsScreen(vm: CustomerRequestsViewModel, onOpen: (String) -> Unit) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
        Text(stringResource(Res.string.cust_requests_title), style = FosTheme.typography.h2, color = c.textPrimary)
        FosSegmentedControl(listOf(false, true), state.showClosed, vm::showClosed, {
            if (it) stringResource(Res.string.cust_closed, state.closed.size) else stringResource(Res.string.cust_open, state.open.size)
        })
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        val items = if (state.showClosed) state.closed else state.open
        when {
            state.loading -> FosSkeletonList(rows = 3)
            items.isEmpty() -> FosStateBlock(
                FosStateType.Empty,
                stringResource(if (state.showClosed) Res.string.cust_none_closed else Res.string.cust_none_open),
                stringResource(Res.string.cust_none_body),
            )
            else -> FosCard(Modifier.fillMaxWidth()) {
                items.forEachIndexed { i, r ->
                    if (i > 0) FosDivider()
                    RequestRow(r) { onOpen(r.id) }
                }
            }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun RequestRow(r: CustomerRequest, onClick: () -> Unit) {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Text(r.number, style = FosTheme.typography.monoSmall, color = c.textTertiary)
                if (r.urgent) FosBadge(stringResource(Res.string.cust_urgent), FosBadgeTone.Critical)
            }
            Text(r.title, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(rowLine(r), style = FosTheme.typography.caption, color = c.textTertiary, maxLines = 1)
        }
        FosIcon(FosIcons.ChevronRight, c.iconMuted, size = 16.dp)
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun rowLine(r: CustomerRequest): String {
    val step = stringResource(r.step.labelRes())
    return when {
        r.step == RequestStep.Completed && r.rating != null -> "$step · ★ ${r.rating}"
        r.step == RequestStep.Completed -> "$step · ${stringResource(Res.string.cust_rate_waiting)}"
        r.open -> "$step · ${stringResource(Res.string.cust_due, Instant.parse(r.dueAtIso).ddMMhhmm())}"
        else -> step
    }
}

private fun RequestStep.labelRes(): StringResource = when (this) {
    RequestStep.Received -> Res.string.cust_step_received
    RequestStep.Assigned -> Res.string.cust_step_assigned
    RequestStep.OnTheWay -> Res.string.cust_step_on_the_way
    RequestStep.InProgress -> Res.string.cust_step_in_progress
    RequestStep.Completed -> Res.string.cust_step_completed
    RequestStep.Cancelled -> Res.string.cust_step_cancelled
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalResourceApi::class)
@Composable
private fun NewRequestScreen(vm: NewRequestViewModel, onCreated: (String) -> Unit) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    LaunchedEffect(state.created) { state.created?.let { vm.consumeCreated(); onCreated(it) } }
    val pick = rememberImagePicker(vm::addPhoto)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
        Text(stringResource(Res.string.cust_new_title), style = FosTheme.typography.h2, color = c.textPrimary)
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        FosTextField(state.title, { v -> vm.edit { it.copy(title = v.take(120)) } }, stringResource(Res.string.cust_field_title), Modifier.fillMaxWidth())
        FosTextField(state.description, { v -> vm.edit { it.copy(description = v.take(2000)) } }, stringResource(Res.string.cust_field_description), Modifier.fillMaxWidth(), singleLine = false)
        FosTextField(state.address, { v -> vm.edit { it.copy(address = v.take(300)) } }, stringResource(Res.string.cust_field_address), Modifier.fillMaxWidth())
        Text(stringResource(Res.string.cust_field_urgency), style = FosTheme.typography.bodySmall, color = c.textSecondary)
        FosSegmentedControl(listOf(false, true), state.urgent, { u -> vm.edit { it.copy(urgent = u) } }, {
            stringResource(if (it) Res.string.cust_urgent_long else Res.string.cust_normal)
        })
        Text(stringResource(Res.string.cust_field_photos), style = FosTheme.typography.bodySmall, color = c.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
            state.photos.forEachIndexed { i, p ->
                val bitmap = remember(p) { runCatching { p.bytes.decodeToImageBitmap() }.getOrNull() }
                Box {
                    if (bitmap != null) Image(bitmap, null, Modifier.size(76.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    else Box(Modifier.size(76.dp).background(c.bgSurfaceSubtle, RoundedCornerShape(8.dp)))
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(2.dp).size(24.dp).background(c.bgSurface, CircleShape).clickable(role = Role.Button) { vm.removePhoto(i) },
                        contentAlignment = Alignment.Center,
                    ) { FosIcon(FosIcons.Close, c.iconDefault, size = 14.dp) }
                }
            }
            if (pick != null && state.photos.size < 3) Box(
                Modifier.size(76.dp).border(1.dp, c.borderStrong, RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = pick),
                contentAlignment = Alignment.Center,
            ) { FosIcon(FosIcons.Plus, c.iconMuted, size = 24.dp) }
        }
        Spacer(Modifier.size(FosTheme.space.s8))
        FosButton(stringResource(Res.string.cust_send), vm::send, Modifier.fillMaxWidth(), enabled = state.valid && !state.sending)
        Text(stringResource(Res.string.cust_send_hint), style = FosTheme.typography.caption, color = c.textTertiary)
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun RequestDetailScreen(vm: RequestDetailViewModel, onBack: () -> Unit) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    val r = state.request
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            FosIconButton(FosIcons.ChevronLeft, stringResource(Res.string.wiz_back), onBack, style = FosButtonStyle.Ghost)
            Text(r?.number.orEmpty(), style = FosTheme.typography.mono, color = c.textSecondary)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
            state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
            if (r == null) { FosSkeletonList(rows = 3); return@Column }
            Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                Text(r.title, style = FosTheme.typography.h2, color = c.textPrimary)
                Text(
                    listOf(r.address, stringResource(if (r.urgent) Res.string.cust_urgent else Res.string.cust_normal)).joinToString(" · "),
                    style = FosTheme.typography.bodySmall, color = c.textTertiary,
                )
            }
            FosCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                    Text(stringResource(Res.string.cust_status), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                    r.steps.forEach { s ->
                        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).background(if (s.step == RequestStep.Cancelled) c.textDanger else c.bgBrand, CircleShape))
                            val label = stringResource(s.step.labelRes()) + if (s.step == RequestStep.Assigned && r.teamName != null) " · ${r.teamName}" else ""
                            Text(label, Modifier.weight(1f), style = FosTheme.typography.body, color = c.textPrimary)
                            s.atIso?.let { Text(Instant.parse(it).ddMMhhmm(), style = FosTheme.typography.caption, color = c.textTertiary) }
                        }
                    }
                    if (r.open) Text(stringResource(Res.string.cust_due, Instant.parse(r.dueAtIso).ddMMhhmm()), style = FosTheme.typography.caption, color = c.textTertiary)
                }
            }
            r.completionNote?.let { note ->
                FosCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                        Text(stringResource(Res.string.complete_note), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                        Text(note, style = FosTheme.typography.body, color = c.textSecondary)
                    }
                }
            }
            if (r.step == RequestStep.Completed) RatingCard(r, state, vm)
        }
    }
}

@Composable
private fun RatingCard(r: CustomerRequest, state: RequestDetailState, vm: RequestDetailViewModel) {
    val c = FosTheme.colors
    val amber = androidx.compose.ui.graphics.Color(0xFFF59E0B)
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Text(stringResource(if (r.rating == null) Res.string.cust_rate_title else Res.string.cust_rated_title), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
            val shown = r.rating ?: state.stars
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                (1..5).forEach { n ->
                    Text(
                        "★",
                        Modifier.clickable(enabled = r.rating == null, role = Role.Button) { vm.setStars(n) }.padding(2.dp),
                        style = FosTheme.typography.h2, color = if (n <= shown) amber else c.borderStrong,
                    )
                }
            }
            if (r.rating == null) {
                FosTextField(state.comment, vm::editComment, stringResource(Res.string.cust_comment), Modifier.fillMaxWidth(), singleLine = false)
                FosButton(stringResource(Res.string.cust_rate_send), vm::rate, enabled = state.stars > 0 && !state.busy, size = FosButtonSize.Small)
            } else r.comment?.let { Text(it, style = FosTheme.typography.body, color = c.textSecondary) }
        }
    }
}


/** Company side: what the customer added to their request (photos) and how they rated it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomerExtrasCard(workOrderId: String, extras: com.fieldos.core.customers.RequestExtras, showPhotos: Boolean = true) {
    val c = FosTheme.colors
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.cust_company_title), style = FosTheme.typography.title, color = c.textPrimary)
                if (extras.urgent) FosBadge(stringResource(Res.string.cust_urgent), FosBadgeTone.Critical)
            }
            if (showPhotos && extras.photoIds.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                extras.photoIds.forEach { id -> com.fieldos.feature.inspections.PhotoTile(com.fieldos.core.customers.requestPhotoPath(workOrderId, id), 120.dp) }
            }
            extras.rating?.let { stars ->
                Text(stringResource(Res.string.cust_company_rating, "★".repeat(stars) + "☆".repeat(5 - stars)), style = FosTheme.typography.body, color = c.textPrimary)
                extras.comment?.let { Text("“$it”", style = FosTheme.typography.body, color = c.textSecondary) }
            }
            if ((!showPhotos || extras.photoIds.isEmpty()) && extras.rating == null) Text(stringResource(Res.string.cust_company_empty), style = FosTheme.typography.bodySmall, color = c.textTertiary)
        }
    }
}
