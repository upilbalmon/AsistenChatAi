package com.example.data

import android.util.Base64
import com.example.model.FetchedProfileFile
import com.example.model.GitHubRepoSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Klien sinkronisasi manual profil balasan (.md) dari folder `profil/`
 * di repositori GitHub milik pengguna.
 *
 * Keamanan:
 * - Hanya menerima host github.com / format `owner/repo` yang tervalidasi.
 * - Token bersifat opsional, dikirim lewat header Authorization, dan tidak pernah dicatat di pesan error.
 * - Tidak pernah mengubah API key AI atau mengirim pesan otomatis.
 */
class GitHubProfileSyncClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    suspend fun fetchMarkdownProfiles(
        spec: GitHubRepoSpec,
        optionalToken: String = ""
    ): Result<List<FetchedProfileFile>> = withContext(Dispatchers.IO) {
        val cleanToken = optionalToken.trim()
        val contentsUrl = buildContentsUrl(spec)

        try {
            val listingRequest = Request.Builder()
                .url(contentsUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", USER_AGENT)
                .apply {
                    if (cleanToken.isNotEmpty()) {
                        header("Authorization", "Bearer $cleanToken")
                    }
                }
                .get()
                .build()

            val bodyString = client.newCall(listingRequest).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException(mapHttpError(response.code, spec))
                    )
                }
                text
            }

            val itemsArray = runCatching { JSONArray(bodyString) }.getOrNull()
                ?: return@withContext Result.failure(
                    IllegalStateException("Folder 'profil/' pada repositori ${spec.slug} tidak valid atau bukan direktori.")
                )

            val mdEntries = mutableListOf<JSONObject>()
            for (i in 0 until itemsArray.length()) {
                val item = itemsArray.optJSONObject(i) ?: continue
                val type = item.optString("type", "")
                val name = item.optString("name", "").trim()
                val size = item.optLong("size", 0L)
                if (type == "file" &&
                    name.endsWith(".md", ignoreCase = true) &&
                    size <= ReplyProfileParser.MAX_PROFILE_BYTES
                ) {
                    mdEntries.add(item)
                }
            }

            if (mdEntries.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Tidak ada file .md yang ditemukan di folder profil/ (${spec.slug}).")
                )
            }

            val fetched = mutableListOf<FetchedProfileFile>()
            for (entry in mdEntries) {
                val name = entry.optString("name").trim()
                val downloadUrl = entry.optString("download_url", "").trim()
                val content = if (downloadUrl.isNotEmpty() && isAllowedGitHubDownloadUrl(downloadUrl)) {
                    downloadRawFile(downloadUrl, cleanToken)
                } else {
                    val fileApiUrl = entry.optString("url", "").trim()
                    if (fileApiUrl.isNotEmpty() && isAllowedGitHubApiUrl(fileApiUrl)) {
                        downloadFileViaContentsApi(fileApiUrl, cleanToken)
                    } else {
                        null
                    }
                }
                if (!content.isNullOrBlank()) {
                    fetched.add(FetchedProfileFile(fileName = name, content = content))
                }
            }

            if (fetched.isEmpty()) {
                return@withContext Result.failure(
                    IOException("Gagal mengunduh isi file .md dari ${spec.slug}. Profil lama tetap dipakai.")
                )
            }

            Result.success(fetched)
        } catch (e: SocketTimeoutException) {
            Result.failure(IOException("Waktu tunggu habis saat menghubungi GitHub. Profil lama tetap dipakai."))
        } catch (e: UnknownHostException) {
            Result.failure(IOException("Tidak dapat menjangkau GitHub. Periksa koneksi internet Anda. Profil lama tetap dipakai."))
        } catch (e: IOException) {
            Result.failure(IOException("Gagal sinkron dari GitHub: ${sanitize(e.message, cleanToken)}. Profil lama tetap dipakai."))
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Respons GitHub tidak valid: ${sanitize(e.message, cleanToken)}. Profil lama tetap dipakai."))
        }
    }

    private fun downloadRawFile(url: String, token: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .apply {
                if (token.isNotEmpty()) {
                    header("Authorization", "Bearer $token")
                }
            }
            .get()
            .build()
        return client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val bytes = res.body?.bytes() ?: return@use null
            if (bytes.size > ReplyProfileParser.MAX_PROFILE_BYTES) return@use null
            bytes.toString(Charsets.UTF_8)
        }
    }

    private fun downloadFileViaContentsApi(url: String, token: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
            .apply {
                if (token.isNotEmpty()) {
                    header("Authorization", "Bearer $token")
                }
            }
            .get()
            .build()
        return client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val obj = JSONObject(res.body?.string().orEmpty())
            val encoding = obj.optString("encoding", "")
            val encodedContent = obj.optString("content", "")
            if (encoding == "base64" && encodedContent.isNotEmpty()) {
                val cleaned = encodedContent.replace("\n", "").replace("\r", "")
                val bytes = Base64.decode(cleaned, Base64.DEFAULT)
                if (bytes.size > ReplyProfileParser.MAX_PROFILE_BYTES) return@use null
                bytes.toString(Charsets.UTF_8)
            } else {
                null
            }
        }
    }

    companion object {
        private const val USER_AGENT = "AsistenChat-Android"
        private const val API_BASE = "https://api.github.com"
        private val IDENTIFIER_REGEX = Regex("^[A-Za-z0-9._-]+$")
        private val BRANCH_REGEX = Regex("^[A-Za-z0-9._/-]+$")

        fun parseRepoSpec(rawRepo: String, rawBranch: String = ""): Result<GitHubRepoSpec> {
            val cleaned = rawRepo.trim()
            if (cleaned.isEmpty()) {
                return Result.failure(
                    IllegalArgumentException("Isi repositori GitHub terlebih dulu (contoh: nama/repo).")
                )
            }

            val stripped = when {
                cleaned.startsWith("https://github.com/", ignoreCase = true) ->
                    cleaned.substring("https://github.com/".length)
                cleaned.startsWith("http://github.com/", ignoreCase = true) ->
                    return Result.failure(
                        IllegalArgumentException("Gunakan HTTPS untuk URL GitHub.")
                    )
                cleaned.startsWith("http://", ignoreCase = true) ||
                    cleaned.startsWith("https://", ignoreCase = true) ->
                    return Result.failure(
                        IllegalArgumentException("Hanya repositori github.com yang didukung.")
                    )
                else -> cleaned
            }.trim().trimEnd('/').removeSuffix(".git")

            val parts = stripped.split("/").filter { it.isNotBlank() }
            if (parts.size < 2) {
                return Result.failure(
                    IllegalArgumentException("Format repositori tidak valid. Gunakan owner/repo atau URL https://github.com/owner/repo.")
                )
            }

            val owner = parts[0].trim()
            val repo = parts[1].trim()
            if (!IDENTIFIER_REGEX.matches(owner) || !IDENTIFIER_REGEX.matches(repo)) {
                return Result.failure(
                    IllegalArgumentException("Nama owner atau repositori GitHub mengandung karakter yang tidak valid.")
                )
            }

            val branch = rawBranch.trim()
            if (branch.isNotEmpty() && !BRANCH_REGEX.matches(branch)) {
                return Result.failure(
                    IllegalArgumentException("Nama branch tidak valid.")
                )
            }

            return Result.success(GitHubRepoSpec(owner = owner, repo = repo, branch = branch))
        }

        internal fun buildContentsUrl(spec: GitHubRepoSpec): String {
            val base = "$API_BASE/repos/${spec.owner}/${spec.repo}/contents/profil"
            return if (spec.branch.isNotEmpty()) {
                "$base?ref=${java.net.URLEncoder.encode(spec.branch, "UTF-8")}"
            } else {
                base
            }
        }

        private fun isAllowedGitHubDownloadUrl(url: String): Boolean {
            return url.startsWith("https://raw.githubusercontent.com/", ignoreCase = true) ||
                url.startsWith("https://github.com/", ignoreCase = true)
        }

        private fun isAllowedGitHubApiUrl(url: String): Boolean {
            return url.startsWith("https://api.github.com/", ignoreCase = true)
        }

        private fun mapHttpError(code: Int, spec: GitHubRepoSpec): String {
            return when (code) {
                401 -> "Token GitHub tidak valid atau tidak diizinkan (401). Profil lama tetap dipakai."
                403 -> "Akses ditolak atau batas pemakaian API GitHub habis (403). Coba isi token atau tunggu sebentar. Profil lama tetap dipakai."
                404 -> "Repositori ${spec.slug} atau folder 'profil/' tidak ditemukan (404). Profil lama tetap dipakai."
                in 500..599 -> "Gangguan pada server GitHub ($code). Profil lama tetap dipakai."
                else -> "Sinkron GitHub gagal ($code). Profil lama tetap dipakai."
            }
        }

        private fun sanitize(message: String?, token: String): String {
            val raw = message?.take(140).orEmpty().ifBlank { "terjadi kendala jaringan" }
            return if (token.isNotEmpty()) raw.replace(token, "***") else raw
        }
    }
}
