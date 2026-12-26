package com.axel.launcher.feature.launch

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Klien mod loader dari metadata RESMI masing-masing proyek — kompatibilitas
 * SELALU ditentukan metadata server, tidak pernah diasumsikan:
 *  - Fabric:    https://meta.fabricmc.net/v2/versions/{loader,game}
 *  - Quilt:     https://meta.quiltmc.org/v3/versions/{loader,game}
 *  - Forge:     https://files.minecraftforge.net/maven/net/minecraftforge/forge/maven-metadata.xml
 *               (+ daftar dari https://files.minecraftforge.net/api/versions/minecraft)
 *  - NeoForge:  https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml
 *
 * Hasil instalasi disimpan sebagai [LoaderProfile] (loader-profile.json di
 * folder instance) yang dibaca RuntimeManager.buildLaunchSpec: classpath
 * loader ditambahkan SETELAH library Mojang & SEBELUM client.jar, mainClass
 * dan argumen loader diteruskan apa adanya dari metadata resmi. Semua
 * unduhan streaming + verifikasi SHA-1 bila metadata menyediakannya, ditulis
 * ke .part lalu rename atomik. File yang sudah ada & cocok tidak diunduh ulang.
 */

@Serializable
data class FabricLoaderEntry(val loader: FabricLoaderVersion? = null, val game: FabricGameVersion? = null)
@Serializable
data class FabricLoaderVersion(val version: String = "", val stable: Boolean = false)
@Serializable
data class FabricGameVersion(val version: String = "", val stable: Boolean = false)
@Serializable
data class FabricProfileDto(
    val id: String = "",
    val inheritJson: String = "",
    val mainClass: String = "",
    val libraries: List<FabricLibraryDto> = emptyList(),
)
@Serializable
data class FabricLibraryDto(
    val name: String = "",
    val url: String = "",
    val sha1: String = "",
    val size: Long = 0,
)

/** Profil loader terpasang — disimpan per instance (loader-profile.json). */
@Serializable
data class LoaderProfile(
    val loader: String = "vanilla",               // fabric | quilt | forge | neoforge
    val minecraftVersion: String = "",
    val loaderVersion: String = "",
    val mainClass: String = "",
    val classpathJars: List<String> = emptyList(), // path absolut, urut prioritas
    val jvmArgs: List<String> = emptyList(),
    val gameArgs: List<String> = emptyList(),      // argumen loader (mis. --tweakClass)
    val forgeVersionJson: String = "",             // version.json Forge mentah (untuk repair/cek)
)

class ModLoaderException(message: String) : Exception(message)

class ModLoaderClient(
    private val http: OkHttpClient = OkHttpClient(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    val userAgent = "AxelLauncher/0.9.5 (mod loader installer)"

    private fun getText(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", userAgent).get().build()
        http.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "HTTP " + resp.code + " untuk " + url }
            return resp.body?.string() ?: error("Body kosong: " + url)
        }
    }

    private fun downloadStreaming(url: String, dest: File, sha1: String, onProgress: (Float) -> Unit) {
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        try {
            var offset = part.takeIf { it.exists() && it.length() > 0 }?.length() ?: 0L
            val builder = Request.Builder().url(url).header("User-Agent", userAgent)
            if (offset > 0) builder.header("Range", "bytes=" + offset + "-")
            http.newCall(builder.get().build()).execute().use { resp ->
                when {
                    resp.isSuccessful && resp.code == 206 -> { /* resume diterima */ }
                    resp.isSuccessful -> { offset = 0L; part.delete() } // server menolak range → mulai dari nol
                    else -> throw IllegalStateException("HTTP " + resp.code + " untuk " + url)
                }
                val body = resp.body ?: error("Body kosong: " + url)
                val total = body.contentLength().takeIf { it > 0 }?.let { it + offset } ?: -1L
                BufferedInputStream(body.byteStream(), 64 * 1024).use { input ->
                    FileOutputStream(part, offset > 0).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = offset
                        var lastPct = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; onProgress(done.toFloat() / total) }
                            } else onProgress(-1f)
                        }
                    }
                }
            }
            if (sha1.isNotBlank()) {
                val actual = sha1Hex(part)
                check(actual.equals(sha1, ignoreCase = true)) { "SHA-1 tidak cocok: " + url }
            }
            if (dest.exists()) dest.delete()
            check(part.renameTo(dest)) { "Gagal memasang " + dest.name }
        } catch (e: Exception) {
            if (e is ModLoaderException) throw e
            part.delete(); throw e
        }
    }

    private fun sha1Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        file.inputStream().buffered(64 * 1024).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun mavenFile(root: File, coord: String): File? {
        val p = coord.split(":"); if (p.size < 3) return null
        val version = p[2]; val classifier = p.getOrNull(3)
        val name = p[1] + "-" + version + (if (!classifier.isNullOrBlank()) "-" + classifier else "") + ".jar"
        return File(File(File(File(root, p[0].replace('.', '/')), p[1]), version), name)
    }

    private fun installMavenLibraries(
        coords: List<Pair<String, Pair<String, String>>>, libsRoot: File,
        onProgress: (String, Float) -> Unit,
    ): List<String> {
        val jars = mutableListOf<String>()
        for ((coord, urlSha) in coords) {
            val (url, sha1) = urlSha
            val f = mavenFile(libsRoot, coord) ?: continue
            if (!(f.exists() && f.length() > 0 && (sha1.isBlank() || sha1Hex(f).equals(sha1, true)))) {
                downloadStreaming(url, f, sha1) { p -> onProgress(f.name, p) }
            }
            jars += f.absolutePath
        }
        return jars
    }

    // ───────────────────────── Fabric ─────────────────────────

    suspend fun fabricLoaderVersions(): List<String> = withContext(io) {
        val arr = json.decodeFromString<List<FabricLoaderVersion>>(
            getText("https://meta.fabricmc.net/v2/versions/loader"))
        arr.map { it.version }
    }

    suspend fun fabricGames(): List<String> = withContext(io) {
        json.decodeFromString<List<FabricGameVersion>>(
            getText("https://meta.fabricmc.net/v2/versions/game")).map { it.version }
    }

    /** Profil Fabric resmi untuk satu pasang (MC, loader). URL dari meta.fabricmc.net. */
    suspend fun fabricProfile(mcVersion: String, loaderVersion: String): FabricProfileDto = withContext(io) {
        json.decodeFromString<FabricProfileDto>(
            getText("https://meta.fabricmc.net/v2/versions/loader/" + mcVersion + "/" + loaderVersion + "/profile/json"))
    }

    suspend fun installFabric(
        mcVersion: String, loaderVersion: String, libsRoot: File,
        onProgress: (String, Float) -> Unit = { _, _ -> },
    ): LoaderProfile = withContext(io) {
        val games = fabricGames()
        if (mcVersion !in games) throw ModLoaderException("Minecraft $mcVersion tidak ada di metadata Fabric (meta.fabricmc.net) — pilih versi lain.")
        val dto = fabricProfile(mcVersion, loaderVersion)
        val coords = dto.libraries.map { lib ->
            val url = lib.url.takeIf { it.isNotBlank() } ?: "https://maven.fabricmc.net/"
            lib.name to (url.removeSuffix("/") + "/" + mavenPath(lib.name) to lib.sha1)
        }
        val jars = installMavenLibraries(coords, libsRoot, onProgress)
        LoaderProfile(loader = "fabric", minecraftVersion = mcVersion, loaderVersion = loaderVersion,
            mainClass = dto.mainClass.ifBlank { "net.fabricmc.loader.impl.launch.knot.KnotClient" },
            classpathJars = jars,
            jvmArgs = listOf("-Dfabric.addMods=" + File(libsRoot, "mods").absolutePath))
    }

    private fun mavenPath(coord: String): String {
        val p = coord.split(":"); if (p.size < 3) return coord.replace(':', '/')
        val classifier = p.getOrNull(3)
        val name = p[1] + "-" + p[2] + (if (!classifier.isNullOrBlank()) "-" + classifier else "") + ".jar"
        return p[0].replace('.', '/') + "/" + p[1] + "/" + p[2] + "/" + name
    }

    // ───────────────────────── Quilt ─────────────────────────

    suspend fun quiltLoaderVersions(): List<String> = withContext(io) {
        json.decodeFromString<List<FabricLoaderVersion>>(
            getText("https://meta.quiltmc.org/v3/versions/loader")).map { it.version }
    }

    suspend fun quiltGames(): List<String> = withContext(io) {
        json.decodeFromString<List<FabricGameVersion>>(
            getText("https://meta.quiltmc.org/v3/versions/game")).map { it.version }
    }

    suspend fun installQuilt(
        mcVersion: String, loaderVersion: String, libsRoot: File,
        onProgress: (String, Float) -> Unit = { _, _ -> },
    ): LoaderProfile = withContext(io) {
        val games = quiltGames()
        if (mcVersion !in games) throw ModLoaderException("Minecraft $mcVersion tidak ada di metadata Quilt (meta.quiltmc.org) — pilih versi lain.")
        val dto = json.decodeFromString<FabricProfileDto>(
            getText("https://meta.quiltmc.org/v3/versions/loader/" + mcVersion + "/" + loaderVersion + "/profile/json"))
        val coords = dto.libraries.map { lib ->
            val url = lib.url.takeIf { it.isNotBlank() } ?: "https://maven.quiltmc.org/repository/release/"
            lib.name to (url.removeSuffix("/") + "/" + mavenPath(lib.name) to lib.sha1)
        }
        val jars = installMavenLibraries(coords, libsRoot, onProgress)
        LoaderProfile(loader = "quilt", minecraftVersion = mcVersion, loaderVersion = loaderVersion,
            mainClass = dto.mainClass.ifBlank { "org.quiltmc.loader.impl.launch.knot.KnotClient" },
            classpathJars = jars)
    }

    // ───────────────────────── Forge ─────────────────────────

    /** Daftar versi MC yang punya Forge (API resmi files.minecraftforge.net). */
    suspend fun forgeMinecraftVersions(): List<String> = withContext(io) {
        val text = getText("https://files.minecraftforge.net/api/versions/minecraft")
        // Respons: array-of-arrays [[mcVersion, ...], ...] — ambil semua string yang tampak seperti versi.
        val all = Regex("\\"(\\d+\\.\\d+(?:\\.\\d+)?)\\"").findAll(text).map { it.groupValues[1] }.toList()
        all.distinct()
    }

    /** Versi Forge yang kompatibel untuk satu versi MC (dari maven-metadata resmi). */
    suspend fun forgeVersionsFor(mcVersion: String): List<String> = withContext(io) {
        val xml = getText("https://files.minecraftforge.net/maven/net/minecraftforge/forge/maven-metadata.xml")
        val versions = Regex("<version>([^<]+)</version>").findAll(xml).map { it.groupValues[1] }.toList()
        val matched = versions.filter { it.startsWith(mcVersion + "-") }
        if (matched.isEmpty()) throw ModLoaderException("Tidak ada Forge untuk Minecraft $mcVersion di metadata resmi Forge.")
        // Urutkan: versi installer terbaru dulu (bandingkan segmen angka).
        matched.sortedWith(compareByDescending { v ->
            v.substringAfter("-").split(".").mapNotNull { it.toIntOrNull() }.let { nums ->
                var acc = 0L; nums.forEach { acc = acc * 1000 + it }; acc
            }
        })
    }

    /**
     * Pasang Forge: unduh installer jar resmi, ekstrak version.json-nya,
     * lalu unduh semua library dari dalamnya ke cache bersama.
     * Catatan jujur: prosesor installer Forge (ForgeInstall) tidak dijalankan di
     * Android — library hasil ekstraksi version.json dipakai langsung sebagai
     * classpath + mainClass dari version.json itu (cara yang sama dipakai
     * launcher non-resmi lain untuk profil Forge).
     */
    suspend fun installForge(
        mcVersion: String, forgeVersion: String, libsRoot: File, instanceLibsRoot: File,
        onProgress: (String, Float) -> Unit = { _, _ -> },
    ): LoaderProfile = withContext(io) {
        val installer = File(instanceLibsRoot, "forge-installer-" + forgeVersion + ".jar")
        val url = "https://files.minecraftforge.net/maven/net/minecraftforge/forge/" + forgeVersion +
            "/forge-" + forgeVersion + "-installer.jar"
        if (!(installer.exists() && installer.length() > 0)) {
            downloadStreaming(url, installer, "") { p -> onProgress(installer.name, p) }
        }
        var versionJsonText: String? = null
        var installerMain: String? = null
        java.util.zip.ZipInputStream(BufferedInputStream(installer.inputStream(), 64 * 1024)).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                when {
                    e.name == "version.json" -> versionJsonText = zip.readBytes().toString(Charsets.UTF_8)
                    e.name == "META-INF/MANIFEST.MF" -> {
                        val mf = zip.readBytes().toString(Charsets.UTF_8)
                        installerMain = Regex("(?m)^Main-Class:\\s*(.+)$").find(mf)?.groupValues?.get(1)?.trim()
                    }
                }
                zip.closeEntry(); e = zip.nextEntry
            }
        }
        val text = versionJsonText ?: throw ModLoaderException("Installer Forge $forgeVersion tidak berisi version.json — unduhan mungkin rusak, coba lagi.")
        val detail = json.decodeFromString<FabricProfileDto>(text)
        val coords = mutableListOf<Pair<String, Pair<String, String>>>()
        for (lib in detail.libraries) {
            val art = lib.url // di version.json Forge, url library kosong → maven pusat
            val u = if (art.isNotBlank()) art.removeSuffix("/") + "/" + mavenPath(lib.name)
                    else "https://repo1.maven.org/maven2/" + mavenPath(lib.name)
            coords += lib.name to (u to lib.sha1)
        }
        val jars = installMavenLibraries(coords, libsRoot, onProgress)
        val installerJar = installer.absolutePath
        LoaderProfile(loader = "forge", minecraftVersion = mcVersion, loaderVersion = forgeVersion,
            mainClass = detail.mainClass.ifBlank { installerMain ?: "net.minecraft.client.main.Main" },
            classpathJars = listOf(installerJar) + jars,
            forgeVersionJson = text)
    }

    // ───────────────────────── NeoForge ─────────────────────────

    /** Semua versi NeoForge dari maven-metadata resmi NeoForged. */
    suspend fun neoForgeAllVersions(): List<String> = withContext(io) {
        val xml = getText("https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml")
        Regex("<version>([^<]+)</version>").findAll(xml).map { it.groupValues[1] }.toList()
    }

    /** Versi NeoForge yang kompatibel untuk satu versi MC (awalan "<mc>-"). */
    suspend fun neoForgeVersionsFor(mcVersion: String): List<String> = withContext(io) {
        val all = neoForgeAllVersions().filter { it.startsWith(mcVersion + "-") || it.startsWith(mcVersion + ".") }
        if (all.isEmpty()) throw ModLoaderException("Tidak ada NeoForge untuk Minecraft $mcVersion di metadata resmi NeoForged.")
        all.sortedWith(compareByDescending { v ->
            v.split("-", ".").mapNotNull { it.toIntOrNull() }.let { nums -> var acc = 0L; nums.forEach { acc = acc * 1000 + it }; acc }
        })
    }

    /**
     * Pasang NeoForge: unduh installer universal resmi, ekstrak version.json,
     * unduh semua library darinya (sama seperti Forge di atas).
     */
    suspend fun installNeoForge(
        mcVersion: String, neoVersion: String, libsRoot: File, instanceLibsRoot: File,
        onProgress: (String, Float) -> Unit = { _, _ -> },
    ): LoaderProfile = withContext(io) {
        val installer = File(instanceLibsRoot, "neoforge-installer-" + neoVersion + ".jar")
        val url = "https://maven.neoforged.net/releases/net/neoforged/neoforge/" + neoVersion +
            "/neoforge-" + neoVersion + "-installer.jar"
        if (!(installer.exists() && installer.length() > 0)) {
            downloadStreaming(url, installer, "") { p -> onProgress(installer.name, p) }
        }
        var versionJsonText: String? = null
        java.util.zip.ZipInputStream(BufferedInputStream(installer.inputStream(), 64 * 1024)).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                if (e.name == "version.json") versionJsonText = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry(); e = zip.nextEntry
            }
        }
        val text = versionJsonText ?: throw ModLoaderException("Installer NeoForge $neoVersion tidak berisi version.json — unduhan mungkin rusak, coba lagi.")
        val detail = json.decodeFromString<FabricProfileDto>(text)
        val coords = detail.libraries.map { lib ->
            val u = if (lib.url.isNotBlank()) lib.url.removeSuffix("/") + "/" + mavenPath(lib.name)
                    else "https://repo1.maven.org/maven2/" + mavenPath(lib.name)
            lib.name to (u to lib.sha1)
        }
        val jars = installMavenLibraries(coords, libsRoot, onProgress)
        LoaderProfile(loader = "neoforge", minecraftVersion = mcVersion, loaderVersion = neoVersion,
            mainClass = detail.mainClass.ifBlank { "net.minecraft.client.main.Main" },
            classpathJars = listOf(installer.absolutePath) + jars,
            forgeVersionJson = text)
    }

    /** Tulis/baca profil loader sebuah instance. */
    suspend fun saveProfile(dir: File, profile: LoaderProfile) = withContext(io) {
        dir.mkdirs()
        val f = File(dir, "loader-profile.json")
        val tmp = File(dir, "loader-profile.json.tmp")
        tmp.writeText(json.encodeToString(profile))
        if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
    }

    suspend fun readProfile(file: File): LoaderProfile? = withContext(io) {
        if (!file.exists()) null else runCatching { json.decodeFromString<LoaderProfile>(file.readText()) }.getOrNull()
    }

    /** Cek kompatibilitas kasar sebelum instalasi (dipakai wizard & pesan error jelas). */
    suspend fun checkCompatibility(loader: String, mcVersion: String): Result<Unit> = runCatching {
        when (loader.lowercase()) {
            "fabric" -> { val g = fabricGames(); check(mcVersion in g) { "Minecraft $mcVersion tidak didukung Fabric loader (meta.fabricmc.net)." } }
            "quilt" -> { val g = quiltGames(); check(mcVersion in g) { "Minecraft $mcVersion tidak didukung Quilt loader (meta.quiltmc.org)." } }
            "forge" -> { forgeVersionsFor(mcVersion) }
            "neoforge" -> { neoForgeVersionsFor(mcVersion) }
            else -> Unit
        }
    }
}
