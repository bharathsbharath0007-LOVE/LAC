package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.*
import com.example.ui.components.*
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.*
import java.util.Locale

/**
 * Reusable Linways V4–style Monthly Attendance Calendar card.
 * Green = Present, Red = Absent, Amber/Yellow = Half-Day, Blue = Holiday.
 */
@Composable
fun LinwaysMonthlyCalendar(
    yearMonth: String,
    sheet: MonthlyAttendance?,
    onDayClick: ((String) -> Unit)? = null,
    selectedDayKey: String? = null,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    val daysCount = remember(yearMonth) { BharatConstants.daysInMonth(yearMonth) }
    val offset = remember(yearMonth) { BharatConstants.firstDayOfWeekOffset(yearMonth) }
    val dayHeaders = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

    val present = sheet?.presentCount ?: 0
    val absent = sheet?.absentCount ?: 0
    val half = sheet?.halfDayCount ?: 0
    val leave = (sheet?.leaveCount ?: 0) + (sheet?.holidayCount ?: 0)
    val otSum = sheet?.totalOvertimeHours ?: 0.0
    val workingDays = (present + absent + half + leave).coerceAtLeast(1)
    val attendancePct = (((present + half * 0.5) / workingDays) * 100).toInt().coerceIn(0, 100)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = CreamSurface,
        border = BorderStroke(1.dp, CreamBorder),
        shadowElevation = 2.dp
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Header row with attendance percentage badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = BharatConstants.formatMonthLabel(yearMonth),
                        style = MaterialTheme.typography.titleLarge,
                        color = NavyHeader
                    )
                    if (sheet != null && sheet.siteName.isNotBlank()) {
                        Text(
                            text = "${sheet.siteName} • OT: ${"%.1f".format(otSum)} hrs",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (attendancePct >= 75) IndiaGreenLight else HalfDayAmberLight
                ) {
                    Text(
                        text = "$attendancePct%",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (attendancePct >= 75) IndiaGreenDark else Color(0xFF7A5200),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            // Progress bar
            LinearProgressIndicator(
                progress = { attendancePct / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = IndiaGreen,
                trackColor = CreamSurfaceVariant
            )

            // Weekday labels
            Row(modifier = Modifier.fillMaxWidth()) {
                dayHeaders.forEachIndexed { idx, label ->
                    Text(
                        text = label,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (idx == 0) HolidayBlue else TextSecondary
                    )
                }
            }

            // Calendar grid (rows of 7)
            val totalCells = offset + daysCount
            val rows = (totalCells + 6) / 7
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in 0 until rows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        for (c in 0 until 7) {
                            val cellIndex = r * 7 + c
                            val dayNum = cellIndex - offset + 1
                            if (dayNum in 1..daysCount) {
                                val dayKey = dayNum.toString().padStart(2, '0')
                                val status = AttendanceStatus.safeValueOf(sheet?.dayStatuses?.get(dayKey))
                                val ot = sheet?.dayOvertime?.get(dayKey) ?: 0.0
                                val isSelected = selectedDayKey == dayKey

                                val (bg, fg, tagChar) = when (status) {
                                    AttendanceStatus.PRESENT -> Triple(IndiaGreenLight, IndiaGreenDark, "P")
                                    AttendanceStatus.ABSENT -> Triple(AbsentRedLight, AbsentRed, "A")
                                    AttendanceStatus.HALF_DAY -> Triple(HalfDayAmberLight, Color(0xFF8A5C00), "H")
                                    AttendanceStatus.LEAVE -> Triple(HolidayBlueLight, HolidayBlue, "L")
                                    AttendanceStatus.HOLIDAY -> Triple(HolidayBlueLight, HolidayBlue, "S")
                                    null -> Triple(CreamSurfaceVariant.copy(alpha = 0.55f), TextSecondary, "")
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(0.95f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(bg)
                                        .border(
                                            width = if (isSelected) 2.dp else 0.7.dp,
                                            color = if (isSelected) NavyHeader else fg.copy(alpha = 0.25f),
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .then(
                                            if (onDayClick != null) Modifier.clickable { onDayClick(dayKey) }
                                            else Modifier
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = "$dayNum",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = fg
                                        )
                                        if (tagChar.isNotEmpty()) {
                                            Text(
                                                text = if (ot > 0) "${tagChar}+" else tagChar,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = fg
                                            )
                                        }
                                    }
                                }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            // Legend + Summary Counts
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                LegendChip(s.present, "$present", IndiaGreen)
                LegendChip(s.absent, "$absent", AbsentRed)
                LegendChip("Half", "$half", HalfDayAmber)
                LegendChip("Leave", "$leave", HolidayBlue)
            }
        }
    }
}

@Composable
private fun LegendChip(label: String, count: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(
            text = "$label: $count",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary
        )
    }
}

/**
 * Labour side Attendance Tab with Check-In, Check-Out, site logging and monthly calendar.
 */
@Composable
fun LabourAttendanceScreen(
    selectedMonth: String,
    onSelectMonth: (String) -> Unit,
    attendanceSheets: List<MonthlyAttendance>,
    myLabourProfile: LabourProfile?,
    onCheckIn: (String) -> Unit = {},
    onCheckOut: () -> Unit = {}
) {
    val s = LocalStrings.current
    val currentSheet = remember(attendanceSheets, selectedMonth, myLabourProfile) {
        attendanceSheets.firstOrNull {
            it.yearMonth == selectedMonth && (myLabourProfile == null || it.labourId == myLabourProfile.id)
        } ?: attendanceSheets.firstOrNull { it.yearMonth == selectedMonth }
    }
    var inspectedDay by remember { mutableStateOf<String?>(null) }
    val todayDayKey = remember { java.text.SimpleDateFormat("dd", java.util.Locale.getDefault()).format(java.util.Date()) }
    var siteInput by remember { mutableStateOf(currentSheet?.daySites?.get(todayDayKey) ?: "Main Construction Site") }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(CreamBackground),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            MonthSelectorBar(selectedMonth = selectedMonth, onSelectMonth = onSelectMonth)
        }
        item {
            val todayCheckIn = currentSheet?.dayCheckIns?.get(todayDayKey)
            val todayCheckOut = currentSheet?.dayCheckOuts?.get(todayDayKey)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CreamSurface,
                border = BorderStroke(2.dp, SaffronPrimary.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.AccessTime, contentDescription = null, tint = SaffronPrimary)
                            Text("Today's Attendance & Check-In", style = MaterialTheme.typography.titleMedium, color = NavyHeader, fontWeight = FontWeight.Bold)
                        }
                        StatusPill(
                            text = if (todayCheckIn != null) "Checked In" else "Not Checked In",
                            color = if (todayCheckIn != null) IndiaGreenDark else SaffronDark,
                            bgColor = if (todayCheckIn != null) IndiaGreenLight else SaffronLight
                        )
                    }

                    OutlinedTextField(
                        value = siteInput,
                        onValueChange = { siteInput = it },
                        label = { Text("Work Site Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onCheckIn(siteInput) },
                            colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                            modifier = Modifier.weight(1f).testTag("check_in_button")
                        ) {
                            Icon(Icons.Default.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (todayCheckIn != null) "Update Check-In" else "Check In Now")
                        }
                        Button(
                            onClick = { onCheckOut() },
                            enabled = todayCheckIn != null && todayCheckOut == null,
                            colors = ButtonDefaults.buttonColors(containerColor = NavyHeader, contentColor = Color.White),
                            modifier = Modifier.weight(1f).testTag("check_out_button")
                        ) {
                            Icon(Icons.Default.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (todayCheckOut != null) "Checked Out" else "Check Out")
                        }
                    }

                    if (todayCheckIn != null || todayCheckOut != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Check-In: ${todayCheckIn ?: "---"}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            Text("Check-Out: ${todayCheckOut ?: "---"}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                }
            }
        }
        item {
            LinwaysMonthlyCalendar(
                yearMonth = selectedMonth,
                sheet = currentSheet,
                selectedDayKey = inspectedDay,
                onDayClick = { inspectedDay = it }
            )
        }
        if (inspectedDay != null && currentSheet != null) {
            item {
                val st = AttendanceStatus.safeValueOf(currentSheet.dayStatuses[inspectedDay])
                val ot = currentSheet.dayOvertime[inspectedDay] ?: 0.0
                val cin = currentSheet.dayCheckIns[inspectedDay]
                val cout = currentSheet.dayCheckOuts[inspectedDay]
                val site = currentSheet.daySites[inspectedDay]
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = SaffronSoft,
                    border = BorderStroke(1.dp, SaffronPrimary.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Date: $selectedMonth-$inspectedDay",
                                style = MaterialTheme.typography.titleSmall,
                                color = NavyHeader,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(onClick = { inspectedDay = null }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Close day details",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Text(
                            text = "Status: ${st?.name?.replace("_", " ") ?: "Not Marked"}  •  Overtime: ${"%.1f".format(ot)} hrs",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        if (!cin.isNullOrBlank() || !cout.isNullOrBlank() || !site.isNullOrBlank()) {
                            Text(
                                text = "Site: ${site ?: "Main Site"} | Check-In: ${cin ?: "---"} | Check-Out: ${cout ?: "---"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = NavyDark,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
        item {
            val checkInsMap = currentSheet?.dayCheckIns.orEmpty()
            if (checkInsMap.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CreamSurface,
                    border = BorderStroke(1.dp, CreamBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Check-In & Check-Out Logs (${checkInsMap.size} days recorded)", style = MaterialTheme.typography.titleMedium, color = NavyHeader)
                        checkInsMap.entries.sortedByDescending { it.key }.forEach { (day, cin) ->
                            val cout = currentSheet?.dayCheckOuts?.get(day)
                            val site = currentSheet?.daySites?.get(day) ?: "Main Site"
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("$selectedMonth-$day ($site)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = NavyHeader)
                                    Text("In: $cin  •  Out: ${cout ?: "Pending"}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                }
                                StatusPill(
                                    text = if (cout != null) "Completed" else "Checked In",
                                    color = if (cout != null) IndiaGreenDark else SaffronDark,
                                    bgColor = if (cout != null) IndiaGreenLight else SaffronLight
                                )
                            }
                            HorizontalDivider(color = CreamBorder.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
        item {
            val wage = currentSheet?.dailyWage ?: myLabourProfile?.expectedDailyWage ?: 750
            val otRate = currentSheet?.overtimeRate ?: 100
            val estPay = BharatConstants.calculateNetPayable(
                dailyWage = wage,
                daysPresent = currentSheet?.presentCount ?: 0,
                halfDays = currentSheet?.halfDayCount ?: 0,
                overtimeHours = currentSheet?.totalOvertimeHours ?: 0.0,
                overtimeRate = otRate,
                bonus = 0,
                advance = 0,
                deductions = 0
            )
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CreamSurface,
                border = BorderStroke(1.dp, CreamBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Monthly Summary", style = MaterialTheme.typography.titleMedium, color = NavyHeader)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Effective Days Worked", color = TextSecondary)
                        Text("${currentSheet?.effectiveDays ?: 0.0} days", fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(s.overtimeHours, color = TextSecondary)
                        Text("${"%.1f".format(currentSheet?.totalOvertimeHours ?: 0.0)} hrs", fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Daily Wage Rate", color = TextSecondary)
                        Text(BharatConstants.formatInr(wage), fontWeight = FontWeight.Bold)
                    }
                    HorizontalDivider(color = CreamBorder)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Estimated Gross Pay", fontWeight = FontWeight.Bold, color = NavyHeader)
                        Text(
                            BharatConstants.formatInr(estPay),
                            style = MaterialTheme.typography.titleMedium,
                            color = IndiaGreen,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Contractor side Attendance Tab ("My Workers" — ONLY approved or hired labour!)
 */
@Composable
fun ContractorAttendanceScreen(
    selectedMonth: String,
    selectedDay: String,
    onSelectMonth: (String) -> Unit,
    onSelectDay: (String) -> Unit,
    approvedWorkers: List<LabourProfile>,
    attendanceSheets: List<MonthlyAttendance>,
    onMarkAttendance: (LabourProfile, AttendanceStatus, Double) -> Unit,
    onClearAttendanceDay: (LabourProfile) -> Unit = {},
    onMarkAllPresent: (List<LabourProfile>) -> Unit,
    onAutoGenerateSalary: (LabourProfile, MonthlyAttendance?) -> Unit,
    lastUndoSummary: String? = null,
    onUndoLastChange: () -> Unit = {},
    attendanceEditLogs: List<AttendanceEditLog> = emptyList(),
    onNavigateFindLabour: (() -> Unit)? = null
) {
    val s = LocalStrings.current
    var showMonthlyReport by remember { mutableStateOf(false) }
    var expandedWorkerCalendarId by remember { mutableStateOf<String?>(null) }
    var expandedAuditLogWorkerId by remember { mutableStateOf<String?>(null) }
    val daysCount = remember(selectedMonth) { BharatConstants.daysInMonth(selectedMonth) }
    val clampedDay = remember(selectedMonth, selectedDay) {
        BharatConstants.clampDayKeyForMonth(selectedMonth, selectedDay)
    }
    val selectedDateLabel = remember(selectedMonth, clampedDay) {
        BharatConstants.formatDisplayDate(selectedMonth, clampedDay)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("contractor_attendance_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            MonthSelectorBar(selectedMonth = selectedMonth, onSelectMonth = onSelectMonth)
        }

        // Daily vs Monthly Report segmented toggle
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !showMonthlyReport,
                    onClick = { showMonthlyReport = false },
                    label = { Text("Daily Register", fontWeight = FontWeight.SemiBold) },
                    leadingIcon = { Icon(Icons.Default.EditCalendar, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f).testTag("daily_register_tab")
                )
                FilterChip(
                    selected = showMonthlyReport,
                    onClick = { showMonthlyReport = true },
                    label = { Text("Monthly Report", fontWeight = FontWeight.SemiBold) },
                    leadingIcon = { Icon(Icons.Default.Assessment, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f).testTag("monthly_report_tab")
                )
            }
        }

        // Server-enforced policy note
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CreamSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = NavyHeader, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Only labourers who accepted your work offer appear here. Every edit is logged and sent to the labourer.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }
        }

        if (approvedWorkers.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().testTag("attendance_empty_state")
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.GroupAdd, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(44.dp))
                        Text(
                            text = "No accepted workers yet",
                            style = MaterialTheme.typography.titleMedium,
                            color = NavyHeader,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Send a work offer from Find Labour. Once a labourer accepts your offer, their monthly attendance calendar unlocks here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                        if (onNavigateFindLabour != null) {
                            Button(
                                onClick = onNavigateFindLabour,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.height(48.dp).testTag("attendance_go_find_labour_button")
                            ) {
                                Icon(Icons.Default.PersonSearch, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Find Labour & Send Offer", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        } else if (!showMonthlyReport) {
            // Undo banner when an attendance edit or Mark All Present can be undone
            if (!lastUndoSummary.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SaffronLight,
                        border = BorderStroke(1.2.dp, SaffronDark.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth().testTag("attendance_undo_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.Undo, contentDescription = null, tint = NavyHeader, modifier = Modifier.size(20.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Last change saved",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                                Text(
                                    text = lastUndoSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = NavyHeader,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = onUndoLastChange,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NavyHeader,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("attendance_undo_button")
                            ) {
                                Text("Undo", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Day picker strip + exact Selected Date banner
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NavyHeader.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, NavyHeader.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth().testTag("att_selected_date_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.CalendarToday, contentDescription = null, tint = NavyHeader, modifier = Modifier.size(18.dp))
                                Column {
                                    Text(
                                        text = "Selected Date",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                    Text(
                                        text = selectedDateLabel,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = NavyHeader
                                    )
                                }
                            }
                            val todayMonth = BharatConstants.currentYearMonth()
                            val todayKey = BharatConstants.currentDayKey()
                            if (selectedMonth != todayMonth || clampedDay != todayKey) {
                                TextButton(
                                    onClick = {
                                        onSelectMonth(todayMonth)
                                        onSelectDay(todayKey)
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("att_jump_today_button")
                                ) {
                                    Text("Today", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    Text(
                        text = "Tap a date below to mark (${BharatConstants.formatMonthLabel(selectedMonth)})",
                        style = MaterialTheme.typography.labelLarge,
                        color = NavyHeader
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (d in 1..daysCount) {
                            val key = d.toString().padStart(2, '0')
                            val active = key == clampedDay
                            val markedCountForDay = approvedWorkers.count { w ->
                                attendanceSheets.firstOrNull { it.labourId == w.id && it.yearMonth == selectedMonth }
                                    ?.dayStatuses?.containsKey(key) == true
                            }
                            Surface(
                                onClick = { onSelectDay(key) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (active) SaffronPrimary else CreamSurface,
                                border = BorderStroke(
                                    width = if (active) 2.dp else 1.dp,
                                    color = if (active) SaffronDark else CreamBorder
                                ),
                                modifier = Modifier
                                    .size(width = 48.dp, height = 48.dp)
                                    .testTag("att_day_chip_$key")
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = "$d",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = if (active) NavyDark else TextPrimary
                                    )
                                    if (markedCountForDay > 0) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(if (active) NavyDark else IndiaGreen)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Big "Mark All Present" button
                    Button(
                        onClick = { onMarkAllPresent(approvedWorkers) },
                        colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(54.dp).testTag("mark_all_present_button")
                    ) {
                        Icon(Icons.Default.DoneAll, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${s.markAllPresent} (${approvedWorkers.size}) • $selectedDateLabel",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            items(approvedWorkers, key = { it.id }) { worker ->
                val sheet = attendanceSheets.firstOrNull { it.labourId == worker.id && it.yearMonth == selectedMonth }
                val curStatus = AttendanceStatus.safeValueOf(sheet?.dayStatuses?.get(clampedDay))
                val curOt = sheet?.dayOvertime?.get(clampedDay) ?: 0.0
                val workerWage = sheet?.dailyWage?.takeIf { it >= 100 } ?: worker.expectedDailyWage.coerceAtLeast(100)
                val workerOtRate = sheet?.overtimeRate?.takeIf { it > 0 } ?: 100
                val liveGross = BharatConstants.calculateNetPayable(
                    dailyWage = workerWage,
                    daysPresent = sheet?.presentCount ?: 0,
                    halfDays = sheet?.halfDayCount ?: 0,
                    overtimeHours = sheet?.totalOvertimeHours ?: 0.0,
                    overtimeRate = workerOtRate,
                    bonus = 0,
                    advance = 0,
                    deductions = 0
                )
                val effDays = sheet?.effectiveDays ?: 0.0
                val effDaysText = if (effDays % 1.0 == 0.0) "${effDays.toInt()}" else String.format(Locale.US, "%.1f", effDays)
                val workerLogs = remember(attendanceEditLogs, worker.id, selectedMonth) {
                    attendanceEditLogs.filter { it.labourId == worker.id && it.yearMonth == selectedMonth }
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CreamSurface,
                    border = BorderStroke(1.dp, CreamBorder),
                    shadowElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth().testTag("att_worker_${worker.id}")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            WorkerAvatar(worker.fullName, worker.photoUri, worker.avatarColorIndex, size = 46.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = worker.fullName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = NavyHeader,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${worker.occupation} • ${BharatConstants.formatInr(workerWage)}/day",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Month total: $effDaysText days • Est. ${BharatConstants.formatInr(liveGross)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = IndiaGreenDark,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(
                                onClick = {
                                    expandedWorkerCalendarId = if (expandedWorkerCalendarId == worker.id) null else worker.id
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("att_toggle_grid_${worker.id}")
                            ) {
                                Icon(Icons.Default.CalendarMonth, contentDescription = "Calendar", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (expandedWorkerCalendarId == worker.id) "Hide" else "Calendar")
                            }
                        }

                        // P / A / H / L big tap buttons (Present, Absent, Half-day, Leave)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AttStatusButton(
                                label = "Present",
                                selected = curStatus == AttendanceStatus.PRESENT,
                                activeColor = IndiaGreen,
                                onClick = { onMarkAttendance(worker, AttendanceStatus.PRESENT, curOt) },
                                modifier = Modifier.weight(1f).testTag("att_btn_present_${worker.id}")
                            )
                            AttStatusButton(
                                label = "Half Day",
                                selected = curStatus == AttendanceStatus.HALF_DAY,
                                activeColor = HalfDayAmber,
                                onClick = { onMarkAttendance(worker, AttendanceStatus.HALF_DAY, curOt) },
                                modifier = Modifier.weight(1f).testTag("att_btn_half_${worker.id}")
                            )
                            AttStatusButton(
                                label = "Absent",
                                selected = curStatus == AttendanceStatus.ABSENT,
                                activeColor = AbsentRed,
                                onClick = { onMarkAttendance(worker, AttendanceStatus.ABSENT, 0.0) },
                                modifier = Modifier.weight(1f).testTag("att_btn_absent_${worker.id}")
                            )
                            AttStatusButton(
                                label = "Leave",
                                selected = curStatus == AttendanceStatus.LEAVE,
                                activeColor = HolidayBlue,
                                onClick = { onMarkAttendance(worker, AttendanceStatus.LEAVE, 0.0) },
                                modifier = Modifier.weight(1f).testTag("att_btn_leave_${worker.id}")
                            )
                        }

                        // Overtime stepper row + Clear Day option (all >= 48.dp touch targets)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Schedule, contentDescription = null, tint = SaffronDark, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Overtime: ${"%.1f".format(curOt)} hrs", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (curStatus != null) {
                                    TextButton(
                                        onClick = { onClearAttendanceDay(worker) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("att_btn_clear_${worker.id}")
                                    ) {
                                        Text("Clear", color = AbsentRed, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                FilledTonalIconButton(
                                    onClick = {
                                        val next = (curOt - 0.5).coerceAtLeast(0.0)
                                        onMarkAttendance(worker, curStatus ?: AttendanceStatus.PRESENT, next)
                                    },
                                    modifier = Modifier.size(48.dp).testTag("att_ot_minus_${worker.id}")
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "Decrease overtime")
                                }
                                FilledTonalIconButton(
                                    onClick = {
                                        val next = (curOt + 0.5).coerceAtMost(12.0)
                                        onMarkAttendance(worker, curStatus ?: AttendanceStatus.PRESENT, next)
                                    },
                                    modifier = Modifier.size(48.dp).testTag("att_ot_plus_${worker.id}")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Increase overtime")
                                }
                            }
                        }

                        if (expandedWorkerCalendarId == worker.id) {
                            LinwaysMonthlyCalendar(
                                yearMonth = selectedMonth,
                                sheet = sheet,
                                selectedDayKey = clampedDay,
                                onDayClick = { onSelectDay(it) }
                            )
                        }

                        if (workerLogs.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    expandedAuditLogWorkerId = if (expandedAuditLogWorkerId == worker.id) null else worker.id
                                },
                                modifier = Modifier.testTag("att_audit_toggle_${worker.id}")
                            ) {
                                Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (expandedAuditLogWorkerId == worker.id) {
                                        "Hide Edit Log (${workerLogs.size})"
                                    } else {
                                        "View Edit Log (${workerLogs.size})"
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (expandedAuditLogWorkerId == worker.id) {
                                AttendanceAuditLogList(logs = workerLogs.take(8))
                            }
                        }
                    }
                }
            }
        } else {
            // Monthly Report View with Calendar Grid, Totals (Present, Absent, Half-day, Leave), Wage Amount & Audit Log
            items(approvedWorkers, key = { "rep_${it.id}" }) { worker ->
                val sheet = attendanceSheets.firstOrNull { it.labourId == worker.id && it.yearMonth == selectedMonth }
                val present = sheet?.presentCount ?: 0
                val half = sheet?.halfDayCount ?: 0
                val absent = sheet?.absentCount ?: 0
                val leave = (sheet?.leaveCount ?: 0) + (sheet?.holidayCount ?: 0)
                val ot = sheet?.totalOvertimeHours ?: 0.0
                val wageRate = sheet?.dailyWage?.takeIf { it > 0 } ?: worker.expectedDailyWage
                val otRate = sheet?.overtimeRate?.takeIf { it > 0 } ?: (wageRate / 8.0 * 1.25).toInt()
                val gross = BharatConstants.calculateNetPayable(
                    wageRate, present, half, ot, otRate, 0, 0, 0
                )
                val workerLogs = remember(attendanceEditLogs, worker.id, selectedMonth) {
                    attendanceEditLogs.filter { it.labourId == worker.id && it.yearMonth == selectedMonth }
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CreamSurface,
                    border = BorderStroke(1.dp, CreamBorder),
                    modifier = Modifier.fillMaxWidth().testTag("att_monthly_report_${worker.id}")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            WorkerAvatar(worker.fullName, worker.photoUri, worker.avatarColorIndex, size = 44.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(worker.fullName, style = MaterialTheme.typography.titleMedium, color = NavyHeader, fontWeight = FontWeight.Bold)
                                Text(
                                    "${worker.occupation} • ${BharatConstants.formatInr(wageRate)}/day",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    BharatConstants.formatInr(gross),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = IndiaGreen,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = "${"%.1f".format(present + half * 0.5)} eff. days",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            StatusPill("P: $present", IndiaGreenDark, IndiaGreenLight)
                            StatusPill("A: $absent", AbsentRed, AbsentRedLight)
                            StatusPill("H: $half", Color(0xFF7A5200), HalfDayAmberLight)
                            StatusPill("L: $leave", HolidayBlue, HolidayBlueLight)
                        }
                        if (ot > 0.0) {
                            Text(
                                text = "Overtime: ${"%.1f".format(ot)} hrs @ ${BharatConstants.formatInr(otRate)}/hr",
                                style = MaterialTheme.typography.labelMedium,
                                color = NavyHeader
                            )
                        }
                        LinwaysMonthlyCalendar(
                            yearMonth = selectedMonth,
                            sheet = sheet,
                            selectedDayKey = selectedDay,
                            onDayClick = { day ->
                                onSelectDay(day)
                                showMonthlyReport = false
                            }
                        )
                        if (workerLogs.isNotEmpty()) {
                            Text(
                                text = "Recent Edits (${workerLogs.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = NavyHeader,
                                fontWeight = FontWeight.Bold
                            )
                            AttendanceAuditLogList(logs = workerLogs.take(5))
                        }
                        Button(
                            onClick = { onAutoGenerateSalary(worker, sheet) },
                            colors = ButtonDefaults.buttonColors(containerColor = SaffronPrimary, contentColor = NavyDark),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Icon(Icons.Default.ReceiptLong, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("${s.generateSalary} (${BharatConstants.formatInr(gross)})", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }
}

@Composable
fun AttendanceAuditLogList(logs: List<AttendanceEditLog>) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CreamSurfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            logs.forEach { log ->
                val oldLabel = AttendanceStatus.safeValueOf(log.oldStatus)?.displayLabel
                    ?: if (log.oldStatus == "UNMARKED") "Unmarked" else log.oldStatus
                val newLabel = AttendanceStatus.safeValueOf(log.newStatus)?.displayLabel ?: log.newStatus
                val editedDate = BharatConstants.formatTimestampDate(log.editedAt).ifBlank { "Just now" }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${log.yearMonth}-${log.dayKey}: $oldLabel → $newLabel" +
                            if (log.newOvertime > 0.0 || log.oldOvertime != log.newOvertime) {
                                " (OT: ${"%.1f".format(log.oldOvertime)}h → ${"%.1f".format(log.newOvertime)}h)"
                            } else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = NavyDark,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Edited by ${log.editorName.ifBlank { log.contractorName }} • $editedDate",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun AttStatusButton(
    label: String,
    selected: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) activeColor else CreamSurfaceVariant.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, if (selected) activeColor else CreamBorder),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) Color.White else TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}
