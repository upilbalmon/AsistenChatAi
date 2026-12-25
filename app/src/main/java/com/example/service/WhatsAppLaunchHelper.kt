package com.example.service

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import java.net.URLEncoder

/**
 * Helper untuk merapikan nomor telepon, menyalin draf ke clipboard, dan membuka
 * WhatsApp/WhatsApp Business yang sesuai dengan tautan https://wa.me/.
 */
object WhatsAppLaunchHelper {
    private val PHONE_ONLY_REGEX = Regex("""^[+\d\s\-().]+$""")
    private val NON_DIGITS_REGEX = Regex("""\D+""")

    /**
     * Merapikan nomor telepon untuk tautan wa.me:
     * - Menghapus spasi, tanda hubung, titik, kurung, tanda plus, dan awalan tel:
     * - Mengubah awalan 00 menjadi tanpa 00, dan awalan 0 menjadi 62.
     * - Validasi panjang digit internasional (8..15 digit).
     */
    fun normalizePhoneForWhatsApp(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().removePrefix("tel:").removePrefix("TEL:").trim()
        if (cleaned.isEmpty() || !PHONE_ONLY_REGEX.matches(cleaned)) return null
        var digits = cleaned.replace(NON_DIGITS_REGEX, "")
        if (digits.startsWith("00")) {
            digits = digits.removePrefix("00")
        } else if (digits.startsWith("0")) {
            digits = "62${digits.substring(1)}"
        }
        return if (digits.length in 8..15) digits else null
    }

    fun extractPhoneNumber(raw: String?): String? = normalizePhoneForWhatsApp(raw)

    /**
     * Membangun string URL https://wa.me/<nomor>?text=<pesan ter-encode> (spasi sebagai %20).
     */
    fun buildWaMeUrlString(normalizedDigits: String, text: String = ""): String {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            return "https://wa.me/$normalizedDigits"
        }
        val encoded = URLEncoder.encode(cleanText, "UTF-8").replace("+", "%20")
        return "https://wa.me/$normalizedDigits?text=$encoded"
    }

    fun copyToClipboard(context: Context, text: String): Boolean {
        return runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false
            val clip = ClipData.newPlainText("Draf Asisten Chat", text)
            clipboard.setPrimaryClip(clip)
            true
        }.getOrDefault(false)
    }

    fun buildSendTextIntent(packageName: String, text: String): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text.trim())
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildLaunchAppIntent(packageName: String, packageManager: PackageManager): Intent? {
        return packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Daftar intent berurutan untuk membuka WhatsApp sesuai paket chat:
     * - Ada nomor: wa.me dengan parameter text berisi draf.
     * - Tanpa nomor + ada teks: ACTION_SEND (text/plain) ke paket WhatsApp agar tinggal memilih kontak;
     *   fallback ke launcher WhatsApp biasa jika ACTION_SEND gagal dijalankan.
     * - Tanpa nomor + tanpa teks: buka launcher WhatsApp biasa.
     */
    fun buildOpenIntentCandidates(
        packageName: String,
        phoneNumber: String?,
        packageManager: PackageManager,
        text: String = ""
    ): List<Intent> {
        val cleanText = text.trim()
        val cleanDigits = normalizePhoneForWhatsApp(phoneNumber)
        if (cleanDigits != null) {
            val url = buildWaMeUrlString(cleanDigits, cleanText)
            val uri = Uri.parse(url)
            val viewIntent = if (packageManager.getLaunchIntentForPackage(packageName) != null) {
                Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage(packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            return listOf(viewIntent)
        }
        val candidates = mutableListOf<Intent>()
        if (cleanText.isNotEmpty()) {
            candidates.add(buildSendTextIntent(packageName, cleanText))
        }
        buildLaunchAppIntent(packageName, packageManager)?.let { candidates.add(it) }
        return candidates
    }

    fun buildOpenIntent(
        packageName: String,
        phoneNumber: String?,
        packageManager: PackageManager,
        text: String = ""
    ): Intent? {
        return buildOpenIntentCandidates(packageName, phoneNumber, packageManager, text).firstOrNull()
    }

    fun openWhatsApp(
        context: Context,
        packageName: String,
        phoneNumber: String?,
        text: String = ""
    ): Boolean {
        val candidates = buildOpenIntentCandidates(packageName, phoneNumber, context.packageManager, text)
        for (intent in candidates) {
            val launched = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return true
        }
        return false
    }
}
