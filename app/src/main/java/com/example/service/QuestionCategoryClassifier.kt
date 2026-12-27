package com.example.service

/**
 * Mengelompokkan pertanyaan masuk menjadi jenis/kategori menggunakan aturan kata kunci lokal
 * tanpa memanggil AI.
 */
object QuestionCategoryClassifier {

    const val CATEGORY_STATUS = "Cek Status Servis"
    const val CATEGORY_PRICE = "Tanya Biaya / Harga"
    const val CATEGORY_SCHEDULE = "Jadwal & Pengambilan"
    const val CATEGORY_ISSUE = "Keluhan / Kerusakan"
    const val CATEGORY_WARRANTY = "Garansi & Risiko"
    const val CATEGORY_WORK = "Tugas & Revisi Kerja"
    const val CATEGORY_CONFIRMATION = "Konfirmasi & Pembatalan"
    const val CATEGORY_UNCATEGORIZED = "Tak terkategori"

    private data class CategoryRule(
        val category: String,
        val keywords: List<String>
    )

    private val RULES = listOf(
        CategoryRule(
            category = CATEGORY_STATUS,
            keywords = listOf(
                "sudah jadi", "sdh jadi", "udah jadi", "pun dadi", "dadi dereng",
                "sudah selesai", "sdh selesai", "udah selesai", "belum selesai",
                "belum jadi", "sudah dicek", "udah dicek", "sampai mana",
                "progres", "progress", "perkembangan", "gimana hp", "gmn hp",
                "hp saya gimana", "hp sy gmn", "unit saya gimana", "status servis",
                "cek status", "[kode_srv]", "kode srv"
            )
        ),
        CategoryRule(
            category = CATEGORY_PRICE,
            keywords = listOf(
                "biaya", "harga", "berapa", "brp", "ongkos", "tarif",
                "total", "bayar", "dp", "transfer", "tf", "estimasi biaya",
                "kena berapa", "mahal", "murah", "diskon"
            )
        ),
        CategoryRule(
            category = CATEGORY_SCHEDULE,
            keywords = listOf(
                "kapan", "jam berapa", "bisa diambil", "ambil", "pengambilan",
                "buka", "tutup", "hari ini", "besok", "lusa", "deadline",
                "tenggat", "jadwal", "antri", "estimasi", "lama"
            )
        ),
        CategoryRule(
            category = CATEGORY_ISSUE,
            keywords = listOf(
                "rusak", "mati", "matot", "eror", "error", "kendala", "masalah",
                "tidak bisa", "gak bisa", "ga bisa", "gabisa", "nggak bisa",
                "lemot", "panas", "retak", "pecah", "blank", "bootloop",
                "sinyal", "baterai", "batre", "lcd", "layar", "charger",
                "cas", "suara", "speaker", "mic", "kamera", "kena air", "keluhan"
            )
        ),
        CategoryRule(
            category = CATEGORY_WARRANTY,
            keywords = listOf(
                "garansi", "klaim", "data", "hilang", "backup", "risiko", "resiko", "aman"
            )
        ),
        CategoryRule(
            category = CATEGORY_WORK,
            keywords = listOf(
                "laporan", "revisi", "rapat", "meeting", "presentasi",
                "file", "dokumen", "izin", "cuti", "tugas"
            )
        ),
        CategoryRule(
            category = CATEGORY_CONFIRMATION,
            keywords = listOf(
                "batal", "cancel", "lanjutkan", "setuju", "konfirmasi", "deal", "booking"
            )
        )
    )

    fun classify(questionText: String): String {
        val normalized = questionText
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.isEmpty()) return CATEGORY_UNCATEGORIZED

        val withoutTimeQuestion = normalized
            .replace(Regex("(?<![a-z0-9])jam\\s+(?:berapa|brp)(?![a-z0-9])"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        for (rule in RULES) {
            val haystack = if (rule.category == CATEGORY_PRICE) withoutTimeQuestion else normalized
            if (rule.keywords.any { kw -> containsKeyword(haystack, kw) }) {
                return rule.category
            }
        }
        return CATEGORY_UNCATEGORIZED
    }

    private fun containsKeyword(text: String, keyword: String): Boolean {
        val escaped = Regex.escape(keyword)
        return Regex("(?<![a-z0-9])$escaped(?![a-z0-9])").containsMatchIn(text)
    }
}
