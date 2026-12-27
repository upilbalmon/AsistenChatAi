package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ChatMessageEntity
import com.example.data.ChatThread
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileRepository
import com.example.model.AiWritingAction
import com.example.model.ComplexMessageAnalysis
import com.example.model.ConstraintConflict
import com.example.model.DeliveryStatus
import com.example.model.ProfileMatchResult
import com.example.model.ProfileQuestion
import com.example.model.ProfileQuestionAnalysis
import com.example.model.ProfileWizardState
import com.example.model.ProfileWizardSubmission
import com.example.model.ReplyProfile
import com.example.service.AiAssistantService
import com.example.ui.components.AppSourceBadge
import com.example.ui.components.ConflictResolutionSheet
import com.example.ui.components.ContactAvatar
import com.example.ui.components.GreetingPickerModalSheet
import com.example.ui.components.ProfilePickerModalSheet
import com.example.ui.components.ProfileQuestionSheet
import com.example.ui.components.formatBubbleTime
import com.example.ui.components.formatDateSeparator
import com.example.ui.components.isSameCalendarDay
import com.example.viewmodel.ComplexAnalysisUiState
import com.example.viewmodel.ComposerState

private data class PendingDraftPayload(
    val action: AiWritingAction,
    val profile: ReplyProfile?,
    val profileAnswers: Map<Int, String>,
    val complexAnalysis: ComplexMessageAnalysis?,
    val requestAnswers: Map<Int, String>,
    val conflicts: List<ConstraintConflict>,
    val wantDualDraft: Boolean,
    val wizardQuestions: List<ProfileQuestion> = emptyList()
)

