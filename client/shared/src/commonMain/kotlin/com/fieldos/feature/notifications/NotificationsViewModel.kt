package com.fieldos.feature.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.notifications.AppNotification
import com.fieldos.core.notifications.NotificationPrefs
import com.fieldos.core.notifications.NotificationsApi
import com.fieldos.core.realtime.LiveUpdates
import com.fieldos.feature.workorders.messageRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

data class NotificationsState(
    val items: List<AppNotification> = emptyList(),
    val unread: Int = 0,
    val unreadOnly: Boolean = false,
    val loading: Boolean = true,
    val error: StringResource? = null,
    val prefs: NotificationPrefs? = null,
    val prefsOpen: Boolean = false,
    val saving: Boolean = false,
) {
    val visible: List<AppNotification> get() = if (unreadOnly) items.filter { !it.read } else items
}

/** Notification center (Figma: Bildirimler): web panel under the bell, mobile list screen. */
class NotificationsViewModel(private val api: NotificationsApi, live: LiveUpdates) : ViewModel() {
    private val state = MutableStateFlow(NotificationsState())
    val uiState: StateFlow<NotificationsState> = state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { live.notificationHints.collect { refresh() } }
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching { api.list() }
                .onSuccess { p -> state.update { it.copy(items = p.items, unread = p.unread, loading = false, error = null) } }
                .onFailure { e -> state.update { it.copy(loading = false, error = e.messageRes()) } }
        }
    }

    fun showUnreadOnly(only: Boolean) = state.update { it.copy(unreadOnly = only) }

    fun markAllRead() = markRead(null)

    /** Opening a notification marks it read. */
    fun open(n: AppNotification) {
        if (!n.read) markRead(listOf(n.id))
    }

    private fun markRead(ids: List<String>?) {
        state.update { s ->
            val items = s.items.map { if (ids == null || it.id in ids) it.copy(read = true) else it }
            s.copy(items = items, unread = items.count { !it.read })
        }
        viewModelScope.launch { runCatching { api.markRead(ids) }.onFailure { refresh() } }
    }

    fun openPrefs(open: Boolean) {
        state.update { it.copy(prefsOpen = open) }
        if (open && state.value.prefs == null) {
            viewModelScope.launch { runCatching { api.prefs() }.onSuccess { p -> state.update { it.copy(prefs = p) } } }
        }
    }

    fun savePrefs(prefs: NotificationPrefs) {
        state.update { it.copy(saving = true) }
        viewModelScope.launch {
            runCatching { api.setPrefs(prefs) }
                .onSuccess { p -> state.update { it.copy(prefs = p, saving = false, prefsOpen = false) } }
                .onFailure { e -> state.update { it.copy(saving = false, error = e.messageRes()) } }
        }
    }
}
