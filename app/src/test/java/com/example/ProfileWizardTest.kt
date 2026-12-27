package com.example

import com.example.data.ChatMessageEntity
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileParser
import com.example.model.AiWritingAction
import com.example.model.ProfileWizardState
import com.example.model.ReplyProfile
import com.example.model.ReplyProfileParseResult
import com.example.model.WizardStepOutcome
import com.example.service.AiAssistantService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfileWizardTest {

    private val servisHpMarkdown = """
        ---
        name: Servis HP
        pemicu: servis, hp, layar, baterai, mati, lcd, pengecekan
        ---

        # Gaya
        Ramah, jelas, dan transparan kepada pelanggan. Tanpa emoji.

        # Pertanyaan
        1. Status servis? | Belum dicek; Sedang dicek; Selesai dicek; Menunggu sparepart
        2. Hasil pengecekan? | IC power bermasalah; LCD rusak; Baterai soak; Software error
        3. Estimasi biaya dan waktu? | 150rb 1 hari; 350rb 2 hari; 500rb 3 hari
        4. Risiko tindakan? | Data bisa hilang; Layar bisa retak; Tidak ada risiko
        5. Konfirmasi lanjut? | Minta konfirmasi dulu; Tunggu DP; Langsung kerjakan jika setuju

        # Aturan
        - Jangan menjanjikan hasil di luar pengecekan.
        - Untuk keluhan biaya atau kerusakan tambahan, beri dua draf: lunak dan tegas.
    """.trimIndent()

    private fun parseProfile(md: String): ReplyProfile {
        val result = ReplyProfileParser.parse(md)
        assertTrue("Expected valid profile markdown, got: $result", result is ReplyProfileParseResult.Success)
        val parsed = (result as ReplyProfileParseResult.Success).profile
        return ReplyProfile(
            id = "servis-hp",
            fileName = "servis-hp.md",
            name = parsed.name,
            triggers = parsed.triggers,
            styleText = parsed.styleText,
            questions = parsed.questions,
            rulesText = parsed.rulesText,
            rawMarkdown = parsed.rawMarkdown,
            isBuiltIn = false,
            isEnabled = true,
            dualDraft = parsed.dualDraft
        )
    }

    private fun msg(id: Long, text: String, isOutgoing: Boolean) = ChatMessageEntity(
        id = id,
        contactKey = "wa|cust1",
        packageName = "com.whatsapp",
        senderName = "Budi",
        text = text,
        timestamp = id * 1000L,
        isOutgoing = isOutgoing,
        deliveryStatus = "SENT",
        dedupeKey = "wiz_$id"
    )

    @Test
    fun servisHpDisplaysFiveOrderedWizardSteps() {
        val profile = parseProfile(servisHpMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, listOf(msg(1, "Halo, servis HP saya bagaimana?", false)))
        val state = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        assertTrue(state.isOpen)
        assertEquals(5, state.totalSteps)
        assertEquals(1, state.stepNumberDisplay)
        assertEquals(
            listOf(
                "Status servis?",
                "Hasil pengecekan?",
                "Estimasi biaya dan waktu?",
                "Risiko tindakan?",
                "Konfirmasi lanjut?"
            ),
            state.steps.map { it.text }
        )
    }

    @Test
    fun wizardCapsQuestionsAtMaximumSixStepsInOrder() {
        val sevenQuestionsMd = """
            ---
            name: Banyak Pertanyaan
            pemicu: tes
            ---
            # Gaya
            Jelas.
            # Pertanyaan
            1. Status? | Belum dicek; Dicek
            2. Hasil? | Oke; Rusak
            3. Biaya dan waktu? | 100rb; 200rb
            4. Risiko? | Data hilang; Aman
            5. Konfirmasi? | Setuju; Tunda
            6. Pertanyaan keenam? | A; B
            7. Pertanyaan ketujuh? | C; D
            # Aturan
            - Tetap rapi.
        """.trimIndent()

        val profile = parseProfile(sevenQuestionsMd)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        val state = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        assertEquals(6, state.totalSteps)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), state.steps.map { it.number })
    }

    @Test
    fun statusBelumDicekImmediatelySubmitsDraftWithoutRemainingSteps() {
        val profile = parseProfile(servisHpMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, listOf(msg(1, "HP saya sudah dicek?", false)))
        val state = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        val outcome = state.withSelectedOptionAndAdvance("Belum dicek", complexAnalysis = null)
        assertTrue(outcome is WizardStepOutcome.Submit)
        val submission = (outcome as WizardStepOutcome.Submit).submission
        assertEquals(mapOf(1 to "Belum dicek"), submission.profileAnswers)
        assertFalse(submission.profileAnswers.containsKey(2))
        assertFalse(submission.profileAnswers.containsKey(3))
        assertFalse(submission.profileAnswers.containsKey(4))
        assertFalse(submission.profileAnswers.containsKey(5))
    }

    @Test
    fun goBackPreservesAnswersAndCurrentFreeInput() {
        val profile = parseProfile(servisHpMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        var state = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        // Step 1: pick status
        val step2Outcome = state.withSelectedOptionAndAdvance("Sedang dicek", null)
        assertTrue(step2Outcome is WizardStepOutcome.Updated)
        state = (step2Outcome as WizardStepOutcome.Updated).state
        assertEquals(2, state.stepNumberDisplay)

        // Step 2: type free text, then press Back before clicking Lanjut
        state = state.copy(draftInputText = "Konektor baterai longgar dan fleksibel LCD retak")
        val backState = state.withGoBack()
        assertEquals(1, backState.stepNumberDisplay)
        assertEquals("Sedang dicek", backState.answers[1])
        assertEquals("Sedang dicek", backState.draftInputText)
        assertEquals("Konektor baterai longgar dan fleksibel LCD retak", backState.answers[2])

        // Advance again from Step 1; Step 2 free text must still be intact
        val forwardOutcome = backState.withFreeInputAndAdvance(null)
        assertTrue(forwardOutcome is WizardStepOutcome.Updated)
        val forwardState = (forwardOutcome as WizardStepOutcome.Updated).state
        assertEquals(2, forwardState.stepNumberDisplay)
        assertEquals("Konektor baterai longgar dan fleksibel LCD retak", forwardState.draftInputText)
    }

    @Test
    fun skipOmitsAnswerAndGenerateNowIncludesCurrentDraftInput() {
        val profile = parseProfile(servisHpMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        var state = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        // Step 1 -> select option
        state = (state.withSelectedOptionAndAdvance("Selesai dicek", null) as WizardStepOutcome.Updated).state
        // Step 2 -> fill free text and advance
        state = state.copy(draftInputText = "IC charger mati")
        state = (state.withFreeInputAndAdvance(null) as WizardStepOutcome.Updated).state
        // Step 3 -> skip biaya dan waktu
        state = (state.withSkippedStep(null) as WizardStepOutcome.Updated).state
        assertEquals(4, state.stepNumberDisplay)
        assertNull(state.answers[3])

        // Step 4 -> type risk then tap Langsung buat
        state = state.copy(draftInputText = "Data berisiko terhapus")
        val submission = state.withGenerateNow(null)
        assertNotNull(submission)
        assertEquals("Selesai dicek", submission!!.profileAnswers[1])
        assertEquals("IC charger mati", submission.profileAnswers[2])
        assertFalse(submission.profileAnswers.containsKey(3))
        assertEquals("Data berisiko terhapus", submission.profileAnswers[4])
        assertFalse(submission.profileAnswers.containsKey(5))
    }

    @Test
    fun riskAndConfirmationAreNotSkippedOnVagueChatButSkippedWhenClearlyDiscussed() {
        val profile = parseProfile(servisHpMarkdown)

        val vagueChat = listOf(
            msg(1, "Gimana HP saya?", false),
            msg(2, "Oke ya aman kok, tidak ada masalah", true)
        )
        val vagueAnalysis = ReplyProfileMatcher.analyzeQuestions(profile, vagueChat)
        assertTrue(vagueAnalysis.unanswered.any { it.number == 4 })
        assertTrue(vagueAnalysis.unanswered.any { it.number == 5 })

        val clearChat = listOf(
            msg(1, "Kalau diganti LCD risikonya apa?", false),
            msg(2, "Risikonya data bisa hilang jika reset, mohon konfirmasi dulu sebelum lanjut.", true)
        )
        val clearAnalysis = ReplyProfileMatcher.analyzeQuestions(profile, clearChat)
        assertTrue(clearAnalysis.skippedAlreadyAnswered.any { it.number == 4 })
        assertTrue(clearAnalysis.skippedAlreadyAnswered.any { it.number == 5 })
    }

    @Test
    fun promptsIncludeAllWizardAnswersDraftOrderNoInventRuleAndDualDrafts() {
        val profile = parseProfile(servisHpMarkdown)
        val systemPrompt = AiAssistantService.buildSystemPrompt(
            action = AiWritingAction.GenerateReply,
            activeProfile = profile,
            wantDualDraft = true
        )
        assertTrue(systemPrompt.contains("SUSUNAN DRAF"))
        assertTrue(systemPrompt.contains("Status"))
        assertTrue(systemPrompt.contains("Hasil pengecekan"))
        assertTrue(systemPrompt.contains("Estimasi biaya dan waktu"))
        assertTrue(systemPrompt.contains("Risiko tindakan"))
        assertTrue(systemPrompt.contains("Konfirmasi"))
        assertTrue(systemPrompt.contains("JANGAN disebut, JANGAN disinggung, dan JANGAN dikarang"))
        assertTrue(systemPrompt.contains(AiAssistantService.DUAL_DRAFT_SOFT_MARKER))
        assertTrue(systemPrompt.contains(AiAssistantService.DUAL_DRAFT_FIRM_MARKER))

        val userPrompt = AiAssistantService.buildUserPrompt(
            action = AiWritingAction.GenerateReply,
            contactName = "Budi",
            contextMessages = listOf(msg(1, "Halo, HP saya sudah dicek?", false)),
            composerText = "",
            activeProfile = profile,
            profileAnswers = mapOf(
                1 to "Selesai dicek",
                2 to "Konektor LCD rusak dan korosi",
                3 to "Rp350.000 estimasi 2 hari",
                5 to "Mohon konfirmasi sebelum dikerjakan"
            )
        )
        assertTrue(userPrompt.contains("Selesai dicek"))
        assertTrue(userPrompt.contains("Konektor LCD rusak dan korosi"))
        assertTrue(userPrompt.contains("Rp350.000 estimasi 2 hari"))
        assertTrue(userPrompt.contains("Mohon konfirmasi sebelum dikerjakan"))
        // Step 4 skipped: must not appear in wizard answers sent to AI
        assertFalse(userPrompt.contains("Risiko tindakan?"))
    }
}