@Composable
fun ChatRoomScreen(
    thread: ChatThread,
    messages: List<ChatMessageEntity>,
    composerState: ComposerState,
    hasAnyApiConfigured: Boolean,
    replyProfiles: List<ReplyProfile>,
    selectedProfileValue: String,
    autoProfileMatch: ProfileMatchResult,
    selectedGreeting: String,
    hasExplicitGreeting: Boolean,
    selectedSalutation: String = ReplyProfileRepository.DEFAULT_SALUTATION,
    hasIncomingSalam: Boolean = false,
    pendingSalutationConfirm: String? = null,
    complexAnalysisState: ComplexAnalysisUiState,
    wizardState: ProfileWizardState,
    onSelectContactProfile: (String) -> Unit,
    onSelectContactGreeting: (String) -> Unit,
    onSelectContactSalutation: (String) -> Unit = {},
    onConfirmSalutationRebuild: () -> Unit = {},
    onDismissSalutationConfirm: () -> Unit = {},
    onOpenProfileWizard: (ReplyProfile, AiWritingAction, ProfileQuestionAnalysis, Boolean) -> Unit,
    onWizardSelectOption: (String, (ProfileWizardSubmission) -> Unit) -> Unit,
    onWizardDraftInputChange: (String) -> Unit,
    onWizardNext: ((ProfileWizardSubmission) -> Unit) -> Unit,
    onWizardBack: () -> Unit,
    onWizardSkip: ((ProfileWizardSubmission) -> Unit) -> Unit,
    onWizardGenerateNow: (Boolean, (ProfileWizardSubmission) -> Unit) -> Unit,
    onWizardCancel: () -> Unit,
    onWizardToggleDualDraft: (Boolean) -> Unit,
    onWizardToggleComplexSection: () -> Unit,
    onWizardRequestAnswerChange: (Int, String) -> Unit,
    onAnalyzeComplexity: (ReplyProfile?) -> Unit,
    onCheckAnswerConflicts: (
        ReplyProfile?,
        ComplexMessageAnalysis,
        Map<Int, String>,
        (List<ConstraintConflict>) -> Unit
    ) -> Unit,
    onClearComplexAnalysis: () -> Unit,
    onSelectDualDraftVariant: (String) -> Unit,
    onApplyTemplateDraft: (ProfileWizardSubmission) -> Unit,
    onPolishTemplateDraft: () -> Unit,
    onBack: () -> Unit,
    onComposerTextChange: (String) -> Unit,
    onClearComposer: () -> Unit,
    onRunAiAction: (
        action: AiWritingAction,
        profile: ReplyProfile?,
        profileAnswers: Map<Int, String>,
        complexAnalysis: ComplexMessageAnalysis?,
        requestAnswers: Map<Int, String>,
        conflictSolutions: Map<Int, String>,
        wantDualDraft: Boolean,
        wizardQuestions: List<ProfileQuestion>
    ) -> Unit,
    onRegenerateAi: () -> Unit,
    onRestoreOriginalText: () -> Unit,
    onSendMessage: () -> Unit,
    onCopyAndOpenWhatsApp: (String) -> Unit,
    onDeleteChat: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    var showAiSheet by remember { mutableStateOf(false) }
    var showProfileSelectorSheet by remember { mutableStateOf(false) }
    var showGreetingSelectorSheet by remember { mutableStateOf(false) }
    var pendingDisambiguationMode by remember { mutableStateOf<String?>(null) }
    var pendingActionAfterProfile by remember { mutableStateOf<AiWritingAction?>(null) }
    var pendingConflictData by remember {
        mutableStateOf<PendingDraftPayload?>(null)
    }
    var showMenu by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val suggestedGreeting = remember(thread.senderName) {
        ReplyProfileRepository.suggestGreetingForContactName(thread.senderName)
    }
    val showGreetingSuggestion = suggestedGreeting != null &&
        !hasExplicitGreeting &&
        !selectedGreeting.equals(suggestedGreeting, ignoreCase = true)

    val enabledProfiles = remember(replyProfiles) {
        replyProfiles.filter { it.isEnabled }
    }

    val resolvedExplicitProfile = remember(selectedProfileValue, enabledProfiles) {
        when (selectedProfileValue) {
            ReplyProfileRepository.PROFILE_AUTO,
            ReplyProfileRepository.PROFILE_NONE -> null
            else -> enabledProfiles.firstOrNull { it.id == selectedProfileValue }
        }
    }

    val profileChipLabel = remember(selectedProfileValue, enabledProfiles, autoProfileMatch) {
        when (selectedProfileValue) {
            ReplyProfileRepository.PROFILE_NONE -> "Profil: Tanpa profil"
            ReplyProfileRepository.PROFILE_AUTO -> {
                when (autoProfileMatch) {
                    is ProfileMatchResult.SingleMatch -> "Profil: Otomatis · ${autoProfileMatch.profile.name}"
                    is ProfileMatchResult.Ambiguous -> "Profil: Otomatis · Pilih (${autoProfileMatch.candidates.size})"
                    ProfileMatchResult.NoMatch -> "Profil: Otomatis"
                }
            }
            else -> {
                val p = enabledProfiles.firstOrNull { it.id == selectedProfileValue }
                if (p != null) "Profil: ${p.name}" else "Profil: Otomatis"
            }
        }
    }

    fun runSimpleAi(action: AiWritingAction, profile: ReplyProfile?) {
        onRunAiAction(
            action,
            profile,
            emptyMap(),
            null,
            emptyMap(),
            emptyMap(),
            profile?.dualDraft == true && action == AiWritingAction.GenerateReply,
            emptyList()
        )
    }

    fun proceedWithProfile(action: AiWritingAction, profile: ReplyProfile?) {
        if (profile == null) {
            runSimpleAi(action, null)
            return
        }
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, messages)
        val looksComplex = action == AiWritingAction.GenerateReply &&
            AiAssistantService.looksComplexMessage(messages)
        val shouldOpenSheet = action == AiWritingAction.GenerateReply && (
            analysis.unanswered.isNotEmpty() ||
                analysis.skippedAlreadyAnswered.isNotEmpty() ||
                profile.branches.isNotEmpty() ||
                profile.dualDraft ||
                looksComplex
            )
        if (shouldOpenSheet) {
            onClearComplexAnalysis()
            pendingActionAfterProfile = action
            onOpenProfileWizard(profile, action, analysis, looksComplex)
            if (looksComplex && hasAnyApiConfigured) {
                onAnalyzeComplexity(profile)
            }
        } else {
            runSimpleAi(action, profile)
        }
    }

    fun dispatchWizardSubmission(
        submission: ProfileWizardSubmission,
        solutions: Map<Int, String> = emptyMap()
    ) {
        pendingActionAfterProfile = null
        val statusQuestion = submission.wizardQuestions.firstOrNull()
            ?: submission.profile.questions.firstOrNull()
        val statusAnswer = statusQuestion?.let { submission.profileAnswers[it.number] }.orEmpty()
        val hasMatchingTemplate = submission.profile.findTemplateLines(statusAnswer) != null
        val canUseTemplate = !submission.forceAi && hasMatchingTemplate && solutions.isEmpty()
        if (canUseTemplate) {
            onApplyTemplateDraft(submission)
        } else {
            val complexAnalysis = submission.complexAnalysis ?: complexAnalysisState.analysis
            onRunAiAction(
                submission.action,
                submission.profile,
                submission.profileAnswers,
                complexAnalysis,
                submission.requestAnswers,
                solutions,
                submission.wantDualDraft,
                submission.wizardQuestions
            )
        }
    }

    fun handleWizardSubmission(submission: ProfileWizardSubmission) {
        val complexAnalysis = submission.complexAnalysis ?: complexAnalysisState.analysis
        if (complexAnalysis != null &&
            complexAnalysis.constraints.isNotEmpty() &&
            submission.requestAnswers.values.any { it.isNotBlank() }
        ) {
            onCheckAnswerConflicts(
                submission.profile,
                complexAnalysis,
                submission.requestAnswers
            ) { conflicts ->
                if (conflicts.isNotEmpty()) {
                    pendingConflictData = PendingDraftPayload(
                        action = submission.action,
                        profile = submission.profile,
                        profileAnswers = submission.profileAnswers,
                        complexAnalysis = complexAnalysis,
                        requestAnswers = submission.requestAnswers,
                        conflicts = conflicts,
                        wantDualDraft = submission.wantDualDraft,
                        wizardQuestions = submission.wizardQuestions
                    )
                } else {
                    dispatchWizardSubmission(submission)
                }
            }
        } else {
            dispatchWizardSubmission(submission)
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    if (showAiSheet) {
        AiActionBottomSheet(
            hasComposerText = composerState.text.isNotBlank(),
            hasIncomingMessage = messages.any { !it.isOutgoing },
            onSelectAction = { action ->
                showAiSheet = false
                if (action == AiWritingAction.GenerateReply && enabledProfiles.isNotEmpty()) {
                    when (selectedProfileValue) {
                        ReplyProfileRepository.PROFILE_NONE -> {
                            runSimpleAi(action, null)
                        }
                        ReplyProfileRepository.PROFILE_AUTO -> {
                            when (autoProfileMatch) {
                                is ProfileMatchResult.SingleMatch -> {
                                    proceedWithProfile(action, autoProfileMatch.profile)
                                }
                                is ProfileMatchResult.Ambiguous -> {
                                    pendingActionAfterProfile = action
                                    pendingDisambiguationMode = "ambiguous"
                                }
                                ProfileMatchResult.NoMatch -> {
                                    pendingActionAfterProfile = action
                                    pendingDisambiguationMode = "nomatch"
                                }
                            }
                        }
                        else -> {
                            val explicit = resolvedExplicitProfile
                            if (explicit != null) {
                                proceedWithProfile(action, explicit)
                            } else {
                                pendingActionAfterProfile = action
                                pendingDisambiguationMode = "nomatch"
                            }
                        }
                    }
                } else {
                    val activeForStyle = when (selectedProfileValue) {
                        ReplyProfileRepository.PROFILE_NONE -> null
                        ReplyProfileRepository.PROFILE_AUTO -> (autoProfileMatch as? ProfileMatchResult.SingleMatch)?.profile
                        else -> resolvedExplicitProfile
                    }
                    runSimpleAi(action, activeForStyle)
                }
            },
            onDismiss = { showAiSheet = false }
        )
    }

    if (showProfileSelectorSheet) {
        ProfilePickerModalSheet(
            title = stringResource(R.string.profile_picker_title),
            subtitle = stringResource(R.string.profile_picker_subtitle),
            profiles = enabledProfiles,
            showAutoOption = true,
            selectedValue = selectedProfileValue,
            onSelectAuto = {
                showProfileSelectorSheet = false
                onSelectContactProfile(ReplyProfileRepository.PROFILE_AUTO)
            },
            onSelectProfile = { profile ->
                showProfileSelectorSheet = false
                onSelectContactProfile(profile.id)
            },
            onSelectNone = {
                showProfileSelectorSheet = false
                onSelectContactProfile(ReplyProfileRepository.PROFILE_NONE)
            },
            onDismiss = { showProfileSelectorSheet = false }
        )
    }

    if (showGreetingSelectorSheet) {
        GreetingPickerModalSheet(
            currentGreeting = selectedGreeting,
            suggestedGreeting = suggestedGreeting,
            onSelectGreeting = { chosen ->
                showGreetingSelectorSheet = false
                onSelectContactGreeting(chosen)
            },
            onDismiss = { showGreetingSelectorSheet = false }
        )
    }

    val disambiguationMode = pendingDisambiguationMode
    if (disambiguationMode != null) {
        val candidateProfiles = if (disambiguationMode == "ambiguous" && autoProfileMatch is ProfileMatchResult.Ambiguous) {
            autoProfileMatch.candidates.map { it.first }
        } else {
            enabledProfiles
        }
        val subtitle = if (disambiguationMode == "ambiguous") {
            stringResource(R.string.profile_ambiguous_subtitle)
        } else {
            stringResource(R.string.profile_nomatch_subtitle)
        }
        val actionToRun = pendingActionAfterProfile ?: AiWritingAction.GenerateReply
        ProfilePickerModalSheet(
            title = stringResource(R.string.profile_ambiguous_title),
            subtitle = subtitle,
            profiles = candidateProfiles,
            showAutoOption = false,
            selectedValue = "",
            onSelectProfile = { profile ->
                pendingDisambiguationMode = null
                proceedWithProfile(actionToRun, profile)
            },
            onSelectNone = {
                pendingDisambiguationMode = null
                pendingActionAfterProfile = null
                runSimpleAi(actionToRun, null)
            },
            onDismiss = {
                pendingDisambiguationMode = null
                pendingActionAfterProfile = null
            }
        )
    }

    if (wizardState.isOpen && wizardState.profile != null) {
        val activeWizardProfile = wizardState.profile
        ProfileQuestionSheet(
            wizardState = wizardState,
            complexState = complexAnalysisState,
            onSelectOption = { option -> onWizardSelectOption(option) { sub -> handleWizardSubmission(sub) } },
            onDraftInputChange = onWizardDraftInputChange,
            onNext = { onWizardNext { sub -> handleWizardSubmission(sub) } },
            onBack = onWizardBack,
            onSkip = { onWizardSkip { sub -> handleWizardSubmission(sub) } },
            onGenerateNow = { onWizardGenerateNow(false) { sub -> handleWizardSubmission(sub) } },
            onGenerateWithAi = { onWizardGenerateNow(true) { sub -> handleWizardSubmission(sub) } },
            onCancel = {
                pendingActionAfterProfile = null
                onWizardCancel()
                onClearComplexAnalysis()
            },
            onToggleDualDraft = onWizardToggleDualDraft,
            onToggleComplexSection = onWizardToggleComplexSection,
            onAnalyzeComplexity = { onAnalyzeComplexity(activeWizardProfile) },
            onRequestAnswerChange = onWizardRequestAnswerChange
        )
    }

    val conflictData = pendingConflictData
    if (conflictData != null) {
        ConflictResolutionSheet(
            conflicts = conflictData.conflicts,
            onSubmitSolutions = { solutions ->
                pendingConflictData = null
                pendingActionAfterProfile = null
                onRunAiAction(
                    conflictData.action,
                    conflictData.profile,
                    conflictData.profileAnswers,
                    conflictData.complexAnalysis,
                    conflictData.requestAnswers,
                    solutions,
                    conflictData.wantDualDraft,
                    conflictData.wizardQuestions
                )
            },
            onDismiss = {
                pendingConflictData = null
                pendingActionAfterProfile = null
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.chat_delete_confirm_title)) },
            text = { Text(stringResource(R.string.chat_delete_confirm_desc, thread.senderName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteChat()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val pendingSalutation = pendingSalutationConfirm
    if (pendingSalutation != null) {
        AlertDialog(
            onDismissRequest = onDismissSalutationConfirm,
            title = { Text(stringResource(R.string.salutation_rebuild_confirm_title)) },
            text = {
                Text(stringResource(R.string.salutation_rebuild_confirm_desc, pendingSalutation))
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirmSalutationRebuild,
                    modifier = Modifier.testTag("salutation_confirm_rebuild_button")
                ) {
                    Text(stringResource(R.string.salutation_rebuild_confirm_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissSalutationConfirm,
                    modifier = Modifier.testTag("salutation_confirm_cancel_button")
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .navigationBarsPadding()
    ) {
        // Top Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("room_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                    ContactAvatar(name = thread.senderName, size = 38.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = thread.senderName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        AppSourceBadge(
                            isBusiness = thread.isBusinessApp,
                            label = thread.appShortLabel
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { showMenu = true },
                            modifier = Modifier.testTag("room_more_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = stringResource(R.string.cd_more_options)
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.room_menu_open_wa)) },
                                leadingIcon = {
                                    Icon(Icons.Filled.OpenInNew, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onCopyAndOpenWhatsApp("")
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.room_menu_delete_chat),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.DeleteOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    showDeleteConfirm = true
                                }
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                // Compact per-contact profile selector strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clickable { showProfileSelectorSheet = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("room_profile_selector_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = profileChipLabel,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Filled.ExpandMore,
                            contentDescription = stringResource(R.string.profile_picker_title),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Saran sapaan otomatis jika nama kontak diawali Pak, Bu, Mas, atau Mbak
                AnimatedVisibility(visible = showGreetingSuggestion) {
                    val suggested = suggestedGreeting.orEmpty()
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("room_greeting_suggestion_bar")
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.greeting_suggestion_banner, suggested),
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .heightIn(min = 48.dp)
                                        .clickable { onSelectContactGreeting(suggested) }
                                        .testTag("room_greeting_suggestion_apply")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.greeting_suggestion_apply, suggested),
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSecondary
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        onSelectContactGreeting(ReplyProfileRepository.DEFAULT_GREETING)
                                    },
                                    modifier = Modifier.testTag("room_greeting_suggestion_dismiss")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.cd_dismiss_greeting_suggestion),
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }

        // Messages List
        if (messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.room_empty_messages),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("room_messages_list"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(
                    items = messages,
                    key = { _, msg -> msg.id }
                ) { index, msg ->
                    val showDateHeader = index == 0 ||
                        !isSameCalendarDay(messages[index - 1].timestamp, msg.timestamp)

                    if (showDateHeader) {
                        DateSeparatorChip(
                            label = formatDateSeparator(msg.timestamp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }

                    ChatBubble(
                        message = msg,
                        onTapUnsent = { onCopyAndOpenWhatsApp(msg.text) }
                    )
                }
            }
        }

        // AI Status / Draft Controls Bar
        AnimatedVisibility(visible = composerState.isGeneratingAi) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.room_ai_generating),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = (composerState.hasAiDraftApplied || composerState.isTemplateDraft) &&
                !composerState.isGeneratingAi
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (composerState.isTemplateDraft) {
                                Icons.Filled.Description
                            } else {
                                Icons.Filled.AutoAwesome
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        val infoLabel = if (composerState.isTemplateDraft) {
                            stringResource(
                                R.string.room_template_bar_label,
                                composerState.lastProfileName ?: "-"
                            )
                        } else {
                            buildString {
                                append("Draf AI")
                                composerState.lastAiLabel?.let { append(" · $it") }
                                composerState.lastProfileName?.let { append(" · Profil: $it") }
                                composerState.lastAiProviderLabel?.let { append(" ($it)") }
                            }
                        }
                        Text(
                            text = infoLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (composerState.isTemplateDraft) {
                                Modifier.testTag("template_draft_banner")
                            } else {
                                Modifier
                            }
                        )
                    }
                    // Switcher dua draf (Lunak / Tegas) untuk kasus sensitif
                    if (composerState.hasAiDraftApplied && composerState.dualDrafts != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(
                                "lunak" to stringResource(R.string.profile_dual_draft_soft),
                                "tegas" to stringResource(R.string.profile_dual_draft_firm)
                            ).forEach { (key, label) ->
                                val selected = composerState.selectedDraftVariant == key
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        }
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .heightIn(min = 48.dp)
                                        .clickable { onSelectDualDraftVariant(key) }
                                        .testTag("ai_draft_variant_$key")
                                ) {
                                    androidx.compose.foundation.layout.Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (composerState.hasAiDraftApplied) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable(onClick = onRegenerateAi)
                                    .testTag("ai_regenerate_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.room_ai_bar_regenerate),
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            if (!composerState.isPolishedFromTemplate && composerState.originalTextBeforeAi != null) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable(onClick = onRestoreOriginalText)
                                        .testTag("ai_restore_original_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Undo,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.room_ai_bar_restore),
                                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Failed-send notice banner (keeps composer text intact until explicitly cleared)
        AnimatedVisibility(visible = composerState.sendFailedMessage != null) {
            val recipientName = composerState.sendFailedRecipientName ?: thread.senderName
            val draftToOpen = composerState.text.ifBlank { composerState.sendFailedText.orEmpty() }
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("room_send_failed_banner")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = composerState.sendFailedMessage
                                    ?: stringResource(R.string.room_send_failed_status),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = stringResource(R.string.room_send_failed_recipient, recipientName),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .heightIn(min = 48.dp)
                                .clickable { onCopyAndOpenWhatsApp(draftToOpen) }
                                .testTag("room_failed_open_wa_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.OpenInNew,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onError,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.room_send_failed_open_wa),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onError
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .heightIn(min = 48.dp)
                                .clickable(onClick = onClearComposer)
                                .testTag("room_composer_clear_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.room_composer_clear),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // Composer Bar (Input, AI Button, Separate Send Button)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                // Sapaan & Pilihan Salam di atas draf
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("room_salutation_bar"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .heightIn(min = 48.dp)
                            .clickable { showGreetingSelectorSheet = true }
                            .testTag("room_greeting_selector_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Person,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = stringResource(R.string.greeting_chip_format, selectedGreeting),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 130.dp)
                            )
                            Icon(
                                imageVector = Icons.Filled.ExpandMore,
                                contentDescription = stringResource(R.string.greeting_picker_title),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    VerticalDivider(
                        modifier = Modifier.height(22.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )

                    val showWaalaikumsalam = hasIncomingSalam ||
                        selectedSalutation.equals(
                            ReplyProfileRepository.SALUTATION_WAALAIKUMSALAM,
                            ignoreCase = true
                        )
                    val salutationOptions = buildList {
                        add(
                            Triple(
                                ReplyProfileRepository.DEFAULT_SALUTATION,
                                stringResource(R.string.salutation_halo),
                                "room_salutation_halo"
                            )
                        )
                        add(
                            Triple(
                                ReplyProfileRepository.SALUTATION_ASSALAMUALAIKUM,
                                stringResource(R.string.salutation_assalamualaikum),
                                "room_salutation_assalamualaikum"
                            )
                        )
                        if (showWaalaikumsalam) {
                            add(
                                Triple(
                                    ReplyProfileRepository.SALUTATION_WAALAIKUMSALAM,
                                    stringResource(R.string.salutation_waalaikumsalam),
                                    "room_salutation_waalaikumsalam"
                                )
                            )
                        }
                    }

                    salutationOptions.forEach { (value, label, tag) ->
                        val isSelected = selectedSalutation.equals(value, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .heightIn(min = 48.dp)
                                .clickable { onSelectContactSalutation(value) }
                                .testTag(tag)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Dedicated AI button
                    val hasTemplateCapableProfile = remember(enabledProfiles) {
                        enabledProfiles.any { it.templates.isNotEmpty() }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !composerState.isGeneratingAi) {
                                if (hasAnyApiConfigured || hasTemplateCapableProfile) {
                                    showAiSheet = true
                                } else {
                                    onOpenSettings()
                                }
                            }
                            .testTag("room_ai_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = stringResource(R.string.cd_ai_assistant),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    // Editable text field
                    OutlinedTextField(
                        value = composerState.text,
                        onValueChange = onComposerTextChange,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.room_composer_hint),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        trailingIcon = if (composerState.text.isNotEmpty()) {
                            {
                                IconButton(
                                    onClick = onClearComposer,
                                    modifier = Modifier.testTag("room_composer_clear_icon")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.cd_clear_composer),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        maxLines = 5,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("room_composer_input")
                    )

                    // Separate Send button
                    val canSend = composerState.text.isNotBlank() && !composerState.isSending
                    Surface(
                        shape = CircleShape,
                        color = if (canSend) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canSend, onClick = onSendMessage)
                            .testTag("room_send_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = stringResource(R.string.cd_send_message),
                                tint = if (canSend) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Tombol di bawah draf templat: "Haluskan dengan AI" dan "Kembalikan"
                AnimatedVisibility(
                    visible = (composerState.isTemplateDraft || composerState.isPolishedFromTemplate) &&
                        !composerState.isGeneratingAi
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp)
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(50))
                                .heightIn(min = 48.dp)
                                .clickable(onClick = onPolishTemplateDraft)
                                .testTag("template_polish_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.room_template_polish),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .heightIn(min = 48.dp)
                                .clickable(onClick = onRestoreOriginalText)
                                .testTag("template_restore_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Undo,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.room_template_restore),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DateSeparatorChip(
    label: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessageEntity,
    onTapUnsent: () -> Unit
) {
    val isOutgoing = message.isOutgoing
    val status = DeliveryStatus.fromString(message.deliveryStatus)
    val isFailed = isOutgoing && status == DeliveryStatus.FAILED

    val bubbleShape = if (isOutgoing) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    } else {
        RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    }

    val bubbleColor = when {
        isFailed -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f)
        isOutgoing -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val textColor = when {
        isFailed -> MaterialTheme.colorScheme.onErrorContainer
        isOutgoing -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val border = when {
        isFailed -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
        isOutgoing -> null
        else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = bubbleShape,
            color = bubbleColor,
            border = border,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .then(
                    if (isFailed) {
                        Modifier
                            .clip(bubbleShape)
                            .clickable(onClick = onTapUnsent)
                    } else {
                        Modifier
                    }
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = textColor
                )
                Spacer(Modifier.height(3.dp))
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = formatBubbleTime(message.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = textColor.copy(alpha = 0.7f)
                    )
                    if (isOutgoing) {
                        if (isFailed) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = stringResource(R.string.room_unsent_badge),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(13.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.DoneAll,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }

        if (isFailed) {
            Row(
                modifier = Modifier
                    .padding(top = 3.dp, end = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onTapUnsent)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "${stringResource(R.string.room_unsent_badge)} · ${stringResource(R.string.room_retry_or_open)}",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
