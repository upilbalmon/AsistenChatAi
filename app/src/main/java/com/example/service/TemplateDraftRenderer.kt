package com.example.service

/**
 * Menyusun draf balasan secara lokal dari bagian `# Templat: <status>` pada file profil .md
 * tanpa memanggil AI maupun jaringan internet.
 *
 * Aturan sintaks:
 * - Satu kalimat per baris.
 * - `{2}`..`{5}` (serta `{1}`) diisi dari jawaban pertanyaan bernomor pada jalur aktif.
 * - `?N=Pilihan: kalimat` hanya tampil jika jawaban pertanyaan N sama dengan `Pilihan`.
 * - `?N!=Pilihan: kalimat` hanya tampil jika jawaban pertanyaan N terisi dan berbeda dari `Pilihan`.
 * - Baris yang memiliki placeholder dengan jawaban kosong dibuang.
 * - Tanda baca ganda dan huruf kapital dirapikan otomatis.
 */
object TemplateDraftRenderer {

    private val CONDITIONAL_LINE_REGEX = Regex("^\\?(\\d+)\\s*(!=|=)\\s*([^:]+):(.*)$")
    private val PLACEHOLDER_REGEX = Regex("\\{(\\d+)\\}")
    private val SAPAAN_PLACEHOLDER_REGEX = Regex("\\{sapaan\\}", RegexOption.IGNORE_CASE)

    fun render(
        templateLines: List<String>,
        answers: Map<Int, String>,
        greeting: String = com.example.data.ReplyProfileRepository.DEFAULT_GREETING,
        multiSelections: Map<Int, List<String>> = emptyMap()
    ): String {
        if (templateLines.isEmpty()) return ""

        val effectiveGreeting = com.example.data.ReplyProfileRepository.normalizeGreetingInput(greeting)
            .ifEmpty { com.example.data.ReplyProfileRepository.DEFAULT_GREETING }

        val normalizedAnswers = answers.entries
            .mapNotNull { (num, raw) ->
                val cleaned = raw.trim()
                if (cleaned.isEmpty()) null else num to cleaned
            }
            .toMap()

        val renderedLines = mutableListOf<String>()

        for (rawLine in templateLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val sentencePattern = evaluateConditionalPrefix(
                line = trimmed,
                answers = normalizedAnswers,
                multiSelections = multiSelections
            ) ?: continue
            if (sentencePattern.isBlank()) continue

            val placeholders = PLACEHOLDER_REGEX.findAll(sentencePattern).toList()
            val hasMissingPlaceholder = placeholders.any { match ->
                val number = match.groupValues[1].toIntOrNull()
                number == null || normalizedAnswers[number].isNullOrBlank()
            }
            if (hasMissingPlaceholder) {
                continue
            }

            val withNumbers = PLACEHOLDER_REGEX.replace(sentencePattern) { match ->
                val number = match.groupValues[1].toIntOrNull()
                number?.let { normalizedAnswers[it] }.orEmpty()
            }
            val substituted = SAPAAN_PLACEHOLDER_REGEX.replace(withNumbers) { match ->
                val startsUppercase = match.value.drop(1).firstOrNull()?.isUpperCase() == true
                if (startsUppercase) capitalizeFirstLetter(effectiveGreeting) else effectiveGreeting
            }

            val cleanedLine = cleanSentenceLine(substituted)
            if (cleanedLine.isNotEmpty()) {
                renderedLines.add(cleanedLine)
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

        return capitalizeSentences(collapseDuplicatePunctuation(joined)).trim()
    }

    private fun evaluateConditionalPrefix(
        line: String,
        answers: Map<Int, String>,
        multiSelections: Map<Int, List<String>>
    ): String? {
        if (!line.startsWith("?")) return line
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
        return if (conditionMet) sentenceBody else null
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
            val tokens = actualAnswer
                .split(Regex("\\s*,\\s*dan\\s+|\\s+dan\\s+|\\s*,\\s*", RegexOption.IGNORE_CASE))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (tokens.any { it.equals(expectedOption, ignoreCase = true) }) {
                return true
            }
        }
        return false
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
