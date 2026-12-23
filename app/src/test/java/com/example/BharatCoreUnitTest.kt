package com.example

import com.example.data.*
import com.example.ui.components.HelpAssistantEngine
import com.example.ui.components.LuckyVoiceLocale
import com.example.ui.i18n.AppLanguage
import com.example.util.ActiveUsageReviewTracker
import com.example.util.AppLogger
import com.example.util.LuckyVoicePolicy
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.Date

/**
 * Fast, deterministic JVM unit tests covering core LAC requirements:
 * 1. Login + Mobile validation & Labourer UPI transaction ID normalization
 * 2. Labour 18+ DOB/Age calculation & mandatory validation helpers
 * 3. Free unlocked Contractor, Labourer, and Guest role separation & Worker search filters
 * 4. Lucky AI language switching, instant FAQ answers, JSON parsing, and voice policy
 * 5. Real-time hiring messages, offline queue deduplication, 1–5 star rating math & monthly attendance wage calculation
 */
class BharatCoreUnitTest {

    @Test
    fun `all three roles labour contractor and guest are first-class effective roles`() {
        assertEquals(UserRole.LABOUR, UserAccount(role = "LABOUR").effectiveRole)
        assertEquals(UserRole.CONTRACTOR, UserAccount(role = "CONTRACTOR").effectiveRole)
        assertEquals(UserRole.GUEST, UserAccount(role = "GUEST").effectiveRole)
        assertEquals(UserRole.LABOUR, UserAccount(role = "UNKNOWN").effectiveRole)
    }

    @Test
    fun `upi transaction id normalization accepts valid UTR and PhonePe IDs and rejects invalid`() {
        assertEquals("612345678901", BharatConstants.normalizeUpiTransactionId(" 6123 4567-8901 "))
        assertEquals("T26121412345678", BharatConstants.normalizeUpiTransactionId("t26121412345678"))
        assertEquals("", BharatConstants.normalizeUpiTransactionId("12345")) // too short
        assertEquals("", BharatConstants.normalizeUpiTransactionId("T2612!@#\$%^&*()")) // invalid symbols
    }

    @Test
    fun `mobile validation accepts genuine 10-digit Indian numbers and blocks invalid`() {
        assertEquals("9876543210", BharatConstants.normalizeIndianMobile("+91 98765-43210"))
        assertEquals("", BharatConstants.normalizeIndianMobile("1234567890"))
        assertEquals("", BharatConstants.normalizeIndianMobile("98765"))
        assertTrue(BharatConstants.isValidMobile("7890123456"))
        assertFalse(BharatConstants.isValidMobile("0000000000"))
    }

    @Test
    fun `labour dob auto calculates exact age and enforces 18 plus registration`() {
        val now = Calendar.getInstance()
        val year = now.get(Calendar.YEAR)

        val adultDob = "${year - 25}-01-15"
        val adultAge = BharatConstants.calculateExactAgeFromDob(adultDob)
        assertNotNull(adultAge)
        assertTrue("Adult age must be >= 18", adultAge!! >= 18)

        val minorDob = "${year - 16}-06-15"
        val minorAge = BharatConstants.calculateExactAgeFromDob(minorDob)
        assertNotNull(minorAge)
        assertTrue("Minor age must be < 18", minorAge!! < 18)

        // Invalid DOB formats return null
        assertNull(BharatConstants.calculateExactAgeFromDob("invalid"))
        assertNull(BharatConstants.calculateExactAgeFromDob("2000-13-45"))
    }

    @Test
    fun `sha256 hashing is deterministic and case sensitive`() {
        val hash = BharatConstants.sha256Hex("LAC_TEST_VALUE")
        assertEquals(64, hash.length)
        assertEquals(hash, BharatConstants.sha256Hex("LAC_TEST_VALUE"))
        assertNotEquals(hash, BharatConstants.sha256Hex("lac_test_value"))
    }

    @Test
    fun `worker 1 to 5 star rating calculation averages accurately and clamps bounds`() {
        val (firstAvg, firstCount) = BharatConstants.computeUpdatedRating(
            currentAvg = 0.0,
            currentCount = 0,
            newStars = 5
        )
        assertEquals(5.0, firstAvg, 0.001)
        assertEquals(1, firstCount)

        val (secondAvg, secondCount) = BharatConstants.computeUpdatedRating(
            currentAvg = firstAvg,
            currentCount = firstCount,
            newStars = 3
        )
        assertEquals(4.0, secondAvg, 0.001)
        assertEquals(2, secondCount)

        // Bounds clamping: stars > 5 clamped to 5, stars < 1 clamped to 1
        val (clampedHigh, _) = BharatConstants.computeUpdatedRating(0.0, 0, 9)
        assertEquals(5.0, clampedHigh, 0.001)
        val (clampedLow, _) = BharatConstants.computeUpdatedRating(0.0, 0, 0)
        assertEquals(1.0, clampedLow, 0.001)
    }

