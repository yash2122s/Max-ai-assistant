package com.example.ui.notifications

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.AutoReplyRule
import com.example.ui.components.*
import com.example.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NotificationsScreen(
    onNavigateBack: () -> Unit,
    viewModel: NotificationsViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasNotificationAccess by remember {
        mutableStateOf(NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationAccess = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var triggerKeywordInput by remember { mutableStateOf("") }
    var replyMessageInput by remember { mutableStateOf("") }
    var targetContactInput by remember { mutableStateOf("") }

    LaunchedEffect(uiState.isCreatingRule, uiState.selectedRuleForEdit) {
        if (uiState.isCreatingRule) {
            triggerKeywordInput = ""
            replyMessageInput = ""
            targetContactInput = ""
        } else if (uiState.selectedRuleForEdit != null) {
            val r = uiState.selectedRuleForEdit!!
            triggerKeywordInput = r.triggerKeyword
            replyMessageInput = r.replyMessage
            targetContactInput = r.targetContact ?: ""
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is NotificationsUiEvent.ShowToast -> {
                    Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    MaxScreen(
        title = "Notifications & Auto-Reply",
        eyebrow = "COMMUNICATION ENGINE",
        auroraMode = AuroraMode.SUBTLE,
        scrollable = false,
        onBack = onNavigateBack,
        topBarActions = {
            IconButton(onClick = { viewModel.startCreateRule() }) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Add Rule",
                    tint = MaxSemanticColors.accentCyan
                )
            }
        }
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = MaxDimensions.spaceMd),
            verticalArrangement = Arrangement.spacedBy(MaxDimensions.spaceMd),
            contentPadding = PaddingValues(top = MaxDimensions.spaceSm, bottom = MaxDimensions.spaceXl)
        ) {
            item {
                // MAX WhatsApp AI & Auto-Reply Card
                MaxCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(MaxDimensions.spaceMd)) {
                        Text(
                            text = "MAX WhatsApp Guest AI",
                            style = MaxType.Headline,
                            fontWeight = FontWeight.Bold,
                            color = MaxSemanticColors.textPrimary
                        )
                        Text(
                            text = "Guest protection enabled — owner memories, files, and device controls stay isolated.",
                            style = MaxType.Caption,
                            color = MaxSemanticColors.accentCyan
                        )
                        Spacer(modifier = Modifier.height(MaxDimensions.spaceSm))

                        SwitchRow(
                            title = "Global Notification Auto-Reply",
                            subtitle = "Enable automatic message replies via Notification Listener",
                            isChecked = uiState.isAutoReplyEnabled,
                            onCheckedChange = { viewModel.toggleAutoReply(it) }
                        )

                        HorizontalDivider(color = MaxSemanticColors.border, thickness = MaxStroke.hairline, modifier = Modifier.padding(vertical = MaxDimensions.spaceSm))

                        SwitchRow(
                            title = "WhatsApp Guest AI / Auto-Reply",
                            subtitle = "Respond to incoming WhatsApp & WhatsApp Business messages",
                            isChecked = uiState.isWhatsAppAutoReplyEnabled,
                            onCheckedChange = { viewModel.toggleWhatsAppAutoReply(it) }
                        )

                        if (uiState.isWhatsAppAutoReplyEnabled) {
                            Spacer(modifier = Modifier.height(MaxDimensions.spaceSm))
                            ConversationModeSection(
                                mode = uiState.whatsappConversationMode,
                                onModeChange = { viewModel.setWhatsAppConversationMode(it) }
                            )

                            Spacer(modifier = Modifier.height(MaxDimensions.spaceSm))
                            GuestAiReadinessBanner(
                                hasNotificationAccess = hasNotificationAccess,
                                isGlobalAutoReplyEnabled = uiState.isAutoReplyEnabled,
                                isAiMode = uiState.whatsappConversationMode != "FIXED",
                                mode = uiState.whatsappConversationMode,
                                scope = uiState.whatsappAutoReplyScope,
                                selectedContactsEmpty = uiState.selectedContacts.isEmpty(),
                                hasGeminiApiKey = uiState.hasGeminiApiKey,
                                aiConsentAccepted = uiState.whatsappGuestAiConsentAccepted,
                                everyoneConfirmed = uiState.whatsappGuestEveryoneConfirmed,
                                autoSendEnabled = uiState.isAutoSendWithoutConfirmation,
                                onGrantNotificationAccess = {
                                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                },
                                onEnableGlobalAutoReply = { viewModel.toggleAutoReply(true) },
                                onAcceptConsent = { viewModel.setGuestAiConsentAccepted(true) },
                                onConfirmEveryone = { viewModel.setGuestEveryoneConfirmed(true) },
                                onEnableAutoSend = { viewModel.toggleAutoSendWithoutConfirmation(true) }
                            )

                            Spacer(modifier = Modifier.height(MaxDimensions.spaceSm))
                            WhatsAppAudienceSection(
                                scope = uiState.whatsappAutoReplyScope,
                                mode = uiState.whatsappConversationMode,
                                everyoneConfirmed = uiState.whatsappGuestEveryoneConfirmed,
                                onEveryoneConfirmChange = { viewModel.setGuestEveryoneConfirmed(it) },
                                selectedContacts = uiState.selectedContacts,
                                blockedContacts = uiState.whatsappBlockedContacts,
                                onScopeChange = { viewModel.setWhatsAppAutoReplyScope(it) },
                                onOpenPicker = { viewModel.openContactPicker() },
                                onAddContact = { viewModel.addSelectedContact(it) },
                                onRemoveContact = { viewModel.removeSelectedContact(it) },
                                onAddBlocked = { viewModel.addBlockedContact(it) },
                                onRemoveBlocked = { viewModel.removeBlockedContact(it) }
                            )

                            Spacer(modifier = Modifier.height(MaxDimensions.spaceXs))
                            SwitchRow(
                                title = "Auto-Send Without Confirmation",
                                subtitle = "Submit replies via RemoteInput immediately",
                                isChecked = uiState.isAutoSendWithoutConfirmation,
                                onCheckedChange = { viewModel.toggleAutoSendWithoutConfirmation(it) }
                            )

                            if (uiState.whatsappConversationMode != "FIXED") {
                                HorizontalDivider(color = MaxSemanticColors.border, thickness = MaxStroke.hairline, modifier = Modifier.padding(vertical = MaxDimensions.spaceSm))
                                SwitchRow(
                                    title = "AI Provider Processing Consent",
                                    subtitle = "Allow eligible incoming WhatsApp messages to be sent to Gemini AI",
                                    isChecked = uiState.whatsappGuestAiConsentAccepted,
                                    onCheckedChange = { viewModel.setGuestAiConsentAccepted(it) }
                                )
                                SwitchRow(
                                    title = "Guest Conversation Memory",
                                    subtitle = "Keep isolated last 20 messages per guest (${uiState.whatsappHistoryRetentionHours}h retention)",
                                    isChecked = uiState.whatsappGuestMemoryEnabled,
                                    onCheckedChange = { viewModel.setGuestMemoryEnabled(it) }
                                )
                                SwitchRow(
                                    title = "Exclude Group Chats",
                                    subtitle = "Ignore WhatsApp group conversations (recommended)",
                                    isChecked = uiState.whatsappExcludeGroups,
                                    onCheckedChange = { viewModel.setExcludeGroups(it) }
                                )
                                SwitchRow(
                                    title = "Pause on Owner Manual Reply",
                                    subtitle = "Pause Guest AI for 10 mins when you reply manually",
                                    isChecked = uiState.whatsappPauseOnOwnerReply,
                                    onCheckedChange = { viewModel.setPauseOnOwnerReply(it) }
                                )
                                GuestTuningRow(
                                    batchDelaySeconds = uiState.whatsappBatchDelaySeconds,
                                    hourlyLimit = uiState.whatsappHourlyReplyLimitPerContact,
                                    onBatchDelayChange = { viewModel.setBatchDelaySeconds(it) },
                                    onHourlyLimitChange = { viewModel.setHourlyReplyLimit(it) }
                                )
                            }
                        }

                        HorizontalDivider(color = MaxSemanticColors.border, thickness = MaxStroke.hairline, modifier = Modifier.padding(vertical = MaxDimensions.spaceSm))

                        SwitchRow(
                            title = "AI Fallback Reply (Fixed Mode)",
                            subtitle = "Used only in Fixed mode when no rule matches",
                            isChecked = uiState.isAiFallbackEnabled,
                            onCheckedChange = { viewModel.toggleAiFallback(it) }
                        )
                    }
                }
            }

            item {
                PublicInfoManagerCard(
                    items = uiState.publicInfo,
                    onAdd = { title, content -> viewModel.addPublicInfo(title, content) },
                    onDelete = { id -> viewModel.deletePublicInfo(id) }
                )
            }

            item {
                GuestHistoryAndDiagnosticsCard(
                    conversations = uiState.guestConversations,
                    diagnostics = uiState.guestDiagnostics,
                    onClearConversation = { viewModel.clearGuestConversation(it) },
                    onClearAllConversations = { viewModel.clearAllGuestConversations() },
                    onClearDiagnostics = { viewModel.clearGuestDiagnostics() },
                    onSetCustomInstruction = { key, instr -> viewModel.setGuestCustomInstruction(key, instr) }
                )
            }

            item {
                Text(
                    text = "Keyword Reply Rules (${uiState.rules.size})",
                    style = MaxType.Headline,
                    fontWeight = FontWeight.Bold,
                    color = MaxSemanticColors.textPrimary
                )
            }

            if (uiState.rules.isEmpty()) {
                item {
                    MaxEmptyState(
                        title = "No Custom Rules",
                        message = "Add keyword rules like 'urgent -> I will call in 5 mins' or '*' for a fixed catch-all reply.",
                        icon = Icons.Default.Rule,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                items(uiState.rules, key = { it.id }) { rule ->
                    AutoReplyRuleCard(
                        rule = rule,
                        onToggle = { viewModel.toggleRuleEnabled(rule) },
                        onEdit = { viewModel.startEditRule(rule) },
                        onDelete = { viewModel.deleteRule(rule.id) }
                    )
                }
            }
        }

        if (uiState.isCreatingRule || uiState.selectedRuleForEdit != null) {
            ModalBottomSheet(
                onDismissRequest = { viewModel.dismissEditor() },
                containerColor = MaxSemanticColors.surface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaxDimensions.spaceLg, vertical = MaxDimensions.spaceMd),
                    verticalArrangement = Arrangement.spacedBy(MaxDimensions.spaceMd)
                ) {
                    Text(
                        text = if (uiState.selectedRuleForEdit != null) "Edit Auto-Reply Rule" else "New Auto-Reply Rule",
                        style = MaxType.Headline,
                        fontWeight = FontWeight.Bold,
                        color = MaxSemanticColors.textPrimary
                    )

                    MaxTextField(
                        value = triggerKeywordInput,
                        onValueChange = { triggerKeywordInput = it },
                        label = "Trigger Keyword",
                        placeholder = "e.g. urgent, where, busy",
                        modifier = Modifier.fillMaxWidth()
                    )

                    MaxTextField(
                        value = replyMessageInput,
                        onValueChange = { replyMessageInput = it },
                        label = "Reply Message",
                        placeholder = "e.g. I am in a meeting, will reach out shortly.",
                        modifier = Modifier.fillMaxWidth()
                    )

                    MaxTextField(
                        value = targetContactInput,
                        onValueChange = { targetContactInput = it },
                        label = "Target Contact Filter (Optional)",
                        placeholder = "Leave blank for any contact",
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MaxButton(
                            text = "Cancel",
                            onClick = { viewModel.dismissEditor() },
                            variant = MaxButtonVariant.OUTLINE,
                            modifier = Modifier.padding(end = MaxDimensions.spaceSm)
                        )
                        MaxButton(
                            text = "Save",
                            onClick = {
                                viewModel.saveRule(triggerKeywordInput, replyMessageInput, targetContactInput)
                            },
                            variant = MaxButtonVariant.PRIMARY
                        )
                    }

                    Spacer(modifier = Modifier.height(MaxDimensions.spaceLg))
                }
            }
        }

        if (uiState.isContactPickerOpen) {
            ContactPickerBottomSheet(
                searchQuery = uiState.contactSearchQuery,
                onSearchQueryChange = { viewModel.updateContactSearchQuery(it) },
                availableContacts = uiState.availableDeviceContacts,
                selectedContacts = uiState.selectedContacts,
                onAddContact = { viewModel.addSelectedContact(it) },
                onRemoveContact = { viewModel.removeSelectedContact(it) },
                onDismiss = { viewModel.closeContactPicker() }
            )
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaxType.Body,
                fontWeight = FontWeight.SemiBold,
                color = MaxSemanticColors.textPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaxType.Caption,
                color = MaxSemanticColors.textMuted
            )
        }
        Switch(
            checked = isChecked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MaxSemanticColors.accentCyan,
                uncheckedThumbColor = MaxSemanticColors.textMuted,
                uncheckedTrackColor = MaxSemanticColors.surfaceVariant
            )
        )
    }
}

