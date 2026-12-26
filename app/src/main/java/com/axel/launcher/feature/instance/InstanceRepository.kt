package com.axel.launcher.feature.instance

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Penyimpanan instance berbasis file. Hanya menerima rootDir (File),
 * BUKAN Context — jadi tidak ada referensi Activity yang bisa bocor.
 * Semua I/O di Dispatchers.IO.
 */
class InstanceRepository(
    private val rootDir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val instancesRoot get() = File(rootDir, "instances").apply { mkdirs() }

    /** Path tanpa efek samping — TIDAK membuat folder (dulu: mkdirs() di sini = folder hantu + race dengan saveLocked). */
    fun instanceDir(id: String) = File(instancesRoot, id)

    /** Folder game — dibuat eksplisit hanya saat instance dibuat/disalin. */
    fun gameDir(id: String) = File(instanceDir(id), "game").apply { mkdirs() }
    fun modsDir(id: String) = File(gameDir(id), "mods").apply { mkdirs() }

    suspend fun list(): List<Instance> = withContext(io) {
        instancesRoot.listFiles().orEmpty()
            .mapNotNull { File(it, "instance.json").takeIf(File::exists) }
            .mapNotNull { runCatching { json.decodeFromString<Instance>(it.readText()) }.getOrNull() }
            .sortedByDescending { it.lastPlayedAtEpochMs ?: 0 }
    }

    suspend fun get(id: String): Instance? = withContext(io) {
        val f = File(instanceDir(id), "instance.json")
        if (!f.exists()) null else runCatching { json.decodeFromString<Instance>(f.readText()) }.getOrNull()
    }

    suspend fun create(template: Instance): Instance = withContext(io) {
        val inst = if (template.id.isBlank()) template.copy(id = UUID.randomUUID().toString()) else template
        saveLocked(inst)
        gameDir(inst.id); modsDir(inst.id)
        configDir(inst.id); resourcePacksDir(inst.id); shaderPacksDir(inst.id)
        savesDir(inst.id); screenshotsDir(inst.id); backupsDir(inst.id)
        inst
    }

    suspend fun rename(id: String, newName: String) = update(id) { it.copy(name = newName.trim()) }
    suspend fun setAllocatedRam(id: String, mb: Int) = update(id) { it.copy(allocatedRamMb = mb) }
    suspend fun recordSession(id: String, seconds: Long) = update(id) {
        it.copy(lastPlayedAtEpochMs = System.currentTimeMillis(),
            totalPlaytimeSeconds = it.totalPlaytimeSeconds + seconds)
    }
    suspend fun setModCount(id: String, count: Int) = update(id) { it.copy(modCount = count) }

    suspend fun duplicate(id: String, newName: String? = null): Instance? = withContext(io) {
        val src = get(id) ?: return@withContext null
        val copy = src.copy(id = UUID.randomUUID().toString(),
            name = newName ?: "${src.name} (salinan)", lastPlayedAtEpochMs = null, totalPlaytimeSeconds = 0)
        val dstGame = gameDir(copy.id)
        // Salin hanya gameDir (world/mods/config), BUKAN runtime bersama.
        gameDir(id).copyRecursively(dstGame, overwrite = false)
        saveLocked(copy)
        copy.copy(modCount = File(dstGame, "mods").listFiles()?.count { it.name.endsWith(".jar") && !it.name.endsWith(".disabled") } ?: 0)
            .also { saveLocked(it) }
    }

    suspend fun delete(id: String) = withContext(io) {
        instanceDir(id).deleteRecursively()
        Unit
    }

    private suspend fun update(id: String, transform: (Instance) -> Instance) {
        val cur = get(id) ?: return
        withContext(io) { saveLocked(transform(cur)) }
    }

    private fun saveLocked(inst: Instance) {
        // FIX crash tambah-instance: folder dibuat di SINI sebelum menulis.
        // Dulu instance.json ditulis ke folder yang belum ada -> FileNotFoundException
        // yang tidak tertangkap ViewModel -> aplikasi force close.
        val dir = instanceDir(inst.id).apply { mkdirs() }
        val f = File(dir, "instance.json")
        val tmp = File(dir, "instance.json.tmp")
        tmp.writeText(json.encodeToString(inst)) // file kecil: aman, bukan unduhan besar
        if (!tmp.renameTo(f)) { // rename atomik; fallback timpa bila FS menolak
            tmp.copyTo(f, overwrite = true); tmp.delete()
        }
    }

    // ── Struktur isolasi per instance (spec bagian 6) ──
    fun configDir(id: String) = File(gameDir(id), "config").apply { mkdirs() }
    fun resourcePacksDir(id: String) = File(gameDir(id), "resourcepacks").apply { mkdirs() }
    fun shaderPacksDir(id: String) = File(gameDir(id), "shaderpacks").apply { mkdirs() }
    fun savesDir(id: String) = File(gameDir(id), "saves").apply { mkdirs() }
    fun screenshotsDir(id: String) = File(gameDir(id), "screenshots").apply { mkdirs() }
    fun backupsDir(id: String) = File(instanceDir(id), "backups").apply { mkdirs() }
    fun loaderProfileFile(id: String) = File(instanceDir(id), "loader-profile.json")

    suspend fun ensureIsolationDirs(id: String) = withContext(io) {
        configDir(id); resourcePacksDir(id); shaderPacksDir(id); savesDir(id); screenshotsDir(id); backupsDir(id)
    }

    suspend fun updateInstance(id: String, transform: (Instance) -> Instance) = update(id, transform)

    suspend fun setStatus(id: String, status: InstanceStatus, error: String? = null) =
        update(id) { it.copy(status = status, lastError = error) }

    suspend fun setLoader(id: String, loader: LoaderType, loaderVersion: String?) =
        update(id) { it.copy(loader = loader, loaderVersion = loaderVersion) }

    suspend fun refreshModCount(id: String): Int = withContext(io) {
        val n = modsDir(id).listFiles()?.count {
            (it.name.endsWith(".jar", true)) && !it.name.endsWith(".disabled", true)
        } ?: 0
        setModCount(id, n); n
    }

    suspend fun backupInstance(id: String): File? = withContext(io) {
        val src = instanceDir(id); if (!src.exists()) return@withContext null
        val dir = backupsDir(id)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val zip = File(dir, "backup-" + stamp + ".zip")
        val tmp = File(dir, "backup-" + stamp + ".zip.part")
        val sep = File.separator
        java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(tmp), 64 * 1024)).use { zos ->
            src.walkTopDown().forEach { f ->
                if (f.isFile && !f.absolutePath.replace('\\','/').contains("/backups/")) {
                    val rel = f.relativeTo(src).path.replace('\\', '/')
                    zos.putNextEntry(java.util.zip.ZipEntry(rel))
                    f.inputStream().buffered(64 * 1024).use { it.copyTo(zos, 64 * 1024) }
                    zos.closeEntry()
                }
            }
        }
        if (!tmp.renameTo(zip)) { tmp.copyTo(zip, overwrite = true); tmp.delete() }
        zip
    }

    suspend fun exportInstance(id: String, dest: File) = withContext(io) {
        requireNotNull(get(id)) { "Instance tidak ditemukan: $id" }
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".part")
        val src = instanceDir(id)
        java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(tmp), 64 * 1024)).use { zos ->
            src.walkTopDown().forEach { f ->
                if (f.isFile && !f.absolutePath.replace('\\','/').contains("/backups/")) {
                    val rel = f.relativeTo(src).path.replace('\\', '/')
                    zos.putNextEntry(java.util.zip.ZipEntry(rel))
                    f.inputStream().buffered(64 * 1024).use { it.copyTo(zos, 64 * 1024) }
                    zos.closeEntry()
                }
            }
        }
        if (dest.exists()) dest.delete()
        check(tmp.renameTo(dest)) { "Gagal menulis export: " + dest.name }
        dest
    }

    suspend fun importInstance(zipFile: File, newName: String? = null): Instance = withContext(io) {
        require(zipFile.exists() && zipFile.length() > 0) { "File import kosong atau tidak ada." }
        val newId = UUID.randomUUID().toString()
        val targetRoot = instanceDir(newId).apply { mkdirs() }
        val canonicalRoot = targetRoot.canonicalPath
        java.util.zip.ZipInputStream(java.io.BufferedInputStream(zipFile.inputStream(), 64 * 1024)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val rel = entry.name.replace('\\', '/').trimStart('/')
                val dest = File(targetRoot, rel)
                require(dest.canonicalPath.startsWith(canonicalRoot + File.separator) || dest.canonicalPath == canonicalRoot) {
                    "Entry zip tidak aman: " + entry.name
                }
                if (!entry.isDirectory) {
                    dest.parentFile?.mkdirs()
                    java.io.FileOutputStream(dest).use { out -> zip.copyTo(out, 64 * 1024) }
                }
                zip.closeEntry(); entry = zip.nextEntry
            }
        }
        val metaFile = File(targetRoot, "instance.json")
        require(metaFile.exists()) { "Zip tidak berisi instance.json — bukan export instance Axel." }
        val meta = runCatching { json.decodeFromString<Instance>(metaFile.readText()) }
            .getOrElse { throw IllegalStateException("instance.json rusak: " + it.message) }
        val imported = meta.copy(id = newId, name = newName?.ifBlank { null } ?: meta.name,
            lastPlayedAtEpochMs = null, totalPlaytimeSeconds = 0)
        saveLocked(imported)
        imported
    }

    suspend fun inspect(id: String): InstanceRepairReport = withContext(io) {
        val inst = get(id) ?: throw IllegalStateException("Instance tidak ditemukan: $id")
        val problems = mutableListOf<String>()
        val fixed = mutableListOf<String>()
        if (!File(instanceDir(id), "instance.json").exists()) problems += "instance.json hilang"
        listOf("game", "game/mods", "game/config", "game/saves", "game/resourcepacks", "game/shaderpacks", "game/screenshots")
            .forEach { rel ->
                val d = File(instanceDir(id), rel)
                if (!d.exists()) { d.mkdirs(); fixed += "Membuat folder " + rel }
            }
        if (inst.loader != LoaderType.VANILLA && !loaderProfileFile(id).exists()) {
            problems += "Profil loader (" + inst.loader + ") belum terpasang — jalankan Perbaiki untuk mengunduhnya ulang."
        }
        InstanceRepairReport(inst, problems, fixed)
    }
}

data class InstanceRepairReport(val instance: Instance, val problems: List<String>, val fixed: List<String>) {
    val ok: Boolean get() = problems.isEmpty()
}
