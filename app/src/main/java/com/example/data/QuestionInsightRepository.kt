package com.example.data

import com.example.model.EditedDraftStat
import com.example.model.InsightsSummary
import com.example.model.ProfileQuestion
import com.example.model.ReplyProfile
import com.example.model.TopQuestionStat
import com.example.model.UnusedOptionStat
import com.example.model.WizardChoiceRecord
import com.example.service.QuestionCategoryClassifier
import com.example.service.SensitiveDataRedactor
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HistoryImportResult(
    val totalTurns: Int,
    val importedCount: Int,
    val updatedReplyCount: Int,
    val skippedDuplicates: Int
)

/**
 * Penyimpanan lokal catatan pertanyaan untuk bahan pengembangan & halaman Wawasan.
 * - Semua data disamarkan sebelum disimpan dan hanya berada di perangkat (Room).
 * - Tidak pernah mengunggah data secara otomatis.
 * - Catatan lebih lama dari 90 hari dihapus otomatis.
 */
class QuestionInsightRepository(
    private val dao: QuestionInsightLogDao,
    private val chatMessageDao: ChatMessageDao? = null,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    val allLogs: Flow<List<QuestionInsightLogEntity>> = dao.getAllLogs()

    suspend fun recordSentReply(
        rawQuestionText: String,
        contactName: String?,
        profileId: String,
        profileName: String,
        statusName: String,
        wizardChoices: List<WizardChoiceRecord>,
        draftSource: String,
        rawInitialDraft: String,
        rawFinalText: String,
        wasEdited: Boolean,
        timestampMs: Long = clock()
    ): Long {
        val redactedQuestion = SensitiveDataRedactor.redact(rawQuestionText, contactName)
        val redactedInitial = SensitiveDataRedactor.redact(rawInitialDraft, contactName)
        val redactedFinal = SensitiveDataRedactor.redact(rawFinalText, contactName)
        val redactedStatus = SensitiveDataRedactor.redact(statusName, contactName)

        val redactedChoices = wizardChoices.map { item ->
            item.copy(
                answerText = SensitiveDataRedactor.redact(item.answerText, contactName),
                selectedOptions = item.selectedOptions.map { opt ->
                    SensitiveDataRedactor.redact(opt, contactName)
                }
            )
        }

        val category = QuestionCategoryClassifier.classify(redactedQuestion)
        val effectiveEdited = if (redactedInitial.isNotBlank()) {
            wasEdited || normalizeForDiff(redactedInitial) != normalizeForDiff(redactedFinal)
        } else {
            false
        }

        dao.deleteOlderThan(timestampMs - RETENTION_MS)

        val entity = QuestionInsightLogEntity(
            timestamp = timestampMs,
            dateText = formatDate(timestampMs),
            questionText = redactedQuestion,
            category = category,
            profileId = profileId.trim(),
            profileName = profileName.trim().ifEmpty { DEFAULT_PROFILE_LABEL },
            statusName = redactedStatus,
            wizardChoicesSummary = formatWizardChoicesSummary(redactedChoices),
            wizardChoicesJson = serializeWizardChoices(redactedChoices),
            draftSource = draftSource.trim().ifEmpty { DRAFT_SOURCE_MANUAL },
            initialDraft = redactedInitial,
            finalText = redactedFinal,
            wasEdited = effectiveEdited
        )
        return dao.insert(entity)
    }

    suspend fun pruneExpiredLogs(nowMs: Long = clock()): Int {
        return dao.deleteOlderThan(nowMs - RETENTION_MS)
    }

    suspend fun deleteAll() {
        dao.deleteAll()
    }

    suspend fun importFromChatHistory(
        messages: List<ChatMessageEntity>? = null,
        nowMs: Long = clock()
    ): HistoryImportResult {
        val cutoffMs = nowMs - RETENTION_MS
        dao.deleteOlderThan(cutoffMs)

        val sourceMessages = messages ?: chatMessageDao?.getAllMessagesOnce().orEmpty()
        if (sourceMessages.isEmpty()) {
            return HistoryImportResult(
                totalTurns = 0,
                importedCount = 0,
                updatedReplyCount = 0,
                skippedDuplicates = 0
            )
        }

        val turns = extractHistoryTurns(sourceMessages)
            .filter { it.effectiveTimestamp >= cutoffMs }

        var importedCount = 0
        var updatedReplyCount = 0
        var skippedDuplicates = 0

        turns.forEach { turn ->
            val combinedIncoming = turn.incoming.joinToString(" / ") { it.text.trim() }
            val rawReply = turn.reply?.text?.trim().orEmpty()
            val senderNames = (turn.incoming.map { it.senderName } + listOfNotNull(turn.reply?.senderName))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

            val redactedQuestion = redactWithSenderNames(combinedIncoming, senderNames)
            val redactedReply = if (rawReply.isNotEmpty()) {
                redactWithSenderNames(rawReply, senderNames)
            } else {
                ""
            }
            val category = QuestionCategoryClassifier.classify(redactedQuestion)
            val effectiveTs = turn.effectiveTimestamp
            val dedupeKey = buildHistoryDedupeKey(
                contactKey = turn.contactKey,
                firstIncomingTs = turn.incoming.first().timestamp,
                combinedIncoming = combinedIncoming
            )

            val entity = QuestionInsightLogEntity(
                timestamp = effectiveTs,
                dateText = formatDate(effectiveTs),
                questionText = redactedQuestion,
                category = category,
                profileId = "",
                profileName = "",
                statusName = "",
                wizardChoicesSummary = "",
                wizardChoicesJson = "[]",
                draftSource = DRAFT_SOURCE_HISTORY,
                initialDraft = "",
                finalText = redactedReply,
                wasEdited = false,
                importDedupeKey = dedupeKey
            )

            val insertedId = dao.insertIgnore(entity)
            if (insertedId != -1L) {
                importedCount++
            } else {
                val existing = dao.findByImportDedupeKey(dedupeKey)
                if (existing != null && existing.finalText.isBlank() && redactedReply.isNotBlank()) {
                    dao.updateImportedReply(
                        id = existing.id,
                        finalText = redactedReply,
                        timestamp = effectiveTs,
                        dateText = formatDate(effectiveTs)
                    )
                    updatedReplyCount++
                } else {
                    skippedDuplicates++
                }
            }
        }

        return HistoryImportResult(
            totalTurns = turns.size,
            importedCount = importedCount,
            updatedReplyCount = updatedReplyCount,
            skippedDuplicates = skippedDuplicates
        )
    }

    private data class HistoryTurn(
        val contactKey: String,
        val incoming: List<ChatMessageEntity>,
        val reply: ChatMessageEntity?
    ) {
        val effectiveTimestamp: Long
            get() = reply?.timestamp ?: incoming.last().timestamp
    }

    private fun extractHistoryTurns(messages: List<ChatMessageEntity>): List<HistoryTurn> {
        val result = mutableListOf<HistoryTurn>()
        val byContact = messages.groupBy { it.contactKey }
        byContact.forEach { (contactKey, rawMessages) ->
            val ordered = rawMessages.sortedWith(compareBy<ChatMessageEntity>({ it.timestamp }, { it.id }))
            val pendingIncoming = mutableListOf<ChatMessageEntity>()
            ordered.forEach { msg ->
                val clean = msg.text.trim()
                if (clean.isEmpty()) return@forEach
                if (!msg.isOutgoing) {
                    pendingIncoming.add(msg)
                } else if (pendingIncoming.isNotEmpty()) {
                    result.add(
                        HistoryTurn(
                            contactKey = contactKey,
                            incoming = pendingIncoming.toList(),
                            reply = msg
                        )
                    )
                    pendingIncoming.clear()
                }
            }
            if (pendingIncoming.isNotEmpty()) {
                result.add(
                    HistoryTurn(
                        contactKey = contactKey,
                        incoming = pendingIncoming.toList(),
                        reply = null
                    )
                )
            }
        }
        return result.sortedBy { it.effectiveTimestamp }
    }

    private fun redactWithSenderNames(text: String, senderNames: List<String>): String {
        if (text.isBlank()) return ""
        if (senderNames.isEmpty()) return SensitiveDataRedactor.redact(text, null)
        var current = SensitiveDataRedactor.redact(text, senderNames.first())
        for (i in 1 until senderNames.size) {
            current = SensitiveDataRedactor.redact(current, senderNames[i])
        }
        return current
    }

    companion object {
        const val RETENTION_DAYS = 90L
        const val RETENTION_MS = RETENTION_DAYS * 24L * 60L * 60L * 1000L

        const val DEFAULT_PROFILE_LABEL = "Tanpa profil"
        const val DRAFT_SOURCE_MANUAL = "Manual"
        const val DRAFT_SOURCE_TEMPLATE = "Templat"
        const val DRAFT_SOURCE_TEMPLATE_POLISHED = "Templat + Haluskan AI"
        const val DRAFT_SOURCE_HISTORY = "riwayat"

        private const val CSV_HEADER =
            "tanggal,pertanyaan,jenis,profil,status,pilihan_wizard,sumber_draf,draf_awal,teks_akhir"

        fun buildHistoryDedupeKey(
            contactKey: String,
            firstIncomingTs: Long,
            combinedIncoming: String
        ): String {
            val normalizedText = normalizeForDiff(combinedIncoming).lowercase(Locale.ROOT)
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$contactKey|$firstIncomingTs|$normalizedText".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return "HIST|$digest"
        }

        fun formatDate(timestampMs: Long): String {
            val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            return formatter.format(Date(timestampMs))
        }

        fun serializeWizardChoices(choices: List<WizardChoiceRecord>): String {
            if (choices.isEmpty()) return "[]"
            val arr = JSONArray()
            choices.forEach { choice ->
                val obj = JSONObject()
                obj.put("step", choice.stepNumber)
                obj.put("question", choice.questionText)
                obj.put("answer", choice.answerText)
                val opts = JSONArray()
                choice.selectedOptions.forEach { opts.put(it) }
                obj.put("options", opts)
                arr.put(obj)
            }
            return arr.toString()
        }

        fun deserializeWizardChoices(rawJson: String): List<WizardChoiceRecord> {
            if (rawJson.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(rawJson)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val optsArr = obj.optJSONArray("options")
                        val options = buildList {
                            if (optsArr != null) {
                                for (j in 0 until optsArr.length()) {
                                    val opt = optsArr.optString(j).trim()
                                    if (opt.isNotEmpty()) add(opt)
                                }
                            }
                        }
                        add(
                            WizardChoiceRecord(
                                stepNumber = obj.optInt("step", 0),
                                questionText = obj.optString("question", "").trim(),
                                answerText = obj.optString("answer", "").trim(),
                                selectedOptions = options
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun formatWizardChoicesSummary(choices: List<WizardChoiceRecord>): String {
            return choices
                .filter { it.answerText.isNotBlank() || it.selectedOptions.isNotEmpty() }
                .joinToString(" | ") { item ->
                    val ans = if (item.answerText.isNotBlank()) {
                        item.answerText
                    } else {
                        item.selectedOptions.joinToString(", ")
                    }
                    if (item.stepNumber > 0) "${item.stepNumber}: $ans" else ans
                }
        }

        fun exportCsv(logs: List<QuestionInsightLogEntity>): String {
            val sb = StringBuilder()
            sb.appendLine(CSV_HEADER)
            logs.forEach { log ->
                val cells = listOf(
                    log.dateText.ifBlank { formatDate(log.timestamp) },
                    log.questionText,
                    log.category,
                    log.profileName,
                    log.statusName,
                    log.wizardChoicesSummary,
                    log.draftSource,
                    log.initialDraft,
                    log.finalText
                )
                sb.appendLine(cells.joinToString(",") { escapeCsvCell(it) })
            }
            return sb.toString().trimEnd('\n', '\r') + "\n"
        }

        fun buildInsightsSummary(
            logs: List<QuestionInsightLogEntity>,
            profiles: List<ReplyProfile>
        ): InsightsSummary {
            val uncategorizedLogs = logs.filter {
                it.category == QuestionCategoryClassifier.CATEGORY_UNCATEGORIZED
            }

            // 1. Pertanyaan terbanyak (dikelompokkan dari teks pertanyaan yang sudah disamarkan)
            val questionGroups = linkedMapOf<String, MutableList<QuestionInsightLogEntity>>()
            logs.forEach { log ->
                val clean = log.questionText.trim()
                if (clean.isEmpty()) return@forEach
                val key = clean
                    .lowercase()
                    .replace(Regex("[?!.,:;\\s]+$"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (key.isEmpty()) return@forEach
                questionGroups.getOrPut(key) { mutableListOf() }.add(log)
            }
            val topQuestions = questionGroups.values
                .map { group ->
                    val latest = group.maxByOrNull { it.timestamp } ?: group.first()
                    TopQuestionStat(
                        questionText = latest.questionText.trim(),
                        category = latest.category,
                        count = group.size,
                        latestTimestamp = latest.timestamp
                    )
                }
                .sortedWith(compareByDescending<TopQuestionStat> { it.count }.thenByDescending { it.latestTimestamp })

            // 2. Draf paling sering diedit
            val generatedLogs = logs.filter { it.initialDraft.isNotBlank() }
            val draftGroups = linkedMapOf<String, MutableList<QuestionInsightLogEntity>>()
            generatedLogs.forEach { log ->
                val key = buildString {
                    append(normalizeForDiff(log.initialDraft))
                    append('|')
                    append(log.profileName.lowercase())
                    append('|')
                    append(log.statusName.lowercase())
                }
                draftGroups.getOrPut(key) { mutableListOf() }.add(log)
            }
            val mostEditedDrafts = draftGroups.values
                .mapNotNull { group ->
                    val editedItems = group.filter { it.wasEdited }
                    if (editedItems.isEmpty()) return@mapNotNull null
                    val latestEdited = editedItems.maxByOrNull { it.timestamp } ?: editedItems.first()
                    EditedDraftStat(
                        initialDraft = latestEdited.initialDraft,
                        latestFinalText = latestEdited.finalText,
                        draftSource = latestEdited.draftSource,
                        profileName = latestEdited.profileName,
                        statusName = latestEdited.statusName,
                        editCount = editedItems.size,
                        totalSentCount = group.size
                    )
                }
                .sortedWith(
                    compareByDescending<EditedDraftStat> { it.editCount }
                        .thenByDescending { it.totalSentCount }
                )

            // 3. Pilihan wizard yang tak pernah dipakai di semua profil aktif
            val usedOptionsByProfileId = mutableMapOf<String, MutableMap<String, MutableSet<String>>>()
            val usedOptionsByProfileName = mutableMapOf<String, MutableMap<String, MutableSet<String>>>()

            logs.forEach { log ->
                val choices = deserializeWizardChoices(log.wizardChoicesJson)
                if (choices.isEmpty()) return@forEach
                val pid = log.profileId.trim().lowercase()
                val pname = log.profileName.trim().lowercase()
                choices.forEach { choice ->
                    val qKey = normalizeQuestionKey(choice.questionText)
                    if (qKey.isEmpty()) return@forEach
                    val usedTokens = buildSet {
                        choice.selectedOptions.forEach { opt ->
                            val clean = opt.trim().lowercase()
                            if (clean.isNotEmpty()) add(clean)
                        }
                        val rawAns = choice.answerText.trim().lowercase()
                        if (rawAns.isNotEmpty()) {
                            add(rawAns)
                            // Antisipasi multi-pilih yang disimpan sebagai teks "A, B dan C"
                            rawAns.split(Regex("\\s*(?:,|\\bdan\\b)\\s*"))
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .forEach { add(it) }
                        }
                    }
                    if (pid.isNotEmpty()) {
                        usedOptionsByProfileId
                            .getOrPut(pid) { mutableMapOf() }
                            .getOrPut(qKey) { mutableSetOf() }
                            .addAll(usedTokens)
                    }
                    if (pname.isNotEmpty()) {
                        usedOptionsByProfileName
                            .getOrPut(pname) { mutableMapOf() }
                            .getOrPut(qKey) { mutableSetOf() }
                            .addAll(usedTokens)
                    }
                }
            }

            val unusedOptions = mutableListOf<UnusedOptionStat>()
            profiles.filter { it.isEnabled }.forEach { profile ->
                val pid = profile.id.trim().lowercase()
                val pname = profile.name.trim().lowercase()

                fun collectForQuestions(branchLabel: String?, questions: List<ProfileQuestion>) {
                    questions.forEach { q ->
                        if (q.options.isEmpty()) return@forEach
                        val qKey = normalizeQuestionKey(q.displayText)
                        val usedSet = buildSet {
                            usedOptionsByProfileId[pid]?.get(qKey)?.let { addAll(it) }
                            usedOptionsByProfileName[pname]?.get(qKey)?.let { addAll(it) }
                        }
                        val unused = q.options.filter { opt ->
                            val optNorm = opt.trim().lowercase()
                            optNorm !in usedSet && usedSet.none { used ->
                                used.contains(optNorm) && optNorm.length >= 3
                            }
                        }
                        if (unused.isNotEmpty()) {
                            unusedOptions.add(
                                UnusedOptionStat(
                                    profileId = profile.id,
                                    profileName = profile.name,
                                    branchLabel = branchLabel,
                                    questionNumber = q.number,
                                    questionText = q.displayText,
                                    unusedOptions = unused
                                )
                            )
                        }
                    }
                }

                collectForQuestions(null, profile.questions)
                profile.branches.forEach { (branchName, branchQuestions) ->
                    collectForQuestions(branchName, branchQuestions)
                }
            }

            return InsightsSummary(
                totalLogs = logs.size,
                uncategorizedCount = uncategorizedLogs.size,
                editedDraftCount = generatedLogs.count { it.wasEdited },
                topQuestions = topQuestions,
                uncategorizedLogs = uncategorizedLogs,
                mostEditedDrafts = mostEditedDrafts,
                unusedOptions = unusedOptions
            )
        }

        private fun normalizeForDiff(text: String): String =
            text.trim().replace(Regex("\\s+"), " ")

        private fun normalizeQuestionKey(questionText: String): String =
            ProfileQuestion.stripMultiSelectMarker(questionText)
                .lowercase()
                .replace(Regex("[?!.,:\\s]+$"), "")
                .replace(Regex("\\s+"), " ")
                .trim()

        private fun escapeCsvCell(value: String): String {
            val clean = value.replace("\r\n", "\n").replace("\r", "\n")
            val escaped = clean.replace("\"", "\"\"")
            return "\"$escaped\""
        }
    }
}
