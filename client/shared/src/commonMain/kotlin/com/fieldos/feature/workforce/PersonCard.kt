package com.fieldos.feature.workforce

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fieldos.core.files.PickedFile
import com.fieldos.core.files.canDownloadFiles
import com.fieldos.core.files.downloadBytes
import com.fieldos.core.files.rememberFilePicker
import com.fieldos.core.network.ApiException
import com.fieldos.core.people.CardUpdate
import com.fieldos.core.people.EmployeeDocument
import com.fieldos.core.people.PasswordLink
import com.fieldos.core.people.PeopleApi
import com.fieldos.core.people.PersonCard
import com.fieldos.core.workforce.WorkforceMember
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

// ---- state ------------------------------------------------------------------------------------------

data class PersonCardState(
    val card: PersonCard? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: StringResource? = null,
    /** The identity number after "Göster"; cleared when the card is left. */
    val nationalId: String? = null,
    val editing: Boolean = false,
    val uploading: Boolean = false,
    val link: PasswordLink? = null,
    val deleting: EmployeeDocument? = null,
)

/** Error text for the people endpoints (422 invalid, 410 link gone, 503 encryption key missing, ...). */
fun Throwable.peopleMessage(): StringResource = when ((this as? ApiException.Server)?.status) {
    422 -> Res.string.pc_error_invalid
    410 -> Res.string.pc_error_gone
    413 -> Res.string.pc_error_too_large
    415 -> Res.string.pc_error_type
    503 -> Res.string.pc_error_not_configured
    else -> if (this is ApiException.Conflict) Res.string.pc_error_email_taken else messageRes()
}

class PersonCardViewModel(private val uid: String, private val api: PeopleApi) : ViewModel() {
    private val state = MutableStateFlow(PersonCardState())
    val uiState: StateFlow<PersonCardState> = state.asStateFlow()

    init { refresh() }

    fun refresh() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { api.card(uid) }
                .onSuccess { c -> state.update { it.copy(card = c, loading = false) } }
                .onFailure { e -> state.update { it.copy(loading = false, error = e.peopleMessage()) } }
        }
    }

    private fun run(block: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { state.update { it.copy(busy = false) } }
                .onFailure { e -> state.update { it.copy(busy = false, error = e.peopleMessage()) } }
        }
    }

    fun edit(open: Boolean) = state.update { it.copy(editing = open, error = null) }
    fun upload(open: Boolean) = state.update { it.copy(uploading = open, error = null) }
    fun askDelete(doc: EmployeeDocument?) = state.update { it.copy(deleting = doc) }
    fun closeLink() = state.update { it.copy(link = null) }
    fun hideNationalId() = state.update { it.copy(nationalId = null) }

    fun save(change: CardUpdate) = run {
        val c = api.update(uid, change)
        state.update { it.copy(card = c, editing = false) }
    }

    fun revealNationalId() = run {
        val id = api.revealNationalId(uid)
        state.update { it.copy(nationalId = id) }
    }

    fun addDocument(title: String, expiresOn: String?, file: PickedFile) = run {
        api.addDocument(uid, title, expiresOn, file.bytes, file.mimeType)
        state.update { it.copy(card = api.card(uid), uploading = false) }
    }

    fun openDocument(doc: EmployeeDocument) = run {
        val bytes = api.openDocument(uid, doc.id)
        val ext = when (doc.contentType) {
            "application/pdf" -> "pdf"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        downloadBytes("${doc.title}.$ext", bytes, doc.contentType)
    }

    fun deleteDocument(doc: EmployeeDocument) = run {
        api.deleteDocument(uid, doc.id)
        state.update { it.copy(card = api.card(uid), deleting = null) }
    }

    fun passwordLink(sendEmail: Boolean) = run {
        val l = api.passwordLink(uid, sendEmail)
        state.update { it.copy(link = l) }
    }
}

// ---- helpers ----------------------------------------------------------------------------------------

/** "2026-12-02" -> "02.12.2026". */
fun isoToDisplay(iso: String?): String? = iso?.split("-")?.takeIf { it.size == 3 }?.let { (y, m, d) -> "$d.$m.$y" }

/** "02.12.2026" (or ISO) -> "2026-12-02"; null when empty; "" when not a date (shows an error). */
fun displayToIso(text: String): String? {
    val t = text.trim()
    if (t.isEmpty()) return null
    Regex("^(\\d{1,2})[./](\\d{1,2})[./](\\d{4})$").matchEntire(t)?.destructured?.let { (d, m, y) ->
        if (m.toInt() in 1..12 && d.toInt() in 1..31) return "$y-${m.padStart(2, '0')}-${d.padStart(2, '0')}"
    }
    return if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(t)) t else ""
}