    @Test
    fun `problem posts filter by category and location chips newest first and validate media mime types`() {
        val olderPost = ProblemPost(
            id = "p1",
            guestId = "g1",
            title = "Tap leak in kitchen",
            description = "Leaking mixer tap",
            category = "Plumbing",
            location = "Indiranagar",
            urgency = ProblemUrgency.URGENT.name,
            status = ProblemStatus.OPEN.name,
            createdAt = Timestamp(Date(1_765_000_000_000L))
        )
        val newerPost = ProblemPost(
            id = "p2",
            guestId = "g2",
            title = "Switchboard spark",
            description = "Bedroom socket loose",
            category = "Electrical",
            location = "Koramangala",
            urgency = ProblemUrgency.NORMAL.name,
            status = ProblemStatus.REQUESTED.name,
            createdAt = Timestamp(Date(1_765_000_100_000L))
        )
        val newestPlumbing = ProblemPost(
            id = "p3",
            guestId = "g3",
            title = "Bathroom pipe burst",
            description = "Urgent leak",
            category = "Plumbing",
            location = "Koramangala",
            urgency = ProblemUrgency.URGENT.name,
            status = ProblemStatus.OPEN.name,
            createdAt = Timestamp(Date(1_765_000_200_000L))
        )

        val allNewestFirst = BharatConstants.filterProblemPosts(listOf(olderPost, newerPost, newestPlumbing), "All", "All")
        assertEquals(listOf("p3", "p2", "p1"), allNewestFirst.map { it.id })

        val plumbingOnly = BharatConstants.filterProblemPosts(listOf(olderPost, newerPost, newestPlumbing), "Plumbing", "All")
        assertEquals(listOf("p3", "p1"), plumbingOnly.map { it.id })

        val koramangalaPlumbing = BharatConstants.filterProblemPosts(listOf(olderPost, newerPost, newestPlumbing), "Plumbing", "Koramangala")
        assertEquals(listOf("p3"), koramangalaPlumbing.map { it.id })

        // File count & MIME validation
        assertEquals(5, BharatConstants.MAX_PROBLEM_MEDIA_COUNT)
        assertTrue(BharatConstants.isAllowedProblemMimeType("image/jpeg"))
        assertTrue(BharatConstants.isAllowedProblemMimeType("image/png"))
        assertTrue(BharatConstants.isAllowedProblemMimeType("video/mp4"))
        assertFalse(BharatConstants.isAllowedProblemMimeType("application/x-msdownload"))
        assertFalse(BharatConstants.isAllowedProblemMimeType("text/plain"))
    }

    @Test
    fun `lucky detects language switch requests across all 6 languages and parses structured json`() {
        assertEquals("hi", AiHelpRepository.detectLanguageSwitchRequest("Change language to Hindi"))
        assertEquals("ta", AiHelpRepository.detectLanguageSwitchRequest("Switch to Tamil please"))
        assertEquals("te", AiHelpRepository.detectLanguageSwitchRequest("తెలుగు"))
        assertEquals("ml", AiHelpRepository.detectLanguageSwitchRequest("Speak in Malayalam"))
        assertEquals("kn", AiHelpRepository.detectLanguageSwitchRequest("ಕನ್ನಡಕ್ಕೆ ಬದಲಾಯಿಸಿ"))
        assertEquals("en", AiHelpRepository.detectLanguageSwitchRequest("Use English language"))
        assertNull(AiHelpRepository.detectLanguageSwitchRequest("Post a plumbing problem"))

        val enGreeting = LuckyVoiceLocale.greetingFor(AppLanguage.EN)
        assertTrue(enGreeting.contains("Lucky"))
        assertTrue(enGreeting.contains("LAC"))
        assertFalse(enGreeting.contains("Labourers-Attendance", ignoreCase = true))
        AppLanguage.entries.forEach { lang ->
            val g = LuckyVoiceLocale.greetingFor(lang)
            assertTrue("Greeting for $lang must not be blank", g.isNotBlank())
            assertFalse("Greeting for $lang must not contain old name", g.contains("TAVORYA", ignoreCase = true))
            assertFalse("Greeting for $lang must not contain full form", g.contains("Labourers-Attendance", ignoreCase = true))
        }

        val fencedReply = "```\nHello from Lucky!\n```"
        val parsed = AiHelpRepository.parseLuckyJson(fencedReply)
        assertEquals("Hello from Lucky!", parsed.replyText)
        assertTrue(AiHelpRepository.parseLuckyJson("   ").replyText.isNotBlank())
    }

    @Test
    fun `help assistant fallback contains zero personal details and explains privacy cleanly`() {
        val ans = HelpAssistantEngine.answerQuestion("How does address privacy work?")
        assertTrue(ans.contains("accept", ignoreCase = true))
        assertFalse(ans.contains("S BHARATH", ignoreCase = true))
        assertFalse(ans.contains("6363345412"))
    }

