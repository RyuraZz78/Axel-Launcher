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
}
