package com.example

import com.example.data.AppNotificationItem
import com.example.data.HomePriorityType
import com.example.data.NotificationCategory
import com.example.data.NotificationPreferences
import com.example.data.NotificationRouter
import com.example.data.NotificationTab
import com.example.data.UserAccount
import com.example.data.UserRole
import com.example.firebase.FirebaseNotificationsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests verifying strict Home vs Notifications routing, priority card auto-resolution,
 * and 5-tab notification filtering for Firebase-backed notifications.
 */
class FirebaseNotificationsUnitTest {

    private val contractorAccount = UserAccount(
        id = "uid_test_1",
        displayName = "Ramesh Kumar",
        role = UserRole.CONTRACTOR.name
    )

    @Test
    fun shouldShowOnHome_allowsCriticalRoleAndPaymentIssuesOnly() {
        val roleChange = AppNotificationItem(
            id = "n1",
            category = NotificationCategory.ROLE,
            type = "ROLE_CHANGE",
            title = "Role changed to Contractor",
            showOnHome = true,
            isResolved = false,
            sourceCollection = FirebaseNotificationsRepository.FIRESTORE_NOTIF_SOURCE
        )
        val paymentIssue = AppNotificationItem(
            id = "n2",
            category = NotificationCategory.PAYMENTS,
            type = "PAYMENT_ISSUE",
            title = "Labour payment pending",
            showOnHome = true,
            isResolved = false,
            sourceCollection = FirebaseNotificationsRepository.FIRESTORE_NOTIF_SOURCE
        )

        assertTrue(NotificationRouter.shouldShowOnHome(roleChange))
        assertTrue(NotificationRouter.shouldShowOnHome(paymentIssue))
    }

    @Test
    fun shouldShowOnHome_blocksOffersSystemAndGeneralRemindersEvenIfFlagged() {
        val offerItem = AppNotificationItem(
            id = "n_offer",
            category = NotificationCategory.OFFERS,
            type = "OFFER",
            title = "Special seasonal offer",
            showOnHome = true,
            isResolved = false,
            sourceCollection = FirebaseNotificationsRepository.FIRESTORE_NOTIF_SOURCE
        )
        val systemInfo = AppNotificationItem(
            id = "n_system",
            category = NotificationCategory.SYSTEM,
            type = "SYSTEM_UPDATE",
            title = "App update available",
            showOnHome = true,
            isResolved = false,
            sourceCollection = FirebaseNotificationsRepository.FIRESTORE_NOTIF_SOURCE
        )
        val receipt = AppNotificationItem(
            id = "n_receipt",
            category = NotificationCategory.PAYMENTS,
            type = "PAYMENT_RECEIPT",
            title = "Salary payment receipt",
            showOnHome = true,
            isResolved = false,
            sourceCollection = FirebaseNotificationsRepository.FIRESTORE_NOTIF_SOURCE
        )

        assertFalse(NotificationRouter.shouldShowOnHome(offerItem))
        assertFalse(NotificationRouter.shouldShowOnHome(systemInfo))
        assertFalse(NotificationRouter.shouldShowOnHome(receipt))
    }

    @Test
    fun homePriorityCards_disappearWhenResolvedOrAcknowledged() {
        val paymentAlert = AppNotificationItem(
            id = "fs_pay_1",
            category = NotificationCategory.PAYMENTS,
            type = "PAYMENT_ISSUE",
            title = "Delayed payment: ₹2,500",
            body = "Please settle labour wages.",
            showOnHome = true,
            isResolved = false,
            sourceCollection = FirebaseNotificationsRepository.FIRESTORE_NOTIF_SOURCE
        )

        val activeCards = NotificationRouter.buildHomePriorityCards(
            account = contractorAccount,
            salaryRecords = emptyList(),
            serverNotifications = listOf(paymentAlert),
            acknowledgedIds = emptySet()
        )
        assertEquals(1, activeCards.size)
        assertEquals(HomePriorityType.LABOUR_PAYMENT_ISSUE, activeCards.first().type)
        assertEquals("fs_pay_1", activeCards.first().serverNotificationId)

        // Acknowledged -> disappears immediately
        val afterAck = NotificationRouter.buildHomePriorityCards(
            account = contractorAccount,
            salaryRecords = emptyList(),
            serverNotifications = listOf(paymentAlert),
            acknowledgedIds = setOf("fs_pay_1")
        )
        assertTrue(afterAck.isEmpty())

        // Resolved on server -> disappears automatically
        val afterResolved = NotificationRouter.buildHomePriorityCards(
            account = contractorAccount,
            salaryRecords = emptyList(),
            serverNotifications = listOf(paymentAlert.copy(isResolved = true)),
            acknowledgedIds = emptySet()
        )
        assertTrue(afterResolved.isEmpty())
    }

    @Test
    fun filterNotifications_respectsAllFiveTabsAndUserSettings() {
        val items = listOf(
            AppNotificationItem(id = "1", category = NotificationCategory.PAYMENTS, type = "PAYMENT_ISSUE", createdAtEpochSec = 400),
            AppNotificationItem(id = "2", category = NotificationCategory.ROLE, type = "ROLE_CHANGE", createdAtEpochSec = 300),
            AppNotificationItem(id = "3", category = NotificationCategory.OFFERS, type = "OFFER", createdAtEpochSec = 200),
            AppNotificationItem(id = "4", category = NotificationCategory.SYSTEM, type = "SYSTEM_INFO", createdAtEpochSec = 100)
        )

        val allEnabled = NotificationPreferences()
        assertEquals(4, NotificationRouter.filterNotifications(items, NotificationTab.ALL, allEnabled).size)
        assertEquals(listOf("1"), NotificationRouter.filterNotifications(items, NotificationTab.PAYMENTS, allEnabled).map { it.id })
        assertEquals(listOf("2"), NotificationRouter.filterNotifications(items, NotificationTab.ROLE, allEnabled).map { it.id })
        assertEquals(listOf("3"), NotificationRouter.filterNotifications(items, NotificationTab.OFFERS, allEnabled).map { it.id })
        assertEquals(listOf("4"), NotificationRouter.filterNotifications(items, NotificationTab.SYSTEM, allEnabled).map { it.id })

        // Turning off Offers hides offers from both All and Offers tabs
        val noOffers = NotificationPreferences(offersEnabled = false)
        assertEquals(3, NotificationRouter.filterNotifications(items, NotificationTab.ALL, noOffers).size)
        assertTrue(NotificationRouter.filterNotifications(items, NotificationTab.OFFERS, noOffers).isEmpty())
    }
}
