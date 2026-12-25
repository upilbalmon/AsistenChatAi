package com.example.service

import com.example.data.AiApiClient
import com.example.data.ChatMessageEntity
import com.example.model.AiProvider
import com.example.model.AiWritingAction
import com.example.model.AppSettings
import com.example.model.ReplyProfile

data class AiDraftOutcome(
    val text: String,
    val provider: AiProvider,
    val modelId: String,
    val usedBackup: Boolean
)

/**
 * Layanan asisten tulis AI (hanya dipanggil saat pengguna menekan tombol AI).
 * Menggunakan maksimal 10 pesan terakhir dari ruang chat tersebut dan melarang
 * penambahan fakta atau janji baru.
 */
class AiAssistantService(
    private val apiClient: AiApiClient
) {
    suspend fun runAction(
        action: AiWritingAction,
        settings: AppSettings,
        recentMessages: List<ChatMessageEntity>,
        composerText: String,
        contactName: String,
        activeProfile: ReplyProfile? = null,
        profileAnswers: Map<Int, String> = emptyMap()
    ): Result<AiDraftOutcome> {
        val endpoints = buildEndpoints(settings)
        if (endpoints.isEmpty()) {
            return Result.failure(IllegalStateException("API Key belum diatur di Pengaturan."))
        }

        val limitedContext = recentMessages.takeLast(MAX_CONTEXT_MESSAGES)
        val systemPrompt = buildSystemPrompt(action, activeProfile)
        val userPrompt = buildUserPrompt(
            action = action,
            contactName = contactName,
            contextMessages = limitedContext,
            composerText = composerText,
            activeProfile = activeProfile,
            profileAnswers = profileAnswers
        )

        var lastError: Throwable? = null
        for ((index, endpoint) in endpoints.withIndex()) {
            val result = apiClient.generateText(
                rawApiKey = endpoint.apiKey,
                provider = endpoint.provider,
                modelId = endpoint.modelId,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                maxTokens = 512,
                temperature = when (action) {
                    AiWritingAction.Proofread -> 0.2
                    is AiWritingAction.Translate -> 0.3
                    else -> 0.5
                }
            )
            if (result.isSuccess) {
                val aiResult = result.getOrThrow()
                return Result.success(
                    AiDraftOutcome(
                        text = sanitizeOutput(aiResult.text),
                        provider = aiResult.provider,
                        modelId = aiResult.modelId,
                        usedBackup = index > 0
                    )
                )
            }
            lastError = result.exceptionOrNull()
        }

        return Result.failure(lastError ?: IllegalStateException("Gagal menghasilkan draf AI."))
    }

    private data class Endpoint(
        val apiKey: String,
        val provider: AiProvider,
        val modelId: String
    )

    private fun buildEndpoints(settings: AppSettings): List<Endpoint> {
        val list = mutableListOf<Endpoint>()
        if (settings.isConfigured) {
            list.add(Endpoint(settings.apiKey, settings.detectedProvider, settings.selectedModel))
        }
        if (settings.hasBackupConfigured) {
            list.add(Endpoint(settings.backupApiKey, settings.backupProvider, settings.backupModel))
        }
        return list
    }

    companion object {
        const val MAX_CONTEXT_MESSAGES = 10

        fun buildSystemPrompt(
            action: AiWritingAction,
            activeProfile: ReplyProfile? = null
        ): String {
            val taskInstruction = when (action) {
                AiWritingAction.GenerateReply ->
                    "Susun draf balasan pesan pribadi WhatsApp yang natural berdasarkan pesan terakhir dari kontak. Jika pengguna memberi poin/catatan di kolom ketik, jadikan poin itu sebagai isi utama balasan."
                AiWritingAction.GenerateFromPoints ->
                    "Susun pesan WhatsApp pribadi yang jelas, sopan, natural, dan siap kirim berdasarkan poin-poin singkat yang ditulis pengguna. Jangan menambahkan fakta, tanggal, harga, atau janji di luar poin tersebut."
                AiWritingAction.Proofread ->
                    "Rapikan ejaan, tanda baca, kapitalisasi, dan susunan kalimat dari draf pengguna tanpa mengubah makna maupun gaya utamanya."
                AiWritingAction.Improve ->
                    "Sempurnakan draf pengguna agar lebih jelas, mengalir alami, sopan, dan enak dibaca tanpa mengubah maksud aslinya."
                is AiWritingAction.ChangeTone ->
                    action.tone.instruction
                is AiWritingAction.ChangeLength ->
                    action.length.instruction
                is AiWritingAction.Translate ->
                    "Terjemahkan draf pengguna ke bahasa ${action.language.promptName} dengan alami, akurat, dan tetap menjaga nada percakapan."
            }

            val profileBlock = if (activeProfile != null) {
                buildString {
                    appendLine()
                    appendLine("PROFIL BALASAN AKTIF: ${activeProfile.name}")
                    appendLine("Gaya:")
                    appendLine(activeProfile.styleText.trim())
                    appendLine()
                    appendLine("Aturan Profil:")
                    appendLine(activeProfile.rulesText.trim())
                }.trimEnd()
            } else {
                ""
            }

            return buildString {
                appendLine("Kamu adalah asisten penulis pesan pribadi (seperti JetWriter) untuk WhatsApp.")
                appendLine("Tugas saat ini: $taskInstruction")
                if (profileBlock.isNotEmpty()) {
                    appendLine(profileBlock)
                }
                appendLine()
                appendLine("ATURAN WAJIB:")
                appendLine("- Kembalikan HANYA teks pesan siap diedit oleh pengguna, tanpa tanda kutip pembuka/penutup, tanpa judul, dan tanpa penjelasan tambahan.")
                appendLine("- JANGAN menambah fakta, angka, harga, jadwal, alasan, atau janji baru yang tidak ada di riwayat pesan, jawaban pengguna, atau teks pengguna.")
                appendLine("- Gunakan HANYA informasi dari 10 pesan terakhir percakapan ini, jawaban pertanyaan profil (jika ada), dan teks pengguna.")
                append("- Jika aksi bukan Terjemahkan, ikuti bahasa utama yang dipakai pengguna atau kontak.")
            }
        }

        fun buildUserPrompt(
            action: AiWritingAction,
            contactName: String,
            contextMessages: List<ChatMessageEntity>,
            composerText: String,
            activeProfile: ReplyProfile? = null,
            profileAnswers: Map<Int, String> = emptyMap()
        ): String {
            val contextBlock = if (contextMessages.isEmpty()) {
                "(Belum ada riwayat pesan.)"
            } else {
                contextMessages.takeLast(MAX_CONTEXT_MESSAGES).joinToString("\n") { msg ->
                    val speaker = if (msg.isOutgoing) "Saya" else contactName.ifBlank { "Kontak" }
                    "$speaker: ${msg.text.trim()}"
                }
            }

            val answersBlock = if (activeProfile != null) {
                val answeredLines = activeProfile.questions.mapNotNull { q ->
                    val ans = profileAnswers[q.number]?.trim().orEmpty()
                    if (ans.isNotEmpty()) "- ${q.text}: $ans" else null
                }
                if (answeredLines.isNotEmpty()) answeredLines.joinToString("\n") else ""
            } else {
                ""
            }

            val cleanComposer = composerText.trim()
            return when (action) {
                AiWritingAction.GenerateReply -> buildString {
                    appendLine("Konteks 10 pesan terakhir:")
                    appendLine(contextBlock)
                    if (answersBlock.isNotEmpty()) {
                        appendLine()
                        appendLine("Jawaban pengguna untuk pertanyaan profil (${activeProfile?.name}):")
                        appendLine(answersBlock)
                    }
                    if (cleanComposer.isNotEmpty()) {
                        appendLine()
                        appendLine("Poin/catatan yang ingin disampaikan pengguna:")
                        appendLine(cleanComposer)
                    } else if (answersBlock.isEmpty()) {
                        appendLine()
                        appendLine("Tidak ada poin tambahan. Buat balasan aman dan sopan sesuai pesan terakhir tanpa menambah janji atau fakta baru.")
                    }
                }.trim()

                AiWritingAction.GenerateFromPoints -> buildString {
                    if (contactName.isNotBlank()) {
                        appendLine("Tujuan pesan: $contactName")
                        appendLine()
                    }
                    if (answersBlock.isNotEmpty()) {
                        appendLine("Jawaban pengguna:")
                        appendLine(answersBlock)
                        appendLine()
                    }
                    appendLine("Poin-poin yang ingin disampaikan pengguna:")
                    appendLine(cleanComposer)
                }.trim()

                else -> buildString {
                    appendLine("Konteks 10 pesan terakhir (hanya sebagai rujukan nada/bahasa):")
                    appendLine(contextBlock)
                    if (answersBlock.isNotEmpty()) {
                        appendLine()
                        appendLine("Catatan profil (${activeProfile?.name}):")
                        appendLine(answersBlock)
                    }
                    appendLine()
                    appendLine("Teks draf pengguna yang harus diproses:")
                    appendLine(cleanComposer)
                }.trim()
            }
        }

        fun sanitizeOutput(raw: String): String {
            var clean = raw.trim()
            if ((clean.startsWith("\"") && clean.endsWith("\"")) ||
                (clean.startsWith("“") && clean.endsWith("”"))
            ) {
                clean = clean.substring(1, clean.length - 1).trim()
            }
            return clean
        }
    }
}
