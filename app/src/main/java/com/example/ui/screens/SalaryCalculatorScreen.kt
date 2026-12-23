package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.*
import com.example.ui.components.MonthSelectorBar
import com.example.ui.components.UpiDisclaimerBanner
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.*
import com.example.util.IntentAndPdfUtils
import com.example.util.InstalledUpiApp
import com.example.util.UpiPaymentHelper
import com.example.util.UpiPaymentResult
import com.example.util.UpiPaymentStatus
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SalaryCalculatorScreen(
    role: UserRole,
    selectedMonth: String,
    onSelectMonth: (String) -> Unit,
    workers: List<LabourProfile>,
    attendanceSheets: List<MonthlyAttendance>,
    account: UserAccount,
    onSaveSalaryRecord: (
        labour: LabourProfile,
        dailyWage: Int,
        daysPresent: Int,
        halfDays: Int,
        otHours: Double,
        otRate: Int,
        bonus: Int,
        advance: Int,
        deductions: Int
    ) -> Unit,
    activeWagePayment: WagePaymentRecord? = null,
    isStartingWagePayment: Boolean = false,
    isRefreshingWagePayment: Boolean = false,
    wagePaymentStep: String? = null,
    wagePaymentMessage: String? = null,
    salaryRecords: List<SalaryRecord> = emptyList(),
    workerPaymentDetailsMap: Map<String, PaymentDetails> = emptyMap(),
    onRecordUpiPayment: ((
        labour: LabourProfile,
        dailyWage: Int,
        daysPresent: Int,
        halfDays: Int,
        otHours: Double,
        otRate: Int,
        bonus: Int,
        advance: Int,
        deductions: Int,
        upiRef: String
    ) -> Unit)? = null,
    onPayViaRazorpay: ((
        labour: LabourProfile,
        dailyWage: Int,
        daysPresent: Int,
        halfDays: Int,
        otHours: Double,
        otRate: Int,
        bonus: Int,
        advance: Int,
        deductions: Int
    ) -> Unit)? = null,
    onRefreshWagePaymentStatus: (() -> Unit)? = null,
    onDismissWagePaymentStatus: (() -> Unit)? = null,
    onPreloadRazorpay: (() -> Unit)? = null
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var selectedWorkerId by rememberSaveable { mutableStateOf(workers.firstOrNull()?.id ?: "") }
    val selectedWorker = remember(workers, selectedWorkerId) {
        workers.firstOrNull { it.id == selectedWorkerId } ?: workers.firstOrNull()
    }
    var workerDropdownExpanded by remember { mutableStateOf(false) }

    val matchedSheet = remember(selectedWorker?.id, selectedMonth, attendanceSheets) {
        selectedWorker?.let { w ->
            attendanceSheets.firstOrNull { it.labourId == w.id && it.yearMonth == selectedMonth }
        } ?: attendanceSheets.firstOrNull { it.yearMonth == selectedMonth }
    }

    val stateKeyWorker = selectedWorker?.id ?: ""
    val stateKeySheet = matchedSheet?.id ?: ""

    val workerNameInput = selectedWorker?.fullName ?: account.displayName.ifBlank { "Worker" }
    var dailyWageStr by rememberSaveable(stateKeyWorker, stateKeySheet) {
        mutableStateOf((matchedSheet?.dailyWage?.takeIf { it >= 100 } ?: selectedWorker?.expectedDailyWage?.coerceAtLeast(100) ?: 850).toString())
    }
    var daysPresentStr by rememberSaveable(stateKeyWorker, stateKeySheet, selectedMonth) {
        mutableStateOf((matchedSheet?.presentCount ?: 0).toString())
    }
    var halfDaysStr by rememberSaveable(stateKeyWorker, stateKeySheet, selectedMonth) {
        mutableStateOf((matchedSheet?.halfDayCount ?: 0).toString())
    }
    var otHoursStr by rememberSaveable(stateKeyWorker, stateKeySheet, selectedMonth) {
        mutableStateOf(String.format(java.util.Locale.US, "%.1f", matchedSheet?.totalOvertimeHours ?: 0.0))
    }
    var otRateStr by rememberSaveable(stateKeyWorker, stateKeySheet) {
        val effWage = matchedSheet?.dailyWage?.takeIf { it >= 100 } ?: selectedWorker?.expectedDailyWage?.coerceAtLeast(100) ?: 850
        val defaultOt = matchedSheet?.overtimeRate?.takeIf { it > 0 } ?: (effWage / 8.0 * 1.25).toInt()
        mutableStateOf(defaultOt.toString())
    }
    var bonusStr by rememberSaveable(stateKeyWorker, selectedMonth) { mutableStateOf("0") }
    var advanceStr by rememberSaveable(stateKeyWorker, selectedMonth) { mutableStateOf("0") }
    var deductionsStr by rememberSaveable(stateKeyWorker, selectedMonth) { mutableStateOf("0") }
    var saveAttemptError by remember { mutableStateOf<String?>(null) }
    var showConfirmPaymentSheet by remember { mutableStateOf(false) }
    var showPhonePeUpiSheet by remember { mutableStateOf(false) }
    var lastUpiResult by remember { mutableStateOf<UpiPaymentResult?>(null) }
    var showSaveUpiRefDialog by remember { mutableStateOf(false) }
    var upiRefInput by remember { mutableStateOf("") }
    var upiRefError by remember { mutableStateOf<String?>(null) }

    val installedUpiApps = remember(context, showPhonePeUpiSheet) {
        if (showPhonePeUpiSheet) UpiPaymentHelper.detectInstalledUpiApps(context) else emptyList()
    }

    val upiLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        val parsed = UpiPaymentHelper.parseUpiActivityResult(activityResult.resultCode, activityResult.data)
        lastUpiResult = parsed
        if (parsed.txnRef.isNotBlank()) {
            upiRefInput = parsed.txnRef
        }
        if (parsed.status == UpiPaymentStatus.SUCCESS) {
            upiRefError = null
            showSaveUpiRefDialog = true
        }
    }

    // Warm up Razorpay Checkout only when user opens the Confirm Payment sheet so viewing the calculator never spawns a WebView renderer.
    LaunchedEffect(showConfirmPaymentSheet) {
        if (showConfirmPaymentSheet && role == UserRole.CONTRACTOR) {
            onPreloadRazorpay?.invoke()
        }
    }

    // Keep calculator automatically synced whenever attendance changes on the Calendar tab
    LaunchedEffect(
        stateKeyWorker,
        selectedMonth,
        matchedSheet?.presentCount,
        matchedSheet?.halfDayCount,
        matchedSheet?.totalOvertimeHours,
        matchedSheet?.dailyWage,
        matchedSheet?.overtimeRate
    ) {
        if (matchedSheet != null) {
            if (matchedSheet.dailyWage >= 100) {
                dailyWageStr = matchedSheet.dailyWage.toString()
            }
            daysPresentStr = matchedSheet.presentCount.toString()
            halfDaysStr = matchedSheet.halfDayCount.toString()
            otHoursStr = String.format(java.util.Locale.US, "%.1f", matchedSheet.totalOvertimeHours)
            if (matchedSheet.overtimeRate > 0) {
                otRateStr = matchedSheet.overtimeRate.toString()
            }
        } else if (selectedWorker != null) {
            val wWage = selectedWorker.expectedDailyWage.coerceAtLeast(100)
            dailyWageStr = wWage.toString()
            daysPresentStr = "0"
            halfDaysStr = "0"
            otHoursStr = "0.0"
            otRateStr = (wWage / 8.0 * 1.25).toInt().toString()
        }
        saveAttemptError = null
    }

    val daysInSelectedMonth = remember(selectedMonth) { BharatConstants.daysInMonth(selectedMonth) }
    val dailyWage = dailyWageStr.toIntOrNull() ?: 0
    val daysPresent = daysPresentStr.toIntOrNull() ?: 0
    val halfDays = halfDaysStr.toIntOrNull() ?: 0
    val otHours = otHoursStr.toDoubleOrNull() ?: 0.0
    val otRate = otRateStr.toIntOrNull() ?: 0
    val bonus = bonusStr.toIntOrNull() ?: 0
    val advance = advanceStr.toIntOrNull() ?: 0
    val deductions = deductionsStr.toIntOrNull() ?: 0

    val validationErrors = remember(
        dailyWageStr, dailyWage, daysPresent, halfDays, daysInSelectedMonth, otHoursStr, otHours, otRate, advance, deductions
    ) {
        buildList {
            if (dailyWageStr.isBlank() || dailyWage < 100) {
                add("Enter a valid daily wage of at least ₹100.")
            }
            if (daysPresent + halfDays > daysInSelectedMonth) {
                add("Present ($daysPresent) + Half-Days ($halfDays) cannot exceed $daysInSelectedMonth days in this month.")
            }
            if (otHoursStr.isNotBlank() && otHoursStr.toDoubleOrNull() == null) {
                add("Enter valid Overtime hours (for example, 2.5).")
            } else if (otHours > 300.0) {
                add("Overtime hours seem too high (max 300 hrs/month).")
            }
            if (otHours > 0.0 && otRate <= 0) {
                add("Enter an Overtime rate (₹/hr) when OT hours are above 0.")
            }
        }
    }

    val basePay = daysPresent * dailyWage
    val halfPay = Math.round(halfDays * (dailyWage / 2.0)).toInt()
    val otPay = Math.round(otHours * otRate).toInt()
    val grossPay = basePay + halfPay + otPay + bonus
    val totalDeductions = advance + deductions
    val netPayable = BharatConstants.calculateNetPayable(
        dailyWage, daysPresent, halfDays, otHours, otRate, bonus, advance, deductions
    )
    val monthLabel = BharatConstants.formatMonthLabel(selectedMonth)
    val siteName = matchedSheet?.siteName ?: account.companyName.ifBlank { "Construction Site" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        MonthSelectorBar(selectedMonth = selectedMonth, onSelectMonth = onSelectMonth)

        // Worker Auto-Fill Selector
        if (workers.isNotEmpty()) {
            ExposedDropdownMenuBox(
                expanded = workerDropdownExpanded,
                onExpandedChange = { open ->
                    if (open) focusManager.clearFocus()
                    workerDropdownExpanded = open
                }
            ) {
                OutlinedTextField(
                    value = selectedWorker?.let { "${it.fullName} (${it.occupation})" } ?: "Select worker",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Auto-fill from Worker Attendance") },
                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, tint = NavyHeader) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(workerDropdownExpanded) },
                    colors = mitrTextFieldColors(containerColor = CreamSurface),
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth().testTag("calc_worker_dropdown")
                )
                ExposedDropdownMenu(
                    expanded = workerDropdownExpanded,
                    onDismissRequest = { workerDropdownExpanded = false }
                ) {
                    workers.forEach { w ->
                        DropdownMenuItem(
                            text = { Text("${w.fullName} • ${w.occupation} (₹${w.expectedDailyWage}/d)") },
                            onClick = {
                                selectedWorkerId = w.id
                                workerDropdownExpanded = false
                            }
                        )
                    }
                }
            }
        }

        // Big Net Payable Result Card
        Surface(
            shape = RoundedCornerShape(22.dp),
            shadowElevation = 3.dp,
            modifier = Modifier.fillMaxWidth().testTag("net_payable_card")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.horizontalGradient(listOf(IndiaGreenDark, IndiaGreen)))
                    .padding(20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${s.netPayable.uppercase()} • $monthLabel",
                        style = MaterialTheme.typography.labelMedium,
                        color = IndiaGreenLight
                    )
                    Text(
                        text = BharatConstants.formatInr(netPayable),
                        style = MaterialTheme.typography.displaySmall,
                        color = Color.White,
                        fontSize = 36.sp
                    )
                    HorizontalDivider(color = Color.White.copy(alpha = 0.25f), modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = "($daysPresent×₹$dailyWage) + ($halfDays×₹${"%.1f".format(java.util.Locale.US, dailyWage / 2.0)}) + (${"%.1f".format(java.util.Locale.US, otHours)}h×₹$otRate) + ₹$bonus − ₹$advance − ₹$deductions",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.92f)
                    )
                    if (totalDeductions > grossPay && grossPay > 0) {
                        Text(
                            text = "Note: Advance + Deductions (${BharatConstants.formatInr(totalDeductions)}) exceed gross pay (${BharatConstants.formatInr(grossPay)}). Net payable is clamped to ₹0.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SaffronLight,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Validation / Error Banner
        val shownError = saveAttemptError ?: validationErrors.firstOrNull()
        if (!shownError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = AbsentRed.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, AbsentRed.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("calc_validation_error")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = AbsentRed, modifier = Modifier.size(18.dp))
                    Text(
                        text = shownError,
                        style = MaterialTheme.typography.bodySmall,
                        color = AbsentRed,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Input Fields Card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CreamSurface,
            border = BorderStroke(1.dp, CreamBorder)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Salary Inputs", style = MaterialTheme.typography.titleMedium, color = NavyHeader)

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NumField(s.dailyWage, dailyWageStr, { dailyWageStr = it; saveAttemptError = null }, Modifier.weight(1f).testTag("calc_wage_input"))
                    NumField("Days ${s.present}", daysPresentStr, { daysPresentStr = it; saveAttemptError = null }, Modifier.weight(1f).testTag("calc_days_input"))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NumField(s.halfDay, halfDaysStr, { halfDaysStr = it; saveAttemptError = null }, Modifier.weight(1f).testTag("calc_half_input"))
                    NumField("OT Rate (₹/hr)", otRateStr, { otRateStr = it; saveAttemptError = null }, Modifier.weight(1f).testTag("calc_ot_rate_input"))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = otHoursStr,
                        onValueChange = { raw ->
                            val filtered = buildString {
                                var dotSeen = false
                                for (c in raw) {
                                    if (c.isDigit()) append(c)
                                    else if (c == '.' && !dotSeen) {
                                        dotSeen = true
                                        append(c)
                                    }
                                }
                            }.take(6)
                            otHoursStr = filtered
                            saveAttemptError = null
                        },
                        label = { Text(s.overtimeHours, maxLines = 1, fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        singleLine = true,
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.weight(1f).testTag("calc_ot_hours_input")
                    )
                    NumField(s.bonus, bonusStr, { bonusStr = it; saveAttemptError = null }, Modifier.weight(1f).testTag("calc_bonus_input"))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NumField(s.advance, advanceStr, { advanceStr = it; saveAttemptError = null }, Modifier.weight(1f).testTag("calc_advance_input"))
                    NumField(s.deductions, deductionsStr, { deductionsStr = it; saveAttemptError = null }, Modifier.weight(1f).testTag("calc_deductions_input"))
                }

                HorizontalDivider(color = CreamBorder)
                BreakdownRow("Base Pay ($daysPresent days)", BharatConstants.formatInr(basePay), TextPrimary)
                BreakdownRow("Half-Day Pay ($halfDays days)", BharatConstants.formatInr(halfPay), TextPrimary)
                BreakdownRow("Overtime Pay (${"%.1f".format(java.util.Locale.US, otHours)} hrs)", BharatConstants.formatInr(otPay), TextPrimary)
                if (bonus > 0) BreakdownRow("Bonus", "+ ${BharatConstants.formatInr(bonus)}", IndiaGreenDark)
                if (advance > 0) BreakdownRow("Advance Taken", "− ${BharatConstants.formatInr(advance)}", AbsentRed)
                if (deductions > 0) BreakdownRow("Other Deductions", "− ${BharatConstants.formatInr(deductions)}", AbsentRed)
            }
        }

        // Save to Salary Records (Contractor)
        val workerToSave = selectedWorker
        if (role == UserRole.CONTRACTOR && workerToSave != null) {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    if (validationErrors.isNotEmpty()) {
                        saveAttemptError = validationErrors.first()
                        return@Button
                    }
                    if (daysPresent == 0 && halfDays == 0 && otHours <= 0.0 && bonus == 0) {
                        saveAttemptError = "Add at least 1 present day, half-day, overtime, or bonus before saving."
                        return@Button
                    }
                    saveAttemptError = null
                    onSaveSalaryRecord(
                        workerToSave,
                        dailyWage, daysPresent, halfDays, otHours, otRate, bonus, advance, deductions
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = SaffronPrimary, contentColor = NavyDark),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(54.dp).testTag("save_salary_record_button")
            ) {
                Icon(Icons.Default.Save, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("${s.save} Salary Record", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }

            val existingSalaryForWorker = remember(selectedWorker?.id, selectedMonth, salaryRecords) {
                salaryRecords.firstOrNull {
                    it.labourId == workerToSave.id && it.yearMonth == selectedMonth
                }
            }
            val isAlreadyPaid = existingSalaryForWorker?.status.equals(SalaryStatus.PAID.name, ignoreCase = true)
            val isWorkerLinked = workerToSave.userId.isNotBlank()

            if (isAlreadyPaid && existingSalaryForWorker != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = IndiaGreenLight,
                    border = BorderStroke(1.dp, IndiaGreen.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("salary_already_paid_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.Verified,
                            contentDescription = "Already paid",
                            tint = IndiaGreenDark,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Salary Already Paid",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = IndiaGreenDark
                            )
                            Text(
                                text = buildString {
                                    append(BharatConstants.formatInr(existingSalaryForWorker.netPayable))
                                    if (existingSalaryForWorker.paidDate.isNotBlank()) append(" • Paid on ${existingSalaryForWorker.paidDate}")
                                    if (existingSalaryForWorker.upiRef.isNotBlank()) append(" • Ref: ${existingSalaryForWorker.upiRef}")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary
                            )
                        }
                    }
                }
            }

            val workerUpiId = remember(workerToSave.id, workerPaymentDetailsMap) {
                workerPaymentDetailsMap[workerToSave.id]?.upiId?.trim().orEmpty()
            }

            if (!isAlreadyPaid && (onRecordUpiPayment != null || onPayViaRazorpay != null)) {
                HorizontalDivider(color = CreamBorder, modifier = Modifier.padding(top = 4.dp))
                Text(
                    text = "Pay Worker",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = NavyHeader
                )
            }

            if (!isAlreadyPaid && onRecordUpiPayment != null) {
                if (workerUpiId.isNotBlank()) {
                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            if (validationErrors.isNotEmpty()) {
                                saveAttemptError = validationErrors.first()
                                return@Button
                            }
                            if (netPayable !in 1..100_000) {
                                saveAttemptError = "Enter a valid payable amount between ₹1 and ₹1,00,000 before paying."
                                return@Button
                            }
                            saveAttemptError = null
                            showPhonePeUpiSheet = true
                        },
                        enabled = netPayable > 0,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NavyHeader,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("pay_via_phonepe_upi_button")
                    ) {
                        Icon(Icons.Default.AccountBalanceWallet, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (netPayable > 0) "Pay via PhonePe / UPI • ${BharatConstants.formatInr(netPayable)}" else "Pay via PhonePe / UPI",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                    Text(
                        text = "Direct to ${workerUpiId} • ₹0 fee • Works right now",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = CreamSurface,
                        border = BorderStroke(1.dp, CreamBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("missing_worker_upi_hint")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = NavyHeader, modifier = Modifier.size(18.dp))
                            Text(
                                text = "Add ${workerToSave.fullName}'s UPI ID on their profile to pay directly via PhonePe / UPI with ₹0 fee.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }

            if (lastUpiResult != null) {
                val res = lastUpiResult!!
                val (bg, accent, title) = when (res.status) {
                    UpiPaymentStatus.SUCCESS -> Triple(IndiaGreenLight, IndiaGreenDark, "UPI Payment Submitted")
                    UpiPaymentStatus.PENDING -> Triple(HalfDayAmberLight, HalfDayAmber, "UPI Status Pending")
                    UpiPaymentStatus.FAILURE -> Triple(AbsentRedLight, AbsentRed, "UPI Payment Failed")
                    UpiPaymentStatus.CANCELLED -> Triple(CreamSurface, TextSecondary, "Payment Cancelled")
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = bg,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("upi_payment_result_card")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = accent)
                                Text(res.userMessage, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                                if (res.txnRef.isNotBlank()) {
                                    Text("Ref: ${res.txnRef}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                }
                            }
                            IconButton(
                                onClick = { lastUpiResult = null },
                                modifier = Modifier.testTag("dismiss_upi_result_button")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss UPI status", tint = accent)
                            }
                        }
                        if (onRecordUpiPayment != null && (res.status == UpiPaymentStatus.SUCCESS || res.status == UpiPaymentStatus.PENDING)) {
                            Button(
                                onClick = {
                                    upiRefError = null
                                    showSaveUpiRefDialog = true
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("open_save_upi_ref_button")
                            ) {
                                Icon(Icons.Default.ReceiptLong, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save UTR Receipt", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            if (onPayViaRazorpay != null && !isAlreadyPaid) {
                if (!isWorkerLinked) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = HalfDayAmberLight,
                        border = BorderStroke(1.dp, HalfDayAmber.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unlinked_worker_payment_hint")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Info, contentDescription = null, tint = HalfDayAmber, modifier = Modifier.size(18.dp))
                            Text(
                                text = "Online payment needs ${workerToSave.fullName} to sign in to LAC first. You can still save the record or share the slip.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        focusManager.clearFocus()
                        if (validationErrors.isNotEmpty()) {
                            saveAttemptError = validationErrors.first()
                            return@Button
                        }
                        if (netPayable !in 1..100_000) {
                            saveAttemptError = "Enter a valid payable amount between ₹1 and ₹1,00,000 before paying."
                            return@Button
                        }
                        if (!isWorkerLinked) {
                            saveAttemptError = "This worker hasn't linked an LAC account yet. Save the record or pay directly."
                            return@Button
                        }
                        saveAttemptError = null
                        showConfirmPaymentSheet = true
                    },
                    enabled = !isStartingWagePayment && netPayable > 0 && isWorkerLinked,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = IndiaGreen,
                        contentColor = Color.White,
                        disabledContainerColor = IndiaGreen.copy(alpha = 0.42f),
                        disabledContentColor = Color.White.copy(alpha = 0.9f)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("pay_via_razorpay_button")
                ) {
                    if (isStartingWagePayment) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = wagePaymentStep ?: "Opening Razorpay…",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    } else {
                        Icon(Icons.Default.Payments, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (netPayable > 0) "Pay via Razorpay • ${BharatConstants.formatInr(netPayable)}" else "Pay via Razorpay",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                }
            }

            if (activeWagePayment != null || !wagePaymentMessage.isNullOrBlank()) {
                WagePaymentStatusCard(
                    payment = activeWagePayment,
                    message = wagePaymentMessage,
                    isRefreshing = isRefreshingWagePayment,
                    onRefresh = onRefreshWagePaymentStatus,
                    onRetry = if (!isAlreadyPaid && isWorkerLinked && netPayable in 1..100_000 && onPayViaRazorpay != null) {
                        { showConfirmPaymentSheet = true }
                    } else null,
                    onDismiss = onDismissWagePaymentStatus
                )
            }

            if (showConfirmPaymentSheet && onPayViaRazorpay != null) {
                ConfirmWagePaymentSheet(
                    workerName = workerToSave.fullName,
                    occupation = workerToSave.occupation,
                    monthLabel = monthLabel,
                    dailyWage = dailyWage,
                    daysPresent = daysPresent,
                    halfDays = halfDays,
                    otHours = otHours,
                    otRate = otRate,
                    bonus = bonus,
                    advance = advance,
                    deductions = deductions,
                    netPayable = netPayable,
                    onDismiss = { showConfirmPaymentSheet = false },
                    onConfirm = {
                        showConfirmPaymentSheet = false
                        onPayViaRazorpay(
                            workerToSave,
                            dailyWage, daysPresent, halfDays, otHours, otRate, bonus, advance, deductions
                        )
                    }
                )
            }

            if (showPhonePeUpiSheet && workerUpiId.isNotBlank()) {
                PhonePeUpiPickerSheet(
                    workerName = workerToSave.fullName,
                    upiId = workerUpiId,
                    monthLabel = monthLabel,
                    amountInr = netPayable,
                    installedApps = installedUpiApps,
                    onCopyUpiId = {
                        IntentAndPdfUtils.copyToClipboard(context, "UPI ID", workerUpiId)
                    },
                    onSelectApp = { pkg ->
                        showPhonePeUpiSheet = false
                        val upiUri = UpiPaymentHelper.buildWageUpiUri(
                            upiId = workerUpiId,
                            payeeName = workerToSave.fullName,
                            amountInr = netPayable,
                            note = "LAC Salary $monthLabel"
                        )
                        val intent = UpiPaymentHelper.buildAppTargetedUpiIntent(upiUri, pkg)
                        try {
                            upiLauncher.launch(intent)
                        } catch (_: Exception) {
                            IntentAndPdfUtils.copyToClipboard(context, "UPI ID", workerUpiId)
                            lastUpiResult = UpiPaymentResult(
                                status = UpiPaymentStatus.PENDING,
                                userMessage = "Could not open UPI app directly. UPI ID copied: $workerUpiId — pay in PhonePe/GPay and save the UTR below."
                            )
                        }
                    },
                    onAlreadyPaidEnterUtr = {
                        showPhonePeUpiSheet = false
                        upiRefError = null
                        showSaveUpiRefDialog = true
                    },
                    onDismiss = { showPhonePeUpiSheet = false }
                )
            }

            if (showSaveUpiRefDialog && onRecordUpiPayment != null) {
                AlertDialog(
                    onDismissRequest = { showSaveUpiRefDialog = false },
                    title = { Text("Save UPI / PhonePe Receipt", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "Enter the 12-digit UTR or PhonePe transaction ID for ${workerToSave.fullName} (${BharatConstants.formatInr(netPayable)}).",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            OutlinedTextField(
                                value = upiRefInput,
                                onValueChange = {
                                    upiRefInput = it.take(35)
                                    upiRefError = null
                                },
                                label = { Text("UTR / Transaction ID") },
                                singleLine = true,
                                isError = upiRefError != null,
                                supportingText = upiRefError?.let { msg -> { Text(msg, color = AbsentRed) } },
                                colors = mitrTextFieldColors(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("upi_ref_input")
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val normalized = BharatConstants.normalizeUpiTransactionId(upiRefInput)
                                if (normalized.isBlank()) {
                                    upiRefError = "Enter a valid 10–35 character UTR / transaction ID."
                                    return@Button
                                }
                                showSaveUpiRefDialog = false
                                lastUpiResult = null
                                onRecordUpiPayment(
                                    workerToSave,
                                    dailyWage, daysPresent, halfDays, otHours, otRate, bonus, advance, deductions,
                                    normalized
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                            modifier = Modifier.testTag("confirm_save_upi_ref_button")
                        ) {
                            Text("Save Receipt", fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showSaveUpiRefDialog = false }) {
                            Text("Cancel")
                        }
                    },
                    modifier = Modifier.testTag("save_upi_ref_dialog")
                )
            }
        }

        // Share Slip buttons (WhatsApp Text & PDF Download)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    val slipText = IntentAndPdfUtils.buildSalarySlipText(
                        workerName = workerNameInput,
                        siteName = siteName,
                        monthLabel = monthLabel,
                        dailyWage = dailyWage,
                        daysPresent = daysPresent,
                        halfDays = halfDays,
                        otHours = otHours,
                        otRate = otRate,
                        bonus = bonus,
                        advance = advance,
                        deductions = deductions,
                        netPayable = netPayable
                    )
                    IntentAndPdfUtils.shareSalarySlipWhatsApp(context, slipText)
                },
                colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).height(52.dp).testTag("share_whatsapp_slip_button")
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(s.shareWhatsapp, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }

            Button(
                onClick = {
                    scope.launch {
                        IntentAndPdfUtils.generateAndShareSalaryPdf(
                            context = context,
                            workerName = workerNameInput,
                            siteName = siteName,
                            monthLabel = monthLabel,
                            dailyWage = dailyWage,
                            daysPresent = daysPresent,
                            halfDays = halfDays,
                            otHours = otHours,
                            otRate = otRate,
                            bonus = bonus,
                            advance = advance,
                            deductions = deductions,
                            netPayable = netPayable
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = NavyHeader, contentColor = Color.White),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).height(52.dp).testTag("download_pdf_slip_button")
            ) {
                Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(s.downloadPdf, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }

        UpiDisclaimerBanner()
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun NumField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { c -> c.isDigit() }.take(7)) },
        label = { Text(label, maxLines = 1, fontSize = 12.sp) },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        singleLine = true,
        colors = mitrTextFieldColors(),
        modifier = modifier
    )
}

@Composable
private fun BreakdownRow(label: String, amount: String, color: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Text(amount, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = color)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfirmWagePaymentSheet(
    workerName: String,
    occupation: String,
    monthLabel: String,
    dailyWage: Int,
    daysPresent: Int,
    halfDays: Int,
    otHours: Double,
    otRate: Int,
    bonus: Int,
    advance: Int,
    deductions: Int,
    netPayable: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val basePay = daysPresent * dailyWage
    val halfPay = Math.round(halfDays * (dailyWage / 2.0)).toInt()
    val otPay = Math.round(otHours * otRate).toInt()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CreamSurface,
        modifier = Modifier.testTag("confirm_wage_payment_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = IndiaGreenLight
                ) {
                    Icon(
                        Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = IndiaGreenDark,
                        modifier = Modifier.padding(10.dp).size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Confirm Wage Payment",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = NavyHeader
                    )
                    Text(
                        text = "$workerName${if (occupation.isNotBlank()) " • $occupation" else ""} ($monthLabel)",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CreamBackground,
                border = BorderStroke(1.dp, CreamBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BreakdownRow("Base Pay ($daysPresent days × ₹$dailyWage)", BharatConstants.formatInr(basePay), TextPrimary)
                    if (halfDays > 0) BreakdownRow("Half-Day Pay ($halfDays days)", BharatConstants.formatInr(halfPay), TextPrimary)
                    if (otHours > 0.0) BreakdownRow("Overtime (${"%.1f".format(java.util.Locale.US, otHours)}h × ₹$otRate)", BharatConstants.formatInr(otPay), TextPrimary)
                    if (bonus > 0) BreakdownRow("Bonus", "+ ${BharatConstants.formatInr(bonus)}", IndiaGreenDark)
                    if (advance > 0) BreakdownRow("Advance", "− ${BharatConstants.formatInr(advance)}", AbsentRed)
                    if (deductions > 0) BreakdownRow("Deductions", "− ${BharatConstants.formatInr(deductions)}", AbsentRed)
                    HorizontalDivider(color = CreamBorder, modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Total Payable",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = NavyHeader
                        )
                        Text(
                            text = BharatConstants.formatInr(netPayable),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = IndiaGreenDark
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = IndiaGreenDark, modifier = Modifier.size(16.dp))
                Text(
                    text = "Pay via UPI (GPay, PhonePe, Paytm), Card, NetBanking or Wallet. Secured by Razorpay with instant receipt.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("cancel_confirm_payment_button")
                ) {
                    Text("Cancel", fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onConfirm,
                    colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(52.dp)
                        .testTag("confirm_proceed_payment_button")
                ) {
                    Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Proceed • ${BharatConstants.formatInr(netPayable)}",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun WagePaymentStatusCard(
    payment: WagePaymentRecord?,
    message: String?,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onDismiss: (() -> Unit)?
) {
    val status = payment?.status?.uppercase(java.util.Locale.US).orEmpty()
    val (bgColor, accentColor, titleText, icon) = when (status) {
        "PAID" -> Quad(IndiaGreenLight, IndiaGreenDark, "Payment Confirmed", Icons.Default.CheckCircle)
        "FAILED" -> Quad(AbsentRedLight, AbsentRed, "Payment Failed", Icons.Default.ErrorOutline)
        "REFUNDED" -> Quad(CreamSurface, NavyHeader, "Payment Refunded", Icons.Default.Info)
        "PENDING" -> Quad(HalfDayAmberLight, HalfDayAmber, "Payment Pending", Icons.Default.Schedule)
        else -> Quad(HalfDayAmberLight, HalfDayAmber, "Payment Update", Icons.Default.Info)
    }
    val canDismiss = onDismiss != null && status != "PENDING"

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wage_payment_status_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (status == "PENDING" || isRefreshing) {
                    CircularProgressIndicator(
                        color = accentColor,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp)
                    )
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = titleText,
                        tint = accentColor,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(22.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = accentColor
                        )
                        if (status.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = accentColor.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    if (payment != null && payment.amountInr > 0.0) {
                        Text(
                            text = "Amount: ${BharatConstants.formatInr(payment.amountInr.toInt())}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                    }

                    val detailText = when {
                        status == "FAILED" && !payment?.failureReason.isNullOrBlank() -> payment?.failureReason
                        !message.isNullOrBlank() -> message
                        status == "PENDING" -> "Confirming your payment with Razorpay…"
                        status == "PAID" -> "Receipt verified. Salary record updated to PAID."
                        status == "REFUNDED" -> "This payment was refunded by Razorpay."
                        else -> null
                    }
                    if (!detailText.isNullOrBlank()) {
                        Text(
                            text = detailText,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                    }

                    if (!payment?.orderId.isNullOrBlank()) {
                        Text(
                            text = "Order: ${payment?.orderId}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                    if (!payment?.razorpayPaymentId.isNullOrBlank()) {
                        Text(
                            text = "Payment ID: ${payment?.razorpayPaymentId}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }

                if (canDismiss) {
                    IconButton(
                        onClick = { onDismiss?.invoke() },
                        modifier = Modifier.testTag("dismiss_payment_status_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss payment status",
                            tint = accentColor
                        )
                    }
                }
            }

            if (status == "PENDING" && onRefresh != null && !payment?.orderId.isNullOrBlank()) {
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("refresh_payment_status_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isRefreshing) "Checking status…" else "Check Status",
                        color = accentColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else if (status == "FAILED" && onRetry != null) {
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("retry_payment_button")
                ) {
                    Icon(Icons.Default.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Retry Payment", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhonePeUpiPickerSheet(
    workerName: String,
    upiId: String,
    monthLabel: String,
    amountInr: Int,
    installedApps: List<InstalledUpiApp>,
    onCopyUpiId: () -> Unit,
    onSelectApp: (String?) -> Unit,
    onAlreadyPaidEnterUtr: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CreamSurface,
        modifier = Modifier.testTag("phonepe_upi_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = RoundedCornerShape(12.dp), color = NavyHeader.copy(alpha = 0.12f)) {
                    Icon(
                        Icons.Default.AccountBalanceWallet,
                        contentDescription = null,
                        tint = NavyHeader,
                        modifier = Modifier.padding(10.dp).size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Pay via PhonePe / UPI",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = NavyHeader
                    )
                    Text(
                        text = "$workerName • $monthLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Text(
                    text = BharatConstants.formatInr(amountInr),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = IndiaGreenDark
                )
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CreamBackground,
                border = BorderStroke(1.dp, CreamBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.QrCode, contentDescription = null, tint = IndiaGreenDark, modifier = Modifier.size(18.dp))
                    Text(
                        text = upiId,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onCopyUpiId,
                        modifier = Modifier.testTag("copy_worker_upi_button")
                    ) {
                        Text("Copy", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (installedApps.isEmpty()) {
                Text(
                    text = "No UPI app detected on this device. Copy the UPI ID above, pay in PhonePe / GPay / Paytm, then save the UTR below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Button(
                    onClick = { onSelectApp(null) },
                    colors = ButtonDefaults.buttonColors(containerColor = NavyHeader, contentColor = Color.White),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Text("Open Any UPI App", fontWeight = FontWeight.Bold)
                }
            } else {
                Text(
                    text = "Choose UPI App (₹0 fee, instant)",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
                installedApps.forEach { app ->
                    val isPhonePe = app.packageName == UpiPaymentHelper.PHONEPE_PACKAGE
                    Button(
                        onClick = { onSelectApp(app.packageName) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isPhonePe) NavyHeader else CreamBackground,
                            contentColor = if (isPhonePe) Color.White else NavyHeader
                        ),
                        border = if (isPhonePe) null else BorderStroke(1.dp, CreamBorder),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("upi_app_${app.packageName}")
                    ) {
                        Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isPhonePe) "Pay with ${app.appName} (Recommended)" else "Pay with ${app.appName}",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = onAlreadyPaidEnterUtr,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("enter_utr_manually_button")
            ) {
                Icon(Icons.Default.ReceiptLong, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Already Paid? Save UTR Receipt", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
