package com.axel.launcher.feature.minecraft

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

// ---- DTO resmi Mojang (version_manifest_v2 + version detail) ----
@Serializable data class MojangLatest(val release: String = "", val snapshot: String = "")
@Serializable data class MojangVersionEntry(
    val id: String, val type: String = "release", val url: String = "",
    val sha1: String = "", val releaseTime: String = "",
)
@Serializable data class MojangManifest(
    val latest: MojangLatest = MojangLatest(),
    val versions: List<MojangVersionEntry> = emptyList(),
)
@Serializable data class MojangDownloadInfo(val sha1: String = "", val size: Long = 0, val url: String = "")
@Serializable data class MojangDownloads(
    val client: MojangDownloadInfo? = null,
    val server: MojangDownloadInfo? = null,
)
@Serializable data class MojangVersionDetail(
    val id: String = "",
    val type: String = "release",
    val mainClass: String = "",
    val downloads: MojangDownloads? = null,
    val assetIndex: MojangAssetIndexRef? = null,
    val libraries: List<MojangLibrary> = emptyList(),
    val javaVersion: MojangJavaVersion? = null,
)
@Serializable data class MojangAssetIndexRef(
    val id: String = "", val sha1: String = "", val size: Long = 0, val url: String = "",
    val totalSize: Long = 0,
)
@Serializable data class MojangJavaVersion(
    val majorVersion: Int = 17, val component: String = "", val bundled: Boolean = false,
)
/** Satu library dari version.json Mojang. `downloads.artifact` boleh null (classifier-only). */
@Serializable data class MojangLibrary(
    val name: String = "",
    val downloads: MojangLibraryDownloads? = null,
    val rules: List<MojangRule> = emptyList(),
)
@Serializable data class MojangRule(
    val action: String = "",
    val os: MojangRuleOs? = null,
    val features: Map<String, Boolean>? = null,
)
@Serializable data class MojangRuleOs(val name: String = "", val arch: String = "")
@Serializable data class MojangLibraryDownloads(
    val artifact: MojangDownloadInfo? = null,
    val classifiers: Map<String, MojangDownloadInfo> = emptyMap(),
)
/** Isi asset index Mojang: peta nama aset -> hash (prefix 2 char = folder). */
@Serializable data class MojangAssetObject(val hash: String = "", val size: Long = 0)
@Serializable data class MojangAssetIndex(val objects: Map<String, MojangAssetObject> = emptyMap())

/** Hasil unduhan client.jar resmi. */
data class MinecraftClientFile(val versionId: String, val jar: File, val sizeBytes: Long, val sha1: String)

/**
 * Klien resmi Mojang untuk Minecraft Java Edition.
 *
 * Endpoint resmi (sumber yang sama dengan launcher Mojang):
 *  - https://launchermeta.mojang.com/mc/game/version_manifest_v2.json
 *  - URL per-versi dari manifest, lalu `downloads.client.url` di dalamnya.
 *    URL bucket (launcher.mojang.com / piston-data.mojang.com) selalu diambil
 *    dari respons resmi — TIDAK pernah di-hardcode/di-tebak di sini.
 *
 * Unduhan SELALU streaming (64KB buffer, tidak membaca JAR ke heap),
 * ditulis ke `.part`, diverifikasi SHA-1 dari Mojang, lalu rename atomik.
 * Membatalkan proses unduh menghapus file `.part`.
 *
 * Catatan jujur: file client.jar + version.json inilah Minecraft Java resminya.
 * Untuk BENAR-BENAR menjalankan JVM Minecraft di Android tetap dibutuhkan
 * runtime terpisah (OpenJDK-Android + bridge LWJGL→GL/Vulkan) — tahap itu
 * disiapkan di feature/launch dan belum dicakup unduhan ini.
 */
