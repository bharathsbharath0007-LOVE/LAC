package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.*
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Real-time Contractor <-> Labourer hiring chat sheet.
 * Supports instant messaging via Firestore snapshots, per-message delivery/seen statuses
 * (Sending, Sent, Delivered, Seen, Failed), offline queueing, automatic retries,
 * and 1-tap Accept / Reject for Labourers right inside the thread.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HireChatSheet(
    hire: HireRequest,
    currentUserId: String,
    currentUserRole: UserRole,
    messages: List<HireMessage>,
    isLoading: Boolean,
    isOnline: Boolean,
    isHireActionInFlight: Boolean,
    errorMessage: String?,
    onSendMessage: (String) -> Unit,
    onRetryMessage: (HireMessage) -> Unit,
    onAcceptHire: () -> Unit,
    onRejectHire: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler { onDismiss() }
    val s = LocalStrings.current
    val c = MitrTheme.colors
    var draftText by remember(hire.id) { mutableStateOf("") }
    val listState = rememberLazyListState()

    val isLabourRecipient = hire.labourOwnerUid == currentUserId || currentUserRole == UserRole.LABOUR
    val counterpartName = remember(hire, isLabourRecipient) {
        if (isLabourRecipient) {
            hire.contractorName.ifBlank { "Contractor" }
        } else {
            hire.labourName.ifBlank { "Labourer" }
        }
    }
    val counterpartRoleLabel = if (isLabourRecipient) s.roleContractor else s.roleLabour

    val quickReplies = remember(isLabourRecipient, hire.statusEnum) {
        if (isLabourRecipient) {
            listOf(
                "I accept, see you on site",
                "What is the exact timing?",
                "On my way",
                "Please share full address"
            )
        } else {
            listOf(
                "Work starts at 8:00 AM",
                "Please confirm if you can join",
                "Are you on the way?",
                "Thanks, see you on site"
            )
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        modifier = Modifier.testTag("hire_chat_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isLabourRecipient) Icons.Default.Engineering else Icons.Default.Construction,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = counterpartName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$counterpartRoleLabel • ${hire.jobTitle.ifBlank { hire.siteName }} • ${BharatConstants.formatInr(hire.offeredDailyWage)}/day",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                HireStatusBadge(hire.statusEnum)
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("hire_chat_close_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close chat")
                }
            }

            // 1-tap Accept / Reject action strip inside chat for Labourer on PENDING hire requests
            if (isLabourRecipient && hire.statusEnum == HireStatus.PENDING) {
                Surface(
                    color = SaffronSoft,
                    border = BorderStroke(1.dp, SaffronPrimary.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Hire Request • ${hire.startDate} • ${hire.generalPlace.ifBlank { hire.siteName }}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NavyHeader
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onAcceptHire,
                                enabled = !isHireActionInFlight,
                                colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("chat_accept_hire_button")
                            ) {
                                if (isHireActionInFlight) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(s.accept, fontWeight = FontWeight.Bold)
                                }
                            }
                            OutlinedButton(
                                onClick = onRejectHire,
                                enabled = !isHireActionInFlight,
                                border = BorderStroke(1.dp, AbsentRed),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("chat_reject_hire_button")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = null, tint = AbsentRed, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(s.reject, color = AbsentRed, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Offline banner
            val hasQueuedMessages = remember(messages) {
                messages.any { it.isOptimistic && it.statusEnum == HireMessageStatus.SENDING && it.errorMessage.isNotBlank() }
            }
            if (!isOnline || hasQueuedMessages) {
                Surface(
                    color = c.warningContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag("hire_chat_offline_banner"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.CloudOff, contentDescription = null, tint = c.onWarningContainer, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Offline — messages stay queued and send automatically when internet returns.",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.onWarningContainer,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Error banner
            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    color = c.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag("hire_chat_error_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = c.onErrorContainer, modifier = Modifier.size(18.dp))
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = c.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            HorizontalDivider(color = c.divider, modifier = Modifier.padding(top = 4.dp))

            // Messages List
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    isLoading && messages.isEmpty() -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                            Text(
                                text = "Loading messages...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    messages.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChatBubbleOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "Instant Hiring Chat",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Send a message to $counterpartName. Replies arrive instantly with push notifications.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("hire_chat_messages_list"),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(
                                items = messages,
                                key = { it.clientMessageId.ifBlank { it.id } }
                            ) { msg ->
                                HireMessageBubble(
                                    message = msg,
                                    isMine = msg.senderUid == currentUserId,
                                    onRetry = { onRetryMessage(msg) }
                                )
                            }
                        }
                    }
                }
            }

            // Quick Replies Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickReplies.forEach { chipText ->
                    SuggestionChip(
                        onClick = { onSendMessage(chipText) },
                        label = {
                            Text(
                                text = chipText,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            // Composer
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it.take(1000) },
                        placeholder = { Text("Type a message...", maxLines = 1) },
                        maxLines = 4,
                        shape = RoundedCornerShape(24.dp),
                        colors = mitrTextFieldColors(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                val text = draftText.trim()
                                if (text.isNotBlank()) {
                                    draftText = ""
                                    onSendMessage(text)
                                }
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hire_chat_input_field")
                    )
                    FilledIconButton(
                        onClick = {
                            val text = draftText.trim()
                            if (text.isNotBlank()) {
                                draftText = ""
                                onSendMessage(text)
                            }
                        },
                        enabled = draftText.isNotBlank(),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("hire_chat_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send message"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HireMessageBubble(
    message: HireMessage,
    isMine: Boolean,
    onRetry: () -> Unit
) {
    val c = MitrTheme.colors
    val timeLabel = remember(message.createdAtMs) {
        if (message.createdAtMs <= 0L) "" else {
            runCatching {
                SimpleDateFormat("h:mm a", Locale.getDefault()).format(java.util.Date(message.createdAtMs))
            }.getOrDefault("")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hire_chat_msg_${message.id}"),
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isMine) 18.dp else 4.dp,
                bottomEnd = if (isMine) 4.dp else 18.dp
            ),
            color = when {
                isMine && message.statusEnum == HireMessageStatus.FAILED -> c.errorContainer
                isMine -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            border = if (isMine) null else BorderStroke(1.dp, c.border),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!isMine && message.senderName.isNotBlank()) {
                    Text(
                        text = message.senderName,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = when {
                        isMine && message.statusEnum == HireMessageStatus.FAILED -> c.onErrorContainer
                        isMine -> MaterialTheme.colorScheme.onPrimary
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (timeLabel.isNotBlank()) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = when {
                                isMine && message.statusEnum == HireMessageStatus.FAILED -> c.onErrorContainer.copy(alpha = 0.8f)
                                isMine -> MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.82f)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    if (isMine) {
                        val (statusIcon, statusLabel, tint) = when (message.statusEnum) {
                            HireMessageStatus.SENDING -> Triple(
                                Icons.Default.Schedule,
                                if (message.errorMessage.isNotBlank()) "Queued" else "Sending",
                                MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                            )
                            HireMessageStatus.SENT -> Triple(
                                Icons.Default.Done,
                                "Sent",
                                MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                            )
                            HireMessageStatus.DELIVERED -> Triple(
                                Icons.Default.DoneAll,
                                "Delivered",
                                MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f)
                            )
                            HireMessageStatus.SEEN -> Triple(
                                Icons.Default.DoneAll,
                                "Seen",
                                Color(0xFF90CAF9)
                            )
                            HireMessageStatus.FAILED -> Triple(
                                Icons.Default.ErrorOutline,
                                "Failed",
                                c.error
                            )
                        }
                        Icon(
                            imageVector = statusIcon,
                            contentDescription = statusLabel,
                            tint = tint,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = tint
                        )
                    }
                }
            }
        }

        if (isMine && message.statusEnum == HireMessageStatus.FAILED) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Text(
                    text = message.errorMessage.ifBlank { "Could not send message" },
                    style = MaterialTheme.typography.labelSmall,
                    color = c.error
                )
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("retry_hire_msg_${message.id}")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Retry", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun HireStatusBadge(status: HireStatus) {
    val s = LocalStrings.current
    val (label, color, bg) = when (status) {
        HireStatus.PENDING -> Triple(s.pending, SaffronDark, SaffronLight)
        HireStatus.ACCEPTED -> Triple(s.accepted, IndiaGreenDark, IndiaGreenLight)
        HireStatus.COMPLETED -> Triple(s.completed, NavyHeader, Color(0xFFDCE7FF))
        HireStatus.REJECTED, HireStatus.DECLINED -> Triple(s.rejected, AbsentRed, AbsentRedLight)
    }
    StatusPill(text = label, color = color, bgColor = bg)
}
