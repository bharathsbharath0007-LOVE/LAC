package com.example

import com.example.data.AiHelpRepository
import com.example.data.LuckyErrorKind
import com.example.util.AppLogger
import com.example.util.LuckyVoicePolicy
import com.example.util.SyncConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditUpgradesTest {

    @Test
    fun `extractCompletedSentences splits streaming buffer sentence by sentence`() {
        val (done1, tail1) = LuckyVoicePolicy.extractCompletedSentences("Hello! I can help you")
        assertEquals(listOf("Hello!"), done1)
        assertEquals(" I can help you", tail1)

        val (done2, tail2) = LuckyVoicePolicy.extractCompletedSentences(
            "First sentence. Second sentence? Third ongoing"
        )
        assertEquals(listOf("First sentence.", "Second sentence?"), done2)
        assertEquals(" Third ongoing", tail2)

        val (done3, tail3) = LuckyVoicePolicy.extractCompletedSentences("No punctuation yet")
        assertTrue(done3.isEmpty())
        assertEquals("No punctuation yet", tail3)
    }

    @Test
    fun `AppLogger does not mask NOT_FOUND as fake slow connection`() {
        val msg = AppLogger.sanitizeUserMessage("NOT_FOUND: endpoint missing")
        assertFalse(msg.contains("Connection is taking longer than usual", ignoreCase = true))
        assertTrue(msg.contains("unavailable", ignoreCase = true))
    }

    @Test
    fun `SyncConnectionState tracks online cache and pending writes cleanly`() {
        val offlineCached = SyncConnectionState(
            isOnline = false,
            isFromCache = true,
            hasPendingWrites = true
        )
        assertFalse(offlineCached.isOnline)
        assertTrue(offlineCached.isFromCache)
        assertTrue(offlineCached.hasPendingWrites)
    }

    @Test
    fun `AiHelpRepository classifies offline and timeout errors accurately`() {
        val offline = AiHelpRepository.classifyLuckyError(java.net.UnknownHostException("no host"))
        assertEquals(LuckyErrorKind.OFFLINE, offline.kind)
        val timeout = AiHelpRepository.classifyLuckyError(java.net.SocketTimeoutException("timed out"))
        assertEquals(LuckyErrorKind.TIMEOUT, timeout.kind)
    }

    @Test
    fun `AppLogger describeException logs real class and message details`() {
        val root = IllegalStateException("Backend function missing in asia-south1")
        val wrapped = RuntimeException("Callable failed", root)
        val desc = AppLogger.describeException(wrapped)
        assertTrue(desc.contains("RuntimeException"))
        assertTrue(desc.contains("IllegalStateException"))
        assertTrue(desc.contains("Backend function missing in asia-south1"))
    }

    @Test
    fun `payments are never queued offline and show clear no-internet error`() {
        val paymentActionsInQueue = com.example.util.QueuedActionType.entries.filter {
            it.name.contains("PAY", ignoreCase = true) ||
                it.name.contains("CHECKOUT", ignoreCase = true) ||
                it.name.contains("SUBSCRIPTION", ignoreCase = true)
        }
        assertTrue("Payments must never be queued offline", paymentActionsInQueue.isEmpty())

        val offlinePaymentErr = com.example.util.AppDomainException(
            com.example.util.AppErrorCode.PAYMENT_NO_INTERNET,
            "NO_INTERNET_FOR_PAYMENT"
        )
        assertEquals(
            com.example.util.AppErrorCode.PAYMENT_NO_INTERNET,
            com.example.util.ResilientActionExecutor.classifyError(offlinePaymentErr)
        )
        val enMsg = com.example.ui.i18n.LocalizedErrorMapper.messageFor(
            com.example.util.AppErrorCode.PAYMENT_NO_INTERNET,
            com.example.ui.i18n.AppLanguage.EN
        )
        assertTrue(enMsg.contains("No internet", ignoreCase = true))
        assertFalse(enMsg.contains("saved", ignoreCase = true))
        assertFalse(enMsg.contains("sync", ignoreCase = true))
    }
}
