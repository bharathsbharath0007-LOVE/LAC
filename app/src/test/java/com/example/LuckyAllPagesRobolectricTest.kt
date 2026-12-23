package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.data.LuckyAiResponse
import com.example.data.UserRole
import com.example.ui.components.BharatTopHeader
import com.example.ui.components.LuckyChatMessage
import com.example.ui.components.LuckyChatSessionStore
import com.example.ui.components.LuckyVoiceLocale
import com.example.ui.components.WithLuckyAssistantOverlay
import com.example.ui.components.rememberLuckyController
import com.example.ui.i18n.AppLanguage
import com.example.ui.theme.BharatKaSathiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LuckyAllPagesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `floating Lucky button opens and responds on Attendance page for Contractor`() {
        var receivedQuestion = ""
        composeRule.setContent {
            BharatKaSathiTheme {
                WithLuckyAssistantOverlay(
                    isSignedIn = true,
                    language = AppLanguage.EN,
                    userRole = UserRole.CONTRACTOR,
                    currentScreen = "Attendance",
                    onAskLucky = { q, _ ->
                        receivedQuestion = q
                        Result.success(LuckyAiResponse("Tap Present next to Ravi to save attendance."))
                    },
                    onStreamLucky = { q, _, _, onDelta ->
                        receivedQuestion = q
                        val reply = "Tap Present next to Ravi to save attendance."
                        onDelta(reply)
                        Result.success(LuckyAiResponse(reply))
                    }
                ) {
                    Text("Attendance Page")
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("lucky_floating_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("lucky_assistant_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("lucky_chat_input").performTextInput("How do I save attendance?")
        composeRule.onNodeWithTag("lucky_send_button").performClick()
        composeRule.waitForIdle()

        assertEquals("How do I save attendance?", receivedQuestion)
        composeRule.onNodeWithText("Tap Present next to Ravi to save attendance.", substring = true).assertIsDisplayed()
    }

    @Test
    fun `header Lucky button opens and responds on Problems page for Guest and Labourer`() {
        var receivedCount = 0
        composeRule.setContent {
            BharatKaSathiTheme {
                val controller = rememberLuckyController()
                WithLuckyAssistantOverlay(
                    isSignedIn = true,
                    language = AppLanguage.EN,
                    userRole = UserRole.GUEST,
                    currentScreen = "Problems",
                    controller = controller,
                    onAskLucky = { _, _ ->
                        receivedCount++
                        Result.success(LuckyAiResponse("Tap Post a Problem to submit your request."))
                    },
                    onStreamLucky = { _, _, _, onDelta ->
                        receivedCount++
                        val reply = "Tap Post a Problem to submit your request."
                        onDelta(reply)
                        Result.success(LuckyAiResponse(reply))
                    }
                ) {
                    Column {
                        BharatTopHeader(
                            title = "Problems",
                            onLuckyClick = { controller.openChat() }
                        )
                        Text("Guest Problems Screen")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("header_lucky_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("lucky_assistant_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("lucky_suggestion_chip_0").performClick()
        composeRule.waitForIdle()

        assertEquals(1, receivedCount)
        composeRule.onNodeWithText("Tap Post a Problem to submit your request.", substring = true).assertIsDisplayed()
    }

    @Test
    fun `suggestions adapt to every role and screen`() {
        val contractorAttendance = LuckyVoiceLocale.suggestionsFor(UserRole.CONTRACTOR, "Attendance", AppLanguage.EN)
        val contractorCalc = LuckyVoiceLocale.suggestionsFor(UserRole.CONTRACTOR, "Salary Calculator", AppLanguage.EN)
        val guestProblems = LuckyVoiceLocale.suggestionsFor(UserRole.GUEST, "Problems", AppLanguage.EN)
        val labourProfile = LuckyVoiceLocale.suggestionsFor(UserRole.LABOUR, "My Profile", AppLanguage.EN)
        val settings = LuckyVoiceLocale.suggestionsFor(UserRole.LABOUR, "Settings", AppLanguage.EN)

        assertTrue(contractorAttendance.any { "attendance" in it.lowercase() })
        assertTrue(contractorCalc.any { "calculator" in it.lowercase() })
        assertTrue(guestProblems.any { "problem" in it.lowercase() })
        assertTrue(labourProfile.any { "hire" in it.lowercase() })
        assertTrue(settings.any { "backup" in it.lowercase() })
    }

    @Test
    fun `shared session store syncs messages across pages`() {
        val beforeRev = LuckyChatSessionStore.revision
        val session = LuckyChatSessionStore.createNewSession("Hello from LAC!")
        val updated = session.messages + LuckyChatMessage(
            id = "u_sync_1",
            fromUser = true,
            text = "Check Ravi's salary"
        )
        LuckyChatSessionStore.updateSession(session.id, updated)

        assertTrue(LuckyChatSessionStore.revision > beforeRev)
        val reloaded = LuckyChatSessionStore.getOrCreateActive("Hello from LAC!")
        assertEquals(session.id, reloaded.id)
        assertTrue(reloaded.messages.any { it.text == "Check Ravi's salary" })
    }
}
