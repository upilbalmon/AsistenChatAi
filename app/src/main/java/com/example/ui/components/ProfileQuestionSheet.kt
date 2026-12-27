package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileRepository
import com.example.model.ComplexMessageAnalysis
import com.example.model.ConstraintConflict
import com.example.model.ProfileQuestion
import com.example.model.ProfileWizardState
import com.example.model.ReplyProfile
import com.example.viewmodel.ComplexAnalysisUiState

/**
 * Sheet pemilihan profil ketika mode Otomatis tidak menemukan kecocokan tunggal
 * (tidak cocok atau lebih dari satu profil cocok).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilePickerModalSheet(
    title: String,
    subtitle: String,
    profiles: List<ReplyProfile>,
    showAutoOption: Boolean,
    selectedValue: String,
    onSelectAuto: () -> Unit = {},
    onSelectProfile: (ReplyProfile) -> Unit,
    onSelectNone: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.heightIn(min = 2.dp))

            if (showAutoOption) {
                ProfileOptionRow(
                    title = stringResource(R.string.profile_auto_label),
                    subtitle = stringResource(R.string.profile_auto_desc),
                    isSelected = selectedValue == ReplyProfileRepository.PROFILE_AUTO,
                    testTag = "select_profile_auto",
                    onClick = onSelectAuto
                )
            }

            profiles.forEach { profile ->
                val triggerPreview = buildString {
                    if (profile.triggers.isNotEmpty()) {
                        append("Pemicu: ${profile.triggers.take(4).joinToString(", ")}")
                    } else {
                        append(profile.fileName)
                    }
                    if (profile.dualDraft) {
                        append(" · 2 draf")
                    }
                }
                ProfileOptionRow(
                    title = profile.name,
                    subtitle = triggerPreview,
                    isSelected = selectedValue == profile.id,
                    testTag = "select_profile_${profile.id}",
                    onClick = { onSelectProfile(profile) }
                )
            }

            ProfileOptionRow(
                title = stringResource(R.string.profile_none_label),
                subtitle = stringResource(R.string.profile_none_desc),
                isSelected = selectedValue == ReplyProfileRepository.PROFILE_NONE,
                testTag = "select_profile_none",
                onClick = onSelectNone
            )
        }
    }
}

@Composable
private fun ProfileOptionRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        },
        border = BorderStroke(
            1.dp,
            if (isSelected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Description,
                contentDescription = null,
                tint = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Wizard pertanyaan profil (panel bawah, satu pertanyaan per langkah, maks. 6 langkah).
 * Semua state disimpan di ViewModel agar jawaban dan langkah tidak hilang saat Kembali
 * maupun saat layar diputar.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileQuestionSheet(
    wizardState: ProfileWizardState,
    complexState: ComplexAnalysisUiState,
    onSelectOption: (String) -> Unit,
    onDraftInputChange: (String) -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onGenerateNow: () -> Unit,
    onGenerateWithAi: () -> Unit = {},
    onCancel: () -> Unit,
    onToggleDualDraft: (Boolean) -> Unit,
    onToggleComplexSection: () -> Unit,
    onAnalyzeComplexity: () -> Unit,
    onRequestAnswerChange: (Int, String) -> Unit
) {
    val profile = wizardState.profile ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val currentQuestion = wizardState.currentQuestion
    val totalSteps = wizardState.totalSteps
    val stepDisplay = wizardState.stepNumberDisplay
    val progressFraction = if (totalSteps > 0) stepDisplay.toFloat() / totalSteps.toFloat() else 1f

    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header: Nama profil & penanda langkah ("2 dari 5")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (totalSteps > 0) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.testTag("wizard_step_indicator")
                    ) {
                        Text(
                            text = stringResource(R.string.wizard_step_format, stepDisplay, totalSteps),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (totalSteps > 0) {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(50)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            // Catatan langkah yang dilewati otomatis karena sudah terjawab di chat
            if (wizardState.skippedAlreadyAnswered.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_answered_checklist")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckBox,
                            contentDescription = stringResource(R.string.profile_complex_answered_badge),
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(
                                R.string.wizard_auto_skipped_note,
                                wizardState.skippedAlreadyAnswered.size
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            if (currentQuestion == null) {
                // Semua pertanyaan profil sudah terjawab di chat
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.wizard_ready_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.wizard_ready_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                // Satu pertanyaan per langkah dengan animasi transisi ringan
                AnimatedContent(
                    targetState = Triple(
                        wizardState.activeBranchName,
                        wizardState.currentStepIndex,
                        currentQuestion.text
                    ),
                    transitionSpec = {
                        val forward = targetState.second >= initialState.second
                        (slideInHorizontally(animationSpec = tween(180)) { width ->
                            if (forward) width / 4 else -width / 4
                        } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(animationSpec = tween(140)) { width ->
                                if (forward) -width / 4 else width / 4
                            } + fadeOut(tween(140)))
                    },
                    label = "wizard_step_content"
                ) { (_, stepIdx, _) ->
                    val stepQuestion = wizardState.steps.getOrNull(stepIdx) ?: currentQuestion
                    val savedValue = wizardState.answers[stepQuestion.number].orEmpty()
                    val multiSelected = wizardState.selectedMultiOptions[stepQuestion.number].orEmpty()
                    val hasUncheckedOption = ReplyProfileMatcher.isStatusQuestion(stepQuestion) &&
                        stepQuestion.options.any { opt ->
                            ReplyProfileMatcher.isUncheckedStatusAnswer(stepQuestion, opt) &&
                                profile.findBranchKey(opt) == null
                        }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stepQuestion.displayText,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("wizard_question_title")
                        )

                        if (stepQuestion.allowMultiple) {
                            Text(
                                text = stringResource(R.string.wizard_multi_select_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("wizard_multi_select_hint")
                            )
                        } else if (hasUncheckedOption) {
                            Text(
                                text = stringResource(R.string.wizard_unchecked_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (stepQuestion.options.isNotEmpty()) {
                            if (stepQuestion.allowMultiple) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("wizard_multi_chip_group_${stepQuestion.number}")
                                ) {
                                    stepQuestion.options.forEachIndexed { optIdx, option ->
                                        val isSelected = multiSelected.any {
                                            it.trim().equals(option.trim(), ignoreCase = true)
                                        }
                                        WizardMultiOptionChip(
                                            label = option,
                                            isSelected = isSelected,
                                            testTag = "wizard_option_${stepQuestion.number}_$optIdx",
                                            onClick = { onSelectOption(option) }
                                        )
                                    }
                                }
                            } else {
                                // Ketuk pilihan pada pertanyaan satu pilihan langsung lanjut ke langkah berikutnya
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    stepQuestion.options.forEachIndexed { optIdx, option ->
                                        val isSelected = savedValue.equals(option, ignoreCase = true)
                                        WizardOptionCard(
                                            label = option,
                                            isSelected = isSelected,
                                            testTag = "wizard_option_${stepQuestion.number}_$optIdx",
                                            onClick = { onSelectOption(option) }
                                        )
                                    }
                                }
                            }
                        }

                        // Isian bebas dengan tombol Lanjut di setiap langkah
                        OutlinedTextField(
                            value = wizardState.draftInputText,
                            onValueChange = onDraftInputChange,
                            placeholder = { Text(stringResource(R.string.wizard_free_input_hint)) },
                            singleLine = false,
                            maxLines = 3,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wizard_free_input")
                        )
                    }
                }
            }

            if (complexState.isCheckingConflicts) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.profile_conflict_checking),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Tombol navigasi utama: Kembali & Lanjut
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    enabled = wizardState.canGoBack && !complexState.isCheckingConflicts,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("wizard_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.wizard_back))
                }
                Button(
                    onClick = {
                        if (currentQuestion == null) onGenerateNow() else onNext()
                    },
                    enabled = !complexState.isCheckingConflicts,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.3f)
                        .heightIn(min = 48.dp)
                        .testTag("wizard_next_button")
                ) {
                    Text(
                        text = if (currentQuestion == null) {
                            stringResource(R.string.profile_generate_draft)
                        } else {
                            stringResource(R.string.wizard_next)
                        }
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = if (currentQuestion == null) {
                            Icons.Filled.AutoAwesome
                        } else {
                            Icons.AutoMirrored.Filled.ArrowForward
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (wizardState.isComplexMessage || complexState.analysis?.isComplex == true) {
                OutlinedButton(
                    onClick = onGenerateWithAi,
                    enabled = !complexState.isCheckingConflicts,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("wizard_generate_with_ai_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.wizard_generate_with_ai))
                }
            }

            // Tombol sekunder: Lewati, Langsung buat, Batal
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (currentQuestion != null) {
                    TextButton(
                        onClick = onSkip,
                        enabled = !complexState.isCheckingConflicts,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wizard_skip_button")
                    ) {
                        Text(stringResource(R.string.profile_question_skip))
                    }
                }
                TextButton(
                    onClick = onGenerateNow,
                    enabled = !complexState.isCheckingConflicts,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wizard_generate_now_button")
                ) {
                    Text(
                        text = stringResource(R.string.wizard_generate_now),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wizard_cancel_button")
                ) {
                    Text(
                        text = stringResource(R.string.wizard_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            // Opsi dua draf untuk kasus sensitif (tetap berfungsi di wizard)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.profile_dual_draft_toggle),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = wizardState.wantDualDraft,
                    onCheckedChange = onToggleDualDraft,
                    modifier = Modifier.testTag("profile_dual_draft_switch")
                )
            }

            // Fitur pemecahan pesan rumit tetap tersedia secara ringkas tanpa mengganggu wizard
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onToggleComplexSection)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AccountTree,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.profile_complex_breakdown_button),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (wizardState.showComplexSection) {
                        Icons.Filled.ExpandLess
                    } else {
                        Icons.Filled.ExpandMore
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (wizardState.showComplexSection) {
                if (complexState.isAnalyzing) {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = stringResource(R.string.profile_complex_analyzing),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    val analysis = complexState.analysis
                    if (analysis == null) {
                        OutlinedButton(
                            onClick = onAnalyzeComplexity,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("profile_analyze_complex_button")
                        ) {
                            Text(stringResource(R.string.profile_complex_breakdown_button))
                        }
                        complexState.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    } else {
                        ComplexBreakdownSection(
                            analysis = analysis,
                            requestAnswers = wizardState.requestAnswers,
                            onRequestAnswerChange = onRequestAnswerChange
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WizardOptionCard(
    label: String,
    isSelected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.weight(1f)
            )
            if (isSelected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun WizardMultiOptionChip(
    label: String,
    isSelected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(50),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}

@Composable
private fun ComplexBreakdownSection(
    analysis: ComplexMessageAnalysis,
    requestAnswers: Map<Int, String>,
    onRequestAnswerChange: (Int, String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (analysis.constraints.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("complex_constraints_card")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.profile_complex_constraints_title),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    analysis.constraints.forEach { constraint ->
                        Text(
                            text = "• $constraint",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }

        if (analysis.requests.isNotEmpty()) {
            Text(
                text = stringResource(R.string.profile_complex_requests_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )

            analysis.requests.forEach { req ->
                if (req.alreadyAnswered) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("complex_request_answered_${req.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckBox,
                                contentDescription = stringResource(R.string.profile_complex_answered_badge),
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = req.text,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                val detail = req.detectedAnswer?.let { "Terjawab: $it" }
                                    ?: stringResource(R.string.profile_complex_answered_badge)
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                                )
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${req.id}. ${req.text}",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { onRequestAnswerChange(req.id, "") },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(stringResource(R.string.profile_question_skip))
                            }
                        }
                        OutlinedTextField(
                            value = requestAnswers[req.id].orEmpty(),
                            onValueChange = { onRequestAnswerChange(req.id, it) },
                            placeholder = { Text(stringResource(R.string.profile_question_input_hint)) },
                            maxLines = 3,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("complex_request_input_${req.id}")
                        )
                    }
                }
            }
        }
    }
}

/**
 * Sheet resolusi konflik saat jawaban pengguna bertentangan dengan batasan pesan.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConflictResolutionSheet(
    conflicts: List<ConstraintConflict>,
    onSubmitSolutions: (Map<Int, String>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val solutions = remember(conflicts) { mutableStateMapOf<Int, String>() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = stringResource(R.string.profile_conflict_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = stringResource(R.string.profile_conflict_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            conflicts.forEachIndexed { idx, conflict ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Batasan: ${conflict.constraintText}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        if (conflict.userAnswer.isNotBlank()) {
                            Text(
                                text = "Jawaban Anda: ${conflict.userAnswer}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Text(
                            text = conflict.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                        )
                        OutlinedTextField(
                            value = solutions[idx].orEmpty(),
                            onValueChange = { solutions[idx] = it },
                            placeholder = { Text(stringResource(R.string.profile_conflict_solution_hint)) },
                            maxLines = 3,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("conflict_solution_input_$idx")
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onSubmitSolutions(emptyMap()) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("conflict_skip_button")
                ) {
                    Text(stringResource(R.string.profile_question_skip))
                }
                Button(
                    onClick = {
                        val cleaned = solutions.entries
                            .mapNotNull { (k, v) -> v.trim().takeIf { it.isNotEmpty() }?.let { k to it } }
                            .toMap()
                        onSubmitSolutions(cleaned)
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("conflict_continue_button")
                ) {
                    Text(stringResource(R.string.profile_generate_draft))
                }
            }
        }
    }
}
