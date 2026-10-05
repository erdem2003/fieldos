package com.fieldos.feature.location

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fieldos.core.location.LocationApi
import com.fieldos.core.location.LocationPolicy
import com.fieldos.core.location.LocationSharing
import com.fieldos.core.location.SharingReason
import com.fieldos.feature.workorders.WorkOrderChanges
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class LocationSharingState(
    val policy: LocationPolicy? = null,
    val permission: Boolean = false,
    /** Explanation screen before the system prompt (Figma: Canlı konum / Konum izni). */
    val showRationale: Boolean = false,
    /** "Not now" or a denied prompt: don't ask again until the app restarts. */
    val declined: Boolean = false,
    val busy: Boolean = false,
) {
    /** Strip visible while sharing or paused (only where the platform shares at all). */
    val strip: SharingReason? get() = policy?.reason?.takeIf { (it == SharingReason.Sharing && permission) || it == SharingReason.Paused }
}

/**
 * Keeps the phone's location sharing in line with the server policy: starts the reporter when the
 * technician is on shift with an active job (after the explanation and the permission prompt), stops
 * it otherwise. The policy is re-read on task changes and every minute.
 */
class LocationSharingViewModel(
    private val api: LocationApi,
    private val sharing: LocationSharing,
    changes: WorkOrderChanges,
) : ViewModel() {
    private val state = MutableStateFlow(LocationSharingState(permission = sharing.hasPermission()))
    val uiState: StateFlow<LocationSharingState> = state.asStateFlow()

    init {
        if (sharing.supported) {
            viewModelScope.launch { changes.flow.collect { refresh() } }
            viewModelScope.launch {
                while (isActive) {
                    refresh()
                    delay(60_000)
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch { runCatching { api.policy() }.onSuccess(::apply) }
    }

    private fun apply(policy: LocationPolicy) {
        val permission = sharing.hasPermission()
        state.update {
            it.copy(
                policy = policy, permission = permission,
                showRationale = policy.shouldShare && !permission && !it.declined,
            )
        }
        if (policy.shouldShare && permission) sharing.start(policy.intervalSeconds) else sharing.stop()
    }

    fun decline() = state.update { it.copy(showRationale = false, declined = true) }

    /** Result of the system prompt shown after the explanation. */
    fun permissionResult(granted: Boolean) {
        state.update { it.copy(showRationale = false, declined = !granted, permission = granted) }
        state.value.policy?.let(::apply)
    }

    fun setPaused(paused: Boolean) {
        if (state.value.busy) return
        state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { api.pause(paused) }
                .onSuccess { p -> state.update { it.copy(busy = false) }; apply(p) }
                .onFailure { state.update { it.copy(busy = false) } }
        }
    }
}