    @Test
    fun `lucky voice policy permanently locks Kore at 0_95x speed and 85 percent volume`() {
        assertEquals("Kore", LuckyVoicePolicy.FIXED_GEMINI_VOICE_NAME)
        assertEquals(0.95f, LuckyVoicePolicy.FIXED_SPEECH_RATE, 0.001f)
        assertEquals(0.85f, LuckyVoicePolicy.FIXED_VOICE_VOLUME, 0.001f)
        assertTrue(LuckyVoicePolicy.SENTENCE_PAUSE_MS >= 200L)

        // Sentence splitting strips markdown and splits cleanly for pauses between sentences
        val sentences = LuckyVoicePolicy.splitIntoSpokenSentences(
            "Sure, I'd be happy to help! *First*, open Problems. Then tap Post?"
        )
        assertEquals(
            listOf("Sure, I'd be happy to help!", "First, open Problems.", "Then tap Post?"),
            sentences
        )

        // Natural neural/network female voice outscores robotic compact local voice for fallback TTS
        val naturalScore = LuckyVoicePolicy.scoreVoiceCandidate(
            voiceName = "en-in-x-ena-network",
            voiceLanguage = "en",
            voiceCountry = "IN",
            quality = 500,
            isNetworkVoice = true,
            targetLanguage = "en",
            targetCountry = "IN"
        )
        val roboticScore = LuckyVoicePolicy.scoreVoiceCandidate(
            voiceName = "en-us-compact-espeak",
            voiceLanguage = "en",
            voiceCountry = "US",
            quality = 200,
            isNetworkVoice = false,
            targetLanguage = "en",
            targetCountry = "IN"
        )
        assertTrue("Natural warm voice must outscore compact robotic voice", naturalScore > roboticScore)

        // Gentle wording exists for all 6 languages
        AppLanguage.entries.forEach { lang ->
            assertTrue(LuckyVoicePolicy.gentleRepeatPromptFor(lang).isNotBlank())
        }
        assertEquals("Sorry, could you say that again?", LuckyVoicePolicy.gentleRepeatPromptFor(AppLanguage.EN))
    }

    @Test
    fun `active usage review tracker counts 2 minutes pauses in background waits for natural pause and never repeats`() {
        val tracker = ActiveUsageReviewTracker()
        val t0 = 1_000_000L

        // Active for 70 seconds, then backgrounded for 10 minutes -> timer MUST pause while in background
        tracker.onForegroundResumed(t0)
        assertFalse(tracker.shouldTriggerReviewNow(t0 + 70_000L, isUserSpeaking = false, isLuckySpeaking = false))
        tracker.onBackgroundPaused(t0 + 70_000L)
        assertEquals(70_000L, tracker.totalActiveMs(t0 + 670_000L))
        assertFalse(tracker.shouldTriggerReviewNow(t0 + 670_000L, isUserSpeaking = false, isLuckySpeaking = false))

        // Resume at t0 + 670s, active for 50 more seconds -> reaches 120s (2 minutes active use!)
        val tResume = t0 + 670_000L
        tracker.onForegroundResumed(tResume)
        val tReady = tResume + 50_000L
        assertEquals(ActiveUsageReviewTracker.REQUIRED_ACTIVE_MS, tracker.totalActiveMs(tReady))

        // Must NOT trigger while user is speaking/listening or Lucky is speaking or thinking
        assertFalse(tracker.shouldTriggerReviewNow(tReady, isUserSpeaking = true, isLuckySpeaking = false))
        assertFalse(tracker.shouldTriggerReviewNow(tReady, isUserSpeaking = false, isLuckySpeaking = true))
        assertFalse(tracker.shouldTriggerReviewNow(tReady, isUserSpeaking = false, isLuckySpeaking = false, isLuckyThinking = true))

        // At the next natural pause -> triggers cleanly!
        assertTrue(tracker.shouldTriggerReviewNow(tReady, isUserSpeaking = false, isLuckySpeaking = false, isLuckyThinking = false))

        // Once requested, NEVER triggers again even after hours of further use
        tracker.markReviewRequested(tReady)
        assertFalse(tracker.shouldTriggerReviewNow(tReady + 3_600_000L, isUserSpeaking = false, isLuckySpeaking = false))
        assertEquals(-1L, tracker.remainingActiveMs(tReady + 3_600_000L))
    }

    @Test
    fun `real labourers only filter rejects fake sample minor and incomplete profiles without requiring mobile OTP`() {
        val validRealWorker = LabourProfile(
            id = "u_real_123",
            userId = "real_123",
            fullName = "Kiran Naik",
            dateOfBirth = "1996-05-12",
            age = 30,
            occupation = "Mason",
            experienceYears = 5,
            fullAddress = "14 MG Road, Bengaluru",
            village = "Indiranagar",
            district = "Bengaluru Urban",
            state = "Karnataka",
            expectedDailyWage = 850,
            workTimings = "8:00 AM - 6:00 PM",
            phoneVerified = false,
            consentVisible = true,
            sampleRecord = false
        )
        // Mobile OTP login was removed; real labourers with completed profile are eligible even with phoneVerified = false
        assertTrue(BharatConstants.isEligibleRealLabourer(validRealWorker))

        // Reject sample / legacy fake IDs
        assertFalse(BharatConstants.isEligibleRealLabourer(validRealWorker.copy(sampleRecord = true)))
        assertFalse(BharatConstants.isEligibleRealLabourer(validRealWorker.copy(id = "s_demo_w1")))
        assertTrue(BharatConstants.isLegacySampleId("s_uid123_w2"))

        // Reject under-18
        assertFalse(BharatConstants.isEligibleRealLabourer(validRealWorker.copy(age = 17)))

        // Reject missing mandatory fields or missing consent
        assertFalse(BharatConstants.isEligibleRealLabourer(validRealWorker.copy(fullName = "")))
        assertFalse(BharatConstants.isEligibleRealLabourer(validRealWorker.copy(occupation = "")))
        assertFalse(BharatConstants.isEligibleRealLabourer(validRealWorker.copy(expectedDailyWage = 0)))
        assertFalse(BharatConstants.isEligibleRealLabourer(validRealWorker.copy(workTimings = "")))
        assertFalse(BharatConstants.isEligibleRealLabourer(validRealWorker.copy(fullAddress = "", village = "", district = "")))
        assertFalse(BharatConstants.isEligibleRealLabourer(validRealWorker.copy(consentVisible = false)))
    }

