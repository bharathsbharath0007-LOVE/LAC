package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.*
import com.example.ui.components.*
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.*
import com.example.util.IntentAndPdfUtils
import com.example.util.encodeProfilePhotoToDataUri
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KycVerificationScreen(
    account: UserAccount,
    onSubmitKyc: (String, String, String, String, () -> Unit) -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var idType by remember { mutableStateOf(account.kycIdType.ifBlank { "Aadhaar Card" }) }
    var idNumber by remember { mutableStateOf("") }
    var dob by remember { mutableStateOf(account.dateOfBirth.ifBlank { "1995-01-01" }) }
    var selfieUri by remember { mutableStateOf(account.kycSelfieUri) }
    var isSubmitting by remember { mutableStateOf(false) }

    val selfiePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val encoded = encodeProfilePhotoToDataUri(context, uri)
                if (encoded != null) selfieUri = encoded
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(CreamBackground),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Government KYC Verification", style = MaterialTheme.typography.headlineSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
                Text("Required for [India] compliance. Verify ID & live selfie before posting or joining jobs.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
        }

        item {
            val statusColor = when (account.kycStatus) {
                "VERIFIED" -> IndiaGreen
                "REJECTED", "SUSPENDED" -> AbsentRed
                else -> SaffronDark
            }
            val statusBg = when (account.kycStatus) {
                "VERIFIED" -> IndiaGreenLight
                "REJECTED", "SUSPENDED" -> AbsentRedLight
                else -> SaffronLight
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = statusBg,
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            imageVector = when (account.kycStatus) {
                                "VERIFIED" -> Icons.Default.Verified
                                "REJECTED", "SUSPENDED" -> Icons.Default.Error
                                else -> Icons.Default.HourglassEmpty
                            },
                            contentDescription = null,
                            tint = statusColor
                        )
                        Text(
                            text = "KYC Status: ${account.kycStatus}",
                            style = MaterialTheme.typography.titleMedium,
                            color = statusColor,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (account.kycStatus == "REJECTED" && account.kycRejectReason.isNotBlank()) {
                        Text("Reason: ${account.kycRejectReason}", style = MaterialTheme.typography.bodySmall, color = AbsentRed)
                    }
                    if (account.kycStatus == "PENDING") {
                        Text("Submit your ID details below to complete instant verification.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CreamSurface,
                border = BorderStroke(1.dp, CreamBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Submit / Resubmit KYC Details", style = MaterialTheme.typography.titleMedium, color = NavyHeader, fontWeight = FontWeight.Bold)

                    OutlinedTextField(
                        value = idType,
                        onValueChange = { idType = it },
                        label = { Text("ID Document Type (e.g., Aadhaar Card, PAN Card)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = idNumber,
                        onValueChange = { idNumber = it },
                        label = { Text("Government ID Number") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("kyc_id_input")
                    )

                    OutlinedTextField(
                        value = dob,
                        onValueChange = { dob = it },
                        label = { Text("Date of Birth (YYYY-MM-DD — must be 18+)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("kyc_dob_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (selfieUri.isBlank()) "Live Selfie: Not attached" else "Live Selfie Attached",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (selfieUri.isBlank()) AbsentRed else IndiaGreenDark
                        )
                        OutlinedButton(
                            onClick = { selfiePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            modifier = Modifier.testTag("kyc_selfie_button")
                        ) {
                            Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Upload Selfie")
                        }
                    }

                    Button(
                        onClick = {
                            isSubmitting = true
                            onSubmitKyc(idType, idNumber, selfieUri, dob) {
                                isSubmitting = false
                            }
                        },
                        enabled = !isSubmitting && idNumber.isNotBlank() && selfieUri.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("kyc_submit_button")
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        } else {
                            Text("Submit for Verification")
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Sign Out")
            }
        }
    }
}

/**
 * Site Work Posts & Job Finder Screen for Contractors & Labourers
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkPostsManagementScreen(
    account: UserAccount,
    workPosts: List<WorkPost>,
    joinRequests: List<JobJoinRequest>,
    onCreatePost: (WorkPost, () -> Unit) -> Unit,
    onUpdatePost: (WorkPost, () -> Unit) -> Unit,
    onDeletePost: (String) -> Unit,
    onRequestToJoin: (WorkPost) -> Unit,
    onRespondJoinRequest: (String, Boolean) -> Unit,
    onWithdrawJoinRequest: (String) -> Unit
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf(0) } // 0: Browse/Manage, 1: Create Post (Contractor only), 2: Applications
    var workTypeFilter by remember { mutableStateOf("All") }
    var locationFilter by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }

    var editPost by remember { mutableStateOf<WorkPost?>(null) }
    var title by remember { mutableStateOf("") }
    var workType by remember { mutableStateOf("Mason") }
    var description by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var dailyWage by remember { mutableStateOf("800") }
    var workersNeeded by remember { mutableStateOf("2") }
    var startDate by remember { mutableStateOf(BharatConstants.todayIsoDate()) }
    var durationDays by remember { mutableStateOf("7") }
    var workingHours by remember { mutableStateOf("8 hours") }

    val isContractor = account.effectiveRole == UserRole.CONTRACTOR

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(CreamBackground),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (isContractor) "Contractor Site Posts" else "Find & Join Construction Work",
                        style = MaterialTheme.typography.headlineSmall,
                        color = NavyHeader,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isContractor) "Manage job openings & review labour requests" else "Browse verified work posts & apply instantly",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
                if (isContractor && account.isKycVerified) {
                    Button(
                        onClick = {
                            editPost = null
                            title = ""
                            description = ""
                            location = ""
                            showCreateDialog = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                        modifier = Modifier.testTag("create_post_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Post Work")
                    }
                }
            }
        }

        // Location filter chips for Labourer (no search bar)
        val distinctLocations = workPosts.map { it.location.trim() }.filter { it.isNotBlank() }.distinct().sorted()
        if (!isContractor && distinctLocations.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = locationFilter.isBlank(),
                        onClick = { locationFilter = "" },
                        label = { Text("All Areas") }
                    )
                    distinctLocations.forEach { loc ->
                        FilterChip(
                            selected = locationFilter.equals(loc, ignoreCase = true),
                            onClick = { locationFilter = if (locationFilter.equals(loc, ignoreCase = true)) "" else loc },
                            label = { Text(loc) }
                        )
                    }
                }
            }
        }

        val filteredPosts = workPosts.filter { post ->
            if (isContractor) post.contractorId == account.id else true
        }.filter { post ->
            if (locationFilter.isBlank()) true else post.location.equals(locationFilter, ignoreCase = true)
        }

        if (filteredPosts.isEmpty()) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    Text("No work posts found.", color = TextSecondary)
                }
            }
        }

        items(filteredPosts) { post ->
            val myRequest = joinRequests.firstOrNull { it.postId == post.id && it.labourId == account.id }
            val postRequests = joinRequests.filter { it.postId == post.id }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CreamSurface,
                border = BorderStroke(1.dp, CreamBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(post.title, style = MaterialTheme.typography.titleMedium, color = NavyHeader, fontWeight = FontWeight.Bold)
                            Text("Type: ${post.workType} • Location: ${post.location}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        StatusPill(
                            text = post.status,
                            color = if (post.status == "OPEN") IndiaGreenDark else SaffronDark,
                            bgColor = if (post.status == "OPEN") IndiaGreenLight else SaffronLight
                        )
                    }

                    Text(post.description, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Wage: ${BharatConstants.formatInr(post.dailyWage)}/day", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = IndiaGreen)
                        Text("Workers Needed: ${post.workersNeeded}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Start: ${post.startDate} (${post.durationDays} days)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Text("Hours: ${post.workingHours}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }

                    if (post.safetyFacilities.isNotEmpty()) {
                        Text("Safety: ${post.safetyFacilities.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = NavyDark)
                    }

                    HorizontalDivider(color = CreamBorder)

                    if (isContractor) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Applications (${postRequests.size}):", style = MaterialTheme.typography.labelMedium, color = NavyHeader)
                            postRequests.forEach { req ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text("${req.labourName} (${req.status})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                                        if (req.status == "ACCEPTED") {
                                            Text("Phone: ${req.labourPhone}", style = MaterialTheme.typography.labelSmall, color = IndiaGreenDark)
                                        }
                                    }
                                    if (req.status == "PENDING") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Button(
                                                onClick = { onRespondJoinRequest(req.id, true) },
                                                colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                            ) {
                                                Text("Accept", fontSize = 12.sp)
                                            }
                                            OutlinedButton(
                                                onClick = { onRespondJoinRequest(req.id, false) },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                            ) {
                                                Text("Reject", fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                                TextButton(onClick = { onDeletePost(post.id) }) {
                                    Text("Delete Post", color = AbsentRed)
                                }
                            }
                        }
                    } else {
                        // Labourer actions
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (myRequest == null) {
                                Button(
                                    onClick = { onRequestToJoin(post) },
                                    enabled = account.isKycVerified,
                                    colors = ButtonDefaults.buttonColors(containerColor = NavyHeader),
                                    modifier = Modifier.testTag("request_join_button")
                                ) {
                                    Text(if (account.isKycVerified) "Request to Join" else "KYC Required to Join")
                                }
                            } else {
                                StatusPill(
                                    text = "Application: ${myRequest.status}",
                                    color = if (myRequest.status == "ACCEPTED") IndiaGreenDark else SaffronDark,
                                    bgColor = if (myRequest.status == "ACCEPTED") IndiaGreenLight else SaffronLight
                                )
                                if (myRequest.status == "ACCEPTED") {
                                    Column {
                                        Text("Contractor Phone:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                        Text(post.contractorPhone, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = IndiaGreenDark)
                                    }
                                    Button(onClick = { IntentAndPdfUtils.openDialer(context, post.contractorPhone) }) {
                                        Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Call")
                                    }
                                } else if (myRequest.status == "PENDING") {
                                    OutlinedButton(onClick = { onWithdrawJoinRequest(myRequest.id) }) {
                                        Text("Withdraw")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Post New Work Opportunity") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Job Title") }, singleLine = true, colors = mitrTextFieldColors())
                    OutlinedTextField(value = workType, onValueChange = { workType = it }, label = { Text("Work Type (Mason, Plumber, etc.)") }, singleLine = true, colors = mitrTextFieldColors())
                    OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Job Description") }, colors = mitrTextFieldColors())
                    OutlinedTextField(value = location, onValueChange = { location = it }, label = { Text("Location / City") }, singleLine = true, colors = mitrTextFieldColors())
                    OutlinedTextField(value = dailyWage, onValueChange = { dailyWage = it }, label = { Text("Daily Wage (₹)") }, singleLine = true, colors = mitrTextFieldColors())
                    OutlinedTextField(value = workersNeeded, onValueChange = { workersNeeded = it }, label = { Text("Workers Needed") }, singleLine = true, colors = mitrTextFieldColors())
                    OutlinedTextField(value = startDate, onValueChange = { startDate = it }, label = { Text("Start Date (YYYY-MM-DD)") }, singleLine = true, colors = mitrTextFieldColors())
                    OutlinedTextField(value = durationDays, onValueChange = { durationDays = it }, label = { Text("Duration (Days)") }, singleLine = true, colors = mitrTextFieldColors())
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val wageInt = dailyWage.toIntOrNull() ?: 500
                        val workersInt = workersNeeded.toIntOrNull() ?: 1
                        val durationInt = durationDays.toIntOrNull() ?: 1
                        val newPost = WorkPost(
                            title = title,
                            workType = workType,
                            description = description,
                            location = location,
                            dailyWage = wageInt,
                            workersNeeded = workersInt,
                            startDate = startDate,
                            durationDays = durationInt
                        )
                        onCreatePost(newPost) {
                            showCreateDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen)
                ) {
                    Text("Publish Post")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

/**
 * Transactions & PDF Statements Screen
 */
@Composable
fun TransactionsScreen(
    account: UserAccount,
    transactions: List<PlatformTransaction>
) {
    val context = LocalContext.current
    var statusFilter by remember { mutableStateOf("All") }

    val userTxs = transactions.filter { tx ->
        tx.payerId == account.id || tx.receiverId == account.id
    }.filter { tx ->
        if (statusFilter == "All") true else tx.status.equals(statusFilter, ignoreCase = true)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(CreamBackground),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Transactions & Statement Slips", style = MaterialTheme.typography.headlineSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
                    Text("Secure payment audit trail & PDF exports", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
                Button(
                    onClick = { IntentAndPdfUtils.generateAndShareTransactionStatement(context, userTxs, "LAC Statement") },
                    colors = ButtonDefaults.buttonColors(containerColor = NavyHeader)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Export Statement")
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CreamSurface,
                border = BorderStroke(1.dp, CreamBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "SUCCESS", "PENDING", "FAILED").forEach { st ->
                        FilterChip(
                            selected = statusFilter == st,
                            onClick = { statusFilter = st },
                            label = { Text(st) }
                        )
                    }
                }
            }
        }

        if (userTxs.isEmpty()) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    Text("No transactions recorded.", color = TextSecondary)
                }
            }
        }

        items(userTxs) { tx ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CreamSurface,
                border = BorderStroke(1.dp, CreamBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(tx.transactionId, style = MaterialTheme.typography.labelLarge, color = NavyHeader, fontWeight = FontWeight.Bold)
                        StatusPill(
                            text = tx.status,
                            color = if (tx.status == "SUCCESS") IndiaGreenDark else SaffronDark,
                            bgColor = if (tx.status == "SUCCESS") IndiaGreenLight else SaffronLight
                        )
                    }

                    Text("Job: ${tx.jobTitle.ifBlank { "General Payment" }}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("Payer: ${tx.payerName} -> Receiver: ${tx.receiverName}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Amount: ${BharatConstants.formatInr(tx.amount)}", style = MaterialTheme.typography.titleMedium, color = IndiaGreen, fontWeight = FontWeight.Bold)
                        Text("Method: ${tx.method}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
            }
        }
    }
}
