package com.example.model

enum class AiProvider(
    val id: String,
    val displayName: String,
    val shortName: String,
    val prefixHint: String,
    val defaultFastModel: String,
    val baseUrl: String
) {
    GOOGLE_GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        shortName = "Gemini",
        prefixHint = "AIza… / AQ.…",
        defaultFastModel = "gemini-2.5-flash",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta"
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        shortName = "OpenAI",
        prefixHint = "sk-proj-… / sk-…",
        defaultFastModel = "gpt-4o-mini",
        baseUrl = "https://api.openai.com/v1"
    ),
    GROQ(
        id = "groq",
        displayName = "Groq",
        shortName = "Groq",
        prefixHint = "gsk_…",
        defaultFastModel = "llama-3.3-70b-versatile",
        baseUrl = "https://api.groq.com/openai/v1"
    ),
    XAI_GROK(
        id = "xai",
        displayName = "xAI Grok",
        shortName = "Grok",
        prefixHint = "xai-…",
        defaultFastModel = "grok-3-mini-fast",
        baseUrl = "https://api.x.ai/v1"
    ),
    ANTHROPIC(
        id = "anthropic",
        displayName = "Anthropic Claude",
        shortName = "Claude",
        prefixHint = "sk-ant-…",
        defaultFastModel = "claude-haiku-4-5-20251001",
        baseUrl = "https://api.anthropic.com/v1"
    ),
    UNKNOWN(
        id = "unknown",
        displayName = "Tidak Dikenali",
        shortName = "—",
        prefixHint = "?",
        defaultFastModel = "",
        baseUrl = ""
    )
}

data class AiModelOption(
    val id: String,
    val displayName: String,
    val isRecommendedFast: Boolean = false
)

data class AppSettings(
    val apiKey: String = "",
    val detectedProvider: AiProvider = AiProvider.UNKNOWN,
    val selectedModel: String = "",
    val backupApiKey: String = "",
    val backupProvider: AiProvider = AiProvider.UNKNOWN,
    val backupModel: String = "",
    val waPersonalEnabled: Boolean = true,
    val waBusinessEnabled: Boolean = true,
    val favoriteModels: Set<String> = emptySet(),
    val devLogEnabled: Boolean = false
) {
    val isConfigured: Boolean
        get() = apiKey.isNotBlank() &&
            detectedProvider != AiProvider.UNKNOWN &&
            selectedModel.isNotBlank()

    val hasBackupConfigured: Boolean
        get() = backupApiKey.isNotBlank() &&
            backupProvider != AiProvider.UNKNOWN &&
            backupModel.isNotBlank()

    val hasAnyApiConfigured: Boolean
        get() = isConfigured || hasBackupConfigured

    val hasAnySourceEnabled: Boolean
        get() = waPersonalEnabled || waBusinessEnabled

    fun favoriteModelIdsFor(provider: AiProvider): Set<String> {
        if (provider == AiProvider.UNKNOWN) return emptySet()
        val prefix = "${provider.id}|"
        return favoriteModels.asSequence()
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix) }
            .filter { it.isNotBlank() }
            .toSet()
    }

    fun isModelFavorite(provider: AiProvider, modelId: String): Boolean {
        if (provider == AiProvider.UNKNOWN) return false
        val cleanId = modelId.trim().removePrefix("models/")
        return "${provider.id}|$cleanId" in favoriteModels
    }
}

enum class DeliveryStatus {
    RECEIVED,
    SENT,
    FAILED;

    companion object {
        fun fromString(raw: String?): DeliveryStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: RECEIVED
    }
}

enum class AiTone(val label: String, val instruction: String) {
    CASUAL("Santai", "Ubah nada menjadi santai, akrab, dan natural seperti chat sehari-hari tanpa terdengar kasar."),
    POLITE("Sopan", "Ubah nada menjadi sopan, hangat, dan ramah."),
    FORMAL("Formal", "Ubah nada menjadi formal, profesional, dan rapi menggunakan bahasa baku yang natural.")
}

enum class AiLengthChange(val label: String, val instruction: String) {
    SHORTER("Persingkat", "Persingkat teks agar lebih padat, ringkas, dan langsung ke inti tanpa menghilangkan makna utama."),
    LONGER("Perpanjang", "Perpanjang teks agar lebih lengkap, jelas, dan mengalir enak dibaca, tetapi tetap relevan tanpa menambah fakta baru.")
}

enum class AiLanguage(val label: String, val promptName: String) {
    ENGLISH("Inggris", "English"),
    INDONESIAN("Indonesia", "Indonesian"),
    JAPANESE("Jepang", "Japanese"),
    KOREAN("Korea", "Korean"),
    ARABIC("Arab", "Arabic"),
    MANDARIN("Mandarin", "Simplified Chinese"),
    JAVANESE("Jawa", "Javanese (natural & polite)"),
    SUNDANESE("Sunda", "Sundanese (natural & polite)"),
    SPANISH("Spanyol", "Spanish")
}

sealed interface AiWritingAction {
    val displayLabel: String
    val requiresComposerText: Boolean

    data object GenerateReply : AiWritingAction {
        override val displayLabel: String = "Buat balasan"
        override val requiresComposerText: Boolean = false
    }

    data object GenerateFromPoints : AiWritingAction {
        override val displayLabel: String = "Buat dari poin"
        override val requiresComposerText: Boolean = true
    }

    data object Proofread : AiWritingAction {
        override val displayLabel: String = "Rapikan"
        override val requiresComposerText: Boolean = true
    }

    data object Improve : AiWritingAction {
        override val displayLabel: String = "Sempurnakan"
        override val requiresComposerText: Boolean = true
    }

    data object PolishTemplateDraft : AiWritingAction {
        override val displayLabel: String = "Haluskan dengan AI"
        override val requiresComposerText: Boolean = true
    }

    data class ChangeTone(val tone: AiTone) : AiWritingAction {
        override val displayLabel: String = "Nada: ${tone.label}"
        override val requiresComposerText: Boolean = true
    }

    data class ChangeLength(val length: AiLengthChange) : AiWritingAction {
        override val displayLabel: String = length.label
        override val requiresComposerText: Boolean = true
    }

    data class Translate(val language: AiLanguage) : AiWritingAction {
        override val displayLabel: String = "Terjemah: ${language.label}"
        override val requiresComposerText: Boolean = true
    }
}
