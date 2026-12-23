package com.example.util

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App-wide appearance mode.
 * - Default is ALWAYS [LIGHT] for every new user, regardless of the phone's system dark mode.
 * - Users can switch instantaneously between [LIGHT] and [DARK] from Settings -> Appearance.
 * - Persisted locally on the device AND synced to the user's server profile (`users.theme_mode`).
 */
enum class AppThemeMode(
    val label: String,
    val storageValue: String
) {
    LIGHT("Light", "light"),
    DARK("Dark", "dark");

    val isDark: Boolean
        get() = this == DARK

    companion object {
        val DEFAULT: AppThemeMode = LIGHT

        fun fromStorage(raw: String?): AppThemeMode = when (raw?.trim()?.lowercase()) {
            "dark" -> DARK
            "light" -> LIGHT
            else -> DEFAULT
        }
    }
}

data class LuckyUiSettings(
    val themeMode: AppThemeMode = AppThemeMode.LIGHT,
    val reduceMotionOverride: Boolean = false
)

/**
 * SharedPreferences-backed holder for Light/Dark appearance and reduce-motion accessibility preference.
 * Reads synchronously before first frame to prevent any white flash on dark-theme startup.
 */
class LuckyPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        clearLegacyVoicePreferences()
    }

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<LuckyUiSettings> = _settings.asStateFlow()

    private fun clearLegacyVoicePreferences() {
        val hasLegacyKeys = LEGACY_VOICE_KEYS.any { prefs.contains(it) }
        if (hasLegacyKeys) {
            val editor = prefs.edit()
            LEGACY_VOICE_KEYS.forEach { editor.remove(it) }
            editor.apply()
        }
    }

    private fun readSettings(): LuckyUiSettings {
        val rawMode = prefs.getString(KEY_THEME_MODE, AppThemeMode.LIGHT.storageValue)
        val themeMode = AppThemeMode.fromStorage(rawMode)
        val reduceMotion = prefs.getBoolean(KEY_REDUCE_MOTION, false)
        return LuckyUiSettings(
            themeMode = themeMode,
            reduceMotionOverride = reduceMotion
        )
    }

    fun setThemeMode(mode: AppThemeMode, markUserChosen: Boolean = true) {
        prefs.edit()
            .putString(KEY_THEME_MODE, mode.storageValue)
            .apply {
                if (markUserChosen) putBoolean(KEY_THEME_USER_CHOSEN, true)
            }
            .commit() // Synchronous commit guarantees zero flash on immediate relaunch
        _settings.value = _settings.value.copy(themeMode = mode)
    }

    /**
     * Hydrates the theme saved on the user's server profile when logging in (e.g., on a new phone).
     */
    fun syncFromServerProfile(serverThemeRaw: String?) {
        if (serverThemeRaw.isNullOrBlank()) return
        val serverMode = AppThemeMode.fromStorage(serverThemeRaw)
        if (_settings.value.themeMode != serverMode) {
            setThemeMode(serverMode, markUserChosen = true)
        }
    }

    fun hasLocalUserChoice(): Boolean = prefs.getBoolean(KEY_THEME_USER_CHOSEN, false)

    fun setReduceMotionOverride(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REDUCE_MOTION, enabled).apply()
        _settings.value = _settings.value.copy(reduceMotionOverride = enabled)
    }

    fun getLanguageCode(): String =
        prefs.getString(KEY_LANGUAGE_CODE, "en")?.takeIf { it.isNotBlank() } ?: "en"

    fun setLanguageCode(code: String) {
        val clean = code.trim().lowercase().ifBlank { "en" }
        prefs.edit().putString(KEY_LANGUAGE_CODE, clean).commit()
    }

    fun getCachedRevealedContacts(viewerUid: String): Map<String, String> {
        if (viewerUid.isBlank()) return emptyMap()
        val raw = prefs.getString("${KEY_REVEALED_CONTACTS_PREFIX}$viewerUid", null) ?: return emptyMap()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun saveRevealedContact(viewerUid: String, labourId: String, phone: String) {
        if (viewerUid.isBlank() || labourId.isBlank() || phone.isBlank()) return
        val existing = getCachedRevealedContacts(viewerUid).toMutableMap()
        existing[labourId] = phone
        val obj = org.json.JSONObject()
        existing.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString("${KEY_REVEALED_CONTACTS_PREFIX}$viewerUid", obj.toString()).apply()
    }

    fun clearAll() {
        val preservedLang = getLanguageCode()
        prefs.edit().clear().putString(KEY_LANGUAGE_CODE, preservedLang).commit()
        _settings.value = LuckyUiSettings()
    }

    companion object {
        private const val PREFS_NAME = "lucky_ui_preferences"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_THEME_USER_CHOSEN = "theme_user_chosen"
        private const val KEY_REDUCE_MOTION = "reduce_motion_override"
        private const val KEY_LANGUAGE_CODE = "app_language_code"
        private const val KEY_REVEALED_CONTACTS_PREFIX = "revealed_contacts_"

        private val LEGACY_VOICE_KEYS = listOf(
            "voice_speed",
            "voice_volume",
            "gemini_voice_name",
            "use_gemini_tts"
        )

        /**
         * Fast synchronous startup lookup so MainActivity can apply the exact window background
         * before the very first frame is drawn (zero white flash).
         */
        fun readSavedThemeModeSync(context: Context): AppThemeMode {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return AppThemeMode.fromStorage(prefs.getString(KEY_THEME_MODE, AppThemeMode.LIGHT.storageValue))
        }

        fun readSavedLanguageCodeSync(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getString(KEY_LANGUAGE_CODE, "en")?.takeIf { it.isNotBlank() } ?: "en"
        }
    }
}
