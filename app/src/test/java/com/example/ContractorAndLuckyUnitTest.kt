package com.example

import com.example.data.AiHelpRepository
import com.example.data.BharatConstants
import com.example.data.LuckyErrorKind
import com.example.data.UserAccount
import com.example.data.UserRole
import com.example.firebase.LuckyBackendHttpException
import com.example.ui.components.HelpAssistantEngine
import com.example.ui.components.MarkdownBlock
import com.example.ui.components.parseMarkdownBlocks
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContractorAndLuckyUnitTest {

    @Test
    fun contractorRole_helpAnswerExplainsAllRolesAreFreeAndUnlocked() {
        val newContractor = UserAccount(id = "u_new", userId = "u_new", role = UserRole.CONTRACTOR.name)
        val existingContractor = UserAccount(
            id = "u_old",
            userId = "u_old",
            role = UserRole.CONTRACTOR.name,
            profileCompleted = true
        )
        assertEquals(UserRole.CONTRACTOR, newContractor.effectiveRole)
        assertEquals(UserRole.CONTRACTOR, existingContractor.effectiveRole)

        val helpAnswer = HelpAssistantEngine.answerQuestion("How much does contractor subscription cost?")
        assertTrue(helpAnswer.contains("free", ignoreCase = true))
        assertTrue(helpAnswer.contains("unlocked", ignoreCase = true))
        assertFalse(helpAnswer.contains("PhonePe", ignoreCase = true))
        assertFalse(helpAnswer.contains("₹49"))
        assertFalse(helpAnswer.contains("₹499"))
        assertFalse(helpAnswer.contains("redeem", ignoreCase = true))
    }

    @Test
    fun labourSalaryCalculationAndUpiValidation_remainIntact() {
        val net = BharatConstants.calculateNetPayable(
            dailyWage = 800,
            daysPresent = 20,
            halfDays = 0,
            overtimeHours = 5.0,
            overtimeRate = 100,
            bonus = 0,
            advance = 1500,
            deductions = 0
        )
        assertEquals(15_000, net)
        assertTrue(BharatConstants.isValidUpiId("worker.name@okaxis"))
        assertFalse(BharatConstants.isValidUpiId("invalid-upi"))
        assertTrue(BharatConstants.isValidUtr("612345678901"))
        assertFalse(BharatConstants.isValidUtr("123"))
    }

    @Test
    fun phoneMasking_hidesLeadingDigitsAndPreservesLastFour() {
        assertEquals("+91 ••••••4321", BharatConstants.maskPhoneNumber("+91 987654321"))
        assertEquals("+91 ••••••3210", BharatConstants.maskPhoneNumber("9876543210"))
        assertEquals("••••••••••", BharatConstants.maskPhoneNumber(""))
    }

    @Test
    fun antiScrapingNoticeAndLuckySystemPrompt_matchSpecification() {
        assertEquals(
            "Misuse or scraping of worker phone numbers is strictly prohibited.",
            BharatConstants.ANTI_SCRAPING_NOTICE
        )
        assertTrue(
            BharatConstants.LUCKY_SYSTEM_PROMPT.contains(
                "Never reveal worker phone numbers or other users' private data."
            )
        )
        assertTrue(
            BharatConstants.LUCKY_SYSTEM_PROMPT.contains("completely free and unlocked", ignoreCase = true)
        )
        assertFalse(BharatConstants.LUCKY_SYSTEM_PROMPT.contains("PhonePe", ignoreCase = true))
        assertFalse(BharatConstants.LUCKY_SYSTEM_PROMPT.contains("₹49"))
        assertFalse(BharatConstants.LUCKY_SYSTEM_PROMPT.contains("₹499"))
        assertFalse(BharatConstants.LUCKY_SYSTEM_PROMPT.contains("redeem code", ignoreCase = true))
    }

    @Test
    fun markdownParser_extractsHeadingsListsParagraphsAndCodeBlocks() {
        val sample = """
            # Construction Tip
            Mix ratio for **M20** concrete:
            1. 1 part cement
            2. 1.5 parts sand
            - 3 parts aggregate
            ```kotlin
            val wage = 800 * 26
            ```
        """.trimIndent()

        val blocks = parseMarkdownBlocks(sample)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals("Construction Tip", (blocks[0] as MarkdownBlock.Heading).text)
        assertTrue(blocks.any { it is MarkdownBlock.Paragraph && it.text.contains("**M20**") })
        assertTrue(blocks.any { it is MarkdownBlock.BulletItem && it.marker == "1." })
        assertTrue(blocks.any { it is MarkdownBlock.BulletItem && it.marker == "•" })
        val codeBlock = blocks.filterIsInstance<MarkdownBlock.CodeBlock>().first()
        assertEquals("kotlin", codeBlock.language)
        assertEquals("val wage = 800 * 26", codeBlock.code)
    }

    @Test
    fun luckyErrorClassifier_distinguishesOfflineTimeoutAndRateLimit() {
        val offline = AiHelpRepository.classifyLuckyError(UnknownHostException("offline"))
        assertEquals(LuckyErrorKind.OFFLINE, offline.kind)

        val timeout = AiHelpRepository.classifyLuckyError(SocketTimeoutException("read timed out"))
        assertEquals(LuckyErrorKind.TIMEOUT, timeout.kind)

        val rateLimited = AiHelpRepository.classifyLuckyError(LuckyBackendHttpException(429, "Too many requests"))
        assertEquals(LuckyErrorKind.RATE_LIMITED, rateLimited.kind)
    }
}

