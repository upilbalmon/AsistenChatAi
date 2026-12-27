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
    val wizardQuestions: List<ProfileQuestion> = emptyList(),
    val forceAi: Boolean = false,
    val selectedMultiOptions: Map<Int, List<String>> = emptyMap()
)

sealed interface WizardStepOutcome {
    data class Updated(val state: ProfileWizardState) : WizardStepOutcome
    data class Submit(val submission: ProfileWizardSubmission) : WizardStepOutcome
}

/**
 * State wizard pertanyaan profil yang disimpan di ViewModel agar jawaban dan langkah aktif
 * tidak hilang saat pengguna menekan Kembali maupun saat layar diputar.
 * Mendukung alur bercabang berdasarkan pilihan pertanyaan pertama ("# Jalur: <pilihan>")
 * serta pertanyaan pilih-banyak bertanda "(bisa lebih dari satu)".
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
    val selectedMultiOptions: Map<Int, List<String>> = emptyMap(),
    val freeTextInputs: Map<Int, String> = emptyMap(),
    val draftInputText: String = "",
    val requestAnswers: Map<Int, String> = emptyMap(),
    val wantDualDraft: Boolean = false,
    val showComplexSection: Boolean = false,
    val isComplexMessage: Boolean = false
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

    fun withUpdatedDraftInput(text: String): ProfileWizardState {
        val question = currentQuestion ?: return copy(draftInputText = text)
        if (!question.allowMultiple) {
            return copy(draftInputText = text)
        }

        val currentSelected = selectedMultiOptions[question.number].orEmpty()
        val updatedSelected = if (text.isNotBlank()) {
            currentSelected.filterNot { isExclusiveNoneOption(it) }
        } else {
            currentSelected
        }

        val updatedMultiMap = selectedMultiOptions.toMutableMap().apply {
            if (updatedSelected.isEmpty()) remove(question.number) else put(question.number, updatedSelected)
        }.toMap()

        val updatedFreeMap = freeTextInputs.toMutableMap().apply {
            if (text.isEmpty()) remove(question.number) else put(question.number, text)
        }.toMap()

        val combined = formatMultiAnswer(updatedSelected, text)
        val updatedAnswers = answers.toMutableMap().apply {
            if (combined.isEmpty()) remove(question.number) else put(question.number, combined)
        }.toMap()

        return copy(
            draftInputText = text,
            selectedMultiOptions = updatedMultiMap,
            freeTextInputs = updatedFreeMap,
            answers = updatedAnswers
        )
    }

    fun withToggledMultiOption(option: String): ProfileWizardState {
        val question = currentQuestion ?: return this
        if (!question.allowMultiple) return this

        val cleanOption = question.options.firstOrNull {
            it.trim().equals(option.trim(), ignoreCase = true)
        } ?: option.trim()
        if (cleanOption.isEmpty()) return this

        val currentSelected = selectedMultiOptions[question.number].orEmpty()
        val alreadySelected = currentSelected.any { it.equals(cleanOption, ignoreCase = true) }

        val updatedSelected: List<String>
        val updatedDraftInput: String
        val updatedFreeMap = freeTextInputs.toMutableMap()

        if (isExclusiveNoneOption(cleanOption)) {
            if (alreadySelected) {
                updatedSelected = emptyList()
                updatedDraftInput = draftInputText
            } else {
                // "Tidak ada yang perlu disebut" menghapus pilihan lain (termasuk isian bebas)
                updatedSelected = listOf(cleanOption)
                updatedDraftInput = ""
                updatedFreeMap.remove(question.number)
            }
        } else {
            val withoutExclusive = currentSelected.filterNot { isExclusiveNoneOption(it) }
            val toggled = if (alreadySelected) {
                withoutExclusive.filterNot { it.equals(cleanOption, ignoreCase = true) }
            } else {
                withoutExclusive + cleanOption
            }
            // Pertahankan urutan sesuai daftar opsi pertanyaan agar hasil konsisten
            updatedSelected = question.options.filter { opt ->
                toggled.any { sel -> sel.equals(opt.trim(), ignoreCase = true) }
            } + toggled.filter { sel ->
                question.options.none { opt -> opt.trim().equals(sel, ignoreCase = true) }
            }
            updatedDraftInput = draftInputText
            if (updatedDraftInput.isNotEmpty()) {
                updatedFreeMap[question.number] = updatedDraftInput
            }
        }

        val updatedMultiMap = selectedMultiOptions.toMutableMap().apply {
            if (updatedSelected.isEmpty()) remove(question.number) else put(question.number, updatedSelected)
        }.toMap()

        val combined = formatMultiAnswer(updatedSelected, updatedDraftInput)
        val updatedAnswers = answers.toMutableMap().apply {
            if (combined.isEmpty()) remove(question.number) else put(question.number, combined)
        }.toMap()

        return copy(
            selectedMultiOptions = updatedMultiMap,
            freeTextInputs = updatedFreeMap.toMap(),
            draftInputText = updatedDraftInput,
            answers = updatedAnswers
        )
    }

    fun withSelectedOptionAndAdvance(
        option: String,
        complexAnalysis: ComplexMessageAnalysis?
    ): WizardStepOutcome {
        val question = currentQuestion
        if (question != null && question.allowMultiple) {
            // Pertanyaan multi-pilih tidak pernah lanjut otomatis; gunakan tombol Lanjut
            return WizardStepOutcome.Updated(withToggledMultiOption(option))
        }
        return advanceWithAnswer(option.trim(), complexAnalysis)
    }

    fun withFreeInputAndAdvance(
        complexAnalysis: ComplexMessageAnalysis?
    ): WizardStepOutcome {
        val activeProfile = profile ?: return WizardStepOutcome.Updated(this)
        val question = currentQuestion ?: return WizardStepOutcome.Submit(
            toSubmission(
                activeProfile = activeProfile,
                finalAnswers = answers,
                finalMultiOptions = selectedMultiOptions,
                complexAnalysis = complexAnalysis,
                finalSteps = steps
            )
        )

        if (question.allowMultiple) {
            val selected = selectedMultiOptions[question.number].orEmpty()
            val cleanedFree = draftInputText.trim()
            val updatedFreeMap = freeTextInputs.toMutableMap().apply {
                if (cleanedFree.isEmpty()) remove(question.number) else put(question.number, draftInputText)
            }.toMap()
            val combined = formatMultiAnswer(selected, cleanedFree)
            val updatedAnswers = answers.toMutableMap().apply {
                if (combined.isEmpty()) remove(question.number) else put(question.number, combined)
            }.toMap()

            if (isLastStep) {
                return WizardStepOutcome.Submit(
                    toSubmission(
                        activeProfile = activeProfile,
                        finalAnswers = updatedAnswers,
                        finalMultiOptions = selectedMultiOptions,
                        complexAnalysis = complexAnalysis,
                        finalSteps = steps
                    )
                )
            }

            val nextIndex = currentStepIndex + 1
            val nextQuestion = steps[nextIndex]
            return WizardStepOutcome.Updated(
                copy(
                    answers = updatedAnswers,
                    freeTextInputs = updatedFreeMap,
                    currentStepIndex = nextIndex,
                    draftInputText = inputForQuestion(nextQuestion, updatedAnswers, updatedFreeMap)
                )
            )
        }

        return advanceWithAnswer(draftInputText.trim(), complexAnalysis)
    }

    private fun advanceWithAnswer(
        cleanAnswer: String,
        complexAnalysis: ComplexMessageAnalysis?
    ): WizardStepOutcome {
        val activeProfile = profile ?: return WizardStepOutcome.Updated(this)
        val question = currentQuestion ?: return WizardStepOutcome.Submit(
            toSubmission(
                activeProfile = activeProfile,
                finalAnswers = answers,
                finalMultiOptions = selectedMultiOptions,
                complexAnalysis = complexAnalysis,
                finalSteps = steps
            )
        )

        if (isFirstBranchingQuestion(activeProfile, question)) {
            val resolved = resolvePathForFirstQuestion(activeProfile, question, cleanAnswer)
            val previousAnswer = answers[question.number]?.trim()
            val statusChanged = previousAnswer != null &&
                !previousAnswer.equals(cleanAnswer, ignoreCase = true)
            val branchChanged = activeBranchName != resolved.branchName

            // Ganti status lewat Kembali menghapus seluruh jawaban jalur lama
            val resetBranch = statusChanged || branchChanged
            val updatedAnswers = if (resetBranch) {
                if (cleanAnswer.isNotEmpty()) mapOf(question.number to cleanAnswer) else emptyMap()
            } else {
                answers.toMutableMap().apply {
                    if (cleanAnswer.isNotEmpty()) put(question.number, cleanAnswer) else remove(question.number)
                }.toMap()
            }
            val updatedMultiMap = if (resetBranch) emptyMap() else selectedMultiOptions
            val updatedFreeMap = if (resetBranch) emptyMap() else freeTextInputs

            val resolvedSteps = resolved.steps
            val isLastResolved = resolvedSteps.size <= 1
            val hasBranch = resolved.branchName != null
            // Hapus aturan khusus "Belum dicek" yang langsung membuat draf jika jalurnya ada
            val uncheckedQuickSubmit = !hasBranch &&
                ReplyProfileMatcher.isUncheckedStatusAnswer(question, cleanAnswer)

            if (isLastResolved || uncheckedQuickSubmit) {
                return WizardStepOutcome.Submit(
                    toSubmission(
                        activeProfile = activeProfile,
                        finalAnswers = updatedAnswers,
                        finalMultiOptions = updatedMultiMap,
                        complexAnalysis = complexAnalysis,
                        finalSteps = resolvedSteps
                    )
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
                    selectedMultiOptions = updatedMultiMap,
                    freeTextInputs = updatedFreeMap,
                    currentStepIndex = nextIndex,
                    draftInputText = inputForQuestion(nextQuestion, updatedAnswers, updatedFreeMap)
                )
            )
        }

        val updatedAnswers = answers.toMutableMap().apply {
            if (cleanAnswer.isNotEmpty()) put(question.number, cleanAnswer) else remove(question.number)
        }.toMap()

        if (isLastStep) {
            return WizardStepOutcome.Submit(
                toSubmission(
                    activeProfile = activeProfile,
                    finalAnswers = updatedAnswers,
                    finalMultiOptions = selectedMultiOptions,
                    complexAnalysis = complexAnalysis,
                    finalSteps = steps
                )
            )
        }

        val nextIndex = currentStepIndex + 1
        val nextQuestion = steps[nextIndex]
        return WizardStepOutcome.Updated(
            copy(
                answers = updatedAnswers,
                currentStepIndex = nextIndex,
                draftInputText = inputForQuestion(nextQuestion, updatedAnswers, freeTextInputs)
            )
        )
    }

    fun withSkippedStep(
        complexAnalysis: ComplexMessageAnalysis?
    ): WizardStepOutcome {
        val activeProfile = profile ?: return WizardStepOutcome.Updated(this)
        val question = currentQuestion ?: return WizardStepOutcome.Submit(
            toSubmission(
                activeProfile = activeProfile,
                finalAnswers = answers,
                finalMultiOptions = selectedMultiOptions,
                complexAnalysis = complexAnalysis,
                finalSteps = steps
            )
        )

        if (isFirstBranchingQuestion(activeProfile, question)) {
            val defaultSteps = baseDefaultSteps.ifEmpty { listOf(question) }
                .take(ReplyProfileMatcher.MAX_WIZARD_STEPS)
            val resetAll = activeBranchName != null || answers.containsKey(question.number)
            val clearedAnswers = if (resetAll) {
                emptyMap()
            } else {
                answers.toMutableMap().apply { remove(question.number) }.toMap()
            }
            val clearedMulti = if (resetAll) emptyMap() else selectedMultiOptions.toMutableMap().apply { remove(question.number) }.toMap()
            val clearedFree = if (resetAll) emptyMap() else freeTextInputs.toMutableMap().apply { remove(question.number) }.toMap()
            if (defaultSteps.size <= 1) {
                return WizardStepOutcome.Submit(
                    toSubmission(
                        activeProfile = activeProfile,
                        finalAnswers = clearedAnswers,
                        finalMultiOptions = clearedMulti,
                        complexAnalysis = complexAnalysis,
                        finalSteps = defaultSteps
                    )
                )
            }
            val nextQuestion = defaultSteps[1]
            return WizardStepOutcome.Updated(
                copy(
                    steps = defaultSteps,
                    skippedAlreadyAnswered = baseSkippedAlreadyAnswered,
                    activeBranchName = null,
                    answers = clearedAnswers,
                    selectedMultiOptions = clearedMulti,
                    freeTextInputs = clearedFree,
                    currentStepIndex = 1,
                    draftInputText = inputForQuestion(nextQuestion, clearedAnswers, clearedFree)
                )
            )
        }

        val updatedAnswers = answers.toMutableMap().apply {
            remove(question.number)
        }.toMap()
        val updatedMulti = selectedMultiOptions.toMutableMap().apply {
            remove(question.number)
        }.toMap()
        val updatedFree = freeTextInputs.toMutableMap().apply {
            remove(question.number)
        }.toMap()

        if (isLastStep) {
            return WizardStepOutcome.Submit(
                toSubmission(
                    activeProfile = activeProfile,
                    finalAnswers = updatedAnswers,
                    finalMultiOptions = updatedMulti,
                    complexAnalysis = complexAnalysis,
                    finalSteps = steps
                )
            )
        }

        val nextIndex = currentStepIndex + 1
        val nextQuestion = steps[nextIndex]
        return WizardStepOutcome.Updated(
            copy(
                answers = updatedAnswers,
                selectedMultiOptions = updatedMulti,
                freeTextInputs = updatedFree,
                currentStepIndex = nextIndex,
                draftInputText = inputForQuestion(nextQuestion, updatedAnswers, updatedFree)
            )
        )
    }

    fun withGoBack(): ProfileWizardState {
        if (!canGoBack) return this
        val currentQ = currentQuestion
        val savedFreeInputs = freeTextInputs.toMutableMap()
        val savedAnswers = answers.toMutableMap()

        if (currentQ != null) {
            if (currentQ.allowMultiple) {
                val trimmedFree = draftInputText.trim()
                if (trimmedFree.isEmpty()) {
                    savedFreeInputs.remove(currentQ.number)
                } else {
                    savedFreeInputs[currentQ.number] = draftInputText
                }
                val combined = formatMultiAnswer(
                    selectedMultiOptions[currentQ.number].orEmpty(),
                    trimmedFree
                )
                if (combined.isEmpty()) {
                    savedAnswers.remove(currentQ.number)
                } else {
                    savedAnswers[currentQ.number] = combined
                }
            } else {
                val trimmed = draftInputText.trim()
                if (trimmed.isNotEmpty()) {
                    savedAnswers[currentQ.number] = trimmed
                }
            }
        }

        val finalAnswers = savedAnswers.toMap()
        val finalFreeInputs = savedFreeInputs.toMap()
        val prevIndex = currentStepIndex - 1
        val prevQuestion = steps[prevIndex]
        return copy(
            answers = finalAnswers,
            freeTextInputs = finalFreeInputs,
            currentStepIndex = prevIndex,
            draftInputText = inputForQuestion(prevQuestion, finalAnswers, finalFreeInputs)
        )
    }

    fun withGenerateNow(
        complexAnalysis: ComplexMessageAnalysis?,
        forceAi: Boolean = false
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
                    finalMultiOptions = emptyMap(),
                    complexAnalysis = complexAnalysis,
                    finalSteps = resolved.steps,
                    forceAi = forceAi
                )
            }
        }

        val finalAnswers = answers.toMutableMap().apply {
            if (currentQ != null) {
                if (currentQ.allowMultiple) {
                    val combined = formatMultiAnswer(
                        selectedMultiOptions[currentQ.number].orEmpty(),
                        trimmedDraft
                    )
                    if (combined.isEmpty()) remove(currentQ.number) else put(currentQ.number, combined)
                } else if (trimmedDraft.isNotEmpty()) {
                    put(currentQ.number, trimmedDraft)
                }
            }
        }.toMap()
        return toSubmission(
            activeProfile = activeProfile,
            finalAnswers = finalAnswers,
            finalMultiOptions = selectedMultiOptions,
            complexAnalysis = complexAnalysis,
            finalSteps = steps,
            forceAi = forceAi
        )
    }

    private fun inputForQuestion(
        question: ProfileQuestion,
        answersMap: Map<Int, String>,
        freeInputsMap: Map<Int, String>
    ): String {
        return if (question.allowMultiple) {
            freeInputsMap[question.number].orEmpty()
        } else {
            answersMap[question.number].orEmpty()
        }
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
            val anchoredBranch = anchorBranchNumbers(
                rawBranch = rawBranch.take(maxFollowUps),
                firstQuestionNumber = firstQuestion.number
            )
            val branchAnalysis = ReplyProfileMatcher.analyzeQuestionList(
                questions = anchoredBranch,
                recentMessages = recentMessagesSnapshot,
                maxQuestions = maxFollowUps,
                preserveFirstQuestion = false
            )
            val fullSteps = (listOf(firstQuestion) + branchAnalysis.unanswered)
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

    private fun anchorBranchNumbers(
        rawBranch: List<ProfileQuestion>,
        firstQuestionNumber: Int
    ): List<ProfileQuestion> {
        if (rawBranch.isEmpty()) return emptyList()
        val seen = mutableSetOf<Int>()
        val allUniqueAfterFirst = rawBranch.all { q ->
            q.number > firstQuestionNumber && seen.add(q.number)
        }
        if (allUniqueAfterFirst) return rawBranch
        return rawBranch.mapIndexed { index, q ->
            val slot = firstQuestionNumber + 1 + index
            if (q.number == slot) q else q.copy(number = slot)
        }
    }

    private fun toSubmission(
        activeProfile: ReplyProfile,
        finalAnswers: Map<Int, String>,
        finalMultiOptions: Map<Int, List<String>>,
        complexAnalysis: ComplexMessageAnalysis?,
        finalSteps: List<ProfileQuestion>,
        forceAi: Boolean = false
    ): ProfileWizardSubmission {
        val cleanedProfileAnswers = finalAnswers.entries
            .mapNotNull { (k, v) -> v.trim().takeIf { it.isNotEmpty() }?.let { k to it } }
            .toMap()
        val cleanedRequestAnswers = requestAnswers.entries
            .mapNotNull { (k, v) -> v.trim().takeIf { it.isNotEmpty() }?.let { k to it } }
            .toMap()
        val cleanedMulti = finalMultiOptions.entries
            .mapNotNull { (k, list) ->
                val items = list.map { it.trim() }.filter { it.isNotEmpty() }
                if (items.isEmpty()) null else k to items
            }
            .toMap()
        return ProfileWizardSubmission(
            action = action,
            profile = activeProfile,
            profileAnswers = cleanedProfileAnswers,
            complexAnalysis = complexAnalysis,
            requestAnswers = cleanedRequestAnswers,
            wantDualDraft = wantDualDraft,
            wizardQuestions = finalSteps,
            forceAi = forceAi,
            selectedMultiOptions = cleanedMulti
        )
    }

    companion object {
        const val EXCLUSIVE_NONE_OPTION = "Tidak ada yang perlu disebut"

        fun isExclusiveNoneOption(option: String): Boolean =
            option.trim().equals(EXCLUSIVE_NONE_OPTION, ignoreCase = true)

        fun formatMultiAnswer(
            selectedOptions: List<String>,
            freeText: String
        ): String {
            val items = mutableListOf<String>()
            selectedOptions.forEach { raw ->
                val clean = raw.trim()
                if (clean.isNotEmpty() && items.none { it.equals(clean, ignoreCase = true) }) {
                    items.add(clean)
                }
            }
            val cleanFree = freeText.trim()
            if (cleanFree.isNotEmpty() && items.none { it.equals(cleanFree, ignoreCase = true) }) {
                items.add(cleanFree)
            }
            return joinWithCommaAndDan(items)
        }

        fun joinWithCommaAndDan(items: List<String>): String = when (items.size) {
            0 -> ""
            1 -> items[0]
            2 -> "${items[0]} dan ${items[1]}"
            else -> "${items.dropLast(1).joinToString(", ")}, dan ${items.last()}"
        }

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
                selectedMultiOptions = emptyMap(),
                freeTextInputs = emptyMap(),
                draftInputText = "",
                requestAnswers = emptyMap(),
                wantDualDraft = profile.dualDraft,
                showComplexSection = showComplexInitially,
                isComplexMessage = showComplexInitially
            )
        }
    }
}
