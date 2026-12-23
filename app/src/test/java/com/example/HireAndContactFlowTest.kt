package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.BharatConstants
import com.example.data.HireStatus
import com.example.data.LabourProfile
import com.example.data.FindLabourFilterState
import com.example.data.ManagedLabourProfile
import com.example.data.OccupationCatalog
import com.example.data.SkillLevel
import com.example.ui.i18n.AppLanguage
import com.example.util.AppErrorCode
import com.example.util.LuckyPreferences
import com.example.util.OfflineActionQueue
import com.example.util.QueuedActionType
import com.example.util.QueuedOfflineAction
import com.example.util.ResilientActionExecutor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HireAndContactFlowTest {

    @Test
    fun `ResilientActionExecutor retries transient failures with backoff and succeeds`() = runTest {
        var attempts = 0
        val result = ResilientActionExecutor.execute(
            actionName = "testHire",
            maxNetworkRetries = 3,
            baseDelayMs = 1L,
            delayFn = {}
        ) {
            attempts++
            if (attempts < 3) {
                throw IOException("Simulated temporary network blip")
            }
            "hire_ok"
        }
        assertEquals("hire_ok", result)
        assertEquals(3, attempts)
    }

    @Test
    fun `HireStatus normalizes legacy DECLINED and CONFIRMED cleanly`() {
        assertEquals(HireStatus.REJECTED, HireStatus.safeValueOf("REJECTED"))
        assertEquals(HireStatus.REJECTED, HireStatus.safeValueOf("DECLINED"))
        assertTrue(HireStatus.REJECTED.isRejected)
        assertTrue(HireStatus.DECLINED.isRejected)
        assertEquals(HireStatus.ACCEPTED, HireStatus.safeValueOf("CONFIRMED"))
        assertEquals(HireStatus.ACCEPTED, HireStatus.safeValueOf("ACCEPTED"))
        assertEquals(HireStatus.PENDING, HireStatus.safeValueOf("PENDING"))
    }

    @Test
    fun `OfflineActionQueue deduplicates double-taps by idempotency key and flushes cleanly`() = runTest {
        val queue = OfflineActionQueue(OfflineActionQueue.InMemoryQueueStorage())
        queue.clear()

        val key = ResilientActionExecutor.hireIdempotencyKey("c1", "w1", "2026-12-22", "Plastering")
        val action = QueuedOfflineAction(
            idempotencyKey = key,
            type = QueuedActionType.SEND_HIRE_REQUEST,
            payloadJson = """{"workerId":"w1","jobTitle":"Plastering"}"""
        )
        val added1 = queue.enqueue(action)
        val added2 = queue.enqueue(action)

        assertTrue("First enqueue should succeed", added1)
        assertFalse("Duplicate idempotency key must be deduplicated", added2)
        assertEquals(1, queue.pendingCount.value)

        val executed = mutableListOf<String>()
        val succeededCount = queue.flush { queued ->
            executed += queued.idempotencyKey
            Result.success(Unit)
        }
        assertEquals(1, succeededCount)
        assertEquals(listOf(key), executed)
        assertEquals(0, queue.pendingCount.value)
    }

    @Test
    fun `OfflineActionQueue deduplicates queued hire chat messages and flushes on reconnect`() = runTest {
        val queue = OfflineActionQueue(OfflineActionQueue.InMemoryQueueStorage())
        queue.clear()

        val msgAction = QueuedOfflineAction(
            idempotencyKey = "cmsg_h1_u1_1001",
            type = QueuedActionType.SEND_HIRE_MESSAGE,
            payloadJson = """{"hireId":"h1","recipientUid":"l1","text":"See you on site at 8 AM"}"""
        )
        assertTrue(queue.enqueue(msgAction))
        assertFalse("Duplicate message idempotency key must be ignored", queue.enqueue(msgAction))
        assertEquals(1, queue.pendingCount.value)

        val delivered = mutableListOf<String>()
        val flushed = queue.flush { queued ->
            assertEquals(QueuedActionType.SEND_HIRE_MESSAGE, queued.type)
            delivered += queued.idempotencyKey
            Result.success(Unit)
        }
        assertEquals(1, flushed)
        assertEquals(listOf("cmsg_h1_u1_1001"), delivered)
        assertEquals(0, queue.pendingCount.value)
    }

    @Test
    fun `OccupationCatalog supports multi-language type-ahead search and alias resolution`() {
        assertNotNull(OccupationCatalog.findByName("Painter"))
        assertNotNull(OccupationCatalog.findByName("Tile Fitter"))
        assertNotNull(OccupationCatalog.findByName("Steel Fixer"))

        val enMatches = OccupationCatalog.search("shuttering", AppLanguage.EN)
        assertTrue(enMatches.isNotEmpty())

        val hiMatches = OccupationCatalog.search("इलेक्ट्रीशियन", AppLanguage.HI)
        assertTrue(hiMatches.any { it.canonicalName.contains("Electrician", ignoreCase = true) })

        val taMatches = OccupationCatalog.search("மேசன்", AppLanguage.TA)
        assertTrue(taMatches.any { it.canonicalName.contains("Mason", ignoreCase = true) })

        val knMatches = OccupationCatalog.search("ಪ್ಲಂಬರ್", AppLanguage.KN)
        assertTrue(knMatches.any { it.canonicalName.contains("Plumber", ignoreCase = true) })
    }

    @Test
    fun `searchAndFilterLabourProfiles filters by multi-select occupations and skill level`() {
        val workers = listOf(
            LabourProfile(
                id = "w1",
                fullName = "Ramesh",
                occupation = "Mason",
                occupations = listOf("Mason", "Plasterer"),
                skillLevel = SkillLevel.SKILLED.storageValue,
                expectedDailyWage = 850,
                village = "Indiranagar"
            ),
            LabourProfile(
                id = "w2",
                fullName = "Suresh",
                occupation = "Helper / Mazdoor",
                occupations = listOf("Helper / Mazdoor", "Site Cleaner"),
                skillLevel = SkillLevel.UNSKILLED.storageValue,
                expectedDailyWage = 500,
                village = "Whitefield"
            ),
            LabourProfile(
                id = "w3",
                fullName = "Mahesh",
                occupation = "Electrician",
                occupations = listOf("Electrician"),
                skillLevel = SkillLevel.SKILLED.storageValue,
                expectedDailyWage = 900,
                village = "Yelahanka"
            )
        )

        val skilledOnly = BharatConstants.searchAndFilterLabourProfiles(
            workers = workers,
            filters = FindLabourFilterState(skillLevel = SkillLevel.SKILLED.storageValue)
        )
        assertEquals(listOf("w1", "w3"), skilledOnly.workers.map { it.id })

        val unskilledOnly = BharatConstants.searchAndFilterLabourProfiles(
            workers = workers,
            filters = FindLabourFilterState(skillLevel = SkillLevel.UNSKILLED.storageValue)
        )
        assertEquals(listOf("w2"), unskilledOnly.workers.map { it.id })

        val multiOcc = BharatConstants.searchAndFilterLabourProfiles(
            workers = workers,
            filters = FindLabourFilterState(occupations = setOf("Plasterer", "Electrician"))
        )
        assertEquals(listOf("w1", "w3"), multiOcc.workers.map { it.id })
    }

    @Test
    fun `ManagedLabourProfile maps availability, consent, busy status, and contact cache persists`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = LuckyPreferences(context)
        prefs.saveRevealedContact(viewerUid = "contractor_a", labourId = "mp_42", phone = "9876543210")
        val cached = prefs.getCachedRevealedContacts("contractor_a")["mp_42"]
        assertEquals("9876543210", cached)

        val managed = ManagedLabourProfile(
            id = "mp_42",
            name = "Karthik",
            age = 31,
            occupation = "Tile Fixer",
            occupations = listOf("Tile Fixer", "Marble / Granite Fitter"),
            skillLevel = SkillLevel.SKILLED.storageValue,
            createdBy = "contractor_a",
            creatorName = "Vikram",
            availableForOtherContractors = true,
            contactPublicConsent = true,
            isBusy = true,
            hiredByContractorId = "contractor_b",
            dailyWage = 950,
            location = "Bengaluru"
        )
        val dir = managed.toDirectoryLabourProfile()
        assertTrue(dir.isManagedProfile)
        assertEquals("contractor_a", dir.managedCreatorUid)
        assertTrue(dir.contactPublicConsent)
        assertTrue(dir.isBusy)
        assertEquals(SkillLevel.SKILLED.storageValue, dir.skillLevel)
        assertEquals(listOf("Tile Fixer", "Marble / Granite Fitter"), dir.effectiveOccupations)
        assertEquals(AppErrorCode.WORKER_ALREADY_BUSY, ResilientActionExecutor.classifyError(IllegalStateException("WORKER_ALREADY_BUSY")))
    }
}
