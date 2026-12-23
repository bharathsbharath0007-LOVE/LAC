package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.example.data.*
import com.example.ui.components.*
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.util.IntentAndPdfUtils
import com.example.util.WorkerPhotoCompressor
import com.example.util.decodePhotoDataUri
import kotlinx.coroutines.launch

/**
 * Form screen for Contractors to create or edit a contractor-added labour profile:
 * - Camera or Gallery (zero-permission Photo Picker) with on-device 512px JPEG < 150 KB + 96px thumbnail
 * - Name, Age (18+), Multi-select searchable Occupations, Required Skill Level (Unskilled/Skilled)
 * - Daily wage, location, 10-digit Mobile, UPI ID
 * - Outside-job toggle ("Available for other contractors")
 * - Direct contact sharing toggle ("Show contact info directly") gated by explicit labourer consent dialog
 * - Mandatory worker permission checkbox
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManagedLabourFormScreen(
    editingProfile: ManagedLabourProfile? = null,
    existingContact: ManagedLabourPrivateContact? = null,
    isBusy: Boolean,
    onBack: () -> Unit,
    onSave: (
        name: String,
        age: Int,
        occupation: String,
        occupations: List<String>,
        skillLevel: String,
        mobile: String,
        upiId: String,
        thumbnailDataUrl: String,
        fullPhotoDataUrl: String,
        permissionConfirmed: Boolean,
        availableForOtherContractors: Boolean,
        contactPublicConsent: Boolean,
        dailyWage: Int,
        location: String
    ) -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = LocalStrings.current
    val currentLang = LocalAppLanguage.current
    val isEditing = editingProfile != null

    var name by rememberSaveable(editingProfile?.id) { mutableStateOf(editingProfile?.name.orEmpty()) }
    var ageText by rememberSaveable(editingProfile?.id) { mutableStateOf(editingProfile?.age?.toString().orEmpty()) }
    val initialOccupations = remember(editingProfile?.id, editingProfile?.occupations, editingProfile?.occupation) {
        editingProfile?.effectiveOccupations?.takeIf { it.isNotEmpty() } ?: listOf("Mason")
    }
    var selectedOccupationsRaw by rememberSaveable(editingProfile?.id) {
        mutableStateOf(initialOccupations.joinToString("||"))
    }
    val selectedOccupations = remember(selectedOccupationsRaw) {
        selectedOccupationsRaw.split("||").map { it.trim() }.filter { it.isNotEmpty() }
    }
    var skillLevelCode by rememberSaveable(editingProfile?.id) {
        mutableStateOf(editingProfile?.skillLevelEnum?.storageValue.orEmpty())
    }
    val selectedSkillLevel = remember(skillLevelCode) { SkillLevel.fromStorage(skillLevelCode) }

    var dailyWageText by rememberSaveable(editingProfile?.id) {
        mutableStateOf(if ((editingProfile?.dailyWage ?: 0) > 0) editingProfile!!.dailyWage.toString() else "")
    }
    var location by rememberSaveable(editingProfile?.id) { mutableStateOf(editingProfile?.location.orEmpty()) }

    var mobile by rememberSaveable(editingProfile?.id, existingContact?.mobile) {
        mutableStateOf(existingContact?.mobile.orEmpty().filter { it.isDigit() }.takeLast(10))
    }
    var upiId by rememberSaveable(editingProfile?.id, existingContact?.upiId) {
        mutableStateOf(existingContact?.upiId.orEmpty())
    }
    var permissionConfirmed by rememberSaveable(editingProfile?.id) {
        mutableStateOf(editingProfile?.permissionConfirmed ?: false)
    }
    var availableForOtherContractors by rememberSaveable(editingProfile?.id) {
        mutableStateOf(editingProfile?.availableForOtherContractors ?: true)
    }
    var contactPublicConsent by rememberSaveable(editingProfile?.id) {
        mutableStateOf(editingProfile?.contactPublicConsent ?: false)
    }
    var showContactConsentDialog by remember { mutableStateOf(false) }

    var thumbnailDataUrl by rememberSaveable(editingProfile?.id) {
        mutableStateOf(editingProfile?.thumbnail.orEmpty())
    }
    var fullPhotoDataUrl by remember { mutableStateOf("") }
    var photoSizeLabel by remember { mutableStateOf<String?>(null) }
    var isCompressingPhoto by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var attemptedSubmit by remember { mutableStateOf(false) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var lastSaveTapMs by remember { mutableLongStateOf(0L) }

    val processSelectedUri: (Uri) -> Unit = { uri ->
        scope.launch {
            isCompressingPhoto = true
            validationError = null
            val compressed = WorkerPhotoCompressor.compressFromUri(context, uri)
            if (compressed != null) {
                thumbnailDataUrl = compressed.thumbnailDataUrl
                fullPhotoDataUrl = compressed.fullPhotoDataUrl
                photoSizeLabel = "${compressed.fullPhotoBytes / 1024} KB"
            } else {
                validationError = s.cameraPermissionBody
            }
            isCompressingPhoto = false
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) processSelectedUri(uri)
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            processSelectedUri(uri)
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val uri = WorkerPhotoCompressor.createTempCameraPhotoUri(context)
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        } else {
            validationError = s.cameraPermissionBody
        }
    }

    if (showContactConsentDialog) {
        AlertDialog(
            onDismissRequest = { showContactConsentDialog = false },
            title = { Text(s.labourerConsentTitle, fontWeight = FontWeight.Bold) },
            text = { Text(s.labourerConsentBody, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Button(
                    onClick = {
                        contactPublicConsent = true
                        showContactConsentDialog = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_labourer_contact_consent")
                ) {
                    Text(s.labourerConsentConfirm, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showContactConsentDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(s.cancel)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("managed_labour_form_root"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("managed_form_back_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s.close)
            }
            Text(
                text = if (isEditing) "${s.edit} • ${s.managedWorkersTitle}" else s.addWorkerButton,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        // Photo Picker + Camera Card
        OutlinedCard(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val previewBytes = remember(thumbnailDataUrl) { decodePhotoDataUri(thumbnailDataUrl) }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(88.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    if (isCompressingPhoto) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    } else if (previewBytes != null) {
                        AsyncImage(
                            model = previewBytes,
                            contentDescription = "Worker photo preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = "No worker photo selected",
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!photoSizeLabel.isNullOrBlank()) {
                    Text(
                        text = photoSizeLabel!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val hasPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.CAMERA
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) {
                                val uri = WorkerPhotoCompressor.createTempCameraPhotoUri(context)
                                pendingCameraUri = uri
                                takePictureLauncher.launch(uri)
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        enabled = !isBusy && !isCompressingPhoto,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("managed_photo_camera_button")
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Camera")
                    }
                    OutlinedButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !isBusy && !isCompressingPhoto,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("managed_photo_gallery_button")
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Gallery")
                    }
                }
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(100); validationError = null },
            label = { Text("${s.fullNameLabel} *") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("managed_name_input")
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = ageText,
                onValueChange = { ageText = it.filter { ch -> ch.isDigit() }.take(2); validationError = null },
                label = { Text("${s.ageLabel} (18+) *") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .testTag("managed_age_input")
            )
            OutlinedTextField(
                value = dailyWageText,
                onValueChange = { dailyWageText = it.filter { ch -> ch.isDigit() }.take(5); validationError = null },
                label = { Text("${s.dailyWage} (₹)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .testTag("managed_wage_input")
            )
        }

        OutlinedTextField(
            value = location,
            onValueChange = { location = it.take(100); validationError = null },
            label = { Text(s.locationLabel) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("managed_location_input")
        )

        SearchableOccupationPicker(
            selectedOccupations = selectedOccupations,
            onSelectionChange = { updated ->
                selectedOccupationsRaw = updated.joinToString("||")
                validationError = null
            }
        )

        SkillLevelSelector(
            selected = selectedSkillLevel,
            onSelect = { level ->
                skillLevelCode = level.storageValue
                validationError = null
            },
            showError = attemptedSubmit && selectedSkillLevel == SkillLevel.UNSPECIFIED
        )

        OutlinedTextField(
            value = mobile,
            onValueChange = { mobile = it.filter { ch -> ch.isDigit() }.take(10); validationError = null },
            label = { Text("${s.mobileNumberLabel} *") },
            enabled = !isEditing || existingContact != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            supportingText = { Text(s.contactHiddenNote) },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("managed_mobile_input")
        )

        OutlinedTextField(
            value = upiId,
            onValueChange = { upiId = it.trim().take(100); validationError = null },
            label = { Text(s.upiIdOptionalLabel) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("managed_upi_input")
        )

        // Outside-Job Listing Toggle ("Available for other contractors")
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = s.availableForOtherContractorsLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = s.availableForOtherContractorsDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = availableForOtherContractors,
                    onCheckedChange = { availableForOtherContractors = it },
                    modifier = Modifier.testTag("managed_available_outside_switch")
                )
            }
        }

        // Direct Contact Sharing Toggle (Gated by explicit labourer consent dialog!)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = s.showContactInfoLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = s.showContactInfoDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = contactPublicConsent,
                    onCheckedChange = { wantEnable ->
                        if (wantEnable) {
                            showContactConsentDialog = true
                        } else {
                            contactPublicConsent = false
                        }
                    },
                    modifier = Modifier.testTag("managed_contact_consent_switch")
                )
            }
        }

        // Mandatory Worker Permission Checkbox
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Checkbox(
                    checked = permissionConfirmed,
                    onCheckedChange = { permissionConfirmed = it; validationError = null },
                    modifier = Modifier.testTag("managed_permission_checkbox")
                )
                Text(
                    text = s.workerPermissionLabel,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (!validationError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("managed_form_error_banner")
            ) {
                Text(
                    text = validationError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Button(
            onClick = {
                val now = System.currentTimeMillis()
                if (isBusy || isCompressingPhoto || now - lastSaveTapMs < 900L) return@Button
                attemptedSubmit = true
                lastSaveTapMs = now
                val canonicalOccs = selectedOccupations.map { OccupationCatalog.canonicalize(it) }.distinct()
                val primaryOcc = canonicalOccs.firstOrNull().orEmpty()
                if (selectedSkillLevel == SkillLevel.UNSPECIFIED) {
                    validationError = s.skillLevelRequiredHint
                    return@Button
                }
                val err = ManagedLabourValidation.validate(
                    name = name,
                    ageText = ageText,
                    occupation = primaryOcc,
                    mobile = mobile,
                    upiId = upiId,
                    permissionConfirmed = permissionConfirmed
                )
                if (err != null) {
                    validationError = err
                    return@Button
                }
                onSave(
                    name.trim(),
                    ageText.trim().toInt(),
                    primaryOcc,
                    canonicalOccs,
                    selectedSkillLevel.storageValue,
                    mobile,
                    upiId.trim(),
                    thumbnailDataUrl,
                    fullPhotoDataUrl,
                    permissionConfirmed,
                    availableForOtherContractors,
                    contactPublicConsent,
                    dailyWageText.toIntOrNull()?.coerceIn(0, 50_000) ?: 0,
                    location.trim()
                )
            },
            enabled = !isBusy && !isCompressingPhoto,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("managed_save_button")
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(Modifier.width(8.dp))
                Text(s.saving, fontWeight = FontWeight.Bold)
            } else {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(s.save, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Paginated Browse Contractor-Added Labourers Screen:
 * - Multi-language search across all occupations, skill level filter (All / Unskilled / Skilled)
 * - "Added by contractor" badge, SkillLevelBadge, Busy/Available status
 * - Creator toggles: availableForOtherContractors, contactPublicConsent (consent dialog), Mark Free Again
 * - Incoming Hire Requests with ONLY Accept & Reject buttons
 * - Unlocked contact shows Phone + Call + WhatsApp buttons
 * - Zero "Retry" error prompts
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManagedLabourBrowseScreen(
    currentUserId: String,
    profiles: List<ManagedLabourProfile>,
    hireRequests: List<ManagedHireRequest>,
    revealedContacts: Map<String, ManagedLabourPrivateContact>,
    isLoading: Boolean,
    hasMore: Boolean,
    errorMessage: String?,
    isBusy: Boolean,
    inFlightHireWorkerIds: Set<String> = emptySet(),
    inFlightHireResponseIds: Set<String> = emptySet(),
    onAddWorkerClick: () -> Unit,
    onEditWorkerClick: (ManagedLabourProfile) -> Unit,
    onDeleteWorker: (ManagedLabourProfile) -> Unit,
    onUpdateAvailabilityAndConsent: (
        profileId: String,
        availableForOtherContractors: Boolean,
        contactPublicConsent: Boolean,
        clearBusyStatus: Boolean
    ) -> Unit = { _, _, _, _ -> },
    onSendHireRequest: (ManagedLabourProfile, String) -> Unit,
    onRespondHireRequest: (ManagedHireRequest, Boolean) -> Unit,
    onRevealContact: (profileId: String) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val currentLang = LocalAppLanguage.current

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedSkillFilter by rememberSaveable { mutableStateOf("") } // "" | UNSKILLED | SKILLED
    var selectedAgeRange by rememberSaveable { mutableStateOf("All") }
    var hiringProfile by remember { mutableStateOf<ManagedLabourProfile?>(null) }
    var hireMessage by remember { mutableStateOf("") }
    var deletingProfile by remember { mutableStateOf<ManagedLabourProfile?>(null) }
    var consentTargetProfile by remember { mutableStateOf<ManagedLabourProfile?>(null) }

    val incomingPending = remember(hireRequests, currentUserId) {
        hireRequests.filter { it.creatorUid == currentUserId && it.statusEnum == HireStatus.PENDING }
    }
    val myOutgoingByProfile = remember(hireRequests, currentUserId) {
        hireRequests.filter { it.requesterUid == currentUserId }.associateBy { it.profileId }
    }

    val filteredProfiles = remember(profiles, searchQuery, selectedSkillFilter, selectedAgeRange, currentLang) {
        val q = searchQuery.trim()
        val skillEnum = if (selectedSkillFilter.isBlank()) null else SkillLevel.fromStorage(selectedSkillFilter)
        profiles.filter { p ->
            val matchesQuery = q.isBlank() ||
                p.name.contains(q, ignoreCase = true) ||
                p.location.contains(q, ignoreCase = true) ||
                OccupationCatalog.matchesWorkerOccupations(
                    primaryOccupation = p.occupation,
                    occupationsList = p.effectiveOccupations,
                    query = q,
                    lang = currentLang
                )
            val matchesSkill = skillEnum == null || p.skillLevelEnum == skillEnum
            val matchesAge = when (selectedAgeRange) {
                "18-30" -> p.age in 18..30
                "31-45" -> p.age in 31..45
                "46+" -> p.age >= 46
                else -> true
            }
            matchesQuery && matchesSkill && matchesAge
        }
    }

    if (consentTargetProfile != null) {
        val target = consentTargetProfile!!
        AlertDialog(
            onDismissRequest = { consentTargetProfile = null },
            title = { Text(s.labourerConsentTitle, fontWeight = FontWeight.Bold) },
            text = { Text(s.labourerConsentBody, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateAvailabilityAndConsent(
                            target.id,
                            target.availableForOtherContractors,
                            true,
                            false
                        )
                        consentTargetProfile = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("browse_confirm_contact_consent")
                ) {
                    Text(s.labourerConsentConfirm, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { consentTargetProfile = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(s.cancel)
                }
            }
        )
    }

    if (hiringProfile != null) {
        val target = hiringProfile!!
        AlertDialog(
            onDismissRequest = { hiringProfile = null },
            title = { Text(s.sendHireRequestTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${target.name} (${OccupationCatalog.localizedLabel(target.occupation, currentLang)})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = s.contactHiddenNote,
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = hireMessage,
                        onValueChange = { hireMessage = it.take(300) },
                        label = { Text(s.notesOptionalLabel) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSendHireRequest(target, hireMessage)
                        hireMessage = ""
                        hiringProfile = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("managed_confirm_send_hire")
                ) {
                    Text(s.sendOfferButton, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { hiringProfile = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(s.cancel)
                }
            }
        )
    }

    if (deletingProfile != null) {
        val target = deletingProfile!!
        AlertDialog(
            onDismissRequest = { deletingProfile = null },
            title = { Text(s.deleteConfirmTitle) },
            text = { Text("${target.name} — ${s.deleteConfirmBody}") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteWorker(target)
                        deletingProfile = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(s.delete)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deletingProfile = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(s.cancel)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("managed_labour_browse_root")
    ) {
        // Header action + Search bar + Skill filter
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = s.managedWorkersTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = onAddWorkerClick,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("add_managed_worker_button")
                ) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.addWorkerButton)
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(s.searchWorkersHint) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("managed_search_input")
            )

            // Skill Level + Age filter row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedSkillFilter.isBlank(),
                    onClick = { selectedSkillFilter = "" },
                    label = { Text(s.allSkills) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("managed_filter_skill_all")
                )
                FilterChip(
                    selected = selectedSkillFilter == SkillLevel.UNSKILLED.storageValue,
                    onClick = {
                        selectedSkillFilter = if (selectedSkillFilter == SkillLevel.UNSKILLED.storageValue) "" else SkillLevel.UNSKILLED.storageValue
                    },
                    label = { Text(s.unskilled) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("managed_filter_skill_unskilled")
                )
                FilterChip(
                    selected = selectedSkillFilter == SkillLevel.SKILLED.storageValue,
                    onClick = {
                        selectedSkillFilter = if (selectedSkillFilter == SkillLevel.SKILLED.storageValue) "" else SkillLevel.SKILLED.storageValue
                    },
                    label = { Text(s.skilled) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("managed_filter_skill_skilled")
                )
                listOf("18-30", "31-45", "46+").forEach { key ->
                    FilterChip(
                        selected = selectedAgeRange == key,
                        onClick = { selectedAgeRange = if (selectedAgeRange == key) "All" else key },
                        label = { Text("$key yrs") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                onClick = onRefresh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Incoming Hire Requests for the creator — strictly ONLY Accept and Reject
            if (incomingPending.isNotEmpty()) {
                item {
                    ElevatedCard(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("incoming_managed_hire_requests_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "${s.incomingHireRequests} (${incomingPending.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            incomingPending.forEach { req ->
                                val reqInFlight = req.id in inFlightHireResponseIds
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "${req.requesterName} → ${req.profileName}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (req.message.isNotBlank()) {
                                            Text(
                                                text = req.message,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = { onRespondHireRequest(req, true) },
                                                enabled = !isBusy && !reqInFlight,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("accept_managed_hire_${req.id}")
                                            ) {
                                                if (reqInFlight) {
                                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                                } else {
                                                    Text(s.accept, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = { onRespondHireRequest(req, false) },
                                                enabled = !isBusy && !reqInFlight,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("reject_managed_hire_${req.id}")
                                            ) {
                                                Text(s.reject, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isLoading && profiles.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (filteredProfiles.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Groups, contentDescription = null, modifier = Modifier.size(36.dp))
                            Text(
                                text = s.noWorkersFoundTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = s.noWorkersFoundBody,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(filteredProfiles, key = { it.id }) { profile ->
                    val isCreator = profile.createdBy == currentUserId
                    val outgoingReq = myOutgoingByProfile[profile.id]
                    val contact = revealedContacts[profile.id]
                    val thumbBytes = remember(profile.thumbnail) { decodePhotoDataUri(profile.thumbnail) }
                    val isInFlightHire = profile.id in inFlightHireWorkerIds

                    OutlinedCard(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("managed_worker_card_${profile.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    if (thumbBytes != null) {
                                        AsyncImage(
                                            model = thumbBytes,
                                            contentDescription = "${profile.name} photo",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(Icons.Default.Person, contentDescription = null)
                                    }
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = profile.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${OccupationCatalog.localizedLabel(profile.occupation, currentLang)} • ${profile.age} yrs",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        SkillLevelBadge(skillLevel = profile.skillLevelEnum)
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.secondaryContainer
                                        ) {
                                            Text(
                                                text = s.addedByContractorBadge,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (profile.isBusy) {
                                                MaterialTheme.colorScheme.errorContainer
                                            } else {
                                                MaterialTheme.colorScheme.primaryContainer
                                            }
                                        ) {
                                            Text(
                                                text = if (profile.isBusy) s.busy else s.available,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (profile.isBusy) {
                                                    MaterialTheme.colorScheme.onErrorContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                },
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // Creator controls: toggle outside availability, direct contact consent, or Mark Free Again
                            if (isCreator) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = s.availableForOtherContractorsLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Switch(
                                        checked = profile.availableForOtherContractors,
                                        onCheckedChange = { checked ->
                                            onUpdateAvailabilityAndConsent(
                                                profile.id,
                                                checked,
                                                profile.contactPublicConsent,
                                                false
                                            )
                                        },
                                        modifier = Modifier.testTag("toggle_outside_${profile.id}")
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = s.showContactInfoLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Switch(
                                        checked = profile.contactPublicConsent,
                                        onCheckedChange = { checked ->
                                            if (checked) {
                                                consentTargetProfile = profile
                                            } else {
                                                onUpdateAvailabilityAndConsent(
                                                    profile.id,
                                                    profile.availableForOtherContractors,
                                                    false,
                                                    false
                                                )
                                            }
                                        },
                                        modifier = Modifier.testTag("toggle_contact_consent_${profile.id}")
                                    )
                                }
                                if (profile.isBusy) {
                                    OutlinedButton(
                                        onClick = {
                                            onUpdateAvailabilityAndConsent(
                                                profile.id,
                                                profile.availableForOtherContractors,
                                                profile.contactPublicConsent,
                                                true
                                            )
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("mark_free_${profile.id}")
                                    ) {
                                        Text(s.markFreeAgain, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            if (contact != null && contact.mobile.isNotBlank()) {
                                ContactCallWhatsAppBar(
                                    phoneNumber = contact.mobile,
                                    onCall = { IntentAndPdfUtils.openDialer(context, contact.mobile) },
                                    onWhatsApp = { IntentAndPdfUtils.openWhatsAppChat(context, contact.mobile) },
                                    testTagPrefix = "managed_contact_${profile.id}"
                                )
                                if (contact.upiId.isNotBlank()) {
                                    Text(
                                        text = "UPI: ${contact.upiId}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isCreator) {
                                    OutlinedButton(
                                        onClick = { onRevealContact(profile.id) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                    ) {
                                        Text(if (contact != null) s.phoneUnlockedLabel else s.revealPhone)
                                    }
                                    IconButton(
                                        onClick = { onEditWorkerClick(profile) },
                                        modifier = Modifier.testTag("edit_managed_${profile.id}")
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = s.edit)
                                    }
                                    IconButton(
                                        onClick = { deletingProfile = profile },
                                        modifier = Modifier.testTag("delete_managed_${profile.id}")
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = s.delete,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                } else {
                                    when (outgoingReq?.statusEnum) {
                                        HireStatus.ACCEPTED -> {
                                            if (contact == null) {
                                                Button(
                                                    onClick = { onRevealContact(profile.id) },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 48.dp)
                                                ) {
                                                    Icon(Icons.Default.Phone, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(s.revealPhone, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                        HireStatus.PENDING -> {
                                            OutlinedButton(
                                                onClick = {},
                                                enabled = false,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                            ) {
                                                Text(s.pending)
                                            }
                                        }
                                        else -> {
                                            if (profile.contactPublicConsent && contact == null) {
                                                OutlinedButton(
                                                    onClick = { onRevealContact(profile.id) },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .heightIn(min = 48.dp)
                                                ) {
                                                    Text(s.revealPhone, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                            Button(
                                                onClick = { hiringProfile = profile },
                                                enabled = !isBusy && !isInFlightHire && !profile.isBusy,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("hire_managed_${profile.id}")
                                            ) {
                                                if (isInFlightHire) {
                                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(s.sendingRequest)
                                                } else {
                                                    Icon(Icons.Default.WorkOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(if (profile.isBusy) s.busy else s.hireNow, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (hasMore) {
                    item {
                        OutlinedButton(
                            onClick = onLoadMore,
                            enabled = !isLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("managed_load_more_button")
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Text(s.view)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Claim banner shown on Labourer profile when a contractor previously created a managed profile
 * with their mobile number.
 */
@Composable
fun ClaimManagedProfileBanner(
    isBusy: Boolean,
    onClaimClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    ElevatedCard(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer
        ),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("claim_managed_profile_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.VerifiedUser, contentDescription = null)
            Text(
                text = s.addedByContractorBadge,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onClaimClick,
                enabled = !isBusy,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("claim_managed_profile_button")
            ) {
                Text(s.continueButton)
            }
        }
    }
}
