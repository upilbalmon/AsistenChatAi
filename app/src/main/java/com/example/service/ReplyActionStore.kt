package com.example.service

import android.app.Notification
import com.example.data.ChatRepository
import java.util.concurrent.ConcurrentHashMap

data class StoredReplyAction(
    val action: Notification.Action,
    val capturedAtMs: Long,
    val phoneNumber: String? = null
)

/**
 * Menyimpan aksi balas cepat (RemoteInput) dan petunjuk nomor telepon terakhir
 * per kontak di memori agar pengguna dapat mengirim balasan secara manual.
 */
class ReplyActionStore(
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val actionsByContact = ConcurrentHashMap<String, StoredReplyAction>()
    private val phoneByContact = ConcurrentHashMap<String, String>()

    @Synchronized
    fun put(
        packageName: String,
        senderName: String,
        action: Notification.Action,
        phoneNumber: String? = null,
        contactIdentity: String? = null,
        notificationTimestampMs: Long = 0L
    ): Boolean {
        val key = ChatRepository.buildContactKey(packageName, senderName, contactIdentity)
        val cleanPhone = WhatsAppLaunchHelper.extractPhoneNumber(phoneNumber)
            ?: WhatsAppLaunchHelper.extractPhoneNumber(senderName)
        val effectiveTimestamp = if (notificationTimestampMs > 0L) notificationTimestampMs else clock()

        val existing = actionsByContact[key]
        if (existing != null && effectiveTimestamp < existing.capturedAtMs) {
            if (!cleanPhone.isNullOrBlank() && phoneByContact[key].isNullOrBlank()) {
                phoneByContact[key] = cleanPhone
            }
            return false
        }

        if (!cleanPhone.isNullOrBlank()) {
            phoneByContact[key] = cleanPhone
        }
        actionsByContact[key] = StoredReplyAction(
            action = action,
            capturedAtMs = effectiveTimestamp,
            phoneNumber = cleanPhone ?: phoneByContact[key]
        )
        return true
    }

    fun get(contactKey: String): StoredReplyAction? = actionsByContact[contactKey]

    fun getPhoneNumber(contactKey: String, senderNameFallback: String): String? {
        return phoneByContact[contactKey]
            ?: actionsByContact[contactKey]?.phoneNumber
            ?: WhatsAppLaunchHelper.extractPhoneNumber(senderNameFallback)
    }

    fun remove(contactKey: String) {
        actionsByContact.remove(contactKey)
        phoneByContact.remove(contactKey)
    }

    fun clear() {
        actionsByContact.clear()
        phoneByContact.clear()
    }
}
