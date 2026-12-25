package com.example.service

import com.example.model.AppSettings

data class IncomingPersonalMessage(
    val packageName: String,
    val senderName: String,
    val messageText: String,
    val isGroupConversation: Boolean,
    val isSummaryNotification: Boolean,
    val isSelfSent: Boolean = false,
    val messageTimestamp: Long = 0L,
    val contactIdentity: String? = null
)

/**
 * Filter ketat sumber chat pribadi:
 * - Hanya menerima paket yang dipilih pengguna (WhatsApp dan/atau WhatsApp Business).
 * - Mengabaikan total percakapan grup (tidak pernah disimpan).
 * - Mengabaikan ringkasan sistem WhatsApp dan pesan milik sendiri.
 */
object ChatNotificationFilter {
    const val PKG_WHATSAPP = "com.whatsapp"
    const val PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b"

    private val UNREAD_SUFFIX_REGEX =
        Regex("\\s*\\(\\d+\\s+(?:new\\s+)?(?:messages?|pesan)\\)\\s*$", RegexOption.IGNORE_CASE)

    fun isPackageAllowed(packageName: String, settings: AppSettings): Boolean = when (packageName) {
        PKG_WHATSAPP -> settings.waPersonalEnabled
        PKG_WHATSAPP_BUSINESS -> settings.waBusinessEnabled
        else -> false
    }

    fun shouldStore(candidate: IncomingPersonalMessage, settings: AppSettings): Boolean {
        if (!isPackageAllowed(candidate.packageName, settings)) return false
        if (candidate.isSummaryNotification || candidate.isSelfSent) return false
        if (candidate.isGroupConversation) return false

        val cleanSender = cleanSenderName(candidate.senderName)
        val cleanText = candidate.messageText.trim()
        if (cleanSender.isEmpty() || cleanText.isEmpty()) return false
        if (isGenericSummaryText(cleanText)) return false

        return true
    }

    fun cleanSenderName(raw: String): String {
        return raw.trim()
            .replace(UNREAD_SUFFIX_REGEX, "")
            .trim()
    }

    /**
     * Deteksi konservatif untuk grup berdasarkan conversationTitle yang berbeda
     * dari judul pengirim, tanpa salah mendeteksi chat pribadi dengan counter "(2 pesan)".
     */
    fun looksLikeGroupTitle(title: String, conversationTitle: String?): Boolean {
        val cleanTitle = cleanSenderName(title)
        val cleanConversation = conversationTitle?.let { cleanSenderName(it) }.orEmpty()
        return cleanConversation.isNotBlank() &&
            !cleanConversation.equals(cleanTitle, ignoreCase = true)
    }

    fun isGenericSummaryText(text: String): Boolean {
        val lower = text.lowercase().trim()
        return Regex("^\\d+\\s+(new\\s+)?(messages?|pesan)(\\s+from|\\s+dari)?.*$").matches(lower) ||
            lower == "checking for new messages" ||
            lower == "memeriksa pesan baru" ||
            lower == "whatsapp web is currently active" ||
            lower == "whatsapp web sedang aktif" ||
            lower == "pesan ini telah dihapus" ||
            lower == "this message was deleted"
    }

    fun appLabelFor(packageName: String): String = when (packageName) {
        PKG_WHATSAPP -> "WhatsApp"
        PKG_WHATSAPP_BUSINESS -> "WhatsApp Business"
        else -> packageName
    }
}
