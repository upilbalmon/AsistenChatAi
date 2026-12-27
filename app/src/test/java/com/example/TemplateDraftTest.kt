package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChatMessageEntity
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileParser
import com.example.data.ReplyProfileRepository
import com.example.model.AiWritingAction
import com.example.model.DeliveryStatus
import com.example.model.FetchedProfileFile
import com.example.model.ProfileWizardState
import com.example.model.ReplyProfile
import com.example.model.ReplyProfileParseResult
import com.example.model.WizardStepOutcome
import com.example.service.AiAssistantService
import com.example.service.TemplateDraftRenderer
import com.example.viewmodel.MainViewModel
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
class TemplateDraftTest {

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

    private val servisDenganTemplatMarkdown = """
        ---
        name: Servis HP Templat
        pemicu: servis, hp, lcd, baterai, janji
        ---

        # Gaya
        Ramah, sopan ala CS konter servis, sapa Kak, tanpa emoji.

        # Pertanyaan
        1. Status servis? | Belum dicek; Sudah dicek; Lewat dari janji
        2. Progres saat ini? | Masih antrean; Sedang ditangani

        # Jalur: Sudah dicek
        1. Hasil pengecekan? | LCD retak; IC power rusak; Baterai kembung
        2. Estimasi biaya dan waktu? | 250rb 1 hari; 400rb 2 hari
        3. Risiko tindakan? | Data bisa hilang; Aman
        4. Konfirmasi lanjut? | Minta konfirmasi dulu; Langsung kerjakan

        # Templat: Sudah dicek
        halo Kak, HP sudah kami cek dengan hasil: {2}..
        estimasi biaya dan waktu pengerjaan: {3} , ,
        Risiko tindakan: {4}.
        ?5=Minta konfirmasi dulu: Mohon konfirmasi ya Kak sebelum kami kerjakan!
        ?5!=Minta konfirmasi dulu: Kami lanjutkan sesuai pilihan ({5}).

        # Aturan
        - Jangan mengarang harga atau waktu selesai.
    """.trimIndent()

