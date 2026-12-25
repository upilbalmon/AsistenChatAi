package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChatMessageEntity
import com.example.data.ReplyProfileMatcher
import com.example.data.ReplyProfileParser
import com.example.data.ReplyProfileRepository
import com.example.model.AiWritingAction
import com.example.model.ProfileMatchResult
import com.example.model.ReplyProfileParseResult
import com.example.service.AiAssistantService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReplyProfileTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Reset repository files & preferences so each test starts clean
        File(context.filesDir, "profil").deleteRecursively()
        context.getSharedPreferences("asistenchat_reply_profiles", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun validMarkdown(
        name: String = "Klien Proyek",
        triggers: String = "invoice, revisi, deadline",
        extraFrontMatter: String = "",
        questions: String = "1. Kapan estimasi selesai? | Hari ini; Besok\n2. Perlu kirim lampiran?"
    ): String = """
        ---
        name: $name
        pemicu: [$triggers]
        $extraFrontMatter
        ---

        # Gaya
        Profesional, ringkas, dan jelas.

        # Pertanyaan
        $questions

        # Aturan
        - Jangan menjanjikan diskon tanpa persetujuan.
    """.trimIndent()

    private fun msg(
        id: Long,
        text: String,
        isOutgoing: Boolean,
        timestamp: Long = id * 1000L
    ) = ChatMessageEntity(
        id = id,
        contactKey = "wa|contact_1",
        packageName = "com.whatsapp",
        senderName = "Budi",
        text = text,
        timestamp = timestamp,
        isOutgoing = isOutgoing,
        deliveryStatus = "SENT",
        dedupeKey = "dedupe_$id"
    )

    @Test
    fun builtInAssetsSeedAndParseSuccessfully() {
        val repo = ReplyProfileRepository(context)
        val profiles = repo.profiles.value
        assertTrue("Built-in profiles should be seeded", profiles.size >= 2)
        assertTrue(profiles.any { it.fileName == "kerja.md" && it.isBuiltIn && it.isEnabled })
        assertTrue(profiles.any { it.fileName == "obrolan-santai.md" && it.isBuiltIn && it.isEnabled })
        profiles.forEach { profile ->
            assertTrue(profile.name.isNotBlank())
            assertTrue(profile.triggers.isNotEmpty())
            assertTrue(profile.styleText.isNotBlank())
            assertTrue(profile.rulesText.isNotBlank())
        }
    }

    @Test
    fun parserRejectsMalformedAndForbiddenFrontMatter() {
        // Missing front matter
        val noFm = ReplyProfileParser.parse("# Gaya\nHalo\n# Pertanyaan\n# Aturan\nAman")
        assertTrue(noFm is ReplyProfileParseResult.Error)
        assertTrue((noFm as ReplyProfileParseResult.Error).message.contains("Front matter"))

        // Missing closing ---
        val unclosedFm = ReplyProfileParser.parse("---\nname: Tes\npemicu: halo\n# Gaya\nOk")
        assertTrue(unclosedFm is ReplyProfileParseResult.Error)

        // Missing name
        val noName = ReplyProfileParser.parse("---\npemicu: [halo]\n---\n# Gaya\nOk\n# Pertanyaan\n# Aturan\nOk")
        assertTrue(noName is ReplyProfileParseResult.Error)
        assertTrue((noName as ReplyProfileParseResult.Error).message.contains("name"))

        // Missing pemicu
        val noTrigger = ReplyProfileParser.parse("---\nname: Tes\n---\n# Gaya\nOk\n# Pertanyaan\n# Aturan\nOk")
        assertTrue(noTrigger is ReplyProfileParseResult.Error)
        assertTrue((noTrigger as ReplyProfileParseResult.Error).message.contains("pemicu"))

        // Missing required sections
        val noStyle = ReplyProfileParser.parse("---\nname: Tes\npemicu: halo\n---\n# Pertanyaan\n# Aturan\nOk")
        assertTrue(noStyle is ReplyProfileParseResult.Error)
        assertTrue((noStyle as ReplyProfileParseResult.Error).message.contains("# Gaya"))

        val noQuestions = ReplyProfileParser.parse("---\nname: Tes\npemicu: halo\n---\n# Gaya\nOk\n# Aturan\nOk")
        assertTrue(noQuestions is ReplyProfileParseResult.Error)
        assertTrue((noQuestions as ReplyProfileParseResult.Error).message.contains("# Pertanyaan"))

        val noRules = ReplyProfileParser.parse("---\nname: Tes\npemicu: halo\n---\n# Gaya\nOk\n# Pertanyaan\n")
        assertTrue(noRules is ReplyProfileParseResult.Error)
        assertTrue((noRules as ReplyProfileParseResult.Error).message.contains("# Aturan"))

        // Invalid question line format
        val badQuestion = ReplyProfileParser.parse(validMarkdown(questions = "Bukan nomor. Halo"))
        assertTrue(badQuestion is ReplyProfileParseResult.Error)
        assertTrue((badQuestion as ReplyProfileParseResult.Error).message.contains("Format pertanyaan"))

        // Forbidden keys (API key / auto-send)
        listOf("api_key: secret", "auto_send: true", "kirim_otomatis: ya").forEach { forbidden ->
            val res = ReplyProfileParser.parse(validMarkdown(extraFrontMatter = forbidden))
            assertTrue("Should reject '$forbidden'", res is ReplyProfileParseResult.Error)
            assertTrue((res as ReplyProfileParseResult.Error).message.contains("dilarang"))
        }
    }

    @Test
    fun repositoryImportEditToggleDeleteAndContactSelectionPersist() {
        val repo = ReplyProfileRepository(context)
        val imported = repo.importProfile(validMarkdown(name = "Vendor Print"), "vendor-print.md")
        assertTrue(imported.isSuccess)
        val profile = imported.getOrThrow()
        assertFalse(profile.isBuiltIn)
        assertTrue(profile.isEnabled)
        assertEquals(2, profile.questions.size)
        assertEquals(listOf("Hari ini", "Besok"), profile.questions[0].options)

        // Immediately persisted and selectable per contact
        repo.setContactProfileSelection("wa|vendor", profile.id)

        // Update profile markdown
        val updated = repo.updateProfile(
            profile.id,
            validMarkdown(name = "Vendor Cetak", triggers = "brosur, cetak")
        )
        assertTrue(updated.isSuccess)
        assertEquals("Vendor Cetak", updated.getOrThrow().name)

        // Reload repository from disk and verify persistence
        val reloaded = ReplyProfileRepository(context)
        val loadedProfile = reloaded.profiles.value.firstOrNull { it.id == profile.id }
        assertEquals("Vendor Cetak", loadedProfile?.name)
        assertEquals(profile.id, reloaded.getContactProfileSelection("wa|vendor"))

        // Disable profile
        reloaded.setProfileEnabled(profile.id, false)
        assertFalse(reloaded.profiles.value.first { it.id == profile.id }.isEnabled)

        // Delete profile resets contact selection to PROFILE_AUTO
        assertTrue(reloaded.deleteProfile(profile.id))
        assertEquals(
            ReplyProfileRepository.PROFILE_AUTO,
            reloaded.getContactProfileSelection("wa|vendor")
        )
    }

    @Test
    fun matcherHandlesSingleAmbiguousNoMatchAndSkipsDisabled() {
        val p1 = ReplyProfileParser.parse(validMarkdown(name = "Kerja", triggers = "meeting, invoice"))
            .let { (it as ReplyProfileParseResult.Success).profile }
            .let {
                com.example.model.ReplyProfile(
                    id = "kerja", fileName = "kerja.md", name = it.name, triggers = it.triggers,
                    styleText = it.styleText, questions = it.questions, rulesText = it.rulesText,
                    rawMarkdown = it.rawMarkdown, isEnabled = true
                )
            }
        val p2 = ReplyProfileParser.parse(validMarkdown(name = "Tim", triggers = "meeting, nongkrong"))
            .let { (it as ReplyProfileParseResult.Success).profile }
            .let {
                com.example.model.ReplyProfile(
                    id = "tim", fileName = "tim.md", name = it.name, triggers = it.triggers,
                    styleText = it.styleText, questions = it.questions, rulesText = it.rulesText,
                    rawMarkdown = it.rawMarkdown, isEnabled = true
                )
            }

        val single = ReplyProfileMatcher.matchAutomatically(
            enabledProfiles = listOf(p1, p2),
            recentMessages = listOf(msg(1, "Tolong cek invoice bulan ini ya", isOutgoing = false))
        )
        assertTrue(single is ProfileMatchResult.SingleMatch)
        assertEquals("kerja", (single as ProfileMatchResult.SingleMatch).profile.id)

        val ambiguous = ReplyProfileMatcher.matchAutomatically(
            enabledProfiles = listOf(p1, p2),
            recentMessages = listOf(msg(1, "Jadwal meeting sore ini jadi?", isOutgoing = false))
        )
        assertTrue(ambiguous is ProfileMatchResult.Ambiguous)
        assertEquals(2, (ambiguous as ProfileMatchResult.Ambiguous).candidates.size)

        val none = ReplyProfileMatcher.matchAutomatically(
            enabledProfiles = listOf(p1, p2),
            recentMessages = listOf(msg(1, "Selamat pagi!", isOutgoing = false))
        )
        assertTrue(none is ProfileMatchResult.NoMatch)

        val disabledIgnored = ReplyProfileMatcher.matchAutomatically(
            enabledProfiles = listOf(p1.copy(isEnabled = false), p2),
            recentMessages = listOf(msg(1, "Cek invoice ya", isOutgoing = false))
        )
        assertTrue(disabledIgnored is ProfileMatchResult.NoMatch)
    }

    @Test
    fun analyzeQuestionsSkipsAlreadyAnsweredInOutgoingMessages() {
        val parsed = (ReplyProfileParser.parse(
            validMarkdown(
                questions = "1. Kapan estimasi selesai? | Hari ini; Besok\n" +
                    "2. Perlu kirim lampiran?"
            )
        ) as ReplyProfileParseResult.Success).profile

        val profile = com.example.model.ReplyProfile(
            id = "klien", fileName = "klien.md", name = parsed.name, triggers = parsed.triggers,
            styleText = parsed.styleText, questions = parsed.questions, rulesText = parsed.rulesText,
            rawMarkdown = parsed.rawMarkdown
        )

        val messages = listOf(
            msg(1, "Kapan proyeknya beres?", isOutgoing = false),
            msg(2, "Besok siang sudah siap ya.", isOutgoing = true)
        )
        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, messages)
        assertEquals(1, analysis.skippedAlreadyAnswered.size)
        assertEquals(1, analysis.skippedAlreadyAnswered[0].number)
        assertEquals(1, analysis.unanswered.size)
        assertEquals(2, analysis.unanswered[0].number)
    }

    @Test
    fun aiPromptsInjectProfileStyleRulesAndAnswersWithoutDroppingSafetyRules() {
        val parsed = (ReplyProfileParser.parse(validMarkdown(name = "Klien Prioritas")) as ReplyProfileParseResult.Success).profile
        val profile = com.example.model.ReplyProfile(
            id = "klien-prioritas", fileName = "klien.md", name = parsed.name, triggers = parsed.triggers,
            styleText = parsed.styleText, questions = parsed.questions, rulesText = parsed.rulesText,
            rawMarkdown = parsed.rawMarkdown
        )

        val systemPrompt = AiAssistantService.buildSystemPrompt(
            action = AiWritingAction.GenerateReply,
            activeProfile = profile
        )
        assertTrue(systemPrompt.contains("PROFIL BALASAN AKTIF: Klien Prioritas"))
        assertTrue(systemPrompt.contains("Profesional, ringkas, dan jelas."))
        assertTrue(systemPrompt.contains("Jangan menjanjikan diskon tanpa persetujuan."))
        assertTrue(systemPrompt.contains("JANGAN menambah fakta"))

        val userPrompt = AiAssistantService.buildUserPrompt(
            action = AiWritingAction.GenerateReply,
            contactName = "Budi",
            contextMessages = listOf(msg(1, "Bisa dikirim kapan?", isOutgoing = false)),
            composerText = "",
            activeProfile = profile,
            profileAnswers = mapOf(1 to "Besok")
        )
        assertTrue(userPrompt.contains("Kapan estimasi selesai?: Besok"))
    }
}