    @Test
    fun `gemini tts policy uses fixed Kore voice across English Hindi Telugu and parses pcm sample rates`() {
        assertEquals("gemini-3.1-flash-tts-preview", LuckyVoicePolicy.GEMINI_TTS_MODEL)
        assertEquals("Kore", LuckyVoicePolicy.FIXED_GEMINI_VOICE_NAME)
        assertEquals(0.95f, LuckyVoicePolicy.FIXED_SPEECH_RATE, 0.001f)
        assertEquals(0.85f, LuckyVoicePolicy.FIXED_VOICE_VOLUME, 0.001f)

        // Supports English, Hindi, and Telugu
        assertTrue(LuckyVoicePolicy.SUPPORTED_GEMINI_TTS_LANGUAGES.containsAll(listOf(AppLanguage.EN, AppLanguage.HI, AppLanguage.TE)))
        listOf(AppLanguage.EN, AppLanguage.HI, AppLanguage.TE).forEach { lang ->
            val prompt = LuckyVoicePolicy.buildGeminiTtsPrompt("Hello from Mitr", lang)
            assertTrue(prompt.contains("Hello from Mitr"))
            assertTrue(prompt.contains("female voice", ignoreCase = true))
        }

        // PCM sample rate parsing
        assertEquals(24_000, LuckyVoicePolicy.parsePcmSampleRate("audio/L16;codec=pcm;rate=24000"))
        assertEquals(16_000, LuckyVoicePolicy.parsePcmSampleRate("audio/pcm;rate=16000"))
        assertEquals(24_000, LuckyVoicePolicy.parsePcmSampleRate("audio/pcm"))
    }

