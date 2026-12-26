package com.axel.launcher.feature.instance

import kotlinx.serialization.Serializable

enum class LoaderType { VANILLA, FABRIC, FORGE, NEOFORGE, QUILT }

/** Status pemasangan sebuah instance — ditampilkan apa adanya di dashboard. */
enum class InstanceStatus { BELUM_DIUNDUH, MENGUNDUH, TERPASANG, RUSAK, PERLU_PERBAIKAN }

/**
 * Satu instance = satu folder terisolasi lengkap:
 *   instances/<id>/
 *     instance.json   — metadata ini
 *     game/           — game dir yang dilewatkan ke Minecraft (--gameDir)
 *       mods/  resourcepacks/  shaderpacks/  config/  saves/  screenshots/
 *     backups/        — arsip .zip sebelum hapus / ubah penting
 * Runtime Java & aset/libraries Mojang TETAP bersama (immutable, terverifikasi
 * SHA-1) di minecraftRoot — tidak disalin per instance. Yang tidak pernah
 * dibagi: game/, mods/, config/, saves/, resourcepacks/.
 */
@Serializable
data class Instance(
    val id: String,
    val name: String,
    val minecraftVersion: String,          // mis. "1.21.1"
    val loader: LoaderType = LoaderType.VANILLA,
    val loaderVersion: String? = null,     // versi loader terpasang, mis. Fabric "0.16.9"
    val allocatedRamMb: Int = 1024,        // divalidasi MemoryGuard sebelum disimpan
    val javaRuntime: String = "JRE17",     // runtime terpasang/dipilih
    val resolutionWidth: Int = 1280,
    val resolutionHeight: Int = 720,
    val extraJvmArgs: String = "",         // argumen JVM tambahan dari pengguna (satu per baris/spasi)
    val status: InstanceStatus = InstanceStatus.BELUM_DIUNDUH,
    var lastError: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val lastPlayedAtEpochMs: Long? = null,
    val totalPlaytimeSeconds: Long = 0,
    val modCount: Int = 0,
) {
    val isMissingPlayData get() = lastPlayedAtEpochMs == null
    /** Label loader untuk UI: "Vanilla" / "Fabric 0.16.9". */
    fun loaderLabel(): String =
        if (loader == LoaderType.VANILLA) "Vanilla" else loader.name.lowercase().replaceFirstChar { it.titlecase() } +
            (loaderVersion?.let { " $it" } ?: "")
}

@Serializable
data class InstanceIndex(val ids: List<String> = emptyList())
