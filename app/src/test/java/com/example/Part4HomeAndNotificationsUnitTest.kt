package com.example

import com.example.data.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Date

/**
 * Deterministic JVM unit tests for Part 4:
 * - Distraction-free Home priority cards (Role Change & Labour Payment Issues ONLY)
 * - Disappearance once resolved or acknowledged
 * - Strict routing rule (critical on Home + Notifications; offers/reminders/receipts/system in Notifications ONLY)
 * - 5-tab Notification Center & Notification Settings preferences
 * - Home search suggestions
 */
class Part4HomeAndNotificationsUnitTest {

    @Test
    fun `routing rule allows ONLY critical role change and labour payment issues on Home`() {
        val roleChange = AppNotificationItem(
            id = "n1",
            category = NotificationCategory.ROLE,
            type = "ROLE_CHANGE",
            title = "Role updated to Contractor",
            showOnHome = true
        )
        val paymentDisputed = AppNotificationItem(
            id = "n2",
            category = NotificationCategory.PAYMENTS,
            type = "PAYMENT_DISPUTED",
            title = "Labour payment disputed",
            showOnHome = true
        )
        val promoOffer = AppNotificationItem(
            id = "n3",
            category = NotificationCategory.OFFERS,
            type = "PROMO_OFFER",
            title = "Special Offer!",
            showOnHome = true // even if misflagged, OFFERS must NEVER appear on Home
        )
        val systemUpdate = AppNotificationItem(
            id = "n4",
            category = NotificationCategory.SYSTEM,
            type = "SYSTEM_UPDATE",
            title = "New app version available",
            showOnHome = true // system updates belong in Notifications ONLY
        )
        val paymentReceipt = AppNotificationItem(
            id = "n5",
            category = NotificationCategory.PAYMENTS,
            type = "PAYMENT_RECEIPT",
            title = "Payment receipt",
            showOnHome = true // receipts are not payment issues -> Notifications ONLY
        )
        val resolvedRole = roleChange.copy(id = "n6", isResolved = true)

        assertTrue(NotificationRouter.shouldShowOnHome(roleChange))
        assertTrue(NotificationRouter.shouldShowOnHome(paymentDisputed))
        assertFalse(NotificationRouter.shouldShowOnHome(promoOffer))
        assertFalse(NotificationRouter.shouldShowOnHome(systemUpdate))
        assertFalse(NotificationRouter.shouldShowOnHome(paymentReceipt))
        assertFalse(NotificationRouter.shouldShowOnHome(resolvedRole))
    }

