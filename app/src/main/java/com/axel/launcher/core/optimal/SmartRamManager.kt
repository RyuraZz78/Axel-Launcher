package com.axel.launcher.core.optimal

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Debug
import com.axel.launcher.core.memory.MemoryGuard
import com.axel.launcher.core.memory.RamPreset
import com.axel.launcher.core.optimal.device.DeviceProfile

/**
 * Tekanan memori dalam satu bacaan (dari ActivityManager.MemoryInfo).
 * Dipakai adaptive engine untuk menurunkan preset saat RAM menipis.
 */
data class MemoryPressure(
    val availableMb: Long,
    val lowMemory: Boolean,          // info.lowMemory dari sistem
    val thresholdMb: Long,
    val level: Level,
) {
    enum class Level { NORMAL, TIGHT, CRITICAL }
}

data class RamPlan(
    val preset: RamPreset,
    val heapMb: Int,
    val xmsMb: Int,
    val gcMode: GcMode,
    val reason: String,
)

enum class GcMode { LOW_PAUSE, THROUGHPUT }

/**
 * Smart RAM Management (Bagian 2 AOE).
 * Tidak pernah mengalokasikan seluruh RAM: selalu menyisakan cadangan
 * untuk Android + tersedia sekarang, dan menghormati pilihan pengguna.
 */
object SmartRamManager {

    fun plan(device: DeviceProfile, preset: RamPreset, userHeapMb: Int?): RamPlan {
        val mem = device.memory
        val heap = RamPreset.resolve(userHeapMb, mem).let {
            // preset mengecualikan pilihan eksplisit pengguna
            if (userHeapMb == null) preset.heapFor(mem) else it
        }
        val xms = (heap / 2).coerceAtLeast(MemoryGuard.safeMinHeapMb(mem))
        val gc = if (heap >= 3072 || device.cpu.coreCount >= 6) GcMode.LOW_PAUSE else GcMode.THROUGHPUT
        return RamPlan(
            preset = preset, heapMb = heap, xmsMb = xms, gcMode = gc,
            reason = "RAM ${mem.totalMb}MB, aman s.d. ${device.safeMaxHeapMb}MB, preset ${preset.label}",
        )
    }

    fun pressure(context: Context): MemoryPressure {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val availMb = info.availMem / 1_000_000
        val level = when {
            info.lowMemory || availMb < 700 -> MemoryPressure.Level.CRITICAL
            availMb < 1500 -> MemoryPressure.Level.TIGHT
            else -> MemoryPressure.Level.NORMAL
        }
        return MemoryPressure(availMb, info.lowMemory, info.threshold / 1_000_000, level)
    }

    /** Heap native+jawa proses ini (untuk dashboard & deteksi tren, bukan untuk membunuh apa pun). */
    fun selfHeapMb(): Long {
        val nativeKb = Debug.getNativeHeapAllocatedSize() / 1024
        val javaKb = Runtime.getRuntime().totalMemory() / 1024
        return (nativeKb + javaKb) / 1024
    }

    /** Callback untuk ComponentCallbacks2.onTrimMemory launcher — tanpa menyimpan Context. */
    fun trimLevelName(level: Int): String = when (level) {
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> "COMPLETE"
        ComponentCallbacks2.TRIM_MEMORY_MODERATE -> "MODERATE"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> "RUNNING_CRITICAL"
        else -> "level=$level"
    }
}
