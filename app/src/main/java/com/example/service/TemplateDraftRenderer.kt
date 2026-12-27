package com.example.service

import com.example.model.ProfileQuestion
import com.example.model.ProfileWizardState

/**
 * Menyusun draf balasan secara lokal dari bagian `# Templat: <status>` pada file profil .md
 * tanpa memanggil AI maupun jaringan internet.
 *
 * Aturan sintaks:
 * - Satu kalimat per baris.
 * - `{2}`..`{6}` (serta `{1}`) diisi dari jawaban pertanyaan bernomor pada jalur aktif.
 * - `?N=Pilihan: kalimat` hanya tampil jika jawaban pertanyaan N sama dengan `Pilihan` (atau termasuk pilihan multi-pilih).
 * - `?N!=Pilihan: kalimat` hanya tampil jika jawaban pertanyaan N terisi dan berbeda dari `Pilihan`.
 * - Baris yang memiliki placeholder dengan jawaban kosong dibuang.
 * - Jawaban isian bebas (bukan pilihan bawaan) yang tidak tampil lewat `{n}` maupun baris `?n=`
 *   ditambahkan sebagai kalimat di akhir draf; pilihan bawaan tanpa baris templat tetap boleh kosong.
 * - Tanda baca ganda dan huruf kapital dirapikan otomatis.
 */
object TemplateDraftRenderer {

    private val CONDITIONAL_LINE_REGEX = Regex("^\\?(\\d+)\\s*(!=|=)\\s*([^:]+):(.*)$")
    private val PLACEHOLDER_REGEX = Regex("\\{(\\d+)\\}")
    private val SAPAAN_PLACEHOLDER_REGEX = Regex("\\{sapaan\\}", RegexOption.IGNORE_CASE)
    private val SALAM_PLACEHOLDER_REGEX = Regex("\\{salam\\}", RegexOption.IGNORE_CASE)

    private data class ConditionalEvaluation(
        val sentencePattern: String,
        val positiveConditionQuestionNumber: Int?
    )

