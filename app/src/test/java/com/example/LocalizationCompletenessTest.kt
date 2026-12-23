package com.example

import com.example.data.OccupationCatalog
import com.example.data.OccupationCategory
import com.example.data.SkillLevel
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalizedErrorMapper
import com.example.ui.i18n.Strings
import com.example.ui.i18n.stringsFor
import com.example.util.AppErrorCode
import com.example.util.AppLogger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * Automated localization completeness & UX copy safety test.
 * Fails immediately if ANY UI string key, occupation, category, skill level, or error message
 * is missing/blank in ANY of the 6 supported languages (en, hi, ta, te, ml, kn),
 * or if any sanitized user-facing error contains forbidden phrases ("retry", "please login again", "sign in again").
 */
class LocalizationCompletenessTest {

    private val forbiddenPhrases = listOf(
        "retry",
        "please login again",
        "sign in again",
        "log in again"
    )

    @Test
    fun `every Strings property is non-blank in all 6 languages`() {
        val stringFields = Strings::class.java.declaredFields
            .filter { !Modifier.isStatic(it.modifiers) && it.type == String::class.java }
        assertTrue("Expected Strings data class to declare string fields", stringFields.size >= 150)

        val missing = mutableListOf<String>()
        for (lang in AppLanguage.entries) {
            val bundle = stringsFor(lang)
            for (field in stringFields) {
                field.isAccessible = true
                val value = field.get(bundle) as? String
                if (value.isNullOrBlank()) {
                    missing += "${lang.code}.${field.name}"
                }
            }
        }
        assertTrue(
            "Missing or blank translation keys: ${missing.joinToString(", ")}",
            missing.isEmpty()
        )
    }

    @Test
    fun `every occupation and category has non-blank translations in all 6 languages`() {
        val missing = mutableListOf<String>()
        assertTrue("Expected at least 35 occupations in catalog", OccupationCatalog.items.size >= 35)

        // Verify all 26 newly requested construction occupations exist in catalog
        val expectedNewOccupations = listOf(
            "Foundation worker",
            "Pillar box fixer",
            "Centring worker",
            "RCC worker",
            "Plastering worker",
            "Patch worker",
            "Bar Bender",
            "Bar cutting operator",
            "Scaffolding worker",
            "Granite mason",
            "Waterproofing worker",
            "Putty/Painter worker",
            "POP worker",
            "Tile Fixer",
            "Glass fitter",
            "Floor polishing / grinding operator",
            "Wall chasing operator",
            "Borewell worker",
            "Road roller operator",
            "Borewell truck operator",
            "Crane operator",
            "Concrete boom pump operator",
            "RMC mixer truck operator",
            "Truck driver",
            "Bulldozer operator",
            "Excavator operator",
            "JCB operator"
        )
        for (occ in expectedNewOccupations) {
            assertNotNull(
                "Missing expected occupation in catalog: $occ",
                OccupationCatalog.findByName(occ)
            )
        }

        for (lang in AppLanguage.entries) {
            for (item in OccupationCatalog.items) {
                val label = item.localizedName(lang)
                if (label.isBlank()) {
                    missing += "${lang.code}.occupation.${item.canonicalName}"
                }
            }
            for (cat in OccupationCategory.entries) {
                val label = cat.localizedLabel(lang)
                if (label.isBlank()) {
                    missing += "${lang.code}.category.${cat.name}"
                }
            }
        }
        assertTrue("Missing occupation/category translations: ${missing.joinToString()}", missing.isEmpty())
    }

    @Test
    fun `all error messages and sanitized strings never show forbidden login or retry phrases`() {
        for (lang in AppLanguage.entries) {
            val s = stringsFor(lang)
            for (code in AppErrorCode.entries) {
                val msg = LocalizedErrorMapper.messageFor(code, lang)
                assertTrue("Blank error message for $code in ${lang.code}", msg.isNotBlank())
                val lower = msg.lowercase()
                for (bad in forbiddenPhrases) {
                    assertFalse(
                        "Forbidden phrase '$bad' found in $code (${lang.code}): $msg",
                        lower.contains(bad)
                    )
                }
            }
            assertTrue(s.unskilled.isNotBlank())
            assertTrue(s.skilled.isNotBlank())
            assertTrue(SkillLevel.fromStorage("Unskilled") == SkillLevel.UNSKILLED)
            assertTrue(SkillLevel.fromStorage("Skilled") == SkillLevel.SKILLED)
        }

        val samples = listOf(
            "UNAUTHENTICATED: ID token expired. Please login again.",
            "Please sign in again to retry your request.",
            "DEADLINE_EXCEEDED: retry later"
        )
        for (raw in samples) {
            val sanitized = AppLogger.sanitizeUserMessage(raw, "Syncing in background.")
            val lower = sanitized.lowercase()
            for (bad in forbiddenPhrases) {
                assertFalse("Sanitizer leaked '$bad': $sanitized", lower.contains(bad))
            }
        }
    }
}
