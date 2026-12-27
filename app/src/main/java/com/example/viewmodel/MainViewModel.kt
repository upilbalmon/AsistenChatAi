package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AsistenChatApplication
import com.example.data.AiApiClient
import com.example.data.ChatMessageEntity
import com.example.data.ChatThread
import com.example.data.QuestionInsightLogEntity
import com.example.data.QuestionInsightRepository
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileRepository
import com.example.data.SecureKeyStore
import com.example.model.AiModelOption
import com.example.model.AiProvider
import com.example.model.AiWritingAction
import com.example.model.AppSettings
import com.example.model.DeliveryStatus
import com.example.model.InsightsSummary
import com.example.model.ProfileMatchResult
import com.example.model.ProfileQuestion
import com.example.model.ReplyProfile
import com.example.model.WizardChoiceRecord
import com.example.service.ChatNotificationFilter
import com.example.service.WhatsAppLaunchHelper
import com.example.service.WhatsAppNotificationListenerService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ModelFetchUiState(
    val isLoading: Boolean = false,
    val provider: AiProvider = AiProvider.UNKNOWN,
    val models: List<AiModelOption> = emptyList(),
    val message: String? = null,
    val isError: Boolean = false
)

data class ApiKeyTestUiState(
    val isTesting: Boolean = false,
    val isSuccess: Boolean = false,
    val message: String? = null
)

data class ComposerState(
    val text: String = "",
    val isGeneratingAi: Boolean = false,
    val aiError: String? = null,
    val lastAiAction: AiWritingAction? = null,
    val lastAiLabel: String? = null,
    val lastAiProviderLabel: String? = null,
    val usedBackupKey: Boolean = false,
    val originalTextBeforeAi: String? = null,
    val hasAiDraftApplied: Boolean = false,
    val isTemplateDraft: Boolean = false,
    val templateDraftText: String? = null,
    val isPolishedFromTemplate: Boolean = false,
    val isSending: Boolean = false,
    val lastProfileId: String? = null,
    val lastProfileName: String? = null,
    val lastProfileAnswers: Map<Int, String> = emptyMap(),
    val dualDrafts: com.example.model.DualDrafts? = null,
    val selectedDraftVariant: String? = null,
    val lastComplexAnalysis: com.example.model.ComplexMessageAnalysis? = null,
    val lastRequestAnswers: Map<Int, String> = emptyMap(),
    val lastConflictSolutions: Map<Int, String> = emptyMap(),
    val lastRequestedDualDraft: Boolean = false,
    val sendFailedMessage: String? = null,
    val sendFailedRecipientName: String? = null,
    val sendFailedText: String? = null,
    val lastWizardQuestions: List<ProfileQuestion> = emptyList(),
    val lastSelectedMultiOptions: Map<Int, List<String>> = emptyMap(),
    val lastTemplateLines: List<String> = emptyList(),
    val lastDraftSnapshot: String? = null,
    val hasManualDraftEdit: Boolean = false,
    val lastWizardStatus: String = "",
    val initialDraftSource: String? = null,
    val initialDraftSnapshot: String? = null
)

data class GitHubProfileSyncUiState(
    val repoInput: String = "",
    val branchInput: String = "",
    val hasSavedToken: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncSummary: String = "",
    val lastSyncTimestamp: Long = 0L,
    val errorMessage: String? = null,
    val successMessage: String? = null
)

data class ComplexAnalysisUiState(
    val isAnalyzing: Boolean = false,
    val isCheckingConflicts: Boolean = false,
    val analysis: com.example.model.ComplexMessageAnalysis? = null,
    val conflicts: List<com.example.model.ConstraintConflict> = emptyList(),
    val errorMessage: String? = null
)

