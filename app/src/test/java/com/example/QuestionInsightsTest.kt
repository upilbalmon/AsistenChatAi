package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChatDatabase
import com.example.data.QuestionInsightRepository
import com.example.data.ReplyProfileMatcher
import com.example.model.AiWritingAction
import com.example.model.ProfileWizardSubmission
import com.example.model.WizardChoiceRecord
import com.example.service.ChatNotificationFilter
import com.example.service.QuestionCategoryClassifier
import com.example.service.SensitiveDataRedactor
import com.example.ui.screens.InsightsScreen
import com.example.ui.theme.AsistenChatTheme
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class QuestionInsightsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var db: ChatDatabase
    private var fakeClockMs = 1_766_800_000_000L

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        fakeClockMs = 1_766_800_000_000L
        File(app.filesDir, "profil").deleteRecursively()
        app.getSharedPreferences("asistenchat_reply_profiles", Context.MODE_PRIVATE)
            .edit().clear().commit()
        app.getSharedPreferences("asistenchat_settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
        app.deleteDatabase("migration_v2_v3_test.db")
        app.deleteDatabase("migration_v3_v4_test.db")
        runBlocking {
            val container = (app as AsistenChatApplication).container
            container.chatRepository.deleteAll()
            container.questionInsightRepository.deleteAll()
        }
        db = Room.inMemoryDatabaseBuilder(app, ChatDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
        app.deleteDatabase("migration_v2_v3_test.db")
        app.deleteDatabase("migration_v3_v4_test.db")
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
    fun sensitiveDataRedactor_masksPhoneContactSrvAndImei_whileKeepingPrices() {
        val input = "Halo Pak Hendra, servis SRV-2026-0042 (IMEI: 356938035643809 / 86-123456-789012-3) " +
            "biayanya Rp 150.000. Hubungi +62 812-3456-7890 atau 085712345678 / wa.me/6281234567890 jam 17.00."
        val masked = SensitiveDataRedactor.redact(input, contactName = "Pak Hendra (2 pesan)")

        assertFalse(masked.contains("Hendra"))
        assertFalse(masked.contains("SRV-2026-0042"))
        assertFalse(masked.contains("356938035643809"))
        assertFalse(masked.contains("86-123456-789012-3"))
        assertFalse(masked.contains("812-3456-7890"))
        assertFalse(masked.contains("085712345678"))
        assertFalse(masked.contains("6281234567890"))

        assertTrue(masked.contains(SensitiveDataRedactor.TOKEN_CONTACT))
        assertTrue(masked.contains(SensitiveDataRedactor.TOKEN_SRV))
        assertTrue(masked.contains(SensitiveDataRedactor.TOKEN_IMEI))
        assertTrue(masked.contains(SensitiveDataRedactor.TOKEN_PHONE))
        assertTrue(masked.contains("Rp 150.000"))
        assertTrue(masked.contains("jam 17.00"))
    }

    @Test
    fun questionCategoryClassifier_assignsCategoriesByKeywordsWithoutAi() {
        assertEquals(
            QuestionCategoryClassifier.CATEGORY_STATUS,
            QuestionCategoryClassifier.classify("Permisi mas, unit [KODE_SRV] sudah selesai belum?")
        )
        assertEquals(
            QuestionCategoryClassifier.CATEGORY_PRICE,
            QuestionCategoryClassifier.classify("Kena biaya berapa untuk ganti layar?")
        )
        assertEquals(
            QuestionCategoryClassifier.CATEGORY_SCHEDULE,
            QuestionCategoryClassifier.classify("Kapan kira-kira bisa diambil besok?")
        )
        assertEquals(
            QuestionCategoryClassifier.CATEGORY_ISSUE,
            QuestionCategoryClassifier.classify("HP saya bootloop terus dan baterai cepat panas")
        )
        assertEquals(
            QuestionCategoryClassifier.CATEGORY_UNCATEGORIZED,
            QuestionCategoryClassifier.classify("Assalamualaikum kak, punten mau numpang tanya nih")
        )
    }

    @Test
    fun repository_prunesLogsOlderThan90Days_exportsCsv_andBuildsAllFourInsights() = runBlocking {
        val repo = QuestionInsightRepository(db.questionInsightLogDao(), clock = { fakeClockMs })
        val ninetyOneDaysMs = 91L * 24L * 60L * 60L * 1000L

        // Log lama (> 90 hari) -> akan otomatis terhapus saat pencatatan / prune
        repo.recordSentReply(
            rawQuestionText = "Catatan lama 91 hari",
            contactName = "Andi",
            profileId = "servis-hp",
            profileName = "Servis HP",
            statusName = "Selesai",
            wizardChoices = emptyList(),
            draftSource = QuestionInsightRepository.DRAFT_SOURCE_TEMPLATE,
            rawInitialDraft = "Halo Kak.",
            rawFinalText = "Halo Kak.",
            wasEdited = false,
            timestampMs = fakeClockMs - ninetyOneDaysMs
        )

        // Log baru #1 & #2 (pertanyaan sama, kategori status, draf diedit)
        repeat(2) { idx ->
            repo.recordSentReply(
                rawQuestionText = "Unit Budi SRV-101 sudah selesai?",
                contactName = "Budi",
                profileId = "servis-hp",
                profileName = "Servis HP",
                statusName = "Sudah dicek",
                wizardChoices = listOf(
                    WizardChoiceRecord(1, "Status?", "Sudah dicek", listOf("Sudah dicek")),
                    WizardChoiceRecord(2, "Hasil?", "LCD aman", listOf("LCD aman")),
                    WizardChoiceRecord(
                        4,
                        "Risiko?",
                        "Data bisa hilang dan Belum tentu berhasil",
                        listOf("Data bisa hilang", "Belum tentu berhasil")
                    )
                ),
                draftSource = QuestionInsightRepository.DRAFT_SOURCE_TEMPLATE,
                rawInitialDraft = "Halo Kak, unit aman.",
                rawFinalText = "Halo Kak, unit aman bisa diambil jam ${idx + 3} sore. Hubungi 081234567890.",
                wasEdited = true,
                timestampMs = fakeClockMs - (1_000L * (2 - idx))
            )
        }

        // Log baru #3: Tak terkategori
        repo.recordSentReply(
            rawQuestionText = "Punten numpang nitip salam aja",
            contactName = "Sari",
            profileId = "servis-hp",
            profileName = "Servis HP",
            statusName = "Sudah dicek",
            wizardChoices = listOf(
                WizardChoiceRecord(1, "Status?", "Sudah dicek", listOf("Sudah dicek"))
            ),
            draftSource = QuestionInsightRepository.DRAFT_SOURCE_MANUAL,
            rawInitialDraft = "",
            rawFinalText = "Baik Kak, terima kasih.",
            wasEdited = false,
            timestampMs = fakeClockMs
        )

        val logs = repo.allLogs.first()
        assertEquals(3, logs.size)
        assertTrue(logs.none { it.questionText.contains("91 hari") })
        assertTrue(logs.all { !it.finalText.contains("081234567890") })
        assertTrue(logs.all { !it.questionText.contains("Budi") && !it.questionText.contains("SRV-101") })

        // Bangun ringkasan Wawasan beserta profil cabang
        val profileMd = """
            ---
            name: Servis HP
            pemicu: servis, hp
            ---
            # Gaya
            Ramah.
            # Pertanyaan
            1. Status? | Sudah dicek; Belum dicek
            # Jalur: Sudah dicek
            1. Hasil? | LCD aman; Perlu ganti sparepart
            2. Risiko (bisa lebih dari satu)? | Data bisa hilang; Belum tentu berhasil; Tidak ada yang perlu disebut
            # Aturan
            - Jangan mengarang.
        """.trimIndent()
        val parsedProfile = com.example.data.ReplyProfileRepository(app)
            .importProfile(profileMd, "servis-hp.md")
            .getOrThrow()

        val summary = QuestionInsightRepository.buildInsightsSummary(logs, listOf(parsedProfile))
        assertEquals(3, summary.totalLogs)
        assertEquals(1, summary.uncategorizedCount)
        assertEquals(2, summary.editedDraftCount)

        assertEquals(2, summary.topQuestions.first().count)
        assertTrue(summary.topQuestions.first().questionText.contains("[KODE_SRV]"))
        assertEquals(1, summary.uncategorizedLogs.size)
        assertEquals(1, summary.mostEditedDrafts.size)
        assertEquals(2, summary.mostEditedDrafts.first().editCount)

        val unusedFlat = summary.unusedOptions.flatMap { it.unusedOptions }
        assertTrue(unusedFlat.contains("Belum dicek"))
        assertTrue(unusedFlat.contains("Perlu ganti sparepart"))
        assertTrue(unusedFlat.contains("Tidak ada yang perlu disebut"))
        assertFalse(unusedFlat.contains("Sudah dicek"))
        assertFalse(unusedFlat.contains("LCD aman"))
        assertFalse(unusedFlat.contains("Data bisa hilang"))
        assertFalse(unusedFlat.contains("Belum tentu berhasil"))

        // Ekspor CSV
        val csv = QuestionInsightRepository.exportCsv(logs)
        assertTrue(csv.startsWith("tanggal,pertanyaan,jenis,profil,status,pilihan_wizard,sumber_draf,draf_awal,teks_akhir"))
        assertTrue(csv.contains("Tak terkategori"))
        assertTrue(csv.contains("[NO_HP]"))
        assertFalse(csv.contains("081234567890"))

        repo.deleteAll()
        assertEquals(0, repo.allLogs.first().size)
    }

    @Test
    fun roomMigration2To3_createsQuestionInsightsLogTable() {
        val dbName = "migration_v2_v3_test.db"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(app)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `chat_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `contactKey` TEXT NOT NULL, `packageName` TEXT NOT NULL, `senderName` TEXT NOT NULL, `text` TEXT NOT NULL, `isOutgoing` INTEGER NOT NULL, `isRead` INTEGER NOT NULL, `deliveryStatus` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `dedupeKey` TEXT NOT NULL)"
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_contactKey` ON `chat_messages` (`contactKey`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_timestamp` ON `chat_messages` (`timestamp`)")
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_chat_messages_contactKey_dedupeKey` ON `chat_messages` (`contactKey`, `dedupeKey`)")
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `contact_aliases` (`packageName` TEXT NOT NULL, `aliasType` TEXT NOT NULL, `aliasValue` TEXT NOT NULL, `contactKey` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`packageName`, `aliasType`, `aliasValue`, `contactKey`))"
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_contact_aliases_contactKey` ON `contact_aliases` (`contactKey`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_contact_aliases_packageName_aliasType_aliasValue` ON `contact_aliases` (`packageName`, `aliasType`, `aliasValue`)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()
        helper.close()

        val upgraded = Room.databaseBuilder(app, ChatDatabase::class.java, dbName)
            .addMigrations(ChatDatabase.MIGRATION_1_2, ChatDatabase.MIGRATION_2_3, ChatDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking {
                val repo = QuestionInsightRepository(upgraded.questionInsightLogDao())
                repo.recordSentReply(
                    rawQuestionText = "Tes migrasi?",
                    contactName = "Budi",
                    profileId = "p",
                    profileName = "P",
                    statusName = "OK",
                    wizardChoices = emptyList(),
                    draftSource = "Manual",
                    rawInitialDraft = "",
                    rawFinalText = "Siap",
                    wasEdited = false
                )
                assertEquals(1, repo.allLogs.first().size)
            }
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun mainViewModel_defaultsDevLogOff_andRecordsRedactedEditedTemplateDraftOnlyWhenEnabled() {
        val md = """
            ---
            name: Servis Insight
            pemicu: servis, hp
            ---
            # Gaya
            Ramah.
            # Pertanyaan
            1. Status? | Sudah dicek
            # Jalur: Sudah dicek
            1. Hasil? | LCD aman
            # Templat: Sudah dicek
            {salam} {sapaan}, hasil pengecekan unit: {2}.
            # Aturan
            - Jangan menambah fakta.
        """.trimIndent()

        val container = (app as AsistenChatApplication).container
        val recordedMsg = runBlocking {
            container.chatRepository.recordIncomingMessageWithResult(
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Pak Hendra",
                text = "Mas Hendra, hp saya SRV-9900 IMEI 356938035643809 sudah selesai? Telp 081234567890"
            )
        }

        val vm = MainViewModel(app)
        assertFalse(vm.settings.value.devLogEnabled)
        val profile = vm.importProfileMarkdown(md, "servis-insight.md").getOrThrow()

        awaitCondition { vm.allThreads.value.isNotEmpty() }
        vm.openChat(recordedMsg.contactKey)
        awaitCondition { vm.activeThread.value != null && vm.activeMessages.value.isNotEmpty() }

        // Saat OFF: kirim balasan tidak mencatat log
        vm.updateComposerText("Halo Kak, sedang kami cek ya.")
        vm.sendCurrentMessage()
        Shadows.shadowOf(app.mainLooper).idle()
        Thread.sleep(100)
        Shadows.shadowOf(app.mainLooper).idle()
        assertEquals(0, vm.insightLogs.value.size)

        // Nyalakan sakelar -> wizard -> templat -> edit manual -> kirim
        vm.setDevLogEnabled(true)
        assertTrue(vm.settings.value.devLogEnabled)

        val analysis = ReplyProfileMatcher.analyzeQuestions(profile, vm.activeMessages.value)
        vm.openProfileWizard(profile, AiWritingAction.GenerateReply, analysis)
        var submission: ProfileWizardSubmission? = null
        vm.wizardSelectOption("Sudah dicek") { submission = it }
        vm.wizardSelectOption("LCD aman") { submission = it }
        vm.applyTemplateDraft(submission!!)

        val generatedInitial = vm.composerState.value.text
        vm.updateComposerText("$generatedInitial Bisa diambil jam 5 ya Pak Hendra, hubungi 081234567890.")
        vm.sendCurrentMessage()

        awaitCondition { vm.insightLogs.value.isNotEmpty() }
        val log = vm.insightLogs.value.single()
        assertEquals("Servis Insight", log.profileName)
        assertEquals("Sudah dicek", log.statusName)
        assertEquals(QuestionInsightRepository.DRAFT_SOURCE_TEMPLATE, log.draftSource)
        assertEquals(QuestionCategoryClassifier.CATEGORY_STATUS, log.category)
        assertTrue(log.wasEdited)
        assertEquals(generatedInitial, log.initialDraft)
        assertFalse(log.questionText.contains("Hendra"))
        assertFalse(log.questionText.contains("SRV-9900"))
        assertFalse(log.questionText.contains("356938035643809"))
        assertFalse(log.questionText.contains("081234567890"))
        assertFalse(log.finalText.contains("Hendra"))
        assertFalse(log.finalText.contains("081234567890"))

        val csv = vm.buildInsightsCsv()
        assertTrue(csv.contains("Servis Insight"))
        assertTrue(csv.contains(QuestionInsightRepository.DRAFT_SOURCE_TEMPLATE))

        vm.clearAllInsights()
        awaitCondition { vm.insightLogs.value.isEmpty() }
        assertEquals(0, vm.insightLogs.value.size)
    }

    @Test
    fun insightsScreen_displaysAllFourSections_andHandlesActions() {
        val summary = com.example.model.InsightsSummary(
            totalLogs = 3,
            uncategorizedCount = 1,
            editedDraftCount = 2,
            topQuestions = listOf(
                com.example.model.TopQuestionStat(
                    questionText = "HP [KODE_SRV] sudah selesai?",
                    category = QuestionCategoryClassifier.CATEGORY_STATUS,
                    count = 2,
                    latestTimestamp = 2_000L
                )
            ),
            uncategorizedLogs = listOf(
                com.example.data.QuestionInsightLogEntity(
                    id = 10L,
                    timestamp = 1_500L,
                    dateText = "2026-12-27 02:10",
                    questionText = "Punten nitip barang dulu ya",
                    category = QuestionCategoryClassifier.CATEGORY_UNCATEGORIZED,
                    profileName = "Servis HP",
                    statusName = "Sudah dicek",
                    finalText = "Baik Kak, siap."
                )
            ),
            mostEditedDrafts = listOf(
                com.example.model.EditedDraftStat(
                    initialDraft = "Halo Kak, unit aman.",
                    latestFinalText = "Halo Kak, unit aman dan bisa diambil sore.",
                    draftSource = QuestionInsightRepository.DRAFT_SOURCE_TEMPLATE,
                    profileName = "Servis HP",
                    statusName = "Sudah dicek",
                    editCount = 2,
                    totalSentCount = 3
                )
            ),
            unusedOptions = listOf(
                com.example.model.UnusedOptionStat(
                    profileId = "servis-hp",
                    profileName = "Servis HP",
                    branchLabel = "Sudah dicek",
                    questionNumber = 2,
                    questionText = "Hasil pengecekan?",
                    unusedOptions = listOf("Perlu ganti sparepart")
                )
            )
        )
        var cleared = false
        var toggledTo: Boolean? = null
        var importedHistoryClicked = false

        composeRule.setContent {
            AsistenChatTheme {
                InsightsScreen(
                    devLogEnabled = true,
                    logs = summary.uncategorizedLogs,
                    summary = summary,
                    onImportHistory = { importedHistoryClicked = true },
                    onBack = {},
                    onToggleDevLog = { toggledTo = it },
                    onBuildCsv = { "tanggal,pertanyaan\n" },
                    onClearAllInsights = { cleared = true },
                    onShowMessage = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("insights_stat_total").assertIsDisplayed()
        composeRule.onNodeWithTag("insights_import_history_button").assertIsDisplayed().performClick()
        assertTrue(importedHistoryClicked)

        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasText("HP [KODE_SRV] sudah selesai?"))
        composeRule.onNodeWithText("HP [KODE_SRV] sudah selesai?").assertIsDisplayed()

        composeRule.onNodeWithTag("insights_tab_uncategorized").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasText("Punten nitip barang dulu ya"))
        composeRule.onNodeWithText("Punten nitip barang dulu ya").assertIsDisplayed()

        composeRule.onNodeWithTag("insights_tab_edited_drafts").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasText("Draf awal: Halo Kak, unit aman."))
        composeRule.onNodeWithText("Draf awal: Halo Kak, unit aman.").assertIsDisplayed()

        composeRule.onNodeWithTag("insights_tab_unused_options").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasText("Perlu ganti sparepart"))
        composeRule.onNodeWithText("Perlu ganti sparepart").assertIsDisplayed()

        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasText("Kumpulkan data pengembangan"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("insights_dev_log_switch").performClick()
        assertEquals(false, toggledTo)

        composeRule.onNodeWithTag("insights_clear_all_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("insights_confirm_clear_button").performClick()
        assertTrue(cleared)
    }

    @Test
    fun roomMigration3To4_addsImportDedupeKeyAndPreventsDuplicates() {
        val dbName = "migration_v3_v4_test.db"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(app)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `chat_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `contactKey` TEXT NOT NULL, `packageName` TEXT NOT NULL, `senderName` TEXT NOT NULL, `text` TEXT NOT NULL, `isOutgoing` INTEGER NOT NULL, `isRead` INTEGER NOT NULL, `deliveryStatus` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `dedupeKey` TEXT NOT NULL)"
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_contactKey` ON `chat_messages` (`contactKey`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_timestamp` ON `chat_messages` (`timestamp`)")
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_chat_messages_contactKey_dedupeKey` ON `chat_messages` (`contactKey`, `dedupeKey`)")
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `contact_aliases` (`packageName` TEXT NOT NULL, `aliasType` TEXT NOT NULL, `aliasValue` TEXT NOT NULL, `contactKey` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`packageName`, `aliasType`, `aliasValue`, `contactKey`))"
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_contact_aliases_contactKey` ON `contact_aliases` (`contactKey`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_contact_aliases_packageName_aliasType_aliasValue` ON `contact_aliases` (`packageName`, `aliasType`, `aliasValue`)")
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `question_insights_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `dateText` TEXT NOT NULL, `questionText` TEXT NOT NULL, `category` TEXT NOT NULL, `profileId` TEXT NOT NULL, `profileName` TEXT NOT NULL, `statusName` TEXT NOT NULL, `wizardChoicesSummary` TEXT NOT NULL, `wizardChoicesJson` TEXT NOT NULL, `draftSource` TEXT NOT NULL, `initialDraft` TEXT NOT NULL, `finalText` TEXT NOT NULL, `wasEdited` INTEGER NOT NULL)"
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_insights_log_timestamp` ON `question_insights_log` (`timestamp`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_insights_log_category` ON `question_insights_log` (`category`)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.use { v3Db ->
            v3Db.execSQL(
                "INSERT INTO chat_messages (contactKey, packageName, senderName, text, isOutgoing, isRead, deliveryStatus, timestamp, dedupeKey) VALUES ('com.whatsapp|budi', 'com.whatsapp', 'Budi', 'HP saya sudah selesai?', 0, 1, 'RECEIVED', 1766700000000, 'k1')"
            )
            v3Db.execSQL(
                "INSERT INTO chat_messages (contactKey, packageName, senderName, text, isOutgoing, isRead, deliveryStatus, timestamp, dedupeKey) VALUES ('com.whatsapp|budi', 'com.whatsapp', 'Budi', 'Sudah bisa diambil ya Kak.', 1, 1, 'SENT', 1766700060000, 'k2')"
            )
        }
        helper.close()

        val upgraded = Room.databaseBuilder(app, ChatDatabase::class.java, dbName)
            .addMigrations(ChatDatabase.MIGRATION_1_2, ChatDatabase.MIGRATION_2_3, ChatDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking {
                val repo = QuestionInsightRepository(
                    dao = upgraded.questionInsightLogDao(),
                    chatMessageDao = upgraded.chatMessageDao(),
                    clock = { 1766800000000L }
                )
                val first = repo.importFromChatHistory()
                val second = repo.importFromChatHistory()
                assertEquals(1, first.importedCount)
                assertEquals(0, second.importedCount)
                assertEquals(1, second.skippedDuplicates)
                assertEquals(1, repo.allLogs.first().size)
            }
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun importFromChatHistory_mergesConsecutiveIncoming_pairsNextReply_redactsAndDeduplicates() = runBlocking {
        val msgDao = db.chatMessageDao()
        val now = fakeClockMs

        // Kontak 1: dua pesan masuk beruntun -> satu balasan -> satu pertanyaan lanjutan belum dibalas
        msgDao.insertIgnore(
            com.example.data.ChatMessageEntity(
                contactKey = "com.whatsapp|hendra",
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Pak Hendra",
                text = "Permisi Mas, unit Hendra SRV-2026-009",
                isOutgoing = false,
                timestamp = now - 50_000L,
                dedupeKey = "m1"
            )
        )
        msgDao.insertIgnore(
            com.example.data.ChatMessageEntity(
                contactKey = "com.whatsapp|hendra",
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Pak Hendra",
                text = "IMEI 356938035643809 sudah selesai?",
                isOutgoing = false,
                timestamp = now - 40_000L,
                dedupeKey = "m2"
            )
        )
        msgDao.insertIgnore(
            com.example.data.ChatMessageEntity(
                contactKey = "com.whatsapp|hendra",
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Pak Hendra",
                text = "Sudah selesai Pak Hendra, hubungi 081234567890 untuk ambil unit.",
                isOutgoing = true,
                timestamp = now - 30_000L,
                dedupeKey = "m3"
            )
        )
        msgDao.insertIgnore(
            com.example.data.ChatMessageEntity(
                contactKey = "com.whatsapp|hendra",
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Pak Hendra",
                text = "Ganti baterai kena biaya berapa?",
                isOutgoing = false,
                timestamp = now - 20_000L,
                dedupeKey = "m4"
            )
        )

        // Kontak 2: pertanyaan tanpa balasan berikutnya
        msgDao.insertIgnore(
            com.example.data.ChatMessageEntity(
                contactKey = "com.whatsapp|sari",
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Ibu Sari",
                text = "Halo konter, buka sampai jam berapa besok?",
                isOutgoing = false,
                timestamp = now - 10_000L,
                dedupeKey = "m5"
            )
        )

        val repo = QuestionInsightRepository(
            dao = db.questionInsightLogDao(),
            chatMessageDao = msgDao,
            clock = { fakeClockMs }
        )

        val result1 = repo.importFromChatHistory()
        assertEquals(3, result1.totalTurns)
        assertEquals(3, result1.importedCount)
        assertEquals(0, result1.skippedDuplicates)

        val logs = repo.allLogs.first()
        assertEquals(3, logs.size)

        // Semua berasal dari "riwayat" dan kolom draf/wizard kosong
        assertTrue(logs.all { it.draftSource == QuestionInsightRepository.DRAFT_SOURCE_HISTORY })
        assertTrue(logs.all { it.profileId.isEmpty() && it.profileName.isEmpty() })
        assertTrue(logs.all { it.statusName.isEmpty() })
        assertTrue(logs.all { it.wizardChoicesSummary.isEmpty() && it.wizardChoicesJson == "[]" })
        assertTrue(logs.all { it.initialDraft.isEmpty() && !it.wasEdited })

        val hendraTurn1 = logs.first { it.questionText.contains("[KODE_SRV]") }
        assertTrue(hendraTurn1.questionText.contains(" / "))
        assertTrue(hendraTurn1.questionText.contains("[IMEI]"))
        assertFalse(hendraTurn1.questionText.contains("Hendra"))
        assertFalse(hendraTurn1.questionText.contains("SRV-2026-009"))
        assertFalse(hendraTurn1.questionText.contains("356938035643809"))
        assertEquals(QuestionCategoryClassifier.CATEGORY_STATUS, hendraTurn1.category)
        assertTrue(hendraTurn1.finalText.contains("[NO_HP]"))
        assertFalse(hendraTurn1.finalText.contains("081234567890"))
        assertFalse(hendraTurn1.finalText.contains("Hendra"))

        val hendraTurn2 = logs.first { it.questionText.contains("Ganti baterai") }
        assertEquals(QuestionCategoryClassifier.CATEGORY_PRICE, hendraTurn2.category)
        assertEquals("", hendraTurn2.finalText)

        val sariTurn = logs.first { it.questionText.contains("besok") }
        assertEquals(QuestionCategoryClassifier.CATEGORY_SCHEDULE, sariTurn.category)
        assertEquals("", sariTurn.finalText)

        // Impor ulang tidak menambah data ganda
        val result2 = repo.importFromChatHistory()
        assertEquals(0, result2.importedCount)
        assertEquals(0, result2.updatedReplyCount)
        assertEquals(3, result2.skippedDuplicates)
        assertEquals(3, repo.allLogs.first().size)

        // Jika pertanyaan Sari kemudian dibalas dan diimpor ulang, balasan diperbarui tanpa menggandakan baris
        msgDao.insertIgnore(
            com.example.data.ChatMessageEntity(
                contactKey = "com.whatsapp|sari",
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Ibu Sari",
                text = "Buka sampai jam 21.00 ya Ibu Sari.",
                isOutgoing = true,
                timestamp = now - 5_000L,
                dedupeKey = "m6"
            )
        )
        val result3 = repo.importFromChatHistory()
        assertEquals(0, result3.importedCount)
        assertEquals(1, result3.updatedReplyCount)
        assertEquals(2, result3.skippedDuplicates)
        val updatedLogs = repo.allLogs.first()
        assertEquals(3, updatedLogs.size)
        val updatedSari = updatedLogs.first { it.questionText.contains("besok") }
        assertTrue(updatedSari.finalText.contains("21.00"))
        assertFalse(updatedSari.finalText.contains("Sari"))
    }

    @Test
    fun mainViewModel_importHistoryIntoInsights_importsExistingDbHistoryAndExportsCsv() {
        val container = (app as AsistenChatApplication).container
        val baseTs = System.currentTimeMillis() - 60_000L
        runBlocking {
            val r1 = container.chatRepository.recordIncomingMessageWithResult(
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Pak Joko",
                text = "Mas Joko, HP SRV-777 layar gelap kenapa ya?",
                sourceTimestampMs = baseTs
            )
            container.chatRepository.recordIncomingMessageWithResult(
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Pak Joko",
                text = "Padahal belum jatuh",
                sourceTimestampMs = baseTs + 5_000L
            )
            container.chatRepository.recordOutgoingMessage(
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Pak Joko",
                text = "Boleh bawa ke toko ya Pak Joko, kontak 081299988877.",
                status = com.example.model.DeliveryStatus.SENT,
                timestamp = baseTs + 10_000L,
                contactKeyOverride = r1.contactKey
            )
        }

        val vm = MainViewModel(app)
        vm.importHistoryIntoInsights()
        awaitCondition { vm.insightLogs.value.isNotEmpty() && !vm.isImportingHistory.value }

        val logs = vm.insightLogs.value
        assertEquals(1, logs.size)
        val entry = logs.single()
        assertEquals("riwayat", entry.draftSource)
        assertEquals("", entry.initialDraft)
        assertEquals("", entry.wizardChoicesSummary)
        assertEquals("", entry.profileName)
        assertTrue(entry.questionText.contains(" / "))
        assertTrue(entry.questionText.contains("[KODE_SRV]"))
        assertFalse(entry.questionText.contains("Joko"))
        assertTrue(entry.finalText.contains("[NO_HP]"))

        val csv = vm.buildInsightsCsv()
        assertTrue(csv.contains(",\"riwayat\",\"\","))

        // Klik impor ulang lewat ViewModel -> tidak membuat data ganda
        vm.importHistoryIntoInsights()
        awaitCondition { !vm.isImportingHistory.value }
        Shadows.shadowOf(app.mainLooper).idle()
        assertEquals(1, vm.insightLogs.value.size)
    }
}
