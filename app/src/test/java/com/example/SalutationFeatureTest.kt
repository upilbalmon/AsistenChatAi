package com.example

import android.app.Application
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChatMessageEntity
import com.example.data.ChatThread
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileParser
import com.example.data.ReplyProfileRepository
import com.example.model.AiWritingAction
import com.example.model.DeliveryStatus
import com.example.model.ProfileMatchResult
import com.example.model.ProfileWizardState
import com.example.model.ProfileWizardSubmission
import com.example.model.ReplyProfile
import com.example.model.ReplyProfileParseResult
import com.example.service.AiAssistantService
import com.example.service.ChatNotificationFilter
import com.example.service.TemplateDraftRenderer
import com.example.ui.screens.ChatRoomScreen
import com.example.ui.theme.AsistenChatTheme
import com.example.viewmodel.ComplexAnalysisUiState
import com.example.viewmodel.ComposerState
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SalutationFeatureTest {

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
        runBlocking {
            (app as AsistenChatApplication).container.chatRepository.deleteAll()
        }
    }

    private fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(app.mainLooper).idle()
            if (predicate()) return
            Thread.sleep(25)
        }
        Shadows.shadowOf(app.mainLooper).idle()
    }

    @Test
    fun incomingSalamDetection_recognizesSalamVariantsAndAvoidsFalsePositives() {
        assertTrue(ReplyProfileRepository.containsIncomingSalam("Assalamualaikum mas, hp saya gmn?"))
        assertTrue(ReplyProfileRepository.containsIncomingSalam("asalamualaikum kak"))
        assertTrue(ReplyProfileRepository.containsIncomingSalam("Assalamu'alaikum wr wb"))
        assertTrue(ReplyProfileRepository.containsIncomingSalam("ass wr wb, mau tanya servis"))
        assertTrue(ReplyProfileRepository.containsIncomingSalam("Ass. Wr. Wb. pak"))

        assertFalse(ReplyProfileRepository.containsIncomingSalam("Halo kak, apakah sudah selesai?"))
        assertFalse(ReplyProfileRepository.containsIncomingSalam("pun dadi dereng mas?"))
        assertFalse(ReplyProfileRepository.containsIncomingSalam("Please check it as soon as possible"))
        assertFalse(ReplyProfileRepository.containsIncomingSalam("assess unit damage"))
        assertFalse(ReplyProfileRepository.containsIncomingSalam(null))
        assertFalse(ReplyProfileRepository.containsIncomingSalam("   "))

        assertEquals(
            "Halo",
            ReplyProfileRepository.resolveEffectiveSalutation(null, "Halo min")
        )
        assertEquals(
            "Waalaikumsalam",
            ReplyProfileRepository.resolveEffectiveSalutation(null, "Assalamualaikum min")
        )
        assertEquals(
            "Assalamualaikum",
            ReplyProfileRepository.resolveEffectiveSalutation("Assalamualaikum", "Assalamualaikum min")
        )
        assertEquals(
            "Halo",
            ReplyProfileRepository.resolveEffectiveSalutation("Halo", "ass wr wb min")
        )
    }

    @Test
    fun perContactSalutation_persistsAcrossInstancesAndSupportsMergeAndDelete() {
        val repo1 = ReplyProfileRepository(app)
        assertEquals("Halo", repo1.getContactSalutation("wa:budi", "Halo"))
        assertEquals("Waalaikumsalam", repo1.getContactSalutation("wa:siti", "ass wr wb"))

        repo1.setContactSalutation("wa:siti", "Assalamualaikum")
        repo1.setContactSalutation("wa:old_no_id", "Assalamualaikum")

        val repo2 = ReplyProfileRepository(app)
        assertEquals("Assalamualaikum", repo2.getContactSalutation("wa:siti", "ass wr wb"))
        assertEquals("Halo", repo2.getContactSalutation("wa:budi", "Selamat pagi"))

        repo2.mergeContactMetadata("wa:old_no_id", "wa:id:new_siti")
        assertEquals("Assalamualaikum", repo2.getExplicitContactSalutation("wa:id:new_siti"))
        assertNull(repo2.getExplicitContactSalutation("wa:old_no_id"))

        repo2.removeContactSelection("wa:siti")
        assertNull(repo2.getExplicitContactSalutation("wa:siti"))
    }

    @Test
    fun templateDraftRenderer_replacesSalamWithoutLeavingPlaceholder() {
        val lines = listOf(
            "{salam} {sapaan}, hasil pengecekan unit: {2}.",
            "Mohon konfirmasinya ya {sapaan}."
        )
        val answers = mapOf(2 to "LCD aman")

        val halo = TemplateDraftRenderer.render(lines, answers, greeting = "Kak", salutation = "Halo")
        assertEquals("Halo Kak, hasil pengecekan unit: LCD aman. Mohon konfirmasinya ya Kak.", halo)
        assertFalse(halo.contains("{salam}", ignoreCase = true))

        val assalam = TemplateDraftRenderer.render(lines, answers, greeting = "Pak", salutation = "Assalamualaikum")
        assertEquals("Assalamualaikum Pak, hasil pengecekan unit: LCD aman. Mohon konfirmasinya ya Pak.", assalam)
        assertFalse(assalam.contains("{salam}", ignoreCase = true))

        val waalaik = TemplateDraftRenderer.render(lines, answers, greeting = "Bu", salutation = "Waalaikumsalam")
        assertEquals("Waalaikumsalam Bu, hasil pengecekan unit: LCD aman. Mohon konfirmasinya ya Bu.", waalaik)
        assertFalse(waalaik.contains("{salam}", ignoreCase = true))
    }

    @Test
    fun aiPromptsAndResidualSanitizer_useChosenSalutationAndNeverLeakPlaceholder() {
        val profile = (ReplyProfileParser.parse(
            """
            ---
            name: Servis Salam
            pemicu: servis, hp
            ---
            # Gaya
            Ramah ala CS konter.
            # Pertanyaan
            1. Status? | Sudah dicek
            # Aturan
            - Jangan menambah fakta.
            """.trimIndent()
        ) as ReplyProfileParseResult.Success).profile.let { p ->
            ReplyProfile(
                id = "servis-salam",
                fileName = "servis-salam.md",
                name = p.name,
                triggers = p.triggers,
                styleText = p.styleText,
                questions = p.questions,
                rulesText = p.rulesText,
                rawMarkdown = p.rawMarkdown
            )
        }

        val actions = listOf(
            AiWritingAction.GenerateReply,
            AiWritingAction.GenerateFromPoints,
            AiWritingAction.PolishTemplateDraft
        )
        val contextMessages = listOf(
            ChatMessageEntity(
                id = 1L,
                contactKey = "wa:ibu_ana",
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Bu Ana",
                text = "Assalamualaikum, HP saya gimana?",
                isOutgoing = false,
                timestamp = 1_000L,
                dedupeKey = "s1"
            )
        )

        actions.forEach { action ->
            val sys = AiAssistantService.buildSystemPrompt(
                action = action,
                activeProfile = profile,
                preferredGreeting = "Bu",
                preferredSalutation = "Waalaikumsalam"
            )
            assertTrue("System prompt for $action should mention Waalaikumsalam", sys.contains("Waalaikumsalam"))

            val user = AiAssistantService.buildUserPrompt(
                action = action,
                contactName = "Bu Ana",
                contextMessages = contextMessages,
                composerText = "Sudah dicek, siap diambil.",
                activeProfile = profile,
                preferredGreeting = "Bu",
                preferredSalutation = "Waalaikumsalam"
            )
            assertTrue("User prompt for $action should mention Waalaikumsalam", user.contains("Waalaikumsalam"))
        }

        val cleaned = AiAssistantService.replaceResidualPlaceholders(
            text = "{salam} {sapaan}, unitnya sudah beres ya.",
            greeting = "Bu",
            salutation = "Waalaikumsalam"
        )
        assertEquals("Waalaikumsalam Bu, unitnya sudah beres ya.", cleaned)
        assertFalse(cleaned.contains("{salam}", ignoreCase = true))
    }

    @Test
    fun mainViewModel_autoDetectsSalam_rebuildsWithoutAi_andGuardsManualEdit() {
        val md = """
            ---
            name: Servis Salam Templat
            pemicu: servis, hp
            ---
            # Gaya
            Ramah ala CS konter.
            # Pertanyaan
            1. Status? | Sudah dicek
            # Jalur: Sudah dicek
            1. Hasil? | LCD aman
            # Templat: Sudah dicek
            {salam} {sapaan}, hasil pengecekan unit: {2}.
            # Aturan
            - Jangan mengarang fakta.
        """.trimIndent()

        val container = (app as AsistenChatApplication).container
        val recorded = runBlocking {
            container.chatRepository.recordIncomingMessageWithResult(
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Pak Hendra",
                text = "Asalamualaikum mas, hp saya gmn?"
            )
        }

        val viewModel = MainViewModel(app)
        val profile = viewModel.importProfileMarkdown(md, "servis-salam.md").getOrThrow()

        val contactKey = recorded.contactKey
        viewModel.openChat(contactKey)

        awaitCondition {
            viewModel.activeMessages.value.isNotEmpty() &&
                viewModel.activeHasIncomingSalam.value &&
                viewModel.activeContactSalutation.value == "Waalaikumsalam"
        }
        assertTrue(viewModel.activeHasIncomingSalam.value)
        assertEquals("Waalaikumsalam", viewModel.activeContactSalutation.value)

        // Tanpa API key / tanpa AI, wizard menghasilkan draf dengan Waalaikumsalam
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, viewModel.activeMessages.value)
        viewModel.openProfileWizard(profile, AiWritingAction.GenerateReply, analysis)
        var submission: ProfileWizardSubmission? = null
        viewModel.wizardSelectOption("Sudah dicek") { submission = it }
        viewModel.wizardSelectOption("LCD aman") { submission = it }
        viewModel.applyTemplateDraft(submission!!)

        assertEquals("Waalaikumsalam Kak, hasil pengecekan unit: LCD aman.", viewModel.composerState.value.text)
        assertFalse(viewModel.composerState.value.text.contains("{salam}", ignoreCase = true))

        // Ketuk Assalamualaikum langsung menyusun ulang draf tanpa AI dan diingat per kontak
        viewModel.selectActiveContactSalutation("Assalamualaikum")
        assertNull(viewModel.pendingSalutationConfirm.value)
        assertEquals("Assalamualaikum Kak, hasil pengecekan unit: LCD aman.", viewModel.composerState.value.text)
        assertEquals("Assalamualaikum", viewModel.activeContactSalutation.value)

        // Diingat di instance ViewModel berikutnya untuk kontak ini
        val viewModel2 = MainViewModel(app)
        viewModel2.openChat(contactKey)
        awaitCondition { viewModel2.activeContactSalutation.value == "Assalamualaikum" }
        assertEquals("Assalamualaikum", viewModel2.activeContactSalutation.value)

        // Edit manual -> mengetuk Halo memunculkan konfirmasi dan tidak menimpa teks sebelum konfirmasi
        viewModel.updateComposerText("Assalamualaikum Kak, unit aman dan bisa diambil besok jam 10.")
        viewModel.selectActiveContactSalutation("Halo")
        assertEquals("Halo", viewModel.pendingSalutationConfirm.value)
        assertEquals(
            "Assalamualaikum Kak, unit aman dan bisa diambil besok jam 10.",
            viewModel.composerState.value.text
        )

        // Batal -> teks edit manual tetap terjaga
        viewModel.dismissSalutationConfirm()
        assertNull(viewModel.pendingSalutationConfirm.value)
        assertEquals(
            "Assalamualaikum Kak, unit aman dan bisa diambil besok jam 10.",
            viewModel.composerState.value.text
        )

        // Konfirmasi -> menyusun ulang draf dengan Halo
        viewModel.selectActiveContactSalutation("Halo")
        assertEquals("Halo", viewModel.pendingSalutationConfirm.value)
        viewModel.confirmSalutationRebuild()
        assertNull(viewModel.pendingSalutationConfirm.value)
        assertEquals("Halo Kak, hasil pengecekan unit: LCD aman.", viewModel.composerState.value.text)
    }

    @Test
    fun chatRoomScreen_rendersSalutationButtonsAboveDraftBesideSapaan_andHandlesConfirmDialog() {
        val thread = ChatThread(
            contactKey = "wa:pak_budi",
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            appShortLabel = "WA",
            isBusinessApp = false,
            lastMessageText = "Assalamualaikum",
            lastMessageIsOutgoing = false,
            lastMessageStatus = DeliveryStatus.RECEIVED,
            lastTimestamp = 1_000L,
            unreadCount = 0,
            messageCount = 1
        )
        var pickedSalutation: String? = null
        var confirmed = false
        var dismissed = false
        val pendingConfirm = mutableStateOf<String?>(null)

        composeRule.setContent {
            AsistenChatTheme {
                ChatRoomScreen(
                    thread = thread,
                    messages = listOf(
                        ChatMessageEntity(
                            id = 1L,
                            contactKey = thread.contactKey,
                            packageName = thread.packageName,
                            senderName = thread.senderName,
                            text = "Assalamualaikum",
                            isOutgoing = false,
                            timestamp = 1_000L,
                            dedupeKey = "ui1"
                        )
                    ),
                    composerState = ComposerState(text = "Waalaikumsalam Kak, siap."),
                    hasAnyApiConfigured = false,
                    replyProfiles = emptyList(),
                    selectedProfileValue = ReplyProfileRepository.PROFILE_AUTO,
                    autoProfileMatch = ProfileMatchResult.NoMatch,
                    selectedGreeting = "Kak",
                    hasExplicitGreeting = false,
                    selectedSalutation = "Waalaikumsalam",
                    hasIncomingSalam = true,
                    pendingSalutationConfirm = pendingConfirm.value,
                    complexAnalysisState = ComplexAnalysisUiState(),
                    wizardState = ProfileWizardState(),
                    onSelectContactProfile = {},
                    onSelectContactGreeting = {},
                    onSelectContactSalutation = { pickedSalutation = it },
                    onConfirmSalutationRebuild = { confirmed = true },
                    onDismissSalutationConfirm = { dismissed = true },
                    onOpenProfileWizard = { _, _, _, _ -> },
                    onWizardSelectOption = { _, _ -> },
                    onWizardDraftInputChange = {},
                    onWizardNext = {},
                    onWizardBack = {},
                    onWizardSkip = {},
                    onWizardGenerateNow = { _, _ -> },
                    onWizardCancel = {},
                    onWizardToggleDualDraft = {},
                    onWizardToggleComplexSection = {},
                    onWizardRequestAnswerChange = { _, _ -> },
                    onAnalyzeComplexity = {},
                    onCheckAnswerConflicts = { _, _, _, _ -> },
                    onClearComplexAnalysis = {},
                    onSelectDualDraftVariant = {},
                    onApplyTemplateDraft = {},
                    onPolishTemplateDraft = {},
                    onBack = {},
                    onComposerTextChange = {},
                    onClearComposer = {},
                    onRunAiAction = { _, _, _, _, _, _, _, _ -> },
                    onRegenerateAi = {},
                    onRestoreOriginalText = {},
                    onSendMessage = {},
                    onCopyAndOpenWhatsApp = {},
                    onDeleteChat = {},
                    onOpenSettings = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("room_salutation_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("room_greeting_selector_button").assertIsDisplayed()
        composeRule.onNodeWithTag("room_salutation_halo").assertIsDisplayed()
        composeRule.onNodeWithTag("room_salutation_assalamualaikum").assertIsDisplayed()
        composeRule.onNodeWithTag("room_salutation_waalaikumsalam").assertIsDisplayed()
        composeRule.onNodeWithTag("room_composer_input").assertIsDisplayed()

        val salutationBarBounds = composeRule.onNodeWithTag("room_salutation_bar").fetchSemanticsNode().boundsInRoot
        val composerBounds = composeRule.onNodeWithTag("room_composer_input").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Bar salam dan sapaan harus berada di atas kolom draf",
            salutationBarBounds.bottom <= composerBounds.top + 2f
        )

        composeRule.onNodeWithTag("room_salutation_assalamualaikum").performClick()
        assertEquals("Assalamualaikum", pickedSalutation)

        pendingConfirm.value = "Assalamualaikum"
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("salutation_confirm_rebuild_button").assertIsDisplayed()
        composeRule.onNodeWithTag("salutation_confirm_cancel_button").assertIsDisplayed()
        composeRule.onNodeWithTag("salutation_confirm_rebuild_button").performClick()
        assertTrue(confirmed)
        composeRule.onNodeWithTag("salutation_confirm_cancel_button").performClick()
        assertTrue(dismissed)
    }
}
