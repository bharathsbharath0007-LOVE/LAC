package com.example.firebase

import android.content.Context
import com.example.data.OperationType
import com.example.data.handleFirestoreError
import com.example.util.AppThemeMode
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class FirebaseUserProfileSnapshot(
    val uid: String = "",
    val displayName: String = "",
    val email: String = "",
    val mobileNumber: String = "",
    val role: String = "LABOUR",
    val themePreference: String = "LIGHT",
    val languageCode: String = "en",
    val profileCompleted: Boolean = false,
    val paymentsNotifEnabled: Boolean = true,
    val roleNotifEnabled: Boolean = true,
    val offersNotifEnabled: Boolean = true,
    val systemNotifEnabled: Boolean = true
)

/**
 * Firestore repository for `users/{uid}`:
 * - Targets configured Firestore database (`R.string.firestore_database_id`)
 * - Client writes validated profile fields (name, themePreference, languageCode, notificationSettings, fcmTokens, role)
 */
class FirebaseUserProfileRepository(
    private val db: FirebaseFirestore
) {
    companion object {
        /** Serializes `users/{uid}` bootstrap across repositories so concurrent login observers never race. */
        internal val userDocBootstrapMutex = Mutex()
    }

    constructor(context: Context) : this(MitrFirebase.firestore(context))

    fun observeUserProfile(uid: String): Flow<FirebaseUserProfileSnapshot?> {
        require(uid.isNotBlank()) { "uid must not be blank" }
        val path = "users/$uid"
        return db.collection("users").document(uid)
            .snapshots()
            .map { snap -> if (snap.exists()) mapSnapshot(snap) else null }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                throw error
            }
    }

    /**
     * Atomically ensures `users/{uid}` exists on sign-in using ONLY client-allowed fields and
     * `FieldValue.serverTimestamp()`. Uses a Firestore transaction + in-process Mutex so concurrent
     * login callbacks can never overwrite `createdAt` or violate `isValidUserClientUpdate`.
     */
    suspend fun ensureUserDocument(user: FirebaseUser, initialRole: String = "LABOUR"): Result<Unit> =
        withContext(Dispatchers.IO) {
            val uid = user.uid
            val docRef = db.collection("users").document(uid)
            val safeRole = initialRole.takeIf { it in setOf("LABOUR", "CONTRACTOR", "GUEST") } ?: "LABOUR"
            try {
                userDocBootstrapMutex.withLock {
                    db.runTransaction { tx ->
                        val existing = tx.get(docRef)
                        if (!existing.exists()) {
                            val resolvedName = user.displayName?.takeIf { it.isNotBlank() }
                                ?: user.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
                                ?: "LAC User"
                            val safePayload = mapOf(
                                "userId" to uid,
                                "displayName" to resolvedName.take(100),
                                "email" to (user.email?.take(160) ?: ""),
                                "googlePhotoUrl" to (user.photoUrl?.toString()?.take(500) ?: ""),
                                "mobileNumber" to (user.phoneNumber?.take(20) ?: ""),
                                "role" to safeRole,
                                "themePreference" to AppThemeMode.LIGHT.name,
                                "languageCode" to "en",
                                "notificationSettings" to mapOf(
                                    "payments" to true,
                                    "role" to true,
                                    "offers" to true,
                                    "system" to true
                                ),
                                "fcmTokens" to emptyList<String>(),
                                "profileCompleted" to false,
                                "privacyConsentAccepted" to false,
                                "lastSignInAt" to FieldValue.serverTimestamp(),
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            tx.set(docRef, safePayload)
                        } else {
                            val updates = LinkedHashMap<String, Any>()
                            updates["lastSignInAt"] = FieldValue.serverTimestamp()
                            updates["updatedAt"] = FieldValue.serverTimestamp()
                            val currentEmail = existing.getString("email").orEmpty()
                            user.email?.takeIf { it.isNotBlank() && currentEmail.isBlank() }
                                ?.let { updates["email"] = it.take(160) }
                            val currentPhone = existing.getString("mobileNumber").orEmpty()
                            user.phoneNumber?.takeIf { it.isNotBlank() && currentPhone.isBlank() }
                                ?.let { updates["mobileNumber"] = it.take(20) }
                            tx.update(docRef, updates)
                        }
                    }.await()
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.WRITE, docRef.path)
                Result.failure(e)
            }
        }

    suspend fun updateThemePreference(uid: String, themeMode: AppThemeMode): Result<Unit> {
        val docRef = db.collection("users").document(uid)
        return try {
            docRef.update(
                mapOf(
                    "themePreference" to themeMode.name,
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

    suspend fun updateLanguage(uid: String, languageCode: String): Result<Unit> {
        val docRef = db.collection("users").document(uid)
        return try {
            docRef.update(
                mapOf(
                    "languageCode" to languageCode,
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

    suspend fun updateNotificationSettings(
        uid: String,
        payments: Boolean,
        role: Boolean,
        offers: Boolean,
        system: Boolean
    ): Result<Unit> {
        val docRef = db.collection("users").document(uid)
        return try {
            docRef.update(
                mapOf(
                    "notificationSettings" to mapOf(
                        "payments" to payments,
                        "role" to role,
                        "offers" to offers,
                        "system" to system
                    ),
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

    suspend fun registerFcmToken(uid: String, token: String): Result<Unit> {
        if (token.isBlank()) return Result.success(Unit)
        val docRef = db.collection("users").document(uid)
        return try {
            docRef.update(
                mapOf(
                    "fcmTokens" to FieldValue.arrayUnion(token),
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

    private fun mapSnapshot(doc: DocumentSnapshot): FirebaseUserProfileSnapshot {
        @Suppress("UNCHECKED_CAST")
        val notifMap = doc.get("notificationSettings") as? Map<String, Any?> ?: emptyMap()
        return FirebaseUserProfileSnapshot(
            uid = doc.id,
            displayName = doc.getString("displayName").orEmpty(),
            email = doc.getString("email").orEmpty(),
            mobileNumber = doc.getString("mobileNumber").orEmpty(),
            role = doc.getString("role") ?: "LABOUR",
            themePreference = doc.getString("themePreference") ?: "LIGHT",
            languageCode = doc.getString("languageCode") ?: "en",
            profileCompleted = doc.getBoolean("profileCompleted") ?: false,
            paymentsNotifEnabled = notifMap["payments"] as? Boolean ?: true,
            roleNotifEnabled = notifMap["role"] as? Boolean ?: true,
            offersNotifEnabled = notifMap["offers"] as? Boolean ?: true,
            systemNotifEnabled = notifMap["system"] as? Boolean ?: true
        )
    }
}
