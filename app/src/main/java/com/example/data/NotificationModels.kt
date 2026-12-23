package com.example.data

import org.json.JSONObject

/**
 * Notification categories matching the 5 Notification Center tabs:
 * All, Payments, Role, Offers, System.
 */
enum class NotificationCategory(val label: String) {
    PAYMENTS("Payments"),
    ROLE("Role"),
    OFFERS("Offers"),
    SYSTEM("System");

    companion object {
        fun safeValueOf(raw: String?): NotificationCategory =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: SYSTEM
    }
}

enum class NotificationTab(val label: String, val category: NotificationCategory?) {
    ALL("All", null),
    PAYMENTS("Payments", NotificationCategory.PAYMENTS),
    ROLE("Role", NotificationCategory.ROLE),
    OFFERS("Offers", NotificationCategory.OFFERS),
    SYSTEM("System", NotificationCategory.SYSTEM)
}

enum class PaymentIssueKind(val label: String) {
    PENDING("Pending"),
    DELAYED("Delayed"),
    FAILED("Failed"),
    DISPUTED("Disputed")
}

enum class HomePriorityType {
    ROLE_CHANGE,
    LABOUR_PAYMENT_ISSUE
}

/**
 * Server-persisted or unified notification row (maps to `public.app_notifications`).
 */
data class AppNotificationItem(
    val id: String = "",
    val userId: String = "",
    val category: NotificationCategory = NotificationCategory.SYSTEM,
    val type: String = "SYSTEM_INFO",
    val title: String = "",
    val body: String = "",
    val actionLabel: String = "",
    val actionRoute: String = "",
    val showOnHome: Boolean = false,
    val isRead: Boolean = false,
    val isResolved: Boolean = false,
    val isDeleted: Boolean = false,
    val createdAtLabel: String = "",
    val createdAtEpochSec: Long = 0L,
    val sourceCollection: String = "app_notifications"
)

/**
 * Per-user notification preference toggles (maps to `public.notification_preferences`).
 */
data class NotificationPreferences(
    val paymentsEnabled: Boolean = true,
    val roleEnabled: Boolean = true,
    val offersEnabled: Boolean = true,
    val systemEnabled: Boolean = true
)

/**
 * Small priority card allowed on the distraction-free Home Page.
 * ONLY two types exist by design:
 *  1) ROLE_CHANGE
 *  2) LABOUR_PAYMENT_ISSUE (pending, delayed, failed, disputed)
 */
data class HomePriorityCard(
    val id: String,
    val type: HomePriorityType,
    val badgeLabel: String,
    val title: String,
    val message: String,
    val actionLabel: String,
    val actionRoute: String,
    val salaryRecordId: String? = null,
    val serverNotificationId: String? = null
)

/**
 * Pure, deterministic routing engine enforcing the strict Home vs Notifications rule:
 * - Critical messages (Role Change, Labour Payment Issues) appear on Home AND in Notifications.
 * - All other messages (Offers, Updates, Reminders, Receipts, System) appear in Notifications ONLY.
 * - Resolved or acknowledged cards disappear from Home immediately.
 */
object NotificationRouter {

    private val HOME_ALLOWED_ROLE_TYPES = setOf(
        "ROLE_CHANGE"
    )

    private val HOME_ALLOWED_PAYMENT_TYPES = setOf(
        "PAYMENT_ISSUE",
        "PAYMENT_PENDING",
        "PAYMENT_DELAYED",
        "PAYMENT_FAILED",
        "PAYMENT_DISPUTED"
    )

    /**
     * Strict gate deciding whether a notification may appear on the Home Page.
     * Offers, promos, general reminders, trial reminders, receipts, and system updates ALWAYS return false.
     */
    fun shouldShowOnHome(item: AppNotificationItem): Boolean {
        if (item.isDeleted || item.isResolved) return false
        if (!item.showOnHome) return false
        val normalizedType = item.type.trim().uppercase()
        return when (item.category) {
            NotificationCategory.ROLE -> normalizedType in HOME_ALLOWED_ROLE_TYPES
            NotificationCategory.PAYMENTS -> normalizedType in HOME_ALLOWED_PAYMENT_TYPES
            NotificationCategory.OFFERS, NotificationCategory.SYSTEM -> false
        }
    }