data class NewChatState(
    val phoneInput: String = "",
    val pickedContactName: String? = null,
    val selectedPackage: String = ChatNotificationFilter.PKG_WHATSAPP,
    val composer: ComposerState = ComposerState()
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as AsistenChatApplication).container
    private val prefsRepo = container.preferencesRepository
    private val profileRepo = container.replyProfileRepository
    private val secureKeyStore = container.secureKeyStore
    private val gitHubSyncClient = container.gitHubProfileSyncClient
    private val chatRepo = container.chatRepository
    private val aiApiClient = container.aiApiClient
    private val aiAssistantService = container.aiAssistantService
    private val replyActionStore = container.replyActionStore
    private val insightRepo = container.questionInsightRepository

    val settings: StateFlow<AppSettings> = prefsRepo.settings
    val replyProfiles: StateFlow<List<ReplyProfile>> = profileRepo.profiles
    val contactProfileSelections: StateFlow<Map<String, String>> = profileRepo.contactSelections
    val contactGreetings: StateFlow<Map<String, String>> = profileRepo.contactGreetings
    val contactSalutations: StateFlow<Map<String, String>> = profileRepo.contactSalutations
    val isKeystoreEncrypted: Boolean get() = prefsRepo.isKeystoreEncrypted

    val insightLogs: StateFlow<List<QuestionInsightLogEntity>> = insightRepo.allLogs.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val insightsSummary: StateFlow<InsightsSummary> = combine(
        insightLogs,
        replyProfiles
    ) { logs, profiles ->
        QuestionInsightRepository.buildInsightsSummary(logs, profiles)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = InsightsSummary()
    )

    private val _isNotificationAccessGranted = MutableStateFlow(
        WhatsAppNotificationListenerService.isNotificationAccessGranted(application)
    )
    val isNotificationAccessGranted: StateFlow<Boolean> = _isNotificationAccessGranted.asStateFlow()

    val isServiceConnected: StateFlow<Boolean> = WhatsAppNotificationListenerService.isConnected

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val allThreads: StateFlow<List<ChatThread>> = chatRepo.threads.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val filteredThreads: StateFlow<List<ChatThread>> = combine(allThreads, _searchQuery) { list, q ->
        val query = q.trim().lowercase()
        if (query.isEmpty()) list
        else list.filter { thread ->
            thread.senderName.lowercase().contains(query) ||
                thread.lastMessageText.lowercase().contains(query) ||
                thread.appShortLabel.lowercase().contains(query)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _activeContactKey = MutableStateFlow<String?>(null)
    val activeContactKey: StateFlow<String?> = _activeContactKey.asStateFlow()

    val activeThread: StateFlow<ChatThread?> = combine(allThreads, _activeContactKey) { threads, key ->
        if (key == null) null else threads.firstOrNull { it.contactKey == key }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = null
    )

    val activeMessages: StateFlow<List<ChatMessageEntity>> = _activeContactKey
        .flatMapLatest { key ->
            if (key == null) flowOf(emptyList()) else chatRepo.messagesForContact(key)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val activeContactProfileSelection: StateFlow<String> = combine(
        _activeContactKey,
        contactProfileSelections
    ) { key, selections ->
        if (key == null) ReplyProfileRepository.PROFILE_AUTO
        else selections[key] ?: ReplyProfileRepository.PROFILE_AUTO
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ReplyProfileRepository.PROFILE_AUTO
    )

    val activeContactGreeting: StateFlow<String> = combine(
        _activeContactKey,
        contactGreetings
    ) { key, greetings ->
        if (key == null) ReplyProfileRepository.DEFAULT_GREETING
        else greetings[key]?.trim().takeIf { !it.isNullOrBlank() } ?: ReplyProfileRepository.DEFAULT_GREETING
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ReplyProfileRepository.DEFAULT_GREETING
    )

    val activeHasExplicitGreeting: StateFlow<Boolean> = combine(
        _activeContactKey,
        contactGreetings
    ) { key, greetings ->
        key != null && !greetings[key].isNullOrBlank()
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = false
    )

    val activeHasIncomingSalam: StateFlow<Boolean> = combine(
        _activeContactKey,
        activeMessages
    ) { key, messages ->
        if (key == null) false
        else ReplyProfileRepository.containsIncomingSalam(messages.lastOrNull { !it.isOutgoing }?.text)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = false
    )

    val activeContactSalutation: StateFlow<String> = combine(
        _activeContactKey,
        contactSalutations,
        activeMessages
    ) { key, salutations, messages ->
        if (key == null) ReplyProfileRepository.DEFAULT_SALUTATION
        else {
            val lastIncoming = messages.lastOrNull { !it.isOutgoing }?.text
            ReplyProfileRepository.resolveEffectiveSalutation(salutations[key], lastIncoming)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ReplyProfileRepository.DEFAULT_SALUTATION
    )

    val activeAutoProfileMatch: StateFlow<ProfileMatchResult> = combine(
        replyProfiles,
        activeMessages
    ) { profiles, messages ->
        ReplyProfileMatcher.matchAutomatically(profiles, messages)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ProfileMatchResult.NoMatch
    )

    private val _composerState = MutableStateFlow(ComposerState())
    val composerState: StateFlow<ComposerState> = _composerState.asStateFlow()

    private val _newChatState = MutableStateFlow(NewChatState())
    val newChatState: StateFlow<NewChatState> = _newChatState.asStateFlow()

    private val _modelFetchState = MutableStateFlow(ModelFetchUiState())
    val modelFetchState: StateFlow<ModelFetchUiState> = _modelFetchState.asStateFlow()

    private val _backupModelFetchState = MutableStateFlow(ModelFetchUiState())
    val backupModelFetchState: StateFlow<ModelFetchUiState> = _backupModelFetchState.asStateFlow()

    private val _primaryTestState = MutableStateFlow(ApiKeyTestUiState())
    val primaryTestState: StateFlow<ApiKeyTestUiState> = _primaryTestState.asStateFlow()

    private val _backupTestState = MutableStateFlow(ApiKeyTestUiState())
    val backupTestState: StateFlow<ApiKeyTestUiState> = _backupTestState.asStateFlow()

    private val _githubSyncState = MutableStateFlow(
        GitHubProfileSyncUiState(
            repoInput = profileRepo.getGitHubRepoInput(),
            branchInput = profileRepo.getGitHubBranchInput(),
            hasSavedToken = secureKeyStore.hasGitHubToken(),
            lastSyncSummary = profileRepo.getLastGitHubSyncSummary(),
            lastSyncTimestamp = profileRepo.getLastGitHubSyncTimestamp()
        )
    )
    val githubSyncState: StateFlow<GitHubProfileSyncUiState> = _githubSyncState.asStateFlow()

    private val _complexAnalysisState = MutableStateFlow(ComplexAnalysisUiState())
    val complexAnalysisState: StateFlow<ComplexAnalysisUiState> = _complexAnalysisState.asStateFlow()

    private val _wizardState = MutableStateFlow(com.example.model.ProfileWizardState())
    val wizardState: StateFlow<com.example.model.ProfileWizardState> = _wizardState.asStateFlow()

    private var primaryTestJob: Job? = null
    private var backupTestJob: Job? = null

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _pendingSalutationConfirm = MutableStateFlow<String?>(null)
    val pendingSalutationConfirm: StateFlow<String?> = _pendingSalutationConfirm.asStateFlow()

    private val _isImportingHistory = MutableStateFlow(false)
    val isImportingHistory: StateFlow<Boolean> = _isImportingHistory.asStateFlow()

    init {
        viewModelScope.launch {
            chatRepo.mergedContactEvents.collect { (oldKey, targetKey) ->
                if (_activeContactKey.value == oldKey) {
                    _activeContactKey.value = targetKey
                }
            }
        }
    }

    fun onAppResumed() {
        _isNotificationAccessGranted.value =
            WhatsAppNotificationListenerService.isNotificationAccessGranted(getApplication())
        viewModelScope.launch {
            chatRepo.pruneOldMessages()
            insightRepo.pruneExpiredLogs()
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun openChat(contactKey: String) {
        _activeContactKey.value = contactKey
        _composerState.value = ComposerState()
        _complexAnalysisState.value = ComplexAnalysisUiState()
        _wizardState.value = com.example.model.ProfileWizardState()
        _pendingSalutationConfirm.value = null
        viewModelScope.launch {
            chatRepo.markContactRead(contactKey)
        }
    }

    fun closeChat() {
        _activeContactKey.value = null
        _composerState.value = ComposerState()
        _complexAnalysisState.value = ComplexAnalysisUiState()
        _wizardState.value = com.example.model.ProfileWizardState()
        _pendingSalutationConfirm.value = null
    }

    fun updateComposerText(newText: String) {
        val current = _composerState.value
        val edited = when {
            current.lastDraftSnapshot != null -> newText != current.lastDraftSnapshot
            else -> current.hasManualDraftEdit || newText.isNotEmpty()
        }
        _composerState.value = current.copy(
            text = newText,
            aiError = null,
            hasManualDraftEdit = edited
        )
    }

    fun clearComposerText() {
        _composerState.value = ComposerState()
        _pendingSalutationConfirm.value = null
    }

    fun selectDualDraftVariant(variant: String) {
        val current = _composerState.value
        val dual = current.dualDrafts ?: return
        val nextText = if (variant == "tegas") dual.firm else dual.soft
        _composerState.value = current.copy(
            text = nextText,
            selectedDraftVariant = variant,
            aiError = null,
            lastDraftSnapshot = nextText,
            hasManualDraftEdit = false,
            initialDraftSnapshot = nextText
        )
    }

    fun restoreOriginalTextBeforeAi() {
        val current = _composerState.value
        if (current.isPolishedFromTemplate && current.templateDraftText != null) {
            _composerState.value = current.copy(
                text = current.templateDraftText,
                hasAiDraftApplied = false,
                isTemplateDraft = true,
                isPolishedFromTemplate = false,
                lastAiLabel = "Templat",
                lastAiProviderLabel = "Lokal (Tanpa AI)",
                usedBackupKey = false,
                dualDrafts = null,
                selectedDraftVariant = null,
                aiError = null,
                lastDraftSnapshot = current.templateDraftText,
                hasManualDraftEdit = false,
                initialDraftSource = QuestionInsightRepository.DRAFT_SOURCE_TEMPLATE,
                initialDraftSnapshot = current.templateDraftText
            )
            return
        }
        val original = current.originalTextBeforeAi
        if (current.isTemplateDraft) {
            _composerState.value = current.copy(
                text = original.orEmpty(),
                hasAiDraftApplied = false,
                isTemplateDraft = false,
                templateDraftText = null,
                isPolishedFromTemplate = false,
                originalTextBeforeAi = null,
                lastAiAction = null,
                lastAiLabel = null,
                lastAiProviderLabel = null,
                usedBackupKey = false,
                dualDrafts = null,
                selectedDraftVariant = null,
                aiError = null,
                lastSelectedMultiOptions = emptyMap(),
                lastTemplateLines = emptyList(),
                lastDraftSnapshot = null,
                hasManualDraftEdit = original.orEmpty().isNotEmpty(),
                lastWizardStatus = "",
                initialDraftSource = null,
                initialDraftSnapshot = null
            )
            return
        }
        if (original == null) return
        _composerState.value = current.copy(
            text = original,
            hasAiDraftApplied = false,
            isTemplateDraft = false,
            templateDraftText = null,
            isPolishedFromTemplate = false,
            originalTextBeforeAi = null,
            lastAiLabel = null,
            lastAiProviderLabel = null,
            usedBackupKey = false,
            dualDrafts = null,
            selectedDraftVariant = null,
            aiError = null,
            lastSelectedMultiOptions = emptyMap(),
            lastTemplateLines = emptyList(),
            lastDraftSnapshot = null,
            hasManualDraftEdit = original.isNotEmpty(),
            lastWizardStatus = "",
            initialDraftSource = null,
            initialDraftSnapshot = null
        )
    }

    fun applyTemplateDraft(submission: com.example.model.ProfileWizardSubmission) {
        val statusQuestion = submission.wizardQuestions.firstOrNull()
            ?: submission.profile.questions.firstOrNull()
        val statusAnswer = statusQuestion?.let { submission.profileAnswers[it.number] }.orEmpty()
        val templateLines = submission.profile.findTemplateLines(statusAnswer)
        if (templateLines == null) {
            runAiAction(
                action = submission.action,
                activeProfile = submission.profile,
                profileAnswers = submission.profileAnswers,
                complexAnalysis = submission.complexAnalysis,
                requestAnswers = submission.requestAnswers,
                conflictSolutions = emptyMap(),
                requestDualDraft = submission.wantDualDraft,
                wizardQuestions = submission.wizardQuestions
            )
            return
        }

        val activeGreeting = threadKeyGreeting()
        val activeSalutation = threadKeySalutation()
        val questionsForRender = submission.wizardQuestions.ifEmpty {
            val firstQ = submission.profile.questions.firstOrNull()
            val branch = submission.profile.findBranchQuestions(statusAnswer)
            if (firstQ != null && branch != null) {
                val seen = mutableSetOf<Int>()
                val unique = branch.all { q -> q.number > firstQ.number && seen.add(q.number) }
                val anchored = if (unique) branch else branch.mapIndexed { idx, q ->
                    q.copy(number = firstQ.number + 1 + idx)
                }
                listOf(firstQ) + anchored
            } else {
                submission.profile.questions
            }
        }
        val rendered = com.example.service.TemplateDraftRenderer.render(
            templateLines = templateLines,
            answers = submission.profileAnswers,
            greeting = activeGreeting,
            multiSelections = submission.selectedMultiOptions,
            questions = questionsForRender,
            salutation = activeSalutation
        )
        if (rendered.isBlank()) {
            if (settings.value.hasAnyApiConfigured) {
                runAiAction(
                    action = submission.action,
                    activeProfile = submission.profile,
                    profileAnswers = submission.profileAnswers,
                    complexAnalysis = submission.complexAnalysis,
                    requestAnswers = submission.requestAnswers,
                    conflictSolutions = emptyMap(),
                    requestDualDraft = submission.wantDualDraft,
                    wizardQuestions = submission.wizardQuestions
                )
            } else {
                _toastMessage.value = "Templat menghasilkan teks kosong karena semua baris jawabannya dilewati."
            }
            return
        }

        val current = _composerState.value
        val savedOriginal = when {
            (current.hasAiDraftApplied || current.isTemplateDraft) && current.originalTextBeforeAi != null ->
                current.originalTextBeforeAi
            else -> current.text
        }

        _composerState.value = current.copy(
            text = rendered,
            isGeneratingAi = false,
            aiError = null,
            lastAiAction = AiWritingAction.GenerateReply,
            lastAiLabel = "Templat · $statusAnswer",
            lastAiProviderLabel = "Lokal (Tanpa AI)",
            usedBackupKey = false,
            originalTextBeforeAi = savedOriginal,
            hasAiDraftApplied = false,
            isTemplateDraft = true,
            templateDraftText = rendered,
            isPolishedFromTemplate = false,
            lastProfileId = submission.profile.id,
            lastProfileName = submission.profile.name,
            lastProfileAnswers = submission.profileAnswers,
            dualDrafts = null,
            selectedDraftVariant = null,
            lastComplexAnalysis = submission.complexAnalysis,
            lastRequestAnswers = submission.requestAnswers,
            lastConflictSolutions = emptyMap(),
            lastRequestedDualDraft = submission.wantDualDraft,
            lastWizardQuestions = questionsForRender,
            lastSelectedMultiOptions = submission.selectedMultiOptions,
            lastTemplateLines = templateLines,
            lastDraftSnapshot = rendered,
            hasManualDraftEdit = false,
            lastWizardStatus = statusAnswer,
            initialDraftSource = QuestionInsightRepository.DRAFT_SOURCE_TEMPLATE,
            initialDraftSnapshot = rendered
        )
    }

    fun polishTemplateDraftWithAi() {
        val current = _composerState.value
        val currentText = current.text.trim()
        if (currentText.isEmpty()) {
            _toastMessage.value = "Draf masih kosong untuk dihaluskan."
            return
        }
        val reusedProfile = current.lastProfileId?.let { id ->
            replyProfiles.value.firstOrNull { it.id == id && it.isEnabled }
        }
        val savedTemplate = current.templateDraftText ?: currentText
        runAiAction(
            action = AiWritingAction.PolishTemplateDraft,
            inputOverride = currentText,
            keepOriginal = true,
            activeProfile = reusedProfile,
            profileAnswers = current.lastProfileAnswers,
            complexAnalysis = current.lastComplexAnalysis,
            requestAnswers = current.lastRequestAnswers,
            conflictSolutions = current.lastConflictSolutions,
            requestDualDraft = false,
            wizardQuestions = current.lastWizardQuestions,
            templateDraftSnapshot = savedTemplate
        )
    }

    fun regenerateLastAiAction() {
        val current = _composerState.value
        val lastAction = current.lastAiAction ?: return
        if (lastAction == AiWritingAction.PolishTemplateDraft) {
            val templateBase = current.templateDraftText ?: current.text
            val reusedProfile = current.lastProfileId?.let { id ->
                replyProfiles.value.firstOrNull { it.id == id && it.isEnabled }
            }
            runAiAction(
                action = AiWritingAction.PolishTemplateDraft,
                inputOverride = templateBase,
                keepOriginal = true,
                activeProfile = reusedProfile,
                profileAnswers = current.lastProfileAnswers,
                complexAnalysis = current.lastComplexAnalysis,
                requestAnswers = current.lastRequestAnswers,
                conflictSolutions = current.lastConflictSolutions,
                requestDualDraft = false,
                wizardQuestions = current.lastWizardQuestions,
                templateDraftSnapshot = templateBase
            )
            return
        }
        val baseInput = current.originalTextBeforeAi ?: current.text
        val reusedProfile = current.lastProfileId?.let { id ->
            replyProfiles.value.firstOrNull { it.id == id && it.isEnabled }
        }
        runAiAction(
            action = lastAction,
            inputOverride = baseInput,
            keepOriginal = true,
            activeProfile = reusedProfile,
            profileAnswers = current.lastProfileAnswers,
            complexAnalysis = current.lastComplexAnalysis,
            requestAnswers = current.lastRequestAnswers,
            conflictSolutions = current.lastConflictSolutions,
            requestDualDraft = current.lastRequestedDualDraft,
            wizardQuestions = current.lastWizardQuestions
        )
    }

    fun analyzeActiveChatComplexity(activeProfile: ReplyProfile? = null) {
        val thread = activeThread.value ?: return
        val currentSettings = settings.value
        if (!currentSettings.hasAnyApiConfigured) {
            _complexAnalysisState.value = _complexAnalysisState.value.copy(
                errorMessage = "Atur API Key terlebih dulu di Pengaturan."
            )
            return
        }
        _complexAnalysisState.value = ComplexAnalysisUiState(isAnalyzing = true)
        viewModelScope.launch {
            val recent = chatRepo.getLastMessagesForAiContext(thread.contactKey)
            val result = aiAssistantService.analyzeComplexMessage(
                settings = currentSettings,
                recentMessages = recent,
                contactName = thread.senderName,
                activeProfile = activeProfile
            )
            result.onSuccess { analysis ->
                _complexAnalysisState.value = ComplexAnalysisUiState(
                    isAnalyzing = false,
                    analysis = analysis
                )
            }.onFailure { err ->
                _complexAnalysisState.value = ComplexAnalysisUiState(
                    isAnalyzing = false,
                    errorMessage = err.message ?: "Gagal memecah pesan rumit."
                )
            }
        }
    }

    fun checkAnswerConflicts(
        profile: ReplyProfile?,
        analysis: com.example.model.ComplexMessageAnalysis,
        requestAnswers: Map<Int, String>,
        onComplete: (List<com.example.model.ConstraintConflict>) -> Unit
    ) {
        if (analysis.constraints.isEmpty() || requestAnswers.values.all { it.isBlank() }) {
            onComplete(emptyList())
            return
        }
        val currentSettings = settings.value
        _complexAnalysisState.value = _complexAnalysisState.value.copy(
            isCheckingConflicts = true,
            errorMessage = null
        )
        viewModelScope.launch {
            val result = aiAssistantService.checkConstraintConflicts(
                settings = currentSettings,
                requests = analysis.requests,
                constraints = analysis.constraints,
                answers = requestAnswers,
                activeProfile = profile
            )
            val conflicts = result.getOrDefault(emptyList())
            _complexAnalysisState.value = _complexAnalysisState.value.copy(
                isCheckingConflicts = false,
                conflicts = conflicts
            )
            onComplete(conflicts)
        }
    }

    fun clearComplexAnalysis() {
        _complexAnalysisState.value = ComplexAnalysisUiState()
    }

    // --- Wizard Pertanyaan Profil (tahan rotasi layar) ---

    fun openProfileWizard(
        profile: ReplyProfile,
        action: AiWritingAction,
        analysis: com.example.model.ProfileQuestionAnalysis,
        showComplexInitially: Boolean = false
    ) {
        _wizardState.value = com.example.model.ProfileWizardState.openFor(
            profile = profile,
            action = action,
            analysis = analysis,
            showComplexInitially = showComplexInitially,
            recentMessages = activeMessages.value.takeLast(10)
        )
    }

    fun updateWizardDraftInput(text: String) {
        _wizardState.value = _wizardState.value.withUpdatedDraftInput(text)
    }

    fun updateWizardRequestAnswer(requestId: Int, text: String) {
        val current = _wizardState.value
        val updated = current.requestAnswers.toMutableMap().apply {
            if (text.isEmpty()) remove(requestId) else put(requestId, text)
        }.toMap()
        _wizardState.value = current.copy(requestAnswers = updated)
    }

    fun updateWizardDualDraft(enabled: Boolean) {
        _wizardState.value = _wizardState.value.copy(wantDualDraft = enabled)
    }

    fun toggleWizardComplexSection() {
        _wizardState.value = _wizardState.value.copy(
            showComplexSection = !_wizardState.value.showComplexSection
        )
    }

    fun wizardSelectOption(
        option: String,
        onSubmit: (com.example.model.ProfileWizardSubmission) -> Unit
    ) {
        when (val outcome = _wizardState.value.withSelectedOptionAndAdvance(option, _complexAnalysisState.value.analysis)) {
            is com.example.model.WizardStepOutcome.Updated -> {
                _wizardState.value = outcome.state
            }
            is com.example.model.WizardStepOutcome.Submit -> {
                _wizardState.value = com.example.model.ProfileWizardState()
                onSubmit(outcome.submission)
            }
        }
    }

    fun wizardNextStep(
        onSubmit: (com.example.model.ProfileWizardSubmission) -> Unit
    ) {
        when (val outcome = _wizardState.value.withFreeInputAndAdvance(_complexAnalysisState.value.analysis)) {
            is com.example.model.WizardStepOutcome.Updated -> {
                _wizardState.value = outcome.state
            }
            is com.example.model.WizardStepOutcome.Submit -> {
                _wizardState.value = com.example.model.ProfileWizardState()
                onSubmit(outcome.submission)
            }
        }
    }

    fun wizardSkipStep(
        onSubmit: (com.example.model.ProfileWizardSubmission) -> Unit
    ) {
        when (val outcome = _wizardState.value.withSkippedStep(_complexAnalysisState.value.analysis)) {
            is com.example.model.WizardStepOutcome.Updated -> {
                _wizardState.value = outcome.state
            }
            is com.example.model.WizardStepOutcome.Submit -> {
                _wizardState.value = com.example.model.ProfileWizardState()
                onSubmit(outcome.submission)
            }
        }
    }

    fun wizardGoBack() {
        _wizardState.value = _wizardState.value.withGoBack()
    }

    fun wizardGenerateNow(
        forceAi: Boolean = false,
        onSubmit: (com.example.model.ProfileWizardSubmission) -> Unit
    ) {
        val submission = _wizardState.value.withGenerateNow(
            complexAnalysis = _complexAnalysisState.value.analysis,
            forceAi = forceAi
        ) ?: return
        _wizardState.value = com.example.model.ProfileWizardState()
        onSubmit(submission)
    }

    fun dismissProfileWizard() {
        _wizardState.value = com.example.model.ProfileWizardState()
    }

    fun runAiAction(
        action: AiWritingAction,
        inputOverride: String? = null,
        keepOriginal: Boolean = false,
        activeProfile: ReplyProfile? = null,
        profileAnswers: Map<Int, String> = emptyMap(),
        complexAnalysis: com.example.model.ComplexMessageAnalysis? = null,
        requestAnswers: Map<Int, String> = emptyMap(),
        conflictSolutions: Map<Int, String> = emptyMap(),
        requestDualDraft: Boolean = false,
        wizardQuestions: List<ProfileQuestion> = emptyList(),
        templateDraftSnapshot: String? = null
    ) {
        val thread = activeThread.value ?: return
        val currentSettings = settings.value
        if (!currentSettings.hasAnyApiConfigured) {
            _toastMessage.value = "Atur API Key terlebih dulu di Pengaturan."
            return
        }

        val currentComposer = _composerState.value
        val sourceText = inputOverride ?: currentComposer.text

        if (action.requiresComposerText && sourceText.isBlank()) {
            _toastMessage.value = "Ketik pesan terlebih dulu di kolom ketik untuk memakai aksi ini."
            return
        }

        val contextMessages = activeMessages.value
        if (action == AiWritingAction.GenerateReply && contextMessages.none { !it.isOutgoing }) {
            _toastMessage.value = "Belum ada pesan masuk untuk dijadikan dasar balasan."
            return
        }

        val savedOriginal = when {
            keepOriginal -> currentComposer.originalTextBeforeAi ?: sourceText
            (currentComposer.hasAiDraftApplied || currentComposer.isTemplateDraft) &&
                currentComposer.originalTextBeforeAi != null ->
                currentComposer.originalTextBeforeAi
            else -> currentComposer.text
        }
        val isPolishAction = action == AiWritingAction.PolishTemplateDraft
        val effectiveTemplateSnapshot = if (isPolishAction) {
            templateDraftSnapshot ?: currentComposer.templateDraftText ?: sourceText
        } else {
            null
        }

        _composerState.value = currentComposer.copy(
            isGeneratingAi = true,
            aiError = null,
            lastAiAction = action,
            originalTextBeforeAi = savedOriginal,
            templateDraftText = effectiveTemplateSnapshot,
            lastProfileId = activeProfile?.id,
            lastProfileName = activeProfile?.name,
            lastProfileAnswers = profileAnswers,
            lastComplexAnalysis = complexAnalysis,
            lastRequestAnswers = requestAnswers,
            lastConflictSolutions = conflictSolutions,
            lastRequestedDualDraft = requestDualDraft,
            lastWizardQuestions = wizardQuestions
        )

        viewModelScope.launch {
            val recentForAi = chatRepo.getLastMessagesForAiContext(thread.contactKey)
            val resolvedSalutation = resolveSalutationForMessages(thread.contactKey, recentForAi)
            val result = aiAssistantService.runAction(
                action = action,
                settings = currentSettings,
                recentMessages = recentForAi,
                composerText = sourceText,
                contactName = thread.senderName,
                activeProfile = activeProfile,
                profileAnswers = profileAnswers,
                complexAnalysis = complexAnalysis,
                requestAnswers = requestAnswers,
                conflictSolutions = conflictSolutions,
                requestDualDraft = requestDualDraft,
                wizardQuestions = wizardQuestions,
                preferredGreeting = profileRepo.getContactGreeting(thread.contactKey),
                preferredSalutation = resolvedSalutation
            )
            result.onSuccess { outcome ->
                val label = if (activeProfile != null) {
                    "${action.displayLabel} · ${activeProfile.name}"
                } else {
                    action.displayLabel
                }
                val firstQ = wizardQuestions.firstOrNull() ?: activeProfile?.questions?.firstOrNull()
                val resolvedWizardStatus = if (isPolishAction) {
                    currentComposer.lastWizardStatus
                } else {
                    firstQ?.let { profileAnswers[it.number] }.orEmpty()
                }
                val resolvedSource = if (isPolishAction) {
                    QuestionInsightRepository.DRAFT_SOURCE_TEMPLATE_POLISHED
                } else {
                    "AI · ${action.displayLabel}"
                }
                _composerState.value = _composerState.value.copy(
                    text = outcome.text,
                    isGeneratingAi = false,
                    aiError = null,
                    lastAiAction = action,
                    lastAiLabel = label,
                    lastAiProviderLabel = if (outcome.usedBackup) {
                        "${outcome.provider.shortName} (Cadangan)"
                    } else {
                        outcome.provider.shortName
                    },
                    usedBackupKey = outcome.usedBackup,
                    originalTextBeforeAi = savedOriginal,
                    hasAiDraftApplied = true,
                    isTemplateDraft = false,
                    templateDraftText = effectiveTemplateSnapshot,
                    isPolishedFromTemplate = isPolishAction,
                    lastProfileId = activeProfile?.id,
                    lastProfileName = activeProfile?.name,
                    lastProfileAnswers = profileAnswers,
                    dualDrafts = outcome.dualDrafts,
                    selectedDraftVariant = if (outcome.dualDrafts != null) "lunak" else null,
                    lastComplexAnalysis = complexAnalysis,
                    lastRequestAnswers = requestAnswers,
                    lastConflictSolutions = conflictSolutions,
                    lastRequestedDualDraft = requestDualDraft,
                    lastWizardQuestions = wizardQuestions,
                    lastTemplateLines = if (isPolishAction) currentComposer.lastTemplateLines else emptyList(),
                    lastSelectedMultiOptions = if (isPolishAction) currentComposer.lastSelectedMultiOptions else emptyMap(),
                    lastDraftSnapshot = outcome.text,
                    hasManualDraftEdit = false,
                    lastWizardStatus = resolvedWizardStatus,
                    initialDraftSource = resolvedSource,
                    initialDraftSnapshot = outcome.text
                )
            }.onFailure { error ->
                val msg = error.message ?: "Gagal menghubungi AI."
                _composerState.value = _composerState.value.copy(
                    isGeneratingAi = false,
                    aiError = msg
                )
                _toastMessage.value = msg
            }
        }
    }

    fun sendCurrentMessage() {
        val thread = activeThread.value ?: return
        val composerSnapshot = _composerState.value
        val textToSend = composerSnapshot.text.trim()
        if (textToSend.isEmpty() || composerSnapshot.isSending) return
        val messagesSnapshot = activeMessages.value
        val shouldLogInsight = settings.value.devLogEnabled

        _composerState.value = composerSnapshot.copy(isSending = true, aiError = null)

        val context = getApplication<Application>()
        val storedAction = replyActionStore.get(thread.contactKey)
        val sent = if (storedAction != null) {
            container.sendRemoteInput(context, storedAction.action, textToSend)
        } else {
            false
        }

        val status = if (sent) DeliveryStatus.SENT else DeliveryStatus.FAILED
        viewModelScope.launch {
            val rowId = chatRepo.recordOutgoingMessage(
                packageName = thread.packageName,
                senderName = thread.senderName,
                text = textToSend,
                status = status,
                contactKeyOverride = thread.contactKey
            )
            chatRepo.markContactRead(thread.contactKey)

            if (shouldLogInsight && (sent || rowId > 0L)) {
                logSentReplyInsight(
                    thread = thread,
                    composerSnapshot = composerSnapshot,
                    messagesSnapshot = messagesSnapshot,
                    finalText = textToSend
                )
            }
        }

        if (sent) {
            _composerState.value = ComposerState()
        } else {
            // Gagal kirim atau aksi balas hilang: salin teks dulu, lalu buka WhatsApp dengan draf terisi
            WhatsAppLaunchHelper.copyToClipboard(context, textToSend)
            val phoneHint = replyActionStore.getPhoneNumber(thread.contactKey, thread.senderName)
            val opened = WhatsAppLaunchHelper.openWhatsApp(context, thread.packageName, phoneHint, textToSend)
            val appName = ChatNotificationFilter.appLabelFor(thread.packageName)
            _composerState.value = _composerState.value.copy(
                isSending = false,
                sendFailedMessage = "Belum terkirim, teks sudah disalin",
                sendFailedRecipientName = thread.senderName,
                sendFailedText = textToSend
            )
            _toastMessage.value = if (opened) {
                "Belum terkirim, teks sudah disalin. Membuka $appName untuk ${thread.senderName}."
            } else {
                "Belum terkirim, teks sudah disalin. Aplikasi $appName tidak ditemukan."
            }
        }
    }

    fun copyAndOpenWhatsApp(text: String, thread: ChatThread? = activeThread.value) {
        val target = thread ?: return
        val context = getApplication<Application>()
        val cleanText = text.trim()
        if (cleanText.isNotEmpty()) {
            WhatsAppLaunchHelper.copyToClipboard(context, cleanText)
        }
        val phoneHint = replyActionStore.getPhoneNumber(target.contactKey, target.senderName)
        val opened = WhatsAppLaunchHelper.openWhatsApp(context, target.packageName, phoneHint, cleanText)
        val appName = ChatNotificationFilter.appLabelFor(target.packageName)
        _toastMessage.value = if (opened) {
            if (cleanText.isNotEmpty()) {
                "Belum terkirim, teks sudah disalin. Membuka $appName untuk ${target.senderName}."
            } else {
                "Membuka $appName."
            }
        } else {
            if (cleanText.isNotEmpty()) {
                "Belum terkirim, teks sudah disalin. Aplikasi $appName tidak ditemukan."
            } else {
                "Aplikasi $appName tidak ditemukan."
            }
        }
    }

    fun deleteChat(contactKey: String) {
        if (_activeContactKey.value == contactKey) {
            closeChat()
        }
        replyActionStore.remove(contactKey)
        profileRepo.removeContactSelection(contactKey)
        viewModelScope.launch {
            chatRepo.deleteContact(contactKey)
        }
        _toastMessage.value = "Chat dihapus."
    }

    fun clearAllChats() {
        closeChat()
        replyActionStore.clear()
        profileRepo.clearAllContactSelections()
        viewModelScope.launch {
            chatRepo.deleteAll()
        }
        _toastMessage.value = "Semua chat telah dihapus."
    }

    // --- Profil Balasan (.md) ---

    fun importProfileMarkdown(rawMarkdown: String, fileName: String?): Result<ReplyProfile> {
        val result = profileRepo.importProfile(rawMarkdown, fileName)
        result.onSuccess { profile ->
            _toastMessage.value = "Profil '${profile.name}' berhasil diimpor dan siap dipakai."
        }.onFailure { err ->
            _toastMessage.value = err.message ?: "Format file profil tidak valid."
        }
        return result
    }

    fun updateProfileMarkdown(profileId: String, newMarkdown: String): Result<ReplyProfile> {
        val result = profileRepo.updateProfile(profileId, newMarkdown)
        result.onSuccess { profile ->
            _toastMessage.value = "Profil '${profile.name}' berhasil diperbarui."
        }
        return result
    }

    fun setProfileEnabled(profileId: String, enabled: Boolean) {
        profileRepo.setProfileEnabled(profileId, enabled)
        _toastMessage.value = if (enabled) "Profil diaktifkan." else "Profil dinonaktifkan."
    }

    fun deleteProfile(profileId: String) {
        val removed = profileRepo.deleteProfile(profileId)
        if (removed) {
            _toastMessage.value = "Profil dihapus."
        }
    }

    fun shareProfile(profile: ReplyProfile) {
        val context = getApplication<Application>()
        runCatching {
            context.startActivity(profileRepo.buildShareIntent(profile))
        }.onFailure {
            _toastMessage.value = "Tidak dapat membagikan file profil."
        }
    }

    fun setActiveContactProfileSelection(selection: String) {
        val key = _activeContactKey.value ?: return
        profileRepo.setContactProfileSelection(key, selection)
    }

    fun setActiveContactGreeting(greeting: String) {
        val key = _activeContactKey.value ?: return
        profileRepo.setContactGreeting(key, greeting)
    }

    private fun threadKeyGreeting(): String {
        val key = _activeContactKey.value ?: return ReplyProfileRepository.DEFAULT_GREETING
        return profileRepo.getContactGreeting(key)
    }

    private fun resolveSalutationForMessages(
        contactKey: String,
        messages: List<ChatMessageEntity>
    ): String {
        val lastIncoming = messages.lastOrNull { !it.isOutgoing }?.text
        return profileRepo.getContactSalutation(contactKey, lastIncoming)
    }

    private fun threadKeySalutation(): String {
        val key = _activeContactKey.value ?: return ReplyProfileRepository.DEFAULT_SALUTATION
        return resolveSalutationForMessages(key, activeMessages.value)
    }

    fun selectActiveContactSalutation(salutation: String) {
        val key = _activeContactKey.value ?: return
        val normalized = ReplyProfileRepository.normalizeSalutationInput(salutation)
        if (normalized.isEmpty()) return

        val current = _composerState.value
        val hasTemplateSource = current.lastTemplateLines.isNotEmpty() &&
            (current.isTemplateDraft || current.isPolishedFromTemplate || current.templateDraftText != null)

        if (hasTemplateSource) {
            val isManualEdit = current.hasManualDraftEdit ||
                (current.lastDraftSnapshot != null && current.text != current.lastDraftSnapshot)
            if (isManualEdit) {
                _pendingSalutationConfirm.value = normalized
                return
            }
            profileRepo.setContactSalutation(key, normalized)
            rebuildActiveTemplateDraft(normalized)
        } else {
            profileRepo.setContactSalutation(key, normalized)
        }
    }

    fun confirmSalutationRebuild() {
        val target = _pendingSalutationConfirm.value ?: return
        val key = _activeContactKey.value
        _pendingSalutationConfirm.value = null
        if (key != null) {
            profileRepo.setContactSalutation(key, target)
        }
        rebuildActiveTemplateDraft(target)
    }

    fun dismissSalutationConfirm() {
        _pendingSalutationConfirm.value = null
    }

    private fun rebuildActiveTemplateDraft(salutation: String) {
        val current = _composerState.value
        if (current.lastTemplateLines.isEmpty()) return
        val activeGreeting = threadKeyGreeting()
        val rendered = com.example.service.TemplateDraftRenderer.render(
            templateLines = current.lastTemplateLines,
            answers = current.lastProfileAnswers,
            greeting = activeGreeting,
            multiSelections = current.lastSelectedMultiOptions,
            questions = current.lastWizardQuestions,
            salutation = salutation
        )
        if (rendered.isBlank()) return

        _composerState.value = current.copy(
            text = rendered,
            isGeneratingAi = false,
            aiError = null,
            lastAiProviderLabel = "Lokal (Tanpa AI)",
            usedBackupKey = false,
            hasAiDraftApplied = false,
            isTemplateDraft = true,
            templateDraftText = rendered,
            isPolishedFromTemplate = false,
            dualDrafts = null,
            selectedDraftVariant = null,
            lastDraftSnapshot = rendered,
            hasManualDraftEdit = false,
            initialDraftSnapshot = if (!current.isPolishedFromTemplate) rendered else current.initialDraftSnapshot
        )
    }

    fun clearGitHubToken() {
        secureKeyStore.clearGitHubToken()
        _githubSyncState.value = _githubSyncState.value.copy(
            hasSavedToken = false,
            errorMessage = null,
            successMessage = "Token GitHub dihapus."
        )
        _toastMessage.value = "Token GitHub dihapus."
    }

    fun syncProfilesFromGitHub(
        repoInput: String,
        branchInput: String,
        tokenInput: String
    ) {
        if (_githubSyncState.value.isSyncing) return
        val specResult = com.example.data.GitHubProfileSyncClient.parseRepoSpec(repoInput, branchInput)
        if (specResult.isFailure) {
            val errMsg = specResult.exceptionOrNull()?.message ?: "Format repositori GitHub tidak valid."
            _githubSyncState.value = _githubSyncState.value.copy(
                repoInput = repoInput.trim(),
                branchInput = branchInput.trim(),
                errorMessage = errMsg,
                successMessage = null
            )
            _toastMessage.value = errMsg
            return
        }
        val spec = specResult.getOrThrow()

        // Simpan repo/branch & token opsional secara terenkripsi bila diisi baru
        profileRepo.saveGitHubRepoConfig(repoInput.trim(), branchInput.trim())
        val trimmedNewToken = tokenInput.trim()
        val effectiveToken = if (trimmedNewToken.isNotEmpty()) {
            secureKeyStore.saveGitHubToken(trimmedNewToken)
            trimmedNewToken
        } else {
            secureKeyStore.getGitHubToken()
        }

        _githubSyncState.value = _githubSyncState.value.copy(
            repoInput = repoInput.trim(),
            branchInput = branchInput.trim(),
            hasSavedToken = effectiveToken.isNotEmpty(),
            isSyncing = true,
            errorMessage = null,
            successMessage = null
        )

        viewModelScope.launch {
            val fetchResult = gitHubSyncClient.fetchMarkdownProfiles(spec, effectiveToken)
            fetchResult.onSuccess { files ->
                val applyResult = profileRepo.applySyncedProfiles(files)
                applyResult.onSuccess { syncRes ->
                    val summary = buildString {
                        append("${syncRes.syncedCount} profil disinkron dari ${spec.slug}")
                        if (syncRes.skippedInvalid.isNotEmpty()) {
                            append(" (${syncRes.skippedInvalid.size} dilewati karena format tidak valid)")
                        }
                        append(".")
                    }
                    val now = System.currentTimeMillis()
                    profileRepo.saveGitHubSyncStatus(summary, now)
                    _githubSyncState.value = _githubSyncState.value.copy(
                        isSyncing = false,
                        lastSyncSummary = summary,
                        lastSyncTimestamp = now,
                        errorMessage = null,
                        successMessage = summary
                    )
                    _toastMessage.value = summary
                }.onFailure { err ->
                    val msg = err.message ?: "Gagal menerapkan profil hasil sinkron. Profil lama tetap dipakai."
                    _githubSyncState.value = _githubSyncState.value.copy(
                        isSyncing = false,
                        errorMessage = msg,
                        successMessage = null
                    )
                    _toastMessage.value = msg
                }
            }.onFailure { err ->
                val msg = err.message ?: "Sinkron GitHub gagal. Profil lama tetap dipakai."
                _githubSyncState.value = _githubSyncState.value.copy(
                    isSyncing = false,
                    errorMessage = msg,
                    successMessage = null
                )
                _toastMessage.value = msg
            }
        }
    }

    // --- Pengaturan Sumber Chat ---

    fun setWaPersonalEnabled(enabled: Boolean) {
        prefsRepo.setWaPersonalEnabled(enabled)
    }

    fun setWaBusinessEnabled(enabled: Boolean) {
        prefsRepo.setWaBusinessEnabled(enabled)
    }

    fun setDevLogEnabled(enabled: Boolean) {
        prefsRepo.setDevLogEnabled(enabled)
    }

    fun clearAllInsights() {
        viewModelScope.launch {
            insightRepo.deleteAll()
        }
        _toastMessage.value = "Seluruh catatan pengembangan dihapus."
    }

    fun buildInsightsCsv(): String {
        return QuestionInsightRepository.exportCsv(insightLogs.value)
    }

    fun importHistoryIntoInsights() {
        if (_isImportingHistory.value) return
        _isImportingHistory.value = true
        viewModelScope.launch {
            try {
                val result = insightRepo.importFromChatHistory()
                _toastMessage.value = when {
                    result.totalTurns == 0 ->
                        "Belum ada riwayat pesan di database untuk diimpor."
                    result.importedCount > 0 && result.updatedReplyCount > 0 ->
                        "${result.importedCount} riwayat diimpor, ${result.updatedReplyCount} balasan diperbarui."
                    result.importedCount > 0 ->
                        "${result.importedCount} riwayat chat diimpor ke Wawasan."
                    result.updatedReplyCount > 0 ->
                        "${result.updatedReplyCount} balasan riwayat diperbarui."
                    else ->
                        "Semua riwayat (${result.skippedDuplicates}) sudah pernah diimpor."
                }
            } finally {
                _isImportingHistory.value = false
            }
        }
    }

    private suspend fun logSentReplyInsight(
        thread: ChatThread,
        composerSnapshot: ComposerState,
        messagesSnapshot: List<ChatMessageEntity>,
        finalText: String
    ) {
        val rawQuestion = extractLatestIncomingQuestion(messagesSnapshot)
        val profilesList = replyProfiles.value
        val contactSelection = profileRepo.getContactProfileSelection(thread.contactKey)

        val resolvedProfile: ReplyProfile? = composerSnapshot.lastProfileId
            ?.let { pid -> profilesList.firstOrNull { it.id == pid } }
            ?: when (contactSelection) {
                ReplyProfileRepository.PROFILE_NONE -> null
                ReplyProfileRepository.PROFILE_AUTO ->
                    (ReplyProfileMatcher.matchAutomatically(profilesList, messagesSnapshot)
                        as? ProfileMatchResult.SingleMatch)?.profile
                else -> profilesList.firstOrNull { it.id == contactSelection }
            }

        val profileId = resolvedProfile?.id ?: composerSnapshot.lastProfileId.orEmpty()
        val profileName = composerSnapshot.lastProfileName?.takeIf { it.isNotBlank() }
            ?: resolvedProfile?.name
            ?: QuestionInsightRepository.DEFAULT_PROFILE_LABEL

        val wizardChoices = buildWizardChoiceRecords(composerSnapshot, resolvedProfile)
        val statusName = composerSnapshot.lastWizardStatus.ifBlank {
            wizardChoices.firstOrNull()?.answerText.orEmpty()
        }
        val initialDraft = composerSnapshot.initialDraftSnapshot
            ?: composerSnapshot.templateDraftText
            ?: ""
        val draftSource = composerSnapshot.initialDraftSource
            ?: QuestionInsightRepository.DRAFT_SOURCE_MANUAL

        insightRepo.recordSentReply(
            rawQuestionText = rawQuestion,
            contactName = thread.senderName,
            profileId = profileId,
            profileName = profileName,
            statusName = statusName,
            wizardChoices = wizardChoices,
            draftSource = draftSource,
            rawInitialDraft = initialDraft,
            rawFinalText = finalText,
            wasEdited = composerSnapshot.hasManualDraftEdit
        )
    }

    private fun extractLatestIncomingQuestion(messages: List<ChatMessageEntity>): String {
        if (messages.isEmpty()) return ""
        val trailingIncoming = mutableListOf<String>()
        for (i in messages.indices.reversed()) {
            val msg = messages[i]
            if (msg.isOutgoing) break
            val clean = msg.text.trim()
            if (clean.isNotEmpty()) {
                trailingIncoming.add(clean)
                if (trailingIncoming.size >= 3) break
            }
        }
        if (trailingIncoming.isNotEmpty()) {
            return trailingIncoming.reversed().joinToString(" / ")
        }
        return messages.lastOrNull { !it.isOutgoing }?.text?.trim().orEmpty()
    }

    private fun buildWizardChoiceRecords(
        composer: ComposerState,
        profile: ReplyProfile?
    ): List<WizardChoiceRecord> {
        if (composer.lastProfileAnswers.isEmpty() && composer.lastSelectedMultiOptions.isEmpty()) {
            return emptyList()
        }
        val questionPool = composer.lastWizardQuestions.ifEmpty {
            profile?.questions.orEmpty()
        }
        val allSteps = (composer.lastProfileAnswers.keys + composer.lastSelectedMultiOptions.keys)
            .distinct()
            .sorted()

        return allSteps.mapNotNull { step ->
            val question = questionPool.firstOrNull { it.number == step }
            val multiOpts = composer.lastSelectedMultiOptions[step].orEmpty()
            val rawAns = composer.lastProfileAnswers[step]?.trim().orEmpty()
            if (rawAns.isEmpty() && multiOpts.isEmpty()) return@mapNotNull null

            val resolvedOptions = if (multiOpts.isNotEmpty()) {
                multiOpts
            } else {
                val matched = question?.options?.firstOrNull { opt ->
                    opt.trim().equals(rawAns, ignoreCase = true)
                }
                if (matched != null) listOf(matched) else emptyList()
            }
            WizardChoiceRecord(
                stepNumber = step,
                questionText = question?.displayText ?: "Langkah $step",
                answerText = rawAns.ifEmpty { resolvedOptions.joinToString(", ") },
                selectedOptions = resolvedOptions
            )
        }
    }

    fun toggleFavoriteModel(provider: AiProvider, modelId: String): Boolean {
        return prefsRepo.toggleFavoriteModel(provider, modelId)
    }

    // --- API Key Utama ---

    fun saveApiKeyAndModel(rawKey: String, modelId: String) {
        val validation = SecureKeyStore.validateApiKeyFormat(rawKey)
        if (!validation.isValid) {
            _toastMessage.value = (validation as? com.example.data.ApiKeyValidationResult.Invalid)?.message
                ?: "Format API Key tidak valid."
            return
        }
        prefsRepo.saveApiConfig(rawKey, modelId)
        clearPrimaryTestResult()
        _toastMessage.value = "API Key utama tersimpan aman."
    }

    fun clearApiKey() {
        prefsRepo.clearApiKey()
        _modelFetchState.value = ModelFetchUiState()
        clearPrimaryTestResult()
        _toastMessage.value = "API Key utama dihapus."
    }

    fun clearPrimaryTestResult() {
        primaryTestJob?.cancel()
        primaryTestJob = null
        _primaryTestState.value = ApiKeyTestUiState()
    }

    fun testPrimaryApiKey(rawKey: String, modelId: String) {
        primaryTestJob?.cancel()
        val provider = SecureKeyStore.resolveProvider(rawKey)
        if (provider == AiProvider.UNKNOWN) {
            _primaryTestState.value = ApiKeyTestUiState(
                isTesting = false,
                isSuccess = false,
                message = "Format API key tidak dikenali atau masih kosong."
            )
            return
        }
        val effectiveModel = modelId.trim().removePrefix("models/").ifBlank { provider.defaultFastModel }
        _primaryTestState.value = ApiKeyTestUiState(isTesting = true)
        primaryTestJob = viewModelScope.launch {
            aiApiClient.testApiKey(
                rawApiKey = rawKey,
                provider = provider,
                modelId = effectiveModel
            ).onSuccess { res ->
                _primaryTestState.value = ApiKeyTestUiState(
                    isTesting = false,
                    isSuccess = true,
                    message = "Berhasil · ${res.provider.displayName} · ${res.modelId} · ${res.latencyMs} ms"
                )
            }.onFailure { err ->
                _primaryTestState.value = ApiKeyTestUiState(
                    isTesting = false,
                    isSuccess = false,
                    message = err.message ?: AiApiClient.MSG_CONNECTION_TIMEOUT
                )
            }
        }
    }

    fun fetchModels(rawKey: String) {
        val provider = SecureKeyStore.resolveProvider(rawKey)
        if (provider == AiProvider.UNKNOWN) {
            _modelFetchState.value = ModelFetchUiState(
                isError = true,
                message = "Format API Key belum dikenali."
            )
            return
        }
        _modelFetchState.value = ModelFetchUiState(isLoading = true, provider = provider)
        viewModelScope.launch {
            aiApiClient.fetchAvailableModels(rawKey, provider)
                .onSuccess { list ->
                    _modelFetchState.value = ModelFetchUiState(
                        isLoading = false,
                        provider = provider,
                        models = list,
                        message = "${list.size} model tersedia dari ${provider.displayName}",
                        isError = false
                    )
                }
                .onFailure { err ->
                    _modelFetchState.value = ModelFetchUiState(
                        isLoading = false,
                        provider = provider,
                        message = err.message ?: "Gagal mengambil daftar model.",
                        isError = true
                    )
                }
        }
    }

    // --- API Key Cadangan ---

    fun saveBackupApiKeyAndModel(rawKey: String, modelId: String) {
        val validation = SecureKeyStore.validateApiKeyFormat(rawKey)
        if (!validation.isValid) {
            _toastMessage.value = (validation as? com.example.data.ApiKeyValidationResult.Invalid)?.message
                ?: "Format API Key cadangan tidak valid."
            return
        }
        prefsRepo.saveBackupApiConfig(rawKey, modelId)
        clearBackupTestResult()
        _toastMessage.value = "API Key cadangan tersimpan aman."
    }

    fun clearBackupApiKey() {
        prefsRepo.clearBackupApiKey()
        _backupModelFetchState.value = ModelFetchUiState()
        clearBackupTestResult()
        _toastMessage.value = "API Key cadangan dihapus."
    }

    fun clearBackupTestResult() {
        backupTestJob?.cancel()
        backupTestJob = null
        _backupTestState.value = ApiKeyTestUiState()
    }

    fun fetchBackupModels(rawKey: String) {
        val provider = SecureKeyStore.resolveProvider(rawKey)
        if (provider == AiProvider.UNKNOWN) {
            _backupModelFetchState.value = ModelFetchUiState(
                isError = true,
                message = "Format API Key cadangan belum dikenali."
            )
            return
        }
        _backupModelFetchState.value = ModelFetchUiState(isLoading = true, provider = provider)
        viewModelScope.launch {
            aiApiClient.fetchAvailableModels(rawKey, provider)
                .onSuccess { list ->
                    _backupModelFetchState.value = ModelFetchUiState(
                        isLoading = false,
                        provider = provider,
                        models = list,
                        message = "${list.size} model tersedia dari ${provider.displayName}",
                        isError = false
                    )
                }
                .onFailure { err ->
                    _backupModelFetchState.value = ModelFetchUiState(
                        isLoading = false,
                        provider = provider,
                        message = err.message ?: "Gagal mengambil daftar model cadangan.",
                        isError = true
                    )
                }
        }
    }

    fun testBackupApiKey(rawKey: String, modelId: String) {
        backupTestJob?.cancel()
        val provider = SecureKeyStore.resolveProvider(rawKey)
        if (provider == AiProvider.UNKNOWN) {
            _backupTestState.value = ApiKeyTestUiState(
                isTesting = false,
                isSuccess = false,
                message = "Format API key cadangan tidak dikenali atau masih kosong."
            )
            return
        }
        val effectiveModel = modelId.trim().removePrefix("models/").ifBlank { provider.defaultFastModel }
        _backupTestState.value = ApiKeyTestUiState(isTesting = true)
        backupTestJob = viewModelScope.launch {
            aiApiClient.testApiKey(
                rawApiKey = rawKey,
                provider = provider,
                modelId = effectiveModel
            ).onSuccess { res ->
                _backupTestState.value = ApiKeyTestUiState(
                    isTesting = false,
                    isSuccess = true,
                    message = "Berhasil · ${res.provider.displayName} · ${res.modelId} · ${res.latencyMs} ms"
                )
            }.onFailure { err ->
                _backupTestState.value = ApiKeyTestUiState(
                    isTesting = false,
                    isSuccess = false,
                    message = err.message ?: AiApiClient.MSG_CONNECTION_TIMEOUT
                )
            }
        }
    }

    // --- Chat Baru (wa.me tanpa izin baca kontak & tanpa tandai terkirim) ---

    fun prepareNewChat() {
        val currentSettings = settings.value
        val defaultPkg = when {
            currentSettings.waPersonalEnabled -> ChatNotificationFilter.PKG_WHATSAPP
            currentSettings.waBusinessEnabled -> ChatNotificationFilter.PKG_WHATSAPP_BUSINESS
            else -> ChatNotificationFilter.PKG_WHATSAPP
        }
        _newChatState.value = NewChatState(selectedPackage = defaultPkg)
    }

    fun updateNewChatPhone(raw: String) {
        val current = _newChatState.value
        val keepContact = if (current.pickedContactName != null) {
            val prevNorm = WhatsAppLaunchHelper.normalizePhoneForWhatsApp(current.phoneInput)
            val newNorm = WhatsAppLaunchHelper.normalizePhoneForWhatsApp(raw)
            prevNorm != null && prevNorm == newNorm
        } else {
            false
        }
        _newChatState.value = current.copy(
            phoneInput = raw,
            pickedContactName = if (keepContact) current.pickedContactName else null
        )
    }

    fun setNewChatPickedContact(name: String, rawPhone: String) {
        val normalized = WhatsAppLaunchHelper.normalizePhoneForWhatsApp(rawPhone) ?: rawPhone.trim()
        _newChatState.value = _newChatState.value.copy(
            phoneInput = normalized,
            pickedContactName = name.trim().ifBlank { null }
        )
    }

    fun clearNewChatPickedContact() {
        _newChatState.value = _newChatState.value.copy(pickedContactName = null)
    }

    fun updateNewChatPackage(packageName: String) {
        _newChatState.value = _newChatState.value.copy(selectedPackage = packageName)
    }

    fun updateNewChatText(newText: String) {
        val current = _newChatState.value
        _newChatState.value = current.copy(
            composer = current.composer.copy(
                text = newText,
                aiError = null
            )
        )
    }

    fun restoreNewChatOriginalText() {
        val current = _newChatState.value
        val original = current.composer.originalTextBeforeAi ?: return
        _newChatState.value = current.copy(
            composer = current.composer.copy(
                text = original,
                hasAiDraftApplied = false,
                originalTextBeforeAi = null,
                lastAiLabel = null,
                lastAiProviderLabel = null,
                usedBackupKey = false,
                aiError = null
            )
        )
    }

    fun regenerateNewChatAi() {
        val composer = _newChatState.value.composer
        val lastAction = composer.lastAiAction ?: return
        val baseInput = composer.originalTextBeforeAi ?: composer.text
        executeNewChatAiAction(action = lastAction, inputOverride = baseInput, keepOriginal = true)
    }

    fun runNewChatAiAction(action: AiWritingAction) {
        executeNewChatAiAction(action = action, inputOverride = null, keepOriginal = false)
    }

    private fun executeNewChatAiAction(
        action: AiWritingAction,
        inputOverride: String?,
        keepOriginal: Boolean
    ) {
        val currentSettings = settings.value
        if (!currentSettings.hasAnyApiConfigured) {
            _toastMessage.value = "Atur API Key terlebih dulu di Pengaturan."
            return
        }

        val currentState = _newChatState.value
        val currentComposer = currentState.composer
        val sourceText = inputOverride ?: currentComposer.text

        if (action.requiresComposerText && sourceText.isBlank()) {
            _toastMessage.value = "Ketik poin atau pesan terlebih dulu di kolom ketik untuk memakai aksi ini."
            return
        }

        val savedOriginal = when {
            keepOriginal -> currentComposer.originalTextBeforeAi ?: sourceText
            currentComposer.hasAiDraftApplied && currentComposer.originalTextBeforeAi != null ->
                currentComposer.originalTextBeforeAi
            else -> currentComposer.text
        }

        _newChatState.value = currentState.copy(
            composer = currentComposer.copy(
                isGeneratingAi = true,
                aiError = null,
                lastAiAction = action,
                originalTextBeforeAi = savedOriginal
            )
        )

        val recipientName = currentState.pickedContactName.orEmpty()
        viewModelScope.launch {
            val result = aiAssistantService.runAction(
                action = action,
                settings = currentSettings,
                recentMessages = emptyList(),
                composerText = sourceText,
                contactName = recipientName
            )
            result.onSuccess { outcome ->
                val latest = _newChatState.value
                _newChatState.value = latest.copy(
                    composer = latest.composer.copy(
                        text = outcome.text,
                        isGeneratingAi = false,
                        aiError = null,
                        lastAiAction = action,
                        lastAiLabel = action.displayLabel,
                        lastAiProviderLabel = if (outcome.usedBackup) {
                            "${outcome.provider.shortName} (Cadangan)"
                        } else {
                            outcome.provider.shortName
                        },
                        usedBackupKey = outcome.usedBackup,
                        originalTextBeforeAi = savedOriginal,
                        hasAiDraftApplied = true
                    )
                )
            }.onFailure { error ->
                val msg = error.message ?: "Gagal menghubungi AI."
                val latest = _newChatState.value
                _newChatState.value = latest.copy(
                    composer = latest.composer.copy(
                        isGeneratingAi = false,
                        aiError = msg
                    )
                )
                _toastMessage.value = msg
            }
        }
    }

    fun openNewChatInWhatsApp() {
        val target = _newChatState.value
        val digits = WhatsAppLaunchHelper.normalizePhoneForWhatsApp(target.phoneInput)
        if (digits == null) {
            _toastMessage.value = "Masukkan nomor telepon yang valid (8–15 digit)."
            return
        }
        val context = getApplication<Application>()
        val opened = WhatsAppLaunchHelper.openWhatsApp(
            context = context,
            packageName = target.selectedPackage,
            phoneNumber = digits,
            text = target.composer.text
        )
        val appName = ChatNotificationFilter.appLabelFor(target.selectedPackage)
        // Jangan tandai sebagai terkirim di Room.
        _toastMessage.value = if (opened) {
            "Membuka $appName dengan nomor +$digits."
        } else {
            "Aplikasi $appName tidak ditemukan."
        }
    }

    fun showInfoMessage(message: String) {
        _toastMessage.value = message
    }

    fun consumeToast() {
        _toastMessage.value = null
    }
}
