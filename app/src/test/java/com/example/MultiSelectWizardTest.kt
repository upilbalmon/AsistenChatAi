package com.example

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileParser
import com.example.model.AiWritingAction
import com.example.model.ProfileWizardState
import com.example.model.ProfileWizardSubmission
import com.example.model.ReplyProfile
import com.example.model.ReplyProfileParseResult
import com.example.model.WizardStepOutcome
import com.example.service.TemplateDraftRenderer
import com.example.ui.components.ProfileQuestionSheet
import com.example.ui.theme.AsistenChatTheme
import com.example.viewmodel.ComplexAnalysisUiState
import com.example.viewmodel.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MultiSelectWizardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, "profil").deleteRecursively()
        app.getSharedPreferences("asistenchat_reply_profiles", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private val multiRiskServisMarkdown = """
        ---
        name: Servis Risiko Multi
        pemicu: servis, hp, lcd, mati
        ---

        # Gaya
        Ramah dan jelas ala CS konter servis, sapa Kak, tanpa emoji.

        # Pertanyaan
        1. Status servis? | Belum dicek; Sudah dicek
        2. Progres? | Masih antrean; Dalam pengerjaan

        # Jalur: Sudah dicek
        1. Apa hasil pengecekan? | LCD rusak; IC power rusak; Baterai soak
        2. Estimasi biaya dan waktu? | 250rb 1 hari; 450rb 2 hari
        3. Risiko tindakan (bisa lebih dari satu)? | Data bisa hilang; Belum tentu berhasil; Garansi hangus; Tidak ada yang perlu disebut
        4. Konfirmasi lanjut? | Minta konfirmasi dulu; Langsung kerjakan

        # Templat: Sudah dicek
        {sapaan}, hasil pengecekan HP: {2}.
        Estimasi biaya dan waktu: {3}.
        Risiko tindakan: {4}.
        ?4=Data bisa hilang: Harap cadangkan data penting ya {sapaan}.
        ?4=Belum tentu berhasil: Tingkat keberhasilan tidak bisa dijamin 100%.
        ?4=Garansi hangus: Segel garansi resmi akan terbuka.
        ?4!=Tidak ada yang perlu disebut: Mohon dipertimbangkan risiko di atas.
        ?5=Minta konfirmasi dulu: Mohon konfirmasi ya {sapaan} sebelum kami kerjakan.

        # Aturan
        - Jangan mengarang harga atau waktu.
    """.trimIndent()

    private fun parseProfile(md: String): ReplyProfile {
        val parsedRes = ReplyProfileParser.parse(md)
        assertTrue("Expected valid profile, got $parsedRes", parsedRes is ReplyProfileParseResult.Success)
        val p = (parsedRes as ReplyProfileParseResult.Success).profile
        return ReplyProfile(
            id = "servis-risiko-multi",
            fileName = "servis-risiko-multi.md",
            name = p.name,
            triggers = p.triggers,
            styleText = p.styleText,
            questions = p.questions,
            rulesText = p.rulesText,
            rawMarkdown = p.rawMarkdown,
            dualDraft = p.dualDraft,
            branches = p.branches,
            templates = p.templates
        )
    }

    @Test
    fun parserMarksMultiSelectQuestionsAndHidesMarkerFromTitle() {
        val md = """
            ---
            name: Multi Tes
            pemicu: tes
            ---
            # Gaya
            Jelas.
            # Pertanyaan
            1. Status? | Belum dicek; Sudah dicek
            2. Keluhan utama? (Bisa Lebih Dari Satu) | Mati total; Layar gelap; Boros baterai
            # Jalur: Sudah dicek
            1. Hasil? | LCD retak
            2. Risiko tindakan (bisa lebih dari satu)? | Data bisa hilang; Belum tentu berhasil; Tidak ada yang perlu disebut
            # Aturan
            - Tetap rapi.
        """.trimIndent()

        val profile = parseProfile(md)
        assertFalse(profile.questions[0].allowMultiple)
        assertTrue(profile.questions[1].allowMultiple)
        assertEquals("Keluhan utama?", profile.questions[1].text)
        assertEquals("Keluhan utama?", profile.questions[1].displayText)
        assertFalse(profile.questions[1].displayText.contains("bisa lebih dari satu", ignoreCase = true))

        val branchQuestions = profile.branches["Sudah dicek"]!!
        assertFalse(branchQuestions[0].allowMultiple)
        assertTrue(branchQuestions[1].allowMultiple)
        assertEquals("Risiko tindakan?", branchQuestions[1].text)
        assertEquals("Risiko tindakan?", branchQuestions[1].displayText)
        assertFalse(branchQuestions[1].displayText.contains("bisa lebih dari satu", ignoreCase = true))
    }

    @Test
    fun multiSelectDoesNotAutoAdvanceCombinesWithFreeTextAndJoinsWithCommaAndDan() {
        val profile = parseProfile(multiRiskServisMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        var state = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        // Langkah 1..3 (single select -> langsung lanjut)
        state = (state.withSelectedOptionAndAdvance("Sudah dicek", null) as WizardStepOutcome.Updated).state
        state = (state.withSelectedOptionAndAdvance("LCD rusak", null) as WizardStepOutcome.Updated).state
        state = (state.withSelectedOptionAndAdvance("250rb 1 hari", null) as WizardStepOutcome.Updated).state
        assertEquals(4, state.stepNumberDisplay)
        assertTrue(state.currentQuestion!!.allowMultiple)

        // Ketuk pilihan ke-1 -> TIDAK langsung lanjut
        val tap1 = state.withSelectedOptionAndAdvance("Data bisa hilang", null)
        assertTrue(tap1 is WizardStepOutcome.Updated)
        state = (tap1 as WizardStepOutcome.Updated).state
        assertEquals(4, state.stepNumberDisplay)
        assertEquals(listOf("Data bisa hilang"), state.selectedMultiOptions[4])
        assertEquals("Data bisa hilang", state.answers[4])

        // Ketuk pilihan ke-2 -> masih di langkah 4, digabung pakai "dan"
        val tap2 = state.withSelectedOptionAndAdvance("Belum tentu berhasil", null)
        assertTrue(tap2 is WizardStepOutcome.Updated)
        state = (tap2 as WizardStepOutcome.Updated).state
        assertEquals(4, state.stepNumberDisplay)
        assertEquals(listOf("Data bisa hilang", "Belum tentu berhasil"), state.selectedMultiOptions[4])
        assertEquals("Data bisa hilang dan Belum tentu berhasil", state.answers[4])

        // Gabungkan isian bebas -> format koma dan "dan"
        state = state.withUpdatedDraftInput("layar bisa bergaris tipis")
        assertEquals(4, state.stepNumberDisplay)
        assertEquals(
            "Data bisa hilang, Belum tentu berhasil, dan layar bisa bergaris tipis",
            state.answers[4]
        )

        // Pakai tombol Lanjut untuk masuk ke langkah 5
        val nextOutcome = state.withFreeInputAndAdvance(null)
        assertTrue(nextOutcome is WizardStepOutcome.Updated)
        state = (nextOutcome as WizardStepOutcome.Updated).state
        assertEquals(5, state.stepNumberDisplay)

        val submitOutcome = state.withSelectedOptionAndAdvance("Minta konfirmasi dulu", null)
        assertTrue(submitOutcome is WizardStepOutcome.Submit)
        val submission = (submitOutcome as WizardStepOutcome.Submit).submission
        assertEquals(
            "Data bisa hilang, Belum tentu berhasil, dan layar bisa bergaris tipis",
            submission.profileAnswers[4]
        )
        assertEquals(
            listOf("Data bisa hilang", "Belum tentu berhasil"),
            submission.selectedMultiOptions[4]
        )
    }

    @Test
    fun exclusiveNoneOptionClearsOthersAndSelectingOtherOrFreeTextClearsNone() {
        val profile = parseProfile(multiRiskServisMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        var state = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        state = (state.withSelectedOptionAndAdvance("Sudah dicek", null) as WizardStepOutcome.Updated).state
        state = (state.withSelectedOptionAndAdvance("LCD rusak", null) as WizardStepOutcome.Updated).state
        state = (state.withSelectedOptionAndAdvance("250rb 1 hari", null) as WizardStepOutcome.Updated).state

        // Pilih dua risiko + isian bebas
        state = (state.withSelectedOptionAndAdvance("Data bisa hilang", null) as WizardStepOutcome.Updated).state
        state = (state.withSelectedOptionAndAdvance("Belum tentu berhasil", null) as WizardStepOutcome.Updated).state
        state = state.withUpdatedDraftInput("flexibel rawan putus")
        assertEquals(2, state.selectedMultiOptions[4]?.size)
        assertEquals("flexibel rawan putus", state.draftInputText)

        // Pilih "Tidak ada yang perlu disebut" -> hapus pilihan lain & isian bebas
        state = (state.withSelectedOptionAndAdvance("Tidak ada yang perlu disebut", null) as WizardStepOutcome.Updated).state
        assertEquals(listOf("Tidak ada yang perlu disebut"), state.selectedMultiOptions[4])
        assertEquals("", state.draftInputText)
        assertEquals("Tidak ada yang perlu disebut", state.answers[4])

        // Pilih risiko lain -> hapus "Tidak ada yang perlu disebut"
        state = (state.withSelectedOptionAndAdvance("Data bisa hilang", null) as WizardStepOutcome.Updated).state
        assertEquals(listOf("Data bisa hilang"), state.selectedMultiOptions[4])
        assertEquals("Data bisa hilang", state.answers[4])

        // Pilih "Tidak ada yang perlu disebut" lagi, lalu ketik isian bebas -> hapus "Tidak ada yang perlu disebut"
        state = (state.withSelectedOptionAndAdvance("Tidak ada yang perlu disebut", null) as WizardStepOutcome.Updated).state
        assertEquals(listOf("Tidak ada yang perlu disebut"), state.selectedMultiOptions[4])
        state = state.withUpdatedDraftInput("suara bisa mengecil")
        assertTrue(state.selectedMultiOptions[4].isNullOrEmpty())
        assertEquals("suara bisa mengecil", state.answers[4])
    }

    @Test
    fun backAndViewModelPreserveMultiSelectChipsAndFreeText() {
        val profile = parseProfile(multiRiskServisMarkdown)
        val viewModel = MainViewModel(app)
        val imported = viewModel.importProfileMarkdown(profile.rawMarkdown, "servis-risiko.md").getOrThrow()
        val analysis = ReplyProfileMatcher.analyzeQuestions(imported, emptyList())

        viewModel.openProfileWizard(imported, AiWritingAction.GenerateReply, analysis)
        var captured: ProfileWizardSubmission? = null

        viewModel.wizardSelectOption("Sudah dicek") { captured = it }
        viewModel.wizardSelectOption("LCD rusak") { captured = it }
        viewModel.wizardSelectOption("250rb 1 hari") { captured = it }

        // Di langkah 4 (multi-select): pilih 2 risiko + tambah isian bebas
        viewModel.wizardSelectOption("Data bisa hilang") { captured = it }
        viewModel.wizardSelectOption("Belum tentu berhasil") { captured = it }
        viewModel.updateWizardDraftInput("tombol volume agak keras")
        assertEquals(4, viewModel.wizardState.value.stepNumberDisplay)

        // Lanjut ke langkah 5
        viewModel.wizardNextStep { captured = it }
        assertEquals(5, viewModel.wizardState.value.stepNumberDisplay)

        // Tekan Kembali -> pilihan chip & isian bebas di langkah 4 tetap tersimpan
        viewModel.wizardGoBack()
        val restored = viewModel.wizardState.value
        assertEquals(4, restored.stepNumberDisplay)
        assertEquals(listOf("Data bisa hilang", "Belum tentu berhasil"), restored.selectedMultiOptions[4])
        assertEquals("tombol volume agak keras", restored.draftInputText)
        assertEquals(
            "Data bisa hilang, Belum tentu berhasil, dan tombol volume agak keras",
            restored.answers[4]
        )

        // Lanjut lalu selesaikan langkah 5
        viewModel.wizardNextStep { captured = it }
        viewModel.wizardSelectOption("Minta konfirmasi dulu") { captured = it }
        assertNotNull(captured)
        viewModel.applyTemplateDraft(captured!!)

        val draft = viewModel.composerState.value.text
        assertTrue(draft.contains("Data bisa hilang"))
        assertTrue(draft.contains("Belum tentu berhasil"))
        assertTrue(draft.contains("tombol volume agak keras"))
    }

    @Test
    fun templateMatchesSelectedTwoRisksInBothConditionsAndDraftText() {
        val profile = parseProfile(multiRiskServisMarkdown)
        val viewModel = MainViewModel(app)
        val imported = viewModel.importProfileMarkdown(profile.rawMarkdown, "servis-risiko-2.md").getOrThrow()
        val analysis = ReplyProfileMatcher.analyzeQuestions(imported, emptyList())

        viewModel.openProfileWizard(imported, AiWritingAction.GenerateReply, analysis)
        var captured: ProfileWizardSubmission? = null
        viewModel.wizardSelectOption("Sudah dicek") { captured = it }
        viewModel.wizardSelectOption("IC power rusak") { captured = it }
        viewModel.wizardSelectOption("450rb 2 hari") { captured = it }
        viewModel.wizardSelectOption("Data bisa hilang") { captured = it }
        viewModel.wizardSelectOption("Belum tentu berhasil") { captured = it }
        viewModel.wizardNextStep { captured = it }
        viewModel.wizardSelectOption("Minta konfirmasi dulu") { captured = it }

        assertNotNull(captured)
        viewModel.applyTemplateDraft(captured!!)

        val draft = viewModel.composerState.value.text
        // Kedua risiko muncul di {4} dan kedua kondisi ?4= aktif
        assertTrue(draft.contains("Risiko tindakan: Data bisa hilang dan Belum tentu berhasil."))
        assertTrue(draft.contains("Harap cadangkan data penting ya Kak."))
        assertTrue(draft.contains("Tingkat keberhasilan tidak bisa dijamin 100%."))
        assertTrue(draft.contains("Mohon dipertimbangkan risiko di atas."))
        // Pilihan yang tidak dipilih tidak muncul
        assertFalse(draft.contains("Segel garansi resmi akan terbuka"))

        // Uji langsung TemplateDraftRenderer tanpa multiSelections eksplisit juga mengenali jawaban tergabung
        val renderedFromTextOnly = TemplateDraftRenderer.render(
            templateLines = profile.findTemplateLines("Sudah dicek")!!,
            answers = mapOf(
                2 to "IC power rusak",
                3 to "450rb 2 hari",
                4 to "Data bisa hilang dan Belum tentu berhasil",
                5 to "Langsung kerjakan"
            )
        )
        assertTrue(renderedFromTextOnly.contains("Harap cadangkan data penting"))
        assertTrue(renderedFromTextOnly.contains("Tingkat keberhasilan tidak bisa dijamin 100%"))
        assertFalse(renderedFromTextOnly.contains("Segel garansi resmi"))
    }

    @Test
    fun composeWizardRendersMultiSelectChipsWithoutMarkerAndOnlyAdvancesOnNext() {
        val profile = parseProfile(multiRiskServisMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        var wizardState by mutableStateOf(
            ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)
        )

        composeRule.setContent {
            AsistenChatTheme {
                ProfileQuestionSheet(
                    wizardState = wizardState,
                    complexState = ComplexAnalysisUiState(),
                    onSelectOption = { option ->
                        when (val outcome = wizardState.withSelectedOptionAndAdvance(option, null)) {
                            is WizardStepOutcome.Updated -> wizardState = outcome.state
                            is WizardStepOutcome.Submit -> Unit
                        }
                    },
                    onDraftInputChange = { wizardState = wizardState.withUpdatedDraftInput(it) },
                    onNext = {
                        when (val outcome = wizardState.withFreeInputAndAdvance(null)) {
                            is WizardStepOutcome.Updated -> wizardState = outcome.state
                            is WizardStepOutcome.Submit -> Unit
                        }
                    },
                    onBack = { wizardState = wizardState.withGoBack() },
                    onSkip = {},
                    onGenerateNow = {},
                    onCancel = {},
                    onToggleDualDraft = {},
                    onToggleComplexSection = {},
                    onAnalyzeComplexity = {},
                    onRequestAnswerChange = { _, _ -> }
                )
            }
        }

        // Langkah 1..3 single-select langsung lanjut
        composeRule.onNodeWithTag("wizard_option_1_1").performClick() // Sudah dicek
        composeRule.waitForIdle()
        assertEquals(2, wizardState.stepNumberDisplay)

        composeRule.onNodeWithTag("wizard_option_2_0").performClick() // LCD rusak
        composeRule.waitForIdle()
        assertEquals(3, wizardState.stepNumberDisplay)

        composeRule.onNodeWithTag("wizard_option_3_0").performClick() // 250rb 1 hari
        composeRule.waitForIdle()
        assertEquals(4, wizardState.stepNumberDisplay)

        // Langkah 4: tanda "(bisa lebih dari satu)" tidak tampil di judul, memakai chip multi-select
        composeRule.onNodeWithTag("wizard_question_title").assertTextEquals("Risiko tindakan?")
        composeRule.onNodeWithTag("wizard_multi_select_hint").assertIsDisplayed()
        composeRule.onNodeWithTag("wizard_multi_chip_group_4").assertIsDisplayed()

        // Pilih dua risiko -> tetap di langkah 4 dari 5
        composeRule.onNodeWithTag("wizard_option_4_0").performClick()
        composeRule.onNodeWithTag("wizard_option_4_1").performClick()
        composeRule.waitForIdle()

        assertEquals(4, wizardState.stepNumberDisplay)
        assertEquals(listOf("Data bisa hilang", "Belum tentu berhasil"), wizardState.selectedMultiOptions[4])

        // Tekan Lanjut -> pindah ke langkah 5
        composeRule.onNodeWithTag("wizard_next_button").performClick()
        composeRule.waitForIdle()
        assertEquals(5, wizardState.stepNumberDisplay)

        // Tekan Kembali -> kembali ke langkah 4 dengan dua chip tetap terpilih
        composeRule.onNodeWithTag("wizard_back_button").performClick()
        composeRule.waitForIdle()
        assertEquals(4, wizardState.stepNumberDisplay)
        assertEquals(listOf("Data bisa hilang", "Belum tentu berhasil"), wizardState.selectedMultiOptions[4])
    }
}