private val EmploymentTypes = listOf("full_time", "part_time", "contractor", "intern")

@Composable
private fun employmentLabel(type: String?): String = when (type) {
    "full_time" -> stringResource(Res.string.pc_full_time)
    "part_time" -> stringResource(Res.string.pc_part_time)
    "contractor" -> stringResource(Res.string.pc_contractor)
    "intern" -> stringResource(Res.string.pc_intern)
    else -> "—"
}

@Composable
private fun Field(label: String, value: String?, modifier: Modifier = Modifier, mono: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s2)) {
        Text(label, style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically) {
            Text(
                value?.takeIf { it.isNotBlank() } ?: "—",
                style = if (mono) FosTheme.typography.mono else FosTheme.typography.body,
                color = if (value.isNullOrBlank()) FosTheme.colors.textTertiary else FosTheme.colors.textPrimary,
            )
            trailing?.invoke()
        }
    }
}

@Composable
private fun FieldRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s24), content = content)

@Composable
private fun SectionCard(title: String, badge: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = FosTheme.space.s20, vertical = FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title.uppercase(), Modifier.weight(1f), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
                badge?.invoke()
            }
            content()
        }
    }
}

@Composable
fun DocumentStatusBadge(status: String) = when (status) {
    "expired" -> FosBadge(stringResource(Res.string.pc_doc_expired), FosBadgeTone.Critical)
    "expiring" -> FosBadge(stringResource(Res.string.pc_doc_expiring), FosBadgeTone.Warning)
    "valid" -> FosBadge(stringResource(Res.string.pc_doc_valid), FosBadgeTone.Success)
    else -> FosBadge(stringResource(Res.string.pc_doc_no_expiry), FosBadgeTone.Neutral, showDot = false)
}

// ---- web card sections (Figma: Web · Çalışan kartı) --------------------------------------------------

