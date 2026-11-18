package com.fieldos.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fieldos.core.auth.AuthService
import com.fieldos.core.people.PasswordRules
import com.fieldos.core.people.PeopleApi
import com.fieldos.core.people.SetupInfo
import com.fieldos.core.people.leavePasswordSetup
import com.fieldos.core.workorders.ddMMhhmm
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcon
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme
import com.fieldos.feature.workforce.peopleMessage
import fieldos.shared.generated.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Figma: Web · Şifre belirle (and · Bağlantı geçersiz). Opened from the one-time link of a directly
 * created account. After the password is set the person is signed in right away.
 */
@OptIn(ExperimentalTime::class)
@Composable
fun PasswordSetupScreen(token: String, onDone: () -> Unit) {
    val api = koinInject<PeopleApi>()
    val auth = koinInject<AuthService>()
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<SetupInfo?>(null) }
    var gone by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    LaunchedEffect(token) {
        runCatching { api.setupInfo(token) }
            .onSuccess { info = it }
            .onFailure { e -> if ((e as? com.fieldos.core.network.ApiException.Server)?.status == 410) gone = true else error = e.peopleMessage() }
        loading = false
    }
    fun leave() { leavePasswordSetup(); onDone() }
    val c = FosTheme.colors
    AuthFrame {
        val i = info
        when {
            loading -> FosSkeletonList(rows = 3)
            gone || i == null -> {
                Text(stringResource(Res.string.ps_gone_title), style = FosTheme.typography.h2, color = c.textPrimary)
                Text(stringResource(Res.string.ps_gone_body), style = FosTheme.typography.body, color = c.textSecondary)
                error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
                FosButton(stringResource(Res.string.ps_to_login), ::leave, Modifier.fillMaxWidth())
                FosBanner(stringResource(Res.string.ps_gone_note), FosBannerTone.Info)
            }
            else -> {
                Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                    Text(stringResource(Res.string.ps_title), style = FosTheme.typography.h2, color = c.textPrimary)
                    Text(stringResource(Res.string.ps_body, i.organizationName), style = FosTheme.typography.body, color = c.textSecondary)
                }
                FosTextField(i.email, {}, stringResource(Res.string.wf_email), Modifier.fillMaxWidth(), enabled = false)
                FosTextField(pw, { pw = it.take(128); error = null }, stringResource(Res.string.ps_new), Modifier.fillMaxWidth(), isPassword = true)
                FosTextField(again, { again = it.take(128); error = null }, stringResource(Res.string.ps_again), Modifier.fillMaxWidth(), isPassword = true)
                val rules = listOf(
                    Res.string.ps_rule_length to PasswordRules.longEnough(pw),
                    Res.string.ps_rule_mix to PasswordRules.letterAndDigit(pw),
                    Res.string.ps_rule_same to (pw.isNotEmpty() && pw == again),
                )
                Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
                    rules.forEach { (label, ok) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalAlignment = Alignment.CenterVertically) {
                            FosIcon(if (ok) FosIcons.Check else FosIcons.Minus, if (ok) c.statusSuccess else c.iconMuted, size = 16.dp)
                            Text(stringResource(label), style = FosTheme.typography.bodySmall, color = if (ok) c.textSuccess else c.textSecondary)
                        }
                    }
                }
                error?.let { FosBanner(stringResource(it), FosBannerTone.Error) }
                FosButton(stringResource(Res.string.ps_submit), {
                    busy = true
                    scope.launch {
                        try {
                            api.completeSetup(token, pw)
                            runCatching { auth.signIn(i.email, pw) }
                            leave()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if ((e as? com.fieldos.core.network.ApiException.Server)?.status == 410) gone = true else error = e.peopleMessage()
                        } finally {
                            busy = false
                        }
                    }
                }, Modifier.fillMaxWidth(), enabled = !busy && rules.all { it.second })
                FosBanner(
                    stringResource(Res.string.ps_valid, runCatching { Instant.parse(i.expiresAtIso).ddMMhhmm() }.getOrDefault("")),
                    FosBannerTone.Info,
                )
            }
        }
    }
}
