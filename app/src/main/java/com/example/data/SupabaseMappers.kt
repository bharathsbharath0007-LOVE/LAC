package com.example.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JSON <-> Kotlin model mappers for Supabase PostgreSQL snake_case tables.
 */
object SupabaseMappers {

    private fun JSONObject.optStr(key: String, default: String = ""): String =
        if (isNull(key)) default else optString(key, default)

    private fun JSONObject.optTs(key: String): AppTimestamp? =
        if (isNull(key)) null else AppTimestamp.parseIso(optString(key, ""))

    private fun JSONObject.optStringList(key: String): List<String> {
        val arr = optJSONArray(key) ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "")
                if (item.isNotEmpty()) add(item)
            }
        }
    }

    private fun JSONObject.optStringMap(key: String): Map<String, String> {
        val obj = optJSONObject(key) ?: return emptyMap()
        val out = linkedMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!obj.isNull(k)) out[k] = obj.optString(k, "")
        }
        return out
    }

    private fun JSONObject.optDoubleMap(key: String): Map<String, Double> {
        val obj = optJSONObject(key) ?: return emptyMap()
        val out = linkedMapOf<String, Double>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!obj.isNull(k)) out[k] = obj.optDouble(k, 0.0)
        }
        return out
    }

    fun <T> JSONArray.mapObjects(mapper: (JSONObject) -> T): List<T> = buildList(length()) {
        for (i in 0 until length()) {
            optJSONObject(i)?.let { add(mapper(it)) }
        }
    }

    fun listToJsonArray(items: List<String>): JSONArray = JSONArray().apply {
        items.forEach { put(it) }
    }

    fun stringMapToJson(map: Map<String, String>): JSONObject = JSONObject().apply {
        map.forEach { (k, v) -> put(k, v) }
    }

    fun doubleMapToJson(map: Map<String, Double>): JSONObject = JSONObject().apply {
        map.forEach { (k, v) -> put(k, v) }
    }

    fun toUserAccount(j: JSONObject): UserAccount = UserAccount(
        id = j.optStr("id"),
        userId = j.optStr("user_id", j.optStr("id")),
        role = j.optStr("role", UserRole.LABOUR.name),
        displayName = j.optStr("display_name"),
        email = j.optStr("email"),
        googlePhotoUrl = j.optStr("google_photo_url"),
        mobileNumber = j.optStr("mobile_number"),
        mobileOtpVerified = j.optBoolean("mobile_otp_verified", false),
        companyName = j.optStr("company_name"),
        city = j.optStr("city"),
        address = j.optStr("address"),
        languageCode = j.optStr("language_code", "en"),
        themeMode = j.optStr("theme_mode", "light"),
        profileCompleted = j.optBoolean("profile_completed", false),
        privacyConsentAccepted = j.optBoolean("privacy_consent_accepted", false),
        sampleSeeded = j.optBoolean("sample_seeded", false),
        kycStatus = j.optStr("kyc_status", "PENDING"),
        kycIdType = j.optStr("kyc_id_type", "Aadhaar Card"),
        kycIdNumber = j.optStr("kyc_id_number"),
        kycSelfieUri = j.optStr("kyc_selfie_uri"),
        kycRejectReason = j.optStr("kyc_reject_reason"),
        dateOfBirth = j.optStr("date_of_birth"),
        lastSignInAt = j.optTs("last_sign_in_at"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toLabourProfile(j: JSONObject): LabourProfile = LabourProfile(
        id = j.optStr("id"),
        userId = j.optStr("user_id"),
        fullName = j.optStr("full_name"),
        photoUri = j.optStr("photo_uri"),
        avatarColorIndex = j.optInt("avatar_color_index", 0),
        dateOfBirth = j.optStr("date_of_birth"),
        age = j.optInt("age", 0),
        gender = j.optStr("gender", "MALE"),
        occupation = j.optStr("occupation", "Mason"),
        experienceYears = j.optInt("experience_years", 0),
        education = j.optStr("education", "10th"),
        languages = j.optStringList("languages").ifEmpty { listOf("Hindi") },
        village = j.optStr("village"),
        district = j.optStr("district"),
        state = j.optStr("state"),
        pincode = j.optStr("pincode"),
        fullAddress = j.optStr("full_address"),
        latitude = j.optDouble("latitude", 0.0),
        longitude = j.optDouble("longitude", 0.0),
        workTimings = j.optStr("work_timings", "8:00 AM - 5:00 PM"),
        expectedDailyWage = j.optInt("expected_daily_wage", 0),
        availableForWork = j.optBoolean("available_for_work", true),
        consentVisible = j.optBoolean("consent_visible", false),
        phoneVerified = j.optBoolean("phone_verified", false),
        rating = j.optDouble("rating", 0.0),
        ratingCount = j.optInt("rating_count", 0),
        lastRatedHireId = j.optStr("last_rated_hire_id"),
        totalDaysWorked = j.optInt("total_days_worked", 0),
        sampleRecord = j.optBoolean("sample_record", false),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toPaymentDetails(j: JSONObject): PaymentDetails = PaymentDetails(
        id = j.optStr("id"),
        userId = j.optStr("user_id"),
        labourId = j.optStr("labour_id"),
        mobileNumber = j.optStr("mobile_number"),
        upiId = j.optStr("upi_id"),
        consentSubscribedContact = j.optBoolean("consent_subscribed_contact", false),
        approvedContractorIds = j.optStringList("approved_contractor_ids"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toContactRequest(j: JSONObject): ContactRequest = ContactRequest(
        id = j.optStr("id"),
        contractorId = j.optStr("contractor_id"),
        contractorName = j.optStr("contractor_name"),
        companyName = j.optStr("company_name"),
        siteName = j.optStr("site_name"),
        labourId = j.optStr("labour_id"),
        labourOwnerUid = j.optStr("labour_owner_uid"),
        labourName = j.optStr("labour_name"),
        message = j.optStr("message"),
        status = j.optStr("status", RequestStatus.PENDING.name),
        participantUids = j.optStringList("participant_uids"),
        dismissedByUids = j.optStringList("dismissed_by_uids"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toMonthlyAttendance(j: JSONObject): MonthlyAttendance = MonthlyAttendance(
        id = j.optStr("id"),
        hireId = j.optStr("hire_id"),
        labourId = j.optStr("labour_id"),
        labourOwnerUid = j.optStr("labour_owner_uid"),
        labourName = j.optStr("labour_name"),
        contractorId = j.optStr("contractor_id"),
        contractorName = j.optStr("contractor_name"),
        siteName = j.optStr("site_name"),
        yearMonth = j.optStr("year_month", BharatConstants.currentYearMonth()),
        dailyWage = j.optInt("daily_wage", 700),
        overtimeRate = j.optInt("overtime_rate", 100),
        dayStatuses = j.optStringMap("day_statuses"),
        dayOvertime = j.optDoubleMap("day_overtime"),
        dayCheckIns = j.optStringMap("day_check_ins"),
        dayCheckOuts = j.optStringMap("day_check_outs"),
        daySites = j.optStringMap("day_sites"),
        participantUids = j.optStringList("participant_uids"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toAttendanceEditLog(j: JSONObject): AttendanceEditLog = AttendanceEditLog(
        id = j.optStr("id"),
        attendanceId = j.optStr("attendance_id"),
        hireId = j.optStr("hire_id"),
        contractorId = j.optStr("contractor_id"),
        contractorName = j.optStr("contractor_name"),
        labourId = j.optStr("labour_id"),
        labourOwnerUid = j.optStr("labour_owner_uid"),
        labourName = j.optStr("labour_name"),
        yearMonth = j.optStr("year_month"),
        dayKey = j.optStr("day_key"),
        oldStatus = j.optStr("old_status", "UNMARKED"),
        newStatus = j.optStr("new_status"),
        oldOvertime = j.optDouble("old_overtime", 0.0),
        newOvertime = j.optDouble("new_overtime", 0.0),
        editorUid = j.optStr("editor_uid"),
        editorName = j.optStr("editor_name"),
        participantUids = j.optStringList("participant_uids"),
        dismissedByUids = j.optStringList("dismissed_by_uids"),
        editedAt = j.optTs("edited_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toSalaryRecord(j: JSONObject): SalaryRecord = SalaryRecord(
        id = j.optStr("id"),
        labourId = j.optStr("labour_id"),
        labourOwnerUid = j.optStr("labour_owner_uid"),
        labourName = j.optStr("labour_name"),
        contractorId = j.optStr("contractor_id"),
        contractorName = j.optStr("contractor_name"),
        siteName = j.optStr("site_name"),
        yearMonth = j.optStr("year_month", BharatConstants.currentYearMonth()),
        dailyWage = j.optInt("daily_wage", 700),
        daysPresent = j.optInt("days_present", 0),
        halfDays = j.optInt("half_days", 0),
        overtimeHours = j.optDouble("overtime_hours", 0.0),
        overtimeRate = j.optInt("overtime_rate", 100),
        bonus = j.optInt("bonus", 0),
        advance = j.optInt("advance", 0),
        deductions = j.optInt("deductions", 0),
        netPayable = j.optInt("net_payable", 0),
        status = j.optStr("status", SalaryStatus.PENDING.name),
        upiRef = j.optStr("upi_ref"),
        paidDate = j.optStr("paid_date"),
        labourConfirmation = j.optStr("labour_confirmation", LabourConfirmation.AWAITING.name),
        disputeNote = j.optStr("dispute_note"),
        participantUids = j.optStringList("participant_uids"),
        dismissedByUids = j.optStringList("dismissed_by_uids"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toHireRequest(j: JSONObject): HireRequest = HireRequest(
        id = j.optStr("id"),
        contractorId = j.optStr("contractor_id"),
        contractorName = j.optStr("contractor_name"),
        companyName = j.optStr("company_name"),
        senderRole = j.optStr("sender_role", UserRole.CONTRACTOR.name),
        jobTitle = j.optStr("job_title"),
        siteName = j.optStr("site_name"),
        generalPlace = j.optStr("general_place"),
        labourId = j.optStr("labour_id"),
        labourOwnerUid = j.optStr("labour_owner_uid"),
        labourName = j.optStr("labour_name"),
        offeredDailyWage = j.optInt("offered_daily_wage", 700),
        startDate = j.optStr("start_date"),
        notes = j.optStr("notes"),
        status = j.optStr("status", HireStatus.PENDING.name),
        replyHistory = j.optStringList("reply_history"),
        dismissedByUids = j.optStringList("dismissed_by_uids"),
        rated = j.optBoolean("rated", false),
        participantUids = j.optStringList("participant_uids"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toWorkerRating(j: JSONObject): WorkerRating = WorkerRating(
        id = j.optStr("id"),
        hireId = j.optStr("hire_id"),
        contractorId = j.optStr("contractor_id"),
        contractorName = j.optStr("contractor_name"),
        labourId = j.optStr("labour_id"),
        labourOwnerUid = j.optStr("labour_owner_uid"),
        stars = j.optInt("stars", 5),
        comment = j.optStr("comment"),
        createdAt = j.optTs("created_at")
    )

    fun toOfferAddress(j: JSONObject): OfferAddress = OfferAddress(
        id = j.optStr("id"),
        hireId = j.optStr("hire_id"),
        senderId = j.optStr("sender_id"),
        labourOwnerUid = j.optStr("labour_owner_uid"),
        fullAddress = j.optStr("full_address"),
        senderPhone = j.optStr("sender_phone"),
        createdAt = j.optTs("created_at")
    )

    fun toBlockedUser(j: JSONObject): BlockedUser = BlockedUser(
        id = j.optStr("id"),
        blockerId = j.optStr("blocker_id"),
        blockedUserId = j.optStr("blocked_user_id"),
        blockedName = j.optStr("blocked_name"),
        createdAt = j.optTs("created_at")
    )

    fun toProblemPost(j: JSONObject): ProblemPost = ProblemPost(
        id = j.optStr("id"),
        guestId = j.optStr("guest_id"),
        guestName = j.optStr("guest_name"),
        guestPhone = j.optStr("guest_phone"),
        title = j.optStr("title"),
        description = j.optStr("description"),
        category = j.optStr("category", "Plumbing"),
        location = j.optStr("location"),
        urgency = j.optStr("urgency", ProblemUrgency.NORMAL.name),
        status = j.optStr("status", ProblemStatus.OPEN.name),
        mediaCount = j.optInt("media_count", 0),
        coverMediaUri = j.optStr("cover_media_uri"),
        coverMediaType = j.optStr("cover_media_type"),
        requestCount = j.optInt("request_count", 0),
        acceptedLabourId = j.optStr("accepted_labour_id"),
        acceptedLabourName = j.optStr("accepted_labour_name"),
        acceptedLabourPhone = j.optStr("accepted_labour_phone"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toPostMedia(j: JSONObject): PostMedia = PostMedia(
        id = j.optStr("id"),
        postId = j.optStr("post_id"),
        ownerId = j.optStr("owner_id"),
        mediaType = j.optStr("media_type", "IMAGE"),
        mimeType = j.optStr("mime_type", "image/jpeg"),
        fileName = j.optStr("file_name"),
        sizeBytes = j.optInt("size_bytes", 0),
        orderIndex = j.optInt("order_index", 0),
        dataUri = j.optStr("data_uri"),
        thumbnailDataUri = j.optStr("thumbnail_data_uri"),
        durationMs = j.optLong("duration_ms", 0L),
        createdAt = j.optTs("created_at")
    )

    fun toSolveRequest(j: JSONObject): SolveRequest = SolveRequest(
        id = j.optStr("id"),
        postId = j.optStr("post_id"),
        postTitle = j.optStr("post_title"),
        postCategory = j.optStr("post_category"),
        postLocation = j.optStr("post_location"),
        guestId = j.optStr("guest_id"),
        guestName = j.optStr("guest_name"),
        guestPhone = j.optStr("guest_phone"),
        labourId = j.optStr("labour_id"),
        labourName = j.optStr("labour_name"),
        labourPhone = j.optStr("labour_phone"),
        labourOccupation = j.optStr("labour_occupation"),
        message = j.optStr("message"),
        estimatedPrice = j.optStr("estimated_price"),
        estimatedTime = j.optStr("estimated_time"),
        status = j.optStr("status", SolveRequestStatus.PENDING.name),
        participantUids = j.optStringList("participant_uids"),
        dismissedByUids = j.optStringList("dismissed_by_uids"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toSupportTicket(j: JSONObject): SupportTicket = SupportTicket(
        id = j.optStr("id"),
        userId = j.optStr("user_id"),
        userName = j.optStr("user_name"),
        userEmail = j.optStr("user_email"),
        mobileNumber = j.optStr("mobile_number"),
        question = j.optStr("question"),
        aiSummary = j.optStr("ai_summary"),
        screenshotUri = j.optStr("screenshot_uri"),
        urgent = j.optBoolean("urgent", false),
        status = j.optStr("status", TicketStatus.OPEN.name),
        adminReply = j.optStr("admin_reply"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toWorkPost(j: JSONObject): WorkPost = WorkPost(
        id = j.optStr("id"),
        contractorId = j.optStr("contractor_id"),
        contractorName = j.optStr("contractor_name"),
        contractorPhone = j.optStr("contractor_phone"),
        title = j.optStr("title"),
        workType = j.optStr("work_type", "General Construction"),
        description = j.optStr("description"),
        location = j.optStr("location"),
        sitePhotos = j.optStringList("site_photos"),
        dailyWage = j.optInt("daily_wage", 0),
        workersNeeded = j.optInt("workers_needed", 1),
        startDate = j.optStr("start_date"),
        durationDays = j.optInt("duration_days", 1),
        workingHours = j.optStr("working_hours", "8 hours"),
        safetyFacilities = j.optStringList("safety_facilities"),
        status = j.optStr("status", "OPEN"),
        createdAt = j.optTs("created_at"),
        updatedAt = j.optTs("updated_at")
    )

    fun toJobJoinRequest(j: JSONObject): JobJoinRequest = JobJoinRequest(
        id = j.optStr("id"),
        postId = j.optStr("post_id"),
        postTitle = j.optStr("post_title"),
        labourId = j.optStr("labour_id"),
        labourName = j.optStr("labour_name"),
        labourPhone = j.optStr("labour_phone"),
        contractorId = j.optStr("contractor_id"),
        status = j.optStr("status", "PENDING"),
        createdAt = j.optTs("created_at")
    )

    fun toPlatformTransaction(j: JSONObject): PlatformTransaction = PlatformTransaction(
        id = j.optStr("id"),
        transactionId = j.optStr("transaction_id"),
        payerId = j.optStr("payer_id"),
        payerName = j.optStr("payer_name"),
        receiverId = j.optStr("receiver_id"),
        receiverName = j.optStr("receiver_name"),
        jobId = j.optStr("job_id"),
        jobTitle = j.optStr("job_title"),
        amount = j.optInt("amount", 0),
        method = j.optStr("method", "ONLINE"),
        status = j.optStr("status", "SUCCESS"),
        createdAt = j.optTs("created_at")
    )

    fun toAppRemoteConfig(j: JSONObject): AppRemoteConfig = AppRemoteConfig(
        id = j.optStr("id", "default"),
        latestVersionCode = j.optInt("latest_version_code", 1),
        latestVersionName = j.optStr("latest_version_name", "1.0"),
        minSupportedVersionCode = j.optInt("min_supported_version_code", 1),
        forceUpdate = j.optBoolean("force_update", false),
        updateTitle = j.optStr("update_title", "New LAC update available"),
        updateNotes = j.optStr("update_notes", ""),
        maintenanceMode = j.optBoolean("maintenance_mode", false),
        maintenanceMessage = j.optStr(
            "maintenance_message",
            "LAC is undergoing quick maintenance. Please check back shortly."
        ),
        announcementBanner = j.optStr("announcement_banner", ""),
        announcementActive = j.optBoolean("announcement_active", false),
        enableProblemPosting = j.optBoolean("enable_problem_posting", true),
        enableLuckyAi = j.optBoolean("enable_lucky_ai", true),
        playStoreUrl = j.optStr("play_store_url", ""),
        updatedBy = j.optStr("updated_by", ""),
        updatedAt = j.optTs("updated_at")
    )
}
