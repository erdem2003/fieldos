package com.fieldos.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fieldos.core.assets.Asset
import com.fieldos.core.assets.AssetsApi
import com.fieldos.core.workforce.WorkforceApi
import com.fieldos.core.workforce.WorkforceMember
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderFilter
import com.fieldos.core.workorders.WorkOrdersApi
import com.fieldos.designsystem.component.FosSearchField
import com.fieldos.designsystem.component.label
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Where a picked result leads. */
sealed interface SearchHit {
    data class Job(val workOrder: WorkOrder) : SearchHit
    data class Equipment(val asset: Asset) : SearchHit
    data class TeamHit(val team: Team) : SearchHit
    data class Person(val member: WorkforceMember, val teamName: String?) : SearchHit
}

data class GlobalSearchState(
    val query: String = "",
    val workOrders: List<WorkOrder> = emptyList(),
    val assets: List<Asset> = emptyList(),
    val teams: List<Team> = emptyList(),
    val people: List<Pair<WorkforceMember, String?>> = emptyList(),
    val loading: Boolean = false,
    val selected: Int = 0,
) {
    val open: Boolean get() = query.trim().length >= MIN_QUERY
    val hits: List<SearchHit>
        get() = workOrders.map { SearchHit.Job(it) } + assets.map { SearchHit.Equipment(it) } +
            teams.map { SearchHit.TeamHit(it) } + people.map { (m, t) -> SearchHit.Person(m, t) }
}

private const val MIN_QUERY = 2
private const val PER_GROUP = 3

/** Figma: Web · Genel arama — the top bar search over work orders, equipment, teams and people. */
class GlobalSearchViewModel(
    private val workOrders: WorkOrdersApi,
    private val assets: AssetsApi,
    private val workforce: WorkforceApi,
) : ViewModel() {
    private val state = MutableStateFlow(GlobalSearchState())
    val uiState: StateFlow<GlobalSearchState> = state.asStateFlow()
    private var job: Job? = null

    // Equipment, teams and people are small lists: fetched once per search session and filtered here.
    private var cache: Triple<List<Asset>, List<Team>, List<WorkforceMember>>? = null

    fun type(query: String) {
        state.update { it.copy(query = query, selected = 0) }
        job?.cancel()
        if (query.trim().length < MIN_QUERY) {
            state.update { it.copy(workOrders = emptyList(), assets = emptyList(), teams = emptyList(), people = emptyList(), loading = false) }
            return
        }
        job = viewModelScope.launch {
            delay(250)
            state.update { it.copy(loading = true) }
            val words = fold(query).split(' ').filter { it.isNotBlank() }
            fun matches(vararg fields: String?) = fold(fields.filterNotNull().joinToString(" ")).let { text -> words.all { it in text } }
            val jobs = async { runCatching { workOrders.list(WorkOrderFilter(text = query.trim()), limit = PER_GROUP).items }.getOrDefault(emptyList()) }
            val lists = cache ?: runCatching {
                val a = async { assets.list() }
                val t = async { workforce.teams() }
                val m = async { workforce.members() }
                Triple(a.await(), t.await(), m.await())
            }.getOrNull()?.also { cache = it }
            val (allAssets, allTeams, allMembers) = lists ?: Triple(emptyList(), emptyList(), emptyList())
            val teamNames = allTeams.associate { it.id to it.name }
            state.update {
                it.copy(
                    workOrders = jobs.await(),
                    assets = allAssets.filter { a -> matches(a.code, a.name, a.category, a.region, a.serial) }.take(PER_GROUP),
                    teams = allTeams.filter { t -> matches(t.name, t.region, t.skills.joinToString(" ")) }.take(PER_GROUP),
                    people = allMembers.filter { m -> matches(m.displayName, m.email, m.skills.joinToString(" ")) }
                        .take(PER_GROUP).map { m -> m to m.teamId?.let(teamNames::get) },
                    loading = false,
                )
            }
        }
    }

    fun move(delta: Int) = state.update { s -> s.copy(selected = (s.selected + delta).coerceIn(0, (s.hits.size - 1).coerceAtLeast(0))) }

    fun close() {
        job?.cancel()
        cache = null
        state.value = GlobalSearchState()
    }
}

