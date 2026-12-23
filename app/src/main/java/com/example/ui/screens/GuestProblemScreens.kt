package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.data.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.util.IntentAndPdfUtils
import com.example.util.LocalPendingMedia
import com.example.util.ProblemMediaUtils
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Decodes a base64 `data:image/...;base64,...` URI into an ImageBitmap safely for Compose preview.
 */
@Composable
fun rememberDecodedDataUriBitmap(dataUri: String): ImageBitmap? {
    return remember(dataUri) {
        if (dataUri.isBlank() || !dataUri.contains("base64,")) return@remember null
        runCatching {
            val b64 = dataUri.substringAfter("base64,")
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
}

@Composable
fun ProblemStatusBadge(status: ProblemStatus) {
    val c = MitrTheme.colors
    val (label, fg, bg) = when (status) {
        ProblemStatus.OPEN, ProblemStatus.REQUESTED -> Triple("Open", c.onAccentContainer, c.accentContainer)
        ProblemStatus.IN_PROGRESS -> Triple("In Progress", c.onWarningContainer, c.warningContainer)
        ProblemStatus.SOLVED -> Triple("Solved", c.onSuccessContainer, c.successContainer)
    }
    StatusPill(label, fg, bg)
}

@Composable
fun ProblemUrgencyBadge(urgency: ProblemUrgency) {
    if (urgency == ProblemUrgency.URGENT) {
        StatusPill("Urgent", AbsentRed, AbsentRedLight)
    } else {
        StatusPill("Normal", TextSecondary, CreamSurfaceVariant)
    }
}

/**
 * Guest "My Problems" Screen (replaces Calendar for Guest role).
 * Shows all problems posted by the Guest, incoming solve requests from labourers,
 * Accept / Decline actions, Call Labourer once In Progress, Mark as Solved, Edit & Delete.
 */
@Composable
fun GuestMyProblemsScreen(
    currentUserId: String,
    myPosts: List<ProblemPost>,
    solveRequests: List<SolveRequest>,
    isBusy: Boolean = false,
    onPostProblemClick: () -> Unit,
    onOpenDetail: (ProblemPost) -> Unit,
    onEditPost: (ProblemPost) -> Unit,
    onDeletePost: (ProblemPost) -> Unit,
    onAcceptRequest: (SolveRequest) -> Unit,
    onDeclineRequest: (SolveRequest) -> Unit,
    onMarkSolved: (ProblemPost) -> Unit
) {
    val context = LocalContext.current
    var selectedStatusFilter by remember { mutableStateOf("All") }
    var deleteTarget by remember { mutableStateOf<ProblemPost?>(null) }

    val activePosts = remember(myPosts) {
        myPosts.filter { GuestProblemPolicy.isVisibleInLists(it) }
    }
    val filteredPosts = remember(activePosts, selectedStatusFilter) {
        when (selectedStatusFilter) {
            "Open" -> activePosts.filter { it.statusEnum == ProblemStatus.OPEN || it.statusEnum == ProblemStatus.REQUESTED }
            "In Progress" -> activePosts.filter { it.statusEnum == ProblemStatus.IN_PROGRESS }
            else -> activePosts
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("guest_my_problems_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Primary CTA Card: Post Your Problem
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "My Problems",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "Post home repair or work needs with photos or videos and pick a skilled labourer.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Button(
                        onClick = onPostProblemClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("guest_post_problem_button")
                    ) {
                        Icon(Icons.Default.AddCircleOutline, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Post Your Problem", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
            }
        }

        // Status filter chips (NO search bar; Solved problems are immediately hidden from lists)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val openCount = activePosts.count { it.statusEnum == ProblemStatus.OPEN || it.statusEnum == ProblemStatus.REQUESTED }
                val progressCount = activePosts.count { it.statusEnum == ProblemStatus.IN_PROGRESS }
                val options = listOf(
                    "All" to "All (${activePosts.size})",
                    "Open" to "Open ($openCount)",
                    "In Progress" to "In Progress ($progressCount)"
                )
                options.forEach { (key, label) ->
                    FilterChip(
                        selected = selectedStatusFilter == key,
                        onClick = { selectedStatusFilter = key },
                        label = { Text(label, fontSize = 12.sp) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("guest_problem_filter_${key.lowercase().replace(" ", "_")}")
                    )
                }
            }
        }

        if (filteredPosts.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.BuildCircle,
                    title = if (activePosts.isEmpty()) "No active problems posted" else "No problems in this status",
                    subtitle = if (activePosts.isEmpty()) {
                        "Tap \"Post Your Problem\" above to add a title, details, area, and preferred date. Solved problems are removed from lists automatically."
                    } else {
                        "Switch to All to see your other active problem posts."
                    },
                    modifier = Modifier.testTag("guest_problems_empty_state")
                )
            }
        } else {
            items(filteredPosts, key = { it.id }) { post ->
                val postRequests = remember(solveRequests, post.id) {
                    solveRequests.filter { it.postId == post.id }
                }
                GuestProblemCard(
                    post = post,
                    requests = postRequests,
                    isBusy = isBusy,
                    onOpenDetail = { onOpenDetail(post) },
                    onEdit = { onEditPost(post) },
                    onDelete = { deleteTarget = post },
                    onAccept = onAcceptRequest,
                    onDecline = onDeclineRequest,
                    onCallLabour = { phone -> IntentAndPdfUtils.openDialer(context, phone) },
                    onMarkSolved = { onMarkSolved(post) }
                )
            }
        }

        item { Spacer(Modifier.height(78.dp)) }
    }

    val target = deleteTarget
    if (target != null) {
        val hasAcceptedHelper = GuestProblemPolicy.shouldNotifyHelperOnDelete(target)
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete Problem Post?") },
            text = {
                Text(
                    if (hasAcceptedHelper) {
                        "\"${target.title}\" and its attached photos/videos will be permanently deleted. Your accepted helper (${target.acceptedLabourName.ifBlank { "helper" }}) will be notified."
                    } else {
                        "\"${target.title}\" and its attached photos/videos will be permanently deleted."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTarget = null
                        onDeletePost(target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AbsentRed, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_delete_problem_button")
                ) {
                    Text("Delete", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun GuestProblemCard(
    post: ProblemPost,
    requests: List<SolveRequest>,
    isBusy: Boolean,
    onOpenDetail: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onAccept: (SolveRequest) -> Unit,
    onDecline: (SolveRequest) -> Unit,
    onCallLabour: (String) -> Unit,
    onMarkSolved: () -> Unit
) {
    val coverBitmap = rememberDecodedDataUriBitmap(post.coverMediaUri)
    val pendingRequests = requests.filter { it.statusEnum == SolveRequestStatus.PENDING }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (post.urgencyEnum == ProblemUrgency.URGENT) 1.5.dp else 1.dp,
            color = if (post.urgencyEnum == ProblemUrgency.URGENT) AbsentRed.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("guest_problem_card_${post.id}")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenDetail),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                if (coverBitmap != null || post.mediaCount > 0) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        if (coverBitmap != null) {
                            Image(
                                bitmap = coverBitmap,
                                contentDescription = "Problem media preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = if (post.coverMediaType == "VIDEO") Icons.Default.Videocam else Icons.Default.Photo,
                                contentDescription = "Media attached",
                                tint = MitrNavy,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        if (post.coverMediaType == "VIDEO") {
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.65f),
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Video", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        if (post.mediaCount > 1) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color.Black.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                            ) {
                                Text(
                                    text = "+${post.mediaCount - 1}",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ProblemStatusBadge(post.statusEnum)
                            ProblemUrgencyBadge(post.urgencyEnum)
                        }
                        Text(
                            text = formatPostedTime(post.createdAt),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = post.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append("${post.category} • ${post.location}")
                            if (post.preferredDate.isNotBlank()) append(" • Date: ${post.preferredDate}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = post.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Accepted helper contact & Guest-only Confirm & Mark Solved
            if (post.statusEnum == ProblemStatus.IN_PROGRESS && post.acceptedLabourName.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = IndiaGreenSoft,
                    border = BorderStroke(1.dp, IndiaGreen.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Accepted helper: ${post.acceptedLabourName}",
                            style = MaterialTheme.typography.titleSmall,
                            color = IndiaGreenDark,
                            fontWeight = FontWeight.Bold
                        )
                        if (post.workDoneRequested) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, IndiaGreen),
                                modifier = Modifier.fillMaxWidth().testTag("work_done_confirm_banner_${post.id}")
                            ) {
                                Text(
                                    text = "${post.acceptedLabourName} marked Work Done — please confirm to mark Solved. Solved posts are removed from all lists immediately and permanently deleted after 7 days.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = IndiaGreenDark,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        } else {
                            Text(
                                text = "Your phone & full address are now shared with ${post.acceptedLabourName}. Only you can mark this problem Solved.",
                                style = MaterialTheme.typography.bodySmall,
                                color = IndiaGreenDark
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (post.acceptedLabourPhone.isNotBlank()) {
                                Button(
                                    onClick = { onCallLabour(post.acceptedLabourPhone) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("call_accepted_labour_${post.id}")
                                ) {
                                    Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Call", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                            Button(
                                onClick = onMarkSolved,
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(48.dp).testTag("mark_solved_${post.id}")
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (post.workDoneRequested) "Confirm Solved" else "Mark Solved",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }

            // Pending solve requests from labourers
            if (pendingRequests.isNotEmpty() && post.statusEnum != ProblemStatus.IN_PROGRESS && post.statusEnum != ProblemStatus.SOLVED) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SaffronSoft,
                    border = BorderStroke(1.dp, SaffronPrimary.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Labourer Requests (${pendingRequests.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = NavyHeader,
                            fontWeight = FontWeight.Bold
                        )
                        pendingRequests.forEach { req ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White)
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "${req.labourName} • ${req.labourOccupation}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MitrTextPrimaryLight,
                                    fontWeight = FontWeight.Bold
                                )
                                if (req.message.isNotBlank()) {
                                    Text(req.message, style = MaterialTheme.typography.bodySmall, color = MitrTextPrimaryLight)
                                }
                                val est = listOfNotNull(
                                    req.estimatedPrice.takeIf { it.isNotBlank() }?.let { "Price: $it" },
                                    req.estimatedTime.takeIf { it.isNotBlank() }?.let { "Time: $it" }
                                ).joinToString(" • ")
                                if (est.isNotBlank()) {
                                    Text(est, style = MaterialTheme.typography.labelMedium, color = MitrOrangeDeep, fontWeight = FontWeight.SemiBold)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = { onAccept(req) },
                                        enabled = !isBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).height(48.dp).testTag("accept_solve_req_${req.id}")
                                    ) {
                                        Text("Accept", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = { onDecline(req) },
                                        enabled = !isBusy,
                                        border = BorderStroke(1.dp, AbsentRed),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).height(48.dp).testTag("decline_solve_req_${req.id}")
                                    ) {
                                        Text("Decline", color = AbsentRed, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))

            // Footer actions: View / Edit / Delete
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onOpenDetail,
                    modifier = Modifier.heightIn(min = 44.dp).testTag("view_problem_${post.id}")
                ) {
                    Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("View Details")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = onEdit,
                        enabled = !isBusy && post.statusEnum != ProblemStatus.SOLVED,
                        modifier = Modifier.heightIn(min = 44.dp).testTag("edit_problem_${post.id}")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Edit")
                    }
                    TextButton(
                        onClick = onDelete,
                        enabled = !isBusy,
                        modifier = Modifier.heightIn(min = 44.dp).testTag("delete_problem_${post.id}")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = AbsentRed, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Delete", color = AbsentRed)
                    }
                }
            }
        }
    }
}

/**
 * Create / Edit Problem Post screen for Guests.
 * Supports Title, Description, Category, Location/Area, Urgency (Normal/Urgent),
 * and up to 5 Photos or Videos via Android Photo Picker or Camera (with runtime CAMERA permission),
 * thumbnail previews, remove button, compression, validation, and live upload progress bar.
 */
@Composable
fun CreateOrEditProblemScreen(
    existingPost: ProblemPost? = null,
    existingMedia: List<PostMedia> = emptyList(),
    existingPrivateContact: ProblemPrivateContact? = null,
    defaultLocation: String = "",
    defaultPhone: String = "",
    defaultFullAddress: String = "",
    isUploading: Boolean = false,
    uploadProgress: Float = 0f,
    onSubmitCreate: (
        title: String,
        description: String,
        category: String,
        location: String,
        preferredDate: String,
        guestPhone: String,
        guestFullAddress: String,
        urgency: ProblemUrgency,
        preparedMedia: List<PostMedia>
    ) -> Unit,
    onSubmitEdit: (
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
        removedMediaIds: List<String>
    ) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(enabled = !isUploading) { onBack() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val todayIso = remember {
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    }
    val tomorrowIso = remember {
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date(System.currentTimeMillis() + 86_400_000L))
    }

    var title by remember(existingPost?.id) { mutableStateOf(existingPost?.title.orEmpty()) }
    var description by remember(existingPost?.id) { mutableStateOf(existingPost?.description.orEmpty()) }
    var category by remember(existingPost?.id) { mutableStateOf(existingPost?.category?.ifBlank { "Plumbing" } ?: "Plumbing") }
    var location by remember(existingPost?.id) { mutableStateOf(existingPost?.location?.ifBlank { defaultLocation } ?: defaultLocation) }
    var preferredDate by remember(existingPost?.id) {
        mutableStateOf(existingPost?.preferredDate?.ifBlank { todayIso } ?: todayIso)
    }
    var guestPhone by remember(existingPost?.id, existingPrivateContact?.guestPhone) {
        mutableStateOf(
            existingPrivateContact?.guestPhone?.ifBlank { defaultPhone } ?: defaultPhone
        )
    }
    var guestFullAddress by remember(existingPost?.id, existingPrivateContact?.guestFullAddress) {
        mutableStateOf(
            existingPrivateContact?.guestFullAddress?.ifBlank { defaultFullAddress } ?: defaultFullAddress
        )
    }
    var urgency by remember(existingPost?.id) { mutableStateOf(existingPost?.urgencyEnum ?: ProblemUrgency.NORMAL) }

    val attachedMedia = remember(existingPost?.id) {
        mutableStateListOf<LocalPendingMedia>().apply {
            existingMedia.forEach { m ->
                add(
                    LocalPendingMedia(
                        localId = m.id,
                        existingMediaId = m.id,
                        mediaType = m.mediaType,
                        mimeType = m.mimeType,
                        fileName = m.fileName.ifBlank { if (m.mediaType == "VIDEO") "Video" else "Photo" },
                        previewDataUri = if (m.mediaType == "VIDEO") m.thumbnailDataUri else m.dataUri,
                        existingDataUri = m.dataUri,
                        sizeBytes = m.sizeBytes,
                        durationMs = m.durationMs
                    )
                )
            }
        }
    }
    LaunchedEffect(existingMedia) {
        if (existingPost != null && attachedMedia.isEmpty() && existingMedia.isNotEmpty()) {
            existingMedia.forEach { m ->
                attachedMedia.add(
                    LocalPendingMedia(
                        localId = m.id,
                        existingMediaId = m.id,
                        mediaType = m.mediaType,
                        mimeType = m.mimeType,
                        fileName = m.fileName.ifBlank { if (m.mediaType == "VIDEO") "Video" else "Photo" },
                        previewDataUri = if (m.mediaType == "VIDEO") m.thumbnailDataUri else m.dataUri,
                        existingDataUri = m.dataUri,
                        sizeBytes = m.sizeBytes,
                        durationMs = m.durationMs
                    )
                )
            }
        }
    }

    var localError by remember { mutableStateOf<String?>(null) }
    var isCompressingLocal by remember { mutableStateOf(false) }
    var localCompressProgress by remember { mutableFloatStateOf(0f) }

    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraAction by remember { mutableStateOf<String?>(null) } // "PHOTO" or "VIDEO"

    fun addValidatedUri(uri: Uri, forcedVideo: Boolean = false) {
        if (attachedMedia.size >= BharatConstants.MAX_PROBLEM_MEDIA_COUNT) {
            localError = "You can attach up to ${BharatConstants.MAX_PROBLEM_MEDIA_COUNT} photos or videos."
            return
        }
        scope.launch {
            localError = null
            ProblemMediaUtils.inspectSelectedMedia(context, uri, forcedVideo)
                .onSuccess { item ->
                    if (attachedMedia.size < BharatConstants.MAX_PROBLEM_MEDIA_COUNT) {
                        attachedMedia.add(item)
                    }
                }
                .onFailure { err ->
                    localError = err.message ?: "Unable to attach selected file."
                }
        }
    }

    // Zero-permission Android Photo Picker (images + videos, up to 5)
    val galleryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(BharatConstants.MAX_PROBLEM_MEDIA_COUNT)
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val remaining = BharatConstants.MAX_PROBLEM_MEDIA_COUNT - attachedMedia.size
        if (uris.size > remaining) {
            localError = "Only $remaining more file(s) allowed (max ${BharatConstants.MAX_PROBLEM_MEDIA_COUNT})."
        }
        uris.take(remaining.coerceAtLeast(0)).forEach { uri ->
            addValidatedUri(uri, forcedVideo = false)
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            addValidatedUri(uri, forcedVideo = false)
        }
        pendingCameraUri = null
    }

    val captureVideoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val uri = res.data?.data ?: pendingCameraUri
        if (res.resultCode == Activity.RESULT_OK && uri != null) {
            addValidatedUri(uri, forcedVideo = true)
        }
        pendingCameraUri = null
    }

    fun launchCameraPhoto() {
        val uri = ProblemMediaUtils.createCameraImageUri(context)
        pendingCameraUri = uri
        takePictureLauncher.launch(uri)
    }

    fun launchCameraVideo() {
        val uri = ProblemMediaUtils.createCameraVideoUri(context)
        pendingCameraUri = uri
        val intent = Intent(MediaStore.ACTION_VIDEO_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 0) // compact mobile bitrate so video uploads fast
            putExtra(MediaStore.EXTRA_DURATION_LIMIT, 15)
            putExtra(MediaStore.EXTRA_SIZE_LIMIT, BharatConstants.MAX_UPLOAD_VIDEO_BYTES.toLong())
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { captureVideoLauncher.launch(intent) }.onFailure {
            localError = "No camera app available for recording video."
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            when (pendingCameraAction) {
                "PHOTO" -> launchCameraPhoto()
                "VIDEO" -> launchCameraVideo()
            }
        } else {
            localError = "Camera permission is required to take a photo or record a video. You can also choose files from Gallery."
        }
        pendingCameraAction = null
    }

    fun requestCameraAndRun(action: String) {
        if (attachedMedia.size >= BharatConstants.MAX_PROBLEM_MEDIA_COUNT) {
            localError = "Maximum ${BharatConstants.MAX_PROBLEM_MEDIA_COUNT} files attached. Remove one to add another."
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            if (action == "PHOTO") launchCameraPhoto() else launchCameraVideo()
        } else {
            pendingCameraAction = action
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val busy = isUploading || isCompressingLocal
    val effectiveProgress = if (isCompressingLocal) localCompressProgress * 0.45f else (0.45f + uploadProgress * 0.55f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .testTag("create_edit_problem_screen")
    ) {
        BharatTopHeader(
            title = if (existingPost == null) "Post Your Problem" else "Edit Problem",
            subtitle = "Add details & up to 5 photos or short videos",
            navigationIcon = {
                IconButton(onClick = { if (!busy) onBack() }, modifier = Modifier.testTag("problem_form_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val activeLocalError = localError
            if (activeLocalError != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AbsentRedLight,
                    border = BorderStroke(1.dp, AbsentRed),
                    modifier = Modifier.fillMaxWidth().testTag("problem_form_error_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = AbsentRed)
                        Text(activeLocalError, style = MaterialTheme.typography.bodySmall, color = AbsentRed, modifier = Modifier.weight(1f))
                    }
                }
            }

            // Title
            OutlinedTextField(
                value = title,
                onValueChange = { title = it; localError = null },
                label = { Text("Problem Title *") },
                placeholder = { Text("e.g., Kitchen sink pipe leaking badly") },
                singleLine = true,
                enabled = !busy,
                colors = mitrTextFieldColors(),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("problem_title_input")
            )

            // Description
            OutlinedTextField(
                value = description,
                onValueChange = { description = it; localError = null },
                label = { Text("Describe the Problem *") },
                placeholder = { Text("Explain what needs fixing, preferred timing, or tools needed...") },
                minLines = 3,
                maxLines = 6,
                enabled = !busy,
                colors = mitrTextFieldColors(),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("problem_description_input")
            )

            // Category Chips
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Category *", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BharatConstants.PROBLEM_CATEGORIES.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { if (!busy) category = cat },
                            label = { Text(cat, fontSize = 12.sp) },
                            modifier = Modifier.testTag("problem_cat_${cat.lowercase().replace(" ", "_")}")
                        )
                    }
                }
            }

            // Location / Area (Public)
            OutlinedTextField(
                value = location,
                onValueChange = { location = it; localError = null },
                label = { Text("Area / Locality (Public) *") },
                placeholder = { Text("e.g., Indiranagar, Bengaluru") },
                leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null, tint = MitrNavy) },
                singleLine = true,
                enabled = !busy,
                colors = mitrTextFieldColors(),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("problem_location_input")
            )

            // Preferred Date (Required)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = preferredDate,
                    onValueChange = { preferredDate = it; localError = null },
                    label = { Text("Preferred Date (YYYY-MM-DD) *") },
                    placeholder = { Text(todayIso) },
                    leadingIcon = { Icon(Icons.Default.CalendarToday, contentDescription = null, tint = MitrNavy) },
                    singleLine = true,
                    enabled = !busy,
                    colors = mitrTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("problem_date_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = preferredDate == todayIso,
                        onClick = { if (!busy) preferredDate = todayIso },
                        label = { Text("Today ($todayIso)", fontSize = 12.sp) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("problem_date_today_chip")
                    )
                    FilterChip(
                        selected = preferredDate == tomorrowIso,
                        onClick = { if (!busy) preferredDate = tomorrowIso },
                        label = { Text("Tomorrow ($tomorrowIso)", fontSize = 12.sp) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("problem_date_tomorrow_chip")
                    )
                }
            }

            // Private Contact Details (Revealed ONLY after Guest accepts a helper)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = MitrNavy, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Private Contact (Shared Only After You Accept)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Labourers and contractors cannot see your phone number or full address until you accept their offer to help.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = guestPhone,
                        onValueChange = { guestPhone = it; localError = null },
                        label = { Text("Your Phone Number (Private) *") },
                        placeholder = { Text("10-digit mobile number") },
                        leadingIcon = { Icon(Icons.Default.Phone, contentDescription = null, tint = MitrNavy) },
                        singleLine = true,
                        enabled = !busy,
                        colors = mitrTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("problem_private_phone_input")
                    )
                    OutlinedTextField(
                        value = guestFullAddress,
                        onValueChange = { guestFullAddress = it; localError = null },
                        label = { Text("Full Address / Landmark (Private) *") },
                        placeholder = { Text("House/Flat no., street, landmark") },
                        leadingIcon = { Icon(Icons.Default.Home, contentDescription = null, tint = MitrNavy) },
                        minLines = 2,
                        maxLines = 3,
                        enabled = !busy,
                        colors = mitrTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("problem_private_address_input")
                    )
                }
            }

            // Urgency (Normal / Urgent)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Urgency", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProblemUrgency.entries.forEach { u ->
                        val active = urgency == u
                        FilterChip(
                            selected = active,
                            onClick = { if (!busy) urgency = u },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (u == ProblemUrgency.URGENT) Icons.Default.PriorityHigh else Icons.Default.Schedule,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            label = { Text(u.label, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = if (u == ProblemUrgency.URGENT) AbsentRed else MitrNavy,
                                selectedLabelColor = Color.White,
                                selectedLeadingIconColor = Color.White
                            ),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("problem_urgency_${u.name.lowercase()}")
                        )
                    }
                }
            }

            // Photos / Videos (up to 5 files, Camera or Gallery)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Photos / Videos (${attachedMedia.size}/${BharatConstants.MAX_PROBLEM_MEDIA_COUNT})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Optional • Compressed automatically",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (attachedMedia.size >= BharatConstants.MAX_PROBLEM_MEDIA_COUNT) {
                                    localError = "Maximum ${BharatConstants.MAX_PROBLEM_MEDIA_COUNT} files allowed."
                                } else {
                                    galleryPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                    )
                                }
                            },
                            enabled = !busy && attachedMedia.size < BharatConstants.MAX_PROBLEM_MEDIA_COUNT,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("problem_pick_gallery_button")
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Gallery", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { requestCameraAndRun("PHOTO") },
                            enabled = !busy && attachedMedia.size < BharatConstants.MAX_PROBLEM_MEDIA_COUNT,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("problem_camera_photo_button")
                        ) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Photo", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { requestCameraAndRun("VIDEO") },
                            enabled = !busy && attachedMedia.size < BharatConstants.MAX_PROBLEM_MEDIA_COUNT,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("problem_camera_video_button")
                        ) {
                            Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Video", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Preview Strip before posting with Remove button
                    if (attachedMedia.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            attachedMedia.forEachIndexed { idx, item ->
                                val thumb = rememberDecodedDataUriBitmap(item.previewDataUri)
                                Box(
                                    modifier = Modifier
                                        .size(width = 104.dp, height = 104.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .testTag("problem_media_preview_$idx")
                                ) {
                                    if (thumb != null) {
                                        Image(
                                            bitmap = thumb,
                                            contentDescription = item.fileName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (item.mediaType == "VIDEO") Icons.Default.Videocam else Icons.Default.Photo,
                                                contentDescription = item.fileName,
                                                tint = MitrNavy,
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                    }

                                    // Video / Photo badge
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = Color.Black.copy(alpha = 0.7f),
                                        modifier = Modifier.align(Alignment.BottomStart).padding(5.dp)
                                    ) {
                                        Text(
                                            text = if (item.mediaType == "VIDEO") "VIDEO" else "PHOTO",
                                            color = Color.White,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                        )
                                    }

                                    // Remove file button (48.dp touch target)
                                    IconButton(
                                        onClick = { if (!busy) attachedMedia.removeAt(idx) },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .testTag("remove_media_$idx")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.72f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = "Remove file",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Live Upload Progress Indicator
            if (busy) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MitrOrangeSoft,
                    border = BorderStroke(1.dp, MitrOrangeDeep),
                    modifier = Modifier.fillMaxWidth().testTag("problem_upload_progress_card")
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (isCompressingLocal) "Compressing media..." else "Uploading problem...",
                                style = MaterialTheme.typography.labelLarge,
                                color = MitrTextPrimaryLight,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${(effectiveProgress.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                                style = MaterialTheme.typography.labelLarge,
                                color = MitrOrangeDeep,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { effectiveProgress.coerceIn(0.05f, 1f) },
                            color = MitrOrangeDeep,
                            trackColor = Color.White,
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                        )
                    }
                }
            }

            // Submit Button
            Button(
                onClick = {
                    val cleanTitle = title.trim()
                    val cleanDesc = description.trim()
                    val cleanLoc = location.trim()
                    val cleanDate = preferredDate.trim()
                    val cleanPhone = guestPhone.trim()
                    val cleanAddress = guestFullAddress.trim()
                    if (cleanTitle.isBlank()) {
                        localError = "Please enter a problem title."
                        return@Button
                    }
                    if (cleanDesc.isBlank()) {
                        localError = "Please enter a problem description."
                        return@Button
                    }
                    if (cleanLoc.isBlank()) {
                        localError = "Please enter your area / locality."
                        return@Button
                    }
                    if (cleanDate.isBlank()) {
                        localError = "Please select or enter a preferred date."
                        return@Button
                    }
                    if (cleanPhone.filter { it.isDigit() }.length < 10) {
                        localError = "Please enter a valid 10-digit private phone number."
                        return@Button
                    }
                    if (cleanAddress.isBlank()) {
                        localError = "Please enter your full address (shared only after you accept a helper)."
                        return@Button
                    }
                    scope.launch {
                        localError = null
                        isCompressingLocal = true
                        localCompressProgress = 0.05f
                        val prepared = mutableListOf<PostMedia>()
                        val total = attachedMedia.size.coerceAtLeast(1)
                        var failedMsg: String? = null
                        attachedMedia.forEachIndexed { idx, item ->
                            if (failedMsg != null) return@forEachIndexed
                            ProblemMediaUtils.prepareMediaForUpload(
                                context = context,
                                pending = item,
                                postId = existingPost?.id.orEmpty(),
                                ownerId = existingPost?.guestId.orEmpty(),
                                orderIndex = idx
                            ).onSuccess { m ->
                                prepared.add(m)
                                localCompressProgress = (idx + 1).toFloat() / total.toFloat()
                            }.onFailure { err ->
                                failedMsg = err.message ?: "Failed to prepare media file."
                            }
                        }
                        isCompressingLocal = false
                        if (failedMsg != null) {
                            localError = failedMsg
                            return@launch
                        }
                        if (existingPost == null) {
                            onSubmitCreate(
                                cleanTitle,
                                cleanDesc,
                                category,
                                cleanLoc,
                                cleanDate,
                                cleanPhone,
                                cleanAddress,
                                urgency,
                                prepared
                            )
                        } else {
                            val retainedIds = attachedMedia.mapNotNull { it.existingMediaId }.toSet()
                            val removedIds = existingMedia.map { it.id }.filter { it !in retainedIds }
                            val retained = prepared.filter { it.id.isNotBlank() && it.id in retainedIds }
                            val newlyAdded = prepared.filter { it.id.isBlank() || it.id !in retainedIds }
                            onSubmitEdit(
                                existingPost,
                                cleanTitle,
                                cleanDesc,
                                category,
                                cleanLoc,
                                cleanDate,
                                cleanPhone,
                                cleanAddress,
                                urgency,
                                retained,
                                newlyAdded,
                                removedIds
                            )
                        }
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("submit_problem_button")
            ) {
                Icon(Icons.Default.Send, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (existingPost == null) "Post Problem" else "Save Changes",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 16.sp
                )
            }

            Spacer(Modifier.height(40.dp))
        }
    }
}
