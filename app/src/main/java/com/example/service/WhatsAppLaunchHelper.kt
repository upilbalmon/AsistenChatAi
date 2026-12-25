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

    fun buildOpenIntent(
        packageName: String,
        phoneNumber: String?,
        packageManager: PackageManager,
        text: String = ""
    ): Intent? {
        val cleanDigits = normalizePhoneForWhatsApp(phoneNumber)
        if (cleanDigits != null) {
            val url = buildWaMeUrlString(cleanDigits, text)
            val uri = Uri.parse(url)
            if (packageManager.getLaunchIntentForPackage(packageName) != null) {
                return Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage(packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            return Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        if (text.isBlank()) {
            return packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return null
    }

    fun openWhatsApp(
        context: Context,
        packageName: String,
        phoneNumber: String?,
        text: String = ""
    ): Boolean {
        val intent = buildOpenIntent(packageName, phoneNumber, context.packageManager, text) ?: return false
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