/** Left column of the "Genel bilgiler" tab. [members] feed the manager picker of the edit dialog. */
@Composable
fun PersonInfoCards(vm: PersonCardViewModel, members: List<WorkforceMember>) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val card = state.card
    val c = FosTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        if (card == null) {
            if (state.loading) FosSkeletonList(rows = 3)
            return@Column
        }
        if (card.can("edit_work") || card.can("edit_contact") || card.can("edit_sensitive")) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FosButton(stringResource(Res.string.pc_edit), { vm.edit(true) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Settings)
            }
        }
        val w = card.work
        SectionCard(stringResource(Res.string.pc_work)) {
            FieldRow {
                Field(stringResource(Res.string.pc_position), w.position, Modifier.weight(1f))
                Field(stringResource(Res.string.pc_department), w.department, Modifier.weight(1f))
                Field(stringResource(Res.string.pc_employee_no), w.employeeNo, Modifier.weight(1f), mono = true)
            }
            FieldRow {
                Field(stringResource(Res.string.pc_start_date), isoToDisplay(w.startDate), Modifier.weight(1f))
                Field(stringResource(Res.string.pc_employment), employmentLabel(w.employmentType).takeIf { w.employmentType != null }, Modifier.weight(1f))
                Field(stringResource(Res.string.pc_manager), w.managerName, Modifier.weight(1f))
            }
        }
        val contact = card.contact
        val emergency = card.emergency
        if (contact != null && emergency != null) {
            SectionCard(stringResource(Res.string.pc_contact)) {
                FieldRow {
                    Field(stringResource(Res.string.pc_mobile), contact.mobile, Modifier.weight(1f))
                    Field(stringResource(Res.string.pc_work_email), card.email, Modifier.weight(1f))
                    Field(stringResource(Res.string.pc_personal_email), contact.personalEmail, Modifier.weight(1f))
                }
                Field(stringResource(Res.string.pc_address), contact.address)
            }
            SectionCard(stringResource(Res.string.pc_emergency)) {
                FieldRow {
                    Field(stringResource(Res.string.pc_full_name), emergency.name, Modifier.weight(1f))
                    Field(stringResource(Res.string.pc_relation), emergency.relation, Modifier.weight(1f))
                    Field(stringResource(Res.string.pc_phone), emergency.phone, Modifier.weight(1f))
                }
            }
        } else {
            LockedCard(stringResource(Res.string.pc_contact), stringResource(Res.string.pc_locked_contact), null)
        }
        val sensitive = card.sensitive
        val docs = card.documents
        val kvkk: @Composable () -> Unit = { FosBadge(stringResource(Res.string.pc_kvkk), FosBadgeTone.Warning) }
        if (sensitive != null && docs != null) {
            SectionCard(stringResource(Res.string.pc_identity), kvkk) {
                FieldRow {
                    val shown = state.nationalId
                    Field(
                        stringResource(Res.string.pc_national_id),
                        shown ?: sensitive.nationalIdLast3?.let { "••••••••$it" },
                        Modifier.weight(1f), mono = true,
                    ) {
                        if (sensitive.hasNationalId) FosButton(
                            stringResource(if (shown == null) Res.string.pc_show else Res.string.pc_hide),
                            { if (shown == null) vm.revealNationalId() else vm.hideNationalId() },
                            style = FosButtonStyle.Ghost, size = FosButtonSize.Small, enabled = !state.busy,
                        )
                    }
                    Field(stringResource(Res.string.pc_birth_date), isoToDisplay(sensitive.birthDate), Modifier.weight(1f))
                    Field(stringResource(Res.string.pc_license), sensitive.licenseClass, Modifier.weight(1f))
                }
                FosDivider()
                Text(stringResource(Res.string.pc_documents_count, docs.size), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                if (docs.isEmpty()) Text(stringResource(Res.string.pc_no_documents), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                docs.forEach { d -> DocumentRow(d, onOpen = { vm.openDocument(d) }, onDelete = if (card.can("manage_documents")) ({ vm.askDelete(d) }) else null) }
                if (card.can("manage_documents")) FosButton(
                    stringResource(Res.string.pc_upload), { vm.upload(true) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Paperclip,
                )
                Text(stringResource(Res.string.pc_identity_note), style = FosTheme.typography.caption, color = c.textTertiary)
            }
        } else if (docs != null) {
            // The person themselves: own documents, no identity number.
            SectionCard(stringResource(Res.string.pc_documents)) {
                if (docs.isEmpty()) Text(stringResource(Res.string.pc_no_documents), style = FosTheme.typography.bodySmall, color = c.textTertiary)
                docs.forEach { d -> DocumentRow(d, onOpen = { vm.openDocument(d) }, onDelete = null) }
            }
        } else {
            LockedCard(
                stringResource(Res.string.pc_identity), stringResource(Res.string.pc_locked_identity),
                stringResource(Res.string.pc_documents_summary, card.documentsTotal, card.documentsExpired, card.documentsExpiring).takeIf { card.documentsTotal > 0 },
                kvkk,
            )
        }
    }
    val card2 = state.card ?: return
    if (state.editing) EditPersonDialog(card2, members, state.busy, state.error, { vm.edit(false) }, vm::save)
    if (state.uploading) UploadDocumentDialog(state.busy, state.error, { vm.upload(false) }, vm::addDocument)
    state.deleting?.let { d ->
        WorkforceDialog(stringResource(Res.string.pc_delete_title, d.title), { vm.askDelete(null) }, width = 460.dp, footer = {
            FosButton(stringResource(Res.string.wf_cancel), { vm.askDelete(null) }, style = FosButtonStyle.Secondary)
            FosButton(stringResource(Res.string.pc_delete), { vm.deleteDocument(d) }, style = FosButtonStyle.Danger, enabled = !state.busy)
        }) { Text(stringResource(Res.string.pc_delete_body), style = FosTheme.typography.body, color = FosTheme.colors.textSecondary) }
    }
    state.link?.let { PasswordLinkDialog(card2.displayName, it, vm::closeLink) }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun DocumentRow(d: EmployeeDocument, onOpen: () -> Unit, onDelete: (() -> Unit)?) {
    val c = FosTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = FosTheme.space.s4), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
        FosIcon(FosIcons.Doc, c.iconDefault, size = 20.dp)
        Column(Modifier.weight(1f)) {
            Text(d.title, style = FosTheme.typography.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${d.contentType.substringAfter('/').uppercase()} · ${runCatching { Instant.parse(d.uploadedAtIso).ddMMhhmm() }.getOrDefault("")}",
                style = FosTheme.typography.caption, color = c.textTertiary,
            )
        }
        isoToDisplay(d.expiresOn)?.let { Text(stringResource(Res.string.pc_expires, it), style = FosTheme.typography.bodySmall, color = c.textSecondary) }
        DocumentStatusBadge(d.status)
        if (canDownloadFiles) FosButton(stringResource(Res.string.pc_open), onOpen, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
        if (onDelete != null) FosButton(stringResource(Res.string.pc_delete), onDelete, style = FosButtonStyle.Ghost, size = FosButtonSize.Small)
    }
}

@Composable
private fun LockedCard(title: String, message: String, summary: String?, badge: (@Composable () -> Unit)? = null) {
    SectionCard(title, badge) {
        Column(
            Modifier.fillMaxWidth().background(FosTheme.colors.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.md))
                .border(1.dp, FosTheme.colors.borderDefault, RoundedCornerShape(FosTheme.radius.md)).padding(FosTheme.space.s24),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8),
        ) {
            FosIcon(FosIcons.Alert, FosTheme.colors.iconMuted, size = 20.dp)
            Text(stringResource(Res.string.pc_locked_title), style = FosTheme.typography.bodyStrong, color = FosTheme.colors.textPrimary)
            Text(message, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary, textAlign = TextAlign.Center)
            summary?.let { Text(it, style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary) }
        }
    }
}

