package com.fieldos.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.assistant.AssistantApi
import com.fieldos.core.assistant.AssistantAnswer
import com.fieldos.core.assistant.AssistantTurn
import com.fieldos.core.network.ApiException
import com.fieldos.feature.workorders.messageRes
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.asst_error_limit
import fieldos.shared.generated.resources.asst_error_provider
import fieldos.shared.generated.resources.asst_error_unavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** A question, or an answer with its links and sources. */
data class ChatItem(val question: String? = null, val answer: AssistantAnswer? = null)

data class AssistantState(
    val items: List<ChatItem> = emptyList(),
    val draft: String = "",
    val asking: Boolean = false,
    /** null until the status call returns. */
    val configured: Boolean? = null,
    val used: Int = 0,
    val limit: Int = 0,
    val error: StringResource? = null,
)

/** Figma: AI Asistan. The conversation lives here only; "Yeni sohbet" or a reload clears it. */
class AssistantViewModel(private val api: AssistantApi) : ViewModel() {
    private val state = MutableStateFlow(AssistantState())
    val uiState: StateFlow<AssistantState> = state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { api.status() }
                .onSuccess { s -> state.update { it.copy(configured = s.configured, used = s.used, limit = s.limit) } }
                .onFailure { e -> if (e is CancellationException) throw e; state.update { it.copy(error = e.messageRes()) } }
        }
    }

    fun edit(text: String) = state.update { it.copy(draft = text.take(MAX_CHARS)) }

    fun newChat() = state.update { it.copy(items = emptyList(), draft = "", error = null) }

    fun ask(text: String = state.value.draft) {
        val question = text.trim()
        if (question.isEmpty() || state.value.asking) return
        val history = state.value.items.mapNotNull { i ->
            i.question?.let { AssistantTurn("user", it) } ?: i.answer?.let { AssistantTurn("assistant", it.answer) }
        }
        state.update { it.copy(items = it.items + ChatItem(question = question), draft = "", asking = true, error = null) }
        viewModelScope.launch {
            runCatching { api.ask((history + AssistantTurn("user", question)).takeLast(MAX_TURNS)) }
                .onSuccess { a -> state.update { it.copy(items = it.items + ChatItem(answer = a), asking = false, used = a.used, limit = a.limit) } }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    // Put the question back so it can be sent again.
                    state.update { it.copy(items = it.items.dropLast(1), draft = question, asking = false, error = e.assistantError()) }
                }
        }
    }

    private fun Throwable.assistantError(): StringResource = when ((this as? ApiException.Server)?.status) {
        429 -> Res.string.asst_error_limit
        503 -> Res.string.asst_error_unavailable
        502 -> Res.string.asst_error_provider
        else -> messageRes()
    }

    private companion object {
        const val MAX_CHARS = 2000
        const val MAX_TURNS = 12
    }
}
