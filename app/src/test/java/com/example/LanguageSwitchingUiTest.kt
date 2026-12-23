package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.HireRequest
import com.example.data.HireStatus
import com.example.data.SkillLevel
import com.example.ui.components.ContactCallWhatsAppBar
import com.example.ui.components.SkillLevelSelector
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.i18n.stringsFor
import com.example.ui.screens.WorkOfferCardForLabour
import com.example.ui.theme.BharatKaSathiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LanguageSwitchingUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `switching language updates all visible labels immediately and pending labourer card shows ONLY Accept and Reject`() {
        val currentLang = mutableStateOf(AppLanguage.EN)
        var acceptedCount = 0
        var rejectedCount = 0

        val pendingHire = HireRequest(
            id = "hire_ui_1",
            contractorId = "c_1",
            contractorName = "Vikram Builder",
            jobTitle = "Plastering Work",
            generalPlace = "Indiranagar",
            offeredDailyWage = 850,
            startDate = "2026-12-25",
            status = HireStatus.PENDING.name
        )

        composeRule.setContent {
            val lang = currentLang.value
            val strings = stringsFor(lang)
            CompositionLocalProvider(
                LocalAppLanguage provides lang,
                LocalStrings provides strings
            ) {
                BharatKaSathiTheme(language = lang) {
                    WorkOfferCardForLabour(
                        hr = pendingHire,
                        revealedAddress = null,
                        onAccept = { acceptedCount++ },
                        onReject = { rejectedCount++ },
                        onCallSender = {}
                    )
                }
            }
        }

        // English check: Accept & Reject visible, NO Reply button
        composeRule.onNodeWithTag("accept_offer_hire_ui_1").assertIsDisplayed()
        composeRule.onNodeWithTag("reject_offer_hire_ui_1").assertIsDisplayed()
        composeRule.onNodeWithText(stringsFor(AppLanguage.EN).accept).assertIsDisplayed()
        composeRule.onNodeWithText(stringsFor(AppLanguage.EN).reject).assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("Reply").fetchSemanticsNodes().size)

        // Instant switch across all 5 remaining languages (no restart required)
        for (lang in listOf(
            AppLanguage.HI,
            AppLanguage.TA,
            AppLanguage.TE,
            AppLanguage.ML,
            AppLanguage.KN
        )) {
            composeRule.runOnIdle { currentLang.value = lang }
            composeRule.waitForIdle()
            val expected = stringsFor(lang)
            composeRule.onNodeWithText(expected.accept).assertIsDisplayed()
            composeRule.onNodeWithText(expected.reject).assertIsDisplayed()
        }

        // Tap Accept & Reject callbacks work
        composeRule.onNodeWithTag("accept_offer_hire_ui_1").performClick()
        composeRule.onNodeWithTag("reject_offer_hire_ui_1").performClick()
        assertEquals(1, acceptedCount)
        assertEquals(1, rejectedCount)
    }

    @Test
    fun `SkillLevelSelector and ContactCallWhatsAppBar render localized actions`() {
        val selectedSkill = mutableStateOf(SkillLevel.UNSPECIFIED)
        var called = false
        var whatsapped = false

        composeRule.setContent {
            val lang = AppLanguage.KN
            val strings = stringsFor(lang)
            CompositionLocalProvider(
                LocalAppLanguage provides lang,
                LocalStrings provides strings
            ) {
                BharatKaSathiTheme(language = lang) {
                    androidx.compose.foundation.layout.Column {
                        SkillLevelSelector(
                            selected = selectedSkill.value,
                            onSelect = { selectedSkill.value = it }
                        )
                        ContactCallWhatsAppBar(
                            phoneNumber = "9876543210",
                            onCall = { called = true },
                            onWhatsApp = { whatsapped = true },
                            testTagPrefix = "test_contact"
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("skill_level_skilled").performClick()
        assertEquals(SkillLevel.SKILLED, selectedSkill.value)

        composeRule.onNodeWithTag("test_contact_call_button").performClick()
        composeRule.onNodeWithTag("test_contact_whatsapp_button").performClick()
        assertEquals(true, called)
        assertEquals(true, whatsapped)
    }
}
