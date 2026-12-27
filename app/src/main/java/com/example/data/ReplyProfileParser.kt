package com.example.data

import com.example.model.ParsedReplyProfile
import com.example.model.ProfileMatchResult
import com.example.model.ProfileQuestion
import com.example.model.ProfileQuestionAnalysis
import com.example.model.ReplyProfile
import com.example.model.ReplyProfileParseResult

/**
 * Parser ketat untuk profil balasan berformat Markdown (.md):
 * - Front matter YAML (name dan pemicu) di antara garis "---"
 * - Bagian wajib: "# Gaya", "# Pertanyaan", "# Aturan"
 * - Format baris pertanyaan: "nomor. teks | pilihan; pilihan" (pilihan opsional)
 * - Menolak file salah format atau yang mencoba mengatur API key / kirim otomatis.
 */
object ReplyProfileParser {
    const val MAX_PROFILE_BYTES = 64 * 1024
    private const val MAX_NAME_LENGTH = 60

    private val QUESTION_REGEX = Regex("^(\\d+)\\.\\s+(.+)$")
    private val HEADING_REGEX = Regex("^#\\s+(.+)$")
    private val BRANCH_HEADING_REGEX = Regex("^jalur\\s*:\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val TEMPLATE_HEADING_REGEX = Regex("^templat\\s*:\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val TEMPLATE_CONDITIONAL_REGEX = Regex("^\\?(\\d+)\\s*(!=|=)\\s*([^:]+):(.*)$")
    private val FORBIDDEN_FRONT_MATTER_KEYS = setOf(
        "api_key",
        "apikey",
        "backup_api_key",
        "gemini_api_key",
        "openai_api_key",
        "auto_send",
        "autosend",
        "kirim_otomatis",
        "send_automatically"
    )

    fun parse(rawInput: String): ReplyProfileParseResult {
        val normalized = rawInput.replace("\r\n", "\n").replace("\r", "\n").trimStart('\uFEFF')
        if (normalized.isBlank()) {
            return ReplyProfileParseResult.Error("Isi file profil kosong.")
        }
        if (normalized.toByteArray(Charsets.UTF_8).size > MAX_PROFILE_BYTES) {
            return ReplyProfileParseResult.Error("Ukuran file profil terlalu besar (maksimal 64 KB).")
        }

        val lines = normalized.lines()
        if (lines.firstOrNull()?.trim() != "---") {
            return ReplyProfileParseResult.Error(
                "Front matter tidak ditemukan. Awali file dengan garis '---'."
            )
        }

        val closingIndex = (1 until lines.size).firstOrNull { lines[it].trim() == "---" }
            ?: return ReplyProfileParseResult.Error(
                "Penutup front matter '---' tidak ditemukan."
            )

        val frontMatterLines = lines.subList(1, closingIndex)
        val bodyLines = lines.subList(closingIndex + 1, lines.size)

        var name: String? = null
        var hasTriggersKey = false
        var dualDraft = false
        val triggers = mutableListOf<String>()
        var readingTriggerList = false

        for (rawLine in frontMatterLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            if (readingTriggerList && trimmed.startsWith("-")) {
                val item = trimmed.removePrefix("-").trim().unquote()
                if (item.isNotEmpty()) triggers.add(item)
                continue
            }

            val colonIndex = trimmed.indexOf(':')
            if (colonIndex <= 0) {
                return ReplyProfileParseResult.Error(
                    "Format front matter tidak valid pada baris: '$trimmed'. Gunakan 'kunci: nilai'."
                )
            }

            val key = trimmed.substring(0, colonIndex).trim().lowercase()
            val value = trimmed.substring(colonIndex + 1).trim()
            readingTriggerList = false

            if (key in FORBIDDEN_FRONT_MATTER_KEYS) {
                return ReplyProfileParseResult.Error(
                    "Profil tidak boleh mengatur '$key' (API key atau kirim otomatis dilarang)."
                )
            }

            when (key) {
                "name", "nama" -> {
                    name = value.unquote().trim()
                }
                "pemicu", "triggers" -> {
                    hasTriggersKey = true
                    if (value.isEmpty()) {
                        readingTriggerList = true
                    } else {
                        triggers.addAll(parseTriggerValue(value))
                    }
                }
                "dua_draf", "dual_draft", "sensitif" -> {
                    val parsedBool = parseBooleanValue(value.unquote())
                        ?: return ReplyProfileParseResult.Error(
                            "Nilai '$key' tidak valid: '$value'. Gunakan true/false atau ya/tidak."
                        )
                    dualDraft = parsedBool
                }
            }
        }

        val cleanName = name?.trim().orEmpty()
        if (cleanName.isEmpty()) {
            return ReplyProfileParseResult.Error("Field 'name' wajib diisi pada front matter.")
        }
        if (cleanName.length > MAX_NAME_LENGTH) {
            return ReplyProfileParseResult.Error("Nama profil maksimal $MAX_NAME_LENGTH karakter.")
        }
        if (!hasTriggersKey) {
            return ReplyProfileParseResult.Error("Field 'pemicu' wajib ada pada front matter.")
        }

        val cleanTriggers = triggers
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()

        // Parsing bagian # Gaya, # Pertanyaan, # Aturan, serta # Jalur: <pilihan> dan # Templat: <status>
        val sections = linkedMapOf<String, MutableList<String>>()
        val branchSections = linkedMapOf<String, MutableList<String>>()
        val templateSections = linkedMapOf<String, MutableList<String>>()
        var currentStandardSection: String? = null
        var currentBranchName: String? = null
        var currentTemplateName: String? = null

        for (line in bodyLines) {
            val headingMatch = HEADING_REGEX.matchEntire(line.trim())
            if (headingMatch != null) {
                val rawHeading = headingMatch.groupValues[1].trim()
                val branchMatch = BRANCH_HEADING_REGEX.matchEntire(rawHeading)
                val templateMatch = TEMPLATE_HEADING_REGEX.matchEntire(rawHeading)
                when {
                    branchMatch != null -> {
                        val branchName = branchMatch.groupValues[1].trim()
                        if (branchName.isEmpty()) {
                            return ReplyProfileParseResult.Error(
                                "Nama jalur setelah '# Jalur:' tidak boleh kosong."
                            )
                        }
                        if (branchSections.keys.any { it.equals(branchName, ignoreCase = true) }) {
                            return ReplyProfileParseResult.Error(
                                "Jalur '$branchName' ditulis lebih dari satu kali."
                            )
                        }
                        currentBranchName = branchName
                        currentTemplateName = null
                        currentStandardSection = null
                        branchSections[branchName] = mutableListOf()
                    }
                    templateMatch != null -> {
                        val templateName = templateMatch.groupValues[1].trim()
                        if (templateName.isEmpty()) {
                            return ReplyProfileParseResult.Error(
                                "Nama status setelah '# Templat:' tidak boleh kosong."
                            )
                        }
                        if (templateSections.keys.any { it.equals(templateName, ignoreCase = true) }) {
                            return ReplyProfileParseResult.Error(
                                "Templat '$templateName' ditulis lebih dari satu kali."
                            )
                        }
                        currentTemplateName = templateName
                        currentBranchName = null
                        currentStandardSection = null
                        templateSections[templateName] = mutableListOf()
                    }
                    else -> {
                        val heading = rawHeading.lowercase()
                        currentStandardSection = heading
                        currentBranchName = null
                        currentTemplateName = null
                        sections.getOrPut(heading) { mutableListOf() }
                    }
                }
            } else if (currentBranchName != null) {
                branchSections.getValue(currentBranchName).add(line)
            } else if (currentTemplateName != null) {
                templateSections.getValue(currentTemplateName).add(line)
            } else if (currentStandardSection != null) {
                sections.getValue(currentStandardSection).add(line)
            }
        }

        val styleLines = sections["gaya"]
            ?: return ReplyProfileParseResult.Error("Bagian wajib '# Gaya' tidak ditemukan.")
        val questionLines = sections["pertanyaan"]
            ?: return ReplyProfileParseResult.Error("Bagian wajib '# Pertanyaan' tidak ditemukan.")
        val ruleLines = sections["aturan"]
            ?: return ReplyProfileParseResult.Error("Bagian wajib '# Aturan' tidak ditemukan.")

        val styleText = styleLines.joinToString("\n").trim()
        if (styleText.isEmpty()) {
            return ReplyProfileParseResult.Error("Bagian '# Gaya' tidak boleh kosong.")
        }

        val rulesText = ruleLines.joinToString("\n").trim()
        if (rulesText.isEmpty()) {
            return ReplyProfileParseResult.Error("Bagian '# Aturan' tidak boleh kosong.")
        }

        val questions = parseQuestionSection(questionLines, branchLabel = null)
            .getOrElse { return ReplyProfileParseResult.Error(it.message ?: "Format pertanyaan tidak valid.") }

        val firstOptions = questions.firstOrNull()?.options.orEmpty()
        val branches = linkedMapOf<String, List<ProfileQuestion>>()
        if (branchSections.isNotEmpty()) {
            if (questions.isEmpty() || firstOptions.isEmpty()) {
                return ReplyProfileParseResult.Error(
                    "Bagian '# Pertanyaan' harus memiliki pertanyaan pertama dengan pilihan untuk memakai '# Jalur:'."
                )
            }
            for ((rawBranchName, branchLines) in branchSections) {
                val matchingOption = firstOptions.firstOrNull {
                    it.trim().equals(rawBranchName.trim(), ignoreCase = true)
                } ?: return ReplyProfileParseResult.Error(
                    "Nama jalur '$rawBranchName' harus sama dengan salah satu pilihan di pertanyaan pertama."
                )
                val branchQuestions = parseQuestionSection(branchLines, branchLabel = matchingOption)
                    .getOrElse { return ReplyProfileParseResult.Error(it.message ?: "Format pertanyaan jalur tidak valid.") }
                branches[matchingOption] = branchQuestions
            }
        }

        val templates = linkedMapOf<String, List<String>>()
        if (templateSections.isNotEmpty()) {
            if (questions.isEmpty() || firstOptions.isEmpty()) {
                return ReplyProfileParseResult.Error(
                    "Bagian '# Pertanyaan' harus memiliki pertanyaan pertama dengan pilihan untuk memakai '# Templat:'."
                )
            }
            for ((rawTemplateName, rawTemplateLines) in templateSections) {
                val matchingOption = firstOptions.firstOrNull {
                    it.trim().equals(rawTemplateName.trim(), ignoreCase = true)
                } ?: return ReplyProfileParseResult.Error(
                    "Nama status templat '$rawTemplateName' harus sama dengan salah satu pilihan di pertanyaan pertama."
                )
                val parsedTemplateLines = parseTemplateSection(rawTemplateLines, matchingOption)
                    .getOrElse { return ReplyProfileParseResult.Error(it.message ?: "Format templat tidak valid.") }
                templates[matchingOption] = parsedTemplateLines
            }
        }

        return ReplyProfileParseResult.Success(
            ParsedReplyProfile(
                name = cleanName,
                triggers = cleanTriggers,
                styleText = styleText,
                questions = questions,
                rulesText = rulesText,
                rawMarkdown = normalized.trim() + "\n",
                dualDraft = dualDraft,
                branches = branches,
                templates = templates
            )
        )
    }

    private fun parseTemplateSection(
        lines: List<String>,
        statusLabel: String
    ): Result<List<String>> {
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) {
            return Result.failure(
                IllegalArgumentException("Bagian '# Templat: $statusLabel' tidak boleh kosong.")
            )
        }
        for (line in cleaned) {
            if (line.startsWith("?")) {
                val match = TEMPLATE_CONDITIONAL_REGEX.matchEntire(line)
                    ?: return Result.failure(
                        IllegalArgumentException(
                            "Format syarat templat tidak valid pada '# Templat: $statusLabel': '$line'. Gunakan '?nomor=Pilihan: kalimat' atau '?nomor!=Pilihan: kalimat'."
                        )
                    )
                val targetValue = match.groupValues[3].trim()
                if (targetValue.isEmpty()) {
                    return Result.failure(
                        IllegalArgumentException(
                            "Pilihan pembanding pada baris templat '$line' tidak boleh kosong."
                        )
                    )
                }
            }
        }
        return Result.success(cleaned)
    }

