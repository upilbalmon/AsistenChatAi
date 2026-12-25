package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiKeyInvalidReason
import com.example.data.ApiKeyValidationResult
import com.example.data.AppPreferencesRepository
import com.example.data.SecureKeyStore
import com.example.model.AiProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApiKeyValidationTest {

    private lateinit var context: Context
    private lateinit var keyStore: SecureKeyStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(SecureKeyStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("asistenchat_settings", Context.MODE_PRIVATE).edit().clear().commit()
        keyStore = SecureKeyStore(context)
    }

    @Test
    fun validateApiKeyFormat_rejectsEmptyAndWhitespaceOnly() {
        val emptyResult = SecureKeyStore.validateApiKeyFormat("")
        assertTrue(emptyResult is ApiKeyValidationResult.Invalid)
        assertEquals(ApiKeyInvalidReason.EMPTY, (emptyResult as ApiKeyValidationResult.Invalid).reason)

        val spaceResult = SecureKeyStore.validateApiKeyFormat("   \t\n  ")
        assertTrue(spaceResult is ApiKeyValidationResult.Invalid)
        assertEquals(ApiKeyInvalidReason.EMPTY, (spaceResult as ApiKeyValidationResult.Invalid).reason)
    }

    @Test
    fun validateApiKeyFormat_acceptsTrimmedGeminiAqAndOtherValidPrefixes() {
        val aqDummy = "AQ." + "sample_Token-123456"
        val aqResult = SecureKeyStore.validateApiKeyFormat("  $aqDummy  ")
        assertTrue(aqResult is ApiKeyValidationResult.Valid)
        val validAq = aqResult as ApiKeyValidationResult.Valid
        assertEquals(aqDummy, validAq.normalizedKey)
        assertEquals(AiProvider.GOOGLE_GEMINI, validAq.provider)

        val validSamples = mapOf(
            ("AIza" + "demo12345678901234567890") to AiProvider.GOOGLE_GEMINI,
            ("sk-proj-" + "demo1234567890") to AiProvider.OPENAI,
            ("sk-" + "demo1234567890") to AiProvider.OPENAI,
            ("gsk_" + "demo1234567890") to AiProvider.GROQ,
            ("xai-" + "demo1234567890") to AiProvider.XAI_GROK,
            ("sk-ant-" + "demo1234567890") to AiProvider.ANTHROPIC
        )
        validSamples.forEach { (key, expectedProvider) ->
            val result = SecureKeyStore.validateApiKeyFormat(key)
            assertTrue("Expected valid for $expectedProvider", result is ApiKeyValidationResult.Valid)
            assertEquals(expectedProvider, (result as ApiKeyValidationResult.Valid).provider)
        }
    }

    @Test
    fun validateApiKeyFormat_rejectsInvalidFormatsWithoutEchoingKey() {
        val internalSpace = "AQ.part1 part2_123456"
        val spaceRes = SecureKeyStore.validateApiKeyFormat(internalSpace) as ApiKeyValidationResult.Invalid
        assertEquals(ApiKeyInvalidReason.CONTAINS_WHITESPACE, spaceRes.reason)
        assertFalse(spaceRes.message.contains("part1"))

        val badChars = "AQ.bad?key=secret_12345"
        val charRes = SecureKeyStore.validateApiKeyFormat(badChars) as ApiKeyValidationResult.Invalid
        assertEquals(ApiKeyInvalidReason.CONTAINS_INVALID_CHARS, charRes.reason)
        assertFalse(charRes.message.contains("secret"))

        val shortAq = "AQ.short"
        val shortRes = SecureKeyStore.validateApiKeyFormat(shortAq) as ApiKeyValidationResult.Invalid
        assertEquals(ApiKeyInvalidReason.TOO_SHORT, shortRes.reason)
        assertFalse(shortRes.message.contains("short"))

        val unknownPrefix = "zz_unknown_key_123456789"
        val unknownRes = SecureKeyStore.validateApiKeyFormat(unknownPrefix) as ApiKeyValidationResult.Invalid
        assertEquals(ApiKeyInvalidReason.UNRECOGNIZED_FORMAT, unknownRes.reason)
        assertFalse(unknownRes.message.contains("zz_unknown"))
    }

    @Test
    fun maskApiKey_fullyMasksAndNeverLeaksPrefixOrContent() {
        assertEquals("", SecureKeyStore.maskApiKey(""))
        assertEquals("", SecureKeyStore.maskApiKey("   "))

        val aqDummy = "AQ." + "SecretValue_987654321"
        val maskedAq = SecureKeyStore.maskApiKey(aqDummy)
        assertEquals(SecureKeyStore.FULL_MASK, maskedAq)
        assertFalse(maskedAq.contains("AQ"))
        assertFalse(maskedAq.contains("Secret"))
    }

    @Test
    fun secureKeyStore_saveReadClearPrimaryAndBackup() {
        val aqDummy = "AQ." + "StoredTest_12345678"
        val backupDummy = "gsk_" + "BackupTest_12345678"

        val saveOk = keyStore.saveValidatedApiKey("  $aqDummy  ")
        assertTrue(saveOk.isValid)
        assertEquals(aqDummy, keyStore.getApiKey())

        keyStore.saveBackupApiKey(backupDummy)
        assertEquals(backupDummy, keyStore.getBackupApiKey())

        val saveBad = keyStore.saveValidatedApiKey("bad key format")
        assertFalse(saveBad.isValid)
        assertEquals(aqDummy, keyStore.getApiKey())

        keyStore.clearApiKey()
        keyStore.clearBackupApiKey()
        assertEquals("", keyStore.getApiKey())
        assertEquals("", keyStore.getBackupApiKey())
    }

    @Test
    fun preferencesRepository_savesSourceTogglesAndPrimaryBackupKeys() {
        val storedAq = "AQ." + "StoredDummy_87654321"
        val backupKey = "sk-" + "BackupDummy_87654321"

        val repo = AppPreferencesRepository(
            context = context,
            secureKeyStore = keyStore,
            fallbackApiKeyProvider = { "" }
        )

        assertTrue(repo.settings.value.waPersonalEnabled)
        assertTrue(repo.settings.value.waBusinessEnabled)
        assertFalse(repo.settings.value.hasAnyApiConfigured)

        repo.setWaBusinessEnabled(false)
        assertTrue(repo.settings.value.waPersonalEnabled)
        assertFalse(repo.settings.value.waBusinessEnabled)

        repo.saveApiConfig("  $storedAq  ", "gemini-2.5-flash")
        assertTrue(repo.settings.value.isConfigured)
        assertEquals(AiProvider.GOOGLE_GEMINI, repo.settings.value.detectedProvider)
        assertEquals(storedAq, repo.settings.value.apiKey)

        repo.saveBackupApiConfig(backupKey, "gpt-4o-mini")
        assertTrue(repo.settings.value.hasBackupConfigured)
        assertEquals(AiProvider.OPENAI, repo.settings.value.backupProvider)
        assertEquals(backupKey, repo.settings.value.backupApiKey)

        repo.clearApiKey()
        assertFalse(repo.settings.value.isConfigured)
        assertTrue(repo.settings.value.hasBackupConfigured)
        assertTrue(repo.settings.value.hasAnyApiConfigured)
    }
}
