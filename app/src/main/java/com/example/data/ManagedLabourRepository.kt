package com.example.data

import android.content.Context
import com.example.firebase.MitrFirebase
import com.example.util.AppDomainException
import com.example.util.AppErrorCode
import com.example.util.AppLogger
import com.example.util.ResilientActionExecutor
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

data class ManagedProfilesPage(
    val items: List<ManagedLabourProfile>,
    val lastSnapshot: DocumentSnapshot?,
    val hasMore: Boolean
)

/**
 * Quota-friendly Firestore repository for Contractor-created managed labour profiles (`laborProfiles`),
 * private contact protection (`laborProfiles/{id}/private/contact`), separate photo storage
 * (`laborProfiles/{id}/media/photo`), duplicate phone blocking (`laborProfilePhones/{phoneHash}`),
 * and atomic hire requests (`hireRequests/{profileId}_{requesterUid}`).
 */
class ManagedLabourRepository(context: Context) {

    private val appContext = context.applicationContext
    private fun db(): FirebaseFirestore = MitrFirebase.firestore(appContext)

    companion object {
        private const val TAG = "ManagedLabourRepo"
        const val PAGE_SIZE = 15L

        fun normalizePhone10ToE164(raw: String): String {
            val digits = raw.filter { it.isDigit() }
            return if (digits.length == 10) "+91$digits" else "+$digits"
        }

        fun hashPhoneForIndex(rawMobile: String): String {
            val normalized = normalizePhone10ToE164(rawMobile)
            val input = "labor_profile_phone_v1:${normalized.lowercase()}"
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }

    /**
     * Real-time observer of managed labour profiles listed as available for other contractors
     * (bounded to [limit] to respect Firestore quotas).
     */
    fun observeAvailableManagedProfiles(limit: Long = 50L): Flow<List<ManagedLabourProfile>> = callbackFlow {
        val reg = db().collection("laborProfiles")
            .whereEqualTo("availableForOtherContractors", true)
            .limit(limit)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    AppLogger.w(TAG, "observeAvailableManagedProfiles error: ${err.message}")
                    return@addSnapshotListener
                }
                val list = snap?.documents.orEmpty()
                    .map { mapManagedProfile(it) }
                    .sortedByDescending { it.createdAtMs }
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    /**
     * Real-time observer for incoming + outgoing managed hire requests for the signed-in contractor.
     */
    fun observeMyHireRequests(uid: String): Flow<List<ManagedHireRequest>> = callbackFlow {
        if (uid.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        var incomingDocs: List<ManagedHireRequest> = emptyList()
        var outgoingDocs: List<ManagedHireRequest> = emptyList()

        fun emitMerged() {
            val merged = (incomingDocs + outgoingDocs)
                .distinctBy { it.id }
                .sortedByDescending { it.createdAtMs }
            trySend(merged)
        }

        val regIn = db().collection("hireRequests")
            .whereEqualTo("creatorUid", uid)
            .limit(40)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    AppLogger.w(TAG, "observeMyHireRequests incoming error: ${err.message}")
                    return@addSnapshotListener
                }
                incomingDocs = snap?.documents.orEmpty().map { mapHireRequest(it) }
                emitMerged()
            }

        val regOut = db().collection("hireRequests")
            .whereEqualTo("requesterUid", uid)
            .limit(40)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    AppLogger.w(TAG, "observeMyHireRequests outgoing error: ${err.message}")
                    return@addSnapshotListener
                }
                outgoingDocs = snap?.documents.orEmpty().map { mapHireRequest(it) }
                emitMerged()
            }

        awaitClose {
            regIn.remove()
            regOut.remove()
        }
    }

    /**
     * Paginated list fetch (15 items per page) — keeps full photos out of list queries.
     */
    suspend fun fetchManagedProfilesPage(
        lastSnapshot: DocumentSnapshot? = null,
        pageSize: Long = PAGE_SIZE
    ): Result<ManagedProfilesPage> = runCatching {
        ResilientActionExecutor.execute(actionName = "fetchManagedProfilesPage", maxNetworkRetries = 2) {
            var query = db().collection("laborProfiles")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(pageSize)
            if (lastSnapshot != null) {
                query = query.startAfter(lastSnapshot)
            }
            val snap = query.get().await()
            val items = snap.documents.map { mapManagedProfile(it) }
            ManagedProfilesPage(
                items = items,
                lastSnapshot = snap.documents.lastOrNull(),
                hasMore = snap.documents.size >= pageSize.toInt()
            )
        }
    }

    /**
     * Creates a managed worker profile + private contact + separate 512px photo doc + duplicate phone guard.
     */
    suspend fun createManagedProfile(
        creatorUid: String,
        creatorName: String,
        name: String,
        age: Int,
        occupation: String,
        occupations: List<String> = emptyList(),
        skillLevel: String = SkillLevel.SKILLED.storageValue,
        mobile: String,
        upiId: String,
        thumbnailDataUrl: String,
        fullPhotoDataUrl: String,
        permissionConfirmed: Boolean,
        availableForOtherContractors: Boolean = true,
        contactPublicConsent: Boolean = false,
        dailyWage: Int = 600,
        location: String = ""
    ): Result<ManagedLabourProfile> = runCatching {
        ResilientActionExecutor.execute(actionName = "createManagedProfile", maxNetworkRetries = 2) {
            val rawDigits = mobile.filter { it.isDigit() }
            val cleanDigits = if (rawDigits.length == 12 && rawDigits.startsWith("91")) rawDigits.drop(2) else rawDigits
            require(cleanDigits.length == 10) { "Enter a valid 10-digit mobile number." }
            require(age in 18..90) { "Worker age must be 18 or older." }
            require(permissionConfirmed) { "Worker permission is required." }
            val resolvedSkill = SkillLevel.fromStorage(skillLevel)
            require(resolvedSkill != SkillLevel.UNSPECIFIED) { "Select a skill level (Unskilled or Skilled)." }

            val normalizedOccs = occupations
                .ifEmpty { listOf(occupation) }
                .map { OccupationCatalog.canonicalize(it) }
                .filter { it.isNotBlank() }
                .distinct()
            require(normalizedOccs.isNotEmpty()) { "Select at least one occupation." }

            val phoneHash = hashPhoneForIndex(cleanDigits)
            val phoneIdxRef = db().collection("laborProfilePhones").document(phoneHash)
            val profileRef = db().collection("laborProfiles").document()
            val profileId = profileRef.id
            val localNowMs = System.currentTimeMillis()
            val safeWage = dailyWage.coerceIn(100, 50_000)

            db().runTransaction { tx ->
                val existingPhone = tx.get(phoneIdxRef)
                if (existingPhone.exists()) {
                    throw AppDomainException(
                        AppErrorCode.VALIDATION_ERROR,
                        "A worker profile with this mobile number already exists."
                    )
                }
                val serverNow = FieldValue.serverTimestamp()
                tx.set(
                    phoneIdxRef,
                    mapOf(
                        "createdBy" to creatorUid,
                        "profileId" to profileId,
                        "claimedByUid" to "",
                        "createdAt" to serverNow
                    )
                )
                tx.set(
                    profileRef,
                    mapOf(
                        "name" to name.trim(),
                        "age" to age,
                        "occupation" to normalizedOccs.first(),
                        "occupations" to normalizedOccs,
                        "skillLevel" to resolvedSkill.storageValue,
                        "thumbnail" to thumbnailDataUrl,
                        "badge" to "Added by contractor",
                        "createdBy" to creatorUid,
                        "creatorName" to creatorName.trim(),
                        "isManaged" to true,
                        "claimedByUid" to "",
                        "phoneHash" to phoneHash,
                        "permissionConfirmed" to true,
                        "availableForOtherContractors" to availableForOtherContractors,
                        "contactPublicConsent" to contactPublicConsent,
                        "isBusy" to false,
                        "hiredByContractorId" to "",
                        "hiredByContractorName" to "",
                        "currentHireRequestId" to "",
                        "dailyWage" to safeWage,
                        "location" to location.trim().take(160),
                        "createdAt" to serverNow,
                        "updatedAt" to serverNow
                    )
                )
                tx.set(
                    profileRef.collection("private").document("contact"),
                    mapOf(
                        "createdBy" to creatorUid,
                        "mobile" to cleanDigits,
                        "upiId" to upiId.trim(),
                        "updatedAt" to serverNow
                    )
                )
                if (fullPhotoDataUrl.isNotBlank()) {
                    tx.set(
                        profileRef.collection("media").document("photo"),
                        mapOf(
                            "createdBy" to creatorUid,
                            "photoDataUrl" to fullPhotoDataUrl,
                            "updatedAt" to serverNow
                        )
                    )
                }
                Unit
            }.await()

            ManagedLabourProfile(
                id = profileId,
                name = name.trim(),
                age = age,
                occupation = normalizedOccs.first(),
                occupations = normalizedOccs,
                skillLevel = resolvedSkill.storageValue,
                thumbnail = thumbnailDataUrl,
                badge = "Added by contractor",
                createdBy = creatorUid,
                creatorName = creatorName.trim(),
                isManaged = true,
                claimedByUid = "",
                phoneHash = phoneHash,
                permissionConfirmed = true,
                availableForOtherContractors = availableForOtherContractors,
                contactPublicConsent = contactPublicConsent,
                isBusy = false,
                dailyWage = safeWage,
                location = location.trim().take(160),
                createdAtMs = localNowMs,
                updatedAtMs = localNowMs
            )
        }
    }

    /**
     * Creator-only edit for managed worker profile, private contact, and optional updated photo.
     */
    suspend fun updateManagedProfile(
        profileId: String,
        creatorUid: String,
        name: String,
        age: Int,
        occupation: String,
        occupations: List<String> = emptyList(),
        skillLevel: String = SkillLevel.SKILLED.storageValue,
        mobile: String,
        upiId: String,
        thumbnailDataUrl: String?,
        fullPhotoDataUrl: String?,
        availableForOtherContractors: Boolean? = null,
        contactPublicConsent: Boolean? = null,
        dailyWage: Int? = null,
        location: String? = null
    ): Result<Unit> = runCatching {
        ResilientActionExecutor.execute(actionName = "updateManagedProfile($profileId)", maxNetworkRetries = 2) {
            val normalizedOccs = occupations
                .ifEmpty { listOf(occupation) }
                .map { OccupationCatalog.canonicalize(it) }
                .filter { it.isNotBlank() }
                .distinct()
            val profileRef = db().collection("laborProfiles").document(profileId)
            val serverNow = FieldValue.serverTimestamp()
            val batch = db().batch()
            val updates = mutableMapOf<String, Any>(
                "name" to name.trim(),
                "age" to age,
                "occupation" to (normalizedOccs.firstOrNull() ?: occupation.trim()),
                "occupations" to normalizedOccs,
                "updatedAt" to serverNow
            )
            if (SkillLevel.fromStorage(skillLevel) != SkillLevel.UNSPECIFIED) {
                updates["skillLevel"] = SkillLevel.fromStorage(skillLevel).storageValue
            }
            availableForOtherContractors?.let { updates["availableForOtherContractors"] = it }
            contactPublicConsent?.let { updates["contactPublicConsent"] = it }
            dailyWage?.let { updates["dailyWage"] = it.coerceIn(100, 50_000) }
            location?.let { updates["location"] = it.trim().take(160) }
            if (!thumbnailDataUrl.isNullOrBlank()) {
                updates["thumbnail"] = thumbnailDataUrl
            }
            batch.update(profileRef, updates)
            val rawDigits = mobile.filter { it.isDigit() }
            val cleanDigits = if (rawDigits.length == 12 && rawDigits.startsWith("91")) rawDigits.drop(2) else rawDigits
            if (cleanDigits.length == 10) {
                batch.set(
                    profileRef.collection("private").document("contact"),
                    mapOf(
                        "createdBy" to creatorUid,
                        "mobile" to cleanDigits,
                        "upiId" to upiId.trim(),
                        "updatedAt" to serverNow
                    )
                )
            }
            if (!fullPhotoDataUrl.isNullOrBlank()) {
                batch.set(
                    profileRef.collection("media").document("photo"),
                    mapOf(
                        "createdBy" to creatorUid,
                        "photoDataUrl" to fullPhotoDataUrl,
                        "updatedAt" to serverNow
                    )
                )
            }
            batch.commit().await()
        }
    }

    /**
     * Allows the creator contractor to toggle outside availability or revoke contact-sharing consent anytime.
     */
    suspend fun updateAvailabilityAndConsent(
        profileId: String,
        availableForOtherContractors: Boolean? = null,
        contactPublicConsent: Boolean? = null,
        clearBusyStatus: Boolean = false
    ): Result<Unit> = runCatching {
        ResilientActionExecutor.execute(actionName = "updateAvailabilityAndConsent($profileId)", maxNetworkRetries = 2) {
            val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            availableForOtherContractors?.let { updates["availableForOtherContractors"] = it }
            contactPublicConsent?.let { updates["contactPublicConsent"] = it }
            if (clearBusyStatus) {
                updates["isBusy"] = false
                updates["hiredByContractorId"] = ""
                updates["hiredByContractorName"] = ""
                updates["currentHireRequestId"] = ""
            }
            db().collection("laborProfiles").document(profileId).update(updates).await()
        }
    }

    /**
     * Creator-only delete of managed worker profile + private contact + photo + phone index.
     */
    suspend fun deleteManagedProfile(profile: ManagedLabourProfile): Result<Unit> = runCatching {
        ResilientActionExecutor.execute(actionName = "deleteManagedProfile(${profile.id})", maxNetworkRetries = 2) {
            val profileRef = db().collection("laborProfiles").document(profile.id)
            val batch = db().batch()
            batch.delete(profileRef.collection("private").document("contact"))
            batch.delete(profileRef.collection("media").document("photo"))
            if (profile.phoneHash.isNotBlank()) {
                batch.delete(db().collection("laborProfilePhones").document(profile.phoneHash))
            }
            batch.delete(profileRef)
            batch.commit().await()
        }
    }

    /**
     * Fetches private contact (enforced server-side by firestore.rules: succeeds for creator,
     * claimed worker, consented public contact, or contractor with ACCEPTED/CONFIRMED hireRequest).
     */
    suspend fun fetchPrivateContact(profileId: String): Result<ManagedLabourPrivateContact?> = runCatching {
        ResilientActionExecutor.execute(actionName = "fetchPrivateContact($profileId)", maxNetworkRetries = 2) {
            val snap = db().collection("laborProfiles")
                .document(profileId)
                .collection("private")
                .document("contact")
                .get()
                .await()
            if (!snap.exists()) return@execute null
            val phone = snap.getString("mobile").orEmpty().trim()
            if (phone.isBlank()) {
                throw AppDomainException(AppErrorCode.PHONE_NOT_AVAILABLE, "PHONE_NOT_AVAILABLE")
            }
            ManagedLabourPrivateContact(
                profileId = profileId,
                mobile = phone,
                upiId = snap.getString("upiId").orEmpty().trim()
            )
        }
    }

    suspend fun fetchFullPhoto(profileId: String): Result<String?> = runCatching {
        ResilientActionExecutor.execute(actionName = "fetchFullPhoto($profileId)", maxNetworkRetries = 2) {
            val snap = db().collection("laborProfiles")
                .document(profileId)
                .collection("media")
                .document("photo")
                .get()
                .await()
            snap.getString("photoDataUrl")
        }
    }

    /**
     * Atomically sends an idempotent hire request for a contractor-added labourer.
     * - If the labourer is already busy on another job, notifies the creator contractor of the conflict
     *   and throws [AppDomainException] with [AppErrorCode.WORKER_ALREADY_BUSY].
     * - Double-taps or offline retries map to the same document ID (`{profileId}_{requesterUid}`).
     */
    suspend fun sendHireRequest(
        profile: ManagedLabourProfile,
        requesterUid: String,
        requesterName: String,
        message: String,
        offeredDailyWage: Int = profile.dailyWage.coerceAtLeast(100),
        startDate: String = "",
        idempotencyKey: String = ""
    ): Result<ManagedHireRequest> = runCatching {
        require(profile.createdBy != requesterUid) { "You created this worker profile." }
        ResilientActionExecutor.execute(
            actionName = "sendManagedHireRequest(${profile.id})",
            maxNetworkRetries = 3,
            baseDelayMs = 300L
        ) {
            val requestId = "${profile.id}_$requesterUid"
            val effectiveKey = idempotencyKey.ifBlank { "managed_hire:${profile.id}:$requesterUid" }
            val safeRequesterName = requesterName.ifBlank { "Contractor" }
            val profileRef = db().collection("laborProfiles").document(profile.id)
            val reqRef = db().collection("hireRequests").document(requestId)
            val notifRef = db().collection("users")
                .document(profile.createdBy)
                .collection("notifications")
                .document("mh_$requestId")

            val resultStatus = db().runTransaction { tx ->
                val profSnap = tx.get(profileRef)
                val existingReq = tx.get(reqRef)

                if (profSnap.exists()) {
                    val isAvailable = profSnap.getBoolean("availableForOtherContractors") ?: true
                    val isBusy = profSnap.getBoolean("isBusy") == true
                    val hiredBy = profSnap.getString("hiredByContractorId").orEmpty()
                    if (!isAvailable || (isBusy && hiredBy.isNotBlank() && hiredBy != requesterUid)) {
                        // Notify the creator contractor of the outside hire conflict
                        val conflictNotifRef = db().collection("users")
                            .document(profile.createdBy)
                            .collection("notifications")
                            .document("conflict_${profile.id}_${requesterUid.take(12)}")
                        tx.set(
                            conflictNotifRef,
                            mapOf(
                                "title" to "Booking Conflict: ${profile.name}",
                                "body" to "$safeRequesterName tried to hire ${profile.name}, who is currently marked Busy.",
                                "type" to "HIRE_CONFLICT_BUSY",
                                "targetRole" to UserRole.CONTRACTOR.name,
                                "actorUid" to requesterUid,
                                "referenceId" to profile.id,
                                "isRead" to false,
                                "createdAt" to FieldValue.serverTimestamp()
                            )
                        )
                        return@runTransaction "CONFLICT_BUSY"
                    }
                }

                if (existingReq.exists()) {
                    return@runTransaction existingReq.getString("status").orEmpty().ifBlank { "PENDING" }
                }

                tx.set(
                    reqRef,
                    mapOf(
                        "profileId" to profile.id,
                        "profileName" to profile.name,
                        "requesterUid" to requesterUid,
                        "requesterName" to safeRequesterName,
                        "creatorUid" to profile.createdBy,
                        "message" to message.trim().take(300),
                        "offeredDailyWage" to offeredDailyWage.coerceAtLeast(100),
                        "startDate" to startDate.trim(),
                        "idempotencyKey" to effectiveKey,
                        "status" to HireStatus.PENDING.name,
                        "deliveryStatus" to "SENT",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )

                tx.set(
                    notifRef,
                    mapOf(
                        "title" to "Hire Request for ${profile.name}",
                        "body" to "$safeRequesterName wants to hire ${profile.name}. Accept or Reject now.",
                        "type" to "HIRE_REQUEST_NEW",
                        "targetRole" to UserRole.CONTRACTOR.name,
                        "actorUid" to requesterUid,
                        "referenceId" to requestId,
                        "isRead" to false,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                HireStatus.PENDING.name
            }.await()

            if (resultStatus == "CONFLICT_BUSY") {
                throw AppDomainException(AppErrorCode.WORKER_ALREADY_BUSY, "WORKER_ALREADY_BUSY")
            }

            ManagedHireRequest(
                id = requestId,
                profileId = profile.id,
                profileName = profile.name,
                requesterUid = requesterUid,
                requesterName = safeRequesterName,
                creatorUid = profile.createdBy,
                message = message.trim(),
                offeredDailyWage = offeredDailyWage.coerceAtLeast(100),
                startDate = startDate.trim(),
                idempotencyKey = effectiveKey,
                status = resultStatus,
                createdAtMs = System.currentTimeMillis()
            )
        }
    }

    /**
     * Atomically accepts or rejects an incoming managed hire request.
     * - Accepting checks for concurrent conflict (marks labourer Busy and unlocks private contact).
     * - Writes live notification to requester contractor atomically.
     */
    suspend fun respondToHireRequest(
        request: ManagedHireRequest,
        confirm: Boolean
    ): Result<Unit> = runCatching {
        ResilientActionExecutor.execute(
            actionName = "respondManagedHireRequest(${request.id}, $confirm)",
            maxNetworkRetries = 3,
            baseDelayMs = 300L
        ) {
            val nextStatus = if (confirm) HireStatus.ACCEPTED.name else HireStatus.REJECTED.name
            val reqRef = db().collection("hireRequests").document(request.id)
            val profileRef = db().collection("laborProfiles").document(request.profileId)
            val notifRef = db().collection("users")
                .document(request.requesterUid)
                .collection("notifications")
                .document("mhr_${request.id}")

            db().runTransaction { tx ->
                val reqSnap = tx.get(reqRef)
                if (!reqSnap.exists()) {
                    throw AppDomainException(AppErrorCode.TEMPORARY_UNAVAILABLE)
                }
                val currentStatus = HireStatus.safeValueOf(reqSnap.getString("status"))
                val targetEnum = if (confirm) HireStatus.ACCEPTED else HireStatus.REJECTED
                if (currentStatus == targetEnum) {
                    return@runTransaction Unit // Idempotent
                }
                if (currentStatus != HireStatus.PENDING) {
                    throw AppDomainException(AppErrorCode.HIRE_ALREADY_RESPONDED, "HIRE_ALREADY_RESPONDED")
                }

                if (confirm) {
                    val profSnap = tx.get(profileRef)
                    if (profSnap.exists()) {
                        val isBusy = profSnap.getBoolean("isBusy") == true
                        val hiredBy = profSnap.getString("hiredByContractorId").orEmpty()
                        if (isBusy && hiredBy.isNotBlank() && hiredBy != request.requesterUid) {
                            throw AppDomainException(AppErrorCode.WORKER_ALREADY_BUSY, "WORKER_ALREADY_BUSY")
                        }
                        tx.update(
                            profileRef,
                            mapOf(
                                "isBusy" to true,
                                "hiredByContractorId" to request.requesterUid,
                                "hiredByContractorName" to request.requesterName,
                                "currentHireRequestId" to request.id,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                }

                tx.update(
                    reqRef,
                    mapOf(
                        "status" to nextStatus,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )

                tx.set(
                    notifRef,
                    mapOf(
                        "title" to if (confirm) "Hire Request Accepted" else "Hire Request Rejected",
                        "body" to if (confirm) {
                            "${request.profileName}'s hire request was accepted. Contact details are now unlocked."
                        } else {
                            "Your hire request for ${request.profileName} was rejected."
                        },
                        "type" to if (confirm) "HIRE_REQUEST_ACCEPTED" else "HIRE_REQUEST_REJECTED",
                        "targetRole" to UserRole.CONTRACTOR.name,
                        "actorUid" to request.creatorUid,
                        "referenceId" to request.id,
                        "isRead" to false,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                Unit
            }.await()
        }
    }

    /**
     * One-shot fetch fallback for incoming + outgoing managed hire requests.
     */
    suspend fun fetchMyHireRequests(uid: String): Result<List<ManagedHireRequest>> = runCatching {
        ResilientActionExecutor.execute(actionName = "fetchMyHireRequests", maxNetworkRetries = 2) {
            val incoming = db().collection("hireRequests")
                .whereEqualTo("creatorUid", uid)
                .limit(40)
                .get()
                .await()
            val outgoing = db().collection("hireRequests")
                .whereEqualTo("requesterUid", uid)
                .limit(40)
                .get()
                .await()
            (incoming.documents + outgoing.documents)
                .distinctBy { it.id }
                .map { mapHireRequest(it) }
                .sortedByDescending { it.createdAtMs }
        }
    }

    /**
     * Checks if a contractor-created managed profile exists for a worker's phone number so they can claim it.
     */
    suspend fun checkClaimableProfileId(rawMobile: String): String? {
        val digits = rawMobile.filter { it.isDigit() }
        if (digits.length < 10) return null
        return runCatching {
            val hash = hashPhoneForIndex(digits.takeLast(10))
            val snap = db().collection("laborProfilePhones").document(hash).get().await()
            if (!snap.exists()) return@runCatching null
            val claimedBy = snap.getString("claimedByUid").orEmpty()
            if (claimedBy.isNotBlank()) return@runCatching null
            snap.getString("profileId")?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    suspend fun markDeliveryState(requestId: String, nextState: String): Result<Unit> = runCatching {
        val normalized = nextState.uppercase()
        if (requestId.isBlank() || normalized !in setOf("DELIVERED", "SEEN")) return@runCatching
        val ref = db().collection("hireRequests").document(requestId)
        val field = if (normalized == "SEEN") "seenAt" else "deliveredAt"
        ref.update(
            mapOf(
                "deliveryStatus" to normalized,
                field to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
    }

    private fun mapHireRequest(doc: DocumentSnapshot): ManagedHireRequest = ManagedHireRequest(
        id = doc.id,
        profileId = doc.getString("profileId").orEmpty(),
        profileName = doc.getString("profileName").orEmpty(),
        requesterUid = doc.getString("requesterUid").orEmpty(),
        requesterName = doc.getString("requesterName").orEmpty(),
        creatorUid = doc.getString("creatorUid").orEmpty(),
        message = doc.getString("message").orEmpty(),
        offeredDailyWage = (doc.get("offeredDailyWage") as? Number)?.toInt() ?: 600,
        startDate = doc.getString("startDate").orEmpty(),
        idempotencyKey = doc.getString("idempotencyKey").orEmpty(),
        status = doc.getString("status").orEmpty().ifBlank { HireStatus.PENDING.name },
        deliveryStatus = doc.getString("deliveryStatus").orEmpty().ifBlank { "SENT" },
        deliveredAtMs = doc.getTimestamp("deliveredAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L,
        seenAtMs = doc.getTimestamp("seenAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L,
        createdAtMs = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L
    )

    private fun mapManagedProfile(doc: DocumentSnapshot): ManagedLabourProfile {
        val primaryOcc = doc.getString("occupation").orEmpty()
        @Suppress("UNCHECKED_CAST")
        val rawOccs = (doc.get("occupations") as? List<*>)
            ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
            .orEmpty()
            .ifEmpty { listOfNotNull(primaryOcc.takeIf { it.isNotBlank() }) }
        return ManagedLabourProfile(
            id = doc.id,
            name = doc.getString("name").orEmpty(),
            age = doc.getLong("age")?.toInt() ?: 18,
            occupation = primaryOcc.ifBlank { rawOccs.firstOrNull().orEmpty() },
            occupations = rawOccs,
            skillLevel = doc.getString("skillLevel").orEmpty(),
            thumbnail = doc.getString("thumbnail").orEmpty(),
            badge = doc.getString("badge").orEmpty().ifBlank { "Added by contractor" },
            createdBy = doc.getString("createdBy").orEmpty(),
            creatorName = doc.getString("creatorName").orEmpty(),
            isManaged = doc.getBoolean("isManaged") ?: true,
            claimedByUid = doc.getString("claimedByUid").orEmpty(),
            phoneHash = doc.getString("phoneHash").orEmpty(),
            permissionConfirmed = doc.getBoolean("permissionConfirmed") ?: false,
            availableForOtherContractors = doc.getBoolean("availableForOtherContractors") ?: true,
            contactPublicConsent = doc.getBoolean("contactPublicConsent") ?: false,
            isBusy = doc.getBoolean("isBusy") ?: false,
            hiredByContractorId = doc.getString("hiredByContractorId").orEmpty(),
            hiredByContractorName = doc.getString("hiredByContractorName").orEmpty(),
            currentHireRequestId = doc.getString("currentHireRequestId").orEmpty(),
            dailyWage = (doc.get("dailyWage") as? Number)?.toInt() ?: 600,
            location = doc.getString("location").orEmpty(),
            createdAtMs = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L,
            updatedAtMs = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L
        )
    }
}
