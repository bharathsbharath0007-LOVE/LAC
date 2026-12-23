package com.example.firebase

import android.content.Context
import com.example.data.AppNotificationItem
import com.example.data.AppTimestamp
import com.example.data.BharatConstants
import com.example.data.NotificationCategory
import com.example.data.OperationType
import com.example.data.handleFirestoreError
import com.example.data.unwrapFirestoreException
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

data class SearchHistoryRecord(
    val id: String = "",
    val query: String = "",
    val category: String = "",
    val updatedAtMs: Long = 0L
)

data class LuckyChatRecord(
    val id: String = "",
    val sender: String = "user",
    val text: String = "",
    val languageCode: String = "en",
    val createdAtMs: Long = 0L
)

/**
 * Real-time, low-read Firestore repository for:
 * - `users/{uid}/notifications` (paginated live listener + critical Home cards listener + client-safe isRead/delete)
 * - `users/{uid}/search_history` (recent searches for Home search bar)
 * - `users/{uid}/lucky_chat` (persisted Lucky assistant conversation history)
 *
 * Strictly obeys zero-trust security rules:
 * - Always uses `R.string.firestore_database_id` via `MitrFirebase.firestore(context)`
 * - Never writes `showOnHome` or `resolved` from the client (uses Cloud Function `acknowledgeHomeNotification`)
 */
