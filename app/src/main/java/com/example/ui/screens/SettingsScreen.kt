package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AiProviderDetector
import com.example.data.ApiKeyValidationResult
import com.example.data.SecureKeyStore
import com.example.model.AiModelOption
import com.example.model.AiProvider
import com.example.model.AppSettings
import com.example.model.ReplyProfile
import com.example.ui.components.BackupApiKeyCard
import com.example.ui.components.ModelPickerSheet
import com.example.ui.components.ReplyProfilesCard
import com.example.ui.components.SectionCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.providerAccentColor
import com.example.viewmodel.ApiKeyTestUiState
import com.example.viewmodel.GitHubProfileSyncUiState
import com.example.viewmodel.ModelFetchUiState

@Composable
fun SettingsScreen(
    settings: AppSettings,
    modelFetchState: ModelFetchUiState,
    backupModelFetchState: ModelFetchUiState,
    primaryTestState: ApiKeyTestUiState,
    backupTestState: ApiKeyTestUiState,
    isKeystoreEncrypted: Boolean,
    isNotificationAccessGranted: Boolean,
    onBack: () -> Unit,
    onToggleWaPersonal: (Boolean) -> Unit,
    onToggleWaBusiness: (Boolean) -> Unit,
    onSaveApiConfig: (apiKey: String, modelId: String) -> Unit,
    onClearApiKey: () -> Unit,
    onFetchModels: (apiKey: String) -> Unit,
    onTestPrimaryApiKey: (apiKey: String, modelId: String) -> Unit,
    onClearPrimaryTestResult: () -> Unit,
    onSaveBackupApiConfig: (apiKey: String, modelId: String) -> Unit,
    onClearBackupApiKey: () -> Unit,
    onFetchBackupModels: (apiKey: String) -> Unit,
    onTestBackupApiKey: (apiKey: String, modelId: String) -> Unit,
    onClearBackupTestResult: () -> Unit,
    onToggleFavoriteModel: (provider: AiProvider, modelId: String) -> Boolean,
    replyProfiles: List<ReplyProfile>,
    githubSyncState: GitHubProfileSyncUiState,
    onImportProfile: (rawMarkdown: String, fileName: String?) -> Result<ReplyProfile>,
    onUpdateProfile: (profileId: String, newMarkdown: String) -> Result<ReplyProfile>,
    onToggleProfileEnabled: (profileId: String, enabled: Boolean) -> Unit,
    onDeleteProfile: (profileId: String) -> Unit,
    onShareProfile: (ReplyProfile) -> Unit,
    onSyncProfilesFromGitHub: (repoInput: String, branchInput: String, tokenInput: String) -> Unit,
    onClearGitHubToken: () -> Unit,
    onShowMessage: (String) -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onClearAllChats: () -> Unit,
    onToggleDevLog: (Boolean) -> Unit = {},
    onOpenInsights: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    var showClearConfirm by remember { mutableStateOf(false) }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_chats_confirm_title)) },
            text = { Text(stringResource(R.string.settings_clear_chats_confirm_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        onClearAllChats()
                    },
                    modifier = Modifier.testTag("confirm_clear_all_chats_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_clear_all),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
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
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Sumber Chat (WhatsApp & WhatsApp Business)
            item {
                SectionCard {
                    SectionHeader(
                        title = stringResource(R.string.settings_section_sources),
                        icon = Icons.Filled.Forum
                    )

                    SourceToggleRow(
                        title = stringResource(R.string.settings_wa_personal),
                        subtitle = stringResource(R.string.settings_wa_desc),
                        checked = settings.waPersonalEnabled,
                        onCheckedChange = onToggleWaPersonal,
                        testTag = "toggle_wa_personal"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

                    SourceToggleRow(
                        title = stringResource(R.string.settings_wa_business),
                        subtitle = stringResource(R.string.settings_wab_desc),
                        checked = settings.waBusinessEnabled,
                        onCheckedChange = onToggleWaBusiness,
                        testTag = "toggle_wa_business"
                    )

                    Text(
                        text = stringResource(R.string.settings_sources_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 2. API Key Utama
            item {
                PrimaryApiKeyCard(
                    settings = settings,
                    modelFetchState = modelFetchState,
                    testState = primaryTestState,
                    isKeystoreEncrypted = isKeystoreEncrypted,
                    onSaveApiConfig = onSaveApiConfig,
                    onClearApiKey = onClearApiKey,
                    onFetchModels = onFetchModels,
                    onTestPrimaryKey = onTestPrimaryApiKey,
                    onClearTestResult = onClearPrimaryTestResult,
                    onToggleFavoriteModel = onToggleFavoriteModel
                )
            }

            // 3. API Key Cadangan (opsional)
            item {
                BackupApiKeyCard(
                    settings = settings,
                    modelFetchState = backupModelFetchState,
                    testState = backupTestState,
                    isKeystoreEncrypted = isKeystoreEncrypted,
                    onSaveBackupConfig = onSaveBackupApiConfig,
                    onClearBackupKey = onClearBackupApiKey,
                    onFetchBackupModels = onFetchBackupModels,
                    onTestBackupKey = onTestBackupApiKey,
                    onClearTestResult = onClearBackupTestResult,
                    onToggleFavoriteModel = onToggleFavoriteModel
                )
            }

            // 4. Profil Balasan (.md)
            item {
                ReplyProfilesCard(
                    profiles = replyProfiles,
                    githubSyncState = githubSyncState,
                    onImportProfile = onImportProfile,
                    onUpdateProfile = onUpdateProfile,
                    onToggleEnabled = onToggleProfileEnabled,
                    onDeleteProfile = onDeleteProfile,
                    onShareProfile = onShareProfile,
                    onSyncFromGitHub = onSyncProfilesFromGitHub,
                    onClearGitHubToken = onClearGitHubToken,
                    onShowMessage = onShowMessage
                )
            }

            // 5. Izin & Penyimpanan Lokal
            item {
                SectionCard {
                    SectionHeader(
                        title = stringResource(R.string.settings_section_privacy),
                        icon = Icons.Filled.Shield
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_notif_access_title),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (isNotificationAccessGranted) {
                                    stringResource(R.string.settings_notif_granted)
                                } else {
                                    stringResource(R.string.settings_notif_denied)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isNotificationAccessGranted) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenNotificationAccess,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("settings_notif_access_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsActive,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isNotificationAccessGranted) "Atur" else "Izinkan")
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.settings_encryption_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (isKeystoreEncrypted) {
                                stringResource(R.string.settings_encryption_desc)
                            } else {
                                stringResource(R.string.settings_encryption_fallback)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.settings_retention_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.settings_retention_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

                    SourceToggleRow(
                        title = stringResource(R.string.settings_dev_log_title),
                        subtitle = stringResource(R.string.settings_dev_log_desc),
                        checked = settings.devLogEnabled,
                        onCheckedChange = onToggleDevLog,
                        testTag = "toggle_dev_log"
                    )

                    OutlinedButton(
                        onClick = onOpenInsights,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_open_insights_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Insights,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(R.string.settings_open_insights))
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

                    OutlinedButton(
                        onClick = { showClearConfirm = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_clear_all_chats_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.settings_clear_chats_title),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun SourceToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrimaryApiKeyCard(
    settings: AppSettings,
    modelFetchState: ModelFetchUiState,
    testState: ApiKeyTestUiState,
    isKeystoreEncrypted: Boolean,
    onSaveApiConfig: (apiKey: String, modelId: String) -> Unit,
    onClearApiKey: () -> Unit,
    onFetchModels: (apiKey: String) -> Unit,
    onTestPrimaryKey: (apiKey: String, modelId: String) -> Unit,
    onClearTestResult: () -> Unit,
    onToggleFavoriteModel: (provider: AiProvider, modelId: String) -> Boolean
) {
    val context = LocalContext.current
    var draftKey by rememberSaveable { mutableStateOf("") }
    var showKey by rememberSaveable { mutableStateOf(false) }
    var draftModel by rememberSaveable(settings.selectedModel) { mutableStateOf(settings.selectedModel) }
    var showModelPicker by remember { mutableStateOf(false) }

    val hasSavedKey = settings.isConfigured
    val savedMaskedKey = remember(settings.apiKey) { SecureKeyStore.maskApiKey(settings.apiKey) }
    val normalizedDraftKey = remember(draftKey) { SecureKeyStore.normalizeApiKey(draftKey) }
    val keyValidation = remember(draftKey) { SecureKeyStore.validateApiKeyFormat(draftKey) }
    val isDraftWhitespaceOnly = draftKey.isNotEmpty() && normalizedDraftKey.isEmpty()
    val isDraftInvalid = normalizedDraftKey.isNotEmpty() && !keyValidation.isValid
    val detectedProvider = remember(normalizedDraftKey, settings.apiKey) {
        if (normalizedDraftKey.isNotEmpty()) {
            SecureKeyStore.resolveProvider(normalizedDraftKey)
        } else {
            SecureKeyStore.resolveProvider(settings.apiKey)
        }
    }
    val favoriteIds = remember(detectedProvider, settings.favoriteModels) {
        settings.favoriteModelIdsFor(detectedProvider)
    }
    val availableModels = remember(detectedProvider, modelFetchState.models, modelFetchState.provider, favoriteIds) {
        val baseModels = if (modelFetchState.models.isNotEmpty() && modelFetchState.provider == detectedProvider) {
            modelFetchState.models
        } else {
            AiProviderDetector.defaultModelsFor(detectedProvider)
        }
        AiProviderDetector.mergeAndSortModelsWithFavorites(baseModels, favoriteIds)
    }
    val effectiveFetchKey = normalizedDraftKey.ifEmpty { settings.apiKey }
    val canFetch = detectedProvider != AiProvider.UNKNOWN &&
        (keyValidation.isValid || (normalizedDraftKey.isEmpty() && hasSavedKey))
    val effectiveDisplayModel = draftModel.ifBlank { detectedProvider.defaultFastModel }
    val isCurrentModelFavorite = detectedProvider != AiProvider.UNKNOWN &&
        effectiveDisplayModel in favoriteIds

    LaunchedEffect(settings.apiKey) {
        if (settings.apiKey.isNotBlank() && normalizedDraftKey == settings.apiKey) {
            draftKey = ""
            showKey = false
        }
    }

    LaunchedEffect(detectedProvider) {
        if (detectedProvider != AiProvider.UNKNOWN) {
            val currentValid = availableModels.any { it.id == draftModel }
            if (draftModel.isBlank() || !currentValid) {
                draftModel = detectedProvider.defaultFastModel
            }
        }
    }

    if (showModelPicker && detectedProvider != AiProvider.UNKNOWN) {
        ModelPickerSheet(
            title = stringResource(R.string.settings_model_picker_title, detectedProvider.displayName),
            provider = detectedProvider,
            models = availableModels,
            favoriteModelIds = favoriteIds,
            selectedModel = effectiveDisplayModel,
            tagPrefix = "primary",
            onSelect = { modelId ->
                if (modelId != draftModel) {
                    onClearTestResult()
                }
                draftModel = modelId
                showModelPicker = false
            },
            onToggleFavorite = onToggleFavoriteModel,
            onDismiss = { showModelPicker = false }
        )
    }

    SectionCard {
        SectionHeader(
            title = stringResource(R.string.settings_section_api),
            icon = Icons.Filled.Key
        )

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("primary_api_key_status"),
            shape = RoundedCornerShape(14.dp),
            color = if (hasSavedKey) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            },
            border = BorderStroke(
                1.dp,
                if (hasSavedKey) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }
            )
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (hasSavedKey) Icons.Filled.Lock else Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = if (hasSavedKey) {
                        providerAccentColor(settings.detectedProvider)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hasSavedKey) {
                            settings.detectedProvider.displayName
                        } else {
                            stringResource(R.string.settings_provider_empty)
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (hasSavedKey) {
                            val storage = if (isKeystoreEncrypted) "Android Keystore" else "Mode privat lokal"
                            "Kunci: $savedMaskedKey · $storage"
                        } else {
                            stringResource(R.string.settings_supported_prefixes)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(
                    text = if (hasSavedKey) "Aktif" else "Kosong",
                    containerColor = if (hasSavedKey) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    contentColor = if (hasSavedKey) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }

        OutlinedTextField(
            value = draftKey,
            onValueChange = {
                if (it != draftKey) {
                    onClearTestResult()
                }
                draftKey = it
            },
            label = {
                Text(if (hasSavedKey) "Ganti API Key utama" else stringResource(R.string.settings_api_key_label))
            },
            placeholder = { Text(stringResource(R.string.settings_api_key_hint)) },
            singleLine = true,
            isError = isDraftInvalid || isDraftWhitespaceOnly,
            textStyle = MaterialTheme.typography.labelMedium,
            visualTransformation = if (showKey) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            supportingText = {
                val message = when {
                    isDraftWhitespaceOnly -> "API Key tidak boleh hanya berisi spasi."
                    isDraftInvalid && keyValidation is ApiKeyValidationResult.Invalid -> keyValidation.message
                    keyValidation is ApiKeyValidationResult.Valid ->
                        "Format valid · ${detectedProvider.displayName}"
                    hasSavedKey -> "Biarkan kosong jika tidak ingin mengganti kunci utama."
                    else -> stringResource(R.string.settings_api_storage_note)
                }
                val tint = when {
                    isDraftInvalid || isDraftWhitespaceOnly -> MaterialTheme.colorScheme.error
                    keyValidation is ApiKeyValidationResult.Valid -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(text = message, color = tint)
            },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clipText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!clipText.isNullOrBlank()) {
                                val normalized = SecureKeyStore.normalizeApiKey(clipText)
                                if (normalized != draftKey) {
                                    onClearTestResult()
                                }
                                draftKey = normalized
                            }
                        },
                        modifier = Modifier.testTag("paste_api_key_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentPaste,
                            contentDescription = stringResource(R.string.cd_paste_key),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { showKey = !showKey },
                        modifier = Modifier.testTag("toggle_api_key_visibility")
                    ) {
                        Icon(
                            imageVector = if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(R.string.cd_toggle_visibility),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("primary_api_key_input")
        )

        AnimatedVisibility(visible = detectedProvider != AiProvider.UNKNOWN) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { showModelPicker = true }
                        .testTag("open_model_picker_button"),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Model AI (${detectedProvider.shortName})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isCurrentModelFavorite) {
                                    Icon(
                                        imageVector = Icons.Filled.Star,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    text = effectiveDisplayModel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Filled.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onFetchModels(effectiveFetchKey) },
                        enabled = !modelFetchState.isLoading && canFetch,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("fetch_models_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (modelFetchState.isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Filled.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.settings_fetch_models),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            onTestPrimaryKey(
                                effectiveFetchKey,
                                draftModel.ifBlank { detectedProvider.defaultFastModel }
                            )
                        },
                        enabled = !testState.isTesting && canFetch,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("test_primary_api_key_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (testState.isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.settings_testing_key),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.settings_test_key),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (!modelFetchState.message.isNullOrBlank() && modelFetchState.provider == detectedProvider) {
                    Text(
                        text = modelFetchState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (modelFetchState.isError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }

                if (!testState.message.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("primary_api_key_test_result"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (testState.isSuccess) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (testState.isSuccess) Icons.Filled.Check else Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = if (testState.isSuccess) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = testState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (testState.isSuccess) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                }
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (hasSavedKey || draftKey.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        draftKey = ""
                        draftModel = ""
                        showKey = false
                        onClearTestResult()
                        onClearApiKey()
                    },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("clear_api_key_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Clear,
                        contentDescription = stringResource(R.string.cd_clear_key),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Button(
                onClick = {
                    val keyToSave = if (keyValidation is ApiKeyValidationResult.Valid) {
                        keyValidation.normalizedKey
                    } else {
                        settings.apiKey
                    }
                    if (keyToSave.isNotBlank()) {
                        onSaveApiConfig(
                            keyToSave,
                            draftModel.ifBlank { detectedProvider.defaultFastModel }
                        )
                    }
                },
                enabled = (keyValidation.isValid || (normalizedDraftKey.isEmpty() && hasSavedKey && draftModel != settings.selectedModel)) &&
                    detectedProvider != AiProvider.UNKNOWN,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("save_api_key_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Save,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_save_key))
            }
        }
    }
}
