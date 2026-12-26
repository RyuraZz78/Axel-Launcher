package com.axel.launcher.core.optimal

import com.axel.launcher.core.memory.RamPreset
import com.axel.launcher.core.optimal.device.DeviceProfile
import java.io.File
import kotlinx.serialization.Serializable

/** Preset Minecraft (Bagian 7 AOE). CUSTOM semua nilainya bisa diedit pengguna. */
@Serializable
enum class MinecraftProfileId(val presetLabel: String) {
    ULTRA_POTATO("Ultra Potato"),
    LOW_END("Low-End"),
    BALANCED("Balanced"),
    PERFORMANCE("Performance"),
    CUSTOM("Custom"),
}

@Serializable
data class MinecraftConfig(
    val profileId: MinecraftProfileId,
    val renderDistance: Int,
    val simulationDistance: Int,
    val entityDistancePercent: Int,
    val particleLevel: String,
    val textureScale: Float,
    val fpsCap: Int, // 0 = tanpa cap (tetap dikontrol ThermalManager)
    val mipmapLevels: Int,
    val smoothLighting: Boolean,
    val clouds: Boolean,
)

object MinecraftProfiles {

    fun forDevice(device: DeviceProfile): MinecraftConfig {
        val score = device.capabilityScore
        val gpu = device.gpu
        return when {
            score < 25 || gpu.isLowEnd && score < 40 -> ultraPotato()
            score < 45 -> lowEnd()
            score < 70 -> balanced()
            else -> performance(device)
        }
    }

    fun ultraPotato() = MinecraftConfig(
        MinecraftProfileId.ULTRA_POTATO, 2, 2, 50, "minimal", 0.5f,
        fpsCap = 30, mipmapLevels = 1, smoothLighting = false, clouds = false,
    )

    fun lowEnd() = MinecraftConfig(
        MinecraftProfileId.LOW_END, 4, 3, 75, "decreased", 0.75f,
        fpsCap = 45, mipmapLevels = 2, smoothLighting = false, clouds = false,
    )

    fun balanced() = MinecraftConfig(
        MinecraftProfileId.BALANCED, 6, 4, 100, "all", 1.0f,
        fpsCap = 60, mipmapLevels = 4, smoothLighting = true, clouds = true,
    )

    fun performance(device: DeviceProfile) = MinecraftConfig(
        MinecraftProfileId.PERFORMANCE,
        renderDistance = if (device.memory.totalMb >= 8_000) 10 else 8,
        simulationDistance = 6,
        entityDistancePercent = 125,
        particleLevel = "all",
        textureScale = 1.0f,
        fpsCap = 0,
        mipmapLevels = 4,
        smoothLighting = true,
        clouds = true,
    )

    /** Preset RAM yang sepadan dengan profil Minecraft, untuk SmartRamManager. */
    fun ramPresetFor(p: MinecraftProfileId): RamPreset = when (p) {
        MinecraftProfileId.ULTRA_POTATO -> RamPreset.ULTRA_LOW
        MinecraftProfileId.LOW_END -> RamPreset.LOW
        MinecraftProfileId.BALANCED -> RamPreset.BALANCED
        MinecraftProfileId.PERFORMANCE -> RamPreset.PERFORMANCE
        MinecraftProfileId.CUSTOM -> RamPreset.BALANCED
    }

    /**
     * Menulis key yang didukung game ke `options.txt` instance.
     * Hanya key standar Minecraft Java (aman, dapat dikembalikan kapan pun —
     * file asli dicadangkan sebagai options.txt.axel-bak sekali saja).
     */
    fun applyToOptions(gameDir: File, cfg: MinecraftConfig) {
        val options = File(gameDir, "options.txt")
        val backup = File(gameDir, "options.txt.axel-bak")
        val existing = mutableMapOf<String, String>()
        if (options.exists()) {
            if (!backup.exists()) runCatching { options.copyTo(backup) }
            options.readLines().forEach { line ->
                val idx = line.indexOf(':')
                if (idx > 0) existing[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        existing["renderDistance"] = cfg.renderDistance.toString()
        existing["simulationDistance"] = cfg.simulationDistance.toString()
        existing["entityDistanceScaling"] = "%.2f".format(cfg.entityDistancePercent / 100f)
        existing["particles"] = cfg.particleLevel
        existing["mipmapLevels"] = cfg.mipmapLevels.toString()
        existing["smoothLighting"] = if (cfg.smoothLighting) "true" else "false"
        existing["clouds"] = if (cfg.clouds) "fancy" else "off"
        if (cfg.fpsCap > 0) existing["framerateLimit"] = cfg.fpsCap.toString()
        // maxFps di versi lama = -1 tak terbatas; gunakan framerateLimit bila ada.
        // Texture scale bukan key vanilla: disimpan sebagai catatan Axel, diabaikan game.
        existing["axel.textureScale"] = cfg.textureScale.toString()

        val tmp = File(gameDir, "options.txt.tmp")
        tmp.writeText(existing.entries.joinToString("\n") { "${it.key}:${it.value}" } + "\n")
        tmp.renameTo(options)
    }

    /** Mengembalikan options.txt asli dari cadangan (semua perubahan dapat dibatalkan). */
    fun restoreOptions(gameDir: File): Boolean {
        val bak = File(gameDir, "options.txt.axel-bak")
        if (!bak.exists()) return false
        bak.copyTo(File(gameDir, "options.txt"), overwrite = true)
        return true
    }
}
