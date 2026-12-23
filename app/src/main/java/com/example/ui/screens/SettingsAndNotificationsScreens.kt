package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Reply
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
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.*
import com.example.util.AppThemeMode
import com.example.util.BackupRestoreManager
import com.example.util.InAppReviewManager
import com.example.util.IntentAndPdfUtils
import com.example.util.LacBackupPayload
import com.example.util.LuckyUiSettings

/**
 * Settings Screen:
 * - Appearance & Reduce Motion (Light / Dark)
 * - Language
 * - Easy Data Backup & Restore (zero-permission JSON export/import)
 * - Rate LAC (Google Play Store)
 * - Privacy Policy, Rules, Sign Out, Delete Account
 * (Lucky's voice is fixed at 0.95x speaking speed.)
 */
@Composable
fun SettingsScreen(
    selectedLanguage: AppLanguage,
    voiceSettings: LuckyUiSettings = LuckyUiSettings(),
    isBusy: Boolean = false,
    currentVersionLabel: String = "v${com.example.BuildConfig.VERSION_NAME}",
    updateAvailable: Boolean = false,
    isCheckingUpdate: Boolean = false,
    onLanguageChange: (AppLanguage) -> Unit,
    onThemeModeChange: (AppThemeMode) -> Unit = {},
    onReduceMotionChange: (Boolean) -> Unit = {},
    onBuildBackupJson: () -> String = { "" },
    onRestoreBackupPayload: (LacBackupPayload) -> Unit = {},
    onBackupStatusMessage: (String, Boolean) -> Unit = { _, _ -> },
    onCheckForUpdates: () -> Unit = {},
    onRateLucky: () -> Unit = {},
    onSignOut: () -> Unit,
    onDeleteAccount: () -> Unit
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showRulesDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var pendingRestorePayload by remember { mutableStateOf<LacBackupPayload?>(null) }
    var lastBackupLabel by remember { mutableStateOf(BackupRestoreManager.getLastBackupLabel(context)) }

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val json = onBuildBackupJson()
        if (json.isBlank()) {
            onBackupStatusMessage("Nothing to back up yet.", true)
            return@rememberLauncherForActivityResult
        }
        BackupRestoreManager.writeBackupToUri(context, uri, json)
            .onSuccess {
                lastBackupLabel = BackupRestoreManager.getLastBackupLabel(context)
                onBackupStatusMessage("Backup saved successfully!", false)
            }
            .onFailure { err ->
                onBackupStatusMessage(err.localizedMessage ?: "Could not save backup file.", true)
            }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        BackupRestoreManager.readBackupFromUri(context, uri)
            .onSuccess { payload ->
                pendingRestorePayload = payload
            }
            .onFailure { err ->
                onBackupStatusMessage(err.localizedMessage ?: "Invalid backup file.", true)
            }
    }

    val themeColors = MitrTheme.colors
    val spacing = MitrTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(themeColors.canvas)
            .verticalScroll(rememberScrollState())
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.md)
    ) {
        // 1. Appearance (Light by default, instant two-option Light / Dark selector)
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = themeColors.surface,
            border = BorderStroke(1.dp, themeColors.border),
            modifier = Modifier.fillMaxWidth().testTag("settings_appearance_card")
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (voiceSettings.themeMode.isDark) Icons.Default.DarkMode else Icons.Default.LightMode,
                            contentDescription = null,
                            tint = themeColors.brandPrimary
                        )
                        Column {
                            Text(
                                text = s.appearance,
                                style = MaterialTheme.typography.titleMedium,
                                color = themeColors.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (voiceSettings.themeMode == AppThemeMode.DARK) s.darkMode else s.lightMode,
                                style = MaterialTheme.typography.bodySmall,
                                color = themeColors.textSecondary,
                                modifier = Modifier.testTag("settings_current_theme_label")
                            )
                        }
                    }
                    StatusPill(
                        text = if (voiceSettings.themeMode == AppThemeMode.DARK) s.darkMode else s.lightMode,
                        color = themeColors.onAccentContainer,
                        bgColor = themeColors.accentContainer
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppThemeMode.entries.forEach { mode ->
                        val selected = voiceSettings.themeMode == mode
                        val icon = if (mode == AppThemeMode.DARK) Icons.Default.DarkMode else Icons.Default.LightMode
                        val modeLabel = if (mode == AppThemeMode.DARK) s.darkMode else s.lightMode
                        Surface(
                            onClick = { onThemeModeChange(mode) },
                            shape = RoundedCornerShape(spacing.buttonRadius),
                            color = if (selected) themeColors.accentContainer else themeColors.surfaceVariant,
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) themeColors.brandAccent else themeColors.border
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp)
                                .testTag("theme_mode_${mode.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = modeLabel,
                                    tint = if (selected) themeColors.onAccentContainer else themeColors.textSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = modeLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) themeColors.onAccentContainer else themeColors.textPrimary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
                                )
                                if (selected) {
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = themeColors.accentText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = themeColors.divider)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Reduce Motion",
                            style = MaterialTheme.typography.titleSmall,
                            color = themeColors.textPrimary
                        )
                        Text(
                            text = "Calmer static glow for Lucky's orb (also respects system setting)",
                            style = MaterialTheme.typography.bodySmall,
                            color = themeColors.textSecondary
                        )
                    }
                    Switch(
                        checked = voiceSettings.reduceMotionOverride,
                        onCheckedChange = onReduceMotionChange,
                        modifier = Modifier.testTag("settings_reduce_motion_switch")
                    )
                }
            }
        }

        // 3. Language
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth().testTag("settings_language_card")
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(s.language, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                }
                LanguageChipRow(selected = selectedLanguage, onSelect = onLanguageChange)
            }
        }

        // 3B. Easy Data Backup & Restore (SAF JSON export/import — no storage permission needed)
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = themeColors.surface,
            border = BorderStroke(1.dp, themeColors.border),
            modifier = Modifier.fillMaxWidth().testTag("settings_backup_restore_card")
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.CloudSync, contentDescription = null, tint = themeColors.brandPrimary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Backup & Restore Data",
                            style = MaterialTheme.typography.titleMedium,
                            color = themeColors.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = lastBackupLabel?.let { "Last backup: $it" }
                                ?: "Save a copy of your attendance & salary records to your phone or Drive.",
                            style = MaterialTheme.typography.bodySmall,
                            color = themeColors.textSecondary
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            createBackupLauncher.launch(BackupRestoreManager.suggestedFileName())
                        },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = themeColors.brandPrimary,
                            contentColor = themeColors.onBrandPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(52.dp).testTag("settings_backup_button")
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Backup Data", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            openBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        enabled = !isBusy,
                        border = BorderStroke(1.5.dp, themeColors.brandPrimary),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(52.dp).testTag("settings_restore_button")
                    ) {
                        Icon(Icons.Default.DownloadForOffline, contentDescription = null, tint = themeColors.brandPrimary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Restore", color = themeColors.brandPrimary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 4. App Updates
        Surface(
            onClick = onCheckForUpdates,
            shape = RoundedCornerShape(22.dp),
            color = themeColors.surface,
            border = BorderStroke(
                1.dp,
                if (updateAvailable) themeColors.brandAccent else themeColors.border
            ),
            modifier = Modifier.fillMaxWidth().testTag("settings_check_updates_button")
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = if (updateAvailable) themeColors.accentText else themeColors.success
                    )
                    Column {
                        Text(
                            text = if (updateAvailable) "Update Available" else "App Updates ($currentVersionLabel)",
                            style = MaterialTheme.typography.titleMedium,
                            color = themeColors.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (updateAvailable) {
                                "Tap to install the latest LAC update via Google Play"
                            } else {
                                "Check for the latest app updates"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = themeColors.textSecondary
                        )
                    }
                }
                if (isCheckingUpdate) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "Check for updates", tint = themeColors.textSecondary)
                }
            }
        }

        // 5. Rate Lucky (opens Google Play Store page directly)
        Surface(
            onClick = {
                onRateLucky()
                InAppReviewManager.openPlayStoreListing(context)
            },
            shape = RoundedCornerShape(22.dp),
            color = themeColors.surface,
            border = BorderStroke(1.dp, themeColors.border),
            modifier = Modifier.fillMaxWidth().testTag("settings_rate_lucky_button")
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.StarRate, contentDescription = null, tint = themeColors.accentText)
                    Column {
                        Text("Rate Lucky", style = MaterialTheme.typography.titleMedium, color = themeColors.textPrimary, fontWeight = FontWeight.Bold)
                        Text("Open our page on Google Play", style = MaterialTheme.typography.bodySmall, color = themeColors.textSecondary)
                    }
                }
                Icon(Icons.Default.OpenInNew, contentDescription = null, tint = themeColors.textSecondary)
            }
        }

        // 5. Privacy Policy
        Surface(
            onClick = { showPrivacyDialog = true },
            shape = RoundedCornerShape(22.dp),
            color = themeColors.surface,
            border = BorderStroke(1.dp, themeColors.border),
            modifier = Modifier.fillMaxWidth().testTag("settings_privacy_policy_button")
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.PrivacyTip, contentDescription = null, tint = themeColors.success)
                    Column {
                        Text("Privacy Policy", style = MaterialTheme.typography.titleMedium, color = themeColors.textPrimary, fontWeight = FontWeight.Bold)
                        Text("How we protect your phone number, address & data", style = MaterialTheme.typography.bodySmall, color = themeColors.textSecondary)
                    }
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = themeColors.textSecondary)
            }
        }

        // 6. Rules
        Surface(
            onClick = { showRulesDialog = true },
            shape = RoundedCornerShape(22.dp),
            color = themeColors.surface,
            border = BorderStroke(1.dp, themeColors.border),
            modifier = Modifier.fillMaxWidth().testTag("settings_rules_button")
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.Gavel, contentDescription = null, tint = themeColors.accentText)
                    Column {
                        Text("Rules", style = MaterialTheme.typography.titleMedium, color = themeColors.textPrimary, fontWeight = FontWeight.Bold)
                        Text("Community, hiring, age 18+ & fair conduct rules", style = MaterialTheme.typography.bodySmall, color = themeColors.textSecondary)
                    }
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = themeColors.textSecondary)
            }
        }

        // 7. Sign Out
        OutlinedButton(
            onClick = onSignOut,
            enabled = !isBusy,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("sign_out_button")
        ) {
            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(s.signOut, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }

        // 8. Delete Account
        OutlinedButton(
            onClick = { showDeleteConfirm = true },
            enabled = !isBusy,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("delete_account_button")
        ) {
            Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(8.dp))
            Text("Delete Account", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }

        Spacer(Modifier.height(78.dp))
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Privacy Policy") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "• App: LAC. All your data is encrypted in transit and stored securely.\n" +
                            "• Sign in securely with Google or verified phone authentication.\n" +
                            "• Labourers' bank account numbers are NOT collected in this app.\n" +
                            "• Labourer Contact Consent: When a labourer registers and gives consent, Contractors can view their contact details to call and discuss work.\n" +
                            "• Guest Problem Statements: Only your general area is visible on open problem posts. Your phone number and full address are revealed ONLY to the specific helper you accept. Once you mark a problem Solved, it is immediately removed from all lists and permanently deleted after 7 days. You may also delete your problem anytime.\n" +
                            "• Work Offers: Full site addresses on work offers are revealed ONLY after the labourer taps Accept.\n" +
                            "• Free Access: Contractor, Labourer, and Guest accounts are completely free and unlocked with no subscriptions, trials, or paywalls. Worker wage payments use UPI and server-verified payment receipts; card numbers and UPI PINs are never stored.\n" +
                            "• You can permanently delete your account anytime from Settings → Delete Account.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showPrivacyDialog = false },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text("Close")
                }
            },
            modifier = Modifier.testTag("privacy_policy_dialog")
        )
    }

    if (showRulesDialog) {
        AlertDialog(
            onDismissRequest = { showRulesDialog = false },
            title = { Text("LAC Rules") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "1. Minimum Age (18+): Only individuals aged 18 years or older may register as Labourers. False dates of birth will result in account removal.\n\n" +
                            "2. Honest Information: Provide accurate name, work type, experience, daily wage, work timings, and address.\n\n" +
                            "3. Fair Access & Contact Privacy: Contractor, Labourer, and Guest modes are completely free and unlocked. Misuse or bulk scraping of worker phone numbers is strictly prohibited.\n\n" +
                            "4. Respectful Conduct & Safety: Treat all workers, guests, and contractors with respect. Never share OTPs, UPI PINs, or passwords with anyone.\n\n" +
                            "5. Fair Ratings & Payments: Contractors may rate a labourer 1–5 stars once per completed job. Keep attendance and wage logs accurate and transparent.\n\n" +
                            "6. Zero Spam or Fraud: Fake job offers, harassment, or fraudulent behaviour will lead to immediate suspension.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showRulesDialog = false },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text("Understood")
                }
            },
            modifier = Modifier.testTag("rules_dialog")
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Account Permanently?") },
            text = {
                Text(
                    "This will permanently delete your account and ALL your data: profile, photos, ratings, reviews, bookings/work offers, chats, attendance records, and local tokens. If you sign in or register again later, a brand-new empty account will be created. This action cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteAccount()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_account_button")
                ) {
                    Text("Yes, Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(s.cancel) }
            },
            modifier = Modifier.testTag("delete_account_dialog")
        )
    }

    pendingRestorePayload?.let { payload ->
        AlertDialog(
            onDismissRequest = { pendingRestorePayload = null },
            title = { Text("Restore LAC Backup?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Found ${payload.attendanceSheets.size} attendance sheet(s) (${payload.totalAttendanceDays} marked days) and ${payload.salaryRecords.size} salary record(s).\n\nRestoring merges records safely without creating duplicates."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val toRestore = payload
                        pendingRestorePayload = null
                        onRestoreBackupPayload(toRestore)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_restore_backup_button")
                ) {
                    Text("Restore Now", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingRestorePayload = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(s.cancel)
                }
            },
            modifier = Modifier.testTag("restore_backup_dialog")
        )
    }
}

