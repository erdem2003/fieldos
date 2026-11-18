package com.fieldos.feature.workforce

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.core.session.Role
import com.fieldos.core.session.SessionManager
import com.fieldos.core.session.SessionState
import com.fieldos.core.workforce.AvailabilityMode
import com.fieldos.core.workforce.CreatedInvite
import com.fieldos.core.workforce.InviteRequest
import com.fieldos.core.workforce.MemberDetail
import com.fieldos.core.workforce.MemberUpdate
import com.fieldos.core.workforce.PendingInvite
import com.fieldos.core.workforce.Presence
import com.fieldos.core.workforce.Shift
import com.fieldos.core.workforce.TeamInput
import com.fieldos.core.workforce.WorkforceApi
import com.fieldos.core.workforce.WorkforceMember
import com.fieldos.core.workorders.Team
import com.fieldos.core.workorders.WorkOrder
import com.fieldos.core.workorders.WorkOrderFilter
import com.fieldos.core.workorders.WorkOrdersApi
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.wf_delete_team_open
import fieldos.shared.generated.resources.wf_team_not_found
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

/** Statuses that count as a team's or person's current work. */
val ActiveStatuses = setOf(
    WorkOrderStatus.ASSIGNED, WorkOrderStatus.ACCEPTED, WorkOrderStatus.ON_THE_WAY,
    WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.BLOCKED,
)

/** Team load by active work orders per person (Figma: Workforce / team card). */
enum class TeamLoad { Available, Busy, Overloaded }

fun Team.perPerson(): Double = activeWorkOrders.toDouble() / memberUids.size.coerceAtLeast(1)

fun Team.load(): TeamLoad = when {
    perPerson() < 1.0 -> TeamLoad.Available
    perPerson() <= 2.0 -> TeamLoad.Busy
    else -> TeamLoad.Overloaded
}

/** Bar fill; 2.5 jobs per person reads as full. */
fun Team.loadFraction(): Float = (perPerson() / 2.5).toFloat().coerceIn(0.04f, 1f)

private fun SessionManager.me() = (session.value as? SessionState.Ready)?.me

/** Counted as field staff: roles that share their location (built-in field technician / team leader). */
fun isFieldRole(role: Role): Boolean = role == Role.FieldTechnician || role == Role.TeamLeader

// ---- Teams --------------------------------------------------------------------------------------

data class EditorTarget(val team: Team?)

data class TeamsState(
    val teams: List<Team> = emptyList(),
    val members: Map<String, WorkforceMember> = emptyMap(),
    val nextByTeam: Map<String, WorkOrder> = emptyMap(),
    val skills: List<String> = emptyList(),
    val query: String = "",
    val region: String? = null,
    val skill: String? = null,
    val canManage: Boolean = false,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
    /** null = closed; EditorTarget(null) = new team. */
    val editor: EditorTarget? = null,
    val skillsOpen: Boolean = false,
) {
    val regions: List<String> get() = teams.mapNotNull { it.region }.distinct().sorted()
    val visible: List<Team>
        get() = teams.filter { t ->
            val q = query.trim().lowercase()
            (q.isEmpty() || t.name.lowercase().contains(q) || t.region.orEmpty().lowercase().contains(q) ||
                t.skills.any { it.lowercase().contains(q) }) &&
                (region == null || t.region == region) && (skill == null || skill in t.skills)
        }
    fun fieldCount(isField: (Role) -> Boolean): Int = members.values.count { isField(it.role) }
    val activeCount: Int get() = teams.sumOf { it.activeWorkOrders }
}

/** Shared by the teams list and team detail: saves through the API and refreshes everyone. */
abstract class TeamEditing(
    protected val workforce: WorkforceApi,
    protected val changes: WorkOrderChanges,
) : ViewModel() {
    protected abstract fun setBusy(busy: Boolean, error: StringResource? = null, closeEditor: Boolean = false)

    fun saveTeam(existing: Team?, input: TeamInput) = launchSave {
        if (existing == null) workforce.createTeam(input) else workforce.updateTeam(existing.id, input)
    }

    protected fun launchSave(block: suspend () -> Unit) {
        setBusy(true)
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { setBusy(false, closeEditor = true); changes.notifyChanged() }
                .onFailure { e -> setBusy(false, error = e.messageRes()) }
        }
    }
}

