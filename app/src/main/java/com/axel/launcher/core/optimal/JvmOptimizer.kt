package com.axel.launcher.core.optimal

import com.axel.launcher.core.optimal.device.DeviceProfile

/**
 * Konfigurasi JVM untuk Minecraft Java di Android (Bagian 6 AOE).
 * Hanya memakai argumen yang umum didukung OpenJDK 17/21.
 * TIDAK memakai flag yang tidak dikenal runtime (demi kompatibilitas).
 */
object JvmOptimizer {

    fun buildArgs(
        device: DeviceProfile,
        ramPlan: RamPlan,
        cpuPlan: CpuPlan,
        minecraftVersion: String,
    ): List<String> {
        val args = mutableListOf<String>()
        args += "-Xms${ramPlan.xmsMb}M"
        args += "-Xmx${ramPlan.heapMb}M"

        // GC: G1GC (low-pause) untuk heap besar/multi-core, SerialGC untuk HP kelas bawah
        val newJava = parseMajor(minecraftVersion) >= 1_17 || minecraftVersion.startsWith("1.21")
        if (ramPlan.gcMode == GcMode.LOW_PAUSE && newJava) {
            args += "-XX:+UseG1GC"
            args += "-XX:MaxGCPauseMillis=50"
            args += "-XX:G1NewSizePercent=20"
            args += "-XX:G1ReservePercent=15"
        } else {
            args += "-XX:+UseSerialGC"
        }

        if (cpuPlan.parallelGcEnabled && ramPlan.gcMode == GcMode.LOW_PAUSE) {
            args += "-XX:ParallelGCThreads=${cpuPlan.gcThreads}"
            args += "-XX:ConcGCThreads=${(cpuPlan.gcThreads / 2).coerceAtLeast(1)}"
        }

        // JIT & class loading: lebih agresif di preset atas, hemat di potato
        args += if (ramPlan.preset.ordinal >= 2) "-XX:+TieredCompilation" else "-XX:-TieredCompilation"

        // Thread kerja Minecraft (diambil runtime bila mendukung -D property ini)
        args += "-Daxel.workerThreads=${cpuPlan.workerThreads}"
        args += "-Daxel.chunkThreads=${cpuPlan.chunkLoaderThreads}"

        // Encoding & stabilitas umum
        args += "-Dfile.encoding=UTF-8"
        args += "-Dsun.jnu.encoding=UTF-8"
        return args
    }

    private fun parseMajor(v: String): Int {
        // "1.21.1" -> 121 ; "1.8.9" -> 18 format konsisten untuk komparasi kasar
        val parts = v.split('.').mapNotNull { it.toIntOrNull() }
        return if (parts.size >= 2) parts[0] * 100 + parts[1] else 0
    }

    /** Versi Java yang direkomendasikan per versi Minecraft (untuk RuntimeManager). */
    fun recommendedJava(minecraftVersion: String): Int = when {
        minecraftVersion.startsWith("1.21") -> 21
        minecraftVersion.startsWith("1.20.5") || minecraftVersion.startsWith("1.20.6") -> 21
        minecraftVersion.startsWith("1.20") -> 17
        minecraftVersion.startsWith("1.18") || minecraftVersion.startsWith("1.19") -> 17
        parseMajor(minecraftVersion) >= 117 -> 17
        else -> 8
    }
}