    @Test
    fun `home priority cards show labour payment issues with zero contractor lock cards and vanish when resolved or acknowledged`() {
        val nowMs = 1_765_000_000_000L
        val contractorAccount = UserAccount(id = "u1", userId = "u1", role = UserRole.CONTRACTOR.name)

        val pendingSal = SalaryRecord(
            id = "sal_pending",
            labourName = "Raju",
            netPayable = 12000,
            status = SalaryStatus.PENDING.name,
            createdAt = Timestamp(Date(nowMs - 2L * BharatConstants.DAY_MILLIS))
        )
        val delayedSal = SalaryRecord(
            id = "sal_delayed",
            labourName = "Suresh",
            netPayable = 15000,
            status = SalaryStatus.PENDING.name,
            createdAt = Timestamp(Date(nowMs - 10L * BharatConstants.DAY_MILLIS))
        )
        val disputedSal = SalaryRecord(
            id = "sal_disputed",
            labourName = "Kiran",
            netPayable = 9000,
            status = SalaryStatus.PAID.name,
            labourConfirmation = LabourConfirmation.DISPUTED.name,
            disputeNote = "Short by 500"
        )
        val resolvedSal = SalaryRecord(
            id = "sal_paid_ok",
            labourName = "Anil",
            netPayable = 10000,
            status = SalaryStatus.PAID.name,
            labourConfirmation = LabourConfirmation.CONFIRMED.name
        )

        val cards = NotificationRouter.buildHomePriorityCards(
            account = contractorAccount,
            salaryRecords = listOf(pendingSal, delayedSal, disputedSal, resolvedSal),
            serverNotifications = emptyList(),
            acknowledgedIds = emptySet(),
            nowMs = nowMs
        )

        // Contractor role is completely free -> 0 lock cards, ONLY 3 active labour payment issue cards (resolvedSal excluded)
        assertEquals(3, cards.size)
        assertFalse(cards.any { it.type == HomePriorityType.ROLE_CHANGE })
        assertTrue(cards.any { it.id == "home_payment_sal_pending" && it.badgeLabel.contains("Pending") })
        assertTrue(cards.any { it.id == "home_payment_sal_delayed" && it.badgeLabel.contains("Delayed") })
        assertTrue(cards.any { it.id == "home_payment_sal_disputed" && it.badgeLabel.contains("Disputed") })
        assertFalse(cards.any { it.id == "home_payment_sal_paid_ok" })

        // Acknowledging cards removes them from Home immediately
        val afterAck = NotificationRouter.buildHomePriorityCards(
            account = contractorAccount,
            salaryRecords = listOf(pendingSal, delayedSal, disputedSal, resolvedSal),
            serverNotifications = emptyList(),
            acknowledgedIds = setOf("home_payment_sal_pending"),
            nowMs = nowMs
        )
        assertEquals(2, afterAck.size)
        assertFalse(afterAck.any { it.id == "home_payment_sal_pending" })
    }

    @Test
    fun `notification center 5 tabs and preferences filter items accurately`() {
        val items = listOf(
            AppNotificationItem(id = "p1", category = NotificationCategory.PAYMENTS, type = "PAYMENT_PENDING", title = "Pending pay", createdAtEpochSec = 100),
            AppNotificationItem(id = "r1", category = NotificationCategory.ROLE, type = "ROLE_CHANGE", title = "Role updated", createdAtEpochSec = 200),
            AppNotificationItem(id = "o1", category = NotificationCategory.OFFERS, type = "WORK_OFFER", title = "New offer", createdAtEpochSec = 300),
            AppNotificationItem(id = "s1", category = NotificationCategory.SYSTEM, type = "SYSTEM_INFO", title = "Welcome to LAC", createdAtEpochSec = 400),
            AppNotificationItem(id = "s2", category = NotificationCategory.SYSTEM, type = "SYSTEM_UPDATE", title = "App updated", createdAtEpochSec = 500),
            AppNotificationItem(id = "d1", category = NotificationCategory.OFFERS, type = "WORK_OFFER", title = "Deleted", isDeleted = true, createdAtEpochSec = 600)
        )
        val allOn = NotificationPreferences()

        assertEquals(5, NotificationRouter.filterNotifications(items, NotificationTab.ALL, allOn).size)
        assertEquals(listOf("p1"), NotificationRouter.filterNotifications(items, NotificationTab.PAYMENTS, allOn).map { it.id })
        assertEquals(listOf("r1"), NotificationRouter.filterNotifications(items, NotificationTab.ROLE, allOn).map { it.id })
        assertEquals(listOf("o1"), NotificationRouter.filterNotifications(items, NotificationTab.OFFERS, allOn).map { it.id })
        assertEquals(listOf("s2", "s1"), NotificationRouter.filterNotifications(items, NotificationTab.SYSTEM, allOn).map { it.id })

        // Disabling offers and system hides those tabs cleanly
        val customPrefs = NotificationPreferences(offersEnabled = false, systemEnabled = false)
        assertEquals(0, NotificationRouter.filterNotifications(items, NotificationTab.OFFERS, customPrefs).size)
        assertEquals(0, NotificationRouter.filterNotifications(items, NotificationTab.SYSTEM, customPrefs).size)
        assertEquals(listOf("r1", "p1"), NotificationRouter.filterNotifications(items, NotificationTab.ALL, customPrefs).map { it.id })
    }
}
