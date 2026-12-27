package com.example.model

import com.example.data.QuestionInsightLogEntity

data class WizardChoiceRecord(
    val stepNumber: Int,
    val questionText: String,
    val answerText: String,
    val selectedOptions: List<String> = emptyList()
)

data class TopQuestionStat(
    val questionText: String,
    val category: String,
    val count: Int,
    val latestTimestamp: Long
)

data class EditedDraftStat(
    val initialDraft: String,
    val latestFinalText: String,
    val draftSource: String,
    val profileName: String,
    val statusName: String,
    val editCount: Int,
    val totalSentCount: Int
)

data class UnusedOptionStat(
    val profileId: String,
    val profileName: String,
    val branchLabel: String?,
    val questionNumber: Int,
    val questionText: String,
    val unusedOptions: List<String>
)

data class InsightsSummary(
    val totalLogs: Int = 0,
    val uncategorizedCount: Int = 0,
    val editedDraftCount: Int = 0,
    val topQuestions: List<TopQuestionStat> = emptyList(),
    val uncategorizedLogs: List<QuestionInsightLogEntity> = emptyList(),
    val mostEditedDrafts: List<EditedDraftStat> = emptyList(),
    val unusedOptions: List<UnusedOptionStat> = emptyList()
)