    private fun parseQuestionSection(
        lines: List<String>,
        branchLabel: String?
    ): Result<List<ProfileQuestion>> {
        val questions = mutableListOf<ProfileQuestion>()
        val scope = if (branchLabel != null) " pada jalur '$branchLabel'" else ""
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            val match = QUESTION_REGEX.matchEntire(trimmed)
                ?: return Result.failure(
                    IllegalArgumentException(
                        "Format pertanyaan tidak valid$scope: '$trimmed'. Gunakan 'nomor. teks | pilihan; pilihan'."
                    )
                )
            val number = match.groupValues[1].toIntOrNull()
                ?: return Result.failure(
                    IllegalArgumentException("Nomor pertanyaan tidak valid$scope: '$trimmed'.")
                )
            val remainder = match.groupValues[2].trim()
            val parts = remainder.split("|", limit = 2)
            val rawQuestionText = parts[0].trim()
            val isMultiSelect = ProfileQuestion.containsMultiSelectMarker(rawQuestionText)
            val questionText = ProfileQuestion.stripMultiSelectMarker(rawQuestionText)
            if (questionText.isEmpty()) {
                return Result.failure(
                    IllegalArgumentException("Teks pertanyaan nomor $number$scope tidak boleh kosong.")
                )
            }
            val options = if (parts.size == 2) {
                parts[1].split(";")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            } else {
                emptyList()
            }
            questions.add(
                ProfileQuestion(
                    number = number,
                    text = questionText,
                    options = options,
                    allowMultiple = isMultiSelect
                )
            )
        }
        return Result.success(questions)
    }

    fun slugify(raw: String): String {
        val base = raw.lowercase()
            .removeSuffix(".md")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
        return base.ifEmpty { "profil" }
    }

    private fun parseTriggerValue(raw: String): List<String> {
        val trimmed = raw.trim()
        val unwrapped = if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
        return unwrapped.split(",", ";")
            .map { it.trim().unquote() }
            .filter { it.isNotEmpty() }
    }

    private fun String.unquote(): String {
        val t = trim()
        if (t.length >= 2) {
            if ((t.startsWith("\"") && t.endsWith("\"")) ||
                (t.startsWith("'") && t.endsWith("'"))
            ) {
                return t.substring(1, t.length - 1).trim()
            }
        }
        return t
    }

    private fun parseBooleanValue(raw: String): Boolean? {
        return when (raw.trim().lowercase()) {
            "true", "ya", "yes", "1", "aktif" -> true
            "false", "tidak", "no", "0", "nonaktif" -> false
            else -> null
        }
    }
}