/** Right column: account actions (Figma: Card · Hesap). */
@Composable
fun AccountActionsCard(vm: PersonCardViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val card = state.card ?: return
    if (!card.can("password_link")) return
    var ask by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf(true) }
    InfoCard(stringResource(Res.string.pc_account)) {
        KeyValueRow(stringResource(Res.string.pc_work_email), card.email ?: "—")
        Text(stringResource(Res.string.pc_link_hint), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        FosButton(stringResource(Res.string.pc_password_link), { ask = true }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = !state.busy)
    }
    if (ask) WorkforceDialog(stringResource(Res.string.pc_password_link), { ask = false }, width = 460.dp, footer = {
        FosButton(stringResource(Res.string.wf_cancel), { ask = false }, style = FosButtonStyle.Secondary)
        FosButton(stringResource(Res.string.pc_create_link), { ask = false; vm.passwordLink(email) }, enabled = !state.busy)
    }) {
        Text(stringResource(Res.string.pc_link_replaces), style = FosTheme.typography.body, color = FosTheme.colors.textSecondary)
        FosCheckbox(email, { email = it }, stringResource(Res.string.pc_send_email))
    }
}

/** Figma: Dialog · Hesap oluşturuldu (also after a new link for an existing account). */
@OptIn(ExperimentalTime::class)
@Composable
fun PasswordLinkDialog(name: String, link: PasswordLink, onClose: () -> Unit, onAnother: (() -> Unit)? = null, created: Boolean = false) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val c = FosTheme.colors
    WorkforceDialog(stringResource(if (created) Res.string.pc_created_title else Res.string.pc_link_title), onClose, footer = {
        if (onAnother != null) FosButton(stringResource(Res.string.pc_add_another), onAnother, style = FosButtonStyle.Secondary, icon = FosIcons.Plus)
        FosButton(stringResource(Res.string.pc_close), onClose)
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.background(c.bgSuccessSubtle, RoundedCornerShape(20.dp)).padding(FosTheme.space.s8)) { FosIcon(FosIcons.Check, c.statusSuccess, size = 24.dp) }
            Text(stringResource(if (created) Res.string.pc_created_body else Res.string.pc_link_body, name), style = FosTheme.typography.title, color = c.textPrimary)
        }
        Text(stringResource(Res.string.pc_link_label), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).background(c.bgSurfaceSubtle, RoundedCornerShape(FosTheme.radius.md))
                    .border(1.dp, c.borderDefault, RoundedCornerShape(FosTheme.radius.md)).padding(horizontal = FosTheme.space.s12, vertical = FosTheme.space.s8),
            ) { Text(link.link, style = FosTheme.typography.monoSmall, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            FosButton(
                stringResource(if (copied) Res.string.wf_copied else Res.string.pc_copy),
                { clipboard.setText(AnnotatedString(link.link)); copied = true }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small,
            )
        }
        Text(
            stringResource(Res.string.pc_link_valid, runCatching { Instant.parse(link.expiresAtIso).ddMMhhmm() }.getOrDefault("")),
            style = FosTheme.typography.caption, color = c.textTertiary,
        )
        if (link.emailed) FosBanner(stringResource(Res.string.pc_link_emailed), FosBannerTone.Info)
        Text(stringResource(Res.string.pc_link_private), style = FosTheme.typography.caption, color = c.textTertiary)
    }
}

