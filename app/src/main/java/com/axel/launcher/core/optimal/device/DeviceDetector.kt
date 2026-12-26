package com.axel.launcher.core.optimal.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.axel.launcher.core.memory.MemoryGuard
import java.io.File

/** Kemampuan CPU terdeteksi (best-effort, tanpa root). */
data class CpuInfo(
    val coreCount: Int,
    val maxFreqKgHz: Long,          // frekuensi maksimum yang terbaca, 0 = tidak terbaca
    val hasNativeLITTLECluster: Boolean, // heuristik big.LITTLE dari /sys
    val supportedAbis: List<String>,
)

/** Kemampuan GPU terdeteksi dari renderer + profil OpenGL ES perangkat. */
data class GpuInfo(
    val renderer: String,
    val vendor: String,
    val glEsVersionText: String,
    val openGlEsMajor: Int,         // 0 bila tidak terbaca (emulator lama)
    val supportsVulkan: Boolean,    // FeatureInfo vulkan — hanya LAPORAN, tidak memaksa
    val isLowEnd: Boolean,
)

/** Potret lengkap perangkat — hasil satu kali deteksi, immutable, aman di StateFlow. */
data class DeviceProfile(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val abiPrimary: String,
    val memory: MemoryGuard.DeviceMemory,
    val recommendedHeapMb: Int,
    val safeMaxHeapMb: Int,
    val cpu: CpuInfo,
    val gpu: GpuInfo,
    val batterySaverOn: Boolean,
    /** Skor kasar 0..100 untuk memilih preset awal. */
    val capabilityScore: Int,
)

/**
 * Deteksi perangkat otomatis memakai API Android yang tersedia untuk
 * semua aplikasi (tanpa root): Build.*, ActivityManager, PowerManager,
 * PackageManager feature Vulkan, dan /sys untuk core/freq.
 * Semua pembacaan /sys bersifat best-effort dan gagal dengan aman.
 */
object DeviceDetector {

    fun detect(context: Context): DeviceProfile {
        val memory = MemoryGuard.inspect(context)
        val cpu = detectCpu()
        val gpu = detectGpu(context)
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        val batterySaver = pm.isPowerSaveMode
        val heap = MemoryGuard.recommendedHeapMb(memory)
        val safeMax = MemoryGuard.safeMaxHeapMb(memory)
        val score = capabilityScore(memory, cpu, gpu)
        return DeviceProfile(
            manufacturer = Build.MANUFACTURER ?: "?",
            model = Build.MODEL ?: "?",
            androidRelease = Build.VERSION.RELEASE ?: "?",
            sdkInt = Build.VERSION.SDK_INT,
            abiPrimary = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            memory = memory,
            recommendedHeapMb = heap,
            safeMaxHeapMb = safeMax,
            cpu = cpu,
            gpu = gpu,
            batterySaverOn = batterySaver,
            capabilityScore = score,
        )
    }

    private fun detectCpu(): CpuInfo {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        var maxFreq = 0L
        // baca cpu0..cpuN/cpufreq/cpuinfo_max_freq bila dapat diakses (tanpa root pun biasanya bisa)
        for (i in 0 until cores) {
            val f = File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            runCatching {
                if (f.exists()) {
                    val v = f.readText().trim().toLongOrNull() ?: 0L
                    if (v > maxFreq) maxFreq = v
                }
            }
        }
        // heuristik big.LITTLE: ada frekuensi maksimum yang jauh berbeda antar core
        var minFreq = Long.MAX_VALUE
        for (i in 0 until cores) {
            val f = File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            runCatching {
                if (f.exists()) {
                    val v = f.readText().trim().toLongOrNull() ?: 0L
                    if (v in 1 until minFreq) minFreq = v
                }
            }
        }
        val little = minFreq != Long.MAX_VALUE && maxFreq > minFreq * 13 / 10
        return CpuInfo(cores, maxFreq, little, Build.SUPPORTED_ABIS.toList())
    }

    private fun detectGpu(context: Context): GpuInfo {
        // Tanpa EGL context (agar tetap 100% ringan): nama dari Build + feature manager.
        val renderer = Build.HARDWARE ?: ""
        val pm = context.packageManager
        // FEATURE_VULKAN_VERSION bukan konstanta publik — pakai nama fitur resminya.
        val vulkan = pm.hasSystemFeature("android.hardware.vulkan.version")
        // OpenGL ES version dilaporkan runtime lewat ActivityManager device config.
        val am = context.getSystemService(ActivityManager::class.java)
        val glVer = runCatching {
            val cfg = am.deviceConfigurationInfo
            cfg?.glEsVersion ?: ""
        }.getOrDefault("")
        val major = glVer.substringBefore('.').toIntOrNull() ?: 0
        val lowEndKeywords = listOf("mali-400", "mali-t720", "adreno 306", "adreno 308", "powerd", "sgx")
        val isLow = major in 1..2 || lowEndKeywords.any { renderer.lowercase().contains(it) }
        return GpuInfo(
            renderer = renderer.ifBlank { Build.BOARD ?: "unknown" },
            vendor = Build.MANUFACTURER ?: "?",
            glEsVersionText = glVer.ifBlank { "unknown" },
            openGlEsMajor = major,
            supportsVulkan = vulkan,
            isLowEnd = isLow,
        )
    }

    private fun capabilityScore(m: MemoryGuard.DeviceMemory, cpu: CpuInfo, gpu: GpuInfo): Int {
        var score = 0
        score += when {
            m.totalMb >= 12_000 -> 40
            m.totalMb >= 8_000 -> 32
            m.totalMb >= 6_000 -> 24
            m.totalMb >= 4_000 -> 14
            else -> 6
        }
        score += when {
            cpu.coreCount >= 8 -> 25
            cpu.coreCount >= 6 -> 18
            cpu.coreCount >= 4 -> 10
            else -> 4
        }
        score += when {
            cpu.maxFreqKgHz >= 2_800_000 -> 20
            cpu.maxFreqKgHz >= 2_000_000 -> 14
            cpu.maxFreqKgHz >= 1_400_000 -> 8
            else -> 3
        }
        score += if (gpu.isLowEnd) 2 else if (gpu.openGlEsMajor >= 3) 15 else 8
        return score.coerceIn(0, 100)
    }
}
