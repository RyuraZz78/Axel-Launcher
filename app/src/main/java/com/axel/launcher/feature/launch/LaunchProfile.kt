package com.axel.launcher.feature.launch

import com.axel.launcher.core.memory.MemoryGuard
import com.axel.launcher.core.memory.RamPreset
import com.axel.launcher.core.optimal.JvmOptimizer
import com.axel.launcher.core.optimal.OptimizationPlan
import com.axel.launcher.core.optimal.SmartRamManager
import com.axel.launcher.feature.instance.Instance
import java.io.File

/** Hasil validasi launch — game TIDAK boleh dimulai bila error != null. */
data class LaunchValidation(val profile: LaunchProfile?, val error: String?)

/**
 * Profil peluncuran per instance, kini dibangun dari rencana AOE:
 * heap dari SmartRamManager (menghormati pilihan eksplisit pengguna,
 * di-cap ke batas aman), argumen JVM dari JvmOptimizer.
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
    val optimizationPlan: OptimizationPlan? = null,
) {
    fun toCommandLinePreview(): String =
        (jvmArgs + mainClass).joinToString(" ")
}

object LaunchProfileBuilder {

    /** Bangun dari instance saja (tanpa evaluasi AOE penuh) — heap tetap divalidasi aman. */
    fun build(instance: Instance, gameDir: File, device: MemoryGuard.DeviceMemory): LaunchValidation {
        val heap = RamPreset.resolve(instance.allocatedRamMb, device)
        MemoryGuard.validate(heap, device)?.let { return LaunchValidation(null, it) }
        val args = listOf(
            "-Xms${heap / 2}M",
            "-Xmx${heap}M",
            "-Djava.library.path=${File(gameDir, "natives").absolutePath}",
        ) + gameArgs(instance, gameDir)
        return LaunchValidation(
            LaunchProfile(instance.id, gameDir, jvmArgs = args, allocatedRamMb = heap), null,
        )
    }

    /** Bangun dari OptimizationPlan AOE — jalur utama saat tombol Play ditekan. */
    fun build(instance: Instance, gameDir: File, plan: OptimizationPlan): LaunchValidation {
        val device = plan.device.memory
        MemoryGuard.validate(plan.ram.heapMb, device)?.let { return LaunchValidation(null, it) }
        val args = plan.jvmArgs + listOf(
            "-Djava.library.path=${File(gameDir, "natives").absolutePath}",
        ) + gameArgs(instance, gameDir)
        return LaunchValidation(
            LaunchProfile(instance.id, gameDir, jvmArgs = args,
                allocatedRamMb = plan.ram.heapMb, optimizationPlan = plan), null,
        )
    }

    private fun gameArgs(instance: Instance, gameDir: File): List<String> = listOf(
        "--gameDir", gameDir.absolutePath,
        "--version", instance.minecraftVersion,
        "--accessToken", "0", // offline account; online auth adalah fitur terpisah
    )


    /** Java yang sebaiknya dipakai runtime untuk versi MC instance ini. */
    fun recommendedJavaVersion(instance: Instance): Int =
        JvmOptimizer.recommendedJava(instance.minecraftVersion)
}
