package com.axel.launcher.feature.instance

import kotlinx.serialization.Serializable

enum class LoaderType { VANILLA, FABRIC, FORGE, NEOFORGE, QUILT }

/**
 * Satu instance = satu folder terisolasi (filesDir/instances/<id>/)
 * berisi gameDir, mods/, dan instance.json ini. Runtime Java & aset
 * bersama di-cache terpisah oleh RuntimeManager (bukan disalin per instance).
 */
@Serializable
data class Instance(
    val id: String,
    val name: String,
    val minecraftVersion: String,          // mis. "1.21.1"
    val loader: LoaderType = LoaderType.VANILLA,
    val loaderVersion: String? = null,     // mis. Fabric loader "0.16.9"
    val allocatedRamMb: Int = 1024,        // divalidasi MemoryGuard sebelum disimpan
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val lastPlayedAtEpochMs: Long? = null,
    val totalPlaytimeSeconds: Long = 0,
    val modCount: Int = 0,                 // diperbarui saat mod di-enable/disable/unduh
) {
    val isMissingPlayData get() = lastPlayedAtEpochMs == null
}

@Serializable
data class InstanceIndex(val ids: List<String> = emptyList())
