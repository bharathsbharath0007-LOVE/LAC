package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.*
import com.example.ui.components.*
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.*
import com.example.util.IntentAndPdfUtils
import com.example.util.LocationUtils
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FindLabourScreen(
    workers: List<LabourProfile>,
    paymentDetailsMap: Map<String, PaymentDetails>,
    workerRatings: List<WorkerRating>,
    filters: FindLabourFilterState,
    fallbackCity: String = "",
    revealedPhones: Map<String, String> = emptyMap(),
    revealingLabourId: String? = null,
    onRevealWorkerPhone: (String) -> Unit = {},
    onUpdateFilters: (FindLabourFilterState) -> Unit,
    onClearAllFilters: () -> Unit,
    onOpenWorkerDetail: (LabourProfile) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val s = LocalStrings.current
    val currentLang = LocalAppLanguage.current

    var showFilterSheet by remember { mutableStateOf(false) }
    var locationStatusMsg by remember { mutableStateOf<String?>(null) }
    var isFetchingLocation by remember { mutableStateOf(false) }
    var pendingNearMeRadius by remember { mutableStateOf<Int?>(null) }

    val ratingsByLabour = remember(workerRatings) {
        workerRatings
            .sortedByDescending { it.createdAt?.seconds ?: 0L }
            .groupBy { it.labourId }
    }

    val searchResult = remember(workers, filters, ratingsByLabour, fallbackCity, currentLang) {
        BharatConstants.searchAndFilterLabourProfiles(
            workers = workers,
            filters = filters,
            ratingsByLabourId = ratingsByLabour,
            fallbackCity = fallbackCity,
            searchLanguage = currentLang
        )
    }
    val filteredWorkers = searchResult.workers

    fun fetchLocationCoords(enableNearMeFilter: Boolean, radiusKm: Int = filters.nearMeRadiusKm) {
        isFetchingLocation = true
        if (enableNearMeFilter) {
            locationStatusMsg = "Getting your live location..."
        }
        scope.launch {
            val coords = LocationUtils.fetchCurrentLocationCoords(context)
            isFetchingLocation = false
            if (coords != null) {
                locationStatusMsg = if (enableNearMeFilter) {
                    "Live location ready (${"%.3f".format(Locale.US, coords.first)}, ${"%.3f".format(Locale.US, coords.second)})"
                } else null
                onUpdateFilters(
                    filters.copy(
                        nearMeEnabled = if (enableNearMeFilter) true else filters.nearMeEnabled,
                        nearMeRadiusKm = radiusKm,
                        userLat = coords.first,
                        userLng = coords.second
                    )
                )
            } else {
                if (enableNearMeFilter) {
                    locationStatusMsg = "Turn on GPS / Location Services — using selected city/district instead."
                    onUpdateFilters(filters.copy(nearMeEnabled = false))
                }
            }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val requestedRadius = pendingNearMeRadius
        pendingNearMeRadius = null
        if (granted) {
            fetchLocationCoords(
                enableNearMeFilter = requestedRadius != null,
                radiusKm = requestedRadius ?: filters.nearMeRadiusKm
            )
        } else {
            locationStatusMsg = "Location permission denied. Using selected city/district for nearby sorting."
            if (requestedRadius != null) {
                onUpdateFilters(filters.copy(nearMeEnabled = false))
            }
        }
    }

    // Request live location automatically once when Find Labour opens so distances & nearby sorting work right away
    LaunchedEffect(Unit) {
        if (filters.userLat == null || filters.userLng == null) {
            if (LocationUtils.hasLocationPermission(context)) {
                fetchLocationCoords(enableNearMeFilter = false)
            } else {
                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }
    }

    fun triggerNearMeEnable(radiusKm: Int = filters.nearMeRadiusKm) {
        if (LocationUtils.hasLocationPermission(context)) {
            fetchLocationCoords(enableNearMeFilter = true, radiusKm = radiusKm)
        } else {
            pendingNearMeRadius = radiusKm
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("find_labour_screen")
    ) {
        // Search Bar with embedded Filter button inside the search bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = filters.query,
                    onValueChange = { onUpdateFilters(filters.copy(query = it)) },
                    placeholder = {
                        Text(
                            s.searchWorkersHint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = "Search labourers",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    trailingIcon = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(end = 4.dp)
                        ) {
                            if (filters.query.isNotBlank()) {
                                IconButton(
                                    onClick = { onUpdateFilters(filters.copy(query = "")) },
                                    modifier = Modifier.testTag("find_labour_clear_query")
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            BadgedBox(
                                badge = {
                                    if (filters.activeFilterCount > 0) {
                                        Badge(
                                            containerColor = MitrOrangeDeep,
                                            contentColor = Color.White
                                        ) {
                                            Text("${filters.activeFilterCount}")
                                        }
                                    }
                                }
                            ) {
                                IconButton(
                                    onClick = {
                                        focusManager.clearFocus()
                                        showFilterSheet = true
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("find_labour_filter_button")
                                ) {
                                    Icon(
                                        Icons.Default.Tune,
                                        contentDescription = "Filter labourers",
                                        tint = if (filters.activeFilterCount > 0) MitrOrangeDeep else NavyHeader
                                    )
                                }
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    shape = RoundedCornerShape(16.dp),
                    colors = mitrTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("find_labour_search_input")
                )

                // Active Filters Chips + Clear All
                if (filters.hasAnyActiveFilter) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().testTag("find_labour_active_chips")
                    ) {
                        item {
                            AssistChip(
                                onClick = {
                                    locationStatusMsg = null
                                    onClearAllFilters()
                                },
                                label = { Text("Clear all", fontWeight = FontWeight.Bold, color = AbsentRed) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.ClearAll,
                                        contentDescription = "Clear all filters",
                                        tint = AbsentRed,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                border = BorderStroke(1.dp, AbsentRed.copy(alpha = 0.5f)),
                                modifier = Modifier.testTag("find_labour_clear_all_button")
                            )
                        }
                        if (filters.state.isNotBlank()) {
                            item {
                                ActiveFilterChip(
                                    label = "State: ${filters.state}",
                                    tag = "chip_active_state",
                                    onRemove = {
                                        onUpdateFilters(filters.copy(state = "", district = "", cityOrVillage = ""))
                                    }
                                )
                            }
                        }
                        if (filters.district.isNotBlank()) {
                            item {
                                ActiveFilterChip(
                                    label = "District: ${filters.district}",
                                    tag = "chip_active_district",
                                    onRemove = {
                                        onUpdateFilters(filters.copy(district = "", cityOrVillage = ""))
                                    }
                                )
                            }
                        }
                        if (filters.cityOrVillage.isNotBlank()) {
                            item {
                                ActiveFilterChip(
                                    label = "City: ${filters.cityOrVillage}",
                                    tag = "chip_active_city",
                                    onRemove = {
                                        onUpdateFilters(filters.copy(cityOrVillage = ""))
                                    }
                                )
                            }
                        }
                        if (filters.nearMeEnabled) {
                            item {
                                ActiveFilterChip(
                                    label = "Near me: ${filters.nearMeRadiusKm} km",
                                    tag = "chip_active_near_me",
                                    onRemove = {
                                        onUpdateFilters(filters.copy(nearMeEnabled = false))
                                    }
                                )
                            }
                        }
                        if (filters.minRating > 0.0) {
                            item {
                                ActiveFilterChip(
                                    label = "${filters.minRating.toInt()}+ ★",
                                    tag = "chip_active_rating",
                                    onRemove = { onUpdateFilters(filters.copy(minRating = 0.0)) }
                                )
                            }
                        }
                        if (filters.workType.isNotBlank()) {
                            item {
                                ActiveFilterChip(
                                    label = OccupationCatalog.localizedLabel(filters.workType, currentLang),
                                    tag = "chip_active_work_type",
                                    onRemove = { onUpdateFilters(filters.copy(workType = "")) }
                                )
                            }
                        }
                        if (filters.occupations.isNotEmpty()) {
                            items(filters.occupations.toList(), key = { "occ_chip_$it" }) { occ ->
                                ActiveFilterChip(
                                    label = OccupationCatalog.localizedLabel(occ, currentLang),
                                    tag = "chip_active_occ_${occ.lowercase().replace(" ", "_")}",
                                    onRemove = {
                                        onUpdateFilters(filters.copy(occupations = filters.occupations - occ))
                                    }
                                )
                            }
                        }
                        val activeSkillFilter = SkillLevel.fromStorage(filters.skillLevel)
                        if (activeSkillFilter != SkillLevel.UNSPECIFIED) {
                            item {
                                ActiveFilterChip(
                                    label = activeSkillFilter.localizedLabel(currentLang),
                                    tag = "chip_active_skill_level",
                                    onRemove = { onUpdateFilters(filters.copy(skillLevel = "")) }
                                )
                            }
                        }
                        if (filters.availableOnly) {
                            item {
                                ActiveFilterChip(
                                    label = s.availableOnlyFilter,
                                    tag = "chip_active_available",
                                    onRemove = { onUpdateFilters(filters.copy(availableOnly = false)) }
                                )
                            }
                        }
                        if (filters.language.isNotBlank()) {
                            item {
                                ActiveFilterChip(
                                    label = "${s.language}: ${filters.language}",
                                    tag = "chip_active_language",
                                    onRemove = { onUpdateFilters(filters.copy(language = "")) }
                                )
                            }
                        }
                        if (filters.experienceRange != ExperienceRange.ANY) {
                            item {
                                ActiveFilterChip(
                                    label = "${s.experienceFilter}: ${filters.experienceRange.label}",
                                    tag = "chip_active_experience",
                                    onRemove = { onUpdateFilters(filters.copy(experienceRange = ExperienceRange.ANY)) }
                                )
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (filteredWorkers.size == 1) "1 available labourer" else "${filteredWorkers.size} available labourers",
                                style = MaterialTheme.typography.titleSmall,
                                color = NavyHeader,
                                fontWeight = FontWeight.Bold
                            )
                            if (searchResult.referenceLabel.isNotBlank()) {
                                Text(
                                    text = "Nearest to ${searchResult.referenceLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = IndiaGreenSoft
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Call, contentDescription = null, tint = IndiaGreenDark, modifier = Modifier.size(14.dp))
                                Text(
                                    "Direct Call Unlocked",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = IndiaGreenDark,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (searchResult.usedNearbyFallback) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SaffronSoft,
                            border = BorderStroke(1.dp, SaffronPrimary.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("find_labour_nearby_fallback_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.NearMe, contentDescription = null, tint = SaffronDark, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "No exact match for \"${filters.query.trim()}\" — showing all available labourers near ${searchResult.referenceLabel.ifBlank { "you" }} (nearest first).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NavyDark,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            if (filteredWorkers.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth().testTag("find_labour_empty_state")
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.PersonSearch,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(48.dp)
                            )
                            Text(
                                text = if (workers.isEmpty()) "No labourers yet" else "No available labourers found",
                                style = MaterialTheme.typography.titleMedium,
                                color = NavyHeader,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (workers.isEmpty()) {
                                    "Labourers who completed their profile and are marked available appear here."
                                } else {
                                    "Try clearing or adjusting your location, rating, language, or work type filters."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            if (filters.hasAnyActiveFilter) {
                                Button(
                                    onClick = {
                                        locationStatusMsg = null
                                        onClearAllFilters()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.height(48.dp).testTag("empty_clear_filters_button")
                                ) {
                                    Text("Clear all filters", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            } else {
                items(filteredWorkers, key = { it.id }) { worker ->
                    val workerContact = paymentDetailsMap[worker.id]
                    val reviews = ratingsByLabour[worker.id].orEmpty()
                    val (avgRating, reviewCount) = BharatConstants.effectiveRatingAndCount(worker, reviews)
                    val distanceKm = BharatConstants.distanceToProfileKm(
                        worker,
                        searchResult.referenceLat,
                        searchResult.referenceLng
                    )

                    FindLabourWorkerCard(
                        worker = worker,
                        mobileNumber = workerContact?.mobileNumber.orEmpty(),
                        revealedPhone = revealedPhones[worker.id],
                        isRevealingPhone = revealingLabourId == worker.id,
                        avgRating = avgRating,
                        reviewCount = reviewCount,
                        latestReview = reviews.firstOrNull { it.comment.isNotBlank() },
                        distanceKm = distanceKm,
                        onRevealPhone = { onRevealWorkerPhone(worker.id) },
                        onCallClick = { phone -> IntentAndPdfUtils.openDialer(context, phone) },
                        onOpenDetail = { onOpenWorkerDetail(worker) }
                    )
                }
            }

            item { Spacer(Modifier.height(76.dp)) }
        }
    }

    if (showFilterSheet) {
        FindLabourFilterSheet(
            workers = workers,
            ratingsByLabour = ratingsByLabour,
            initialFilters = filters,
            fallbackCity = fallbackCity,
            isFetchingLocation = isFetchingLocation,
            locationStatusMsg = locationStatusMsg,
            onRequestNearMe = { radiusKm ->
                triggerNearMeEnable(radiusKm)
            },
            onApply = { updated ->
                onUpdateFilters(updated)
                showFilterSheet = false
            },
            onReset = {
                locationStatusMsg = null
                onClearAllFilters()
                showFilterSheet = false
            },
            onDismiss = { showFilterSheet = false }
        )
    }
}

@Composable
private fun ActiveFilterChip(
    label: String,
    tag: String,
    onRemove: () -> Unit
) {
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
        trailingIcon = {
            Icon(Icons.Default.Close, contentDescription = "Remove $label", modifier = Modifier.size(16.dp))
        },
        colors = InputChipDefaults.inputChipColors(
            selectedContainerColor = MitrOrangeSoft,
            selectedLabelColor = NavyDark,
            selectedTrailingIconColor = NavyDark
        ),
        modifier = Modifier.testTag(tag)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FindLabourWorkerCard(
    worker: LabourProfile,
    mobileNumber: String,
    revealedPhone: String?,
    isRevealingPhone: Boolean,
    avgRating: Double,
    reviewCount: Int,
    latestReview: WorkerRating?,
    distanceKm: Double?,
    onRevealPhone: () -> Unit,
    onCallClick: (String) -> Unit,
    onOpenDetail: () -> Unit
) {
    val s = LocalStrings.current
    val currentLang = LocalAppLanguage.current
    val context = LocalContext.current
    val effectiveOccs = remember(worker.occupations, worker.occupation) { worker.effectiveOccupations }
    val primaryOccLabel = remember(effectiveOccs, currentLang) {
        effectiveOccs.firstOrNull()?.let { OccupationCatalog.localizedLabel(it, currentLang) }
            ?: OccupationCatalog.localizedLabel(worker.occupation, currentLang)
    }
    val isCurrentlyBusy = worker.isBusy || !worker.availableForWork

    Surface(
        onClick = onOpenDetail,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("find_labour_worker_card_${worker.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                WorkerAvatar(
                    name = worker.fullName,
                    photoUri = worker.photoUri,
                    colorIndex = worker.avatarColorIndex,
                    size = 54.dp
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = worker.fullName,
                            style = MaterialTheme.typography.titleMedium,
                            color = NavyHeader,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    Text(
                        text = if (worker.experienceYears > 0) {
                            "$primaryOccLabel • ${worker.experienceYears} yrs"
                        } else {
                            primaryOccLabel
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SkillLevelBadge(skillLevel = worker.skillLevelEnum)
                        if (worker.isManagedProfile) {
                            StatusPill(
                                text = s.addedByContractorBadge,
                                color = NavyHeader,
                                bgColor = Color(0xFFE3ECFF)
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = "Rating",
                            tint = if (reviewCount > 0) SaffronPrimary else TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (reviewCount > 0) {
                                "${"%.1f".format(Locale.US, avgRating)} ($reviewCount)"
                            } else {
                                s.noDataYet
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (reviewCount > 0) NavyDark else TextSecondary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (worker.expectedDailyWage > 0) {
                        Text(
                            text = BharatConstants.formatInr(worker.expectedDailyWage),
                            style = MaterialTheme.typography.titleSmall,
                            color = IndiaGreenDark,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    StatusPill(
                        text = if (isCurrentlyBusy) s.busy else s.available,
                        color = if (isCurrentlyBusy) AbsentRed else IndiaGreenDark,
                        bgColor = if (isCurrentlyBusy) AbsentRedLight else IndiaGreenLight
                    )
                }
            }

            if (effectiveOccs.size > 1) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    effectiveOccs.take(4).forEach { occ ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        ) {
                            Text(
                                text = OccupationCatalog.localizedLabel(occ, currentLang),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // Location + Distance
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = MitrOrangeDeep, modifier = Modifier.size(16.dp))
                    Text(
                        text = listOf(worker.village, worker.district, worker.state)
                            .filter { it.isNotBlank() }
                            .joinToString(", ")
                            .ifBlank { s.locationLabel },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (distanceKm != null) {
                    StatusPill(
                        text = "${"%.1f".format(Locale.US, distanceKm)} km",
                        color = NavyHeader,
                        bgColor = Color(0xFFE3ECFF)
                    )
                }
            }

            // Languages Spoken
            if (worker.languages.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    worker.languages.take(5).forEach { lang ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CreamSurfaceVariant
                        ) {
                            Text(
                                text = lang,
                                style = MaterialTheme.typography.labelSmall,
                                color = NavyDark,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // Preview of latest written review
            if (latestReview != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SaffronSoft,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "\"${latestReview.comment}\" — ${latestReview.contractorName} (${latestReview.stars}★)",
                        style = MaterialTheme.typography.labelSmall,
                        color = NavyDark,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Revealed contact with Call + WhatsApp, OR Reveal Phone + Profile & Hire
            val unmasked = revealedPhone?.takeIf { it.isNotBlank() }
            if (unmasked != null) {
                ContactCallWhatsAppBar(
                    phoneNumber = unmasked,
                    onCall = { onCallClick(unmasked) },
                    onWhatsApp = { IntentAndPdfUtils.openWhatsAppChat(context, unmasked) },
                    testTagPrefix = "worker_card_${worker.id}"
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (unmasked == null && (mobileNumber.isNotBlank() || worker.consentVisible || worker.contactPublicConsent)) {
                    Button(
                        onClick = onRevealPhone,
                        enabled = !isRevealingPhone,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NavyHeader,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.1f)
                            .heightIn(min = 48.dp)
                            .testTag("reveal_worker_phone_${worker.id}")
                    ) {
                        if (isRevealingPhone) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(s.revealingPhone, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        } else {
                            Icon(Icons.Default.Visibility, contentDescription = s.revealPhone, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = s.revealPhone,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onOpenDetail,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.2.dp, NavyHeader),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("view_worker_profile_${worker.id}")
                ) {
                    Text(
                        text = if (isCurrentlyBusy) s.view else s.hireNow,
                        color = NavyHeader,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchableLocationDropdown(
    label: String,
    allOptionLabel: String,
    selectedValue: String,
    options: List<String>,
    fieldTag: String,
    searchTag: String,
    onSelect: (String) -> Unit
) {
    var dialogOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val filteredOptions = remember(options, searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) options else options.filter { it.contains(q, ignoreCase = true) }
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = selectedValue.ifBlank { allOptionLabel },
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = {
                Icon(Icons.Default.ArrowDropDown, contentDescription = "Select $label", tint = NavyHeader)
            },
            colors = mitrTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(fieldTag)
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable {
                    searchQuery = ""
                    dialogOpen = true
                }
        )
    }

    if (dialogOpen) {
        AlertDialog(
            onDismissRequest = { dialogOpen = false },
            title = {
                Text(
                    text = "Select $label",
                    style = MaterialTheme.typography.titleMedium,
                    color = NavyHeader,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search $label...") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotBlank()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear")
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = mitrTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(searchTag)
                    )

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                    ) {
                        if (searchQuery.isBlank() || allOptionLabel.contains(searchQuery.trim(), ignoreCase = true)) {
                            item(key = "__all__") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            onSelect("")
                                            dialogOpen = false
                                        }
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = allOptionLabel,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selectedValue.isBlank()) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selectedValue.isBlank()) MitrOrangeDeep else NavyHeader
                                    )
                                    if (selectedValue.isBlank()) {
                                        Icon(Icons.Default.Check, contentDescription = "Selected", tint = MitrOrangeDeep, modifier = Modifier.size(18.dp))
                                    }
                                }
                                HorizontalDivider(color = CreamBorder)
                            }
                        }

                        if (filteredOptions.isEmpty()) {
                            item(key = "__empty__") {
                                Text(
                                    text = "No matching $label found",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        } else {
                            items(filteredOptions, key = { it }) { option ->
                                val isSelected = selectedValue.equals(option, ignoreCase = true)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            onSelect(option)
                                            dialogOpen = false
                                        }
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = option,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) MitrOrangeDeep else TextPrimary
                                    )
                                    if (isSelected) {
                                        Icon(Icons.Default.Check, contentDescription = "Selected", tint = MitrOrangeDeep, modifier = Modifier.size(18.dp))
                                    }
                                }
                                HorizontalDivider(color = CreamBorder.copy(alpha = 0.5f))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { dialogOpen = false }) {
                    Text("Close")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FindLabourFilterSheet(
    workers: List<LabourProfile>,
    ratingsByLabour: Map<String, List<WorkerRating>>,
    initialFilters: FindLabourFilterState,
    fallbackCity: String = "",
    isFetchingLocation: Boolean,
    locationStatusMsg: String?,
    onRequestNearMe: (radiusKm: Int) -> Unit,
    onApply: (FindLabourFilterState) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    val currentLang = LocalAppLanguage.current
    var draft by remember(initialFilters) { mutableStateOf(initialFilters) }
    LaunchedEffect(initialFilters.userLat, initialFilters.userLng, initialFilters.nearMeEnabled) {
        if (initialFilters.userLat != null && initialFilters.userLng != null) {
            draft = draft.copy(
                nearMeEnabled = initialFilters.nearMeEnabled,
                userLat = initialFilters.userLat,
                userLng = initialFilters.userLng
            )
        }
    }

    val availableStates = remember(workers) {
        (IndiaLocationData.states() + workers.map { it.state }.filter { it.isNotBlank() })
            .distinct()
            .sorted()
    }
    val availableDistricts = remember(draft.state, workers) {
        if (draft.state.isBlank()) emptyList()
        else {
            val fromHierarchy = IndiaLocationData.districtsFor(draft.state)
            val fromWorkers = workers.filter { it.state.equals(draft.state, ignoreCase = true) }
                .map { it.district }.filter { it.isNotBlank() }
            (fromHierarchy + fromWorkers).distinct().sorted()
        }
    }
    val availableCities = remember(draft.state, draft.district, workers) {
        if (draft.district.isBlank()) emptyList()
        else {
            val fromHierarchy = IndiaLocationData.citiesFor(draft.state, draft.district)
            val fromWorkers = workers.filter {
                it.state.equals(draft.state, ignoreCase = true) &&
                    it.district.equals(draft.district, ignoreCase = true)
            }.map { it.village }.filter { it.isNotBlank() }
            (fromHierarchy + fromWorkers).distinct().sorted()
        }
    }

    val previewCount = remember(workers, draft, ratingsByLabour, fallbackCity, currentLang) {
        BharatConstants.searchAndFilterLabourProfiles(workers, draft, ratingsByLabour, fallbackCity, currentLang).workers.size
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("find_labour_filter_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    s.filtersTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = NavyHeader,
                    fontWeight = FontWeight.Bold
                )
                TextButton(
                    onClick = onReset,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("filter_sheet_reset_button")
                ) {
                    Text(s.clearFilters, color = AbsentRed, fontWeight = FontWeight.Bold)
                }
            }

            // 1. Cascading Searchable Location: State → District → City/Town (All Karnataka districts + cities)
            Text("Location (State → District → City / Town)", style = MaterialTheme.typography.titleSmall, color = NavyHeader, fontWeight = FontWeight.Bold)

            SearchableLocationDropdown(
                label = "State",
                allOptionLabel = "All States",
                selectedValue = draft.state,
                options = availableStates,
                fieldTag = "filter_state_dropdown",
                searchTag = "filter_state_search_input",
                onSelect = { st ->
                    draft = draft.copy(state = st, district = "", cityOrVillage = "")
                }
            )

            if (draft.state.isNotBlank()) {
                SearchableLocationDropdown(
                    label = "District (${availableDistricts.size})",
                    allOptionLabel = "All Districts",
                    selectedValue = draft.district,
                    options = availableDistricts,
                    fieldTag = "filter_district_dropdown",
                    searchTag = "filter_district_search_input",
                    onSelect = { dist ->
                        draft = draft.copy(district = dist, cityOrVillage = "")
                    }
                )
            }

            if (draft.district.isNotBlank()) {
                SearchableLocationDropdown(
                    label = "City / Town (${availableCities.size})",
                    allOptionLabel = "All Cities / Towns",
                    selectedValue = draft.cityOrVillage,
                    options = availableCities,
                    fieldTag = "filter_city_dropdown",
                    searchTag = "filter_city_search_input",
                    onSelect = { city ->
                        draft = draft.copy(cityOrVillage = city)
                    }
                )
            }

            // 2. Near Me (5, 10, 25 km)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CreamSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.MyLocation, contentDescription = null, tint = MitrOrangeDeep)
                            Column {
                                Text("Near me", style = MaterialTheme.typography.titleSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
                                Text("Show labourers within 5, 10 or 25 km", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            }
                        }
                        if (isFetchingLocation) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        } else {
                            Switch(
                                checked = draft.nearMeEnabled,
                                onCheckedChange = { enabled ->
                                    if (enabled) {
                                        onRequestNearMe(draft.nearMeRadiusKm)
                                    } else {
                                        draft = draft.copy(nearMeEnabled = false)
                                    }
                                },
                                modifier = Modifier.testTag("filter_near_me_switch")
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BharatConstants.NEAR_ME_RADIUS_OPTIONS.forEach { km ->
                            FilterChip(
                                selected = draft.nearMeRadiusKm == km,
                                onClick = {
                                    draft = draft.copy(nearMeRadiusKm = km)
                                    if (!draft.nearMeEnabled) {
                                        onRequestNearMe(km)
                                    }
                                },
                                label = { Text("$km km", fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.testTag("filter_radius_${km}km")
                            )
                        }
                    }

                    if (!locationStatusMsg.isNullOrBlank()) {
                        Text(locationStatusMsg, style = MaterialTheme.typography.labelSmall, color = NavyHeader)
                    }
                }
            }

            // 3. Star Rating (Any, 3+, 4+)
            Text("Star Rating", style = MaterialTheme.typography.titleSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.0 to "Any", 3.0 to "3+ ★", 4.0 to "4+ ★").forEach { (value, label) ->
                    FilterChip(
                        selected = draft.minRating == value,
                        onClick = { draft = draft.copy(minRating = value) },
                        label = { Text(label, fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.testTag("filter_rating_${value.toInt()}")
                    )
                }
            }

            // 4. Skill Level Filter (All / Unskilled / Skilled)
            Text(s.skillLevelTitle, style = MaterialTheme.typography.titleSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = draft.skillLevel.isBlank(),
                    onClick = { draft = draft.copy(skillLevel = "") },
                    label = { Text(s.allSkills, fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("filter_skill_all")
                )
                FilterChip(
                    selected = SkillLevel.fromStorage(draft.skillLevel) == SkillLevel.UNSKILLED,
                    onClick = {
                        draft = draft.copy(
                            skillLevel = if (SkillLevel.fromStorage(draft.skillLevel) == SkillLevel.UNSKILLED) "" else SkillLevel.UNSKILLED.storageValue
                        )
                    },
                    label = { Text(s.unskilled, fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("filter_skill_unskilled")
                )
                FilterChip(
                    selected = SkillLevel.fromStorage(draft.skillLevel) == SkillLevel.SKILLED,
                    onClick = {
                        draft = draft.copy(
                            skillLevel = if (SkillLevel.fromStorage(draft.skillLevel) == SkillLevel.SKILLED) "" else SkillLevel.SKILLED.storageValue
                        )
                    },
                    label = { Text(s.skilled, fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("filter_skill_skilled")
                )
            }

            // 5. Searchable Multi-Select Occupations (all old + 26 new, localized)
            SearchableOccupationPicker(
                selectedOccupations = (draft.occupations + listOfNotNull(draft.workType.takeIf { it.isNotBlank() })).distinct(),
                onSelectionChange = { selected ->
                    draft = draft.copy(occupations = selected.toSet(), workType = "")
                }
            )

            // 6. Language Spoken
            Text(s.language, style = MaterialTheme.typography.titleSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = draft.language.isBlank(),
                    onClick = { draft = draft.copy(language = "") },
                    label = { Text(s.allCategories) }
                )
                BharatConstants.INDIAN_LANGUAGES.forEach { lang ->
                    FilterChip(
                        selected = draft.language.equals(lang, ignoreCase = true),
                        onClick = { draft = draft.copy(language = if (draft.language == lang) "" else lang) },
                        label = { Text(lang, fontSize = 12.sp) },
                        modifier = Modifier.testTag("filter_lang_${lang.lowercase()}")
                    )
                }
            }

            // 7. Experience (0-1, 1-3, 3-5, 5+ years)
            Text(s.experienceFilter, style = MaterialTheme.typography.titleSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ExperienceRange.entries.forEach { range ->
                    FilterChip(
                        selected = draft.experienceRange == range,
                        onClick = { draft = draft.copy(experienceRange = range) },
                        label = { Text(range.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.testTag("filter_exp_${range.name.lowercase()}")
                    )
                }
            }

            // Apply CTA
            Button(
                onClick = { onApply(draft) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("filter_sheet_apply_button")
            ) {
                Text(
                    text = "${s.applyFilters} ($previewCount)",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        }
    }
}

/**
 * Full Labourer Profile Detail Screen for unlocked Contractors:
 * - Direct Contact & Call (no request needed)
 * - Written Reviews & Rating summary
 * - Send Work Offer (once labourer accepts, monthly attendance calendar unlocks for this contractor)
 * - Report fake profile & Block user
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkerDetailScreen(
    worker: LabourProfile,
    paymentDetails: PaymentDetails?,
    revealedPhone: String? = null,
    isRevealingPhone: Boolean = false,
    onRevealWorkerPhone: () -> Unit = {},
    reviews: List<WorkerRating>,
    existingOffers: List<HireRequest>,
    defaultContractorCity: String,
    defaultContractorAddress: String,
    isBusy: Boolean,
    isHireInFlight: Boolean = false,
    onSendWorkOffer: (jobTitle: String, generalPlace: String, fullAddress: String, wage: Int, startDate: String, notes: String) -> Unit,
    onMarkHireCompleted: (String) -> Unit,
    onRateWorker: (HireRequest, Int, String) -> Unit,
    onOpenHireChat: (HireRequest) -> Unit = {},
    onReportFake: (String) -> Unit,
    onBlockWorker: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val s = LocalStrings.current
    val currentLang = LocalAppLanguage.current
    val (avgRating, reviewCount) = remember(worker, reviews) {
        BharatConstants.effectiveRatingAndCount(worker, reviews)
    }
    val effectiveOccs = remember(worker.occupations, worker.occupation) { worker.effectiveOccupations }
    val primaryOccLabel = remember(effectiveOccs, currentLang) {
        effectiveOccs.firstOrNull()?.let { OccupationCatalog.localizedLabel(it, currentLang) }
            ?: OccupationCatalog.localizedLabel(worker.occupation, currentLang)
    }
    val isCurrentlyBusy = worker.isBusy || !worker.availableForWork

    var showOfferDialog by remember { mutableStateOf(false) }
    var offerJobTitle by remember { mutableStateOf("$primaryOccLabel Work") }
    var offerArea by remember { mutableStateOf(defaultContractorCity.ifBlank { worker.district }) }
    var offerFullAddress by remember { mutableStateOf(defaultContractorAddress) }
    var offerWage by remember { mutableStateOf(worker.expectedDailyWage.coerceAtLeast(500).toString()) }
    var offerDate by remember { mutableStateOf(BharatConstants.todayIsoDate()) }
    var offerNotes by remember { mutableStateOf("") }

    var showReportDialog by remember { mutableStateOf(false) }
    var reportNote by remember { mutableStateOf("") }
    var showBlockDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .testTag("worker_detail_screen")
    ) {
        BharatTopHeader(
            title = worker.fullName,
            subtitle = "$primaryOccLabel • ${worker.experienceYears} yrs",
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("worker_detail_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Profile Summary Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            WorkerAvatar(
                                name = worker.fullName,
                                photoUri = worker.photoUri,
                                colorIndex = worker.avatarColorIndex,
                                size = 68.dp
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(worker.fullName, style = MaterialTheme.typography.titleLarge, color = NavyHeader, fontWeight = FontWeight.Bold)
                                    if (worker.phoneVerified) {
                                        Icon(Icons.Default.Verified, contentDescription = "Verified", tint = IndiaGreen, modifier = Modifier.size(18.dp))
                                    }
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    SkillLevelBadge(skillLevel = worker.skillLevelEnum)
                                    if (worker.isManagedProfile) {
                                        StatusPill(s.addedByContractorBadge, NavyHeader, Color(0xFFE3ECFF))
                                    }
                                }
                                if (worker.expectedDailyWage > 0) {
                                    Text(
                                        text = "${BharatConstants.formatInr(worker.expectedDailyWage)} • ${worker.workTimings}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = IndiaGreenDark,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        if (effectiveOccs.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                effectiveOccs.forEach { occ ->
                                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)) {
                                        Text(
                                            text = OccupationCatalog.localizedLabel(occ, currentLang),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = CreamBorder)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.LocationOn, contentDescription = null, tint = MitrOrangeDeep, modifier = Modifier.size(18.dp))
                                Text(
                                    text = listOf(worker.village, worker.district, worker.state, worker.pincode)
                                        .filter { it.isNotBlank() }
                                        .joinToString(", ")
                                        .ifBlank { s.locationLabel },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary
                                )
                            }
                            StatusPill(
                                text = if (isCurrentlyBusy) s.busy else s.available,
                                color = if (isCurrentlyBusy) AbsentRed else IndiaGreenDark,
                                bgColor = if (isCurrentlyBusy) AbsentRedLight else IndiaGreenLight
                            )
                        }

                        if (worker.isBusy) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = AbsentRedLight,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = s.busyOnAnotherJob,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AbsentRed,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        if (worker.languages.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(s.language, style = MaterialTheme.typography.labelLarge, color = NavyHeader, fontWeight = FontWeight.Bold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    worker.languages.forEach { lang ->
                                        Surface(shape = RoundedCornerShape(10.dp), color = CreamSurfaceVariant) {
                                            Text(
                                                text = lang,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = NavyDark,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Direct Contact Details Card (with Call + WhatsApp after reveal/acceptance)
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = IndiaGreenSoft,
                    border = BorderStroke(1.dp, IndiaGreen.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth().testTag("detail_direct_contact_card")
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = IndiaGreenDark)
                            Text(
                                s.phoneUnlockedLabel,
                                style = MaterialTheme.typography.titleSmall,
                                color = IndiaGreenDark,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        val rawMobile = paymentDetails?.mobileNumber.orEmpty()
                        val unmaskedPhone = revealedPhone?.takeIf { it.isNotBlank() }
                        val hasAcceptedOffer = existingOffers.any {
                            it.statusEnum == HireStatus.ACCEPTED || it.statusEnum == HireStatus.COMPLETED
                        }
                        val canRevealContact = worker.consentVisible || worker.contactPublicConsent ||
                            rawMobile.isNotBlank() || unmaskedPhone != null || hasAcceptedOffer
                        if (unmaskedPhone != null) {
                            ContactCallWhatsAppBar(
                                phoneNumber = unmaskedPhone,
                                onCall = { IntentAndPdfUtils.openDialer(context, unmaskedPhone) },
                                onWhatsApp = { IntentAndPdfUtils.openWhatsAppChat(context, unmaskedPhone) },
                                testTagPrefix = "detail_worker"
                            )
                            val workerUpi = paymentDetails?.upiId.orEmpty()
                            if (workerUpi.isNotBlank()) {
                                Text(
                                    text = "UPI ID: $workerUpi",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary
                                )
                            }
                        } else if (canRevealContact) {
                            Button(
                                onClick = onRevealWorkerPhone,
                                enabled = !isRevealingPhone && !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = NavyHeader, contentColor = Color.White),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("detail_reveal_phone_button")
                            ) {
                                if (isRevealingPhone) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(s.revealingPhone, fontWeight = FontWeight.Bold)
                                } else {
                                    Icon(Icons.Default.Visibility, contentDescription = s.revealPhone)
                                    Spacer(Modifier.width(6.dp))
                                    Text(s.revealPhone, fontWeight = FontWeight.Bold)
                                }
                            }
                        } else {
                            Text(
                                text = s.contactHiddenNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }

                        Button(
                            onClick = { showOfferDialog = true },
                            enabled = !isBusy && !isHireInFlight && !worker.isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("detail_send_offer_button")
                        ) {
                            if (isHireInFlight) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(s.sendingRequest, fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.Default.WorkOutline, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (worker.isBusy) s.busy else s.sendOfferButton, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Existing Work Offers with this worker (with Call + WhatsApp once accepted)
            if (existingOffers.isNotEmpty()) {
                item {
                    Text(
                        "${s.sentHireRequests} (${existingOffers.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = NavyHeader,
                        fontWeight = FontWeight.Bold
                    )
                }
                items(existingOffers, key = { "wd_offer_${it.id}" }) { offer ->
                    SentWorkOfferStatusCard(
                        hr = offer,
                        revealedPhone = revealedPhone ?: paymentDetails?.mobileNumber?.takeIf { it.isNotBlank() },
                        isRevealingPhone = isRevealingPhone,
                        onRevealPhone = onRevealWorkerPhone,
                        onMarkCompleted = { onMarkHireCompleted(offer.id) },
                        onRateWorker = { stars, comment -> onRateWorker(offer, stars, comment) },
                        onOpenChat = { onOpenHireChat(offer) }
                    )
                }
            }

            // Reviews & Ratings Section
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("worker_reviews_section"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Reviews ($reviewCount)",
                        style = MaterialTheme.typography.titleMedium,
                        color = NavyHeader,
                        fontWeight = FontWeight.Bold
                    )
                    if (reviewCount > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.Star, contentDescription = null, tint = SaffronPrimary, modifier = Modifier.size(18.dp))
                            Text(
                                text = "${"%.1f".format(Locale.US, avgRating)} / 5.0",
                                style = MaterialTheme.typography.titleSmall,
                                color = NavyHeader,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (reviews.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Default.RateReview,
                        title = "No written reviews yet",
                        subtitle = "Contractors can rate and write a review after completing a job with this labourer."
                    )
                }
            } else {
                items(reviews, key = { "rev_${it.id.ifBlank { it.hireId }}" }) { rev ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, CreamBorder),
                        modifier = Modifier.fillMaxWidth().testTag("worker_review_item_${rev.hireId}")
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = rev.contractorName.ifBlank { "Contractor" },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = NavyHeader,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    repeat(5) { idx ->
                                        Icon(
                                            imageVector = if (idx < rev.stars) Icons.Default.Star else Icons.Default.StarBorder,
                                            contentDescription = null,
                                            tint = if (idx < rev.stars) SaffronPrimary else TextSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                            if (rev.comment.isNotBlank()) {
                                Text(
                                    text = rev.comment,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary
                                )
                            } else {
                                Text(
                                    text = "Rated ${rev.stars} out of 5 stars.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                            val dateStr = BharatConstants.formatTimestampDate(rev.createdAt)
                            if (dateStr.isNotBlank()) {
                                Text(dateStr, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            }
                        }
                    }
                }
            }

            // Safety Actions: Report Fake Profile & Block User
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showReportDialog = true },
                        border = BorderStroke(1.dp, AbsentRed.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp).testTag("report_fake_profile_button")
                    ) {
                        Icon(Icons.Default.Flag, contentDescription = null, tint = AbsentRed, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Report fake profile", color = AbsentRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { showBlockDialog = true },
                        border = BorderStroke(1.dp, TextSecondary.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(0.75f).height(48.dp).testTag("block_worker_button")
                    ) {
                        Icon(Icons.Default.Block, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Block", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    // Send Work Offer Dialog
    if (showOfferDialog) {
        AlertDialog(
            onDismissRequest = { showOfferDialog = false },
            title = { Text("Send Work Offer to ${worker.fullName}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Full site address stays private until the labourer accepts. Once accepted, you can also track their monthly attendance.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = offerJobTitle,
                        onValueChange = { offerJobTitle = it.take(120) },
                        label = { Text("Job / Work Title *") },
                        singleLine = true,
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("offer_job_title_input")
                    )
                    OutlinedTextField(
                        value = offerArea,
                        onValueChange = { offerArea = it.take(120) },
                        label = { Text("General Area / City *") },
                        singleLine = true,
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("offer_area_input")
                    )
                    OutlinedTextField(
                        value = offerFullAddress,
                        onValueChange = { offerFullAddress = it.take(300) },
                        label = { Text("Full Site Address (Hidden until Accept) *") },
                        minLines = 2,
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("offer_full_address_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = offerWage,
                            onValueChange = { offerWage = it.filter { ch -> ch.isDigit() }.take(5) },
                            label = { Text("Daily Pay (₹) *") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            colors = mitrTextFieldColors(),
                            modifier = Modifier.weight(1f).testTag("offer_wage_input")
                        )
                        OutlinedTextField(
                            value = offerDate,
                            onValueChange = { offerDate = it.take(15) },
                            label = { Text("Start Date *") },
                            placeholder = { Text("YYYY-MM-DD") },
                            singleLine = true,
                            colors = mitrTextFieldColors(),
                            modifier = Modifier.weight(1f).testTag("offer_date_input")
                        )
                    }
                    OutlinedTextField(
                        value = offerNotes,
                        onValueChange = { offerNotes = it.take(400) },
                        label = { Text("Notes (Optional)") },
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val wageInt = offerWage.toIntOrNull()?.coerceIn(100, 50000) ?: worker.expectedDailyWage.coerceAtLeast(500)
                        onSendWorkOffer(
                            offerJobTitle.trim(),
                            offerArea.trim(),
                            offerFullAddress.trim().ifBlank { offerArea.trim() },
                            wageInt,
                            offerDate.trim(),
                            offerNotes.trim()
                        )
                        showOfferDialog = false
                    },
                    enabled = offerJobTitle.isNotBlank() && offerArea.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_send_offer_button")
                ) {
                    Text("Send Offer", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showOfferDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showReportDialog) {
        AlertDialog(
            onDismissRequest = { showReportDialog = false },
            title = { Text("Report Fake Profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tell us why you believe ${worker.fullName}'s profile is fake or misleading:")
                    OutlinedTextField(
                        value = reportNote,
                        onValueChange = { reportNote = it.take(300) },
                        label = { Text("Details (Optional)") },
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onReportFake(reportNote.trim())
                        showReportDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AbsentRed, contentColor = Color.White)
                ) {
                    Text("Submit Report")
                }
            },
            dismissButton = {
                TextButton(onClick = { showReportDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showBlockDialog) {
        AlertDialog(
            onDismissRequest = { showBlockDialog = false },
            title = { Text("Block ${worker.fullName}?") },
            text = { Text("This worker will be hidden from your Find Labour directory.") },
            confirmButton = {
                Button(
                    onClick = {
                        showBlockDialog = false
                        onBlockWorker()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AbsentRed, contentColor = Color.White)
                ) {
                    Text("Block")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBlockDialog = false }) { Text("Cancel") }
            }
        )
    }
}
