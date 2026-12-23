package com.example.viewmodel

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auth.FirebaseAuthManager
import com.example.data.*
import com.example.firebase.FirebaseFunctionsGateway
import com.example.firebase.FirebaseNotificationsRepository
import com.example.firebase.FirebaseUserProfileRepository
import com.example.firebase.LuckyChatRecord
import com.example.firebase.MitrFirebase
import com.example.firebase.SearchHistoryRecord
import com.example.ui.i18n.AppLanguage
import com.example.util.AppLogger
import com.example.util.AppThemeMode
import com.example.util.MitrAnalytics
import com.google.firebase.firestore.DocumentSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class AppSnackbarMessage(
    val id: Long = System.currentTimeMillis(),
    val text: String,
    val isError: Boolean = false
)

class BharatViewModel(
    val currentUserId: String,
    private val defaultDisplayName: String,
    private val repo: BharatRepository,
    private val firebaseNotifRepo: FirebaseNotificationsRepository? = null,
    private val firebaseProfileRepo: FirebaseUserProfileRepository? = null,
    private val appContext: Context? = null,
    private val initialRole: UserRole? = null
) : ViewModel() {

    private val aiHelpRepo = AiHelpRepository()
    private val managedLabourRepo: ManagedLabourRepository? by lazy {
        appContext?.let { ManagedLabourRepository(it) }
    }
    private val luckyPrefs: com.example.util.LuckyPreferences? by lazy {
        appContext?.let { com.example.util.LuckyPreferences(it) }
    }
    private val wagePaymentRepo: WagePaymentRepository? by lazy {
        appContext?.let { WagePaymentRepository(it) }
    }
    private val _activeWagePayment = MutableStateFlow<WagePaymentRecord?>(null)
    val activeWagePayment: StateFlow<WagePaymentRecord?> = _activeWagePayment.asStateFlow()
    private val _isStartingWagePayment = MutableStateFlow(false)
    val isStartingWagePayment: StateFlow<Boolean> = _isStartingWagePayment.asStateFlow()
    private val _isRefreshingWagePayment = MutableStateFlow(false)
    val isRefreshingWagePayment: StateFlow<Boolean> = _isRefreshingWagePayment.asStateFlow()
    private val _wagePaymentStep = MutableStateFlow<String?>(null)
    val wagePaymentStep: StateFlow<String?> = _wagePaymentStep.asStateFlow()
    private val _wagePaymentMessage = MutableStateFlow<String?>(null)
    val wagePaymentMessage: StateFlow<String?> = _wagePaymentMessage.asStateFlow()
    private var wageOrderObserverJob: kotlinx.coroutines.Job? = null
    private var lastOrderIdForVerify: String? = null
    private var lastPayWorkerName: String = "Worker"
    private val attendanceLocalCache: com.example.util.AttendanceLocalCache? by lazy {
        appContext?.let { com.example.util.AttendanceLocalCache(it) }
    }
    private val _persistedAttendanceCache = MutableStateFlow<List<MonthlyAttendance>>(emptyList())
    private val _optimisticAttendanceOverrides = MutableStateFlow<Map<String, MonthlyAttendance>>(emptyMap())

    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val cached = runCatching {
                attendanceLocalCache?.loadSheets(currentUserId).orEmpty()
            }.getOrDefault(emptyList())
            if (cached.isNotEmpty()) {
                _persistedAttendanceCache.value = cached
            }
        }
    }

    data class AttendanceUndoItem(
        val labour: LabourProfile,
        val acceptedHireId: String,
        val yearMonth: String,
        val dayKey: String,
        val previousStatus: AttendanceStatus?, // null means UNMARKED
        val previousOvertime: Double
    )

    data class AttendanceUndoAction(
        val id: String = "undo_${System.nanoTime()}",
        val summaryLabel: String,
        val items: List<AttendanceUndoItem>
    )

    private val _lastAttendanceUndo = MutableStateFlow<AttendanceUndoAction?>(null)
    val lastAttendanceUndo: StateFlow<AttendanceUndoAction?> = _lastAttendanceUndo.asStateFlow()

    private val offlineQueue: com.example.util.OfflineActionQueue = com.example.util.OfflineActionQueue(
        appContext?.let { com.example.util.OfflineActionQueue.PrefsQueueStorage(it) }
            ?: com.example.util.OfflineActionQueue.InMemoryQueueStorage()
    )

    val pendingOfflineActionsCount: StateFlow<Int> = offlineQueue.pendingCount

    private val _optimisticHireRequests = MutableStateFlow<List<HireRequest>>(emptyList())
    private val _inFlightHireWorkerIds = MutableStateFlow<Set<String>>(emptySet())
    val inFlightHireWorkerIds: StateFlow<Set<String>> = _inFlightHireWorkerIds.asStateFlow()

    private val _inFlightHireResponseIds = MutableStateFlow<Set<String>>(emptySet())
    val inFlightHireResponseIds: StateFlow<Set<String>> = _inFlightHireResponseIds.asStateFlow()

    private fun isFirebaseAuthenticated(): Boolean =
        runCatching { MitrFirebase.auth().currentUser?.uid == currentUserId }.getOrDefault(false)

    private val _selectedMonth = MutableStateFlow(BharatConstants.currentYearMonth())
    val selectedMonth: StateFlow<String> = _selectedMonth.asStateFlow()

    private val _selectedDay = MutableStateFlow(BharatConstants.currentDayKey())
    val selectedDay: StateFlow<String> = _selectedDay.asStateFlow()

    private val _snackbar = MutableStateFlow<AppSnackbarMessage?>(null)
    val snackbar: StateFlow<AppSnackbarMessage?> = _snackbar.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _isSavingProfile = MutableStateFlow(false)
    val isSavingProfile: StateFlow<Boolean> = _isSavingProfile.asStateFlow()

    private val _lastSavedLabourProfile = MutableStateFlow<LabourProfile?>(null)
    val lastSavedLabourProfile: StateFlow<LabourProfile?> = _lastSavedLabourProfile.asStateFlow()

    private val _labourProfileSaveError = MutableStateFlow<String?>(null)
    val labourProfileSaveError: StateFlow<String?> = _labourProfileSaveError.asStateFlow()

    fun dismissLabourProfileSavedConfirmation() {
        _lastSavedLabourProfile.value = null
    }

    private val _workspaceInitError = MutableStateFlow<String?>(null)
    val workspaceInitError: StateFlow<String?> = _workspaceInitError.asStateFlow()

    private val _isSyncingCloud = MutableStateFlow(false)
    val isSyncingCloud: StateFlow<Boolean> = _isSyncingCloud.asStateFlow()

    private val _lastSyncLabel = MutableStateFlow("Auto cloud sync enabled")
    val lastSyncLabel: StateFlow<String> = _lastSyncLabel.asStateFlow()

    private val _localLanguageOverride = MutableStateFlow<AppLanguage?>(
        appContext?.let { AppLanguage.fromCode(com.example.util.LuckyPreferences.readSavedLanguageCodeSync(it)) }
    )

    private fun <T> Flow<T>.toSafeUiState(fallbackMsg: String): StateFlow<UiState<T>> =
        this.map<T, UiState<T>> { UiState.Success(it) }
            .catch { error ->
                val fsErr = unwrapFirestoreError(error)
                if (fsErr == null && error is CancellationException) throw error
                val root = fsErr ?: error
                emit(UiState.Error(com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(root, _localLanguageOverride.value ?: AppLanguage.EN)))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    val userAccountState: StateFlow<UiState<UserAccount?>> =
        repo.observeUserAccount().toSafeUiState("Unable to load account")

    // Managed Labour Profiles state (cursor-paginated, never unbounded listeners)
    private val _managedProfiles = MutableStateFlow<List<ManagedLabourProfile>>(emptyList())
    val managedProfiles: StateFlow<List<ManagedLabourProfile>> = _managedProfiles.asStateFlow()

    private val _managedProfilesLoading = MutableStateFlow(false)
    val managedProfilesLoading: StateFlow<Boolean> = _managedProfilesLoading.asStateFlow()

    private val _managedProfilesHasMore = MutableStateFlow(true)
    val managedProfilesHasMore: StateFlow<Boolean> = _managedProfilesHasMore.asStateFlow()

    private val _managedProfilesError = MutableStateFlow<String?>(null)
    val managedProfilesError: StateFlow<String?> = _managedProfilesError.asStateFlow()

    private val _managedHireRequests = MutableStateFlow<List<ManagedHireRequest>>(emptyList())
    val managedHireRequests: StateFlow<List<ManagedHireRequest>> = _managedHireRequests.asStateFlow()

    private val _revealedManagedContacts = MutableStateFlow<Map<String, ManagedLabourPrivateContact>>(emptyMap())
    val revealedManagedContacts: StateFlow<Map<String, ManagedLabourPrivateContact>> = _revealedManagedContacts.asStateFlow()

    private val _claimableManagedProfileId = MutableStateFlow<String?>(null)
    val claimableManagedProfileId: StateFlow<String?> = _claimableManagedProfileId.asStateFlow()

    private var managedLastSnapshot: DocumentSnapshot? = null

    private val _availableManagedProfiles = MutableStateFlow<List<ManagedLabourProfile>>(emptyList())

    fun refreshManagedLabourProfiles() {
        val repo = managedLabourRepo ?: return
        if (_managedProfilesLoading.value) return
        viewModelScope.launch {
            _managedProfilesLoading.value = true
            _managedProfilesError.value = null
            managedLastSnapshot = null
            repo.fetchManagedProfilesPage(lastSnapshot = null)
                .onSuccess { page ->
                    _managedProfiles.value = page.items
                    managedLastSnapshot = page.lastSnapshot
                    _managedProfilesHasMore.value = page.hasMore
                }
                .onFailure { err ->
                    _managedProfilesError.value = com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value)
                    // Silent background auto-refresh after 3 seconds instead of showing a Retry button
                    viewModelScope.launch {
                        kotlinx.coroutines.delay(3_000L)
                        repo.fetchManagedProfilesPage(lastSnapshot = null).onSuccess { page ->
                            _managedProfiles.value = page.items
                            managedLastSnapshot = page.lastSnapshot
                            _managedProfilesHasMore.value = page.hasMore
                            _managedProfilesError.value = null
                        }
                    }
                }
            repo.fetchMyHireRequests(currentUserId)
                .onSuccess { _managedHireRequests.value = it }
            _managedProfilesLoading.value = false
        }
    }

    fun loadMoreManagedLabourProfiles() {
        val repo = managedLabourRepo ?: return
        if (_managedProfilesLoading.value || !_managedProfilesHasMore.value) return
        viewModelScope.launch {
            _managedProfilesLoading.value = true
            repo.fetchManagedProfilesPage(lastSnapshot = managedLastSnapshot)
                .onSuccess { page ->
                    _managedProfiles.value = (_managedProfiles.value + page.items).distinctBy { it.id }
                    managedLastSnapshot = page.lastSnapshot
                    _managedProfilesHasMore.value = page.hasMore
                }
                .onFailure { err ->
                    postMessage(
                        com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value),
                        isError = true
                    )
                }
            _managedProfilesLoading.value = false
        }
    }

    fun createManagedLabourProfile(
        name: String,
        age: Int,
        occupation: String,
        mobile: String,
        upiId: String,
        thumbnailDataUrl: String,
        fullPhotoDataUrl: String,
        permissionConfirmed: Boolean,
        occupations: List<String> = emptyList(),
        skillLevel: String = SkillLevel.SKILLED.storageValue,
        availableForOtherContractors: Boolean = true,
        contactPublicConsent: Boolean = false,
        dailyWage: Int = 600,
        location: String = "",
        onSaved: () -> Unit
    ) {
        val repo = managedLabourRepo ?: return
        if (_isBusy.value) return
        val creatorName = (userAccountState.value as? UiState.Success)?.data?.displayName.orEmpty().ifBlank { defaultDisplayName }
        viewModelScope.launch {
            _isBusy.value = true
            repo.createManagedProfile(
                creatorUid = currentUserId,
                creatorName = creatorName,
                name = name,
                age = age,
                occupation = occupation,
                occupations = occupations,
                skillLevel = skillLevel,
                mobile = mobile,
                upiId = upiId,
                thumbnailDataUrl = thumbnailDataUrl,
                fullPhotoDataUrl = fullPhotoDataUrl,
                permissionConfirmed = permissionConfirmed,
                availableForOtherContractors = availableForOtherContractors,
                contactPublicConsent = contactPublicConsent,
                dailyWage = dailyWage,
                location = location
            ).onSuccess { created ->
                _managedProfiles.value = listOf(created) + _managedProfiles.value
                postMessage(com.example.ui.i18n.stringsFor(language.value).profileSavedSuccess)
                onSaved()
            }.onFailure { err ->
                postMessage(
                    com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value),
                    isError = true
                )
            }
            _isBusy.value = false
        }
    }

    fun updateManagedLabourProfile(
        profileId: String,
        name: String,
        age: Int,
        occupation: String,
        mobile: String,
        upiId: String,
        thumbnailDataUrl: String?,
        fullPhotoDataUrl: String?,
        occupations: List<String> = emptyList(),
        skillLevel: String = SkillLevel.SKILLED.storageValue,
        availableForOtherContractors: Boolean? = null,
        contactPublicConsent: Boolean? = null,
        dailyWage: Int? = null,
        location: String? = null,
        onSaved: () -> Unit
    ) {
        val repo = managedLabourRepo ?: return
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            repo.updateManagedProfile(
                profileId = profileId,
                creatorUid = currentUserId,
                name = name,
                age = age,
                occupation = occupation,
                occupations = occupations,
                skillLevel = skillLevel,
                mobile = mobile,
                upiId = upiId,
                thumbnailDataUrl = thumbnailDataUrl,
                fullPhotoDataUrl = fullPhotoDataUrl,
                availableForOtherContractors = availableForOtherContractors,
                contactPublicConsent = contactPublicConsent,
                dailyWage = dailyWage,
                location = location
            ).onSuccess {
                refreshManagedLabourProfiles()
                postMessage(com.example.ui.i18n.stringsFor(language.value).profileUpdatedSuccess)
                onSaved()
            }.onFailure { err ->
                postMessage(
                    com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value),
                    isError = true
                )
            }
            _isBusy.value = false
        }
    }

    fun updateManagedAvailabilityAndConsent(
        profileId: String,
        availableForOtherContractors: Boolean? = null,
        contactPublicConsent: Boolean? = null,
        clearBusyStatus: Boolean = false
    ) {
        val repo = managedLabourRepo ?: return
        viewModelScope.launch {
            repo.updateAvailabilityAndConsent(
                profileId = profileId,
                availableForOtherContractors = availableForOtherContractors,
                contactPublicConsent = contactPublicConsent,
                clearBusyStatus = clearBusyStatus
            ).onSuccess {
                _managedProfiles.value = _managedProfiles.value.map { item ->
                    if (item.id == profileId) {
                        item.copy(
                            availableForOtherContractors = availableForOtherContractors ?: item.availableForOtherContractors,
                            contactPublicConsent = contactPublicConsent ?: item.contactPublicConsent,
                            isBusy = if (clearBusyStatus) false else item.isBusy,
                            hiredByContractorId = if (clearBusyStatus) "" else item.hiredByContractorId,
                            hiredByContractorName = if (clearBusyStatus) "" else item.hiredByContractorName,
                            currentHireRequestId = if (clearBusyStatus) "" else item.currentHireRequestId
                        )
                    } else item
                }
                postMessage(com.example.ui.i18n.stringsFor(language.value).profileUpdatedSuccess)
            }.onFailure { err ->
                postMessage(
                    com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value),
                    isError = true
                )
            }
        }
    }

    fun deleteManagedLabourProfile(profile: ManagedLabourProfile) {
        val repo = managedLabourRepo ?: return
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            repo.deleteManagedProfile(profile)
                .onSuccess {
                    _managedProfiles.value = _managedProfiles.value.filterNot { it.id == profile.id }
                    postMessage(com.example.ui.i18n.stringsFor(language.value).profileDeletedSuccess)
                }
                .onFailure { err ->
                    postMessage(
                        com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value),
                        isError = true
                    )
                }
            _isBusy.value = false
        }
    }

    fun sendManagedHireRequest(
        profile: ManagedLabourProfile,
        message: String,
        offeredDailyWage: Int = profile.dailyWage.coerceAtLeast(100),
        startDate: String = BharatConstants.todayIsoDate()
    ) {
        val repo = managedLabourRepo ?: return
        if (profile.id in _inFlightHireWorkerIds.value) return
        val requesterName = (userAccountState.value as? UiState.Success)?.data?.displayName.orEmpty().ifBlank { defaultDisplayName }
        val idempotencyKey = "managed_hire:${profile.id}:$currentUserId"
        val optimisticReq = ManagedHireRequest(
            id = "${profile.id}_$currentUserId",
            profileId = profile.id,
            profileName = profile.name,
            requesterUid = currentUserId,
            requesterName = requesterName,
            creatorUid = profile.createdBy,
            message = message.trim(),
            offeredDailyWage = offeredDailyWage,
            startDate = startDate,
            idempotencyKey = idempotencyKey,
            status = HireStatus.PENDING.name,
            createdAtMs = System.currentTimeMillis()
        )
        viewModelScope.launch {
            _inFlightHireWorkerIds.value = _inFlightHireWorkerIds.value + profile.id
            _managedHireRequests.value = listOf(optimisticReq) + _managedHireRequests.value.filterNot { it.id == optimisticReq.id }
            repo.sendHireRequest(
                profile = profile,
                requesterUid = currentUserId,
                requesterName = requesterName,
                message = message,
                offeredDailyWage = offeredDailyWage,
                startDate = startDate,
                idempotencyKey = idempotencyKey
            ).onSuccess { req ->
                _managedHireRequests.value = listOf(req) + _managedHireRequests.value.filterNot { it.id == req.id }
                postMessage(com.example.ui.i18n.stringsFor(language.value).hireRequestSentSuccess)
            }.onFailure { err ->
                if (com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                    val payload = org.json.JSONObject().apply {
                        put("profileId", profile.id)
                        put("profileName", profile.name)
                        put("creatorUid", profile.createdBy)
                        put("requesterName", requesterName)
                        put("message", message)
                        put("offeredDailyWage", offeredDailyWage)
                        put("startDate", startDate)
                    }.toString()
                    offlineQueue.enqueue(
                        com.example.util.QueuedOfflineAction(
                            idempotencyKey = idempotencyKey,
                            type = com.example.util.QueuedActionType.SEND_MANAGED_HIRE_REQUEST,
                            payloadJson = payload
                        )
                    )
                    postMessage(
                        com.example.ui.i18n.LocalizedErrorMapper.messageFor(
                            com.example.util.AppErrorCode.NETWORK_OFFLINE,
                            language.value
                        ),
                        isError = false
                    )
                } else {
                    _managedHireRequests.value = _managedHireRequests.value.filterNot { it.id == optimisticReq.id }
                    postMessage(
                        com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value),
                        isError = true
                    )
                }
            }
            _inFlightHireWorkerIds.value = _inFlightHireWorkerIds.value - profile.id
        }
    }

    fun respondToManagedHireRequest(request: ManagedHireRequest, confirm: Boolean) {
        val repo = managedLabourRepo ?: return
        if (request.id in _inFlightHireResponseIds.value) return
        val nextStatus = if (confirm) HireStatus.ACCEPTED.name else HireStatus.REJECTED.name
        viewModelScope.launch {
            _inFlightHireResponseIds.value = _inFlightHireResponseIds.value + request.id
            val previousList = _managedHireRequests.value
            _managedHireRequests.value = previousList.map {
                if (it.id == request.id) it.copy(status = nextStatus) else it
            }
            repo.respondToHireRequest(request, confirm)
                .onSuccess {
                    val s = com.example.ui.i18n.stringsFor(language.value)
                    postMessage(if (confirm) s.hireAcceptedSuccess else s.hireRejectedSuccess)
                }
                .onFailure { err ->
                    if (com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                        val payload = org.json.JSONObject().apply {
                            put("requestId", request.id)
                            put("profileId", request.profileId)
                            put("profileName", request.profileName)
                            put("requesterUid", request.requesterUid)
                            put("requesterName", request.requesterName)
                            put("creatorUid", request.creatorUid)
                            put("confirm", confirm)
                        }.toString()
                        offlineQueue.enqueue(
                            com.example.util.QueuedOfflineAction(
                                idempotencyKey = "resp_managed:${request.id}:$confirm",
                                type = com.example.util.QueuedActionType.RESPOND_MANAGED_HIRE_REQUEST,
                                payloadJson = payload
                            )
                        )
                        postMessage(
                            com.example.ui.i18n.LocalizedErrorMapper.messageFor(
                                com.example.util.AppErrorCode.NETWORK_OFFLINE,
                                language.value
                            ),
                            isError = false
                        )
                    } else {
                        _managedHireRequests.value = previousList
                        postMessage(
                            com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value),
                            isError = true
                        )
                    }
                }
            _inFlightHireResponseIds.value = _inFlightHireResponseIds.value - request.id
        }
    }

    fun loadManagedPrivateContact(profileId: String, silent: Boolean = false) {
        val repo = managedLabourRepo ?: return
        if (profileId.isBlank()) return
        val cachedPhone = _revealedWorkerPhones.value[profileId]
        if (!cachedPhone.isNullOrBlank() && !_revealedManagedContacts.value.containsKey(profileId)) {
            _revealedManagedContacts.value = _revealedManagedContacts.value + (
                profileId to ManagedLabourPrivateContact(profileId = profileId, mobile = cachedPhone)
            )
            return
        }
        viewModelScope.launch {
            repo.fetchPrivateContact(profileId)
                .onSuccess { contact ->
                    if (contact != null && contact.mobile.isNotBlank()) {
                        _revealedManagedContacts.value = _revealedManagedContacts.value + (profileId to contact)
                        _revealedWorkerPhones.value = _revealedWorkerPhones.value + (profileId to contact.mobile)
                        luckyPrefs?.saveRevealedContact(currentUserId, profileId, contact.mobile)
                    } else if (!silent) {
                        postMessage(
                            com.example.ui.i18n.LocalizedErrorMapper.messageFor(
                                com.example.util.AppErrorCode.PHONE_NOT_AVAILABLE,
                                language.value
                            ),
                            isError = true
                        )
                    }
                }
                .onFailure { err ->
                    if (!silent) {
                        postMessage(
                            com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value),
                            isError = true
                        )
                    }
                    if (com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                        viewModelScope.launch {
                            kotlinx.coroutines.delay(2_500L)
                            repo.fetchPrivateContact(profileId).onSuccess { contact ->
                                if (contact != null && contact.mobile.isNotBlank()) {
                                    _revealedManagedContacts.value = _revealedManagedContacts.value + (profileId to contact)
                                    _revealedWorkerPhones.value = _revealedWorkerPhones.value + (profileId to contact.mobile)
                                    luckyPrefs?.saveRevealedContact(currentUserId, profileId, contact.mobile)
                                }
                            }
                        }
                    }
                }
        }
    }

    fun checkClaimableManagedProfile(mobile: String) {
        val repo = managedLabourRepo ?: return
        if (mobile.filter { it.isDigit() }.length < 10) return
        viewModelScope.launch {
            _claimableManagedProfileId.value = repo.checkClaimableProfileId(mobile)
        }
    }

    fun claimMyManagedLabourProfile(mobile: String) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            FirebaseFunctionsGateway.claimManagedLabourProfile(mobile)
                .onSuccess { res ->
                    if (res.claimed) {
                        _claimableManagedProfileId.value = null
                        postMessage(com.example.ui.i18n.stringsFor(language.value).profileClaimedSuccess)
                    } else {
                        postMessage(com.example.ui.i18n.stringsFor(language.value).noClaimableProfileFound)
                    }
                }
                .onFailure { err ->
                    postMessage(
                        com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value),
                        isError = true
                    )
                }
            _isBusy.value = false
        }
    }

    val language: StateFlow<AppLanguage> = combine(userAccountState, _localLanguageOverride) { accState, override ->
        override ?: when (accState) {
            is UiState.Success -> AppLanguage.fromCode(accState.data?.languageCode ?: "en")
            else -> AppLanguage.EN
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), AppLanguage.EN)

    val consentedLabourProfiles: StateFlow<List<LabourProfile>> =
        repo.observeConsentedLabourProfiles()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val ownLabourProfiles: StateFlow<List<LabourProfile>> =
        repo.observeOwnLabourProfiles()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _mediaUploadProgress = MutableStateFlow(0f)
    val mediaUploadProgress: StateFlow<Float> = _mediaUploadProgress.asStateFlow()

    private val _isUploadingProblem = MutableStateFlow(false)
    val isUploadingProblem: StateFlow<Boolean> = _isUploadingProblem.asStateFlow()

    private val _acceptedOfferAddresses = MutableStateFlow<Map<String, OfferAddress>>(emptyMap())
    val acceptedOfferAddresses: StateFlow<Map<String, OfferAddress>> = _acceptedOfferAddresses.asStateFlow()

    val blockedUsers: StateFlow<List<BlockedUser>> =
        repo.observeBlockedUsers()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val appRemoteConfig: StateFlow<AppRemoteConfig> =
        repo.observeAppRemoteConfig()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(AppRemoteConfig())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), AppRemoteConfig())

    /**
     * Merged directory: real registered labourers + contractor-added labourers listed as
     * available for other contractors (`availableForOtherContractors == true`).
     */
    val allDirectoryWorkers: StateFlow<List<LabourProfile>> =
        combine(
            consentedLabourProfiles,
            ownLabourProfiles,
            _availableManagedProfiles,
            blockedUsers
        ) { pub, own, managedAvail, blocked ->
            val blockedIds = blocked.map { it.blockedUserId }.toSet()
            val byId = linkedMapOf<String, LabourProfile>()
            pub.filter { BharatConstants.isEligibleRealLabourer(it) && it.userId !in blockedIds && it.id !in blockedIds }
                .forEach { byId[it.id] = it }
            own.filter { BharatConstants.isEligibleRealLabourer(it) && it.userId !in blockedIds }
                .forEach { byId[it.id] = it }
            managedAvail
                .filter { it.availableForOtherContractors && it.createdBy !in blockedIds && it.id !in blockedIds }
                .forEach { m ->
                    if (!byId.containsKey(m.id)) {
                        byId[m.id] = m.toDirectoryLabourProfile()
                    }
                }
            byId.values.sortedWith(
                compareBy<LabourProfile> { it.isBusy }
                    .thenByDescending { if (it.ratingCount > 0) it.rating else 0.0 }
                    .thenByDescending { it.ratingCount }
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val myOwnLabourProfile: StateFlow<LabourProfile?> =
        ownLabourProfiles.map { list ->
            list.firstOrNull { it.id == "u_$currentUserId" && !it.sampleRecord }
                ?: list.firstOrNull { !it.sampleRecord && it.userId == currentUserId }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val subscribedPaymentDetailsMap: StateFlow<Map<String, PaymentDetails>> =
        MutableStateFlow<Map<String, PaymentDetails>>(emptyMap()).asStateFlow()

    val allAccessiblePaymentMap: StateFlow<Map<String, PaymentDetails>> = subscribedPaymentDetailsMap

    private val _revealedWorkerPhones = MutableStateFlow<Map<String, String>>(
        appContext?.let { com.example.util.LuckyPreferences(it).getCachedRevealedContacts(currentUserId) }.orEmpty()
    )
    val revealedWorkerPhones: StateFlow<Map<String, String>> = _revealedWorkerPhones.asStateFlow()

    private val _revealingLabourId = MutableStateFlow<String?>(null)
    val revealingLabourId: StateFlow<String?> = _revealingLabourId.asStateFlow()

    /**
     * Server-enforced worker phone reveal with persistent local cache,
     * authorized Firestore fallback, graceful missing-number handling,
     * and automatic silent background retry on transient failure.
     */
    fun revealWorkerPhone(
        labourId: String,
        isManagedProfile: Boolean? = null,
        silent: Boolean = false
    ) {
        val trimmedId = labourId.trim()
        if (trimmedId.isBlank()) return
        if (!_revealedWorkerPhones.value[trimmedId].isNullOrBlank()) return
        val account = (userAccountState.value as? UiState.Success)?.data
        if (account != null && account.effectiveRole != UserRole.CONTRACTOR) {
            if (!silent) postMessage(com.example.ui.i18n.stringsFor(language.value).contractorOnlyAction, true)
            return
        }
        if (_revealingLabourId.value == trimmedId) return
        val resolvedManaged = isManagedProfile
            ?: (allDirectoryWorkers.value.firstOrNull { it.id == trimmedId }?.isManagedProfile == true)
            || (_availableManagedProfiles.value.any { it.id == trimmedId })
            || (_managedProfiles.value.any { it.id == trimmedId })

        viewModelScope.launch {
            _revealingLabourId.value = trimmedId
            repo.revealWorkerPhoneWithFallback(trimmedId, isManagedProfile = resolvedManaged)
                .onSuccess { revealed ->
                    val phone = revealed.mobileNumber.trim()
                    if (phone.isNotBlank()) {
                        _revealedWorkerPhones.value = _revealedWorkerPhones.value + (trimmedId to phone)
                        luckyPrefs?.saveRevealedContact(currentUserId, trimmedId, phone)
                        if (resolvedManaged) {
                            _revealedManagedContacts.value = _revealedManagedContacts.value + (
                                trimmedId to ManagedLabourPrivateContact(trimmedId, phone, revealed.upiId)
                            )
                        }
                        if (!silent) {
                            postMessage(com.example.ui.i18n.stringsFor(language.value).contactRevealedSuccess)
                        }
                    } else if (!silent) {
                        postMessage(
                            com.example.ui.i18n.LocalizedErrorMapper.messageFor(
                                com.example.util.AppErrorCode.PHONE_NOT_AVAILABLE,
                                language.value
                            ),
                            true
                        )
                    }
                }
                .onFailure { err ->
                    val code = com.example.util.ResilientActionExecutor.classifyError(err)
                    if (!silent) {
                        postMessage(
                            com.example.ui.i18n.LocalizedErrorMapper.messageFor(code, language.value),
                            true
                        )
                    }
                    // Automatic silent background retry on transient failure
                    if (com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                        viewModelScope.launch {
                            kotlinx.coroutines.delay(2_500L)
                            if (_revealedWorkerPhones.value[trimmedId].isNullOrBlank()) {
                                repo.revealWorkerPhoneWithFallback(trimmedId, isManagedProfile = resolvedManaged)
                                    .onSuccess { revealed ->
                                        val phone = revealed.mobileNumber.trim()
                                        if (phone.isNotBlank()) {
                                            _revealedWorkerPhones.value = _revealedWorkerPhones.value + (trimmedId to phone)
                                            luckyPrefs?.saveRevealedContact(currentUserId, trimmedId, phone)
                                        }
                                    }
                            }
                        }
                    }
                }
            if (_revealingLabourId.value == trimmedId) {
                _revealingLabourId.value = null
            }
        }
    }

    val workerRatings: StateFlow<List<WorkerRating>> =
        repo.observeWorkerRatings()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val ownPaymentDetailsMap: StateFlow<Map<String, PaymentDetails>> =
        repo.observeOwnPaymentDetails()
            .map { list -> list.associateBy { it.labourId.ifBlank { it.id } } }
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyMap())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    val contactRequests: StateFlow<List<ContactRequest>> =
        repo.observeContactRequests()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val remoteAttendanceSheets: StateFlow<List<MonthlyAttendance>> =
        repo.observeAttendance()
            .onEach { remoteList ->
                if (remoteList.isNotEmpty()) {
                    val deduped = com.example.util.AttendanceSheetEngine.deduplicateSheets(remoteList)
                    _persistedAttendanceCache.value = deduped
                    attendanceLocalCache?.saveSheets(currentUserId, deduped)
                }
            }
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val attendanceSheets: StateFlow<List<MonthlyAttendance>> =
        combine(
            remoteAttendanceSheets,
            _optimisticAttendanceOverrides,
            _persistedAttendanceCache
        ) { remote, overrides, cached ->
            com.example.util.AttendanceSheetEngine.mergeRemoteAndLocal(
                remote = remote,
                localOverrides = overrides,
                persistedCache = cached
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000L),
            _persistedAttendanceCache.value
        )

    val attendanceEditLogs: StateFlow<List<AttendanceEditLog>> =
        repo.observeAttendanceEditLogs()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _findLabourFilters = MutableStateFlow(FindLabourFilterState())
    val findLabourFilters: StateFlow<FindLabourFilterState> = _findLabourFilters.asStateFlow()

    fun updateFindLabourFilters(updated: FindLabourFilterState) {
        _findLabourFilters.value = updated
    }

    fun clearFindLabourFilters() {
        _findLabourFilters.value = FindLabourFilterState()
    }

    val salaryRecords: StateFlow<List<SalaryRecord>> =
        repo.observeSalaryRecords()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val remoteHireRequests: StateFlow<List<HireRequest>> =
        repo.observeHireRequests()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val hireRequests: StateFlow<List<HireRequest>> =
        combine(remoteHireRequests, _optimisticHireRequests) { remote, optimistic ->
            val remoteById = remote.associateBy { it.id }
            val stillPendingOptimistic = optimistic.filter { opt -> opt.id !in remoteById }
            stillPendingOptimistic + remote
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // Real-time Contractor <-> Labourer Hire Chat State
    private val _activeHireChatId = MutableStateFlow<String?>(null)
    val activeHireChatId: StateFlow<String?> = _activeHireChatId.asStateFlow()

    private val _hireChatLoading = MutableStateFlow(false)
    val hireChatLoading: StateFlow<Boolean> = _hireChatLoading.asStateFlow()

    private val _hireChatError = MutableStateFlow<String?>(null)
    val hireChatError: StateFlow<String?> = _hireChatError.asStateFlow()

    private val _remoteHireMessages = MutableStateFlow<List<HireMessage>>(emptyList())
    private val _optimisticHireMessages = MutableStateFlow<Map<String, List<HireMessage>>>(emptyMap())
    private var activeHireChatJob: kotlinx.coroutines.Job? = null

    val activeHireMessages: StateFlow<List<HireMessage>> =
        combine(_activeHireChatId, _remoteHireMessages, _optimisticHireMessages) { hireId, remote, optMap ->
            if (hireId.isNullOrBlank()) return@combine emptyList()
            val remoteClientIds = remote.map { it.clientMessageId.ifBlank { it.id } }.toSet()
            val pendingLocal = optMap[hireId].orEmpty().filter { opt ->
                val key = opt.clientMessageId.ifBlank { opt.id }
                key !in remoteClientIds
            }
            (remote + pendingLocal).sortedWith(compareBy<HireMessage> { it.createdAtMs }.thenBy { it.id })
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    /**
     * Returns contact details when the current user is in Contractor mode
     * and the labourer consented to direct contact during sign-up.
     */
    fun getApprovedPaymentForContractor(labourId: String): PaymentDetails? {
        val acc = (userAccountState.value as? UiState.Success)?.data
        if (acc != null && acc.effectiveRole == UserRole.CONTRACTOR) {
            val direct = subscribedPaymentDetailsMap.value[labourId]
            if (direct != null && direct.consentSubscribedContact) return direct
        }
        return null
    }

    val problemPosts: StateFlow<List<ProblemPost>> =
        repo.observeProblemPosts()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val solveRequests: StateFlow<List<SolveRequest>> =
        repo.observeSolveRequests()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val appNotifications: StateFlow<List<AppNotificationItem>> =
        repo.observeAppNotifications()
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val firestoreNotifications: StateFlow<List<AppNotificationItem>> =
        (if (firebaseNotifRepo != null && currentUserId.isNotBlank()) {
            firebaseNotifRepo.observeNotifications(currentUserId)
        } else {
            flowOf(emptyList())
        })
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val firestoreHomeCriticalNotifications: StateFlow<List<AppNotificationItem>> =
        (if (firebaseNotifRepo != null && currentUserId.isNotBlank()) {
            firebaseNotifRepo.observeHomeCriticalNotifications(currentUserId)
        } else {
            flowOf(emptyList())
        })
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val recentSearches: StateFlow<List<SearchHistoryRecord>> =
        (if (firebaseNotifRepo != null && currentUserId.isNotBlank()) {
            firebaseNotifRepo.observeRecentSearches(currentUserId)
        } else {
            flowOf(emptyList())
        })
            .catch { emit(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val luckyChatHistory: StateFlow<List<LuckyChatRecord>> =
        (if (firebaseNotifRepo != null && currentUserId.isNotBlank()) {
            firebaseNotifRepo.observeLuckyChat(currentUserId)
        } else {
            flowOf(emptyList())
        })
            .catch { emit(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val mergedServerNotifications: StateFlow<List<AppNotificationItem>> =
        combine(appNotifications, firestoreNotifications, firestoreHomeCriticalNotifications) { legacyNotifs, fsNotifs, fsCritical ->
            val byId = LinkedHashMap<String, AppNotificationItem>()
            fsCritical.forEach { byId[it.id] = it }
            fsNotifs.forEach { if (it.id !in byId) byId[it.id] = it }
            legacyNotifs.forEach { if (it.id !in byId) byId[it.id] = it }
            byId.values.toList()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _localPreferencesOverride = MutableStateFlow<NotificationPreferences?>(null)
    val notificationPreferences: StateFlow<NotificationPreferences> =
        combine(
            repo.observeNotificationPreferences().catch { emit(NotificationPreferences()) },
            (if (firebaseProfileRepo != null && currentUserId.isNotBlank()) {
                firebaseProfileRepo.observeUserProfile(currentUserId).catch { emit(null) }
            } else {
                flowOf(null)
            }),
            _localPreferencesOverride
        ) { serverPrefs, fsProfile, localOverride ->
            localOverride ?: if (fsProfile != null) {
                NotificationPreferences(
                    paymentsEnabled = fsProfile.paymentsNotifEnabled,
                    roleEnabled = fsProfile.roleNotifEnabled,
                    offersEnabled = fsProfile.offersNotifEnabled,
                    systemEnabled = fsProfile.systemNotifEnabled
                )
            } else {
                serverPrefs
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), NotificationPreferences())

    private val _acknowledgedHomeCardIds = MutableStateFlow<Set<String>>(emptySet())
    private val _localReadNotifIds = MutableStateFlow<Set<String>>(emptySet())
    private val _localDeletedNotifIds = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Strictly builds ONLY the Home priority card types:
     * (a) Role change info
     * (b) Labour payment issues (pending, delayed, failed, disputed)
     * Resolved or acknowledged cards disappear automatically.
     */
    val homePriorityCards: StateFlow<List<HomePriorityCard>> =
        combine(
            userAccountState,
            salaryRecords,
            mergedServerNotifications,
            _acknowledgedHomeCardIds
        ) { accState, sals, notifs, acked ->
            val account = (accState as? UiState.Success)?.data ?: return@combine emptyList()
            NotificationRouter.buildHomePriorityCards(
                account = account,
                salaryRecords = sals,
                serverNotifications = notifs,
                acknowledgedIds = acked,
                nowMs = System.currentTimeMillis()
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    /**
     * Unified Notification Center feed across all 5 tabs (All, Payments, Role, Offers, System).
     * Critical Role & Payment items appear on Home AND here; all other items (offers, reminders,
     * announcements, system updates) appear HERE ONLY.
     */
    val routedNotifications: StateFlow<List<AppNotificationItem>> =
        combine(
            combine(mergedServerNotifications, salaryRecords, hireRequests) { sNotifs, sals, hrs ->
                Triple(sNotifs, sals, hrs)
            },
            combine(contactRequests, solveRequests, attendanceEditLogs) { crs, solves, attLogs ->
                Triple(crs, solves, attLogs)
            },
            userAccountState,
            combine(appRemoteConfig, _localReadNotifIds, _localDeletedNotifIds) { rc, readIds, deletedIds ->
                Triple(rc, readIds, deletedIds)
            }
        ) { (serverNotifs, sals, hrs), (crs, solves, attLogs), accState, (rc, readIds, deletedIds) ->
            val account = (accState as? UiState.Success)?.data
            val items = mutableListOf<AppNotificationItem>()
            val nowSec = System.currentTimeMillis() / 1000L

            // 1. Server app_notifications (already categorized)
            serverNotifs.forEach { n ->
                if (!n.isDeleted && n.id !in deletedIds) {
                    items += n.copy(isRead = n.isRead || n.id in readIds)
                }
            }

            // 2. Labour Payment Issues & Salary Updates -> Payments tab
            sals.filter { currentUserId !in it.dismissedByUids }.forEach { sal ->
                val issue = NotificationRouter.classifySalaryIssue(sal)
                val awaitingConfirm = sal.statusEnum == SalaryStatus.PAID && sal.confirmationEnum == LabourConfirmation.AWAITING
                if (issue != null || awaitingConfirm) {
                    val id = "sal_${sal.id}"
                    if (id !in deletedIds) {
                        val amount = BharatConstants.formatInr(sal.netPayable)
                        items += AppNotificationItem(
                            id = id,
                            userId = currentUserId,
                            category = NotificationCategory.PAYMENTS,
                            type = if (issue != null) "PAYMENT_${issue.name}" else "PAYMENT_RECEIPT",
                            title = when {
                                issue != null -> "${issue.label} payment: $amount (${sal.labourName})"
                                else -> "Salary paid: $amount (${sal.labourName})"
                            },
                            body = if (awaitingConfirm) {
                                "Tap to confirm you received payment for ${BharatConstants.formatMonthLabel(sal.yearMonth)}."
                            } else {
                                sal.disputeNote.ifBlank {
                                    "Site: ${sal.siteName.ifBlank { "Site" }} • ${BharatConstants.formatMonthLabel(sal.yearMonth)}"
                                }
                            },
                            actionLabel = if (awaitingConfirm) "Confirm" else "Review",
                            actionRoute = if (awaitingConfirm) "confirm_salary:${sal.id}" else "open_calculator",
                            showOnHome = issue != null,
                            isRead = id in readIds,
                            createdAtLabel = BharatConstants.formatTimestampDate(sal.updatedAt ?: sal.createdAt).ifBlank { "Recent" },
                            createdAtEpochSec = (sal.updatedAt ?: sal.createdAt)?.seconds ?: (nowSec - 20L),
                            sourceCollection = "salary"
                        )
                    }
                }
            }

            // 5. Work Offers, Contact Requests & Solve Requests -> Offers tab (Notifications ONLY!)
            hrs.filter { currentUserId !in it.dismissedByUids }.forEach { hr ->
                val id = "hire_${hr.id}"
                if (id !in deletedIds) {
                    val lastPreview = hr.lastMessageText.trim().takeIf { it.isNotBlank() }
                        ?.let { " • Last message: \"$it\"" }
                        .orEmpty()
                    items += AppNotificationItem(
                        id = id,
                        userId = currentUserId,
                        category = NotificationCategory.OFFERS,
                        type = "WORK_OFFER",
                        title = "Work offer: ${hr.jobTitle.ifBlank { "Site Work" }}",
                        body = "${hr.contractorName} ↔ ${hr.labourName} • ${BharatConstants.formatInr(hr.offeredDailyWage)}/day • ${hr.statusEnum.name}$lastPreview",
                        actionLabel = if (hr.statusEnum == HireStatus.PENDING && account?.effectiveRole == UserRole.LABOUR) "Open / Accept" else "Message",
                        actionRoute = "hire_chat:${hr.id}",
                        showOnHome = false,
                        isRead = (hr.statusEnum != HireStatus.PENDING) || (id in readIds),
                        createdAtLabel = BharatConstants.formatTimestampDate(hr.lastMessageAt ?: hr.updatedAt ?: hr.createdAt).ifBlank { "Recent" },
                        createdAtEpochSec = (hr.lastMessageAt ?: hr.updatedAt ?: hr.createdAt)?.seconds ?: (nowSec - 30L),
                        sourceCollection = "hire_requests"
                    )
                }
            }

            crs.filter { currentUserId !in it.dismissedByUids && it.statusEnum == RequestStatus.PENDING }.forEach { cr ->
                val id = "contact_${cr.id}"
                if (id !in deletedIds) {
                    items += AppNotificationItem(
                        id = id,
                        userId = currentUserId,
                        category = NotificationCategory.OFFERS,
                        type = "CONTACT_REQUEST",
                        title = "Contact request from ${cr.contractorName}",
                        body = cr.message.ifBlank { "Requested to view your phone number for ${cr.siteName.ifBlank { "work" }}." },
                        actionLabel = "",
                        actionRoute = "",
                        showOnHome = false,
                        isRead = id in readIds,
                        createdAtLabel = BharatConstants.formatTimestampDate(cr.createdAt).ifBlank { "Recent" },
                        createdAtEpochSec = cr.createdAt?.seconds ?: (nowSec - 40L),
                        sourceCollection = "contact_requests"
                    )
                }
            }

            solves.filter { currentUserId !in it.dismissedByUids }.forEach { sv ->
                val relevant = (account?.effectiveRole == UserRole.GUEST && sv.guestId == currentUserId) ||
                    (account?.effectiveRole == UserRole.LABOUR && sv.labourId == currentUserId && sv.statusEnum != SolveRequestStatus.PENDING)
                val id = "solve_${sv.id}"
                if (relevant && id !in deletedIds) {
                    items += AppNotificationItem(
                        id = id,
                        userId = currentUserId,
                        category = NotificationCategory.OFFERS,
                        type = "SOLVE_REQUEST",
                        title = "Problem request: ${sv.postTitle.ifBlank { "Work request" }}",
                        body = if (account?.effectiveRole == UserRole.GUEST) {
                            "${sv.labourName} offered to help (${sv.estimatedPrice.ifBlank { "See details" }})"
                        } else {
                            "Guest ${sv.guestName} marked your request ${sv.statusEnum.label}."
                        },
                        actionLabel = "View",
                        actionRoute = "open_problems",
                        showOnHome = false,
                        isRead = (sv.statusEnum != SolveRequestStatus.PENDING && account?.effectiveRole == UserRole.GUEST) || (id in readIds),
                        createdAtLabel = BharatConstants.formatTimestampDate(sv.updatedAt ?: sv.createdAt).ifBlank { "Recent" },
                        createdAtEpochSec = (sv.updatedAt ?: sv.createdAt)?.seconds ?: (nowSec - 50L),
                        sourceCollection = "solve_requests"
                    )
                }
            }

            // 6. System Updates, Attendance Logs & Announcements -> System tab (Notifications ONLY!)
            attLogs.filter { currentUserId !in it.dismissedByUids && it.labourOwnerUid == currentUserId }.take(10).forEach { log ->
                val id = "att_${log.id}"
                if (id !in deletedIds) {
                    items += AppNotificationItem(
                        id = id,
                        userId = currentUserId,
                        category = NotificationCategory.SYSTEM,
                        type = "ATTENDANCE_UPDATE",
                        title = "Attendance updated (${log.yearMonth}-${log.dayKey})",
                        body = "Changed from ${log.oldStatus} to ${log.newStatus} by ${log.editorName.ifBlank { log.contractorName }}.",
                        showOnHome = false,
                        isRead = id in readIds,
                        createdAtLabel = BharatConstants.formatTimestampDate(log.editedAt).ifBlank { "Recent" },
                        createdAtEpochSec = log.editedAt?.seconds ?: (nowSec - 60L),
                        sourceCollection = "attendance_logs"
                    )
                }
            }

            if (rc.announcementActive && rc.announcementBanner.isNotBlank()) {
                val id = "system_announcement_${rc.announcementBanner.hashCode()}"
                if (id !in deletedIds) {
                    items += AppNotificationItem(
                        id = id,
                        userId = currentUserId,
                        category = NotificationCategory.SYSTEM,
                        type = "SYSTEM_ANNOUNCEMENT",
                        title = "App Announcement",
                        body = rc.announcementBanner,
                        showOnHome = false,
                        isRead = id in readIds,
                        createdAtLabel = "Update",
                        createdAtEpochSec = nowSec - 70L,
                        sourceCollection = "derived"
                    )
                }
            }

            items.sortedByDescending { it.createdAtEpochSec }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val unreadRoutedNotificationCount: StateFlow<Int> =
        combine(routedNotifications, notificationPreferences) { items, prefs ->
            NotificationRouter.filterNotifications(items, NotificationTab.ALL, prefs)
                .count { !it.isRead }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    val notificationCount: StateFlow<Int> = unreadRoutedNotificationCount

    init {
        initializeWorkspace()
        observeAcceptedOfferAddresses()
        observeLiveManagedLabourData()
        flushOfflineQueue()
    }

    private fun observeLiveManagedLabourData() {
        val mRepo = managedLabourRepo ?: return
        viewModelScope.launch {
            mRepo.observeAvailableManagedProfiles()
                .catch { emit(emptyList()) }
                .collect { list -> _availableManagedProfiles.value = list }
        }
        viewModelScope.launch {
            mRepo.observeMyHireRequests(currentUserId)
                .catch { emit(emptyList()) }
                .collect { list ->
                    _managedHireRequests.value = list
                    // Auto-reveal contact when a managed hire request is accepted
                    list.filter {
                        it.requesterUid == currentUserId && it.statusEnum == HireStatus.ACCEPTED
                    }.forEach { accepted ->
                        loadManagedPrivateContact(accepted.profileId, silent = true)
                    }
                }
        }
    }

    fun onNetworkRestored() {
        flushOfflineQueue()
    }

    fun flushOfflineQueue() {
        viewModelScope.launch {
            offlineQueue.flush { action ->
                when (action.type) {
                    com.example.util.QueuedActionType.SEND_HIRE_REQUEST -> {
                        val obj = org.json.JSONObject(action.payloadJson)
                        val account = (userAccountState.value as? UiState.Success)?.data
                            ?: UserAccount(id = currentUserId, userId = currentUserId, displayName = defaultDisplayName, role = UserRole.CONTRACTOR.name)
                        val labour = LabourProfile(
                            id = obj.optString("labourId"),
                            userId = obj.optString("labourOwnerUid"),
                            fullName = obj.optString("labourName"),
                            occupation = obj.optString("occupation", "Labour"),
                            isManagedProfile = obj.optBoolean("isManagedProfile", false),
                            managedCreatorUid = obj.optString("managedCreatorUid")
                        )
                        repo.sendHireRequest(
                            sender = account,
                            labour = labour,
                            jobTitle = obj.optString("jobTitle"),
                            generalPlace = obj.optString("generalPlace"),
                            fullAddress = obj.optString("fullAddress"),
                            offeredWage = obj.optInt("offeredWage", 700),
                            startDate = obj.optString("startDate"),
                            notes = obj.optString("notes"),
                            idempotencyKey = action.idempotencyKey
                        ).map { Unit }
                    }
                    com.example.util.QueuedActionType.RESPOND_HIRE_REQUEST -> {
                        val obj = org.json.JSONObject(action.payloadJson)
                        val hireId = obj.optString("hireId")
                        val status = HireStatus.safeValueOf(obj.optString("status"))
                        repo.respondHireRequest(hireId, status)
                    }
                    com.example.util.QueuedActionType.SEND_MANAGED_HIRE_REQUEST -> {
                        val mRepo = managedLabourRepo ?: return@flush Result.success(Unit)
                        val obj = org.json.JSONObject(action.payloadJson)
                        val profile = ManagedLabourProfile(
                            id = obj.optString("profileId"),
                            name = obj.optString("profileName"),
                            createdBy = obj.optString("creatorUid")
                        )
                        mRepo.sendHireRequest(
                            profile = profile,
                            requesterUid = currentUserId,
                            requesterName = obj.optString("requesterName"),
                            message = obj.optString("message"),
                            offeredDailyWage = obj.optInt("offeredDailyWage", 600),
                            startDate = obj.optString("startDate"),
                            idempotencyKey = action.idempotencyKey
                        ).map { Unit }
                    }
                    com.example.util.QueuedActionType.RESPOND_MANAGED_HIRE_REQUEST -> {
                        val mRepo = managedLabourRepo ?: return@flush Result.success(Unit)
                        val obj = org.json.JSONObject(action.payloadJson)
                        val req = ManagedHireRequest(
                            id = obj.optString("requestId"),
                            profileId = obj.optString("profileId"),
                            profileName = obj.optString("profileName"),
                            requesterUid = obj.optString("requesterUid"),
                            requesterName = obj.optString("requesterName"),
                            creatorUid = obj.optString("creatorUid")
                        )
                        mRepo.respondToHireRequest(req, obj.optBoolean("confirm", false))
                    }
                    com.example.util.QueuedActionType.SEND_HIRE_MESSAGE -> {
                        val obj = org.json.JSONObject(action.payloadJson)
                        val hireId = obj.optString("hireId")
                        val recipientUid = obj.optString("recipientUid")
                        val text = obj.optString("text")
                        val clientMessageId = action.idempotencyKey
                        val account = (userAccountState.value as? UiState.Success)?.data
                            ?: UserAccount(id = currentUserId, userId = currentUserId, displayName = defaultDisplayName)
                        val hire = hireRequests.value.firstOrNull { it.id == hireId } ?: HireRequest(
                            id = hireId,
                            contractorId = if (account.effectiveRole == UserRole.CONTRACTOR) currentUserId else recipientUid,
                            labourOwnerUid = if (account.effectiveRole == UserRole.LABOUR) currentUserId else recipientUid,
                            participantUids = listOf(currentUserId, recipientUid).distinct()
                        )
                        repo.sendHireMessage(
                            hire = hire,
                            sender = account,
                            text = text,
                            clientMessageId = clientMessageId
                        ).onSuccess {
                            removeOptimisticHireMessage(hireId, clientMessageId)
                        }.map { Unit }
                    }
                }
            }
        }
    }

    fun saveSearchQuery(query: String, category: String = "general") {
        val notifRepo = firebaseNotifRepo ?: return
        if (!isFirebaseAuthenticated() || query.isBlank()) return
        viewModelScope.launch {
            notifRepo.saveSearchQuery(currentUserId, query, category)
        }
    }

    private fun observeAcceptedOfferAddresses() {
        viewModelScope.launch {
            hireRequests.collect { list ->
                val readable = list.filter {
                    it.statusEnum == HireStatus.ACCEPTED ||
                        it.statusEnum == HireStatus.COMPLETED ||
                        it.contractorId == currentUserId
                }
                val currentMap = _acceptedOfferAddresses.value.toMutableMap()
                var changed = false
                for (hr in readable) {
                    if (hr.id.isNotBlank() && !hr.isOptimistic && !currentMap.containsKey(hr.id)) {
                        repo.fetchOfferAddress(hr.id).onSuccess { addr ->
                            if (addr != null) {
                                currentMap[hr.id] = addr
                                changed = true
                            }
                        }
                    }
                    // Auto-reveal worker phone for contractor once labourer accepts
                    if (hr.contractorId == currentUserId &&
                        (hr.statusEnum == HireStatus.ACCEPTED || hr.statusEnum == HireStatus.COMPLETED) &&
                        hr.labourId.isNotBlank() &&
                        _revealedWorkerPhones.value[hr.labourId].isNullOrBlank()
                    ) {
                        revealWorkerPhone(hr.labourId, isManagedProfile = hr.isManagedWorker, silent = true)
                    }
                }
                if (changed) {
                    _acceptedOfferAddresses.value = currentMap.toMap()
                }
            }
        }
    }

    fun initializeWorkspace() {
        viewModelScope.launch {
            _workspaceInitError.value = null
            repo.ensureUserDocument(defaultDisplayName, initialRole).onFailure { err ->
                val msg = com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value)
                _workspaceInitError.value = msg
            }
        }
    }

    fun verifyCloudSync() {
        if (_isSyncingCloud.value) return
        viewModelScope.launch {
            _isSyncingCloud.value = true
            try {
                repo.verifyCloudSync()
                    .onSuccess { summary ->
                        val profilePart = if (summary.hasLabourProfile) "Profile saved" else "Account saved"
                        val text = "Synced with cloud • $profilePart, ${summary.attendanceCount} attendance, ${summary.salaryCount} salary"
                        _lastSyncLabel.value = text
                        postMessage(text)
                    }
                    .onFailure {
                        val msg = "Offline or unable to reach cloud. Saved changes will sync when connected."
                        _lastSyncLabel.value = "Waiting for internet connection"
                        postMessage(msg, true)
                    }
            } finally {
                _isSyncingCloud.value = false
            }
        }
    }

    fun selectMonth(yearMonth: String) {
        val cleanMonth = yearMonth.trim()
        if (!Regex("^\\d{4}-\\d{2}$").matches(cleanMonth)) return
        _selectedMonth.value = cleanMonth
        // Clamp selected day into 1..daysInMonth so switching e.g. March 31 -> Feb never targets Feb 31
        _selectedDay.value = BharatConstants.clampDayKeyForMonth(cleanMonth, _selectedDay.value)
    }

    fun selectDay(dayKey: String) {
        _selectedDay.value = BharatConstants.clampDayKeyForMonth(_selectedMonth.value, dayKey)
    }

    fun clearSnackbar() {
        _snackbar.value = null
    }

    fun postMessage(text: String, isError: Boolean = false) {
        val safeText = if (isError) AppLogger.sanitizeUserMessage(text) else text
        _snackbar.value = AppSnackbarMessage(text = safeText, isError = isError)
    }

    fun setLanguage(lang: AppLanguage) {
        _localLanguageOverride.value = lang
        luckyPrefs?.setLanguageCode(lang.code)
        viewModelScope.launch {
            repo.updateUserAccount(languageCode = lang.code)
            if (isFirebaseAuthenticated()) {
                firebaseProfileRepo?.updateLanguage(currentUserId, lang.code)
            }
            MitrAnalytics.logEvent("language_changed", mapOf("lang" to lang.code))
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            repo.updateUserAccount(themeMode = mode.storageValue)
            if (isFirebaseAuthenticated()) {
                firebaseProfileRepo?.updateThemePreference(currentUserId, mode)
            }
            MitrAnalytics.logEvent("theme_changed", mapOf("theme" to mode.name.lowercase()))
        }
    }

    fun switchRole(newRole: UserRole) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.updateUserAccount(role = newRole)
                .onSuccess {
                    val label = when (newRole) {
                        UserRole.LABOUR -> "Labourer"
                        UserRole.CONTRACTOR -> "Contractor"
                        UserRole.GUEST -> "Guest"
                    }
                    postMessage("Switched to $label mode")
                }
                .onFailure { err ->
                    postMessage(err.localizedMessage ?: "Failed to switch role", true)
                }
            _isBusy.value = false
        }
    }

    fun acceptPrivacyConsent() {
        viewModelScope.launch {
            repo.updateUserAccount(privacyConsentAccepted = true)
        }
    }

    /**
     * First-time quick profile completion: Full Name + Role Selection.
     * All roles — including Contractor — are completely free and unlocked immediately.
     */
    fun completeQuickOnboarding(
        name: String,
        role: UserRole
    ) {
        val cleanName = name.trim()
        if (cleanName.length < 2) {
            postMessage("Please enter your full name to continue.", true)
            return
        }
        viewModelScope.launch {
            _isSavingProfile.value = true
            try {
                repo.updateUserAccount(
                    role = role,
                    displayName = cleanName,
                    profileCompleted = true,
                    privacyConsentAccepted = true
                ).onSuccess {
                    val msg = when (role) {
                        UserRole.CONTRACTOR ->
                            "Welcome, $cleanName! Your Contractor account is ready."
                        UserRole.LABOUR ->
                            "Welcome, $cleanName! You can complete your full worker profile anytime."
                        UserRole.GUEST ->
                            "Welcome, $cleanName! Your LAC account is ready."
                    }
                    postMessage(msg)
                }.onFailure { err ->
                    postMessage(AppLogger.toFriendlyUserMessage(err, "Could not save your profile. Please try again."), true)
                }
            } finally {
                _isSavingProfile.value = false
            }
        }
    }

    fun completeGuestOnboarding(
        name: String,
        mobile: String,
        address: String
    ) {
        viewModelScope.launch {
            _isSavingProfile.value = true
            try {
                repo.updateUserAccount(
                    role = UserRole.GUEST,
                    displayName = name,
                    mobileNumber = mobile.filter { it.isDigit() },
                    address = address,
                    city = address.split(",").lastOrNull()?.trim().orEmpty().take(80),
                    profileCompleted = true,
                    privacyConsentAccepted = true
                ).onSuccess {
                    postMessage("Welcome, $name! Your Guest account is ready.")
                }.onFailure {
                    postMessage(it.localizedMessage ?: "Could not save guest details.", true)
                }
            } finally {
                _isSavingProfile.value = false
            }
        }
    }

    fun completeContractorOnboarding(
        name: String,
        companyName: String,
        city: String,
        mobile: String,
        privacyAccepted: Boolean
    ) {
        viewModelScope.launch {
            _isSavingProfile.value = true
            try {
                repo.updateUserAccount(
                    role = UserRole.CONTRACTOR,
                    displayName = name,
                    companyName = companyName,
                    city = city,
                    mobileNumber = mobile.filter { it.isDigit() },
                    profileCompleted = true,
                    privacyConsentAccepted = privacyAccepted
                ).onSuccess {
                    postMessage("Welcome, $name! Your Contractor account is ready.")
                }.onFailure {
                    postMessage(AppLogger.toFriendlyUserMessage(it, "Could not save profile. Please try again."), true)
                }
            } finally {
                _isSavingProfile.value = false
            }
        }
    }

    fun saveLabourProfile(profile: LabourProfile, payment: PaymentDetails) {
        if (_isSavingProfile.value) return
        viewModelScope.launch {
            _isSavingProfile.value = true
            _labourProfileSaveError.value = null
            try {
                repo.saveOwnLabourProfileAndPayment(profile, payment)
                    .onSuccess {
                        _lastSavedLabourProfile.value = profile
                        _labourProfileSaveError.value = null
                        postMessage(com.example.ui.i18n.stringsFor(language.value).profileSavedSuccess)
                    }
                    .onFailure { err ->
                        val friendly = if (err is IllegalArgumentException && !err.message.isNullOrBlank()) {
                            err.message.orEmpty()
                        } else {
                            com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value)
                        }
                        _labourProfileSaveError.value = friendly
                        postMessage(friendly, true)
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val friendly = com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(e, language.value)
                _labourProfileSaveError.value = friendly
                postMessage(friendly, true)
            } finally {
                _isSavingProfile.value = false
            }
        }
    }

    fun updateOwnSkillLevel(skillLevel: SkillLevel) {
        if (_isSavingProfile.value || skillLevel == SkillLevel.UNSPECIFIED) return
        viewModelScope.launch {
            _isSavingProfile.value = true
            repo.updateOwnSkillLevel(skillLevel)
                .onSuccess { postMessage(com.example.ui.i18n.stringsFor(language.value).profileUpdatedSuccess) }
                .onFailure { err ->
                    postMessage(com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value), true)
                }
            _isSavingProfile.value = false
        }
    }

    fun sendContactRequest(labour: LabourProfile, siteName: String, message: String) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            repo.requestContact(account, labour, siteName, message)
                .onSuccess { postMessage(com.example.ui.i18n.stringsFor(language.value).contactRequestSentSuccess) }
                .onFailure { postMessage(com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(it, language.value), true) }
            _isBusy.value = false
        }
    }

    fun updateContactRequest(request: ContactRequest, status: RequestStatus) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.updateContactRequestStatus(request, status)
                .onSuccess {
                    val s = com.example.ui.i18n.stringsFor(language.value)
                    val label = when (status) {
                        RequestStatus.APPROVED -> s.contactApprovedSuccess
                        RequestStatus.REJECTED -> s.contactRejectedSuccess
                        RequestStatus.REVOKED -> s.contactRevokedSuccess
                        RequestStatus.PENDING -> s.pending
                    }
                    postMessage(label)
                }
                .onFailure { postMessage(com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(it, language.value), true) }
            _isBusy.value = false
        }
    }

    fun sendHireOffer(
        labour: LabourProfile,
        jobTitle: String,
        generalPlace: String,
        fullAddress: String,
        offeredWage: Int,
        startDate: String,
        notes: String
    ) {
        if (labour.isManagedProfile) {
            val managedMatch = _availableManagedProfiles.value.firstOrNull { it.id == labour.id }
                ?: _managedProfiles.value.firstOrNull { it.id == labour.id }
                ?: ManagedLabourProfile(
                    id = labour.id,
                    name = labour.fullName,
                    occupation = labour.occupation,
                    occupations = labour.effectiveOccupations,
                    skillLevel = labour.skillLevel,
                    createdBy = labour.managedCreatorUid,
                    creatorName = labour.managedCreatorName,
                    dailyWage = labour.expectedDailyWage,
                    location = labour.fullAddress.ifBlank { labour.village },
                    isBusy = labour.isBusy
                )
            sendManagedHireRequest(
                profile = managedMatch,
                message = notes.ifBlank { jobTitle },
                offeredDailyWage = offeredWage,
                startDate = startDate
            )
            return
        }

        if (labour.id in _inFlightHireWorkerIds.value) return
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        val safeTitle = jobTitle.trim().ifBlank { "${labour.occupation} Work" }
        val idempotencyKey = com.example.util.ResilientActionExecutor.hireIdempotencyKey(
            contractorUid = currentUserId,
            workerId = labour.id,
            startDate = startDate,
            jobTitle = safeTitle
        )
        val deterministicHireId = com.example.util.ResilientActionExecutor.deterministicDocId("hire", idempotencyKey)
        val optimistic = HireRequest(
            id = deterministicHireId,
            contractorId = currentUserId,
            contractorName = account.displayName.ifBlank { defaultDisplayName },
            companyName = account.companyName,
            senderRole = account.effectiveRole.name,
            jobTitle = safeTitle,
            siteName = generalPlace.trim(),
            generalPlace = generalPlace.trim(),
            labourId = labour.id,
            labourOwnerUid = labour.userId,
            labourName = labour.fullName,
            offeredDailyWage = offeredWage.coerceAtLeast(100),
            startDate = startDate.trim(),
            notes = notes.trim(),
            status = HireStatus.PENDING.name,
            participantUids = listOf(currentUserId, labour.userId).distinct(),
            idempotencyKey = idempotencyKey,
            isOptimistic = true
        )

        viewModelScope.launch {
            _inFlightHireWorkerIds.value = _inFlightHireWorkerIds.value + labour.id
            _optimisticHireRequests.value = listOf(optimistic) + _optimisticHireRequests.value.filterNot { it.id == deterministicHireId }

            repo.sendHireRequest(
                sender = account,
                labour = labour,
                jobTitle = safeTitle,
                generalPlace = generalPlace,
                fullAddress = fullAddress,
                offeredWage = offeredWage,
                startDate = startDate,
                notes = notes,
                idempotencyKey = idempotencyKey
            ).onSuccess {
                postMessage(com.example.ui.i18n.stringsFor(language.value).hireRequestSentSuccess)
            }.onFailure { err ->
                if (com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                    val payload = org.json.JSONObject().apply {
                        put("labourId", labour.id)
                        put("labourOwnerUid", labour.userId)
                        put("labourName", labour.fullName)
                        put("occupation", labour.occupation)
                        put("jobTitle", safeTitle)
                        put("generalPlace", generalPlace)
                        put("fullAddress", fullAddress)
                        put("offeredWage", offeredWage)
                        put("startDate", startDate)
                        put("notes", notes)
                    }.toString()
                    offlineQueue.enqueue(
                        com.example.util.QueuedOfflineAction(
                            idempotencyKey = idempotencyKey,
                            type = com.example.util.QueuedActionType.SEND_HIRE_REQUEST,
                            payloadJson = payload
                        )
                    )
                    postMessage(
                        com.example.ui.i18n.LocalizedErrorMapper.messageFor(
                            com.example.util.AppErrorCode.NETWORK_OFFLINE,
                            language.value
                        ),
                        isError = false
                    )
                } else {
                    _optimisticHireRequests.value = _optimisticHireRequests.value.filterNot { it.id == deterministicHireId }
                    postMessage(com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value), true)
                }
            }
            _inFlightHireWorkerIds.value = _inFlightHireWorkerIds.value - labour.id
        }
    }

    fun respondHireOffer(hireId: String, status: HireStatus) {
        if (hireId in _inFlightHireResponseIds.value) return
        val normalized = if (status.isRejected) HireStatus.REJECTED else status
        viewModelScope.launch {
            _inFlightHireResponseIds.value = _inFlightHireResponseIds.value + hireId
            repo.respondHireRequest(hireId, normalized)
                .onSuccess {
                    val s = com.example.ui.i18n.stringsFor(language.value)
                    if (normalized == HireStatus.ACCEPTED) {
                        repo.fetchOfferAddress(hireId).onSuccess { addr ->
                            if (addr != null) {
                                _acceptedOfferAddresses.value = _acceptedOfferAddresses.value + (hireId to addr)
                            }
                        }
                        postMessage(s.hireAcceptedSuccess)
                    } else {
                        postMessage(s.hireRejectedSuccess)
                    }
                }
                .onFailure { err ->
                    if (com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                        val payload = org.json.JSONObject().apply {
                            put("hireId", hireId)
                            put("status", normalized.name)
                        }.toString()
                        offlineQueue.enqueue(
                            com.example.util.QueuedOfflineAction(
                                idempotencyKey = "resp_hire:$hireId:${normalized.name}",
                                type = com.example.util.QueuedActionType.RESPOND_HIRE_REQUEST,
                                payloadJson = payload
                            )
                        )
                        postMessage(
                            com.example.ui.i18n.LocalizedErrorMapper.messageFor(
                                com.example.util.AppErrorCode.NETWORK_OFFLINE,
                                language.value
                            ),
                            isError = false
                        )
                    } else {
                        postMessage(com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value), true)
                    }
                }
            _inFlightHireResponseIds.value = _inFlightHireResponseIds.value - hireId
        }
    }

    fun markHireCompleted(hireId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.markHireCompleted(hireId)
                .onSuccess { postMessage(com.example.ui.i18n.stringsFor(language.value).jobCompletedSuccess) }
                .onFailure { postMessage(com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(it, language.value), true) }
            _isBusy.value = false
        }
    }

    fun submitWorkerRating(hire: HireRequest, stars: Int, comment: String, onDone: () -> Unit = {}) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        val labour = allDirectoryWorkers.value.firstOrNull { it.id == hire.labourId }
        viewModelScope.launch {
            _isBusy.value = true
            repo.submitWorkerRating(account, hire, labour, stars, comment)
                .onSuccess {
                    postMessage("Rated ${hire.labourName} $stars ★ — thank you!")
                    onDone()
                }
                .onFailure { postMessage(it.localizedMessage ?: "Could not submit rating", true) }
            _isBusy.value = false
        }
    }

    fun openHireChat(hire: HireRequest) {
        if (hire.id.isBlank()) return
        if (_activeHireChatId.value == hire.id && activeHireChatJob?.isActive == true) return
        activeHireChatJob?.cancel()
        _activeHireChatId.value = hire.id
        _hireChatError.value = null
        _hireChatLoading.value = true
        _remoteHireMessages.value = emptyList()

        // Mark pending hire offer as SEEN when labourer opens the thread.
        if (hire.labourOwnerUid == currentUserId && hire.statusEnum == HireStatus.PENDING && hire.deliveryStatus != "SEEN") {
            viewModelScope.launch {
                repo.markHireRequestDeliveryState(hire.id, "SEEN")
            }
        }

        activeHireChatJob = viewModelScope.launch {
            repo.observeHireMessages(hire.id)
                .catch { e ->
                    if (e is CancellationException) throw e
                    _hireChatLoading.value = false
                    _hireChatError.value = com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(e, language.value)
                }
                .collect { messages ->
                    _hireChatLoading.value = false
                    _hireChatError.value = null
                    _remoteHireMessages.value = messages

                    // Remove any optimistic copies now confirmed on the server.
                    val confirmedKeys = messages.map { it.clientMessageId.ifBlank { it.id } }.toSet()
                    val existingOpt = _optimisticHireMessages.value[hire.id].orEmpty()
                    if (existingOpt.isNotEmpty()) {
                        val remaining = existingOpt.filterNot { it.clientMessageId in confirmedKeys }
                        _optimisticHireMessages.value = _optimisticHireMessages.value + (hire.id to remaining)
                    }

                    // Automatically transition incoming SENT/DELIVERED messages to SEEN while thread is open.
                    val unreadIncoming = messages.filter { msg ->
                        msg.recipientUid == currentUserId &&
                            (msg.statusEnum == HireMessageStatus.SENT || msg.statusEnum == HireMessageStatus.DELIVERED)
                    }
                    if (unreadIncoming.isNotEmpty()) {
                        val sentIds = unreadIncoming.filter { it.statusEnum == HireMessageStatus.SENT }.map { it.id }
                        if (sentIds.isNotEmpty()) {
                            repo.markHireMessagesStatus(hire.id, sentIds, HireMessageStatus.DELIVERED)
                        }
                        repo.markHireMessagesStatus(hire.id, unreadIncoming.map { it.id }, HireMessageStatus.SEEN)
                    }
                }
        }
    }

    fun closeHireChat() {
        activeHireChatJob?.cancel()
        activeHireChatJob = null
        _activeHireChatId.value = null
        _hireChatLoading.value = false
        _hireChatError.value = null
        _remoteHireMessages.value = emptyList()
    }

    fun sendHireChatMessage(hire: HireRequest, rawText: String, existingClientMessageId: String? = null) {
        val cleanText = rawText.trim().take(1000)
        if (cleanText.isBlank()) return
        val account = (userAccountState.value as? UiState.Success)?.data
            ?: UserAccount(id = currentUserId, userId = currentUserId, displayName = defaultDisplayName)

        val recipientUid = when (currentUserId) {
            hire.contractorId -> hire.labourOwnerUid
            hire.labourOwnerUid -> hire.contractorId
            else -> hire.participantUids.firstOrNull { it.isNotBlank() && it != currentUserId }.orEmpty()
        }.trim()

        if (recipientUid.isBlank() || recipientUid == currentUserId) {
            _hireChatError.value = "Could not identify the recipient for this hire chat."
            return
        }

        val clientMessageId = existingClientMessageId?.takeIf { it.isNotBlank() }
            ?: "cmsg_${hire.id.take(12)}_${currentUserId.take(8)}_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}"
        val deterministicId = com.example.util.ResilientActionExecutor.deterministicDocId("msg", clientMessageId)

        val senderName = account.displayName.trim().ifBlank {
            when (account.effectiveRole) {
                UserRole.CONTRACTOR -> "Contractor"
                UserRole.LABOUR -> "Labourer"
                UserRole.GUEST -> "Guest"
            }
        }

        val optimisticMsg = HireMessage(
            id = deterministicId,
            hireId = hire.id,
            clientMessageId = clientMessageId,
            senderUid = currentUserId,
            senderName = senderName,
            senderRole = account.effectiveRole.name,
            recipientUid = recipientUid,
            text = cleanText,
            status = HireMessageStatus.SENDING.name,
            participantUids = listOf(currentUserId, recipientUid).distinct(),
            createdAt = AppTimestamp.now(),
            updatedAt = AppTimestamp.now(),
            isOptimistic = true,
            errorMessage = ""
        )
        upsertOptimisticHireMessage(hire.id, optimisticMsg)
        _hireChatError.value = null

        viewModelScope.launch {
            repo.sendHireMessage(
                hire = hire,
                sender = account,
                text = cleanText,
                clientMessageId = clientMessageId
            ).onSuccess {
                removeOptimisticHireMessage(hire.id, clientMessageId)
            }.onFailure { err ->
                if (com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                    // Queue offline so it automatically sends with the exact same ID when internet returns.
                    val payload = org.json.JSONObject().apply {
                        put("hireId", hire.id)
                        put("recipientUid", recipientUid)
                        put("text", cleanText)
                    }.toString()
                    offlineQueue.enqueue(
                        com.example.util.QueuedOfflineAction(
                            idempotencyKey = clientMessageId,
                            type = com.example.util.QueuedActionType.SEND_HIRE_MESSAGE,
                            payloadJson = payload
                        )
                    )
                    upsertOptimisticHireMessage(
                        hire.id,
                        optimisticMsg.copy(
                            status = HireMessageStatus.SENDING.name,
                            errorMessage = "Waiting for internet — will send automatically"
                        )
                    )
                } else {
                    val friendly = com.example.ui.i18n.LocalizedErrorMapper.fromThrowable(err, language.value)
                    upsertOptimisticHireMessage(
                        hire.id,
                        optimisticMsg.copy(
                            status = HireMessageStatus.FAILED.name,
                            errorMessage = friendly
                        )
                    )
                    _hireChatError.value = friendly
                }
            }
        }
    }

    fun retryFailedHireMessage(hire: HireRequest, failedMsg: HireMessage) {
        sendHireChatMessage(
            hire = hire,
            rawText = failedMsg.text,
            existingClientMessageId = failedMsg.clientMessageId.ifBlank { failedMsg.id }
        )
    }

    private fun upsertOptimisticHireMessage(hireId: String, msg: HireMessage) {
        val current = _optimisticHireMessages.value[hireId].orEmpty()
        val updated = current.filterNot { it.clientMessageId == msg.clientMessageId } + msg
        _optimisticHireMessages.value = _optimisticHireMessages.value + (hireId to updated)
    }

    private fun removeOptimisticHireMessage(hireId: String, clientMessageId: String) {
        val current = _optimisticHireMessages.value[hireId].orEmpty()
        if (current.isEmpty()) return
        val updated = current.filterNot { it.clientMessageId == clientMessageId }
        _optimisticHireMessages.value = _optimisticHireMessages.value + (hireId to updated)
    }

    fun replyToHireOffer(hireId: String, replyText: String) {
        val existingHire = hireRequests.value.firstOrNull { it.id == hireId }
        if (existingHire != null) {
            sendHireChatMessage(existingHire, replyText)
            postMessage("Message sent!")
            return
        }
        val account = (userAccountState.value as? UiState.Success)?.data
        val senderLabel = account?.displayName?.ifBlank {
            when (account.effectiveRole) {
                UserRole.CONTRACTOR -> "Contractor"
                UserRole.LABOUR -> "Labourer"
                UserRole.GUEST -> "Guest"
            }
        } ?: "User"
        viewModelScope.launch {
            _isBusy.value = true
            repo.replyToHireRequest(hireId, senderLabel, replyText)
                .onSuccess { postMessage("Reply sent!") }
                .onFailure { postMessage(it.localizedMessage ?: "Could not send reply", true) }
            _isBusy.value = false
        }
    }

    fun dismissNotification(collection: String, docId: String) {
        viewModelScope.launch {
            repo.dismissNotification(collection, docId)
                .onSuccess { postMessage("Notification removed") }
                .onFailure { postMessage(it.localizedMessage ?: "Could not remove notification", true) }
        }
    }

    fun clearAllNotifications() {
        val hireIds = hireRequests.value.filter { currentUserId !in it.dismissedByUids }.map { it.id }
        val contactIds = contactRequests.value.filter { currentUserId !in it.dismissedByUids }.map { it.id }
        val salaryIds = salaryRecords.value.filter { currentUserId !in it.dismissedByUids }.map { it.id }
        val solveIds = solveRequests.value.filter { currentUserId !in it.dismissedByUids }.map { it.id }
        val attLogIds = attendanceEditLogs.value.filter { currentUserId !in it.dismissedByUids }.map { it.id }
        if (hireIds.isEmpty() && contactIds.isEmpty() && salaryIds.isEmpty() && solveIds.isEmpty() && attLogIds.isEmpty()) {
            postMessage("No notifications to clear.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            repo.clearAllNotifications(hireIds, contactIds, salaryIds, solveIds, attLogIds)
                .onSuccess { postMessage("All notifications cleared.") }
                .onFailure { postMessage(it.localizedMessage ?: "Could not clear notifications", true) }
            _isBusy.value = false
        }
    }

    fun refreshNotifications() {
        viewModelScope.launch {
            _isBusy.value = true
            repo.refreshNotificationsFromServer()
                .onSuccess { postMessage("Notifications refreshed") }
                .onFailure { postMessage(it.localizedMessage ?: "Could not refresh notifications", true) }
            _isBusy.value = false
        }
    }

    fun acknowledgeHomePriorityCard(card: HomePriorityCard) {
        _acknowledgedHomeCardIds.value = _acknowledgedHomeCardIds.value + card.id
        if (!card.serverNotificationId.isNullOrBlank()) {
            viewModelScope.launch {
                val isFirestoreCard = firestoreHomeCriticalNotifications.value.any { it.id == card.serverNotificationId } ||
                    firestoreNotifications.value.any { it.id == card.serverNotificationId }
                if (isFirestoreCard && isFirebaseAuthenticated()) {
                    firebaseNotifRepo?.acknowledgeHomeCard(card.serverNotificationId)
                } else {
                    repo.resolveAppNotification(card.serverNotificationId)
                }
            }
        }
    }

    fun markRoutedNotificationRead(item: AppNotificationItem) {
        _localReadNotifIds.value = _localReadNotifIds.value + item.id
        viewModelScope.launch {
            when (item.sourceCollection) {
                FirebaseNotificationsRepository.FIRESTORE_NOTIF_SOURCE ->
                    if (isFirebaseAuthenticated()) firebaseNotifRepo?.markNotificationRead(currentUserId, item.id)
                "app_notifications" -> repo.markAppNotificationRead(item.id)
            }
        }
    }

    fun markAllRoutedNotificationsRead() {
        val currentItems = routedNotifications.value
        val allIds = currentItems.map { it.id }.toSet()
        val fsIds = currentItems
            .filter { it.sourceCollection == FirebaseNotificationsRepository.FIRESTORE_NOTIF_SOURCE && !it.isRead }
            .map { it.id }
        _localReadNotifIds.value = _localReadNotifIds.value + allIds
        viewModelScope.launch {
            if (fsIds.isNotEmpty() && isFirebaseAuthenticated()) {
                firebaseNotifRepo?.markAllRead(currentUserId, fsIds)
            }
            repo.markAllAppNotificationsRead()
            postMessage("All notifications marked as read.")
        }
    }

    fun deleteRoutedNotification(item: AppNotificationItem) {
        _localDeletedNotifIds.value = _localDeletedNotifIds.value + item.id
        viewModelScope.launch {
            when (item.sourceCollection) {
                FirebaseNotificationsRepository.FIRESTORE_NOTIF_SOURCE ->
                    if (isFirebaseAuthenticated()) firebaseNotifRepo?.deleteNotification(currentUserId, item.id)
                "app_notifications" -> repo.deleteAppNotification(item.id)
                "hire_requests" -> repo.dismissNotification("hire_requests", item.id.removePrefix("hire_"))
                "contact_requests" -> repo.dismissNotification("contact_requests", item.id.removePrefix("contact_"))
                "salary" -> repo.dismissNotification("salary_records", item.id.removePrefix("sal_"))
                "solve_requests" -> repo.dismissNotification("solve_requests", item.id.removePrefix("solve_"))
                "attendance_logs" -> repo.dismissNotification("attendance_logs", item.id.removePrefix("att_"))
            }
            postMessage("Notification deleted.")
        }
    }

    fun clearAllRoutedNotifications() {
        val allIds = routedNotifications.value.map { it.id }.toSet()
        _localDeletedNotifIds.value = _localDeletedNotifIds.value + allIds
        viewModelScope.launch {
            _isBusy.value = true
            if (isFirebaseAuthenticated()) {
                firebaseNotifRepo?.clearAllNotifications(currentUserId)
            }
            repo.clearAllAppNotifications()
            clearAllNotifications()
            _isBusy.value = false
        }
    }

    fun saveNotificationPreferences(prefs: NotificationPreferences) {
        _localPreferencesOverride.value = prefs
        viewModelScope.launch {
            val fsResult = if (isFirebaseAuthenticated() && firebaseProfileRepo != null) {
                firebaseProfileRepo.updateNotificationSettings(
                    uid = currentUserId,
                    payments = prefs.paymentsEnabled,
                    role = prefs.roleEnabled,
                    offers = prefs.offersEnabled,
                    system = prefs.systemEnabled
                )
            } else {
                null
            }
            val legacyResult = repo.saveNotificationPreferences(prefs)
            if (fsResult?.isSuccess == true || legacyResult.isSuccess) {
                postMessage("Notification settings saved.")
            } else {
                postMessage("Saved notification settings on this device.")
            }
        }
    }

    fun reportUser(reportedUserId: String, reportedName: String, reason: String, details: String) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.reportUser(reportedUserId, reportedName, reason, details)
                .onSuccess { postMessage("Report submitted. Our safety team will review it.") }
                .onFailure { postMessage(it.localizedMessage ?: "Could not submit report", true) }
            _isBusy.value = false
        }
    }

    fun reportFakeProfile(worker: LabourProfile, details: String = "") {
        reportUser(
            reportedUserId = worker.userId.ifBlank { worker.id },
            reportedName = worker.fullName,
            reason = "Fake profile",
            details = details
        )
    }

    fun blockUser(blockedUserId: String, blockedName: String, onBlocked: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.blockUser(blockedUserId, blockedName)
                .onSuccess {
                    postMessage("$blockedName has been blocked and hidden from your feed.")
                    onBlocked()
                }
                .onFailure { postMessage(it.localizedMessage ?: "Could not block user", true) }
            _isBusy.value = false
        }
    }

    fun deleteAccount(credentialManager: CredentialManager? = null, onComplete: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val firebaseDeleteRes = if (isFirebaseAuthenticated() && credentialManager != null) {
                FirebaseAuthManager.deleteAccount(credentialManager)
            } else {
                null
            }
            val legacyDeleteRes = repo.deleteCurrentAccount()
            val succeeded = (firebaseDeleteRes?.isSuccess == true) || legacyDeleteRes.isSuccess
            if (succeeded) {
                _findLabourFilters.value = FindLabourFilterState()
                _acceptedOfferAddresses.value = emptyMap()
                _localLanguageOverride.value = null
                postMessage("Your account and all associated data have been permanently deleted.")
                onComplete()
            } else {
                val err = firebaseDeleteRes?.exceptionOrNull() ?: legacyDeleteRes.exceptionOrNull()
                postMessage(AppLogger.toFriendlyUserMessage(err ?: Exception("Unable to delete account"), "Could not delete account"), true)
            }
            _isBusy.value = false
        }
    }

    private fun findAcceptedHireIdForWorker(labourId: String): String? {
        return hireRequests.value.firstOrNull { hr ->
            hr.contractorId == currentUserId &&
                hr.labourId == labourId &&
                (hr.statusEnum == HireStatus.ACCEPTED || hr.statusEnum == HireStatus.COMPLETED)
        }?.id
    }

    fun dismissAttendanceUndo() {
        _lastAttendanceUndo.value = null
    }

    private fun applyOptimisticSheetUpdate(
        existing: MonthlyAttendance?,
        labour: LabourProfile,
        account: UserAccount,
        acceptedHireId: String,
        yearMonth: String,
        safeDayKey: String,
        status: AttendanceStatus?,
        overtimeHours: Double
    ): Pair<String, MonthlyAttendance> {
        val sheetKey = com.example.util.AttendanceSheetEngine.sheetKey(currentUserId, labour.id, yearMonth)
        val baseSheet = existing ?: MonthlyAttendance(
            id = BharatConstants.canonicalAttendanceDocId(currentUserId, labour.id, yearMonth),
            hireId = acceptedHireId,
            labourId = labour.id,
            labourOwnerUid = labour.userId,
            labourName = labour.fullName,
            contractorId = currentUserId,
            contractorName = account.displayName.ifBlank { "Contractor" },
            siteName = account.companyName.ifBlank { "Main Site" },
            yearMonth = yearMonth,
            dailyWage = labour.expectedDailyWage.coerceAtLeast(100),
            overtimeRate = 100,
            participantUids = listOf(currentUserId, labour.userId).filter { it.isNotBlank() }.distinct()
        )
        val updated = com.example.util.AttendanceSheetEngine.applyDayMutation(
            sheet = baseSheet,
            dayKey = safeDayKey,
            newStatus = status,
            newOvertimeHours = overtimeHours
        )
        _optimisticAttendanceOverrides.value = _optimisticAttendanceOverrides.value + (sheetKey to updated)
        attendanceLocalCache?.upsertSheet(currentUserId, updated)
        _persistedAttendanceCache.value = com.example.util.AttendanceSheetEngine.deduplicateSheets(
            listOf(updated) + _persistedAttendanceCache.value
        )
        return sheetKey to updated
    }

    fun markAttendance(
        labour: LabourProfile,
        yearMonth: String,
        dayKey: String,
        status: AttendanceStatus,
        overtimeHours: Double
    ) {
        updateWorkerDayAttendance(
            labour = labour,
            yearMonth = yearMonth,
            dayKey = dayKey,
            status = status,
            overtimeHours = overtimeHours,
            recordUndo = true
        )
    }

    fun clearAttendanceDay(
        labour: LabourProfile,
        yearMonth: String,
        dayKey: String
    ) {
        updateWorkerDayAttendance(
            labour = labour,
            yearMonth = yearMonth,
            dayKey = dayKey,
            status = null,
            overtimeHours = 0.0,
            recordUndo = true
        )
    }

    private fun updateWorkerDayAttendance(
        labour: LabourProfile,
        yearMonth: String,
        dayKey: String,
        status: AttendanceStatus?,
        overtimeHours: Double,
        recordUndo: Boolean
    ) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        val acceptedHireId = findAcceptedHireIdForWorker(labour.id)
        if (acceptedHireId.isNullOrBlank()) {
            postMessage("You can edit attendance only for labourers who accepted your work offer.", true)
            return
        }
        val safeDayKey = com.example.util.AttendanceSheetEngine.validateDayKey(yearMonth, dayKey)
        if (safeDayKey == null) {
            postMessage("Invalid date selected ($yearMonth-$dayKey).", true)
            return
        }
        val existing = attendanceSheets.value.firstOrNull {
            it.labourId == labour.id && it.contractorId == currentUserId && it.yearMonth == yearMonth
        }
        val prevStatusRaw = existing?.dayStatuses?.get(safeDayKey)
        val prevStatus = prevStatusRaw?.let { AttendanceStatus.safeValueOf(it) }
        val prevOvertime = existing?.dayOvertime?.get(safeDayKey) ?: 0.0

        val displayDate = BharatConstants.formatDisplayDate(yearMonth, safeDayKey)
        if (recordUndo) {
            val actionDesc = if (status == null) {
                "Cleared ${labour.fullName} ($displayDate)"
            } else {
                "${labour.fullName}: ${status.displayLabel} ($displayDate)"
            }
            _lastAttendanceUndo.value = AttendanceUndoAction(
                summaryLabel = actionDesc,
                items = listOf(
                    AttendanceUndoItem(
                        labour = labour,
                        acceptedHireId = acceptedHireId,
                        yearMonth = yearMonth,
                        dayKey = safeDayKey,
                        previousStatus = prevStatus,
                        previousOvertime = prevOvertime
                    )
                )
            )
        }

        val (sheetKey, _) = applyOptimisticSheetUpdate(
            existing = existing,
            labour = labour,
            account = account,
            acceptedHireId = acceptedHireId,
            yearMonth = yearMonth,
            safeDayKey = safeDayKey,
            status = status,
            overtimeHours = overtimeHours
        )

        viewModelScope.launch {
            repo.restoreOrClearDayAttendance(
                existingSheet = existing,
                labour = labour,
                contractor = account,
                acceptedHireId = acceptedHireId,
                yearMonth = yearMonth,
                dayKey = safeDayKey,
                status = status,
                overtimeHours = overtimeHours
            ).onSuccess { savedSheet ->
                attendanceLocalCache?.upsertSheet(currentUserId, savedSheet)
                _persistedAttendanceCache.value = com.example.util.AttendanceSheetEngine.deduplicateSheets(
                    listOf(savedSheet) + _persistedAttendanceCache.value
                )
                _optimisticAttendanceOverrides.value = _optimisticAttendanceOverrides.value - sheetKey
                val label = if (status == null) {
                    "Cleared attendance for ${labour.fullName} ($displayDate)."
                } else {
                    "Saved ${status.displayLabel} for ${labour.fullName} ($displayDate)."
                }
                postMessage(label)
            }.onFailure { err ->
                // Keep local cache if offline; revert optimistic override on permanent permission/validation error
                if (!com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                    _optimisticAttendanceOverrides.value = _optimisticAttendanceOverrides.value - sheetKey
                    if (existing != null) {
                        attendanceLocalCache?.upsertSheet(currentUserId, existing)
                    }
                    postMessage(err.localizedMessage ?: "Failed to save attendance", true)
                } else {
                    postMessage("Saved on device — will sync automatically when online.")
                }
            }
        }
    }

    fun markAllWorkersPresent(workers: List<LabourProfile>, yearMonth: String, dayKey: String) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        if (workers.isEmpty()) {
            postMessage("No hired workers available to mark present.", true)
            return
        }
        val safeDayKey = com.example.util.AttendanceSheetEngine.validateDayKey(yearMonth, dayKey)
        if (safeDayKey == null) {
            postMessage("Invalid date selected ($yearMonth-$dayKey).", true)
            return
        }
        val displayDate = BharatConstants.formatDisplayDate(yearMonth, safeDayKey)
        viewModelScope.launch {
            _isBusy.value = true
            var succeeded = 0
            var failed = 0
            val undoItems = mutableListOf<AttendanceUndoItem>()

            workers.forEach { w ->
                val acceptedHireId = findAcceptedHireIdForWorker(w.id)
                if (acceptedHireId.isNullOrBlank()) {
                    failed++
                } else {
                    val existing = attendanceSheets.value.firstOrNull {
                        it.labourId == w.id && it.contractorId == currentUserId && it.yearMonth == yearMonth
                    }
                    val prevStatus = existing?.dayStatuses?.get(safeDayKey)?.let { AttendanceStatus.safeValueOf(it) }
                    val curOt = existing?.dayOvertime?.get(safeDayKey) ?: 0.0
                    undoItems.add(
                        AttendanceUndoItem(
                            labour = w,
                            acceptedHireId = acceptedHireId,
                            yearMonth = yearMonth,
                            dayKey = safeDayKey,
                            previousStatus = prevStatus,
                            previousOvertime = curOt
                        )
                    )
                    val (sheetKey, _) = applyOptimisticSheetUpdate(
                        existing = existing,
                        labour = w,
                        account = account,
                        acceptedHireId = acceptedHireId,
                        yearMonth = yearMonth,
                        safeDayKey = safeDayKey,
                        status = AttendanceStatus.PRESENT,
                        overtimeHours = curOt
                    )
                    val res = repo.restoreOrClearDayAttendance(
                        existingSheet = existing,
                        labour = w,
                        contractor = account,
                        acceptedHireId = acceptedHireId,
                        yearMonth = yearMonth,
                        dayKey = safeDayKey,
                        status = AttendanceStatus.PRESENT,
                        overtimeHours = curOt
                    )
                    res.onSuccess { savedSheet ->
                        succeeded++
                        attendanceLocalCache?.upsertSheet(currentUserId, savedSheet)
                        _persistedAttendanceCache.value = com.example.util.AttendanceSheetEngine.deduplicateSheets(
                            listOf(savedSheet) + _persistedAttendanceCache.value
                        )
                        _optimisticAttendanceOverrides.value = _optimisticAttendanceOverrides.value - sheetKey
                    }.onFailure { err ->
                        if (!com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                            _optimisticAttendanceOverrides.value = _optimisticAttendanceOverrides.value - sheetKey
                            failed++
                        } else {
                            succeeded++
                        }
                    }
                }
            }
            if (undoItems.isNotEmpty() && succeeded > 0) {
                _lastAttendanceUndo.value = AttendanceUndoAction(
                    summaryLabel = "Marked $succeeded worker(s) Present ($displayDate)",
                    items = undoItems
                )
            }
            if (failed == 0) {
                postMessage("Marked all $succeeded workers Present for $displayDate.")
            } else {
                postMessage("Marked $succeeded worker(s) Present; $failed could not be updated.", true)
            }
            _isBusy.value = false
        }
    }

    fun undoLastAttendanceChange() {
        val undoAction = _lastAttendanceUndo.value ?: return
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        _lastAttendanceUndo.value = null
        viewModelScope.launch {
            _isBusy.value = true
            var failed = 0
            undoAction.items.forEach { item ->
                val existing = attendanceSheets.value.firstOrNull {
                    it.labourId == item.labour.id && it.contractorId == currentUserId && it.yearMonth == item.yearMonth
                }
                val (sheetKey, _) = applyOptimisticSheetUpdate(
                    existing = existing,
                    labour = item.labour,
                    account = account,
                    acceptedHireId = item.acceptedHireId,
                    yearMonth = item.yearMonth,
                    safeDayKey = item.dayKey,
                    status = item.previousStatus,
                    overtimeHours = item.previousOvertime
                )
                repo.restoreOrClearDayAttendance(
                    existingSheet = existing,
                    labour = item.labour,
                    contractor = account,
                    acceptedHireId = item.acceptedHireId,
                    yearMonth = item.yearMonth,
                    dayKey = item.dayKey,
                    status = item.previousStatus,
                    overtimeHours = item.previousOvertime
                ).onSuccess { saved ->
                    attendanceLocalCache?.upsertSheet(currentUserId, saved)
                    _persistedAttendanceCache.value = com.example.util.AttendanceSheetEngine.deduplicateSheets(
                        listOf(saved) + _persistedAttendanceCache.value
                    )
                    _optimisticAttendanceOverrides.value = _optimisticAttendanceOverrides.value - sheetKey
                }.onFailure { err ->
                    if (!com.example.util.ResilientActionExecutor.isTransientNetworkError(err)) {
                        _optimisticAttendanceOverrides.value = _optimisticAttendanceOverrides.value - sheetKey
                        failed++
                    }
                }
            }
            if (failed == 0) {
                postMessage("Undid: ${undoAction.summaryLabel}")
            } else {
                postMessage("Undo partially failed for $failed worker(s).", true)
            }
            _isBusy.value = false
        }
    }

    /** Executes a user-confirmed Lucky voice/text attendance command (with Undo support). */
    fun executeLuckyAttendanceAction(action: LuckyPendingAttendanceAction): String {
        if (action.isMarkAll) {
            markAllWorkersPresent(action.workersForMarkAll, action.yearMonth, action.dayKey)
            return "Done! Marked all ${action.workersForMarkAll.size} workers Present for ${action.displayDate}. You can tap Undo in Attendance anytime."
        }
        val worker = action.worker ?: return "Could not find the selected worker."
        return if (action.isDeleteOrClear || action.newStatus == null) {
            clearAttendanceDay(worker, action.yearMonth, action.dayKey)
            "Done! Cleared attendance for ${worker.fullName} on ${action.displayDate}."
        } else {
            markAttendance(worker, action.yearMonth, action.dayKey, action.newStatus, action.overtimeHours)
            "Done! Marked ${worker.fullName} as ${action.newStatus.displayLabel} for ${action.displayDate}."
        }
    }

    /** Generates a JSON backup string of the signed-in user's attendance sheets & salary records. */
    fun buildBackupJson(): String {
        val account = (userAccountState.value as? UiState.Success)?.data
        return com.example.util.BackupRestoreManager.encodeBackup(
            account = account,
            attendanceSheets = attendanceSheets.value,
            salaryRecords = salaryRecords.value
        )
    }

    /** Restores attendance sheets & salary records from a validated LAC backup without duplicates. */
    fun restoreFromBackup(payload: com.example.util.LacBackupPayload, onComplete: (com.example.util.BackupRestoreSummary) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            var restoredSheets = 0
            var skippedSheets = 0
            var restoredSalaries = 0
            payload.attendanceSheets.forEach { sheet ->
                val res = repo.restoreAttendanceSheetFromBackup(sheet)
                res.onSuccess { saved ->
                    restoredSheets++
                    attendanceLocalCache?.upsertSheet(currentUserId, saved)
                    _persistedAttendanceCache.value = com.example.util.AttendanceSheetEngine.deduplicateSheets(
                        listOf(saved) + _persistedAttendanceCache.value
                    )
                }.onFailure {
                    skippedSheets++
                }
            }
            payload.salaryRecords.forEach { rec ->
                if (rec.contractorId == currentUserId || rec.labourOwnerUid == currentUserId) {
                    val res = repo.upsertSalaryRecord(rec)
                    if (res.isSuccess) restoredSalaries++
                }
            }
            val summary = com.example.util.BackupRestoreSummary(
                restoredSheets = restoredSheets,
                restoredSalaries = restoredSalaries,
                skippedSheets = skippedSheets
            )
            if (restoredSheets == 0 && restoredSalaries == 0) {
                postMessage(
                    "No records from this backup belonged to the signed-in account.",
                    isError = true
                )
            } else {
                postMessage(
                    "Backup restored: $restoredSheets attendance sheet(s) and $restoredSalaries salary record(s)."
                )
            }
            _isBusy.value = false
            onComplete(summary)
        }
    }

    fun generateOrSaveSalary(
        labour: LabourProfile,
        yearMonth: String,
        dailyWage: Int,
        daysPresent: Int,
        halfDays: Int,
        overtimeHours: Double,
        overtimeRate: Int,
        bonus: Int,
        advance: Int,
        deductions: Int
    ) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        val existing = salaryRecords.value.firstOrNull {
            it.labourId == labour.id && it.yearMonth == yearMonth
        }
        val net = BharatConstants.calculateNetPayable(
            dailyWage, daysPresent, halfDays, overtimeHours, overtimeRate, bonus, advance, deductions
        )
        val record = SalaryRecord(
            id = existing?.id ?: "",
            labourId = labour.id,
            labourOwnerUid = labour.userId,
            labourName = labour.fullName,
            contractorId = currentUserId,
            contractorName = account.displayName.ifBlank { "Contractor" },
            siteName = account.companyName.ifBlank { "Main Site" },
            yearMonth = yearMonth,
            dailyWage = dailyWage,
            daysPresent = daysPresent,
            halfDays = halfDays,
            overtimeHours = overtimeHours,
            overtimeRate = overtimeRate,
            bonus = bonus,
            advance = advance,
            deductions = deductions,
            netPayable = net
        )
        viewModelScope.launch {
            _isBusy.value = true
            repo.upsertSalaryRecord(record)
                .onSuccess { postMessage("Salary saved for ${labour.fullName}: ${BharatConstants.formatInr(net)}") }
                .onFailure { postMessage(it.localizedMessage ?: "Could not save salary", true) }
            _isBusy.value = false
        }
    }

    fun markSalaryPaid(salaryId: String, upiRef: String, paidDate: String) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.markSalaryPaid(salaryId, upiRef, paidDate)
                .onSuccess { postMessage("Payment recorded (Ref: $upiRef)") }
                .onFailure { postMessage(it.localizedMessage ?: "Could not mark paid", true) }
            _isBusy.value = false
        }
    }

    /**
     * Records a direct PhonePe / UPI wage payment reference (12-digit UTR or UPI txn ID)
     * on the worker's salary record so both Contractor and Labourer have a permanent receipt.
     * Note: Zero-trust Firestore rules keep `status` mutations strictly server-side.
     */
    fun recordDirectUpiWagePayment(
        labour: LabourProfile,
        yearMonth: String,
        dailyWage: Int,
        daysPresent: Int,
        halfDays: Int,
        overtimeHours: Double,
        overtimeRate: Int,
        bonus: Int,
        advance: Int,
        deductions: Int,
        upiRefRaw: String
    ) {
        val cleanRef = BharatConstants.normalizeUpiTransactionId(upiRefRaw)
        if (cleanRef.isBlank()) {
            postMessage("Enter a valid 10–35 character UTR or PhonePe transaction ID.", true)
            return
        }
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        val existing = salaryRecords.value.firstOrNull {
            it.labourId == labour.id && it.yearMonth == yearMonth
        }
        val salaryId = existing?.id?.takeIf { it.isNotBlank() }
            ?: BharatRepository.salaryRecordDocId(currentUserId, labour.id, yearMonth)
        val net = BharatConstants.calculateNetPayable(
            dailyWage, daysPresent, halfDays, overtimeHours, overtimeRate, bonus, advance, deductions
        )
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val record = SalaryRecord(
            id = salaryId,
            labourId = labour.id,
            labourOwnerUid = labour.userId,
            labourName = labour.fullName,
            contractorId = currentUserId,
            contractorName = account.displayName.ifBlank { "Contractor" },
            siteName = account.companyName.ifBlank { "Main Site" },
            yearMonth = yearMonth,
            dailyWage = dailyWage,
            daysPresent = daysPresent,
            halfDays = halfDays,
            overtimeHours = overtimeHours,
            overtimeRate = overtimeRate,
            bonus = bonus,
            advance = advance,
            deductions = deductions,
            netPayable = net,
            upiRef = cleanRef,
            paidDate = today
        )
        viewModelScope.launch {
            _isBusy.value = true
            val res = repo.upsertSalaryRecord(record)
            res.onSuccess {
                repo.markSalaryPaid(salaryId, cleanRef, today)
                postMessage("UPI receipt saved for ${labour.fullName} (Ref: $cleanRef)")
            }.onFailure { err ->
                postMessage(err.localizedMessage ?: "Could not save UPI receipt.", true)
            }
            _isBusy.value = false
        }
    }

    /** Warms up Razorpay Checkout early so opening the payment sheet feels instant. */
    fun preloadRazorpayCheckout() {
        wagePaymentRepo?.preloadCheckout()
    }

    /**
     * Initiates a real-world Contractor-to-Labourer wage payment via Razorpay Checkout.
     * - Skips redundant salary upsert when the saved record already matches, cutting startup latency.
     * - Reuses fresh (<10 min) PENDING orders server-side to avoid duplicate orders.
     * - Verifies payment immediately on Checkout success via `verifyWagePayment` (<1s PAID),
     *   while observing `payments/{orderId}` live for webhook/async fallback.
     */
    fun startRazorpayWagePayment(
        activity: Activity,
        labour: LabourProfile,
        yearMonth: String,
        dailyWage: Int,
        daysPresent: Int,
        halfDays: Int,
        overtimeHours: Double,
        overtimeRate: Int,
        bonus: Int,
        advance: Int,
        deductions: Int
    ) {
        if (_isStartingWagePayment.value) return
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        val paymentRepo = wagePaymentRepo
        if (paymentRepo == null) {
            val msg = "Payment service is unavailable right now."
            _wagePaymentMessage.value = msg
            postMessage(msg, true)
            return
        }
        val net = BharatConstants.calculateNetPayable(
            dailyWage, daysPresent, halfDays, overtimeHours, overtimeRate, bonus, advance, deductions
        )
        if (net !in 1..100_000) {
            val msg = "Enter a valid payable amount between ₹1 and ₹1,00,000."
            _wagePaymentMessage.value = msg
            postMessage(msg, true)
            return
        }
        if (labour.userId.isBlank()) {
            val msg = "This worker hasn't linked an LAC account yet. Ask them to sign in first, or save the record and pay directly."
            _wagePaymentMessage.value = msg
            postMessage(msg, true)
            return
        }
        if (!isFirebaseAuthenticated()) {
            val msg = "Please sign in again before making a wage payment."
            _wagePaymentMessage.value = msg
            postMessage(msg, true)
            return
        }
        if (!isDeviceOnline()) {
            val msg = "Payments need an active internet connection. Please connect and try again."
            _wagePaymentMessage.value = msg
            postMessage(msg, true)
            return
        }

        val existing = salaryRecords.value.firstOrNull {
            it.labourId == labour.id && it.yearMonth == yearMonth
        }
        if (existing?.status.equals(SalaryStatus.PAID.name, ignoreCase = true)) {
            val msg = "This salary is already paid for ${labour.fullName} ($yearMonth)."
            _wagePaymentMessage.value = msg
            postMessage(msg)
            return
        }
        val salaryId = existing?.id?.takeIf { it.isNotBlank() }
            ?: BharatRepository.salaryRecordDocId(currentUserId, labour.id, yearMonth)
        val recordMatchesExisting = existing != null &&
            existing.dailyWage == dailyWage &&
            existing.daysPresent == daysPresent &&
            existing.halfDays == halfDays &&
            kotlin.math.abs(existing.overtimeHours - overtimeHours) < 0.01 &&
            existing.overtimeRate == overtimeRate &&
            existing.bonus == bonus &&
            existing.advance == advance &&
            existing.deductions == deductions &&
            existing.netPayable == net &&
            existing.labourOwnerUid == labour.userId

        val record = SalaryRecord(
            id = salaryId,
            labourId = labour.id,
            labourOwnerUid = labour.userId,
            labourName = labour.fullName,
            contractorId = currentUserId,
            contractorName = account.displayName.ifBlank { "Contractor" },
            siteName = account.companyName.ifBlank { "Main Site" },
            yearMonth = yearMonth,
            dailyWage = dailyWage,
            daysPresent = daysPresent,
            halfDays = halfDays,
            overtimeHours = overtimeHours,
            overtimeRate = overtimeRate,
            bonus = bonus,
            advance = advance,
            deductions = deductions,
            netPayable = net
        )

        lastPayWorkerName = labour.fullName
        viewModelScope.launch {
            _isStartingWagePayment.value = true
            _wagePaymentMessage.value = null
            try {
                if (!recordMatchesExisting) {
                    _wagePaymentStep.value = "Saving salary record…"
                    repo.upsertSalaryRecord(record)
                        .onFailure { saveErr ->
                            val msg = saveErr.localizedMessage ?: "Could not save salary before payment."
                            _wagePaymentMessage.value = msg
                            postMessage(msg, true)
                            return@launch
                        }
                }

                _wagePaymentStep.value = "Creating secure order…"
                val orderResult = paymentRepo.createWageOrder(
                    amountInr = net,
                    labourId = labour.id,
                    labourOwnerUid = labour.userId,
                    salaryRecordId = salaryId,
                    purpose = "WAGE_PAYMENT"
                )
                val order = orderResult.getOrElse { err ->
                    val msg = friendlyWagePaymentError(err)
                    _wagePaymentMessage.value = msg
                    postMessage(msg, true)
                    return@launch
                }

                lastOrderIdForVerify = order.orderId
                _activeWagePayment.value = WagePaymentRecord(
                    orderId = order.orderId,
                    status = "PENDING",
                    amountInr = net.toDouble(),
                    purpose = "WAGE_PAYMENT",
                    salaryRecordId = salaryId
                )
                observeWageOrderLive(paymentRepo, order.orderId, labour.fullName)

                _wagePaymentStep.value = "Opening Razorpay…"
                paymentRepo.launchRazorpayCheckout(
                    activity = activity,
                    order = order,
                    description = "Wages for ${labour.fullName} ($yearMonth)",
                    userEmail = account.email,
                    userPhone = account.mobileNumber
                ).onFailure { launchErr ->
                    val msg = friendlyWagePaymentError(launchErr)
                    _wagePaymentMessage.value = msg
                    postMessage(msg, true)
                }
            } finally {
                _wagePaymentStep.value = null
                _isStartingWagePayment.value = false
            }
        }
    }

    private fun observeWageOrderLive(
        paymentRepo: WagePaymentRepository,
        orderId: String,
        workerName: String
    ) {
        wageOrderObserverJob?.cancel()
        wageOrderObserverJob = viewModelScope.launch {
            var announcedFinalStatus: String? = null
            paymentRepo.observePaymentOrder(orderId).collect { record ->
                if (record == null) return@collect
                // Never let a stale PENDING snapshot overwrite an already verified PAID/REFUNDED state
                val current = _activeWagePayment.value
                val isSameOrder = current?.orderId == record.orderId
                val currentIsFinal = current?.status?.uppercase(Locale.US) in setOf("PAID", "REFUNDED")
                val incomingIsPending = record.status.equals("PENDING", ignoreCase = true)
                if (isSameOrder && currentIsFinal && incomingIsPending) return@collect

                _activeWagePayment.value = record
                when (record.status.uppercase(Locale.US)) {
                    "PAID" -> {
                        if (announcedFinalStatus != "PAID") {
                            announcedFinalStatus = "PAID"
                            _wagePaymentMessage.value = null
                            postMessage("Payment confirmed for $workerName: ${BharatConstants.formatInr(record.amountInr.toInt())}")
                        }
                    }
                    "FAILED" -> {
                        if (announcedFinalStatus != "FAILED") {
                            announcedFinalStatus = "FAILED"
                            val reason = record.failureReason.ifBlank { "Payment could not be completed." }
                            postMessage("Payment failed: $reason", true)
                        }
                    }
                    "REFUNDED" -> {
                        if (announcedFinalStatus != "REFUNDED") {
                            announcedFinalStatus = "REFUNDED"
                            postMessage("Payment refunded for $workerName.")
                        }
                    }
                }
            }
        }
    }

    /**
     * Handles callbacks from the Razorpay Checkout SDK.
     * - On success: immediately runs server-side signature verification (`verifyWagePayment`)
     *   for sub-second confirmed PAID status, while the Firestore listener handles webhook fallback.
     * - On error/cancel: shows a calm, accurate message without overwriting a confirmed PAID state.
     */
    fun onRazorpaySdkResult(
        success: Boolean,
        orderId: String? = null,
        paymentIdOrCode: String? = null,
        signature: String? = null,
        detailMessage: String? = null
    ) {
        val currentStatus = _activeWagePayment.value?.status?.uppercase(Locale.US)
        if (success) {
            if (currentStatus == "PAID") return
            val resolvedOrderId = orderId?.takeIf { it.isNotBlank() }
                ?: _activeWagePayment.value?.orderId?.takeIf { it.isNotBlank() }
                ?: lastOrderIdForVerify.orEmpty()
            val resolvedPaymentId = paymentIdOrCode.orEmpty().trim()
            val resolvedSignature = signature.orEmpty().trim()

            _wagePaymentMessage.value = "Verifying payment with server…"
            val paymentRepo = wagePaymentRepo
            if (paymentRepo != null && resolvedOrderId.isNotBlank() && resolvedPaymentId.isNotBlank() && resolvedSignature.isNotBlank()) {
                viewModelScope.launch {
                    _isRefreshingWagePayment.value = true
                    try {
                        paymentRepo.verifyWagePayment(
                            orderId = resolvedOrderId,
                            razorpayPaymentId = resolvedPaymentId,
                            razorpaySignature = resolvedSignature
                        ).onSuccess { verified ->
                            _activeWagePayment.value = verified
                            when (verified.status.uppercase(Locale.US)) {
                                "PAID" -> {
                                    _wagePaymentMessage.value = null
                                    postMessage("Payment confirmed for $lastPayWorkerName: ${BharatConstants.formatInr(verified.amountInr.toInt())}")
                                }
                                "FAILED" -> {
                                    val reason = verified.failureReason.ifBlank { "Payment could not be completed." }
                                    _wagePaymentMessage.value = reason
                                    postMessage("Payment failed: $reason", true)
                                }
                                else -> {
                                    _wagePaymentMessage.value = "Payment submitted — waiting for bank confirmation…"
                                }
                            }
                        }.onFailure { err ->
                            // Non-fatal: webhook + live Firestore listener will finalize automatically
                            val msg = "Payment submitted — confirming automatically in the background."
                            _wagePaymentMessage.value = msg
                            postMessage(msg)
                            AppLogger.logException("BharatViewModel", "verifyWagePayment fallback", err)
                        }
                    } finally {
                        _isRefreshingWagePayment.value = false
                    }
                }
            } else {
                val msg = "Payment submitted — waiting for server confirmation…"
                _wagePaymentMessage.value = msg
                postMessage(msg)
            }
        } else {
            if (currentStatus == "PAID") return
            val raw = detailMessage.orEmpty()
            val cancelled = paymentIdOrCode == "0" ||
                raw.contains("cancel", ignoreCase = true) ||
                raw.contains("PAYMENT_CANCELLED", ignoreCase = true)
            val msg = if (cancelled) {
                "Payment cancelled. No amount was deducted — you can retry anytime."
            } else {
                "Checkout did not complete. Tap Check Status if money was deducted, or retry."
            }
            _wagePaymentMessage.value = msg
            postMessage(msg, isError = !cancelled)
        }
    }

    /** Manually queries Razorpay via Cloud Function for the active PENDING payment order. */
    fun refreshActiveWagePaymentStatus() {
        val orderId = _activeWagePayment.value?.orderId?.takeIf { it.isNotBlank() }
            ?: lastOrderIdForVerify?.takeIf { it.isNotBlank() }
            ?: return
        val paymentRepo = wagePaymentRepo ?: return
        if (_isRefreshingWagePayment.value) return

        viewModelScope.launch {
            _isRefreshingWagePayment.value = true
            try {
                paymentRepo.refreshWagePaymentStatus(orderId)
                    .onSuccess { updated ->
                        _activeWagePayment.value = updated
                        when (updated.status.uppercase(Locale.US)) {
                            "PAID" -> {
                                _wagePaymentMessage.value = null
                                postMessage("Payment confirmed: ${BharatConstants.formatInr(updated.amountInr.toInt())}")
                            }
                            "FAILED" -> {
                                val reason = updated.failureReason.ifBlank { "Payment failed." }
                                _wagePaymentMessage.value = reason
                                postMessage("Payment failed: $reason", true)
                            }
                            "REFUNDED" -> {
                                _wagePaymentMessage.value = "Payment refunded."
                                postMessage("Payment refunded.")
                            }
                            else -> {
                                val msg = "Still waiting for bank confirmation. Please check again in a moment."
                                _wagePaymentMessage.value = msg
                                postMessage(msg)
                            }
                        }
                    }
                    .onFailure { err ->
                        val msg = friendlyWagePaymentError(err)
                        _wagePaymentMessage.value = msg
                        postMessage(msg, true)
                    }
            } finally {
                _isRefreshingWagePayment.value = false
            }
        }
    }

    fun clearWagePaymentStatus() {
        wageOrderObserverJob?.cancel()
        wageOrderObserverJob = null
        lastOrderIdForVerify = null
        _activeWagePayment.value = null
        _wagePaymentMessage.value = null
        _wagePaymentStep.value = null
        _isRefreshingWagePayment.value = false
    }

    private fun friendlyWagePaymentError(err: Throwable): String {
        val msg = err.message.orEmpty()
        return when {
            msg.contains("NO_INTERNET_FOR_PAYMENT", ignoreCase = true) ->
                "Payments need an active internet connection. Please connect and try again."
            msg.contains("PAYMENT_SERVICE_NOT_DEPLOYED", ignoreCase = true) ||
                msg.equals("NOT_FOUND", ignoreCase = true) ->
                "Razorpay server is not deployed yet. Use Pay via PhonePe / UPI above (₹0 fee), or deploy Firebase Functions first."
            msg.contains("ALREADY_PAID", ignoreCase = true) ->
                "This salary has already been paid and confirmed."
            msg.contains("SELF_PAYMENT_NOT_ALLOWED", ignoreCase = true) ->
                "You cannot pay your own account."
            msg.contains("GATEWAY_NOT_CONFIGURED", ignoreCase = true) ->
                "Online payment gateway is not configured yet on the server."
            msg.contains("GATEWAY_AUTH_FAILED", ignoreCase = true) ->
                "Payment gateway credentials were rejected. Check your Razorpay keys in Firebase."
            msg.contains("MISSING_RECIPIENT", ignoreCase = true) ->
                "This worker hasn't linked an LAC account yet. Save the record or pay directly."
            msg.contains("INVALID_SIGNATURE", ignoreCase = true) ->
                "Could not verify payment signature. Checking with server…"
            msg.contains("ORDER_NOT_FOUND", ignoreCase = true) ->
                "Payment order not found. Please start a fresh payment."
            msg.contains("VERIFY_UPSTREAM_FAILED", ignoreCase = true) ||
                msg.contains("STATUS_REFRESH_FAILED", ignoreCase = true) ->
                "Could not reach Razorpay right now. Please tap Check Status in a moment."
            msg.contains("UNAUTHENTICATED", ignoreCase = true) ->
                "Please sign in again before making a payment."
            msg.contains("ORDER_CREATE_FAILED", ignoreCase = true) ->
                "Could not start payment order. Please try again in a moment."
            msg.isNotBlank() && msg.length <= 140 && !msg.contains("Exception") -> msg
            else -> "Could not start online payment. Please try again."
        }
    }

    fun confirmOrDisputeSalary(salaryId: String, confirmation: LabourConfirmation, note: String = "") {
        viewModelScope.launch {
            _isBusy.value = true
            repo.updateLabourSalaryConfirmation(salaryId, confirmation, note)
                .onSuccess {
                    val msg = if (confirmation == LabourConfirmation.CONFIRMED) "Salary confirmed!" else "Dispute reported to contractor"
                    postMessage(msg)
                }
                .onFailure { postMessage(it.localizedMessage ?: "Failed to update confirmation", true) }
            _isBusy.value = false
        }
    }

    suspend fun askAiHelp(question: String, languageCode: String): Result<String> {
        return aiHelpRepo.getAiHelpAnswer(question, languageCode)
    }

    suspend fun askLucky(
        question: String,
        workersSummary: String,
        currentScreen: String = ""
    ): Result<LuckyAiResponse> {
        val roleName = (userAccountState.value as? UiState.Success)?.data?.effectiveRole?.name ?: "USER"
        val langCode = language.value.code
        if (firebaseNotifRepo != null && isFirebaseAuthenticated()) {
            viewModelScope.launch {
                firebaseNotifRepo.appendLuckyMessage(currentUserId, "user", question, langCode)
            }
        }
        val result = aiHelpRepo.askLucky(
            question = question,
            languageCode = langCode,
            userRole = roleName,
            availableWorkersSummary = workersSummary,
            isSignedIn = isFirebaseAuthenticated(),
            currentScreen = currentScreen
        )
        result.onSuccess { resp ->
            MitrAnalytics.logEvent("lucky_query_answered", mapOf("lang" to (resp.changeLanguage ?: langCode)))
            if (firebaseNotifRepo != null && isFirebaseAuthenticated()) {
                viewModelScope.launch {
                    firebaseNotifRepo.appendLuckyMessage(currentUserId, "assistant", resp.replyText, resp.changeLanguage ?: langCode)
                }
            }
        }
        return result
    }

    /**
     * Streams a fast, role-aware & screen-aware Lucky AI response via Firebase AI Logic
     * and persists both turns to the user's Firestore lucky_chat history.
     */
    suspend fun streamLucky(
        question: String,
        history: List<Pair<String, String>>,
        workersSummary: String,
        currentScreen: String = "",
        onDelta: suspend (String) -> Unit
    ): Result<LuckyAiResponse> {
        val roleName = (userAccountState.value as? UiState.Success)?.data?.effectiveRole?.name ?: "USER"
        val langCode = language.value.code
        if (firebaseNotifRepo != null && isFirebaseAuthenticated()) {
            viewModelScope.launch {
                firebaseNotifRepo.appendLuckyMessage(currentUserId, "user", question, langCode)
            }
        }
        val result = aiHelpRepo.streamLucky(
            question = question,
            languageCode = langCode,
            userRole = roleName,
            availableWorkersSummary = workersSummary,
            history = history,
            isSignedIn = isFirebaseAuthenticated(),
            currentScreen = currentScreen,
            onDelta = onDelta
        )
        result.onSuccess { resp ->
            MitrAnalytics.logEvent(
                "lucky_stream_answered",
                mapOf("lang" to (resp.changeLanguage ?: langCode), "provider" to resp.provider)
            )
            if (firebaseNotifRepo != null && isFirebaseAuthenticated()) {
                viewModelScope.launch {
                    firebaseNotifRepo.appendLuckyMessage(
                        currentUserId,
                        "assistant",
                        resp.replyText,
                        resp.changeLanguage ?: langCode
                    )
                }
            }
        }
        return result
    }

    fun sendConfirmedDraftOffer(draft: DraftOfferRequest) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        val workers = allDirectoryWorkers.value
        val targetWorker = workers.firstOrNull {
            draft.workerId.isNotBlank() && it.id == draft.workerId
        } ?: workers.firstOrNull {
            draft.workerName.isNotBlank() && it.fullName.contains(draft.workerName, ignoreCase = true)
        }
        if (targetWorker == null) {
            postMessage("Please name a registered labourer to send this work offer.", true)
            return
        }
        sendHireOffer(
            labour = targetWorker,
            jobTitle = draft.jobTitle.ifBlank { "${targetWorker.occupation} Work" },
            generalPlace = draft.generalPlace.ifBlank { account.city.ifBlank { targetWorker.district } },
            fullAddress = draft.fullAddress.ifBlank { account.address.ifBlank { draft.generalPlace } },
            offeredWage = draft.offeredPay.coerceAtLeast(100),
            startDate = draft.workDate.ifBlank { BharatConstants.todayIsoDate() },
            notes = draft.notes
        )
    }

    fun labourCheckInToday(siteName: String) {
        val labour = myOwnLabourProfile.value ?: run {
            postMessage("Complete your labourer profile first to check in.", true)
            return
        }
        val todayMonth = BharatConstants.currentYearMonth()
        val todayDayKey = BharatConstants.currentDayKey()
        val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
        val currentSheet = attendanceSheets.value.firstOrNull {
            it.yearMonth == todayMonth && it.labourId == labour.id && it.hireId.isBlank()
        }
        viewModelScope.launch {
            _isBusy.value = true
            repo.labourCheckIn(currentSheet, labour, todayMonth, todayDayKey, timeFormat, siteName)
                .onSuccess { saved ->
                    attendanceLocalCache?.upsertSheet(currentUserId, saved)
                    _persistedAttendanceCache.value = com.example.util.AttendanceSheetEngine.deduplicateSheets(
                        listOf(saved) + _persistedAttendanceCache.value
                    )
                    postMessage("Checked in for ${BharatConstants.formatDisplayDate(todayMonth, todayDayKey)} at $timeFormat!")
                }
                .onFailure { postMessage(it.localizedMessage ?: "Check-in failed", true) }
            _isBusy.value = false
        }
    }

    fun labourCheckOutToday() {
        val labour = myOwnLabourProfile.value ?: run {
            postMessage("Complete your labourer profile first to check out.", true)
            return
        }
        val todayMonth = BharatConstants.currentYearMonth()
        val todayDayKey = BharatConstants.currentDayKey()
        val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
        val currentSheet = attendanceSheets.value.firstOrNull {
            it.yearMonth == todayMonth && it.labourId == labour.id && it.hireId.isBlank()
        }
        viewModelScope.launch {
            _isBusy.value = true
            repo.labourCheckOut(currentSheet, labour, todayMonth, todayDayKey, timeFormat)
                .onSuccess { saved ->
                    attendanceLocalCache?.upsertSheet(currentUserId, saved)
                    _persistedAttendanceCache.value = com.example.util.AttendanceSheetEngine.deduplicateSheets(
                        listOf(saved) + _persistedAttendanceCache.value
                    )
                    postMessage("Checked out for ${BharatConstants.formatDisplayDate(todayMonth, todayDayKey)} at $timeFormat!")
                }
                .onFailure { postMessage(it.localizedMessage ?: "Check-out failed", true) }
            _isBusy.value = false
        }
    }

    val workPosts: StateFlow<List<WorkPost>> = repo.observeWorkPosts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val joinRequests: StateFlow<List<JobJoinRequest>> = repo.observeJoinRequests()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val transactions: StateFlow<List<PlatformTransaction>> = repo.observeTransactions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun submitKyc(idType: String, idNumber: String, selfieUri: String, dateOfBirth: String, onComplete: () -> Unit = {}) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            repo.submitKycVerification(account, idType, idNumber, selfieUri, dateOfBirth)
                .onSuccess {
                    postMessage("KYC verification completed!")
                    onComplete()
                }
                .onFailure { postMessage(it.localizedMessage ?: "KYC submission failed", true) }
            _isBusy.value = false
        }
    }

    fun createWorkPost(post: WorkPost, onComplete: () -> Unit = {}) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            repo.createWorkPost(account, post)
                .onSuccess {
                    postMessage("Work post created successfully!")
                    onComplete()
                }
                .onFailure { postMessage(it.localizedMessage ?: "Failed to create work post", true) }
            _isBusy.value = false
        }
    }

    fun updateWorkPost(post: WorkPost, onComplete: () -> Unit = {}) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            repo.updateWorkPost(account, post)
                .onSuccess {
                    postMessage("Work post updated successfully!")
                    onComplete()
                }
                .onFailure { postMessage(it.localizedMessage ?: "Failed to update work post", true) }
            _isBusy.value = false
        }
    }

    fun deleteWorkPost(postId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.deleteWorkPost(postId)
                .onSuccess { postMessage("Work post deleted.") }
                .onFailure { postMessage(it.localizedMessage ?: "Failed to delete post", true) }
            _isBusy.value = false
        }
    }

    fun requestToJoinJob(post: WorkPost) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            repo.requestToJoinJob(account, post)
                .onSuccess { postMessage("Request to join sent to Contractor!") }
                .onFailure { postMessage(it.localizedMessage ?: "Failed to send request", true) }
            _isBusy.value = false
        }
    }

    fun respondJoinRequest(requestId: String, accept: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.respondJoinRequest(requestId, accept)
                .onSuccess { postMessage(if (accept) "Request accepted! Phone number shared." else "Request rejected.") }
                .onFailure { postMessage(it.localizedMessage ?: "Failed to respond", true) }
            _isBusy.value = false
        }
    }

    fun withdrawJoinRequest(requestId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.withdrawJoinRequest(requestId)
                .onSuccess { postMessage("Request withdrawn.") }
                .onFailure { postMessage(it.localizedMessage ?: "Failed to withdraw", true) }
            _isBusy.value = false
        }
    }

    fun recordTransaction(tx: PlatformTransaction) {
        viewModelScope.launch {
            repo.createTransaction(tx)
        }
    }

    // =========================================================================
    // GUEST "POST YOUR PROBLEM" / LABOUR "PROBLEMS" FEED & SOLVE REQUESTS
    // =========================================================================

    fun observePostMedia(postId: String): Flow<List<PostMedia>> =
        repo.observePostMediaForPost(postId)
            .catch { e ->
                if (unwrapFirestoreError(e) == null && e is CancellationException) throw e
                emit(emptyList())
            }

    suspend fun fetchPostMediaOnce(postId: String): Result<List<PostMedia>> =
        repo.fetchPostMediaOnce(postId)

    suspend fun fetchProblemPrivateContact(postId: String): Result<ProblemPrivateContact?> =
        repo.fetchProblemPrivateContact(postId)

    fun createProblemPost(
        title: String,
        description: String,
        category: String,
        location: String,
        preferredDate: String,
        guestPhone: String,
        guestFullAddress: String,
        urgency: ProblemUrgency,
        preparedMedia: List<PostMedia>,
        onSuccess: () -> Unit = {}
    ) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isUploadingProblem.value = true
            _mediaUploadProgress.value = 0.1f
            try {
                repo.createProblemPost(
                    account = account,
                    title = title,
                    description = description,
                    category = category,
                    location = location,
                    preferredDate = preferredDate,
                    guestPhone = guestPhone,
                    guestFullAddress = guestFullAddress,
                    urgency = urgency,
                    preparedMedia = preparedMedia,
                    onProgress = { p -> _mediaUploadProgress.value = p }
                ).onSuccess {
                    postMessage("Problem posted! Labourers and contractors can now offer to help.")
                    onSuccess()
                }.onFailure {
                    postMessage(it.localizedMessage ?: "Could not post problem", true)
                }
            } finally {
                _isUploadingProblem.value = false
                _mediaUploadProgress.value = 0f
            }
        }
    }

    fun updateProblemPost(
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
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _isUploadingProblem.value = true
            _mediaUploadProgress.value = 0.1f
            try {
                repo.updateProblemPost(
                    existingPost = existingPost,
                    title = title,
                    description = description,
                    category = category,
                    location = location,
                    preferredDate = preferredDate,
                    guestPhone = guestPhone,
                    guestFullAddress = guestFullAddress,
                    urgency = urgency,
                    retainedMedia = retainedMedia,
                    newPreparedMedia = newPreparedMedia,
                    removedMediaIds = removedMediaIds,
                    onProgress = { p -> _mediaUploadProgress.value = p }
                ).onSuccess {
                    postMessage("Problem post updated!")
                    onSuccess()
                }.onFailure {
                    postMessage(it.localizedMessage ?: "Could not update post", true)
                }
            } finally {
                _isUploadingProblem.value = false
                _mediaUploadProgress.value = 0f
            }
        }
    }

    fun deleteProblemPost(post: ProblemPost, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.deleteProblemPost(post)
                .onSuccess {
                    val note = if (GuestProblemPolicy.shouldNotifyHelperOnDelete(post)) {
                        "Problem deleted and accepted helper notified."
                    } else {
                        "Problem post deleted."
                    }
                    postMessage(note)
                    onDeleted()
                }
                .onFailure { postMessage(it.localizedMessage ?: "Could not delete post", true) }
            _isBusy.value = false
        }
    }

    fun sendSolveRequest(
        post: ProblemPost,
        message: String,
        estimatedPrice: String,
        estimatedTime: String,
        onSent: () -> Unit = {}
    ) {
        val account = (userAccountState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            repo.sendSolveRequest(
                account = account,
                labourProfile = myOwnLabourProfile.value,
                post = post,
                message = message,
                estimatedPrice = estimatedPrice,
                estimatedTime = estimatedTime
            ).onSuccess {
                postMessage("Offer to help sent! The guest will see your offer and can accept to share their contact.")
                onSent()
            }.onFailure {
                postMessage(it.localizedMessage ?: "Could not send offer", true)
            }
            _isBusy.value = false
        }
    }

    fun acceptSolveRequest(request: SolveRequest) {
        val post = problemPosts.value.firstOrNull { it.id == request.postId }
        if (post == null) {
            postMessage("Problem post not found.", true)
            return
        }
        val otherPending = solveRequests.value.filter {
            it.postId == post.id && it.id != request.id && it.statusEnum == SolveRequestStatus.PENDING
        }
        viewModelScope.launch {
            _isBusy.value = true
            repo.acceptSolveRequest(post, request, otherPending)
                .onSuccess {
                    postMessage("Accepted ${request.labourName}! Your phone & full address are now shared with them.")
                }
                .onFailure { postMessage(it.localizedMessage ?: "Could not accept helper", true) }
            _isBusy.value = false
        }
    }

    fun declineSolveRequest(request: SolveRequest) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.declineSolveRequest(request)
                .onSuccess { postMessage("Offer declined.") }
                .onFailure { postMessage(it.localizedMessage ?: "Could not decline offer", true) }
            _isBusy.value = false
        }
    }

    fun markProblemWorkDone(post: ProblemPost) {
        val account = (userAccountState.value as? UiState.Success)?.data
        val helperName = myOwnLabourProfile.value?.fullName?.ifBlank { account?.displayName.orEmpty() }
            ?: account?.displayName.orEmpty()
        viewModelScope.launch {
            _isBusy.value = true
            repo.markProblemWorkDone(post, helperDisplayName = helperName)
                .onSuccess { postMessage("Work done sent! Waiting for the guest to confirm and mark Solved.") }
                .onFailure { postMessage(it.localizedMessage ?: "Could not update work status", true) }
            _isBusy.value = false
        }
    }

    fun markProblemSolved(post: ProblemPost) {
        viewModelScope.launch {
            _isBusy.value = true
            repo.markProblemSolved(post)
                .onSuccess {
                    postMessage("Problem marked Solved! Removed from all lists and scheduled for permanent deletion after 7 days.")
                }
                .onFailure { postMessage(it.localizedMessage ?: "Could not mark Solved", true) }
            _isBusy.value = false
        }
    }

    internal var connectivityCheckOverride: (() -> Boolean)? = null

    private fun isDeviceOnline(): Boolean {
        connectivityCheckOverride?.let { return it() }
        val ctx = appContext ?: return true
        return com.example.util.NetworkMonitor.isNetworkAvailable(ctx)
    }

    override fun onCleared() {
        wageOrderObserverJob?.cancel()
        super.onCleared()
    }
}
