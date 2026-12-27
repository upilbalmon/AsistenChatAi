package com.example

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChatDatabase
import com.example.data.ChatMessageEntity
import com.example.data.ChatRepository
import com.example.data.ReplyProfileRepository
import com.example.model.DeliveryStatus
import com.example.service.ChatNotificationFilter
import com.example.service.ReplyActionStore
import com.example.service.WhatsAppNotificationListenerService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SingleSenderThreadTest {

    private lateinit var context: Context
    private lateinit var db: ChatDatabase
    private lateinit var actionStore: ReplyActionStore
    private lateinit var profileRepo: ReplyProfileRepository
    private var repairFlag = false
    private var repairCalls = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "profil").deleteRecursively()
        context.getSharedPreferences("asistenchat_reply_profiles", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.deleteDatabase("migration_test_chat.db")
        repairFlag = false
        repairCalls = 0

        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        actionStore = ReplyActionStore(clock = { 100_000L })
        profileRepo = ReplyProfileRepository(context)
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase("migration_test_chat.db")
    }

    private fun createRepo(database: ChatDatabase = db): ChatRepository {
        return ChatRepository(
            dao = database.chatMessageDao(),
            aliasDao = database.contactAliasDao(),
            clock = { 50_000L },
            runInTransaction = { block -> database.withTransaction { block() } },
            isSplitRepairDone = { repairFlag },
            markSplitRepairDone = {
                repairFlag = true
                repairCalls++
            },
            onContactMerged = { oldKey, targetKey ->
                actionStore.mergeContact(oldKey, targetKey)
                profileRepo.mergeContactMetadata(oldKey, targetKey)
            }
        )
    }

    private fun createReplyAction(label: String): Notification.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            label.hashCode(),
            Intent("com.example.SINGLE_SENDER_ACTION_$label"),
            PendingIntent.FLAG_IMMUTABLE
        )
        val remoteInput = RemoteInput.Builder("reply_key").setLabel(label).build()
        return Notification.Action.Builder(0, label, intent)
            .addRemoteInput(remoteInput)
            .build()
    }

    @Test
    fun messageAWithId_thenB_thenAWithoutId_producesSingleThreadForA() = runBlocking {
        val repo = createRepo()

        val firstResult = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi",
            text = "Halo, paket sudah sampai?",
            sourceTimestampMs = 1_000L,
            contactIdentity = "jid_andi_123"
        )
        assertEquals("${ChatNotificationFilter.PKG_WHATSAPP}|id:jid_andi_123", firstResult.contactKey)

        repo.recordIncomingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "Siap nanti saya cek",
            sourceTimestampMs = 2_000L,
            contactIdentity = "jid_budi_456"
        )

        val secondAResult = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi (2 pesan)",
            text = "Tolong konfirmasi ya",
            sourceTimestampMs = 3_000L,
            contactIdentity = null
        )
        assertEquals(firstResult.contactKey, secondAResult.contactKey)

        // Simulasikan listener menyimpan aksi balas untuk notifikasi tanpa ID ke contactKey hasil resolusi
        val noIdAction = createReplyAction("Andi-NoId-Reply")
        actionStore.put(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi (2 pesan)",
            action = noIdAction,
            phoneNumber = "08123456789",
            contactIdentity = null,
            notificationTimestampMs = 3_000L,
            contactKeyOverride = secondAResult.contactKey
        )

        val threads = repo.threads.first()
        assertEquals(2, threads.size)

        val threadA = threads.first { it.senderName == "Andi" }
        assertEquals(firstResult.contactKey, threadA.contactKey)
        assertEquals(2, threadA.messageCount)
        assertSame(noIdAction, actionStore.get(threadA.contactKey)?.action)
        assertEquals("628123456789", actionStore.getPhoneNumber(threadA.contactKey, threadA.senderName))

        val messagesA = repo.messagesForContact(threadA.contactKey).first()
        assertEquals(listOf("Halo, paket sudah sampai?", "Tolong konfirmasi ya"), messagesA.map { it.text })
    }

    @Test
    fun messageAWithoutId_thenB_thenAWithId_producesSingleThreadForA() = runBlocking {
        val repo = createRepo()

        val noIdResult = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi",
            text = "Pesan tanpa ID",
            sourceTimestampMs = 1_000L,
            contactIdentity = null
        )
        val noIdKey = noIdResult.contactKey
        assertEquals("${ChatNotificationFilter.PKG_WHATSAPP}|andi", noIdKey)

        // Pengguna sempat menyimpan aksi balas, nomor, profil, dan sapaan di ruang tanpa ID
        val earlyAction = createReplyAction("Early-Andi")
        actionStore.put(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi",
            action = earlyAction,
            phoneNumber = "08111222333",
            contactIdentity = null,
            notificationTimestampMs = 1_000L,
            contactKeyOverride = noIdKey
        )
        profileRepo.setContactProfileSelection(noIdKey, "kerja")
        profileRepo.setContactGreeting(noIdKey, "Mas")

        repo.recordIncomingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "Halo dari Budi",
            sourceTimestampMs = 2_000L,
            contactIdentity = "jid_budi_456"
        )

        val idResult = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi",
            text = "Pesan dengan ID",
            sourceTimestampMs = 3_000L,
            contactIdentity = "jid_andi_123"
        )
        val idKey = "${ChatNotificationFilter.PKG_WHATSAPP}|id:jid_andi_123"
        assertEquals(idKey, idResult.contactKey)

        val threads = repo.threads.first()
        assertEquals(2, threads.size)

        val threadA = threads.first { it.contactKey == idKey }
        assertEquals(2, threadA.messageCount)
        assertEquals(
            listOf("Pesan tanpa ID", "Pesan dengan ID"),
            repo.messagesForContact(idKey).first().map { it.text }
        )

        // Seluruh metadata ikut berpindah dari kunci lama ke kunci ID
        assertNull(actionStore.get(noIdKey))
        assertSame(earlyAction, actionStore.get(idKey)?.action)
        assertEquals("628111222333", actionStore.getPhoneNumber(idKey, "Andi"))
        assertEquals("kerja", profileRepo.getContactProfileSelection(idKey))
        assertEquals("auto_reset_check", if (profileRepo.getContactProfileSelection(noIdKey) == ReplyProfileRepository.PROFILE_AUTO) "auto_reset_check" else "fail")
        assertEquals("Mas", profileRepo.getContactGreeting(idKey))
        assertFalse(profileRepo.hasExplicitContactGreeting(noIdKey))
    }

    @Test
    fun idAppearsWhenBothIdAndNoIdAlreadyContainMessages_mergesAndDeduplicatesAndMovesMetadata() = runBlocking {
        val dao = db.chatMessageDao()
        val oldNoIdKey = "${ChatNotificationFilter.PKG_WHATSAPP}|andi"
        val idKey = "${ChatNotificationFilter.PKG_WHATSAPP}|id:jid_andi_99"

        // Kondisi awal: kedua ruang sudah sama-sama berisi (termasuk 1 pesan ganda & 1 pesan unik per sisi)
        dao.insertIgnore(
            ChatMessageEntity(
                contactKey = oldNoIdKey,
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                text = "Pesan lama di ruang nama",
                isOutgoing = false,
                isRead = false,
                timestamp = 1_000L,
                dedupeKey = ChatRepository.buildDedupeKey(false, "Pesan lama di ruang nama", 1_000L, 1_000L)
            )
        )
        dao.insertIgnore(
            ChatMessageEntity(
                contactKey = oldNoIdKey,
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                text = "Pesan sama persis",
                isOutgoing = false,
                isRead = true,
                timestamp = 2_000L,
                dedupeKey = ChatRepository.buildDedupeKey(false, "Pesan sama persis", 2_000L, 2_000L)
            )
        )
        dao.insertIgnore(
            ChatMessageEntity(
                contactKey = idKey,
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                text = "Pesan sama persis",
                isOutgoing = false,
                isRead = false,
                timestamp = 2_000L,
                dedupeKey = ChatRepository.buildDedupeKey(false, "Pesan sama persis", 2_000L, 2_000L)
            )
        )
        dao.insertIgnore(
            ChatMessageEntity(
                contactKey = idKey,
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                text = "Pesan sudah ada di ruang ID",
                isOutgoing = false,
                isRead = false,
                timestamp = 3_000L,
                dedupeKey = ChatRepository.buildDedupeKey(false, "Pesan sudah ada di ruang ID", 3_000L, 3_000L)
            )
        )

        val oldAction = createReplyAction("Old-Action")
        actionStore.put(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi",
            action = oldAction,
            phoneNumber = "08556677889",
            notificationTimestampMs = 4_000L,
            contactKeyOverride = oldNoIdKey
        )
        profileRepo.setContactProfileSelection(oldNoIdKey, "servis-hp")
        profileRepo.setContactGreeting(oldNoIdKey, "Pak")

        val repo = createRepo()
        repo.recordIncomingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi",
            text = "Pesan terbaru dengan ID",
            sourceTimestampMs = 5_000L,
            contactIdentity = "jid_andi_99"
        )

        val threads = repo.threads.first()
        assertEquals(1, threads.size)
        assertEquals(idKey, threads[0].contactKey)
        assertEquals(4, threads[0].messageCount)

        val mergedTexts = repo.messagesForContact(idKey).first().map { it.text }
        assertEquals(
            listOf(
                "Pesan lama di ruang nama",
                "Pesan sama persis",
                "Pesan sudah ada di ruang ID",
                "Pesan terbaru dengan ID"
            ),
            mergedTexts
        )

        assertSame(oldAction, actionStore.get(idKey)?.action)
        assertEquals("628556677889", actionStore.getPhoneNumber(idKey, "Andi"))
        assertEquals("servis-hp", profileRepo.getContactProfileSelection(idKey))
        assertEquals("Pak", profileRepo.getContactGreeting(idKey))
    }

    @Test
    fun twoDifferentIdsWithSameName_neverMerge_andAmbiguousNoIdDoesNotMergeIds() = runBlocking {
        val repo = createRepo()

        val budi1 = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "Ini Budi 1",
            sourceTimestampMs = 1_000L,
            contactIdentity = "jid_budi_1"
        )
        val budi2 = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "Ini Budi 2",
            sourceTimestampMs = 2_000L,
            contactIdentity = "jid_budi_2"
        )

        assertTrue(budi1.contactKey != budi2.contactKey)
        assertEquals(2, repo.threads.first().size)

        // Pesan tanpa ID untuk "Budi" saat ada > 1 kandidat ID: jangan menggabung dua ID atau asal memilih salah satu ID
        val budiNoId = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "Pesan ambigu tanpa ID",
            sourceTimestampMs = 3_000L,
            contactIdentity = null
        )
        assertEquals("${ChatNotificationFilter.PKG_WHATSAPP}|budi", budiNoId.contactKey)

        // Pesan berikutnya untuk budi_1 tetap tidak menyatukan budi_1 dan budi_2
        repo.recordIncomingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "Lanjutan Budi 1",
            sourceTimestampMs = 4_000L,
            contactIdentity = "jid_budi_1"
        )

        val threads = repo.threads.first()
        assertEquals(3, threads.size)
        assertEquals(2, repo.messagesForContact(budi1.contactKey).first().size)
        assertEquals(1, repo.messagesForContact(budi2.contactKey).first().size)
    }

    @Test
    fun waPersonalAndWaBusiness_staySeparateEvenForSameSenderAndIdentity() = runBlocking {
        val repo = createRepo()

        val waKey = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Sari",
            text = "Halo dari WA biasa",
            sourceTimestampMs = 1_000L,
            contactIdentity = "jid_sari"
        ).contactKey

        val wabKey = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP_BUSINESS,
            senderName = "Sari",
            text = "Halo dari WA Bisnis",
            sourceTimestampMs = 2_000L,
            contactIdentity = "jid_sari"
        ).contactKey

        val waNoIdKey = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Sari",
            text = "Tanpa ID di WA biasa",
            sourceTimestampMs = 3_000L,
            contactIdentity = null
        ).contactKey

        val wabNoIdKey = repo.recordIncomingMessageWithResult(
            packageName = ChatNotificationFilter.PKG_WHATSAPP_BUSINESS,
            senderName = "Sari",
            text = "Tanpa ID di WA Bisnis",
            sourceTimestampMs = 4_000L,
            contactIdentity = null
        ).contactKey

        assertTrue(waKey != wabKey)
        assertEquals(waKey, waNoIdKey)
        assertEquals(wabKey, wabNoIdKey)

        val threads = repo.threads.first()
        assertEquals(2, threads.size)
        assertEquals(2, repo.messagesForContact(waKey).first().size)
        assertEquals(2, repo.messagesForContact(wabKey).first().size)
    }

    @Test
    fun roomMigration1To2_preservesLegacyMessages_andRunsOneTimeSplitRepair() = runBlocking {
        val dbName = "migration_test_chat.db"

        // 1. Buat database SQLite versi 1 dengan riwayat lama yang sudah terpecah
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `chat_messages` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `contactKey` TEXT NOT NULL,
                                `packageName` TEXT NOT NULL,
                                `senderName` TEXT NOT NULL,
                                `text` TEXT NOT NULL,
                                `isOutgoing` INTEGER NOT NULL,
                                `isRead` INTEGER NOT NULL,
                                `deliveryStatus` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `dedupeKey` TEXT NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_contactKey` ON `chat_messages` (`contactKey`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_timestamp` ON `chat_messages` (`timestamp`)")
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_chat_messages_contactKey_dedupeKey` ON `chat_messages` (`contactKey`, `dedupeKey`)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        helper.writableDatabase.use { v1Db ->
            val oldNameKey = "${ChatNotificationFilter.PKG_WHATSAPP}|dewi"
            val oldIdKey = "${ChatNotificationFilter.PKG_WHATSAPP}|id:jid_dewi_77"
            val untouchedKey = "${ChatNotificationFilter.PKG_WHATSAPP}|rudi"

            v1Db.execSQL(
                "INSERT INTO chat_messages (contactKey, packageName, senderName, text, isOutgoing, isRead, deliveryStatus, timestamp, dedupeKey) VALUES (?, ?, ?, ?, 0, 0, 'RECEIVED', 1000, 'IN|ts1000|lama dari dewi')",
                arrayOf(oldNameKey, ChatNotificationFilter.PKG_WHATSAPP, "Dewi", "Lama dari Dewi")
            )
            v1Db.execSQL(
                "INSERT INTO chat_messages (contactKey, packageName, senderName, text, isOutgoing, isRead, deliveryStatus, timestamp, dedupeKey) VALUES (?, ?, ?, ?, 0, 0, 'RECEIVED', 2000, 'IN|ts2000|baru dengan id')",
                arrayOf(oldIdKey, ChatNotificationFilter.PKG_WHATSAPP, "Dewi", "Baru dengan ID")
            )
            v1Db.execSQL(
                "INSERT INTO chat_messages (contactKey, packageName, senderName, text, isOutgoing, isRead, deliveryStatus, timestamp, dedupeKey) VALUES (?, ?, ?, ?, 0, 1, 'RECEIVED', 1500, 'IN|ts1500|riwayat rudi')",
                arrayOf(untouchedKey, ChatNotificationFilter.PKG_WHATSAPP, "Rudi", "Riwayat Rudi")
            )
        }
        helper.close()

        // 2. Buka dengan Room v2 + MIGRATION_1_2 dan jalankan perbaikan satu kali
        val migratedDb = Room.databaseBuilder(context, ChatDatabase::class.java, dbName)
            .addMigrations(ChatDatabase.MIGRATION_1_2, ChatDatabase.MIGRATION_2_3, ChatDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()

        try {
            val repo = createRepo(migratedDb)
            repo.repairSplitConversationsIfNeeded()

            assertTrue(repairFlag)
            assertEquals(1, repairCalls)

            // Panggil ulang tidak mengulang perbaikan penuh
            repo.repairSplitConversationsIfNeeded()
            assertEquals(1, repairCalls)

            val threads = repo.threads.first()
            assertEquals(2, threads.size)

            val dewiThread = threads.first { it.senderName == "Dewi" }
            assertEquals("${ChatNotificationFilter.PKG_WHATSAPP}|id:jid_dewi_77", dewiThread.contactKey)
            assertEquals(2, dewiThread.messageCount)
            assertEquals(
                listOf("Lama dari Dewi", "Baru dengan ID"),
                repo.messagesForContact(dewiThread.contactKey).first().map { it.text }
            )

            // Riwayat kontak lain yang sudah ada tetap utuh
            val rudiThread = threads.first { it.senderName == "Rudi" }
            assertEquals(1, rudiThread.messageCount)
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun listenerExtraction_followedByNoIdNotification_keepsSingleRoomAndUpdatesReplyAction() = runBlocking {
        val repo = createRepo()
        val self = Person.Builder().setName("Saya").setKey("self").build()
        val senderWithKey = Person.Builder().setName("Tono").setKey("tono_key_1").build()

        val notifWithId = NotificationCompat.Builder(context, "test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Tono")
            .setStyle(
                NotificationCompat.MessagingStyle(self)
                    .addMessage("Halo 1", 1_000L, senderWithKey)
            )
            .build()

        val extracted1 = WhatsAppNotificationListenerService.extractMessages(
            notifWithId,
            ChatNotificationFilter.PKG_WHATSAPP
        ).single()
        val saved1 = repo.recordIncomingMessageWithResult(
            packageName = extracted1.packageName,
            senderName = extracted1.senderName,
            text = extracted1.messageText,
            sourceTimestampMs = extracted1.messageTimestamp,
            contactIdentity = extracted1.contactIdentity
        )

        val notifWithoutId = NotificationCompat.Builder(context, "test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Tono")
            .setContentText("Halo 2 tanpa ID")
            .setWhen(2_000L)
            .build()

        val extracted2 = WhatsAppNotificationListenerService.extractMessages(
            notifWithoutId,
            ChatNotificationFilter.PKG_WHATSAPP
        ).single()
        assertNull(extracted2.contactIdentity)

        val saved2 = repo.recordIncomingMessageWithResult(
            packageName = extracted2.packageName,
            senderName = extracted2.senderName,
            text = extracted2.messageText,
            sourceTimestampMs = extracted2.messageTimestamp,
            contactIdentity = extracted2.contactIdentity
        )
        assertEquals(saved1.contactKey, saved2.contactKey)

        val latestAction = createReplyAction("Tono-Latest")
        actionStore.put(
            packageName = extracted2.packageName,
            senderName = extracted2.senderName,
            action = latestAction,
            contactIdentity = extracted2.contactIdentity,
            notificationTimestampMs = 2_000L,
            contactKeyOverride = saved2.contactKey
        )

        assertEquals(1, repo.threads.first().size)
        assertEquals(2, repo.messagesForContact(saved1.contactKey).first().size)
        assertSame(latestAction, actionStore.get(saved1.contactKey)?.action)
    }
}
