package com.axel.launcher.core.optimal

import com.axel.launcher.core.optimal.device.DeviceProfile
import com.axel.launcher.core.optimal.device.GpuInfo

/** Rencana grafis — semua turunan dari kemampuan terdeteksi, bukan tebakan. */
enum class RendererPreference { OPENGL_ES, AUTO }

data class GpuPlan(
    val renderer: RendererPreference,
    val renderDistance: Int,
    val simulationDistance: Int,
    val entityDistance: Int,
    val particleLevel: ParticleLevel,
    val textureScale: Float,      // 0.5 / 0.75 / 1.0 — mipmap/model scale untuk tekstur
    val fpsCap: Int,               // 0 = tak terbatas (tetap dibatasi thermal)
    val useVulkan: Boolean,        // hanya true bila VULKAN didukung DAN user memilih AUTO di runtime r9
    val smoothLighting: Boolean,
    val clouds: Boolean,
    val notes: String,
)

enum class ParticleLevel { MINIMAL, REDUCED, ALL, DECREASED }

/**
 * GPU Optimization (Bagian 4 AOE).
 * Vulkan TIDAK pernah dipaksakan: dilaporkan sebagai kemampuan saja,
 * keputusan akhir ada di runtime saat game mau diluncurkan.
 */
object GpuOptimizer {

    fun plan(device: DeviceProfile, profileId: String): GpuPlan {
        val gpu: GpuInfo = device.gpu
        val low = gpu.isLowEnd || device.capabilityScore < 35
        val mid = device.capabilityScore in 35..69

        val (render, sim) = when (profileId) {
            "ultra_potato" -> 2 to 2
            "low_end" -> 4 to 3
            "performance" -> if (low) 6 to 4 else 10 to 7
            else -> when { // balanced / auto
                low -> 4 to 3
                mid -> 6 to 4
                else -> 8 to 6
            }
        }
        return GpuPlan(
            renderer = RendererPreference.OPENGL_ES, // aman universal; Vulkan hanya bila benar-benar didukung runtime
            renderDistance = render,
            simulationDistance = sim,
            entityDistance = when {
                profileId == "ultra_potato" -> 50
                low -> 75
                mid -> 100
                else -> 150 // persen
            },
            particleLevel = when {
                profileId == "ultra_potato" -> ParticleLevel.MINIMAL
                profileId == "low_end" || low -> ParticleLevel.REDUCED
                else -> ParticleLevel.ALL
            },
            textureScale = when {
                profileId == "ultra_potato" -> 0.5f
                low -> 0.75f
                else -> 1.0f
            },
            fpsCap = when (profileId) {
                "ultra_potato" -> 30
                "low_end" -> 45
                "balanced" -> 60
                else -> 0 // performance: dibatasi thermal manager saja
            },
            useVulkan = false, // lihat catatan di atas — jangan klaim yang belum terbukti
            smoothLighting = !low,
            clouds = profileId != "ultra_potato" && !low,
            notes = "renderer=${gpu.renderer} glEs=${gpu.glEsVersionText} vulkan=${gpu.supportsVulkan} lowEnd=${gpu.isLowEnd}",
        )
    }

    /** Menurunkan beban render satu tingkat saat thermal naik (dipakai ThermalManager). */
    fun degrade(plan: GpuPlan): GpuPlan = plan.copy(
        renderDistance = (plan.renderDistance - 1).coerceAtLeast(2),
        simulationDistance = (plan.simulationDistance - 1).coerceAtLeast(2),
        particleLevel = ParticleLevel.MINIMAL,
        textureScale = (plan.textureScale * 0.85f).coerceAtLeast(0.5f),
        fpsCap = if (plan.fpsCap == 0) 30 else (plan.fpsCap * 3 / 4).coerceAtLeast(20),
        notes = plan.notes + " [degraded]",
    )
}