// ---- dialogs ----------------------------------------------------------------------------------------

/** Figma: Dialog · Çalışan bilgilerini düzenle. Sections the viewer may not change are not shown. */
@Composable
private fun EditPersonDialog(
    card: PersonCard,
    members: List<WorkforceMember>,
    busy: Boolean,
    error: StringResource?,
    onDismiss: () -> Unit,
    onSave: (CardUpdate) -> Unit,
) {
    val w = card.work
    var position by remember { mutableStateOf(w.position.orEmpty()) }
    var department by remember { mutableStateOf(w.department.orEmpty()) }
    var employeeNo by remember { mutableStateOf(w.employeeNo.orEmpty()) }
    var start by remember { mutableStateOf(isoToDisplay(w.startDate).orEmpty()) }
    var employment by remember { mutableStateOf(w.employmentType) }
    var manager by remember { mutableStateOf(members.firstOrNull { it.uid == w.managerUid }) }
    val ct = card.contact
    var mobile by remember { mutableStateOf(ct?.mobile.orEmpty()) }
    var personalEmail by remember { mutableStateOf(ct?.personalEmail.orEmpty()) }
    var address by remember { mutableStateOf(ct?.address.orEmpty()) }
    val em = card.emergency
    var emName by remember { mutableStateOf(em?.name.orEmpty()) }
    var emRelation by remember { mutableStateOf(em?.relation.orEmpty()) }
    var emPhone by remember { mutableStateOf(em?.phone.orEmpty()) }
    val se = card.sensitive
    var nationalId by remember { mutableStateOf("") }
    var birth by remember { mutableStateOf(isoToDisplay(se?.birthDate).orEmpty()) }
    var license by remember { mutableStateOf(se?.licenseClass.orEmpty()) }
    val startIso = displayToIso(start)
    val birthIso = displayToIso(birth)
    val datesOk = startIso != "" && birthIso != ""
    val idOk = nationalId.isBlank() || Regex("^[1-9]\\d{10}$").matches(nationalId.trim())
    fun v(s: String) = s.trim().ifEmpty { null }
    WorkforceDialog(stringResource(Res.string.pc_edit_title), onDismiss, width = 720.dp, footer = {
        FosButton(stringResource(Res.string.wf_cancel), onDismiss, style = FosButtonStyle.Secondary)
        FosButton(stringResource(Res.string.wf_save), {
            onSave(
                CardUpdate(
                    work = if (card.can("edit_work")) mapOf(
                        "position" to v(position), "department" to v(department), "employee_no" to v(employeeNo),
                        "start_date" to startIso, "employment_type" to employment, "manager_uid" to manager?.uid,
                    ) else null,
                    contact = if (card.can("edit_contact")) mapOf("mobile" to v(mobile), "personal_email" to v(personalEmail), "address" to v(address)) else null,
                    emergency = if (card.can("edit_contact")) mapOf("name" to v(emName), "relation" to v(emRelation), "phone" to v(emPhone)) else null,
                    sensitive = if (card.can("edit_sensitive")) buildMap {
                        // Empty: keep the stored number (it is never sent back to the client).
                        if (nationalId.isNotBlank()) put("national_id", nationalId.trim())
                        put("birth_date", birthIso)
                        put("license_class", v(license))
                    } else null,
                ),
            )
        }, enabled = !busy && datesOk && idOk)
    }) {
        Text(card.displayName, style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        val dateHelp = stringResource(Res.string.pc_date_hint)
        if (card.can("edit_work")) {
            Overline(stringResource(Res.string.pc_work))
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                FosTextField(position, { position = it.take(80) }, stringResource(Res.string.pc_position), Modifier.weight(1f))
                FosTextField(department, { department = it.take(80) }, stringResource(Res.string.pc_department), Modifier.weight(1f))
                FosTextField(employeeNo, { employeeNo = it.take(40) }, stringResource(Res.string.pc_employee_no), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalAlignment = Alignment.Bottom) {
                FosTextField(start, { start = it.take(10) }, stringResource(Res.string.pc_start_date), Modifier.weight(1f), placeholder = "14.03.2022",
                    error = if (startIso == "") dateHelp else null)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                    Text(stringResource(Res.string.pc_employment), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
                    FilterMenu(Res.string.pc_value, employment, EmploymentTypes, { employmentLabel(it) }, noneLabel = Res.string.pc_not_set) { employment = it }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                    Text(stringResource(Res.string.pc_manager), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
                    FilterMenu(Res.string.pc_value, manager, members.filter { it.uid != card.uid }, { it.displayName }, noneLabel = Res.string.pc_not_set) { manager = it }
                }
            }
        }
        if (card.can("edit_contact")) {
            Overline(stringResource(Res.string.pc_contact))
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                FosTextField(mobile, { mobile = it.take(20) }, stringResource(Res.string.pc_mobile), Modifier.weight(1f))
                FosTextField(personalEmail, { personalEmail = it.take(120) }, stringResource(Res.string.pc_personal_email), Modifier.weight(1f))
            }
            FosTextField(address, { address = it.take(300) }, stringResource(Res.string.pc_address), Modifier.fillMaxWidth())
            Overline(stringResource(Res.string.pc_emergency))
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                FosTextField(emName, { emName = it.take(80) }, stringResource(Res.string.pc_full_name), Modifier.weight(1f))
                FosTextField(emRelation, { emRelation = it.take(40) }, stringResource(Res.string.pc_relation), Modifier.weight(1f))
                FosTextField(emPhone, { emPhone = it.take(20) }, stringResource(Res.string.pc_phone), Modifier.weight(1f))
            }
        }
        if (card.can("edit_sensitive")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Overline(stringResource(Res.string.pc_identity)) }
                FosBadge(stringResource(Res.string.pc_kvkk), FosBadgeTone.Warning)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                FosTextField(
                    nationalId, { nationalId = it.filter(Char::isDigit).take(11) }, stringResource(Res.string.pc_national_id), Modifier.weight(1f),
                    placeholder = se?.nationalIdLast3?.let { "••••••••$it" } ?: "",
                    helper = stringResource(Res.string.pc_national_id_help), error = if (!idOk) stringResource(Res.string.pc_national_id_bad) else null,
                )
                FosTextField(birth, { birth = it.take(10) }, stringResource(Res.string.pc_birth_date), Modifier.weight(1f), placeholder = "08.06.1991",
                    error = if (birthIso == "") dateHelp else null)
                FosTextField(license, { license = it.take(20) }, stringResource(Res.string.pc_license), Modifier.weight(1f))
            }
        }
        Text(stringResource(Res.string.pc_edit_note), style = FosTheme.typography.caption, color = FosTheme.colors.textTertiary)
        error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
}

