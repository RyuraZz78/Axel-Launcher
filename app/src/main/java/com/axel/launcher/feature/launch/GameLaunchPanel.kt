package com.axel.launcher.feature.launch

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.axel.launcher.core.memory.MemoryGuard
import com.axel.launcher.feature.instance.Instance
import com.axel.launcher.feature.minecraft.MojangClient
import com.axel.launcher.feature.settings.GameSettings
import com.axel.launcher.feature.settings.LaunchSettings
import com.axel.launcher.feature.touchcontrol.OverlayFeature
import com.axel.launcher.feature.touchcontrol.OverlayTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import java.io.File

/**
 * Panel "Mainkan": memeriksa status runtime untuk versi instance terpilih.
 * - Bila file Mojang belum lengkap -> tombol diarahkan ke tab unduhan (jujur).
 * - Bila file lengkap tapi JVM Android / bridge LWJGL belum ada -> menampilkan
 *   persis apa yang kurang + tombol Impor Runtime (.zip) untuk memasangnya.
 * - Bila PLAYABLE (file lengkap + JVM & bridge terpasang) -> tombol Mainkan
 *   membuka GameScreen (Surface + overlay sentuh, event diteruskan ke bridge).
 */
@Composable
fun GameLaunchPanel(
    instance: Instance?,
    mojangRoot: File,
    mojangClient: MojangClient? = null,
    runtimeManager: RuntimeManager,
    onGoDownload: () -> Unit,
    onPlaytimeRecorded: (seconds: Long) -> Unit = {},
    deviceMemory: MemoryGuard.DeviceMemory? = null,
    gameDirFor: ((String) -> File)? = null,
    username: String = "Steve",
    controlTheme: OverlayTheme = OverlayTheme.Minimal,
    controlFeatures: Set<OverlayFeature> = OverlayFeature.entries.toSet(),
    autoPlay: Boolean = false,
    onAutoPlayConsumed: () -> Unit = {},
    launchSettings: LaunchSettings = LaunchSettings(),
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember(instance?.id, instance?.minecraftVersion) { mutableStateOf<RuntimeStatus?>(null) }
    var checking by remember(instance?.id) { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Game dibuka setelah status terkonfirmasi playable (bukan langsung dari autoPlay).
    var showGame by remember(instance?.id) { mutableStateOf(false) }
    var consumedAutoPlay by remember(instance?.id) { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var jreProgress by remember { mutableStateOf<Float?>(null) } // null=idle, -1=ukuran tak diketahui
    var bridgeProgress by remember { mutableStateOf<Float?>(null) } // unduh APK Pojav otomatis
    var autoPreparing by remember { mutableStateOf(false) } // pemasangan otomatis berjalan
    var autoPrepareTried by remember(instance?.id) { mutableStateOf(false) }

    val installer = runtimeManager.installer

    // Fungsi lokal: wajib dideklarasikan SEBELUM lambda-lambda di bawah yang memanggilnya.
    fun refresh() {
        val inst = instance ?: return
        checking = true
        scope.launch {
            status = runtimeManager.status(inst.minecraftVersion)
            checking = false
        }
    }

    // Impor APK PojavLauncher resmi — sumber artefak asli Pojav: libpojavexec.so,
    // libgl4es_114.so, liblwjgl*.so, libopenal.so, libfreetype.so, dan
    // lwjgl-glfw-classes.jar (LWJGL fork sisi JRE).
    val importPojavApkLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && installer != null) {
            importing = true
            scope.launch {
                runCatching { installer.importPojavApk(context, uri) }
                    .onSuccess { res ->
                        importing = false
                        message = "Bridge Pojav terpasang dari APK (${res.abi}): ${res.soFiles.size} file .so" +
                            (if (res.jarExtracted) " + lwjgl-glfw-classes.jar" else "") +
                            ". Periksa status di atas — bridge harus ✓."
                        refresh()
                    }
                    .onFailure { e -> importing = false; message = "Gagal mengimpor APK Pojav: ${e.message}" }
            }
        }
    }

    // Impor LWJGL Pojav (.zip berisi .so + .jar) — jalur yang sama seperti Runtime Manager manual Pojav.
    val importLwjglLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && installer != null) {
            importing = true
            scope.launch {
                runCatching { installer.importLwjglZip(context, uri) }
                    .onSuccess { libs ->
                        importing = false
                        message = if (libs.isEmpty()) {
                            "Zip LWJGL tidak berisi file .so / .jar yang bisa diekstrak."
                        } else {
                            val so = libs.count { it.endsWith(".so") }
                            val jar = libs.count { it.endsWith(".jar", ignoreCase = true) }
                            "LWJGL terpasang: $so file .so + $jar JAR — " +
                                libs.joinToString(", ") { File(it).name }
                        }
                        refresh()
                    }
                    .onFailure { e -> importing = false; message = "Gagal mengimpor LWJGL: ${e.message}" }
            }
        }
    }

    // Impor JRE (.tar.xz) manual — alternatif bila unduhan otomatis gagal.
    val importJreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && installer != null) {
            importing = true
            scope.launch {
                runCatching { installer.importJreTarXz(context, uri) }
                    .onSuccess { n ->
                        importing = false
                        message = "JRE terpasang ($n file). Periksa status di atas: libjvm.so harus ✓."
                        refresh()
                    }
                    .onFailure { e -> importing = false; message = "Gagal mengimpor JRE: ${e.message}" }
            }
        }
    }

    /**
     * Pasang otomatis apa yang kurang agar playable: JRE17 dari GitHub Pojav,
     * lalu bridge dari APK PojavLauncher resmi — keduanya diunduh langsung,
     * tanpa pemilihan file manual. Dipanggil sekali per instance.
     */
    fun autoPrepareRuntime(openWhenReady: Boolean = true, repairMojang: Boolean = false) {
        val inst = installer ?: run { message = "Installer runtime tidak tersedia."; return }
        if (autoPreparing || autoPrepareTried) return
        autoPrepareTried = true
        autoPreparing = true
        importing = true
        scope.launch {
            try {
                val instData = instance
                val mcVer = instData?.minecraftVersion ?: ""
                // 0) Bila diminta (autoPlay / perbaikan manual / hanya natives kurang),
                //    lengkapi file Mojang resmi yang belum ada. File yang sudah ada
                //    dilewati sehingga aman dipanggil berulang.
                var mojangError: String? = null
                var stPre = runtimeManager.status(mcVer)
                status = stPre
                if (repairMojang && instData != null && mojangClient != null && !stPre.mojangFilesComplete) {
                    message = "Melengkapi file Minecraft resmi yang belum lengkap…"
                    runCatching { ensureMojangFiles(instData, mojangClient, mojangRoot) }
                        .onFailure { e ->
                            mojangError = "Gagal melengkapi file Mojang: " + (e.message ?: "error") +
                                ". Periksa internet lalu coba lagi."
                            message = mojangError
                        }
                    stPre = runtimeManager.status(mcVer)
                    status = stPre
                }
                // 1) Runtime bawaan dari assets/ dulu (offline, tanpa unduh).
                runCatching { inst.installBundledRuntime(context) }
                    .onSuccess { n -> if (n > 0) message = "Runtime bawaan terpasang (" + n + " file). Memeriksa status…" }
                    .onFailure { e -> message = "Runtime bawaan belum bisa dipasang: " + (e.message ?: "error") + ". Melanjutkan unduhan otomatis." }
                var stB = runtimeManager.status(mcVer)
                status = stB
                if (stB.playable) {
                    if (openWhenReady) { showGame = true; consumedAutoPlay = true; onAutoPlayConsumed() }
                    return@launch
                }
                // 2) JRE17 bila belum ada JVM sama sekali.
                val st0 = status
                if (st0 != null && !st0.androidJvmPresent) {
                    message = "Menyiapkan permainan… mengunduh JRE17 Pojav."
                    runCatching { inst.downloadAndInstallJre { p -> jreProgress = p } }
                        .onFailure { e -> message = "Gagal mengunduh JRE17 Pojav: " + (e.message ?: "error") + ". Coba lagi dengan tombol di bawah." }
                    jreProgress = null
                }
                val st1 = runtimeManager.status(instance?.minecraftVersion ?: "")
                status = st1
                if (!st1.lwjglBridgePresent) {
                    message = "Menyiapkan permainan… mengunduh bridge Pojav dari GitHub resmi."
                    runCatching { inst.downloadAndInstallPojavBridge { p -> bridgeProgress = p } }
                        .onFailure { e -> message = "Gagal mengunduh bridge Pojav: " + (e.message ?: "error") + ". Coba lagi dengan tombol di bawah." }
                    bridgeProgress = null
                }
                val st2 = runtimeManager.status(instance?.minecraftVersion ?: "")
                status = st2
                message = when {
                    st2.playable -> "Semua siap — membuka game…"
                    mojangError != null -> (mojangError ?: "") + " Masih kurang: " + st2.missing().joinToString(", ")
                    st2.androidJvmPresent && st2.lwjglBridgePresent -> "Runtime terpasang, tetapi JNI belum termuat: " + st2.missing().joinToString(", ")
                    else -> "Masih kurang: " + st2.missing().joinToString(", ")
                }
                if (st2.playable && openWhenReady) { showGame = true; consumedAutoPlay = true; onAutoPlayConsumed() }
            } finally {
                autoPreparing = false
                importing = false
            }
        }
    }
    fun downloadJre() {
        val inst = installer ?: run { message = "Installer runtime tidak tersedia."; return }
        importing = true
        jreProgress = 0f
        scope.launch {
            runCatching { inst.downloadAndInstallJre { p -> jreProgress = p } }
                .onSuccess { n ->
                    importing = false; jreProgress = null
                    message = "JRE17 Pojav terpasang ($n file dari ${inst.jreFileName()})."
                    refresh()
                }
                .onFailure { e ->
                    importing = false; jreProgress = null
                    message = "Gagal mengunduh JRE Pojav: ${e.message}. " +
                        "Coba lagi, atau unduh manual .tar.xz-nya lalu pakai “Impor JRE (.tar.xz)”."
                }
        }
    }

    if (showGame && instance != null) {
        val gameDir = gameDirFor?.invoke(instance.id) ?: withContextFile(instance, mojangRoot)
        val validation = LaunchProfileBuilder.build(instance, gameDir, deviceMemory ?: dummyMemory())
        val profile = validation.profile
        if (profile != null) {
            val assetsDir = File(mojangRoot, "assets")
            // Pengaturan global dari menu Setting: batas FPS (options.txt),
            // resolusi jendela game, dan renderer grafis.
            GameSettings.applyFpsLimit(gameDir, launchSettings.fpsLimit)
            val spec = runtimeManager.buildLaunchSpec(
                profile, gameDir, instance.minecraftVersion, assetsDir, username,
                windowWidth = launchSettings.windowWidth.coerceIn(320, 3840),
                windowHeight = launchSettings.windowHeight.coerceIn(240, 2160),
                loaderProfile = rememberLoaderProfile(instance, gameDir),
                extraJvmArgs = instance.extraJvmArgs,
                renderer = launchSettings.renderer,
            )
            GameScreen(
                args = spec.jvmArgs, env = spec.env, warnings = spec.warnings,
                theme = controlTheme, visibleFeatures = controlFeatures,
                onExit = { showGame = false; refresh() },
                modifier = modifier,
            )
            return
        } else {
            LaunchedEffect(Unit) { message = validation.error }
        }
    }

    LaunchedEffect(instance?.id, instance?.minecraftVersion) { refresh() }
    // autoPlay dari wizard: begitu status terkonfirmasi playable, game dibuka
    // langsung; bila ada yang kurang, panel tetap di tab Mainkan dengan tombol
    // unduh/impor yang belum terpasang (jujur, tidak berpura-pura bisa main).
    LaunchedEffect(autoPlay, status?.playable, instance?.id) {
        val st = status ?: return@LaunchedEffect
        val inst = instance ?: return@LaunchedEffect
        if (st.playable) {
            if (autoPlay && !consumedAutoPlay) { showGame = true; consumedAutoPlay = true; onAutoPlayConsumed() }
            return@LaunchedEffect
        }
        if (!autoPreparing && !autoPrepareTried) {
            val runtimeMissing = !st.androidJvmPresent || !st.lwjglBridgePresent || !st.bridgeLibraryLoaded
            val onlyNativesMissing = st.clientJarOk && st.versionJsonOk && st.assetsOk && st.librariesOk && !st.nativesOk
            // Pasang otomatis runtime bawaan walau panel dibuka manual; perbaikan
            // file Mojang penuh hanya untuk autoPlay atau bila hanya natives kurang.
            if (runtimeMissing || onlyNativesMissing || (autoPlay && mojangClient != null && !st.mojangFilesComplete)) {
                autoPrepareRuntime(
                    openWhenReady = autoPlay,
                    repairMojang = autoPlay || onlyNativesMissing,
                )
                return@LaunchedEffect
            }
        }
        if (autoPlay && !consumedAutoPlay) { consumedAutoPlay = true; onAutoPlayConsumed() }
    }
    // Panel dibuka manual (bukan autoPlay): bila file MC lengkap tetapi runtime
    // kurang, pengguna bisa memasangnya otomatis dengan satu tombol di bawah.

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
        ),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("▶ Mainkan Minecraft Java", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (onBack != null) {
                    OutlinedButton(onClick = onBack) { Text("← Kembali") }
                }
            }
            Spacer(Modifier.height(6.dp))

            if (instance == null) {
                Text("Buat atau pilih instance dulu (tab Instance), lalu status runtime-nya muncul di sini.")
            } else {
                Text("Instance: ${instance.name} · MC ${instance.minecraftVersion} · ${instance.loader} · ${instance.allocatedRamMb} MB")
                Spacer(Modifier.height(8.dp))
                val st = status
                if (checking || st == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Memeriksa file resmi & runtime…")
                    }
                } else {
                    StatusLine("client.jar resmi", st.clientJarOk)
                    StatusLine("version.json resmi", st.versionJsonOk)
                    StatusLine("assets Mojang", st.assetsOk)
                    StatusLine("libraries Mojang", st.librariesOk)
                    StatusLine("natives linux", st.nativesOk)
                    StatusLine("OpenJDK Android (JVM)", st.androidJvmPresent)
                    StatusLine("Bridge Pojav (libpojavexec + LWJGL + GL4ES)", st.lwjglBridgePresent)
                    Spacer(Modifier.height(8.dp))
                    StatusLine("Library jembatan JNI (libaxelbridge)", st.bridgeLibraryLoaded)
                    when {
                        st.playable -> {
                            Text(
                                "✓ Semua siap (file Mojang lengkap + JVM Android + bridge LWJGL + JNI termuat). Profil JVM: -Xmx${instance.allocatedRamMb}M.",
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = { showGame = true }) { Text("▶ Mainkan") }
                        }
                        st.mojangFilesComplete -> {
                            Text(
                                "✓ File Minecraft Java resmi SUDAH LENGKAP untuk ${st.versionId}. " +
                                    "Yang masih kurang agar bisa dimainkan di Android:",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            st.missing().forEach { m ->
                                Text("• $m", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Metode Pojav (terbukti): JRE17 OpenJDK-Android resmi PojavLauncherTeam diunduh " +
                                    "langsung dari GitHub release-nya, lalu bridge Pojav (libpojavexec.so, gl4es, LWJGL " +
                                    "Pojav, lwjgl-glfw-classes.jar) diimpor dari APK PojavLauncher resmi. " +
                                    "Disarankan MC 1.20.4 atau lebih lama (JRE17). Status di atas apa adanya.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            if (bridgeProgress != null) {
                                val bp = bridgeProgress!!
                                if (bp >= 0f) LinearProgressIndicator(progress = { bp }, modifier = Modifier.fillMaxWidth())
                                else LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text(
                                    if (bp >= 0f) "Mengunduh bridge Pojav… ${(bp * 100).toInt()}%" else "Mengunduh bridge Pojav…",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            if (jreProgress != null) {
                                val p = jreProgress!!
                                if (p >= 0f) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                                else LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text(
                                    if (p >= 0f) "Mengunduh JRE Pojav… ${(p * 100).toInt()}%" else "Mengunduh JRE Pojav…",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            Button(
                                onClick = { autoPrepareTried = false; autoPrepareRuntime(openWhenReady = true, repairMojang = true) },
                                enabled = !importing && installer != null,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (autoPreparing) "Menyiapkan permainan…" else "⚡ Pasang Otomatis & Mainkan") }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { downloadJre() },
                                    enabled = !importing && installer != null,
                                ) { Text(if (importing) "Memproses…" else "⬇ Unduh JRE17 Pojav") }
                                OutlinedButton(
                                    onClick = { importJreLauncher.launch(arrayOf("application/x-xz", "application/octet-stream")) },
                                    enabled = !importing,
                                ) { Text("Impor JRE (.tar.xz)") }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        importPojavApkLauncher.launch(
                                            arrayOf(
                                                "application/vnd.android.package-archive",
                                                "application/zip",
                                                "application/octet-stream",
                                            )
                                        )
                                    },
                                    enabled = !importing,
                                ) { Text(if (importing) "Memproses…" else "📦 Impor APK Pojav") }
                                OutlinedButton(
                                    onClick = { importLwjglLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
                                    enabled = !importing,
                                ) { Text("Impor LWJGL (.zip)") }
                                OutlinedButton(onClick = { showGame = true }) { Text("Coba Layar Game") }
                            }
                            Text(
                                "APK Pojav diambil dari rilis resmi github.com/PojavLauncherTeam/PojavLauncher/releases " +
                                    "(file .apk). Axel mengekstrak lib/<abi>/ milik perangkat ini + lwjgl-glfw-classes.jar; " +
                                    "APK-nya sendiri tidak dipasang.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "File JRE yang diunduh otomatis: ${installer?.jreFileName() ?: "—"} " +
                                    "(PojavLauncherTeam/android-openjdk-build-multiarch, release jre17-ec28559).",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "“Coba Layar Game” membuka Surface + kontrol sentuh; bridge akan melaporkan apa yang belum terpasang secara jujur.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        else -> {
                            Text(
                                "File Minecraft Java resmi untuk ${st.versionId} belum lengkap:",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            st.missing().filterNot { it.contains("OpenJDK") || it.contains("bridge") }.forEach { m ->
                                Text("• $m", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error)
                            }
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = onGoDownload) { Text("⬇ Buat/Unduh via tab Instance (+)") }
                            Spacer(Modifier.width(8.dp))
                            if (mojangClient != null) {
                                Button(
                                    onClick = { autoPrepareTried = false; autoPrepareRuntime(openWhenReady = false, repairMojang = true) },
                                    enabled = !importing && !autoPreparing,
                                ) { Text(if (importing) "Memperbaiki…" else "🔧 Perbaiki file otomatis") }
                                Spacer(Modifier.width(8.dp))
                            }
                            OutlinedButton(onClick = { refresh() }) { Text("↻ Periksa ulang") }
                        }
                    }
                }
                message?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun rememberLoaderProfile(instance: Instance, gameDir: File): LoaderProfile? {
    val profileFile = File(gameDir.parentFile, "loader-profile.json")
    var cached by remember(instance.id, instance.loaderVersion, profileFile.absolutePath) { mutableStateOf<LoaderProfile?>(null) }
    LaunchedEffect(instance.id, instance.loaderVersion) {
        cached = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (profileFile.exists()) runCatching {
                kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                    .decodeFromString<LoaderProfile>(profileFile.readText())
            }.getOrNull() else null
        }
    }
    return cached
}

private fun withContextFile(instance: Instance, mojangRoot: File): File =
    File(mojangRoot.parentFile, "instances/${instance.id}/game").apply { mkdirs() }

private fun dummyMemory(): MemoryGuard.DeviceMemory =
    MemoryGuard.DeviceMemory(
        totalBytes = 4L * 1024 * 1024 * 1024,
        availableBytes = 2L * 1024 * 1024 * 1024,
        memoryClassMb = 256,
        largeHeapMb = null,
    )

@Composable
private fun StatusLine(label: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✓" else "✗", color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}


/**
 * Lengkapi file Mojang resmi yang hilang untuk [inst] (client, assets, libraries,
 * termasuk jar natives-linux format Mojang modern) lalu salin natives ke
 * <mc>/natives-linux. File yang sudah ada dilewati (verifikasi SHA-1 tetap jalan).
 */
private suspend fun ensureMojangFiles(
    inst: Instance,
    mojang: MojangClient,
    minecraftRoot: File,
) {
    val entry = mojang.fetchManifest().versions.firstOrNull { it.id == inst.minecraftVersion }
        ?: error("Versi " + inst.minecraftVersion + " tidak ada di manifest resmi Mojang")
    val versionDir = File(minecraftRoot, inst.minecraftVersion)
    val clientJar = File(versionDir, inst.minecraftVersion + ".jar")
    val versionJson = File(versionDir, inst.minecraftVersion + ".json")
    if (!clientJar.exists() || clientJar.length() <= 0L || !versionJson.exists() || versionJson.length() <= 0L) {
        mojang.downloadClient(entry, minecraftRoot) { }
    }
    val detail = mojang.fetchVersionDetail(entry)
    mojang.downloadAssets(detail, File(minecraftRoot, "assets")) { _, _ -> }
    val libsDir = File(minecraftRoot, "libraries")
    mojang.downloadLibraries(detail, libsDir) { _, _ -> }
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val nativesDir = File(versionDir, "natives-linux").apply { mkdirs() }
        libsDir.walkTopDown().forEach { f ->
            if (f.isFile && f.name.endsWith(".jar", ignoreCase = true) &&
                f.name.contains("natives-linux", ignoreCase = true)
            ) {
                f.copyTo(File(nativesDir, f.name), overwrite = true)
            }
        }
    }
}