/**
 * Pencocokan profil otomatis berdasarkan pemicu serta deteksi pertanyaan
 * yang sudah terjawab di riwayat chat (maksimal 10 pesan terakhir).
 */
object ReplyProfileMatcher {
    const val MAX_WIZARD_STEPS = 6

    private val NON_WORD_REGEX = Regex("[^a-z0-9]+")
    private val STOPWORDS = setOf(
        "yang", "dari", "atau", "dengan", "untuk", "apakah", "bagaimana", "kapan",
        "siapa", "mana", "ada", "bisa", "sudah", "belum", "saya", "anda", "kamu",
        "ini", "itu", "akan", "juga", "tidak", "lagi", "kalau", "jika", "saat",
        "mau", "nya", "di", "ke", "dan", "jadi", "masih", "punya", "utamanya"
    )
    private val GENERIC_OPTIONS = setOf(
        "ya", "tidak", "ok", "oke", "bisa", "belum", "aman", "tidak ada", "perlu", "lanjut", "sudah"
    )
    private val RISK_TOPIC_KEYWORDS = listOf("risiko", "resiko", "bahaya", "dampak")
    private val RISK_DISCUSSION_TERMS = listOf(
        "risiko", "resiko", "berisiko", "data hilang", "data bisa hilang", "hilang data",
        "garansi hangus", "efek samping", "tanpa risiko", "tidak ada risiko", "kemungkinan rusak",
        "data terhapus", "layar retak", "mati total"
    )
    private val CONFIRMATION_TOPIC_KEYWORDS = listOf("konfirmasi", "persetujuan", "setuju", "izin lanjut")
    private val CONFIRMATION_DISCUSSION_TERMS = listOf(
        "konfirmasi", "persetujuan", "setuju", "minta konfirmasi", "tunggu konfirmasi",
        "konfirmasi dulu", "boleh lanjut", "silakan lanjut", "lanjutkan", "acc",
        "jangan dikerjakan dulu", "izin kerjakan", "langsung kerjakan"
    )
    private val STATUS_TOPIC_KEYWORDS = listOf("status", "progres", "progress", "keadaan", "kondisi")

