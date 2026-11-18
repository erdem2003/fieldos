package com.fieldos.feature.workforce

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.core.people.CardUpdate
import com.fieldos.core.people.PersonCard
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Figma: Mobile · Bilgilerim — the person's own card: work details read only, contact editable. */
@Composable
fun MyInfoScreen(uid: String, onBack: () -> Unit) {
    val vm = koinViewModel<PersonCardViewModel>(key = "me-$uid") { parametersOf(uid) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    var editing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(c.bgCanvas).verticalScroll(rememberScrollState()).padding(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
        Row(Modifier.clickable(role = Role.Button, onClick = onBack).padding(vertical = FosTheme.space.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            FosIcon(FosIcons.ChevronLeft, c.iconDefault, size = 20.dp)
            Text(stringResource(Res.string.pc_my_info), style = FosTheme.typography.h2, color = c.textPrimary)
        }
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        val card = state.card
        if (card == null) {
            if (state.loading) FosSkeletonList(rows = 3)
            return@Column
        }
        val w = card.work
        Group(stringResource(Res.string.pc_work)) {
            Line(stringResource(Res.string.pc_position), w.position)
            Line(stringResource(Res.string.pc_department), w.department)
            Line(stringResource(Res.string.pc_employee_no), w.employeeNo)
            Line(stringResource(Res.string.pc_manager), w.managerName, last = true)
        }
        val ct = card.contact
        val em = card.emergency
        if (ct != null && em != null) {
            Group(stringResource(Res.string.pc_contact)) {
                Line(stringResource(Res.string.pc_mobile), ct.mobile) { editing = true }
                Line(stringResource(Res.string.pc_personal_email), ct.personalEmail) { editing = true }
                Line(stringResource(Res.string.pc_address), ct.address, last = true) { editing = true }
            }
            Group(stringResource(Res.string.pc_emergency)) {
                Line(listOfNotNull(em.name, em.relation).joinToString(" · ").ifEmpty { stringResource(Res.string.pc_not_set) }, em.phone) { editing = true }
                Line(stringResource(Res.string.pc_change), null, last = true, tint = c.textBrand) { editing = true }
            }
        }
        val docs = card.documents.orEmpty()
        if (docs.isNotEmpty()) Group(stringResource(Res.string.pc_my_documents)) {
            docs.forEachIndexed { i, d ->
                val (label, color) = when (d.status) {
                    "expired" -> stringResource(Res.string.pc_doc_expired) to c.textDanger
                    "expiring" -> stringResource(Res.string.pc_doc_expiring) to c.textWarning
                    "valid" -> stringResource(Res.string.pc_doc_valid) to c.textSuccess
                    else -> stringResource(Res.string.pc_doc_no_expiry) to c.textTertiary
                }
                Line(d.title, label, last = i == docs.lastIndex, valueColor = color)
            }
        }
        Text(stringResource(Res.string.pc_my_info_note), style = FosTheme.typography.caption, color = c.textTertiary)
    }
    val card = state.card
    if (editing && card != null) MyContactDialog(card, state.busy, { editing = false }) { vm.save(it); editing = false }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
        Text(title.uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
        FosCard(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun Line(title: String, value: String?, last: Boolean = false, tint: Color? = null, valueColor: Color? = null, onClick: (() -> Unit)? = null) {
    val c = FosTheme.colors
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = FosTheme.space.s16, vertical = FosTheme.space.s16),
        horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = FosTheme.typography.body, color = tint ?: c.textPrimary)
        if (tint == null) Text(value ?: "—", style = FosTheme.typography.bodySmall, color = valueColor ?: c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onClick != null && tint == null) FosIcon(FosIcons.ChevronRight, c.iconMuted, size = 16.dp)
    }
    if (!last) FosDivider()
}

@Composable
private fun MyContactDialog(card: PersonCard, busy: Boolean, onDismiss: () -> Unit, onSave: (CardUpdate) -> Unit) {
    val ct = card.contact
    val em = card.emergency
    var mobile by remember { mutableStateOf(ct?.mobile.orEmpty()) }
    var email by remember { mutableStateOf(ct?.personalEmail.orEmpty()) }
    var address by remember { mutableStateOf(ct?.address.orEmpty()) }
    var name by remember { mutableStateOf(em?.name.orEmpty()) }
    var relation by remember { mutableStateOf(em?.relation.orEmpty()) }
    var phone by remember { mutableStateOf(em?.phone.orEmpty()) }
    fun v(s: String) = s.trim().ifEmpty { null }
    WorkforceDialog(stringResource(Res.string.pc_edit_contact), onDismiss, footer = {
        FosButton(stringResource(Res.string.wf_cancel), onDismiss, style = FosButtonStyle.Secondary)
        FosButton(stringResource(Res.string.wf_save), {
            onSave(
                CardUpdate(
                    contact = mapOf("mobile" to v(mobile), "personal_email" to v(email), "address" to v(address)),
                    emergency = mapOf("name" to v(name), "relation" to v(relation), "phone" to v(phone)),
                ),
            )
        }, enabled = !busy)
    }) {
        FosTextField(mobile, { mobile = it.take(20) }, stringResource(Res.string.pc_mobile), Modifier.fillMaxWidth())
        FosTextField(email, { email = it.take(120) }, stringResource(Res.string.pc_personal_email), Modifier.fillMaxWidth())
        FosTextField(address, { address = it.take(300) }, stringResource(Res.string.pc_address), Modifier.fillMaxWidth())
        Text(stringResource(Res.string.pc_emergency).uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
        FosTextField(name, { name = it.take(80) }, stringResource(Res.string.pc_full_name), Modifier.fillMaxWidth())
        FosTextField(relation, { relation = it.take(40) }, stringResource(Res.string.pc_relation), Modifier.fillMaxWidth())
        FosTextField(phone, { phone = it.take(20) }, stringResource(Res.string.pc_phone), Modifier.fillMaxWidth())
    }
}
