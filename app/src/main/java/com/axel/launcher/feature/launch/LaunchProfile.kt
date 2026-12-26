package com.axel.launcher.feature.launch

import com.axel.launcher.core.memory.MemoryGuard
import com.axel.launcher.core.memory.RamPreset
import com.axel.launcher.feature.instance.Instance
import java.io.File

/** Hasil validasi launch — game TIDAK boleh dimulai bila error != null. */
data class LaunchValidation(val profile: LaunchProfile?, val error: String?)

/**
 * Profil peluncuran per instance: heap RAM divalidasi lewat MemoryGuard,
 * argumen JVM dasar, dan argumen game offline.
 *
 * Eksekusi Minecraft Java yang sebenarnya tetap membutuhkan runtime
 * OpenJDK-Android + jembatan LWJGL (modul native terpisah).
 */
data class LaunchProfile(
    val instanceId: String,
    val gameDir: File,
    val mainClass: String = "net.minecraft.client.main.Main",
    val jvmArgs: List<String>,
    val allocatedRamMb: Int,
) {
    fun toCommandLinePreview(): String =
        (jvmArgs + mainClass).joinToString(" ")
}

object LaunchProfileBuilder {

    /** Bangun dari instance — heap divalidasi aman lewat MemoryGuard. */
    fun build(instance: Instance, gameDir: File, device: MemoryGuard.DeviceMemory): LaunchValidation {
        val heap = RamPreset.resolve(instance.allocatedRamMb, device)
        MemoryGuard.validate(heap, device)?.let { return LaunchValidation(null, it) }
        val args = listOf(
            "-Xms" + (heap / 2) + "M",
            "-Xmx" + heap + "M",
            "-Djava.library.path=" + File(gameDir, "natives").absolutePath,
        ) + gameArgs(instance, gameDir)
        return LaunchValidation(
            LaunchProfile(instance.id, gameDir, jvmArgs = args, allocatedRamMb = heap), null,
        )
    }

    private fun gameArgs(instance: Instance, gameDir: File): List<String> = listOf(
        "--gameDir", gameDir.absolutePath,
        "--version", instance.minecraftVersion,
        "--accessToken", "0", // offline account; online auth adalah fitur terpisah
    )

    /** Java yang sebaiknya dipakai runtime untuk versi MC instance ini. */
    fun recommendedJavaVersion(instance: Instance): Int = when {
        instance.minecraftVersion.startsWith("1.21") -> 21
        instance.minecraftVersion.startsWith("1.20.5") || instance.minecraftVersion.startsWith("1.20.6") -> 21
        instance.minecraftVersion.startsWith("1.20") -> 17
        instance.minecraftVersion.startsWith("1.18") || instance.minecraftVersion.startsWith("1.19") -> 17
        else -> 17
    }
}