@Composable
private fun AutoReplyRuleCard(
    rule: AutoReplyRule,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    MaxCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MaxDimensions.spaceMd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaxDimensions.spaceXs)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(MaxDimensions.radiusSm))
                            .background(MaxSemanticColors.accentCyan.copy(alpha = 0.2f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "IF: \"${rule.triggerKeyword}\"",
                            style = MaxType.Caption,
                            fontWeight = FontWeight.Bold,
                            color = MaxSemanticColors.accentCyan
                        )
                    }
                    if (!rule.targetContact.isNullOrBlank()) {
                        Text(
                            text = "@ ${rule.targetContact}",
                            style = MaxType.Caption,
                            color = MaxSemanticColors.primaryRoyal
                        )
                    }
                }

                Spacer(modifier = Modifier.height(MaxDimensions.spaceXs))

                Text(
                    text = "Reply: \"${rule.replyMessage}\"",
                    style = MaxType.Body,
                    color = MaxSemanticColors.textSecondary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit",
                        tint = MaxSemanticColors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete",
                        tint = MaxSemanticColors.destructive.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun GuestAiReadinessBanner(
    hasNotificationAccess: Boolean,
    isGlobalAutoReplyEnabled: Boolean,
    isAiMode: Boolean,
    mode: String,
    scope: String,
    selectedContactsEmpty: Boolean,
    hasGeminiApiKey: Boolean,
    aiConsentAccepted: Boolean,
    everyoneConfirmed: Boolean,
    autoSendEnabled: Boolean,
    onGrantNotificationAccess: () -> Unit,
    onEnableGlobalAutoReply: () -> Unit,
    onAcceptConsent: () -> Unit,
    onConfirmEveryone: () -> Unit,
    onEnableAutoSend: () -> Unit
) {
    val blockers = buildList<Pair<String, (() -> Unit)?>> {
        if (!hasNotificationAccess) {
            add("Android Notification Access is OFF — tap to enable MAX listener" to onGrantNotificationAccess)
        }
        if (!isGlobalAutoReplyEnabled) {
            add("Global Notification Auto-Reply is OFF — tap to enable" to onEnableGlobalAutoReply)
        }
        if (isAiMode && !hasGeminiApiKey) {
            add("Gemini API key is empty — add it in MAX Settings" to null)
        }
        if (isAiMode && !aiConsentAccepted) {
            add("AI Provider Processing Consent is OFF — tap to allow Gemini replies" to onAcceptConsent)
        }
        if (mode == "AI_CONVERSATION" && scope == "ALL" && !everyoneConfirmed) {
            add("Everyone opt-in is OFF — tap to authorize AI replies to unsaved senders" to onConfirmEveryone)
        }
        if (scope == "SELECTED" && selectedContactsEmpty) {
            add("Scope is Selected, but no whitelisted contacts are added" to null)
        }
        if (!autoSendEnabled) {
            add("Auto-Send is OFF (replies wait for confirmation) — tap to auto-send" to onEnableAutoSend)
        }
    }

    val isReady = blockers.isEmpty()
    val bannerColor = if (isReady) MaxSemanticColors.success else MaxSemanticColors.warning
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MaxDimensions.radiusMd))
            .background(bannerColor.copy(alpha = 0.14f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = if (isReady) "Ready — MAX WhatsApp Auto-Reply is active" else "Action Needed (${blockers.size})",
            style = MaxType.Caption,
            fontWeight = FontWeight.Bold,
            color = bannerColor
        )
        blockers.forEach { (message, action) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "• $message",
                    style = MaxType.Caption,
                    color = MaxSemanticColors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (action != null) {
                    TextButton(
                        onClick = action,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("Fix", style = MaxType.Caption, fontWeight = FontWeight.Bold, color = MaxSemanticColors.accentCyan)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationModeSection(
    mode: String,
    onModeChange: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MaxDimensions.radiusMd))
            .background(MaxSemanticColors.surfaceVariant.copy(alpha = 0.45f))
            .padding(12.dp)
    ) {
        Text(
            text = "Conversation Mode",
            style = MaxType.Body,
            fontWeight = FontWeight.Bold,
            color = MaxSemanticColors.textPrimary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AudienceOptionChip("AI Chat", mode == "AI_CONVERSATION", { onModeChange("AI_CONVERSATION") }, Modifier.weight(1f))
            AudienceOptionChip("Fixed", mode == "FIXED", { onModeChange("FIXED") }, Modifier.weight(1f))
            AudienceOptionChip("Hybrid", mode == "HYBRID", { onModeChange("HYBRID") }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun GuestTuningRow(
    batchDelaySeconds: Int,
    hourlyLimit: Int,
    onBatchDelayChange: (Int) -> Unit,
    onHourlyLimitChange: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text("Batch delay: ${batchDelaySeconds}s  •  Hourly limit: $hourlyLimit replies/guest", style = MaxType.Caption, color = MaxSemanticColors.textMuted)
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0, 1, 2, 5).forEach { sec ->
                AudienceOptionChip("${sec}s", batchDelaySeconds == sec, { onBatchDelayChange(sec) }, Modifier.weight(1f))
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(50, 100, 200).forEach { limit ->
                AudienceOptionChip("$limit/hr", hourlyLimit == limit, { onHourlyLimitChange(limit) }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PublicInfoManagerCard(
    items: List<com.example.data.local.GuestPublicInfoEntity>,
    onAdd: (String, String) -> Unit,
    onDelete: (Long) -> Unit
) {
    var titleInput by remember { mutableStateOf("") }
    var contentInput by remember { mutableStateOf("") }
    MaxCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(MaxDimensions.spaceMd)) {
            Text("Information MAX Can Share", style = MaxType.Headline, fontWeight = FontWeight.Bold, color = MaxSemanticColors.textPrimary)
            Text("Only items explicitly listed here can be shared with WhatsApp guests.", style = MaxType.Caption, color = MaxSemanticColors.textMuted)
            Spacer(modifier = Modifier.height(8.dp))
            MaxTextField(value = titleInput, onValueChange = { titleInput = it }, label = "Topic", placeholder = "e.g. GitHub, Portfolio, Availability", modifier = Modifier.fillMaxWidth())
            Spacer(modifier = Modifier.height(6.dp))
            MaxTextField(value = contentInput, onValueChange = { contentInput = it }, label = "Approved Public Details", placeholder = "e.g. github.com/yash2122s", modifier = Modifier.fillMaxWidth())
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = {
                    if (titleInput.isNotBlank() && contentInput.isNotBlank()) {
                        onAdd(titleInput, contentInput)
                        titleInput = ""
                        contentInput = ""
                    }
                }) {
                    Text("Save Public Info", style = MaxType.Caption, fontWeight = FontWeight.Bold, color = MaxSemanticColors.accentCyan)
                }
            }
            items.forEach { entry ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.title, style = MaxType.Caption, fontWeight = FontWeight.Bold, color = MaxSemanticColors.textPrimary)
                        Text(entry.content, style = MaxType.Caption, color = MaxSemanticColors.textSecondary)
                    }
                    IconButton(onClick = { onDelete(entry.id) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete public info", tint = MaxSemanticColors.destructive, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun GuestHistoryAndDiagnosticsCard(
    conversations: List<com.example.data.local.GuestConversationSummary>,
    diagnostics: List<com.example.data.local.GuestReplyDiagnosticEntity>,
    onClearConversation: (String) -> Unit,
    onClearAllConversations: () -> Unit,
    onClearDiagnostics: () -> Unit,
    onSetCustomInstruction: (String, String) -> Unit
) {
    var customContact by remember { mutableStateOf("") }
    var customInstruction by remember { mutableStateOf("") }
    MaxCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(MaxDimensions.spaceMd)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Guest Memory & Diagnostics", style = MaxType.Headline, fontWeight = FontWeight.Bold, color = MaxSemanticColors.textPrimary)
                if (conversations.isNotEmpty()) {
                    TextButton(onClick = onClearAllConversations) {
                        Text("Clear All", style = MaxType.Caption, color = MaxSemanticColors.destructive)
                    }
                }
            }
            if (conversations.isEmpty()) {
                Text("No active guest conversations stored yet.", style = MaxType.Caption, color = MaxSemanticColors.textMuted)
            } else {
                conversations.take(10).forEach { conv ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${conv.senderDisplay} (${conv.messageCount} msgs)", style = MaxType.Caption, fontWeight = FontWeight.SemiBold, color = MaxSemanticColors.textPrimary)
                            Text(conv.packageName, style = MaxType.Caption, color = MaxSemanticColors.textMuted)
                        }
                        TextButton(onClick = { onClearConversation(conv.conversationId) }) {
                            Text("Clear", style = MaxType.Caption, color = MaxSemanticColors.destructive)
                        }
                    }
                }
            }
            HorizontalDivider(color = MaxSemanticColors.border, thickness = MaxStroke.hairline, modifier = Modifier.padding(vertical = 8.dp))
            Text("Per-Contact Custom Instruction", style = MaxType.Caption, fontWeight = FontWeight.Bold, color = MaxSemanticColors.textPrimary)
            Spacer(modifier = Modifier.height(4.dp))
            MaxTextField(value = customContact, onValueChange = { customContact = it }, label = "Contact Name or Number", placeholder = "e.g. Priya", modifier = Modifier.fillMaxWidth())
            Spacer(modifier = Modifier.height(4.dp))
            MaxTextField(value = customInstruction, onValueChange = { customInstruction = it }, label = "Custom Tone / Guidance", placeholder = "e.g. Reply politely in Telugu", modifier = Modifier.fillMaxWidth())
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = {
                    if (customContact.isNotBlank()) {
                        onSetCustomInstruction(customContact, customInstruction)
                        customContact = ""
                        customInstruction = ""
                    }
                }) {
                    Text("Save Instruction", style = MaxType.Caption, color = MaxSemanticColors.accentCyan)
                }
            }
            if (diagnostics.isNotEmpty()) {
                HorizontalDivider(color = MaxSemanticColors.border, thickness = MaxStroke.hairline, modifier = Modifier.padding(vertical = 8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent Reply Diagnostics (${diagnostics.size})", style = MaxType.Caption, fontWeight = FontWeight.Bold, color = MaxSemanticColors.textPrimary)
                    TextButton(onClick = onClearDiagnostics) { Text("Clear", style = MaxType.Caption, color = MaxSemanticColors.textMuted) }
                }
                diagnostics.take(8).forEach { d ->
                    val statusColor = if (d.deliveryStatus == "SUBMITTED_REMOTE_INPUT") MaxSemanticColors.success else MaxSemanticColors.warning
                    Text(
                        "${d.senderDisplay} • ${d.mode} • ${d.deliveryStatus} • ${d.modelName ?: "—"} (${d.latencyMs}ms)${d.errorDetail?.let { " — $it" } ?: ""}",
                        style = MaxType.Caption,
                        color = statusColor,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhatsAppAudienceSection(
    scope: String,
    mode: String,
    everyoneConfirmed: Boolean,
    onEveryoneConfirmChange: (Boolean) -> Unit,
    selectedContacts: Set<String>,
    blockedContacts: Set<String>,
    onScopeChange: (String) -> Unit,
    onOpenPicker: () -> Unit,
    onAddContact: (String) -> Unit,
    onRemoveContact: (String) -> Unit,
    onAddBlocked: (String) -> Unit,
    onRemoveBlocked: (String) -> Unit
) {
    var manualNumberInput by remember { mutableStateOf("") }
    var blockedInput by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MaxDimensions.radiusMd))
            .background(MaxSemanticColors.surfaceVariant.copy(alpha = 0.45f))
            .padding(12.dp)
    ) {
        Text(
            text = "Auto-Reply Audience",
            style = MaxType.Body,
            fontWeight = FontWeight.Bold,
            color = MaxSemanticColors.textPrimary
        )
        Text(
            text = "Choose who receives automatic WhatsApp replies",
            style = MaxType.Caption,
            color = MaxSemanticColors.textMuted
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AudienceOptionChip(
                label = "Everyone",
                selected = scope == "ALL",
                onClick = { onScopeChange("ALL") },
                modifier = Modifier.weight(1f)
            )
            AudienceOptionChip(
                label = "Saved",
                selected = scope == "SAVED_CONTACTS",
                onClick = { onScopeChange("SAVED_CONTACTS") },
                modifier = Modifier.weight(1f)
            )
            AudienceOptionChip(
                label = "Selected (${selectedContacts.size})",
                selected = scope == "SELECTED",
                onClick = { onScopeChange("SELECTED") },
                modifier = Modifier.weight(1f)
            )
        }

        if (scope == "ALL" && mode != "FIXED") {
            Spacer(modifier = Modifier.height(6.dp))
            SwitchRow(
                title = "Authorize AI Replies to Everyone",
                subtitle = "Required opt-in before replying to unsaved WhatsApp senders",
                isChecked = everyoneConfirmed,
                onCheckedChange = onEveryoneConfirmChange
            )
        }

        if (scope == "SELECTED") {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MaxTextField(
                    value = manualNumberInput,
                    onValueChange = { manualNumberInput = it },
                    label = "WhatsApp Number or Name",
                    placeholder = "+919876543210",
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        if (manualNumberInput.isNotBlank()) {
                            onAddContact(manualNumberInput)
                            manualNumberInput = ""
                        }
                    }
                ) {
                    Text(
                        text = "Add",
                        style = MaxType.Caption,
                        fontWeight = FontWeight.Bold,
                        color = MaxSemanticColors.accentCyan
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Whitelisted Contacts",
                    style = MaxType.Caption,
                    fontWeight = FontWeight.SemiBold,
                    color = MaxSemanticColors.textPrimary
                )
                TextButton(
                    onClick = onOpenPicker,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = MaxSemanticColors.accentCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Add Contacts",
                        style = MaxType.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = MaxSemanticColors.accentCyan
                    )
                }
            }

            if (selectedContacts.isEmpty()) {
                Text(
                    text = "No contacts selected yet. Auto-replies are paused until contacts are added to this whitelist.",
                    style = MaxType.Caption,
                    color = MaxSemanticColors.destructive.copy(alpha = 0.9f),
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                ) {
                    selectedContacts.forEach { contact ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(MaxDimensions.radiusSm))
                                .background(MaxSemanticColors.accentCyan.copy(alpha = 0.15f))
                                .padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
                        ) {
                            Text(
                                text = contact,
                                style = MaxType.Caption,
                                fontWeight = FontWeight.Medium,
                                color = MaxSemanticColors.textPrimary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            IconButton(
                                onClick = { onRemoveContact(contact) },
                                modifier = Modifier.size(18.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove $contact",
                                    tint = MaxSemanticColors.textSecondary,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MaxTextField(
                value = blockedInput,
                onValueChange = { blockedInput = it },
                label = "Blocked Contact / Number",
                placeholder = "Never auto-reply to...",
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                if (blockedInput.isNotBlank()) {
                    onAddBlocked(blockedInput)
                    blockedInput = ""
                }
            }) {
                Text("Block", style = MaxType.Caption, fontWeight = FontWeight.Bold, color = MaxSemanticColors.destructive)
            }
        }
        if (blockedContacts.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            ) {
                blockedContacts.forEach { blocked ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(MaxDimensions.radiusSm))
                            .background(MaxSemanticColors.destructive.copy(alpha = 0.15f))
                            .padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
                    ) {
                        Text(blocked, style = MaxType.Caption, color = MaxSemanticColors.textPrimary)
                        IconButton(onClick = { onRemoveBlocked(blocked) }, modifier = Modifier.size(18.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Unblock $blocked", tint = MaxSemanticColors.textSecondary, modifier = Modifier.size(12.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudienceOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(MaxDimensions.radiusSm))
            .background(if (selected) MaxSemanticColors.accentCyan else MaxSemanticColors.surface)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaxType.Caption,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaxSemanticColors.textPrimary else MaxSemanticColors.textSecondary
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactPickerBottomSheet(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    availableContacts: List<com.example.automation.contact.Contact>,
    selectedContacts: Set<String>,
    onAddContact: (String) -> Unit,
    onRemoveContact: (String) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaxSemanticColors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(horizontal = MaxDimensions.spaceLg, vertical = MaxDimensions.spaceMd)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Select WhatsApp Contacts",
                    style = MaxType.Headline,
                    fontWeight = FontWeight.Bold,
                    color = MaxSemanticColors.textPrimary
                )
                TextButton(onClick = onDismiss) {
                    Text("Done", style = MaxType.Body, fontWeight = FontWeight.Bold, color = MaxSemanticColors.accentCyan)
                }
            }

            Spacer(modifier = Modifier.height(MaxDimensions.spaceSm))

            MaxTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                label = "Search Contacts",
                placeholder = "Type name or phone number...",
                modifier = Modifier.fillMaxWidth()
            )

            if (searchQuery.isNotBlank() && availableContacts.none { it.name.equals(searchQuery, true) || it.phoneNumber == searchQuery }) {
                Spacer(modifier = Modifier.height(MaxDimensions.spaceSm))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(MaxDimensions.radiusMd))
                        .background(MaxSemanticColors.surfaceVariant)
                        .clickable { onAddContact(searchQuery.trim()) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Add custom: \"${searchQuery.trim()}\"",
                            style = MaxType.Body,
                            fontWeight = FontWeight.SemiBold,
                            color = MaxSemanticColors.accentCyan
                        )
                        Text(
                            text = "Allow auto-reply to this exact name or number",
                            style = MaxType.Caption,
                            color = MaxSemanticColors.textMuted
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.AddCircle,
                        contentDescription = "Add custom",
                        tint = MaxSemanticColors.accentCyan
                    )
                }
            }

            Spacer(modifier = Modifier.height(MaxDimensions.spaceSm))

            val filtered = remember(searchQuery, availableContacts) {
                if (searchQuery.isBlank()) availableContacts
                else availableContacts.filter {
                    it.name.contains(searchQuery, ignoreCase = true) || it.phoneNumber.contains(searchQuery)
                }
            }

            if (filtered.isEmpty() && searchQuery.isBlank()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No device contacts found",
                        style = MaxType.Body,
                        color = MaxSemanticColors.textMuted
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 32.dp)
                ) {
                    items(filtered, key = { "${it.name}_${it.phoneNumber}" }) { contact ->
                        val isSelected = selectedContacts.any {
                            com.example.automation.contact.ContactResolver.matchesSelectedContact(it, contact.name) ||
                            com.example.automation.contact.ContactResolver.matchesSelectedContact(it, contact.phoneNumber)
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(MaxDimensions.radiusMd))
                                .background(if (isSelected) MaxSemanticColors.accentCyan.copy(alpha = 0.08f) else MaxSemanticColors.surfaceVariant.copy(alpha = 0.35f))
                            .clickable {
                                if (isSelected) {
                                    onRemoveContact(contact.name)
                                    onRemoveContact(contact.phoneNumber)
                                } else {
                                    onAddContact(contact.name)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = contact.name,
                                style = MaxType.Body,
                                fontWeight = FontWeight.SemiBold,
                                color = MaxSemanticColors.textPrimary
                            )
                            Text(
                                text = "${contact.type} • ${contact.phoneNumber}",
                                style = MaxType.Caption,
                                color = MaxSemanticColors.textMuted
                            )
                        }
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    onAddContact(contact.name)
                                } else {
                                    onRemoveContact(contact.name)
                                    onRemoveContact(contact.phoneNumber)
                                }
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaxSemanticColors.accentCyan,
                                checkmarkColor = Color.White
                            )
                        )
                    }
                }
            }
        }
    }
}
}