    fun matchAutomatically(
        enabledProfiles: List<ReplyProfile>,
        recentMessages: List<ChatMessageEntity>
    ): ProfileMatchResult {
        val active = enabledProfiles.filter { it.isEnabled }
        if (active.isEmpty()) return ProfileMatchResult.NoMatch

        val incomingText = recentMessages
            .takeLast(10)
            .filter { !it.isOutgoing }
            .joinToString(" ") { it.text }
            .lowercase()

        if (incomingText.isBlank()) return ProfileMatchResult.NoMatch

        val matched = active.mapNotNull { profile ->
            val hits = profile.triggers
                .map { it.trim().lowercase() }
                .filter { trigger -> trigger.isNotEmpty() && containsTrigger(incomingText, trigger) }
                .distinct()
            if (hits.isNotEmpty()) profile to hits else null
        }

        return when (matched.size) {
            0 -> ProfileMatchResult.NoMatch
            1 -> ProfileMatchResult.SingleMatch(matched[0].first, matched[0].second)
            else -> ProfileMatchResult.Ambiguous(matched)
        }
    }

    fun analyzeQuestions(
        profile: ReplyProfile,
        recentMessages: List<ChatMessageEntity>
    ): ProfileQuestionAnalysis {
        return analyzeQuestionList(
            questions = profile.questions,
            recentMessages = recentMessages,
            maxQuestions = MAX_WIZARD_STEPS,
            preserveFirstQuestion = profile.branches.isNotEmpty()
        )
    }

