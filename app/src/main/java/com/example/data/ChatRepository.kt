package com.example.data

import com.example.model.DeliveryStatus
import com.example.service.ChatNotificationFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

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

data class RecordedMessageResult(
    val rowId: Long,
    val contactKey: String
)

class ChatRepository(
    private val dao: ChatMessageDao,
    private val aliasDao: ContactAliasDao? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val runInTransaction: suspend (suspend () -> Unit) -> Unit = { block -> block() },
    private val isSplitRepairDone: () -> Boolean = { false },
    private val markSplitRepairDone: () -> Unit = {},
    private val onContactMerged: ((oldKey: String, targetKey: String) -> Unit)? = null
) {
    private val lastPruneMs = AtomicLong(0L)
    private val splitRepairCompleted = AtomicBoolean(false)
    private val contactMutex = Mutex()
    private val failedWriteMutex = Mutex()
    private val mergedKeyRedirects = ConcurrentHashMap<String, String>()
    private val fallbackAliases = mutableListOf<ContactAliasEntity>()

    private val _mergedContactEvents = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 32)
    val mergedContactEvents: SharedFlow<Pair<String, String>> = _mergedContactEvents.asSharedFlow()

    val allMessages: Flow<List<ChatMessageEntity>> = dao.getAllMessages()

    val threads: Flow<List<ChatThread>> = allMessages.map { messages ->
        buildThreads(messages)
    }

    fun messagesForContact(contactKey: String): Flow<List<ChatMessageEntity>> =
        dao.getMessagesForContact(resolveRedirect(contactKey))

    suspend fun getLastMessagesForAiContext(contactKey: String): List<ChatMessageEntity> {
        return dao.getRecentMessagesForContact(resolveRedirect(contactKey), AI_CONTEXT_MESSAGE_LIMIT)
            .sortedWith(compareBy({ it.timestamp }, { it.id }))
    }

    /**
     * Memperbaiki ruang chat yang sudah terlanjur terpecah (misalnya satu ruang memakai nama
     * dan satu ruang lain memakai ID untuk pengirim & paket yang sama) sekali saja.
     */
    suspend fun repairSplitConversationsIfNeeded() {
        contactMutex.withLock {
            ensureSplitConversationsRepairedLocked()
        }
    }

    /**
     * Menentukan contactKey kanonis untuk pengirim (termasuk pencarian alias dan penggabungan jika perlu)
     * tanpa menulis pesan.
     */
    suspend fun resolveContactKey(
        packageName: String,
        senderName: String,
        contactIdentity: String? = null
    ): String {
        val cleanSender = ChatNotificationFilter.cleanSenderName(senderName)
        if (cleanSender.isEmpty()) return buildContactKey(packageName, senderName, contactIdentity)
        return contactMutex.withLock {
            ensureSplitConversationsRepairedLocked()
            resolveAndMergeContactKeyLocked(packageName, cleanSender, contactIdentity)
        }
    }

    /**
     * Menyimpan pesan masuk pribadi dengan deduplikasi unik per kontak dan resolusi alias.
     * Mengembalikan rowId baru (> 0) jika tersimpan, atau -1L jika duplikat/kosong.
     */
    suspend fun recordIncomingMessage(
        packageName: String,
        senderName: String,
        text: String,
        sourceTimestampMs: Long = 0L,
        contactIdentity: String? = null
    ): Long {
        return recordIncomingMessageWithResult(
            packageName = packageName,
            senderName = senderName,
            text = text,
            sourceTimestampMs = sourceTimestampMs,
            contactIdentity = contactIdentity
        ).rowId
    }

    suspend fun recordIncomingMessageWithResult(
        packageName: String,
        senderName: String,
        text: String,
        sourceTimestampMs: Long = 0L,
        contactIdentity: String? = null
    ): RecordedMessageResult {
        val cleanSender = ChatNotificationFilter.cleanSenderName(senderName)
        val cleanText = text.trim()
        if (cleanSender.isEmpty() || cleanText.isEmpty()) {
            return RecordedMessageResult(
                rowId = -1L,
                contactKey = buildContactKey(packageName, cleanSender, contactIdentity)
            )
        }

        maybePruneOldMessages()

        val now = clock()
        val effectiveTs = if (sourceTimestampMs > 0L) sourceTimestampMs else now

        return contactMutex.withLock {
            ensureSplitConversationsRepairedLocked()
            val contactKey = resolveAndMergeContactKeyLocked(packageName, cleanSender, contactIdentity)

            val dedupeKey = buildDedupeKey(
                isOutgoing = false,
                text = cleanText,
                sourceTimestampMs = sourceTimestampMs,
                fallbackTimestampMs = effectiveTs
            )

            val rowId = dao.insertIgnore(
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
            RecordedMessageResult(rowId = rowId, contactKey = contactKey)
        }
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

        val contactKey = contactMutex.withLock {
            ensureSplitConversationsRepairedLocked()
            val overrideKey = contactKeyOverride?.takeIf { it.isNotBlank() }?.let(::resolveRedirect)
            overrideKey ?: resolveAndMergeContactKeyLocked(packageName, cleanSender, contactIdentity)
        }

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

    private suspend fun ensureSplitConversationsRepairedLocked() {
        if (splitRepairCompleted.get()) return
        if (isSplitRepairDone()) {
            splitRepairCompleted.set(true)
            return
        }

        repairSplitConversationsLocked()
        splitRepairCompleted.set(true)
        markSplitRepairDone()
    }

    private suspend fun repairSplitConversationsLocked() {
        val allPairs = dao.getAllDistinctContactSenderPairs()
        if (allPairs.isEmpty()) return

        val now = clock()
        // 1. Pastikan seluruh ruang chat yang sudah ada tercatat di tabel alias
        for (pair in allPairs) {
            val idValue = extractIdentityFromContactKey(pair.contactKey)
            if (!idValue.isNullOrEmpty()) {
                upsertAliasLocked(
                    ContactAliasEntity(
                        packageName = pair.packageName,
                        aliasType = ALIAS_TYPE_ID,
                        aliasValue = idValue,
                        contactKey = pair.contactKey,
                        updatedAt = now
                    )
                )
            }
            val normName = normalizeSenderName(pair.senderName)
            if (normName.isNotEmpty()) {
                upsertAliasLocked(
                    ContactAliasEntity(
                        packageName = pair.packageName,
                        aliasType = ALIAS_TYPE_NAME,
                        aliasValue = normName,
                        contactKey = pair.contactKey,
                        updatedAt = now
                    )
                )
            }
        }

        // 2. Cari kelompok (paket, nama ternormalisasi) yang terpecah antara ruang tanpa ID & satu ruang ber-ID
        val groupedByPkgAndName = allPairs
            .mapNotNull { pair ->
                val norm = normalizeSenderName(pair.senderName)
                if (norm.isEmpty()) null else (pair.packageName to norm) to pair.contactKey
            }
            .groupBy({ it.first }, { it.second })

        for ((pkgAndName, rawKeys) in groupedByPkgAndName) {
            val (pkg, normName) = pkgAndName
            val aliasKeys = findAliasKeysLocked(pkg, ALIAS_TYPE_NAME, normName)
                .filter { it.startsWith("$pkg|") }
            val combinedKeys = (rawKeys + aliasKeys).distinct()

            val idKeys = combinedKeys.filter { isIdentityContactKey(it) }.distinct()
            val nameOnlyKeys = rawKeys.filter { !isIdentityContactKey(it) }.distinct()

            // Gabungkan HANYA jika ada tepat satu kandidat ID di paket & nama tersebut;
            // dua ID berbeda dengan nama sama tidak boleh digabung.
            if (idKeys.size == 1 && nameOnlyKeys.isNotEmpty()) {
                val targetKey = idKeys.single()
                for (oldKey in nameOnlyKeys) {
                    mergeContactThreadsLocked(oldKey, targetKey)
                }
            }
        }

        deleteOrphanedAliasesLocked()
    }

    private suspend fun resolveAndMergeContactKeyLocked(
        packageName: String,
        cleanSender: String,
        contactIdentity: String?
    ): String {
        val normName = normalizeSenderName(cleanSender)
        val cleanIdentity = normalizeContactIdentity(contactIdentity)
        val now = clock()

        if (cleanIdentity != null) {
            val existingById = findAliasKeysLocked(packageName, ALIAS_TYPE_ID, cleanIdentity)
                .filter { it.startsWith("$packageName|") }
            val targetKey = existingById.firstOrNull()
                ?: buildContactKey(packageName, cleanSender, cleanIdentity)

            if (normName.isNotEmpty()) {
                val candidates = gatherNameCandidatesLocked(packageName, cleanSender, normName)
                val competingIdKeys = candidates.filter { isIdentityContactKey(it) && it != targetKey }
                val nameOnlyKeys = candidates.filter { !isIdentityContactKey(it) }

                // Jika ada ruang chat tanpa ID untuk nama yang sama dan tidak bentrok dengan ID lain,
                // gabungkan seluruh riwayatnya walau kunci ID sudah berisi.
                if (competingIdKeys.isEmpty() && nameOnlyKeys.isNotEmpty()) {
                    for (oldKey in nameOnlyKeys) {
                        mergeContactThreadsLocked(oldKey, targetKey)
                    }
                }

                upsertAliasLocked(
                    ContactAliasEntity(
                        packageName = packageName,
                        aliasType = ALIAS_TYPE_NAME,
                        aliasValue = normName,
                        contactKey = targetKey,
                        updatedAt = now
                    )
                )
            }

            deleteOtherIdAliasesLocked(packageName, cleanIdentity, targetKey)
            upsertAliasLocked(
                ContactAliasEntity(
                    packageName = packageName,
                    aliasType = ALIAS_TYPE_ID,
                    aliasValue = cleanIdentity,
                    contactKey = targetKey,
                    updatedAt = now
                )
            )
            return targetKey
        }

        // Pesan tanpa ID: pakai ruang chat yang sudah ada untuk nama yang sama di paket yang sama
        // jika hanya ada tepat satu kandidat.
        if (normName.isNotEmpty()) {
            val candidates = gatherNameCandidatesLocked(packageName, cleanSender, normName)
            if (candidates.size == 1) {
                val uniqueKey = candidates.single()
                upsertAliasLocked(
                    ContactAliasEntity(
                        packageName = packageName,
                        aliasType = ALIAS_TYPE_NAME,
                        aliasValue = normName,
                        contactKey = uniqueKey,
                        updatedAt = now
                    )
                )
                return uniqueKey
            }
        }

        val fallbackKey = buildLegacyNameContactKey(packageName, cleanSender)
        if (normName.isNotEmpty()) {
            upsertAliasLocked(
                ContactAliasEntity(
                    packageName = packageName,
                    aliasType = ALIAS_TYPE_NAME,
                    aliasValue = normName,
                    contactKey = fallbackKey,
                    updatedAt = now
                )
            )
        }
        return fallbackKey
    }

    private suspend fun gatherNameCandidatesLocked(
        packageName: String,
        cleanSender: String,
        normName: String
    ): List<String> {
        val legacyKey = buildLegacyNameContactKey(packageName, cleanSender)
        val fromAliases = findAliasKeysLocked(packageName, ALIAS_TYPE_NAME, normName)
            .filter { it.startsWith("$packageName|") }
        val fromMessages = dao.getDistinctContactSenderPairs(packageName)
            .filter { pair ->
                normalizeSenderName(pair.senderName) == normName || pair.contactKey == legacyKey
            }
            .map { it.contactKey }
        return (fromAliases + fromMessages).distinct()
    }

    private suspend fun mergeContactThreadsLocked(oldKey: String, targetKey: String) {
        if (oldKey.isBlank() || targetKey.isBlank() || oldKey == targetKey) return

        val now = clock()
        runInTransaction {
            val oldMessages = dao.getMessagesForContactOnce(oldKey)
            val targetMessages = dao.getMessagesForContactOnce(targetKey).toMutableList()

            for (oldMsg in oldMessages) {
                val duplicate = targetMessages.firstOrNull { existing ->
                    isDuplicateMessage(oldMsg, existing)
                }
                if (duplicate != null) {
                    if (oldMsg.isRead && !duplicate.isRead) {
                        dao.markMessageReadById(duplicate.id)
                        val idx = targetMessages.indexOfFirst { it.id == duplicate.id }
                        if (idx >= 0) {
                            targetMessages[idx] = duplicate.copy(isRead = true)
                        }
                    }
                    dao.deleteMessageById(oldMsg.id)
                } else {
                    val moved = dao.updateContactKeyForMessage(oldMsg.id, targetKey)
                    if (moved > 0) {
                        targetMessages.add(oldMsg.copy(contactKey = targetKey))
                    } else {
                        dao.deleteMessageById(oldMsg.id)
                    }
                }
            }

            val oldAliases = getAliasesForContactLocked(oldKey)
            deleteAliasesForContactLocked(oldKey)
            for (alias in oldAliases) {
                if (alias.aliasType == ALIAS_TYPE_ID) {
                    deleteOtherIdAliasesLocked(alias.packageName, alias.aliasValue, targetKey)
                }
                upsertAliasLocked(alias.copy(contactKey = targetKey, updatedAt = now))
            }
        }

        mergedKeyRedirects[oldKey] = targetKey
        onContactMerged?.invoke(oldKey, targetKey)
        _mergedContactEvents.tryEmit(oldKey to targetKey)
    }

    private fun resolveRedirect(contactKey: String): String {
        var current = contactKey
        val visited = HashSet<String>(4)
        while (visited.add(current)) {
            val next = mergedKeyRedirects[current] ?: break
            current = next
        }
        return current
    }

    private suspend fun findAliasKeysLocked(
        packageName: String,
        aliasType: String,
        aliasValue: String
    ): List<String> {
        if (aliasDao != null) {
            return aliasDao.findContactKeys(packageName, aliasType, aliasValue)
        }
        return fallbackAliases
            .filter {
                it.packageName == packageName &&
                    it.aliasType == aliasType &&
                    it.aliasValue == aliasValue
            }
            .map { it.contactKey }
            .distinct()
    }

    private suspend fun getAliasesForContactLocked(contactKey: String): List<ContactAliasEntity> {
        if (aliasDao != null) {
            return aliasDao.getAliasesForContact(contactKey)
        }
        return fallbackAliases.filter { it.contactKey == contactKey }
    }

    private suspend fun upsertAliasLocked(alias: ContactAliasEntity) {
        if (aliasDao != null) {
            aliasDao.upsert(alias)
            return
        }
        fallbackAliases.removeAll {
            it.packageName == alias.packageName &&
                it.aliasType == alias.aliasType &&
                it.aliasValue == alias.aliasValue &&
                it.contactKey == alias.contactKey
        }
        fallbackAliases.add(alias)
    }

    private suspend fun deleteOtherIdAliasesLocked(
        packageName: String,
        idValue: String,
        keepContactKey: String
    ) {
        if (aliasDao != null) {
            aliasDao.deleteOtherAliasesForIdentity(packageName, ALIAS_TYPE_ID, idValue, keepContactKey)
            return
        }
        fallbackAliases.removeAll {
            it.packageName == packageName &&
                it.aliasType == ALIAS_TYPE_ID &&
                it.aliasValue == idValue &&
                it.contactKey != keepContactKey
        }
    }

    private suspend fun deleteAliasesForContactLocked(contactKey: String) {
        if (aliasDao != null) {
            aliasDao.deleteForContact(contactKey)
            return
        }
        fallbackAliases.removeAll { it.contactKey == contactKey }
    }

    private suspend fun deleteOrphanedAliasesLocked() {
        if (aliasDao != null) {
            aliasDao.deleteOrphanedAliases()
            return
        }
        val activeKeys = dao.getAllDistinctContactSenderPairs().map { it.contactKey }.toSet()
        fallbackAliases.removeAll { it.contactKey !in activeKeys }
    }

    suspend fun updateDeliveryStatus(messageId: Long, status: DeliveryStatus) {
        if (messageId > 0L) {
            dao.updateDeliveryStatus(messageId, status.name)
        }
    }

    suspend fun markContactRead(contactKey: String) {
        dao.markReadForContact(resolveRedirect(contactKey))
    }

    suspend fun deleteContact(contactKey: String) {
        contactMutex.withLock {
            val resolved = resolveRedirect(contactKey)
            dao.deleteForContact(resolved)
            deleteAliasesForContactLocked(resolved)
            if (resolved != contactKey) {
                dao.deleteForContact(contactKey)
                deleteAliasesForContactLocked(contactKey)
            }
        }
    }

    suspend fun deleteAll() {
        contactMutex.withLock {
            dao.deleteAll()
            if (aliasDao != null) {
                aliasDao.deleteAll()
            } else {
                fallbackAliases.clear()
            }
            mergedKeyRedirects.clear()
        }
    }

    suspend fun pruneOldMessages(nowMs: Long = clock()): Int {
        val cutoff = nowMs - RETENTION_WINDOW_MS
        lastPruneMs.set(nowMs)
        val removed = dao.deleteOlderThan(cutoff)
        if (removed > 0) {
            contactMutex.withLock {
                deleteOrphanedAliasesLocked()
            }
        }
        return removed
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
        const val ALIAS_TYPE_ID = "ID"
        const val ALIAS_TYPE_NAME = "NAME"

        fun normalizeContactIdentity(raw: String?): String? {
            val cleaned = raw?.trim()
                ?.replace(Regex("\\s+"), " ")
                ?.takeIf { it.isNotEmpty() }
                ?: return null
            return cleaned.lowercase().take(200)
        }

        fun normalizeSenderName(senderName: String): String {
            return ChatNotificationFilter.cleanSenderName(senderName)
                .lowercase()
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun isIdentityContactKey(contactKey: String): Boolean =
            contactKey.contains("|id:")

        fun extractIdentityFromContactKey(contactKey: String): String? {
            val idx = contactKey.indexOf("|id:")
            if (idx < 0) return null
            return contactKey.substring(idx + 4).takeIf { it.isNotEmpty() }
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
            val normalizedName = normalizeSenderName(senderName)
            return "$packageName|$normalizedName"
        }

        private fun normalizeForDedupe(text: String): String =
            text.lowercase().replace(Regex("\\s+"), " ").trim().take(240)

        internal fun isDuplicateMessage(a: ChatMessageEntity, b: ChatMessageEntity): Boolean {
            if (a.dedupeKey == b.dedupeKey) return true
            if (a.isOutgoing != b.isOutgoing) return false
            if (normalizeForDedupe(a.text) != normalizeForDedupe(b.text)) return false
            if (a.timestamp == b.timestamp) return true
            if (!a.isOutgoing) {
                val eitherFallbackBucket = a.dedupeKey.startsWith("IN|b") || b.dedupeKey.startsWith("IN|b")
                if (eitherFallbackBucket && abs(a.timestamp - b.timestamp) <= 60_000L) {
                    return true
                }
            } else {
                if (a.deliveryStatus == DeliveryStatus.FAILED.name &&
                    b.deliveryStatus == DeliveryStatus.FAILED.name
                ) {
                    return true
                }
            }
            return false
        }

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
