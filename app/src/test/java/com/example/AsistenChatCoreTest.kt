package com.example

import com.example.data.ChatMessageEntity
import com.example.data.ChatRepository
import com.example.model.AiLanguage
import com.example.model.AiLengthChange
import com.example.model.AiTone
import com.example.model.AiWritingAction
import com.example.model.AppSettings
import com.example.model.DeliveryStatus
import com.example.service.AiAssistantService
import com.example.service.ChatNotificationFilter
import com.example.service.IncomingPersonalMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AsistenChatCoreTest {

    @Test
    fun personalMessage_fromEnabledWhatsApp_isStored() {
        val settings = AppSettings(waPersonalEnabled = true, waBusinessEnabled = false)
        val msg = IncomingPersonalMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Andi (2 pesan)",
            messageText = "Halo, jadi ketemu jam 4?",
            isGroupConversation = false,
            isSummaryNotification = false
        )
        assertTrue(ChatNotificationFilter.shouldStore(msg, settings))
        assertEquals("Andi", ChatNotificationFilter.cleanSenderName(msg.senderName))
    }

    @Test
    fun groupMessage_isAlwaysIgnored() {
        val settings = AppSettings(waPersonalEnabled = true, waBusinessEnabled = true)
        val groupMsg = IncomingPersonalMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Budi",
            messageText = "Besok rapat ya",
            isGroupConversation = true,
            isSummaryNotification = false
        )
        assertFalse(ChatNotificationFilter.shouldStore(groupMsg, settings))
        assertTrue(ChatNotificationFilter.looksLikeGroupTitle("Budi", "Grup Kantor"))
        assertFalse(ChatNotificationFilter.looksLikeGroupTitle("Budi (3 pesan)", "Budi"))
    }

    @Test
    fun disabledApp_isCompletelyIgnored() {
        val waOnly = AppSettings(waPersonalEnabled = true, waBusinessEnabled = false)
        val wabMsg = IncomingPersonalMessage(
            packageName = ChatNotificationFilter.PKG_WHATSAPP_BUSINESS,
            senderName = "Sari",
            messageText = "Terima kasih",
            isGroupConversation = false,
            isSummaryNotification = false
        )
        assertFalse(ChatNotificationFilter.shouldStore(wabMsg, waOnly))
    }

    @Test
    fun buildThreads_groupsPerContact_andSortsNewestFirst() {
        val msgs = listOf(
            ChatMessageEntity(
                id = 1,
                contactKey = ChatRepository.buildContactKey(ChatNotificationFilter.PKG_WHATSAPP, "Andi"),
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                text = "Pesan lama",
                isOutgoing = false,
                isRead = false,
                deliveryStatus = DeliveryStatus.RECEIVED.name,
                timestamp = 1_000L,
                dedupeKey = "k1"
            ),
            ChatMessageEntity(
                id = 2,
                contactKey = ChatRepository.buildContactKey(ChatNotificationFilter.PKG_WHATSAPP_BUSINESS, "Budi"),
                packageName = ChatNotificationFilter.PKG_WHATSAPP_BUSINESS,
                senderName = "Budi",
                text = "Pesan terbaru",
                isOutgoing = false,
                isRead = false,
                deliveryStatus = DeliveryStatus.RECEIVED.name,
                timestamp = 5_000L,
                dedupeKey = "k2"
            ),
            ChatMessageEntity(
                id = 3,
                contactKey = ChatRepository.buildContactKey(ChatNotificationFilter.PKG_WHATSAPP, "Andi"),
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                text = "Belum terkirim nih",
                isOutgoing = true,
                isRead = true,
                deliveryStatus = DeliveryStatus.FAILED.name,
                timestamp = 3_000L,
                dedupeKey = "k3"
            )
        )

        val threads = ChatRepository.buildThreads(msgs)
        assertEquals(2, threads.size)
        assertEquals("Budi", threads[0].senderName)
        assertEquals("WA Bisnis", threads[0].appShortLabel)
        assertEquals(1, threads[0].unreadCount)

        assertEquals("Andi", threads[1].senderName)
        assertEquals("WA", threads[1].appShortLabel)
        assertEquals(DeliveryStatus.FAILED, threads[1].lastMessageStatus)
        assertEquals(1, threads[1].unreadCount)
    }

    @Test
    fun dedupeKey_preventsDuplicateIncomingSameTimestamp() {
        val k1 = ChatRepository.buildDedupeKey(
            isOutgoing = false,
            text = "Halo   apa kabar",
            sourceTimestampMs = 12345L,
            fallbackTimestampMs = 12345L
        )
        val k2 = ChatRepository.buildDedupeKey(
            isOutgoing = false,
            text = "halo apa kabar",
            sourceTimestampMs = 12345L,
            fallbackTimestampMs = 12345L
        )
        val k3 = ChatRepository.buildDedupeKey(
            isOutgoing = false,
            text = "halo apa kabar",
            sourceTimestampMs = 99999L,
            fallbackTimestampMs = 99999L
        )
        assertEquals(k1, k2)
        assertNotEquals(k1, k3)
    }

    @Test
    fun aiUserPrompt_limitsContextToLastTenMessages() {
        val messages = (1..15).map { idx ->
            ChatMessageEntity(
                id = idx.toLong(),
                contactKey = "k",
                packageName = ChatNotificationFilter.PKG_WHATSAPP,
                senderName = "Andi",
                text = "MSG_$idx",
                isOutgoing = idx % 2 == 0,
                timestamp = idx * 1000L,
                dedupeKey = "d$idx"
            )
        }
        val prompt = AiAssistantService.buildUserPrompt(
            action = AiWritingAction.GenerateReply,
            contactName = "Andi",
            contextMessages = messages,
            composerText = "bilang nanti sore"
        )
        assertFalse(prompt.contains("MSG_1\n"))
        assertFalse(prompt.contains("MSG_5\n"))
        assertTrue(prompt.contains("MSG_6"))
        assertTrue(prompt.contains("MSG_15"))
        assertTrue(prompt.contains("bilang nanti sore"))
    }

    @Test
    fun aiSystemPrompt_forAllSixActions_forbidsInventingFacts() {
        val actions = listOf(
            AiWritingAction.GenerateReply,
            AiWritingAction.GenerateFromPoints,
            AiWritingAction.Proofread,
            AiWritingAction.Improve,
            AiWritingAction.ChangeTone(AiTone.FORMAL),
            AiWritingAction.ChangeLength(AiLengthChange.SHORTER),
            AiWritingAction.Translate(AiLanguage.ENGLISH)
        )
        actions.forEach { action ->
            val sys = AiAssistantService.buildSystemPrompt(action)
            assertTrue("Missing no-hallucination rule for $action", sys.contains("JANGAN menambah fakta"))
            assertTrue("Missing 10-message cap rule for $action", sys.contains("10 pesan terakhir"))
        }
    }

    @Test
    fun normalizePhoneForWhatsApp_convertsLeadingZeroAndStripsFormatting() {
        assertEquals(
            "6281234567890",
            com.example.service.WhatsAppLaunchHelper.normalizePhoneForWhatsApp("0812-3456-7890")
        )
        assertEquals(
            "6281234567890",
            com.example.service.WhatsAppLaunchHelper.normalizePhoneForWhatsApp(" +62 (812) 3456.7890 ")
        )
        assertEquals(
            "6281234567890",
            com.example.service.WhatsAppLaunchHelper.normalizePhoneForWhatsApp("0062 812 3456 7890")
        )
        assertEquals(
            null,
            com.example.service.WhatsAppLaunchHelper.normalizePhoneForWhatsApp("12345")
        )
        assertEquals(
            null,
            com.example.service.WhatsAppLaunchHelper.normalizePhoneForWhatsApp("Budi Santoso")
        )
    }

    @Test
    fun buildWaMeUrlString_encodesSpacesAndSpecialChars() {
        assertEquals(
            "https://wa.me/6281234567890",
            com.example.service.WhatsAppLaunchHelper.buildWaMeUrlString("6281234567890", "   ")
        )
        assertEquals(
            "https://wa.me/6281234567890?text=Halo%20kak%2C%20apa%20kabar%3F",
            com.example.service.WhatsAppLaunchHelper.buildWaMeUrlString("6281234567890", "Halo kak, apa kabar?")
        )
    }

    @Test
    fun aiUserPrompt_generateFromPoints_includesPointsAndRecipient() {
        val prompt = AiAssistantService.buildUserPrompt(
            action = AiWritingAction.GenerateFromPoints,
            contactName = "Budi",
            contextMessages = emptyList(),
            composerText = "- konfirmasi jadwal\n- jam 3 sore"
        )
        assertTrue(prompt.contains("Budi"))
        assertTrue(prompt.contains("konfirmasi jadwal"))
        assertTrue(prompt.contains("jam 3 sore"))
    }

    @Test
    fun aiPrompts_defaultCsKonterServisStyleAndIndonesianOnlyForRegionalMessages() {
        listOf(AiWritingAction.GenerateReply, AiWritingAction.GenerateFromPoints).forEach { action ->
            val sys = AiAssistantService.buildSystemPrompt(action)
            assertTrue(sys.contains("CS konter servis"))
            assertTrue(sys.contains("ramah dan sopan"))
            assertTrue(sys.contains("\"Kak\""))
            assertTrue(sys.contains("2-4 kalimat"))
            assertTrue(sys.contains("laporan"))
            assertTrue(sys.contains("bahasa Indonesia saja"))
            assertTrue(sys.contains("bahasa daerah atau slang"))
            assertTrue(sys.contains("menu Terjemahkan"))
        }

        val javaneseMsg = ChatMessageEntity(
            id = 1L,
            contactKey = "k",
            packageName = ChatNotificationFilter.PKG_WHATSAPP,
            senderName = "Mas Joko",
            text = "pun dadi dereng mas?",
            isOutgoing = false,
            timestamp = 1_000L,
            dedupeKey = "j1"
        )
        val userPrompt = AiAssistantService.buildUserPrompt(
            action = AiWritingAction.GenerateReply,
            contactName = "Mas Joko",
            contextMessages = listOf(javaneseMsg),
            composerText = ""
        )
        assertTrue(userPrompt.contains("pun dadi dereng mas?"))
        assertTrue(userPrompt.contains("bahasa Indonesia saja"))
        assertTrue(userPrompt.contains("CS konter servis"))
    }

    @Test
    fun aiPrompts_prioritizeActiveProfileAndPreserveLanguageForProofreadAndImprove() {
        val profile = com.example.model.ReplyProfile(
            id = "formal-toko",
            fileName = "formal-toko.md",
            name = "Formal Toko",
            triggers = listOf("servis"),
            styleText = "Gunakan sapaan Pak/Bu dengan bahasa baku.",
            questions = listOf(com.example.model.ProfileQuestion(1, "Status?", listOf("Selesai"))),
            rulesText = "- Jangan menjanjikan diskon."
            ,
            rawMarkdown = "---\nname: Formal Toko\npemicu: servis\n---\n# Gaya\nGunakan sapaan Pak/Bu.\n# Pertanyaan\n1. Status? | Selesai\n# Aturan\n- Jangan menjanjikan diskon.\n"
        )
        val sysWithProfile = AiAssistantService.buildSystemPrompt(
            action = AiWritingAction.GenerateReply,
            activeProfile = profile
        )
        assertTrue(sysWithProfile.contains("utamakan gaya dari profil aktif"))
        assertTrue(sysWithProfile.contains("TETAP gunakan sapaan pilihan pengguna"))
        assertTrue(sysWithProfile.contains("tanpa menyebut label pertanyaan"))
        assertTrue(sysWithProfile.contains("urutkan sewajarnya"))

        val userWithAnswers = AiAssistantService.buildUserPrompt(
            action = AiWritingAction.GenerateReply,
            contactName = "Andi",
            contextMessages = emptyList(),
            composerText = "",
            activeProfile = profile,
            profileAnswers = mapOf(1 to "Selesai")
        )
        assertTrue(userWithAnswers.contains("tanpa menyebut label pertanyaan"))
        assertTrue(userWithAnswers.contains("urutkan sewajarnya"))
        assertTrue(userWithAnswers.contains("Jangan menambah fakta"))

        listOf(AiWritingAction.Proofread, AiWritingAction.Improve).forEach { action ->
            val sys = AiAssistantService.buildSystemPrompt(action)
            assertTrue("Expected language preservation for $action", sys.contains("mempertahankan bahasa asli penulis"))
        }
    }
}
