package com.fieldos.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.ibm_plex_mono_medium
import fieldos.shared.generated.resources.ibm_plex_mono_regular
import fieldos.shared.generated.resources.ibm_plex_sans_medium
import fieldos.shared.generated.resources.ibm_plex_sans_regular
import fieldos.shared.generated.resources.ibm_plex_sans_semibold
import org.jetbrains.compose.resources.Font

/** Text styles. Names mirror the Figma text styles (Heading/H1 → h1, Body/Small → bodySmall, ...). */
@Immutable
data class FosTypography(
    val display: TextStyle,
    val h1: TextStyle,
    val h2: TextStyle,
    val h3: TextStyle,
    val title: TextStyle,
    val bodyLarge: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val bodySmall: TextStyle,
    val caption: TextStyle,
    val overline: TextStyle,
    val button: TextStyle,
    val buttonSmall: TextStyle,
    val kpi: TextStyle,
    val mono: TextStyle,
    val monoSmall: TextStyle,
)

@Composable
internal fun rememberFosTypography(): FosTypography {
    val sans = FontFamily(
        Font(Res.font.ibm_plex_sans_regular, FontWeight.Normal),
        Font(Res.font.ibm_plex_sans_medium, FontWeight.Medium),
        Font(Res.font.ibm_plex_sans_semibold, FontWeight.SemiBold),
    )
    val mono = FontFamily(
        Font(Res.font.ibm_plex_mono_regular, FontWeight.Normal),
        Font(Res.font.ibm_plex_mono_medium, FontWeight.Medium),
    )
    fun s(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0, family: FontFamily = sans) =
        TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.em)

    return FosTypography(
        display = s(32, 40, FontWeight.SemiBold, -0.01),
        h1 = s(26, 32, FontWeight.SemiBold, -0.005),
        h2 = s(22, 28, FontWeight.SemiBold, -0.005),
        h3 = s(18, 24, FontWeight.SemiBold),
        title = s(15, 20, FontWeight.SemiBold),
        bodyLarge = s(16, 24, FontWeight.Normal),
        body = s(14, 20, FontWeight.Normal),
        bodyStrong = s(14, 20, FontWeight.Medium),
        bodySmall = s(13, 18, FontWeight.Normal),
        caption = s(12, 16, FontWeight.Normal),
        overline = s(11, 16, FontWeight.SemiBold, 0.06),
        button = s(14, 20, FontWeight.SemiBold),
        buttonSmall = s(13, 18, FontWeight.Medium),
        kpi = s(30, 36, FontWeight.SemiBold, -0.005),
        mono = s(13, 18, FontWeight.Normal, family = mono),
        monoSmall = s(12, 16, FontWeight.Normal, family = mono),
    )
}