class TeamsViewModel(
    workforce: WorkforceApi,
    private val workOrders: WorkOrdersApi,
    session: SessionManager,
    changes: WorkOrderChanges,
) : TeamEditing(workforce, changes) {
    private val state = MutableStateFlow(TeamsState(canManage = session.me()?.can("teams.manage") == true))
    val uiState: StateFlow<TeamsState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh() } }
    }

    fun refresh() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val teams = async { workforce.teams() }
                val members = async { workforce.members() }
                val skills = async { workforce.skills() }
                // One page of active work, earliest SLA first: the first hit per team is its next deadline.
                val active = async {
                    runCatching { workOrders.list(WorkOrderFilter(ActiveStatuses), limit = 100).items }.getOrDefault(emptyList())
                }
                val next = active.await().filter { it.teamId != null }.groupBy { it.teamId!! }.mapValues { it.value.first() }
                state.update {
                    it.copy(
                        teams = teams.await(), members = members.await().associateBy { m -> m.uid }, skills = skills.await(),
                        nextByTeam = next, loading = false,
                    )
                }
            }.onFailure { e -> state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun search(q: String) = state.update { it.copy(query = q) }
    fun filterRegion(r: String?) = state.update { it.copy(region = r) }
    fun filterSkill(s: String?) = state.update { it.copy(skill = s) }
    fun openEditor(target: EditorTarget?) = state.update { it.copy(editor = target, error = null) }
    fun openSkills(open: Boolean) = state.update { it.copy(skillsOpen = open, error = null) }

    fun saveSkills(skills: List<String>) = launchSave {
        val saved = workforce.setSkills(skills)
        state.update { it.copy(skills = saved, skillsOpen = false) }
    }

    override fun setBusy(busy: Boolean, error: StringResource?, closeEditor: Boolean) =
        state.update { it.copy(busy = busy, error = error, editor = if (closeEditor) null else it.editor) }
}

// ---- Team detail --------------------------------------------------------------------------------

data class TeamDetailState(
    val team: Team? = null,
    val members: List<WorkforceMember> = emptyList(),
    val allMembers: List<WorkforceMember> = emptyList(),
    val active: List<WorkOrder> = emptyList(),
    val recent: List<WorkOrder> = emptyList(),
    val skills: List<String> = emptyList(),
    val canManage: Boolean = false,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
    val editing: Boolean = false,
    val deleting: Boolean = false,
    /** Set once the team is gone; the screen goes back to the list. */
    val deleted: Boolean = false,
) {
    val leader: WorkforceMember? get() = members.firstOrNull { it.uid == team?.leaderUid }
}

class TeamDetailViewModel(
    private val id: String,
    workforce: WorkforceApi,
    private val workOrders: WorkOrdersApi,
    session: SessionManager,
    changes: WorkOrderChanges,
) : TeamEditing(workforce, changes) {
    private val state = MutableStateFlow(TeamDetailState(canManage = session.me()?.can("teams.manage") == true))
    val uiState: StateFlow<TeamDetailState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh() } }
    }

    fun refresh() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val teams = async { workforce.teams() }
                val members = async { workforce.members() }
                val skills = async { workforce.skills() }
                val active = async { workOrders.list(WorkOrderFilter(ActiveStatuses, teamId = id), limit = 50).items }
                val done = async { workOrders.list(WorkOrderFilter(setOf(WorkOrderStatus.COMPLETED), teamId = id), limit = 50).items }
                val team = teams.await().firstOrNull { it.id == id }
                val all = members.await()
                state.update {
                    it.copy(
                        team = team,
                        members = team?.let { t -> all.filter { m -> m.uid in t.memberUids } }.orEmpty()
                            .sortedWith(compareBy({ m -> m.uid != team?.leaderUid }, { m -> m.displayName.lowercase() })),
                        allMembers = all,
                        skills = skills.await(),
                        active = active.await(),
                        recent = done.await().sortedByDescending { w -> w.updatedAtIso }.take(3),
                        loading = false,
                        error = if (team == null) Res.string.wf_team_not_found else null,
                    )
                }
            }.onFailure { e -> state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun edit(open: Boolean) = state.update { it.copy(editing = open, error = null) }

    fun askDelete(open: Boolean) = state.update { it.copy(deleting = open, error = null) }

    fun delete() {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { workforce.deleteTeam(id) }
                .onSuccess { changes.notifyChanged(); state.update { it.copy(busy = false, deleting = false, deleted = true) } }
                .onFailure { e ->
                    val res = if (e is com.fieldos.core.network.ApiException.Conflict) Res.string.wf_delete_team_open else e.messageRes()
                    state.update { it.copy(busy = false, error = res) }
                }
        }
    }

    override fun setBusy(busy: Boolean, error: StringResource?, closeEditor: Boolean) =
        state.update { it.copy(busy = busy, error = error, editing = if (closeEditor) false else it.editing) }
}

