package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChatMessageEntity
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileParser
import com.example.data.ReplyProfileRepository
import com.example.model.AiWritingAction
import com.example.model.DeliveryStatus
import com.example.model.ProfileWizardSubmission
import com.example.model.ReplyProfile
import com.example.model.ReplyProfileParseResult
import com.example.service.AiAssistantService
import com.example.service.TemplateDraftRenderer
import com.example.ui.components.GreetingPickerModalSheet
import com.example.ui.theme.AsistenChatTheme
import com.example.viewmodel.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
class GreetingFeatureTest {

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

    @Test
    fun suggestGreetingForContactName_detectsPrefixAndIgnoresNonPrefixWords() {
        assertEquals("Pak", ReplyProfileRepository.suggestGreetingForContactName("Pak Budi"))
        assertEquals("Pak", ReplyProfileRepository.suggestGreetingForContactName("pak. ahmad"))
        assertEquals("Bu", ReplyProfileRepository.suggestGreetingForContactName("Bu Sari"))
        assertEquals("Mas", ReplyProfileRepository.suggestGreetingForContactName("mas agus"))
        assertEquals("Mbak", ReplyProfileRepository.suggestGreetingForContactName("Mbak Rina"))
        assertEquals("Mbak", ReplyProfileRepository.suggestGreetingForContactName("MBAK. Dewi"))

        assertNull(ReplyProfileRepository.suggestGreetingForContactName("Masri"))
        assertNull(ReplyProfileRepository.suggestGreetingForContactName("Budi Santoso"))
        assertNull(ReplyProfileRepository.suggestGreetingForContactName("Pakar IT"))
        assertNull(ReplyProfileRepository.suggestGreetingForContactName("Kak Nia"))
        assertNull(ReplyProfileRepository.suggestGreetingForContactName(""))
    }

    @Test
    fun perContactGreeting_defaultsToKak_andPersistsPresetsAndCustomPerContact() {
        val repo1 = ReplyProfileRepository(app)
        assertEquals("Kak", repo1.getContactGreeting("wa:budi"))
        assertFalse(repo1.hasExplicitContactGreeting("wa:budi"))

        repo1.setContactGreeting("wa:pak_ahmad", "pak")
        repo1.setContactGreeting("wa:andi", "  Bosku  ")
        repo1.setContactGreeting("wa:bu_rina", "Bu")

        val repo2 = ReplyProfileRepository(app)
        assertEquals("Pak", repo2.getContactGreeting("wa:pak_ahmad"))
        assertTrue(repo2.hasExplicitContactGreeting("wa:pak_ahmad"))
        assertEquals("Bosku", repo2.getContactGreeting("wa:andi"))
        assertEquals("Bu", repo2.getContactGreeting("wa:bu_rina"))
        assertEquals("Kak", repo2.getContactGreeting("wa:kontak_lain"))

        repo2.removeContactSelection("wa:andi")
        assertEquals("Kak", repo2.getContactGreeting("wa:andi"))
        assertFalse(repo2.hasExplicitContactGreeting("wa:andi"))
    }

    @Test
    fun templateRenderer_replacesSapaanAndAdjustsCapitalization() {
        val lines = listOf(
            "{sapaan}, HP sudah selesai kami cek dengan hasil {2}.",
            "Halo {sapaan}, estimasi biayanya {3}.",
            "Silakan konfirmasi ya {Sapaan}."
        )
        val answers = mapOf(
            2 to "LCD aman",
            3 to "Rp150.000"
        )

        val customLower = TemplateDraftRenderer.render(lines, answers, greeting = "bos")
        assertEquals(
            "Bos, HP sudah selesai kami cek dengan hasil LCD aman. Halo bos, estimasi biayanya Rp150.000. Silakan konfirmasi ya Bos.",
            customLower
        )

        val presetPak = TemplateDraftRenderer.render(lines, answers, greeting = "Pak")
        assertEquals(
            "Pak, HP sudah selesai kami cek dengan hasil LCD aman. Halo Pak, estimasi biayanya Rp150.000. Silakan konfirmasi ya Pak.",
            presetPak
        )
    }

