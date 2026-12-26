package com.axel.launcher.feature.dashboard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.axel.launcher.core.optimal.MinecraftProfileId
import com.axel.launcher.core.optimal.OptimizationPlan
import com.axel.launcher.core.optimal.PerfSnapshot
import com.axel.launcher.core.optimal.ThermalSnapshot

/**
 * Performance Dashboard (Bagian 10 AOE) — grafik tidak digambar ulang
 * tiap frame: teks metrik diperbarui mengikuti snapshot monitor
 * (interval adaptif 3-8s), jadi dashboard sendiri nyaris gratis.
 * Metrik game (FPS/frame-time/chunk) menampilkan "—" secara jujur
 * sampai runtime Minecraft melaporkannya.
 */
@Composable
fun PerformanceDashboard(
    plan: OptimizationPlan?,
    perf: PerfSnapshot,
    logLines: List<String>,
    onSelectProfile: (MinecraftProfileId) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        Text("Axel Optimization Engine", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(4.dp))
        Text(
            if (plan == null) "Belum dievaluasi — pilih instance lalu tekan Optimalkan."
            else "Terakhir: ${plan.generatedAtLabel} · skor perangkat ${plan.device.capabilityScore}/100",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))

        Section("Perangkat") {
            if (plan != null) {
                val d = plan.device
                Line("${d.manufacturer} ${d.model} · Android ${d.androidRelease} (API ${d.sdkInt})")
                Line("ABI ${d.abiPrimary} · core ${d.cpu.coreCount} · big.LITTLE=${d.cpu.hasNativeLITTLECluster} · maks ${"%.2f".format(d.cpu.maxFreqKgHz / 1_000_000f)} GHz")
                Line("GPU ${d.gpu.renderer} · ${d.gpu.vendor} · GLES ${d.gpu.glEsVersionText} · Vulkan=${d.gpu.supportsVulkan}")
                Line("RAM ${d.memory.totalMb} MB (tersedia ~${d.memory.availableMb} MB) · heap direk. ${d.recommendedHeapMb} MB · aman s.d. ${d.safeMaxHeapMb} MB")
            } else Line("—")
        }

        Section("Rencana Minecraft & JVM") {
            if (plan != null) {
                val m = plan.minecraft
                Line("Profil: ${m.profileId}")
                Line("Render ${m.renderDistance} · Simulasi ${m.simulationDistance} · entitas ${m.entityDistancePercent}%")
                Line("FPS cap: ${if (m.fpsCap == 0) "tak terbatas (thermal)" else m.fpsCap.toString()} · partikel ${m.particleLevel} · tekstur x${m.textureScale}")
                Line("Heap ${plan.ram.heapMb} MB (Xms ${plan.ram.xmsMb} MB) · GC ${plan.ram.gcMode} · preset ${plan.ram.preset.label}")
                Line("Thread: worker ${plan.cpu.workerThreads} · chunk ${plan.cpu.chunkLoaderThreads} · GC ${plan.cpu.gcThreads}")
                Line("JVM: ${plan.jvmArgs.joinToString(" ")}")
            } else Line("—")
        }

        Section("Live (launcher & sistem)") {
            Line("Heap proses: ${perf.processHeapMb} MB (Java ${perf.javaHeapMb} MB, maks ${perf.maxHeapMb} MB)")
            Line("RAM tersedia: ${perf.availableRamMb} MB dari ${perf.totalRamMb} MB")
            Line("CPU proses ini: ${fmt(perf.cpuPercentApprox)} · GC delta/sampel: ${perf.gcCountDelta}")
            Line("Game FPS: ${perf.gameFps?.let { "%.1f".format(it) } ?: "—"} · frame ${perf.gameFrameMs?.let { "%.1f ms".format(it) } ?: "—"} · chunk ${perf.chunkLoadMs?.let { "%.1f ms".format(it) } ?: "—"}")
        }

        Section("Thermal") {
            val t: ThermalSnapshot? = plan?.thermal
            if (t != null) {
                Line("Status: ${t.state} · headroom ${if (t.headroom.isFinite()) "%.2f".format(t.headroom) else "n/a"}")
                Line("Throttled baru-baru ini: ${t.throttledRecently}")
            } else Line("—")
        }

        if (plan != null && plan.warnings.isNotEmpty()) {
            Section("Peringatan") { plan.warnings.forEach { Line(it) } }
        }

        Section("Log optimisasi terakhir") {
            if (logLines.isEmpty()) Line("—") else logLines.forEach { Line(it) }
        }

        Spacer(Modifier.height(8.dp))
        Text("Preset cepat:", style = MaterialTheme.typography.titleSmall)
        Row {
            MinecraftProfileId.entries.filter { it != MinecraftProfileId.CUSTOM }.forEach { id ->
                Text(" ${id.name} ", modifier = Modifier.padding(end = 4.dp),
                    color = if (plan?.minecraft?.profileId == id) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun Line(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun fmt(v: Float): String = if (v.isNaN()) "n/a" else "%.1f%%".format(v)