    fun analyzeQuestionList(
        questions: List<ProfileQuestion>,
        recentMessages: List<ChatMessageEntity>,
        maxQuestions: Int = MAX_WIZARD_STEPS,
        preserveFirstQuestion: Boolean = false
    ): ProfileQuestionAnalysis {
        if (questions.isEmpty() || maxQuestions <= 0) {
            return ProfileQuestionAnalysis(emptyList(), emptyList())
        }
        val window = recentMessages.takeLast(10)
        val outgoingText = window.filter { it.isOutgoing }.joinToString(" ") { it.text }.lowercase()
        val allText = window.joinToString(" ") { it.text }.lowercase()

        // Ikuti urutan pertanyaan di file profil, maksimal sesuai batas langkah wizard
        val orderedLimited = questions.take(maxQuestions)
        val unanswered = mutableListOf<ProfileQuestion>()
        val skipped = mutableListOf<ProfileQuestion>()

        orderedLimited.forEachIndexed { index, question ->
            val mustAskFirst = preserveFirstQuestion && index == 0
            if (!mustAskFirst && isQuestionAnsweredInChat(question, outgoingText, allText)) {
                skipped.add(question)
            } else {
                unanswered.add(question)
            }
        }
        return ProfileQuestionAnalysis(unanswered = unanswered, skippedAlreadyAnswered = skipped)
    }

