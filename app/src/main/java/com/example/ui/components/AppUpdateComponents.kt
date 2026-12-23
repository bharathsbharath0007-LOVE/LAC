package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppRemoteConfig
import com.example.ui.theme.*
import com.example.util.PlayUpdateUiState

@Composable
fun LiveAnnouncementBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SaffronLight,
        border = BorderStroke(1.dp, SaffronPrimary),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("live_announcement_banner")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Campaign,
                contentDescription = "Announcement",
                tint = NavyDark,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = NavyDark,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_announcement_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss announcement",
                    tint = NavyDark,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun FlexibleUpdateReadyBanner(
    playState: PlayUpdateUiState,
    onRestartToInstall: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!playState.isDownloading && !playState.isDownloadedReadyToInstall) return

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = IndiaGreenLight,
        border = BorderStroke(1.dp, IndiaGreen),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("play_flexible_update_banner")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (playState.isDownloadedReadyToInstall) Icons.Default.SystemUpdate else Icons.Default.Downloading,
                    contentDescription = "App update status",
                    tint = IndiaGreenDark
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (playState.isDownloadedReadyToInstall) {
                            "LAC update downloaded"
                        } else {
                            "Downloading update (${playState.downloadProgressPercent}%)..."
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = NavyDark,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (playState.isDownloadedReadyToInstall) {
                            "Restart LAC to finish installing the latest version."
                        } else {
                            "You can keep using LAC while Google Play downloads the update."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                if (playState.isDownloadedReadyToInstall) {
                    Button(
                        onClick = onRestartToInstall,
                        colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("restart_install_update_button")
                    ) {
                        Text("Restart", fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (playState.isDownloading) {
                LinearProgressIndicator(
                    progress = { (playState.downloadProgressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = IndiaGreen
                )
            }
        }
    }
}

@Composable
fun OptionalUpdateBanner(
    config: AppRemoteConfig,
    onUpdateNow: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NavyDark,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("optional_update_banner")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.NewReleases, contentDescription = null, tint = SaffronPrimary)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = config.updateTitle.ifBlank { "New LAC update available" },
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    val subtitle = buildString {
                        if (config.latestVersionName.isNotBlank()) append("v${config.latestVersionName}")
                        if (config.updateNotes.isNotBlank()) {
                            if (isNotEmpty()) append(" • ")
                            append(config.updateNotes)
                        }
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("optional_update_later_button")
                ) {
                    Text("Later", color = Color.White.copy(alpha = 0.8f))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onUpdateNow,
                    colors = ButtonDefaults.buttonColors(containerColor = SaffronPrimary, contentColor = NavyDark),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("optional_update_now_button")
                ) {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Update Now", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}


@Composable
fun ForceUpdateBlockingScreen(
    config: AppRemoteConfig,
    currentVersionName: String,
    onUpdateNow: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp)
            .testTag("force_update_blocking_screen"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(SaffronLight),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = "Update required",
                        tint = NavyDark,
                        modifier = Modifier.size(38.dp)
                    )
                }
                Text(
                    text = config.updateTitle.ifBlank { "Update Required" },
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = config.updateNotes.ifBlank {
                        "A newer version of LAC (v${config.latestVersionName}) is required to continue. Please update from Google Play."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Installed: v$currentVersionName  •  Latest: v${config.latestVersionName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
                Button(
                    onClick = onUpdateNow,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("force_update_now_button")
                ) {
                    Icon(Icons.Default.Shop, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Update on Google Play", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun MaintenanceBlockingScreen(
    message: String,
    onRefresh: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp)
            .testTag("maintenance_blocking_screen"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(NavyDark),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.BuildCircle,
                        contentDescription = "Maintenance",
                        tint = SaffronPrimary,
                        modifier = Modifier.size(40.dp)
                    )
                }
                Text(
                    text = "Quick Maintenance",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = message.ifBlank { "LAC is undergoing quick maintenance. Please check back shortly." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                OutlinedButton(
                    onClick = onRefresh,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("maintenance_refresh_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Check Again", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
