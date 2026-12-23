package com.example.data

import com.google.firebase.firestore.DocumentSnapshot
import java.util.Locale

/**
 * Null-safe, schema-tolerant Firestore DocumentSnapshot mappers for all Mitr domain models.
 *
 * Uses `DocumentSnapshot.ServerTimestampBehavior.ESTIMATE` so locally written
 * `FieldValue.serverTimestamp()` values never resolve as null during immediate UI updates,
 * and safe `Number` coercion because Firestore returns integer fields as `Long`.
 */
object FirestoreMappers {

    private fun DocumentSnapshot.ts(field: String): AppTimestamp? {
        val raw = getTimestamp(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        if (raw != null) return AppTimestamp(raw.seconds, raw.nanoseconds)
        val iso = getString(field)
        return AppTimestamp.parseIso(iso)
    }

    private fun DocumentSnapshot.str(field: String, default: String = ""): String =
        getString(field) ?: default

    private fun DocumentSnapshot.bool(field: String, default: Boolean = false): Boolean =
        getBoolean(field) ?: default

    private fun DocumentSnapshot.intVal(field: String, default: Int = 0): Int =
        (get(field) as? Number)?.toInt() ?: default

    private fun DocumentSnapshot.longVal(field: String, default: Long = 0L): Long =
        (get(field) as? Number)?.toLong() ?: default

    private fun DocumentSnapshot.doubleVal(field: String, default: Double = 0.0): Double =
        (get(field) as? Number)?.toDouble() ?: default

    private fun DocumentSnapshot.stringList(field: String, default: List<String> = emptyList()): List<String> {
        val raw = get(field) as? List<*> ?: return default
        return raw.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
    }

    private fun DocumentSnapshot.stringMap(field: String): Map<String, String> {
        val raw = get(field) as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<String, String>(raw.size)
        raw.forEach { (k, v) ->
            val key = k?.toString()
            val value = v?.toString()
            if (!key.isNullOrBlank() && value != null) {
                out[key] = value
            }
        }
        return out
    }

    private fun DocumentSnapshot.doubleMap(field: String): Map<String, Double> {
        val raw = get(field) as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<String, Double>(raw.size)
        raw.forEach { (k, v) ->
            val key = k?.toString()
            val value = (v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull()
            if (!key.isNullOrBlank() && value != null) {
                out[key] = value
            }
        }
        return out
    }

    private fun anyToMillis(raw: Any?): Long = when (raw) {
        is com.google.firebase.Timestamp -> raw.toDate().time
        is Number -> raw.toLong()
        else -> 0L
    }

    fun toUserAccount(doc: DocumentSnapshot): UserAccount {
        val rawTheme = doc.getString("themePreference")
            ?: doc.getString("themeMode")
            ?: "LIGHT"
        val normalizedTheme = if (rawTheme.trim().equals("dark", ignoreCase = true)) "dark" else "light"
        val resolvedPhone = doc.str("mobileNumber").ifBlank { doc.str("phone") }

        return UserAccount(
            id = doc.id,
            userId = doc.str("userId", doc.id),
            role = doc.str("role", UserRole.LABOUR.name),
            displayName = doc.str("displayName"),
            email = doc.str("email"),
            googlePhotoUrl = doc.str("googlePhotoUrl"),
            mobileNumber = resolvedPhone,
            mobileOtpVerified = doc.bool("mobileOtpVerified", false),
            companyName = doc.str("companyName"),
            city = doc.str("city"),
            address = doc.str("address"),
            languageCode = doc.str("languageCode", "en"),
            themeMode = normalizedTheme,
            profileCompleted = doc.bool("profileCompleted", false),
            privacyConsentAccepted = doc.bool("privacyConsentAccepted", false),
            sampleSeeded = doc.bool("sampleSeeded", false),
            kycStatus = doc.str("kycStatus", "PENDING"),
            kycIdType = doc.str("kycIdType", "Aadhaar Card"),
            kycIdNumber = doc.str("kycIdNumber"),
            kycSelfieUri = doc.str("kycSelfieUri"),
            kycRejectReason = doc.str("kycRejectReason"),
            dateOfBirth = doc.str("dateOfBirth"),
            lastSignInAt = doc.ts("lastSignInAt"),
            createdAt = doc.ts("createdAt"),
            updatedAt = doc.ts("updatedAt")
        )
    }

    fun toLabourProfile(doc: DocumentSnapshot): LabourProfile {
        val primaryOcc = doc.str("occupation", "Mason")
        val occList = doc.stringList("occupations").ifEmpty { listOfNotNull(primaryOcc.takeIf { it.isNotBlank() }) }
        return LabourProfile(
            id = doc.id,
            userId = doc.str("userId"),
            fullName = doc.str("fullName"),
            photoUri = doc.str("photoUri"),
            avatarColorIndex = doc.intVal("avatarColorIndex", 0),
            dateOfBirth = doc.str("dateOfBirth"),
            age = doc.intVal("age", 0),
            gender = doc.str("gender", "MALE"),
            occupation = primaryOcc.ifBlank { occList.firstOrNull() ?: "Mason" },
            occupations = occList,
            skillLevel = doc.str("skillLevel"),
            experienceYears = doc.intVal("experienceYears", 0),
            education = doc.str("education", "10th"),
            languages = doc.stringList("languages", listOf("Hindi")).ifEmpty { listOf("Hindi") },
            village = doc.str("village"),
            district = doc.str("district"),
            state = doc.str("state"),
            pincode = doc.str("pincode"),
            fullAddress = doc.str("fullAddress"),
            latitude = doc.doubleVal("latitude", 0.0),
            longitude = doc.doubleVal("longitude", 0.0),
            workTimings = doc.str("workTimings", "8:00 AM - 5:00 PM"),
            expectedDailyWage = doc.intVal("expectedDailyWage", 0),
            availableForWork = doc.bool("availableForWork", true),
            consentVisible = doc.bool("consentVisible", false),
            phoneVerified = doc.bool("phoneVerified", false),
            rating = doc.doubleVal("rating", 0.0),
            ratingCount = doc.intVal("ratingCount", 0),
            lastRatedHireId = doc.str("lastRatedHireId"),
            totalDaysWorked = doc.intVal("totalDaysWorked", 0),
            sampleRecord = doc.bool("sampleRecord", false),
            isBusy = doc.bool("isBusy", false),
            hiredByContractorId = doc.str("hiredByContractorId"),
            currentHireRequestId = doc.str("currentHireRequestId"),
            createdAt = doc.ts("createdAt"),
            updatedAt = doc.ts("updatedAt")
        )
    }

    fun toPaymentDetails(doc: DocumentSnapshot): PaymentDetails = PaymentDetails(
        id = doc.id,
        userId = doc.str("userId"),
        labourId = doc.str("labourId", doc.id),
        mobileNumber = doc.str("mobileNumber"),
        upiId = doc.str("upiId"),
        consentSubscribedContact = doc.bool("consentSubscribedContact", false),
        approvedContractorIds = doc.stringList("approvedContractorIds"),
        createdAt = doc.ts("createdAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toWorkerRating(doc: DocumentSnapshot): WorkerRating = WorkerRating(
        id = doc.id,
        hireId = doc.str("hireId", doc.id),
        contractorId = doc.str("contractorId"),
        contractorName = doc.str("contractorName"),
        labourId = doc.str("labourId"),
        labourOwnerUid = doc.str("labourOwnerUid"),
        stars = doc.intVal("stars", 5),
        comment = doc.str("comment"),
        createdAt = doc.ts("createdAt")
    )

    fun toContactRequest(doc: DocumentSnapshot): ContactRequest = ContactRequest(
        id = doc.id,
        contractorId = doc.str("contractorId"),
        contractorName = doc.str("contractorName"),
        companyName = doc.str("companyName"),
        siteName = doc.str("siteName"),
        labourId = doc.str("labourId"),
        labourOwnerUid = doc.str("labourOwnerUid"),
        labourName = doc.str("labourName"),
        message = doc.str("message"),
        status = doc.str("status", RequestStatus.PENDING.name),
        participantUids = doc.stringList("participantUids"),
        dismissedByUids = doc.stringList("dismissedByUids"),
        createdAt = doc.ts("createdAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toMonthlyAttendance(doc: DocumentSnapshot): MonthlyAttendance = MonthlyAttendance(
        id = doc.id,
        hireId = doc.str("hireId"),
        labourId = doc.str("labourId"),
        labourOwnerUid = doc.str("labourOwnerUid"),
        labourName = doc.str("labourName"),
        contractorId = doc.str("contractorId"),
        contractorName = doc.str("contractorName"),
        siteName = doc.str("siteName"),
        yearMonth = doc.str("yearMonth", BharatConstants.currentYearMonth()),
        dailyWage = doc.intVal("dailyWage", 700),
        overtimeRate = doc.intVal("overtimeRate", 100),
        dayStatuses = doc.stringMap("dayStatuses"),
        dayOvertime = doc.doubleMap("dayOvertime"),
        dayCheckIns = doc.stringMap("dayCheckIns"),
        dayCheckOuts = doc.stringMap("dayCheckOuts"),
        daySites = doc.stringMap("daySites"),
        participantUids = doc.stringList("participantUids"),
        createdAt = doc.ts("createdAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toAttendanceEditLog(doc: DocumentSnapshot): AttendanceEditLog = AttendanceEditLog(
        id = doc.id,
        attendanceId = doc.str("attendanceId"),
        hireId = doc.str("hireId"),
        contractorId = doc.str("contractorId"),
        contractorName = doc.str("contractorName"),
        labourId = doc.str("labourId"),
        labourOwnerUid = doc.str("labourOwnerUid"),
        labourName = doc.str("labourName"),
        yearMonth = doc.str("yearMonth"),
        dayKey = doc.str("dayKey"),
        oldStatus = doc.str("oldStatus", "UNMARKED"),
        newStatus = doc.str("newStatus"),
        oldOvertime = doc.doubleVal("oldOvertime", 0.0),
        newOvertime = doc.doubleVal("newOvertime", 0.0),
        editorUid = doc.str("editorUid"),
        editorName = doc.str("editorName"),
        participantUids = doc.stringList("participantUids"),
        dismissedByUids = doc.stringList("dismissedByUids"),
        editedAt = doc.ts("editedAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toSalaryRecord(doc: DocumentSnapshot): SalaryRecord = SalaryRecord(
        id = doc.id,
        labourId = doc.str("labourId"),
        labourOwnerUid = doc.str("labourOwnerUid"),
        labourName = doc.str("labourName"),
        contractorId = doc.str("contractorId"),
        contractorName = doc.str("contractorName"),
        siteName = doc.str("siteName"),
        yearMonth = doc.str("yearMonth", BharatConstants.currentYearMonth()),
        dailyWage = doc.intVal("dailyWage", 700),
        daysPresent = doc.intVal("daysPresent", 0),
        halfDays = doc.intVal("halfDays", 0),
        overtimeHours = doc.doubleVal("overtimeHours", 0.0),
        overtimeRate = doc.intVal("overtimeRate", 100),
        bonus = doc.intVal("bonus", 0),
        advance = doc.intVal("advance", 0),
        deductions = doc.intVal("deductions", 0),
        netPayable = doc.intVal("netPayable", 0),
        status = doc.str("status", SalaryStatus.PENDING.name),
        upiRef = doc.str("upiRef"),
        paidDate = doc.str("paidDate"),
        labourConfirmation = doc.str("labourConfirmation", LabourConfirmation.AWAITING.name),
        disputeNote = doc.str("disputeNote"),
        participantUids = doc.stringList("participantUids"),
        dismissedByUids = doc.stringList("dismissedByUids"),
        createdAt = doc.ts("createdAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toHireRequest(doc: DocumentSnapshot): HireRequest = HireRequest(
        id = doc.id,
        contractorId = doc.str("contractorId"),
        contractorName = doc.str("contractorName"),
        companyName = doc.str("companyName"),
        senderRole = doc.str("senderRole", UserRole.CONTRACTOR.name),
        jobTitle = doc.str("jobTitle"),
        siteName = doc.str("siteName"),
        generalPlace = doc.str("generalPlace"),
        labourId = doc.str("labourId"),
        labourOwnerUid = doc.str("labourOwnerUid"),
        labourName = doc.str("labourName"),
        offeredDailyWage = doc.intVal("offeredDailyWage", 700),
        startDate = doc.str("startDate"),
        notes = doc.str("notes"),
        status = doc.str("status", HireStatus.PENDING.name),
        deliveryStatus = doc.str("deliveryStatus", "SENT"),
        replyHistory = doc.stringList("replyHistory"),
        dismissedByUids = doc.stringList("dismissedByUids"),
        rated = doc.bool("rated", false),
        participantUids = doc.stringList("participantUids"),
        idempotencyKey = doc.str("idempotencyKey"),
        isManagedWorker = doc.bool("isManagedWorker", false),
        managedCreatorUid = doc.str("managedCreatorUid"),
        lastMessageText = doc.str("lastMessageText"),
        lastMessageSenderUid = doc.str("lastMessageSenderUid"),
        lastMessageAt = doc.ts("lastMessageAt"),
        createdAt = doc.ts("createdAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toHireMessage(doc: DocumentSnapshot): HireMessage = HireMessage(
        id = doc.id,
        hireId = doc.str("hireId"),
        clientMessageId = doc.str("clientMessageId", doc.id),
        senderUid = doc.str("senderUid"),
        senderName = doc.str("senderName"),
        senderRole = doc.str("senderRole", UserRole.CONTRACTOR.name),
        recipientUid = doc.str("recipientUid"),
        text = doc.str("text"),
        status = doc.str("status", HireMessageStatus.SENT.name),
        participantUids = doc.stringList("participantUids"),
        createdAt = doc.ts("createdAt"),
        deliveredAt = doc.ts("deliveredAt"),
        seenAt = doc.ts("seenAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toOfferAddress(doc: DocumentSnapshot): OfferAddress = OfferAddress(
        id = doc.id,
        hireId = doc.str("hireId", doc.id),
        senderId = doc.str("senderId"),
        labourOwnerUid = doc.str("labourOwnerUid"),
        fullAddress = doc.str("fullAddress"),
        senderPhone = doc.str("senderPhone"),
        createdAt = doc.ts("createdAt")
    )

    fun toSupportTicket(doc: DocumentSnapshot): SupportTicket = SupportTicket(
        id = doc.id,
        userId = doc.str("userId"),
        userName = doc.str("userName"),
        userEmail = doc.str("userEmail"),
        mobileNumber = doc.str("mobileNumber"),
        question = doc.str("question"),
        aiSummary = doc.str("aiSummary"),
        screenshotUri = doc.str("screenshotUri"),
        urgent = doc.bool("urgent", false),
        status = doc.str("status", TicketStatus.OPEN.name),
        adminReply = doc.str("adminReply"),
        createdAt = doc.ts("createdAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toBlockedUser(doc: DocumentSnapshot): BlockedUser = BlockedUser(
        id = doc.id,
        blockerId = doc.str("blockerId"),
        blockedUserId = doc.str("blockedUserId"),
        blockedName = doc.str("blockedName"),
        createdAt = doc.ts("createdAt")
    )

    fun toWorkPost(doc: DocumentSnapshot): WorkPost = WorkPost(
        id = doc.id,
        contractorId = doc.str("contractorId"),
        contractorName = doc.str("contractorName"),
        contractorPhone = doc.str("contractorPhone"),
        title = doc.str("title"),
        workType = doc.str("workType", "General Construction"),
        description = doc.str("description"),
        location = doc.str("location"),
        sitePhotos = doc.stringList("sitePhotos"),
        dailyWage = doc.intVal("dailyWage", 0),
        workersNeeded = doc.intVal("workersNeeded", 1),
        startDate = doc.str("startDate"),
        durationDays = doc.intVal("durationDays", 1),
        workingHours = doc.str("workingHours", "8 hours"),
        safetyFacilities = doc.stringList("safetyFacilities"),
        status = doc.str("status", "OPEN"),
        createdAt = doc.ts("createdAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toJobJoinRequest(doc: DocumentSnapshot): JobJoinRequest = JobJoinRequest(
        id = doc.id,
        postId = doc.str("postId"),
        postTitle = doc.str("postTitle"),
        labourId = doc.str("labourId"),
        labourName = doc.str("labourName"),
        labourPhone = doc.str("labourPhone"),
        contractorId = doc.str("contractorId"),
        status = doc.str("status", "PENDING"),
        createdAt = doc.ts("createdAt")
    )

    fun toPlatformTransaction(doc: DocumentSnapshot): PlatformTransaction = PlatformTransaction(
        id = doc.id,
        transactionId = doc.str("transactionId"),
        payerId = doc.str("payerId"),
        payerName = doc.str("payerName"),
        receiverId = doc.str("receiverId"),
        receiverName = doc.str("receiverName"),
        jobId = doc.str("jobId"),
        jobTitle = doc.str("jobTitle"),
        amount = doc.intVal("amount", 0),
        method = doc.str("method", "ONLINE"),
        status = doc.str("status", "SUCCESS"),
        createdAt = doc.ts("createdAt")
    )

    fun toProblemPost(doc: DocumentSnapshot): ProblemPost = ProblemPost(
        id = doc.id,
        guestId = doc.str("guestId"),
        guestName = doc.str("guestName"),
        guestPhone = doc.str("guestPhone"),
        title = doc.str("title"),
        description = doc.str("description"),
        category = doc.str("category", "Plumbing"),
        location = doc.str("location"),
        preferredDate = doc.str("preferredDate"),
        urgency = doc.str("urgency", ProblemUrgency.NORMAL.name),
        status = doc.str("status", ProblemStatus.OPEN.name),
        mediaCount = doc.intVal("mediaCount", 0),
        coverMediaUri = doc.str("coverMediaUri"),
        coverMediaType = doc.str("coverMediaType"),
        requestCount = doc.intVal("requestCount", 0),
        acceptedLabourId = doc.str("acceptedLabourId"),
        acceptedLabourName = doc.str("acceptedLabourName"),
        acceptedLabourPhone = doc.str("acceptedLabourPhone"),
        workDoneRequested = doc.bool("workDoneRequested", false),
        workDoneRequestedAt = doc.ts("workDoneRequestedAt"),
        solvedAt = doc.ts("solvedAt"),
        deleteAfterAt = doc.ts("deleteAfterAt"),
        createdAt = doc.ts("createdAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toProblemPrivateContact(doc: DocumentSnapshot): ProblemPrivateContact = ProblemPrivateContact(
        postId = doc.str("postId"),
        guestId = doc.str("guestId"),
        guestPhone = doc.str("guestPhone"),
        guestFullAddress = doc.str("guestFullAddress"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toPostMedia(doc: DocumentSnapshot): PostMedia = PostMedia(
        id = doc.id,
        postId = doc.str("postId"),
        ownerId = doc.str("ownerId"),
        mediaType = doc.str("mediaType", "IMAGE"),
        mimeType = doc.str("mimeType", "image/jpeg"),
        fileName = doc.str("fileName"),
        sizeBytes = doc.intVal("sizeBytes", 0),
        orderIndex = doc.intVal("orderIndex", 0),
        dataUri = doc.str("dataUri"),
        thumbnailDataUri = doc.str("thumbnailDataUri"),
        durationMs = doc.longVal("durationMs", 0L),
        createdAt = doc.ts("createdAt")
    )

    fun toSolveRequest(doc: DocumentSnapshot): SolveRequest = SolveRequest(
        id = doc.id,
        postId = doc.str("postId"),
        postTitle = doc.str("postTitle"),
        postCategory = doc.str("postCategory"),
        postLocation = doc.str("postLocation"),
        guestId = doc.str("guestId"),
        guestName = doc.str("guestName"),
        guestPhone = doc.str("guestPhone"),
        labourId = doc.str("labourId"),
        labourName = doc.str("labourName"),
        labourPhone = doc.str("labourPhone"),
        labourOccupation = doc.str("labourOccupation"),
        message = doc.str("message"),
        estimatedPrice = doc.str("estimatedPrice"),
        estimatedTime = doc.str("estimatedTime"),
        status = doc.str("status", SolveRequestStatus.PENDING.name),
        participantUids = doc.stringList("participantUids"),
        dismissedByUids = doc.stringList("dismissedByUids"),
        createdAt = doc.ts("createdAt"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toAppRemoteConfig(doc: DocumentSnapshot): AppRemoteConfig = AppRemoteConfig(
        id = doc.id,
        latestVersionCode = doc.intVal("latestVersionCode", 1).coerceAtLeast(1),
        latestVersionName = doc.str("latestVersionName", "1.0").ifBlank { "1.0" },
        minSupportedVersionCode = doc.intVal("minSupportedVersionCode", 1).coerceAtLeast(1),
        forceUpdate = doc.bool("forceUpdate", false),
        updateTitle = doc.str("updateTitle", "New LAC update available"),
        updateNotes = doc.str("updateNotes", "Bug fixes, speed improvements, and new features."),
        maintenanceMode = doc.bool("maintenanceMode", false),
        maintenanceMessage = doc.str(
            "maintenanceMessage",
            "LAC is undergoing quick maintenance. Please check back shortly."
        ),
        announcementBanner = doc.str("announcementBanner"),
        announcementActive = doc.bool("announcementActive", false),
        enableProblemPosting = doc.bool("enableProblemPosting", true),
        enableLuckyAi = doc.bool("enableLuckyAi", true),
        playStoreUrl = doc.str("playStoreUrl"),
        updatedBy = doc.str("updatedBy"),
        updatedAt = doc.ts("updatedAt")
    )

    fun toNotificationPreferences(doc: DocumentSnapshot): NotificationPreferences {
        @Suppress("UNCHECKED_CAST")
        val map = doc.get("notificationSettings") as? Map<String, Any?> ?: emptyMap()
        return NotificationPreferences(
            paymentsEnabled = map["payments"] as? Boolean ?: true,
            roleEnabled = map["role"] as? Boolean ?: true,
            offersEnabled = map["offers"] as? Boolean ?: true,
            systemEnabled = map["system"] as? Boolean ?: true
        )
    }

    fun normalizeThemePreference(raw: String): String =
        if (raw.trim().lowercase(Locale.US) == "dark") "DARK" else "LIGHT"
}
