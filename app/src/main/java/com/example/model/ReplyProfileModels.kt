package com.example.model

data class ProfileQuestion(
    val number: Int,
    val text: String,
    val options: List<String> = emptyList(),
    val allowMultiple: Boolean = containsMultiSelectMarker(text)
) {
    val displayText: String
        get() = stripMultiSelectMarker(text)

    companion object {
        private val MULTI_SELECT_MARKER_REGEX =
            Regex("\\(\\s*bisa\\s+lebih\\s+dari\\s+satu\\s*\\)", RegexOption.IGNORE_CASE)

        fun containsMultiSelectMarker(raw: String): Boolean =
            MULTI_SELECT_MARKER_REGEX.containsMatchIn(raw)

        fun stripMultiSelectMarker(raw: String): String {
            if (!MULTI_SELECT_MARKER_REGEX.containsMatchIn(raw)) return raw.trim()
            return raw
                .replace(MULTI_SELECT_MARKER_REGEX, "")
                .replace(Regex("\\s+([?!.,:])"), "$1")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
        }
    }
}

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
    val isEnabled: Boolean = true,
    val dualDraft: Boolean = false,
    val isSyncedFromGitHub: Boolean = false,
    val branches: Map<String, List<ProfileQuestion>> = emptyMap(),
    val templates: Map<String, List<String>> = emptyMap()
) {
    fun findBranchKey(optionText: String): String? {
        val target = optionText.trim()
        if (target.isEmpty()) return null
        return branches.keys.firstOrNull { it.trim().equals(target, ignoreCase = true) }
    }

    fun findBranchQuestions(optionText: String): List<ProfileQuestion>? {
        val key = findBranchKey(optionText) ?: return null
        return branches[key]
    }

    fun findTemplateKey(statusText: String): String? {
        val target = statusText.trim()
        if (target.isEmpty()) return null
        return templates.keys.firstOrNull { it.trim().equals(target, ignoreCase = true) }
    }

    fun findTemplateLines(statusText: String): List<String>? {
        val key = findTemplateKey(statusText) ?: return null
        return templates[key]
    }
}

data class ParsedReplyProfile(
    val name: String,
    val triggers: List<String>,
    val styleText: String,
    val questions: List<ProfileQuestion>,
    val rulesText: String,
    val rawMarkdown: String,
    val dualDraft: Boolean = false,
    val branches: Map<String, List<ProfileQuestion>> = emptyMap(),
    val templates: Map<String, List<String>> = emptyMap()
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

/**
 * Dua varian draf balasan untuk kasus sensitif (lunak dan tegas).
 */
data class DualDrafts(
    val soft: String,
    val firm: String
)

/**
 * Item permintaan hasil pemecahan pesan rumit oleh AI.
 */
data class ExtractedRequestItem(
    val id: Int,
    val text: String,
    val alreadyAnswered: Boolean = false,
    val detectedAnswer: String? = null
)

/**
 * Hasil pemecahan pesan rumit menjadi daftar permintaan dan batasan.
 */
data class ComplexMessageAnalysis(
    val isComplex: Boolean,
    val requests: List<ExtractedRequestItem>,
    val constraints: List<String>,
    val summary: String = ""
)

/**
 * Pertentangan antara jawaban pengguna dan batasan dalam pesan.
 */
data class ConstraintConflict(
    val requestText: String,
    val userAnswer: String,
    val constraintText: String,
    val reason: String
)

data class GitHubRepoSpec(
    val owner: String,
    val repo: String,
    val branch: String = ""
) {
    val slug: String get() = "$owner/$repo"
}

data class FetchedProfileFile(
    val fileName: String,
    val content: String
)

data class ProfileSyncResult(
    val syncedCount: Int,
    val skippedInvalid: List<String>,
    val totalProfilesAfter: Int
)