class FirebaseNotificationsRepository(
    private val db: FirebaseFirestore
) {
    constructor(context: Context) : this(MitrFirebase.firestore(context))

    /**
     * Real-time paginated notifications stream for Notifications Center & live unread badge.
     */
    fun observeNotifications(uid: String, pageSize: Long = 50L): Flow<List<AppNotificationItem>> {
        require(uid.isNotBlank()) { "uid must not be blank" }
        val path = "users/$uid/notifications"
        return db.collection("users").document(uid)
            .collection("notifications")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(pageSize)
            .snapshots()
            .map { snap -> snap.documents.map { mapNotificationDoc(uid, it) } }
            .catch { error ->
                val fsErr = unwrapFirestoreException(error)
                if (fsErr == null && error is CancellationException) throw error
                if (MitrFirebase.auth().currentUser?.uid == uid) {
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                }
                emit(emptyList())
            }
    }

    /**
     * Real-time Home critical alerts stream using the automatic single-field `createdAt` index
     * (zero manual composite index deployment required).
     * Filters client-side to return ONLY unresolved critical role-change and labour payment issues.
     */
    fun observeHomeCriticalNotifications(uid: String, limit: Long = 10L): Flow<List<AppNotificationItem>> {
        require(uid.isNotBlank()) { "uid must not be blank" }
        val path = "users/$uid/notifications"
        val fetchSize = maxOf(limit * 5L, 50L)
        return db.collection("users").document(uid)
            .collection("notifications")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(fetchSize)
            .snapshots()
            .map { snap ->
                snap.documents
                    .map { mapNotificationDoc(uid, it) }
                    .filter { it.showOnHome && !it.isResolved }
                    .take(limit.toInt())
            }
            .catch { error ->
                val fsErr = unwrapFirestoreException(error)
                if (fsErr == null && error is CancellationException) throw error
                if (MitrFirebase.auth().currentUser?.uid == uid) {
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                }
                emit(emptyList())
            }
    }

    suspend fun markNotificationRead(uid: String, notificationId: String): Result<Unit> {
        if (uid.isBlank() || notificationId.isBlank()) return Result.success(Unit)
        val docRef = db.collection("users").document(uid).collection("notifications").document(notificationId)
        return try {
            docRef.update(
                mapOf(
                    "isRead" to true,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun markAllRead(uid: String, notificationIds: List<String>): Result<Unit> {
        if (uid.isBlank() || notificationIds.isEmpty()) return Result.success(Unit)
        return try {
            val col = db.collection("users").document(uid).collection("notifications")
            notificationIds.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { id ->
                    batch.update(
                        col.document(id),
                        mapOf("isRead" to true, "updatedAt" to FieldValue.serverTimestamp())
                    )
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid/notifications")
            Result.failure(e)
        }
    }

    suspend fun deleteNotification(uid: String, notificationId: String): Result<Unit> {
        if (uid.isBlank() || notificationId.isBlank()) return Result.success(Unit)
        val docRef = db.collection("users").document(uid).collection("notifications").document(notificationId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun clearAllNotifications(uid: String): Result<Unit> {
        if (uid.isBlank()) return Result.success(Unit)
        val col = db.collection("users").document(uid).collection("notifications")
        return try {
            val snap = col.limit(400).get().await()
            if (!snap.isEmpty) {
                val batch = db.batch()
                snap.documents.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, col.path)
            Result.failure(e)
        }
    }

    /**
     * Resolves an informational Home card safely on the server via `acknowledgeHomeNotification` Cloud Function.
     */
    suspend fun acknowledgeHomeCard(notificationId: String): Result<Unit> {
        if (notificationId.isBlank()) return Result.success(Unit)
        return try {
            MitrFirebase.functions()
                .getHttpsCallable("acknowledgeHomeNotification")
                .call(mapOf("notificationId" to notificationId))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "acknowledgeHomeNotification/$notificationId")
            Result.failure(e)
        }
    }

    // =========================================================================
    // Search History (`users/{uid}/search_history`)
    // =========================================================================

    fun observeRecentSearches(uid: String, limit: Long = 10L): Flow<List<SearchHistoryRecord>> {
        require(uid.isNotBlank()) { "uid must not be blank" }
        val path = "users/$uid/search_history"
        return db.collection("users").document(uid)
            .collection("search_history")
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .limit(limit)
            .snapshots()
            .map { snap ->
                snap.documents.map { doc ->
                    SearchHistoryRecord(
                        id = doc.id,
                        query = doc.getString("query").orEmpty(),
                        category = doc.getString("category").orEmpty(),
                        updatedAtMs = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            ?.toDate()?.time ?: 0L
                    )
                }
            }
            .catch { error ->
                val fsErr = unwrapFirestoreException(error)
                if (fsErr == null && error is CancellationException) throw error
                if (MitrFirebase.auth().currentUser?.uid == uid) {
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                }
                emit(emptyList())
            }
    }

    suspend fun saveSearchQuery(uid: String, query: String, category: String = "general"): Result<Unit> {
        val clean = query.trim().take(160)
        if (uid.isBlank() || clean.isBlank()) return Result.success(Unit)
        val docId = clean.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(64).ifBlank { "q" }
        val docRef = db.collection("users").document(uid).collection("search_history").document(docId)
        return try {
            docRef.set(
                mapOf(
                    "query" to clean,
                    "category" to category.take(60),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    // =========================================================================
    // Lucky Chat History (`users/{uid}/lucky_chat`)
    // =========================================================================

    fun observeLuckyChat(uid: String, limit: Long = 40L): Flow<List<LuckyChatRecord>> {
        require(uid.isNotBlank()) { "uid must not be blank" }
        val path = "users/$uid/lucky_chat"
        return db.collection("users").document(uid)
            .collection("lucky_chat")
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .limitToLast(limit)
            .snapshots()
            .map { snap ->
                snap.documents.map { doc ->
                    LuckyChatRecord(
                        id = doc.id,
                        sender = doc.getString("sender") ?: "user",
                        text = doc.getString("text").orEmpty(),
                        languageCode = doc.getString("languageCode") ?: "en",
                        createdAtMs = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            ?.toDate()?.time ?: 0L
                    )
                }
            }
            .catch { error ->
                val fsErr = unwrapFirestoreException(error)
                if (fsErr == null && error is CancellationException) throw error
                if (MitrFirebase.auth().currentUser?.uid == uid) {
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                }
                emit(emptyList())
            }
    }

    suspend fun appendLuckyMessage(
        uid: String,
        sender: String,
        text: String,
        languageCode: String
    ): Result<Unit> {
        val cleanText = text.trim().take(4000)
        if (uid.isBlank() || cleanText.isBlank()) return Result.success(Unit)
        val validSender = if (sender == "assistant") "assistant" else "user"
        val validLang = languageCode.takeIf { it in setOf("en", "hi", "ta", "te", "ml", "kn") } ?: "en"
        val col = db.collection("users").document(uid).collection("lucky_chat")
        return try {
            col.document().set(
                mapOf(
                    "sender" to validSender,
                    "text" to cleanText,
                    "languageCode" to validLang,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, col.path)
            Result.failure(e)
        }
    }

    companion object {
        const val FIRESTORE_NOTIF_SOURCE = "firestore_notifications"

        fun mapNotificationDoc(uid: String, doc: DocumentSnapshot): AppNotificationItem {
            val rawType = doc.getString("type").orEmpty().lowercase()
            val priority = doc.getString("priority").orEmpty().lowercase()
            val category = when (rawType) {
                "payment", "payments" -> NotificationCategory.PAYMENTS
                "role" -> NotificationCategory.ROLE
                "offer", "offers" -> NotificationCategory.OFFERS
                else -> NotificationCategory.SYSTEM
            }
            val normalizedType = when {
                category == NotificationCategory.ROLE && priority == "critical" -> "CONTRACTOR_LOCKED"
                category == NotificationCategory.PAYMENTS && priority == "critical" -> "PAYMENT_ISSUE"
                category == NotificationCategory.ROLE -> "ROLE_INFO"
                category == NotificationCategory.PAYMENTS -> "PAYMENT_RECEIPT"
                category == NotificationCategory.OFFERS -> "OFFER"
                else -> "SYSTEM_INFO"
            }
            val createdTs = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            val appTs = createdTs?.let { AppTimestamp(it.seconds, it.nanoseconds) }
            return AppNotificationItem(
                id = doc.id,
                userId = uid,
                category = category,
                type = normalizedType,
                title = doc.getString("title").orEmpty(),
                body = doc.getString("body").orEmpty(),
                actionLabel = doc.getString("actionLabel").orEmpty(),
                actionRoute = doc.getString("actionRoute").orEmpty(),
                showOnHome = doc.getBoolean("showOnHome") ?: false,
                isRead = doc.getBoolean("isRead") ?: false,
                isResolved = doc.getBoolean("resolved") ?: false,
                isDeleted = false,
                createdAtLabel = BharatConstants.formatTimestampDate(appTs).ifBlank { "Just now" },
                createdAtEpochSec = createdTs?.seconds ?: 0L,
                sourceCollection = FIRESTORE_NOTIF_SOURCE
            )
        }
    }
}
