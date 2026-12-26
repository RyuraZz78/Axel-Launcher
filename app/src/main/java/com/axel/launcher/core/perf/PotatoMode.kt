package com.axel.launcher.core.perf

/** Profil "HP Kentang" / Ultra Low-End. Semua keputusan UI/perf membaca dari sini. */
enum class PerfProfile { FULL, BALANCED, POTATO }

/**
 * Nilai turunan satu tempat. Dipakai Compose (blur, animasi), Coil (cache),
 * background (resolusi video), dan downloader (throttle progress).
 */
data class PerfTuning(
    val profile: PerfProfile,
    val uiCacheMb: Int,              // batas memory cache Coil/UI
    val diskCacheMb: Int,
    val enableRealtimeBlur: Boolean, // false di Potato -> hemat GPU overdraw
    val reduceAnimations: Boolean,   // throttle saat battery saver / unduhan berat
    val backgroundMaxWidthPx: Int?,  // null = resolusi layar penuh
    val videoBitrateCapKbps: Int?,   // null = tanpa batas
    val maxConcurrentDownloads: Int,
) {
    companion object {
        fun forProfile(p: PerfProfile, screenWidthPx: Int): PerfTuning = when (p) {
            PerfProfile.FULL -> PerfTuning(p, 96, 512, enableRealtimeBlur = true,
                reduceAnimations = false, backgroundMaxWidthPx = null,
                videoBitrateCapKbps = null, maxConcurrentDownloads = 3)
            PerfProfile.BALANCED -> PerfTuning(p, 48, 256, enableRealtimeBlur = true,
                reduceAnimations = false, backgroundMaxWidthPx = (screenWidthPx * 0.75).toInt(),
                videoBitrateCapKbps = 4000, maxConcurrentDownloads = 2)
            PerfProfile.POTATO -> PerfTuning(p, 16, 64, enableRealtimeBlur = false,
                reduceAnimations = true, backgroundMaxWidthPx = 720,
                videoBitrateCapKbps = 1200, maxConcurrentDownloads = 1)
        }
        /** Otomatis dari total RAM: <=3.5GB -> POTATO, <=6GB -> BALANCED, else FULL. */
        fun auto(totalRamBytes: Long, screenWidthPx: Int): PerfTuning {
            val gb = totalRamBytes / 1_000_000_000.0
            val p = when { gb <= 3.5 -> PerfProfile.POTATO; gb <= 6.0 -> PerfProfile.BALANCED; else -> PerfProfile.FULL }
            return forProfile(p, screenWidthPx)
        }
    }
}
