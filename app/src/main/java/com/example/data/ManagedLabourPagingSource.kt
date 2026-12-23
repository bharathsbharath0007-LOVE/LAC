package com.example.data

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.tasks.await

/**
 * Paging 3 [PagingSource] for Contractor-created managed labour profiles (`laborProfiles`).
 * Uses Firestore cursor pagination (`limit` + `startAfter`) with photos kept out of list queries.
 */
class ManagedLabourPagingSource(
    private val firestore: FirebaseFirestore,
    private val availableOnly: Boolean = true,
    private val pageSize: Long = ManagedLabourRepository.PAGE_SIZE
) : PagingSource<DocumentSnapshot, ManagedLabourProfile>() {

    override fun getRefreshKey(state: PagingState<DocumentSnapshot, ManagedLabourProfile>): DocumentSnapshot? = null

    override suspend fun load(
        params: LoadParams<DocumentSnapshot>
    ): LoadResult<DocumentSnapshot, ManagedLabourProfile> {
        return try {
            val base: Query = if (availableOnly) {
                firestore.collection("laborProfiles")
                    .whereEqualTo("availableForOtherContractors", true)
                    .orderBy("createdAt", Query.Direction.DESCENDING)
            } else {
                firestore.collection("laborProfiles")
                    .orderBy("createdAt", Query.Direction.DESCENDING)
            }
            val limitCount = params.loadSize.toLong().coerceAtMost(pageSize.coerceAtLeast(15L))
            val query = params.key?.let { base.startAfter(it).limit(limitCount) } ?: base.limit(limitCount)
            val snap = query.get().await()
            val items = snap.documents.map { doc ->
                val primaryOcc = doc.getString("occupation").orEmpty()
                val rawOccs = (doc.get("occupations") as? List<*>)
                    ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
                    .orEmpty()
                    .ifEmpty { listOfNotNull(primaryOcc.takeIf { it.isNotBlank() }) }
                ManagedLabourProfile(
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
            val nextKey = if (snap.documents.size >= limitCount.toInt()) snap.documents.lastOrNull() else null
            LoadResult.Page(
                data = items,
                prevKey = null,
                nextKey = nextKey
            )
        } catch (e: Exception) {
            LoadResult.Error(e)
        }
    }
}
