package com.example.model

data class ProfileQuestion(
    val number: Int,
    val text: String,
    val options: List<String> = emptyList()
)

data class ReplyProfile(
    val id: String,
    val fileName: String,
    val name: String,
    val triggers: List<String>,
    val styleText: String,
    val questions: List<ProfileQuestion>,
    val rulesText: String,
    val rawMarkdown: String,
    val isBuiltIn: Boolean = false,
    val isEnabled: Boolean = true
)

data class ParsedReplyProfile(
    val name: String,
    val triggers: List<String>,
    val styleText: String,
    val questions: List<ProfileQuestion>,
    val rulesText: String,
    val rawMarkdown: String
)

sealed interface ReplyProfileParseResult {
    data class Success(val profile: ParsedReplyProfile) : ReplyProfileParseResult
    data class Error(val message: String) : ReplyProfileParseResult
}

sealed interface ProfileMatchResult {
    data class SingleMatch(
        val profile: ReplyProfile,
        val matchedTriggers: List<String>
    ) : ProfileMatchResult

    data class Ambiguous(
        val candidates: List<Pair<ReplyProfile, List<String>>>
    ) : ProfileMatchResult

    data object NoMatch : ProfileMatchResult
}

data class ProfileQuestionAnalysis(
    val unanswered: List<ProfileQuestion>,
    val skippedAlreadyAnswered: List<ProfileQuestion>
)