    @Test
    fun `find labour filters cover cascading location near me 5 10 25 km rating reviews work type language experience and exclude unavailable workers`() {
        val labour1 = LabourProfile(
            id = "u_labour_1",
            userId = "labour_1",
            fullName = "Mahesh Gowda",
            dateOfBirth = "1994-03-10",
            age = 32,
            occupation = "Mason",
            experienceYears = 6,
            languages = listOf("Kannada", "Hindi"),
            village = "Whitefield",
            district = "Bengaluru Urban",
            state = "Karnataka",
            latitude = 12.9698,
            longitude = 77.7500,
            expectedDailyWage = 900,
            workTimings = "8 AM - 5 PM",
            availableForWork = true,
            consentVisible = true
        )
        val labour2 = LabourProfile(
            id = "u_labour_2",
            userId = "labour_2",
            fullName = "Suresh Reddy",
            dateOfBirth = "1999-07-22",
            age = 27,
            occupation = "Electrician",
            experienceYears = 2,
            languages = listOf("Telugu", "English"),
            village = "Yelahanka",
            district = "Bengaluru Urban",
            state = "Karnataka",
            latitude = 13.1007,
            longitude = 77.5963,
            expectedDailyWage = 850,
            workTimings = "9 AM - 6 PM",
            availableForWork = true,
            consentVisible = true
        )
        val labour3Far = LabourProfile(
            id = "u_labour_3",
            userId = "labour_3",
            fullName = "Raju Yadav",
            dateOfBirth = "1996-01-05",
            age = 30,
            occupation = "Plumber",
            experienceYears = 4,
            languages = listOf("Hindi"),
            village = "Phulwari",
            district = "Patna",
            state = "Bihar",
            latitude = 25.5736,
            longitude = 85.0725,
            expectedDailyWage = 750,
            workTimings = "8 AM - 6 PM",
            availableForWork = true,
            consentVisible = true
        )
        val labour4Unavailable = LabourProfile(
            id = "u_labour_4_busy",
            userId = "labour_4",
            fullName = "Busy Painter",
            dateOfBirth = "1995-04-12",
            age = 31,
            occupation = "Painter",
            experienceYears = 5,
            languages = listOf("Kannada"),
            village = "Whitefield",
            district = "Bengaluru Urban",
            state = "Karnataka",
            latitude = 12.9699,
            longitude = 77.7501,
            expectedDailyWage = 800,
            workTimings = "8 AM - 5 PM",
            availableForWork = false,
            consentVisible = true
        )

        val workers = listOf(labour1, labour2, labour3Far, labour4Unavailable)
        val ratings = listOf(
            WorkerRating(id = "h1", labourId = "u_labour_1", stars = 5, comment = "Very punctual mason"),
            WorkerRating(id = "h2", labourId = "u_labour_1", stars = 4, comment = "Clean brickwork"),
            WorkerRating(id = "h3", labourId = "u_labour_2", stars = 3, comment = "Good wiring work")
        )
        val ratingsByLabourId = ratings.groupBy { it.labourId }

        // Unavailable labourers are ALWAYS excluded from search and filters
        val allVisible = BharatConstants.filterLabourProfiles(workers, FindLabourFilterState(), ratingsByLabourId)
        assertFalse(allVisible.any { it.id == "u_labour_4_busy" })

        // Review aggregation calculates accurate average and review count
        val (l1Avg, l1Count) = BharatConstants.effectiveRatingAndCount(labour1, ratingsByLabourId[labour1.id].orEmpty())
        assertEquals(4.5, l1Avg, 0.01)
        assertEquals(2, l1Count)

        // 1. Cascading State > District > City/Village
        val karnatakaOnly = BharatConstants.filterLabourProfiles(
            workers,
            FindLabourFilterState(state = "Karnataka"),
            ratingsByLabourId
        )
        assertEquals(setOf("u_labour_1", "u_labour_2"), karnatakaOnly.map { it.id }.toSet())

        val whitefieldOnly = BharatConstants.filterLabourProfiles(
            workers,
            FindLabourFilterState(state = "Karnataka", district = "Bengaluru Urban", cityOrVillage = "Whitefield"),
            ratingsByLabourId
        )
        assertEquals(listOf("u_labour_1"), whitefieldOnly.map { it.id })

        // 2. Near me (5 km, 10 km, 25 km) from near Whitefield (12.9716, 77.7400)
        // Whitefield is ~1.1 km away; Yelahanka is ~21.2 km away; Patna is >1600 km away
        val within5km = BharatConstants.filterLabourProfiles(
            workers,
            FindLabourFilterState(nearMeEnabled = true, nearMeRadiusKm = 5, userLat = 12.9716, userLng = 77.7400),
            ratingsByLabourId
        )
        assertEquals(listOf("u_labour_1"), within5km.map { it.id })

        val within10km = BharatConstants.filterLabourProfiles(
            workers,
            FindLabourFilterState(nearMeEnabled = true, nearMeRadiusKm = 10, userLat = 12.9716, userLng = 77.7400),
            ratingsByLabourId
        )
        assertEquals(listOf("u_labour_1"), within10km.map { it.id })

        val within25km = BharatConstants.filterLabourProfiles(
            workers,
            FindLabourFilterState(nearMeEnabled = true, nearMeRadiusKm = 25, userLat = 12.9716, userLng = 77.7400),
            ratingsByLabourId
        )
        assertEquals(listOf("u_labour_1", "u_labour_2"), within25km.map { it.id })

        // 3. Star rating (4+, 3+, Any)
        val fourPlus = BharatConstants.filterLabourProfiles(workers, FindLabourFilterState(minRating = 4.0), ratingsByLabourId)
        assertEquals(listOf("u_labour_1"), fourPlus.map { it.id })
        val threePlus = BharatConstants.filterLabourProfiles(workers, FindLabourFilterState(minRating = 3.0), ratingsByLabourId)
        assertEquals(listOf("u_labour_1", "u_labour_2"), threePlus.map { it.id })

        // 4. Work type, Language spoken, Experience (0-1, 1-3, 3-5, 5+)
        val masonOnly = BharatConstants.filterLabourProfiles(workers, FindLabourFilterState(workType = "Mason"), ratingsByLabourId)
        assertEquals(listOf("u_labour_1"), masonOnly.map { it.id })

        val teluguOnly = BharatConstants.filterLabourProfiles(workers, FindLabourFilterState(language = "Telugu"), ratingsByLabourId)
        assertEquals(listOf("u_labour_2"), teluguOnly.map { it.id })

        val exp1to3 = BharatConstants.filterLabourProfiles(workers, FindLabourFilterState(experienceRange = ExperienceRange.ONE_TO_THREE), ratingsByLabourId)
        assertEquals(listOf("u_labour_2"), exp1to3.map { it.id })

        val exp3to5 = BharatConstants.filterLabourProfiles(workers, FindLabourFilterState(experienceRange = ExperienceRange.THREE_TO_FIVE), ratingsByLabourId)
        assertEquals(listOf("u_labour_3"), exp3to5.map { it.id })

        val exp5Plus = BharatConstants.filterLabourProfiles(workers, FindLabourFilterState(experienceRange = ExperienceRange.FIVE_PLUS), ratingsByLabourId)
        assertEquals(listOf("u_labour_1"), exp5Plus.map { it.id })

        // 5. Active filter count & empty structured result (without query)
        val combinedFilter = FindLabourFilterState(
            state = "Karnataka",
            minRating = 4.0,
            workType = "Painter",
            language = "Tamil",
            experienceRange = ExperienceRange.FIVE_PLUS
        )
        assertTrue(combinedFilter.hasAnyActiveFilter)
        assertEquals(5, combinedFilter.activeFilterCount)
        assertTrue(BharatConstants.filterLabourProfiles(workers, combinedFilter, ratingsByLabourId).isEmpty())
    }

