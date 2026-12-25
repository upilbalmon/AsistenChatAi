package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChatMessageEntity
import com.example.data.GitHubProfileSyncClient
import com.example.data.ReplyProfileParser
import com.example.data.ReplyProfileRepository
import com.example.data.SecureKeyStore
import com.example.model.AiWritingAction
import com.example.model.ExtractedRequestItem
import com.example.model.FetchedProfileFile
import com.example.model.ReplyProfileParseResult
import com.example.service.AiAssistantService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReplyProfileExtendedTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "profil").deleteRecursively()
        context.getSharedPreferences("asistenchat_reply_profiles", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.getSharedPreferences(SecureKeyStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun md(name: String, triggers: String = "tes", extraFm: String = "") = """
        ---
        name: $name
        pemicu: [$triggers]
        $extraFm
        ---

        # Gaya
        Sopan dan jelas.

        # Pertanyaan
        1. Kapan bisa dikonfirmasi? | Hari ini; Besok

        # Aturan
        - Jangan menjanjikan hal yang belum pasti.
    """.trimIndent()

    private fun msg(id: Long, text: String, isOutgoing: Boolean) = ChatMessageEntity(
        id = id,
        contactKey = "wa|c1",
        packageName = "com.whatsapp",
        senderName = "Andi",
        text = text,
        timestamp = id * 1000L,
        isOutgoing = isOutgoing,
        deliveryStatus = "SENT",
        dedupeKey = "k_$id"
    )

    @Test
    fun draftMaxTokensIsRaisedTo1500() {
        assertEquals(1500, AiAssistantService.DRAFT_MAX_TOKENS)
    }

    @Test
    fun parserSupportsDualDraftFlagAndRejectsInvalidBoolean() {
        val enabled = ReplyProfileParser.parse(md("Negosiasi", extraFm = "dua_draf: true"))
        assertTrue(enabled is ReplyProfileParseResult.Success)
        assertTrue((enabled as ReplyProfileParseResult.Success).profile.dualDraft)

        val sensitiveYes = ReplyProfileParser.parse(md("Komplain", extraFm = "sensitif: ya"))
        assertTrue(sensitiveYes is ReplyProfileParseResult.Success)
        assertTrue((sensitiveYes as ReplyProfileParseResult.Success).profile.dualDraft)

        val invalid = ReplyProfileParser.parse(md("Salah", extraFm = "dua_draf: mungkin"))
        assertTrue(invalid is ReplyProfileParseResult.Error)
        assertTrue((invalid as ReplyProfileParseResult.Error).message.contains("dua_draf"))
    }

    @Test
    fun dualDraftPromptAndParserWorkCorrectly() {
        val sys = AiAssistantService.buildSystemPrompt(
            action = AiWritingAction.GenerateReply,
            wantDualDraft = true
        )
        assertTrue(sys.contains(AiAssistantService.DUAL_DRAFT_SOFT_MARKER))
        assertTrue(sys.contains(AiAssistantService.DUAL_DRAFT_FIRM_MARKER))

        val parsed = AiAssistantService.parseDualDrafts(
            """
            [VERSI_LUNAK]
            Mohon maaf, saat ini saya belum bisa menyetujui perubahan tersebut.
            [VERSI_TEGAS]
            Sesuai kesepakatan awal, perubahan di luar ruang lingkup tidak dapat kami proses.
            """.trimIndent()
        )
        assertNotNull(parsed)
        assertTrue(parsed!!.soft.contains("Mohon maaf"))
        assertTrue(parsed.firm.contains("Sesuai kesepakatan awal"))

        assertNull(AiAssistantService.parseDualDrafts("Hanya satu draf biasa tanpa penanda."))
    }

    @Test
    fun complexMessageHeuristicJsonParsingAndPromptInjectionWork() {
        assertFalse(AiAssistantService.looksComplexMessage(listOf(msg(1, "Halo apa kabar?", false))))
        assertTrue(
            AiAssistantService.looksComplexMessage(
                listOf(
                    msg(
                        1,
                        "Halo, saya mau revisi desain halaman utama. Syaratnya harus selesai hari ini, " +
                            "anggaran maksimal 500 ribu. Apakah bisa? Dan berapa lama estimasi tambahannya?",
                        false
                    )
                )
            )
        )

        val analysisJson = """
            ```json
            {
              "is_complex": true,
              "summary": "Klien meminta revisi dengan batas waktu hari ini.",
              "requests": [
                {"text": "Revisi halaman utama", "answered": true, "answer": "Sudah diterima"},
                {"text": "Estimasi waktu tambahan", "answered": false, "answer": ""}
              ],
              "constraints": ["Harus selesai hari ini", "Anggaran maksimal 500 ribu"]
            }
            ```
        """.trimIndent()

        val analysis = AiAssistantService.parseComplexAnalysisJson(analysisJson)
        assertNotNull(analysis)
        assertTrue(analysis!!.isComplex)
        assertEquals(2, analysis.requests.size)
        assertTrue(analysis.requests[0].alreadyAnswered)
        assertEquals("Sudah diterima", analysis.requests[0].detectedAnswer)
        assertFalse(analysis.requests[1].alreadyAnswered)
        assertEquals(2, analysis.constraints.size)

        // Local fallback conflict detection
        val conflicts = AiAssistantService.detectLocalConflicts(
            requests = analysis.requests,
            constraints = analysis.constraints,
            answers = mapOf(2 to "Baru bisa dikerjakan besok siang")
        )
        assertEquals(1, conflicts.size)
        assertTrue(conflicts[0].constraintText.contains("hari ini"))

        // User prompt carries breakdown, answers, constraints, and solutions
        val prompt = AiAssistantService.buildUserPrompt(
            action = AiWritingAction.GenerateReply,
            contactName = "Andi",
            contextMessages = listOf(msg(1, "Cek revisi", false)),
            composerText = "",
            complexAnalysis = analysis,
            requestAnswers = mapOf(2 to "Besok siang"),
            conflictSolutions = mapOf(0 to "Kirim pratinjau sementara hari ini")
        )
        assertTrue(prompt.contains("Revisi halaman utama"))
        assertTrue(prompt.contains("Harus selesai hari ini"))
        assertTrue(prompt.contains("Kirim pratinjau sementara hari ini"))
    }

    @Test
    fun gitHubRepoSpecParserValidatesStrictly() {
        val okShort = GitHubProfileSyncClient.parseRepoSpec("budi/profil-wa", "main")
        assertTrue(okShort.isSuccess)
        assertEquals("budi/profil-wa", okShort.getOrThrow().slug)
        assertTrue(
            GitHubProfileSyncClient.buildContentsUrl(okShort.getOrThrow())
                .endsWith("/repos/budi/profil-wa/contents/profil?ref=main")
        )

        val okUrl = GitHubProfileSyncClient.parseRepoSpec("https://github.com/budi/profil-wa.git")
        assertTrue(okUrl.isSuccess)
        assertEquals("budi/profil-wa", okUrl.getOrThrow().slug)

        assertTrue(GitHubProfileSyncClient.parseRepoSpec("http://github.com/budi/profil").isFailure)
        assertTrue(GitHubProfileSyncClient.parseRepoSpec("https://evil.com/budi/profil").isFailure)
        assertTrue(GitHubProfileSyncClient.parseRepoSpec("hanya-satu-kata").isFailure)
    }

    @Test
    fun applySyncedProfilesPreservesOldProfilesOnInvalidEntries() {
        val repo = ReplyProfileRepository(context)
        val initialCount = repo.profiles.value.size
        assertTrue(initialCount >= 2)

        // All invalid -> failure, existing profiles untouched
        val allBad = repo.applySyncedProfiles(
            listOf(FetchedProfileFile("rusak.md", "bukan markdown profil valid"))
        )
        assertTrue(allBad.isFailure)
        assertEquals(initialCount, repo.profiles.value.size)

        // Disable an existing profile before sync to verify enabled state is preserved
        repo.setProfileEnabled("kerja", false)

        // Mixed valid + invalid -> valid written & tagged GitHub, invalid skipped, old preserved
        val mixed = repo.applySyncedProfiles(
            listOf(
                FetchedProfileFile("negosiasi.md", md("Negosiasi", "harga, diskon", "dua_draf: true")),
                FetchedProfileFile("invalid.md", "tanpa front matter")
            )
        )
        assertTrue(mixed.isSuccess)
        val result = mixed.getOrThrow()
        assertEquals(1, result.syncedCount)
        assertEquals(1, result.skippedInvalid.size)

        val synced = repo.profiles.value.firstOrNull { it.id == "negosiasi" }
        assertNotNull(synced)
        assertTrue(synced!!.isSyncedFromGitHub)
        assertTrue(synced.dualDraft)
        assertTrue(synced.isEnabled)
        assertFalse(repo.profiles.value.first { it.id == "kerja" }.isEnabled)
    }

    @Test
    fun secureKeyStoreSavesReadsAndClearsGitHubToken() {
        val ks = SecureKeyStore(context)
        assertFalse(ks.hasGitHubToken())
        ks.saveGitHubToken("  ghp_test_token_12345  ")
        assertTrue(ks.hasGitHubToken())
        assertEquals("ghp_test_token_12345", ks.getGitHubToken())
        ks.clearGitHubToken()
        assertFalse(ks.hasGitHubToken())
        assertEquals("", ks.getGitHubToken())
    }
}
