package com.axel.launcher.core.optimal

import com.axel.launcher.core.optimal.device.DeviceProfile

/**
 * Rencana thread CPU untuk JVM game (Bagian 3 AOE).
 * HANYA konfigurasi jumlah thread yang diserahkan ke JVM/Minecraft,
 * TIDAK ada overclock, tidak ubah governor, tidak sentuh kernel.
 */
data class CpuPlan(
    val workerThreads: Int,       // thread umum / IO pool Minecraft
    val chunkLoaderThreads: Int,  // paralelisme chunk gen/loading
    val gcThreads: Int,
    val parallelGcEnabled: Boolean,
    val notes: String,
)

object CpuOptimizer {

    fun plan(device: DeviceProfile, profileId: String): CpuPlan {
        val cores = device.cpu.coreCount.coerceAtLeast(2)
        val bigCores = if (device.cpu.hasNativeLITTLECluster) (cores / 2).coerceAtLeast(1) else cores
        // Sisakan 1 core untuk Android/render UI; jangan rakus semua core.
        val usable = (bigCores - 1).coerceAtLeast(1)

        val chunkThreads = when {
            profileId == "ultra_potato" -> 1
            profileId == "low_end" -> minOf(2, usable)
            usable >= 4 -> 3
            usable >= 2 -> 2
            else -> 1
        }
        val workers = when {
            profileId == "ultra_potato" -> maxOf(1, usable / 2)
            usable >= 4 -> usable - 1
            else -> usable
        }
        return CpuPlan(
            workerThreads = workers.coerceAtLeast(1),
            chunkLoaderThreads = chunkThreads,
            gcThreads = usable.coerceAtLeast(1),
            parallelGcEnabled = usable >= 2,
            notes = "cores=$cores bigLITTLE=${device.cpu.hasNativeLITTLECluster} usable=$usable freqKhz=${device.cpu.maxFreqKgHz}",
        )
    }
}