    @Test
    fun `location data file includes all 31 Karnataka districts with cascading cities and coordinates`() {
        val states = IndiaLocationData.states()
        assertTrue("Karnataka must be included", "Karnataka" in states)

        val karnatakaDistricts = IndiaLocationData.districtsFor("Karnataka")
        assertEquals("Karnataka must have all 31 districts", 31, karnatakaDistricts.size)

        // Spot-check key districts including Vijayanagara (31st district), Dakshina Kannada, Belagavi, Mysuru, Bengaluru Urban
        listOf("Bengaluru Urban", "Bengaluru Rural", "Mysuru", "Dakshina Kannada", "Belagavi", "Vijayanagara", "Udupi", "Shivamogga", "Kalaburagi", "Dharwad")
            .forEach { d -> assertTrue("Missing Karnataka district: $d", d in karnatakaDistricts) }

        // Every single district in every state must have cities/towns and resolve coordinates
        karnatakaDistricts.forEach { district ->
            val cities = IndiaLocationData.citiesFor("Karnataka", district)
            assertTrue("District $district must have at least 2 cities/towns", cities.size >= 2)
            assertNotNull(
                "District $district must resolve coordinates",
                IndiaLocationData.resolveCoords(cityOrVillage = "", district = district, state = "Karnataka")
            )
        }

        // Selecting a district returns ONLY that district's cities/towns
        val udupiCities = IndiaLocationData.citiesFor("Karnataka", "Udupi")
        assertTrue("Manipal" in udupiCities)
        assertTrue("Kundapura" in udupiCities)
        assertFalse("Whitefield" in udupiCities)
    }

    @Test
    fun `search bar searches skill or name first then falls back to all available nearby labourers sorted nearest first`() {
        val nearWhitefield = LabourProfile(
            id = "w_near",
            userId = "u_near",
            fullName = "Kiran Shetty",
            dateOfBirth = "1994-05-10",
            age = 32,
            occupation = "Mason",
            village = "Whitefield",
            district = "Bengaluru Urban",
            state = "Karnataka",
            latitude = 12.9698,
            longitude = 77.7500,
            expectedDailyWage = 900,
            workTimings = "8 AM - 5 PM",
            availableForWork = true,
            consentVisible = true
        )
        val midMysuru = LabourProfile(
            id = "w_mid",
            userId = "u_mid",
            fullName = "Arjun Rao",
            dateOfBirth = "1995-08-12",
            age = 31,
            occupation = "Electrician",
            village = "Mysuru",
            district = "Mysuru",
            state = "Karnataka",
            latitude = 12.2958,
            longitude = 76.6394,
            expectedDailyWage = 850,
            workTimings = "9 AM - 6 PM",
            availableForWork = true,
            consentVisible = true
        )
        val farHubballi = LabourProfile(
            id = "w_far",
            userId = "u_far",
            fullName = "Basavaraj Patil",
            dateOfBirth = "1992-01-15",
            age = 34,
            occupation = "Plumber",
            village = "Hubballi",
            district = "Dharwad",
            state = "Karnataka",
            latitude = 15.3647,
            longitude = 75.1240,
            expectedDailyWage = 800,
            workTimings = "8 AM - 6 PM",
            availableForWork = true,
            consentVisible = true
        )
        val unavailableClosest = nearWhitefield.copy(
            id = "w_unavail",
            userId = "u_unavail",
            fullName = "Unavailable Worker",
            availableForWork = false
        )
        val workers = listOf(farHubballi, midMysuru, nearWhitefield, unavailableClosest)

        // 1. Direct skill match ("electric") returns only matching available labourer without fallback
        val skillResult = BharatConstants.searchAndFilterLabourProfiles(
            workers = workers,
            filters = FindLabourFilterState(query = "electric", userLat = 12.9716, userLng = 77.7400)
        )
        assertFalse(skillResult.usedNearbyFallback)
        assertEquals(listOf("w_mid"), skillResult.workers.map { it.id })

        // 2. Direct name match ("Basavaraj") returns only matching available labourer without fallback
        val nameResult = BharatConstants.searchAndFilterLabourProfiles(
            workers = workers,
            filters = FindLabourFilterState(query = "Basavaraj", userLat = 12.9716, userLng = 77.7400)
        )
        assertFalse(nameResult.usedNearbyFallback)
        assertEquals(listOf("w_far"), nameResult.workers.map { it.id })

        // 3. Random text / unmatched query -> falls back to ALL available labourers sorted nearest-first (using GPS)
        val randomGpsResult = BharatConstants.searchAndFilterLabourProfiles(
            workers = workers,
            filters = FindLabourFilterState(query = "asdfqwer12345", userLat = 12.9716, userLng = 77.7400)
        )
        assertTrue(randomGpsResult.usedNearbyFallback)
        assertEquals(listOf("w_near", "w_mid", "w_far"), randomGpsResult.workers.map { it.id })
        assertFalse(randomGpsResult.workers.any { it.id == "w_unavail" })
        assertEquals("your live location", randomGpsResult.referenceLabel)

        // 4. When GPS is denied/null, falls back to selected city/district (e.g. Hubballi -> w_far becomes nearest!)
        val deniedGpsDistrictResult = BharatConstants.searchAndFilterLabourProfiles(
            workers = workers,
            filters = FindLabourFilterState(
                query = "zzz_unknown_skill",
                state = "Karnataka",
                district = "Dharwad",
                cityOrVillage = "Hubballi",
                userLat = null,
                userLng = null
            )
        )
        assertTrue(deniedGpsDistrictResult.usedNearbyFallback)
        assertEquals("Hubballi", deniedGpsDistrictResult.referenceLabel)
        assertEquals(listOf("w_far", "w_mid", "w_near"), deniedGpsDistrictResult.workers.map { it.id })

        // 5. When GPS is denied and no filter location is chosen, uses contractor's fallbackCity
        val fallbackCityResult = BharatConstants.searchAndFilterLabourProfiles(
            workers = workers,
            filters = FindLabourFilterState(query = "randomtext", userLat = null, userLng = null),
            fallbackCity = "Mysuru"
        )
        assertTrue(fallbackCityResult.usedNearbyFallback)
        assertEquals("Mysuru", fallbackCityResult.referenceLabel)
        assertEquals("w_mid", fallbackCityResult.workers.first().id)
    }

