package com.fieldos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fieldos.app.AppShell
import com.fieldos.core.notifications.PushRegistration
import com.fieldos.core.realtime.LiveUpdates
import com.fieldos.core.session.SessionManager
import com.fieldos.core.session.SessionState
import com.fieldos.designsystem.component.FosButton
import com.fieldos.designsystem.component.FosButtonSize
import com.fieldos.designsystem.component.FosButtonStyle
import com.fieldos.designsystem.component.FosStateBlock
import com.fieldos.designsystem.component.FosStateType
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.auth.AuthFlowScreen
import com.fieldos.feature.auth.AuthFlowViewModel
import com.fieldos.feature.auth.AuthScreen
import fieldos.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun App() {
    FosTheme {
        val sessionManager = koinInject<SessionManager>()
        val session by sessionManager.session.collectAsStateWithLifecycle()
        Box(Modifier.fillMaxSize().background(FosTheme.colors.bgCanvas)) {
            when (val s = session) {
                SessionState.Loading -> Unit
                SessionState.SignedOut, is SessionState.NeedsOrganization -> {
                    val vm = koinViewModel<AuthFlowViewModel> { parametersOf(AuthScreen.Login) }
                    LaunchedEffect(s) {
                        // A signed-in user without an organization finishes company setup (unless joining by invite).
                        val screen = vm.uiState.value.screen
                        if (s is SessionState.NeedsOrganization && screen != AuthScreen.RegisterCompany && screen != AuthScreen.JoinInvite) {
                            vm.navigate(AuthScreen.RegisterCompany)
                        }
                    }
                    AuthFlowScreen(vm)
                }
                is SessionState.Ready -> {
                    val live = koinInject<LiveUpdates>()
                    val push = koinInject<PushRegistration>()
                    LaunchedEffect(s.me.uid) {
                        sessionManager.onSignOut { push.unregister() }
                        push.register()
                    }
                    LaunchedEffect(s.me.uid) { live.run() }
                    AppShell()
                }
                is SessionState.Unavailable -> Box(Modifier.fillMaxSize().padding(FosTheme.space.s24), contentAlignment = Alignment.Center) {
                    FosStateBlock(FosStateType.Offline, stringResource(Res.string.session_unavailable_title), stringResource(Res.string.session_unavailable_body)) {
                        FosButton(stringResource(Res.string.action_sign_out), sessionManager::signOut, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                        FosButton(stringResource(Res.string.action_retry), sessionManager::refresh, size = FosButtonSize.Small, icon = FosIcons.Sync)
                    }
                }
            }
        }
    }
}