    fun render(
        templateLines: List<String>,
        answers: Map<Int, String>,
        greeting: String = com.example.data.ReplyProfileRepository.DEFAULT_GREETING,
        multiSelections: Map<Int, List<String>> = emptyMap(),
        questions: List<ProfileQuestion> = emptyList(),
        salutation: String = com.example.data.ReplyProfileRepository.DEFAULT_SALUTATION
    ): String {
        if (templateLines.isEmpty()) return ""

        val effectiveGreeting = com.example.data.ReplyProfileRepository.normalizeGreetingInput(greeting)
            .ifEmpty { com.example.data.ReplyProfileRepository.DEFAULT_GREETING }
        val effectiveSalutation = com.example.data.ReplyProfileRepository.normalizeSalutationInput(salutation)
            .ifEmpty { com.example.data.ReplyProfileRepository.DEFAULT_SALUTATION }

        val normalizedAnswers = answers.entries
            .mapNotNull { (num, raw) ->
                val cleaned = raw.trim()
                if (cleaned.isEmpty()) null else num to cleaned
            }
            .toMap()

        val renderedLines = mutableListOf<String>()
        val renderedPlaceholderNumbers = mutableSetOf<Int>()
        val matchedPositiveConditionNumbers = mutableSetOf<Int>()

        for (rawLine in templateLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val evaluation = evaluateConditionalPrefix(
                line = trimmed,
                answers = normalizedAnswers,
                multiSelections = multiSelections
            ) ?: continue
            val sentencePattern = evaluation.sentencePattern
            if (sentencePattern.isBlank()) continue

            val placeholders = PLACEHOLDER_REGEX.findAll(sentencePattern).toList()
            val hasMissingPlaceholder = placeholders.any { match ->
                val number = match.groupValues[1].toIntOrNull()
                number == null || normalizedAnswers[number].isNullOrBlank()
            }
            if (hasMissingPlaceholder) {
                continue
            }

            placeholders.forEach { match ->
                match.groupValues[1].toIntOrNull()?.let { renderedPlaceholderNumbers.add(it) }
            }
            evaluation.positiveConditionQuestionNumber?.let {
                matchedPositiveConditionNumbers.add(it)
            }

            val withNumbers = PLACEHOLDER_REGEX.replace(sentencePattern) { match ->
                val number = match.groupValues[1].toIntOrNull()
                number?.let { normalizedAnswers[it] }.orEmpty()
            }
            val withSapaan = SAPAAN_PLACEHOLDER_REGEX.replace(withNumbers) { match ->
                val startsUppercase = match.value.drop(1).firstOrNull()?.isUpperCase() == true
                if (startsUppercase) capitalizeFirstLetter(effectiveGreeting) else effectiveGreeting
            }
            val substituted = SALAM_PLACEHOLDER_REGEX.replace(withSapaan) { match ->
                val startsUppercase = match.value.drop(1).firstOrNull()?.isUpperCase() == true
                if (startsUppercase) capitalizeFirstLetter(effectiveSalutation) else effectiveSalutation
            }

            val cleanedLine = cleanSentenceLine(substituted)
            if (cleanedLine.isNotEmpty()) {
                renderedLines.add(cleanedLine)
            }
        }

        val questionByNumber = questions.associateBy { it.number }
        val coveredNumbers = renderedPlaceholderNumbers + matchedPositiveConditionNumbers

        for (questionNumber in normalizedAnswers.keys.sorted()) {
            if (questionNumber in coveredNumbers) continue
            val rawAnswer = normalizedAnswers[questionNumber] ?: continue
            val question = questionByNumber[questionNumber]
            if (question == null && questionNumber == 1) {
                // Pertanyaan 1 adalah status pemilih templat; jangan ditambahkan jika metadata pertanyaan tidak ada
                continue
            }
            if (isBuiltInOptionAnswer(
                    rawAnswer = rawAnswer,
                    selectedOptions = multiSelections[questionNumber].orEmpty(),
                    question = question
                )
            ) {
                continue
            }
            val freeTextSentence = ensureSentencePunctuation(cleanSentenceLine(rawAnswer))
            if (freeTextSentence.isNotEmpty()) {
                renderedLines.add(freeTextSentence)
            }
        }

        if (renderedLines.isEmpty()) return ""

        val joined = buildString {
            renderedLines.forEachIndexed { index, line ->
                if (index > 0) append(' ')
                val needsSentenceDot = index < renderedLines.lastIndex &&
                    line.lastOrNull()?.let { ch ->
                        ch !in setOf('.', '!', '?', ':', ',', ';')
                    } == true
                append(line)
                if (needsSentenceDot) {
                    append('.')
                }
            }
        }

        val resolved = SALAM_PLACEHOLDER_REGEX.replace(joined, effectiveSalutation)
        return capitalizeSentences(collapseDuplicatePunctuation(resolved)).trim()
    }

    private fun evaluateConditionalPrefix(
        line: String,
        answers: Map<Int, String>,
        multiSelections: Map<Int, List<String>>
    ): ConditionalEvaluation? {
        if (!line.startsWith("?")) {
            return ConditionalEvaluation(
                sentencePattern = line,
                positiveConditionQuestionNumber = null
            )
        }
        val match = CONDITIONAL_LINE_REGEX.matchEntire(line) ?: return null
        val questionNumber = match.groupValues[1].toIntOrNull() ?: return null
        val operator = match.groupValues[2]
        val expectedOption = match.groupValues[3].trim()
        val sentenceBody = match.groupValues[4].trim()

        val actualAnswer = answers[questionNumber]?.trim().orEmpty()
        val selectedForQuestion = multiSelections[questionNumber].orEmpty()
        if (actualAnswer.isEmpty() && selectedForQuestion.isEmpty()) return null

        val matches = matchesConditionOption(
            expectedOption = expectedOption,
            actualAnswer = actualAnswer,
            selectedOptions = selectedForQuestion
        )
        val conditionMet = when (operator) {
            "=" -> matches
            "!=" -> !matches
            else -> false
        }
        if (!conditionMet) return null
        return ConditionalEvaluation(
            sentencePattern = sentenceBody,
            positiveConditionQuestionNumber = if (operator == "=") questionNumber else null
        )
    }

    private fun matchesConditionOption(
        expectedOption: String,
        actualAnswer: String,
        selectedOptions: List<String>
    ): Boolean {
        if (actualAnswer.equals(expectedOption, ignoreCase = true)) return true
        if (selectedOptions.any { it.trim().equals(expectedOption, ignoreCase = true) }) {
            return true
        }
        if (actualAnswer.isNotEmpty()) {
            val tokens = splitMultiAnswerTokens(actualAnswer)
            if (tokens.any { it.equals(expectedOption, ignoreCase = true) }) {
                return true
            }
        }
        return false
    }

