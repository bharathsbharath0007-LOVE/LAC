package com.example.ui.theme

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.util.AppThemeMode
import kotlin.math.max
import kotlin.math.min

/**
 * Semantic design tokens for the Mitr PhonePe-style Purple/Indigo & White design system.
 * Light Mode is ALWAYS the default for new users.
 * Every text / surface pair in BOTH palettes satisfies WCAG AA contrast (>= 4.5:1).
 */
@Immutable
data class MitrSemanticColors(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val surfaceElevated: Color,
    val border: Color,
    val divider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val brandPrimary: Color,
    val onBrandPrimary: Color,
    val brandAccent: Color,
    val onBrandAccent: Color,
    val accentText: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val error: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    val inputContainer: Color,
    val inputDisabledContainer: Color,
    val inputBorder: Color,
    val inputFocusedBorder: Color,
    val inputText: Color,
    val inputLabel: Color,
    val inputPlaceholder: Color,
    val inputIcon: Color,
    val headerStart: Color,
    val headerEnd: Color,
    val headerText: Color,
    val headerSubtext: Color,
    val navBarContainer: Color,
    val navIndicator: Color
)

@Immutable
data class MitrSpacing(
    val xxs: Dp = 4.dp,
    val xs: Dp = 8.dp,
    val sm: Dp = 12.dp,
    val md: Dp = 16.dp,
    val lg: Dp = 20.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val cardRadius: Dp = 16.dp,
    val buttonRadius: Dp = 12.dp,
    val inputRadius: Dp = 12.dp,
    val chipRadius: Dp = 12.dp,
    val minTouchTarget: Dp = 48.dp
)

val LightMitrColors = MitrSemanticColors(
    isDark = false,
    canvas = LightCanvas,
    surface = LightSurface,
    surfaceVariant = LightSurfaceVariant,
    surfaceElevated = LightSurface,
    border = LightBorder,
    divider = LightDivider,
    textPrimary = LightTextPrimary,
    textSecondary = LightTextSecondary,
    textMuted = LightTextMuted,
    brandPrimary = MitrPurple,
    onBrandPrimary = Color.White,
    brandAccent = MitrIndigo,
    onBrandAccent = Color.White,
    accentText = MitrIndigo,
    accentContainer = MitrLavenderBg,
    onAccentContainer = Color(0xFF3B146B),
    success = StatusSuccessLight,
    successContainer = StatusSuccessBgLight,
    onSuccessContainer = StatusSuccessOnBgLight,
    warning = StatusWarningLight,
    warningContainer = StatusWarningBgLight,
    onWarningContainer = StatusWarningOnBgLight,
    error = StatusErrorLight,
    errorContainer = StatusErrorBgLight,
    onErrorContainer = StatusErrorOnBgLight,
    info = StatusInfoLight,
    infoContainer = StatusInfoBgLight,
    onInfoContainer = StatusInfoOnBgLight,
    inputContainer = LightSurface,
    inputDisabledContainer = LightSurfaceVariant,
    inputBorder = LightBorder,
    inputFocusedBorder = MitrPurple,
    inputText = LightTextPrimary,
    inputLabel = Color(0xFF4A425A),
    inputPlaceholder = LightTextMuted,
    inputIcon = MitrPurple,
    headerStart = MitrPurple,
    headerEnd = MitrPurpleDark,
    headerText = Color.White,
    headerSubtext = Color(0xFFE8DCFF),
    navBarContainer = LightSurface,
    navIndicator = MitrLavenderBg
)

val DarkMitrColors = MitrSemanticColors(
    isDark = true,
    canvas = DarkCanvas,
    surface = DarkSurface,
    surfaceVariant = DarkSurfaceVariant,
    surfaceElevated = DarkSurfaceElevated,
    border = DarkBorder,
    divider = DarkDivider,
    textPrimary = DarkTextPrimary,
    textSecondary = DarkTextSecondary,
    textMuted = DarkTextMuted,
    brandPrimary = DarkBrandPurple,
    onBrandPrimary = DarkOnBrand,
    brandAccent = DarkBrandIndigo,
    onBrandAccent = Color(0xFF0F102E),
    accentText = Color(0xFFC4A7FF),
    accentContainer = DarkAccentContainer,
    onAccentContainer = DarkOnAccentContainer,
    success = StatusSuccessDark,
    successContainer = StatusSuccessBgDark,
    onSuccessContainer = StatusSuccessOnBgDark,
    warning = StatusWarningDark,
    warningContainer = StatusWarningBgDark,
    onWarningContainer = StatusWarningOnBgDark,
    error = StatusErrorDark,
    errorContainer = StatusErrorBgDark,
    onErrorContainer = StatusErrorOnBgDark,
    info = StatusInfoDark,
    infoContainer = StatusInfoBgDark,
    onInfoContainer = StatusInfoOnBgDark,
    inputContainer = DarkSurface,
    inputDisabledContainer = DarkSurfaceVariant,
    inputBorder = DarkBorder,
    inputFocusedBorder = DarkBrandPurple,
    inputText = DarkTextPrimary,
    inputLabel = Color(0xFFD4CCE8),
    inputPlaceholder = DarkTextMuted,
    inputIcon = Color(0xFFC4A7FF),
    headerStart = Color(0xFF3D186B),
    headerEnd = Color(0xFF271048),
    headerText = Color.White,
    headerSubtext = Color(0xFFDFD1FF),
    navBarContainer = DarkSurface,
    navIndicator = DarkAccentContainer
)

private val MitrShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

