package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.example.data.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.util.IntentAndPdfUtils

/**
 * Shared "Guest Problems" feed screen — identical in design and behavior for BOTH
 * Labourer and Contractor roles.
 *
 * - Strictly NO text search bar.
 * - Solved problems are removed from all lists immediately.
 * - Labourers / Contractors can offer to help ("Offer to Help").
 * - Guest phone & full address stay hidden until the Guest accepts the helper.
 * - Accepted helper taps "Work done" (asks Guest to confirm). Only the Guest can mark Solved.
 */
@Composable
fun LabourProblemsFeedScreen(
    currentUserId: String,
    problemPosts: List<ProblemPost>,
    mySentRequests: List<SolveRequest> = emptyList(),
    isBusy: Boolean = false,
    onOpenPost: (ProblemPost) -> Unit,
    onMarkWorkDone: (ProblemPost) -> Unit,
    onSubmitSolveRequest: (post: ProblemPost, message: String, price: String, time: String) -> Unit = { _, _, _, _ -> }
) {
    val c = MitrTheme.colors
    var selectedStatusFilter by remember { mutableStateOf("All") }
    var selectedCategory by remember { mutableStateOf("All") }
    var offerDialogPost by remember { mutableStateOf<ProblemPost?>(null) }

    val activePosts = remember(problemPosts) {
        problemPosts.filter { GuestProblemPolicy.isVisibleInLists(it) }
    }

    val pendingOfferPostIds = remember(mySentRequests) {
        mySentRequests
            .filter { it.statusEnum == SolveRequestStatus.PENDING }
            .map { it.postId }
            .toSet()
    }

    val visiblePosts = remember(activePosts, selectedStatusFilter, selectedCategory) {
        activePosts
            .filter { post ->
                val effectiveStatus = normalizedProblemStatus(post.statusEnum)
                val statusOk = when (selectedStatusFilter) {
                    "Open" -> effectiveStatus == ProblemStatus.OPEN
                    "In Progress" -> effectiveStatus == ProblemStatus.IN_PROGRESS
                    else -> true
                }
                val catOk = selectedCategory == "All" ||
                    post.category.equals(selectedCategory, ignoreCase = true)
                statusOk && catOk
            }
            .sortedWith(
                compareBy<ProblemPost> {
                    when (normalizedProblemStatus(it.statusEnum)) {
                        ProblemStatus.OPEN -> 0
                        ProblemStatus.IN_PROGRESS -> 1
                        else -> 2
                    }
                }.thenByDescending { it.createdAt?.seconds ?: 0L }
            )
    }

    val openCount = remember(activePosts) {
        activePosts.count { normalizedProblemStatus(it.statusEnum) == ProblemStatus.OPEN }
    }
    val myInProgressCount = remember(activePosts, currentUserId) {
        activePosts.count {
            normalizedProblemStatus(it.statusEnum) == ProblemStatus.IN_PROGRESS &&
                it.acceptedLabourId == currentUserId
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(c.canvas)
            .testTag("guest_problems_feed_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Section Header
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Guest Problems",
                    style = MaterialTheme.typography.headlineMedium,
                    color = c.textPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$openCount open • $myInProgressCount in progress by you",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary
                )
            }
        }

        // Status Filter Chips (NO search bar)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("All", "Open", "In Progress").forEach { statusLabel ->
                    val selected = selectedStatusFilter == statusLabel
                    FilterChip(
                        selected = selected,
                        onClick = { selectedStatusFilter = statusLabel },
                        label = {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = c.brandPrimary,
                            selectedLabelColor = c.onBrandPrimary,
                            containerColor = c.surface,
                            labelColor = c.textPrimary
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("problem_status_filter_${statusLabel.lowercase().replace(" ", "_")}")
                    )
                }
            }
        }

        // Category Filter Chips (NO search bar)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                (listOf("All") + BharatConstants.PROBLEM_CATEGORIES).forEach { cat ->
                    val selected = selectedCategory == cat
                    FilterChip(
                        selected = selected,
                        onClick = { selectedCategory = cat },
                        label = {
                            Text(
                                text = cat,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = c.accentContainer,
                            selectedLabelColor = c.onAccentContainer,
                            containerColor = c.surface,
                            labelColor = c.textSecondary
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("problem_category_chip_${cat.lowercase().replace(" ", "_")}")
                    )
                }
            }
        }

        if (visiblePosts.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.Handyman,
                    title = "No guest problems found",
                    subtitle = if (selectedStatusFilter == "All" && selectedCategory == "All") {
                        "When guest users post problems, they will appear here right away."
                    } else {
                        "Try switching the status or category filter above."
                    },
                    actionLabel = if (selectedStatusFilter != "All" || selectedCategory != "All") "Show All" else null,
                    onAction = {
                        selectedStatusFilter = "All"
                        selectedCategory = "All"
                    }
                )
            }
        } else {
            items(visiblePosts, key = { it.id }) { post ->
                GuestProblemFeedCard(
                    post = post,
                    currentUserId = currentUserId,
                    hasMyPendingOffer = post.id in pendingOfferPostIds,
                    isBusy = isBusy,
                    onOpen = { onOpenPost(post) },
                    onOfferToHelp = { offerDialogPost = post },
                    onMarkWorkDone = { onMarkWorkDone(post) }
                )
            }
        }

        item { Spacer(Modifier.height(76.dp)) }
    }

    val dialogTarget = offerDialogPost
    if (dialogTarget != null) {
        OfferToHelpDialog(
            post = dialogTarget,
            isBusy = isBusy,
            onDismiss = { offerDialogPost = null },
            onSubmit = { msg, price, eta ->
                offerDialogPost = null
                onSubmitSolveRequest(dialogTarget, msg, price, eta)
            }
        )
    }
}