// ---- Employees ----------------------------------------------------------------------------------

enum class EmployeeTab(val presences: Set<Presence>) {
    All(Presence.entries.toSet()),
    InField(setOf(Presence.InField)),
    Available(setOf(Presence.Available)),
    OffShift(setOf(Presence.OffShift)),
    Away(setOf(Presence.OnLeave, Presence.Sick)),
}

data class EmployeesState(
    val members: List<WorkforceMember> = emptyList(),
    val teams: List<Team> = emptyList(),
    val invites: List<PendingInvite> = emptyList(),
    val tab: EmployeeTab = EmployeeTab.All,
    val role: Role? = null,
    val teamId: String? = null,
    val query: String = "",
    val canManage: Boolean = false,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
    val inviteOpen: Boolean = false,
    val created: CreatedInvite? = null,
    val createdFor: InviteRequest? = null,
    /** Figma: Dialog · Hesap oluşturuldu — the set-password link of a directly created account. */
    val account: com.fieldos.core.people.PasswordLink? = null,
    val accountName: String? = null,
) {
    val teamNames: Map<String, String> get() = teams.associate { it.id to it.name }
    fun count(tab: EmployeeTab) = members.count { it.presence in tab.presences }
    val visible: List<WorkforceMember>
        get() = members.filter { m ->
            val q = query.trim().lowercase()
            m.presence in tab.presences && (role == null || m.role == role) && (teamId == null || m.teamId == teamId) &&
                (q.isEmpty() || m.displayName.lowercase().contains(q) || m.email.orEmpty().lowercase().contains(q) ||
                    m.skills.any { it.lowercase().contains(q) })
        }
}

class EmployeesViewModel(
    private val workforce: WorkforceApi,
    private val session: SessionManager,
    private val changes: WorkOrderChanges,
    private val people: com.fieldos.core.people.PeopleApi,
) : ViewModel() {
    private val state = MutableStateFlow(EmployeesState(canManage = session.me()?.can("employees.invite") == true))
    val uiState: StateFlow<EmployeesState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { changes.flow.collect { refresh() } }
    }

    fun refresh() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val members = async { workforce.members() }
                val teams = async { workforce.teams() }
                val org = session.me()?.organizationId
                val invites = async {
                    if (state.value.canManage && org != null) runCatching { workforce.invites(org) }.getOrDefault(emptyList())
                    else emptyList()
                }
                // Customers are org members too, but not employees.
                state.update { it.copy(members = members.await().filter { m -> m.role != Role.Customer }, teams = teams.await(), invites = invites.await(), loading = false) }
            }.onFailure { e -> state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun selectTab(tab: EmployeeTab) = state.update { it.copy(tab = tab) }
    fun filterRole(role: Role?) = state.update { it.copy(role = role) }
    fun filterTeam(teamId: String?) = state.update { it.copy(teamId = teamId) }
    fun search(q: String) = state.update { it.copy(query = q) }
    fun openInvite(open: Boolean) = state.update { it.copy(inviteOpen = open, created = null, createdFor = null, account = null, accountName = null, error = null) }

    fun createAccount(account: com.fieldos.core.people.NewAccount) {
        val org = session.me()?.organizationId ?: return
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { people.createAccount(org, account) }
                .onSuccess { l ->
                    state.update { it.copy(busy = false, account = l, accountName = account.displayName) }
                    refresh()
                }
                .onFailure { e -> state.update { it.copy(busy = false, error = e.peopleMessage()) } }
        }
    }

    fun invite(request: InviteRequest) {
        val org = session.me()?.organizationId ?: return
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { workforce.invite(org, request) }
                .onSuccess { c ->
                    state.update { it.copy(busy = false, created = c, createdFor = request) }
                    refresh()
                }
                .onFailure { e -> state.update { it.copy(busy = false, error = e.messageRes()) } }
        }
    }
}

