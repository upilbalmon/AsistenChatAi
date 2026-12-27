package com.example.service

import com.example.data.AiApiClient
import com.example.data.ChatMessageEntity
import com.example.model.AiProvider
import com.example.model.AiWritingAction
import com.example.model.AppSettings
import com.example.model.ComplexMessageAnalysis
import com.example.model.ConstraintConflict
import com.example.model.DualDrafts
import com.example.model.ExtractedRequestItem
import com.example.model.ProfileQuestion
import com.example.model.ReplyProfile
import org.json.JSONArray
import org.json.JSONObject

data class AiDraftOutcome(
    val text: String,
    val provider: AiProvider,
    val modelId: String,
    val usedBackup: Boolean,
    val dualDrafts: DualDrafts? = null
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
        profileAnswers: Map<Int, String> = emptyMap(),
        complexAnalysis: ComplexMessageAnalysis? = null,
        requestAnswers: Map<Int, String> = emptyMap(),
        conflictSolutions: Map<Int, String> = emptyMap(),
        requestDualDraft: Boolean = false,
        wizardQuestions: List<ProfileQuestion> = emptyList(),
        preferredGreeting: String = com.example.data.ReplyProfileRepository.DEFAULT_GREETING,
        preferredSalutation: String = com.example.data.ReplyProfileRepository.DEFAULT_SALUTATION
    ): Result<AiDraftOutcome> {
        val endpoints = buildEndpoints(settings)
        if (endpoints.isEmpty()) {
            return Result.failure(IllegalStateException("API Key belum diatur di Pengaturan."))
        }

        val effectiveGreeting = preferredGreeting.trim()
            .ifEmpty { com.example.data.ReplyProfileRepository.DEFAULT_GREETING }
        val effectiveSalutation = com.example.data.ReplyProfileRepository.normalizeSalutationInput(preferredSalutation)
            .ifEmpty { com.example.data.ReplyProfileRepository.DEFAULT_SALUTATION }

        val limitedContext = recentMessages.takeLast(MAX_CONTEXT_MESSAGES)
        val wantDualDraft = requestDualDraft ||
            (activeProfile?.dualDraft == true && action == AiWritingAction.GenerateReply)

        val systemPrompt = buildSystemPrompt(
            action = action,
            activeProfile = activeProfile,
            wantDualDraft = wantDualDraft,
            preferredGreeting = effectiveGreeting,
            preferredSalutation = effectiveSalutation
        )
        val userPrompt = buildUserPrompt(
            action = action,
            contactName = contactName,
            contextMessages = limitedContext,
            composerText = composerText,
            activeProfile = activeProfile,
            profileAnswers = profileAnswers,
            complexAnalysis = complexAnalysis,
            requestAnswers = requestAnswers,
            conflictSolutions = conflictSolutions,
            wizardQuestions = wizardQuestions,
            preferredGreeting = effectiveGreeting,
            preferredSalutation = effectiveSalutation
        )

        var lastError: Throwable? = null
        for ((index, endpoint) in endpoints.withIndex()) {
            val result = apiClient.generateText(
                rawApiKey = endpoint.apiKey,
                provider = endpoint.provider,
                modelId = endpoint.modelId,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                maxTokens = DRAFT_MAX_TOKENS,
                temperature = when (action) {
                    AiWritingAction.Proofread,
                    AiWritingAction.PolishTemplateDraft -> 0.2
                    is AiWritingAction.Translate -> 0.3
                    else -> 0.5
                }
            )
            if (result.isSuccess) {
                val aiResult = result.getOrThrow()
                val rawParsedDual = if (wantDualDraft) parseDualDrafts(aiResult.text) else null
                val parsedDual = rawParsedDual?.let { dual ->
                    DualDrafts(
                        soft = replaceResidualPlaceholders(dual.soft, effectiveGreeting, effectiveSalutation),
                        firm = replaceResidualPlaceholders(dual.firm, effectiveGreeting, effectiveSalutation)
                    )
                }
                val finalText = parsedDual?.soft ?: replaceResidualPlaceholders(
                    sanitizeOutput(aiResult.text),
                    effectiveGreeting,
                    effectiveSalutation
                )
                return Result.success(
                    AiDraftOutcome(
                        text = finalText,
                        provider = aiResult.provider,
                        modelId = aiResult.modelId,
                        usedBackup = index > 0,
                        dualDrafts = parsedDual
                    )
                )
            }
            lastError = result.exceptionOrNull()
        }

        return Result.failure(lastError ?: IllegalStateException("Gagal menghasilkan draf AI."))
    }

    /**
     * Memecah pesan rumit menjadi daftar permintaan (termasuk penandaan mana yang sudah terjawab)
     * dan daftar batasan/syarat yang disebutkan pengirim.
     */
    suspend fun analyzeComplexMessage(
        settings: AppSettings,
        recentMessages: List<ChatMessageEntity>,
        contactName: String,
        activeProfile: ReplyProfile? = null
    ): Result<ComplexMessageAnalysis> {
        val endpoints = buildEndpoints(settings)
        if (endpoints.isEmpty()) {
            return Result.failure(IllegalStateException("API Key belum diatur di Pengaturan."))
        }

        val limited = recentMessages.takeLast(MAX_CONTEXT_MESSAGES)
        val contextBlock = limited.joinToString("\n") { msg ->
            val speaker = if (msg.isOutgoing) "Saya" else contactName.ifBlank { "Kontak" }
            "$speaker: ${msg.text.trim()}"
        }

        val systemPrompt = buildString {
            appendLine("Kamu adalah analis pesan WhatsApp pribadi.")
            appendLine("Tugas: pecah pesan masuk terakhir dan konteks 10 pesan terakhir menjadi daftar permintaan dan daftar batasan/syarat.")
            if (activeProfile != null) {
                appendLine("Konteks profil aktif: ${activeProfile.name}")
            }
            appendLine("Kembalikan HANYA JSON valid tanpa markdown tambahan dengan skema persis ini:")
            appendLine("""{"is_complex":true,"summary":"ringkasan 1 kalimat","requests":[{"text":"permintaan singkat","answered":false,"answer":""}],"constraints":["batasan/syarat singkat"]}""")
            appendLine("Aturan:")
            appendLine("- Tandai answered=true jika 'Saya' sudah menjawab permintaan itu di riwayat pesan, lalu isi field answer dengan ringkasan jawabannya.")
            appendLine("- Jangan mengarang permintaan atau batasan yang tidak ada di chat.")
            append("- Batasi maksimal 8 permintaan dan 6 batasan.")
        }

        val userPrompt = "Riwayat 10 pesan terakhir:\n$contextBlock"

        var lastError: Throwable? = null
        for (endpoint in endpoints) {
            val result = apiClient.generateText(
                rawApiKey = endpoint.apiKey,
                provider = endpoint.provider,
                modelId = endpoint.modelId,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                maxTokens = DRAFT_MAX_TOKENS,
                temperature = 0.2
            )
            if (result.isSuccess) {
                val parsed = parseComplexAnalysisJson(result.getOrThrow().text)
                if (parsed != null) {
                    return Result.success(parsed)
                }
                lastError = IllegalStateException("Respons analisis pesan rumit tidak dapat dibaca.")
            } else {
                lastError = result.exceptionOrNull()
            }
        }
        return Result.failure(lastError ?: IllegalStateException("Gagal menganalisis pesan rumit."))
    }

    /**
     * Memeriksa apakah jawaban pengguna bertentangan dengan batasan yang terdeteksi.
     * Menjalankan deteksi cepat lokal dulu; jika ada batasan & jawaban serta API tersedia,
     * AI memverifikasi pertentangan yang lebih halus.
     */
    suspend fun checkConstraintConflicts(
        settings: AppSettings,
        requests: List<ExtractedRequestItem>,
        constraints: List<String>,
        answers: Map<Int, String>,
        activeProfile: ReplyProfile? = null
    ): Result<List<ConstraintConflict>> {
        if (constraints.isEmpty() || answers.values.all { it.isBlank() }) {
            return Result.success(emptyList())
        }

        val endpoints = buildEndpoints(settings)
        if (endpoints.isEmpty()) {
            return Result.success(detectLocalConflicts(requests, constraints, answers))
        }

        val requestAnswerBlock = requests.mapNotNull { req ->
            val ans = answers[req.id]?.trim().orEmpty()
            if (ans.isNotEmpty()) "- Permintaan: ${req.text} | Jawaban pengguna: $ans" else null
        }.joinToString("\n")

        if (requestAnswerBlock.isBlank()) {
            return Result.success(emptyList())
        }

        val constraintsBlock = constraints.joinToString("\n") { "- $it" }

        val systemPrompt = buildString {
            appendLine("Kamu adalah pemeriksa konsistensi antara jawaban pengguna dan batasan dalam chat.")
            if (activeProfile != null) {
                appendLine("Profil aktif: ${activeProfile.name}")
            }
            appendLine("Kembalikan HANYA JSON valid tanpa markdown tambahan:")
            appendLine("""{"conflicts":[{"request":"teks permintaan","answer":"jawaban pengguna","constraint":"batasan yang bertentangan","reason":"penjelasan singkat 1 kalimat"}]}""")
            append("- Jika tidak ada pertentangan nyata, kembalikan {\"conflicts\":[]}. Jangan mengada-ada.")
        }

        val userPrompt = buildString {
            appendLine("Batasan:")
            appendLine(constraintsBlock)
            appendLine()
            appendLine("Jawaban pengguna:")
            append(requestAnswerBlock)
        }

        for (endpoint in endpoints) {
            val result = apiClient.generateText(
                rawApiKey = endpoint.apiKey,
                provider = endpoint.provider,
                modelId = endpoint.modelId,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                maxTokens = DRAFT_MAX_TOKENS,
                temperature = 0.1
            )
            if (result.isSuccess) {
                val parsed = parseConflictsJson(result.getOrThrow().text)
                if (parsed != null) {
                    return Result.success(parsed)
                }
            }
        }
        return Result.success(detectLocalConflicts(requests, constraints, answers))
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
        const val DRAFT_MAX_TOKENS = 1500
        const val DUAL_DRAFT_SOFT_MARKER = "[VERSI_LUNAK]"
        const val DUAL_DRAFT_FIRM_MARKER = "[VERSI_TEGAS]"

        fun buildSystemPrompt(
            action: AiWritingAction,
            activeProfile: ReplyProfile? = null,
            wantDualDraft: Boolean = false,
            preferredGreeting: String = com.example.data.ReplyProfileRepository.DEFAULT_GREETING,
            preferredSalutation: String = com.example.data.ReplyProfileRepository.DEFAULT_SALUTATION
        ): String {
            val greeting = preferredGreeting.trim()
                .ifEmpty { com.example.data.ReplyProfileRepository.DEFAULT_GREETING }
            val salutation = com.example.data.ReplyProfileRepository.normalizeSalutationInput(preferredSalutation)
                .ifEmpty { com.example.data.ReplyProfileRepository.DEFAULT_SALUTATION }
            val defaultCsStyle = "Gunakan bahasa Indonesia yang ramah dan sopan ala CS konter servis, awali dengan salam \"$salutation\" dan gunakan sapaan \"$greeting\" untuk menyapa lawan bicara, susun dalam 2-4 kalimat yang mengalir alami seperti diketik sendiri, dan hindari gaya kaku seperti laporan."
            val taskInstruction = when (action) {
                AiWritingAction.GenerateReply ->
                    "Susun draf balasan pesan pribadi WhatsApp yang natural berdasarkan pesan terakhir dari kontak. $defaultCsStyle Jika pengguna memberi poin/catatan di kolom ketik, jadikan poin itu sebagai isi utama balasan."
                AiWritingAction.GenerateFromPoints ->
                    "Susun pesan WhatsApp pribadi yang jelas dan siap kirim berdasarkan poin-poin singkat dari pengguna. $defaultCsStyle Jangan menambahkan fakta, tanggal, harga, atau janji di luar poin tersebut."
                AiWritingAction.Proofread ->
                    "Rapikan ejaan, tanda baca, kapitalisasi, dan susunan kalimat dari draf pengguna dengan tetap mempertahankan bahasa asli penulis serta makna maupun gaya utamanya."
                AiWritingAction.Improve ->
                    "Sempurnakan draf pengguna agar lebih jelas, mengalir alami, sopan, dan enak dibaca dengan tetap mempertahankan bahasa asli penulis tanpa mengubah maksud aslinya."
                AiWritingAction.PolishTemplateDraft ->
                    "Haluskan draf templat berikut dengan HANYA menata ulang kalimat agar mengalir alami. Gunakan bahasa Indonesia gaya CS konter servis yang ramah dan sopan, awali atau pertahankan salam \"$salutation\" serta gunakan sapaan \"$greeting\". Angka, nominal biaya/harga, waktu/durasi, hasil pengecekan, risiko, dan semua fakta di draf TIDAK BOLEH berubah, diganti, dikurangi, atau bertambah."
                is AiWritingAction.ChangeTone ->
                    "${action.tone.instruction} Pertahankan bahasa utama teks draf penulis."
                is AiWritingAction.ChangeLength ->
                    "${action.length.instruction} Pertahankan bahasa utama teks draf penulis."
                is AiWritingAction.Translate ->
                    "Terjemahkan draf pengguna ke bahasa ${action.language.promptName} dengan alami, akurat, dan tetap menjaga nada percakapan."
            }

            val profileBlock = if (activeProfile != null) {
                buildString {
                    appendLine()
                    appendLine("PROFIL BALASAN AKTIF: ${activeProfile.name}")
                    appendLine("Gaya (diutamakan jika berbeda dari gaya default CS konter servis):")
                    appendLine(activeProfile.styleText.trim())
                    appendLine()
                    appendLine("Aturan Profil:")
                    appendLine(activeProfile.rulesText.trim())
                }.trimEnd()
            } else {
                ""
            }

            val languageRule = when (action) {
                AiWritingAction.GenerateReply,
                AiWritingAction.GenerateFromPoints,
                AiWritingAction.PolishTemplateDraft ->
                    "- Balas WAJIB dalam bahasa Indonesia saja. JANGAN mencampur bahasa daerah atau slang walaupun lawan bicara memakainya, kecuali pengguna memintanya secara eksplisit di kolom ketik, di profil aktif, atau melalui menu Terjemahkan."
                AiWritingAction.Proofread,
                AiWritingAction.Improve,
                is AiWritingAction.ChangeTone,
                is AiWritingAction.ChangeLength ->
                    "- Pertahankan bahasa asli yang digunakan penulis pada draf teksnya (jangan menerjemahkan ke bahasa lain kecuali diminta)."
                is AiWritingAction.Translate ->
                    "- Kembalikan terjemahan sesuai bahasa tujuan (${action.language.promptName}) tanpa tambahan bahasa lain yang tidak diminta."
            }

            return buildString {
                appendLine("Kamu adalah asisten penulis pesan pribadi (seperti JetWriter) untuk WhatsApp.")
                appendLine("Tugas saat ini: $taskInstruction")
                if (profileBlock.isNotEmpty()) {
                    appendLine(profileBlock)
                    appendLine("- Jika gaya pada profil aktif berbeda dengan gaya default CS konter servis, utamakan gaya dari profil aktif tersebut, tetapi TETAP gunakan salam pembuka \"$salutation\" dan TETAP gunakan sapaan pilihan pengguna untuk kontak ini (\"$greeting\").")
                }
                if (activeProfile != null && action == AiWritingAction.GenerateReply) {
                    appendLine()
                    appendLine("SUSUNAN DRAF (gunakan hanya informasi yang tersedia, sampaikan mengalir tanpa menyebut label pertanyaan, urutkan sewajarnya):")
                    appendLine("1. Status")
                    appendLine("2. Hasil pengecekan")
                    appendLine("3. Estimasi biaya dan waktu")
                    appendLine("4. Risiko tindakan")
                    appendLine("5. Konfirmasi")
                }
                if (wantDualDraft) {
                    appendLine()
                    appendLine("FORMAT DUA DRAF (KASUS SENSITIF):")
                    appendLine("Buat DUA alternatif balasan menggunakan penanda persis berikut tanpa tambahan apa pun di luar kedua penanda:")
                    appendLine(DUAL_DRAFT_SOFT_MARKER)
                    appendLine("<versi lunak: empatik, halus, menjaga hubungan baik>")
                    appendLine(DUAL_DRAFT_FIRM_MARKER)
                    appendLine("<versi tegas: jelas pada batasan dan keputusan, tetap sopan dan profesional>")
                }
                appendLine()
                appendLine("ATURAN WAJIB:")
                if (!wantDualDraft) {
                    appendLine("- Kembalikan HANYA teks pesan siap diedit oleh pengguna, tanpa tanda kutip pembuka/penutup, tanpa judul, dan tanpa penjelasan tambahan.")
                }
                appendLine("- Gunakan salam pembuka \"$salutation\" dan sapaan \"$greeting\" untuk menyapa lawan bicara. JANGAN mengganti ke salam atau sapaan lain, JANGAN menuliskan placeholder mentah seperti {salam} atau {sapaan}, dan JANGAN menebak umur atau jenis kelamin lawan bicara dari nama maupun isi pesan.")
                appendLine("- Sampaikan semua fakta dari jawaban wizard yang diisi pengguna secara akurat tanpa menyebut label pertanyaan, urutkan sewajarnya dalam kalimat yang mengalir, dan ikuti gaya profil.")
                appendLine("- Bagian atau langkah yang dilewati/tidak diisi pengguna JANGAN disebut, JANGAN disinggung, dan JANGAN dikarang.")
                appendLine("- JANGAN menambah fakta, angka, harga, jadwal, alasan, atau janji baru yang tidak ada di riwayat pesan, jawaban pengguna, atau teks pengguna.")
                appendLine("- Gunakan HANYA informasi dari 10 pesan terakhir percakapan ini, jawaban pertanyaan profil/permintaan (jika ada), solusi konflik batasan (jika ada), dan teks pengguna.")
                if (action == AiWritingAction.PolishTemplateDraft) {
                    appendLine("- ATURAN KHUSUS HALUSKAN: Hanya menata kalimat ke bahasa Indonesia gaya CS konter yang ramah dan sopan dengan salam \"$salutation\" dan sapaan \"$greeting\". SEMUA angka, harga, durasi/waktu, tanggal, dan fakta pada draf asal wajib tetap persis sama tanpa diubah, dibulatkan, dikurangi, atau ditambah.")
                }
                append(languageRule)
            }
        }

        fun buildUserPrompt(
            action: AiWritingAction,
            contactName: String,
            contextMessages: List<ChatMessageEntity>,
            composerText: String,
            activeProfile: ReplyProfile? = null,
            profileAnswers: Map<Int, String> = emptyMap(),
            complexAnalysis: ComplexMessageAnalysis? = null,
            requestAnswers: Map<Int, String> = emptyMap(),
            conflictSolutions: Map<Int, String> = emptyMap(),
            wizardQuestions: List<ProfileQuestion> = emptyList(),
            preferredGreeting: String = com.example.data.ReplyProfileRepository.DEFAULT_GREETING,
            preferredSalutation: String = com.example.data.ReplyProfileRepository.DEFAULT_SALUTATION
        ): String {
            val greeting = preferredGreeting.trim()
                .ifEmpty { com.example.data.ReplyProfileRepository.DEFAULT_GREETING }
            val salutation = com.example.data.ReplyProfileRepository.normalizeSalutationInput(preferredSalutation)
                .ifEmpty { com.example.data.ReplyProfileRepository.DEFAULT_SALUTATION }
            val contextBlock = if (contextMessages.isEmpty()) {
                "(Belum ada riwayat pesan.)"
            } else {
                contextMessages.takeLast(MAX_CONTEXT_MESSAGES).joinToString("\n") { msg ->
                    val speaker = if (msg.isOutgoing) "Saya" else contactName.ifBlank { "Kontak" }
                    "$speaker: ${msg.text.trim()}"
                }
            }

            val answersBlock = if (profileAnswers.isNotEmpty()) {
                val handledNumbers = mutableSetOf<Int>()
                val answeredLines = mutableListOf<String>()
                val questionSource = if (wizardQuestions.isNotEmpty()) {
                    wizardQuestions
                } else {
                    activeProfile?.questions.orEmpty()
                }
                for (q in questionSource) {
                    val ans = profileAnswers[q.number]?.trim().orEmpty()
                    if (ans.isNotEmpty()) {
                        handledNumbers.add(q.number)
                        answeredLines.add("- ${q.text}: $ans")
                    }
                }
                // Sertakan juga jawaban wizard lain jika kuncinya tidak ada di activeProfile.questions
                profileAnswers.toSortedMap().forEach { (num, rawAns) ->
                    if (num !in handledNumbers) {
                        val ans = rawAns.trim()
                        if (ans.isNotEmpty()) {
                            answeredLines.add("- Langkah $num: $ans")
                        }
                    }
                }
                if (answeredLines.isNotEmpty()) answeredLines.joinToString("\n") else ""
            } else {
                ""
            }

            val breakdownBlock = if (complexAnalysis != null &&
                (complexAnalysis.requests.isNotEmpty() || complexAnalysis.constraints.isNotEmpty())
            ) {
                buildString {
                    if (complexAnalysis.requests.isNotEmpty()) {
                        appendLine("Daftar permintaan yang dipecah:")
                        complexAnalysis.requests.forEach { req ->
                            val userAns = requestAnswers[req.id]?.trim().orEmpty()
                            val effectiveAns = userAns.ifEmpty { req.detectedAnswer?.trim().orEmpty() }
                            when {
                                effectiveAns.isNotEmpty() -> appendLine("- ${req.text} -> Jawaban: $effectiveAns")
                                req.alreadyAnswered -> appendLine("- ${req.text} -> (Sudah terjawab di chat)")
                                else -> appendLine("- ${req.text} -> (Dilewati/belum dijawab)")
                            }
                        }
                    }
                    if (complexAnalysis.constraints.isNotEmpty()) {
                        appendLine("Batasan/syarat dalam pesan:")
                        complexAnalysis.constraints.forEach { c ->
                            appendLine("- $c")
                        }
                    }
                    val validSolutions = conflictSolutions.entries
                        .mapNotNull { (idx, sol) -> sol.trim().takeIf { it.isNotEmpty() }?.let { idx to it } }
                    if (validSolutions.isNotEmpty()) {
                        appendLine("Solusi pengguna untuk konflik batasan:")
                        validSolutions.forEach { (idx, sol) ->
                            appendLine("- Solusi #${idx + 1}: $sol")
                        }
                    }
                }.trim()
            } else {
                ""
            }

            val cleanComposer = composerText.trim()
            return when (action) {
                AiWritingAction.GenerateReply -> buildString {
                    appendLine("Salam pembuka kontak: $salutation. Sapaan kontak: $greeting (gunakan salam dan sapaan ini, jangan tulis {salam} dan jangan menebak umur atau jenis kelamin).")
                    appendLine("Konteks 10 pesan terakhir:")
                    appendLine(contextBlock)
                    if (answersBlock.isNotEmpty()) {
                        appendLine()
                        appendLine("Jawaban wizard pengguna (${activeProfile?.name ?: "Profil"}):")
                        appendLine(answersBlock)
                        appendLine("Instruksi: jadikan jawaban ini balasan WhatsApp yang mengalir seperti diketik sendiri. Sampaikan semua fakta yang diisi tanpa menyebut label pertanyaan, urutkan sewajarnya, ikuti gaya profil, pakai salam \"$salutation\" dan sapaan \"$greeting\". Jangan menambah fakta.")
                    }
                    if (breakdownBlock.isNotEmpty()) {
                        appendLine()
                        appendLine(breakdownBlock)
                    }
                    if (cleanComposer.isNotEmpty()) {
                        appendLine()
                        appendLine("Poin/catatan yang ingin disampaikan pengguna:")
                        appendLine(cleanComposer)
                    } else if (answersBlock.isEmpty() && breakdownBlock.isEmpty()) {
                        appendLine()
                        appendLine("Tidak ada poin tambahan. Buat balasan bahasa Indonesia saja dengan gaya CS konter servis yang ramah dan sopan (salam \"$salutation\", sapa \"$greeting\", 2-4 kalimat mengalir, ikuti gaya profil jika ada) tanpa menambah janji atau fakta baru.")
                    }
                }.trim()

                AiWritingAction.GenerateFromPoints -> buildString {
                    appendLine("Salam pembuka kontak: $salutation. Sapaan kontak: $greeting (gunakan salam dan sapaan ini, jangan tulis {salam} dan jangan menebak umur atau jenis kelamin).")
                    if (contactName.isNotBlank()) {
                        appendLine("Tujuan pesan: $contactName")
                        appendLine()
                    }
                    if (answersBlock.isNotEmpty()) {
                        appendLine("Jawaban pengguna:")
                        appendLine(answersBlock)
                        appendLine()
                    }
                    if (breakdownBlock.isNotEmpty()) {
                        appendLine(breakdownBlock)
                        appendLine()
                    }
                    appendLine("Poin-poin yang ingin disampaikan pengguna:")
                    appendLine(cleanComposer)
                }.trim()

                AiWritingAction.PolishTemplateDraft -> buildString {
                    appendLine("Salam pembuka kontak: $salutation. Sapaan kontak: $greeting (wajib gunakan salam dan sapaan ini, jangan tulis {salam} dan jangan menebak umur atau jenis kelamin).")
                    appendLine("Konteks 10 pesan terakhir (hanya sebagai rujukan sapaan/situasi):")
                    appendLine(contextBlock)
                    appendLine()
                    appendLine("Draf templat yang HARUS dihaluskan kalimatnya saja (angka, waktu, dan seluruh fakta wajib tetap persis, tidak boleh berubah atau bertambah):")
                    appendLine(cleanComposer)
                }.trim()

                else -> buildString {
                    appendLine("Salam pembuka kontak: $salutation. Sapaan kontak: $greeting (jangan tulis {salam} dan jangan menebak umur atau jenis kelamin).")
                    appendLine("Konteks 10 pesan terakhir (hanya sebagai rujukan nada/bahasa):")
                    appendLine(contextBlock)
                    if (answersBlock.isNotEmpty()) {
                        appendLine()
                        appendLine("Catatan profil (${activeProfile?.name}):")
                        appendLine(answersBlock)
                    }
                    if (breakdownBlock.isNotEmpty()) {
                        appendLine()
                        appendLine(breakdownBlock)
                    }
                    appendLine()
                    appendLine("Teks draf pengguna yang harus diproses:")
                    appendLine(cleanComposer)
                }.trim()
            }
        }

        fun looksComplexMessage(recentMessages: List<ChatMessageEntity>): Boolean {
            val latestIncoming = recentMessages.takeLast(MAX_CONTEXT_MESSAGES)
                .filter { !it.isOutgoing }
                .takeLast(2)
                .joinToString("\n") { it.text.trim() }
            if (latestIncoming.isBlank()) return false

            val questionMarks = latestIncoming.count { it == '?' }
            val lineBreaks = latestIncoming.count { it == '\n' }
            val hasConstraintKeyword = Regex(
                "\\b(harus|wajib|minimal|maksimal|deadline|paling lambat|sebelum|tidak boleh|jangan|syarat|budget|anggaran|kecuali|dengan catatan)\\b",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(latestIncoming)
            val hasListPattern = Regex("(^|\\n)\\s*(\\d+[.)]|[-*•])\\s+").containsMatchIn(latestIncoming)

            return latestIncoming.length >= 130 ||
                questionMarks >= 2 ||
                (lineBreaks >= 2 && hasListPattern) ||
                (hasConstraintKeyword && latestIncoming.length >= 60)
        }

        fun parseDualDrafts(raw: String): DualDrafts? {
            val cleaned = raw.trim()
            val softIdx = cleaned.indexOf(DUAL_DRAFT_SOFT_MARKER, ignoreCase = true)
            val firmIdx = cleaned.indexOf(DUAL_DRAFT_FIRM_MARKER, ignoreCase = true)
            if (softIdx < 0 || firmIdx < 0) return null

            val softText: String
            val firmText: String
            if (softIdx < firmIdx) {
                softText = cleaned.substring(softIdx + DUAL_DRAFT_SOFT_MARKER.length, firmIdx)
                firmText = cleaned.substring(firmIdx + DUAL_DRAFT_FIRM_MARKER.length)
            } else {
                firmText = cleaned.substring(firmIdx + DUAL_DRAFT_FIRM_MARKER.length, softIdx)
                softText = cleaned.substring(softIdx + DUAL_DRAFT_SOFT_MARKER.length)
            }

            val cleanSoft = sanitizeOutput(softText.trimStart(':', '-', '\n', ' '))
            val cleanFirm = sanitizeOutput(firmText.trimStart(':', '-', '\n', ' '))
            if (cleanSoft.isBlank() || cleanFirm.isBlank()) return null
            return DualDrafts(soft = cleanSoft, firm = cleanFirm)
        }

        fun parseComplexAnalysisJson(raw: String): ComplexMessageAnalysis? {
            val jsonText = extractJsonObject(raw) ?: return null
            return runCatching {
                val obj = JSONObject(jsonText)
                val isComplex = obj.optBoolean("is_complex", false)
                val summary = obj.optString("summary", "").trim()
                val reqArray = obj.optJSONArray("requests") ?: JSONArray()
                val requests = mutableListOf<ExtractedRequestItem>()
                for (i in 0 until reqArray.length().coerceAtMost(8)) {
                    val item = reqArray.optJSONObject(i) ?: continue
                    val text = item.optString("text", "").trim()
                    if (text.isEmpty()) continue
                    val answered = item.optBoolean("answered", false)
                    val answer = item.optString("answer", "").trim().takeIf { it.isNotEmpty() }
                    requests.add(
                        ExtractedRequestItem(
                            id = i + 1,
                            text = text,
                            alreadyAnswered = answered,
                            detectedAnswer = answer
                        )
                    )
                }
                val consArray = obj.optJSONArray("constraints") ?: JSONArray()
                val constraints = mutableListOf<String>()
                for (i in 0 until consArray.length().coerceAtMost(6)) {
                    val text = consArray.optString(i, "").trim()
                    if (text.isNotEmpty()) constraints.add(text)
                }
                ComplexMessageAnalysis(
                    isComplex = isComplex || requests.size >= 2 || constraints.isNotEmpty(),
                    requests = requests,
                    constraints = constraints,
                    summary = summary
                )
            }.getOrNull()
        }

        fun parseConflictsJson(raw: String): List<ConstraintConflict>? {
            val jsonText = extractJsonObject(raw) ?: return null
            return runCatching {
                val obj = JSONObject(jsonText)
                val arr = obj.optJSONArray("conflicts") ?: return@runCatching emptyList()
                val list = mutableListOf<ConstraintConflict>()
                for (i in 0 until arr.length().coerceAtMost(6)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val req = item.optString("request", "").trim()
                    val ans = item.optString("answer", "").trim()
                    val constraint = item.optString("constraint", "").trim()
                    val reason = item.optString("reason", "").trim()
                    if (constraint.isNotEmpty() && reason.isNotEmpty()) {
                        list.add(
                            ConstraintConflict(
                                requestText = req,
                                userAnswer = ans,
                                constraintText = constraint,
                                reason = reason
                            )
                        )
                    }
                }
                list
            }.getOrNull()
        }

        /**
         * Fallback deteksi konflik lokal sederhana jika AI tidak mengembalikan JSON valid.
         */
        fun detectLocalConflicts(
            requests: List<ExtractedRequestItem>,
            constraints: List<String>,
            answers: Map<Int, String>
        ): List<ConstraintConflict> {
            val conflicts = mutableListOf<ConstraintConflict>()
            for (req in requests) {
                val ans = answers[req.id]?.trim().orEmpty()
                if (ans.isEmpty()) continue
                val ansLower = ans.lowercase()
                for (constraint in constraints) {
                    val cLower = constraint.lowercase()
                    val deadlineTodayConflict = (cLower.contains("hari ini") || cLower.contains("sekarang")) &&
                        (ansLower.contains("besok") || ansLower.contains("lusa") || ansLower.contains("minggu depan"))
                    val refusalConflict = (cLower.contains("wajib") || cLower.contains("harus")) &&
                        (ansLower.contains("tidak bisa") || ansLower.contains("belum bisa") || ansLower.contains("batal"))
                    if (deadlineTodayConflict || refusalConflict) {
                        conflicts.add(
                            ConstraintConflict(
                                requestText = req.text,
                                userAnswer = ans,
                                constraintText = constraint,
                                reason = if (deadlineTodayConflict) {
                                    "Waktu pada jawaban lebih lambat dari batasan yang diminta."
                                } else {
                                    "Jawaban belum memenuhi syarat wajib pada batasan."
                                }
                            )
                        )
                    }
                }
            }
            return conflicts
        }

        private fun extractJsonObject(raw: String): String? {
            val trimmed = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return trimmed.substring(start, end + 1)
        }

        fun replaceResidualPlaceholders(
            text: String,
            greeting: String,
            salutation: String
        ): String {
            return text
                .replace(Regex("\\{salam\\}", RegexOption.IGNORE_CASE), salutation)
                .replace(Regex("\\{sapaan\\}", RegexOption.IGNORE_CASE), greeting)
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