@Composable
private fun OfferToHelpDialog(
    post: ProblemPost,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (message: String, price: String, time: String) -> Unit
) {
    var message by remember(post.id) { mutableStateOf("") }
    var estimatedPrice by remember(post.id) { mutableStateOf("") }
    var estimatedTime by remember(post.id) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Offer to Help", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Send an offer for \"${post.title}\". The guest's phone number and full address will be revealed once they accept your offer.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it },
                    label = { Text("Note to guest") },
                    placeholder = { Text("I have the tools and can help on the requested date.") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("offer_help_message_input")
                )
                OutlinedTextField(
                    value = estimatedPrice,
                    onValueChange = { estimatedPrice = it },
                    label = { Text("Estimated charge (optional)") },
                    placeholder = { Text("e.g., ₹500") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("offer_help_price_input")
                )
                OutlinedTextField(
                    value = estimatedTime,
                    onValueChange = { estimatedTime = it },
                    label = { Text("Estimated time / availability") },
                    placeholder = { Text("e.g., 2 hours • Tomorrow 10 AM") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("offer_help_time_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(
                        message.trim().ifBlank { "I can help solve this problem." },
                        estimatedPrice.trim(),
                        estimatedTime.trim()
                    )
                },
                enabled = !isBusy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("offer_help_submit_button")
            ) {
                Text("Send Offer", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

internal fun normalizedProblemStatus(status: ProblemStatus): ProblemStatus = when (status) {
    ProblemStatus.OPEN, ProblemStatus.REQUESTED -> ProblemStatus.OPEN
    ProblemStatus.IN_PROGRESS -> ProblemStatus.IN_PROGRESS
    ProblemStatus.SOLVED -> ProblemStatus.SOLVED
}

@Composable
private fun GuestProblemFeedCard(
    post: ProblemPost,
    currentUserId: String,
    hasMyPendingOffer: Boolean,
    isBusy: Boolean,
    onOpen: () -> Unit,
    onOfferToHelp: () -> Unit,
    onMarkWorkDone: () -> Unit
) {
    val c = MitrTheme.colors
    val status = normalizedProblemStatus(post.statusEnum)
    val isMineAsSolver = post.acceptedLabourId == currentUserId && currentUserId.isNotBlank()
    val isMyOwnGuestPost = post.guestId == currentUserId && currentUserId.isNotBlank()
    val postedTime = remember(post.createdAt) { formatPostedTime(post.createdAt) }

    val (statusLabel, statusFg, statusBg) = when (status) {
        ProblemStatus.OPEN -> Triple("Open", c.onAccentContainer, c.accentContainer)
        ProblemStatus.IN_PROGRESS -> Triple("In Progress", c.onWarningContainer, c.warningContainer)
        ProblemStatus.SOLVED -> Triple("Solved", c.onSuccessContainer, c.successContainer)
        else -> Triple("Open", c.onAccentContainer, c.accentContainer)
    }

    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(16.dp),
        color = c.surface,
        border = BorderStroke(
            width = if (isMineAsSolver && status == ProblemStatus.IN_PROGRESS) 1.5.dp else 1.dp,
            color = if (isMineAsSolver && status == ProblemStatus.IN_PROGRESS) c.brandPrimary else c.border
        ),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("guest_problem_card_${post.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top row: Status pill + Category + Posted time
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(text = statusLabel, color = statusFg, bgColor = statusBg)
                    if (post.category.isNotBlank()) {
                        Text(
                            text = post.category,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.brandPrimary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = "Posted time",
                        tint = c.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = postedTime,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textSecondary,
                        modifier = Modifier.testTag("problem_posted_time_${post.id}")
                    )
                }
            }

            // Title (18sp SemiBold)
            Text(
                text = post.title,
                style = MaterialTheme.typography.titleMedium,
                color = c.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Description (16sp Regular)
            Text(
                text = post.description,
                style = MaterialTheme.typography.bodyLarge,
                color = c.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            // Optional cover photo/video preview
            if (post.coverMediaUri.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(12.dp))
                ) {
                    ProblemMediaPreview(
                        dataUri = post.coverMediaUri,
                        isVideo = post.coverMediaType.equals("VIDEO", ignoreCase = true),
                        modifier = Modifier.fillMaxSize()
                    )
                    if (post.mediaCount > 1) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color.Black.copy(alpha = 0.65f),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                        ) {
                            Text(
                                text = "+${post.mediaCount - 1} more",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            // Location + Guest name row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = "Location",
                        tint = c.brandPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = buildString {
                            append(post.location.ifBlank { "Area not specified" })
                            if (post.preferredDate.isNotBlank()) append(" • ${post.preferredDate}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (post.guestName.isNotBlank()) {
                    Text(
                        text = "By ${post.guestName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted,
                        maxLines = 1
                    )
                }
            }

            // Action area based on status (Offer -> Guest Accepts -> Helper Work Done -> Guest Marks Solved)
            when (status) {
                ProblemStatus.OPEN -> {
                    if (!isMyOwnGuestPost) {
                        if (hasMyPendingOffer) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = c.accentContainer,
                                modifier = Modifier.fillMaxWidth().testTag("offer_sent_badge_${post.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.HourglassTop, contentDescription = null, tint = c.brandPrimary, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = "Offer Sent • Waiting for guest to accept",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = c.onAccentContainer,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        } else {
                            Button(
                                onClick = onOfferToHelp,
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = c.brandPrimary,
                                    contentColor = c.onBrandPrimary
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("offer_help_button_${post.id}")
                            ) {
                                Icon(Icons.Default.Handshake, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Offer to Help",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                ProblemStatus.IN_PROGRESS -> {
                    if (isMineAsSolver) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = c.accentContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.Engineering, contentDescription = null, tint = c.brandPrimary, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = "Guest accepted your offer • Tap card for phone & full address",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = c.onAccentContainer,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            if (post.workDoneRequested) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = c.successContainer,
                                    modifier = Modifier.fillMaxWidth().testTag("work_done_pending_badge_${post.id}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.CheckCircleOutline, contentDescription = null, tint = c.onSuccessContainer, modifier = Modifier.size(18.dp))
                                        Text(
                                            text = "Work Done sent • Waiting for guest to confirm Solved",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = c.onSuccessContainer,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            } else {
                                Button(
                                    onClick = onMarkWorkDone,
                                    enabled = !isBusy,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = c.success,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("work_done_button_${post.id}")
                                ) {
                                    Icon(Icons.Default.TaskAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Work done",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.warningContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.HourglassTop, contentDescription = null, tint = c.onWarningContainer, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "In Progress • Accepted helper: ${post.acceptedLabourName.ifBlank { "a helper" }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.onWarningContainer,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                ProblemStatus.SOLVED -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.successContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Verified, contentDescription = null, tint = c.onSuccessContainer, modifier = Modifier.size(18.dp))
                            Text(
                                text = if (post.acceptedLabourName.isNotBlank()) {
                                    "Solved by ${post.acceptedLabourName}"
                                } else {
                                    "Problem Solved"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = c.onSuccessContainer,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                else -> Unit
            }
        }
    }
}

/**
 * Full-screen Problem Detail page used identically by Guest (owner), Labourer, and Contractor.
 */
@Composable
fun ProblemDetailScreen(
    role: UserRole,
    currentUserId: String,
    post: ProblemPost,
    mediaItems: List<PostMedia>,
    solveRequestsForPost: List<SolveRequest>,
    privateContact: ProblemPrivateContact? = null,
    hasMyPendingOffer: Boolean = false,
    isBusy: Boolean = false,
    onBack: () -> Unit,
    onEditPost: () -> Unit = {},
    onDeletePost: () -> Unit = {},
    onMarkWorkDone: () -> Unit = {},
    onSubmitSolveRequest: (message: String, price: String, time: String) -> Unit = { _, _, _ -> },
    onAcceptRequest: (SolveRequest) -> Unit = {},
    onDeclineRequest: (SolveRequest) -> Unit = {},
    onMarkSolved: () -> Unit = {}
) {
    BackHandler { onBack() }
    val c = MitrTheme.colors
    val context = LocalContext.current
    var fullscreenMedia by remember { mutableStateOf<PostMedia?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showOfferDialog by remember { mutableStateOf(false) }

    val status = normalizedProblemStatus(post.statusEnum)
    val isGuestOwner = GuestProblemPolicy.canDeleteProblem(post, currentUserId)
    val isSolverRole = role == UserRole.LABOUR || role == UserRole.CONTRACTOR
    val isAssignedSolver = post.acceptedLabourId == currentUserId && currentUserId.isNotBlank()
    val canSeePrivateContact = GuestProblemPolicy.canSeeGuestPrivateContact(post, currentUserId)
    val postedTime = remember(post.createdAt) { formatPostedTime(post.createdAt) }
    val pendingOffers = remember(solveRequestsForPost) {
        solveRequestsForPost.filter { it.statusEnum == SolveRequestStatus.PENDING }
    }

    val (statusLabel, statusFg, statusBg) = when (status) {
        ProblemStatus.OPEN -> Triple("Open", c.onAccentContainer, c.accentContainer)
        ProblemStatus.IN_PROGRESS -> Triple("In Progress", c.onWarningContainer, c.warningContainer)
        ProblemStatus.SOLVED -> Triple("Solved", c.onSuccessContainer, c.successContainer)
        else -> Triple("Open", c.onAccentContainer, c.accentContainer)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.canvas)
            .navigationBarsPadding()
            .testTag("problem_detail_screen")
    ) {
        BharatTopHeader(
            title = "Problem Details",
            subtitle = "${post.category} • $statusLabel",
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("problem_detail_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = c.headerText)
                }
            },
            trailingContent = {
                if (isGuestOwner && status != ProblemStatus.SOLVED) {
                    IconButton(onClick = onEditPost, modifier = Modifier.testTag("detail_edit_post_button")) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit post", tint = c.headerText)
                    }
                    IconButton(onClick = { showDeleteConfirm = true }, modifier = Modifier.testTag("detail_delete_post_button")) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete post", tint = c.headerText)
                    }
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Core problem card
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.surface,
                    border = BorderStroke(1.dp, c.border),
                    shadowElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill(statusLabel, statusFg, statusBg)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Schedule, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
                                Text(postedTime, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                            }
                        }

                        Text(
                            text = post.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = c.textPrimary,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = post.description,
                            style = MaterialTheme.typography.bodyLarge,
                            color = c.textPrimary
                        )

                        HorizontalDivider(color = c.divider)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.LocationOn, contentDescription = null, tint = c.brandPrimary, modifier = Modifier.size(18.dp))
                            Text(
                                text = post.location.ifBlank { "Area not specified" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = c.textSecondary
                            )
                        }

                        if (post.preferredDate.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.CalendarToday, contentDescription = null, tint = c.brandPrimary, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "Preferred date: ${post.preferredDate}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.textSecondary
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.Person, contentDescription = null, tint = c.brandPrimary, modifier = Modifier.size(18.dp))
                            Text(
                                text = "Posted by ${post.guestName.ifBlank { "Guest User" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.textSecondary
                            )
                        }
                    }
                }
            }

            // Private Guest Phone & Full Address Card (ONLY visible to Guest owner or Accepted Helper)
            item {
                if (canSeePrivateContact && privateContact != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = c.surface,
                        border = BorderStroke(1.dp, c.brandPrimary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth().testTag("guest_private_contact_card")
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = c.brandPrimary, modifier = Modifier.size(20.dp))
                                Text(
                                    text = "Guest Contact & Full Address",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = c.textPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (privateContact.guestFullAddress.isNotBlank()) {
                                Text(
                                    text = "Address: ${privateContact.guestFullAddress}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.textPrimary
                                )
                            }
                            if (privateContact.guestPhone.isNotBlank()) {
                                Text(
                                    text = "Phone: ${privateContact.guestPhone}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (isAssignedSolver) {
                                    OutlinedButton(
                                        onClick = { IntentAndPdfUtils.openDialer(context, privateContact.guestPhone) },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("detail_call_guest_button")
                                    ) {
                                        Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Call Guest", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                } else if (!isGuestOwner) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.surfaceVariant,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth().testTag("guest_private_contact_locked_card")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
                            Text(
                                text = "Guest phone number and full address are hidden until the guest accepts your offer to help.",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.textSecondary
                            )
                        }
                    }
                }
            }

            // Photos & Videos gallery
            if (mediaItems.isNotEmpty() || post.coverMediaUri.isNotBlank()) {
                item {
                    val displayList = if (mediaItems.isNotEmpty()) {
                        mediaItems
                    } else {
                        listOf(
                            PostMedia(
                                id = "cover",
                                postId = post.id,
                                mediaType = post.coverMediaType.ifBlank { "IMAGE" },
                                dataUri = post.coverMediaUri
                            )
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Photos & Videos (${displayList.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = c.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(displayList, key = { it.id }) { m ->
                                Box(
                                    modifier = Modifier
                                        .size(width = 210.dp, height = 160.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { fullscreenMedia = m }
                                ) {
                                    ProblemMediaPreview(
                                        dataUri = if (m.mediaType.equals("VIDEO", true) && m.thumbnailDataUri.isNotBlank()) {
                                            m.thumbnailDataUri
                                        } else {
                                            m.dataUri
                                        },
                                        isVideo = m.mediaType.equals("VIDEO", ignoreCase = true),
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Guest Owner: Pending Helper Offers on Detail Screen
            if (isGuestOwner && pendingOffers.isNotEmpty() && status == ProblemStatus.OPEN) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = c.surface,
                        border = BorderStroke(1.dp, c.brandPrimary.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "Offers to Help (${pendingOffers.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = c.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            pendingOffers.forEach { req ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = c.surfaceVariant,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "${req.labourName} • ${req.labourOccupation}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = c.textPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (req.message.isNotBlank()) {
                                            Text(req.message, style = MaterialTheme.typography.bodySmall, color = c.textPrimary)
                                        }
                                        val est = listOfNotNull(
                                            req.estimatedPrice.takeIf { it.isNotBlank() }?.let { "Price: $it" },
                                            req.estimatedTime.takeIf { it.isNotBlank() }?.let { "Time: $it" }
                                        ).joinToString(" • ")
                                        if (est.isNotBlank()) {
                                            Text(est, style = MaterialTheme.typography.labelMedium, color = c.brandPrimary, fontWeight = FontWeight.SemiBold)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                            Button(
                                                onClick = { onAcceptRequest(req) },
                                                enabled = !isBusy,
                                                colors = ButtonDefaults.buttonColors(containerColor = c.success, contentColor = Color.White),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.weight(1f).height(48.dp).testTag("detail_accept_req_${req.id}")
                                            ) {
                                                Text("Accept Helper", fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(
                                                onClick = { onDeclineRequest(req) },
                                                enabled = !isBusy,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.weight(1f).height(48.dp).testTag("detail_decline_req_${req.id}")
                                            ) {
                                                Text("Decline", color = c.error, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Solver Status & Action Card (In Progress / Solved)
            if (status == ProblemStatus.IN_PROGRESS || status == ProblemStatus.SOLVED) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (status == ProblemStatus.SOLVED) c.successContainer else c.warningContainer,
                        border = BorderStroke(
                            1.dp,
                            if (status == ProblemStatus.SOLVED) c.success else c.warning
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = if (status == ProblemStatus.SOLVED) {
                                    "Solved by ${post.acceptedLabourName.ifBlank { "Helper" }}"
                                } else if (isAssignedSolver) {
                                    "You are the accepted helper"
                                } else {
                                    "In Progress • Accepted helper: ${post.acceptedLabourName.ifBlank { "Helper" }}"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = if (status == ProblemStatus.SOLVED) c.onSuccessContainer else c.onWarningContainer,
                                fontWeight = FontWeight.SemiBold
                            )

                            if (isGuestOwner && post.acceptedLabourPhone.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { IntentAndPdfUtils.openDialer(context, post.acceptedLabourPhone) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth().height(48.dp)
                                ) {
                                    Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Call ${post.acceptedLabourName}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            if (status == ProblemStatus.IN_PROGRESS) {
                                // Helper action: "Work done" (asks Guest to confirm; NEVER marks Solved)
                                if (GuestProblemPolicy.canMarkWorkDone(post, currentUserId)) {
                                    if (post.workDoneRequested) {
                                        Text(
                                            text = "Work Done sent — waiting for the guest to confirm and mark Solved.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = c.onWarningContainer,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    } else {
                                        Button(
                                            onClick = onMarkWorkDone,
                                            enabled = !isBusy,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = c.success,
                                                contentColor = Color.White
                                            ),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("detail_work_done_button")
                                        ) {
                                            Icon(Icons.Default.TaskAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Work done", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                // Guest-ONLY action: Mark as Solved
                                if (GuestProblemPolicy.canMarkSolved(post, currentUserId)) {
                                    if (post.workDoneRequested) {
                                        Text(
                                            text = "${post.acceptedLabourName.ifBlank { "Your helper" }} marked Work Done. Please confirm if the problem is solved.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = c.onWarningContainer,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Button(
                                        onClick = onMarkSolved,
                                        enabled = !isBusy,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = c.success,
                                            contentColor = Color.White
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("detail_mark_solved_button")
                                    ) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = if (post.workDoneRequested) "Confirm & Mark Solved" else "Mark as Solved",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Primary Offer to Help Action for Labourer or Contractor on an Open Problem
            if (isSolverRole && post.guestId != currentUserId && status == ProblemStatus.OPEN) {
                item {
                    if (hasMyPendingOffer) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.accentContainer,
                            modifier = Modifier.fillMaxWidth().testTag("detail_offer_sent_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.HourglassTop, contentDescription = null, tint = c.brandPrimary)
                                Text(
                                    text = "Your offer to help has been sent. Waiting for the guest to accept.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.onAccentContainer,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        Button(
                            onClick = { showOfferDialog = true },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.brandPrimary,
                                contentColor = c.onBrandPrimary
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("detail_offer_help_button")
                        ) {
                            Icon(Icons.Default.Handshake, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Offer to Help",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(48.dp)) }
        }
    }

    val activeMedia = fullscreenMedia
    if (activeMedia != null) {
        FullscreenProblemMediaDialog(
            media = activeMedia,
            onDismiss = { fullscreenMedia = null }
        )
    }

    if (showOfferDialog) {
        OfferToHelpDialog(
            post = post,
            isBusy = isBusy,
            onDismiss = { showOfferDialog = false },
            onSubmit = { msg, price, eta ->
                showOfferDialog = false
                onSubmitSolveRequest(msg, price, eta)
            }
        )
    }

    if (showDeleteConfirm) {
        val hasAcceptedHelper = GuestProblemPolicy.shouldNotifyHelperOnDelete(post)
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete this problem?") },
            text = {
                Text(
                    if (hasAcceptedHelper) {
                        "This will permanently delete your problem post and notify your accepted helper (${post.acceptedLabourName.ifBlank { "helper" }})."
                    } else {
                        "This will permanently remove your problem post."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeletePost()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = Color.White)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Compatibility helper retained for Labour's Profile sub-tab showing problems taken or requested.
 */
@Composable
fun LabourSentSolveRequestsSection(
    sentRequests: List<SolveRequest>,
    onOpenPostId: (String) -> Unit
) {
    val c = MitrTheme.colors
    if (sentRequests.isEmpty()) {
        EmptyStateCard(
            icon = Icons.Default.Handyman,
            title = "No problem requests yet",
            subtitle = "Open Guest Problems to pick up open guest issues."
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            sentRequests.forEach { req ->
                Surface(
                    onClick = { onOpenPostId(req.postId) },
                    shape = RoundedCornerShape(14.dp),
                    color = c.surface,
                    border = BorderStroke(1.dp, c.border),
                    shadowElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = req.postTitle.ifBlank { "Guest Problem" },
                                style = MaterialTheme.typography.titleSmall,
                                color = c.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(
                                text = req.statusEnum.label,
                                color = c.onAccentContainer,
                                bgColor = c.accentContainer
                            )
                        }
                        if (req.postLocation.isNotBlank()) {
                            Text(req.postLocation, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProblemMediaPreview(
    dataUri: String,
    isVideo: Boolean,
    modifier: Modifier = Modifier
) {
    val c = MitrTheme.colors
    val decodedBitmap = rememberDecodedDataUriBitmap(dataUri)
    Box(
        modifier = modifier.background(c.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        when {
            decodedBitmap != null -> {
                Image(
                    bitmap = decodedBitmap,
                    contentDescription = if (isVideo) "Video preview" else "Problem photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            dataUri.startsWith("http") || dataUri.startsWith("content://") -> {
                AsyncImage(
                    model = dataUri,
                    contentDescription = if (isVideo) "Video preview" else "Problem photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                Icon(
                    imageVector = if (isVideo) Icons.Default.Videocam else Icons.Default.Photo,
                    contentDescription = "Media preview",
                    tint = c.brandPrimary,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
        if (isVideo) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.65f),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play video",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun FullscreenProblemMediaDialog(
    media: PostMedia,
    onDismiss: () -> Unit
) {
    val c = MitrTheme.colors
    val previewUri = if (media.mediaType.equals("VIDEO", ignoreCase = true) && media.thumbnailDataUri.isNotBlank()) {
        media.thumbnailDataUri
    } else {
        media.dataUri
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = media.fileName.ifBlank { "Attached Media" },
                        style = MaterialTheme.typography.titleSmall,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close preview", tint = c.textPrimary)
                    }
                }
                ProblemMediaPreview(
                    dataUri = previewUri,
                    isVideo = media.mediaType.equals("VIDEO", ignoreCase = true),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }
        }
    }
}

