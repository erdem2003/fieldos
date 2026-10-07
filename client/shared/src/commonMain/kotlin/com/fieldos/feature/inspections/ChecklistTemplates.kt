package com.fieldos.feature.inspections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fieldos.core.inspections.ChecklistTemplate
import com.fieldos.core.inspections.InspectionsApi
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

data class TemplatesState(
    val templates: List<ChecklistTemplate> = emptyList(),
    /** Index being edited; -1 = a new template; null = none. */
    val editing: Int? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val error: StringResource? = null,
)

class ChecklistTemplatesViewModel(private val api: InspectionsApi) : ViewModel() {
    private val state = MutableStateFlow(TemplatesState())
    val uiState: StateFlow<TemplatesState> = state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { api.templates() }
                .onSuccess { t -> state.update { it.copy(templates = t, loading = false) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun edit(index: Int?) = state.update { it.copy(editing = index, error = null) }

    /** Replaces (or adds) the template being edited and saves the whole list. */
    fun save(template: ChecklistTemplate) {
        val s = state.value
        val index = s.editing ?: return
        val list = if (index < 0) s.templates + template else s.templates.mapIndexed { i, t -> if (i == index) template else t }
        persist(list)
    }

    fun delete(index: Int) = persist(state.value.templates.filterIndexed { i, _ -> i != index })

    private fun persist(list: List<ChecklistTemplate>) {
        if (state.value.saving) return
        state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            runCatching { api.saveTemplates(list) }
                .onSuccess { t -> state.update { it.copy(templates = t, saving = false, editing = null) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(saving = false, error = e.messageRes()) } }
        }
    }
}

/** Figma: Web · Ayarlar · Kontrol listeleri. */
@Composable
fun ChecklistTemplatesSection(viewModel: ChecklistTemplatesViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val c = FosTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
        state.error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
        FosCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                Text(stringResource(Res.string.tpl_title), style = FosTheme.typography.title, color = c.textPrimary)
                Text(stringResource(Res.string.tpl_sub), style = FosTheme.typography.bodySmall, color = c.textSecondary)
                if (state.loading) FosSkeletonList()
                state.templates.forEachIndexed { i, t ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.category, style = FosTheme.typography.bodyStrong, color = c.textPrimary)
                            Text(
                                stringResource(Res.string.tpl_meta, t.items.size) + " · " +
                                    if (t.minPhotos > 0) stringResource(Res.string.tpl_min_photos, t.minPhotos) else stringResource(Res.string.tpl_photos_optional),
                                style = FosTheme.typography.caption, color = c.textTertiary,
                            )
                        }
                        FosButton(stringResource(Res.string.tpl_edit), { viewModel.edit(i) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                    }
                }
                FosButton(stringResource(Res.string.tpl_add), { viewModel.edit(-1) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
            }
        }
        state.editing?.let { index -> TemplateEditor(index, state.templates.getOrNull(index), state.saving, viewModel) }
    }
}

@Composable
private fun TemplateEditor(index: Int, template: ChecklistTemplate?, saving: Boolean, vm: ChecklistTemplatesViewModel) {
    val c = FosTheme.colors
    var category by remember(index) { mutableStateOf(template?.category.orEmpty()) }
    var minPhotos by remember(index) { mutableStateOf((template?.minPhotos ?: 0).toString()) }
    val items = remember(index) { mutableStateListOf<String>().apply { addAll(template?.items ?: listOf("")) } }
    val photos = minPhotos.toIntOrNull()
    val valid = category.isNotBlank() && items.any { it.isNotBlank() } && photos != null && photos in 0..6
    FosCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(FosTheme.space.s20), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
            Text(
                if (template == null) stringResource(Res.string.tpl_new) else stringResource(Res.string.tpl_editing, template.category),
                style = FosTheme.typography.title, color = c.textPrimary,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                FosTextField(category, { category = it.take(60) }, stringResource(Res.string.tpl_category), Modifier.weight(1f), helper = stringResource(Res.string.tpl_category_hint))
                FosTextField(minPhotos, { minPhotos = it.filter(Char::isDigit).take(1) }, stringResource(Res.string.tpl_min_photos_label), Modifier.weight(1f), error = if (photos == null || photos > 6) stringResource(Res.string.tpl_min_photos_range) else null)
            }
            Text(stringResource(Res.string.tpl_items), style = FosTheme.typography.bodyStrong, color = c.textPrimary)
            items.forEachIndexed { i, text ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                    FosTextField(text, { items[i] = it.take(200) }, "", Modifier.weight(1f))
                    FosButton(stringResource(Res.string.wf_remove), { items.removeAt(i) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = items.size > 1)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                FosButton(stringResource(Res.string.tpl_add_item), { items.add("") }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, enabled = items.size < 30)
                if (template != null) FosButton(stringResource(Res.string.tpl_delete), { vm.delete(index) }, style = FosButtonStyle.Danger, size = FosButtonSize.Small, enabled = !saving)
                Spacer(Modifier.weight(1f))
                FosButton(stringResource(Res.string.action_close), { vm.edit(null) }, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                FosButton(stringResource(Res.string.wf_save), {
                    vm.save(ChecklistTemplate(category.trim(), items.map { it.trim() }.filter { it.isNotEmpty() }, photos ?: 0))
                }, size = FosButtonSize.Small, enabled = valid && !saving)
            }
        }
    }
}

private val Int.dp get() = androidx.compose.ui.unit.Dp(this.toFloat())
