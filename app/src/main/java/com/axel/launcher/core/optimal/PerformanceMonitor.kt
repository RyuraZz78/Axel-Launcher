package com.axel.launcher.core.optimal

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Cuplikan metrik launcher sendiri (Bagian 10 AOE).
 * FPS game & frame-time game TIDAK bisa dibaca launcher tanpa root —
 * yang ditampilkan di sini adalah metrik launcher/JVM yang memang
 * tersedia; kolom game diisi oleh runtime saat session berjalan.
 */
data class PerfSnapshot(
    val processHeapMb: Long = 0,       // heap proses launcher (native+jawa)
    val javaHeapMb: Long = 0,
    val maxHeapMb: Long = 0,
    val availableRamMb: Long = 0,
    val totalRamMb: Long = 0,
    val gcCountDelta: Int = 0,         // koleksi GC sejak sampel sebelumnya
    val cpuPercentApprox: Float = Float.NaN, // proses ini saja, dari /proc; NaN bila tak terbaca
    val gameFps: Float? = null,        // diisi runtime Minecraft bila tersedia
    val gameFrameMs: Float? = null,
    val chunkLoadMs: Float? = null,
)

/**
 * Pemantau ringan (Bagian 10) — polling StateFlow tiap interval adaptif:
 * 3 detik saat normal, 8 detik saat battery saver / unduhan berat agar
 * monitoring sendiri tidak membebani. [close] wajib dipanggil pemiliknya.
 */
class PerformanceMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val am = appContext.getSystemService(ActivityManager::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val _snapshot = MutableStateFlow(PerfSnapshot())
    val snapshot: StateFlow<PerfSnapshot> = _snapshot.asStateFlow()

    private var lastGcCount = -1L
    private var lastCpuTimeMs = -1L
    private var lastWallMs = 0L

    fun start(intervalMs: Long = 3_000) {
        job?.cancel()
        job = scope.launch {
            while (isActive) {
                sample()
                delay(intervalMs)
            }
        }
    }

    private fun sample() {
        val runtime = Runtime.getRuntime()
        val total = runtime.totalMemory() / 1_000_000
        val free = runtime.freeMemory() / 1_000_000
        val usedJava = total - free
        val nativeMb = Debug.getNativeHeapAllocatedSize() / 1_000_000

        val gcCount = Debug.getRuntimeStat("rt.dalvik.gc.count")?.toLongOrNull() ?: 0L
        val gcDelta = if (lastGcCount < 0) 0 else (gcCount - lastGcCount).toInt()
        lastGcCount = gcCount

        val cpu = readCpuPercent()
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }

        _snapshot.value = PerfSnapshot(
            processHeapMb = usedJava + nativeMb,
            javaHeapMb = usedJava,
            maxHeapMb = runtime.maxMemory() / 1_000_000,
            availableRamMb = info.availMem / 1_000_000,
            totalRamMb = info.totalMem / 1_000_000,
            gcCountDelta = gcDelta,
            cpuPercentApprox = cpu,
            gameFps = _snapshot.value.gameFps,
            gameFrameMs = _snapshot.value.gameFrameMs,
            chunkLoadMs = _snapshot.value.chunkLoadMs,
        )
    }

    /** %CPU proses ini dari /proc/self/stat (utime+stime vs wall-clock). <0 = tak terbaca. */
    private fun readCpuPercent(): Float {
        return runCatching {
            val text = File("/proc/self/stat").readText()
            val afterComm = text.substringAfterLast(')')
            val fields = afterComm.trim().split(Regex("\\s+"))
            // setelah comm: field ke-14 utime, ke-15 stime (indeks 11 & 12 di array ini)
            val utimeTicks = fields.getOrNull(11)?.toLongOrNull() ?: return Float.NaN
            val stimeTicks = fields.getOrNull(12)?.toLongOrNull() ?: return Float.NaN
            val totalTicks = utimeTicks + stimeTicks
            val now = System.currentTimeMillis()
            if (lastCpuTimeMs < 0 || lastWallMs == 0L) {
                lastCpuTimeMs = totalTicks; lastWallMs = now; return Float.NaN
            }
            val tickMs = 10f // USER_HZ umumnya 100
            val cpuDeltaMs = (totalTicks - lastCpuTimeMs) * tickMs
            val wallDelta = (now - lastWallMs).coerceAtLeast(1)
            lastCpuTimeMs = totalTicks; lastWallMs = now
            cpuDeltaMs / wallDelta * 100f
        }.getOrDefault(Float.NaN)
    }

    /** Dipanggil runtime saat game berjalan untuk mengisi metrik game. */
    fun reportGameMetrics(fps: Float?, frameMs: Float?, chunkMs: Float?) {
        _snapshot.value = _snapshot.value.copy(gameFps = fps, gameFrameMs = frameMs, chunkLoadMs = chunkMs)
    }

    fun close() {
        job?.cancel()
        scope.cancel()
    }
}