    @Test
    fun `contractor monthly attendance computes Present Absent Half day Leave totals and exact wage amount`() {
        val sheet = MonthlyAttendance(
            id = "att_c1_l1_2026-12",
            hireId = "hire_c1_l1",
            labourId = "u_labour_1",
            labourOwnerUid = "labour_1",
            labourName = "Mahesh Gowda",
            contractorId = "contractor_a",
            contractorName = "Contractor A",
            yearMonth = "2026-12",
            dailyWage = 800,
            overtimeRate = 100,
            dayStatuses = mapOf(
                "01" to AttendanceStatus.PRESENT.name,
                "02" to AttendanceStatus.PRESENT.name,
                "03" to AttendanceStatus.HALF_DAY.name,
                "04" to AttendanceStatus.ABSENT.name,
                "05" to AttendanceStatus.LEAVE.name,
                "06" to AttendanceStatus.LEAVE.name
            ),
            dayOvertime = mapOf(
                "01" to 2.0,
                "02" to 1.5
            )
        )

        assertEquals(2, sheet.presentCount)
        assertEquals(1, sheet.halfDayCount)
        assertEquals(1, sheet.absentCount)
        assertEquals(2, sheet.leaveCount)
        assertEquals(2.5, sheet.effectiveDays, 0.001)
        assertEquals(3.5, sheet.totalOvertimeHours, 0.001)
        // Wage = (2.5 * 800) + (3.5 * 100) = 2000 + 350 = 2350
        assertEquals(2350, sheet.calculatedWageAmount)
    }

    @Test
    fun `supabase AppTimestamp parses PostgreSQL ISO-8601 timestamps with microseconds offsets and Z cleanly`() {
        val parsedMicrosOffset = AppTimestamp.parseIso("2026-12-15T10:30:45.123456+00:00")
        assertNotNull(parsedMicrosOffset)
        assertEquals("2026-12-15T10:30:45.123Z", parsedMicrosOffset!!.toIsoString())

        val parsedZ = AppTimestamp.parseIso("2026-12-15T10:30:45Z")
        assertNotNull(parsedZ)
        assertEquals("2026-12-15T10:30:45.000Z", parsedZ!!.toIsoString())

        val parsedOffset = AppTimestamp.parseIso("2026-12-15T16:00:45+05:30")
        assertNotNull(parsedOffset)
        assertEquals(parsedZ.toDate().time, parsedOffset!!.toDate().time)

        // Round-trip from epoch millis
        val original = AppTimestamp(Date(1_765_000_000_123L))
        val reparsed = AppTimestamp.parseIso(original.toIsoString())
        assertNotNull(reparsed)
        assertEquals(original.toDate().time, reparsed!!.toDate().time)

        assertNull(AppTimestamp.parseIso(null))
        assertNull(AppTimestamp.parseIso(""))
        assertNull(AppTimestamp.parseIso("not-a-timestamp"))
    }

    @Test
    fun `app update policy enforces maintenance force update min version and optional update`() {
        val baseConfig = AppRemoteConfig(
            latestVersionCode = 3,
            latestVersionName = "1.3",
            minSupportedVersionCode = 2,
            forceUpdate = false,
            maintenanceMode = false
        )

        // Installed v3 -> UP_TO_DATE
        assertEquals(AppUpdateDecision.UP_TO_DATE, AppUpdatePolicy.evaluate(3, baseConfig))
        // Installed v2 (< latest 3, >= min 2, forceUpdate=false) -> OPTIONAL_UPDATE
        assertEquals(AppUpdateDecision.OPTIONAL_UPDATE, AppUpdatePolicy.evaluate(2, baseConfig))
        // Installed v1 (< min 2) -> FORCE_UPDATE
        assertEquals(AppUpdateDecision.FORCE_UPDATE, AppUpdatePolicy.evaluate(1, baseConfig))

        // When forceUpdate=true and installed < latest -> FORCE_UPDATE
        val forced = baseConfig.copy(forceUpdate = true, minSupportedVersionCode = 1)
        assertEquals(AppUpdateDecision.FORCE_UPDATE, AppUpdatePolicy.evaluate(2, forced))
        assertEquals(AppUpdateDecision.UP_TO_DATE, AppUpdatePolicy.evaluate(3, forced))

        // Maintenance mode locks out all app versions until lifted
        val maint = baseConfig.copy(maintenanceMode = true)
        assertEquals(AppUpdateDecision.MAINTENANCE, AppUpdatePolicy.evaluate(3, maint))
    }