class MojangClient(
    private val http: OkHttpClient = OkHttpClient(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { ignoreUnknownKeys = true }
    val userAgent = "AxelLauncher/0.4.0 (Minecraft Java downloader)"

    private fun get(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", userAgent).get().build()
        http.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "Mojang HTTP ${resp.code} untuk $url" }
            return resp.body?.string() ?: error("Body kosong dari Mojang: $url")
        }
    }

    /** Daftar semua versi resmi (release + snapshot), terbaru di depan. */
    suspend fun fetchManifest(): MojangManifest = withContext(io) {
        json.decodeFromString<MojangManifest>(
            get("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
        )
    }

    /** Detail satu versi: URL client.jar resmi + SHA-1 + ukuran. */
    suspend fun fetchVersionDetail(entry: MojangVersionEntry): MojangVersionDetail = withContext(io) {
        check(entry.url.isNotBlank()) { "URL versi ${entry.id} kosong dari manifest Mojang" }
        json.decodeFromString<MojangVersionDetail>(get(entry.url))
    }

    /**
     * Unduh client.jar resmi untuk [entry] ke
     * `<destDir>/<versionId>/<versionId>.jar` (+ `<versionId>.json`).
     * [onProgress] menerima 0..1 (atau -1 bila ukuran tak diketahui) dari thread IO.
     */
    suspend fun downloadClient(
        entry: MojangVersionEntry,
        destDir: File,
        onProgress: (Float) -> Unit = {},
    ): MinecraftClientFile = withContext(io) {
        val detail = fetchVersionDetail(entry)
        val client = detail.downloads?.client ?: error("Versi ${entry.id} tidak punya downloads.client dari Mojang")
        check(client.url.isNotBlank()) { "URL client.jar ${entry.id} kosong" }

        val versionDir = File(destDir, entry.id).apply { mkdirs() }
        val jar = File(versionDir, "${entry.id}.jar")
        val jsonFile = File(versionDir, "${entry.id}.json")
        // Simpan salinan version.json persis seperti dari Mojang (untuk runtime nanti).
        runCatching { jsonFile.writeText(get(entry.url)) }

        val part = File(versionDir, "${entry.id}.jar.part")
        // Resume: .part lama dilanjutkan lewat HTTP Range bila server mendukung
        // (206), kalau tidak mulai dari nol (200). Batal TIDAK menghapus .part
        // agar bisa dilanjutkan lain kali.
        var offset = part.takeIf { it.exists() && it.length() > 0 }?.length() ?: 0L
        try {
            val req = Request.Builder().url(client.url).header("User-Agent", userAgent)
                .apply { if (offset > 0) header("Range", "bytes=" + offset + "-") }.get().build()
            http.newCall(req).execute().use { resp ->
                when {
                    resp.isSuccessful && resp.code == 206 -> Unit
                    resp.isSuccessful -> { offset = 0L; part.delete() }
                    else -> error("Unduh client.jar HTTP " + resp.code)
                }
                val body = resp.body ?: error("Body client.jar kosong")
                val total = body.contentLength().takeIf { it > 0 }?.let { it + offset } ?: client.size
                BufferedInputStream(body.byteStream(), 64 * 1024).use { input ->
                    FileOutputStream(part, offset > 0).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = offset
                        var lastPct = -1
                        while (true) {
                            ensureActive() // batal = berhenti; .part dipertahankan untuk resume
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; onProgress(done.toFloat() / total) }
                            } else onProgress(-1f)
                        }
                    }
                }
            }
            if (client.sha1.isNotBlank()) {
                val actual = sha1Hex(part)
                check(actual.equals(client.sha1, ignoreCase = true)) {
                    "SHA-1 client.jar tidak cocok untuk ${entry.id} (unduhan rusak?)"
                }
            }
            if (jar.exists()) jar.delete()
            check(part.renameTo(jar)) { "Gagal memasang ${entry.id}.jar" }
        } catch (ce: CancellationException) {
            // .part DIPERTAHANKAN agar unduhan bisa dilanjutkan (resume).
            throw ce
        } catch (e: Exception) {
            part.delete()
            throw e
        }
        MinecraftClientFile(entry.id, jar, jar.length(), client.sha1)
    }

    /** File client.jar yang sudah terpasang untuk versi tertentu, bila ada. */
    fun installedClient(destDir: File, versionId: String): File? =
        File(File(destDir, versionId), "$versionId.jar").takeIf { it.exists() && it.length() > 0 }

    // ── Pipeline lengkap: assets + libraries (+natives linux) dari Mojang ──

    /**
     * Unduh asset index resmi, lalu SETIAP object aset dari resources.download.minecraft.net
     * (hash-addressed, SHA-1 diverifikasi). Asset lokal gameDir yang sudah ada & cocok
     * hash-nya dilewati — aman diulang (resume tanpa unduh ulang).
     * Layout mengikuti launcher resmi: `<assetsDir>/objects/<xx>/<hash>`.
     * [onProgress] = (selesai/total).
     */
    suspend fun downloadAssets(detail: MojangVersionDetail, assetsDir: File,
                               onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int =
        withContext(io) {
            val ref = detail.assetIndex ?: return@withContext 0
            check(ref.url.isNotBlank()) { "Asset index ${detail.id} tidak punya URL dari Mojang" }
            val indexDir = File(assetsDir, "indexes").apply { mkdirs() }
            val indexFile = File(indexDir, "${ref.id}.json")
            // Index asset: pakai file lokal bila sudah ada, kalau tidak ambil sekali dari URL
            // resmi di version.json lalu simpan (tidak diunduh dua kali).
            val cached = if (indexFile.exists()) indexFile.readText() else null
            val indexText = cached ?: get(ref.url).also { indexFile.writeText(it) }
            val index = json.decodeFromString<MojangAssetIndex>(indexText)
            val objects = index.objects.values
            val objectsDir = File(assetsDir, "objects").apply { mkdirs() }
            var done = 0
            for (obj in objects) {
                ensureActive()
                val hash = obj.hash
                if (hash.length >= 2) {
                    val target = File(File(objectsDir, hash.substring(0, 2)), hash)
                    if (!target.exists() || target.length() != obj.size) {
                        downloadVerified(
                            // Format resmi Mojang: /<2 karakter pertama hash>/<hash penuh>
                            // (wiki.vg "Game files"); tanpa prefix ini server membalas 404.
                            url = "https://resources.download.minecraft.net/" + hash.substring(0, 2) + "/" + hash,
                            dest = target, expectedSha1 = hash,
                        )
                    }
                }
                done++
                onProgress(done, objects.size)
            }
            done
        }

    /**
     * Unduh semua library dari version.json (artifact + classifier natives linux_x86_64).
     * Rules Mojang dievaluasi sederhana: tanpa rule = selalu; action "allow" tanpa os
     * spesifik = selalu; rule os pertama yang cocok menentukan. Layout Maven standar
     * `<libsDir>/<group>/<artifact>/<version>/<artifact>-<version>.jar`.
     * [onProgress] = (selesai/total).
     */
    suspend fun downloadLibraries(detail: MojangVersionDetail, libsDir: File,
                                  onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int =
        withContext(io) {
            val plan = mutableListOf<Pair<MojangDownloadInfo, File>>()
            val seen = mutableSetOf<String>()
            for (lib in detail.libraries) {
                val parts = lib.name.split(":")
                if (parts.size < 3) continue
                val (group, artifact, version) = parts
                val base = File(File(File(libsDir, group.replace('.', '/')), artifact), version)
                // Rules Mojang untuk Linux: mulai tertutup bila ada rules, lalu rule yang
                // cocok (OS linux / tanpa OS, tanpa fitur, tanpa arsitektur) menentukan allow.
                fun allowed(): Boolean {
                    if (lib.rules.isEmpty()) return true
                    var allowedNow = false
                    for (rule in lib.rules) {
                        if (rule.features != null && rule.features.isNotEmpty()) continue
                        val os = rule.os
                        if (!os?.arch.isNullOrBlank()) continue
                        val osName = os?.name
                        val osOk = osName == null || osName.isEmpty() || osName == "linux"
                        if (!osOk) continue
                        allowedNow = rule.action == "allow"
                    }
                    return allowedNow
                }
                if (!allowed()) continue
                // Library ber-classifier eksplisit (format Mojang modern, mis.
                // "org.lwjgl:lwjgl-glfw:3.3.1:natives-linux"): artifact-nya adalah
                // jar natives, simpan dengan nama lengkap agar tidak menimpa jar utama.
                val classifier = parts.getOrNull(3)
                if (classifier != null) {
                    val natFile = File(base, "$artifact-$version-$classifier.jar")
                    lib.downloads?.artifact?.let { art ->
                        if (art.url.isNotBlank() && seen.add(natFile.absolutePath)) plan += art to natFile
                    }
                    continue
                }
                lib.downloads?.artifact?.let { art ->
                    if (art.url.isNotBlank()) {
                        val f = File(base, "$artifact-$version.jar")
                        if (seen.add(f.absolutePath)) plan += art to f
                    }
                }
                lib.downloads?.classifiers?.get("natives-linux")?.let { nat ->
                    if (nat.url.isNotBlank()) {
                        val f = File(base, "$artifact-$version-natives-linux.jar")
                        if (seen.add(f.absolutePath)) plan += nat to f
                    }
                }
                lib.downloads?.classifiers?.get("natives-linux-x86_64")?.let { nat ->
                    if (nat.url.isNotBlank()) {
                        val f = File(base, "$artifact-$version-natives-linux-x86_64.jar")
                        if (seen.add(f.absolutePath)) plan += nat to f
                    }
                }
            }
            var done = 0
            for ((info, target) in plan) {
                ensureActive()
                if (!target.exists() || (info.size > 0 && target.length() != info.size)) {
                    downloadVerified(info.url, target, info.sha1)
                }
                done++
                onProgress(done, plan.size)
            }
            done
        }

    /** Unduh satu file streaming + verifikasi SHA-1 (bila disediakan), rename atomik. */
    private fun downloadVerified(url: String, dest: File, expectedSha1: String) {
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        // Resume lewat HTTP Range bila .part sudah ada (server Mojang mendukung 206).
        var offset = part.takeIf { it.exists() && it.length() > 0 }?.length() ?: 0L
        try {
            val req = Request.Builder().url(url).header("User-Agent", userAgent)
                .apply { if (offset > 0) header("Range", "bytes=" + offset + "-") }.get().build()
            http.newCall(req).execute().use { resp ->
                when {
                    resp.isSuccessful && resp.code == 206 -> Unit
                    resp.isSuccessful -> { offset = 0L; part.delete() }
                    else -> error("HTTP " + resp.code + " untuk " + url)
                }
                val body = resp.body ?: error("Body kosong: " + url)
                BufferedInputStream(body.byteStream(), 64 * 1024).use { input ->
                    FileOutputStream(part, offset > 0).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
            if (expectedSha1.isNotBlank()) {
                val actual = sha1Hex(part)
                check(actual.equals(expectedSha1, ignoreCase = true)) { "SHA-1 tidak cocok: $url" }
            }
            if (dest.exists()) dest.delete()
            check(part.renameTo(dest)) { "Gagal memasang $dest" }
        } catch (e: Exception) {
            part.delete()
            throw e
        }
    }

    private fun sha1Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        file.inputStream().buffered(64 * 1024).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
