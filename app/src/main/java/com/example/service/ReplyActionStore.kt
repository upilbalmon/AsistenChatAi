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
        notificationTimestampMs: Long = 0L,
        contactKeyOverride: String? = null
    ): Boolean {
        val key = contactKeyOverride?.takeIf { it.isNotBlank() }
            ?: ChatRepository.buildContactKey(packageName, senderName, contactIdentity)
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

    @Synchronized
    fun mergeContact(oldKey: String, targetKey: String) {
        if (oldKey.isBlank() || targetKey.isBlank() || oldKey == targetKey) return

        val oldPhone = phoneByContact.remove(oldKey)?.takeIf { it.isNotBlank() }
        val existingTargetPhone = phoneByContact[targetKey]?.takeIf { it.isNotBlank() }
        val resolvedPhone = existingTargetPhone ?: oldPhone
        if (!resolvedPhone.isNullOrBlank()) {
            phoneByContact[targetKey] = resolvedPhone
        }

        val oldAction = actionsByContact.remove(oldKey)
        if (oldAction != null) {
            val targetAction = actionsByContact[targetKey]
            val chosen = when {
                targetAction == null -> oldAction
                oldAction.capturedAtMs > targetAction.capturedAtMs -> oldAction
                else -> targetAction
            }
            val finalPhone = chosen.phoneNumber?.takeIf { it.isNotBlank() } ?: resolvedPhone
            actionsByContact[targetKey] = if (finalPhone != chosen.phoneNumber) {
                chosen.copy(phoneNumber = finalPhone)
            } else {
                chosen
            }
        } else if (!resolvedPhone.isNullOrBlank()) {
            val targetAction = actionsByContact[targetKey]
            if (targetAction != null && targetAction.phoneNumber.isNullOrBlank()) {
                actionsByContact[targetKey] = targetAction.copy(phoneNumber = resolvedPhone)
            }
        }
    }

    fun get(contactKey: String): StoredReplyAction? = actionsByContact[contactKey]

    fun getPhoneNumber(contactKey: String, senderNameFallback: String): String? {
        return phoneByContact[contactKey]
            ?: actionsByContact[contactKey]?.phoneNumber
            ?: WhatsAppLaunchHelper.extractPhoneNumber(senderNameFallback)
    }

    @Synchronized
    fun remove(contactKey: String) {
        actionsByContact.remove(contactKey)
        phoneByContact.remove(contactKey)
    }

    @Synchronized
    fun clear() {
        actionsByContact.clear()
        phoneByContact.clear()
    }
}
