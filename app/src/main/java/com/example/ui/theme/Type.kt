package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

/**
 * Single clean font family (Poppins) across the entire app,
 * bundled locally in res/font/poppins.ttf.
 *
 * Consistent typography scale:
 * - Screen title: 22–24sp Bold
 * - Section heading: 18sp SemiBold
 * - Body text: 16sp Regular
 * - Caption and hint text: 13sp Regular
 */
val PoppinsFontFamily = FontFamily(
    Font(R.font.poppins, FontWeight.Normal),
    Font(R.font.poppins, FontWeight.Medium),
    Font(R.font.poppins, FontWeight.SemiBold),
    Font(R.font.poppins, FontWeight.Bold),
    Font(R.font.poppins, FontWeight.ExtraBold)
)

// Compatibility aliases so every existing reference uses Poppins exclusively
val MitrFontFamily = PoppinsFontFamily
val DisplayFontFamily = PoppinsFontFamily
val BodyFontFamily = PoppinsFontFamily

val BharatTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.2).sp
    ),
    // Screen title: 22–24 bold
    headlineMedium = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.1).sp
    ),
    // Section heading: 18 semibold
    headlineSmall = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 26.sp
    ),
    // Screen title compact: 22 bold
    titleLarge = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    // Section heading: 18 semibold
    titleMedium = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleSmall = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    // Body text: 16 regular
    bodyLarge = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    // Caption & hint text: 13 regular
    bodySmall = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    // Primary button / interactive label
    labelLarge = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    // Caption and hint text: 13 regular
    labelSmall = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp
    )
)

/**
 * Returns script-safe typography for all 6 supported Indian languages.
 * Latin & Devanagari use bundled Poppins; Tamil, Telugu, Malayalam, and Kannada
 * use system Noto Sans (`FontFamily.SansSerif`) so every Indic glyph renders crisply.
 */
fun typographyFor(language: com.example.ui.i18n.AppLanguage): Typography {
    val family = when (language) {
        com.example.ui.i18n.AppLanguage.EN,
        com.example.ui.i18n.AppLanguage.HI -> PoppinsFontFamily
        com.example.ui.i18n.AppLanguage.TA,
        com.example.ui.i18n.AppLanguage.TE,
        com.example.ui.i18n.AppLanguage.ML,
        com.example.ui.i18n.AppLanguage.KN -> FontFamily.SansSerif
    }
    if (family == PoppinsFontFamily) return BharatTypography
    return Typography(
        displayLarge = BharatTypography.displayLarge.copy(fontFamily = family),
        headlineLarge = BharatTypography.headlineLarge.copy(fontFamily = family),
        headlineMedium = BharatTypography.headlineMedium.copy(fontFamily = family),
        headlineSmall = BharatTypography.headlineSmall.copy(fontFamily = family),
        titleLarge = BharatTypography.titleLarge.copy(fontFamily = family),
        titleMedium = BharatTypography.titleMedium.copy(fontFamily = family),
        titleSmall = BharatTypography.titleSmall.copy(fontFamily = family),
        bodyLarge = BharatTypography.bodyLarge.copy(fontFamily = family),
        bodyMedium = BharatTypography.bodyMedium.copy(fontFamily = family),
        bodySmall = BharatTypography.bodySmall.copy(fontFamily = family),
        labelLarge = BharatTypography.labelLarge.copy(fontFamily = family),
        labelMedium = BharatTypography.labelMedium.copy(fontFamily = family),
        labelSmall = BharatTypography.labelSmall.copy(fontFamily = family)
    )
}
