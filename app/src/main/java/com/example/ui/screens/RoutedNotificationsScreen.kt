package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.*
import com.example.ui.components.BharatTopHeader
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.StatusPill
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.*

/**
 * PART 4 — ROUTED NOTIFICATION CENTER
 *
 * 5 Tabs: All, Payments, Role, Offers, System.
 * Features: Mark as read, Mark all read, Delete, Clear all, and Notification Settings.
 * Routing rule:
 * - Critical messages (Role change, Labour payment issues) appear on Home AND here.
 * - All other messages (Offers, updates, reminders, receipts, system messages)
 *   appear HERE ONLY.
 */
@Composable
fun RoutedNotificationsScreen(
    notifications: List<AppNotificationItem>,
    preferences: NotificationPreferences,
    isBusy: Boolean = false,
    onMarkRead: (AppNotificationItem) -> Unit,
    onMarkAllRead: () -> Unit,
    onDeleteNotification: (AppNotificationItem) -> Unit,
    onClearAll: () -> Unit,
    onSavePreferences: (NotificationPreferences) -> Unit,
    onNotificationAction: (AppNotificationItem) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }
    val s = LocalStrings.current

    var selectedTab by rememberSaveable { mutableStateOf(NotificationTab.ALL) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }

    val filteredItems = remember(notifications, selectedTab, preferences) {
        NotificationRouter.filterNotifications(notifications, selectedTab, preferences)
    }
    val totalUnread = remember(notifications, preferences) {
        NotificationRouter.filterNotifications(notifications, NotificationTab.ALL, preferences)
            .count { !it.isRead }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .testTag("routed_notifications_screen")
    ) {
        BharatTopHeader(
            title = s.notifications,
            subtitle = if (totalUnread > 0) "$totalUnread unread" else "All caught up",
            navigationIcon = {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("notifications_back")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
            },
            trailingContent = {
                IconButton(
                    onClick = { showSettingsDialog = true },
                    modifier = Modifier.testTag("notif_settings_button")
                ) {
                    Icon(Icons.Default.Tune, contentDescription = "Notification settings", tint = Color.White)
                }
            }
        )

        // 5 Category Tabs: All, Payments, Role, Offers, System
        val c = MitrTheme.colors
        ScrollableTabRow(
            selectedTabIndex = NotificationTab.entries.indexOf(selectedTab),
            edgePadding = 12.dp,
            containerColor = c.surface,
            contentColor = c.brandPrimary
        ) {
            NotificationTab.entries.forEach { tab ->
                val tabUnread = remember(notifications, preferences, tab) {
                    NotificationRouter.filterNotifications(notifications, tab, preferences).count { !it.isRead }
                }
                Tab(
                    selected = selectedTab == tab,
                    onClick = { selectedTab = tab },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = tab.label,
                                fontWeight = if (selectedTab == tab) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                            if (tabUnread > 0) {
                                Badge(
                                    containerColor = c.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ) {
                                    Text(if (tabUnread > 99) "99+" else "$tabUnread", fontSize = 10.sp)
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("notif_tab_${tab.name.lowercase()}")
                )
            }
        }

        // Action Bar: Mark All Read, Refresh, Clear All
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onMarkAllRead,
                enabled = !isBusy && totalUnread > 0,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("notifications_mark_all_read_button")
            ) {
                Icon(Icons.Default.DoneAll, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Mark Read", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = onRefresh,
                enabled = !isBusy,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("notifications_refresh_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh", modifier = Modifier.size(18.dp))
            }
            OutlinedButton(
                onClick = { showClearAllConfirm = true },
                enabled = !isBusy && filteredItems.isNotEmpty(),
                border = BorderStroke(
                    1.dp,
                    if (filteredItems.isNotEmpty()) c.error.copy(alpha = 0.7f) else c.border
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("notifications_clear_all_button")
            ) {
                Icon(
                    Icons.Default.DeleteSweep,
                    contentDescription = null,
                    tint = if (filteredItems.isNotEmpty()) c.error else c.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Clear All",
                    fontSize = 12.sp,
                    color = if (filteredItems.isNotEmpty()) c.error else c.textSecondary,
                    maxLines = 1
                )
            }
        }
        HorizontalDivider(color = c.divider)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (filteredItems.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Default.NotificationsNone,
                        title = "No ${selectedTab.label.lowercase()} notifications",
                        subtitle = if (selectedTab == NotificationTab.ALL) {
                            "Offers, payment updates, role alerts, and system messages will appear here."
                        } else {
                            "Nothing in ${selectedTab.label} right now."
                        }
                    )
                }
            } else {
                items(filteredItems, key = { "${it.sourceCollection}_${it.id}" }) { item ->
                    NotificationItemCard(
                        item = item,
                        onMarkRead = { onMarkRead(item) },
                        onAction = { onNotificationAction(item) },
                        onDelete = { onDeleteNotification(item) }
                    )
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text("Clear all notifications?") },
            text = { Text("This will remove all current notifications from your inbox.") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearAllConfirm = false
                        onClearAll()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MitrTheme.colors.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_clear_all_notifications")
                ) {
                    Text("Clear All", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showSettingsDialog) {
        NotificationSettingsDialog(
            initial = preferences,
            onDismiss = { showSettingsDialog = false },
            onSave = { updated ->
                showSettingsDialog = false
                onSavePreferences(updated)
            }
        )
    }
}

@Composable
private fun NotificationItemCard(
    item: AppNotificationItem,
    onMarkRead: () -> Unit,
    onAction: () -> Unit,
    onDelete: () -> Unit
) {
    val c = MitrTheme.colors
    val (borderAccent, softBg, onSoftBg, icon) = when (item.category) {
        NotificationCategory.PAYMENTS -> NotificationCategoryStyle(c.error, c.errorContainer, c.onErrorContainer, Icons.Default.AccountBalanceWallet)
        NotificationCategory.ROLE -> NotificationCategoryStyle(c.warning, c.warningContainer, c.onWarningContainer, Icons.Default.ManageAccounts)
        NotificationCategory.OFFERS -> NotificationCategoryStyle(c.success, c.successContainer, c.onSuccessContainer, Icons.Default.WorkOutline)
        NotificationCategory.SYSTEM -> NotificationCategoryStyle(c.info, c.infoContainer, c.onInfoContainer, Icons.Default.Info)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (item.isRead) c.surface else c.surfaceVariant,
        border = BorderStroke(
            width = if (item.isRead) 1.dp else 1.5.dp,
            color = if (item.isRead) c.border else borderAccent.copy(alpha = 0.7f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("notif_item_${item.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(softBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = onSoftBg, modifier = Modifier.size(20.dp))
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(text = item.category.label, color = onSoftBg, bgColor = softBg)
                        if (!item.isRead) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(c.error)
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (item.createdAtLabel.isNotBlank()) {
                            Text(
                                text = item.createdAtLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = c.textSecondary
                            )
                        }
                    }
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (item.isRead) FontWeight.SemiBold else FontWeight.Bold,
                        color = c.textPrimary
                    )
                    if (item.body.isNotBlank()) {
                        Text(
                            text = item.body,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (item.actionLabel.isNotBlank()) {
                    Button(
                        onClick = onAction,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.brandAccent,
                            contentColor = c.onBrandAccent
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("notif_action_${item.id}")
                    ) {
                        Text(item.actionLabel, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                }
                if (!item.isRead) {
                    TextButton(
                        onClick = onMarkRead,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("notif_mark_read_${item.id}")
                    ) {
                        Text("Mark read", fontSize = 12.sp)
                    }
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("notif_delete_${item.id}")
                ) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "Delete notification",
                        tint = c.error
                    )
                }
            }
        }
    }
}

private data class NotificationCategoryStyle(
    val borderAccent: Color,
    val softBg: Color,
    val onSoftBg: Color,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

@Composable
private fun NotificationSettingsDialog(
    initial: NotificationPreferences,
    onDismiss: () -> Unit,
    onSave: (NotificationPreferences) -> Unit
) {
    val c = MitrTheme.colors
    var payments by remember { mutableStateOf(initial.paymentsEnabled) }
    var role by remember { mutableStateOf(initial.roleEnabled) }
    var offers by remember { mutableStateOf(initial.offersEnabled) }
    var system by remember { mutableStateOf(initial.systemEnabled) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Notification Settings", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NotifSettingToggle("Labour Payments", "Pending, delayed, failed, or disputed payments", payments) { payments = it }
                NotifSettingToggle("Role Updates", "Role switches and workspace status alerts", role) { role = it }
                NotifSettingToggle("Offers & Work", "Work offers, contact and problem requests", offers) { offers = it }
                NotifSettingToggle("System & Updates", "Receipts, announcements, and app updates", system) { system = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        NotificationPreferences(
                            paymentsEnabled = payments,
                            roleEnabled = role,
                            offersEnabled = offers,
                            systemEnabled = system
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = c.brandAccent, contentColor = c.onBrandAccent),
                modifier = Modifier.testTag("save_notif_settings_button")
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        modifier = Modifier.testTag("notif_settings_dialog")
    )
}

@Composable
private fun NotifSettingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
