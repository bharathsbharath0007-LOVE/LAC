package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.UserRole
import com.example.ui.theme.*
import java.util.Calendar

enum class LuckyOrbState {
    IDLE,
    LISTENING,
    SPEAKING,
    THINKING
}

/**
 * Shared state coordinator connecting the Home screen Lucky Hero (orb, big mic button, 3 suggestions)
 * with the floating Lucky Assistant Overlay and the 2-minute In-App Review pause detector.
 */
@Stable
class LuckyController {
    var isSpeaking by mutableStateOf(false)
    var isListening by mutableStateOf(false)
    var isThinking by mutableStateOf(false)

    internal var pendingOpenCounter by mutableIntStateOf(0)
    internal var pendingStartVoice by mutableStateOf(false)
    internal var pendingPrompt by mutableStateOf<String?>(null)

    val isBusyOrSpeaking: Boolean
        get() = isSpeaking || isListening || isThinking

    val orbState: LuckyOrbState
        get() = when {
            isListening -> LuckyOrbState.LISTENING
            isSpeaking -> LuckyOrbState.SPEAKING
            isThinking -> LuckyOrbState.THINKING
            else -> LuckyOrbState.IDLE
        }

    fun openChat() {
        pendingStartVoice = false
        pendingPrompt = null
        pendingOpenCounter++
    }

    fun openAndListen() {
        pendingStartVoice = true
        pendingPrompt = null
        pendingOpenCounter++
    }

    fun askSuggestion(prompt: String) {
        pendingStartVoice = false
        pendingPrompt = prompt
        pendingOpenCounter++
    }
}

@Composable
fun rememberLuckyController(): LuckyController = remember { LuckyController() }

/**
 * Centerpiece Glowing Lucky Orb:
 * - Idle: breathes calmly with soft #FFB86B halo and #5B5BD6 luminous core
 * - Listening: ripples outward in concentric acoustic rings
 * - Speaking: pulses warmly with golden glow waves
 * - Respects "Reduce Motion" (shows calm static glow with clear state halo)
 */
@Composable
fun LuckyOrb(
    state: LuckyOrbState,
    size: Dp = 148.dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val reduceMotion = LocalReduceMotion.current
    val isDark = LocalIsDarkTheme.current

    val infiniteTransition = rememberInfiniteTransition(label = "lucky_orb_motion")

    val breathScale by if (reduceMotion) {
        remember { mutableFloatStateOf(1f) }
    } else {
        infiniteTransition.animateFloat(
            initialValue = 0.94f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb_breath"
        )
    }

    val speakPulse by if (reduceMotion) {
        remember { mutableFloatStateOf(1.02f) }
    } else {
        infiniteTransition.animateFloat(
            initialValue = 0.92f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 720, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb_speak_pulse"
        )
    }

    val ripple1 by if (reduceMotion) {
        remember { mutableFloatStateOf(0.55f) }
    } else {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1700, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "orb_ripple_1"
        )
    }

    val ripple2 by if (reduceMotion) {
        remember { mutableFloatStateOf(0.85f) }
    } else {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1700, delayMillis = 850, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "orb_ripple_2"
        )
    }

    val activeHaloColor by animateColorAsState(
        targetValue = when (state) {
            LuckyOrbState.LISTENING -> Color(0xFF4CD995)
            LuckyOrbState.SPEAKING -> LuckyGlow
            LuckyOrbState.THINKING -> LuckyPrimaryBright
            LuckyOrbState.IDLE -> LuckyGlow
        },
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 450),
        label = "orb_halo_color"
    )

    val accessibilityLabel = when (state) {
        LuckyOrbState.LISTENING -> "Lucky orb listening"
        LuckyOrbState.SPEAKING -> "Lucky orb speaking"
        LuckyOrbState.THINKING -> "Lucky orb thinking"
        LuckyOrbState.IDLE -> "Lucky orb idle, tap to talk to Lucky"
    }

    val clickableModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClick = onClick
        )
    } else Modifier

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = accessibilityLabel }
            .then(clickableModifier),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val baseRadius = this.size.minDimension * 0.31f

            val dynamicScale = when (state) {
                LuckyOrbState.IDLE -> breathScale
                LuckyOrbState.SPEAKING -> speakPulse
                LuckyOrbState.LISTENING -> if (reduceMotion) 1.03f else (0.98f + 0.05f * (1f - ripple1))
                LuckyOrbState.THINKING -> if (reduceMotion) 1.0f else breathScale
            }

            // Outer warm ambient glow
            val outerGlowRadius = baseRadius * (if (state == LuckyOrbState.SPEAKING) 1.62f else 1.48f) * dynamicScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        activeHaloColor.copy(alpha = if (isDark) 0.42f else 0.38f),
                        LuckyPrimary.copy(alpha = if (isDark) 0.22f else 0.14f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = outerGlowRadius
                ),
                radius = outerGlowRadius,
                center = center
            )

            // Listening ripples
            if (state == LuckyOrbState.LISTENING) {
                val r1Radius = baseRadius * (1.05f + ripple1 * 0.58f)
                val r1Alpha = if (reduceMotion) 0.45f else (1f - ripple1) * 0.65f
                drawCircle(
                    color = activeHaloColor.copy(alpha = r1Alpha.coerceIn(0f, 1f)),
                    radius = r1Radius,
                    center = center,
                    style = Stroke(width = 3.5f)
                )
                val r2Radius = baseRadius * (1.05f + ripple2 * 0.58f)
                val r2Alpha = if (reduceMotion) 0.25f else (1f - ripple2) * 0.50f
                drawCircle(
                    color = LuckyPrimaryBright.copy(alpha = r2Alpha.coerceIn(0f, 1f)),
                    radius = r2Radius,
                    center = center,
                    style = Stroke(width = 2.5f)
                )
            }

            // Speaking warm pulse ring
            if (state == LuckyOrbState.SPEAKING) {
                val ringRadius = baseRadius * (1.18f * speakPulse)
                drawCircle(
                    color = LuckyGlow.copy(alpha = if (reduceMotion) 0.55f else 0.48f),
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = 4.5f)
                )
            }

            // Core luminous sphere
            val coreRadius = baseRadius * dynamicScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFE5B8),
                        MitrOrange,
                        MitrNavySub,
                        MitrNavy
                    ),
                    center = Offset(center.x - coreRadius * 0.24f, center.y - coreRadius * 0.26f),
                    radius = coreRadius * 1.45f
                ),
                radius = coreRadius,
                center = center
            )

            // Soft glass highlight
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.68f),
                        Color.White.copy(alpha = 0.0f)
                    ),
                    center = Offset(center.x - coreRadius * 0.32f, center.y - coreRadius * 0.34f),
                    radius = coreRadius * 0.55f
                ),
                radius = coreRadius * 0.55f,
                center = Offset(center.x - coreRadius * 0.32f, center.y - coreRadius * 0.34f)
            )
        }
    }
}

