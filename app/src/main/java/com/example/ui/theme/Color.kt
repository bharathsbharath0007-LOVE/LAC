package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// =============================================================================
// MITR — PHONEPE-STYLE PURPLE / INDIGO + CRISP WHITE DESIGN TOKENS
// =============================================================================

// Brand Core (PhonePe Royal Purple & Modern Indigo)
val MitrPurple = Color(0xFF5F259F)
val MitrPurpleDark = Color(0xFF451A7A)
val MitrPurpleLight = Color(0xFF7B3EC2)
val MitrIndigo = Color(0xFF4F46E5)
val MitrIndigoDark = Color(0xFF3730A3)
val MitrLavenderBg = Color(0xFFEDE7F6)
val MitrLavenderSoft = Color(0xFFF6F4FA)

// Light Mode Surfaces & Borders
val LightCanvas = Color(0xFFF6F4FA)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFEFEBF7)
val LightBorder = Color(0xFFDCD5EB)
val LightDivider = Color(0xFFE9E4F4)
val LightTextPrimary = Color(0xFF1A1325)
val LightTextSecondary = Color(0xFF524A63)
val LightTextMuted = Color(0xFF5E566E)

// Dark Mode Surfaces & Borders
val DarkCanvas = Color(0xFF110E1A)
val DarkSurface = Color(0xFF1B1628)
val DarkSurfaceVariant = Color(0xFF262038)
val DarkSurfaceElevated = Color(0xFF2C2540)
val DarkBorder = Color(0xFF3F3659)
val DarkDivider = Color(0xFF302945)
val DarkTextPrimary = Color(0xFFF7F5FC)
val DarkTextSecondary = Color(0xFFC8BFE0)
val DarkTextMuted = Color(0xFFB5ABCC)

// Dark Mode Purple / Indigo Accents
val DarkBrandPurple = Color(0xFFA879FF)
val DarkBrandIndigo = Color(0xFF8B9BFF)
val DarkOnBrand = Color(0xFF140B24)
val DarkAccentContainer = Color(0xFF322452)
val DarkOnAccentContainer = Color(0xFFEFE7FF)

// Semantic Status Colors (Light — all >= 4.5:1 WCAG AA on white)
val StatusSuccessLight = Color(0xFF0E7C47)
val StatusSuccessBgLight = Color(0xFFE6F7EE)
val StatusSuccessOnBgLight = Color(0xFF09522F)

val StatusWarningLight = Color(0xFF9A5700)
val StatusWarningBgLight = Color(0xFFFFF4E0)
val StatusWarningOnBgLight = Color(0xFF5E3400)

val StatusErrorLight = Color(0xFFC62828)
val StatusErrorBgLight = Color(0xFFFDECEC)
val StatusErrorOnBgLight = Color(0xFF7F1D1D)

val StatusInfoLight = Color(0xFF3730A3)
val StatusInfoBgLight = Color(0xFFE8EAF6)
val StatusInfoOnBgLight = Color(0xFF1E1B4B)

// Semantic Status Colors (Dark — all >= 4.5:1 WCAG AA on dark surface)
val StatusSuccessDark = Color(0xFF5CE6A0)
val StatusSuccessBgDark = Color(0xFF103824)
val StatusSuccessOnBgDark = Color(0xFFB9F6CA)

val StatusWarningDark = Color(0xFFFFB74D)
val StatusWarningBgDark = Color(0xFF3D2808)
val StatusWarningOnBgDark = Color(0xFFFFE0B2)

val StatusErrorDark = Color(0xFFFF8A80)
val StatusErrorBgDark = Color(0xFF4A1414)
val StatusErrorOnBgDark = Color(0xFFFFCDD2)

val StatusInfoDark = Color(0xFF9FA8DA)
val StatusInfoBgDark = Color(0xFF1E234A)
val StatusInfoOnBgDark = Color(0xFFE8EAF6)

// Lucky AI Orb Palette (Purple / Indigo glow)
val LuckyCalmStart = Color(0xFF5F259F)
val LuckyCalmMid = Color(0xFF4F46E5)
val LuckyCalmEnd = Color(0xFF8B5CF6)
val LuckySpeakingRing = Color(0xFF0E7C47)

// =============================================================================
// COMPATIBILITY ALIASES (Mapped cleanly to the PhonePe Purple/Indigo system)
// =============================================================================
val MitrNavy = MitrPurple
val MitrNavyMid = MitrPurpleDark
val MitrNavyLight = MitrPurpleLight
val MitrOrange = MitrPurple
val MitrOrangeHover = MitrPurpleDark
val MitrOrangeDeep = MitrPurpleDark
val MitrOrangeSoft = MitrLavenderBg
val MitrOrangeText = MitrIndigo
val MitrTeal = MitrIndigo
val MitrTextPrimaryLight = LightTextPrimary
val MitrTextSecondaryLight = LightTextSecondary

val SaffronPrimary = MitrPurple
val SaffronDark = MitrPurpleDark
val SaffronLight = MitrLavenderBg
val SaffronSoft = MitrLavenderBg

val NavyHeader = MitrPurple
val NavyDark = MitrPurpleDark
val NavySlate = MitrPurpleLight

val IndiaGreen = StatusSuccessLight
val IndiaGreenDark = StatusSuccessOnBgLight
val IndiaGreenLight = StatusSuccessBgLight
val IndiaGreenSoft = StatusSuccessBgLight

val CreamBackground = LightCanvas
val CreamSurface = LightSurface
val CreamSurfaceVariant = LightSurfaceVariant
val CreamBorder = LightBorder
val SurfaceWarm = LightSurfaceVariant

val TextPrimary = LightTextPrimary
val TextSecondary = LightTextSecondary
val TextMuted = LightTextMuted

val AbsentRed = StatusErrorLight
val AbsentRedLight = StatusErrorBgLight
val HalfDayAmber = StatusWarningLight
val HalfDayAmberLight = StatusWarningBgLight
val LeaveBlue = StatusInfoLight
val LeaveBlueLight = StatusInfoBgLight
val HolidayBlue = StatusInfoLight
val HolidayBlueLight = StatusInfoBgLight
val HolidayPurple = MitrPurple
val HolidayPurpleLight = MitrLavenderBg

val LuckyGlow = LuckyCalmEnd
val LuckyGlowDark = MitrPurple
val LuckyGlowLight = MitrLavenderBg
val LuckyPrimary = MitrPurple
val LuckyPrimaryBright = MitrIndigo
val MitrNavySub = LightTextSecondary

val AvatarPalette = listOf(
    Color(0xFF5F259F),
    Color(0xFF4F46E5),
    Color(0xFF0E7C47),
    Color(0xFF6D28D9),
    Color(0xFF2563EB),
    Color(0xFF0F766E)
)
