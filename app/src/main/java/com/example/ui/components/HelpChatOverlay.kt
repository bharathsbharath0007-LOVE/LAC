package com.example.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import com.example.data.*
import com.example.ui.i18n.AppLanguage

/**
 * Clean helper preserving backward-compatible wrapper names while delegating to Lucky AI Assistant.
 */
object HelpAssistantEngine {
    fun answerQuestion(rawQuestion: String): String {
        val q = rawQuestion.trim().lowercase()
        return when {
            "address" in q || "privacy" in q ->
                "Labourers' bank details are not collected. Phone numbers require labourer consent, and customer full addresses are revealed only after the labourer accepts the work offer."
            "subscription" in q || "plan" in q || "billing" in q || "free" in q || "trial" in q ->
                "Labourer, Contractor, and Guest modes are all completely free and unlocked with no subscriptions, trials, or paywalls."
            "problem" in q || "post" in q ->
                "Guests can post household or repair problems in Guest Problems, and Labourers or Contractors can tap 'I can solve this' to take and solve them."
            else ->
                "Hello, I'm Lucky! How may I help you? Ask me about posting problems, work offers, attendance, or changing the app language."
        }
    }
}

@Composable
fun WithHelpAssistantOverlay(
    isSignedIn: Boolean,
    language: AppLanguage = AppLanguage.EN,
    userRole: UserRole = UserRole.LABOUR,
    workers: List<LabourProfile> = emptyList(),
    onAskLucky: suspend (String, String) -> Result<LuckyAiResponse> = { _, _ -> Result.failure(NotImplementedError()) },
    onConfirmAndSendOffer: (DraftOfferRequest) -> Unit = {},
    showFloatingBubble: Boolean = true,
    bottomBarPaddingDp: Int = 0,
    content: @Composable BoxScope.() -> Unit
) {
    WithLuckyAssistantOverlay(
        isSignedIn = isSignedIn,
        language = language,
        userRole = userRole,
        workers = workers,
        onAskLucky = onAskLucky,
        onConfirmAndSendOffer = onConfirmAndSendOffer,
        showFloatingBubble = showFloatingBubble,
        bottomBarPaddingDp = bottomBarPaddingDp,
        content = content
    )
}
