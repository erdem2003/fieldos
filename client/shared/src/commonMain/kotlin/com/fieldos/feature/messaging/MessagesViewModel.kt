package com.fieldos.feature.messaging

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.messaging.ChatThread
import com.fieldos.core.messaging.Conversation
import com.fieldos.core.messaging.MessagingApi
import com.fieldos.feature.workorders.WorkOrderChanges
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

enum class ChatTab { All, Teams, WorkOrders }

data class MessagesState(
    val conversations: List<Conversation> = emptyList(),
    val tab: ChatTab = ChatTab.All,
    /** Open conversation (web: highlighted; mobile: the chat screen is shown). */
    val selectedId: String? = null,
    val thread: ChatThread? = null,
    /** More messages exist before the first loaded one. */
    val hasOlder: Boolean = false,
    val draft: String = "",
    val sending: Boolean = false,
    val loading: Boolean = true,
    val error: StringResource? = null,
    /** Signed-in user (own messages on the right, receipts count others). */
    val me: String? = null,
) {
    val visible: List<Conversation>
        get() = conversations.filter {
            when (tab) {
                ChatTab.All -> true
                ChatTab.Teams -> it.isTeam
                ChatTab.WorkOrders -> !it.isTeam
            }
        }
    val unreadTotal: Int get() = conversations.sumOf { it.unread }
    fun unread(tab: ChatTab): Int = conversations.filter {
        when (tab) {
            ChatTab.All -> true
            ChatTab.Teams -> it.isTeam
            ChatTab.WorkOrders -> !it.isTeam
        }
    }.sumOf { it.unread }
}

