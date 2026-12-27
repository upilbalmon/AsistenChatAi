package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileParser
import com.example.data.ReplyProfileRepository
import com.example.model.AiWritingAction
import com.example.model.FetchedProfileFile
import com.example.model.ProfileWizardState
import com.example.model.ReplyProfile
import com.example.model.ReplyProfileParseResult
import com.example.model.WizardStepOutcome
import com.example.service.AiAssistantService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BranchingWizardTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "profil").deleteRecursively()
        context.getSharedPreferences("asistenchat_reply_profiles", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private val servisBercabangMarkdown = """
        ---
        name: Servis HP Bercabang
        pemicu: servis, hp, lcd, baterai, janji
        ---

        # Gaya
        Ramah, jelas, dan transparan kepada pelanggan. Tanpa emoji.

        # Pertanyaan
        1. Status servis? | Belum dicek; Sedang dicek; Sudah dicek; Lewat dari janji
        2. Progres umum saat ini? | Masih antrean; Dalam pengerjaan

        # Jalur: Sudah dicek
        1. Apa hasil pengecekannya? | LCD rusak; IC power bermasalah; Baterai soak
        2. Estimasi biaya dan waktu? | 200rb 1 hari; 350rb 2 hari
        3. Risiko tindakan? | Data bisa hilang; Aman
        4. Konfirmasi lanjut? | Minta konfirmasi dulu; Langsung kerjakan

        # Jalur: Lewat dari janji
        1. Apa penyebab keterlambatan? | Sparepart belum datang; Antrean penuh
        2. Kapan target selesai baru? | Besok sore; Lusa; Minggu ini

        # Aturan
        - Jangan mengarang harga atau waktu selesai.
    """.trimIndent()

    private fun parseProfile(md: String): ReplyProfile {
        val res = ReplyProfileParser.parse(md)
        assertTrue("Expected valid profile, got $res", res is ReplyProfileParseResult.Success)
        val p = (res as ReplyProfileParseResult.Success).profile
        return ReplyProfile(
            id = "servis-bercabang",
            fileName = "servis-bercabang.md",
            name = p.name,
            triggers = p.triggers,
            styleText = p.styleText,
            questions = p.questions,
            rulesText = p.rulesText,
            rawMarkdown = p.rawMarkdown,
            isBuiltIn = false,
            isEnabled = true,
            dualDraft = p.dualDraft,
            branches = p.branches,
            templates = p.templates
        )
    }

    @Test
    fun sudahDicekAndLewatDariJanjiShowDifferentFormsAndStepCounts() {
        val profile = parseProfile(servisBercabangMarkdown)
        assertEquals(2, profile.branches.size)
        assertEquals(4, profile.branches["Sudah dicek"]?.size)
        assertEquals(2, profile.branches["Lewat dari janji"]?.size)

        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        val initial = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        // Cabang "Sudah dicek" -> total 5 langkah (1 status + 4 lanjutan)
        val sudahOutcome = initial.withSelectedOptionAndAdvance("Sudah dicek", null)
        assertTrue(sudahOutcome is WizardStepOutcome.Updated)
        val sudahState = (sudahOutcome as WizardStepOutcome.Updated).state
        assertEquals("Sudah dicek", sudahState.activeBranchName)
        assertEquals(5, sudahState.totalSteps)
        assertEquals(2, sudahState.stepNumberDisplay)
        assertEquals("Apa hasil pengecekannya?", sudahState.currentQuestion?.text)

        // Cabang "Lewat dari janji" -> total 3 langkah (1 status + 2 lanjutan)
        val lewatOutcome = initial.withSelectedOptionAndAdvance("Lewat dari janji", null)
        assertTrue(lewatOutcome is WizardStepOutcome.Updated)
        val lewatState = (lewatOutcome as WizardStepOutcome.Updated).state
        assertEquals("Lewat dari janji", lewatState.activeBranchName)
        assertEquals(3, lewatState.totalSteps)
        assertEquals(2, lewatState.stepNumberDisplay)
        assertEquals("Apa penyebab keterlambatan?", lewatState.currentQuestion?.text)

        assertFalse(sudahState.currentQuestion?.text == lewatState.currentQuestion?.text)
    }

    @Test
    fun changingStatusViaBackDeletesOldBranchAnswers() {
        val profile = parseProfile(servisBercabangMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        var state = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        // Pilih "Sudah dicek" lalu isi pertanyaan lanjutan #2 & #3
        state = (state.withSelectedOptionAndAdvance("Sudah dicek", null) as WizardStepOutcome.Updated).state
        state = (state.withSelectedOptionAndAdvance("LCD rusak", null) as WizardStepOutcome.Updated).state
        state = state.copy(draftInputText = "Rp400rb 2 hari")

        // Kembali dua kali ke pertanyaan pertama (status)
        state = state.withGoBack()
        assertEquals(2, state.stepNumberDisplay)
        assertEquals("LCD rusak", state.draftInputText)

        state = state.withGoBack()
        assertEquals(1, state.stepNumberDisplay)
        assertEquals("Sudah dicek", state.draftInputText)

        // Ganti status ke "Lewat dari janji" -> jawaban cabang lama harus terhapus
        state = (state.withSelectedOptionAndAdvance("Lewat dari janji", null) as WizardStepOutcome.Updated).state
        assertEquals("Lewat dari janji", state.activeBranchName)
        assertEquals(3, state.totalSteps)
        assertEquals(2, state.stepNumberDisplay)
        assertEquals("", state.draftInputText)
        assertEquals(mapOf(1 to "Lewat dari janji"), state.answers)

        // Selesaikan cabang "Lewat dari janji" dan pastikan tidak ada sisa jawaban "Sudah dicek"
        state = (state.withSelectedOptionAndAdvance("Sparepart belum datang", null) as WizardStepOutcome.Updated).state
        val submitOutcome = state.withSelectedOptionAndAdvance("Besok sore", null)
        assertTrue(submitOutcome is WizardStepOutcome.Submit)
        val submission = (submitOutcome as WizardStepOutcome.Submit).submission

        assertEquals(
            mapOf(
                1 to "Lewat dari janji",
                2 to "Sparepart belum datang",
                3 to "Besok sore"
            ),
            submission.profileAnswers
        )
        assertFalse(submission.profileAnswers.values.any { it.contains("LCD rusak") || it.contains("Rp400rb") })

        val prompt = AiAssistantService.buildUserPrompt(
            action = AiWritingAction.GenerateReply,
            contactName = "Budi",
            contextMessages = emptyList(),
            composerText = "",
            activeProfile = profile,
            profileAnswers = submission.profileAnswers,
            wizardQuestions = submission.wizardQuestions
        )
        assertTrue(prompt.contains("Status servis?: Lewat dari janji"))
        assertTrue(prompt.contains("Apa penyebab keterlambatan?: Sparepart belum datang"))
        assertTrue(prompt.contains("Kapan target selesai baru?: Besok sore"))
        assertFalse(prompt.contains("LCD rusak"))
    }

    @Test
    fun statusWithoutBranchUsesDefaultPertanyaanAndTotalStepsCappedAt6() {
        val longBranchMd = """
            ---
            name: Servis Panjang
            pemicu: servis
            ---
            # Gaya
            Jelas.
            # Pertanyaan
            1. Status? | Belum dicek; Proses; Ribet
            2. Catatan proses? | Antre; Dikerjakan
            # Jalur: Ribet
            1. Lanjutan satu? | A
            2. Lanjutan dua? | B
            3. Lanjutan tiga? | C
            4. Lanjutan empat? | D
            5. Lanjutan lima? | E
            6. Lanjutan enam? | F
            # Aturan
            - Tetap sopan.
        """.trimIndent()

        val profile = parseProfile(longBranchMd)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        val initial = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        // Status tanpa jalur ("Proses") memakai "# Pertanyaan"
        val defaultPath = (initial.withSelectedOptionAndAdvance("Proses", null) as WizardStepOutcome.Updated).state
        assertEquals(null, defaultPath.activeBranchName)
        assertEquals(2, defaultPath.totalSteps)
        assertEquals("Catatan proses?", defaultPath.currentQuestion?.text)

        // Status "Belum dicek" tanpa jalur tetap langsung submit
        val quickSubmit = initial.withSelectedOptionAndAdvance("Belum dicek", null)
        assertTrue(quickSubmit is WizardStepOutcome.Submit)

        // Jalur dengan >5 pertanyaan lanjutan tetap dibatasi maksimal 6 langkah total
        val cappedBranch = (initial.withSelectedOptionAndAdvance("Ribet", null) as WizardStepOutcome.Updated).state
        assertEquals("Ribet", cappedBranch.activeBranchName)
        assertEquals(6, cappedBranch.totalSteps)
        assertEquals(
            listOf("Status?", "Lanjutan satu?", "Lanjutan dua?", "Lanjutan tiga?", "Lanjutan empat?", "Lanjutan lima?"),
            cappedBranch.steps.map { it.text }
        )
    }

    @Test
    fun sudahDicekBranchDisplaysKonfirmasiAsStepSix() {
        val sixStepSudahDicekMd = """
            ---
            name: Servis HP 6 Langkah
            pemicu: servis, hp, lcd
            ---
            # Gaya
            Ramah ala CS konter servis.
            # Pertanyaan
            1. Status servis? | Belum dicek; Sudah dicek
            # Jalur: Sudah dicek
            1. Hasil pengecekan? | LCD rusak; Baterai soak
            2. Estimasi biaya? | 250rb; 400rb
            3. Estimasi waktu? | 1 hari; 2 hari
            4. Risiko tindakan? | Data bisa hilang; Aman
            5. Konfirmasi lanjut? | Minta konfirmasi dulu; Langsung kerjakan
            # Templat: Sudah dicek
            Hasil: {2}. Biaya: {3}. Waktu: {4}. Risiko: {5}.
            ?6=Minta konfirmasi dulu: Mohon konfirmasi dulu ya Kak.
            # Aturan
            - Jangan mengarang harga.
        """.trimIndent()

        val profile = parseProfile(sixStepSudahDicekMd)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        var state = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        state = (state.withSelectedOptionAndAdvance("Sudah dicek", null) as WizardStepOutcome.Updated).state
        assertEquals(6, state.totalSteps)
        assertEquals(6, state.steps[5].number)
        assertEquals("Konfirmasi lanjut?", state.steps[5].text)

        state = (state.withSelectedOptionAndAdvance("LCD rusak", null) as WizardStepOutcome.Updated).state
        state = (state.withSelectedOptionAndAdvance("250rb", null) as WizardStepOutcome.Updated).state
        state = (state.withSelectedOptionAndAdvance("1 hari", null) as WizardStepOutcome.Updated).state
        state = (state.withSelectedOptionAndAdvance("Aman", null) as WizardStepOutcome.Updated).state

        assertEquals(6, state.stepNumberDisplay)
        assertEquals(6, state.totalSteps)
        assertEquals("Konfirmasi lanjut?", state.currentQuestion?.text)

        val submit = state.withSelectedOptionAndAdvance("Minta konfirmasi dulu", null)
        assertTrue(submit is WizardStepOutcome.Submit)
        val submission = (submit as WizardStepOutcome.Submit).submission
        assertEquals("Minta konfirmasi dulu", submission.profileAnswers[6])
        val rendered = com.example.service.TemplateDraftRenderer.render(
            profile.findTemplateLines("Sudah dicek")!!,
            submission.profileAnswers
        )
        assertTrue(rendered.contains("Mohon konfirmasi dulu ya Kak."))
    }

    @Test
    fun belumDicekShortcutIsDisabledWhenBelumDicekHasOwnBranch() {
        val mdWithBelumDicekBranch = """
            ---
            name: Servis Antrean
            pemicu: servis
            ---
            # Gaya
            Jelas.
            # Pertanyaan
            1. Status? | Belum dicek; Sudah dicek
            # Jalur: Belum dicek
            1. Antrean nomor berapa? | 1 sampai 5; Lebih dari 5
            2. Perkiraan mulai dicek? | Sore ini; Besok pagi
            # Aturan
            - Jangan berjanji sebelum dicek.
        """.trimIndent()

        val profile = parseProfile(mdWithBelumDicekBranch)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        val initial = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        val outcome = initial.withSelectedOptionAndAdvance("Belum dicek", null)
        assertTrue(
            "Expected Belum dicek with a defined branch to advance instead of immediate submit",
            outcome is WizardStepOutcome.Updated
        )
        val next = (outcome as WizardStepOutcome.Updated).state
        assertEquals("Belum dicek", next.activeBranchName)
        assertEquals(3, next.totalSteps)
        assertEquals(2, next.stepNumberDisplay)
        assertEquals("Antrean nomor berapa?", next.currentQuestion?.text)
    }

    @Test
    fun parserRejectsUnknownEmptyDuplicateAndMalformedBranches() {
        val unknownBranch = """
            ---
            name: Tes
            pemicu: tes
            ---
            # Gaya
            Jelas.
            # Pertanyaan
            1. Status? | Sudah dicek; Belum dicek
            # Jalur: Tidak Ada Di Pilihan
            1. Pertanyaan? | Ya; Tidak
            # Aturan
            - Aman.
        """.trimIndent()
        val unknownRes = ReplyProfileParser.parse(unknownBranch)
        assertTrue(unknownRes is ReplyProfileParseResult.Error)
        assertTrue((unknownRes as ReplyProfileParseResult.Error).message.contains("pilihan di pertanyaan pertama"))

        val emptyNameBranch = unknownBranch.replace("# Jalur: Tidak Ada Di Pilihan", "# Jalur:")
        val emptyRes = ReplyProfileParser.parse(emptyNameBranch)
        assertTrue(emptyRes is ReplyProfileParseResult.Error)

        val duplicateBranch = """
            ---
            name: Tes
            pemicu: tes
            ---
            # Gaya
            Jelas.
            # Pertanyaan
            1. Status? | Sudah dicek
            # Jalur: Sudah dicek
            1. Tanya satu? | Ya
            # Jalur: sudah dicek
            1. Tanya dua? | Tidak
            # Aturan
            - Aman.
        """.trimIndent()
        val dupRes = ReplyProfileParser.parse(duplicateBranch)
        assertTrue(dupRes is ReplyProfileParseResult.Error)

        val badQuestionInBranch = """
            ---
            name: Tes
            pemicu: tes
            ---
            # Gaya
            Jelas.
            # Pertanyaan
            1. Status? | Sudah dicek
            # Jalur: Sudah dicek
            Tanpa nomor titik
            # Aturan
            - Aman.
        """.trimIndent()
        val badQRes = ReplyProfileParser.parse(badQuestionInBranch)
        assertTrue(badQRes is ReplyProfileParseResult.Error)
    }

    @Test
    fun branchesPersistAcrossImportEditGitHubSyncAndShare() {
        val repo = ReplyProfileRepository(context)

        // 1. Impor
        val imported = repo.importProfile(servisBercabangMarkdown, "servis-cabang.md").getOrThrow()
        assertEquals(2, imported.branches.size)
        assertTrue(imported.rawMarkdown.contains("# Jalur: Sudah dicek"))
        assertTrue(imported.rawMarkdown.contains("# Jalur: Lewat dari janji"))

        // 2. Edit (ubah isi jalur)
        val editedMd = servisBercabangMarkdown.replace("200rb 1 hari; 350rb 2 hari", "250rb 1 hari; 450rb 2 hari")
        val edited = repo.updateProfile(imported.id, editedMd).getOrThrow()
        assertTrue(edited.branches["Sudah dicek"]?.get(1)?.options?.contains("250rb 1 hari") == true)

        // 3. Muat ulang dari disk
        val reloaded = ReplyProfileRepository(context).profiles.value.first { it.id == imported.id }
        assertEquals(2, reloaded.branches.size)
        assertTrue(reloaded.rawMarkdown.contains("250rb 1 hari"))

        // 4. Sinkron GitHub
        val syncResult = repo.applySyncedProfiles(
            listOf(FetchedProfileFile("servis-sync.md", servisBercabangMarkdown))
        )
        assertTrue(syncResult.isSuccess)
        val synced = repo.profiles.value.first { it.id == "servis-sync" }
        assertEquals(2, synced.branches.size)
        assertTrue(synced.rawMarkdown.contains("# Jalur: Lewat dari janji"))

        // 5. Bagikan
        val shareIntent = repo.buildShareIntent(synced)
        val innerIntent = shareIntent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        assertNotNull(innerIntent)
        val sharedText = innerIntent!!.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(sharedText.contains("# Jalur: Sudah dicek"))
        assertTrue(sharedText.contains("# Jalur: Lewat dari janji"))
    }
}