    @Test
    fun `error sanitizer hides all technical provider names urls and codes while preserving friendly messages`() {
        val rawErrors = listOf(
            "Supabase PostgREST error 401: JWT expired at https://abc.supabase.co/rest/v1/users",
            "FirebaseException: PERMISSION_DENIED on Firestore",
            "RevenueCat PurchasesError: Invalid API key",
            "SQLSTATE 23505 duplicate key violates unique constraint",
            "java.lang.IllegalStateException: NullPointerException at line 42",
            "Add SUPABASE_URL in AI Studio Secrets"
        )
        rawErrors.forEach { raw ->
            val sanitized = AppLogger.sanitizeUserMessage(raw)
            assertFalse("Must not leak Supabase: $sanitized", sanitized.contains("supabase", ignoreCase = true))
            assertFalse("Must not leak Firebase: $sanitized", sanitized.contains("firebase", ignoreCase = true))
            assertFalse("Must not leak RevenueCat: $sanitized", sanitized.contains("revenuecat", ignoreCase = true))
            assertFalse("Must not leak SQL: $sanitized", sanitized.contains("sql", ignoreCase = true))
            assertFalse("Must not leak URL: $sanitized", sanitized.contains("https://", ignoreCase = true))
            assertFalse("Must not leak stack trace: $sanitized", sanitized.contains("Exception", ignoreCase = true))
            assertFalse("Must not say retry: $sanitized", sanitized.contains("retry", ignoreCase = true))
            assertFalse("Must not say login again: $sanitized", sanitized.contains("login again", ignoreCase = true))
            assertTrue("Must return calm fallback copy", sanitized.isNotBlank())
        }

        // Friendly validation messages remain intact
        assertEquals(
            "Enter a valid 10-digit mobile number.",
            AppLogger.sanitizeUserMessage("Enter a valid 10-digit mobile number.")
        )
    }

    @Test
    fun `lucky instant app faq answers attendance calculator hiring messages and payments accurately`() {
        val attEn = AiHelpRepository.matchInstantAppFaq("How do I mark attendance?", "en")
        assertNotNull(attEn)
        assertTrue(attEn!!.contains("Attendance", ignoreCase = true))

        val calcEn = AiHelpRepository.matchInstantAppFaq("How does salary calculator work?", "en")
        assertNotNull(calcEn)
        assertTrue(calcEn!!.contains("Calculator", ignoreCase = true))

        val hireEn = AiHelpRepository.matchInstantAppFaq("How to hire a labourer?", "en")
        assertNotNull(hireEn)
        assertTrue(hireEn!!.contains("Accept", ignoreCase = true))

        val msgEn = AiHelpRepository.matchInstantAppFaq("How do hire messages work?", "en")
        assertNotNull(msgEn)
        assertTrue(msgEn!!.contains("Delivered", ignoreCase = true))

        val payEn = AiHelpRepository.matchInstantAppFaq("How do I pay worker via UPI?", "en")
        assertNotNull(payEn)
        assertTrue(payEn!!.contains("UPI", ignoreCase = true))

        // Hindi & Telugu FAQ replies
        assertNotNull(AiHelpRepository.matchInstantAppFaq("attendance kaise mark kare?", "hi"))
        assertNotNull(AiHelpRepository.matchInstantAppFaq("attendance ela mark cheyali?", "te"))

        // General open-ended questions must pass through to live Gemini streaming (returns null)
        assertNull(AiHelpRepository.matchInstantAppFaq("What is the weather in Hyderabad today?", "en"))
    }

    @Test
    fun `hire messaging statuses and deterministic deduplication ids prevent duplicates`() {
        assertEquals(HireMessageStatus.SENDING, HireMessageStatus.safeValueOf("SENDING"))
        assertEquals(HireMessageStatus.SENT, HireMessageStatus.safeValueOf("sent"))
        assertEquals(HireMessageStatus.DELIVERED, HireMessageStatus.safeValueOf("DELIVERED"))
        assertEquals(HireMessageStatus.SEEN, HireMessageStatus.safeValueOf("SEEN"))
        assertEquals(HireMessageStatus.FAILED, HireMessageStatus.safeValueOf("FAILED"))
        assertEquals(HireMessageStatus.SENT, HireMessageStatus.safeValueOf("unknown"))

        val id1 = com.example.util.ResilientActionExecutor.deterministicDocId("msg", "cmsg_h1_u1_1001")
        val id2 = com.example.util.ResilientActionExecutor.deterministicDocId("msg", "cmsg_h1_u1_1001")
        val id3 = com.example.util.ResilientActionExecutor.deterministicDocId("msg", "cmsg_h1_u1_1002")
        assertEquals(id1, id2)
        assertNotEquals(id1, id3)
        assertTrue(id1.startsWith("msg_"))
    }
}