/** Shared by the web Messages page and the mobile chat list + chat screens. */
class MessagesViewModel(
    private val api: MessagingApi,
    /** Conversation ids from the live stream (LiveUpdates.messageHints); empty = reload all. */
    private val hints: Flow<String>,
    private val changes: WorkOrderChanges,
    me: () -> String?,
) : ViewModel() {
    private val state = MutableStateFlow(MessagesState(me = me()))
    val uiState: StateFlow<MessagesState> = state.asStateFlow()
    private var listJob: Job? = null
    private var threadJob: Job? = null
    /** Only a visible chat marks messages read (mobile list or a hidden web page must not). */
    private var chatVisible = false

    init {
        refresh()
        viewModelScope.launch {
            hints.collect { id ->
                if (id.isEmpty() || id == state.value.selectedId) loadThread(keepOlder = true)
                refresh(silent = true)
            }
        }
        // Work order status shows in job chat headers.
        viewModelScope.launch { changes.flow.collect { refresh(silent = true) } }
    }

    fun refresh(silent: Boolean = false) {
        if (!silent) state.update { it.copy(loading = true, error = null) }
        listJob?.cancel()
        listJob = viewModelScope.launch {
            if (silent) delay(250) // coalesce bursts (a message and its system lines)
            runCatching { api.conversations() }
                .onSuccess { list -> state.update { it.copy(conversations = list, loading = false, error = null) } }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    state.update { it.copy(loading = false, error = if (silent) it.error else e.messageRes()) }
                }
        }
    }

    fun selectTab(tab: ChatTab) = state.update { it.copy(tab = tab) }

    /** Opens a conversation; [visible] is false when only preselecting (e.g. web page not shown yet). */
    fun open(id: String?, visible: Boolean = true) {
        chatVisible = visible && id != null
        if (id == state.value.selectedId && state.value.thread?.conversation?.id == id) {
            if (chatVisible) markRead()
            return
        }
        state.update { it.copy(selectedId = id, thread = null, hasOlder = false, draft = "", error = null) }
        if (id != null) loadThread(keepOlder = false)
    }

    fun setVisible(visible: Boolean) {
        chatVisible = visible && state.value.selectedId != null
        if (chatVisible) markRead()
    }

    /** Id of the draft being sent; kept after a failure so a retry is not stored twice. */
    private var pendingClientId: String? = null

    fun updateDraft(text: String) {
        if (text != state.value.draft) pendingClientId = null
        state.update { it.copy(draft = text) }
    }

    fun send() {
        val id = state.value.selectedId ?: return
        val text = state.value.draft.trim()
        if (text.isEmpty() || state.value.sending) return
        state.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            val clientId = pendingClientId ?: newClientId().also { pendingClientId = it }
            runCatching { api.send(id, text, clientId) }
                .onSuccess {
                    pendingClientId = null
                    state.update { it.copy(sending = false, draft = "") }
                    loadThread(keepOlder = true)
                    refresh(silent = true)
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    state.update { it.copy(sending = false, error = e.messageRes()) }
                }
        }
    }

    /** Sends a photo; the current draft becomes its caption. */
    fun sendPhoto(bytes: ByteArray, mimeType: String) {
        val id = state.value.selectedId ?: return
        if (state.value.sending) return
        val caption = state.value.draft.trim()
        state.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            runCatching { api.sendPhoto(id, bytes, mimeType, caption, newClientId()) }
                .onSuccess {
                    state.update { it.copy(sending = false, draft = "") }
                    loadThread(keepOlder = true)
                    refresh(silent = true)
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    state.update { it.copy(sending = false, error = e.messageRes()) }
                }
        }
    }

    fun loadOlder() {
        val id = state.value.selectedId ?: return
        val first = state.value.thread?.messages?.firstOrNull()?.seq ?: return
        viewModelScope.launch {
            runCatching { api.thread(id, before = first) }.onSuccess { older ->
                state.update { s ->
                    val current = s.thread ?: return@update s
                    if (current.conversation.id != id) return@update s
                    s.copy(
                        thread = current.copy(messages = older.messages + current.messages, names = older.names + current.names),
                        hasOlder = older.messages.size >= PAGE && (older.messages.firstOrNull()?.seq ?: 1) > 1,
                    )
                }
            }.onFailure { e -> if (e is CancellationException) throw e }
        }
    }

    private fun loadThread(keepOlder: Boolean) {
        val id = state.value.selectedId ?: return
        threadJob?.cancel()
        threadJob = viewModelScope.launch {
            runCatching { api.thread(id) }
                .onSuccess { t ->
                    state.update { s ->
                        if (s.selectedId != id) return@update s
                        // Keep already loaded older pages when only the tail changed.
                        val older = if (keepOlder) s.thread?.messages.orEmpty().filter { m -> m.seq < (t.messages.firstOrNull()?.seq ?: 0) } else emptyList()
                        val first = (older.firstOrNull() ?: t.messages.firstOrNull())?.seq ?: 1
                        s.copy(
                            thread = t.copy(messages = older + t.messages, names = s.thread?.names.orEmpty() + t.names),
                            hasOlder = (if (keepOlder) s.hasOlder && older.isNotEmpty() else false) || (t.messages.size >= PAGE && first > 1),
                            error = null,
                        )
                    }
                    if (chatVisible && (t.conversation.unread > 0 || t.messages.isNotEmpty())) markRead()
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    state.update { it.copy(error = e.messageRes()) }
                }
        }
    }

    private fun markRead() {
        val id = state.value.selectedId ?: return
        val conv = state.value.conversations.firstOrNull { it.id == id }
        val thread = state.value.thread
        // Nothing new for me: skip the request (the server also ignores markers that do not move).
        val me = state.value.me
        if (conv != null && conv.unread == 0 && thread != null && thread.reads.any { it.uid == me && it.seq >= thread.conversation.seq }) return
        viewModelScope.launch {
            runCatching { api.markRead(id) }
                .onSuccess { state.update { s -> s.copy(conversations = s.conversations.map { if (it.id == id) it.copy(unread = 0) else it }) } }
                .onFailure { e -> if (e is CancellationException) throw e }
        }
    }

    companion object {
        const val PAGE = 50
    }
}

private val IdChars = ('a'..'z') + ('0'..'9')

private fun newClientId(): String = "m-" + (1..20).map { IdChars.random() }.joinToString("")
