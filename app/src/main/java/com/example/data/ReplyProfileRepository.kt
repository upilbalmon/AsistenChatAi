package com.example.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import com.example.model.FetchedProfileFile
import com.example.model.ProfileSyncResult
import com.example.model.ReplyProfile
import com.example.model.ReplyProfileParseResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Repositori lokal profil balasan (.md):
 * - Menyalin profil bawaan dari assets/profil (kerja.md, obrolan-santai.md) saat pertama dijalankan.
 * - Menyimpan setiap profil sebagai file .md di penyimpanan internal privat aplikasi (filesDir/profil).
 * - Menyimpan status aktif/nonaktif dan pilihan profil per kontak di SharedPreferences.
 * - Tidak dapat mengubah API key atau mengirim pesan otomatis.
 */
class ReplyProfileRepository(
    private val context: Context,
    private val profilesDir: File = File(context.filesDir, PROFILES_DIR_NAME),
    prefsName: String = PREFS_NAME
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private val _profiles = MutableStateFlow<List<ReplyProfile>>(emptyList())
    val profiles: StateFlow<List<ReplyProfile>> = _profiles.asStateFlow()

    private val _contactSelections = MutableStateFlow<Map<String, String>>(emptyMap())
    val contactSelections: StateFlow<Map<String, String>> = _contactSelections.asStateFlow()

    private val _contactGreetings = MutableStateFlow<Map<String, String>>(emptyMap())
    val contactGreetings: StateFlow<Map<String, String>> = _contactGreetings.asStateFlow()

    private val _contactSalutations = MutableStateFlow<Map<String, String>>(emptyMap())
    val contactSalutations: StateFlow<Map<String, String>> = _contactSalutations.asStateFlow()

    init {
        ensureDirectory()
        syncBuiltInProfilesIfUnedited()
        _contactSelections.value = loadContactMap(KEY_CONTACT_SELECTIONS)
        _contactGreetings.value = loadContactMap(KEY_CONTACT_GREETINGS)
        _contactSalutations.value = loadContactMap(KEY_CONTACT_SALUTATIONS)
        reloadProfiles()
    }

    private fun ensureDirectory() {
        if (!profilesDir.exists()) {
            profilesDir.mkdirs()
        }
    }

    private fun syncBuiltInProfilesIfUnedited() {
        val wasSeededBefore = prefs.getBoolean(KEY_BUILT_IN_SEEDED, false)
        val seededSet = HashSet(prefs.getStringSet(KEY_BUILT_IN_IDS, emptySet()).orEmpty())
        val modifiedSet = HashSet(prefs.getStringSet(KEY_MODIFIED_BUILTIN_IDS, emptySet()).orEmpty())
        val editor = prefs.edit()

        BUILT_IN_FILES.forEach { fileName ->
            val id = fileName.removeSuffix(".md")
            if (id in modifiedSet) return@forEach

            runCatching {
                val rawAsset = context.assets.open("profil/$fileName").bufferedReader(Charsets.UTF_8).use {
                    it.readText()
                }
                val parsed = ReplyProfileParser.parse(rawAsset)
                if (parsed !is ReplyProfileParseResult.Success) return@runCatching

                val target = File(profilesDir, fileName)
                val newHash = sha256(parsed.profile.rawMarkdown.trim())

                if (!target.exists()) {
                    // Jika sebelumnya sudah pernah di-seed tapi file tidak ada (pernah dihapus pengguna), jangan buat ulang
                    if (wasSeededBefore && id in seededSet) {
                        modifiedSet.add(id)
                        return@runCatching
                    }
                    target.writeText(parsed.profile.rawMarkdown, Charsets.UTF_8)
                    seededSet.add(id)
                    editor.putString(KEY_SEEDED_HASH_PREFIX + id, newHash)
                } else {
                    val existingNormalized = target.readText(Charsets.UTF_8)
                        .replace("\r\n", "\n")
                        .replace("\r", "\n")
                        .trim()
                    val existingHash = sha256(existingNormalized)

                    if (existingHash == newHash) {
                        seededSet.add(id)
                        editor.putString(KEY_SEEDED_HASH_PREFIX + id, newHash)
                        return@runCatching
                    }

                    val lastSeededHash = prefs.getString(KEY_SEEDED_HASH_PREFIX + id, null)
                    val isUnedited = if (lastSeededHash != null) {
                        existingHash == lastSeededHash
                    } else {
                        // Perangkat terpasang dari versi sebelum pelacakan hash: cek kecocokan dengan isi bawaan v1
                        existingHash == LEGACY_KERJA_V1_HASH
                    }

                    if (isUnedited) {
                        target.writeText(parsed.profile.rawMarkdown, Charsets.UTF_8)
                        seededSet.add(id)
                        editor.putString(KEY_SEEDED_HASH_PREFIX + id, newHash)
                    } else {
                        // Sudah pernah diubah pengguna; tandai agar tidak pernah ditimpa
                        modifiedSet.add(id)
                    }
                }
            }
        }

        editor
            .putBoolean(KEY_BUILT_IN_SEEDED, true)
            .putStringSet(KEY_BUILT_IN_IDS, seededSet)
            .putStringSet(KEY_MODIFIED_BUILTIN_IDS, modifiedSet)
            .apply()
    }

    fun reloadProfiles() {
        ensureDirectory()
        val disabledIds = prefs.getStringSet(KEY_DISABLED_IDS, emptySet()).orEmpty()
        val builtInIds = prefs.getStringSet(KEY_BUILT_IN_IDS, emptySet()).orEmpty()
        val syncedIds = prefs.getStringSet(KEY_SYNCED_IDS, emptySet()).orEmpty()

        val loaded = profilesDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".md", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            ?.mapNotNull { file ->
                val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@mapNotNull null
                val result = ReplyProfileParser.parse(raw)
                if (result !is ReplyProfileParseResult.Success) return@mapNotNull null
                val id = file.name.removeSuffix(".md")
                val parsed = result.profile
                ReplyProfile(
                    id = id,
                    fileName = file.name,
                    name = parsed.name,
                    triggers = parsed.triggers,
                    styleText = parsed.styleText,
                    questions = parsed.questions,
                    rulesText = parsed.rulesText,
                    rawMarkdown = parsed.rawMarkdown,
                    isBuiltIn = id in builtInIds,
                    isEnabled = id !in disabledIds,
                    dualDraft = parsed.dualDraft,
                    isSyncedFromGitHub = id in syncedIds,
                    branches = parsed.branches,
                    templates = parsed.templates
                )
            }
            .orEmpty()
            .sortedWith(compareByDescending<ReplyProfile> { it.isBuiltIn }.thenBy { it.name.lowercase() })

        _profiles.value = loaded
    }

    fun importProfile(rawMarkdown: String, suggestedFileName: String? = null): Result<ReplyProfile> {
        if (!suggestedFileName.isNullOrBlank() &&
            !suggestedFileName.trim().lowercase().endsWith(".md") &&
            !suggestedFileName.trim().lowercase().endsWith(".markdown")
        ) {
            return Result.failure(
                IllegalArgumentException("Hanya file berformat .md yang dapat diimpor.")
            )
        }

        val parsedResult = ReplyProfileParser.parse(rawMarkdown)
        if (parsedResult is ReplyProfileParseResult.Error) {
            return Result.failure(IllegalArgumentException(parsedResult.message))
        }
        val parsed = (parsedResult as ReplyProfileParseResult.Success).profile

        ensureDirectory()
        val baseSlug = ReplyProfileParser.slugify(
            suggestedFileName?.takeIf { it.isNotBlank() } ?: parsed.name
        )
        var candidateId = baseSlug
        var suffix = 2
        while (File(profilesDir, "$candidateId.md").exists()) {
            candidateId = "$baseSlug-$suffix"
            suffix++
        }

        val fileName = "$candidateId.md"
        val targetFile = File(profilesDir, fileName)
        runCatching {
            targetFile.writeText(parsed.rawMarkdown, Charsets.UTF_8)
        }.onFailure { err ->
            return Result.failure(
                IllegalStateException("Gagal menyimpan file profil: ${err.message ?: "error"}.")
            )
        }

        // Pastikan profil impor baru langsung aktif dan siap dipakai
        val disabled = HashSet(prefs.getStringSet(KEY_DISABLED_IDS, emptySet()).orEmpty())
        if (disabled.remove(candidateId)) {
            prefs.edit().putStringSet(KEY_DISABLED_IDS, disabled).apply()
        }

        reloadProfiles()
        val saved = _profiles.value.firstOrNull { it.id == candidateId }
            ?: ReplyProfile(
                id = candidateId,
                fileName = fileName,
                name = parsed.name,
                triggers = parsed.triggers,
                styleText = parsed.styleText,
                questions = parsed.questions,
                rulesText = parsed.rulesText,
                rawMarkdown = parsed.rawMarkdown,
                isBuiltIn = false,
                isEnabled = true,
                dualDraft = parsed.dualDraft,
                isSyncedFromGitHub = false,
                branches = parsed.branches,
                templates = parsed.templates
            )
        return Result.success(saved)
    }

    /**
     * Menerapkan file profil hasil sinkronisasi GitHub secara aman:
     * - Seluruh file divalidasi lebih dulu; file yang salah format dilewati tanpa merusak profil lama.
     * - Tidak pernah menghapus profil lokal yang sudah ada.
     * - Status aktif/nonaktif profil lama tetap dipertahankan; profil baru langsung aktif.
     */
    fun applySyncedProfiles(fetchedFiles: List<FetchedProfileFile>): Result<ProfileSyncResult> {
        ensureDirectory()
        val validEntries = mutableListOf<Pair<String, String>>()
        val skippedInvalid = mutableListOf<String>()

        for (file in fetchedFiles) {
            val parseResult = ReplyProfileParser.parse(file.content)
            when (parseResult) {
                is ReplyProfileParseResult.Success -> {
                    val safeId = ReplyProfileParser.slugify(file.fileName)
                    validEntries.add(safeId to parseResult.profile.rawMarkdown)
                }
                is ReplyProfileParseResult.Error -> {
                    skippedInvalid.add("${file.fileName}: ${parseResult.message}")
                }
            }
        }

        if (validEntries.isEmpty()) {
            val detail = skippedInvalid.firstOrNull() ?: "tidak ada file .md valid."
            return Result.failure(
                IllegalArgumentException("Tidak ada profil valid dari GitHub ($detail). Profil lama tetap dipakai.")
            )
        }

        val syncedIds = HashSet(prefs.getStringSet(KEY_SYNCED_IDS, emptySet()).orEmpty())
        val modifiedBuiltIns = HashSet(prefs.getStringSet(KEY_MODIFIED_BUILTIN_IDS, emptySet()).orEmpty())
        val builtInIds = prefs.getStringSet(KEY_BUILT_IN_IDS, emptySet()).orEmpty()
        var writtenCount = 0
        for ((safeId, markdown) in validEntries) {
            val targetFile = File(profilesDir, "$safeId.md")
            val insideDir = runCatching {
                targetFile.canonicalFile.parentFile?.canonicalPath == profilesDir.canonicalPath
            }.getOrDefault(false)
            if (!insideDir) {
                skippedInvalid.add("$safeId.md: nama file tidak aman.")
                continue
            }
            runCatching {
                targetFile.writeText(markdown, Charsets.UTF_8)
                syncedIds.add(safeId)
                if (safeId in builtInIds) {
                    modifiedBuiltIns.add(safeId)
                }
                writtenCount++
            }.onFailure { err ->
                skippedInvalid.add("$safeId.md: ${err.message ?: "gagal menulis file"}")
            }
        }

        if (writtenCount == 0) {
            return Result.failure(
                IllegalStateException("Gagal menyimpan profil hasil sinkron. Profil lama tetap dipakai.")
            )
        }

        prefs.edit()
            .putStringSet(KEY_SYNCED_IDS, syncedIds)
            .putStringSet(KEY_MODIFIED_BUILTIN_IDS, modifiedBuiltIns)
            .apply()
        reloadProfiles()

        return Result.success(
            ProfileSyncResult(
                syncedCount = writtenCount,
                skippedInvalid = skippedInvalid,
                totalProfilesAfter = _profiles.value.size
            )
        )
    }

    fun getGitHubRepoInput(): String = prefs.getString(KEY_GITHUB_REPO, "").orEmpty()
    fun getGitHubBranchInput(): String = prefs.getString(KEY_GITHUB_BRANCH, "").orEmpty()
    fun getLastGitHubSyncSummary(): String = prefs.getString(KEY_GITHUB_LAST_SUMMARY, "").orEmpty()
    fun getLastGitHubSyncTimestamp(): Long = prefs.getLong(KEY_GITHUB_LAST_TIME, 0L)

    fun saveGitHubRepoConfig(repoInput: String, branchInput: String) {
        prefs.edit()
            .putString(KEY_GITHUB_REPO, repoInput.trim())
            .putString(KEY_GITHUB_BRANCH, branchInput.trim())
            .apply()
    }

    fun saveGitHubSyncStatus(summary: String, timestamp: Long) {
        prefs.edit()
            .putString(KEY_GITHUB_LAST_SUMMARY, summary)
            .putLong(KEY_GITHUB_LAST_TIME, timestamp)
            .apply()
    }

    fun updateProfile(profileId: String, newMarkdown: String): Result<ReplyProfile> {
        val safeId = ReplyProfileParser.slugify(profileId)
        val existingFile = File(profilesDir, "${profileId.removeSuffix(".md")}.md")
        if (!existingFile.exists() || existingFile.parentFile?.canonicalPath != profilesDir.canonicalPath) {
            return Result.failure(IllegalArgumentException("Profil '$safeId' tidak ditemukan."))
        }

        val parsedResult = ReplyProfileParser.parse(newMarkdown)
        if (parsedResult is ReplyProfileParseResult.Error) {
            return Result.failure(IllegalArgumentException(parsedResult.message))
        }
        val parsed = (parsedResult as ReplyProfileParseResult.Success).profile

        runCatching {
            existingFile.writeText(parsed.rawMarkdown, Charsets.UTF_8)
        }.onFailure { err ->
            return Result.failure(
                IllegalStateException("Gagal memperbarui profil: ${err.message ?: "error"}.")
            )
        }

        val cleanId = profileId.removeSuffix(".md")
        val builtInIds = prefs.getStringSet(KEY_BUILT_IN_IDS, emptySet()).orEmpty()
        if (cleanId in builtInIds) {
            val modified = HashSet(prefs.getStringSet(KEY_MODIFIED_BUILTIN_IDS, emptySet()).orEmpty())
            if (modified.add(cleanId)) {
                prefs.edit().putStringSet(KEY_MODIFIED_BUILTIN_IDS, modified).apply()
            }
        }

        reloadProfiles()
        val updated = _profiles.value.firstOrNull { it.id == profileId }
            ?: return Result.failure(IllegalStateException("Gagal memuat ulang profil setelah disimpan."))
        return Result.success(updated)
    }

    fun setProfileEnabled(profileId: String, enabled: Boolean) {
        val disabled = HashSet(prefs.getStringSet(KEY_DISABLED_IDS, emptySet()).orEmpty())
        if (enabled) {
            disabled.remove(profileId)
        } else {
            disabled.add(profileId)
        }
        prefs.edit().putStringSet(KEY_DISABLED_IDS, disabled).apply()
        reloadProfiles()
    }

    fun deleteProfile(profileId: String): Boolean {
        val targetFile = File(profilesDir, "${profileId.removeSuffix(".md")}.md")
        val insideDir = runCatching {
            targetFile.canonicalFile.parentFile?.canonicalPath == profilesDir.canonicalPath
        }.getOrDefault(false)
        if (!insideDir || !targetFile.exists()) return false

        val deleted = targetFile.delete()
        if (deleted) {
            val disabled = HashSet(prefs.getStringSet(KEY_DISABLED_IDS, emptySet()).orEmpty())
            disabled.remove(profileId)
            val builtIn = HashSet(prefs.getStringSet(KEY_BUILT_IN_IDS, emptySet()).orEmpty())
            builtIn.remove(profileId)
            val synced = HashSet(prefs.getStringSet(KEY_SYNCED_IDS, emptySet()).orEmpty())
            synced.remove(profileId)
            val modified = HashSet(prefs.getStringSet(KEY_MODIFIED_BUILTIN_IDS, emptySet()).orEmpty())
            modified.add(profileId)
            prefs.edit()
                .putStringSet(KEY_DISABLED_IDS, disabled)
                .putStringSet(KEY_BUILT_IN_IDS, builtIn)
                .putStringSet(KEY_SYNCED_IDS, synced)
                .putStringSet(KEY_MODIFIED_BUILTIN_IDS, modified)
                .apply()

            // Kembalikan kontak yang memakai profil terhapus ke mode Otomatis
            val updatedSelections = _contactSelections.value.toMutableMap()
            var changed = false
            updatedSelections.entries.forEach { entry ->
                if (entry.value == profileId) {
                    entry.setValue(PROFILE_AUTO)
                    changed = true
                }
            }
            if (changed) {
                saveContactSelections(updatedSelections)
            }
            reloadProfiles()
        }
        return deleted
    }

    fun getContactProfileSelection(contactKey: String): String {
        return _contactSelections.value[contactKey] ?: PROFILE_AUTO
    }

    @Synchronized
    fun setContactProfileSelection(contactKey: String, selection: String) {
        if (contactKey.isBlank()) return
        val updated = _contactSelections.value.toMutableMap()
        if (selection == PROFILE_AUTO) {
            updated.remove(contactKey)
        } else {
            updated[contactKey] = selection
        }
        saveContactSelections(updated)
    }

    @Synchronized
    fun removeContactSelection(contactKey: String) {
        if (contactKey in _contactSelections.value) {
            val updated = _contactSelections.value.toMutableMap()
            updated.remove(contactKey)
            saveContactSelections(updated)
        }
        if (contactKey in _contactGreetings.value) {
            val updatedGreetings = _contactGreetings.value.toMutableMap()
            updatedGreetings.remove(contactKey)
            saveContactGreetings(updatedGreetings)
        }
        if (contactKey in _contactSalutations.value) {
            val updatedSalutations = _contactSalutations.value.toMutableMap()
            updatedSalutations.remove(contactKey)
            saveContactSalutations(updatedSalutations)
        }
    }

    @Synchronized
    fun clearAllContactSelections() {
        saveContactSelections(emptyMap())
        saveContactGreetings(emptyMap())
        saveContactSalutations(emptyMap())
    }

    fun getContactGreeting(contactKey: String): String {
        return _contactGreetings.value[contactKey]
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_GREETING
    }

    fun hasExplicitContactGreeting(contactKey: String): Boolean {
        return !_contactGreetings.value[contactKey].isNullOrBlank()
    }

    @Synchronized
    fun setContactGreeting(contactKey: String, greeting: String) {
        if (contactKey.isBlank()) return
        val clean = normalizeGreetingInput(greeting)
        val updated = _contactGreetings.value.toMutableMap()
        if (clean.isEmpty()) {
            updated.remove(contactKey)
        } else {
            updated[contactKey] = clean
        }
        saveContactGreetings(updated)
    }

    fun getExplicitContactSalutation(contactKey: String): String? {
        return _contactSalutations.value[contactKey]
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    fun getContactSalutation(
        contactKey: String,
        lastIncomingMessageText: String? = null
    ): String {
        val explicit = getExplicitContactSalutation(contactKey)
        if (explicit != null) return explicit
        return if (containsIncomingSalam(lastIncomingMessageText)) {
            SALUTATION_WAALAIKUMSALAM
        } else {
            DEFAULT_SALUTATION
        }
    }

    fun hasExplicitContactSalutation(contactKey: String): Boolean {
        return !_contactSalutations.value[contactKey].isNullOrBlank()
    }

    @Synchronized
    fun setContactSalutation(contactKey: String, salutation: String) {
        if (contactKey.isBlank()) return
        val clean = normalizeSalutationInput(salutation)
        val updated = _contactSalutations.value.toMutableMap()
        if (clean.isEmpty()) {
            updated.remove(contactKey)
        } else {
            updated[contactKey] = clean
        }
        saveContactSalutations(updated)
    }

    @Synchronized
    fun mergeContactMetadata(oldKey: String, targetKey: String) {
        if (oldKey.isBlank() || targetKey.isBlank() || oldKey == targetKey) return

        val currentSelections = _contactSelections.value
        if (oldKey in currentSelections) {
            val updatedSelections = currentSelections.toMutableMap()
            val oldSelection = updatedSelections.remove(oldKey)
            val targetSelection = updatedSelections[targetKey]
            if (targetSelection.isNullOrBlank() || targetSelection == PROFILE_AUTO) {
                if (!oldSelection.isNullOrBlank() && oldSelection != PROFILE_AUTO) {
                    updatedSelections[targetKey] = oldSelection
                }
            }
            saveContactSelections(updatedSelections)
        }

        val currentGreetings = _contactGreetings.value
        if (oldKey in currentGreetings) {
            val updatedGreetings = currentGreetings.toMutableMap()
            val oldGreeting = updatedGreetings.remove(oldKey)
            val targetGreeting = updatedGreetings[targetKey]
            if (targetGreeting.isNullOrBlank() && !oldGreeting.isNullOrBlank()) {
                updatedGreetings[targetKey] = oldGreeting
            }
            saveContactGreetings(updatedGreetings)
        }

        val currentSalutations = _contactSalutations.value
        if (oldKey in currentSalutations) {
            val updatedSalutations = currentSalutations.toMutableMap()
            val oldSalutation = updatedSalutations.remove(oldKey)
            val targetSalutation = updatedSalutations[targetKey]
            if (targetSalutation.isNullOrBlank() && !oldSalutation.isNullOrBlank()) {
                updatedSalutations[targetKey] = oldSalutation
            }
            saveContactSalutations(updatedSalutations)
        }
    }

    fun buildShareIntent(profile: ReplyProfile): Intent {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_SUBJECT, profile.fileName)
            putExtra(Intent.EXTRA_TITLE, profile.fileName)
            putExtra(Intent.EXTRA_TEXT, profile.rawMarkdown)
        }
        return Intent.createChooser(sendIntent, "Bagikan ${profile.fileName}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun loadContactMap(prefKey: String): Map<String, String> {
        val raw = prefs.getString(prefKey, null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val map = linkedMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = obj.optString(key)
                if (key.isNotBlank() && value.isNotBlank()) {
                    map[key] = value
                }
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun saveContactSelections(map: Map<String, String>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_CONTACT_SELECTIONS, obj.toString()).apply()
        _contactSelections.value = map.toMap()
    }

    private fun saveContactGreetings(map: Map<String, String>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_CONTACT_GREETINGS, obj.toString()).apply()
        _contactGreetings.value = map.toMap()
    }

    private fun saveContactSalutations(map: Map<String, String>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_CONTACT_SALUTATIONS, obj.toString()).apply()
        _contactSalutations.value = map.toMap()
    }

    companion object {
        const val PROFILE_AUTO = "__auto__"
        const val PROFILE_NONE = "__none__"
        const val DEFAULT_GREETING = "Kak"
        val PRESET_GREETINGS = listOf("Kak", "Pak", "Bu", "Mas", "Mbak")
        const val DEFAULT_SALUTATION = "Halo"
        const val SALUTATION_ASSALAMUALAIKUM = "Assalamualaikum"
        const val SALUTATION_WAALAIKUMSALAM = "Waalaikumsalam"
        val PRESET_SALUTATIONS = listOf(
            DEFAULT_SALUTATION,
            SALUTATION_ASSALAMUALAIKUM,
            SALUTATION_WAALAIKUMSALAM
        )
        private val CONTACT_PREFIX_GREETING_REGEX =
            Regex("^(pak|bu|mas|mbak)(?:\\.|\\s|$)", RegexOption.IGNORE_CASE)
        private val INCOMING_SALAM_REGEX = Regex(
            "(?<![a-z0-9])(?:a+s+a+l+a+m+u+[\\s'’]*a*l+a+i+k+u+m+|a+s+\\.?\\s*w\\.?r\\.?(?:\\s*\\.?\\s*w\\.?b\\.?)?)(?![a-z0-9])",
            RegexOption.IGNORE_CASE
        )
        private const val PROFILES_DIR_NAME = "profil"
        private const val PREFS_NAME = "asistenchat_reply_profiles"
        private const val KEY_BUILT_IN_SEEDED = "builtin_seeded_v1"
        private const val KEY_BUILT_IN_IDS = "builtin_profile_ids"
        private const val KEY_MODIFIED_BUILTIN_IDS = "modified_builtin_profile_ids"
        private const val KEY_SEEDED_HASH_PREFIX = "builtin_seeded_hash_"
        private const val KEY_SYNCED_IDS = "synced_profile_ids"
        private const val KEY_DISABLED_IDS = "disabled_profile_ids"
        private const val KEY_CONTACT_SELECTIONS = "contact_profile_selections_json"
        private const val KEY_CONTACT_GREETINGS = "contact_greetings_json"
        private const val KEY_CONTACT_SALUTATIONS = "contact_salutations_json"
        private const val KEY_GITHUB_REPO = "github_sync_repo"
        private const val KEY_GITHUB_BRANCH = "github_sync_branch"
        private const val KEY_GITHUB_LAST_SUMMARY = "github_sync_last_summary"
        private const val KEY_GITHUB_LAST_TIME = "github_sync_last_time"
        private val BUILT_IN_FILES = listOf("kerja.md", "obrolan-santai.md")

        private val LEGACY_KERJA_V1_MARKDOWN = """
            ---
            name: Kerja
            pemicu: rapat, meeting, jadwal, deadline, laporan, proyek, kantor, revisi, klien, presentasi
            ---

            # Gaya
            - Gunakan bahasa Indonesia profesional, sopan, hangat, dan ringkas.
            - Sampaikan inti pesan dengan jelas tanpa bertele-tele.
            - Hindari singkatan berlebihan atau bahasa terlalu santai.

            # Pertanyaan
            1. Bagaimana status atau jawaban utamanya? | Bisa; Perlu dicek dulu; Belum bisa
            2. Ada informasi waktu atau tindak lanjut yang pasti? | Hari ini; Besok; Nanti saya kabari

            # Aturan
            - Jangan menjanjikan tanggal, angka, harga, atau hasil yang belum dikonfirmasi pengguna.
            - Jangan mengarang alasan atau fakta yang tidak ada di pesan.
            - Akhiri dengan kalimat penutup yang sopan dan profesional.
        """.trimIndent().trim()

        private val LEGACY_KERJA_V1_HASH: String by lazy { sha256(LEGACY_KERJA_V1_MARKDOWN) }

        fun suggestGreetingForContactName(senderName: String): String? {
            val match = CONTACT_PREFIX_GREETING_REGEX.find(senderName.trim()) ?: return null
            return when (match.groupValues[1].lowercase()) {
                "pak" -> "Pak"
                "bu" -> "Bu"
                "mas" -> "Mas"
                "mbak" -> "Mbak"
                else -> null
            }
        }

        fun containsIncomingSalam(messageText: String?): Boolean {
            if (messageText.isNullOrBlank()) return false
            return INCOMING_SALAM_REGEX.containsMatchIn(messageText)
        }

        fun resolveEffectiveSalutation(
            explicitSalutation: String?,
            lastIncomingMessageText: String?
        ): String {
            val normalizedExplicit = explicitSalutation?.trim().orEmpty()
            if (normalizedExplicit.isNotEmpty()) {
                return normalizeSalutationInput(normalizedExplicit).ifEmpty { DEFAULT_SALUTATION }
            }
            return if (containsIncomingSalam(lastIncomingMessageText)) {
                SALUTATION_WAALAIKUMSALAM
            } else {
                DEFAULT_SALUTATION
            }
        }

        fun normalizeGreetingInput(raw: String): String {
            val collapsed = raw.trim().replace(Regex("\\s+"), " ").take(32)
            if (collapsed.isEmpty()) return ""
            val preset = PRESET_GREETINGS.firstOrNull { it.equals(collapsed, ignoreCase = true) }
            return preset ?: collapsed
        }

        fun normalizeSalutationInput(raw: String): String {
            val collapsed = raw.trim().replace(Regex("\\s+"), " ").take(32)
            if (collapsed.isEmpty()) return ""
            val preset = PRESET_SALUTATIONS.firstOrNull { it.equals(collapsed, ignoreCase = true) }
            return preset ?: collapsed
        }

        private fun sha256(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
