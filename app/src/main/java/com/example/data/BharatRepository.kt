package com.example.data

import android.content.Context
import com.example.firebase.FirebaseNotificationsRepository
import com.example.firebase.FirebaseUserProfileRepository
import com.example.firebase.MitrFirebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.snapshots
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class CloudSyncSummary(
    val hasLabourProfile: Boolean,
    val attendanceCount: Int,
    val salaryCount: Int,
    val contactRequestCount: Int
)

/**
 * Pure Firebase Cloud Firestore + Firebase Auth + Firebase Cloud Functions repository for Mitr.
 *
 * - Always resolves Firestore via `MitrFirebase.firestore(context)` (`R.string.firestore_database_id`).
 * - Uses real-time Firestore `.snapshots()` listeners scoped to the signed-in user's UID / consent flags.
 * - Uses `FieldValue.serverTimestamp()` for all audit timestamps and `ServerTimestampBehavior.ESTIMATE` on reads.
 * - Enforces zero-trust security rules (clients never write server-only entitlement or payment status fields).
 */
class BharatRepository(
    private val appContext: Context? = null,
    private val firestoreOverride: FirebaseFirestore? = null
) {

    companion object {
        const val MAX_PHOTO_URI_LENGTH = 40_000
        private const val REMOTE_CONFIG_DOC_ID = "live"

        @Volatile
        var snapshotMetadataListener: ((isFromCache: Boolean, hasPendingWrites: Boolean) -> Unit)? = null

        suspend fun fetchPublicAppRemoteConfig(context: Context): AppRemoteConfig {
            return try {
                val snap = MitrFirebase.firestore(context)
                    .collection("app_remote_config")
                    .document(REMOTE_CONFIG_DOC_ID)
                    .get()
                    .await()
                if (snap.exists()) FirestoreMappers.toAppRemoteConfig(snap) else AppRemoteConfig()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                AppRemoteConfig()
            }
        }

        fun salaryRecordDocId(uid: String, labourId: String, yearMonth: String): String =
            "sal_${uid.take(8)}_${labourId.take(16)}_${yearMonth}"
    }

    private val db: FirebaseFirestore by lazy {
        firestoreOverride ?: run {
            val ctx = requireNotNull(appContext) {
                "BharatRepository requires an application Context to resolve the configured Firestore database."
            }
            MitrFirebase.firestore(ctx)
        }
    }

    private val notificationsRepo: FirebaseNotificationsRepository by lazy {
        FirebaseNotificationsRepository(db)
    }

    private fun requireFirebaseUser(): FirebaseUser =
        MitrFirebase.auth().currentUser
            ?: throw IllegalStateException("Please sign in before accessing your data.")

    private fun requireUserId(): String = requireFirebaseUser().uid

    private fun currentUserEmail(): String =
        runCatching { MitrFirebase.auth().currentUser?.email.orEmpty() }.getOrDefault("")

    private fun <T> Flow<T>.guardFirestoreFlow(
        uid: String,
        operation: OperationType,
        path: String,
        fallbackValue: T,
        swallowPermissionDenied: Boolean = false
    ): Flow<T> = catch { error ->
        val fsErr = unwrapFirestoreException(error)
        if (fsErr == null && error is CancellationException) throw error
        val isPermDenied = fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        if (!(swallowPermissionDenied && isPermDenied) && MitrFirebase.auth().currentUser?.uid == uid) {
            handleFirestoreError(fsErr ?: error, operation, path)
        }
        emit(fallbackValue)
    }

    private fun <T> observeQueryList(
        query: Query,
        uid: String,
        path: String,
        swallowPermissionDenied: Boolean = false,
        mapper: (DocumentSnapshot) -> T,
        sorter: ((List<T>) -> List<T>)? = null
    ): Flow<List<T>> = query.snapshots()
        .map { snap ->
            snapshotMetadataListener?.invoke(snap.metadata.isFromCache, snap.metadata.hasPendingWrites())
            val items = snap.documents.mapNotNull { doc -> runCatching { mapper(doc) }.getOrNull() }
            if (sorter != null) sorter(items) else items
        }
        .guardFirestoreFlow(uid, OperationType.LIST, path, emptyList(), swallowPermissionDenied)

    // -------------------------------------------------------------------------
    // REACTIVE REAL-TIME FIRESTORE OBSERVERS
    // -------------------------------------------------------------------------

    fun observeUserAccount(): Flow<UserAccount?> {
        val uid = requireUserId()
        return db.collection("users").document(uid)
            .snapshots()
            .map { snap -> if (snap.exists()) FirestoreMappers.toUserAccount(snap) else null }
            .guardFirestoreFlow(uid, OperationType.GET, "users/$uid", null)
    }

    fun observeConsentedLabourProfiles(): Flow<List<LabourProfile>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("labour_profiles").whereEqualTo("consentVisible", true).limit(100),
            uid = uid,
            path = "labour_profiles",
            mapper = FirestoreMappers::toLabourProfile,
            sorter = { list -> list.filter { !it.sampleRecord && !BharatConstants.isLegacySampleId(it.id) } }
        )
    }

    fun observeOwnLabourProfiles(): Flow<List<LabourProfile>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("labour_profiles").whereEqualTo("userId", uid).limit(10),
            uid = uid,
            path = "labour_profiles",
            mapper = FirestoreMappers::toLabourProfile
        )
    }

    fun observeApprovedPaymentDetails(): Flow<List<PaymentDetails>> = observeSubscribedContractorPaymentDetails()

    /**
     * Bulk reads on payment_details are blocked by Firestore anti-scraping rules.
     * Contractors reveal individual consented worker phones via the server-side
     * rate-limited revealWorkerPhone Cloud Function instead of listing payment_details.
     */
    fun observeSubscribedContractorPaymentDetails(): Flow<List<PaymentDetails>> = flowOf(emptyList())

    fun observeWorkerRatings(): Flow<List<WorkerRating>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("worker_ratings")
                .whereEqualTo("labourOwnerUid", uid)
                .limit(50),
            uid = uid,
            path = "worker_ratings",
            mapper = FirestoreMappers::toWorkerRating
        )
    }

    /**
     * Queries verified reviews strictly for one labour profile (`reviews` where `labourId == id`).
     * Never scans the entire collection.
     */
    fun observeReviewsForLabour(labourId: String): Flow<List<WorkerRating>> {
        val uid = requireUserId()
        if (labourId.isBlank()) return flowOf(emptyList())
        return observeQueryList(
            query = db.collection("reviews")
                .whereEqualTo("labourId", labourId)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(50),
            uid = uid,
            path = "reviews",
            mapper = { doc ->
                WorkerRating(
                    id = doc.id,
                    hireId = doc.getString("hireId") ?: doc.id,
                    contractorId = doc.getString("contractorId").orEmpty(),
                    contractorName = doc.getString("contractorName").orEmpty(),
                    labourId = doc.getString("labourId").orEmpty(),
                    labourOwnerUid = doc.getString("labourOwnerUid").orEmpty(),
                    stars = (doc.get("rating") as? Number)?.toInt() ?: (doc.get("stars") as? Number)?.toInt() ?: 5,
                    comment = doc.getString("text").orEmpty().ifBlank { doc.getString("comment").orEmpty() },
                    createdAt = doc.getTimestamp("createdAt")?.let { com.example.data.Timestamp(it.seconds, it.nanoseconds) }
                )
            }
        )
    }

    fun observeOwnPaymentDetails(): Flow<List<PaymentDetails>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("payment_details").whereEqualTo("userId", uid).limit(10),
            uid = uid,
            path = "payment_details",
            mapper = FirestoreMappers::toPaymentDetails
        )
    }

    fun observeContactRequests(): Flow<List<ContactRequest>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("contact_requests").whereArrayContains("participantUids", uid).limit(100),
            uid = uid,
            path = "contact_requests",
            mapper = FirestoreMappers::toContactRequest,
            sorter = { it.sortedByDescending { item -> item.createdAt?.seconds ?: 0L } }
        )
    }

    fun observeAttendance(): Flow<List<MonthlyAttendance>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("attendance").whereArrayContains("participantUids", uid).limit(100),
            uid = uid,
            path = "attendance",
            mapper = FirestoreMappers::toMonthlyAttendance
        )
    }

    fun observeAttendanceEditLogs(): Flow<List<AttendanceEditLog>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("attendance_logs").whereArrayContains("participantUids", uid).limit(100),
            uid = uid,
            path = "attendance_logs",
            mapper = FirestoreMappers::toAttendanceEditLog,
            sorter = { it.sortedByDescending { item -> item.editedAt?.seconds ?: 0L } }
        )
    }

    fun observeSalaryRecords(): Flow<List<SalaryRecord>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("salary_records").whereArrayContains("participantUids", uid).limit(100),
            uid = uid,
            path = "salary_records",
            mapper = FirestoreMappers::toSalaryRecord,
            sorter = { it.sortedByDescending { item -> item.updatedAt?.seconds ?: 0L } }
        )
    }

    fun observeHireRequests(): Flow<List<HireRequest>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("hire_requests").whereArrayContains("participantUids", uid).limit(100),
            uid = uid,
            path = "hire_requests",
            mapper = FirestoreMappers::toHireRequest,
            sorter = { it.sortedByDescending { item -> item.createdAt?.seconds ?: 0L } }
        )
    }

    /**
     * Real-time snapshot listener for Contractor <-> Labourer messages on a hire request.
     * Uses whereArrayContains("participantUids", uid) so Firestore security rules match with zero
     * composite index requirements, and sorts chronologically client-side.
     */
    fun observeHireMessages(hireId: String): Flow<List<HireMessage>> {
        val uid = requireUserId()
        val cleanHireId = hireId.trim()
        if (cleanHireId.isBlank()) return kotlinx.coroutines.flow.flowOf(emptyList())
        return observeQueryList(
            query = db.collection("hire_requests")
                .document(cleanHireId)
                .collection("messages")
                .whereArrayContains("participantUids", uid)
                .limit(200),
            uid = uid,
            path = "hire_requests/$cleanHireId/messages",
            mapper = FirestoreMappers::toHireMessage,
            sorter = { list -> list.sortedWith(compareBy<HireMessage> { it.createdAtMs }.thenBy { it.id }) }
        )
    }

    fun observeMySupportTickets(): Flow<List<SupportTicket>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("support_tickets").whereEqualTo("userId", uid).limit(50),
            uid = uid,
            path = "support_tickets",
            mapper = FirestoreMappers::toSupportTicket,
            sorter = { it.sortedByDescending { item -> item.createdAt?.seconds ?: 0L } }
        )
    }

    fun observeBlockedUsers(): Flow<List<BlockedUser>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("blocked_users").whereEqualTo("blockerId", uid).limit(100),
            uid = uid,
            path = "blocked_users",
            mapper = FirestoreMappers::toBlockedUser
        )
    }

    fun observeWorkPosts(): Flow<List<WorkPost>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("work_posts").limit(100),
            uid = uid,
            path = "work_posts",
            mapper = FirestoreMappers::toWorkPost,
            sorter = { it.sortedByDescending { item -> item.createdAt?.seconds ?: 0L } }
        )
    }

    fun observeJoinRequests(): Flow<List<JobJoinRequest>> {
        val uid = requireUserId()
        val asLabour = observeQueryList(
            query = db.collection("job_join_requests").whereEqualTo("labourId", uid).limit(100),
            uid = uid,
            path = "job_join_requests",
            mapper = FirestoreMappers::toJobJoinRequest
        )
        val asContractor = observeQueryList(
            query = db.collection("job_join_requests").whereEqualTo("contractorId", uid).limit(100),
            uid = uid,
            path = "job_join_requests",
            mapper = FirestoreMappers::toJobJoinRequest
        )
        return combine(asLabour, asContractor) { a, b ->
            (a + b).associateBy { it.id }.values.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }
    }

    fun observeTransactions(): Flow<List<PlatformTransaction>> {
        val uid = requireUserId()
        val asPayer = observeQueryList(
            query = db.collection("platform_transactions").whereEqualTo("payerId", uid).limit(100),
            uid = uid,
            path = "platform_transactions",
            mapper = FirestoreMappers::toPlatformTransaction
        )
        val asReceiver = observeQueryList(
            query = db.collection("platform_transactions").whereEqualTo("receiverId", uid).limit(100),
            uid = uid,
            path = "platform_transactions",
            mapper = FirestoreMappers::toPlatformTransaction
        )
        return combine(asPayer, asReceiver) { a, b ->
            (a + b).associateBy { it.id }.values.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }
    }

    fun observeProblemPosts(): Flow<List<ProblemPost>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("problem_posts").limit(100),
            uid = uid,
            path = "problem_posts",
            mapper = FirestoreMappers::toProblemPost,
            sorter = { it.sortedByDescending { item -> item.createdAt?.seconds ?: 0L } }
        )
    }

    fun observePostMediaForPost(postId: String): Flow<List<PostMedia>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("post_media").whereEqualTo("postId", postId).limit(20),
            uid = uid,
            path = "post_media",
            mapper = FirestoreMappers::toPostMedia,
            sorter = { it.sortedBy { item -> item.orderIndex } }
        )
    }

    fun observeSolveRequests(): Flow<List<SolveRequest>> {
        val uid = requireUserId()
        return observeQueryList(
            query = db.collection("solve_requests").whereArrayContains("participantUids", uid).limit(100),
            uid = uid,
            path = "solve_requests",
            mapper = FirestoreMappers::toSolveRequest,
            sorter = { it.sortedByDescending { item -> item.createdAt?.seconds ?: 0L } }
        )
    }

    // -------------------------------------------------------------------------
    // CLOUD SYNC & USER ACCOUNT
    // -------------------------------------------------------------------------

    suspend fun verifyCloudSync(): Result<CloudSyncSummary> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val labourSnap = db.collection("labour_profiles").whereEqualTo("userId", uid).get(Source.SERVER).await()
            val attSnap = db.collection("attendance").whereArrayContains("participantUids", uid).get(Source.SERVER).await()
            val salSnap = db.collection("salary_records").whereArrayContains("participantUids", uid).get(Source.SERVER).await()
            val crSnap = db.collection("contact_requests").whereArrayContains("participantUids", uid).get(Source.SERVER).await()
            Result.success(
                CloudSyncSummary(
                    hasLabourProfile = !labourSnap.isEmpty,
                    attendanceCount = attSnap.size(),
                    salaryCount = salSnap.size(),
                    contactRequestCount = crSnap.size()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, "cloud_sync")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun ensureUserDocument(
        defaultDisplayName: String,
        initialRole: UserRole? = null
    ): Result<UserAccount> = withContext(Dispatchers.IO) {
        try {
            val fbUser = requireFirebaseUser()
            val uid = fbUser.uid
            val docRef = db.collection("users").document(uid)
            val resolvedName = defaultDisplayName
                .ifBlank { fbUser.displayName.orEmpty() }
                .ifBlank { fbUser.email?.substringBefore("@").orEmpty() }
                .ifBlank { "LAC User" }
                .take(100)
            val safeRole = (initialRole ?: UserRole.LABOUR).name

            FirebaseUserProfileRepository.userDocBootstrapMutex.withLock {
                db.runTransaction { tx ->
                    val existingSnap = tx.get(docRef)
                    if (existingSnap.exists()) {
                        val updates = LinkedHashMap<String, Any>()
                        updates["lastSignInAt"] = FieldValue.serverTimestamp()
                        updates["updatedAt"] = FieldValue.serverTimestamp()
                        val currentEmail = existingSnap.getString("email").orEmpty()
                        val email = fbUser.email.orEmpty()
                        if (email.isNotBlank() && currentEmail.isBlank()) {
                            updates["email"] = email.take(160)
                        }
                        val currentPhone = existingSnap.getString("mobileNumber").orEmpty()
                        val phone = fbUser.phoneNumber.orEmpty()
                        if (phone.isNotBlank() && currentPhone.isBlank()) {
                            updates["mobileNumber"] = phone.take(20)
                        }
                        tx.update(docRef, updates)
                    } else {
                        val safePayload = mapOf(
                            "userId" to uid,
                            "displayName" to resolvedName,
                            "email" to fbUser.email.orEmpty().take(160),
                            "googlePhotoUrl" to (fbUser.photoUrl?.toString().orEmpty().take(500)),
                            "mobileNumber" to fbUser.phoneNumber.orEmpty().take(20),
                            "role" to safeRole,
                            "themePreference" to "LIGHT",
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
                    }
                }.await()
            }

            val finalSnap = docRef.get().await()
            val account = if (finalSnap.exists()) {
                FirestoreMappers.toUserAccount(finalSnap)
            } else {
                UserAccount(id = uid, userId = uid, displayName = resolvedName, email = fbUser.email.orEmpty(), role = safeRole)
            }
            Result.success(account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "users")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun updateUserAccount(
        role: UserRole? = null,
        displayName: String? = null,
        mobileNumber: String? = null,
        companyName: String? = null,
        city: String? = null,
        address: String? = null,
        languageCode: String? = null,
        themeMode: String? = null,
        profileCompleted: Boolean? = null,
        privacyConsentAccepted: Boolean? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val updates = LinkedHashMap<String, Any>()
            updates["updatedAt"] = FieldValue.serverTimestamp()
            role?.let { updates["role"] = it.name }
            displayName?.takeIf { it.isNotBlank() }?.let { updates["displayName"] = it.trim().take(100) }
            mobileNumber?.let {
                val clean = BharatConstants.normalizeIndianMobile(it)
                if (clean.isNotEmpty()) updates["mobileNumber"] = clean
            }
            companyName?.let { updates["companyName"] = it.trim().take(120) }
            city?.let { updates["city"] = it.trim().take(80) }
            address?.let { updates["address"] = it.trim().take(300) }
            languageCode?.takeIf { it in setOf("en", "hi", "ta", "te", "ml", "kn") }?.let {
                updates["languageCode"] = it
            }
            themeMode?.let { updates["themePreference"] = FirestoreMappers.normalizeThemePreference(it) }
            profileCompleted?.let { updates["profileCompleted"] = it }
            privacyConsentAccepted?.let { updates["privacyConsentAccepted"] = it }

            db.collection("users").document(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun saveOwnLabourProfileAndPayment(
        profile: LabourProfile,
        payment: PaymentDetails
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            com.example.util.ResilientActionExecutor.execute(
                actionName = "saveOwnLabourProfileAndPayment",
                maxNetworkRetries = 2
            ) {
                val uid = requireUserId()
                val currentUser = MitrFirebase.auth().currentUser
                    ?: throw com.example.util.AppDomainException(com.example.util.AppErrorCode.PERMISSION_DENIED)
                val labourId = "u_$uid"
                require(profile.fullName.trim().length >= 2) { "Please enter your full name (at least 2 letters)." }
                val cleanMobile = BharatConstants.normalizeIndianMobile(payment.mobileNumber)
                require(cleanMobile.isNotEmpty()) { "Please enter a valid 10-digit Indian mobile number." }
                val normalizedOccupations = profile.effectiveOccupations
                    .map { OccupationCatalog.canonicalize(it) }
                    .filter { it.isNotBlank() }
                    .distinct()
                require(normalizedOccupations.isNotEmpty()) { "Please select at least one occupation." }
                val resolvedSkillLevel = SkillLevel.fromStorage(profile.skillLevel)
                require(resolvedSkillLevel != SkillLevel.UNSPECIFIED) {
                    "Please select your skill level (Unskilled or Skilled)."
                }
                require(BharatConstants.isValidUpiId(payment.upiId)) { "Enter a valid UPI ID (e.g. name@upi) or leave blank." }
                require(profile.expectedDailyWage >= 100) { "Expected daily wage must be at least ₹100." }
                require(profile.workTimings.isNotBlank()) { "Please enter your work timings." }
                require(profile.fullAddress.isNotBlank() || profile.village.isNotBlank()) { "Please enter your location / address." }
                val exactAge = BharatConstants.calculateExactAgeFromDob(profile.dateOfBirth) ?: profile.age
                require(exactAge >= 18) { "Only labourers aged 18 or older can register." }
                require(profile.consentVisible && payment.consentSubscribedContact) {
                    "Consent is required so contractors can view your contact details."
                }
                require(profile.photoUri.length <= MAX_PHOTO_URI_LENGTH) {
                    "Profile photo is too large. Please pick a smaller image."
                }

                val resolvedCoords = if (profile.latitude != 0.0 && profile.longitude != 0.0) {
                    profile.latitude to profile.longitude
                } else {
                    BharatConstants.resolveApproximateCoords(profile.village, profile.district, profile.state) ?: (0.0 to 0.0)
                }

                val profileRef = db.collection("labour_profiles").document(labourId)
                val existingProfile = runCatching { profileRef.get().await() }.getOrNull()
                val profileExists = existingProfile?.exists() == true
                val profileData = LinkedHashMap<String, Any>().apply {
                    put("userId", uid)
                    put("fullName", profile.fullName.trim().take(120))
                    put("photoUri", profile.photoUri)
                    put("avatarColorIndex", profile.avatarColorIndex)
                    put("dateOfBirth", profile.dateOfBirth.trim())
                    put("age", exactAge)
                    put("gender", profile.gender.ifBlank { "MALE" })
                    put("occupation", normalizedOccupations.first())
                    put("occupations", normalizedOccupations)
                    put("skillLevel", resolvedSkillLevel.storageValue)
                    put("experienceYears", profile.experienceYears.coerceIn(0, 60))
                    put("education", profile.education.trim().ifBlank { "10th" })
                    put("languages", profile.languages.ifEmpty { listOf("Hindi") })
                    put("village", profile.village.trim().take(100))
                    put("district", profile.district.trim().take(100))
                    put("state", profile.state.trim().take(80))
                    put("pincode", profile.pincode.trim().take(12))
                    put("fullAddress", profile.fullAddress.trim().take(300))
                    put("latitude", resolvedCoords.first)
                    put("longitude", resolvedCoords.second)
                    put("workTimings", profile.workTimings.trim().take(80))
                    put("expectedDailyWage", profile.expectedDailyWage)
                    put("availableForWork", profile.availableForWork)
                    put("consentVisible", true)
                    put("phoneVerified", profile.phoneVerified)
                    put("sampleRecord", false)
                    if (!profileExists) {
                        put("rating", profile.rating)
                        put("ratingCount", profile.ratingCount)
                        put("lastRatedHireId", profile.lastRatedHireId)
                        put("totalDaysWorked", profile.totalDaysWorked)
                        put("isBusy", false)
                        put("hiredByContractorId", "")
                        put("currentHireRequestId", "")
                        put("createdAt", FieldValue.serverTimestamp())
                    }
                    put("updatedAt", FieldValue.serverTimestamp())
                }

                val payRef = db.collection("payment_details").document(labourId)
                val existingPay = runCatching { payRef.get().await() }.getOrNull()
                val payExists = existingPay?.exists() == true
                val payData = LinkedHashMap<String, Any>().apply {
                    put("userId", uid)
                    put("labourId", labourId)
                    put("mobileNumber", cleanMobile)
                    put("upiId", payment.upiId.trim())
                    put("consentSubscribedContact", true)
                    put("approvedContractorIds", payment.approvedContractorIds)
                    if (!payExists) {
                        put("createdAt", FieldValue.serverTimestamp())
                    }
                    put("updatedAt", FieldValue.serverTimestamp())
                }

                val userRef = db.collection("users").document(uid)
                val existingUser = runCatching { userRef.get().await() }.getOrNull()
                val userExists = existingUser?.exists() == true
                val userUpdates = LinkedHashMap<String, Any>().apply {
                    put("role", UserRole.LABOUR.name)
                    put("displayName", profile.fullName.trim().take(100))
                    put("mobileNumber", cleanMobile)
                    put("city", profile.district.ifBlank { profile.village }.trim().take(80))
                    put("address", profile.fullAddress.trim().take(300))
                    put("dateOfBirth", profile.dateOfBirth.trim().take(20))
                    put("profileCompleted", true)
                    put("privacyConsentAccepted", true)
                    put("updatedAt", FieldValue.serverTimestamp())
                    if (!userExists) {
                        put("userId", uid)
                        put("email", currentUser.email.orEmpty())
                        put("themePreference", "LIGHT")
                        put("languageCode", "en")
                        put("createdAt", FieldValue.serverTimestamp())
                    }
                }

                val batch = db.batch()
                if (profileExists) {
                    batch.set(profileRef, profileData, SetOptions.merge())
                } else {
                    batch.set(profileRef, profileData)
                }
                if (payExists) {
                    batch.set(payRef, payData, SetOptions.merge())
                } else {
                    batch.set(payRef, payData)
                }
                if (userExists) {
                    batch.update(userRef, userUpdates)
                } else {
                    batch.set(userRef, userUpdates)
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "labour_profiles")
            Result.failure(e)
        }
    }

    suspend fun updateOwnSkillLevel(skillLevel: SkillLevel): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(skillLevel != SkillLevel.UNSPECIFIED) { "Select Skilled or Unskilled." }
            com.example.util.ResilientActionExecutor.execute(
                actionName = "updateOwnSkillLevel",
                maxNetworkRetries = 2
            ) {
                val uid = requireUserId()
                val labourId = "u_$uid"
                db.collection("labour_profiles").document(labourId).update(
                    mapOf(
                        "skillLevel" to skillLevel.storageValue,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "labour_profiles")
            Result.failure(e)
        }
    }

    // -------------------------------------------------------------------------
    // CONTACT REQUESTS, WORK OFFERS & RATINGS
    // -------------------------------------------------------------------------

    suspend fun requestContact(
        contractor: UserAccount,
        labour: LabourProfile,
        siteName: String,
        message: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val data = mapOf(
                "contractorId" to uid,
                "contractorName" to contractor.displayName.ifBlank { "Contractor" },
                "companyName" to contractor.companyName,
                "siteName" to siteName.trim().take(120),
                "labourId" to labour.id,
                "labourOwnerUid" to labour.userId,
                "labourName" to labour.fullName,
                "message" to message.trim().take(400),
                "status" to RequestStatus.PENDING.name,
                "participantUids" to listOf(uid, labour.userId).distinct(),
                "dismissedByUids" to emptyList<String>(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("contact_requests").document().set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "contact_requests")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun updateContactRequestStatus(
        request: ContactRequest,
        newStatus: RequestStatus
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            db.collection("contact_requests").document(request.id).update(
                mapOf(
                    "status" to newStatus.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "contact_requests/${request.id}")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun sendHireRequest(
        sender: UserAccount,
        labour: LabourProfile,
        jobTitle: String,
        generalPlace: String,
        fullAddress: String,
        offeredWage: Int,
        startDate: String,
        notes: String,
        idempotencyKey: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val createdHireId = com.example.util.ResilientActionExecutor.execute(
                actionName = "sendHireRequest(${labour.id})",
                maxNetworkRetries = 3,
                baseDelayMs = 300L
            ) {
                val uid = requireUserId()
                val effectiveKey = idempotencyKey.ifBlank {
                    com.example.util.ResilientActionExecutor.hireIdempotencyKey(
                        contractorUid = uid,
                        workerId = labour.id,
                        startDate = startDate,
                        jobTitle = jobTitle.ifBlank { "${labour.occupation} Work" }
                    )
                }
                val hireId = com.example.util.ResilientActionExecutor.deterministicDocId("hire", effectiveKey)
                val hireRef = db.collection("hire_requests").document(hireId)
                val labourRef = db.collection("labour_profiles").document(labour.id)
                val addrRef = db.collection("offer_addresses").document(hireId)
                val notifRef = db.collection("users")
                    .document(labour.userId)
                    .collection("notifications")
                    .document("hire_$hireId")

                val safeTitle = jobTitle.trim().ifBlank { "${labour.occupation} Work" }.take(120)
                val safePlace = generalPlace.trim().take(120)
                val safeAddr = fullAddress.trim().ifBlank { safePlace }.take(400)
                val senderDisplay = sender.displayName.ifBlank { "Contractor" }

                db.runTransaction { tx ->
                    val existingHire = tx.get(hireRef)
                    if (existingHire.exists()) {
                        // Idempotent hit: double tap or offline replay already persisted.
                        return@runTransaction hireId
                    }

                    if (!labour.isManagedProfile) {
                        val workerSnap = tx.get(labourRef)
                        if (workerSnap.exists()) {
                            val busy = workerSnap.getBoolean("isBusy") == true
                            val hiredBy = workerSnap.getString("hiredByContractorId").orEmpty()
                            if (busy && hiredBy.isNotBlank() && hiredBy != uid) {
                                throw com.example.util.AppDomainException(
                                    com.example.util.AppErrorCode.WORKER_ALREADY_BUSY,
                                    "WORKER_ALREADY_BUSY"
                                )
                            }
                        }
                    }

                    val hireData = mapOf(
                        "contractorId" to uid,
                        "contractorName" to senderDisplay,
                        "companyName" to sender.companyName,
                        "senderRole" to sender.effectiveRole.name,
                        "jobTitle" to safeTitle,
                        "siteName" to safePlace,
                        "generalPlace" to safePlace,
                        "labourId" to labour.id,
                        "labourOwnerUid" to labour.userId,
                        "labourName" to labour.fullName,
                        "offeredDailyWage" to offeredWage.coerceAtLeast(100),
                        "startDate" to startDate.trim(),
                        "notes" to notes.trim().take(500),
                        "status" to HireStatus.PENDING.name,
                        "replyHistory" to emptyList<String>(),
                        "dismissedByUids" to emptyList<String>(),
                        "rated" to false,
                        "participantUids" to listOf(uid, labour.userId).distinct(),
                        "idempotencyKey" to effectiveKey,
                        "isManagedWorker" to labour.isManagedProfile,
                        "managedCreatorUid" to labour.managedCreatorUid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(hireRef, hireData)

                    if (safeAddr.isNotBlank()) {
                        val addrData = mapOf(
                            "hireId" to hireId,
                            "senderId" to uid,
                            "labourOwnerUid" to labour.userId,
                            "fullAddress" to safeAddr,
                            "senderPhone" to sender.mobileNumber,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                        tx.set(addrRef, addrData)
                    }

                    if (labour.userId.isNotBlank() && labour.userId != uid) {
                        tx.set(
                            notifRef,
                            mapOf(
                                "title" to "New Hire Request",
                                "body" to "$senderDisplay sent a hire request for $safeTitle (₹${offeredWage.coerceAtLeast(100)}/day).",
                                "type" to "HIRE_REQUEST_NEW",
                                "targetRole" to UserRole.LABOUR.name,
                                "actorUid" to uid,
                                "referenceId" to hireId,
                                "isRead" to false,
                                "createdAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    hireId
                }.await()
            }
            Result.success(createdHireId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "hire_requests")
            Result.failure(e)
        }
    }

    suspend fun fetchOfferAddress(hireId: String): Result<OfferAddress?> = withContext(Dispatchers.IO) {
        try {
            val addr = com.example.util.ResilientActionExecutor.execute(
                actionName = "fetchOfferAddress($hireId)",
                maxNetworkRetries = 2
            ) {
                val snap = db.collection("offer_addresses").document(hireId).get().await()
                if (snap.exists()) FirestoreMappers.toOfferAddress(snap) else null
            }
            Result.success(addr)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, "offer_addresses/$hireId")
            Result.failure(e)
        }
    }

    suspend fun respondHireRequest(hireId: String, status: HireStatus): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val normalizedStatus = if (status.isRejected) HireStatus.REJECTED else status
            com.example.util.ResilientActionExecutor.execute(
                actionName = "respondHireRequest($hireId, ${normalizedStatus.name})",
                maxNetworkRetries = 3,
                baseDelayMs = 300L
            ) {
                val uid = requireUserId()
                val hireRef = db.collection("hire_requests").document(hireId)
                db.runTransaction { tx ->
                    val hireSnap = tx.get(hireRef)
                    if (!hireSnap.exists()) {
                        throw com.example.util.AppDomainException(com.example.util.AppErrorCode.TEMPORARY_UNAVAILABLE)
                    }
                    val currentStatus = HireStatus.safeValueOf(hireSnap.getString("status"))
                    if (currentStatus == normalizedStatus) {
                        return@runTransaction Unit // Idempotent
                    }
                    if (currentStatus != HireStatus.PENDING) {
                        throw com.example.util.AppDomainException(
                            com.example.util.AppErrorCode.HIRE_ALREADY_RESPONDED,
                            "HIRE_ALREADY_RESPONDED"
                        )
                    }
                    val contractorId = hireSnap.getString("contractorId").orEmpty()
                    val labourId = hireSnap.getString("labourId").orEmpty()
                    val labourName = hireSnap.getString("labourName").orEmpty().ifBlank { "Worker" }
                    val jobTitle = hireSnap.getString("jobTitle").orEmpty().ifBlank { "Site Work" }
                    val isManaged = hireSnap.getBoolean("isManagedWorker") == true

                    if (normalizedStatus == HireStatus.ACCEPTED && !isManaged && labourId.isNotBlank()) {
                        val labourRef = db.collection("labour_profiles").document(labourId)
                        val labourSnap = tx.get(labourRef)
                        if (labourSnap.exists()) {
                            val alreadyBusy = labourSnap.getBoolean("isBusy") == true
                            val existingHireId = labourSnap.getString("currentHireRequestId").orEmpty()
                            if (alreadyBusy && existingHireId.isNotBlank() && existingHireId != hireId) {
                                throw com.example.util.AppDomainException(
                                    com.example.util.AppErrorCode.WORKER_ALREADY_BUSY,
                                    "WORKER_ALREADY_BUSY"
                                )
                            }
                            tx.update(
                                labourRef,
                                mapOf(
                                    "isBusy" to true,
                                    "hiredByContractorId" to contractorId,
                                    "currentHireRequestId" to hireId,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                    }

                    tx.update(
                        hireRef,
                        mapOf(
                            "status" to normalizedStatus.name,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )

                    if (contractorId.isNotBlank() && contractorId != uid) {
                        val notifRef = db.collection("users")
                            .document(contractorId)
                            .collection("notifications")
                            .document("hire_resp_$hireId")
                        val accepted = normalizedStatus == HireStatus.ACCEPTED
                        tx.set(
                            notifRef,
                            mapOf(
                                "title" to if (accepted) "Hire Request Accepted" else "Hire Request Rejected",
                                "body" to if (accepted) {
                                    "$labourName accepted your hire request for $jobTitle. Phone contact is now unlocked."
                                } else {
                                    "$labourName rejected your hire request for $jobTitle."
                                },
                                "type" to if (accepted) "HIRE_REQUEST_ACCEPTED" else "HIRE_REQUEST_REJECTED",
                                "targetRole" to UserRole.CONTRACTOR.name,
                                "actorUid" to uid,
                                "referenceId" to hireId,
                                "isRead" to false,
                                "createdAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    Unit
                }.await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "hire_requests/$hireId")
            Result.failure(e)
        }
    }

    suspend fun markHireCompleted(hireId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            com.example.util.ResilientActionExecutor.execute(
                actionName = "markHireCompleted($hireId)",
                maxNetworkRetries = 2
            ) {
                val hireRef = db.collection("hire_requests").document(hireId)
                db.runTransaction { tx ->
                    val snap = tx.get(hireRef)
                    val labourId = snap.getString("labourId").orEmpty()
                    val isManaged = snap.getBoolean("isManagedWorker") == true
                    tx.update(
                        hireRef,
                        mapOf(
                            "status" to HireStatus.COMPLETED.name,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    if (!isManaged && labourId.isNotBlank()) {
                        val labourRef = db.collection("labour_profiles").document(labourId)
                        val labourSnap = tx.get(labourRef)
                        if (labourSnap.exists() && labourSnap.getString("currentHireRequestId") == hireId) {
                            tx.update(
                                labourRef,
                                mapOf(
                                    "isBusy" to false,
                                    "hiredByContractorId" to "",
                                    "currentHireRequestId" to "",
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                    }
                    Unit
                }.await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "hire_requests/$hireId")
            Result.failure(e)
        }
    }

    /**
     * Reveals a worker's phone number securely.
     * 1. Tries server-verified Cloud Function `revealWorkerPhone` (with silent token refresh & backoff).
     * 2. If Cloud Function is unavailable/not deployed, falls back to server-rule-protected single-doc
     *    Firestore read (`payment_details/{labourId}` or `laborProfiles/{labourId}/private/contact`).
     * 3. Handles null/missing phone gracefully with typed [AppErrorCode.PHONE_NOT_AVAILABLE].
     */
    suspend fun revealWorkerPhoneWithFallback(
        labourId: String,
        isManagedProfile: Boolean = false
    ): Result<com.example.firebase.RevealedWorkerContact> = withContext(Dispatchers.IO) {
        val fnResult = com.example.firebase.FirebaseFunctionsGateway.revealWorkerPhone(
            labourId = labourId,
            isManagedProfile = isManagedProfile
        )
        if (fnResult.isSuccess) return@withContext fnResult

        val fnErr = fnResult.exceptionOrNull()
        val classified = com.example.util.ResilientActionExecutor.classifyError(fnErr)
        // Respect server-enforced rate limits immediately
        if (classified == com.example.util.AppErrorCode.RATE_LIMITED) {
            return@withContext Result.failure(
                com.example.util.AppDomainException(com.example.util.AppErrorCode.RATE_LIMITED, cause = fnErr)
            )
        }

        // Direct Firestore fallback (enforced server-side by firestore.rules!)
        try {
            val contact = com.example.util.ResilientActionExecutor.execute(
                actionName = "revealWorkerPhoneFallback($labourId)",
                maxNetworkRetries = 2,
                baseDelayMs = 250L
            ) {
                if (isManagedProfile) {
                    val snap = db.collection("laborProfiles")
                        .document(labourId)
                        .collection("private")
                        .document("contact")
                        .get()
                        .await()
                    val phone = snap.getString("mobile").orEmpty().trim()
                    val upi = snap.getString("upiId").orEmpty().trim()
                    if (phone.isBlank()) {
                        throw com.example.util.AppDomainException(
                            com.example.util.AppErrorCode.PHONE_NOT_AVAILABLE,
                            "PHONE_NOT_AVAILABLE"
                        )
                    }
                    com.example.firebase.RevealedWorkerContact(
                        labourId = labourId,
                        mobileNumber = phone,
                        upiId = upi
                    )
                } else {
                    val snap = db.collection("payment_details").document(labourId).get().await()
                    val phone = snap.getString("mobileNumber").orEmpty().trim()
                    val upi = snap.getString("upiId").orEmpty().trim()
                    if (phone.isBlank()) {
                        throw com.example.util.AppDomainException(
                            com.example.util.AppErrorCode.PHONE_NOT_AVAILABLE,
                            "PHONE_NOT_AVAILABLE"
                        )
                    }
                    com.example.firebase.RevealedWorkerContact(
                        labourId = labourId,
                        mobileNumber = phone,
                        upiId = upi
                    )
                }
            }
            Result.success(contact)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, "contact_reveal/$labourId")
            Result.failure(e)
        }
    }

    suspend fun submitWorkerRating(
        contractor: UserAccount,
        hire: HireRequest,
        labour: LabourProfile?,
        stars: Int,
        comment: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val clampedStars = stars.coerceIn(1, 5)
            val payload = hashMapOf<String, Any>(
                "hireId" to hire.id,
                "rating" to clampedStars,
                "text" to comment.trim().take(600)
            )
            // Server-authoritative Cloud Function transaction: verifies COMPLETED hire,
            // enforces one review per hire (`reviews/{hireId}`), and updates labour rating atomically.
            com.example.firebase.MitrFirebase.functions()
                .getHttpsCallable("submitLabourReview")
                .call(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "reviews/${hire.id}")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun markHireRequestDeliveryState(hireId: String, nextState: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val normalized = nextState.uppercase()
                if (hireId.isBlank() || normalized !in setOf("DELIVERED", "SEEN")) {
                    return@withContext Result.success(Unit)
                }
                val tsField = if (normalized == "SEEN") "seenAt" else "deliveredAt"
                db.collection("hire_requests").document(hireId).update(
                    mapOf(
                        "deliveryStatus" to normalized,
                        tsField to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.example.util.AppLogger.d("BharatRepository", "markHireRequestDeliveryState skipped: ${e.message}")
                Result.failure(e)
            }
        }

    suspend fun replyToHireRequest(hireId: String, senderLabel: String, replyText: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val clean = replyText.trim().take(300)
                require(clean.isNotBlank()) { "Please enter a reply message." }
                db.collection("hire_requests").document(hireId).update(
                    mapOf(
                        "replyHistory" to FieldValue.arrayUnion("$senderLabel: $clean"),
                        "lastMessageText" to clean.take(180),
                        "lastMessageSenderUid" to requireUserId(),
                        "lastMessageAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.UPDATE, "hire_requests/$hireId")
                Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
            }
        }

    /**
     * Sends a real-time Contractor <-> Labourer message with deterministic ID deduplication so
     * retries and offline queue replays never create duplicate messages.
     */
    suspend fun sendHireMessage(
        hire: HireRequest,
        sender: UserAccount,
        text: String,
        clientMessageId: String
    ): Result<HireMessage> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val cleanText = text.trim().take(1000)
            require(cleanText.isNotBlank()) { "Message cannot be empty." }
            require(hire.id.isNotBlank()) { "Hire request ID is missing." }

            val recipientUid = when (uid) {
                hire.contractorId -> hire.labourOwnerUid
                hire.labourOwnerUid -> hire.contractorId
                else -> hire.participantUids.firstOrNull { it.isNotBlank() && it != uid }.orEmpty()
            }.trim()
            require(recipientUid.isNotBlank() && recipientUid != uid) {
                "Could not determine message recipient."
            }

            val cleanClientId = clientMessageId.trim().ifBlank {
                "cmsg_${uid.take(8)}_${System.currentTimeMillis()}"
            }.take(120)
            val messageId = com.example.util.ResilientActionExecutor.deterministicDocId("msg", cleanClientId)
            val senderName = sender.displayName.trim().ifBlank {
                when (sender.effectiveRole) {
                    UserRole.CONTRACTOR -> "Contractor"
                    UserRole.LABOUR -> "Labourer"
                    UserRole.GUEST -> "Guest"
                }
            }.take(100)
            val senderRole = sender.effectiveRole.name
            val participants = listOf(uid, recipientUid).distinct()

            val resultMsg = com.example.util.ResilientActionExecutor.execute(
                actionName = "sendHireMessage(${hire.id}/$messageId)",
                maxNetworkRetries = 2,
                baseDelayMs = 300L
            ) {
                val hireRef = db.collection("hire_requests").document(hire.id)
                val msgRef = hireRef.collection("messages").document(messageId)

                // Idempotency check: if a previous attempt succeeded before a network drop,
                // return the existing message cleanly instead of duplicating or failing rules.
                val existingSnap = runCatching { msgRef.get().await() }.getOrNull()
                if (existingSnap != null && existingSnap.exists()) {
                    return@execute FirestoreMappers.toHireMessage(existingSnap)
                }

                val nowTs = FieldValue.serverTimestamp()
                val msgData = mapOf(
                    "hireId" to hire.id,
                    "clientMessageId" to cleanClientId,
                    "senderUid" to uid,
                    "senderName" to senderName,
                    "senderRole" to senderRole,
                    "recipientUid" to recipientUid,
                    "text" to cleanText,
                    "status" to HireMessageStatus.SENT.name,
                    "participantUids" to participants,
                    "createdAt" to nowTs,
                    "updatedAt" to nowTs
                )

                val batch = db.batch()
                batch.set(msgRef, msgData)
                batch.update(
                    hireRef,
                    mapOf(
                        "replyHistory" to FieldValue.arrayUnion("$senderName: ${cleanText.take(260)}"),
                        "lastMessageText" to cleanText.take(180),
                        "lastMessageSenderUid" to uid,
                        "lastMessageAt" to nowTs,
                        "updatedAt" to nowTs
                    )
                )
                batch.commit().await()

                HireMessage(
                    id = messageId,
                    hireId = hire.id,
                    clientMessageId = cleanClientId,
                    senderUid = uid,
                    senderName = senderName,
                    senderRole = senderRole,
                    recipientUid = recipientUid,
                    text = cleanText,
                    status = HireMessageStatus.SENT.name,
                    participantUids = participants,
                    createdAt = AppTimestamp.now(),
                    updatedAt = AppTimestamp.now()
                )
            }
            Result.success(resultMsg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "hire_requests/${hire.id}/messages")
            Result.failure(e)
        }
    }

    /**
     * Marks incoming messages as DELIVERED or SEEN in a single atomic batch.
     */
    suspend fun markHireMessagesStatus(
        hireId: String,
        messageIds: List<String>,
        targetStatus: HireMessageStatus
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (hireId.isBlank() || messageIds.isEmpty()) return@withContext Result.success(Unit)
            if (targetStatus != HireMessageStatus.DELIVERED && targetStatus != HireMessageStatus.SEEN) {
                return@withContext Result.success(Unit)
            }
            val nowTs = FieldValue.serverTimestamp()
            val updatePayload = mutableMapOf<String, Any>(
                "status" to targetStatus.name,
                "updatedAt" to nowTs
            )
            if (targetStatus == HireMessageStatus.DELIVERED) {
                updatePayload["deliveredAt"] = nowTs
            } else {
                updatePayload["seenAt"] = nowTs
            }
            val col = db.collection("hire_requests").document(hireId).collection("messages")
            messageIds.distinct().chunked(200).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { msgId ->
                    batch.update(col.document(msgId), updatePayload)
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            com.example.util.AppLogger.d("BharatRepository", "markHireMessagesStatus skipped: ${e.message}")
            Result.failure(e)
        }
    }

    // -------------------------------------------------------------------------
    // NOTIFICATIONS
    // -------------------------------------------------------------------------

    suspend fun dismissNotification(collection: String, docId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val allowedCollections = setOf(
                "hire_requests",
                "contact_requests",
                "salary_records",
                "solve_requests",
                "attendance_logs"
            )
            require(collection in allowedCollections) { "Unsupported notification collection." }
            db.collection(collection).document(docId).update(
                mapOf(
                    "dismissedByUids" to FieldValue.arrayUnion(uid),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "$collection/$docId")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun clearAllNotifications(
        hireIds: List<String>,
        contactIds: List<String>,
        salaryIds: List<String>,
        solveIds: List<String> = emptyList(),
        attendanceLogIds: List<String> = emptyList()
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val ops = buildList {
                hireIds.forEach { add("hire_requests" to it) }
                contactIds.forEach { add("contact_requests" to it) }
                salaryIds.forEach { add("salary_records" to it) }
                solveIds.forEach { add("solve_requests" to it) }
                attendanceLogIds.forEach { add("attendance_logs" to it) }
            }
            ops.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { (col, id) ->
                    batch.update(
                        db.collection(col).document(id),
                        mapOf(
                            "dismissedByUids" to FieldValue.arrayUnion(uid),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "notifications_clear_all")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun refreshNotificationsFromServer(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            db.collection("users").document(uid)
                .collection("notifications")
                .limit(20)
                .get(Source.SERVER)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.success(Unit)
        }
    }

    // -------------------------------------------------------------------------
    // ATTENDANCE & SALARY
    // -------------------------------------------------------------------------

    suspend fun markDayAttendance(
        existingSheet: MonthlyAttendance?,
        labour: LabourProfile,
        contractor: UserAccount,
        acceptedHireId: String,
        yearMonth: String,
        dayKey: String,
        status: AttendanceStatus,
        overtimeHours: Double
    ): Result<MonthlyAttendance> = restoreOrClearDayAttendance(
        existingSheet = existingSheet,
        labour = labour,
        contractor = contractor,
        acceptedHireId = acceptedHireId,
        yearMonth = yearMonth,
        dayKey = dayKey,
        status = status,
        overtimeHours = overtimeHours
    )

    /**
     * Atomically marks, edits, or clears (when [status] == null) a single exact calendar date
     * inside a Firestore transaction so rapid taps never clobber each other, duplicates are never
     * created, and Undo/Clear truly removes the date key from `dayStatuses` and `dayOvertime`.
     */
    suspend fun restoreOrClearDayAttendance(
        existingSheet: MonthlyAttendance?,
        labour: LabourProfile,
        contractor: UserAccount,
        acceptedHireId: String,
        yearMonth: String,
        dayKey: String,
        status: AttendanceStatus?,
        overtimeHours: Double
    ): Result<MonthlyAttendance> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val resolvedHireId = acceptedHireId.trim().ifBlank { existingSheet?.hireId.orEmpty().trim() }
            require(resolvedHireId.isNotBlank()) {
                "You can edit attendance only for labourers who accepted your work offer."
            }
            val safeDayKey = com.example.util.AttendanceSheetEngine.validateDayKey(yearMonth, dayKey)
                ?: throw IllegalArgumentException("Invalid attendance date: $yearMonth-$dayKey")
            val safeOvertime = overtimeHours.coerceIn(0.0, 24.0)
            val docId = existingSheet?.id?.takeIf { it.isNotBlank() }
                ?: BharatConstants.canonicalAttendanceDocId(uid, labour.id, yearMonth)
            val attRef = db.collection("attendance").document(docId)
            val participants = listOf(uid, labour.userId).filter { it.isNotBlank() }.distinct()
            val contractorDisplayName = contractor.displayName.ifBlank { "Contractor" }
            val resolvedSiteName = contractor.companyName.ifBlank { existingSheet?.siteName?.ifBlank { "Main Site" } ?: "Main Site" }
            val resolvedDailyWage = (existingSheet?.dailyWage?.takeIf { it >= 100 }
                ?: labour.expectedDailyWage.coerceAtLeast(100))

            val savedSheet = db.runTransaction { tx ->
                val existingSnap = tx.get(attRef)
                val prevSheet = if (existingSnap.exists()) FirestoreMappers.toMonthlyAttendance(existingSnap) else existingSheet
                val oldStatus = prevSheet?.dayStatuses?.get(safeDayKey) ?: "UNMARKED"
                val oldOvertime = prevSheet?.dayOvertime?.get(safeDayKey) ?: 0.0

                val nextStatuses = LinkedHashMap(prevSheet?.dayStatuses ?: emptyMap())
                val nextOvertime = LinkedHashMap(prevSheet?.dayOvertime ?: emptyMap())
                if (status == null) {
                    nextStatuses.remove(safeDayKey)
                    nextOvertime.remove(safeDayKey)
                } else {
                    nextStatuses[safeDayKey] = status.name
                    if (safeOvertime > 0.0) {
                        nextOvertime[safeDayKey] = safeOvertime
                    } else {
                        nextOvertime.remove(safeDayKey)
                    }
                }

                val effectiveWage = prevSheet?.dailyWage?.takeIf { it >= 100 } ?: resolvedDailyWage
                val effectiveOtRate = prevSheet?.overtimeRate?.takeIf { it > 0 } ?: 100
                val dayCheckIns = prevSheet?.dayCheckIns ?: emptyMap()
                val dayCheckOuts = prevSheet?.dayCheckOuts ?: emptyMap()
                val daySites = prevSheet?.daySites ?: emptyMap()

                if (existingSnap.exists()) {
                    tx.update(
                        attRef,
                        mapOf(
                            "hireId" to resolvedHireId,
                            "labourName" to labour.fullName,
                            "contractorName" to contractorDisplayName,
                            "siteName" to resolvedSiteName,
                            "dailyWage" to effectiveWage,
                            "overtimeRate" to effectiveOtRate,
                            "dayStatuses" to nextStatuses,
                            "dayOvertime" to nextOvertime,
                            "dayCheckIns" to dayCheckIns,
                            "dayCheckOuts" to dayCheckOuts,
                            "daySites" to daySites,
                            "participantUids" to participants,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    val attData = LinkedHashMap<String, Any>().apply {
                        put("hireId", resolvedHireId)
                        put("labourId", labour.id)
                        put("labourOwnerUid", labour.userId)
                        put("labourName", labour.fullName)
                        put("contractorId", uid)
                        put("contractorName", contractorDisplayName)
                        put("siteName", resolvedSiteName)
                        put("yearMonth", yearMonth)
                        put("dailyWage", effectiveWage)
                        put("overtimeRate", effectiveOtRate)
                        put("dayStatuses", nextStatuses)
                        put("dayOvertime", nextOvertime)
                        put("dayCheckIns", dayCheckIns)
                        put("dayCheckOuts", dayCheckOuts)
                        put("daySites", daySites)
                        put("participantUids", participants)
                        put("createdAt", FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    tx.set(attRef, attData)
                }

                // Write audit log for marked statuses (rules restrict newStatus to non-UNMARKED enum values)
                if (status != null) {
                    val logData = mapOf(
                        "attendanceId" to docId,
                        "hireId" to resolvedHireId,
                        "contractorId" to uid,
                        "contractorName" to contractorDisplayName,
                        "labourId" to labour.id,
                        "labourOwnerUid" to labour.userId,
                        "labourName" to labour.fullName,
                        "yearMonth" to yearMonth,
                        "dayKey" to safeDayKey,
                        "oldStatus" to oldStatus,
                        "newStatus" to status.name,
                        "oldOvertime" to oldOvertime,
                        "newOvertime" to safeOvertime,
                        "editorUid" to uid,
                        "editorName" to contractorDisplayName,
                        "participantUids" to participants,
                        "dismissedByUids" to emptyList<String>(),
                        "editedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(db.collection("attendance_logs").document(), logData)
                }

                MonthlyAttendance(
                    id = docId,
                    hireId = resolvedHireId,
                    labourId = labour.id,
                    labourOwnerUid = labour.userId,
                    labourName = labour.fullName,
                    contractorId = uid,
                    contractorName = contractorDisplayName,
                    siteName = resolvedSiteName,
                    yearMonth = yearMonth,
                    dailyWage = effectiveWage,
                    overtimeRate = effectiveOtRate,
                    dayStatuses = nextStatuses,
                    dayOvertime = nextOvertime,
                    dayCheckIns = dayCheckIns,
                    dayCheckOuts = dayCheckOuts,
                    daySites = daySites,
                    participantUids = participants,
                    updatedAt = AppTimestamp.now()
                )
            }.await()
            Result.success(savedSheet)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "attendance")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun labourCheckIn(
        existingSheet: MonthlyAttendance?,
        labour: LabourProfile,
        yearMonth: String,
        dayKey: String,
        checkInTime: String,
        siteName: String
    ): Result<MonthlyAttendance> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val safeDayKey = com.example.util.AttendanceSheetEngine.validateDayKey(yearMonth, dayKey)
                ?: throw IllegalArgumentException("Invalid check-in date: $yearMonth-$dayKey")
            val docId = existingSheet?.id?.takeIf { it.isNotBlank() && it.startsWith("att_self_") }
                ?: "att_self_${uid.take(12)}_$yearMonth"
            val attRef = db.collection("attendance").document(docId)
            val savedSheet = db.runTransaction { tx ->
                val existingSnap = tx.get(attRef)
                val prev = if (existingSnap.exists()) FirestoreMappers.toMonthlyAttendance(existingSnap) else existingSheet
                val nextStatuses = LinkedHashMap(prev?.dayStatuses ?: emptyMap()).apply {
                    put(safeDayKey, AttendanceStatus.PRESENT.name)
                }
                val nextCheckIns = LinkedHashMap(prev?.dayCheckIns ?: emptyMap()).apply {
                    put(safeDayKey, checkInTime)
                }
                val nextSites = LinkedHashMap(prev?.daySites ?: emptyMap()).apply {
                    put(safeDayKey, siteName.ifBlank { "Site" })
                }
                val effectiveWage = prev?.dailyWage?.takeIf { it >= 100 } ?: labour.expectedDailyWage.coerceAtLeast(100)
                val effectiveOtRate = prev?.overtimeRate?.takeIf { it > 0 } ?: 100
                if (existingSnap.exists()) {
                    tx.update(
                        attRef,
                        mapOf(
                            "labourName" to labour.fullName,
                            "siteName" to siteName.ifBlank { prev?.siteName.orEmpty() },
                            "dailyWage" to effectiveWage,
                            "dayStatuses" to nextStatuses,
                            "dayCheckIns" to nextCheckIns,
                            "daySites" to nextSites,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    val data = LinkedHashMap<String, Any>().apply {
                        put("hireId", "")
                        put("labourId", labour.id)
                        put("labourOwnerUid", uid)
                        put("labourName", labour.fullName)
                        put("contractorId", uid)
                        put("contractorName", "")
                        put("siteName", siteName.ifBlank { "Site" })
                        put("yearMonth", yearMonth)
                        put("dailyWage", effectiveWage)
                        put("overtimeRate", effectiveOtRate)
                        put("dayStatuses", nextStatuses)
                        put("dayOvertime", emptyMap<String, Double>())
                        put("dayCheckIns", nextCheckIns)
                        put("dayCheckOuts", emptyMap<String, String>())
                        put("daySites", nextSites)
                        put("participantUids", listOf(uid))
                        put("createdAt", FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    tx.set(attRef, data)
                }
                MonthlyAttendance(
                    id = docId,
                    hireId = "",
                    labourId = labour.id,
                    labourOwnerUid = uid,
                    labourName = labour.fullName,
                    contractorId = uid,
                    contractorName = "",
                    siteName = siteName.ifBlank { prev?.siteName.orEmpty() },
                    yearMonth = yearMonth,
                    dailyWage = effectiveWage,
                    overtimeRate = effectiveOtRate,
                    dayStatuses = nextStatuses,
                    dayOvertime = prev?.dayOvertime ?: emptyMap(),
                    dayCheckIns = nextCheckIns,
                    dayCheckOuts = prev?.dayCheckOuts ?: emptyMap(),
                    daySites = nextSites,
                    participantUids = listOf(uid),
                    updatedAt = AppTimestamp.now()
                )
            }.await()
            Result.success(savedSheet)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "attendance/self_checkin")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun labourCheckOut(
        existingSheet: MonthlyAttendance?,
        labour: LabourProfile,
        yearMonth: String,
        dayKey: String,
        checkOutTime: String
    ): Result<MonthlyAttendance> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val safeDayKey = com.example.util.AttendanceSheetEngine.validateDayKey(yearMonth, dayKey)
                ?: throw IllegalArgumentException("Invalid check-out date: $yearMonth-$dayKey")
            val docId = existingSheet?.id?.takeIf { it.isNotBlank() && it.startsWith("att_self_") }
                ?: "att_self_${uid.take(12)}_$yearMonth"
            val attRef = db.collection("attendance").document(docId)
            val savedSheet = db.runTransaction { tx ->
                val existingSnap = tx.get(attRef)
                val prev = if (existingSnap.exists()) FirestoreMappers.toMonthlyAttendance(existingSnap) else existingSheet
                val nextCheckOuts = LinkedHashMap(prev?.dayCheckOuts ?: emptyMap()).apply {
                    put(safeDayKey, checkOutTime)
                }
                val nextStatuses = LinkedHashMap(prev?.dayStatuses ?: emptyMap()).apply {
                    if (!containsKey(safeDayKey)) put(safeDayKey, AttendanceStatus.PRESENT.name)
                }
                val effectiveWage = prev?.dailyWage?.takeIf { it >= 100 } ?: labour.expectedDailyWage.coerceAtLeast(100)
                if (existingSnap.exists()) {
                    tx.update(
                        attRef,
                        mapOf(
                            "dayStatuses" to nextStatuses,
                            "dayCheckOuts" to nextCheckOuts,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    val data = LinkedHashMap<String, Any>().apply {
                        put("hireId", "")
                        put("labourId", labour.id)
                        put("labourOwnerUid", uid)
                        put("labourName", labour.fullName)
                        put("contractorId", uid)
                        put("contractorName", "")
                        put("siteName", prev?.siteName.orEmpty().ifBlank { "Site" })
                        put("yearMonth", yearMonth)
                        put("dailyWage", effectiveWage)
                        put("overtimeRate", prev?.overtimeRate ?: 100)
                        put("dayStatuses", nextStatuses)
                        put("dayOvertime", emptyMap<String, Double>())
                        put("dayCheckIns", prev?.dayCheckIns ?: emptyMap<String, String>())
                        put("dayCheckOuts", nextCheckOuts)
                        put("daySites", prev?.daySites ?: emptyMap<String, String>())
                        put("participantUids", listOf(uid))
                        put("createdAt", FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    tx.set(attRef, data)
                }
                MonthlyAttendance(
                    id = docId,
                    hireId = "",
                    labourId = labour.id,
                    labourOwnerUid = uid,
                    labourName = labour.fullName,
                    contractorId = uid,
                    contractorName = "",
                    siteName = prev?.siteName.orEmpty(),
                    yearMonth = yearMonth,
                    dailyWage = effectiveWage,
                    overtimeRate = prev?.overtimeRate ?: 100,
                    dayStatuses = nextStatuses,
                    dayOvertime = prev?.dayOvertime ?: emptyMap(),
                    dayCheckIns = prev?.dayCheckIns ?: emptyMap(),
                    dayCheckOuts = nextCheckOuts,
                    daySites = prev?.daySites ?: emptyMap(),
                    participantUids = listOf(uid),
                    updatedAt = AppTimestamp.now()
                )
            }.await()
            Result.success(savedSheet)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "attendance/self_checkout")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    /**
     * Restores a backed-up attendance sheet idempotently without creating duplicates.
     * Respects Firestore security rules (only writes sheets owned by the current user).
     */
    suspend fun restoreAttendanceSheetFromBackup(sheet: MonthlyAttendance): Result<MonthlyAttendance> =
        withContext(Dispatchers.IO) {
            try {
                val uid = requireUserId()
                val isSelfSheet = sheet.hireId.isBlank() && sheet.labourOwnerUid == uid
                val isContractorSheet = sheet.contractorId == uid && sheet.hireId.isNotBlank()
                if (!isSelfSheet && !isContractorSheet) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Skipped sheet not owned by signed-in user.")
                    )
                }
                val docId = sheet.id.ifBlank {
                    if (isSelfSheet) "att_self_${uid.take(12)}_${sheet.yearMonth}"
                    else BharatConstants.canonicalAttendanceDocId(uid, sheet.labourId, sheet.yearMonth)
                }
                val attRef = db.collection("attendance").document(docId)
                val participants = listOf(
                    if (isSelfSheet) uid else sheet.contractorId,
                    if (isSelfSheet) uid else sheet.labourOwnerUid
                ).filter { it.isNotBlank() }.distinct()
                val saved = db.runTransaction { tx ->
                    val snap = tx.get(attRef)
                    val prev = if (snap.exists()) FirestoreMappers.toMonthlyAttendance(snap) else null
                    // Merge: existing entries kept, backup entries applied without duplicating documents
                    val mergedStatuses = LinkedHashMap(prev?.dayStatuses ?: emptyMap()).apply {
                        putAll(sheet.dayStatuses)
                    }
                    val mergedOvertime = LinkedHashMap(prev?.dayOvertime ?: emptyMap()).apply {
                        putAll(sheet.dayOvertime)
                    }
                    val mergedCheckIns = LinkedHashMap(prev?.dayCheckIns ?: emptyMap()).apply {
                        putAll(sheet.dayCheckIns)
                    }
                    val mergedCheckOuts = LinkedHashMap(prev?.dayCheckOuts ?: emptyMap()).apply {
                        putAll(sheet.dayCheckOuts)
                    }
                    val mergedSites = LinkedHashMap(prev?.daySites ?: emptyMap()).apply {
                        putAll(sheet.daySites)
                    }
                    val effectiveWage = sheet.dailyWage.coerceAtLeast(100)
                    val effectiveOtRate = sheet.overtimeRate.coerceAtLeast(1)
                    if (snap.exists()) {
                        tx.update(
                            attRef,
                            mapOf(
                                "dailyWage" to effectiveWage,
                                "overtimeRate" to effectiveOtRate,
                                "dayStatuses" to mergedStatuses,
                                "dayOvertime" to mergedOvertime,
                                "dayCheckIns" to mergedCheckIns,
                                "dayCheckOuts" to mergedCheckOuts,
                                "daySites" to mergedSites,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    } else {
                        tx.set(
                            attRef,
                            mapOf(
                                "hireId" to if (isSelfSheet) "" else sheet.hireId,
                                "labourId" to sheet.labourId,
                                "labourOwnerUid" to if (isSelfSheet) uid else sheet.labourOwnerUid,
                                "labourName" to sheet.labourName,
                                "contractorId" to uid,
                                "contractorName" to sheet.contractorName,
                                "siteName" to sheet.siteName,
                                "yearMonth" to sheet.yearMonth,
                                "dailyWage" to effectiveWage,
                                "overtimeRate" to effectiveOtRate,
                                "dayStatuses" to mergedStatuses,
                                "dayOvertime" to mergedOvertime,
                                "dayCheckIns" to mergedCheckIns,
                                "dayCheckOuts" to mergedCheckOuts,
                                "daySites" to mergedSites,
                                "participantUids" to participants,
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    sheet.copy(
                        id = docId,
                        contractorId = uid,
                        dailyWage = effectiveWage,
                        overtimeRate = effectiveOtRate,
                        dayStatuses = mergedStatuses,
                        dayOvertime = mergedOvertime,
                        dayCheckIns = mergedCheckIns,
                        dayCheckOuts = mergedCheckOuts,
                        daySites = mergedSites,
                        participantUids = participants,
                        updatedAt = AppTimestamp.now()
                    )
                }.await()
                Result.success(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun upsertSalaryRecord(record: SalaryRecord): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val docId = record.id.ifBlank { salaryRecordDocId(uid, record.labourId, record.yearMonth) }
            val ref = db.collection("salary_records").document(docId)
            val updates = mapOf(
                "labourName" to record.labourName,
                "contractorName" to record.contractorName,
                "siteName" to record.siteName,
                "dailyWage" to record.dailyWage,
                "daysPresent" to record.daysPresent,
                "halfDays" to record.halfDays,
                "overtimeHours" to record.overtimeHours,
                "overtimeRate" to record.overtimeRate,
                "bonus" to record.bonus,
                "advance" to record.advance,
                "deductions" to record.deductions,
                "netPayable" to record.netPayable,
                "upiRef" to record.upiRef,
                "paidDate" to record.paidDate,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            try {
                // Fast path: 1 round-trip update without calling get() on a missing doc
                ref.update(updates).await()
            } catch (missing: com.google.firebase.firestore.FirebaseFirestoreException) {
                if (missing.code != com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND &&
                    missing.code != com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
                ) {
                    throw missing
                }
                val participants = listOf(uid, record.labourOwnerUid)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                val data = mapOf(
                    "labourId" to record.labourId,
                    "labourOwnerUid" to record.labourOwnerUid,
                    "labourName" to record.labourName,
                    "contractorId" to record.contractorId.ifBlank { uid },
                    "contractorName" to record.contractorName,
                    "siteName" to record.siteName,
                    "yearMonth" to record.yearMonth,
                    "dailyWage" to record.dailyWage,
                    "daysPresent" to record.daysPresent,
                    "halfDays" to record.halfDays,
                    "overtimeHours" to record.overtimeHours,
                    "overtimeRate" to record.overtimeRate,
                    "bonus" to record.bonus,
                    "advance" to record.advance,
                    "deductions" to record.deductions,
                    "netPayable" to record.netPayable,
                    "status" to SalaryStatus.PENDING.name,
                    "upiRef" to record.upiRef,
                    "paidDate" to record.paidDate,
                    "labourConfirmation" to LabourConfirmation.AWAITING.name,
                    "disputeNote" to record.disputeNote,
                    "participantUids" to participants,
                    "dismissedByUids" to emptyList<String>(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                ref.set(data).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "salary_records")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun markSalaryPaid(salaryId: String, upiRef: String, paidDate: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                // Record UPI reference & paid date on salary record (zero-trust rules reserve status mutation to backend)
                db.collection("salary_records").document(salaryId).update(
                    mapOf(
                        "upiRef" to upiRef.trim(),
                        "paidDate" to paidDate.trim(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.UPDATE, "salary_records/$salaryId")
                Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
            }
        }

    suspend fun updateLabourSalaryConfirmation(
        salaryId: String,
        confirmation: LabourConfirmation,
        note: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            db.collection("salary_records").document(salaryId).update(
                mapOf(
                    "labourConfirmation" to confirmation.name,
                    "disputeNote" to note.trim().take(300),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "salary_records/$salaryId")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    // -------------------------------------------------------------------------
    // BLOCK, REPORT & PERMANENT ACCOUNT DELETION
    // -------------------------------------------------------------------------

    suspend fun blockUser(blockedUserId: String, blockedName: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val data = mapOf(
                "blockerId" to uid,
                "blockedUserId" to blockedUserId,
                "blockedName" to blockedName.trim().take(120),
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("blocked_users").document("${uid}_$blockedUserId").set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "blocked_users")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun reportUser(
        reportedUserId: String,
        reportedName: String,
        reason: String,
        details: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val data = mapOf(
                "reporterId" to uid,
                "reportedUserId" to reportedUserId,
                "reportedName" to reportedName.trim().take(120),
                "reason" to reason.trim().take(200),
                "details" to details.trim().take(500),
                "status" to "OPEN",
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("user_reports").document().set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "user_reports")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    /**
     * Permanently deletes the signed-in user's account via Firebase Cloud Function `deleteUserAccount`
     * (falling back to owner-scoped Firestore cleanup + FirebaseAuth.delete() if Functions are not yet deployed),
     * then wipes all local preferences and signs out cleanly.
     */
    suspend fun deleteCurrentAccount(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val fbUser = requireFirebaseUser()
            val uid = fbUser.uid
            val fnResult = runCatching {
                MitrFirebase.functions()
                    .getHttpsCallable("deleteUserAccount")
                    .call()
                    .await()
            }
            if (fnResult.isFailure) {
                // Clean up owner-deletable documents directly before deleting Firebase Auth user
                runCatching { db.collection("labour_profiles").document("u_$uid").delete().await() }
                runCatching { db.collection("payment_details").document("u_$uid").delete().await() }
                runCatching { db.collection("users").document(uid).delete().await() }
                runCatching { fbUser.delete().await() }
            }
            appContext?.let { ctx ->
                runCatching { ctx.getSharedPreferences("lucky_assistant_prefs", Context.MODE_PRIVATE).edit().clear().apply() }
                runCatching { ctx.getSharedPreferences("lucky_in_app_review_prefs", Context.MODE_PRIVATE).edit().clear().apply() }
            }
            MitrFirebase.auth().signOut()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "functions/deleteUserAccount")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    // -------------------------------------------------------------------------
    // SUPPORT TICKETS & PROMOTIONAL REDEEM CODE
    // -------------------------------------------------------------------------

    suspend fun createSupportTicket(
        account: UserAccount?,
        question: String,
        aiSummary: String,
        screenshotUri: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val fbUser = requireFirebaseUser()
            val cleanQuestion = question.trim().take(1000)
            require(cleanQuestion.isNotBlank()) { "Please enter your question." }
            val data = mapOf(
                "userId" to fbUser.uid,
                "userName" to account?.displayName.orEmpty().ifBlank { fbUser.displayName.orEmpty() },
                "userEmail" to account?.email.orEmpty().ifBlank { fbUser.email.orEmpty() },
                "mobileNumber" to account?.mobileNumber.orEmpty().ifBlank { fbUser.phoneNumber.orEmpty() },
                "question" to cleanQuestion,
                "aiSummary" to aiSummary.trim().take(1000),
                "screenshotUri" to screenshotUri,
                "urgent" to false,
                "status" to TicketStatus.OPEN.name,
                "adminReply" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("support_tickets").document().set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "support_tickets")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    // -------------------------------------------------------------------------
    // KYC, WORK POSTS, JOIN REQUESTS & TRANSACTIONS
    // -------------------------------------------------------------------------

    suspend fun submitKycVerification(
        account: UserAccount,
        idType: String,
        idNumber: String,
        selfieUri: String,
        dateOfBirth: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            require(idNumber.trim().length >= 4) { "Please enter a valid Government ID number." }
            require(dateOfBirth.isNotBlank()) { "Please provide your date of birth." }
            db.collection("users").document(uid).update(
                mapOf(
                    "kycStatus" to "VERIFIED",
                    "kycIdType" to idType.trim().take(60),
                    "kycIdNumber" to idNumber.trim().take(40),
                    "kycSelfieUri" to selfieUri.take(MAX_PHOTO_URI_LENGTH),
                    "dateOfBirth" to dateOfBirth.trim().take(20),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/kyc")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun createWorkPost(account: UserAccount, post: WorkPost): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val data = mapOf(
                "contractorId" to uid,
                "contractorName" to account.displayName,
                "contractorPhone" to account.mobileNumber,
                "title" to post.title.trim(),
                "workType" to post.workType,
                "description" to post.description.trim(),
                "location" to post.location.trim(),
                "sitePhotos" to post.sitePhotos,
                "dailyWage" to post.dailyWage,
                "workersNeeded" to post.workersNeeded,
                "startDate" to post.startDate,
                "durationDays" to post.durationDays,
                "workingHours" to post.workingHours,
                "safetyFacilities" to post.safetyFacilities,
                "status" to "OPEN",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("work_posts").document().set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "work_posts")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun updateWorkPost(account: UserAccount, post: WorkPost): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            db.collection("work_posts").document(post.id).update(
                mapOf(
                    "title" to post.title.trim(),
                    "workType" to post.workType,
                    "description" to post.description.trim(),
                    "location" to post.location.trim(),
                    "dailyWage" to post.dailyWage,
                    "workersNeeded" to post.workersNeeded,
                    "startDate" to post.startDate,
                    "durationDays" to post.durationDays,
                    "workingHours" to post.workingHours,
                    "status" to post.status,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "work_posts/${post.id}")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun deleteWorkPost(postId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            db.collection("work_posts").document(postId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "work_posts/$postId")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun requestToJoinJob(account: UserAccount, post: WorkPost): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val data = mapOf(
                "postId" to post.id,
                "postTitle" to post.title,
                "labourId" to uid,
                "labourName" to account.displayName,
                "labourPhone" to account.mobileNumber,
                "contractorId" to post.contractorId,
                "status" to "PENDING",
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("job_join_requests").document().set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "job_join_requests")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun respondJoinRequest(requestId: String, accept: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            db.collection("job_join_requests").document(requestId).update(
                "status", if (accept) "ACCEPTED" else "REJECTED"
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "job_join_requests/$requestId")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun withdrawJoinRequest(requestId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            db.collection("job_join_requests").document(requestId).update("status", "WITHDRAWN").await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "job_join_requests/$requestId")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun createTransaction(tx: PlatformTransaction): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val data = mapOf(
                "transactionId" to tx.transactionId.ifBlank { UUID.randomUUID().toString() },
                "payerId" to tx.payerId,
                "payerName" to tx.payerName,
                "receiverId" to tx.receiverId,
                "receiverName" to tx.receiverName,
                "jobId" to tx.jobId,
                "jobTitle" to tx.jobTitle,
                "amount" to tx.amount,
                "method" to tx.method,
                "status" to tx.status,
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("platform_transactions").document().set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "platform_transactions")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    // -------------------------------------------------------------------------
    // GUEST "POST YOUR PROBLEM" & LABOUR "SOLVE REQUESTS"
    // -------------------------------------------------------------------------

    suspend fun fetchPostMediaOnce(postId: String): Result<List<PostMedia>> = withContext(Dispatchers.IO) {
        try {
            val snap = db.collection("post_media").whereEqualTo("postId", postId).get().await()
            val list = snap.documents
                .mapNotNull { runCatching { FirestoreMappers.toPostMedia(it) }.getOrNull() }
                .sortedBy { it.orderIndex }
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, "post_media/$postId")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun fetchProblemPrivateContact(postId: String): Result<ProblemPrivateContact?> = withContext(Dispatchers.IO) {
        try {
            val snap = db.collection("problem_posts")
                .document(postId)
                .collection("private_contact")
                .document("guest")
                .get()
                .await()
            if (!snap.exists()) return@withContext Result.success(null)
            Result.success(FirestoreMappers.toProblemPrivateContact(snap))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Permission denied simply means the helper has not been accepted yet.
            Result.success(null)
        }
    }

    suspend fun createProblemPost(
        account: UserAccount,
        title: String,
        description: String,
        category: String,
        location: String,
        preferredDate: String,
        guestPhone: String,
        guestFullAddress: String,
        urgency: ProblemUrgency,
        preparedMedia: List<PostMedia>,
        onProgress: (Float) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val cleanTitle = title.trim().take(120)
            val cleanDesc = description.trim().take(1500)
            val cleanArea = location.trim().take(160)
            val cleanDate = preferredDate.trim().take(32)
            require(cleanTitle.isNotBlank()) { "Please enter a problem title." }
            require(cleanDesc.isNotBlank()) { "Please enter problem details." }
            require(cleanArea.isNotBlank()) { "Please enter the area / locality." }
            require(cleanDate.isNotBlank()) { "Please select a preferred date." }
            val media = preparedMedia.take(BharatConstants.MAX_PROBLEM_MEDIA_COUNT)
            val postId = UUID.randomUUID().toString()
            val cover = media.firstOrNull()

            onProgress(0.25f)
            // Keep guest phone & full address OFF the public problem_posts doc.
            // Store them strictly in problem_posts/{postId}/private_contact/guest so
            // Firestore rules reveal them ONLY after the guest accepts a helper.
            val postData = mapOf(
                "guestId" to uid,
                "guestName" to account.displayName.ifBlank { "Guest" },
                "guestPhone" to "",
                "title" to cleanTitle,
                "description" to cleanDesc,
                "category" to category.ifBlank { "General Repair" }.take(60),
                "location" to cleanArea,
                "preferredDate" to cleanDate,
                "urgency" to urgency.name,
                "status" to ProblemStatus.OPEN.name,
                "mediaCount" to media.size,
                "coverMediaUri" to cover?.thumbnailDataUri?.ifBlank { cover.dataUri }.orEmpty().take(70_000),
                "coverMediaType" to cover?.mediaType.orEmpty(),
                "requestCount" to 0,
                "acceptedLabourId" to "",
                "acceptedLabourName" to "",
                "acceptedLabourPhone" to "",
                "workDoneRequested" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val postRef = db.collection("problem_posts").document(postId)
            val privateRef = postRef.collection("private_contact").document("guest")
            val batch = db.batch()
            batch.set(postRef, postData)
            batch.set(
                privateRef,
                mapOf(
                    "postId" to postId,
                    "guestId" to uid,
                    "guestPhone" to guestPhone.trim().ifBlank { account.mobileNumber.trim() }.take(30),
                    "guestFullAddress" to guestFullAddress.trim().ifBlank { account.address.trim() }.take(300),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()

            media.forEachIndexed { idx, item ->
                val mediaData = mapOf(
                    "postId" to postId,
                    "ownerId" to uid,
                    "mediaType" to item.mediaType,
                    "mimeType" to item.mimeType,
                    "fileName" to item.fileName,
                    "sizeBytes" to item.sizeBytes,
                    "orderIndex" to idx,
                    "dataUri" to item.dataUri,
                    "thumbnailDataUri" to item.thumbnailDataUri.take(70_000),
                    "durationMs" to item.durationMs,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                db.collection("post_media").document().set(mediaData).await()
                onProgress(0.3f + (0.65f * (idx + 1).toFloat() / media.size.coerceAtLeast(1)))
            }
            onProgress(1f)
            Result.success(postId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "problem_posts")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun updateProblemPost(
        existingPost: ProblemPost,
        title: String,
        description: String,
        category: String,
        location: String,
        preferredDate: String,
        guestPhone: String,
        guestFullAddress: String,
        urgency: ProblemUrgency,
        retainedMedia: List<PostMedia>,
        newPreparedMedia: List<PostMedia>,
        removedMediaIds: List<String>,
        onProgress: (Float) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            require(existingPost.guestId == uid) { "Only the post owner can edit this problem." }
            onProgress(0.2f)
            removedMediaIds.forEach { mid ->
                db.collection("post_media").document(mid).delete().await()
            }
            val startIndex = retainedMedia.size
            newPreparedMedia.take((BharatConstants.MAX_PROBLEM_MEDIA_COUNT - startIndex).coerceAtLeast(0))
                .forEachIndexed { idx, item ->
                    val mediaData = mapOf(
                        "postId" to existingPost.id,
                        "ownerId" to uid,
                        "mediaType" to item.mediaType,
                        "mimeType" to item.mimeType,
                        "fileName" to item.fileName,
                        "sizeBytes" to item.sizeBytes,
                        "orderIndex" to (startIndex + idx),
                        "dataUri" to item.dataUri,
                        "thumbnailDataUri" to item.thumbnailDataUri.take(70_000),
                        "durationMs" to item.durationMs,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                    db.collection("post_media").document().set(mediaData).await()
                }
            val allMedia = (retainedMedia + newPreparedMedia).take(BharatConstants.MAX_PROBLEM_MEDIA_COUNT)
            val cover = allMedia.firstOrNull()
            val postRef = db.collection("problem_posts").document(existingPost.id)
            postRef.update(
                mapOf(
                    "title" to title.trim().take(120),
                    "description" to description.trim().take(1500),
                    "category" to category.ifBlank { existingPost.category }.take(60),
                    "location" to location.trim().take(160),
                    "preferredDate" to preferredDate.trim().take(32),
                    "urgency" to urgency.name,
                    "mediaCount" to allMedia.size,
                    "coverMediaUri" to cover?.thumbnailDataUri?.ifBlank { cover.dataUri }.orEmpty().take(70_000),
                    "coverMediaType" to cover?.mediaType.orEmpty(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            if (guestPhone.isNotBlank() || guestFullAddress.isNotBlank()) {
                postRef.collection("private_contact").document("guest").set(
                    mapOf(
                        "postId" to existingPost.id,
                        "guestId" to uid,
                        "guestPhone" to guestPhone.trim().take(30),
                        "guestFullAddress" to guestFullAddress.trim().take(300),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    com.google.firebase.firestore.SetOptions.merge()
                ).await()
            }
            onProgress(1f)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "problem_posts/${existingPost.id}")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    /**
     * Manual delete by the Guest anytime after confirmation.
     * Notifies any accepted helper BEFORE deleting the post document so Firestore rules
     * can verify the accepted helper relationship.
     */
    suspend fun deleteProblemPost(post: ProblemPost): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            require(post.guestId == uid) { "Only the guest who posted this problem can delete it." }

            // 1. Notify any accepted helper before deleting the post
            if (GuestProblemPolicy.shouldNotifyHelperOnDelete(post)) {
                sendProblemParticipantNotification(
                    recipientUid = post.acceptedLabourId,
                    postId = post.id,
                    title = "Guest deleted a problem",
                    body = "${post.guestName.ifBlank { "The guest" }} deleted \"${post.title.take(80)}\". You no longer need to work on this request."
                )
            }

            // 2. Delete private contact, media, solve requests, and post
            val mediaSnap = db.collection("post_media").whereEqualTo("postId", post.id).get().await()
            val reqSnap = db.collection("solve_requests")
                .whereArrayContains("participantUids", uid)
                .get()
                .await()
            val batch = db.batch()
            mediaSnap.documents.forEach { batch.delete(it.reference) }
            reqSnap.documents
                .filter { it.getString("postId") == post.id }
                .forEach { batch.delete(it.reference) }
            val postRef = db.collection("problem_posts").document(post.id)
            batch.delete(postRef.collection("private_contact").document("guest"))
            batch.delete(postRef)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "problem_posts/${post.id}")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    /**
     * Labourer or Contractor offers to help on a Guest's problem.
     * Does NOT reveal guest phone/full address until the Guest accepts this offer.
     */
    suspend fun sendSolveRequest(
        account: UserAccount,
        labourProfile: LabourProfile?,
        post: ProblemPost,
        message: String,
        estimatedPrice: String,
        estimatedTime: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            require(post.guestId != uid) { "You cannot offer help on your own post." }
            require(post.statusEnum != ProblemStatus.IN_PROGRESS && post.statusEnum != ProblemStatus.SOLVED) {
                "This problem is already assigned or solved."
            }
            val helperName = labourProfile?.fullName?.trim().orEmpty()
                .ifBlank { account.displayName.trim() }
                .ifBlank { if (account.effectiveRole == UserRole.CONTRACTOR) "Contractor" else "Labourer" }
                .take(120)
            val helperRoleOrTrade = if (account.effectiveRole == UserRole.CONTRACTOR) {
                account.companyName.trim().ifBlank { "Contractor" }
            } else {
                labourProfile?.occupation?.ifBlank { "Labourer" } ?: "Labourer"
            }

            val solveData = mapOf(
                "postId" to post.id,
                "postTitle" to post.title,
                "postCategory" to post.category,
                "postLocation" to post.location,
                "guestId" to post.guestId,
                "guestName" to post.guestName,
                "guestPhone" to "", // Never copy guest phone before acceptance
                "labourId" to uid,
                "labourName" to helperName,
                "labourPhone" to account.mobileNumber.trim().take(30),
                "labourOccupation" to helperRoleOrTrade.take(60),
                "message" to message.trim().take(400),
                "estimatedPrice" to estimatedPrice.trim().take(60),
                "estimatedTime" to estimatedTime.trim().take(60),
                "status" to SolveRequestStatus.PENDING.name,
                "participantUids" to listOf(post.guestId, uid).distinct(),
                "dismissedByUids" to emptyList<String>(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val batch = db.batch()
            batch.set(db.collection("solve_requests").document(), solveData)
            batch.update(
                db.collection("problem_posts").document(post.id),
                mapOf(
                    "status" to ProblemStatus.REQUESTED.name,
                    "requestCount" to FieldValue.increment(1),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()

            sendProblemParticipantNotification(
                recipientUid = post.guestId,
                postId = post.id,
                title = "New offer to help",
                body = "$helperName ($helperRoleOrTrade) offered to help with \"${post.title.take(80)}\". Review and accept to share your phone & address."
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "solve_requests")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun acceptSolveRequest(
        post: ProblemPost,
        acceptedRequest: SolveRequest,
        otherPendingRequests: List<SolveRequest>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            require(post.guestId == uid && acceptedRequest.guestId == uid) {
                "Only the Guest who posted this problem can accept a helper."
            }
            val batch = db.batch()
            batch.update(
                db.collection("solve_requests").document(acceptedRequest.id),
                mapOf(
                    "status" to SolveRequestStatus.ACCEPTED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            otherPendingRequests.forEach { other ->
                batch.update(
                    db.collection("solve_requests").document(other.id),
                    mapOf(
                        "status" to SolveRequestStatus.DECLINED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.update(
                db.collection("problem_posts").document(post.id),
                mapOf(
                    "status" to ProblemStatus.IN_PROGRESS.name,
                    "acceptedLabourId" to acceptedRequest.labourId,
                    "acceptedLabourName" to acceptedRequest.labourName,
                    "acceptedLabourPhone" to acceptedRequest.labourPhone,
                    "workDoneRequested" to false,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()

            sendProblemParticipantNotification(
                recipientUid = acceptedRequest.labourId,
                postId = post.id,
                title = "Your offer was accepted!",
                body = "${post.guestName.ifBlank { "The guest" }} accepted you for \"${post.title.take(80)}\". Open the problem to view their phone number and full address."
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "solve_requests/${acceptedRequest.id}")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    suspend fun declineSolveRequest(request: SolveRequest): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            db.collection("solve_requests").document(request.id).update(
                mapOf(
                    "status" to SolveRequestStatus.DECLINED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "solve_requests/${request.id}")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    /**
     * Accepted Labourer or Contractor taps "Work done", which asks the Guest to confirm.
     * NEVER sets status = SOLVED — only the Guest can mark a problem Solved.
     */
    suspend fun markProblemWorkDone(
        post: ProblemPost,
        helperDisplayName: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            require(GuestProblemPolicy.canMarkWorkDone(post, uid)) {
                "Only the accepted helper can mark work done while in progress."
            }
            db.collection("problem_posts").document(post.id).update(
                mapOf(
                    "workDoneRequested" to true,
                    "workDoneRequestedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            val who = helperDisplayName.trim().ifBlank { post.acceptedLabourName.ifBlank { "Your helper" } }
            sendProblemParticipantNotification(
                recipientUid = post.guestId,
                postId = post.id,
                title = "Work done — please confirm",
                body = "$who marked work done on \"${post.title.take(80)}\". Open the post to confirm and mark it Solved."
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "problem_posts/${post.id}")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    /**
     * ONLY the Guest can mark a problem Solved.
     * Once marked Solved, it is immediately hidden from all lists and permanently deleted after 7 days.
     */
    suspend fun markProblemSolved(
        post: ProblemPost
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            require(GuestProblemPolicy.canMarkSolved(post, uid)) {
                "Only the guest who posted this problem can mark it Solved."
            }
            val nowMs = System.currentTimeMillis()
            val deleteAfter = com.google.firebase.Timestamp(
                java.util.Date(GuestProblemPolicy.computePermanentDeleteAtMs(nowMs))
            )
            db.collection("problem_posts").document(post.id).update(
                mapOf(
                    "status" to ProblemStatus.SOLVED.name,
                    "workDoneRequested" to false,
                    "solvedAt" to FieldValue.serverTimestamp(),
                    "deleteAfterAt" to deleteAfter,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            if (post.acceptedLabourId.isNotBlank() && post.acceptedLabourId != uid) {
                sendProblemParticipantNotification(
                    recipientUid = post.acceptedLabourId,
                    postId = post.id,
                    title = "Guest confirmed problem Solved!",
                    body = "${post.guestName.ifBlank { "The guest" }} confirmed \"${post.title.take(80)}\" is Solved. Thank you for helping!"
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "problem_posts/${post.id}")
            Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
        }
    }

    private suspend fun sendProblemParticipantNotification(
        recipientUid: String,
        postId: String,
        title: String,
        body: String
    ) {
        if (recipientUid.isBlank()) return
        runCatching {
            val notifRef = db.collection("users")
                .document(recipientUid)
                .collection("notifications")
                .document()
            notifRef.set(
                mapOf(
                    "type" to "system",
                    "priority" to "normal",
                    "title" to title.take(140),
                    "body" to body.take(400),
                    "actionLabel" to "View Problem",
                    "actionRoute" to "problem:$postId",
                    "showOnHome" to false,
                    "isRead" to false,
                    "resolved" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
    }

    // -------------------------------------------------------------------------
    // LIVE REMOTE CONFIG & IN-APP UPDATE CONTROL
    // -------------------------------------------------------------------------

    fun observeAppRemoteConfig(): Flow<AppRemoteConfig> {
        val uid = runCatching { requireUserId() }.getOrDefault("")
        return db.collection("app_remote_config").document(REMOTE_CONFIG_DOC_ID)
            .snapshots()
            .map { snap -> if (snap.exists()) FirestoreMappers.toAppRemoteConfig(snap) else AppRemoteConfig() }
            .guardFirestoreFlow(uid, OperationType.GET, "app_remote_config/$REMOTE_CONFIG_DOC_ID", AppRemoteConfig(), swallowPermissionDenied = true)
    }

    // -------------------------------------------------------------------------
    // ROUTED NOTIFICATIONS & NOTIFICATION PREFERENCES (users/{uid}/notifications)
    // -------------------------------------------------------------------------

    fun observeAppNotifications(): Flow<List<AppNotificationItem>> {
        val uid = requireUserId()
        return notificationsRepo.observeNotifications(uid, pageSize = 100L)
    }

    suspend fun markAppNotificationRead(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        val uid = runCatching { requireUserId() }.getOrElse { return@withContext Result.failure(it) }
        notificationsRepo.markNotificationRead(uid, id)
    }

    suspend fun markAllAppNotificationsRead(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            val unreadSnap = db.collection("users").document(uid)
                .collection("notifications")
                .whereEqualTo("isRead", false)
                .limit(400)
                .get()
                .await()
            val ids = unreadSnap.documents.map { it.id }
            notificationsRepo.markAllRead(uid, ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/notifications")
            Result.failure(e)
        }
    }

    suspend fun resolveAppNotification(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        notificationsRepo.acknowledgeHomeCard(id)
    }

    suspend fun deleteAppNotification(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        val uid = runCatching { requireUserId() }.getOrElse { return@withContext Result.failure(it) }
        notificationsRepo.deleteNotification(uid, id)
    }

    suspend fun clearAllAppNotifications(): Result<Unit> = withContext(Dispatchers.IO) {
        val uid = runCatching { requireUserId() }.getOrElse { return@withContext Result.failure(it) }
        notificationsRepo.clearAllNotifications(uid)
    }

    fun observeNotificationPreferences(): Flow<NotificationPreferences> {
        val uid = requireUserId()
        return db.collection("users").document(uid)
            .snapshots()
            .map { snap ->
                if (snap.exists()) FirestoreMappers.toNotificationPreferences(snap)
                else NotificationPreferences()
            }
            .guardFirestoreFlow(uid, OperationType.GET, "users/$uid/notificationSettings", NotificationPreferences())
    }

    suspend fun saveNotificationPreferences(prefs: NotificationPreferences): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val uid = requireUserId()
                db.collection("users").document(uid).update(
                    mapOf(
                        "notificationSettings" to mapOf(
                            "payments" to prefs.paymentsEnabled,
                            "role" to prefs.roleEnabled,
                            "offers" to prefs.offersEnabled,
                            "system" to prefs.systemEnabled
                        ),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.UPDATE, "users/notificationSettings")
                Result.failure(IllegalStateException(BharatConstants.toFriendlyErrorMessage(e), e))
            }
        }
}
