package com.axel.launcher.feature.modrinth

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest

// ---- DTO Modrinth API v2 (subset yang dipakai UI) ----
@Serializable data class ModSearchHit(val project_id: String, val title: String,
    val description: String = "", val icon_url: String? = null, val downloads: Long = 0)
@Serializable data class ModSearchResponse(val hits: List<ModSearchHit> = emptyList(), val total_hits: Int = 0)
@Serializable data class ModFile(val filename: String, val url: String, val size: Long = 0,
    val hashes: Map<String, String> = emptyMap())
@Serializable data class ModVersion(val id: String, val name: String = "", val version_number: String = "",
    val game_versions: List<String> = emptyList(), val loaders: List<String> = emptyList(),
    val files: List<ModFile> = emptyList())

/**
 * Klien Modrinth API v2.
 * - Pencarian terpaginasi (limit/offset) -> LazyGrid aman untuk RAM kecil.
 * - Unduhan SELALU streaming (tidak pernah readBytes seluruh JAR ke heap),
 *   ke file .part lalu rename atomik, dan diverifikasi SHA-1.
 */
class ModrinthClient(
    private val http: OkHttpClient = OkHttpClient(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { ignoreUnknownKeys = true }
    val userAgent = "AxelLauncher/0.1.0 (github.com/axel/launcher)"

    suspend fun searchMods(query: String, limit: Int = 20, offset: Int = 0,
                           facetsJson: String? = null): ModSearchResponse = withContext(io) {
        val q = URLEncoder.encode(query, "UTF-8")
        val facets = facetsJson?.let { "&facets=${URLEncoder.encode(it, "UTF-8")}" } ?: ""
        val url = "https://api.modrinth.com/v2/search?query=$q&limit=$limit&offset=$offset$facets"
        val req = Request.Builder().url(url).header("User-Agent", userAgent).get().build()
        http.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "Modrinth search HTTP ${resp.code}" }
            json.decodeFromString<ModSearchResponse>(resp.body?.string() ?: error("Body kosong")) // respons pencarian kecil: aman
        }
    }

    /** Cari modpack (project_type:modpack) di Modrinth untuk dipilih di wizard. */
    suspend fun searchModpacks(query: String, limit: Int = 10): ModSearchResponse =
        withContext(io) {
            val q = URLEncoder.encode(query, "UTF-8")
            val facets = URLEncoder.encode("[[\"project_type:modpack\"]]", "UTF-8")
            val url = "https://api.modrinth.com/v2/search?query=$q&limit=$limit&offset=0&facets=$facets"
            val req = Request.Builder().url(url).header("User-Agent", userAgent).get().build()
            http.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Pencarian modpack HTTP ${resp.code}" }
                json.decodeFromString<ModSearchResponse>(resp.body?.string() ?: error("Body kosong"))
            }
        }

    /**
     * Unduh file .mrpack modpack TERBARU yang kompatibel (game version + loader)
     * ke [destDir] (folder modpack inbox instance). Mengembalikan file tujuan.
     * Isi .mrpack TIDAK diekstrak otomatis di sini (format zip berisi instance
     * penuh + override) — file disimpan apa adanya agar pengguna bisa
     * mengekstrak manual; kegagalan kompatibilitas dilaporkan jujur.
     */
    suspend fun downloadLatestModpackFile(
        projectId: String, mcVersion: String, loader: String, destDir: File,
        onProgress: (Float) -> Unit = {},
    ): File = withContext(io) {
        val versions = compatibleVersions(projectId, mcVersion, loader)
        check(versions.isNotEmpty()) { "Tidak ada versi modpack yang cocok untuk Minecraft $mcVersion + $loader" }
        val file = versions.first().files.firstOrNull { it.filename.endsWith(".mrpack", true) }
            ?: versions.first().files.firstOrNull()
            ?: error("Versi modpack tidak punya file unduhan")
        downloadTo(file, File(destDir, file.filename), onProgress)
    }

    /** Versi yang cocok dengan game version + loader instance aktif. */
    suspend fun compatibleVersions(projectId: String, mcVersion: String, loader: String): List<ModVersion> =
        withContext(io) {
            val url = "https://api.modrinth.com/v2/project/$projectId/version" +
                "?game_versions=${URLEncoder.encode("[\"$mcVersion\"]", "UTF-8")}" +
                "&loaders=${URLEncoder.encode("[\"$loader\"]", "UTF-8")}"
            val req = Request.Builder().url(url).header("User-Agent", userAgent).get().build()
            http.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Modrinth versions HTTP ${resp.code}" }
                json.decodeFromString<List<ModVersion>>(resp.body?.string() ?: error("Body kosong"))
            }
        }

    /**
     * Streaming download dengan progress (0..1, -1 = tak diketahui).
     * [onProgress] dipanggil dari thread IO — teruskan ke StateFlow, jangan
     * langsung menyentuh UI. Membatalkan coroutine membatalkan panggilan OkHttp.
     */
    suspend fun downloadTo(file: ModFile, dest: File, onProgress: (Float) -> Unit = {}): File =
        withContext(io) {
            val part = File(dest.parentFile, dest.name + ".part")
            val req = Request.Builder().url(file.url).header("User-Agent", userAgent).get().build()
            http.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Download HTTP ${resp.code}" }
                val body = resp.body ?: error("Body kosong")
                val total = body.contentLength().takeIf { it > 0 } ?: file.size
                BufferedInputStream(body.byteStream(), 64 * 1024).use { input ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(64 * 1024); var done = 0L; var lastPct = -1
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; onProgress(done.toFloat() / total) }
                            } else onProgress(-1f)
                        }
                    }
                }
            }
            // Verifikasi integritas sebelum dipakai sebagai mod.
            file.hashes["sha1"]?.let { expected ->
                val actual = sha1Hex(part)
                check(actual.equals(expected, ignoreCase = true)) { "SHA-1 tidak cocok untuk ${file.filename}" }
            }
            if (dest.exists()) dest.delete()
            check(part.renameTo(dest)) { "Gagal memasang ${file.filename}" }
            dest
        }

    private fun sha1Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        file.inputStream().buffered(64 * 1024).use { input ->
            val buf = ByteArray(64 * 1024); while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