    private fun parseProfile(md: String): ReplyProfile {
        val parsedRes = ReplyProfileParser.parse(md)
        assertTrue("Expected valid profile, got $parsedRes", parsedRes is ReplyProfileParseResult.Success)
        val p = (parsedRes as ReplyProfileParseResult.Success).profile
        return ReplyProfile(
            id = "servis-templat",
            fileName = "servis-templat.md",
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
    fun templateRendererSubstitutesBranchAnswersAndEvaluatesConditionsCleanly() {
        val profile = parseProfile(servisDenganTemplatMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        var wizard = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis)

        // Selesaikan wizard lewat cabang "Sudah dicek"
        wizard = (wizard.withSelectedOptionAndAdvance("Sudah dicek", null) as WizardStepOutcome.Updated).state
        wizard = (wizard.withSelectedOptionAndAdvance("LCD retak.", null) as WizardStepOutcome.Updated).state
        wizard = (wizard.withSelectedOptionAndAdvance("250rb 1 hari", null) as WizardStepOutcome.Updated).state
        wizard = (wizard.withSelectedOptionAndAdvance("Aman", null) as WizardStepOutcome.Updated).state
        val submitOutcome = wizard.withSelectedOptionAndAdvance("Minta konfirmasi dulu", null)
        assertTrue(submitOutcome is WizardStepOutcome.Submit)
        val submission = (submitOutcome as WizardStepOutcome.Submit).submission

        val templateLines = submission.profile.findTemplateLines("Sudah dicek")
        assertNotNull(templateLines)

        val draftEquals = TemplateDraftRenderer.render(templateLines!!, submission.profileAnswers)
        assertEquals(
            "Halo Kak, HP sudah kami cek dengan hasil: LCD retak. Estimasi biaya dan waktu pengerjaan: 250rb 1 hari, Risiko tindakan: Aman. Mohon konfirmasi ya Kak sebelum kami kerjakan!",
            draftEquals
        )

        // Uji cabang kondisi "!=" (jawaban nomor 5 berbeda dari "Minta konfirmasi dulu")
        val altAnswers = submission.profileAnswers.toMutableMap().apply {
            put(5, "Langsung kerjakan")
        }
        val draftNotEquals = TemplateDraftRenderer.render(templateLines, altAnswers)
        assertTrue(draftNotEquals.contains("Kami lanjutkan sesuai pilihan (Langsung kerjakan)."))
        assertFalse(draftNotEquals.contains("Mohon konfirmasi ya Kak"))
    }

    @Test
    fun templateRendererDropsLinesWithEmptyAnswersAndCleansPunctuation() {
        val lines = listOf(
            "halo kak , , hasil cek : {2}..",
            "biaya {3} , estimasi selesai.",
            "risiko: {4}!.",
            "?5=Langsung kerjakan: segera kami proses ya Kak.",
            "?5!=Langsung kerjakan: menunggu konfirmasi ({5})."
        )
        // Langkah 3 (biaya) dan 5 (konfirmasi) dikosongkan / dilewati
        val rendered = TemplateDraftRenderer.render(
            templateLines = lines,
            answers = mapOf(
                1 to "Sudah dicek",
                2 to "baterai soak.",
                4 to "data aman!"
            )
        )

        // Baris biaya {3} serta baris ?5= / ?5!= dibuang karena jawabannya kosong
        assertEquals(
            "Halo kak, hasil cek: baterai soak. Risiko: data aman!",
            rendered
        )
        assertFalse(rendered.contains("biaya"))
        assertFalse(rendered.contains(".."))
        assertFalse(rendered.contains("!." ))
    }

    @Test
    fun branchKeepsSlotNumbersWhenIntermediateStepIsAutoSkipped() {
        val profile = parseProfile(servisDenganTemplatMarkdown)
        // Riwayat pesan keluar sudah menyebut hasil pengecekan "LCD retak", sehingga langkah {2} dilewati otomatis
        val recent = listOf(
            ChatMessageEntity(
                id = 1,
                contactKey = "wa:pelanggan",
                packageName = "com.whatsapp",
                senderName = "Pelanggan",
                text = "HP saya gimana ya?",
                isOutgoing = false,
                isRead = true,
                deliveryStatus = DeliveryStatus.RECEIVED.name,
                timestamp = 1_000L,
                dedupeKey = "m1"
            ),
            ChatMessageEntity(
                id = 2,
                contactKey = "wa:pelanggan",
                packageName = "com.whatsapp",
                senderName = "Pelanggan",
                text = "Hasil pengecekannya LCD retak.",
                isOutgoing = true,
                isRead = true,
                deliveryStatus = DeliveryStatus.SENT.name,
                timestamp = 2_000L,
                dedupeKey = "m2"
            )
        )

        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, recent)
        var wizard = ProfileWizardState.openFor(profile, AiWritingAction.GenerateReply, analysis, recentMessages = recent)
        wizard = (wizard.withSelectedOptionAndAdvance("Sudah dicek", null) as WizardStepOutcome.Updated).state

        // Meski "Hasil pengecekan?" (slot 2) dilewati otomatis, pertanyaan biaya tetap berada di slot 3 dan konfirmasi di slot 5!
        assertEquals(listOf(1, 3, 4, 5), wizard.steps.map { it.number })
        wizard = (wizard.withSelectedOptionAndAdvance("250rb 1 hari", null) as WizardStepOutcome.Updated).state
        wizard = (wizard.withSelectedOptionAndAdvance("Aman", null) as WizardStepOutcome.Updated).state
        val submit = (wizard.withSelectedOptionAndAdvance("Langsung kerjakan", null) as WizardStepOutcome.Submit).submission

        val rendered = TemplateDraftRenderer.render(
            profile.findTemplateLines("Sudah dicek")!!,
            submit.profileAnswers
        )
        assertFalse(rendered.contains("hasil:"))
        assertTrue(rendered.contains("250rb 1 hari"))
        assertTrue(rendered.contains("Aman"))
        assertTrue(rendered.contains("Kami lanjutkan sesuai pilihan (Langsung kerjakan)."))
    }

    @Test
    fun offlineWizardCompletionBuildsEditableDraftInViewModelWithoutApiKeyOrNetwork() {
        val profile = parseProfile(servisDenganTemplatMarkdown)
        val viewModel = MainViewModel(app)
        val imported = viewModel.importProfileMarkdown(profile.rawMarkdown, "servis-templat.md").getOrThrow()

        // Pastikan tidak ada API key (simulasi offline/tanpa internet & tanpa API AI)
        assertFalse(viewModel.settings.value.hasAnyApiConfigured)

        // Simulasikan pengguna punya catatan awal sebelum membuka wizard
        viewModel.updateComposerText("Catatan awal")

        val analysis = ReplyProfileMatcher.analyzeQuestions(imported, emptyList())
        viewModel.openProfileWizard(imported, AiWritingAction.GenerateReply, analysis)

        var capturedSubmission: com.example.model.ProfileWizardSubmission? = null
        viewModel.wizardSelectOption("Sudah dicek") { capturedSubmission = it }
        viewModel.wizardSelectOption("LCD retak") { capturedSubmission = it }
        viewModel.wizardSelectOption("250rb 1 hari") { capturedSubmission = it }
        viewModel.wizardSelectOption("Aman") { capturedSubmission = it }
        viewModel.wizardSelectOption("Minta konfirmasi dulu") { capturedSubmission = it }

        assertNotNull(capturedSubmission)
        viewModel.applyTemplateDraft(capturedSubmission!!)

        val composer = viewModel.composerState.value
        assertTrue(composer.isTemplateDraft)
        assertFalse(composer.hasAiDraftApplied)
        assertFalse(composer.isGeneratingAi)
        assertEquals(
            "Halo Kak, HP sudah kami cek dengan hasil: LCD retak. Estimasi biaya dan waktu pengerjaan: 250rb 1 hari, Risiko tindakan: Aman. Mohon konfirmasi ya Kak sebelum kami kerjakan!",
            composer.text
        )

        // Draf bisa diedit pengguna secara manual
        viewModel.updateComposerText(composer.text + " Ditunggu kabarnya ya Kak.")
        assertTrue(viewModel.composerState.value.text.endsWith("Ditunggu kabarnya ya Kak."))

        // Kembalikan membawa kembali ke teks awal sebelum templat
        viewModel.restoreOriginalTextBeforeAi()
        assertEquals("Catatan awal", viewModel.composerState.value.text)
        assertFalse(viewModel.composerState.value.isTemplateDraft)
    }

    @Test
    fun polishTemplatePromptEnforcesCsStyleAndStrictFactPreservation() {
        val sysPrompt = AiAssistantService.buildSystemPrompt(
            action = AiWritingAction.PolishTemplateDraft,
            activeProfile = parseProfile(servisDenganTemplatMarkdown),
            wantDualDraft = false
        )
        assertTrue(sysPrompt.contains("CS konter servis"))
        assertTrue(sysPrompt.contains("HANYA menata ulang kalimat") || sysPrompt.contains("Hanya menata kalimat"))
        assertTrue(sysPrompt.contains("TIDAK BOLEH berubah"))
        assertTrue(sysPrompt.contains("angka"))
        assertTrue(sysPrompt.contains("waktu"))
        assertTrue(sysPrompt.contains("fakta"))
        assertTrue(sysPrompt.contains("bahasa Indonesia saja"))

        val userPrompt = AiAssistantService.buildUserPrompt(
            action = AiWritingAction.PolishTemplateDraft,
            contactName = "Budi",
            contextMessages = emptyList(),
            composerText = "Halo Kak, biaya Rp250.000 estimasi 2 hari."
        )
        assertTrue(userPrompt.contains("Rp250.000"))
        assertTrue(userPrompt.contains("2 hari"))
    }

    @Test
    fun complexMessageCanForceAiEvenWhenStatusHasTemplate() {
        val profile = parseProfile(servisDenganTemplatMarkdown)
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        var wizard = ProfileWizardState.openFor(
            profile = profile,
            action = AiWritingAction.GenerateReply,
            analysis = analysis,
            showComplexInitially = true
        )
        assertTrue(wizard.isComplexMessage)

        wizard = (wizard.withSelectedOptionAndAdvance("Sudah dicek", null) as WizardStepOutcome.Updated).state
        val forceAiSubmission = wizard.withGenerateNow(complexAnalysis = null, forceAi = true)
        assertNotNull(forceAiSubmission)
        assertTrue(forceAiSubmission!!.forceAi)

        // Status tanpa templat ("Lewat dari janji") tetap tidak punya templat sehingga memakai AI
        assertTrue(profile.findTemplateLines("Lewat dari janji") == null)
        assertNotNull(profile.findTemplateLines("Sudah dicek"))
    }

    @Test
    fun parserValidatesTemplateHeadersAndSyntaxAndPersistsAcrossImportEditSyncShare() {
        // 1. Nama status tidak ada di pilihan pertanyaan pertama ditolak
        val badStatusMd = servisDenganTemplatMarkdown.replace("# Templat: Sudah dicek", "# Templat: Status Asal")
        val badStatusRes = ReplyProfileParser.parse(badStatusMd)
        assertTrue(badStatusRes is ReplyProfileParseResult.Error)

        // 2. Templat kosong ditolak
        val emptyTemplateMd = servisDenganTemplatMarkdown.replace(
            """
            # Templat: Sudah dicek
            halo Kak, HP sudah kami cek dengan hasil: {2}..
            estimasi biaya dan waktu pengerjaan: {3} , ,
            Risiko tindakan: {4}.
            ?5=Minta konfirmasi dulu: Mohon konfirmasi ya Kak sebelum kami kerjakan!
            ?5!=Minta konfirmasi dulu: Kami lanjutkan sesuai pilihan ({5}).
            """.trimIndent(),
            "# Templat: Sudah dicek\n"
        )
        assertTrue(ReplyProfileParser.parse(emptyTemplateMd) is ReplyProfileParseResult.Error)

        // 3. Sintaks syarat tidak valid ditolak
        val badCondMd = servisDenganTemplatMarkdown.replace(
            "?5=Minta konfirmasi dulu:",
            "?lima=Minta konfirmasi dulu:"
        )
        assertTrue(ReplyProfileParser.parse(badCondMd) is ReplyProfileParseResult.Error)

        // 4. Persisten di impor, edit, reload, sinkron GitHub, dan bagikan
        val repo = ReplyProfileRepository(app)
        val imported = repo.importProfile(servisDenganTemplatMarkdown, "servis-templat.md").getOrThrow()
        assertEquals(1, imported.templates.size)

        val editedMd = servisDenganTemplatMarkdown.replace("halo Kak", "Permisi Kak")
        val edited = repo.updateProfile(imported.id, editedMd).getOrThrow()
        assertTrue(edited.findTemplateLines("Sudah dicek")?.firstOrNull()?.startsWith("Permisi Kak") == true)

        val reloaded = ReplyProfileRepository(app).profiles.value.first { it.id == imported.id }
        assertEquals(1, reloaded.templates.size)

        val syncRes = repo.applySyncedProfiles(
            listOf(FetchedProfileFile("servis-sync.md", servisDenganTemplatMarkdown))
        )
        assertTrue(syncRes.isSuccess)
        val synced = repo.profiles.value.first { it.id == "servis-sync" }
        assertEquals(1, synced.templates.size)

        val shareIntent = repo.buildShareIntent(synced)
        val innerIntent = shareIntent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        val sharedText = innerIntent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(sharedText.contains("# Templat: Sudah dicek"))
    }

    @Test
    fun freeTextOnConditionalQuestionAppendsToDraftWhileBuiltInOptionWithoutLineStaysEmpty() {
        val md = """
            ---
            name: Servis Konfirmasi Bebas
            pemicu: servis, hp, lcd
            ---

            # Gaya
            Ramah ala CS konter servis, sapa Kak.

            # Pertanyaan
            1. Status servis? | Belum dicek; Sudah dicek

            # Jalur: Sudah dicek
            1. Hasil pengecekan? | LCD retak; Baterai soak
            2. Estimasi biaya dan waktu? | 250rb 1 hari; 400rb 2 hari
            3. Risiko tindakan? | Data bisa hilang; Aman
            4. Konfirmasi lanjut? | Minta konfirmasi dulu; Langsung kerjakan; Tidak perlu konfirmasi

            # Templat: Sudah dicek
            {sapaan}, HP sudah dicek dengan hasil: {2}.
            Estimasi biaya dan waktu: {3}.
            Risiko: {4}.
            ?5=Minta konfirmasi dulu: Mohon konfirmasi ya {sapaan} sebelum kami kerjakan.
            ?5=Langsung kerjakan: Langsung kami kerjakan ya {sapaan}.

            # Aturan
            - Jangan mengarang harga atau waktu.
        """.trimIndent()

        val viewModel = MainViewModel(app)
        val imported = viewModel.importProfileMarkdown(md, "servis-bebas.md").getOrThrow()
        val analysis = ReplyProfileMatcher.analyzeQuestions(imported, emptyList())

        // 1. Isian bebas pada pertanyaan konfirmasi bersyarat ("Kabari kami sebelum jam 5 ya") tetap masuk di akhir draf
        viewModel.openProfileWizard(imported, AiWritingAction.GenerateReply, analysis)
        var capturedFree: com.example.model.ProfileWizardSubmission? = null
        viewModel.wizardSelectOption("Sudah dicek") { capturedFree = it }
        viewModel.wizardSelectOption("LCD retak") { capturedFree = it }
        viewModel.wizardSelectOption("250rb 1 hari") { capturedFree = it }
        viewModel.wizardSelectOption("Aman") { capturedFree = it }
        viewModel.updateWizardDraftInput("Kabari kami sebelum jam 5 ya")
        viewModel.wizardNextStep { capturedFree = it }

        assertNotNull(capturedFree)
        viewModel.applyTemplateDraft(capturedFree!!)
        val draftWithFreeText = viewModel.composerState.value.text
        assertEquals(
            "Kak, HP sudah dicek dengan hasil: LCD retak. Estimasi biaya dan waktu: 250rb 1 hari. Risiko: Aman. Kabari kami sebelum jam 5 ya.",
            draftWithFreeText
        )

        // 2. Pilihan bawaan tanpa baris templat ("Tidak perlu konfirmasi") tetap boleh kosong
        viewModel.openProfileWizard(imported, AiWritingAction.GenerateReply, analysis)
        var capturedBuiltIn: com.example.model.ProfileWizardSubmission? = null
        viewModel.wizardSelectOption("Sudah dicek") { capturedBuiltIn = it }
        viewModel.wizardSelectOption("LCD retak") { capturedBuiltIn = it }
        viewModel.wizardSelectOption("250rb 1 hari") { capturedBuiltIn = it }
        viewModel.wizardSelectOption("Aman") { capturedBuiltIn = it }
        viewModel.wizardSelectOption("Tidak perlu konfirmasi") { capturedBuiltIn = it }

        assertNotNull(capturedBuiltIn)
        viewModel.applyTemplateDraft(capturedBuiltIn!!)
        val draftWithBuiltInOption = viewModel.composerState.value.text
        assertEquals(
            "Kak, HP sudah dicek dengan hasil: LCD retak. Estimasi biaya dan waktu: 250rb 1 hari. Risiko: Aman.",
            draftWithBuiltInOption
        )
        assertFalse(draftWithBuiltInOption.contains("Tidak perlu konfirmasi"))
    }

    @Test
    fun templateRendererAppendsUncoveredFreeTextWithoutDuplicatingPlaceholderOrMatchedCondition() {
        val questions = listOf(
            com.example.model.ProfileQuestion(1, "Status?", listOf("Belum dicek", "Sudah dicek")),
            com.example.model.ProfileQuestion(2, "Hasil?", listOf("LCD retak", "Baterai soak")),
            com.example.model.ProfileQuestion(3, "Konfirmasi?", listOf("Minta konfirmasi dulu", "Langsung kerjakan"))
        )
        val lines = listOf(
            "Hasil cek: {2}.",
            "?3=Minta konfirmasi dulu: Mohon konfirmasi ya {sapaan}."
        )

        // Isian bebas di {2} sudah tampil via {2} (tidak boleh ganda), sedangkan isian bebas di Q3 belum tampil di mana pun
        val renderedFreeQ2AndQ3 = TemplateDraftRenderer.render(
            templateLines = lines,
            answers = mapOf(
                1 to "Sudah dicek",
                2 to "fleksibel LCD putus",
                3 to "Kabari kami sebelum jam 5 ya"
            ),
            questions = questions
        )
        assertEquals(
            "Hasil cek: fleksibel LCD putus. Kabari kami sebelum jam 5 ya.",
            renderedFreeQ2AndQ3
        )

        // Jika ?3= cocok, tidak boleh ditambahkan ulang di akhir
        val renderedMatched = TemplateDraftRenderer.render(
            templateLines = lines,
            answers = mapOf(
                1 to "Sudah dicek",
                2 to "LCD retak",
                3 to "Minta konfirmasi dulu"
            ),
            questions = questions
        )
        assertEquals(
            "Hasil cek: LCD retak. Mohon konfirmasi ya Kak.",
            renderedMatched
        )
    }
}
