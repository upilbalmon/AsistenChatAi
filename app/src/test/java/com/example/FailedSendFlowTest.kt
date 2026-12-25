package com.example

import android.app.Application
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ChatDatabase
import com.example.data.ChatRepository
import com.example.model.DeliveryStatus
import com.example.service.ChatNotificationFilter
import com.example.service.WhatsAppLaunchHelper
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FailedSendFlowTest {

    private lateinit var context: Application
    private lateinit var db: ChatDatabase
    private lateinit var repo: ChatRepository
    private var fakeClockMs = 10_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        fakeClockMs = 10_000L
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = ChatRepository(db.chatMessageDao(), clock = { fakeClockMs })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun registerFakeWhatsAppLauncher(packageName: String) {
        val spm = shadowOf(context.packageManager)
        val component = ComponentName(packageName, "$packageName.MainActivity")
        spm.addActivityIfNotPresent(component)
        val filter = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        spm.addIntentFilterForActivity(component, filter)
    }

    @Test
    fun withPhoneNumber_buildsWaMeIntentWithEncodedDraftForTargetPackage() {
        registerFakeWhatsAppLauncher(ChatNotificationFilter.PKG_WHATSAPP_BUSINESS)

        val candidates = WhatsAppLaunchHelper.buildOpenIntentCandidates(
            packageName = ChatNotificationFilter.PKG_WHATSAPP_BUSINESS,
            phoneNumber = "0812-3456-7890",
            packageManager = context.packageManager,
            text = "Halo Pak, pesanan sudah siap"
        )

        assertEquals(1, candidates.size)
        val intent = candidates[0]
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(ChatNotificationFilter.PKG_WHATSAPP_BUSINESS, intent.`package`)
        assertEquals(
            "https://wa.me/6281234567890?text=Halo%20Pak%2C%20pesanan%20sudah%20siap",
            intent.dataString
        )
    }

    @Test
    fun withoutPhoneNumber_buildsActionSendTextPlainWithLauncherFallback() {
        registerFakeWhatsAppLauncher(ChatNotificationFilter.PKG_WHATSAPP)

        val candidates = WhatsAppLaunchHelper.buildOpenIntentCandidates(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            phoneNumber = null,
            packageManager = context.packageManager,
            text = "  Sudah kami cek, besok selesai  "
        )

        assertEquals(2, candidates.size)
        val sendIntent = candidates[0]
        assertEquals(Intent.ACTION_SEND, sendIntent.action)
        assertEquals("text/plain", sendIntent.type)
        assertEquals(ChatNotificationFilter.PKG_WHATSAPP, sendIntent.`package`)
        assertEquals("Sudah kami cek, besok selesai", sendIntent.getStringExtra(Intent.EXTRA_TEXT))

        val fallbackIntent = candidates[1]
        assertEquals(Intent.ACTION_MAIN, fallbackIntent.action)
        assertEquals(ChatNotificationFilter.PKG_WHATSAPP, fallbackIntent.`package`)
    }

    @Test
    fun withoutPhoneNumberAndBlankText_buildsLauncherIntentOnly() {
        registerFakeWhatsAppLauncher(ChatNotificationFilter.PKG_WHATSAPP)

        val candidates = WhatsAppLaunchHelper.buildOpenIntentCandidates(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            phoneNumber = null,
            packageManager = context.packageManager,
            text = "   "
        )

        assertEquals(1, candidates.size)
        assertEquals(Intent.ACTION_MAIN, candidates[0].action)
        assertEquals(ChatNotificationFilter.PKG_WHATSAPP, candidates[0].`package`)
    }

    @Test
    fun failedOutgoingRetry_keepsSingleFailedRowWithoutDuplicates() = runBlocking {
        val contactKey = ChatRepository.buildContactKey(ChatNotificationFilter.PKG_WHATSAPP, "Budi")
        repo.recordIncomingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "Sudah sampai mana?",
            sourceTimestampMs = 1_000L
        )

        fakeClockMs = 2_000L
        val firstId = repo.recordOutgoingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "Sedang saya cek dulu ya",
            status = DeliveryStatus.FAILED,
            contactKeyOverride = contactKey
        )
        assertTrue(firstId > 0L)

        // Retry with different timestamp and extra spaces -> must NOT duplicate
        fakeClockMs = 9_000L
        val secondId = repo.recordOutgoingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "  Sedang saya cek dulu ya  ",
            status = DeliveryStatus.FAILED,
            contactKeyOverride = contactKey
        )
        assertEquals(-1L, secondId)

        // Different text -> saved as a new FAILED row
        fakeClockMs = 15_000L
        val thirdId = repo.recordOutgoingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            text = "Nanti saya kabari sore ini",
            status = DeliveryStatus.FAILED,
            contactKeyOverride = contactKey
        )
        assertTrue(thirdId > 0L)

        val messages = repo.messagesForContact(contactKey).first()
        val failedMessages = messages.filter { it.deliveryStatus == DeliveryStatus.FAILED.name }
        assertEquals(2, failedMessages.size)
        assertEquals("Sedang saya cek dulu ya", failedMessages[0].text)
        assertEquals("Nanti saya kabari sore ini", failedMessages[1].text)
    }

    @Test
    fun successfulOutgoingSend_remainsUnchangedAndStoresEachMessage() = runBlocking {
        val contactKey = ChatRepository.buildContactKey(ChatNotificationFilter.PKG_WHATSAPP, "Sari")
        fakeClockMs = 2_000L
        val id1 = repo.recordOutgoingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Sari",
            text = "Baik",
            status = DeliveryStatus.SENT,
            contactKeyOverride = contactKey
        )
        fakeClockMs = 3_000L
        val id2 = repo.recordOutgoingMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Sari",
            text = "Baik",
            status = DeliveryStatus.SENT,
            contactKeyOverride = contactKey
        )
        assertTrue(id1 > 0L)
        assertTrue(id2 > 0L)

        val sentCount = repo.messagesForContact(contactKey).first()
            .count { it.deliveryStatus == DeliveryStatus.SENT.name }
        assertEquals(2, sentCount)
    }

    @Test
    fun openWhatsAppWithoutPhone_launchesActionSendThenClipboardHasDraft() {
        registerFakeWhatsAppLauncher(ChatNotificationFilter.PKG_WHATSAPP)
        // Make sure ACTION_SEND resolves to WhatsApp too
        val spm = shadowOf(context.packageManager)
        val shareComponent = ComponentName(
            ChatNotificationFilter.PKG_WHATSAPP,
            "${ChatNotificationFilter.PKG_WHATSAPP}.ShareActivity"
        )
        spm.addActivityIfNotPresent(shareComponent)
        val shareFilter = IntentFilter(Intent.ACTION_SEND).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addDataType("text/plain")
        }
        spm.addIntentFilterForActivity(shareComponent, shareFilter)

        val draft = "Halo, berkas sudah saya kirim"
        val copied = WhatsAppLaunchHelper.copyToClipboard(context, draft)
        assertTrue(copied)

        val opened = WhatsAppLaunchHelper.openWhatsApp(
            context = context,
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            phoneNumber = null,
            text = draft
        )
        assertTrue(opened)

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(draft, clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        val started = shadowOf(context).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_SEND, started.action)
        assertEquals("text/plain", started.type)
        assertEquals(ChatNotificationFilter.PKG_WHATSAPP, started.`package`)
        assertEquals(draft, started.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun clearComposerText_resetsPreservedFailedStateExplicitly() {
        val vm = MainViewModel(context)
        vm.updateComposerText("Draf gagal kirim")
        assertEquals("Draf gagal kirim", vm.composerState.value.text)

        vm.clearComposerText()
        assertEquals("", vm.composerState.value.text)
        assertNull(vm.composerState.value.sendFailedMessage)
        assertNull(vm.composerState.value.sendFailedRecipientName)
        assertFalse(vm.composerState.value.isSending)
    }
}
