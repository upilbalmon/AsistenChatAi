package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AiProviderDetector
import com.example.data.AppPreferencesRepository
import com.example.data.SecureKeyStore
import com.example.model.AiModelOption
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
class FavoriteModelsTest {

    private lateinit var context: Context
    private lateinit var keyStore: SecureKeyStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(SecureKeyStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("asistenchat_settings", Context.MODE_PRIVATE).edit().clear().commit()
        keyStore = SecureKeyStore(context)
    }

    private fun newRepo(): AppPreferencesRepository = AppPreferencesRepository(
        context = context,
        secureKeyStore = keyStore,
        fallbackApiKeyProvider = { "" }
    )

    @Test
    fun toggleFavoriteModel_persistsAcrossAppRestart_andDoesNotModifyKeysOrSelectedModel() {
        val primaryKey = "AIza" + "PrimaryTestKey1234567890"
        val backupKey = "sk-" + "BackupTestKey1234567890"

        val repo1 = newRepo()
        repo1.saveApiConfig(primaryKey, "gemini-2.5-flash")
        repo1.saveBackupApiConfig(backupKey, "gpt-4o-mini")

        // Favoritkan model
        val addedGemini = repo1.toggleFavoriteModel(AiProvider.GOOGLE_GEMINI, "gemini-2.5-pro")
        assertTrue(addedGemini)
        assertTrue(repo1.settings.value.isModelFavorite(AiProvider.GOOGLE_GEMINI, "gemini-2.5-pro"))

        // Prefix "models/" dinormalisasi otomatis
        val addedOpenAi = repo1.toggleFavoriteModel(AiProvider.OPENAI, "models/gpt-4.1-mini")
        assertTrue(addedOpenAi)
        assertTrue(repo1.settings.value.isModelFavorite(AiProvider.OPENAI, "gpt-4.1-mini"))

        // API key dan model terpilih tidak berubah sama sekali
        assertEquals(primaryKey, repo1.settings.value.apiKey)
        assertEquals("gemini-2.5-flash", repo1.settings.value.selectedModel)
        assertEquals(backupKey, repo1.settings.value.backupApiKey)
        assertEquals("gpt-4o-mini", repo1.settings.value.backupModel)

        // Simulasikan aplikasi dibuka ulang (instance repository baru)
        val repo2 = newRepo()
        assertEquals(setOf("gemini-2.5-pro"), repo2.settings.value.favoriteModelIdsFor(AiProvider.GOOGLE_GEMINI))
        assertEquals(setOf("gpt-4.1-mini"), repo2.settings.value.favoriteModelIdsFor(AiProvider.OPENAI))

        // Unfavoritkan salah satu model
        val afterUnfavorite = repo2.toggleFavoriteModel(AiProvider.GOOGLE_GEMINI, "gemini-2.5-pro")
        assertFalse(afterUnfavorite)
        assertFalse(repo2.settings.value.isModelFavorite(AiProvider.GOOGLE_GEMINI, "gemini-2.5-pro"))
        assertTrue(repo2.settings.value.isModelFavorite(AiProvider.OPENAI, "gpt-4.1-mini"))

        // Pastikan status unfavorit juga persisten setelah restart berikutnya
        val repo3 = newRepo()
        assertTrue(repo3.settings.value.favoriteModelIdsFor(AiProvider.GOOGLE_GEMINI).isEmpty())
        assertEquals(setOf("gpt-4.1-mini"), repo3.settings.value.favoriteModelIdsFor(AiProvider.OPENAI))
        assertEquals(primaryKey, repo3.settings.value.apiKey)
        assertEquals("gemini-2.5-flash", repo3.settings.value.selectedModel)
    }

    @Test
    fun toggleFavoriteModel_rejectsUnknownProviderAndInvalidModelId() {
        val repo = newRepo()
        assertFalse(repo.toggleFavoriteModel(AiProvider.UNKNOWN, "gemini-2.5-flash"))
        assertFalse(repo.toggleFavoriteModel(AiProvider.GOOGLE_GEMINI, "   "))
        assertFalse(repo.toggleFavoriteModel(AiProvider.GOOGLE_GEMINI, "bad model id!"))
        assertTrue(repo.settings.value.favoriteModels.isEmpty())
    }

    @Test
    fun mergeAndSortModelsWithFavorites_pinsFavoritesFirst_keepsScannedAndRestoresSavedFavorites() {
        val scanned = listOf(
            AiModelOption("gemini-2.5-flash", "gemini-2.5-flash", isRecommendedFast = true),
            AiModelOption("gemini-2.5-flash-lite", "gemini-2.5-flash-lite", isRecommendedFast = true),
            AiModelOption("gemini-2.5-pro", "gemini-2.5-pro", isRecommendedFast = false)
        )

        // Favorit mencakup satu model dari hasil scan dan satu model tersimpan dari scan sebelumnya
        val favorites = setOf("gemini-2.5-pro", "gemini-2.0-flash-thinking-exp")
        val merged = AiProviderDetector.mergeAndSortModelsWithFavorites(scanned, favorites)

        assertEquals(4, merged.size)
        // Dua model teratas adalah favorit
        assertEquals(
            setOf("gemini-2.5-pro", "gemini-2.0-flash-thinking-exp"),
            merged.take(2).map { it.id }.toSet()
        )
        // Model hasil scan non-favorit tetap ada dan berurutan
        assertEquals(
            listOf("gemini-2.5-flash", "gemini-2.5-flash-lite"),
            merged.drop(2).map { it.id }
        )

        // Saat di-unfavorit, model hasil scan tidak hilang dari daftar
        val afterUnfavorite = AiProviderDetector.mergeAndSortModelsWithFavorites(
            scanned,
            favorites - "gemini-2.5-pro"
        )
        assertTrue(afterUnfavorite.any { it.id == "gemini-2.5-pro" })
        assertEquals("gemini-2.0-flash-thinking-exp", afterUnfavorite.first().id)
    }
}