/**
 * Calm, spacious Home Screen Centerpiece featuring:
 * - Warm personal greeting
 * - Glowing Lucky Orb (breathes / ripples / pulses)
 * - Big rounded Mic Button
 * - 3 helpful, tappable suggestions
 */
@Composable
fun LuckyHomeHeroCard(
    userName: String,
    userRole: UserRole,
    orbState: LuckyOrbState,
    onTapOrb: () -> Unit,
    onTapBigMic: () -> Unit,
    onTapSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val greeting = remember(userName) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val timeGreeting = when (hour) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            else -> "Good evening"
        }
        val cleanName = userName.trim().substringBefore(" ").ifBlank { "Friend" }
        "$timeGreeting, $cleanName"
    }

    val suggestions = remember(userRole) {
        when (userRole) {
            UserRole.CONTRACTOR -> listOf(
                "How do I mark daily attendance?",
                "Write a work offer",
                "Change language to Hindi"
            )
            UserRole.LABOUR -> listOf(
                "How do I request to solve a problem?",
                "How does address privacy work?",
                "Change language to Hindi"
            )
            UserRole.GUEST -> listOf(
                "How do I post a problem?",
                "How do I accept a labourer's request?",
                "Change language to Hindi"
            )
        }
    }

    val statusCaption = when (orbState) {
        LuckyOrbState.LISTENING -> "Listening calmly... go ahead"
        LuckyOrbState.SPEAKING -> "Lucky is speaking..."
        LuckyOrbState.THINKING -> "Just a moment..."
        LuckyOrbState.IDLE -> "Hello, I'm Lucky! How may I help you?"
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = if (isDark) 0.dp else 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("lucky_home_hero_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Greeting
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = greeting,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("home_lucky_greeting")
                )
                Text(
                    text = statusCaption,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            // Centerpiece Glowing Lucky Orb
            LuckyOrb(
                state = orbState,
                size = 144.dp,
                onClick = onTapOrb,
                modifier = Modifier.testTag("home_lucky_orb")
            )

            // Big Rounded Warm Orange Mic Button (high-contrast dark text)
            Button(
                onClick = onTapBigMic,
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp),
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .height(58.dp)
                    .testTag("home_lucky_mic_button")
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (orbState == LuckyOrbState.LISTENING) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = null,
                        tint = MitrNavy,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (orbState == LuckyOrbState.LISTENING) "Listening..." else "Talk to Lucky",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
            }

            // 3 Friendly Suggestions
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                suggestions.forEachIndexed { idx, prompt ->
                    Surface(
                        onClick = { onTapSuggestion(prompt) },
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("home_lucky_suggestion_$idx")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = LuckyGlowDark,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = prompt,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
