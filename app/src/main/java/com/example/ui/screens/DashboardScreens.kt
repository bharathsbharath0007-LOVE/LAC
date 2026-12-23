package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.*
import com.example.ui.components.*
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.i18n.LocaleFormatters
import com.example.ui.theme.*
import com.example.util.IntentAndPdfUtils

/**
 * LABOUR HOME DASHBOARD
 * Includes: Verified badge, 3-role switcher, 4 summary cards, attendance calendar preview,
 * Contact Requests inbox (Approve/Reject/Revoke), Work Offers inbox (full address revealed ONLY after Accept),
 * Salary received history (Confirm/Dispute), and Work history list.
 */
@Composable
fun LabourDashboardScreen(
    account: UserAccount,
    myProfile: LabourProfile?,
    selectedMonth: String,
    attendanceSheets: List<MonthlyAttendance>,
    attendanceEditLogs: List<AttendanceEditLog> = emptyList(),
    contactRequests: List<ContactRequest>,
    hireRequests: List<HireRequest>,
    acceptedOfferAddresses: Map<String, OfferAddress> = emptyMap(),
    salaryRecords: List<SalaryRecord>,
    onRespondContact: (ContactRequest, RequestStatus) -> Unit,
    onRespondHire: (String, HireStatus) -> Unit,
    inFlightHireResponseIds: Set<String> = emptySet(),
    onUpdateSkillLevel: (SkillLevel) -> Unit = {},
    onConfirmOrDisputeSalary: (String, LabourConfirmation, String) -> Unit,
    openProblemsCount: Int = 0,
    onNavigateProblems: () -> Unit = {},
    onNavigateCalculator: () -> Unit = {},
    onSwitchRole: (UserRole) -> Unit,
    isSwitchingRole: Boolean = false,
    adminPendingCount: Int = 0,
    onOpenAdminPanel: () -> Unit = {},
    luckyOrbState: LuckyOrbState = LuckyOrbState.IDLE,
    onTapLuckyOrb: () -> Unit = {},
    onTapLuckyMic: () -> Unit = {},
    onTapLuckySuggestion: (String) -> Unit = {}
) {
    val s = LocalStrings.current
    val currentLang = LocalAppLanguage.current
    val context = LocalContext.current
    val mySheet = remember(attendanceSheets, selectedMonth, myProfile) {
        attendanceSheets.firstOrNull {
            it.yearMonth == selectedMonth && (myProfile == null || it.labourId == myProfile.id)
        } ?: attendanceSheets.firstOrNull { it.yearMonth == selectedMonth }
    }
    val daysThisMonth = mySheet?.effectiveDays ?: 0.0
    val totalDaysOverall = myProfile?.totalDaysWorked ?: attendanceSheets.sumOf { it.presentCount }
    val otHours = mySheet?.totalOvertimeHours ?: 0.0
    val pendingSalaryTotal = salaryRecords
        .filter { it.statusEnum == SalaryStatus.PENDING }
        .sumOf { it.netPayable }

    var disputeDialogSalary by remember { mutableStateOf<SalaryRecord?>(null) }
    var disputeReason by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Centerpiece Lucky Hero: Greeting + Glowing Orb + Big Mic Button + 3 Suggestions
        item {
            LuckyHomeHeroCard(
                userName = myProfile?.fullName?.ifBlank { account.displayName } ?: account.displayName,
                userRole = UserRole.LABOUR,
                orbState = luckyOrbState,
                onTapOrb = onTapLuckyOrb,
                onTapBigMic = onTapLuckyMic,
                onTapSuggestion = onTapLuckySuggestion
            )
        }

        // Welcome banner
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = LuckyPrimary,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    WorkerAvatar(
                        name = myProfile?.fullName ?: account.displayName,
                        photoUri = myProfile?.photoUri ?: "",
                        colorIndex = myProfile?.avatarColorIndex ?: 0,
                        size = 54.dp
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Namaste, ${myProfile?.fullName?.ifBlank { account.displayName } ?: account.displayName}",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White
                            )
                            if (account.isVerifiedAccount || myProfile?.phoneVerified == true) {
                                Icon(
                                    Icons.Default.Verified,
                                    contentDescription = "Verified Account",
                                    tint = IndiaGreenLight,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Text(
                            text = if (myProfile != null && myProfile.expectedDailyWage > 0) {
                                "${myProfile.occupation.ifBlank { "Worker" }} • ${BharatConstants.formatInr(myProfile.expectedDailyWage)}/day"
                            } else {
                                "Complete your profile in the My Profile tab"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = SaffronLight
                        )
                    }
                    StatusPill(
                        text = if (myProfile?.availableForWork != false) s.available else s.busy,
                        color = if (myProfile?.availableForWork != false) IndiaGreenDark else TextSecondary,
                        bgColor = if (myProfile?.availableForWork != false) IndiaGreenLight else CreamSurfaceVariant
                    )
                }
            }
        }

        // Quick 3-Role Switcher right on Home
        item {
            HomeRoleSwitcherCard(
                currentRole = UserRole.LABOUR,
                isBusy = isSwitchingRole,
                onSwitchRole = onSwitchRole
            )
        }

        // One-tap Skill Level migration prompt for existing labourers whose skillLevel is unselected
        if (myProfile != null && !myProfile.sampleRecord && myProfile.skillLevelEnum == SkillLevel.UNSPECIFIED) {
            item {
                SkillLevelMigrationPromptCard(
                    isSaving = false,
                    onSelectSkillLevel = onUpdateSkillLevel
                )
            }
        }

        // Quick Actions (Problems Feed & Calculator — Attendance Calendar is Contractor-only)
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickActionTile(
                    icon = Icons.Default.Handyman,
                    label = if (openProblemsCount > 0) "Problems ($openProblemsCount)" else "Problems",
                    accent = MitrOrangeDeep,
                    onClick = onNavigateProblems,
                    modifier = Modifier.weight(1f).testTag("labour_home_problems_tile")
                )
                QuickActionTile(
                    icon = Icons.Default.Calculate,
                    label = s.tabCalculator,
                    accent = NavyHeader,
                    onClick = onNavigateCalculator,
                    modifier = Modifier.weight(1f).testTag("labour_home_calculator_tile")
                )
            }
        }

        // 4 Stat Cards (2x2)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatSummaryCard(
                        title = s.daysThisMonth,
                        value = if (daysThisMonth % 1.0 == 0.0) "${daysThisMonth.toInt()}" else "${"%.1f".format(daysThisMonth)}",
                        icon = Icons.Default.EventAvailable,
                        accentColor = IndiaGreen,
                        modifier = Modifier.weight(1f)
                    )
                    StatSummaryCard(
                        title = s.totalDays,
                        value = "$totalDaysOverall",
                        icon = Icons.Default.WorkspacePremium,
                        accentColor = NavyHeader,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatSummaryCard(
                        title = s.overtimeHours,
                        value = "${"%.1f".format(otHours)} h",
                        icon = Icons.Default.Schedule,
                        accentColor = SaffronDark,
                        modifier = Modifier.weight(1f)
                    )
                    StatSummaryCard(
                        title = s.pendingSalary,
                        value = BharatConstants.formatInr(pendingSalaryTotal),
                        icon = Icons.Default.AccountBalanceWallet,
                        accentColor = AbsentRed,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Work Offers Inbox (Address revealed ONLY after Labourer Accepts!)
        item {
            Text(
                text = "${s.incomingHireRequests} (${hireRequests.size})",
                style = MaterialTheme.typography.titleMedium,
                color = NavyHeader
            )
        }
        if (hireRequests.isEmpty()) {
            item {
                EmptyStateCard(
                    Icons.Default.WorkOutline,
                    s.noHireRequestsYet,
                    s.completeProfilePrompt
                )
            }
        } else {
            items(hireRequests, key = { it.id }) { hr ->
                val revealedAddress = acceptedOfferAddresses[hr.id]
                WorkOfferCardForLabour(
                    hr = hr,
                    revealedAddress = revealedAddress,
                    isActionInFlight = hr.id in inFlightHireResponseIds,
                    onAccept = { onRespondHire(hr.id, HireStatus.ACCEPTED) },
                    onReject = { onRespondHire(hr.id, HireStatus.REJECTED) },
                    onCallSender = { phone ->
                        IntentAndPdfUtils.openDialer(context, phone)
                    },
                    onWhatsAppSender = { phone ->
                        IntentAndPdfUtils.openWhatsAppChat(context, phone)
                    }
                )
            }
        }

        // Contact Requests Inbox (Approve / Reject / Revoke)
        item {
            Text("${s.contactRequests} (${contactRequests.size})", style = MaterialTheme.typography.titleMedium, color = NavyHeader)
        }
        if (contactRequests.isEmpty()) {
            item {
                EmptyStateCard(
                    Icons.Default.MarkEmailRead,
                    s.noDataYet,
                    "When contractors or guests request your phone number, they appear here for your approval."
                )
            }
        } else {
            items(contactRequests, key = { it.id }) { req ->
                ContactRequestInboxCard(req = req, onAction = { st -> onRespondContact(req, st) })
            }
        }

        // Recent Contractor Attendance Updates (Read-Only Notification Log)
        if (attendanceEditLogs.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Recent Attendance Updates", style = MaterialTheme.typography.titleMedium, color = NavyHeader)
                    AttendanceAuditLogList(logs = attendanceEditLogs.take(5))
                }
            }
        }

        // Salary Received History (Confirm / Dispute)
        item {
            Text(s.salaryHistory, style = MaterialTheme.typography.titleMedium, color = NavyHeader)
        }
        if (salaryRecords.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.AccountBalanceWallet,
                    title = "No salary records yet",
                    subtitle = "Your monthly payouts from contractors will appear here once generated."
                )
            }
        }
        items(salaryRecords.take(8), key = { it.id }) { sal ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CreamSurface,
                border = BorderStroke(1.dp, CreamBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${LocaleFormatters.formatMonthLabel(sal.yearMonth, currentLang)} • ${sal.labourName}",
                                style = MaterialTheme.typography.titleSmall,
                                color = NavyHeader
                            )
                            Text("${sal.siteName} (${sal.contractorName})", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                BharatConstants.formatInr(sal.netPayable),
                                style = MaterialTheme.typography.titleMedium,
                                color = if (sal.statusEnum == SalaryStatus.PAID) IndiaGreen else SaffronDark,
                                fontWeight = FontWeight.ExtraBold
                            )
                            StatusPill(
                                text = if (sal.statusEnum == SalaryStatus.PAID) s.paid else s.pending,
                                color = if (sal.statusEnum == SalaryStatus.PAID) IndiaGreenDark else SaffronDark,
                                bgColor = if (sal.statusEnum == SalaryStatus.PAID) IndiaGreenLight else SaffronLight
                            )
                        }
                    }
                    if (sal.upiRef.isNotBlank()) {
                        Text("Ref: ${sal.upiRef} • Paid: ${sal.paidDate}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                    if (sal.statusEnum == SalaryStatus.PAID) {
                        when (sal.confirmationEnum) {
                            LabourConfirmation.AWAITING -> {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { onConfirmOrDisputeSalary(sal.id, LabourConfirmation.CONFIRMED, "") },
                                        colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                        modifier = Modifier.weight(1f).height(48.dp).testTag("confirm_salary_${sal.id}")
                                    ) {
                                        Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(s.confirmReceived, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { disputeDialogSalary = sal; disputeReason = "" },
                                        modifier = Modifier.weight(0.7f).height(48.dp).testTag("dispute_salary_${sal.id}")
                                    ) {
                                        Icon(Icons.Default.ReportProblem, contentDescription = null, tint = AbsentRed, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(s.dispute, color = AbsentRed, fontSize = 12.sp)
                                    }
                                }
                            }
                            LabourConfirmation.CONFIRMED -> StatusPill("Confirmed by Worker", IndiaGreenDark, IndiaGreenSoft)
                            LabourConfirmation.DISPUTED -> StatusPill("Disputed: ${sal.disputeNote.ifBlank { "Under review" }}", AbsentRed, AbsentRedLight)
                        }
                    }
                }
            }
        }

        // Work History list
        item {
            Text(s.workHistory, style = MaterialTheme.typography.titleMedium, color = NavyHeader)
        }
        val historyEntries = attendanceSheets.distinctBy { "${it.siteName}_${it.yearMonth}" }.take(6)
        if (historyEntries.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.Apartment,
                    title = "No work history yet",
                    subtitle = "Sites where your attendance is marked will show up here."
                )
            }
        }
        items(historyEntries, key = { "wh_${it.id}" }) { h ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CreamSurface,
                border = BorderStroke(1.dp, CreamBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.Apartment, contentDescription = null, tint = NavyHeader)
                    Column(Modifier.weight(1f)) {
                        Text(h.siteName, style = MaterialTheme.typography.titleSmall, color = NavyHeader)
                        Text("${h.contractorName} • ${LocaleFormatters.formatMonthLabel(h.yearMonth, currentLang)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    Text("${h.presentCount}d + ${h.halfDayCount}h", style = MaterialTheme.typography.labelLarge, color = IndiaGreenDark)
                }
            }
        }

        item { UpiDisclaimerBanner() }
        item { Spacer(Modifier.height(72.dp)) }
    }

    val activeDisputeSalary = disputeDialogSalary
    if (activeDisputeSalary != null) {
        AlertDialog(
            onDismissRequest = { disputeDialogSalary = null },
            title = { Text("Dispute Salary Payment") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Report missing amount or wrong reference for ${BharatConstants.formatMonthLabel(activeDisputeSalary.yearMonth)}:")
                    OutlinedTextField(
                        value = disputeReason,
                        onValueChange = { disputeReason = it },
                        label = { Text("Reason (e.g., Amount not received)") },
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onConfirmOrDisputeSalary(
                            activeDisputeSalary.id,
                            LabourConfirmation.DISPUTED,
                            disputeReason.ifBlank { "Amount mismatch" }
                        )
                        disputeDialogSalary = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AbsentRed, contentColor = Color.White)
                ) {
                    Text("Submit Dispute")
                }
            },
            dismissButton = {
                TextButton(onClick = { disputeDialogSalary = null }) { Text(s.cancel) }
            }
        )
    }
}

