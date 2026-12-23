package com.example.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import kotlinx.coroutines.delay

/**
 * Realistic, friendly young woman avatar for "Lucky" AI Assistant.
 * Uses a high-resolution realistic portrait paired with subtle natural motion:
 * - Soft breathing scale & gentle natural head tilt
 * - Expressive warm golden glow & animated voice equalizer bars while speaking
 * - Emerald listening halo while listening via microphone
 * - Periodic soft light shimmer for lively presence
 */
@Composable
fun LuckyDollAvatar(
    isSpeaking: Boolean,
    isWaving: Boolean = true,
    isListening: Boolean = false,
    size: Dp = 64.dp,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "lucky_realistic_anim")

    // Gentle natural breathing scale
    val breatheScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = if (isSpeaking) 1.055f else 1.028f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isSpeaking) 680 else 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    // Subtle expressive head tilt when speaking or greeting
    val headTilt by infiniteTransition.animateFloat(
        initialValue = -1.8f,
        targetValue = 1.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isSpeaking) 1100 else 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "head_tilt"
    )

    // Pulse ring for listening / speaking
    val haloPulse by infiniteTransition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo_pulse"
    )

    // Voice cadence bars when speaking
    val wave1 by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 220, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wave1"
    )
    val wave2 by infiniteTransition.animateFloat(
        initialValue = 0.9f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 290, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wave2"
    )
    val wave3 by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 190, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wave3"
    )

    // Subtle periodic expression micro-pulse
    var softSmileGlow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3600L)
            softSmileGlow = true
            delay(450L)
            softSmileGlow = false
        }
    }

    val ringBrush = remember(isListening, isSpeaking) {
        when {
            isListening -> Brush.sweepGradient(listOf(Color(0xFF138808), Color(0xFF66BB6A), Color(0xFF138808)))
            isSpeaking -> Brush.sweepGradient(listOf(Color(0xFFFF9933), Color(0xFFFFD54F), Color(0xFFFF6F00), Color(0xFFFF9933)))
            else -> Brush.linearGradient(listOf(Color(0xFFFF9933), Color(0xFF162447)))
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "Lucky AI Assistant" },
        contentAlignment = Alignment.Center
    ) {
        // Outer active speaking / listening halo
        if (isListening || isSpeaking || softSmileGlow) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = (minOf(this.size.width, this.size.height) * 0.49f) * if (isListening || isSpeaking) haloPulse else 1.0f
                drawCircle(
                    color = when {
                        isListening -> Color(0xFF138808).copy(alpha = 0.24f)
                        isSpeaking -> Color(0xFFFF9933).copy(alpha = 0.28f)
                        else -> Color(0xFFFFD54F).copy(alpha = 0.16f)
                    },
                    radius = r,
                    center = Offset(this.size.width / 2f, this.size.height / 2f)
                )
            }
        }

        // Realistic Portrait Image in Circular Medallion
        Box(
            modifier = Modifier
                .fillMaxSize(0.88f)
                .graphicsLayer {
                    scaleX = breatheScale
                    scaleY = breatheScale
                    rotationZ = if (isWaving || isSpeaking) headTilt else 0f
                }
                .clip(CircleShape)
                .border(width = 2.dp, brush = ringBrush, shape = CircleShape)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_lucky_assistant),
                contentDescription = "Lucky friendly AI assistant portrait",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Live animated voice equalizer pill at bottom edge while speaking or listening
        if (isSpeaking || isListening) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 1.dp)
                    .background(
                        color = if (isListening) Color(0xFF138808) else Color(0xFF162447),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Canvas(modifier = Modifier.width(18.dp).height(8.dp)) {
                    val h = this.size.height
                    val midY = h / 2f
                    val strokeW = 2.2.dp.toPx()
                    val xs = listOf(this.size.width * 0.18f, this.size.width * 0.50f, this.size.width * 0.82f)
                    val heights = listOf(wave1, wave2, wave3)
                    xs.forEachIndexed { idx, x ->
                        val half = (h * 0.45f * heights[idx]).coerceAtLeast(1.5f)
                        drawLine(
                            color = if (isListening) Color.White else Color(0xFFFFB74D),
                            start = Offset(x, midY - half),
                            end = Offset(x, midY + half),
                            strokeWidth = strokeW,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
        }
    }
}
