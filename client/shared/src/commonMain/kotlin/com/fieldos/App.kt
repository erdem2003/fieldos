package com.fieldos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import com.fieldos.core.settings.AppPreferences
import com.fieldos.core.settings.LocalAppLocale
import com.fieldos.core.settings.SystemBarsTheme
import com.fieldos.core.settings.ThemeMode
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
    // Ayarlar / Dil ve görünüm: device-local language and theme.
    val prefs = koinInject<AppPreferences>()
    val theme by prefs.themeMode.collectAsStateWithLifecycle()
    val language by prefs.languageCode.collectAsStateWithLifecycle()
    val dark = when (theme) {
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
        ThemeMode.System -> isSystemInDarkTheme()
    }
    SystemBarsTheme(dark)
    CompositionLocalProvider(LocalAppLocale provides language) {
        key(language) { AppContent(dark) }
    }
}

@Composable
private fun AppContent(dark: Boolean) {
    FosTheme(darkTheme = dark) {
        val sessionManager = koinInject<SessionManager>()
        val session by sessionManager.session.collectAsStateWithLifecycle()
        // A set-password link (/sifre/{token}) comes before everything else, signed in or not.
        var setupToken by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.fieldos.core.people.passwordSetupToken()) }
        Box(Modifier.fillMaxSize().background(FosTheme.colors.bgCanvas)) {
            val token = setupToken
            if (token != null) com.fieldos.feature.auth.PasswordSetupScreen(token) { setupToken = null }
            else when (val s = session) {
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
                is SessionState.Ready if s.me.superAdmin ->
                    // Platform administration: no company stream, pushes or company settings.
                    com.fieldos.feature.platform.PlatformShell()
                is SessionState.Ready -> {
                    val live = koinInject<LiveUpdates>()
                    val push = koinInject<PushRegistration>()
                    val offline = koinInject<com.fieldos.core.offline.OfflineTasks>()
                    LaunchedEffect(s.me.uid) {
                        sessionManager.onSignOut { push.unregister(); offline.clear() }
                        push.register()
                    }
                    LaunchedEffect(s.me.uid) {
                        // Queued offline changes go out as soon as the server answers again.
                        while (true) {
                            if (offline.status.value.pending > 0) runCatching { offline.sync() }
                            kotlinx.coroutines.delay(20_000)
                        }
                    }
                    val settingsApi = koinInject<com.fieldos.core.settings.SettingsApi>()
                    LaunchedEffect(s.me.uid) {
                        runCatching { settingsApi.org().utcOffsetMinutes }.getOrNull()?.let { com.fieldos.core.workorders.setDisplayOffset(it) }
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