    private fun splitMultiAnswerTokens(rawAnswer: String): List<String> {
        return rawAnswer
            .split(Regex("\\s*,\\s*dan\\s+|\\s+dan\\s+|\\s*,\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun isBuiltInOptionAnswer(
        rawAnswer: String,
        selectedOptions: List<String>,
        question: ProfileQuestion?
    ): Boolean {
        if (question == null || question.options.isEmpty()) return false
        val trimmedAnswer = rawAnswer.trim()
        if (question.options.any { it.trim().equals(trimmedAnswer, ignoreCase = true) }) {
            return true
        }
        if (question.allowMultiple) {
            if (selectedOptions.isNotEmpty()) {
                val formattedSelectedOnly = ProfileWizardState.formatMultiAnswer(selectedOptions, "")
                if (formattedSelectedOnly.equals(trimmedAnswer, ignoreCase = true) &&
                    selectedOptions.all { sel ->
                        question.options.any { opt -> opt.trim().equals(sel.trim(), ignoreCase = true) }
                    }
                ) {
                    return true
                }
            }
            val tokens = splitMultiAnswerTokens(trimmedAnswer)
            if (tokens.isNotEmpty() && tokens.all { token ->
                    question.options.any { opt -> opt.trim().equals(token, ignoreCase = true) }
                }
            ) {
                return true
            }
        }
        return false
    }

    private fun ensureSentencePunctuation(line: String): String {
        if (line.isEmpty()) return ""
        val last = line.last()
        return if (last in setOf('.', '!', '?')) line else "$line."
    }

    internal fun cleanSentenceLine(raw: String): String {
        var text = raw.replace(Regex("[ \\t\\r\\n]+"), " ").trim()
        text = collapseDuplicatePunctuation(text)
        text = text.trim()
        if (text.isEmpty() || text.all { !it.isLetterOrDigit() }) {
            return ""
        }
        return capitalizeFirstLetter(text)
    }

    internal fun collapseDuplicatePunctuation(raw: String): String {
        var current = raw
        repeat(4) {
            val previous = current
            current = current
                .replace(Regex("[ \\t]+([.,!?;:])"), "$1")
                .replace(Regex("\\.{2,}"), ".")
                .replace(Regex(",{2,}"), ",")
                .replace(Regex("!{2,}"), "!")
                .replace(Regex("\\?{2,}"), "?")
                .replace(Regex(":{2,}"), ":")
                .replace(Regex(";{2,}"), ";")
                .replace(Regex("([!?])[.,;]+"), "$1")
                .replace(Regex("[.,;]+([!?])"), "$1")
                .replace(Regex(",\\.|\\.,"), ".")
                .replace(Regex(":,|,:|:\\."), ":")
                .replace(Regex(";[.,]|\\.;"), ";")
                .replace(Regex("([.,!?;:])([^\\s\\d.,!?;:\"'\\)\\]])"), "$1 $2")
                .replace(Regex("[ \\t]{2,}"), " ")
                .trim()
            if (current == previous) return current
        }
        return current
    }

    internal fun capitalizeSentences(text: String): String {
        if (text.isEmpty()) return text
        val chars = text.toCharArray()
        var capitalizeNext = true
        for (i in chars.indices) {
            val ch = chars[i]
            if (capitalizeNext && ch.isLetter()) {
                chars[i] = ch.uppercaseChar()
                capitalizeNext = false
            } else if (!capitalizeNext && ch.isLetterOrDigit()) {
                capitalizeNext = false
            } else if (ch == '.' || ch == '!' || ch == '?') {
                // Jangan anggap titik di dalam angka (mis. 1.500 atau 200.000) sebagai akhir kalimat
                val prevDigit = i > 0 && chars[i - 1].isDigit()
                val nextDigit = i + 1 < chars.size && chars[i + 1].isDigit()
                if (!(ch == '.' && prevDigit && nextDigit)) {
                    capitalizeNext = true
                }
            }
        }
        return String(chars)
    }

    private fun capitalizeFirstLetter(text: String): String {
        val chars = text.toCharArray()
        for (i in chars.indices) {
            if (chars[i].isLetter()) {
                chars[i] = chars[i].uppercaseChar()
                break
            }
        }
        return String(chars)
    }
}
