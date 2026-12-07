package com.example.ui.notifications

import com.example.data.local.AutoReplyRule
import com.example.data.local.GuestConversationSummary
import com.example.data.local.GuestPublicInfoEntity
import com.example.data.local.GuestReplyDiagnosticEntity

data class NotificationsUiState(
    val isAutoReplyEnabled: Boolean = false,
    val isWhatsAppAutoReplyEnabled: Boolean = false,
    val isAutoSendWithoutConfirmation: Boolean = false,
    val isAiFallbackEnabled: Boolean = true,
    val quickReplies: String = "Yes,No,Can't talk now,Call you later",
    val whatsappAutoReplyScope: String = "ALL", // "ALL", "SAVED_CONTACTS", or "SELECTED"
    val whatsappConversationMode: String = "FIXED", // "FIXED", "AI_CONVERSATION", or "HYBRID"
    val whatsappGuestAiConsentAccepted: Boolean = false,
    val whatsappGuestEveryoneConfirmed: Boolean = false,
    val whatsappBlockedContacts: Set<String> = emptySet(),
    val whatsappExcludeGroups: Boolean = true,
    val whatsappGuestMemoryEnabled: Boolean = true,
    val whatsappBatchDelaySeconds: Int = 1,
    val whatsappHistoryRetentionHours: Int = 72,
    val whatsappHourlyReplyLimitPerContact: Int = 100,
    val whatsappDailyGuestApiBudget: Int = 500,
    val whatsappPauseOnOwnerReply: Boolean = true,
    val hasGeminiApiKey: Boolean = false,
    val publicInfo: List<GuestPublicInfoEntity> = emptyList(),
    val guestConversations: List<GuestConversationSummary> = emptyList(),
    val guestDiagnostics: List<GuestReplyDiagnosticEntity> = emptyList(),
    val selectedContacts: Set<String> = emptySet(),
    val availableDeviceContacts: List<com.example.automation.contact.Contact> = emptyList(),
    val isContactPickerOpen: Boolean = false,
    val contactSearchQuery: String = "",
    val rules: List<AutoReplyRule> = emptyList(),
    val isCreatingRule: Boolean = false,
    val selectedRuleForEdit: AutoReplyRule? = null,
    val isLoading: Boolean = false
)

sealed interface NotificationsUiEvent {
    data class ShowToast(val message: String) : NotificationsUiEvent
}
