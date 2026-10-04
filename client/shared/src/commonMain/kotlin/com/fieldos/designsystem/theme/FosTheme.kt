package com.fieldos.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Space scale (Figma space tokens): 4/8 pt system. */
@Immutable
object FosSpace {
    val s0: Dp = 0.dp
    val s2: Dp = 2.dp
    val s4: Dp = 4.dp
    val s8: Dp = 8.dp
    val s12: Dp = 12.dp
    val s16: Dp = 16.dp
    val s20: Dp = 20.dp
    val s24: Dp = 24.dp
    val s32: Dp = 32.dp
    val s40: Dp = 40.dp
    val s48: Dp = 48.dp
    val s64: Dp = 64.dp
}

/** Corner radius scale (Figma radius tokens). */
@Immutable
object FosRadius {
    val none: Dp = 0.dp
    val xs: Dp = 2.dp
    val sm: Dp = 4.dp
    val md: Dp = 6.dp
    val lg: Dp = 8.dp
    val xl: Dp = 12.dp
}

/** Stroke widths (Figma stroke tokens). */
@Immutable
object FosStroke {
    val default: Dp = 1.dp
    val strong: Dp = 1.5.dp
    val focus: Dp = 2.dp
}

private val LocalFosColors = staticCompositionLocalOf { LightFosColors }
private val LocalFosTypography = staticCompositionLocalOf<FosTypography> { error("FosTheme not provided") }

object FosTheme {
    val colors: FosColors
        @Composable @ReadOnlyComposable get() = LocalFosColors.current
    val typography: FosTypography
        @Composable @ReadOnlyComposable get() = LocalFosTypography.current
    val space = FosSpace
    val radius = FosRadius
    val stroke = FosStroke
}

/**
 * Root theme. Material 3 is kept underneath only so that platform widgets (text selection, ripples)
 * pick up brand colors; FieldOS components read from [FosTheme], never from MaterialTheme.
 */
@Composable
fun FosTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkFosColors else LightFosColors
    val typography = rememberFosTypography()
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = colors.bgBrand, onPrimary = colors.textOnBrand, background = colors.bgCanvas,
            surface = colors.bgSurface, onSurface = colors.textPrimary, error = colors.bgDanger, outline = colors.borderDefault,
        )
    } else {
        lightColorScheme(
            primary = colors.bgBrand, onPrimary = colors.textOnBrand, background = colors.bgCanvas,
            surface = colors.bgSurface, onSurface = colors.textPrimary, error = colors.bgDanger, outline = colors.borderDefault,
        )
    }
    CompositionLocalProvider(LocalFosColors provides colors, LocalFosTypography provides typography) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