@Composable
fun NotificationsScreen(
    currentUserId: String,
    userRole: UserRole,
    contactRequests: List<ContactRequest>,
    hireRequests: List<HireRequest>,
    solveRequests: List<SolveRequest> = emptyList(),
    attendanceEditLogs: List<AttendanceEditLog> = emptyList(),
    acceptedOfferAddresses: Map<String, OfferAddress> = emptyMap(),
    salaryRecords: List<SalaryRecord>,
    isBusy: Boolean = false,
    onRespondContact: (ContactRequest, RequestStatus) -> Unit,
    onRespondHire: (String, HireStatus) -> Unit,
    onReplyHire: (String, String) -> Unit,
    onAcceptSolveRequest: (SolveRequest) -> Unit = {},
    onDeclineSolveRequest: (SolveRequest) -> Unit = {},
    onConfirmSalary: (String) -> Unit,
    onDeleteNotification: (collection: String, docId: String) -> Unit,
    onClearAll: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }
    val s = LocalStrings.current
    val context = LocalContext.current

    var showClearAllDialog by remember { mutableStateOf(false) }
    var replyTargetOffer by remember { mutableStateOf<HireRequest?>(null) }
    var replyMessage by remember { mutableStateOf("") }

    // Exclude notifications dismissed by the current user
    val visibleContacts = remember(contactRequests, currentUserId) {
        contactRequests.filter { currentUserId !in it.dismissedByUids }
    }
    val visibleHires = remember(hireRequests, currentUserId) {
        hireRequests.filter { currentUserId !in it.dismissedByUids }
    }
    val visibleSolveRequests = remember(solveRequests, currentUserId, userRole) {
        solveRequests.filter { req ->
            if (currentUserId in req.dismissedByUids) return@filter false
            when (userRole) {
                UserRole.GUEST -> req.guestId == currentUserId
                UserRole.LABOUR -> req.labourId == currentUserId && req.statusEnum != SolveRequestStatus.PENDING
                else -> false
            }
        }.sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
    }
    val visibleAttendanceLogs = remember(attendanceEditLogs, currentUserId, userRole) {
        attendanceEditLogs.filter { log ->
            currentUserId !in log.dismissedByUids &&
                (userRole == UserRole.LABOUR && log.labourOwnerUid == currentUserId ||
                    userRole == UserRole.CONTRACTOR && log.contractorId == currentUserId)
        }
    }
    val visibleSalaries = remember(salaryRecords, currentUserId) {
        salaryRecords.filter {
            currentUserId !in it.dismissedByUids &&
                it.statusEnum == SalaryStatus.PAID &&
                it.confirmationEnum == LabourConfirmation.AWAITING
        }
    }

    val pendingContacts = visibleContacts.filter { it.statusEnum == RequestStatus.PENDING }
    val approvedContacts = visibleContacts.filter { it.statusEnum == RequestStatus.APPROVED }
    val hasAnyNotifications = visibleAttendanceLogs.isNotEmpty() ||
        visibleSolveRequests.isNotEmpty() ||
        pendingContacts.isNotEmpty() ||
        visibleHires.isNotEmpty() ||
        visibleSalaries.isNotEmpty() ||
        approvedContacts.isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
    ) {
        BharatTopHeader(
            title = s.notifications,
            subtitle = "Work offers, replies & payment updates",
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("notifications_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
            }
        )

        // Action Bar: Refresh + Clear All
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CreamSurface)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onRefresh,
                enabled = !isBusy,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f).height(48.dp).testTag("notifications_refresh_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh", modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Refresh", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = { showClearAllDialog = true },
                enabled = !isBusy && hasAnyNotifications,
                border = BorderStroke(1.dp, if (hasAnyNotifications) AbsentRed.copy(alpha = 0.6f) else CreamBorder),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f).height(48.dp).testTag("notifications_clear_all_button")
            ) {
                Icon(
                    Icons.Default.DeleteSweep,
                    contentDescription = "Clear all",
                    tint = if (hasAnyNotifications) AbsentRed else TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "Clear All",
                    color = if (hasAnyNotifications) AbsentRed else TextSecondary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        HorizontalDivider(color = CreamBorder)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!hasAnyNotifications) {
                item {
                    EmptyStateCard(
                        Icons.Default.NotificationsNone,
                        "All caught up!",
                        "No notifications right now. Tap Refresh anytime to check for updates."
                    )
                }
            }

            // Attendance Edit Notifications (Every Contractor attendance edit notifies the Labourer)
            if (visibleAttendanceLogs.isNotEmpty()) {
                item {
                    Text(
                        text = "Attendance Updates (${visibleAttendanceLogs.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = NavyHeader,
                        fontWeight = FontWeight.Bold
                    )
                }
                items(visibleAttendanceLogs, key = { "natt_${it.id}" }) { log ->
                    val oldLabel = AttendanceStatus.safeValueOf(log.oldStatus)?.displayLabel
                        ?: if (log.oldStatus == "UNMARKED") "Unmarked" else log.oldStatus
                    val newLabel = AttendanceStatus.safeValueOf(log.newStatus)?.displayLabel ?: log.newStatus
                    val editedDate = BharatConstants.formatTimestampDate(log.editedAt).ifBlank { "Just now" }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = CreamSurface,
                        border = BorderStroke(1.dp, HolidayBlue.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth().testTag("notif_att_log_${log.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.EventNote, contentDescription = null, tint = HolidayBlue)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "${log.yearMonth}-${log.dayKey}: $oldLabel → $newLabel",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = NavyHeader,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Updated by ${log.editorName.ifBlank { log.contractorName }} • $editedDate",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                if (log.newOvertime > 0.0 || log.oldOvertime != log.newOvertime) {
                                    Text(
                                        text = "Overtime: ${"%.1f".format(log.oldOvertime)}h → ${"%.1f".format(log.newOvertime)}h",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SaffronDark
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onDeleteNotification("attendance_logs", log.id) },
                                modifier = Modifier.size(48.dp).testTag("delete_att_log_notif_${log.id}")
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete notification", tint = AbsentRed)
                            }
                        }
                    }
                }
            }

            // Problem Solve Requests (Guest receives requests; Labour receives Accepted/Declined updates)
            if (visibleSolveRequests.isNotEmpty()) {
                item {
                    Text(
                        text = if (userRole == UserRole.GUEST) {
                            "Problem Solve Requests (${visibleSolveRequests.size})"
                        } else {
                            "Problem Request Updates (${visibleSolveRequests.size})"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold
                    )
                }
                items(visibleSolveRequests, key = { "nsolve_${it.id}" }) { req ->
                    val (pillText, pillColor, pillBg) = when (req.statusEnum) {
                        SolveRequestStatus.PENDING -> Triple("Pending", SaffronDark, SaffronLight)
                        SolveRequestStatus.ACCEPTED -> Triple("Accepted", IndiaGreenDark, IndiaGreenLight)
                        SolveRequestStatus.DECLINED -> Triple("Declined", AbsentRed, AbsentRedLight)
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, if (req.statusEnum == SolveRequestStatus.PENDING) MitrOrangeDeep else MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth().testTag("notif_solve_card_${req.id}")
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = req.postTitle.ifBlank { "Problem Post" },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (userRole == UserRole.GUEST) {
                                            "${req.labourName} (${req.labourOccupation.ifBlank { "Labourer" }}) requested to solve"
                                        } else {
                                            "Guest ${req.guestName} ${req.statusEnum.label.lowercase()} your request"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    StatusPill(pillText, pillColor, pillBg)
                                    IconButton(
                                        onClick = { onDeleteNotification("solve_requests", req.id) },
                                        modifier = Modifier.testTag("delete_solve_notif_${req.id}")
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete notification", tint = AbsentRed, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                            if (req.message.isNotBlank()) {
                                Text("Message: ${req.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                            }
                            val estParts = buildList {
                                if (req.estimatedPrice.isNotBlank()) add("Estimate: ${req.estimatedPrice}")
                                if (req.estimatedTime.isNotBlank()) add("Time: ${req.estimatedTime}")
                            }
                            if (estParts.isNotEmpty()) {
                                Text(estParts.joinToString(" • "), style = MaterialTheme.typography.labelMedium, color = MitrOrangeDeep, fontWeight = FontWeight.SemiBold)
                            }

                            if (userRole == UserRole.GUEST && req.statusEnum == SolveRequestStatus.PENDING) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { onAcceptSolveRequest(req) },
                                        colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).height(48.dp).testTag("notif_accept_solve_${req.id}")
                                    ) {
                                        Text("Accept", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = { onDeclineSolveRequest(req) },
                                        border = BorderStroke(1.dp, AbsentRed),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).height(48.dp).testTag("notif_decline_solve_${req.id}")
                                    ) {
                                        Text("Decline", color = AbsentRed, fontWeight = FontWeight.Bold)
                                    }
                                }
                            } else if (req.statusEnum == SolveRequestStatus.ACCEPTED) {
                                val contactPhone = if (userRole == UserRole.GUEST) req.labourPhone else req.guestPhone
                                val contactName = if (userRole == UserRole.GUEST) req.labourName else req.guestName
                                if (contactPhone.isNotBlank()) {
                                    Button(
                                        onClick = { IntentAndPdfUtils.openDialer(context, contactPhone) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("notif_call_solve_${req.id}")
                                    ) {
                                        Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Call $contactName ($contactPhone)", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Work Offers (Accept / Reject for Labourer)
            if (visibleHires.isNotEmpty()) {
                item {
                    Text(
                        "${s.incomingHireRequests} (${visibleHires.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = NavyHeader
                    )
                }
                items(visibleHires, key = { "nh_${it.id}" }) { hr ->
                    NotificationOfferCard(
                        hr = hr,
                        userRole = userRole,
                        revealedAddress = acceptedOfferAddresses[hr.id],
                        onAccept = { onRespondHire(hr.id, HireStatus.ACCEPTED) },
                        onReject = { onRespondHire(hr.id, HireStatus.REJECTED) },
                        onReplyClick = {
                            replyTargetOffer = hr
                            replyMessage = ""
                        },
                        onCallSender = { phone -> IntentAndPdfUtils.openDialer(context, phone) },
                        onDelete = { onDeleteNotification("hire_requests", hr.id) }
                    )
                }
            }

            if (pendingContacts.isNotEmpty()) {
                item { Text("Pending Contact Requests", style = MaterialTheme.typography.titleMedium, color = NavyHeader) }
                items(pendingContacts, key = { "nc_${it.id}" }) { req ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        ContactRequestInboxCard(req = req, onAction = { st -> onRespondContact(req, st) })
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            TextButton(
                                onClick = { onDeleteNotification("contact_requests", req.id) },
                                modifier = Modifier.testTag("delete_contact_notif_${req.id}")
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = AbsentRed, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Delete", color = AbsentRed, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            if (visibleSalaries.isNotEmpty()) {
                item { Text("Paid Salaries Awaiting Confirmation", style = MaterialTheme.typography.titleMedium, color = NavyHeader) }
                items(visibleSalaries, key = { "ns_${it.id}" }) { sal ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = IndiaGreenSoft,
                        border = BorderStroke(1.dp, IndiaGreen.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("${sal.labourName} • ${BharatConstants.formatInr(sal.netPayable)}", style = MaterialTheme.typography.titleSmall, color = NavyHeader)
                                    Text("${BharatConstants.formatMonthLabel(sal.yearMonth)} • Ref: ${sal.upiRef}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                }
                                IconButton(
                                    onClick = { onDeleteNotification("salary_records", sal.id) },
                                    modifier = Modifier.testTag("delete_salary_notif_${sal.id}")
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete notification", tint = AbsentRed)
                                }
                            }
                            if (userRole == UserRole.LABOUR) {
                                Button(
                                    onClick = { onConfirmSalary(sal.id) },
                                    colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                    modifier = Modifier.fillMaxWidth().height(48.dp)
                                ) {
                                    Text("Confirm Payment Received", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            if (approvedContacts.isNotEmpty()) {
                item { Text("Active Approved Contacts", style = MaterialTheme.typography.titleMedium, color = NavyHeader) }
                items(approvedContacts, key = { "ac_${it.id}" }) { req ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        ContactRequestInboxCard(req = req, onAction = { st -> onRespondContact(req, st) })
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            TextButton(
                                onClick = { onDeleteNotification("contact_requests", req.id) },
                                modifier = Modifier.testTag("delete_approved_notif_${req.id}")
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = AbsentRed, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Delete", color = AbsentRed, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text("Clear All Notifications?") },
            text = { Text("All current notifications will be cleared from your inbox. You can tap Refresh anytime for new updates.") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearAllDialog = false
                        onClearAll()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AbsentRed, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_clear_all_notifications")
                ) {
                    Text("Clear All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) { Text(s.cancel) }
            }
        )
    }

    val offer = replyTargetOffer
    if (offer != null) {
        AlertDialog(
            onDismissRequest = { replyTargetOffer = null },
            title = { Text("Reply to Work Offer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${offer.jobTitle.ifBlank { offer.siteName }} • ${offer.contractorName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = replyMessage,
                        onValueChange = { replyMessage = it },
                        label = { Text("Your reply message") },
                        placeholder = { Text("e.g., I can join at 8:30 AM tomorrow") },
                        minLines = 2,
                        colors = mitrTextFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("offer_reply_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val text = replyMessage.trim()
                        if (text.isNotBlank()) {
                            onReplyHire(offer.id, text)
                        }
                        replyTargetOffer = null
                    },
                    enabled = replyMessage.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = NavyHeader, contentColor = Color.White),
                    modifier = Modifier.testTag("send_offer_reply_button")
                ) {
                    Text("Send Reply", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { replyTargetOffer = null }) { Text(s.cancel) }
            }
        )
    }
}

@Composable
private fun NotificationOfferCard(
    hr: HireRequest,
    userRole: UserRole,
    revealedAddress: OfferAddress?,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onReplyClick: () -> Unit,
    onCallSender: (String) -> Unit,
    onDelete: () -> Unit
) {
    val s = LocalStrings.current
    val (pillText, pillColor, pillBg) = when (hr.statusEnum) {
        HireStatus.PENDING -> Triple(s.pending, SaffronDark, SaffronLight)
        HireStatus.ACCEPTED -> Triple(s.accepted, IndiaGreenDark, IndiaGreenLight)
        HireStatus.COMPLETED -> Triple(s.completed, NavyHeader, Color(0xFFDCE7FF))
        HireStatus.REJECTED, HireStatus.DECLINED -> Triple(s.rejected, AbsentRed, AbsentRedLight)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CreamSurface,
        border = BorderStroke(1.dp, if (hr.statusEnum == HireStatus.PENDING) SaffronPrimary else CreamBorder),
        modifier = Modifier.fillMaxWidth().testTag("notif_offer_card_${hr.id}")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        hr.jobTitle.ifBlank { hr.siteName },
                        style = MaterialTheme.typography.titleSmall,
                        color = NavyHeader,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        if (userRole == UserRole.LABOUR) "From: ${hr.contractorName}" else "To: ${hr.labourName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill(pillText, pillColor, pillBg)
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("delete_offer_notif_${hr.id}")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete notification", tint = AbsentRed, modifier = Modifier.size(20.dp))
                    }
                }
            }

            Text(
                "Date: ${hr.startDate} • Area: ${hr.generalPlace.ifBlank { hr.siteName }} • Pay: ${BharatConstants.formatInr(hr.offeredDailyWage)}/day",
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary
            )
            if (hr.notes.isNotBlank()) {
                Text("Notes: ${hr.notes}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }

            if ((hr.statusEnum == HireStatus.ACCEPTED || hr.statusEnum == HireStatus.COMPLETED) && revealedAddress != null) {
                Surface(shape = RoundedCornerShape(10.dp), color = IndiaGreenSoft, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Full Site Address:", style = MaterialTheme.typography.labelMedium, color = IndiaGreenDark, fontWeight = FontWeight.Bold)
                        Text(revealedAddress.fullAddress, style = MaterialTheme.typography.bodySmall, color = NavyDark)
                        if (revealedAddress.senderPhone.isNotBlank() && userRole == UserRole.LABOUR) {
                            OutlinedButton(
                                onClick = { onCallSender(revealedAddress.senderPhone) },
                                modifier = Modifier.height(40.dp)
                            ) {
                                Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Call ${revealedAddress.senderPhone}", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            if (hr.lastMessageText.isNotBlank()) {
                Surface(shape = RoundedCornerShape(10.dp), color = SaffronSoft, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Latest Message:", style = MaterialTheme.typography.labelSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
                        Text(hr.lastMessageText, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    }
                }
            } else if (hr.replyHistory.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(10.dp), color = SaffronSoft, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Replies:", style = MaterialTheme.typography.labelSmall, color = NavyHeader, fontWeight = FontWeight.Bold)
                        hr.replyHistory.takeLast(4).forEach { msg ->
                            Text(msg, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                        }
                    }
                }
            }

            if (userRole == UserRole.LABOUR && hr.statusEnum == HireStatus.PENDING) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onAccept,
                        colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("notif_accept_offer_${hr.id}")
                    ) {
                        Text(s.accept, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    OutlinedButton(
                        onClick = onReject,
                        border = BorderStroke(1.dp, AbsentRed),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("notif_reject_offer_${hr.id}")
                    ) {
                        Text(s.reject, color = AbsentRed, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }

            // Both Labourers and Contractors can message/reply instantly on every hire offer
            OutlinedButton(
                onClick = onReplyClick,
                border = BorderStroke(1.dp, NavyHeader),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("notif_reply_offer_${hr.id}")
            ) {
                Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, tint = NavyHeader, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Message / Reply", color = NavyHeader, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}
