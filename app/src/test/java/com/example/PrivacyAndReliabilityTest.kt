package com.example

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChatDatabase
import com.example.data.ChatRepository
import com.example.model.AppSettings
import com.example.model.DeliveryStatus
import com.example.service.ChatNotificationFilter
import com.example.service.ReplyActionStore
import com.example.service.WhatsAppNotificationListenerService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PrivacyAndReliabilityTest {

    private lateinit var context: Context
    private lateinit var db: ChatDatabase
    private lateinit var repo: ChatRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = ChatRepository(db.chatMessageDao(), clock = { 50_000L })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun createReplyAction(label: String): Notification.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            label.hashCode(),
            Intent("com.example.TEST_REPLY_$label"),
            PendingIntent.FLAG_IMMUTABLE
        )
        val remoteInput = RemoteInput.Builder("reply_key").setLabel(label).build()
        return Notification.Action.Builder(0, label, intent)
            .addRemoteInput(remoteInput)
            .build()
    }

    @Test
    fun manifest_hasAllowBackupDisabled() {
        val allowBackup = (context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        assertFalse("android:allowBackup must be false", allowBackup)
    }

    @Test
    fun messagingStyle_threeConsecutiveMessages_areAllStoredWithoutDuplicates() = runBlocking {
        val self = Person.Builder().setName("Saya").setKey("self_key").build()
        val andi = Person.Builder().setName("Andi").setKey("andi_person_key").build()

        val style = NotificationCompat.MessagingStyle(self)
            .addMessage("Pesan pertama", 10_000L, andi)
            .addMessage("Balasan saya", 11_000L, self)
            .addMessage("Pesan kedua", 12_000L, andi)
            .addMessage("Pesan ketiga", 13_000L, andi)

        val notification = NotificationCompat.Builder(context, "test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Andi")
            .setShortcutId("6281234567890@s.whatsapp.net")
            .setStyle(style)
            .build()

        val settings = AppSettings(waPersonalEnabled = true, waBusinessEnabled = true)
        val extracted = WhatsAppNotificationListenerService.extractMessages(
            notification = notification,
            packageName = ChatNotificationFilter.PKG_WHATSAPP
        )
        val storable = extracted.filter { ChatNotificationFilter.shouldStore(it, settings) }

        assertEquals(3, storable.size)
        assertEquals(
            listOf("Pesan pertama", "Pesan kedua", "Pesan ketiga"),
            storable.map { it.messageText }
        )
        // shortcutId diprioritaskan di atas person.key
        assertTrue(storable.all { it.contactIdentity == "6281234567890@s.whatsapp.net" })

        // Simpan dua kali (simulasi notifikasi diproses ulang / activeNotifications)
        repeat(2) {
            storable.forEach { msg ->
                repo.recordIncomingMessage(
                    packageName = msg.packageName,
                    senderName = msg.senderName,
                    text = msg.messageText,
                    sourceTimestampMs = msg.messageTimestamp,
                    contactIdentity = msg.contactIdentity
                )
            }
        }

        val allMessages = repo.allMessages.first()
        assertEquals(3, allMessages.size)
        assertEquals(
            listOf("Pesan pertama", "Pesan kedua", "Pesan ketiga"),
            allMessages.map { it.text }
        )
    }

    @Test
    fun contactIdentity_prefersShortcutId_thenPersonKey_thenNameFallback() {
        val self = Person.Builder().setName("Saya").build()
        val senderWithKey = Person.Builder().setName("Budi").setKey("jid_budi_99").build()

        // Tanpa shortcutId -> memakai person.key
        val withPersonKey = NotificationCompat.Builder(context, "test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Budi")
            .setStyle(
                NotificationCompat.MessagingStyle(self)
                    .addMessage("Halo", 20_000L, senderWithKey)
            )
            .build()
        val msgKey = WhatsAppNotificationListenerService.extractMessages(
            withPersonKey,
            ChatNotificationFilter.PKG_WHATSAPP
        ).single()
        assertEquals("jid_budi_99", msgKey.contactIdentity)
        assertEquals(
            "${ChatNotificationFilter.PKG_WHATSAPP}|id:jid_budi_99",
            ChatRepository.buildContactKey(msgKey.packageName, msgKey.senderName, msgKey.contactIdentity)
        )

        // Tanpa shortcutId & tanpa person.key -> cadangan nama
        val senderNoKey = Person.Builder().setName("Citra").build()
        val nameOnly = NotificationCompat.Builder(context, "test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Citra")
            .setStyle(
                NotificationCompat.MessagingStyle(self)
                    .addMessage("Hai", 21_000L, senderNoKey)
            )
            .build()
        val msgName = WhatsAppNotificationListenerService.extractMessages(
            nameOnly,
            ChatNotificationFilter.PKG_WHATSAPP
        ).single()
        assertEquals(null, msgName.contactIdentity)
        assertEquals(
            "${ChatNotificationFilter.PKG_WHATSAPP}|citra",
            ChatRepository.buildContactKey(msgName.packageName, msgName.senderName, msgName.contactIdentity)
        )
    }

    @Test
    fun legacyNameHistory_isPreservedAndMergedWhenIdentityArrives_andOutgoingStaysInSameThread() = runBlocking {
        // Riwayat lama berbasis nama (sebelum pembaruan)
        repo.recordIncomingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi",
            text = "Pesan lama",
            sourceTimestampMs = 1_000L,
            contactIdentity = null
        )

        // Pesan baru datang dengan shortcutId stabil
        repo.recordIncomingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi",
            text = "Pesan baru",
            sourceTimestampMs = 2_000L,
            contactIdentity = "wa_andi_001"
        )

        val expectedKey = ChatRepository.buildContactKey(
            ChatNotificationFilter.PKG_WHATSAPP,
            "Andi",
            "wa_andi_001"
        )

        // Balasan keluar memakai contactKeyOverride dari thread aktif
        repo.recordOutgoingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi",
            text = "Oke siap!",
            status = DeliveryStatus.SENT,
            timestamp = 3_000L,
            contactKeyOverride = expectedKey
        )

        // Kontak mengganti nama tampilan di WhatsApp, tetapi shortcutId tetap sama
        repo.recordIncomingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi Kantor",
            text = "Terima kasih",
            sourceTimestampMs = 4_000L,
            contactIdentity = "wa_andi_001"
        )

        val threads = repo.threads.first()
        assertEquals(1, threads.size)
        assertEquals(expectedKey, threads[0].contactKey)
        assertEquals("Andi Kantor", threads[0].senderName)
        assertEquals(4, threads[0].messageCount)

        val messages = repo.messagesForContact(expectedKey).first()
        assertEquals(
            listOf("Pesan lama", "Pesan baru", "Oke siap!", "Terima kasih"),
            messages.map { it.text }
        )
    }

    @Test
    fun replyActionStore_olderNotificationDoesNotOverwriteNewerAction() {
        val store = ReplyActionStore(clock = { 99_999L })
        val olderAction = createReplyAction("Old")
        val newerAction = createReplyAction("New")
        val newestAction = createReplyAction("Newest")

        val key = ChatRepository.buildContactKey(
            ChatNotificationFilter.PKG_WHATSAPP,
            "Andi",
            "wa_andi_id"
        )

        assertTrue(
            store.put(
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                action = newerAction,
                contactIdentity = "wa_andi_id",
                notificationTimestampMs = 20_000L
            )
        )

        // Notifikasi lebih lama tidak boleh menimpa yang lebih baru
        assertFalse(
            store.put(
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                action = olderAction,
                contactIdentity = "wa_andi_id",
                notificationTimestampMs = 10_000L
            )
        )
        assertSame(newerAction, store.get(key)?.action)
        assertEquals(20_000L, store.get(key)?.capturedAtMs)

        // Notifikasi yang lebih baru lagi boleh memperbarui
        assertTrue(
            store.put(
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                action = newestAction,
                contactIdentity = "wa_andi_id",
                notificationTimestampMs = 30_000L
            )
        )
        assertSame(newestAction, store.get(key)?.action)
        assertEquals(30_000L, store.get(key)?.capturedAtMs)
    }
}
