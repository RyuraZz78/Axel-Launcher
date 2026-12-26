package com.axel.launcher

import android.app.Application
import coil.Coil
import coil.ImageLoader
import coil.memory.MemoryCache
import coil.disk.DiskCache
import com.axel.launcher.core.memory.MemoryGuard
import com.axel.launcher.core.optimal.OptimizationEngine
import com.axel.launcher.core.perf.PerfTuning
import com.axel.launcher.feature.background.BackgroundSettings
import com.axel.launcher.feature.instance.InstanceRepository
import com.axel.launcher.feature.launch.ModLoaderClient
import com.axel.launcher.feature.launch.RuntimeManager
import com.axel.launcher.feature.launch.runtime.PojavRuntimeInstaller
import com.axel.launcher.feature.minecraft.MojangClient
import com.axel.launcher.feature.modrinth.ModrinthClient
import okhttp3.OkHttpClient
import java.io.File

/**
 * Satu-satunya tempat yang menyentuh Context global, dan itu pun hanya
 * applicationContext yang diteruskan sebagai File/path sederhana.
 * Singleton di sini TIDAK menyimpan Activity/View sama sekali.
 */
class AxelApplication : Application() {

    lateinit var instanceRepository: InstanceRepository
        private set
    lateinit var modrinthClient: ModrinthClient
        private set

    /** Klien unduhan Minecraft Java resmi dari Mojang (manifest_v2 → piston-data). */
    lateinit var mojangClient: MojangClient
        private set

    /** Klien mod loader resmi (Fabric/Quilt/Forge/NeoForge). */
    lateinit var modLoaderClient: ModLoaderClient
        private set

    /** Folder bersama client.jar resmi: <filesDir>/minecraft/<versi>/ */
    val minecraftRoot: File get() = File(filesDir, "minecraft")

    /** Pemeriksa kesiapan runtime (file Mojang + JVM Android + bridge LWJGL). */
    lateinit var runtimeManager: RuntimeManager
        private set

    /** Folder runtime native (JVM Android + bridge) — dipasok sebagai .so terpisah nanti. */
    val runtimeRoot: File get() = File(filesDir, "runtime")
    lateinit var perfTuning: PerfTuning
        private set
    lateinit var deviceMemory: MemoryGuard.DeviceMemory
        private set

    /** Axel Optimization Engine — satu instance seumur aplikasi, dilepas saat proses mati. */
    lateinit var optimizationEngine: OptimizationEngine
        private set

    /** Pilihan background gambar/video pengguna (URI persisten). */
    lateinit var backgroundSettings: BackgroundSettings
        private set

    override fun onCreate() {
        super.onCreate()
        val root = filesDir
        deviceMemory = MemoryGuard.inspect(this)
        val screenWidthPx = resources.displayMetrics.widthPixels
        perfTuning = PerfTuning.auto(deviceMemory.totalBytes, screenWidthPx)

        // Cache Coil dibatasi sesuai profil (Potato: kecil) — cegah OOM UI.
        val imageLoader = ImageLoader.Builder(applicationContext)
            .memoryCache { MemoryCache.Builder(applicationContext).maxSizePercent(0.10).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil"))
                    .maxSizeBytes(perfTuning.diskCacheMb * 1024L * 1024L).build()
            }
            .respectCacheHeaders(false)
            .build()
        Coil.setImageLoader(imageLoader)

        val http = OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        modrinthClient = ModrinthClient(http)
        mojangClient = MojangClient(http)
        modLoaderClient = ModLoaderClient(http)
        runtimeManager = RuntimeManager(
            minecraftRoot, runtimeRoot,
            pojavInstaller = PojavRuntimeInstaller(runtimeRoot, http),
        )
        instanceRepository = InstanceRepository(root)

        backgroundSettings = BackgroundSettings(applicationContext)

        optimizationEngine = OptimizationEngine(applicationContext, modrinthClient)
        optimizationEngine.thermalManager.start()
        optimizationEngine.performanceMonitor.start(
            intervalMs = if (perfTuning.profile == com.axel.launcher.core.perf.PerfProfile.POTATO) 8_000 else 3_000,
        )

        // onTrimMemory di-handle MainActivity: bersihkan cache Coil saat menipis.
    }

    /** Dipanggil MainActivity.onTrimMemory(). */
    fun onMemoryPressure() {
        Coil.imageLoader(applicationContext).memoryCache?.clear()
    }

    override fun onTerminate() {
        // Urutan rilis bersih: engine (thermal+monitor) sebelum proses benar-benar mati.
        runCatching { optimizationEngine.close() }
        super.onTerminate()
    }
}
