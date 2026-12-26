package com.axel.launcher.core.optimal

import android.content.Context
import com.axel.launcher.core.memory.MemoryGuard
import com.axel.launcher.core.memory.RamPreset
import com.axel.launcher.core.optimal.device.DeviceDetector
import com.axel.launcher.core.optimal.device.DeviceProfile
import com.axel.launcher.feature.instance.Instance
import com.axel.launcher.feature.modrinth.ModrinthClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Hasil lengkap satu evaluasi AOE untuk sebuah instance — satu sumber kebenaran untuk UI & launcher. */
data class OptimizationPlan(
    val device: DeviceProfile,
    val minecraft: MinecraftConfig,
    val ram: RamPlan,
    val cpu: CpuPlan,
    val gpu: GpuPlan,
    val jvmArgs: List<String>,
    val thermal: ThermalSnapshot,
    val memoryPressure: MemoryPressure,
    val warnings: List<String>,
    val generatedAtLabel: String,
)

/**
 * Adaptive Performance Engine (Bagian 1, 11 AOE) — orkestrator semua modul:
 * DeviceDetector -> SmartRamManager + CpuOptimizer + GpuOptimizer +
 * JvmOptimizer + ThermalManager -> OptimizationPlan.
 *
 * Semua perubahan ditulis ke destFile log (file kecil, rolling sederhana:
 * hanya 200 baris terakhir dipertahankan) dan dapat dikembalikan lewat
 * MinecraftProfiles.restoreOptions.
 */
class OptimizationEngine(
    context: Context,
    private val modrinth: ModrinthClient,
) {
    private val appContext = context.applicationContext
    val thermalManager = ThermalManager(appContext)
    val performanceMonitor = PerformanceMonitor(appContext)
    val modCompatibility = ModCompatibilityEngine(modrinth)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _plan = MutableStateFlow<OptimizationPlan?>(null)
    val plan: StateFlow<OptimizationPlan?> = _plan.asStateFlow()

    private val logFile: File by lazy {
        File(appContext.filesDir, "aoe-optimization.log").apply { parentFile?.mkdirs() }
    }

    /** Evaluasi penuh untuk satu instance. Aman dipanggil dari background/UI awal. */
    fun evaluate(
        instance: Instance,
        gameDir: File,
        userHeapMb: Int? = null,
        applyToGame: Boolean = true,
    ): OptimizationPlan {
        val device = DeviceDetector.detect(appContext)
        val mcCfg = MinecraftProfiles.forDevice(device)
        val ramPreset = MinecraftProfiles.ramPresetFor(mcCfg.profileId)
        val ramPlan = SmartRamManager.plan(device, ramPreset, userHeapMb)
        val cpuPlan = CpuOptimizer.plan(device, mcCfg.profileId.name.lowercase())
        var gpuPlan = GpuOptimizer.plan(device, mcCfg.profileId.name.lowercase())

        val thermal = thermalManager.snapshot.value
        val pressure = SmartRamManager.pressure(appContext)
        val warnings = mutableListOf<String>()

        if (thermalManager.shouldDegrade(thermal.state) || thermal.headroom > 0.85f) {
            gpuPlan = GpuOptimizer.degrade(gpuPlan)
            warnings += "Thermal: render diturunkan (${thermal.state}${thermal.headroom.let { if (it.isFinite()) ", headroom ${"%.2f".format(it)}" else "" }})."
        }
        if (pressure.level == MemoryPressure.Level.CRITICAL) {
            warnings += "RAM tersedia sangat rendah (~${pressure.availableMb}MB). Tutup aplikasi lain, atau turunkan preset."
        } else if (pressure.level == MemoryPressure.Level.TIGHT) {
            warnings += "RAM agak menipis (~${pressure.availableMb}MB)."
        }
        thermalManager.thermalWarning(device)?.let { warnings += it }
        MemoryGuard.validate(ramPlan.heapMb, device.memory)?.let { warnings += it }
        if (device.abiPrimary.contains("arm") && !device.abiPrimary.contains("64"))
            warnings += "ABI 32-bit terdeteksi: alokasi JVM besar mungkin tidak tersedia di runtime."

        val jvmArgs = JvmOptimizer.buildArgs(device, ramPlan, cpuPlan, instance.minecraftVersion)

        val plan = OptimizationPlan(
            device = device,
            minecraft = mcCfg,
            ram = ramPlan,
            cpu = cpuPlan,
            gpu = gpuPlan,
            jvmArgs = jvmArgs,
            thermal = thermal,
            memoryPressure = pressure,
            warnings = warnings,
            generatedAtLabel = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()),
        )
        _plan.value = plan

        if (applyToGame) {
            runCatching { MinecraftProfiles.applyToOptions(gameDir, mcCfg) }
                .onFailure { warnings += "Gagal menulis options.txt: ${it.message}" }
        }
        log(instance, plan)
        return plan
    }

    /** Terapkan plan yang sudah ada ke folder instance (tanpa evaluasi ulang penuh). */
    fun applyPlan(plan: OptimizationPlan, gameDir: File) {
        MinecraftProfiles.applyToOptions(gameDir, plan.minecraft)
    }

    fun log(instance: Instance, plan: OptimizationPlan) {
        val line = buildString {
            append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            append(" | inst=${instance.id} mc=${instance.minecraftVersion} loader=${instance.loader}")
            append(" | score=${plan.device.capabilityScore}/100 ram=${plan.device.memory.totalMb}MB")
            append(" | heap=${plan.ram.heapMb}MB xms=${plan.ram.xmsMb}MB gc=${plan.ram.gcMode}")
            append(" | rd=${plan.minecraft.renderDistance} sim=${plan.minecraft.simulationDistance}")
            append(" | fpsCap=${plan.minecraft.fpsCap} thermal=${plan.thermal.state}")
            append(" | warn=${plan.warnings.joinToString(";").ifEmpty { "-" }}")
        }
        runCatching {
            val tail = if (logFile.exists()) logFile.readLines().takeLast(199) else emptyList()
            logFile.writeText((tail + line).joinToString("\n") + "\n")
        }
    }

    fun recentLog(maxLines: Int = 30): List<String> =
        runCatching { if (logFile.exists()) logFile.readLines().takeLast(maxLines) else emptyList() }
            .getOrDefault(emptyList())

    fun close() {
        thermalManager.close()
        performanceMonitor.close()
        scope.cancel()
    }

    fun update(transform: (OptimizationPlan?) -> OptimizationPlan?) {
        _plan.update { transform(it) }
    }
}
