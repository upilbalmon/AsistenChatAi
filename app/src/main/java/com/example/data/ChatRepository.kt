package com.example.data

import com.example.model.DeliveryStatus
import com.example.service.ChatNotificationFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

data class ChatThread(
    val contactKey: String,
    val packageName: String,
    val senderName: String,
    val appShortLabel: String,
    val isBusinessApp: Boolean,
    val lastMessageText: String,
    val lastMessageIsOutgoing: Boolean,
    val lastMessageStatus: DeliveryStatus,
    val lastTimestamp: Long,
    val unreadCount: Int,
    val messageCount: Int
)

class ChatRepository(
    private val dao: ChatMessageDao,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val lastPruneMs = AtomicLong(0L)
    private val failedWriteMutex = Mutex()

    val allMessages: Flow<List<ChatMessageEntity>> = dao.getAllMessages()

    val threads: Flow<List<ChatThread>> = allMessages.map { messages ->
        buildThreads(messages)
    }

    fun messagesForContact(contactKey: String): Flow<List<ChatMessageEntity>> =
        dao.getMessagesForContact(contactKey)

    suspend fun getLastMessagesForAiContext(contactKey: String): List<ChatMessageEntity> {
        return dao.getRecentMessagesForContact(contactKey, AI_CONTEXT_MESSAGE_LIMIT)
            .sortedWith(compareBy({ it.timestamp }, { it.id }))
    }

    /**
     * Menyimpan pesan masuk pribadi dengan deduplikasi unik per kontak.
     * Mengembalikan rowId baru (> 0) jika tersimpan, atau -1L jika duplikat/kosong.
     */
    suspend fun recordIncomingMessage(
        packageName: String,
        senderName: String,
        text: String,
        sourceTimestampMs: Long = 0L,
        contactIdentity: String? = null
    ): Long {
        val cleanSender = ChatNotificationFilter.cleanSenderName(senderName)
        val cleanText = text.trim()
        if (cleanSender.isEmpty() || cleanText.isEmpty()) return -1L

        maybePruneOldMessages()

        val now = clock()
        val effectiveTs = if (sourceTimestampMs > 0L) sourceTimestampMs else now
        val contactKey = buildContactKey(packageName, cleanSender, contactIdentity)
        val legacyKey = buildLegacyNameContactKey(packageName, cleanSender)

        // Jika sebelumnya riwayat tersimpan dengan kunci berbasis nama, migrasikan
        // secara aman ke kunci identitas stabil (shortcutId/person key) tanpa menghapus riwayat.
        if (contactKey != legacyKey) {
            migrateLegacyContactIfNeeded(legacyKey, contactKey)
        }

        val dedupeKey = buildDedupeKey(
            isOutgoing = false,
            text = cleanText,
            sourceTimestampMs = sourceTimestampMs,
            fallbackTimestampMs = effectiveTs
        )

        return dao.insertIgnore(
            ChatMessageEntity(
                contactKey = contactKey,
                packageName = packageName,
                senderName = cleanSender,
                text = cleanText.take(MAX_MESSAGE_CHARS),
                isOutgoing = false,
                isRead = false,
                deliveryStatus = DeliveryStatus.RECEIVED.name,
                timestamp = effectiveTs,
                dedupeKey = dedupeKey
            )
        )
    }

    /**
     * Menyimpan pesan keluar (sent atau failed). Pesan selalu dikirim manual oleh pengguna.
     * Gunakan [contactKeyOverride] dari thread aktif agar balasan tetap satu ruang chat
     * dengan riwayat berbasis shortcutId/person key maupun riwayat lama berbasis nama.
     */
    suspend fun recordOutgoingMessage(
        packageName: String,
        senderName: String,
        text: String,
        status: DeliveryStatus,
        timestamp: Long = clock(),
        contactIdentity: String? = null,
        contactKeyOverride: String? = null
    ): Long {
        val cleanSender = ChatNotificationFilter.cleanSenderName(senderName)
        val cleanText = text.trim()
        if (cleanSender.isEmpty() || cleanText.isEmpty()) return -1L

        maybePruneOldMessages()

        val contactKey = contactKeyOverride?.takeIf { it.isNotBlank() }
            ?: buildContactKey(packageName, cleanSender, contactIdentity)
        if (status == DeliveryStatus.FAILED) {
            return failedWriteMutex.withLock {
                val latest = dao.getRecentMessagesForContact(contactKey, 1).firstOrNull()
                val normalizedNew = normalizeForDedupe(cleanText)
                if (latest != null &&
                    latest.isOutgoing &&
                    latest.deliveryStatus == DeliveryStatus.FAILED.name &&
                    normalizeForDedupe(latest.text) == normalizedNew
                ) {
                    return@withLock -1L
                }
                val dedupeKey = buildDedupeKey(
                    isOutgoing = true,
                    text = cleanText,
                    sourceTimestampMs = timestamp,
                    fallbackTimestampMs = timestamp
                )
                dao.insertIgnore(
                    ChatMessageEntity(
                        contactKey = contactKey,
                        packageName = packageName,
                        senderName = cleanSender,
                        text = cleanText.take(MAX_MESSAGE_CHARS),
                        isOutgoing = true,
                        isRead = true,
                        deliveryStatus = status.name,
                        timestamp = timestamp,
                        dedupeKey = dedupeKey
                    )
                )
            }
        }
        val dedupeKey = buildDedupeKey(
            isOutgoing = true,
            text = cleanText,
            sourceTimestampMs = timestamp,
            fallbackTimestampMs = timestamp
        )
        return dao.insertIgnore(
            ChatMessageEntity(
                contactKey = contactKey,
                packageName = packageName,
                senderName = cleanSender,
                text = cleanText.take(MAX_MESSAGE_CHARS),
                isOutgoing = true,
                isRead = true,
                deliveryStatus = status.name,
                timestamp = timestamp,
                dedupeKey = dedupeKey
            )
        )
    }

    private suspend fun migrateLegacyContactIfNeeded(legacyKey: String, newKey: String) {
        if (legacyKey == newKey) return
        val existingOnNewKey = dao.countMessagesForContact(newKey)
        if (existingOnNewKey > 0) return
        val existingOnLegacyKey = dao.countMessagesForContact(legacyKey)
        if (existingOnLegacyKey > 0) {
            dao.migrateContactKeyIgnoreConflicts(legacyKey, newKey)
        }
    }

    suspend fun updateDeliveryStatus(messageId: Long, status: DeliveryStatus) {
        if (messageId > 0L) {
            dao.updateDeliveryStatus(messageId, status.name)
        }
    }

    suspend fun markContactRead(contactKey: String) {
        dao.markReadForContact(contactKey)
    }

    suspend fun deleteContact(contactKey: String) {
        dao.deleteForContact(contactKey)
    }

    suspend fun deleteAll() {
        dao.deleteAll()
    }

    suspend fun pruneOldMessages(nowMs: Long = clock()): Int {
        val cutoff = nowMs - RETENTION_WINDOW_MS
        lastPruneMs.set(nowMs)
        return dao.deleteOlderThan(cutoff)
    }

    private suspend fun maybePruneOldMessages() {
        val now = clock()
        val prev = lastPruneMs.get()
        if (now - prev >= PRUNE_INTERVAL_MS) {
            pruneOldMessages(now)
        }
    }

    companion object {
        const val AI_CONTEXT_MESSAGE_LIMIT = 10
        const val MAX_MESSAGE_CHARS = 4000
        const val RETENTION_DAYS = 30L
        const val RETENTION_WINDOW_MS = RETENTION_DAYS * 24L * 60L * 60L * 1000L
        private const val PRUNE_INTERVAL_MS = 60L * 60L * 1000L

        fun normalizeContactIdentity(raw: String?): String? {
            val cleaned = raw?.trim()
                ?.replace(Regex("\\s+"), " ")
                ?.takeIf { it.isNotEmpty() }
                ?: return null
            return cleaned.lowercase().take(200)
        }

        fun buildContactKey(
            packageName: String,
            senderName: String,
            contactIdentity: String? = null
        ): String {
            val cleanIdentity = normalizeContactIdentity(contactIdentity)
            if (cleanIdentity != null) {
                return "$packageName|id:$cleanIdentity"
            }
            return buildLegacyNameContactKey(packageName, senderName)
        }

        fun buildLegacyNameContactKey(packageName: String, senderName: String): String {
            val normalizedName = ChatNotificationFilter.cleanSenderName(senderName)
                .lowercase()
                .replace(Regex("\\s+"), " ")
                .trim()
            return "$packageName|$normalizedName"
        }

        private fun normalizeForDedupe(text: String): String =
            text.lowercase().replace(Regex("\\s+"), " ").trim().take(240)

        fun buildDedupeKey(
            isOutgoing: Boolean,
            text: String,
            sourceTimestampMs: Long,
            fallbackTimestampMs: Long
        ): String {
            val direction = if (isOutgoing) "OUT" else "IN"
            val normalizedText = normalizeForDedupe(text)
            val timePart = when {
                isOutgoing -> "o$fallbackTimestampMs"
                sourceTimestampMs > 0L -> "ts$sourceTimestampMs"
                else -> "b${fallbackTimestampMs / 60_000L}"
            }
            return "$direction|$timePart|$normalizedText"
        }

        fun buildThreads(messages: List<ChatMessageEntity>): List<ChatThread> {
            if (messages.isEmpty()) return emptyList()
            return messages.groupBy { it.contactKey }
                .map { (contactKey, contactMessages) ->
                    val sorted = contactMessages.sortedWith(compareBy({ it.timestamp }, { it.id }))
                    val latest = sorted.last()
                    val isBusiness = latest.packageName == ChatNotificationFilter.PKG_WHATSAPP_BUSINESS
                    val unread = sorted.count { !it.isOutgoing && !it.isRead }
                    ChatThread(
                        contactKey = contactKey,
                        packageName = latest.packageName,
                        senderName = latest.senderName,
                        appShortLabel = if (isBusiness) "WA Bisnis" else "WA",
                        isBusinessApp = isBusiness,
                        lastMessageText = latest.text.replace(Regex("\\s+"), " ").trim(),
                        lastMessageIsOutgoing = latest.isOutgoing,
                        lastMessageStatus = DeliveryStatus.fromString(latest.deliveryStatus),
                        lastTimestamp = latest.timestamp,
                        unreadCount = unread,
                        messageCount = sorted.size
                    )
                }
                .sortedByDescending { it.lastTimestamp }
        }
    }
}