private val Folds = mapOf('ı' to 'i', 'İ' to 'i', 'I' to 'i', 'ş' to 's', 'Ş' to 's', 'ğ' to 'g', 'Ğ' to 'g', 'ü' to 'u', 'Ü' to 'u', 'ö' to 'o', 'Ö' to 'o', 'ç' to 'c', 'Ç' to 'c')

/** Same idea as the server: case and Turkish letters do not matter ("kadikoy" finds Kadıköy). */
internal fun fold(text: String): String = text.map { Folds[it] ?: it }.joinToString("").lowercase()

@Composable
fun GlobalSearch(
    vm: GlobalSearchViewModel,
    placeholder: String,
    modifier: Modifier = Modifier,
    onOpen: (SearchHit) -> Unit,
    onAllWorkOrders: (String) -> Unit,
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    fun pick(hit: SearchHit) { vm.close(); onOpen(hit) }
    Box(modifier) {
        FosSearchField(
            state.query, vm::type, placeholder,
            Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || !state.open) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionDown -> { vm.move(1); true }
                    Key.DirectionUp -> { vm.move(-1); true }
                    Key.Enter -> { state.hits.getOrNull(state.selected)?.let(::pick); true }
                    Key.Escape -> { vm.close(); true }
                    else -> false
                }
            },
            shortcut = null,
        )
        if (state.open) Popup(offset = IntOffset(0, 44), onDismissRequest = vm::close, properties = PopupProperties(focusable = false)) {
            Results(state, ::pick) { val q = state.query.trim(); vm.close(); onAllWorkOrders(q) }
        }
    }
}

@Composable
private fun Results(state: GlobalSearchState, onPick: (SearchHit) -> Unit, onAll: () -> Unit) {
    val c = FosTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier.width(520.dp).shadow(16.dp, shape).background(c.bgSurface, shape).border(1.dp, c.borderDefault, shape).padding(vertical = FosTheme.space.s8),
    ) {
        val hits = state.hits
        if (hits.isEmpty()) {
            Text(
                stringResource(if (state.loading) Res.string.search_loading else Res.string.search_empty),
                Modifier.padding(horizontal = 14.dp, vertical = FosTheme.space.s12), style = FosTheme.typography.bodySmall, color = c.textTertiary,
            )
        }
        var index = 0
        @Composable
        fun group(title: org.jetbrains.compose.resources.StringResource, items: List<SearchHit>) {
            if (items.isEmpty()) return
            Text(stringResource(title).uppercase(), Modifier.padding(start = 14.dp, end = 14.dp, top = FosTheme.space.s8, bottom = FosTheme.space.s4), style = FosTheme.typography.overline, color = c.textTertiary)
            items.forEach { hit ->
                val i = index++
                Row(
                    Modifier.fillMaxWidth().background(if (i == state.selected) c.bgBrandSubtle else c.bgSurface).clickable { onPick(hit) }
                        .padding(horizontal = 14.dp, vertical = FosTheme.space.s8),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    val (lead, main, meta) = when (hit) {
                        is SearchHit.Job -> Triple(hit.workOrder.number, hit.workOrder.title, hit.workOrder.status.label())
                        is SearchHit.Equipment -> Triple(hit.asset.code, hit.asset.name, hit.asset.region.orEmpty())
                        is SearchHit.TeamHit -> Triple(null, hit.team.name, hit.team.region.orEmpty())
                        is SearchHit.Person -> Triple(null, hit.member.displayName, hit.teamName.orEmpty())
                    }
                    lead?.let { Text(it, style = FosTheme.typography.monoSmall, color = c.textTertiary) }
                    Text(main, Modifier.weight(1f), style = FosTheme.typography.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(meta, style = FosTheme.typography.caption, color = c.textTertiary, maxLines = 1)
                }
            }
        }
        group(Res.string.search_group_work, hits.filterIsInstance<SearchHit.Job>())
        group(Res.string.search_group_assets, hits.filterIsInstance<SearchHit.Equipment>())
        group(Res.string.search_group_people, hits.filter { it is SearchHit.TeamHit || it is SearchHit.Person })
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.search_all_work), Modifier.weight(1f).clickable(onClick = onAll), style = FosTheme.typography.bodySmall, color = c.textBrand)
            Text(stringResource(Res.string.search_keys), style = FosTheme.typography.caption, color = c.textTertiary)
        }
    }
}

/** "Tüm iş emri sonuçları": the work order list picks this up and searches it. */
class WorkOrderSearchRequest {
    val query = MutableStateFlow<String?>(null)
}
