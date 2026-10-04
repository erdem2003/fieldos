package com.fieldos.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** Raw palette. Mirrors the Figma "Primitives" collection; never use directly in UI code. */
internal object FosPrimitives {
    val Navy100 = Color(0xFFE9EEF4)
    val Navy200 = Color(0xFFC9D5E3)
    val Navy300 = Color(0xFF9FB3C8)
    val Navy500 = Color(0xFF3E5C76)
    val Navy700 = Color(0xFF1D3B5C)
    val Navy800 = Color(0xFF152C46)
    val Navy900 = Color(0xFF0E1E31)

    val Stone0 = Color(0xFFFFFFFF)
    val Stone25 = Color(0xFFFAF9F6)
    val Stone50 = Color(0xFFF6F5F2)
    val Stone100 = Color(0xFFEFEDE8)
    val Stone200 = Color(0xFFE4E2DC)
    val Stone300 = Color(0xFFD2CFC7)
    val Stone400 = Color(0xFFA9A69E)
    val Stone500 = Color(0xFF8A8F9A)
    val Stone550 = Color(0xFF686D77)
    val Stone600 = Color(0xFF5B6170)
    val Stone700 = Color(0xFF3D424D)
    val Stone800 = Color(0xFF23272F)
    val Stone850 = Color(0xFF1A1D23)
    val Stone900 = Color(0xFF15181E)
    val Stone950 = Color(0xFF0F1115)

    val Red50 = Color(0xFFFBEAE8)
    val Red400 = Color(0xFFF07B6E)
    val Red600 = Color(0xFFB42318)
    val Red900 = Color(0xFF3A1512)
    val Amber50 = Color(0xFFFCF0E1)
    val Amber400 = Color(0xFFF0A35C)
    val Amber600 = Color(0xFFB54708)
    val Amber900 = Color(0xFF3A2410)
    val Green50 = Color(0xFFE6F2EB)
    val Green400 = Color(0xFF5CC58C)
    val Green600 = Color(0xFF1B7F4B)
    val Green700 = Color(0xFF177245)
    val Green900 = Color(0xFF12301F)
    val Slate400 = Color(0xFF8FA9C2)
    val Slate600 = Color(0xFF3E5C76)
}

/** Semantic colors. Names mirror the Figma "Color" collection (color/<group>/<name>). */
@Immutable
data class FosColors(
    val bgCanvas: Color,
    val bgSurface: Color,
    val bgSurfaceSubtle: Color,
    val bgSunken: Color,
    val bgBrand: Color,
    val bgBrandHover: Color,
    val bgBrandSubtle: Color,
    val bgDanger: Color,
    val bgDangerSubtle: Color,
    val bgWarningSubtle: Color,
    val bgSuccessSubtle: Color,
    val bgDisabled: Color,
    val bgInverse: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textOnBrand: Color,
    val textBrand: Color,
    val textDanger: Color,
    val textWarning: Color,
    val textSuccess: Color,
    val textDisabled: Color,
    val textInverse: Color,
    val borderDefault: Color,
    val borderStrong: Color,
    val borderInput: Color,
    val borderBrand: Color,
    val borderDanger: Color,
    val borderFocus: Color,
    val iconDefault: Color,
    val iconMuted: Color,
    val iconBrand: Color,
    val iconOnBrand: Color,
    val priorityCritical: Color,
    val priorityHigh: Color,
    val priorityMedium: Color,
    val priorityLow: Color,
    val statusSuccess: Color,
    val trackDefault: Color,
    val isDark: Boolean,
)

internal val LightFosColors = with(FosPrimitives) {
    FosColors(
        bgCanvas = Stone50, bgSurface = Stone0, bgSurfaceSubtle = Stone25, bgSunken = Stone100,
        bgBrand = Navy700, bgBrandHover = Navy800, bgBrandSubtle = Navy100,
        bgDanger = Red600, bgDangerSubtle = Red50, bgWarningSubtle = Amber50, bgSuccessSubtle = Green50,
        bgDisabled = Stone100, bgInverse = Stone900,
        textPrimary = Stone900, textSecondary = Stone600, textTertiary = Stone550, textOnBrand = Stone0,
        textBrand = Navy700, textDanger = Red600, textWarning = Amber600, textSuccess = Green700,
        textDisabled = Stone400, textInverse = Stone0,
        borderDefault = Stone200, borderStrong = Stone300, borderInput = Stone500, borderBrand = Navy700,
        borderDanger = Red600, borderFocus = Navy500,
        iconDefault = Stone900, iconMuted = Stone500, iconBrand = Navy700, iconOnBrand = Stone0,
        priorityCritical = Red600, priorityHigh = Amber600, priorityMedium = Slate600, priorityLow = Stone500,
        statusSuccess = Green600, trackDefault = Stone100,
        isDark = false,
    )
}

internal val DarkFosColors = with(FosPrimitives) {
    FosColors(
        bgCanvas = Stone950, bgSurface = Stone900, bgSurfaceSubtle = Stone850, bgSunken = Stone950,
        bgBrand = Navy300, bgBrandHover = Navy200, bgBrandSubtle = Navy900,
        bgDanger = Red400, bgDangerSubtle = Red900, bgWarningSubtle = Amber900, bgSuccessSubtle = Green900,
        bgDisabled = Stone800, bgInverse = Stone50,
        textPrimary = Stone50, textSecondary = Stone400, textTertiary = Stone500, textOnBrand = Navy900,
        textBrand = Navy300, textDanger = Red400, textWarning = Amber400, textSuccess = Green400,
        textDisabled = Stone700, textInverse = Stone900,
        borderDefault = Stone800, borderStrong = Stone700, borderInput = Stone500, borderBrand = Navy300,
        borderDanger = Red400, borderFocus = Navy300,
        iconDefault = Stone50, iconMuted = Stone500, iconBrand = Navy300, iconOnBrand = Navy900,
        priorityCritical = Red400, priorityHigh = Amber400, priorityMedium = Slate400, priorityLow = Stone500,
        statusSuccess = Green400, trackDefault = Stone800,
        isDark = true,
    )
}
