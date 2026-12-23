package com.example.ui.components

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.*
import com.example.ui.i18n.AppLanguage
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Clean PhonePe-style purple brand header.
 */
@Composable
fun BharatTopHeader(
    title: String,
    subtitle: String? = null,
    notificationCount: Int = 0,
    onLuckyClick: (() -> Unit)? = null,
    onNotificationClick: (() -> Unit)? = null,
    onSettingsClick: (() -> Unit)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    val c = MitrTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.horizontalGradient(
                    colors = listOf(c.headerStart, c.headerEnd)
                )
            )
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (navigationIcon != null) {
                    navigationIcon()
                    Spacer(Modifier.width(4.dp))
                } else {
                    MitrLogoMark(size = 38.dp)
                    Spacer(Modifier.width(12.dp))
                }
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = c.headerText,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = c.headerSubtext,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (trailingContent != null) {
                    trailingContent()
                }
                if (onLuckyClick != null) {
                    IconButton(
                        onClick = onLuckyClick,
                        modifier = Modifier.testTag("header_lucky_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "Ask Lucky AI",
                                tint = c.headerText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                if (onNotificationClick != null) {
                    IconButton(
                        onClick = onNotificationClick,
                        modifier = Modifier.testTag("header_notifications_button")
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(
                                imageVector = Icons.Default.Notifications,
                                contentDescription = "Notifications",
                                tint = c.headerText,
                                modifier = Modifier.size(24.dp)
                            )
                            if (notificationCount > 0) {
                                Surface(
                                    shape = CircleShape,
                                    color = StatusErrorLight,
                                    modifier = Modifier.offset(x = 4.dp, y = (-4).dp)
                                ) {
                                    Text(
                                        text = if (notificationCount > 9) "9+" else "$notificationCount",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                if (onSettingsClick != null) {
                    IconButton(
                        onClick = onSettingsClick,
                        modifier = Modifier.testTag("header_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = c.headerText,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Minimal geometric Mitr icon mark in a rounded purple badge.
 */
@Composable
fun MitrLogoMark(size: Dp = 36.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_bharat_sathi_logo_1796701107576),
            contentDescription = "LAC logo",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size - 4.dp)
                .clip(RoundedCornerShape(10.dp))
        )
    }
}

@Composable
fun WorkerAvatar(
    name: String,
    photoUri: String,
    colorIndex: Int = 0,
    size: Dp = 54.dp
) {
    val bgColor = AvatarPalette[(colorIndex.coerceAtLeast(0)) % AvatarPalette.size]
    val initials = name.trim()
        .split(" ")
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercaseChar().toString() }
        .ifBlank { "M" }

    val decodedBitmap = remember(photoUri) {
        if (photoUri.startsWith("data:image")) {
            runCatching {
                val base64Part = photoUri.substringAfter("base64,", "")
                val bytes = Base64.decode(base64Part, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        } else null
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        when {
            decodedBitmap != null -> {
                Image(
                    bitmap = decodedBitmap,
                    contentDescription = "$name photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            photoUri.startsWith("http") || photoUri.startsWith("content://") -> {
                AsyncImage(
                    model = photoUri,
                    contentDescription = "$name photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                Text(
                    text = initials,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = (size.value * 0.36f).sp
                )
            }
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    bgColor: Color,
    icon: ImageVector? = null
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(1.dp, color.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun StatSummaryCard(
    title: String,
    value: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val c = MitrTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        shadowElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = c.textPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun LanguageChipRow(
    selected: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MitrTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AppLanguage.entries.forEach { lang ->
            val isSelected = lang == selected
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(lang) },
                label = {
                    Text(
                        text = lang.nativeLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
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
                    .testTag("lang_chip_${lang.code}")
            )
        }
    }
}

@Composable
fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = MitrTheme.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        shadowElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(c.accentContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = c.brandPrimary, modifier = Modifier.size(28.dp))
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = c.textPrimary,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = c.textSecondary
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.brandPrimary,
                        contentColor = c.onBrandPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun RatingStarsRow(
    rating: Double,
    ratingCount: Int = 0,
    starSize: Dp = 16.dp
) {
    val c = MitrTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        val fullStars = rating.toInt().coerceIn(0, 5)
        for (i in 1..5) {
            Icon(
                imageVector = if (i <= fullStars) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = null,
                tint = if (i <= fullStars) c.warning else c.border,
                modifier = Modifier.size(starSize)
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = if (ratingCount > 0) String.format(Locale.US, "%.1f (%d)", rating, ratingCount) else "New",
            style = MaterialTheme.typography.labelMedium,
            color = c.textSecondary,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
fun MonthSelectorBar(
    selectedMonth: String,
    onSelectMonth: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MitrTheme.colors
    val parts = selectedMonth.split("-")
    val year = parts.getOrNull(0)?.toIntOrNull() ?: 2026
    val month = parts.getOrNull(1)?.toIntOrNull() ?: 12

    fun shiftMonth(delta: Int): String {
        val total = year * 12 + (month - 1) + delta
        val newYear = total / 12
        val newMonth = (total % 12) + 1
        return "%04d-%02d".format(Locale.US, newYear, newMonth)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        shadowElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = { onSelectMonth(shiftMonth(-1)) },
                modifier = Modifier.testTag("month_prev_button")
            ) {
                Icon(Icons.Default.ChevronLeft, contentDescription = "Previous month", tint = c.brandPrimary)
            }
            Text(
                text = BharatConstants.formatMonthLabel(selectedMonth),
                style = MaterialTheme.typography.titleMedium,
                color = c.textPrimary,
                fontWeight = FontWeight.SemiBold
            )
            IconButton(
                onClick = { onSelectMonth(shiftMonth(1)) },
                modifier = Modifier.testTag("month_next_button")
            ) {
                Icon(Icons.Default.ChevronRight, contentDescription = "Next month", tint = c.brandPrimary)
            }
        }
    }
}

@Composable
fun UpiDisclaimerBanner(modifier: Modifier = Modifier) {
    val c = MitrTheme.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.infoContainer,
        border = BorderStroke(1.dp, c.info.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.Security, contentDescription = null, tint = c.info, modifier = Modifier.size(20.dp))
            Text(
                text = "All wage payments happen directly between Contractor and Labourer via UPI or Cash. LAC never holds wages.",
                style = MaterialTheme.typography.bodySmall,
                color = c.onInfoContainer
            )
        }
    }
}

/**
 * Friendly relative/readable posted timestamp for Guest Problem cards.
 */
fun formatPostedTime(timestamp: AppTimestamp?): String {
    if (timestamp == null) return "Just now"
    val timeMs = timestamp.toDate().time
    val diffMs = (System.currentTimeMillis() - timeMs).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    return when {
        mins < 1L -> "Just now"
        mins < 60L -> "${mins}m ago"
        hours < 24L -> "${hours}h ago"
        days < 7L -> "${days}d ago"
        else -> SimpleDateFormat("dd MMM, h:mm a", Locale.US).format(Date(timeMs))
    }
}

@Composable
fun PrivacyConsentBanner(
    text: String,
    modifier: Modifier = Modifier
) {
    val c = MitrTheme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.accentContainer,
        border = BorderStroke(1.dp, c.brandPrimary.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = c.brandPrimary, modifier = Modifier.size(20.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = c.onAccentContainer
            )
        }
    }
}
