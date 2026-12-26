package com.example.model

import com.example.data.ChatMessageEntity
import com.example.data.ReplyProfileMatcher

/**
 * Payload akhir saat wizard selesai (normal, status "Belum dicek" tanpa jalur, atau "Langsung buat").
 */
data class ProfileWizardSubmission(
    val action: AiWritingAction,
    val profile: ReplyProfile,
    val profileAnswers: Map<Int, String>,
    val complexAnalysis: ComplexMessageAnalysis?,
    val requestAnswers: Map<Int, String>,
    val wantDualDraft: Boolean,
    val wizardQuestions: List<ProfileQuestion> = emptyList()
)

sealed interface WizardStepOutcome {
    data class Updated(val state: ProfileWizardState) : WizardStepOutcome
    data class Submit(val submission: ProfileWizardSubmission) : WizardStepOutcome
}

/**
 * State wizard pertanyaan profil yang disimpan di ViewModel agar jawaban dan langkah aktif
 * tidak hilang saat pengguna menekan Kembali maupun saat layar diputar.
 * Mendukung alur bercabang berdasarkan pilihan pertanyaan pertama ("# Jalur: <pilihan>").
 */
data class ProfileWizardState(
    val isOpen: Boolean = false,
    val profile: ReplyProfile? = null,
    val action: AiWritingAction = AiWritingAction.GenerateReply,
    val steps: List<ProfileQuestion> = emptyList(),
    val skippedAlreadyAnswered: List<ProfileQuestion> = emptyList(),
    val baseDefaultSteps: List<ProfileQuestion> = emptyList(),
    val baseSkippedAlreadyAnswered: List<ProfileQuestion> = emptyList(),
    val recentMessagesSnapshot: List<ChatMessageEntity> = emptyList(),
    val activeBranchName: String? = null,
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
        return advanceWithAnswer(option.trim(), complexAnalysis)
    }

    fun withFreeInputAndAdvance(
        complexAnalysis: ComplexMessageAnalysis?
    ): WizardStepOutcome {
        return advanceWithAnswer(draftInputText.trim(), complexAnalysis)
    }

    private fun advanceWithAnswer(
        cleanAnswer: String,
        complexAnalysis: ComplexMessageAnalysis?
    ): WizardStepOutcome {
        val activeProfile = profile ?: return WizardStepOutcome.Updated(this)
        val question = currentQuestion ?: return WizardStepOutcome.Submit(
            toSubmission(activeProfile, answers, complexAnalysis, steps)
        )

        if (isFirstBranchingQuestion(activeProfile, question)) {
            val resolved = resolvePathForFirstQuestion(activeProfile, question, cleanAnswer)
            val previousAnswer = answers[question.number]?.trim()
            val statusChanged = previousAnswer != null &&
                !previousAnswer.equals(cleanAnswer, ignoreCase = true)
            val branchChanged = activeBranchName != resolved.branchName

            // Ganti status lewat Kembali menghapus seluruh jawaban jalur lama
            val updatedAnswers = if (statusChanged || branchChanged) {
                if (cleanAnswer.isNotEmpty()) mapOf(question.number to cleanAnswer) else emptyMap()
            } else {
                answers.toMutableMap().apply {
                    if (cleanAnswer.isNotEmpty()) put(question.number, cleanAnswer) else remove(question.number)
                }.toMap()
            }

            val resolvedSteps = resolved.steps
            val isLastResolved = resolvedSteps.size <= 1
            val hasBranch = resolved.branchName != null
            // Hapus aturan khusus "Belum dicek" yang langsung membuat draf jika jalurnya ada
            val uncheckedQuickSubmit = !hasBranch &&
                ReplyProfileMatcher.isUncheckedStatusAnswer(question, cleanAnswer)

            if (isLastResolved || uncheckedQuickSubmit) {
                return WizardStepOutcome.Submit(
                    toSubmission(activeProfile, updatedAnswers, complexAnalysis, resolvedSteps)
                )
            }

            val nextIndex = 1
            val nextQuestion = resolvedSteps[nextIndex]
            return WizardStepOutcome.Updated(
                copy(
                    steps = resolvedSteps,
                    skippedAlreadyAnswered = resolved.skipped,
                    activeBranchName = resolved.branchName,
                    answers = updatedAnswers,
                    currentStepIndex = nextIndex,
                    draftInputText = updatedAnswers[nextQuestion.number].orEmpty()
                )
            )
        }

        val updatedAnswers = answers.toMutableMap().apply {
            if (cleanAnswer.isNotEmpty()) put(question.number, cleanAnswer) else remove(question.number)
        }.toMap()

        if (isLastStep) {
            return WizardStepOutcome.Submit(
                toSubmission(activeProfile, updatedAnswers, complexAnalysis, steps)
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
            toSubmission(activeProfile, answers, complexAnalysis, steps)
        )

        if (isFirstBranchingQuestion(activeProfile, question)) {
            val defaultSteps = baseDefaultSteps.ifEmpty { listOf(question) }
                .take(ReplyProfileMatcher.MAX_WIZARD_STEPS)
            val clearedAnswers = if (activeBranchName != null || answers.containsKey(question.number)) {
                emptyMap()
            } else {
                answers.toMutableMap().apply { remove(question.number) }.toMap()
            }
            if (defaultSteps.size <= 1) {
                return WizardStepOutcome.Submit(
                    toSubmission(activeProfile, clearedAnswers, complexAnalysis, defaultSteps)
                )
            }
            val nextQuestion = defaultSteps[1]
            return WizardStepOutcome.Updated(
                copy(
                    steps = defaultSteps,
                    skippedAlreadyAnswered = baseSkippedAlreadyAnswered,
                    activeBranchName = null,
                    answers = clearedAnswers,
                    currentStepIndex = 1,
                    draftInputText = clearedAnswers[nextQuestion.number].orEmpty()
                )
            )
        }

        val updatedAnswers = answers.toMutableMap().apply {
            remove(question.number)
        }.toMap()

        if (isLastStep) {
            return WizardStepOutcome.Submit(
                toSubmission(activeProfile, updatedAnswers, complexAnalysis, steps)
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
        val trimmedDraft = draftInputText.trim()

        if (currentQ != null && isFirstBranchingQuestion(activeProfile, currentQ)) {
            val previousQ1 = answers[currentQ.number]?.trim()
            val statusChanged = trimmedDraft.isNotEmpty() &&
                previousQ1 != null &&
                !previousQ1.equals(trimmedDraft, ignoreCase = true)
            if (statusChanged) {
                val resolved = resolvePathForFirstQuestion(activeProfile, currentQ, trimmedDraft)
                return toSubmission(
                    activeProfile = activeProfile,
                    finalAnswers = mapOf(currentQ.number to trimmedDraft),
                    complexAnalysis = complexAnalysis,
                    finalSteps = resolved.steps
                )
            }
        }

        val finalAnswers = answers.toMutableMap().apply {
            if (currentQ != null && trimmedDraft.isNotEmpty()) {
                put(currentQ.number, trimmedDraft)
            }
        }.toMap()
        return toSubmission(activeProfile, finalAnswers, complexAnalysis, steps)
    }

    private fun isFirstBranchingQuestion(
        activeProfile: ReplyProfile,
        question: ProfileQuestion
    ): Boolean {
        if (currentStepIndex != 0) return false
        val firstProfileQuestion = activeProfile.questions.firstOrNull() ?: return true
        return question.number == firstProfileQuestion.number
    }

    private data class ResolvedPath(
        val steps: List<ProfileQuestion>,
        val skipped: List<ProfileQuestion>,
        val branchName: String?
    )

    private fun resolvePathForFirstQuestion(
        activeProfile: ReplyProfile,
        firstQuestion: ProfileQuestion,
        statusAnswer: String
    ): ResolvedPath {
        val branchKey = activeProfile.findBranchKey(statusAnswer)
        if (branchKey != null) {
            val rawBranch = activeProfile.branches[branchKey].orEmpty()
            val maxFollowUps = (ReplyProfileMatcher.MAX_WIZARD_STEPS - 1).coerceAtLeast(0)
            val branchAnalysis = ReplyProfileMatcher.analyzeQuestionList(
                questions = rawBranch,
                recentMessages = recentMessagesSnapshot,
                maxQuestions = maxFollowUps,
                preserveFirstQuestion = false
            )
            val usedNumbers = mutableSetOf(firstQuestion.number)
            var nextNum = firstQuestion.number + 1
            val resolvedFollowUps = branchAnalysis.unanswered.map { bq ->
                val assignedNumber = if (bq.number > firstQuestion.number && bq.number !in usedNumbers) {
                    bq.number
                } else {
                    while (nextNum in usedNumbers) {
                        nextNum++
                    }
                    nextNum
                }
                usedNumbers.add(assignedNumber)
                if (assignedNumber == bq.number) bq else bq.copy(number = assignedNumber)
            }
            val fullSteps = (listOf(firstQuestion) + resolvedFollowUps)
                .take(ReplyProfileMatcher.MAX_WIZARD_STEPS)
            return ResolvedPath(
                steps = fullSteps,
                skipped = branchAnalysis.skippedAlreadyAnswered,
                branchName = branchKey
            )
        }

        val fallbackDefault = baseDefaultSteps.ifEmpty { listOf(firstQuestion) }
            .take(ReplyProfileMatcher.MAX_WIZARD_STEPS)
        return ResolvedPath(
            steps = fallbackDefault,
            skipped = baseSkippedAlreadyAnswered,
            branchName = null
        )
    }

    private fun toSubmission(
        activeProfile: ReplyProfile,
        finalAnswers: Map<Int, String>,
        complexAnalysis: ComplexMessageAnalysis?,
        finalSteps: List<ProfileQuestion>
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
            wantDualDraft = wantDualDraft,
            wizardQuestions = finalSteps
        )
    }

    companion object {
        fun openFor(
            profile: ReplyProfile,
            action: AiWritingAction,
            analysis: ProfileQuestionAnalysis,
            showComplexInitially: Boolean = false,
            recentMessages: List<ChatMessageEntity> = emptyList()
        ): ProfileWizardState {
            val cappedSteps = analysis.unanswered.take(ReplyProfileMatcher.MAX_WIZARD_STEPS)
            return ProfileWizardState(
                isOpen = true,
                profile = profile,
                action = action,
                steps = cappedSteps,
                skippedAlreadyAnswered = analysis.skippedAlreadyAnswered,
                baseDefaultSteps = cappedSteps,
                baseSkippedAlreadyAnswered = analysis.skippedAlreadyAnswered,
                recentMessagesSnapshot = recentMessages.takeLast(10),
                activeBranchName = null,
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
