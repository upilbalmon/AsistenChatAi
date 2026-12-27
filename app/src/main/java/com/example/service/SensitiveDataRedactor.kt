package com.example.service

/**
 * Menyamarkan data sensitif (kode SRV, IMEI, nomor telepon, dan nama kontak)
 * sebelum catatan pertanyaan disimpan secara lokal di perangkat.
 */
object SensitiveDataRedactor {

    const val TOKEN_SRV = "[KODE_SRV]"
    const val TOKEN_IMEI = "[IMEI]"
    const val TOKEN_PHONE = "[NO_HP]"
    const val TOKEN_CONTACT = "[KONTAK]"

    // Kode SRV konter servis (mis. SRV-1234, SRV12345, SRV/2026/001, #SRV-08, SRV 1234)
    private val SRV_ATTACHED_REGEX =
        Regex("(?i)(?<![a-z0-9])#?srv[-/_]?[a-z0-9]*\\d[a-z0-9\\-/_]*(?![a-z0-9])")
    private val SRV_SPACED_REGEX =
        Regex("(?i)(?<![a-z0-9])#?srv\\s+(?=[a-z0-9\\-/_]*\\d)[a-z0-9\\-/_]{2,20}(?![a-z0-9])")

    // IMEI berlabel atau 14-16 digit angka (dicek sebelum nomor HP agar 15 digit tidak tertangkap sebagai HP)
    private val IMEI_LABELED_REGEX =
        Regex("(?i)\\b(imei\\s*(?:1|2)?\\s*[:#=-]?\\s*)([0-9][0-9\\s-]{10,22}[0-9])\\b")
    private val IMEI_HYPHEN_REGEX =
        Regex("(?<![+\\d])\\d{2}[-\\s]\\d{6}[-\\s]\\d{6}[-\\s]\\d{1,2}(?!\\d)")
    private val IMEI_STANDALONE_REGEX =
        Regex("(?<![+\\d.])(?!08|628)\\d{14,16}(?![\\d.])")

    // Tautan WhatsApp dan nomor telepon lokal/internasional (menghindari harga Rp xxx.xxx atau jam/tanggal pendek)
    private val WA_ME_REGEX =
        Regex("(?i)\\b((?:https?://)?wa\\.me/)\\+?\\d{8,16}\\b")
    private val INTL_PHONE_REGEX =
        Regex("(?<!\\w)\\+\\d{1,3}(?:[\\s-]?\\d){7,14}(?!\\d)")
    private val LOCAL_PHONE_REGEX =
        Regex("(?<![\\w.])(?:08\\d{1,2}|628\\d{1,2}|\\(0\\d{2,4}\\)|0(?:2\\d|3\\d|4\\d|5\\d|6\\d|7\\d|9\\d))(?:[\\s-]?\\d{2,5}){2,4}(?!\\d)")
    private val BARE_MOBILE_DIGITS_REGEX =
        Regex("(?i)(?<!Rp\\s?)(?<![\\d.])8\\d{8,12}(?![\\d.])")

    private val GENERIC_NAME_WORDS = setOf(
        "pak", "bapak", "bu", "ibu", "mas", "mbak", "kak", "kakak",
        "bang", "abang", "om", "tante", "bos", "dok", "min", "admin",
        "cs", "servis", "service", "konter", "hp", "toko", "wa"
    )

    fun redact(rawText: String, contactName: String? = null): String {
        if (rawText.isBlank()) return rawText.trim()
        var text = rawText.trim()

        // 1. Kode SRV
        text = SRV_ATTACHED_REGEX.replace(text, TOKEN_SRV)
        text = SRV_SPACED_REGEX.replace(text, TOKEN_SRV)

        // 2. IMEI (sebelum nomor telepon)
        text = IMEI_LABELED_REGEX.replace(text) { match ->
            "${match.groupValues[1]}$TOKEN_IMEI"
        }
        text = IMEI_HYPHEN_REGEX.replace(text, TOKEN_IMEI)
        text = IMEI_STANDALONE_REGEX.replace(text, TOKEN_IMEI)

        // 3. Nomor telepon
        text = WA_ME_REGEX.replace(text) { match ->
            "${match.groupValues[1]}$TOKEN_PHONE"
        }
        text = INTL_PHONE_REGEX.replace(text, TOKEN_PHONE)
        text = LOCAL_PHONE_REGEX.replace(text, TOKEN_PHONE)
        text = BARE_MOBILE_DIGITS_REGEX.replace(text, TOKEN_PHONE)

        // 4. Nama kontak
        val cleanContact = ChatNotificationFilter.cleanSenderName(contactName.orEmpty())
        if (cleanContact.isNotEmpty()) {
            text = redactContactName(text, cleanContact)
        }

        return text
    }

    private fun redactContactName(text: String, cleanContact: String): String {
        var result = text
        val candidates = linkedSetOf<String>()

        // Utamakan nama lengkap lebih dulu (jika bukan sekadar sapaan generik)
        if (!GENERIC_NAME_WORDS.contains(cleanContact.lowercase())) {
            candidates.add(cleanContact)
        }

        // Juga pecah per kata untuk menyamarkan nama depan/belakang (mis. "Pak Hendra" -> "Hendra")
        cleanContact.split(Regex("[\\s,._-]+"))
            .map { it.trim() }
            .filter { token ->
                token.length >= 3 &&
                    token.any { it.isLetter() } &&
                    !GENERIC_NAME_WORDS.contains(token.lowercase())
            }
            .sortedByDescending { it.length }
            .forEach { candidates.add(it) }

        for (candidate in candidates) {
            val escaped = Regex.escape(candidate)
            val pattern = Regex("(?i)(?<![\\p{L}\\p{N}_])$escaped(?![\\p{L}\\p{N}_])")
            result = pattern.replace(result, TOKEN_CONTACT)
        }
        return result
    }
}
