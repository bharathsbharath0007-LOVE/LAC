package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.SupabaseMappers
import com.example.data.UserAccount
import com.example.ui.theme.DarkMitrColors
import com.example.ui.theme.LightMitrColors
import com.example.ui.theme.MitrSemanticColors
import com.example.ui.theme.MitrTheme
import com.example.util.AppThemeMode
import com.example.util.LuckyPreferences
import com.example.util.LuckyUiSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies the centralized Light-by-default & Dark theme system:
 * - New users always default to Light mode (never following device dark mode).
 * - Local synchronous storage (zero-flash startup) & server profile sync work reliably.
 * - Server profile theme_mode serialization/deserialization defaults to "light" and preserves "dark".
 * - Every text, button, input, header, and status pair in BOTH Light and Dark palettes meets WCAG AA contrast (>= 4.5:1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeSystemUnitTest {

    @Test
    fun newUsersDefaultStrictlyToLightTheme() {
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.DEFAULT)
        assertFalse(AppThemeMode.LIGHT.isDark)
        assertTrue(AppThemeMode.DARK.isDark)

        val defaultSettings = LuckyUiSettings()
        assertEquals(AppThemeMode.LIGHT, defaultSettings.themeMode)

        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStorage(null))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStorage(""))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStorage("SYSTEM"))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStorage("unknown"))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStorage("light"))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStorage("LIGHT"))

        assertEquals(AppThemeMode.DARK, AppThemeMode.fromStorage("dark"))
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromStorage("DARK"))
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromStorage("  Dark  "))
    }

    @Test
    fun localSyncPersistenceAndServerProfileHydrationWorkEndToEnd() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()

        // Brand-new device starts strictly in Light mode before the first frame
        assertEquals(AppThemeMode.LIGHT, LuckyPreferences.readSavedThemeModeSync(context))

        val prefs = LuckyPreferences(context)
        assertEquals(AppThemeMode.LIGHT, prefs.settings.value.themeMode)

        // Switching to Dark persists immediately for next cold launch
        prefs.setThemeMode(AppThemeMode.DARK)
        assertEquals(AppThemeMode.DARK, prefs.settings.value.themeMode)
        assertEquals(AppThemeMode.DARK, LuckyPreferences.readSavedThemeModeSync(context))

        // Syncing from server profile (e.g. login on a new phone) updates local theme immediately
        prefs.syncFromServerProfile("light")
        assertEquals(AppThemeMode.LIGHT, prefs.settings.value.themeMode)
        assertEquals(AppThemeMode.LIGHT, LuckyPreferences.readSavedThemeModeSync(context))

        prefs.syncFromServerProfile("dark")
        assertEquals(AppThemeMode.DARK, prefs.settings.value.themeMode)
        assertEquals(AppThemeMode.DARK, LuckyPreferences.readSavedThemeModeSync(context))
    }

    @Test
    fun serverProfileThemeModeMapsCorrectlyAndDefaultsToLight() {
        val defaultAccount = UserAccount()
        assertEquals("light", defaultAccount.themeMode)

        val missingThemeJson = JSONObject().apply {
            put("id", "user-1")
            put("role", "LABOUR")
        }
        val mappedDefault = SupabaseMappers.toUserAccount(missingThemeJson)
        assertEquals("light", mappedDefault.themeMode)
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStorage(mappedDefault.themeMode))

        val darkThemeJson = JSONObject().apply {
            put("id", "user-2")
            put("role", "CONTRACTOR")
            put("theme_mode", "dark")
        }
        val mappedDark = SupabaseMappers.toUserAccount(darkThemeJson)
        assertEquals("dark", mappedDark.themeMode)
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromStorage(mappedDark.themeMode))
    }

    @Test
    fun lightPaletteMeetsWcagAaContrastAcrossAllSemanticPairs() {
        assertFalse(LightMitrColors.isDark)
        assertWcagAaPalette("Light", LightMitrColors)
    }

    @Test
    fun darkPaletteMeetsWcagAaContrastAcrossAllSemanticPairs() {
        assertTrue(DarkMitrColors.isDark)
        assertWcagAaPalette("Dark", DarkMitrColors)
    }

    private fun assertWcagAaPalette(label: String, c: MitrSemanticColors) {
        val textPairs = listOf(
            "textPrimary on canvas" to (c.textPrimary to c.canvas),
            "textSecondary on canvas" to (c.textSecondary to c.canvas),
            "textPrimary on surface" to (c.textPrimary to c.surface),
            "textSecondary on surface" to (c.textSecondary to c.surface),
            "textPrimary on surfaceVariant" to (c.textPrimary to c.surfaceVariant),
            "textSecondary on surfaceVariant" to (c.textSecondary to c.surfaceVariant),
            "onBrandPrimary on brandPrimary" to (c.onBrandPrimary to c.brandPrimary),
            "onBrandAccent on brandAccent" to (c.onBrandAccent to c.brandAccent),
            "accentText on surface" to (c.accentText to c.surface),
            "onAccentContainer on accentContainer" to (c.onAccentContainer to c.accentContainer),
            "success on surface" to (c.success to c.surface),
            "onSuccessContainer on successContainer" to (c.onSuccessContainer to c.successContainer),
            "warning on surface" to (c.warning to c.surface),
            "onWarningContainer on warningContainer" to (c.onWarningContainer to c.warningContainer),
            "error on surface" to (c.error to c.surface),
            "onErrorContainer on errorContainer" to (c.onErrorContainer to c.errorContainer),
            "info on surface" to (c.info to c.surface),
            "onInfoContainer on infoContainer" to (c.onInfoContainer to c.infoContainer),
            "inputText on inputContainer" to (c.inputText to c.inputContainer),
            "inputLabel on inputContainer" to (c.inputLabel to c.inputContainer),
            "inputPlaceholder on inputContainer" to (c.inputPlaceholder to c.inputContainer),
            "inputIcon on inputContainer" to (c.inputIcon to c.inputContainer),
            "headerText on headerStart" to (c.headerText to c.headerStart),
            "headerText on headerEnd" to (c.headerText to c.headerEnd),
            "headerSubtext on headerEnd" to (c.headerSubtext to c.headerEnd)
        )

        textPairs.forEach { (name, pair) ->
            val ratio = MitrTheme.contrastRatio(pair.first, pair.second)
            assertTrue(
                "$label theme pair '$name' contrast ratio was ${"%.2f".format(ratio)}:1 (must be >= 4.5:1 for WCAG AA)",
                ratio >= 4.5
            )
        }
    }
}
