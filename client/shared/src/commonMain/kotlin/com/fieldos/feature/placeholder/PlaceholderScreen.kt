package com.fieldos.feature.placeholder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.fieldos.designsystem.component.FosStateBlock
import com.fieldos.designsystem.component.FosStateType
import com.fieldos.designsystem.theme.FosTheme
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.screen_coming_soon
import org.jetbrains.compose.resources.stringResource

/** Shell placeholder for screens whose feature phase has not started yet. */
@Composable
fun PlaceholderScreen(title: String) {
    Column(Modifier.fillMaxSize().padding(FosTheme.space.s32), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s24)) {
        Text(title, style = FosTheme.typography.h1, color = FosTheme.colors.textPrimary)
        FosStateBlock(FosStateType.Empty, title, stringResource(Res.string.screen_coming_soon))
    }
}
