package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.auth.CountryDialCode
import com.example.auth.OtpAuthHelper
import com.example.auth.OtpSessionGuard
import com.example.auth.RememberSmsOtpAutoReader
import com.example.auth.onGoogleSignInClicked
import com.example.auth.onSendMobileOtpClicked
import com.example.auth.onVerifyMobileOtpClicked
import com.example.data.*
import com.example.ui.components.BharatTopHeader
import com.example.ui.components.LanguageChipRow
import com.example.ui.components.SearchableOccupationPicker
import com.example.ui.components.SkillLevelSelector
import com.example.ui.components.WorkerAvatar
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.*
import com.example.util.encodeProfilePhotoToDataUri
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(
    selectedLanguage: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    onAuthSuccess: () -> Unit,
    selectedPreAuthRole: UserRole? = null,
    onSelectPreAuthRole: (UserRole) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager by remember(context) { lazy { CredentialManager.create(context) } }
    val s = LocalStrings.current

    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isGoogleLoading by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 84.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .background(NavyDark)
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(R.drawable.img_hero_construction_1796701106778)
                        .size(960, 540)
                        .crossfade(false)
                        .build(),
                    contentDescription = "Indian construction workers at sunrise",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    NavyDark.copy(alpha = 0.35f),
                                    NavyDark.copy(alpha = 0.88f)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(20.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(SaffronPrimary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Construction,
                                contentDescription = null,
                                tint = NavyDark,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = s.appTitle,
                                style = MaterialTheme.typography.headlineLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Trusted Workers • Privacy-First Hiring • Attendance & Offers",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.9f)
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth().height(4.dp)) {
                Box(Modifier.weight(1f).fillMaxHeight().background(SaffronPrimary))
                Box(Modifier.weight(1f).fillMaxHeight().background(Color.White))
                Box(Modifier.weight(1f).fillMaxHeight().background(IndiaGreen))
            }

            Spacer(Modifier.height(14.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = s.language,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                LanguageChipRow(selected = selectedLanguage, onSelect = onLanguageChange)

                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                    shadowElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "Who are you joining as?",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        val c = MitrTheme.colors
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AuthRoleTile(
                                title = "Labourer",
                                icon = Icons.Default.Construction,
                                selected = selectedPreAuthRole == UserRole.LABOUR,
                                accent = c.success,
                                tag = "auth_role_labour",
                                onClick = { onSelectPreAuthRole(UserRole.LABOUR) },
                                modifier = Modifier.weight(1f)
                            )
                            AuthRoleTile(
                                title = "Contractor",
                                icon = Icons.Default.Engineering,
                                selected = selectedPreAuthRole == UserRole.CONTRACTOR,
                                accent = c.info,
                                tag = "auth_role_contractor",
                                onClick = { onSelectPreAuthRole(UserRole.CONTRACTOR) },
                                modifier = Modifier.weight(1f)
                            )
                            AuthRoleTile(
                                title = "Guest",
                                icon = Icons.Default.HomeWork,
                                selected = selectedPreAuthRole == UserRole.GUEST,
                                accent = c.accentText,
                                tag = "auth_role_guest",
                                onClick = { onSelectPreAuthRole(UserRole.GUEST) },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Text(
                            text = when (selectedPreAuthRole) {
                                UserRole.GUEST -> "Guest: Post home or work problems and use the wage calculator."
                                UserRole.CONTRACTOR -> "Contractor (Free): Find labourers, send work offers, track attendance & manage wages."
                                UserRole.LABOUR -> "Labourer (18+): Build your profile to get direct calls and job offers."
                                null -> "Sign in with Google to get started with your unified LAC account."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))

                        if (!errorMessage.isNullOrBlank()) {
                            Surface(
                                color = c.errorContainer,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, c.error.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_error_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = c.onErrorContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = errorMessage.orEmpty(),
                                        color = c.onErrorContainer,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = {
                                errorMessage = null
                                isGoogleLoading = true
                                onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = credentialManager,
                                    onAuthSuccess = {
                                        isGoogleLoading = false
                                        onAuthSuccess()
                                    },
                                    onAuthError = { msg ->
                                        isGoogleLoading = false
                                        errorMessage = msg
                                    },
                                    scope = scope,
                                    onAuthCancelled = {
                                        isGoogleLoading = false
                                    }
                                )
                            },
                            enabled = !isGoogleLoading,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.brandAccent,
                                contentColor = c.onBrandAccent
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("google_sign_in_button")
                        ) {
                            if (isGoogleLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = c.onBrandAccent,
                                    strokeWidth = 2.5.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("Signing in...", fontWeight = FontWeight.Bold, color = c.onBrandAccent)
                            } else {
                                Icon(Icons.Default.AccountCircle, contentDescription = null, tint = c.onBrandAccent)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = s.signInWithGoogle,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c.onBrandAccent
                                )
                            }
                        }

                        Text(
                            text = "One-tap Google Sign-In keeps your profile, work history, and settings securely synced across devices.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            TrustMiniBadge(Icons.Default.VerifiedUser, "Encrypted\nSession", c.success)
                            TrustMiniBadge(Icons.Default.Lock, "One Unified\nAccount", c.info)
                            TrustMiniBadge(Icons.Default.SupportAgent, "Lucky AI\nHelper", c.accentText)
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.warningContainer,
                            border = BorderStroke(1.dp, c.warning.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signup_anti_scraping_notice")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.GppGood,
                                    contentDescription = null,
                                    tint = c.onWarningContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = BharatConstants.ANTI_SCRAPING_NOTICE,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = c.onWarningContainer,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 6-digit visual OTP input built over BasicTextField so keyboard typing, paste, SMS auto-fill,
 * and accessibility services all work seamlessly with 48dp+ touch height.
 */
@Composable
private fun OtpSixBoxInput(
    otp: String,
    enabled: Boolean,
    onOtpChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MitrTheme.colors
    BasicTextField(
        value = otp,
        onValueChange = { raw ->
            onOtpChange(raw.filter { it.isDigit() }.take(OtpAuthHelper.OTP_LENGTH))
        },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.NumberPassword,
            imeAction = ImeAction.Done
        ),
        cursorBrush = SolidColor(Color.Transparent),
        modifier = modifier
            .heightIn(min = 56.dp)
            .testTag("auth_otp_input"),
        decorationBox = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeat(OtpAuthHelper.OTP_LENGTH) { index ->
                    val char = otp.getOrNull(index)?.toString().orEmpty()
                    val isFocusedCell = enabled && index == otp.length.coerceAtMost(OtpAuthHelper.OTP_LENGTH - 1)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (enabled) c.inputContainer else c.inputDisabledContainer,
                        border = BorderStroke(
                            width = if (isFocusedCell || char.isNotEmpty()) 2.dp else 1.dp,
                            color = when {
                                !enabled -> c.border
                                isFocusedCell -> c.inputFocusedBorder
                                char.isNotEmpty() -> c.success
                                else -> c.inputBorder
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = char,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (enabled) c.inputText else c.textSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    )
}

@Composable
private fun AuthRoleTile(
    title: String,
    icon: ImageVector,
    selected: Boolean,
    accent: Color,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MitrTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) accent.copy(alpha = if (c.isDark) 0.22f else 0.14f) else c.surfaceVariant,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) accent else c.border),
        modifier = modifier.heightIn(min = 78.dp).testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = title, tint = if (selected) accent else c.textSecondary, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) accent else c.textPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TrustMiniBadge(icon: ImageVector, label: String, color: Color) {
    val c = MitrTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = if (c.isDark) 0.2f else 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = c.textSecondary,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Plain editable mobile number profile field (no OTP flow, no uniqueness lock — repeated numbers allowed).
 */
@Composable
fun NormalMobileNumberField(
    mobile: String,
    onMobileChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    inputTag: String = "profile_mobile_input",
    label: String = "10-Digit Mobile Number *"
) {
    val c = MitrTheme.colors
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = mobile,
        onValueChange = { raw ->
            onMobileChange(raw.filter { it.isDigit() }.take(10))
        },
        label = { Text(label) },
        prefix = { Text("+91 ", fontWeight = FontWeight.Bold, color = c.inputText) },
        leadingIcon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = mitrTextFieldColors(),
        modifier = modifier.fillMaxWidth().testTag(inputTag)
    )
}

/**
 * First-Time Short Profile Setup (Name + Role Selection) with optional full role forms.
 */
@Composable
fun OnboardingScreen(
    account: UserAccount,
    initialSelectedRole: UserRole? = null,
    existingLabourProfile: LabourProfile?,
    existingPaymentDetails: PaymentDetails?,
    selectedLanguage: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    onSaveLabour: (LabourProfile, PaymentDetails) -> Unit,
    onSaveContractor: (name: String, company: String, city: String, mobile: String, privacyAccepted: Boolean) -> Unit,
    onSaveGuest: (name: String, mobile: String, address: String) -> Unit,
    onQuickComplete: (name: String, role: UserRole) -> Unit = { name, role ->
        when (role) {
            UserRole.GUEST -> onSaveGuest(name, account.mobileNumber, account.address.ifBlank { "India" })
            UserRole.CONTRACTOR -> onSaveContractor(name, account.companyName, account.city, account.mobileNumber, true)
            UserRole.LABOUR -> onSaveLabour(
                (existingLabourProfile ?: LabourProfile()).copy(fullName = name),
                existingPaymentDetails ?: PaymentDetails(mobileNumber = account.mobileNumber)
            )
        }
    },
    isBusy: Boolean
) {
    val s = LocalStrings.current
    val focusManager = LocalFocusManager.current
    var chosenRole by rememberSaveable { mutableStateOf<UserRole?>(null) }
    var quickName by rememberSaveable(account.id) { mutableStateOf(account.displayName) }
    var quickRole by rememberSaveable { mutableStateOf(initialSelectedRole ?: UserRole.LABOUR) }
    var quickError by remember { mutableStateOf<String?>(null) }

    if (chosenRole != null) {
        BackHandler { chosenRole = null }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .imePadding()
    ) {
        BharatTopHeader(
            title = when (chosenRole) {
                null -> "Complete Your Profile"
                UserRole.LABOUR -> "Labourer Setup"
                UserRole.CONTRACTOR -> "Contractor Setup"
                UserRole.GUEST -> "Guest / Visitor Setup"
            },
            subtitle = "${s.appTitle} • Quick Setup",
            navigationIcon = if (chosenRole != null) {
                {
                    IconButton(onClick = { chosenRole = null }, modifier = Modifier.testTag("onboarding_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                }
            } else null
        )

        if (chosenRole == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                LanguageChipRow(selected = selectedLanguage, onSelect = onLanguageChange)

                // Fast 2-field First-Time Profile Card (Name + Role Selection)
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                    shadowElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "Quick Profile Setup",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Enter your name and choose your role to get started immediately.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = quickName,
                            onValueChange = {
                                quickName = it
                                quickError = null
                            },
                            label = { Text("Full Name *") },
                            placeholder = { Text("e.g. Rajesh Kumar") },
                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            colors = mitrTextFieldColors(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_quick_name_input")
                        )

                        Text(
                            text = "Choose Your Role *",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )

                        val c = MitrTheme.colors
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AuthRoleTile(
                                title = "Labourer",
                                icon = Icons.Default.Construction,
                                selected = quickRole == UserRole.LABOUR,
                                accent = c.success,
                                tag = "quick_role_labour",
                                onClick = { quickRole = UserRole.LABOUR },
                                modifier = Modifier.weight(1f)
                            )
                            AuthRoleTile(
                                title = "Contractor",
                                icon = Icons.Default.Engineering,
                                selected = quickRole == UserRole.CONTRACTOR,
                                accent = c.info,
                                tag = "quick_role_contractor",
                                onClick = { quickRole = UserRole.CONTRACTOR },
                                modifier = Modifier.weight(1f)
                            )
                            AuthRoleTile(
                                title = "Guest",
                                icon = Icons.Default.HomeWork,
                                selected = quickRole == UserRole.GUEST,
                                accent = c.accentText,
                                tag = "quick_role_guest",
                                onClick = { quickRole = UserRole.GUEST },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        quickError?.takeIf { it.isNotBlank() }?.let { errMsg ->
                            Text(
                                text = errMsg,
                                color = c.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        Button(
                            onClick = {
                                focusManager.clearFocus()
                                if (quickName.trim().length < 2) {
                                    quickError = "Please enter your full name (at least 2 characters)."
                                    return@Button
                                }
                                onQuickComplete(quickName.trim(), quickRole)
                            },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.brandAccent,
                                contentColor = c.onBrandAccent
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("onboarding_quick_continue_button")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(Modifier.size(20.dp), color = c.onBrandAccent, strokeWidth = 2.5.dp)
                            } else {
                                Text(
                                    text = "Continue to LAC",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c.onBrandAccent
                                )
                            }
                        }
                    }
                }

                val c = MitrTheme.colors
                Text(
                    text = "Or complete full role details now",
                    style = MaterialTheme.typography.labelLarge,
                    color = c.textSecondary,
                    fontWeight = FontWeight.SemiBold
                )

                RoleCard(
                    title = "Labourer / Worker (18+)",
                    subtitle = "Complete your full profile (mandatory fields). Contractors can call you and send work offers.",
                    icon = Icons.Default.Construction,
                    accent = c.success,
                    tag = "choose_role_labour",
                    onClick = { chosenRole = UserRole.LABOUR }
                )

                RoleCard(
                    title = "Contractor",
                    subtitle = "Completely free & unlocked. Find labourers, send work offers, mark attendance & manage wages.",
                    icon = Icons.Default.Engineering,
                    accent = c.info,
                    tag = "choose_role_contractor",
                    onClick = { chosenRole = UserRole.CONTRACTOR }
                )

                RoleCard(
                    title = "Guest / Visitor",
                    subtitle = "Quick setup with Name, Phone & Address. Access Home, Post/My Problems, Calculator & Settings.",
                    icon = Icons.Default.HomeWork,
                    accent = c.accentText,
                    tag = "choose_role_guest",
                    onClick = { chosenRole = UserRole.GUEST }
                )
            }
        } else {
            val activeChosenRole = chosenRole ?: UserRole.LABOUR
            when (activeChosenRole) {
                UserRole.GUEST -> GuestOnboardingForm(
                    initialName = account.displayName,
                    initialMobile = account.mobileNumber,
                    initialAddress = account.address,
                    isBusy = isBusy,
                    onSave = onSaveGuest
                )
                UserRole.CONTRACTOR -> ContractorProfileForm(
                    initialName = account.displayName,
                    initialCompany = account.companyName,
                    initialCity = account.city,
                    initialMobile = account.mobileNumber,
                    isBusy = isBusy,
                    onSave = onSaveContractor
                )
                UserRole.LABOUR -> LabourProfileForm(
                    initialProfile = existingLabourProfile ?: LabourProfile(fullName = account.displayName),
                    initialPayment = existingPaymentDetails ?: PaymentDetails(mobileNumber = account.mobileNumber),
                    isBusy = isBusy,
                    onSave = onSaveLabour,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun RoleCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    tag: String,
    onClick: () -> Unit
) {
    val c = MitrTheme.colors
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = c.surface,
        border = BorderStroke(1.5.dp, accent.copy(alpha = 0.5f)),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(accent.copy(alpha = if (c.isDark) 0.22f else 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(30.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.textPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
        }
    }
}

/**
 * Simple 3-field Guest/Visitor Form: Name, Mobile Number, and Address.
 */
@Composable
fun GuestOnboardingForm(
    initialName: String,
    initialMobile: String,
    initialAddress: String,
    isBusy: Boolean,
    onSave: (name: String, mobile: String, address: String) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var name by rememberSaveable { mutableStateOf(initialName) }
    var mobile by rememberSaveable { mutableStateOf(initialMobile) }
    var address by rememberSaveable { mutableStateOf(initialAddress) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        val c = MitrTheme.colors
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.warningContainer,
            border = BorderStroke(1.dp, c.warning.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = c.onWarningContainer)
                Text(
                    "Privacy Promise: Your full home address stays hidden until a labourer accepts your work offer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onWarningContainer,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it; validationError = null },
            label = { Text("Full Name *") },
            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = mitrTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("guest_name_input")
        )

        NormalMobileNumberField(
            mobile = mobile,
            onMobileChange = { mobile = it; validationError = null },
            inputTag = "guest_mobile_input"
        )

        OutlinedTextField(
            value = address,
            onValueChange = { address = it; validationError = null },
            label = { Text("Home Address (Street, Area, City) *") },
            leadingIcon = { Icon(Icons.Default.Home, contentDescription = null) },
            minLines = 2,
            maxLines = 4,
            shape = RoundedCornerShape(14.dp),
            colors = mitrTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("guest_address_input")
        )

        validationError?.let { FormErrorBanner(it) }

        Button(
            onClick = {
                focusManager.clearFocus()
                when {
                    name.isBlank() -> validationError = "Please enter your name"
                    !BharatConstants.isValidMobile(mobile) -> validationError = "Please enter a valid 10-digit Indian mobile number"
                    address.trim().length < 5 -> validationError = "Please enter your home address"
                    else -> {
                        validationError = null
                        onSave(name.trim(), mobile, address.trim())
                    }
                }
            },
            enabled = !isBusy,
            colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(54.dp).testTag("save_guest_button")
        ) {
            if (isBusy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
            else {
                Icon(Icons.Default.CheckCircle, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Continue as Guest", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(48.dp))
    }
}

@Composable
fun ContractorProfileForm(
    initialName: String,
    initialCompany: String,
    initialCity: String,
    initialMobile: String,
    isBusy: Boolean,
    onSave: (name: String, company: String, city: String, mobile: String, privacyAccepted: Boolean) -> Unit
) {
    val s = LocalStrings.current
    val focusManager = LocalFocusManager.current
    var name by rememberSaveable { mutableStateOf(initialName) }
    var company by rememberSaveable { mutableStateOf(initialCompany) }
    var city by rememberSaveable { mutableStateOf(initialCity) }
    var mobile by rememberSaveable { mutableStateOf(initialMobile) }
    var privacyAccepted by rememberSaveable { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it; validationError = null },
            label = { Text("Full Name *") },
            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = mitrTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("contractor_name_input")
        )
        OutlinedTextField(
            value = company,
            onValueChange = { company = it; validationError = null },
            label = { Text("Company / Site Name *") },
            leadingIcon = { Icon(Icons.Default.Business, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = mitrTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("contractor_company_input")
        )
        OutlinedTextField(
            value = city,
            onValueChange = { city = it; validationError = null },
            label = { Text("City / District *") },
            leadingIcon = { Icon(Icons.Default.LocationCity, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = mitrTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("contractor_city_input")
        )

        NormalMobileNumberField(
            mobile = mobile,
            onMobileChange = { mobile = it; validationError = null },
            inputTag = "contractor_mobile_input"
        )

        val c = MitrTheme.colors
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = c.warningContainer,
            border = BorderStroke(1.dp, c.warning.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("contractor_onboarding_anti_scraping_notice")
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.GppGood,
                    contentDescription = null,
                    tint = c.onWarningContainer,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = BharatConstants.ANTI_SCRAPING_NOTICE,
                    style = MaterialTheme.typography.labelSmall,
                    color = c.onWarningContainer,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { privacyAccepted = !privacyAccepted; validationError = null }
        ) {
            Checkbox(
                checked = privacyAccepted,
                onCheckedChange = { privacyAccepted = it; validationError = null },
                modifier = Modifier.testTag("contractor_privacy_checkbox")
            )
            Text(
                text = "I agree to respect worker privacy and only contact workers who consent.",
                style = MaterialTheme.typography.bodySmall,
                color = MitrTheme.colors.textPrimary
            )
        }

        validationError?.let { FormErrorBanner(it) }

        Button(
            onClick = {
                focusManager.clearFocus()
                when {
                    name.isBlank() -> validationError = "Please enter your name"
                    company.isBlank() -> validationError = "Please enter company or site name"
                    city.isBlank() -> validationError = "Please enter your city"
                    !BharatConstants.isValidMobile(mobile) -> validationError = "Please enter a valid 10-digit Indian mobile number"
                    !privacyAccepted -> validationError = "Please accept the privacy terms to continue"
                    else -> {
                        validationError = null
                        onSave(name.trim(), company.trim(), city.trim(), mobile, privacyAccepted)
                    }
                }
            },
            enabled = !isBusy,
            colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(54.dp).testTag("save_contractor_button")
        ) {
            if (isBusy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
            else {
                Icon(Icons.Default.CheckCircle, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("${s.save} & Continue", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(48.dp))
    }
}

/**
 * Labour Profile Form (NO bank account fields — removed per privacy policy).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LabourProfileForm(
    initialProfile: LabourProfile,
    initialPayment: PaymentDetails,
    isBusy: Boolean,
    onSave: (LabourProfile, PaymentDetails) -> Unit,
    modifier: Modifier = Modifier,
    lastSavedProfile: LabourProfile? = null,
    saveError: String? = null,
    onDismissSavedConfirmation: () -> Unit = {}
) {
    val s = LocalStrings.current
    val currentLang = LocalAppLanguage.current
    val focusManager = LocalFocusManager.current

    var photoUri by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.photoUri) }
    var fullName by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.fullName) }
    var dob by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.dateOfBirth) }
    val exactAge = remember(dob) { BharatConstants.calculateExactAgeFromDob(dob) }
    val parsedAge = remember(dob) { BharatConstants.parseAgeFromDob(dob) }
    var gender by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.gender.ifBlank { "MALE" }) }
    val initialOccupations = remember(initialProfile.id, initialProfile.occupations, initialProfile.occupation) {
        val list = initialProfile.effectiveOccupations
        if (list.isNotEmpty()) list else listOf("Mason")
    }
    var selectedOccupationsRaw by rememberSaveable(initialProfile.id) {
        mutableStateOf(initialOccupations.joinToString("||"))
    }
    val selectedOccupations = remember(selectedOccupationsRaw) {
        selectedOccupationsRaw.split("||").map { it.trim() }.filter { it.isNotEmpty() }
    }
    var skillLevelCode by rememberSaveable(initialProfile.id) {
        mutableStateOf(initialProfile.skillLevelEnum.storageValue)
    }
    val selectedSkillLevel = remember(skillLevelCode) { SkillLevel.fromStorage(skillLevelCode) }
    var expYears by rememberSaveable(initialProfile.id) {
        mutableStateOf(if (initialProfile.id.isBlank() && initialProfile.experienceYears == 0) "" else initialProfile.experienceYears.toString())
    }
    var education by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.education.ifBlank { "10th" }) }
    var eduExpanded by remember { mutableStateOf(false) }
    var selectedLanguagesRaw by rememberSaveable(initialProfile.id) {
        mutableStateOf(initialProfile.languages.ifEmpty { listOf("Hindi") }.joinToString(","))
    }
    val selectedLanguages = remember(selectedLanguagesRaw) {
        selectedLanguagesRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet().ifEmpty { setOf("Hindi") }
    }
    var mobile by rememberSaveable(initialPayment.id) {
        mutableStateOf(initialPayment.mobileNumber)
    }
    var fullAddress by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.fullAddress) }
    var village by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.village) }
    var district by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.district) }
    var state by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.state) }
    var pincode by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.pincode) }
    var expectedWage by rememberSaveable(initialProfile.id) {
        mutableStateOf(if (initialProfile.expectedDailyWage > 0) initialProfile.expectedDailyWage.toString() else "")
    }
    var workTimings by rememberSaveable(initialProfile.id) {
        mutableStateOf(initialProfile.workTimings.ifBlank { "8:00 AM - 5:00 PM" })
    }
    var available by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.availableForWork) }
    var upiId by rememberSaveable(initialPayment.id) { mutableStateOf(initialPayment.upiId) }
    var consentVisible by rememberSaveable(initialProfile.id) { mutableStateOf(initialProfile.consentVisible) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var attemptedSubmit by remember { mutableStateOf(false) }
    var lastSaveTapMs by remember { mutableLongStateOf(0L) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isProcessingPhoto by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) {
            isProcessingPhoto = true
            errorMsg = null
            scope.launch {
                val encoded = runCatching { encodeProfilePhotoToDataUri(context, uri) }.getOrNull()
                if (encoded != null && encoded.length <= 40_000) {
                    photoUri = encoded
                } else if (encoded != null) {
                    errorMsg = "Selected photo is too large. Please choose a smaller image."
                } else {
                    errorMsg = "Could not process selected photo. Please choose another image."
                }
                isProcessingPhoto = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val c = MitrTheme.colors
        if (lastSavedProfile != null) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = c.successContainer,
                border = BorderStroke(1.5.dp, c.success),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_saved_confirmation")
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = c.onSuccessContainer,
                            modifier = Modifier.size(28.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Profile Saved Successfully!",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = c.onSuccessContainer
                            )
                            Text(
                                text = "${lastSavedProfile.fullName} • ${lastSavedProfile.occupation} • ${lastSavedProfile.village}, ${lastSavedProfile.district}",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.onSuccessContainer
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = onDismissSavedConfirmation,
                        modifier = Modifier
                            .align(Alignment.End)
                            .heightIn(min = 48.dp)
                            .testTag("dismiss_profile_saved_button")
                    ) {
                        Text("Done", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.border)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                WorkerAvatar(name = fullName.ifBlank { "Worker" }, photoUri = photoUri, size = 68.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Profile Photo", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                    Text(
                        text = if (photoUri.isNotBlank()) "Photo attached • Tap Pick to change" else "Visible to browsing contractors & guests",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textSecondary
                    )
                }
                OutlinedButton(
                    onClick = {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = !isProcessingPhoto && !isBusy,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("pick_photo_button")
                ) {
                    if (isProcessingPhoto) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(if (isProcessingPhoto) "Loading" else "Pick")
                }
            }
        }

        SectionTitle("Personal Details (All Fields Mandatory • Age 18+ Only)")
        OutlinedTextField(
            value = fullName, onValueChange = { fullName = it; errorMsg = null },
            label = { Text("Full Name *") }, singleLine = true,
            isError = attemptedSubmit && fullName.trim().length < 2,
            colors = mitrTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("labour_name_input")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = dob, onValueChange = { dob = it.take(10); errorMsg = null },
                label = { Text("Date of Birth (YYYY-MM-DD) *") },
                placeholder = { Text("e.g. 1998-05-15") },
                isError = exactAge != null && exactAge < 18,
                singleLine = true,
                colors = mitrTextFieldColors(),
                modifier = Modifier.weight(1f).testTag("labour_dob_input")
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = when {
                    exactAge != null && exactAge < 18 -> c.errorContainer
                    parsedAge != null -> c.successContainer
                    else -> c.warningContainer
                },
                border = BorderStroke(
                    1.dp,
                    when {
                        exactAge != null && exactAge < 18 -> c.error
                        parsedAge != null -> c.success
                        else -> c.warning.copy(alpha = 0.55f)
                    }
                ),
                modifier = Modifier.align(Alignment.CenterVertically).testTag("labour_age_badge")
            ) {
                Text(
                    text = when {
                        exactAge != null && exactAge < 18 -> "Age: $exactAge (Under 18)"
                        exactAge != null -> "Age: $exactAge yrs"
                        else -> "Age: --"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = when {
                        exactAge != null && exactAge < 18 -> c.onErrorContainer
                        parsedAge != null -> c.onSuccessContainer
                        else -> c.onWarningContainer
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp)
                )
            }
        }
        if (exactAge != null && exactAge < 18) {
            Text(
                text = "Only users aged 18 or older can register as a Labourer.",
                style = MaterialTheme.typography.labelSmall,
                color = c.error,
                fontWeight = FontWeight.Bold
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BharatConstants.GENDERS.forEach { g ->
                FilterChip(
                    selected = gender == g,
                    onClick = { gender = g },
                    label = { Text(g.lowercase().replaceFirstChar { it.uppercase() }) }
                )
            }
        }

        SearchableOccupationPicker(
            selectedOccupations = selectedOccupations,
            onSelectionChange = { updated ->
                selectedOccupationsRaw = updated.joinToString("||")
                errorMsg = null
            }
        )

        SkillLevelSelector(
            selected = selectedSkillLevel,
            onSelect = { level ->
                skillLevelCode = level.storageValue
                errorMsg = null
            },
            showError = attemptedSubmit && selectedSkillLevel == SkillLevel.UNSPECIFIED
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = expYears,
                onValueChange = { expYears = it.filter { c -> c.isDigit() }.take(2); errorMsg = null },
                label = { Text("${s.experienceYearsLabel} *") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Next) }),
                singleLine = true,
                colors = mitrTextFieldColors(),
                modifier = Modifier.weight(1f).testTag("labour_exp_input")
            )
            OutlinedTextField(
                value = expectedWage,
                onValueChange = { expectedWage = it.filter { c -> c.isDigit() }.take(5); errorMsg = null },
                label = { Text("${s.dailyWage} (₹) *") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                singleLine = true,
                colors = mitrTextFieldColors(),
                modifier = Modifier.weight(1f).testTag("labour_wage_input")
            )
        }

        OutlinedTextField(
            value = workTimings,
            onValueChange = { workTimings = it.take(60); errorMsg = null },
            label = { Text("Work Timings *") },
            placeholder = { Text("e.g. 8:00 AM - 5:00 PM") },
            leadingIcon = { Icon(Icons.Default.Schedule, contentDescription = null) },
            singleLine = true,
            colors = mitrTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("labour_timings_input")
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BharatConstants.WORK_TIMINGS_PRESETS.forEach { preset ->
                FilterChip(
                    selected = workTimings == preset,
                    onClick = { workTimings = preset; errorMsg = null },
                    label = { Text(preset, fontSize = 11.sp) }
                )
            }
        }

        ExposedDropdownMenuBox(
            expanded = eduExpanded,
            onExpandedChange = { open ->
                if (open) focusManager.clearFocus()
                eduExpanded = open
            }
        ) {
            OutlinedTextField(
                value = education, onValueChange = {}, readOnly = true,
                label = { Text("Education Level") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(eduExpanded) },
                colors = mitrTextFieldColors(),
                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
            )
            ExposedDropdownMenu(expanded = eduExpanded, onDismissRequest = { eduExpanded = false }) {
                BharatConstants.EDUCATION_LEVELS.forEach { ed ->
                    DropdownMenuItem(text = { Text(ed) }, onClick = { education = ed; eduExpanded = false })
                }
            }
        }

        Text(
            text = "Languages Spoken * (Multi-select)",
            style = MaterialTheme.typography.labelLarge,
            color = c.textPrimary,
            fontWeight = FontWeight.Bold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.testTag("labour_languages_section")
        ) {
            BharatConstants.INDIAN_LANGUAGES.forEach { lang ->
                val sel = lang in selectedLanguages
                FilterChip(
                    selected = sel,
                    onClick = {
                        val updated = if (sel && selectedLanguages.size > 1) selectedLanguages - lang
                        else if (!sel && selectedLanguages.size < 10) selectedLanguages + lang
                        else selectedLanguages
                        selectedLanguagesRaw = updated.joinToString(",")
                    },
                    label = { Text(lang, fontSize = 12.sp) },
                    modifier = Modifier.testTag("labour_lang_chip_${lang.lowercase()}")
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (available) c.successContainer else c.surfaceVariant,
            border = BorderStroke(1.dp, if (available) c.success.copy(alpha = 0.45f) else c.border)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (available) Icons.Default.CheckCircle else Icons.Default.PauseCircle,
                    contentDescription = null,
                    tint = if (available) c.onSuccessContainer else c.textSecondary
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Available for work",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (available) c.onSuccessContainer else c.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Switch(checked = available, onCheckedChange = { available = it })
            }
        }

        SectionTitle("Full Address *")
        OutlinedTextField(
            value = fullAddress,
            onValueChange = { fullAddress = it.take(300); errorMsg = null },
            label = { Text("Full Address (House / Street / Landmark) *") },
            minLines = 2,
            maxLines = 3,
            colors = mitrTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("labour_full_address_input")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(value = state, onValueChange = { state = it; errorMsg = null }, label = { Text("State *") }, singleLine = true, colors = mitrTextFieldColors(), modifier = Modifier.weight(1f))
            OutlinedTextField(value = district, onValueChange = { district = it; errorMsg = null }, label = { Text("District *") }, singleLine = true, colors = mitrTextFieldColors(), modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(value = village, onValueChange = { village = it; errorMsg = null }, label = { Text("City / Village *") }, singleLine = true, colors = mitrTextFieldColors(), modifier = Modifier.weight(1f))
            OutlinedTextField(
                value = pincode, onValueChange = { pincode = it.filter { c -> c.isDigit() }.take(6); errorMsg = null },
                label = { Text("Pincode *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, colors = mitrTextFieldColors(), modifier = Modifier.weight(1f)
            )
        }

        SectionTitle("Mobile & Contact Consent *")
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = c.infoContainer,
            border = BorderStroke(1.dp, c.info.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Info, contentDescription = null, tint = c.onInfoContainer, modifier = Modifier.size(18.dp))
                Text(
                    text = "Important: Registered Contractors can see your contact details so they can call you and send work offers. Bank account details are never collected.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onInfoContainer
                )
            }
        }

        NormalMobileNumberField(
            mobile = mobile,
            onMobileChange = { mobile = it; errorMsg = null },
            inputTag = "labour_mobile_input"
        )

        OutlinedTextField(
            value = upiId,
            onValueChange = { upiId = it.trim() },
            label = { Text("Optional UPI ID for Direct Wage Payment") },
            placeholder = { Text("e.g. name@okaxis") },
            isError = upiId.isNotBlank() && !BharatConstants.isValidUpiId(upiId),
            supportingText = {
                if (upiId.isNotBlank() && !BharatConstants.isValidUpiId(upiId)) {
                    Text("Must match format name@bank", color = c.error)
                }
            },
            singleLine = true,
            colors = mitrTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("labour_upi_input")
        )

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.warningContainer,
            border = BorderStroke(1.dp, c.warning.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth().clickable { consentVisible = !consentVisible; errorMsg = null }
        ) {
            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = consentVisible,
                    onCheckedChange = { consentVisible = it; errorMsg = null },
                    modifier = Modifier.testTag("labour_consent_checkbox")
                )
                Text(
                    "I understand and give my consent that Contractors can see my contact details to call me and send work offers.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onWarningContainer
                )
            }
        }

        val combinedError = errorMsg ?: saveError
        val submitAction: () -> Unit = {
            val nowMs = System.currentTimeMillis()
            if (!isBusy && !isProcessingPhoto && (nowMs - lastSaveTapMs >= 1200L)) {
                focusManager.clearFocus()
                attemptedSubmit = true
                val wageInt = expectedWage.toIntOrNull() ?: 0
                val expInt = expYears.toIntOrNull()
                val cleanDob = dob.trim()
                when {
                    isProcessingPhoto -> errorMsg = "Please wait for your photo to finish processing."
                    photoUri.length > 40_000 -> errorMsg = "Profile photo is too large. Please pick a smaller image."
                    fullName.trim().length < 2 -> errorMsg = "Please enter your full name (at least 2 letters)."
                    exactAge == null -> errorMsg = "Enter a valid Date of Birth in YYYY-MM-DD format."
                    exactAge < 18 -> errorMsg = "Only age 18+ can register as a Labourer."
                    parsedAge == null -> errorMsg = "Enter a valid Date of Birth (age 18–85)."
                    selectedOccupations.isEmpty() -> errorMsg = s.selectOccupationsHint
                    selectedSkillLevel == SkillLevel.UNSPECIFIED -> errorMsg = s.skillLevelRequiredHint
                    expInt == null || expInt !in 0..60 -> errorMsg = "Experience in years (0–60) is mandatory."
                    fullAddress.trim().length < 5 -> errorMsg = "Please enter your full address."
                    village.isBlank() || district.isBlank() || state.isBlank() -> errorMsg = "City/Village, District & State are mandatory."
                    pincode.length != 6 -> errorMsg = "Enter a valid 6-digit pincode."
                    wageInt < 100 -> errorMsg = "Daily wage must be at least ₹100."
                    workTimings.isBlank() -> errorMsg = "Work timings are mandatory."
                    !BharatConstants.isValidMobile(mobile) -> errorMsg = "Enter a valid 10-digit Indian mobile number."
                    upiId.isNotBlank() && !BharatConstants.isValidUpiId(upiId) -> errorMsg = "Enter a valid UPI ID (e.g. name@bank)."
                    !consentVisible -> errorMsg = s.consentCheckboxLabel
                    else -> {
                        errorMsg = null
                        lastSaveTapMs = nowMs
                        val resolvedCoords = if (initialProfile.latitude != 0.0 || initialProfile.longitude != 0.0) {
                            initialProfile.latitude to initialProfile.longitude
                        } else {
                            BharatConstants.resolveApproximateCoords(village, district, state) ?: (0.0 to 0.0)
                        }
                        val canonicalOccs = selectedOccupations.map { OccupationCatalog.canonicalize(it) }.distinct()
                        onSave(
                            initialProfile.copy(
                                fullName = fullName.trim(),
                                photoUri = photoUri,
                                dateOfBirth = cleanDob,
                                age = parsedAge,
                                gender = gender,
                                occupation = canonicalOccs.first(),
                                occupations = canonicalOccs,
                                skillLevel = selectedSkillLevel.storageValue,
                                experienceYears = expInt,
                                education = education,
                                languages = selectedLanguages.toList(),
                                fullAddress = fullAddress.trim(),
                                village = village.trim(),
                                district = district.trim(),
                                state = state.trim(),
                                pincode = pincode.trim(),
                                latitude = resolvedCoords.first,
                                longitude = resolvedCoords.second,
                                expectedDailyWage = wageInt,
                                workTimings = workTimings.trim(),
                                availableForWork = available,
                                consentVisible = consentVisible
                            ),
                            initialPayment.copy(
                                mobileNumber = mobile.filter { it.isDigit() }.takeLast(10),
                                upiId = upiId.trim(),
                                consentSubscribedContact = consentVisible
                            )
                        )
                    }
                }
            }
        }

        combinedError?.let { msg ->
            FormErrorBanner(message = msg)
        }

        Button(
            onClick = submitAction,
            enabled = !isBusy && !isProcessingPhoto,
            colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(54.dp).testTag("save_labour_profile_button")
        ) {
            if (isBusy) {
                CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(s.saving, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            } else {
                Icon(Icons.Default.Save, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(s.save, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(56.dp))
    }
}

@Composable
private fun FormErrorBanner(
    message: String
) {
    val c = MitrTheme.colors
    Surface(
        color = c.errorContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, c.error.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("form_error_banner")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = c.onErrorContainer, modifier = Modifier.size(20.dp))
            Text(
                text = message,
                color = c.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MitrTheme.colors.textPrimary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp)
    )
}