// ---- Employee detail ----------------------------------------------------------------------------

data class EmployeeDetailState(
    val detail: MemberDetail? = null,
    val teams: List<Team> = emptyList(),
    val skills: List<String> = emptyList(),
    val canManage: Boolean = false,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
    /** Working-hours draft; null = not edited. */
    val scheduleDraft: List<Shift?>? = null,
    val leaveDialog: AvailabilityMode? = null,
    val skillsOpen: Boolean = false,
    /** Everyone in the company: the manager picker of the employee card. */
    val members: List<WorkforceMember> = emptyList(),
) {
    val member: WorkforceMember? get() = detail?.member
    val team: Team? get() = teams.firstOrNull { it.id == member?.teamId }
    val schedule: List<Shift?> get() = scheduleDraft ?: member?.schedule?.takeIf { it.size == 7 } ?: DefaultSchedule
}

val DefaultSchedule: List<Shift?> = List(5) { Shift("08:00", "17:00") } + listOf(null, null)

class EmployeeDetailViewModel(
    private val uid: String,
    private val workforce: WorkforceApi,
    session: SessionManager,
    private val changes: WorkOrderChanges,
) : ViewModel() {
    private val state = MutableStateFlow(EmployeeDetailState(canManage = session.me()?.can("employees.position") == true))
    val uiState: StateFlow<EmployeeDetailState> = state.asStateFlow()

    init { refresh() }

    fun refresh() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val detail = async { workforce.member(uid) }
                val teams = async { workforce.teams() }
                val skills = async { workforce.skills() }
                val members = async { runCatching { workforce.members() }.getOrDefault(emptyList()) }
                state.update { it.copy(detail = detail.await(), teams = teams.await(), skills = skills.await(), members = members.await(), loading = false) }
            }.onFailure { e -> state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun editShift(day: Int, shift: Shift?) = state.update { s ->
        s.copy(scheduleDraft = s.schedule.toMutableList().also { it[day] = shift })
    }

    fun discardSchedule() = state.update { it.copy(scheduleDraft = null) }
    fun saveSchedule() = state.value.scheduleDraft?.let { update(MemberUpdate(schedule = it)) }

    /** Leave and sick ask how long first; returning to the schedule applies directly. */
    fun chooseAvailability(mode: AvailabilityMode) {
        if (mode == AvailabilityMode.Schedule) update(MemberUpdate(availability = mode))
        else state.update { it.copy(leaveDialog = mode) }
    }

    fun closeLeaveDialog() = state.update { it.copy(leaveDialog = null) }

    @OptIn(ExperimentalTime::class)
    fun setLeave(mode: AvailabilityMode, days: Int?) {
        val until = days?.let { (Clock.System.now() + it.days).toString() }
        update(MemberUpdate(availability = mode, availabilityUntilIso = until))
    }

    fun openSkills(open: Boolean) = state.update { it.copy(skillsOpen = open, error = null) }
    fun saveSkills(skills: List<String>) = update(MemberUpdate(skills = skills))

    private fun update(change: MemberUpdate) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { workforce.updateMember(uid, change) }
                .onSuccess { m ->
                    state.update { s ->
                        s.copy(detail = s.detail?.copy(member = m), busy = false, scheduleDraft = null, leaveDialog = null, skillsOpen = false)
                    }
                    changes.notifyChanged()
                }
                .onFailure { e -> state.update { it.copy(busy = false, error = e.messageRes()) } }
        }
    }
}
