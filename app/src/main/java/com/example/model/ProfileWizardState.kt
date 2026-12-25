package com.example.model

import com.example.data.ReplyProfileMatcher

/**
 * Payload akhir saat wizard selesai (normal, status "Belum dicek", atau "Langsung buat").
 */
data class ProfileWizardSubmission(
    val action: AiWritingAction,
    val profile: ReplyProfile,
    val profileAnswers: Map<Int, String>,
    val complexAnalysis: ComplexMessageAnalysis?,
    val requestAnswers: Map<Int, String>,
    val wantDualDraft: Boolean
)

sealed interface WizardStepOutcome {
    data class Updated(val state: ProfileWizardState) : WizardStepOutcome
    data class Submit(val submission: ProfileWizardSubmission) : WizardStepOutcome
}

/**
 * State wizard pertanyaan profil yang disimpan di ViewModel agar jawaban dan langkah aktif
 * tidak hilang saat pengguna menekan Kembali maupun saat layar diputar.
 */
data class ProfileWizardState(
    val isOpen: Boolean = false,
    val profile: ReplyProfile? = null,
    val action: AiWritingAction = AiWritingAction.GenerateReply,
    val steps: List<ProfileQuestion> = emptyList(),
    val skippedAlreadyAnswered: List<ProfileQuestion> = emptyList(),
    val currentStepIndex: Int = 0,
    val answers: Map<Int, String> = emptyMap(),
    val draftInputText: String = "",
    val requestAnswers: Map<Int, String> = emptyMap(),
    val wantDualDraft: Boolean = false,
    val showComplexSection: Boolean = false
) {
    val currentQuestion: ProfileQuestion?
        get() = steps.getOrNull(currentStepIndex)

    val totalSteps: Int
        get() = steps.size

    val stepNumberDisplay: Int
        get() = if (steps.isEmpty()) 0 else (currentStepIndex + 1).coerceIn(1, steps.size)

    val canGoBack: Boolean
        get() = currentStepIndex > 0

    val isLastStep: Boolean
        get() = steps.isNotEmpty() && currentStepIndex >= steps.lastIndex

    fun withSelectedOptionAndAdvance(
        option: String,
        complexAnalysis: ComplexMessageAnalysis?
    ): WizardStepOutcome {
        val activeProfile = profile ?: return WizardStepOutcome.Updated(this)
        val question = currentQuestion ?: return WizardStepOutcome.Submit(
            toSubmission(activeProfile, answers, complexAnalysis)
        )
        val cleanOption = option.trim()
        val updatedAnswers = answers.toMutableMap().apply {
            if (cleanOption.isNotEmpty()) put(question.number, cleanOption) else remove(question.number)
        }.toMap()

        // Status "Belum dicek" atau langkah terakhir langsung membuat draf
        if (ReplyProfileMatcher.isUncheckedStatusAnswer(question, cleanOption) || isLastStep) {
            return WizardStepOutcome.Submit(
                toSubmission(activeProfile, updatedAnswers, complexAnalysis)
            )
        }

        val nextIndex = currentStepIndex + 1
        val nextQuestion = steps[nextIndex]
        return WizardStepOutcome.Updated(
            copy(
                answers = updatedAnswers,
                currentStepIndex = nextIndex,
                draftInputText = updatedAnswers[nextQuestion.number].orEmpty()
            )
        )
    }

    fun withFreeInputAndAdvance(
        complexAnalysis: ComplexMessageAnalysis?
    ): WizardStepOutcome {
        val activeProfile = profile ?: return WizardStepOutcome.Updated(this)
        val question = currentQuestion ?: return WizardStepOutcome.Submit(
            toSubmission(activeProfile, answers, complexAnalysis)
        )
        val cleanText = draftInputText.trim()
        val updatedAnswers = answers.toMutableMap().apply {
            if (cleanText.isNotEmpty()) put(question.number, cleanText) else remove(question.number)
        }.toMap()

        // Status "Belum dicek" atau langkah terakhir langsung membuat draf
        if (ReplyProfileMatcher.isUncheckedStatusAnswer(question, cleanText) || isLastStep) {
            return WizardStepOutcome.Submit(
                toSubmission(activeProfile, updatedAnswers, complexAnalysis)
            )
        }

        val nextIndex = currentStepIndex + 1
        val nextQuestion = steps[nextIndex]
        return WizardStepOutcome.Updated(
            copy(
                answers = updatedAnswers,
                currentStepIndex = nextIndex,
                draftInputText = updatedAnswers[nextQuestion.number].orEmpty()
            )
        )
    }

    fun withSkippedStep(
        complexAnalysis: ComplexMessageAnalysis?
    ): WizardStepOutcome {
        val activeProfile = profile ?: return WizardStepOutcome.Updated(this)
        val question = currentQuestion ?: return WizardStepOutcome.Submit(
            toSubmission(activeProfile, answers, complexAnalysis)
        )
        val updatedAnswers = answers.toMutableMap().apply {
            remove(question.number)
        }.toMap()

        if (isLastStep) {
            return WizardStepOutcome.Submit(
                toSubmission(activeProfile, updatedAnswers, complexAnalysis)
            )
        }

        val nextIndex = currentStepIndex + 1
        val nextQuestion = steps[nextIndex]
        return WizardStepOutcome.Updated(
            copy(
                answers = updatedAnswers,
                currentStepIndex = nextIndex,
                draftInputText = updatedAnswers[nextQuestion.number].orEmpty()
            )
        )
    }

    fun withGoBack(): ProfileWizardState {
        if (!canGoBack) return this
        val currentQ = currentQuestion
        val savedAnswers = answers.toMutableMap().apply {
            if (currentQ != null) {
                val trimmed = draftInputText.trim()
                if (trimmed.isNotEmpty()) {
                    put(currentQ.number, trimmed)
                }
            }
        }.toMap()
        val prevIndex = currentStepIndex - 1
        val prevQuestion = steps[prevIndex]
        return copy(
            answers = savedAnswers,
            currentStepIndex = prevIndex,
            draftInputText = savedAnswers[prevQuestion.number].orEmpty()
        )
    }

    fun withGenerateNow(
        complexAnalysis: ComplexMessageAnalysis?
    ): ProfileWizardSubmission? {
        val activeProfile = profile ?: return null
        val currentQ = currentQuestion
        val finalAnswers = answers.toMutableMap().apply {
            if (currentQ != null) {
                val trimmed = draftInputText.trim()
                if (trimmed.isNotEmpty()) {
                    put(currentQ.number, trimmed)
                }
            }
        }.toMap()
        return toSubmission(activeProfile, finalAnswers, complexAnalysis)
    }

    private fun toSubmission(
        activeProfile: ReplyProfile,
        finalAnswers: Map<Int, String>,
        complexAnalysis: ComplexMessageAnalysis?
    ): ProfileWizardSubmission {
        val cleanedProfileAnswers = finalAnswers.entries
            .mapNotNull { (k, v) -> v.trim().takeIf { it.isNotEmpty() }?.let { k to it } }
            .toMap()
        val cleanedRequestAnswers = requestAnswers.entries
            .mapNotNull { (k, v) -> v.trim().takeIf { it.isNotEmpty() }?.let { k to it } }
            .toMap()
        return ProfileWizardSubmission(
            action = action,
            profile = activeProfile,
            profileAnswers = cleanedProfileAnswers,
            complexAnalysis = complexAnalysis,
            requestAnswers = cleanedRequestAnswers,
            wantDualDraft = wantDualDraft
        )
    }

    companion object {
        fun openFor(
            profile: ReplyProfile,
            action: AiWritingAction,
            analysis: ProfileQuestionAnalysis,
            showComplexInitially: Boolean = false
        ): ProfileWizardState {
            val cappedSteps = analysis.unanswered.take(ReplyProfileMatcher.MAX_WIZARD_STEPS)
            return ProfileWizardState(
                isOpen = true,
                profile = profile,
                action = action,
                steps = cappedSteps,
                skippedAlreadyAnswered = analysis.skippedAlreadyAnswered,
                currentStepIndex = 0,
                answers = emptyMap(),
                draftInputText = "",
                requestAnswers = emptyMap(),
                wantDualDraft = profile.dualDraft,
                showComplexSection = showComplexInitially
            )
        }
    }
}
