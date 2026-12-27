package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.BuildConfig
import com.example.model.AiProvider
import com.example.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppPreferencesRepository(
    context: Context,
    private val secureKeyStore: SecureKeyStore,
    private val fallbackApiKeyProvider: () -> String = { readBuildConfigGeminiKey() }
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val isKeystoreEncrypted: Boolean
        get() = secureKeyStore.isHardwareBackedAvailable

    private fun loadSettings(): AppSettings {
        val storedKey = SecureKeyStore.normalizeApiKey(secureKeyStore.getApiKey())
        val fallbackKey = if (storedKey.isEmpty()) resolveSafeFallbackKey() else ""
        val apiKey = storedKey.ifEmpty { fallbackKey }
        val detected = SecureKeyStore.resolveProvider(apiKey)
        val savedModel = prefs.getString(KEY_SELECTED_MODEL, null).orEmpty()
        val effectiveModel = if (savedModel.isNotBlank()) savedModel else detected.defaultFastModel

        val backupApiKey = SecureKeyStore.normalizeApiKey(secureKeyStore.getBackupApiKey())
        val backupProvider = SecureKeyStore.resolveProvider(backupApiKey)
        val savedBackupModel = prefs.getString(KEY_BACKUP_MODEL, null).orEmpty()
        val effectiveBackupModel = if (savedBackupModel.isNotBlank()) {
            savedBackupModel
        } else {
            backupProvider.defaultFastModel
        }

        val savedFavorites = prefs.getStringSet(KEY_FAVORITE_MODELS, emptySet())
            ?.toSet()
            .orEmpty()

        return AppSettings(
            apiKey = apiKey,
            detectedProvider = detected,
            selectedModel = effectiveModel,
            backupApiKey = backupApiKey,
            backupProvider = backupProvider,
            backupModel = effectiveBackupModel,
            waPersonalEnabled = prefs.getBoolean(KEY_WA_PERSONAL, true),
            waBusinessEnabled = prefs.getBoolean(KEY_WA_BUSINESS, true),
            favoriteModels = savedFavorites,
            devLogEnabled = prefs.getBoolean(KEY_DEV_LOG_ENABLED, false)
        )
    }

    fun saveApiConfig(rawKey: String, modelId: String) {
        val validation = SecureKeyStore.validateApiKeyFormat(rawKey)
        if (validation !is ApiKeyValidationResult.Valid) return
        val trimmedKey = validation.normalizedKey
        val provider = validation.provider
        val cleanModel = modelId.trim().ifBlank { provider.defaultFastModel }
        secureKeyStore.saveApiKey(trimmedKey)
        prefs.edit().putString(KEY_SELECTED_MODEL, cleanModel).apply()
        _settings.value = _settings.value.copy(
            apiKey = trimmedKey,
            detectedProvider = provider,
            selectedModel = cleanModel
        )
    }

    fun clearApiKey() {
        secureKeyStore.clearApiKey()
        prefs.edit().remove(KEY_SELECTED_MODEL).apply()
        _settings.value = _settings.value.copy(
            apiKey = "",
            detectedProvider = AiProvider.UNKNOWN,
            selectedModel = ""
        )
    }

    fun saveBackupApiConfig(rawKey: String, modelId: String) {
        val validation = SecureKeyStore.validateApiKeyFormat(rawKey)
        if (validation !is ApiKeyValidationResult.Valid) return
        val trimmedKey = validation.normalizedKey
        val provider = validation.provider
        if (provider == AiProvider.UNKNOWN) return
        val cleanModel = modelId.trim().ifBlank { provider.defaultFastModel }
        secureKeyStore.saveBackupApiKey(trimmedKey)
        prefs.edit().putString(KEY_BACKUP_MODEL, cleanModel).apply()
        _settings.value = _settings.value.copy(
            backupApiKey = trimmedKey,
            backupProvider = provider,
            backupModel = cleanModel
        )
    }

    fun clearBackupApiKey() {
        secureKeyStore.clearBackupApiKey()
        prefs.edit().remove(KEY_BACKUP_MODEL).apply()
        _settings.value = _settings.value.copy(
            backupApiKey = "",
            backupProvider = AiProvider.UNKNOWN,
            backupModel = ""
        )
    }

    fun setWaPersonalEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WA_PERSONAL, enabled).apply()
        _settings.value = _settings.value.copy(waPersonalEnabled = enabled)
    }

    fun setWaBusinessEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WA_BUSINESS, enabled).apply()
        _settings.value = _settings.value.copy(waBusinessEnabled = enabled)
    }

    fun setDevLogEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEV_LOG_ENABLED, enabled).apply()
        _settings.value = _settings.value.copy(devLogEnabled = enabled)
    }

    /**
     * Menambah atau menghapus status favorit model secara lokal & persisten.
     * Tidak mengubah API key utama/cadangan atau model terpilih.
     * @return true jika model kini berstatus Favorit, false jika dihapus dari favorit.
     */
    fun toggleFavoriteModel(provider: AiProvider, modelId: String): Boolean {
        if (provider == AiProvider.UNKNOWN) return false
        val cleanId = AiProviderDetector.normalizeModelId(modelId)
        if (!AiProviderDetector.isValidModelId(cleanId)) return false

        val storageKey = AiProviderDetector.favoriteStorageKey(provider, cleanId)
        val updated = HashSet(_settings.value.favoriteModels)
        val isNowFavorite = if (storageKey in updated) {
            updated.remove(storageKey)
            false
        } else {
            updated.add(storageKey)
            true
        }

        prefs.edit().putStringSet(KEY_FAVORITE_MODELS, HashSet(updated)).apply()
        _settings.value = _settings.value.copy(favoriteModels = updated.toSet())
        return isNowFavorite
    }

    private fun resolveSafeFallbackKey(): String {
        val candidate = runCatching { fallbackApiKeyProvider() }
            .getOrDefault("")
            .let(SecureKeyStore::normalizeApiKey)
        if (candidate.isEmpty() || isPlaceholderKey(candidate)) return ""
        return if (SecureKeyStore.validateApiKeyFormat(candidate).isValid) candidate else ""
    }

    companion object {
        private const val PREFS_NAME = "asistenchat_settings"
        private const val KEY_SELECTED_MODEL = "selected_model"
        private const val KEY_BACKUP_MODEL = "backup_selected_model"
        private const val KEY_WA_PERSONAL = "wa_personal_enabled"
        private const val KEY_WA_BUSINESS = "wa_business_enabled"
        private const val KEY_FAVORITE_MODELS = "favorite_models"
        private const val KEY_DEV_LOG_ENABLED = "dev_log_enabled"

        private fun readBuildConfigGeminiKey(): String = runCatching {
            val field = BuildConfig::class.java.getDeclaredField("GEMINI_API_KEY")
            (field.get(null) as? String)?.let(SecureKeyStore::normalizeApiKey).orEmpty()
        }.getOrDefault("")

        private fun isPlaceholderKey(key: String): Boolean {
            return key.equals("MY_GEMINI_API_KEY", ignoreCase = true) ||
                key.contains("YOUR_API_KEY", ignoreCase = true) ||
                key.equals("PLACEHOLDER", ignoreCase = true)
        }
    }
}