private fun MitrSemanticColors.toMaterialColorScheme() = if (isDark) {
    darkColorScheme(
        primary = brandPrimary,
        onPrimary = onBrandPrimary,
        primaryContainer = accentContainer,
        onPrimaryContainer = onAccentContainer,
        secondary = brandAccent,
        onSecondary = onBrandAccent,
        secondaryContainer = accentContainer,
        onSecondaryContainer = onAccentContainer,
        tertiary = success,
        onTertiary = Color(0xFF042615),
        tertiaryContainer = successContainer,
        onTertiaryContainer = onSuccessContainer,
        background = canvas,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = canvas,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceVariant,
        surfaceContainerHighest = surfaceElevated,
        outline = border,
        outlineVariant = divider,
        error = error,
        onError = Color(0xFF3B0909),
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer
    )
} else {
    lightColorScheme(
        primary = brandPrimary,
        onPrimary = onBrandPrimary,
        primaryContainer = accentContainer,
        onPrimaryContainer = onAccentContainer,
        secondary = brandAccent,
        onSecondary = onBrandAccent,
        secondaryContainer = accentContainer,
        onSecondaryContainer = onAccentContainer,
        tertiary = success,
        onTertiary = Color.White,
        tertiaryContainer = successContainer,
        onTertiaryContainer = onSuccessContainer,
        background = canvas,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceVariant,
        surfaceContainerHighest = surfaceVariant,
        outline = border,
        outlineVariant = divider,
        error = error,
        onError = Color.White,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer
    )
}

val LocalMitrColors = staticCompositionLocalOf { LightMitrColors }
val LocalMitrSpacing = staticCompositionLocalOf { MitrSpacing() }
val LocalIsDarkTheme = staticCompositionLocalOf { false }
val LocalReduceMotion = staticCompositionLocalOf { false }

object MitrTheme {
    val colors: MitrSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalMitrColors.current

    val spacing: MitrSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalMitrSpacing.current

    /**
     * WCAG 2.1 contrast ratio helper (returns value between 1.0 and 21.0).
     */
    fun contrastRatio(foreground: Color, background: Color): Double {
        val l1 = foreground.luminance().toDouble()
        val l2 = background.luminance().toDouble()
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }
}

/**
 * Reusable high-contrast OutlinedTextField colors for BOTH Light and Dark mode.
 */
@Composable
fun mitrTextFieldColors(containerColor: Color? = null): TextFieldColors {
    val c = MitrTheme.colors
    val resolvedContainer = containerColor ?: c.inputContainer
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = c.inputText,
        unfocusedTextColor = c.inputText,
        disabledTextColor = c.textMuted,
        cursorColor = c.brandPrimary,
        focusedContainerColor = resolvedContainer,
        unfocusedContainerColor = resolvedContainer,
        disabledContainerColor = c.inputDisabledContainer,
        focusedBorderColor = c.inputFocusedBorder,
        unfocusedBorderColor = c.inputBorder,
        disabledBorderColor = c.divider,
        focusedLabelColor = c.brandPrimary,
        unfocusedLabelColor = c.inputLabel,
        focusedPlaceholderColor = c.inputPlaceholder,
        unfocusedPlaceholderColor = c.inputPlaceholder,
        focusedLeadingIconColor = c.inputIcon,
        unfocusedLeadingIconColor = c.inputIcon,
        focusedTrailingIconColor = c.inputIcon,
        unfocusedTrailingIconColor = c.inputIcon
    )
}

@Composable
fun BharatKaSathiTheme(
    darkTheme: Boolean = false,
    reduceMotionOverride: Boolean = false,
    themeMode: AppThemeMode? = null,
    language: com.example.ui.i18n.AppLanguage = com.example.ui.i18n.AppLanguage.EN,
    content: @Composable () -> Unit
) {
    val isDark = themeMode?.isDark ?: darkTheme
    val target = if (isDark) DarkMitrColors else LightMitrColors
    val animSpec = tween<Color>(durationMillis = 220)

    val canvas by animateColorAsState(target.canvas, animSpec, label = "canvas")
    val surface by animateColorAsState(target.surface, animSpec, label = "surface")
    val surfaceVariant by animateColorAsState(target.surfaceVariant, animSpec, label = "surfaceVariant")
    val textPrimary by animateColorAsState(target.textPrimary, animSpec, label = "textPrimary")
    val textSecondary by animateColorAsState(target.textSecondary, animSpec, label = "textSecondary")
    val border by animateColorAsState(target.border, animSpec, label = "border")
    val divider by animateColorAsState(target.divider, animSpec, label = "divider")
    val navBarContainer by animateColorAsState(target.navBarContainer, animSpec, label = "navBar")

    val animatedTokens = target.copy(
        canvas = canvas,
        surface = surface,
        surfaceVariant = surfaceVariant,
        textPrimary = textPrimary,
        textSecondary = textSecondary,
        border = border,
        divider = divider,
        navBarContainer = navBarContainer
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                @Suppress("DEPRECATION")
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                @Suppress("DEPRECATION")
                window.navigationBarColor = target.navBarContainer.toArgb()
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = false
                controller.isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    CompositionLocalProvider(
        LocalMitrColors provides animatedTokens,
        LocalMitrSpacing provides MitrSpacing(),
        LocalIsDarkTheme provides isDark,
        LocalReduceMotion provides reduceMotionOverride
    ) {
        MaterialTheme(
            colorScheme = animatedTokens.toMaterialColorScheme(),
            typography = typographyFor(language),
            shapes = MitrShapes,
            content = content
        )
    }
}