    @Test
    fun aiPrompts_useChosenGreeting_andForbidGuessingAgeOrGender() {
        val sampleProfile = (ReplyProfileParser.parse(
            """
            ---
            name: Servis Sapaan
            pemicu: servis, hp
            ---
            # Gaya
            Ramah dan sopan.
            # Pertanyaan
            1. Status? | Selesai; Proses
            # Aturan
            - Jangan mengarang harga.
            """.trimIndent()
        ) as ReplyProfileParseResult.Success).profile.let { p ->
            ReplyProfile(
                id = "servis-sapaan",
                fileName = "servis-sapaan.md",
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
        actions.forEach { action ->
            val sys = AiAssistantService.buildSystemPrompt(
                action = action,
                activeProfile = sampleProfile,
                preferredGreeting = "Bu"
            )
            assertTrue("Expected Bu greeting in system prompt for $action", sys.contains("\"Bu\""))
            assertTrue(
                "Expected no age/gender guessing rule in system prompt for $action",
                sys.contains("JANGAN menebak umur atau jenis kelamin")
            )

            val user = AiAssistantService.buildUserPrompt(
                action = action,
                contactName = "Pelanggan X",
                contextMessages = listOf(
                    ChatMessageEntity(
                        id = 1L,
                        contactKey = "wa:pelanggan_x",
                        packageName = "com.whatsapp",
                        senderName = "Pelanggan X",
                        text = "Sudah selesai?",
                        isOutgoing = false,
                        timestamp = 1_000L,
                        dedupeKey = "gx1"
                    )
                ),
                composerText = "HP sudah selesai.",
                activeProfile = sampleProfile,
                preferredGreeting = "Bu"
            )
            assertTrue("Expected Bu greeting in user prompt for $action", user.contains("Bu"))
            assertTrue(
                "Expected no age/gender guessing reminder in user prompt for $action",
                user.contains("jangan menebak umur atau jenis kelamin")
            )
        }
    }

    @Test
    fun mainViewModel_appliesContactGreetingIntoTemplateDraft() {
        val md = """
            ---
            name: Servis Sapaan Templat
            pemicu: servis, hp
            ---
            # Gaya
            Ramah ala CS konter.
            # Pertanyaan
            1. Status? | Sudah dicek
            # Jalur: Sudah dicek
            1. Hasil pengecekan? | Layar aman
            # Templat: Sudah dicek
            {sapaan}, unit sudah kami cek dengan hasil {2}. Terima kasih {sapaan}!
            # Aturan
            - Jangan mengarang fakta.
        """.trimIndent()

        val viewModel = MainViewModel(app)
        val profile = viewModel.importProfileMarkdown(md, "servis-sapaan.md").getOrThrow()

        viewModel.openChat("wa:mbak_tina")
        assertNull(viewModel.contactGreetings.value["wa:mbak_tina"])

        viewModel.setActiveContactGreeting("Mbak")
        assertEquals("Mbak", viewModel.contactGreetings.value["wa:mbak_tina"])

        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        viewModel.openProfileWizard(profile, AiWritingAction.GenerateReply, analysis)
        var capturedSubmission: com.example.model.ProfileWizardSubmission? = null
        viewModel.wizardSelectOption("Sudah dicek") { capturedSubmission = it }
        viewModel.wizardSelectOption("Layar aman") { capturedSubmission = it }
        viewModel.applyTemplateDraft(capturedSubmission!!)

        assertEquals(
            "Mbak, unit sudah kami cek dengan hasil Layar aman. Terima kasih Mbak!",
            viewModel.composerState.value.text
        )

        // Kontak lain tetap memakai default Kak kecuali diubah sendiri
        viewModel.openChat("wa:pelanggan_baru")
        assertNull(viewModel.contactGreetings.value["wa:pelanggan_baru"])

        val analysis2 = ReplyProfileMatcher.analyzeQuestions(profile, emptyList())
        viewModel.openProfileWizard(profile, AiWritingAction.GenerateReply, analysis2)
        var submission2: com.example.model.ProfileWizardSubmission? = null
        viewModel.wizardSelectOption("Sudah dicek") { submission2 = it }
        viewModel.wizardSelectOption("Layar aman") { submission2 = it }
        viewModel.applyTemplateDraft(submission2!!)

        assertEquals(
            "Kak, unit sudah kami cek dengan hasil Layar aman. Terima kasih Kak!",
            viewModel.composerState.value.text
        )
    }

    @Test
    fun greetingPickerSheet_showsPresetsSuggestionAndCustomInput() {
        var chosen: String? = null
        composeRule.setContent {
            AsistenChatTheme {
                GreetingPickerModalSheet(
                    currentGreeting = "Kak",
                    suggestedGreeting = "Pak",
                    onSelectGreeting = { chosen = it },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("Kak (Bawaan)").assertIsDisplayed()
        composeRule.onNodeWithText("Pak · Saran").assertIsDisplayed()
        composeRule.onNodeWithTag("greeting_option_bu").assertIsDisplayed()
        composeRule.onNodeWithTag("greeting_option_mas").assertIsDisplayed()
        composeRule.onNodeWithTag("greeting_option_mbak").assertIsDisplayed()

        composeRule.onNodeWithTag("greeting_custom_input").performTextInput("Abang")
        composeRule.onNodeWithTag("greeting_custom_save_button").performClick()
        assertEquals("Abang", chosen)
    }
}