@Composable
fun WorkOfferCardForLabour(
    hr: HireRequest,
    revealedAddress: OfferAddress?,
    isActionInFlight: Boolean = false,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onCallSender: (String) -> Unit,
    onWhatsAppSender: (String) -> Unit = {},
    onOpenChat: (() -> Unit)? = null
) {
    val s = LocalStrings.current
    val senderBadge = if (hr.senderRole.equals("GUEST", ignoreCase = true)) s.roleGuest else s.roleContractor
    val jobLabel = hr.jobTitle.ifBlank { hr.siteName.ifBlank { s.incomingHireRequests } }
    val placeLabel = hr.generalPlace.ifBlank { hr.siteName.ifBlank { s.locationLabel } }
    val statusText = when (hr.statusEnum) {
        HireStatus.PENDING -> s.pending
        HireStatus.ACCEPTED -> s.accepted
        HireStatus.COMPLETED -> s.completed
        HireStatus.REJECTED, HireStatus.DECLINED -> s.rejected
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = CreamSurface,
        border = BorderStroke(
            width = if (hr.statusEnum == HireStatus.PENDING) 1.5.dp else 1.dp,
            color = when (hr.statusEnum) {
                HireStatus.ACCEPTED, HireStatus.COMPLETED -> IndiaGreen
                HireStatus.PENDING -> SaffronPrimary
                HireStatus.REJECTED, HireStatus.DECLINED -> CreamBorder
            }
        ),
        modifier = Modifier.fillMaxWidth().testTag("work_offer_card_${hr.id}")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(jobLabel, style = MaterialTheme.typography.titleMedium, color = NavyHeader, fontWeight = FontWeight.Bold)
                    Text("${hr.contractorName} • $senderBadge", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                StatusPill(
                    text = statusText,
                    color = when (hr.statusEnum) {
                        HireStatus.ACCEPTED, HireStatus.COMPLETED -> IndiaGreenDark
                        HireStatus.REJECTED, HireStatus.DECLINED -> AbsentRed
                        HireStatus.PENDING -> SaffronDark
                    },
                    bgColor = when (hr.statusEnum) {
                        HireStatus.ACCEPTED, HireStatus.COMPLETED -> IndiaGreenLight
                        HireStatus.REJECTED, HireStatus.DECLINED -> AbsentRedLight
                        HireStatus.PENDING -> SaffronLight
                    }
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${s.dailyWage}: ${BharatConstants.formatInr(hr.offeredDailyWage)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = IndiaGreenDark,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${s.startDateLabel}: ${hr.startDate}",
                    style = MaterialTheme.typography.labelMedium,
                    color = NavyHeader
                )
            }
            Text(
                text = "${s.locationLabel}: $placeLabel",
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary
            )

            if (hr.notes.isNotBlank()) {
                Text(hr.notes, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }

            when (hr.statusEnum) {
                HireStatus.PENDING -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CreamSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().testTag("address_locked_note_${hr.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = NavyHeader, modifier = Modifier.size(16.dp))
                            Text(
                                s.contactHiddenNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }
                    // Strictly ONLY two actions for the labourer: Accept or Reject
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onAccept,
                            enabled = !isActionInFlight,
                            colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("accept_offer_${hr.id}")
                        ) {
                            if (isActionInFlight) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(s.accept, fontWeight = FontWeight.Bold)
                            }
                        }
                        OutlinedButton(
                            onClick = onReject,
                            enabled = !isActionInFlight,
                            border = BorderStroke(1.dp, AbsentRed),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("reject_offer_${hr.id}")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, tint = AbsentRed, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(s.reject, color = AbsentRed, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                HireStatus.ACCEPTED, HireStatus.COMPLETED -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = IndiaGreenSoft,
                        border = BorderStroke(1.dp, IndiaGreen.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth().testTag("revealed_address_card_${hr.id}")
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.LocationOn, contentDescription = null, tint = IndiaGreenDark, modifier = Modifier.size(18.dp))
                                Text(
                                    text = if (hr.statusEnum == HireStatus.COMPLETED) s.offerCompletedBanner else s.fullAddressUnlocked,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = IndiaGreenDark,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = revealedAddress?.fullAddress?.ifBlank { placeLabel } ?: placeLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = NavyDark
                            )
                            val phone = revealedAddress?.senderPhone.orEmpty()
                            if (phone.isNotBlank()) {
                                ContactCallWhatsAppBar(
                                    phoneNumber = phone,
                                    onCall = { onCallSender(phone) },
                                    onWhatsApp = { onWhatsAppSender(phone) },
                                    testTagPrefix = "offer_sender_${hr.id}"
                                )
                            }
                        }
                    }
                }
                HireStatus.REJECTED, HireStatus.DECLINED -> {
                    Text(s.offerRejectedBanner, style = MaterialTheme.typography.labelSmall, color = AbsentRed)
                }
            }
            if (hr.lastMessageText.isNotBlank()) {
                Text(
                    text = "Last message: ${hr.lastMessageText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = NavyHeader,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2
                )
            }
            if (onOpenChat != null) {
                OutlinedButton(
                    onClick = onOpenChat,
                    border = BorderStroke(1.dp, NavyHeader),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("labour_offer_chat_${hr.id}")
                ) {
                    Icon(Icons.Default.Chat, contentDescription = null, tint = NavyHeader, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Message / Reply", color = NavyHeader, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun ContactRequestInboxCard(
    req: ContactRequest,
    onAction: (RequestStatus) -> Unit
) {
    val s = LocalStrings.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CreamSurface,
        border = BorderStroke(1.dp, if (req.statusEnum == RequestStatus.PENDING) SaffronPrimary else CreamBorder),
        modifier = Modifier.fillMaxWidth().testTag("contact_req_${req.id}")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(req.contractorName, style = MaterialTheme.typography.titleSmall, color = NavyHeader)
                    Text("${req.companyName} • ${req.siteName}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Text("For: ${req.labourName}", style = MaterialTheme.typography.labelSmall, color = SaffronDark)
                }
                val (c, bg) = when (req.statusEnum) {
                    RequestStatus.APPROVED -> IndiaGreenDark to IndiaGreenLight
                    RequestStatus.PENDING -> SaffronDark to SaffronLight
                    RequestStatus.REJECTED, RequestStatus.REVOKED -> AbsentRed to AbsentRedLight
                }
                StatusPill(req.status, c, bg)
            }
            if (req.message.isNotBlank()) {
                Text("\"${req.message}\"", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
            }
            when (req.statusEnum) {
                RequestStatus.PENDING -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onAction(RequestStatus.APPROVED) },
                            colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("approve_req_${req.id}")
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(s.approve, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { onAction(RequestStatus.REJECTED) },
                            modifier = Modifier.weight(1f).height(48.dp).testTag("reject_req_${req.id}")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, tint = AbsentRed, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(s.reject, color = AbsentRed, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                RequestStatus.APPROVED -> {
                    OutlinedButton(
                        onClick = { onAction(RequestStatus.REVOKED) },
                        border = BorderStroke(1.dp, AbsentRed.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("revoke_req_${req.id}")
                    ) {
                        Icon(Icons.Default.LockReset, contentDescription = null, tint = AbsentRed, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("${s.revoke} Access Anytime", color = AbsentRed, fontWeight = FontWeight.SemiBold)
                    }
                }
                else -> {}
            }
        }
    }
}

/**
 * GUEST / VISITOR HOME DASHBOARD
 * Calendar is completely removed for Guest. Guest accesses: Home, Post/My Problems, Calculator, and Settings.
 */
@Composable
fun GuestDashboardScreen(
    account: UserAccount,
    myProblemPosts: List<ProblemPost> = emptyList(),
    solveRequests: List<SolveRequest> = emptyList(),
    onPostProblem: () -> Unit = {},
    onNavigateProblems: () -> Unit = {},
    onOpenProblemDetail: (ProblemPost) -> Unit = {},
    onNavigateCalculator: () -> Unit,
    onNavigateSettings: () -> Unit,
    onSwitchRole: (UserRole) -> Unit,
    isSwitchingRole: Boolean = false,
    luckyOrbState: LuckyOrbState = LuckyOrbState.IDLE,
    onTapLuckyOrb: () -> Unit = {},
    onTapLuckyMic: () -> Unit = {},
    onTapLuckySuggestion: (String) -> Unit = {}
) {
    val openCount = remember(myProblemPosts) {
        myProblemPosts.count { it.statusEnum == ProblemStatus.OPEN || it.statusEnum == ProblemStatus.REQUESTED }
    }
    val inProgressCount = remember(myProblemPosts) {
        myProblemPosts.count { it.statusEnum == ProblemStatus.IN_PROGRESS }
    }
    val solvedCount = remember(myProblemPosts) {
        myProblemPosts.count { it.statusEnum == ProblemStatus.SOLVED }
    }
    val pendingSolveReqs = remember(solveRequests) {
        solveRequests.count { it.statusEnum == SolveRequestStatus.PENDING }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("guest_home_dashboard"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Centerpiece Lucky Hero: Greeting + Glowing Orb + Big Mic Button + 3 Suggestions
        item {
            LuckyHomeHeroCard(
                userName = account.displayName.ifBlank { "Guest" },
                userRole = UserRole.GUEST,
                orbState = luckyOrbState,
                onTapOrb = onTapLuckyOrb,
                onTapBigMic = onTapLuckyMic,
                onTapSuggestion = onTapLuckySuggestion
            )
        }

        // Guest Welcome Hero + Direct "Post Your Problem" CTA
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = LuckyPrimary,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .background(SaffronPrimary, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.HomeWork, contentDescription = null, tint = NavyDark, modifier = Modifier.size(28.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Namaste, ${account.displayName.ifBlank { "Guest" }}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                if (account.isVerifiedAccount) {
                                    Icon(Icons.Default.Verified, contentDescription = "Verified", tint = IndiaGreenLight, modifier = Modifier.size(18.dp))
                                }
                            }
                            Text(
                                text = account.address.ifBlank { account.city.ifBlank { "Guest Workspace" } },
                                style = MaterialTheme.typography.bodySmall,
                                color = SaffronLight,
                                maxLines = 2
                            )
                        }
                    }

                    Text(
                        text = "Need plumbing, electrical, painting, or repair work at home? Post your problem with photos or videos and choose a skilled labourer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.92f)
                    )

                    Button(
                        onClick = onPostProblem,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MitrOrange,
                            contentColor = MitrTextPrimaryLight
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("guest_home_post_problem_button")
                    ) {
                        Icon(Icons.Default.AddCircleOutline, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Post Your Problem", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Quick 3-Role Switcher
        item {
            HomeRoleSwitcherCard(
                currentRole = UserRole.GUEST,
                isBusy = isSwitchingRole,
                onSwitchRole = onSwitchRole
            )
        }

        // Quick Actions (Post Problem, My Problems, Calculator — NO Calendar)
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickActionTile(
                    icon = Icons.Default.AddPhotoAlternate,
                    label = "Post Problem",
                    accent = MitrOrangeDeep,
                    onClick = onPostProblem,
                    modifier = Modifier.weight(1f).testTag("guest_quick_post_problem")
                )
                QuickActionTile(
                    icon = Icons.Default.BuildCircle,
                    label = "My Problems",
                    accent = IndiaGreen,
                    onClick = onNavigateProblems,
                    modifier = Modifier.weight(1f).testTag("guest_quick_my_problems")
                )
                QuickActionTile(
                    icon = Icons.Default.Calculate,
                    label = "Calculator",
                    accent = NavyHeader,
                    onClick = onNavigateCalculator,
                    modifier = Modifier.weight(1f).testTag("guest_quick_calculator")
                )
            }
        }

        // Problem Status Summary (2x2)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatSummaryCard(
                        title = "Open Posts",
                        value = "$openCount",
                        icon = Icons.Default.Assignment,
                        accentColor = HolidayBlue,
                        modifier = Modifier.weight(1f)
                    )
                    StatSummaryCard(
                        title = "New Requests",
                        value = "$pendingSolveReqs",
                        icon = Icons.Default.NotificationsActive,
                        accentColor = SaffronDark,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatSummaryCard(
                        title = "In Progress",
                        value = "$inProgressCount",
                        icon = Icons.Default.Engineering,
                        accentColor = NavyHeader,
                        modifier = Modifier.weight(1f)
                    )
                    StatSummaryCard(
                        title = "Solved",
                        value = "$solvedCount",
                        icon = Icons.Default.CheckCircle,
                        accentColor = IndiaGreen,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Recent Problems preview
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Your Recent Problems", style = MaterialTheme.typography.titleMedium, color = NavyHeader)
                TextButton(onClick = onNavigateProblems, modifier = Modifier.testTag("guest_view_all_problems_button")) {
                    Text("View All")
                    Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }

        if (myProblemPosts.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.BuildCircle,
                    title = "No problems posted yet",
                    subtitle = "Tap \"Post Your Problem\" above to upload photos or a short video and get help from nearby labourers."
                )
            }
        } else {
            items(myProblemPosts.take(3), key = { "gh_${it.id}" }) { post ->
                val reqCountForPost = solveRequests.count { it.postId == post.id && it.statusEnum == SolveRequestStatus.PENDING }
                Surface(
                    onClick = { onOpenProblemDetail(post) },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().testTag("guest_home_problem_${post.id}")
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ProblemStatusBadge(post.statusEnum)
                                ProblemUrgencyBadge(post.urgencyEnum)
                            }
                            if (reqCountForPost > 0) {
                                StatusPill("$reqCountForPost Request${if (reqCountForPost == 1) "" else "s"}", SaffronDark, SaffronLight)
                            }
                        }
                        Text(
                            text = post.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${post.category} • ${post.location}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }
}

@Composable
fun SentWorkOfferStatusCard(
    hr: HireRequest,
    revealedPhone: String? = null,
    isRevealingPhone: Boolean = false,
    onRevealPhone: (() -> Unit)? = null,
    onCall: ((String) -> Unit)? = null,
    onWhatsApp: ((String) -> Unit)? = null,
    onMarkCompleted: (() -> Unit)? = null,
    onRateWorker: ((Int, String) -> Unit)? = null,
    onOpenChat: (() -> Unit)? = null
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    var showRatingDialog by remember { mutableStateOf(false) }
    var selectedStars by remember { mutableIntStateOf(5) }
    var ratingComment by remember { mutableStateOf("") }

    val statusText = when (hr.statusEnum) {
        HireStatus.PENDING -> s.pending
        HireStatus.ACCEPTED -> s.accepted
        HireStatus.COMPLETED -> s.completed
        HireStatus.REJECTED, HireStatus.DECLINED -> s.rejected
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CreamSurface,
        border = BorderStroke(1.dp, CreamBorder),
        modifier = Modifier.fillMaxWidth().testTag("sent_offer_${hr.id}")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(hr.jobTitle.ifBlank { hr.siteName }, style = MaterialTheme.typography.titleSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
                    Text(hr.labourName, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                StatusPill(
                    text = statusText,
                    color = when (hr.statusEnum) {
                        HireStatus.ACCEPTED, HireStatus.COMPLETED -> IndiaGreenDark
                        HireStatus.REJECTED, HireStatus.DECLINED -> AbsentRed
                        HireStatus.PENDING -> SaffronDark
                    },
                    bgColor = when (hr.statusEnum) {
                        HireStatus.ACCEPTED, HireStatus.COMPLETED -> IndiaGreenLight
                        HireStatus.REJECTED, HireStatus.DECLINED -> AbsentRedLight
                        HireStatus.PENDING -> SaffronLight
                    }
                )
            }
            Text(
                "${BharatConstants.formatInr(hr.offeredDailyWage)} • ${hr.startDate} • ${hr.generalPlace.ifBlank { hr.siteName }}",
                style = MaterialTheme.typography.labelMedium,
                color = IndiaGreenDark
            )
            Text(
                text = when (hr.statusEnum) {
                    HireStatus.ACCEPTED -> s.offerAcceptedBanner
                    HireStatus.COMPLETED -> s.offerCompletedBanner
                    HireStatus.PENDING -> s.waitingForWorker
                    HireStatus.REJECTED, HireStatus.DECLINED -> s.offerRejectedBanner
                },
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )

            // Contact reveal + Call & WhatsApp buttons after worker accepts!
            if (hr.statusEnum == HireStatus.ACCEPTED || hr.statusEnum == HireStatus.COMPLETED) {
                val phone = revealedPhone?.takeIf { it.isNotBlank() }
                if (phone != null) {
                    ContactCallWhatsAppBar(
                        phoneNumber = phone,
                        onCall = { (onCall ?: { p -> IntentAndPdfUtils.openDialer(context, p) })(phone) },
                        onWhatsApp = { (onWhatsApp ?: { p -> IntentAndPdfUtils.openWhatsAppChat(context, p) })(phone) },
                        testTagPrefix = "offer_worker_${hr.id}"
                    )
                } else if (onRevealPhone != null) {
                    OutlinedButton(
                        onClick = onRevealPhone,
                        enabled = !isRevealingPhone,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("offer_reveal_phone_${hr.id}")
                    ) {
                        if (isRevealingPhone) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(s.revealingPhone, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.Phone, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(s.revealPhone, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (hr.statusEnum == HireStatus.ACCEPTED && onMarkCompleted != null) {
                Button(
                    onClick = onMarkCompleted,
                    colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("mark_job_completed_${hr.id}")
                ) {
                    Icon(Icons.Default.TaskAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.markCompleted, fontWeight = FontWeight.Bold)
                }
            } else if (hr.statusEnum == HireStatus.COMPLETED && !hr.rated && onRateWorker != null) {
                Button(
                    onClick = { showRatingDialog = true; selectedStars = 5; ratingComment = "" },
                    colors = ButtonDefaults.buttonColors(containerColor = SaffronPrimary, contentColor = NavyDark),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("rate_completed_job_${hr.id}")
                ) {
                    Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.rateWorker, fontWeight = FontWeight.Bold)
                }
            } else if (hr.rated) {
                StatusPill("★", IndiaGreenDark, IndiaGreenSoft, Icons.Default.Star)
            }

            if (hr.lastMessageText.isNotBlank()) {
                Text(
                    text = "Last message: ${hr.lastMessageText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = NavyHeader,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2
                )
            }

            if (onOpenChat != null) {
                OutlinedButton(
                    onClick = onOpenChat,
                    border = BorderStroke(1.dp, NavyHeader),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sent_offer_chat_${hr.id}")
                ) {
                    Icon(Icons.Default.Chat, contentDescription = null, tint = NavyHeader, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Message Worker", color = NavyHeader, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showRatingDialog && onRateWorker != null) {
        AlertDialog(
            onDismissRequest = { showRatingDialog = false },
            title = { Text("Rate ${hr.labourName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Select 1 to 5 stars for this completed job (one rating per completed job):", style = MaterialTheme.typography.bodySmall)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        (1..5).forEach { star ->
                            IconButton(
                                onClick = { selectedStars = star },
                                modifier = Modifier.size(48.dp).testTag("star_pick_$star")
                            ) {
                                Icon(
                                    imageVector = if (star <= selectedStars) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = "$star star",
                                    tint = if (star <= selectedStars) SaffronPrimary else TextSecondary,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = ratingComment,
                        onValueChange = { ratingComment = it.take(250) },
                        label = { Text("Optional Feedback") },
                        placeholder = { Text("e.g. Punctual and skilled work") },
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRateWorker(selectedStars, ratingComment.trim())
                        showRatingDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                    modifier = Modifier.testTag("submit_rating_button")
                ) {
                    Text("Submit $selectedStars ★")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRatingDialog = false }) { Text("Cancel") }
            }
        )
    }
}

/**
 * CONTRACTOR HOME DASHBOARD
 * Includes: KPI stats, quick actions, sent work offers (with Mark Completed & 1–5 Star Rating),
 * and Salary & UPI Payments list. Labourer bank account details are completely removed.
 */
@Composable
fun ContractorDashboardScreen(
    account: UserAccount,
    selectedMonth: String,
    selectedDay: String,
    approvedWorkers: List<LabourProfile>,
    attendanceSheets: List<MonthlyAttendance>,
    contactRequests: List<ContactRequest>,
    hireRequests: List<HireRequest> = emptyList(),
    salaryRecords: List<SalaryRecord>,
    approvedPaymentMap: Map<String, PaymentDetails>,
    revealedWorkerPhones: Map<String, String> = emptyMap(),
    revealingLabourId: String? = null,
    onRevealWorkerPhone: (String) -> Unit = {},
    onAcceptPrivacyConsent: () -> Unit,
    onMarkSalaryPaid: (salaryId: String, upiRef: String, paidDate: String) -> Unit,
    onMarkHireCompleted: (hireId: String) -> Unit = {},
    onRateWorker: (HireRequest, Int, String) -> Unit = { _, _, _ -> },
    onNavigateFindLabour: () -> Unit = {},
    onNavigateAttendance: () -> Unit,
    onNavigateCalculator: () -> Unit,
    onSwitchRole: (UserRole) -> Unit,
    isSwitchingRole: Boolean = false,
    adminPendingCount: Int = 0,
    onOpenAdminPanel: () -> Unit = {},
    luckyOrbState: LuckyOrbState = LuckyOrbState.IDLE,
    onTapLuckyOrb: () -> Unit = {},
    onTapLuckyMic: () -> Unit = {},
    onTapLuckySuggestion: (String) -> Unit = {}
) {
    val s = LocalStrings.current
    val currentLang = LocalAppLanguage.current
    val context = LocalContext.current

    val todayPresent = remember(approvedWorkers, attendanceSheets, selectedMonth, selectedDay) {
        approvedWorkers.count { w ->
            val st = attendanceSheets.firstOrNull { it.labourId == w.id && it.yearMonth == selectedMonth }
                ?.dayStatuses?.get(selectedDay)
            st == AttendanceStatus.PRESENT.name
        }
    }
    val pendingReqs = contactRequests.count { it.statusEnum == RequestStatus.PENDING }
    val pendingPayroll = salaryRecords.filter { it.statusEnum == SalaryStatus.PENDING }.sumOf { it.netPayable }

    var markPaidTarget by remember { mutableStateOf<SalaryRecord?>(null) }
    var upiRefInput by remember { mutableStateOf("") }
    var privacyGatePendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun runWithPrivacyConsent(action: () -> Unit) {
        if (account.privacyConsentAccepted) action()
        else privacyGatePendingAction = action
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Centerpiece Lucky Hero: Greeting + Glowing Orb + Big Mic Button + 3 Suggestions
        item {
            LuckyHomeHeroCard(
                userName = account.displayName.ifBlank { account.companyName },
                userRole = UserRole.CONTRACTOR,
                orbState = luckyOrbState,
                onTapOrb = onTapLuckyOrb,
                onTapBigMic = onTapLuckyMic,
                onTapSuggestion = onTapLuckySuggestion
            )
        }

        // Site banner card
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = LuckyPrimary,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .background(SaffronPrimary, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Engineering, contentDescription = null, tint = NavyDark, modifier = Modifier.size(30.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                account.companyName.ifBlank { "My Construction Site" },
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White
                            )
                            if (account.isVerifiedAccount) {
                                Icon(Icons.Default.Verified, contentDescription = "Verified", tint = IndiaGreenLight, modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(
                            "${account.displayName} • ${account.city.ifBlank { "India" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SaffronLight
                        )
                    }
                }
            }
        }

        // Quick 3-Role Switcher right on Home
        item {
            HomeRoleSwitcherCard(
                currentRole = UserRole.CONTRACTOR,
                isBusy = isSwitchingRole,
                onSwitchRole = onSwitchRole
            )
        }

        // 2x2 KPI Cards
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatSummaryCard(s.myWorkers, "${approvedWorkers.size}", Icons.Default.Groups, NavyHeader, modifier = Modifier.weight(1f))
                    StatSummaryCard("${s.present} Today", "$todayPresent / ${approvedWorkers.size}", Icons.Default.CheckCircle, IndiaGreen, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatSummaryCard(s.pendingSalary, BharatConstants.formatInr(pendingPayroll), Icons.Default.CurrencyRupee, SaffronDark, modifier = Modifier.weight(1f))
                    StatSummaryCard("Pending Reqs", "$pendingReqs", Icons.Default.HourglassTop, HolidayBlue, modifier = Modifier.weight(1f))
                }
            }
        }

        // Quick Actions (Find Labour, Attendance, Calculator)
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickActionTile(
                    Icons.Default.PersonSearch,
                    "Find Labour",
                    MitrOrangeDeep,
                    onNavigateFindLabour,
                    Modifier.weight(1f).testTag("contractor_quick_find_labour")
                )
                QuickActionTile(
                    Icons.Default.EditCalendar,
                    s.tabAttendance,
                    IndiaGreen,
                    onNavigateAttendance,
                    Modifier.weight(1f).testTag("contractor_quick_attendance")
                )
                QuickActionTile(
                    Icons.Default.Calculate,
                    s.tabCalculator,
                    NavyHeader,
                    onNavigateCalculator,
                    Modifier.weight(1f).testTag("contractor_quick_calculator")
                )
            }
        }

        // Sent Work Offers
        if (hireRequests.isNotEmpty()) {
            item {
                Text("${s.sentHireRequests} (${hireRequests.size})", style = MaterialTheme.typography.titleMedium, color = NavyHeader)
            }
            items(hireRequests.take(8), key = { "co_${it.id}" }) { hr ->
                SentWorkOfferStatusCard(
                    hr = hr,
                    revealedPhone = revealedWorkerPhones[hr.labourId] ?: approvedPaymentMap[hr.labourId]?.mobileNumber?.takeIf { it.isNotBlank() },
                    isRevealingPhone = revealingLabourId == hr.labourId,
                    onRevealPhone = { onRevealWorkerPhone(hr.labourId) },
                    onMarkCompleted = { onMarkHireCompleted(hr.id) },
                    onRateWorker = { stars, comment -> onRateWorker(hr, stars, comment) }
                )
            }
        }

        item { UpiDisclaimerBanner() }

        // Salary Records & UPI Payment Queue (NO bank account details)
        item {
            Text(s.salaryHistory, style = MaterialTheme.typography.titleMedium, color = NavyHeader)
        }

        if (salaryRecords.isEmpty()) {
            item {
                EmptyStateCard(
                    Icons.Default.Payments,
                    s.noDataYet,
                    s.generateSalary
                )
            }
        } else {
            val sorted = salaryRecords.sortedWith(
                compareBy<SalaryRecord> { it.statusEnum == SalaryStatus.PAID }.thenByDescending { it.yearMonth }
            )
            items(sorted, key = { it.id }) { sal ->
                val paymentInfo = approvedPaymentMap[sal.labourId]
                val monthLabel = LocaleFormatters.formatMonthLabel(sal.yearMonth, currentLang)

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CreamSurface,
                    border = BorderStroke(1.dp, if (sal.statusEnum == SalaryStatus.PENDING) SaffronPrimary.copy(alpha = 0.6f) else CreamBorder),
                    shadowElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth().testTag("salary_card_${sal.id}")
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(sal.labourName, style = MaterialTheme.typography.titleMedium, color = NavyHeader)
                                Text(
                                    "$monthLabel • P:${sal.daysPresent} H:${sal.halfDays} OT:${"%.1f".format(sal.overtimeHours)}h",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    BharatConstants.formatInr(sal.netPayable),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = if (sal.statusEnum == SalaryStatus.PAID) IndiaGreen else NavyDark
                                )
                                StatusPill(
                                    text = if (sal.statusEnum == SalaryStatus.PAID) s.paid else s.pending,
                                    color = if (sal.statusEnum == SalaryStatus.PAID) IndiaGreenDark else SaffronDark,
                                    bgColor = if (sal.statusEnum == SalaryStatus.PAID) IndiaGreenLight else SaffronLight
                                )
                            }
                        }

                        if (sal.statusEnum == SalaryStatus.PENDING) {
                            if (paymentInfo == null) {
                                Text(
                                    "Contact not approved yet — payment details hidden.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AbsentRed
                                )
                            } else if (paymentInfo.upiId.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.QrCode, contentDescription = null, tint = IndiaGreen, modifier = Modifier.size(16.dp))
                                    Text("UPI: ${paymentInfo.upiId}", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            runWithPrivacyConsent {
                                                IntentAndPdfUtils.openUpiPayment(
                                                    context = context,
                                                    upiId = paymentInfo.upiId,
                                                    payeeName = sal.labourName,
                                                    amountInr = sal.netPayable,
                                                    monthLabel = monthLabel
                                                )
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f).height(48.dp).testTag("pay_upi_${sal.id}")
                                    ) {
                                        Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(s.payViaUpi, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            runWithPrivacyConsent {
                                                markPaidTarget = sal
                                                upiRefInput = ""
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f).height(48.dp).testTag("mark_paid_${sal.id}")
                                    ) {
                                        Icon(Icons.Default.CheckCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(s.markAsPaid, fontSize = 13.sp)
                                    }
                                }
                            } else {
                                Text(
                                    "Pay directly in cash or via worker's mobile UPI and record confirmation below.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                Button(
                                    onClick = {
                                        runWithPrivacyConsent {
                                            markPaidTarget = sal
                                            upiRefInput = "CASH"
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = SaffronPrimary, contentColor = NavyDark),
                                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("mark_paid_${sal.id}")
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(s.markAsPaid, fontWeight = FontWeight.Bold)
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Ref: ${sal.upiRef.ifBlank { "Recorded" }} • ${sal.paidDate}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                                when (sal.confirmationEnum) {
                                    LabourConfirmation.CONFIRMED -> StatusPill("Worker Confirmed", IndiaGreenDark, IndiaGreenSoft)
                                    LabourConfirmation.DISPUTED -> StatusPill("Disputed!", AbsentRed, AbsentRedLight)
                                    LabourConfirmation.AWAITING -> StatusPill("Awaiting Confirm", TextSecondary, CreamSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(72.dp)) }
    }

    // Mark as Paid dialog
    val activeMarkPaid = markPaidTarget
    if (activeMarkPaid != null) {
        AlertDialog(
            onDismissRequest = { markPaidTarget = null },
            title = { Text("Mark Salary as Paid") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "${activeMarkPaid.labourName} • ${BharatConstants.formatInr(activeMarkPaid.netPayable)}",
                        fontWeight = FontWeight.Bold,
                        color = NavyHeader
                    )
                    OutlinedTextField(
                        value = upiRefInput,
                        onValueChange = { upiRefInput = it },
                        label = { Text("Payment Reference / CASH *") },
                        placeholder = { Text("e.g. UPI Ref or CASH") },
                        singleLine = true,
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("upi_ref_input")
                    )
                    Text(s.upiDisclaimer, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (upiRefInput.isNotBlank()) {
                            onMarkSalaryPaid(activeMarkPaid.id, upiRefInput.trim(), BharatConstants.todayIsoDate())
                            markPaidTarget = null
                        }
                    },
                    enabled = upiRefInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_mark_paid_button")
                ) {
                    Text("Save Payment")
                }
            },
            dismissButton = {
                TextButton(onClick = { markPaidTarget = null }) { Text(s.cancel) }
            }
        )
    }

    // Privacy consent gate before first payment
    if (privacyGatePendingAction != null) {
        AlertDialog(
            onDismissRequest = { privacyGatePendingAction = null },
            title = { Text("Privacy Policy Consent") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.privacyPolicyNote)
                    Text(s.upiDisclaimer, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAcceptPrivacyConsent()
                        val act = privacyGatePendingAction
                        privacyGatePendingAction = null
                        act?.invoke()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White)
                ) {
                    Text("I Agree & Continue")
                }
            },
            dismissButton = {
                TextButton(onClick = { privacyGatePendingAction = null }) { Text(s.cancel) }
            }
        )
    }
}

@Composable
private fun QuickActionTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = accent.copy(alpha = 0.11f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
        modifier = modifier.height(74.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(8.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(26.dp))
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = NavyDark, maxLines = 1)
        }
    }
}

@Composable
fun AdminDashboardBanner(
    pendingCount: Int,
    onOpenAdminPanel: () -> Unit,
    tag: String = "home_admin_panel_button"
) {
    Surface(
        onClick = onOpenAdminPanel,
        shape = RoundedCornerShape(16.dp),
        color = SaffronSoft,
        border = BorderStroke(1.5.dp, SaffronPrimary),
        modifier = Modifier.fillMaxWidth().testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = NavyHeader, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f)) {
                Text("Admin Verification Panel", style = MaterialTheme.typography.titleSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
                Text(
                    "Review KYC verifications, help tickets & user reports",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            StatusPill(
                text = if (pendingCount > 0) "$pendingCount Pending" else "Open",
                color = if (pendingCount > 0) Color.White else NavyHeader,
                bgColor = if (pendingCount > 0) AbsentRed else CreamSurface
            )
        }
    }
}

@Composable
fun HomeRoleSwitcherCard(
    currentRole: UserRole,
    isBusy: Boolean = false,
    onSwitchRole: (UserRole) -> Unit
) {
    val s = LocalStrings.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().testTag("home_role_switcher_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text(
                    text = s.switchRole,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RoleSwitchChip(
                    label = "Labour",
                    icon = Icons.Default.Construction,
                    selected = currentRole == UserRole.LABOUR,
                    activeColor = IndiaGreen,
                    enabled = !isBusy,
                    tag = "home_switch_labour_button",
                    onClick = { if (currentRole != UserRole.LABOUR) onSwitchRole(UserRole.LABOUR) },
                    modifier = Modifier.weight(1f)
                )
                RoleSwitchChip(
                    label = "Contractor",
                    icon = Icons.Default.Engineering,
                    selected = currentRole == UserRole.CONTRACTOR,
                    activeColor = MitrNavy,
                    enabled = !isBusy,
                    tag = "home_switch_contractor_button",
                    onClick = { if (currentRole != UserRole.CONTRACTOR) onSwitchRole(UserRole.CONTRACTOR) },
                    modifier = Modifier.weight(1f)
                )
                RoleSwitchChip(
                    label = "Guest",
                    icon = Icons.Default.HomeWork,
                    selected = currentRole == UserRole.GUEST,
                    activeColor = MitrOrangeDeep,
                    enabled = !isBusy,
                    tag = "home_switch_guest_button",
                    onClick = { if (currentRole != UserRole.GUEST) onSwitchRole(UserRole.GUEST) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun RoleSwitchChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    activeColor: Color,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = if (selected) {
            ButtonDefaults.buttonColors(containerColor = activeColor, contentColor = Color.White)
        } else {
            ButtonDefaults.buttonColors(containerColor = CreamSurfaceVariant, contentColor = NavyHeader)
        },
        border = if (selected) null else BorderStroke(1.dp, CreamBorder),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        modifier = modifier.height(48.dp).testTag(tag)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
