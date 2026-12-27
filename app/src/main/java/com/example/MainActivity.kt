package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.service.WhatsAppNotificationListenerService
import com.example.ui.screens.ChatListScreen
import com.example.ui.screens.ChatRoomScreen
import com.example.ui.screens.InsightsScreen
import com.example.ui.screens.NewChatScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AsistenChatTheme
import com.example.viewmodel.MainViewModel

private enum class AppScreen {
    CHAT_LIST,
    CHAT_ROOM,
    NEW_CHAT,
    SETTINGS,
    INSIGHTS
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AsistenChatTheme {
                AsistenChatApp(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun AsistenChatApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allThreads by viewModel.allThreads.collectAsStateWithLifecycle()
    val filteredThreads by viewModel.filteredThreads.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val activeThread by viewModel.activeThread.collectAsStateWithLifecycle()
    val activeMessages by viewModel.activeMessages.collectAsStateWithLifecycle()
    val composerState by viewModel.composerState.collectAsStateWithLifecycle()
    val newChatState by viewModel.newChatState.collectAsStateWithLifecycle()
    val modelFetchState by viewModel.modelFetchState.collectAsStateWithLifecycle()
    val backupModelFetchState by viewModel.backupModelFetchState.collectAsStateWithLifecycle()
    val primaryTestState by viewModel.primaryTestState.collectAsStateWithLifecycle()
    val backupTestState by viewModel.backupTestState.collectAsStateWithLifecycle()
    val replyProfiles by viewModel.replyProfiles.collectAsStateWithLifecycle()
    val githubSyncState by viewModel.githubSyncState.collectAsStateWithLifecycle()
    val complexAnalysisState by viewModel.complexAnalysisState.collectAsStateWithLifecycle()
    val wizardState by viewModel.wizardState.collectAsStateWithLifecycle()
    val activeContactProfileSelection by viewModel.activeContactProfileSelection.collectAsStateWithLifecycle()
    val activeContactGreeting by viewModel.activeContactGreeting.collectAsStateWithLifecycle()
    val activeHasExplicitGreeting by viewModel.activeHasExplicitGreeting.collectAsStateWithLifecycle()
    val activeContactSalutation by viewModel.activeContactSalutation.collectAsStateWithLifecycle()
    val activeHasIncomingSalam by viewModel.activeHasIncomingSalam.collectAsStateWithLifecycle()
    val pendingSalutationConfirm by viewModel.pendingSalutationConfirm.collectAsStateWithLifecycle()
    val activeAutoProfileMatch by viewModel.activeAutoProfileMatch.collectAsStateWithLifecycle()
    val isAccessGranted by viewModel.isNotificationAccessGranted.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()
    val insightLogs by viewModel.insightLogs.collectAsStateWithLifecycle()
    val insightsSummary by viewModel.insightsSummary.collectAsStateWithLifecycle()
    val isImportingHistory by viewModel.isImportingHistory.collectAsStateWithLifecycle()

    var currentScreen by rememberSaveable { mutableStateOf(AppScreen.CHAT_LIST) }
    var previousScreenBeforeSettings by rememberSaveable { mutableStateOf(AppScreen.CHAT_LIST) }
    var previousScreenBeforeInsights by rememberSaveable { mutableStateOf(AppScreen.CHAT_LIST) }

    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeToast()
    }

    LaunchedEffect(activeThread, currentScreen) {
        if (currentScreen == AppScreen.CHAT_ROOM && activeThread == null) {
            currentScreen = AppScreen.CHAT_LIST
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.statusBars
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                AnimatedContent(
                    targetState = currentScreen,
                    transitionSpec = {
                        fadeIn(animationSpec = tween(180)) togetherWith
                            fadeOut(animationSpec = tween(140))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp),
                    label = "screen_content"
                ) { screen ->
                    when (screen) {
                        AppScreen.CHAT_LIST -> ChatListScreen(
                            threads = filteredThreads,
                            allThreadsCount = allThreads.size,
                            searchQuery = searchQuery,
                            settings = settings,
                            isNotificationAccessGranted = isAccessGranted,
                            onSearchChange = viewModel::setSearchQuery,
                            onOpenChat = { contactKey ->
                                viewModel.openChat(contactKey)
                                currentScreen = AppScreen.CHAT_ROOM
                            },
                            onNewChat = {
                                viewModel.prepareNewChat()
                                currentScreen = AppScreen.NEW_CHAT
                            },
                            onDeleteChat = viewModel::deleteChat,
                            onOpenSettings = {
                                previousScreenBeforeSettings = AppScreen.CHAT_LIST
                                currentScreen = AppScreen.SETTINGS
                            },
                            onRequestNotificationAccess = {
                                WhatsAppNotificationListenerService.openNotificationAccessSettings(context)
                            },
                            onOpenInsights = {
                                previousScreenBeforeInsights = AppScreen.CHAT_LIST
                                currentScreen = AppScreen.INSIGHTS
                            }
                        )

                        AppScreen.NEW_CHAT -> NewChatScreen(
                            state = newChatState,
                            hasAnyApiConfigured = settings.hasAnyApiConfigured,
                            onBack = { currentScreen = AppScreen.CHAT_LIST },
                            onPhoneChange = viewModel::updateNewChatPhone,
                            onPickedContact = viewModel::setNewChatPickedContact,
                            onClearPickedContact = viewModel::clearNewChatPickedContact,
                            onSelectPackage = viewModel::updateNewChatPackage,
                            onComposerTextChange = viewModel::updateNewChatText,
                            onRunAiAction = viewModel::runNewChatAiAction,
                            onRegenerateAi = viewModel::regenerateNewChatAi,
                            onRestoreOriginalText = viewModel::restoreNewChatOriginalText,
                            onOpenInWhatsApp = viewModel::openNewChatInWhatsApp,
                            onOpenSettings = {
                                previousScreenBeforeSettings = AppScreen.NEW_CHAT
                                currentScreen = AppScreen.SETTINGS
                            },
                            onShowMessage = viewModel::showInfoMessage
                        )

                        AppScreen.CHAT_ROOM -> {
                            val thread = activeThread
                            if (thread != null) {
                                ChatRoomScreen(
                                    thread = thread,
                                    messages = activeMessages,
                                    composerState = composerState,
                                    hasAnyApiConfigured = settings.hasAnyApiConfigured,
                                    replyProfiles = replyProfiles,
                                    selectedProfileValue = activeContactProfileSelection,
                                    autoProfileMatch = activeAutoProfileMatch,
                                    selectedGreeting = activeContactGreeting,
                                    hasExplicitGreeting = activeHasExplicitGreeting,
                                    selectedSalutation = activeContactSalutation,
                                    hasIncomingSalam = activeHasIncomingSalam,
                                    pendingSalutationConfirm = pendingSalutationConfirm,
                                    complexAnalysisState = complexAnalysisState,
                                    wizardState = wizardState,
                                    onSelectContactProfile = viewModel::setActiveContactProfileSelection,
                                    onSelectContactGreeting = viewModel::setActiveContactGreeting,
                                    onSelectContactSalutation = viewModel::selectActiveContactSalutation,
                                    onConfirmSalutationRebuild = viewModel::confirmSalutationRebuild,
                                    onDismissSalutationConfirm = viewModel::dismissSalutationConfirm,
                                    onOpenProfileWizard = viewModel::openProfileWizard,
                                    onWizardSelectOption = viewModel::wizardSelectOption,
                                    onWizardDraftInputChange = viewModel::updateWizardDraftInput,
                                    onWizardNext = viewModel::wizardNextStep,
                                    onWizardBack = viewModel::wizardGoBack,
                                    onWizardSkip = viewModel::wizardSkipStep,
                                    onWizardGenerateNow = viewModel::wizardGenerateNow,
                                    onWizardCancel = viewModel::dismissProfileWizard,
                                    onWizardToggleDualDraft = viewModel::updateWizardDualDraft,
                                    onWizardToggleComplexSection = viewModel::toggleWizardComplexSection,
                                    onWizardRequestAnswerChange = viewModel::updateWizardRequestAnswer,
                                    onAnalyzeComplexity = viewModel::analyzeActiveChatComplexity,
                                    onCheckAnswerConflicts = viewModel::checkAnswerConflicts,
                                    onClearComplexAnalysis = viewModel::clearComplexAnalysis,
                                    onSelectDualDraftVariant = viewModel::selectDualDraftVariant,
                                    onApplyTemplateDraft = viewModel::applyTemplateDraft,
                                    onPolishTemplateDraft = viewModel::polishTemplateDraftWithAi,
                                    onBack = {
                                        viewModel.closeChat()
                                        currentScreen = AppScreen.CHAT_LIST
                                    },
                                    onComposerTextChange = viewModel::updateComposerText,
                                    onClearComposer = viewModel::clearComposerText,
                                    onRunAiAction = { action, profile, profileAnswers, complexAnalysis, requestAnswers, conflictSolutions, wantDualDraft, wizardQuestions ->
                                        viewModel.runAiAction(
                                            action = action,
                                            activeProfile = profile,
                                            profileAnswers = profileAnswers,
                                            complexAnalysis = complexAnalysis,
                                            requestAnswers = requestAnswers,
                                            conflictSolutions = conflictSolutions,
                                            requestDualDraft = wantDualDraft,
                                            wizardQuestions = wizardQuestions
                                        )
                                    },
                                    onRegenerateAi = viewModel::regenerateLastAiAction,
                                    onRestoreOriginalText = viewModel::restoreOriginalTextBeforeAi,
                                    onSendMessage = viewModel::sendCurrentMessage,
                                    onCopyAndOpenWhatsApp = { text ->
                                        viewModel.copyAndOpenWhatsApp(text, thread)
                                    },
                                    onDeleteChat = {
                                        viewModel.deleteChat(thread.contactKey)
                                        currentScreen = AppScreen.CHAT_LIST
                                    },
                                    onOpenSettings = {
                                        previousScreenBeforeSettings = AppScreen.CHAT_ROOM
                                        currentScreen = AppScreen.SETTINGS
                                    }
                                )
                            }
                        }

                        AppScreen.SETTINGS -> SettingsScreen(
                            settings = settings,
                            modelFetchState = modelFetchState,
                            backupModelFetchState = backupModelFetchState,
                            primaryTestState = primaryTestState,
                            backupTestState = backupTestState,
                            isKeystoreEncrypted = viewModel.isKeystoreEncrypted,
                            isNotificationAccessGranted = isAccessGranted,
                            onBack = {
                                currentScreen = when (previousScreenBeforeSettings) {
                                    AppScreen.CHAT_ROOM -> if (activeThread != null) AppScreen.CHAT_ROOM else AppScreen.CHAT_LIST
                                    AppScreen.NEW_CHAT -> AppScreen.NEW_CHAT
                                    else -> AppScreen.CHAT_LIST
                                }
                            },
                            onToggleWaPersonal = viewModel::setWaPersonalEnabled,
                            onToggleWaBusiness = viewModel::setWaBusinessEnabled,
                            onSaveApiConfig = viewModel::saveApiKeyAndModel,
                            onClearApiKey = viewModel::clearApiKey,
                            onFetchModels = viewModel::fetchModels,
                            onTestPrimaryApiKey = viewModel::testPrimaryApiKey,
                            onClearPrimaryTestResult = viewModel::clearPrimaryTestResult,
                            onSaveBackupApiConfig = viewModel::saveBackupApiKeyAndModel,
                            onClearBackupApiKey = viewModel::clearBackupApiKey,
                            onFetchBackupModels = viewModel::fetchBackupModels,
                            onTestBackupApiKey = viewModel::testBackupApiKey,
                            onClearBackupTestResult = viewModel::clearBackupTestResult,
                            onToggleFavoriteModel = viewModel::toggleFavoriteModel,
                            replyProfiles = replyProfiles,
                            githubSyncState = githubSyncState,
                            onImportProfile = viewModel::importProfileMarkdown,
                            onUpdateProfile = viewModel::updateProfileMarkdown,
                            onToggleProfileEnabled = viewModel::setProfileEnabled,
                            onDeleteProfile = viewModel::deleteProfile,
                            onShareProfile = viewModel::shareProfile,
                            onSyncProfilesFromGitHub = viewModel::syncProfilesFromGitHub,
                            onClearGitHubToken = viewModel::clearGitHubToken,
                            onShowMessage = viewModel::showInfoMessage,
                            onOpenNotificationAccess = {
                                WhatsAppNotificationListenerService.openNotificationAccessSettings(context)
                            },
                            onClearAllChats = viewModel::clearAllChats,
                            onToggleDevLog = viewModel::setDevLogEnabled,
                            onOpenInsights = {
                                previousScreenBeforeInsights = AppScreen.SETTINGS
                                currentScreen = AppScreen.INSIGHTS
                            }
                        )

                        AppScreen.INSIGHTS -> InsightsScreen(
                            devLogEnabled = settings.devLogEnabled,
                            logs = insightLogs,
                            summary = insightsSummary,
                            isImportingHistory = isImportingHistory,
                            onImportHistory = viewModel::importHistoryIntoInsights,
                            onBack = {
                                currentScreen = when (previousScreenBeforeInsights) {
                                    AppScreen.SETTINGS -> AppScreen.SETTINGS
                                    else -> AppScreen.CHAT_LIST
                                }
                            },
                            onToggleDevLog = viewModel::setDevLogEnabled,
                            onBuildCsv = viewModel::buildInsightsCsv,
                            onClearAllInsights = viewModel::clearAllInsights,
                            onShowMessage = viewModel::showInfoMessage
                        )
                    }
                }
            }
        }
    }
}