    fun isRiskQuestion(questionText: String): Boolean {
        val lower = questionText.lowercase()
        return RISK_TOPIC_KEYWORDS.any { containsTrigger(lower, it) }
    }

    fun isConfirmationQuestion(questionText: String): Boolean {
        val lower = questionText.lowercase()
        return CONFIRMATION_TOPIC_KEYWORDS.any { containsTrigger(lower, it) }
    }

    fun isStatusQuestion(question: ProfileQuestion): Boolean {
        val lower = question.text.lowercase()
        return STATUS_TOPIC_KEYWORDS.any { containsTrigger(lower, it) } || question.number == 1
    }

    fun isUncheckedStatusAnswer(question: ProfileQuestion, answer: String): Boolean {
        val clean = answer.trim().lowercase()
        if (clean.isEmpty()) return false
        if (!isStatusQuestion(question)) return false
        return clean == "belum dicek" ||
            clean.startsWith("belum dicek ") ||
            clean.startsWith("belum dicek,") ||
            clean.startsWith("belum dicek.") ||
            clean.contains("belum dicek")
    }

    private fun isQuestionAnsweredInChat(
        question: ProfileQuestion,
        outgoingText: String,
        allText: String
    ): Boolean {
        if (outgoingText.isBlank() && allText.isBlank()) return false

        // Risiko hanya dilewati jika jelas sudah dibahas di pesan keluar
        if (isRiskQuestion(question.text)) {
            if (outgoingText.isBlank()) return false
            return RISK_DISCUSSION_TERMS.any { term -> containsTrigger(outgoingText, term) }
        }

        // Konfirmasi hanya dilewati jika jelas sudah dibahas di pesan keluar
        if (isConfirmationQuestion(question.text)) {
            if (outgoingText.isBlank()) return false
            return CONFIRMATION_DISCUSSION_TERMS.any { term -> containsTrigger(outgoingText, term) }
        }

        val keywords = question.text
            .lowercase()
            .split(NON_WORD_REGEX)
            .filter { it.length >= 4 && it !in STOPWORDS }
            .distinct()

        // 1. Cek apakah salah satu pilihan eksplisit sudah dijawab oleh pengguna (pesan keluar)
        if (outgoingText.isNotBlank()) {
            val optionHit = question.options.any { option ->
                val cleanOpt = option.trim().lowercase()
                if (cleanOpt.length < 4 || !containsTrigger(outgoingText, cleanOpt)) {
                    false
                } else if (cleanOpt in GENERIC_OPTIONS) {
                    // Opsi umum hanya dianggap menjawab jika topik pertanyaannya juga disebut
                    keywords.any { containsTrigger(outgoingText, it) }
                } else {
                    true
                }
            }
            if (optionHit) return true
        }

        // 2. Cek apakah kata kunci topik pertanyaan sudah terjawab secara jelas pada pesan keluar
        if (keywords.isEmpty() || outgoingText.isBlank()) return false

        val matchedCount = keywords.count { containsTrigger(outgoingText, it) }
        return if (keywords.size == 1) {
            keywords[0].length >= 5 && matchedCount == 1
        } else {
            matchedCount >= 2
        }
    }

    private fun containsTrigger(haystack: String, trigger: String): Boolean {
        val escaped = Regex.escape(trigger)
        val pattern = Regex("(^|[^a-z0-9])$escaped([^a-z0-9]|$)", RegexOption.IGNORE_CASE)
        return pattern.containsMatchIn(haystack)
    }
}
