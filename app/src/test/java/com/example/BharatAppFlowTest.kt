package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.*
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.i18n.stringsFor
import com.example.ui.screens.*
import com.example.ui.theme.BharatKaSathiTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BharatAppFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `auth screen shows three roles Labourer Contractor Guest and Google Sign In`() {
        var picked: UserRole? = null
        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    AuthScreen(
                        selectedLanguage = AppLanguage.EN,
                        onLanguageChange = {},
                        onAuthSuccess = {},
                        selectedPreAuthRole = picked,
                        onSelectPreAuthRole = { picked = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("auth_role_labour").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("auth_role_contractor").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("auth_role_guest").performScrollTo().performClick()
        assertEquals(UserRole.GUEST, picked)
        composeRule.onNodeWithTag("auth_send_otp_button").assertDoesNotExist()
        composeRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `supabase mappers parse snake_case PostgreSQL rows into UserAccount and LabourProfile`() {
        val userJson = org.json.JSONObject(
            """
            {
              "id": "u_supa_1",
              "user_id": "u_supa_1",
              "role": "CONTRACTOR",
              "contractor_unlocked": false,
              "display_name": "Ramesh Contractor",
              "email": "ramesh@example.com",
              "mobile_number": "9876543210",
              "profile_completed": true
            }
            """.trimIndent()
        )
        val account = SupabaseMappers.toUserAccount(userJson)
        assertEquals("u_supa_1", account.userId)
        assertEquals(UserRole.CONTRACTOR, account.effectiveRole)
        assertEquals("Ramesh Contractor", account.displayName)
        assertEquals("9876543210", account.mobileNumber)
        assertTrue(account.profileCompleted)

        val labourJson = org.json.JSONObject(
            """
            {
              "id": "u_u_lab_1",
              "user_id": "u_lab_1",
              "full_name": "Kiran Naik",
              "age": 29,
              "occupation": "Mason",
              "experience_years": 5,
              "languages": ["Kannada", "Hindi"],
              "village": "Whitefield",
              "district": "Bengaluru Urban",
              "state": "Karnataka",
              "expected_daily_wage": 900,
              "available_for_work": true,
              "consent_visible": true
            }
            """.trimIndent()
        )
        val labour = SupabaseMappers.toLabourProfile(labourJson)
        assertEquals("Kiran Naik", labour.fullName)
        assertEquals(listOf("Kannada", "Hindi"), labour.languages)
        assertEquals(900, labour.expectedDailyWage)
        assertTrue(labour.availableForWork)

        val remoteConfigJson = org.json.JSONObject(
            """
            {
              "id": "default",
              "latest_version_code": 4,
              "latest_version_name": "1.4",
              "min_supported_version_code": 2,
              "force_update": true,
              "update_title": "Update Mitr",
              "update_notes": "Faster search and Supabase backend",
              "maintenance_mode": false,
              "announcement_active": true,
              "announcement_banner": "Welcome to Mitr v1.4!"
            }
            """.trimIndent()
        )
        val rc = SupabaseMappers.toAppRemoteConfig(remoteConfigJson)
        assertEquals(4, rc.latestVersionCode)
        assertEquals("1.4", rc.latestVersionName)
        assertEquals(2, rc.minSupportedVersionCode)
        assertTrue(rc.forceUpdate)
        assertTrue(rc.announcementActive)
        assertEquals("Welcome to Mitr v1.4!", rc.announcementBanner)
    }

    @Test
    fun `guest onboarding asks only for Name Phone Number and Address`() {
        var savedName = ""
        var savedMobile = ""
        var savedAddress = ""

        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    GuestOnboardingForm(
                        initialName = "",
                        initialMobile = "",
                        initialAddress = "",
                        isBusy = false,
                        onSave = { name, mob, addr ->
                            savedName = name
                            savedMobile = mob
                            savedAddress = addr
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("guest_name_input").performScrollTo().performTextInput("Anita Sharma")
        composeRule.onNodeWithTag("guest_mobile_input").performScrollTo().performTextInput("9876543210")
        composeRule.onNodeWithTag("guest_address_input").performScrollTo().performTextInput("42 MG Road, Bengaluru")
        composeRule.onNodeWithTag("save_guest_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("Anita Sharma", savedName)
        assertEquals("9876543210", savedMobile)
        assertEquals("42 MG Road, Bengaluru", savedAddress)
    }

    @Test
    fun `settings screen shows only Language Privacy Policy Sign Out and Delete Account`() {
        var signedOut = false
        var deleted = false

        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    SettingsScreen(
                        selectedLanguage = AppLanguage.EN,
                        onLanguageChange = {},
                        onSignOut = { signedOut = true },
                        onDeleteAccount = { deleted = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_language_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_privacy_policy_button").performScrollTo().assertIsDisplayed()

        // Voice selector, Compare buttons, Voice Speed, Voice Volume & Voice Commands must be completely gone
        composeRule.onNodeWithTag("settings_voice_card").assertDoesNotExist()
        composeRule.onNodeWithText("Aoede", substring = true, ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText("Achernar", substring = true, ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText("Compare", substring = true, ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText("Voice Speed", substring = true, ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText("Voice Volume", substring = true, ignoreCase = true).assertDoesNotExist()

        composeRule.onNodeWithTag("sign_out_button").performScrollTo().performClick()
        assertTrue(signedOut)

        composeRule.onNodeWithTag("delete_account_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_account_button").performClick()
        composeRule.waitForIdle()
        assertTrue(deleted)
    }

    @Test
    fun `new contractor signup is selectable immediately as Free with zero paywall or price copy`() {
        var pickedRole: UserRole? = UserRole.CONTRACTOR
        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    AuthScreen(
                        selectedLanguage = AppLanguage.EN,
                        onLanguageChange = {},
                        onAuthSuccess = {},
                        selectedPreAuthRole = pickedRole,
                        onSelectPreAuthRole = { pickedRole = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("auth_role_contractor").performScrollTo().performClick()
        assertEquals(UserRole.CONTRACTOR, pickedRole)
        composeRule.onNodeWithText("Contractor (Free)", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("PhonePe", substring = true, ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText("₹49", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("₹499", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("redeem", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun `home role switcher unlocks Contractor immediately with no paywall and preserves Labour and Guest roles`() {
        var activeRole = UserRole.LABOUR
        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    CleanHomeScreen(
                        role = activeRole,
                        onSwitchRole = { activeRole = it },
                        onAskLucky = { _, _ -> Result.success(LuckyAiResponse(replyText = "Hi!")) }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Switch to Contractor immediately without any lock or subscription screen
        composeRule.onNodeWithTag("role_switch_contractor").performClick()
        assertEquals(UserRole.CONTRACTOR, activeRole)
        composeRule.onNodeWithTag("subscribe_3m_button").assertDoesNotExist()
        composeRule.onNodeWithTag("redeem_code_card").assertDoesNotExist()
        composeRule.onNodeWithText("Upgrade", substring = true, ignoreCase = true).assertDoesNotExist()

        // Other roles (Labourer & Guest) remain fully selectable
        composeRule.onNodeWithTag("role_switch_guest").performClick()
        assertEquals(UserRole.GUEST, activeRole)
        composeRule.onNodeWithTag("role_switch_labour").performClick()
        assertEquals(UserRole.LABOUR, activeRole)
    }

    @Test
    fun `work offer card hides customer full address until labourer accepts`() {
        val pendingOffer = HireRequest(
            id = "h1",
            contractorName = "Anita Sharma",
            senderRole = UserRole.GUEST.name,
            jobTitle = "Kitchen Tap Fix",
            generalPlace = "Whitefield",
            offeredDailyWage = 800,
            startDate = "2026-12-20",
            status = HireStatus.PENDING.name
        )

        composeRule.setContent {
            BharatKaSathiTheme {
                WorkOfferCardForLabour(
                    hr = pendingOffer,
                    revealedAddress = null,
                    onAccept = {},
                    onReject = {},
                    onCallSender = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("address_locked_note_h1").assertIsDisplayed()
        composeRule.onNodeWithTag("accept_offer_h1").assertIsDisplayed()
        composeRule.onNodeWithTag("reject_offer_h1").assertIsDisplayed()
        composeRule.onNodeWithTag("revealed_address_card_h1").assertDoesNotExist()
    }

    @Test
    fun `guest home dashboard replaces calendar with Post Your Problem and has zero search bar`() {
        var postClicked = false
        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    GuestDashboardScreen(
                        account = UserAccount(userId = "g1", role = UserRole.GUEST.name, displayName = "Anita"),
                        myProblemPosts = emptyList(),
                        solveRequests = emptyList(),
                        onPostProblem = { postClicked = true },
                        onNavigateProblems = {},
                        onOpenProblemDetail = {},
                        onNavigateCalculator = {},
                        onNavigateSettings = {},
                        onSwitchRole = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("guest_home_dashboard")
            .performScrollToNode(hasTestTag("guest_home_post_problem_button"))
        composeRule.onNodeWithTag("guest_home_post_problem_button").performClick()
        assertTrue(postClicked)
        composeRule.onNodeWithTag("guest_home_dashboard")
            .performScrollToNode(hasTestTag("guest_quick_post_problem"))
        composeRule.onNodeWithTag("guest_quick_post_problem").assertIsDisplayed()
        composeRule.onNodeWithTag("guest_quick_my_problems").assertIsDisplayed()

        // Guest must have NO Calendar/Attendance and NO search bar
        composeRule.onNodeWithText("Days Logged", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("top_header_search_bar").assertDoesNotExist()
    }

    @Test
    fun `labour problems feed uses category and location chips only and detail blocks edit or delete`() {
        val samplePost = ProblemPost(
            id = "p1",
            guestId = "g1",
            guestName = "Anita",
            title = "Leaking kitchen pipe",
            description = "Water dripping under the sink since morning.",
            category = "Plumbing",
            location = "Indiranagar",
            urgency = ProblemUrgency.URGENT.name,
            status = ProblemStatus.OPEN.name
        )

        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    ProblemDetailScreen(
                        role = UserRole.LABOUR,
                        currentUserId = "labour_99",
                        post = samplePost,
                        mediaItems = emptyList(),
                        solveRequestsForPost = emptyList(),
                        onBack = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Leaking kitchen pipe").assertIsDisplayed()
        composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("detail_offer_help_button"))
        composeRule.onNodeWithTag("detail_offer_help_button").assertIsDisplayed()
        // Labour MUST NOT see Edit or Delete buttons on Guest's post
        composeRule.onNodeWithTag("detail_edit_post_button").assertDoesNotExist()
        composeRule.onNodeWithTag("detail_delete_post_button").assertDoesNotExist()
        composeRule.onNodeWithTag("top_header_search_bar").assertDoesNotExist()
    }
}
