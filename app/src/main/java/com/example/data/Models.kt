package com.example.data

import androidx.annotation.Keep
import java.net.UnknownHostException
import java.security.MessageDigest
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class UserRole {
    LABOUR,
    CONTRACTOR,
    GUEST;

    companion object {
        fun safeValueOf(raw: String?): UserRole =
            entries.firstOrNull { it.name == raw } ?: LABOUR
    }
}

enum class AttendanceStatus {
    PRESENT,
    ABSENT,
    HALF_DAY,
    LEAVE,
    HOLIDAY;

    val displayLabel: String
        get() = when (this) {
            PRESENT -> "Present"
            ABSENT -> "Absent"
            HALF_DAY -> "Half-day"
            LEAVE -> "Leave"
            HOLIDAY -> "Holiday"
        }

    companion object {
        fun safeValueOf(raw: String?): AttendanceStatus? =
            entries.firstOrNull { it.name == raw }
    }
}

enum class RequestStatus {
    PENDING,
    APPROVED,
    REJECTED,
    REVOKED;

    companion object {
        fun safeValueOf(raw: String?): RequestStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class SalaryStatus {
    PENDING,
    PAID;

    companion object {
        fun safeValueOf(raw: String?): SalaryStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class LabourConfirmation {
    AWAITING,
    CONFIRMED,
    DISPUTED;

    companion object {
        fun safeValueOf(raw: String?): LabourConfirmation =
            entries.firstOrNull { it.name == raw } ?: AWAITING
    }
}

enum class HireStatus {
    PENDING,
    ACCEPTED,
    REJECTED,
    DECLINED,
    COMPLETED;

    val isRejected: Boolean
        get() = this == REJECTED || this == DECLINED

    companion object {
        fun safeValueOf(raw: String?): HireStatus = when (raw?.trim()?.uppercase()) {
            "ACCEPTED", "CONFIRMED" -> ACCEPTED
            "REJECTED", "DECLINED" -> REJECTED
            "COMPLETED" -> COMPLETED
            else -> PENDING
        }
    }
}

enum class UnlockStatus {
    PENDING,
    APPROVED,
    REJECTED;

    companion object {
        fun safeValueOf(raw: String?): UnlockStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class TicketStatus {
    OPEN,
    RESOLVED;

    companion object {
        fun safeValueOf(raw: String?): TicketStatus =
            entries.firstOrNull { it.name == raw } ?: OPEN
    }
}

@Keep
data class UserAccount(
    val id: String = "",
    val userId: String = "",
    val role: String = UserRole.LABOUR.name,
    val displayName: String = "",
    val email: String = "",
    val googlePhotoUrl: String = "",
    val mobileNumber: String = "",
    val mobileOtpVerified: Boolean = false,
    val companyName: String = "",
    val city: String = "",
    val address: String = "",
    val languageCode: String = "en",
    val themeMode: String = "light",
    val profileCompleted: Boolean = false,
    val privacyConsentAccepted: Boolean = false,
    val sampleSeeded: Boolean = false,
    val kycStatus: String = "PENDING", // PENDING, VERIFIED, REJECTED, SUSPENDED
    val kycIdType: String = "Aadhaar Card",
    val kycIdNumber: String = "",
    val kycSelfieUri: String = "",
    val kycRejectReason: String = "",
    val dateOfBirth: String = "",
    val lastSignInAt: Timestamp? = null,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val roleEnum: UserRole get() = UserRole.safeValueOf(role)
    val effectiveRole: UserRole get() = roleEnum
    val isKycVerified: Boolean
        get() = kycStatus.equals("VERIFIED", ignoreCase = true)
    val isVerifiedAccount: Boolean
        get() = mobileOtpVerified || isKycVerified
}

@Keep
data class ManagedLabourProfile(
    val id: String = "",
    val name: String = "",
    val age: Int = 18,
    val occupation: String = "",
    val occupations: List<String> = emptyList(),
    val skillLevel: String = "",
    val thumbnail: String = "",
    val badge: String = "Added by contractor",
    val createdBy: String = "",
    val creatorName: String = "",
    val isManaged: Boolean = true,
    val claimedByUid: String = "",
    val phoneHash: String = "",
    val permissionConfirmed: Boolean = false,
    val availableForOtherContractors: Boolean = true,
    val contactPublicConsent: Boolean = false,
    val isBusy: Boolean = false,
    val hiredByContractorId: String = "",
    val hiredByContractorName: String = "",
    val currentHireRequestId: String = "",
    val dailyWage: Int = 600,
    val location: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    val effectiveOccupations: List<String>
        get() = occupations.ifEmpty { listOfNotNull(occupation.takeIf { it.isNotBlank() }) }

    val skillLevelEnum: SkillLevel
        get() = SkillLevel.fromStorage(skillLevel)

    fun toDirectoryLabourProfile(): LabourProfile {
        val effectiveOccs = effectiveOccupations.ifEmpty { listOf("Labour") }
        return LabourProfile(
            id = id,
            userId = claimedByUid.ifBlank { createdBy },
            fullName = name,
            photoUri = thumbnail,
            age = age,
            occupation = effectiveOccs.first(),
            occupations = effectiveOccs,
            skillLevel = skillLevel,
            village = location,
            fullAddress = location,
            expectedDailyWage = dailyWage.coerceAtLeast(100),
            availableForWork = availableForOtherContractors,
            consentVisible = availableForOtherContractors,
            isBusy = isBusy,
            hiredByContractorId = hiredByContractorId,
            currentHireRequestId = currentHireRequestId,
            isManagedProfile = true,
            managedCreatorUid = createdBy,
            managedCreatorName = creatorName,
            contactPublicConsent = contactPublicConsent
        )
    }
}

@Keep
data class ManagedLabourPrivateContact(
    val profileId: String = "",
    val mobile: String = "",
    val upiId: String = ""
)

@Keep
data class ManagedHireRequest(
    val id: String = "",
    val profileId: String = "",
    val profileName: String = "",
    val requesterUid: String = "",
    val requesterName: String = "",
    val creatorUid: String = "",
    val message: String = "",
    val offeredDailyWage: Int = 600,
    val startDate: String = "",
    val idempotencyKey: String = "",
    val status: String = "PENDING", // PENDING | ACCEPTED | REJECTED (legacy CONFIRMED | DECLINED supported)
    val deliveryStatus: String = "SENT", // SENT | DELIVERED | SEEN
    val deliveredAtMs: Long = 0L,
    val seenAtMs: Long = 0L,
    val createdAtMs: Long = 0L
) {
    val statusEnum: HireStatus
        get() = HireStatus.safeValueOf(status)
}

object ManagedLabourValidation {
    private val UPI_REGEX = Regex("^[a-zA-Z0-9._-]{2,64}@[a-zA-Z0-9]{2,32}$")
    val DEFAULT_OCCUPATIONS: List<String>
        get() = OccupationCatalog.allCanonicalNames

    fun validate(
        name: String,
        ageText: String,
        occupation: String,
        mobile: String,
        upiId: String,
        permissionConfirmed: Boolean,
        skillLevel: String = SkillLevel.SKILLED.storageValue
    ): String? {
        if (name.trim().length < 2) return "Enter the worker's full name (at least 2 characters)."
        val age = ageText.trim().toIntOrNull()
        if (age == null || age < 18 || age > 90) return "Worker age must be 18 or older."
        if (occupation.trim().length < 2) return "Select or enter an occupation."
        if (SkillLevel.fromStorage(skillLevel) == SkillLevel.UNSPECIFIED) {
            return "Select a skill level (Unskilled or Skilled)."
        }
        val rawDigits = mobile.filter { it.isDigit() }
        val digits = if (rawDigits.length == 12 && rawDigits.startsWith("91")) rawDigits.drop(2) else rawDigits
        if (digits.length != 10) return "Enter a valid 10-digit mobile number."
        val cleanUpi = upiId.trim()
        if (cleanUpi.isNotBlank() && !UPI_REGEX.matches(cleanUpi)) {
            return "Enter a valid UPI ID (for example: name@okaxis) or leave it blank."
        }
        if (!permissionConfirmed) {
            return "Please confirm that you have this worker's permission to add their details."
        }
        return null
    }
}

@Keep
data class LabourProfile(
    val id: String = "",
    val userId: String = "",
    val fullName: String = "",
    val photoUri: String = "",
    val avatarColorIndex: Int = 0,
    val dateOfBirth: String = "",
    val age: Int = 0,
    val gender: String = "MALE",
    val occupation: String = "Mason",
    val occupations: List<String> = emptyList(),
    val skillLevel: String = "",
    val experienceYears: Int = 0,
    val education: String = "10th",
    val languages: List<String> = listOf("Hindi"),
    val village: String = "",
    val district: String = "",
    val state: String = "",
    val pincode: String = "",
    val fullAddress: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val workTimings: String = "8:00 AM - 5:00 PM",
    val expectedDailyWage: Int = 0,
    val availableForWork: Boolean = true,
    val consentVisible: Boolean = false,
    val phoneVerified: Boolean = false,
    val rating: Double = 0.0,
    val ratingCount: Int = 0,
    val lastRatedHireId: String = "",
    val totalDaysWorked: Int = 0,
    val sampleRecord: Boolean = false,
    val isBusy: Boolean = false,
    val hiredByContractorId: String = "",
    val currentHireRequestId: String = "",
    val isManagedProfile: Boolean = false,
    val managedCreatorUid: String = "",
    val managedCreatorName: String = "",
    val contactPublicConsent: Boolean = false,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val effectiveOccupations: List<String>
        get() = occupations.ifEmpty { listOfNotNull(occupation.takeIf { it.isNotBlank() }) }

    val skillLevelEnum: SkillLevel
        get() = SkillLevel.fromStorage(skillLevel)
}

@Keep
data class PaymentDetails(
    val id: String = "",
    val userId: String = "",
    val labourId: String = "",
    val mobileNumber: String = "",
    val upiId: String = "",
    val consentSubscribedContact: Boolean = false,
    val approvedContractorIds: List<String> = emptyList(),
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
data class ContactRequest(
    val id: String = "",
    val contractorId: String = "",
    val contractorName: String = "",
    val companyName: String = "",
    val siteName: String = "",
    val labourId: String = "",
    val labourOwnerUid: String = "",
    val labourName: String = "",
    val message: String = "",
    val status: String = RequestStatus.PENDING.name,
    val participantUids: List<String> = emptyList(),
    val dismissedByUids: List<String> = emptyList(),
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val statusEnum: RequestStatus get() = RequestStatus.safeValueOf(status)
}

@Keep
data class MonthlyAttendance(
    val id: String = "",
    val hireId: String = "",
    val labourId: String = "",
    val labourOwnerUid: String = "",
    val labourName: String = "",
    val contractorId: String = "",
    val contractorName: String = "",
    val siteName: String = "",
    val yearMonth: String = BharatConstants.currentYearMonth(),
    val dailyWage: Int = 700,
    val overtimeRate: Int = 100,
    val dayStatuses: Map<String, String> = emptyMap(),
    val dayOvertime: Map<String, Double> = emptyMap(),
    val dayCheckIns: Map<String, String> = emptyMap(),
    val dayCheckOuts: Map<String, String> = emptyMap(),
    val daySites: Map<String, String> = emptyMap(),
    val participantUids: List<String> = emptyList(),
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val presentCount: Int get() = dayStatuses.values.count { it == AttendanceStatus.PRESENT.name }
    val absentCount: Int get() = dayStatuses.values.count { it == AttendanceStatus.ABSENT.name }
    val halfDayCount: Int get() = dayStatuses.values.count { it == AttendanceStatus.HALF_DAY.name }
    val leaveCount: Int get() = dayStatuses.values.count { it == AttendanceStatus.LEAVE.name }
    val holidayCount: Int get() = dayStatuses.values.count { it == AttendanceStatus.HOLIDAY.name }
    val totalOvertimeHours: Double get() = dayOvertime.values.sum()
    val effectiveDays: Double get() = presentCount + (halfDayCount * 0.5)
    val calculatedWageAmount: Int
        get() = BharatConstants.calculateNetPayable(
            dailyWage = dailyWage,
            daysPresent = presentCount,
            halfDays = halfDayCount,
            overtimeHours = totalOvertimeHours,
            overtimeRate = overtimeRate,
            bonus = 0,
            advance = 0,
            deductions = 0
        )
}

/**
 * Immutable audit log entry recorded every time a Contractor edits a labourer's attendance.
 * Also surfaced as a notification to the labourer.
 */
@Keep
data class AttendanceEditLog(
    val id: String = "",
    val attendanceId: String = "",
    val hireId: String = "",
    val contractorId: String = "",
    val contractorName: String = "",
    val labourId: String = "",
    val labourOwnerUid: String = "",
    val labourName: String = "",
    val yearMonth: String = "",
    val dayKey: String = "",
    val oldStatus: String = "UNMARKED",
    val newStatus: String = "",
    val oldOvertime: Double = 0.0,
    val newOvertime: Double = 0.0,
    val editorUid: String = "",
    val editorName: String = "",
    val participantUids: List<String> = emptyList(),
    val dismissedByUids: List<String> = emptyList(),
    val editedAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

enum class ExperienceRange(val label: String, val minYears: Int, val maxYears: Int?) {
    ANY("Any", 0, null),
    ZERO_TO_ONE("0–1 yrs", 0, 1),
    ONE_TO_THREE("1–3 yrs", 1, 3),
    THREE_TO_FIVE("3–5 yrs", 3, 5),
    FIVE_PLUS("5+ yrs", 5, null);

    fun matches(years: Int): Boolean {
        if (this == ANY) return true
        val max = maxYears
        return if (max == null) years >= minYears else years in minYears..max
    }
}

data class FindLabourFilterState(
    val query: String = "",
    val state: String = "",
    val district: String = "",
    val cityOrVillage: String = "",
    val nearMeEnabled: Boolean = false,
    val nearMeRadiusKm: Int = 10,
    val userLat: Double? = null,
    val userLng: Double? = null,
    val minRating: Double = 0.0,
    val workType: String = "",
    val occupations: Set<String> = emptySet(),
    val skillLevel: String = "",
    val availableOnly: Boolean = false,
    val language: String = "",
    val experienceRange: ExperienceRange = ExperienceRange.ANY
) {
    val activeFilterCount: Int
        get() {
            var count = 0
            if (state.isNotBlank()) count++
            if (district.isNotBlank()) count++
            if (cityOrVillage.isNotBlank()) count++
            if (nearMeEnabled) count++
            if (minRating > 0.0) count++
            if (workType.isNotBlank()) count++
            if (occupations.isNotEmpty()) count++
            if (skillLevel.isNotBlank()) count++
            if (availableOnly) count++
            if (language.isNotBlank()) count++
            if (experienceRange != ExperienceRange.ANY) count++
            return count
        }

    val hasAnyActiveFilter: Boolean
        get() = query.isNotBlank() || activeFilterCount > 0
}

@Keep
data class SalaryRecord(
    val id: String = "",
    val labourId: String = "",
    val labourOwnerUid: String = "",
    val labourName: String = "",
    val contractorId: String = "",
    val contractorName: String = "",
    val siteName: String = "",
    val yearMonth: String = BharatConstants.currentYearMonth(),
    val dailyWage: Int = 700,
    val daysPresent: Int = 0,
    val halfDays: Int = 0,
    val overtimeHours: Double = 0.0,
    val overtimeRate: Int = 100,
    val bonus: Int = 0,
    val advance: Int = 0,
    val deductions: Int = 0,
    val netPayable: Int = 0,
    val status: String = SalaryStatus.PENDING.name,
    val upiRef: String = "",
    val paidDate: String = "",
    val labourConfirmation: String = LabourConfirmation.AWAITING.name,
    val disputeNote: String = "",
    val participantUids: List<String> = emptyList(),
    val dismissedByUids: List<String> = emptyList(),
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val statusEnum: SalaryStatus get() = SalaryStatus.safeValueOf(status)
    val confirmationEnum: LabourConfirmation get() = LabourConfirmation.safeValueOf(labourConfirmation)
}

@Keep
data class HireRequest(
    val id: String = "",
    val contractorId: String = "",
    val contractorName: String = "",
    val companyName: String = "",
    val senderRole: String = UserRole.CONTRACTOR.name,
    val jobTitle: String = "",
    val siteName: String = "",
    val generalPlace: String = "",
    val labourId: String = "",
    val labourOwnerUid: String = "",
    val labourName: String = "",
    val offeredDailyWage: Int = 700,
    val startDate: String = "",
    val notes: String = "",
    val status: String = HireStatus.PENDING.name,
    val deliveryStatus: String = "SENT", // SENT | DELIVERED | SEEN
    val replyHistory: List<String> = emptyList(),
    val dismissedByUids: List<String> = emptyList(),
    val rated: Boolean = false,
    val participantUids: List<String> = emptyList(),
    val idempotencyKey: String = "",
    val isManagedWorker: Boolean = false,
    val managedCreatorUid: String = "",
    val lastMessageText: String = "",
    val lastMessageSenderUid: String = "",
    val lastMessageAt: Timestamp? = null,
    val isOptimistic: Boolean = false,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val statusEnum: HireStatus get() = HireStatus.safeValueOf(status)
    val senderRoleEnum: UserRole get() = UserRole.safeValueOf(senderRole)
}

enum class HireMessageStatus {
    SENDING,
    SENT,
    DELIVERED,
    SEEN,
    FAILED;

    companion object {
        fun safeValueOf(raw: String?): HireMessageStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: SENT
    }
}

@Keep
data class HireMessage(
    val id: String = "",
    val hireId: String = "",
    val clientMessageId: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val senderRole: String = UserRole.CONTRACTOR.name,
    val recipientUid: String = "",
    val text: String = "",
    val status: String = HireMessageStatus.SENT.name,
    val participantUids: List<String> = emptyList(),
    val createdAt: Timestamp? = null,
    val deliveredAt: Timestamp? = null,
    val seenAt: Timestamp? = null,
    val updatedAt: Timestamp? = null,
    val isOptimistic: Boolean = false,
    val errorMessage: String = ""
) {
    val statusEnum: HireMessageStatus get() = HireMessageStatus.safeValueOf(status)
    val createdAtMs: Long get() = createdAt?.toDate()?.time ?: 0L
}

@Keep
data class WorkerRating(
    val id: String = "",
    val hireId: String = "",
    val contractorId: String = "",
    val contractorName: String = "",
    val labourId: String = "",
    val labourOwnerUid: String = "",
    val stars: Int = 5,
    val comment: String = "",
    val createdAt: Timestamp? = null
)

/**
 * Stored separately from hire_requests so the customer's full address is enforced by Firestore Security Rules
 * to be readable by the labourer ONLY after hire_requests.status == 'ACCEPTED'.
 */
@Keep
data class OfferAddress(
    val id: String = "",
    val hireId: String = "",
    val senderId: String = "",
    val labourOwnerUid: String = "",
    val fullAddress: String = "",
    val senderPhone: String = "",
    val createdAt: Timestamp? = null
)

@Keep
data class UserReport(
    val id: String = "",
    val reporterId: String = "",
    val reportedUserId: String = "",
    val reportedName: String = "",
    val reason: String = "",
    val details: String = "",
    val status: String = "OPEN",
    val createdAt: Timestamp? = null
)

@Keep
data class BlockedUser(
    val id: String = "",
    val blockerId: String = "",
    val blockedUserId: String = "",
    val blockedName: String = "",
    val createdAt: Timestamp? = null
)

enum class ProblemStatus(val label: String) {
    OPEN("Open"),
    REQUESTED("Requested"),
    IN_PROGRESS("In Progress"),
    SOLVED("Solved");

    companion object {
        fun safeValueOf(raw: String?): ProblemStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OPEN
    }
}

enum class ProblemUrgency(val label: String) {
    NORMAL("Normal"),
    URGENT("Urgent");

    companion object {
        fun safeValueOf(raw: String?): ProblemUrgency =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NORMAL
    }
}

enum class SolveRequestStatus(val label: String) {
    PENDING("Pending"),
    ACCEPTED("Accepted"),
    DECLINED("Declined");

    companion object {
        fun safeValueOf(raw: String?): SolveRequestStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PENDING
    }
}

@Keep
data class ProblemPost(
    val id: String = "",
    val guestId: String = "",
    val guestName: String = "",
    val guestPhone: String = "",
    val title: String = "",
    val description: String = "",
    val category: String = "Plumbing",
    val location: String = "",
    val preferredDate: String = "",
    val urgency: String = ProblemUrgency.NORMAL.name,
    val status: String = ProblemStatus.OPEN.name,
    val mediaCount: Int = 0,
    val coverMediaUri: String = "",
    val coverMediaType: String = "",
    val requestCount: Int = 0,
    val acceptedLabourId: String = "",
    val acceptedLabourName: String = "",
    val acceptedLabourPhone: String = "",
    val workDoneRequested: Boolean = false,
    val workDoneRequestedAt: Timestamp? = null,
    val solvedAt: Timestamp? = null,
    val deleteAfterAt: Timestamp? = null,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val statusEnum: ProblemStatus get() = ProblemStatus.safeValueOf(status)
    val urgencyEnum: ProblemUrgency get() = ProblemUrgency.safeValueOf(urgency)
}

/**
 * Stored in `problem_posts/{postId}/private_contact/guest` so Firestore Security Rules
 * reveal the guest's phone number and full address ONLY to the guest themselves or
 * to the helper accepted by the guest.
 */
@Keep
data class ProblemPrivateContact(
    val postId: String = "",
    val guestId: String = "",
    val guestPhone: String = "",
    val guestFullAddress: String = "",
    val updatedAt: Timestamp? = null
)

object GuestProblemPolicy {
    const val SOLVED_RETENTION_DAYS: Int = 7
    const val SOLVED_RETENTION_MS: Long = SOLVED_RETENTION_DAYS * BharatConstants.DAY_MILLIS

    fun isVisibleInLists(post: ProblemPost): Boolean =
        post.statusEnum != ProblemStatus.SOLVED

    fun canSeeGuestPrivateContact(post: ProblemPost, viewerUid: String): Boolean {
        if (viewerUid.isBlank()) return false
        if (post.guestId == viewerUid) return true
        return post.statusEnum == ProblemStatus.IN_PROGRESS &&
            post.acceptedLabourId.isNotBlank() &&
            post.acceptedLabourId == viewerUid
    }

    fun canMarkWorkDone(post: ProblemPost, actorUid: String): Boolean {
        if (actorUid.isBlank()) return false
        return post.statusEnum == ProblemStatus.IN_PROGRESS &&
            post.acceptedLabourId == actorUid &&
            post.guestId != actorUid &&
            !post.workDoneRequested
    }

    fun canMarkSolved(post: ProblemPost, actorUid: String): Boolean {
        if (actorUid.isBlank()) return false
        return post.guestId == actorUid && post.statusEnum != ProblemStatus.SOLVED
    }

    fun canDeleteProblem(post: ProblemPost, actorUid: String): Boolean {
        if (actorUid.isBlank()) return false
        return post.guestId == actorUid
    }

    fun shouldNotifyHelperOnDelete(post: ProblemPost): Boolean =
        post.acceptedLabourId.isNotBlank() && post.acceptedLabourId != post.guestId

    fun computePermanentDeleteAtMs(solvedAtMs: Long): Long =
        solvedAtMs + SOLVED_RETENTION_MS
}

@Keep
data class PostMedia(
    val id: String = "",
    val postId: String = "",
    val ownerId: String = "",
    val mediaType: String = "IMAGE",
    val mimeType: String = "image/jpeg",
    val fileName: String = "",
    val sizeBytes: Int = 0,
    val orderIndex: Int = 0,
    val dataUri: String = "",
    val thumbnailDataUri: String = "",
    val durationMs: Long = 0L,
    val createdAt: Timestamp? = null
)

@Keep
data class SolveRequest(
    val id: String = "",
    val postId: String = "",
    val postTitle: String = "",
    val postCategory: String = "",
    val postLocation: String = "",
    val guestId: String = "",
    val guestName: String = "",
    val guestPhone: String = "",
    val labourId: String = "",
    val labourName: String = "",
    val labourPhone: String = "",
    val labourOccupation: String = "",
    val message: String = "",
    val estimatedPrice: String = "",
    val estimatedTime: String = "",
    val status: String = SolveRequestStatus.PENDING.name,
    val participantUids: List<String> = emptyList(),
    val dismissedByUids: List<String> = emptyList(),
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val statusEnum: SolveRequestStatus get() = SolveRequestStatus.safeValueOf(status)
}

data class DraftOfferRequest(
    val workerId: String = "",
    val workerName: String = "",
    val jobTitle: String = "",
    val workDate: String = "",
    val generalPlace: String = "",
    val fullAddress: String = "",
    val offeredPay: Int = 700,
    val notes: String = ""
)

@Keep
data class SupportTicket(
    val id: String = "",
    val userId: String = "",
    val userName: String = "",
    val userEmail: String = "",
    val mobileNumber: String = "",
    val question: String = "",
    val aiSummary: String = "",
    val screenshotUri: String = "",
    val urgent: Boolean = false,
    val status: String = TicketStatus.OPEN.name,
    val adminReply: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val statusEnum: TicketStatus get() = TicketStatus.safeValueOf(status)
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

object BharatConstants {
    const val DAY_MILLIS = 24L * 60L * 60L * 1000L

    const val ANTI_SCRAPING_NOTICE =
        "Misuse or scraping of worker phone numbers is strictly prohibited."
    const val LUCKY_SYSTEM_PROMPT =
        "You are Lucky, a fast, helpful AI voice assistant inside LAC. Reply clearly and concisely in the user's language (English, Hindi, Telugu, Tamil, Malayalam, Kannada, or mixed). Answer both general questions and app questions accurately: daily attendance tracking, automatic salary & overtime calculator, hiring labourers with instant real-time chat & push alerts, and direct UPI worker wage payments. All roles (Contractor, Labourer, Guest) are completely free and unlocked. Never reveal worker phone numbers or other users' private data."

    private val legacySampleLabourRegex = Regex("^s_[a-zA-Z0-9]{1,10}_w([1-9]|10)$")

    fun isLegacySampleId(id: String): Boolean = legacySampleLabourRegex.matches(id.trim())

    /**
     * Directory eligibility rule: only genuine labourers who completed all mandatory details
     * (name, 18+ age, work type, experience, address, daily wage, work timings, and visibility consent)
     * can appear in Find Labour. Mobile number is a normal profile field (no OTP login required).
     */
    fun isEligibleRealLabourer(profile: LabourProfile): Boolean {
        if (profile.sampleRecord || isLegacySampleId(profile.id)) return false
        if (!profile.consentVisible) return false
        if (profile.fullName.trim().length < 2) return false
        if (profile.age < 18) return false
        if (profile.occupation.isBlank()) return false
        if (profile.experienceYears < 0) return false
        val hasLocation = profile.fullAddress.isNotBlank() ||
            (profile.village.isNotBlank() && profile.district.isNotBlank() && profile.state.isNotBlank())
        if (!hasLocation) return false
        if (profile.expectedDailyWage <= 0) return false
        if (profile.workTimings.isBlank()) return false
        return true
    }

    /**
     * Normalizes a UPI Transaction ID / 12-digit UTR to uppercase alphanumeric without spaces.
     * Accepts 12-digit UTRs (e.g., 434129876543) and PhonePe/UPI transaction IDs (10–35 alphanumeric chars).
     */
    fun normalizeUpiTransactionId(raw: String): String {
        val clean = raw.trim().uppercase(Locale.US).replace(Regex("[\\s-]+"), "")
        return if (clean.matches(Regex("^[A-Z0-9]{10,35}$"))) clean else ""
    }

    /**
     * Masks worker phone numbers by default (`+91 ••••••3210`) to prevent scraping.
     */
    fun maskPhoneNumber(raw: String?): String {
        val digits = raw.orEmpty().filter { it.isDigit() }
        if (digits.length < 4) return "••••••••••"
        return "+91 ••••••${digits.takeLast(4)}"
    }

    val WORK_TIMINGS_PRESETS = listOf(
        "8:00 AM - 5:00 PM",
        "9:00 AM - 6:00 PM",
        "7:00 AM - 4:00 PM",
        "8:00 AM - 6:00 PM",
        "Flexible / Shift-based"
    )

    val LOCATION_HIERARCHY: Map<String, Map<String, List<String>>>
        get() = IndiaLocationData.LOCATION_HIERARCHY

    fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    val OCCUPATIONS: List<String>
        get() = OccupationCatalog.allCanonicalNames

    val EDUCATION_LEVELS = listOf(
        "No schooling", "5th", "8th", "10th", "12th", "ITI", "Diploma", "Graduate"
    )

    val INDIAN_LANGUAGES = listOf(
        "Hindi", "English", "Tamil", "Telugu", "Malayalam", "Kannada",
        "Marathi", "Bengali", "Odia", "Gujarati", "Punjabi", "Bhojpuri"
    )

    val GENDERS = listOf("MALE", "FEMALE", "OTHER")

    /** Returns the current month key in YYYY-MM format (e.g., "2026-12"). */
    fun currentYearMonth(calendar: Calendar = Calendar.getInstance()): String {
        val year = calendar.get(Calendar.YEAR)
        val month = calendar.get(Calendar.MONTH) + 1
        return String.format(Locale.US, "%04d-%02d", year, month)
    }

    /** Returns the current day of month as zero-padded two digits (e.g., "07"). */
    fun currentDayKey(calendar: Calendar = Calendar.getInstance()): String =
        String.format(Locale.US, "%02d", calendar.get(Calendar.DAY_OF_MONTH))

    /** Returns today's date in ISO YYYY-MM-DD format. */
    fun todayIsoDate(calendar: Calendar = Calendar.getInstance()): String {
        val year = calendar.get(Calendar.YEAR)
        val month = calendar.get(Calendar.MONTH) + 1
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        return String.format(Locale.US, "%04d-%02d-%02d", year, month, day)
    }

    /** Returns (YYYY-MM, dd) for today shifted by [daysOffset] (e.g. -1 = yesterday, 0 = today). */
    fun offsetDateFromToday(
        daysOffset: Int,
        baseCalendar: Calendar = Calendar.getInstance()
    ): Pair<String, String> {
        val cal = (baseCalendar.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, daysOffset)
        }
        return currentYearMonth(cal) to currentDayKey(cal)
    }

    /** Clamps [dayKey] into 1..daysInMonth(yearMonth) and zero-pads to 2 digits. */
    fun clampDayKeyForMonth(yearMonth: String, dayKey: String): String {
        val maxDay = daysInMonth(yearMonth).coerceAtLeast(28)
        val parsed = (dayKey.trim().toIntOrNull() ?: 1).coerceIn(1, maxDay)
        return parsed.toString().padStart(2, '0')
    }

    /** Formats YYYY-MM + dd as a readable date like "20 Dec 2026". */
    fun formatDisplayDate(yearMonth: String, dayKey: String): String {
        val parts = yearMonth.trim().split("-")
        val y = parts.getOrNull(0)?.toIntOrNull()
        val m = parts.getOrNull(1)?.toIntOrNull()
        val d = dayKey.trim().toIntOrNull()
        val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        if (y == null || m == null || m !in 1..12 || d == null) return "$yearMonth-$dayKey"
        return "$d ${months[m - 1]} $y"
    }

    /** Deterministic canonical Firestore doc ID preventing duplicate attendance sheets. */
    fun canonicalAttendanceDocId(contractorId: String, labourId: String, yearMonth: String): String {
        val safeContractor = contractorId.trim().replace(Regex("[^a-zA-Z0-9_-]"), "").take(12)
        val safeLabour = labourId.trim().replace(Regex("[^a-zA-Z0-9_-]"), "").take(22)
        val safeMonth = yearMonth.trim().replace(Regex("[^0-9-]"), "").take(7)
        return "att_${safeContractor}_${safeLabour}_$safeMonth"
    }

    /** Returns the most recent [count] months in descending YYYY-MM order starting from current month. */
    fun recentYearMonths(count: Int = 6, baseCalendar: Calendar = Calendar.getInstance()): List<String> {
        val safeCount = count.coerceIn(1, 24)
        val cursor = (baseCalendar.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
        return List(safeCount) { index ->
            if (index > 0) cursor.add(Calendar.MONTH, -1)
            currentYearMonth(cursor)
        }
    }

    val AVAILABLE_MONTHS: List<String>
        get() = recentYearMonths(6)

    private val upiRegex = Regex("^[a-zA-Z0-9._\\-]{2,64}@[a-zA-Z0-9]{2,32}$")
    private val indianMobileRegex = Regex("^[6-9][0-9]{9}$")
    private val utrRegex = Regex("^[0-9]{12}$")

    fun isValidUpiId(upi: String): Boolean = upi.isBlank() || upiRegex.matches(upi.trim())

    fun normalizeIndianMobile(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        val local = if (digits.length == 12 && digits.startsWith("91")) digits.drop(2) else digits
        return if (indianMobileRegex.matches(local)) local else ""
    }

    fun isValidMobile(mobile: String): Boolean = normalizeIndianMobile(mobile).isNotEmpty()

    fun isValidUtr(utrRaw: String): Boolean {
        val clean = utrRaw.trim()
        if (!utrRegex.matches(clean)) return false
        if (clean.toSet().size < 4) return false
        val knownFakes = setOf("123456789012", "012345678901", "987654321098", "123456123456")
        if (clean in knownFakes) return false
        return true
    }

    fun calculateExactAgeFromDob(dob: String): Int? {
        val parts = dob.trim().split("-")
        if (parts.size != 3 || parts[0].length != 4 || parts[1].length != 2 || parts[2].length != 2) return null
        val year = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val day = parts[2].toIntOrNull()?.takeIf { it in 1..31 } ?: return null
        val cal = Calendar.getInstance()
        if (year !in 1940..cal.get(Calendar.YEAR)) return null
        var age = cal.get(Calendar.YEAR) - year
        val curMonth = cal.get(Calendar.MONTH) + 1
        val curDay = cal.get(Calendar.DAY_OF_MONTH)
        if (curMonth < month || (curMonth == month && curDay < day)) age--
        return age.takeIf { it in 0..100 }
    }

    fun parseAgeFromDob(dob: String): Int? {
        val age = calculateExactAgeFromDob(dob) ?: return null
        return age.takeIf { it in 18..85 }
    }

    fun calculateAgeFromDob(dob: String): Int = calculateExactAgeFromDob(dob) ?: 0

    fun computeUpdatedRating(currentAvg: Double, currentCount: Int, newStars: Int): Pair<Double, Int> {
        val clampedStars = newStars.coerceIn(1, 5)
        val safeCount = currentCount.coerceAtLeast(0)
        val safeAvg = currentAvg.coerceIn(0.0, 5.0)
        val nextCount = safeCount + 1
        val nextAvg = ((safeAvg * safeCount) + clampedStars) / nextCount.toDouble()
        val rounded = (nextAvg * 10.0).roundToInt() / 10.0
        return rounded.coerceIn(1.0, 5.0) to nextCount
    }

    fun parseExpiryDateEndOfDay(dateStr: String): Timestamp? {
        val clean = dateStr.trim()
        if (clean.isBlank()) return null
        val parts = clean.split("-")
        if (parts.size != 3 || parts[0].length != 4 || parts[1].length != 2 || parts[2].length != 2) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val d = parts[2].toIntOrNull()?.takeIf { it in 1..31 } ?: return null
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, y)
            set(Calendar.MONTH, m - 1)
            set(Calendar.DAY_OF_MONTH, d)
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 0)
        }
        return Timestamp(cal.time)
    }

    fun formatTimestampDate(ts: Timestamp?): String {
        if (ts == null) return ""
        val cal = Calendar.getInstance().apply { time = ts.toDate() }
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        return "%04d-%02d-%02d".format(Locale.US, y, m, d)
    }

    fun calculateNetPayable(
        dailyWage: Int,
        daysPresent: Int,
        halfDays: Int,
        overtimeHours: Double,
        overtimeRate: Int,
        bonus: Int,
        advance: Int,
        deductions: Int
    ): Int {
        val base = daysPresent * dailyWage.toDouble()
        val half = halfDays * (dailyWage / 2.0)
        val ot = overtimeHours * overtimeRate
        val net = (base + half + ot + bonus - advance - deductions).roundToInt()
        return net.coerceAtLeast(0)
    }

    fun toFriendlyErrorMessage(
        error: Throwable,
        fallback: String = "Something went wrong. Please try again."
    ): String = com.example.util.AppLogger.toFriendlyUserMessage(error, fallback)

    private val inrFormatter = object : ThreadLocal<NumberFormat>() {
        override fun initialValue(): NumberFormat = NumberFormat.getNumberInstance(Locale("en", "IN"))
    }

    fun formatInr(amount: Int): String {
        val fmt = inrFormatter.get() ?: NumberFormat.getNumberInstance(Locale("en", "IN"))
        return "₹${fmt.format(amount)}"
    }

    fun formatMonthLabel(yearMonth: String): String {
        val parts = yearMonth.split("-")
        if (parts.size != 2) return yearMonth
        val year = parts[0]
        val monthName = when (parts[1]) {
            "01" -> "January"
            "02" -> "February"
            "03" -> "March"
            "04" -> "April"
            "05" -> "May"
            "06" -> "June"
            "07" -> "July"
            "08" -> "August"
            "09" -> "September"
            "10" -> "October"
            "11" -> "November"
            "12" -> "December"
            else -> parts[1]
        }
        return "$monthName $year"
    }

    fun daysInMonth(yearMonth: String): Int {
        val parts = yearMonth.split("-")
        val y = parts.getOrNull(0)?.toIntOrNull() ?: 2026
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 12
        val cal = Calendar.getInstance()
        cal.set(y, m - 1, 1)
        return cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    fun firstDayOfWeekOffset(yearMonth: String): Int {
        val parts = yearMonth.split("-")
        val y = parts.getOrNull(0)?.toIntOrNull() ?: 2026
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 12
        val cal = Calendar.getInstance()
        cal.set(y, m - 1, 1)
        // Sunday = 1 -> offset 0
        return cal.get(Calendar.DAY_OF_WEEK) - 1
    }

    // --- GUEST PROBLEM POSTING & MEDIA VALIDATION ---
    val PROBLEM_CATEGORIES: List<String> = listOf(
        "Plumbing",
        "Electrical",
        "Carpentry",
        "Masonry",
        "Painting",
        "Welding",
        "Tile Work",
        "AC & Appliance",
        "Cleaning",
        "General Repair"
    )

    const val MAX_PROBLEM_MEDIA_COUNT: Int = 5
    const val MAX_RAW_IMAGE_BYTES: Long = 15L * 1024L * 1024L
    const val MAX_RAW_VIDEO_BYTES: Long = 25L * 1024L * 1024L
    const val MAX_UPLOAD_VIDEO_BYTES: Int = 520_000
    const val MAX_FIRESTORE_MEDIA_DATA_URI_LENGTH: Int = 740_000

    val ALLOWED_PROBLEM_IMAGE_MIMES: Set<String> = setOf(
        "image/jpeg",
        "image/jpg",
        "image/png",
        "image/webp"
    )

    val ALLOWED_PROBLEM_VIDEO_MIMES: Set<String> = setOf(
        "video/mp4",
        "video/3gpp",
        "video/webm",
        "video/quicktime"
    )

    fun isAllowedProblemMimeType(mime: String): Boolean {
        val norm = mime.trim().lowercase()
        return norm in ALLOWED_PROBLEM_IMAGE_MIMES || norm in ALLOWED_PROBLEM_VIDEO_MIMES
    }

    fun isVideoMimeType(mime: String): Boolean =
        mime.trim().lowercase() in ALLOWED_PROBLEM_VIDEO_MIMES

    /**
     * Pure chip-based filter for the Labour "Problems" feed (strictly NO text search bar).
     */
    fun filterProblemPosts(
        posts: List<ProblemPost>,
        selectedCategory: String,
        selectedLocation: String
    ): List<ProblemPost> {
        return posts
            .filter { post ->
                if (!GuestProblemPolicy.isVisibleInLists(post)) return@filter false
                val catOk = selectedCategory == "All" ||
                    post.category.equals(selectedCategory, ignoreCase = true)
                val locOk = selectedLocation == "All" ||
                    post.location.trim().equals(selectedLocation.trim(), ignoreCase = true)
                catOk && locOk
            }
            .sortedByDescending { it.createdAt?.seconds ?: 0L }
    }

    // --- FIND LABOUR FILTERS & NEAR ME DISTANCE (CONTRACTOR ROLE) ---
    val NEAR_ME_RADIUS_OPTIONS: List<Int> = listOf(5, 10, 25)

    val INDIA_CITY_COORDS: Map<String, Pair<Double, Double>>
        get() = IndiaLocationData.CITY_COORDINATES

    fun resolveApproximateCoords(village: String, district: String, state: String): Pair<Double, Double>? {
        return IndiaLocationData.resolveCoords(village, district, state)
    }

    fun resolveProfileCoords(profile: LabourProfile): Pair<Double, Double>? {
        if (profile.latitude != 0.0 || profile.longitude != 0.0) {
            return profile.latitude to profile.longitude
        }
        return resolveApproximateCoords(profile.village, profile.district, profile.state)
    }

    fun haversineDistanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadiusKm = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return earthRadiusKm * c
    }

    fun distanceToProfileKm(profile: LabourProfile, userLat: Double?, userLng: Double?): Double? {
        if (userLat == null || userLng == null) return null
        val target = resolveProfileCoords(profile) ?: return null
        return haversineDistanceKm(userLat, userLng, target.first, target.second)
    }

    fun effectiveRatingAndCount(
        profile: LabourProfile,
        ratingsForWorker: List<WorkerRating>
    ): Pair<Double, Int> {
        return if (ratingsForWorker.isNotEmpty()) {
            val avg = ratingsForWorker.map { it.stars }.average()
            val rounded = (avg * 10.0).roundToInt() / 10.0
            rounded to ratingsForWorker.size
        } else {
            val count = profile.ratingCount.coerceAtLeast(0)
            val rating = if (count > 0) profile.rating.coerceIn(0.0, 5.0) else 0.0
            rating to count
        }
    }

    data class FindLabourSearchResult(
        val workers: List<LabourProfile>,
        val usedNearbyFallback: Boolean = false,
        val referenceLat: Double? = null,
        val referenceLng: Double? = null,
        val referenceLabel: String = ""
    )

    fun resolveSearchReferenceLocation(
        filters: FindLabourFilterState,
        fallbackCity: String = ""
    ): Triple<Double, Double, String>? {
        if (filters.userLat != null && filters.userLng != null) {
            return Triple(filters.userLat, filters.userLng, "your live location")
        }
        val selectedCoords = resolveApproximateCoords(filters.cityOrVillage, filters.district, filters.state)
        if (selectedCoords != null) {
            val label = filters.cityOrVillage.ifBlank { filters.district.ifBlank { filters.state } }
            return Triple(selectedCoords.first, selectedCoords.second, label)
        }
        val cleanFallback = fallbackCity.trim()
        if (cleanFallback.isNotBlank()) {
            val cityCoords = resolveApproximateCoords(cleanFallback, cleanFallback, "")
            if (cityCoords != null) {
                return Triple(cityCoords.first, cityCoords.second, cleanFallback)
            }
        }
        return null
    }

    /**
     * Searches and filters Find Labour results:
     * 1. Always shows ONLY labourers marked available (`availableForWork == true`).
     * 2. Searches by skill (`occupation`) or name (`fullName`) first.
     * 3. If the user types random text or nothing matches the search query, falls back to
     *    showing ALL available labourers sorted nearest first.
     * 4. Uses live location when available; if denied, falls back to selected city/district (or profile city).
     */
    fun searchAndFilterLabourProfiles(
        workers: List<LabourProfile>,
        filters: FindLabourFilterState,
        ratingsByLabourId: Map<String, List<WorkerRating>> = emptyMap(),
        fallbackCity: String = "",
        searchLanguage: com.example.ui.i18n.AppLanguage = com.example.ui.i18n.AppLanguage.EN
    ): FindLabourSearchResult {
        val availableWorkers = workers.filter {
            it.availableForWork && (!filters.availableOnly || !it.isBusy)
        }
        val ref = resolveSearchReferenceLocation(filters, fallbackCity)
        val refLat = ref?.first
        val refLng = ref?.second
        val refLabel = ref?.third.orEmpty()

        val normQuery = filters.query.trim().lowercase()
        val normState = filters.state.trim()
        val normDistrict = filters.district.trim()
        val normCity = filters.cityOrVillage.trim()
        val normWork = filters.workType.trim()
        val selectedOccupationsCanonical = filters.occupations
            .map { OccupationCatalog.canonicalize(it).lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
        val normSkillLevel = SkillLevel.fromStorage(filters.skillLevel)
        val normLang = filters.language.trim()

        fun sortWorkers(list: List<LabourProfile>): List<LabourProfile> {
            return if (refLat != null && refLng != null) {
                list.sortedWith(
                    compareBy<LabourProfile> { it.isBusy }
                        .thenBy {
                            distanceToProfileKm(it, refLat, refLng) ?: Double.MAX_VALUE
                        }.thenByDescending {
                            effectiveRatingAndCount(it, ratingsByLabourId[it.id].orEmpty()).first
                        }
                )
            } else {
                list.sortedWith(
                    compareBy<LabourProfile> { it.isBusy }
                        .thenByDescending {
                            effectiveRatingAndCount(it, ratingsByLabourId[it.id].orEmpty()).first
                        }.thenByDescending {
                            effectiveRatingAndCount(it, ratingsByLabourId[it.id].orEmpty()).second
                        }
                )
            }
        }

        val structuredMatches = availableWorkers.filter { w ->
            if (normState.isNotEmpty() && !w.state.equals(normState, ignoreCase = true)) {
                return@filter false
            }
            if (normDistrict.isNotEmpty() && !w.district.equals(normDistrict, ignoreCase = true)) {
                return@filter false
            }
            if (normCity.isNotEmpty() && !w.village.equals(normCity, ignoreCase = true)) {
                return@filter false
            }
            if (filters.nearMeEnabled && refLat != null && refLng != null) {
                val dist = distanceToProfileKm(w, refLat, refLng) ?: return@filter false
                if (dist > filters.nearMeRadiusKm.toDouble()) return@filter false
            }
            if (filters.minRating > 0.0) {
                val (rating, count) = effectiveRatingAndCount(w, ratingsByLabourId[w.id].orEmpty())
                if (count == 0 || rating < filters.minRating) return@filter false
            }
            if (normWork.isNotEmpty()) {
                val normWorkCanon = OccupationCatalog.canonicalize(normWork)
                val workerOccs = w.effectiveOccupations.map { OccupationCatalog.canonicalize(it) }
                if (workerOccs.none { it.equals(normWorkCanon, ignoreCase = true) }) {
                    return@filter false
                }
            }
            if (selectedOccupationsCanonical.isNotEmpty()) {
                val workerOccs = w.effectiveOccupations.map { OccupationCatalog.canonicalize(it).lowercase() }
                if (workerOccs.none { it in selectedOccupationsCanonical }) {
                    return@filter false
                }
            }
            if (normSkillLevel != SkillLevel.UNSPECIFIED) {
                if (w.skillLevelEnum != normSkillLevel) return@filter false
            }
            if (normLang.isNotEmpty() && w.languages.none { it.equals(normLang, ignoreCase = true) }) {
                return@filter false
            }
            if (!filters.experienceRange.matches(w.experienceYears)) {
                return@filter false
            }
            true
        }

        if (normQuery.isNotEmpty()) {
            val queryMatches = structuredMatches.filter { w ->
                w.fullName.lowercase().contains(normQuery) ||
                    w.village.lowercase().contains(normQuery) ||
                    w.district.lowercase().contains(normQuery) ||
                    OccupationCatalog.matchesWorkerOccupations(
                        primaryOccupation = w.occupation,
                        occupationsList = w.occupations,
                        query = normQuery,
                        lang = searchLanguage
                    )
            }
            if (queryMatches.isNotEmpty()) {
                return FindLabourSearchResult(
                    workers = sortWorkers(queryMatches),
                    usedNearbyFallback = false,
                    referenceLat = refLat,
                    referenceLng = refLng,
                    referenceLabel = refLabel
                )
            }
            return FindLabourSearchResult(
                workers = sortWorkers(availableWorkers),
                usedNearbyFallback = availableWorkers.isNotEmpty(),
                referenceLat = refLat,
                referenceLng = refLng,
                referenceLabel = refLabel
            )
        }

        return FindLabourSearchResult(
            workers = sortWorkers(structuredMatches),
            usedNearbyFallback = false,
            referenceLat = refLat,
            referenceLng = refLng,
            referenceLabel = refLabel
        )
    }

    fun filterLabourProfiles(
        workers: List<LabourProfile>,
        filters: FindLabourFilterState,
        ratingsByLabourId: Map<String, List<WorkerRating>> = emptyMap(),
        fallbackCity: String = ""
    ): List<LabourProfile> = searchAndFilterLabourProfiles(
        workers = workers,
        filters = filters,
        ratingsByLabourId = ratingsByLabourId,
        fallbackCity = fallbackCity
    ).workers
}

@Keep
data class WorkPost(
    val id: String = "",
    val contractorId: String = "",
    val contractorName: String = "",
    val contractorPhone: String = "",
    val title: String = "",
    val workType: String = "General Construction",
    val description: String = "",
    val location: String = "",
    val sitePhotos: List<String> = emptyList(),
    val dailyWage: Int = 0,
    val workersNeeded: Int = 1,
    val startDate: String = "",
    val durationDays: Int = 1,
    val workingHours: String = "8 hours",
    val safetyFacilities: List<String> = emptyList(),
    val status: String = "OPEN", // OPEN, FILLED, CLOSED
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
data class JobJoinRequest(
    val id: String = "",
    val postId: String = "",
    val postTitle: String = "",
    val labourId: String = "",
    val labourName: String = "",
    val labourPhone: String = "",
    val contractorId: String = "",
    val status: String = "PENDING", // PENDING, ACCEPTED, REJECTED, WITHDRAWN
    val createdAt: Timestamp? = null
)

@Keep
data class PlatformTransaction(
    val id: String = "",
    val transactionId: String = "",
    val payerId: String = "",
    val payerName: String = "",
    val receiverId: String = "",
    val receiverName: String = "",
    val jobId: String = "",
    val jobTitle: String = "",
    val amount: Int = 0,
    val method: String = "ONLINE", // ONLINE or CASH
    val status: String = "SUCCESS", // SUCCESS, PENDING, FAILED
    val createdAt: Timestamp? = null
)