@Composable
private fun Overline(text: String) =
    Text(text.uppercase(), Modifier.padding(top = FosTheme.space.s4), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)

@Composable
private fun UploadDocumentDialog(busy: Boolean, error: StringResource?, onDismiss: () -> Unit, onUpload: (String, String?, PickedFile) -> Unit) {
    var title by remember { mutableStateOf("") }
    var expires by remember { mutableStateOf("") }
    var file by remember { mutableStateOf<PickedFile?>(null) }
    val pick = rememberFilePicker(listOf("application/pdf", "image/jpeg", "image/png", "image/webp")) { f ->
        file = f
        if (title.isBlank()) title = f.name.substringBeforeLast('.').take(80)
    }
    val iso = displayToIso(expires)
    WorkforceDialog(stringResource(Res.string.pc_upload), onDismiss, width = 520.dp, footer = {
        FosButton(stringResource(Res.string.wf_cancel), onDismiss, style = FosButtonStyle.Secondary)
        FosButton(stringResource(Res.string.pc_upload), { file?.let { onUpload(title.trim(), iso, it) } }, enabled = !busy && file != null && title.isNotBlank() && iso != "")
    }) {
        FosTextField(title, { title = it.take(80) }, stringResource(Res.string.pc_doc_title), Modifier.fillMaxWidth(), placeholder = stringResource(Res.string.pc_doc_title_hint))
        FosTextField(expires, { expires = it.take(10) }, stringResource(Res.string.pc_doc_expiry), Modifier.fillMaxWidth(), placeholder = "02.12.2026",
            helper = stringResource(Res.string.pc_doc_expiry_help), error = if (iso == "") stringResource(Res.string.pc_date_hint) else null)
        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12), verticalAlignment = Alignment.CenterVertically) {
            if (pick != null) FosButton(stringResource(Res.string.pc_choose_file), pick, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Paperclip)
            Text(file?.name ?: stringResource(Res.string.pc_file_types), style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
    }
}
