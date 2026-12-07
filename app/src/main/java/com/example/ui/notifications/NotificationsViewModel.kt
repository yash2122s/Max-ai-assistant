package com.example.ui.notifications

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppDatabase
import com.example.data.local.AutoReplyRule
import com.example.data.preferences.SettingsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class NotificationsViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsManager = SettingsManager.getInstance(application)
    private val db = AppDatabase.getDatabase(application)
    private val dao = db.autoReplyRuleDao()
    private val guestDao = db.whatsAppGuestDao()
    private val ownerKey: String get() = com.example.memory.account.MemoryAccountScope.capture().ownerKey

    private val _isAutoReplyEnabled = MutableStateFlow(settingsManager.isAutoReplyEnabled)
    private val _isWhatsAppAutoReplyEnabled = MutableStateFlow(settingsManager.isWhatsAppAutoReplyEnabled)
    private val _isAutoSendWithoutConfirmation = MutableStateFlow(settingsManager.isAutoSendWithoutConfirmation)
    private val _isAiFallbackEnabled = MutableStateFlow(settingsManager.isAiFallbackEnabled)
    private val _quickReplies = MutableStateFlow(settingsManager.quickReplies)
    private val _whatsappAutoReplyScope = MutableStateFlow(settingsManager.whatsappAutoReplyScope)
    private val _selectedContacts = MutableStateFlow(settingsManager.whatsappSelectedContacts)
    private val _whatsappConversationMode = MutableStateFlow(settingsManager.whatsappConversationMode)
    private val _guestAiConsentAccepted = MutableStateFlow(settingsManager.whatsappGuestAiConsentAccepted)
    private val _guestEveryoneConfirmed = MutableStateFlow(settingsManager.whatsappGuestEveryoneConfirmed)
    private val _blockedContacts = MutableStateFlow(settingsManager.whatsappBlockedContacts)
    private val _excludeGroups = MutableStateFlow(settingsManager.whatsappExcludeGroups)
    private val _guestMemoryEnabled = MutableStateFlow(settingsManager.whatsappGuestMemoryEnabled)
    private val _batchDelaySeconds = MutableStateFlow(settingsManager.whatsappBatchDelaySeconds)
    private val _retentionHours = MutableStateFlow(settingsManager.whatsappHistoryRetentionHours)
    private val _hourlyReplyLimit = MutableStateFlow(settingsManager.whatsappHourlyReplyLimitPerContact)
    private val _dailyApiBudget = MutableStateFlow(settingsManager.whatsappDailyGuestApiBudget)
    private val _pauseOnOwnerReply = MutableStateFlow(settingsManager.whatsappPauseOnOwnerReply)
    private val _availableDeviceContacts = MutableStateFlow<List<com.example.automation.contact.Contact>>(emptyList())
    private val _isContactPickerOpen = MutableStateFlow(false)
    private val _contactSearchQuery = MutableStateFlow("")
    private val _isCreatingRule = MutableStateFlow(false)
    private val _selectedRuleForEdit = MutableStateFlow<AutoReplyRule?>(null)

    private val _events = Channel<NotificationsUiEvent>(Channel.BUFFERED)
    val events: Flow<NotificationsUiEvent> = _events.receiveAsFlow()

    private data class NotificationSettingsTuple(
        val isAutoReplyEnabled: Boolean,
        val isWhatsAppAutoReplyEnabled: Boolean,
        val isAutoSendWithoutConfirmation: Boolean,
        val isAiFallbackEnabled: Boolean,
        val quickReplies: String,
        val whatsappAutoReplyScope: String,
        val selectedContacts: Set<String>
    )

    private data class WhatsAppScopeTuple(
        val scope: String,
        val contacts: Set<String>,
        val autoSend: Boolean
    )

    private val _whatsAppScopeFlow = combine(
        _whatsappAutoReplyScope,
        _selectedContacts,
        _isAutoSendWithoutConfirmation
    ) { scope, contacts, autoSend ->
        WhatsAppScopeTuple(scope, contacts, autoSend)
    }

    private val _settingsFlow = combine(
        _isAutoReplyEnabled,
        _isWhatsAppAutoReplyEnabled,
        _isAiFallbackEnabled,
        _quickReplies,
        _whatsAppScopeFlow
    ) { autoReply, waAutoReply, aiFallback, replies, waScope ->
        NotificationSettingsTuple(
            isAutoReplyEnabled = autoReply,
            isWhatsAppAutoReplyEnabled = waAutoReply,
            isAutoSendWithoutConfirmation = waScope.autoSend,
            isAiFallbackEnabled = aiFallback,
            quickReplies = replies,
            whatsappAutoReplyScope = waScope.scope,
            selectedContacts = waScope.contacts
        )
    }

    private data class PickerUiTuple(
        val availableDeviceContacts: List<com.example.automation.contact.Contact>,
        val isContactPickerOpen: Boolean,
        val contactSearchQuery: String
    )

    private val _pickerFlow = combine(
        _availableDeviceContacts,
        _isContactPickerOpen,
        _contactSearchQuery
    ) { contacts, isOpen, query ->
        PickerUiTuple(contacts, isOpen, query)
    }

    private data class GuestConfigTuple(
        val mode: String,
        val consent: Boolean,
        val everyoneConfirmed: Boolean,
        val blocked: Set<String>,
        val excludeGroups: Boolean,
        val memoryEnabled: Boolean,
        val batchDelay: Int,
        val retentionHours: Int,
        val hourlyLimit: Int,
        val dailyBudget: Int,
        val pauseOnOwner: Boolean
    )

    private val _guestConfigFlow = combine(
        combine(_whatsappConversationMode, _guestAiConsentAccepted, _guestEveryoneConfirmed, _blockedContacts, _excludeGroups) { m, c, e, b, g ->
            listOf(m, c, e, b, g)
        },
        combine(_guestMemoryEnabled, _batchDelaySeconds, _retentionHours, _hourlyReplyLimit, _dailyApiBudget) { mem, d, r, h, bud ->
            listOf(mem, d, r, h, bud)
        },
        _pauseOnOwnerReply
    ) { a, b, pause ->
        @Suppress("UNCHECKED_CAST")
        GuestConfigTuple(
            mode = a[0] as String,
            consent = a[1] as Boolean,
            everyoneConfirmed = a[2] as Boolean,
            blocked = a[3] as Set<String>,
            excludeGroups = a[4] as Boolean,
            memoryEnabled = b[0] as Boolean,
            batchDelay = b[1] as Int,
            retentionHours = b[2] as Int,
            hourlyLimit = b[3] as Int,
            dailyBudget = b[4] as Int,
            pauseOnOwner = pause
        )
    }

    private val _guestDataFlow = combine(
        guestDao.observePublicInfo(ownerKey),
        guestDao.observeConversations(ownerKey),
        guestDao.observeDiagnostics(ownerKey)
    ) { info, convs, diags ->
        Triple(info, convs, diags)
    }

    val uiState: StateFlow<NotificationsUiState> = combine(
        combine(_settingsFlow, _pickerFlow, dao.getAllRulesFlow(), _isCreatingRule, _selectedRuleForEdit) { s, p, r, c, e ->
            listOf(s, p, r, c, e)
        },
        _guestConfigFlow,
        _guestDataFlow
    ) { base, gCfg, gData ->
        @Suppress("UNCHECKED_CAST")
        val settings = base[0] as NotificationSettingsTuple
        val picker = base[1] as PickerUiTuple
        val rules = base[2] as List<AutoReplyRule>
        val creating = base[3] as Boolean
        val editRule = base[4] as AutoReplyRule?
        NotificationsUiState(
            isAutoReplyEnabled = settings.isAutoReplyEnabled,
            isWhatsAppAutoReplyEnabled = settings.isWhatsAppAutoReplyEnabled,
            isAutoSendWithoutConfirmation = settings.isAutoSendWithoutConfirmation,
            isAiFallbackEnabled = settings.isAiFallbackEnabled,
            quickReplies = settings.quickReplies,
            whatsappAutoReplyScope = settings.whatsappAutoReplyScope,
            whatsappConversationMode = gCfg.mode,
            whatsappGuestAiConsentAccepted = gCfg.consent,
            whatsappGuestEveryoneConfirmed = gCfg.everyoneConfirmed,
            whatsappBlockedContacts = gCfg.blocked,
            whatsappExcludeGroups = gCfg.excludeGroups,
            whatsappGuestMemoryEnabled = gCfg.memoryEnabled,
            whatsappBatchDelaySeconds = gCfg.batchDelay,
            whatsappHistoryRetentionHours = gCfg.retentionHours,
            whatsappHourlyReplyLimitPerContact = gCfg.hourlyLimit,
            whatsappDailyGuestApiBudget = gCfg.dailyBudget,
            whatsappPauseOnOwnerReply = gCfg.pauseOnOwner,
            hasGeminiApiKey = settingsManager.geminiApiKey.isNotBlank(),
            publicInfo = gData.first,
            guestConversations = gData.second,
            guestDiagnostics = gData.third,
            selectedContacts = settings.selectedContacts,
            availableDeviceContacts = picker.availableDeviceContacts,
            isContactPickerOpen = picker.isContactPickerOpen,
            contactSearchQuery = picker.contactSearchQuery,
            rules = rules,
            isCreatingRule = creating,
            selectedRuleForEdit = editRule,
            isLoading = false
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NotificationsUiState(isLoading = true)
    )

    fun toggleAutoReply(enabled: Boolean) {
        _isAutoReplyEnabled.value = enabled
        settingsManager.isAutoReplyEnabled = enabled
    }

    fun toggleWhatsAppAutoReply(enabled: Boolean) {
        _isWhatsAppAutoReplyEnabled.value = enabled
        settingsManager.isWhatsAppAutoReplyEnabled = enabled
        if (enabled && !_isAutoReplyEnabled.value) {
            _isAutoReplyEnabled.value = true
            settingsManager.isAutoReplyEnabled = true
        }
    }

    fun toggleAutoSendWithoutConfirmation(enabled: Boolean) {
        _isAutoSendWithoutConfirmation.value = enabled
        settingsManager.isAutoSendWithoutConfirmation = enabled
    }

    fun setWhatsAppAutoReplyScope(scope: String) {
        _whatsappAutoReplyScope.value = scope
        settingsManager.whatsappAutoReplyScope = scope
    }

    fun setWhatsAppConversationMode(mode: String) {
        _whatsappConversationMode.value = mode
        settingsManager.whatsappConversationMode = mode
    }

    fun setGuestAiConsentAccepted(accepted: Boolean) {
        _guestAiConsentAccepted.value = accepted
        settingsManager.whatsappGuestAiConsentAccepted = accepted
    }

    fun setGuestEveryoneConfirmed(confirmed: Boolean) {
        _guestEveryoneConfirmed.value = confirmed
        settingsManager.whatsappGuestEveryoneConfirmed = confirmed
    }

    fun setExcludeGroups(exclude: Boolean) {
        _excludeGroups.value = exclude
        settingsManager.whatsappExcludeGroups = exclude
    }

    fun setGuestMemoryEnabled(enabled: Boolean) {
        _guestMemoryEnabled.value = enabled
        settingsManager.whatsappGuestMemoryEnabled = enabled
    }

    fun setBatchDelaySeconds(seconds: Int) {
        val clamped = seconds.coerceIn(0, 5)
        _batchDelaySeconds.value = clamped
        settingsManager.whatsappBatchDelaySeconds = clamped
    }

    fun setHistoryRetentionHours(hours: Int) {
        val clamped = hours.coerceIn(1, 720)
        _retentionHours.value = clamped
        settingsManager.whatsappHistoryRetentionHours = clamped
    }

    fun setHourlyReplyLimit(limit: Int) {
        val clamped = limit.coerceIn(1, 1000)
        _hourlyReplyLimit.value = clamped
        settingsManager.whatsappHourlyReplyLimitPerContact = clamped
    }

    fun setDailyApiBudget(budget: Int) {
        val clamped = budget.coerceIn(1, 10000)
        _dailyApiBudget.value = clamped
        settingsManager.whatsappDailyGuestApiBudget = clamped
    }

    fun setPauseOnOwnerReply(pause: Boolean) {
        _pauseOnOwnerReply.value = pause
        settingsManager.whatsappPauseOnOwnerReply = pause
    }

    fun addBlockedContact(contact: String) {
        val trimmed = contact.trim()
        if (trimmed.isBlank()) return
        val next = _blockedContacts.value.toMutableSet().apply { add(trimmed) }
        _blockedContacts.value = next
        settingsManager.whatsappBlockedContacts = next
    }

    fun removeBlockedContact(contact: String) {
        val next = _blockedContacts.value.toMutableSet().apply { remove(contact.trim()) }
        _blockedContacts.value = next
        settingsManager.whatsappBlockedContacts = next
    }

    fun setGuestCustomInstruction(contactKey: String, instruction: String) {
        settingsManager.setGuestCustomInstruction(contactKey, instruction)
        viewModelScope.launch { _events.send(NotificationsUiEvent.ShowToast("Custom instruction updated")) }
    }

    fun addPublicInfo(title: String, content: String) {
        if (title.isBlank() || content.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            guestDao.upsertPublicInfo(
                com.example.data.local.GuestPublicInfoEntity(
                    ownerKey = ownerKey,
                    title = title.trim(),
                    content = content.trim(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            _events.send(NotificationsUiEvent.ShowToast("Public info saved"))
        }
    }

    fun deletePublicInfo(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            guestDao.deletePublicInfo(ownerKey, id)
        }
    }

    fun clearGuestConversation(conversationId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            guestDao.clearConversation(ownerKey, conversationId)
            com.example.features.whatsapp.GuestConversationCoordinator.resumeConversation(conversationId)
            _events.send(NotificationsUiEvent.ShowToast("Guest conversation cleared"))
        }
    }

    fun clearAllGuestConversations() {
        viewModelScope.launch(Dispatchers.IO) {
            guestDao.clearAllConversations(ownerKey)
            _events.send(NotificationsUiEvent.ShowToast("All guest histories cleared"))
        }
    }

    fun clearGuestDiagnostics() {
        viewModelScope.launch(Dispatchers.IO) {
            guestDao.clearDiagnostics(ownerKey)
        }
    }

    fun addSelectedContact(contact: String) {
        val trimmed = contact.trim()
        if (trimmed.isBlank()) return
        val current = _selectedContacts.value.toMutableSet()
        if (current.add(trimmed)) {
            _selectedContacts.value = current
            settingsManager.whatsappSelectedContacts = current
        }
    }

    fun removeSelectedContact(contact: String) {
        val current = _selectedContacts.value.toMutableSet()
        if (current.remove(contact.trim())) {
            _selectedContacts.value = current
            settingsManager.whatsappSelectedContacts = current
        }
    }

    fun openContactPicker() {
        _isContactPickerOpen.value = true
        _contactSearchQuery.value = ""
        viewModelScope.launch(Dispatchers.IO) {
            val contacts = com.example.automation.contact.ContactResolver.getDeviceContacts(getApplication())
            _availableDeviceContacts.value = contacts
        }
    }

    fun closeContactPicker() {
        _isContactPickerOpen.value = false
        _contactSearchQuery.value = ""
    }

    fun updateContactSearchQuery(query: String) {
        _contactSearchQuery.value = query
    }

    fun toggleAiFallback(enabled: Boolean) {
        _isAiFallbackEnabled.value = enabled
        settingsManager.isAiFallbackEnabled = enabled
    }

    fun updateQuickReplies(replies: String) {
        _quickReplies.value = replies
        settingsManager.quickReplies = replies
    }

    fun startCreateRule() {
        _isCreatingRule.value = true
        _selectedRuleForEdit.value = null
    }

    fun startEditRule(rule: AutoReplyRule) {
        _selectedRuleForEdit.value = rule
        _isCreatingRule.value = false
    }

    fun dismissEditor() {
        _isCreatingRule.value = false
        _selectedRuleForEdit.value = null
    }

    fun saveRule(triggerKeyword: String, replyMessage: String, targetContact: String? = null) {
        if (triggerKeyword.isBlank() || replyMessage.isBlank()) {
            viewModelScope.launch { _events.send(NotificationsUiEvent.ShowToast("Keyword and reply message are required")) }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val current = _selectedRuleForEdit.value
            if (current != null) {
                val updated = current.copy(
                    triggerKeyword = triggerKeyword.trim(),
                    replyMessage = replyMessage.trim(),
                    targetContact = targetContact?.ifBlank { null }
                )
                dao.insertRule(updated)
            } else {
                val newRule = AutoReplyRule(
                    triggerKeyword = triggerKeyword.trim(),
                    replyMessage = replyMessage.trim(),
                    targetContact = targetContact?.ifBlank { null },
                    enabled = true
                )
                dao.insertRule(newRule)
            }
            dismissEditor()
            _events.send(NotificationsUiEvent.ShowToast("Auto-reply rule saved"))
        }
    }

    fun toggleRuleEnabled(rule: AutoReplyRule) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = rule.copy(enabled = !rule.enabled)
            dao.insertRule(updated)
        }
    }

    fun deleteRule(id: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteRuleById(id)
            _events.send(NotificationsUiEvent.ShowToast("Rule deleted"))
        }
    }
}