    /**
     * Builds the strict Home Priority Cards list (Role Change & Labour Payment Issues ONLY).
     * Resolved or acknowledged cards disappear automatically.
     */
    fun buildHomePriorityCards(
        account: UserAccount,
        salaryRecords: List<SalaryRecord>,
        serverNotifications: List<AppNotificationItem>,
        acknowledgedIds: Set<String>,
        nowMs: Long = System.currentTimeMillis()
    ): List<HomePriorityCard> {
        val cards = mutableListOf<HomePriorityCard>()

        // 1) Server-pushed critical Role Change & Labour Payment Issue notifications
        serverNotifications
            .filter { shouldShowOnHome(it) && it.id !in acknowledgedIds }
            .forEach { n ->
                val priorityType = if (n.category == NotificationCategory.ROLE) {
                    HomePriorityType.ROLE_CHANGE
                } else {
                    HomePriorityType.LABOUR_PAYMENT_ISSUE
                }
                cards += HomePriorityCard(
                    id = n.id,
                    type = priorityType,
                    badgeLabel = if (priorityType == HomePriorityType.ROLE_CHANGE) "Role Change" else "Payment Issue",
                    title = n.title.ifBlank {
                        if (priorityType == HomePriorityType.ROLE_CHANGE) "Role status updated" else "Labour payment issue"
                    },
                    message = n.body,
                    actionLabel = n.actionLabel.ifBlank {
                        if (priorityType == HomePriorityType.ROLE_CHANGE) "Review Role" else "Resolve Payment"
                    },
                    actionRoute = n.actionRoute.ifBlank { "open_calculator" },
                    serverNotificationId = n.id
                )
            }

        // 3) Labour Payment Issues derived from live SalaryRecords (Pending, Delayed, Disputed)
        salaryRecords.forEach { sal ->
            val issueKind = classifySalaryIssue(sal, nowMs) ?: return@forEach
            val cardId = "home_payment_${sal.id}"
            if (cardId in acknowledgedIds) return@forEach
            val amount = BharatConstants.formatInr(sal.netPayable)
            val title = when (issueKind) {
                PaymentIssueKind.DISPUTED -> "Disputed payment: $amount (${sal.labourName})"
                PaymentIssueKind.DELAYED -> "Delayed payment: $amount (${sal.labourName})"
                PaymentIssueKind.PENDING -> "Pending labour payment: $amount (${sal.labourName})"
                PaymentIssueKind.FAILED -> "Failed payment: $amount (${sal.labourName})"
            }
            val msg = when (issueKind) {
                PaymentIssueKind.DISPUTED ->
                    sal.disputeNote.ifBlank { "Worker disputed this payment for ${BharatConstants.formatMonthLabel(sal.yearMonth)}." }
                PaymentIssueKind.DELAYED ->
                    "Salary for ${BharatConstants.formatMonthLabel(sal.yearMonth)} at ${sal.siteName.ifBlank { "site" }} is overdue."
                PaymentIssueKind.PENDING ->
                    "Salary for ${BharatConstants.formatMonthLabel(sal.yearMonth)} is waiting to be settled."
                PaymentIssueKind.FAILED ->
                    "Payment attempt failed. Please review and retry."
            }
            cards += HomePriorityCard(
                id = cardId,
                type = HomePriorityType.LABOUR_PAYMENT_ISSUE,
                badgeLabel = "Payment • ${issueKind.label}",
                title = title,
                message = msg,
                actionLabel = if (account.effectiveRole == UserRole.CONTRACTOR) "Settle Payment" else "View Payment",
                actionRoute = "open_payment_issue",
                salaryRecordId = sal.id
            )
        }

        return cards
    }

    /**
     * Classifies whether a SalaryRecord represents an active labour payment issue (Pending, Delayed, or Disputed).
     * Confirmed PAID salaries return null (resolved).
     */
    fun classifySalaryIssue(sal: SalaryRecord, nowMs: Long = System.currentTimeMillis()): PaymentIssueKind? {
        if (sal.confirmationEnum == LabourConfirmation.DISPUTED) {
            return PaymentIssueKind.DISPUTED
        }
        if (sal.statusEnum == SalaryStatus.PENDING) {
            val createdMs = sal.createdAt?.toDate()?.time
            val isDelayed = createdMs != null && (nowMs - createdMs) > 7L * BharatConstants.DAY_MILLIS
            return if (isDelayed) PaymentIssueKind.DELAYED else PaymentIssueKind.PENDING
        }
        return null
    }

    /**
     * Filters notifications by the selected Notification Center tab and user preferences.
     */
    fun filterNotifications(
        items: List<AppNotificationItem>,
        tab: NotificationTab,
        prefs: NotificationPreferences
    ): List<AppNotificationItem> {
        return items.filter { item ->
            if (item.isDeleted) return@filter false
            val allowedByPref = when (item.category) {
                NotificationCategory.PAYMENTS -> prefs.paymentsEnabled
                NotificationCategory.ROLE -> prefs.roleEnabled
                NotificationCategory.OFFERS -> prefs.offersEnabled
                NotificationCategory.SYSTEM -> prefs.systemEnabled
            }
            if (!allowedByPref) return@filter false
            tab.category == null || item.category == tab.category
        }.sortedByDescending { it.createdAtEpochSec }
    }

    fun fromJson(obj: JSONObject): AppNotificationItem {
        val createdIso = obj.optString("created_at")
        val ts = AppTimestamp.parseIso(createdIso)
        return AppNotificationItem(
            id = obj.optString("id"),
            userId = obj.optString("user_id"),
            category = NotificationCategory.safeValueOf(obj.optString("category")),
            type = obj.optString("type").ifBlank { "SYSTEM_INFO" },
            title = obj.optString("title"),
            body = obj.optString("body"),
            actionLabel = obj.optString("action_label"),
            actionRoute = obj.optString("action_route"),
            showOnHome = obj.optBoolean("show_on_home", false),
            isRead = obj.optBoolean("is_read", false),
            isResolved = obj.optBoolean("is_resolved", false),
            isDeleted = obj.optBoolean("is_deleted", false),
            createdAtLabel = BharatConstants.formatTimestampDate(ts).ifBlank { "Recent" },
            createdAtEpochSec = ts?.seconds ?: 0L,
            sourceCollection = "app_notifications"
        )
    }

    fun preferencesFromJson(obj: JSONObject): NotificationPreferences =
        NotificationPreferences(
            paymentsEnabled = obj.optBoolean("payments_enabled", true),
            roleEnabled = obj.optBoolean("role_enabled", true),
            offersEnabled = obj.optBoolean("offers_enabled", true),
            systemEnabled = obj.optBoolean("system_enabled", true)
        )
}
