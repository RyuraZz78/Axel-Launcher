package com.axel.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.axel.launcher.core.theme.AxelTheme
import com.axel.launcher.core.theme.BackgroundPaletteReader
import com.axel.launcher.core.theme.DynamicColorExtractor
import com.axel.launcher.core.theme.ExtractedPalette
import com.axel.launcher.feature.about.AboutPanel
import com.axel.launcher.feature.background.BackgroundSource
import com.axel.launcher.feature.background.DynamicBackground
import com.axel.launcher.feature.instance.InstanceViewModel
import com.axel.launcher.feature.instance.CreateInstanceWizard
import com.axel.launcher.feature.instance.ManageInstanceCard
import com.axel.launcher.feature.launch.GameLaunchPanel
import com.axel.launcher.feature.music.MusicPlayerController
import com.axel.launcher.feature.music.MusicTrack
import com.axel.launcher.feature.settings.GameSettings
import com.axel.launcher.feature.settings.LaunchSettings
import com.axel.launcher.feature.touchcontrol.ControlPanel
import com.axel.launcher.feature.touchcontrol.ControlPrefs
import com.axel.launcher.feature.touchcontrol.OverlayFeature
import com.axel.launcher.feature.touchcontrol.OverlayTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Entry activity — LANDSCAPE (dikunci lewat manifest).
 * Layout:
 *  [rail kiri tipis: logo/back, Instance, Music, Kontrol, About di paling bawah]
 *  [kolom profil: tombol login / avatar player 3D]
 *  [area utama kanan: background + konten tab + tombol Setting di kanan atas]
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as AxelApplication
        setContent { AxelAppRoot(app) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE) {
            (application as AxelApplication).onMemoryPressure()
        }
    }
}

private enum class MainTab(val label: String) {
    INSTANCE("Instance"),
    MUSIC("Music"),
    CONTROLS("Kontrol"),
    ABOUT("About"),
    SETTINGS("Setting"),
}

/** Ikon sidebar minimalis: digambar garis (bukan emoji berwarna) agar rapi & tema-aware. */
@Composable
private fun RailIcon(tab: MainTab, active: Boolean) {
    val c = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val w = if (active) 2.6f else 2f
    Canvas(Modifier.size(24.dp)) {
        val s = size.minDimension
        val cx = size.width / 2f; val cy = size.height / 2f
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(c, androidx.compose.ui.geometry.Offset(x1 * s, y1 * s), androidx.compose.ui.geometry.Offset(x2 * s, y2 * s), strokeWidth = w * density)
        fun circ(x: Float, y: Float, r: Float, fill: Boolean = false) =
            drawCircle(c, radius = r * s, center = androidx.compose.ui.geometry.Offset(x * s, y * s), style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else androidx.compose.ui.graphics.drawscope.Stroke(w * density))
        fun rect(x: Float, y: Float, ww: Float, hh: Float, fill: Boolean = false) =
            drawRect(c, topLeft = androidx.compose.ui.geometry.Offset(x * s, y * s), size = androidx.compose.ui.geometry.Size(ww * s, hh * s), style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else androidx.compose.ui.graphics.drawscope.Stroke(w * density))
        when (tab) {
            // Instance: kubus blok isometrik
            MainTab.INSTANCE -> {
                rect(0.26f, 0.24f, 0.48f, 0.48f); line(0.26f, 0.36f, 0.74f, 0.36f); line(0.38f, 0.24f, 0.38f, 0.36f); line(0.62f, 0.60f, 0.62f, 0.72f)
            }
            // Music: not balok
            MainTab.MUSIC -> {
                rect(0.28f, 0.52f, 0.18f, 0.30f, fill = true); line(0.46f, 0.58f, 0.46f, 0.24f); rect(0.46f, 0.24f, 0.28f, 0.14f, fill = true)
            }
            // Kontrol: d-pad + tombol
            MainTab.CONTROLS -> {
                line(0.30f, 0.18f, 0.30f, 0.42f); line(0.18f, 0.30f, 0.42f, 0.30f); circ(0.68f, 0.30f, 0.055f, fill = true); circ(0.68f, 0.68f, 0.055f, fill = true)
            }
            // About: lingkaran info dengan titik & garis
            MainTab.ABOUT -> {
                circ(cx / s, cy / s, 0.34f)
                circ(cx / s, 0.30f, 0.055f, fill = true)
                line(cx / s, 0.44f, cx / s, 0.72f)
            }
            // Setting: gear dari lingkaran + jari
            MainTab.SETTINGS -> {
                circ(cx / s, cy / s, 0.14f); circ(cx / s, cy / s, 0.05f, fill = true)
                for (a in 0 until 6) {
                    val ang = (a * 60.0) * (Math.PI / 180.0)
                    val x1 = cx / s + (0.20f * kotlin.math.cos(ang)).toFloat(); val y1 = cy / s + (0.20f * kotlin.math.sin(ang)).toFloat()
                    val x2 = cx / s + (0.32f * kotlin.math.cos(ang)).toFloat(); val y2 = cy / s + (0.32f * kotlin.math.sin(ang)).toFloat()
                    line(x1, y1, x2, y2)
                }
            }
        }
    }
}

@Composable
private fun AxelAppRoot(app: AxelApplication) {
    val context = LocalContext.current
    val bgSource = app.backgroundSettings.source

    // Nama player (login offline) — disimpan lokal, tanpa server.
    val playerPrefs = remember { context.getSharedPreferences("axel_player", Context.MODE_PRIVATE) }
    var playerName by remember { mutableStateOf(playerPrefs.getString("name", "Steve") ?: "Steve") }
    var showLoginDialog by remember { mutableStateOf(false) }

    // Kontrol sentuh & pengaturan peluncuran: state global agar perubahan di
    // Setting langsung dipakai saat game dimulai (resolusi, FPS, renderer, overlay).
    var overlayTheme by remember { mutableStateOf(ControlPrefs.loadTheme(context)) }
    var overlayFeatures by remember { mutableStateOf(ControlPrefs.loadFeatures(context)) }
    var launchSettings by remember { mutableStateOf(GameSettings.load(context)) }
    val musicController = remember { MusicPlayerController(context.applicationContext) }
    DisposableEffect(musicController) { onDispose { musicController.release() } }

    var palette by remember { mutableStateOf<ExtractedPalette?>(null) }
    LaunchedEffect(bgSource) {
        val src = bgSource ?: run { palette = null; return@LaunchedEffect }
        val (uri, isVideo) = when (src) {
            is BackgroundSource.Image -> src.uri to false
            is BackgroundSource.Video -> src.uri to true
        }
        val bmp = BackgroundPaletteReader.readSampleBitmap(context, uri, isVideo)
        palette = bmp?.let { DynamicColorExtractor.extract(it) }
        bmp?.recycle()
    }

    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0.9.x"
    }

    AxelTheme(extracted = palette) {
        val vm: InstanceViewModel = viewModel(
            factory = InstanceViewModel.Factory(app.instanceRepository, app.deviceMemory)
        )
        val state by vm.state.collectAsStateWithLifecycle()
        var tab by remember { mutableStateOf(MainTab.INSTANCE) }
        // Instance yang sedang dibuka panel Mainkan (dipicu tombol PLAY / wizard selesai).
        var launchInstanceId by remember { mutableStateOf<String?>(null) }
        var autoPlayInstanceId by remember { mutableStateOf<String?>(null) }

        val pickBackground = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            if (uri != null) {
                val isVideo = context.contentResolver.getType(uri)?.startsWith("video") == true
                app.backgroundSettings.updateSource(
                    if (isVideo) BackgroundSource.Video(uri) else BackgroundSource.Image(uri)
                )
            }
        }

        fun saveOverlayTheme(updated: OverlayTheme) {
            overlayTheme = updated
            ControlPrefs.saveTheme(context, updated)
        }
        fun saveOverlayFeatures(updated: Set<OverlayFeature>) {
            overlayFeatures = updated
            ControlPrefs.saveFeatures(context, updated)
        }
        fun saveLaunchSettings(updated: LaunchSettings) {
            launchSettings = updated
            GameSettings.save(context, updated)
        }

        Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {

            // ── KOLOM 1: rail navigasi kiri (logo AX di Instance, back di tab lain, About di bawah) ──
            Column(
                Modifier.width(68.dp).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
                    .border(2.dp, MaterialTheme.colorScheme.outline)
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (tab == MainTab.INSTANCE) {
                    Box(
                        Modifier.size(56.dp).clip(RoundedCornerShape(16.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.secondary,
                                    )
                                )
                            )
                            .border(3.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f), RoundedCornerShape(16.dp))
                            .clickable { tab = MainTab.INSTANCE },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "AX",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Black,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "AXEL",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                    )
                } else {
                    RailButton(MainTab.INSTANCE, selected = false) {
                        tab = MainTab.INSTANCE
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Sidebar: Instance, Music, Kontrol (Mainkan dihapus; Setting di kanan atas).
                    listOf(MainTab.MUSIC, MainTab.CONTROLS).forEach { t ->
                        RailButton(t, selected = tab == t) { tab = t }
                        Spacer(Modifier.height(6.dp))
                    }
                }
                // About di paling bawah sidebar.
                RailButton(MainTab.ABOUT, selected = tab == MainTab.ABOUT) { tab = MainTab.ABOUT }
            }

            // ── KOLOM 2: login / avatar player ──
            Column(
                Modifier.width(196.dp).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
                    .padding(12.dp),
            ) {
                Button(
                    onClick = { showLoginDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("👤 Login · $playerName") }

                Spacer(Modifier.height(12.dp))

                Card(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
                    ),
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        PlayerSkin(playerName)
                        Spacer(Modifier.height(10.dp))
                        Text(playerName, style = MaterialTheme.typography.titleMedium)
                        Text("Offline Account", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Text("${state.instances.size} instance", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Total main: ${state.instances.sumOf { it.totalPlaytimeSeconds } / 3600} jam",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ── KOLOM 3: area utama — background gambar/video + konten ──
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .padding(10.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                    .border(5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(28.dp))
                    .border(2.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(28.dp)),
            ) {
                if (bgSource != null) {
                    DynamicBackground(source = bgSource, tuning = app.perfTuning, modifier = Modifier.fillMaxSize())
                }

                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.62f),
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.30f),
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.10f),
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.34f),
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.62f),
                            )
                        )
                    )
                )

                Column(Modifier.fillMaxSize().padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when (tab) {
                                MainTab.INSTANCE -> "Instance Minecraft Java"
                                MainTab.MUSIC -> "Music Player"
                                MainTab.CONTROLS -> "Kontrol Sentuh"
                                MainTab.ABOUT -> "About"
                                MainTab.SETTINGS -> "Setting"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        // Tombol Setting di kanan atas (menggantikan tab Setting di sidebar).
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (tab == MainTab.SETTINGS) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                                )
                                .border(
                                    1.5.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable {
                                    tab = if (tab == MainTab.SETTINGS) MainTab.INSTANCE else MainTab.SETTINGS
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            RailIcon(MainTab.SETTINGS, active = tab == MainTab.SETTINGS)
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    Box(Modifier.fillMaxSize()) {
                        when (tab) {
                            MainTab.INSTANCE -> {
                                val launchInst = state.instances.firstOrNull { it.id == launchInstanceId }
                                if (launchInst != null) {
                                    GameLaunchPanel(
                                        instance = launchInst,
                                        mojangRoot = app.minecraftRoot,
                                        runtimeManager = app.runtimeManager,
                                        onGoDownload = { launchInstanceId = null; tab = MainTab.INSTANCE },
                                        deviceMemory = app.deviceMemory,
                                        gameDirFor = { id -> app.instanceRepository.gameDir(id) },
                                        username = playerName,
                                        controlTheme = overlayTheme,
                                        controlFeatures = overlayFeatures,
                                        autoPlay = autoPlayInstanceId == launchInst.id,
                                        onAutoPlayConsumed = {
                                            if (autoPlayInstanceId == launchInst.id) autoPlayInstanceId = null
                                        },
                                        launchSettings = launchSettings,
                                        onBack = {
                                            launchInstanceId = null
                                            if (autoPlayInstanceId == launchInst.id) autoPlayInstanceId = null
                                        },
                                    )
                                } else {
                                    AxelHome(
                                        vm = vm,
                                        state = state,
                                        mojangClient = app.mojangClient,
                                        modLoaderClient = app.modLoaderClient,
                                        modrinthClient = app.modrinthClient,
                                        minecraftRoot = app.minecraftRoot,
                                        repo = app.instanceRepository,
                                        onPlayInstance = { inst ->
                                            vm.select(inst.id)
                                            launchInstanceId = inst.id
                                            autoPlayInstanceId = inst.id
                                        },
                                        onCreated = { inst ->
                                            vm.select(inst.id)
                                            vm.refresh()
                                            launchInstanceId = inst.id
                                            autoPlayInstanceId = inst.id
                                        },
                                    )
                                }
                            }
                            MainTab.MUSIC -> MusicPanel(musicController)
                            MainTab.CONTROLS -> ControlSettingsPanel(
                                theme = overlayTheme,
                                features = overlayFeatures,
                                onThemeChanged = { saveOverlayTheme(it) },
                                onFeaturesChanged = { saveOverlayFeatures(it) },
                            )
                            MainTab.ABOUT -> AboutPanel(
                                versionName = versionName,
                                instanceCount = state.instances.size,
                                totalPlaytimeSeconds = state.instances.sumOf { it.totalPlaytimeSeconds },
                                deviceMemoryTotalMb = app.deviceMemory.totalBytes / (1024L * 1024L),
                            )
                            MainTab.SETTINGS -> SettingsPanel(
                                playerName = playerName,
                                hasBackground = bgSource != null,
                                onPickBackground = { pickBackground.launch(arrayOf("image/*", "video/*")) },
                                onClearBackground = { app.backgroundSettings.updateSource(null) },
                                onLogin = { showLoginDialog = true },
                                launchSettings = launchSettings,
                                onLaunchSettingsChanged = { saveLaunchSettings(it) },
                                overlayTheme = overlayTheme,
                                overlayFeatures = overlayFeatures,
                                onOverlayThemeChanged = { saveOverlayTheme(it) },
                                onOverlayFeaturesChanged = { saveOverlayFeatures(it) },
                            )
                        }
                    }
                }
            }
        }

        if (showLoginDialog) {
            var draft by remember { mutableStateOf(playerName) }
            AlertDialog(
                onDismissRequest = { showLoginDialog = false },
                title = { Text("Login (Offline)") },
                text = {
                    Column {
                        Text("Nama ini dipakai sebagai nama player & avatar. Tidak ada server/online account di versi ini.")
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = draft, onValueChange = { draft = it.take(24) },
                            label = { Text("Nama player") }, singleLine = true,
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        val finalName = draft.ifBlank { "Steve" }
                        playerName = finalName
                        playerPrefs.edit().putString("name", finalName).apply()
                        showLoginDialog = false
                    }) { Text("Masuk") }
                },
                dismissButton = { TextButton(onClick = { showLoginDialog = false }) { Text("Batal") } },
            )
        }
    }
}

private data class McBox(
    val minX: Float, val minY: Float, val minZ: Float,
    val maxX: Float, val maxY: Float, val maxZ: Float,
    val colorFront: Color, val colorBack: Color,
    val colorLeft: Color, val colorRight: Color,
    val colorTop: Color, val colorBottom: Color,
)

/** Satu wajah kubus model 3D: empat sudut dalam koordinat model + warnanya. */
private data class McFace(
    val a: McVec, val b: McVec, val c: McVec, val d: McVec, val color: Color, val depth: Float,
)

private data class McVec(val x: Float, val y: Float, val z: Float)

private fun mcShade(c: Color, f: Float): Color = Color(
    red = (c.red * f).coerceIn(0f, 1f),
    green = (c.green * f).coerceIn(0f, 1f),
    blue = (c.blue * f).coerceIn(0f, 1f),
    alpha = 1f,
)

/**
 * Model pemain Minecraft 3D yang bisa DIPUTAR dengan digeser.
 *
 * Kotak model asli (satuan piksel): kepala 8x8x8, badan 8x12x4, lengan/kaki
 * 4x12x4, total tinggi 32. Kamera menghadap wajah depan model (z minimum)
 * sehingga wajah langsung terlihat. Geser horizontal memutar yaw (ke kanan =
 * berputar ke kanan, tidak terbalik), geser vertikal memutar pitch terbatas.
 * Semua wajah diurutkan painter algorithm berdasarkan kedalaman kamera;
 * detail piksel (wajah, lengan, sepatu, rambut) digambar sedikit di depan
 * permukaannya agar tidak tertutup wajah kotak (bebas z-fighting).
 */
@Composable
private fun PlayerSkin(playerName: String) {
    // Sudut awal: 3/4 menghadap depan (yaw = pi - 0.52).
    var yaw by remember { mutableFloatStateOf(3.14159f - 0.52f) }
    var pitch by remember { mutableFloatStateOf(0.12f) }

    val skin = Color(0xFFB47A4F)
    val hair = Color(0xFF3B2214)
    val shirt = Color(0xFF00AAAA)
    val pants = Color(0xFF4040C8)
    val shoes = Color(0xFF686868)

    fun box(
        minX: Float, minY: Float, minZ: Float, maxX: Float, maxY: Float, maxZ: Float,
        front: Color, sideL: Color, sideR: Color, top: Color, back: Color,
    ) = McBox(
        minX, minY, minZ, maxX, maxY, maxZ,
        front, back,
        mcShade(sideL, 0.82f), mcShade(sideR, 0.82f),
        mcShade(top, 1.14f), mcShade(front, 0.55f),
    )

    val boxes = listOf(
        box(4f, 0f, -2f, 12f, 8f, 6f, skin, skin, skin, skin, skin),
        box(4f, 8f, 0f, 12f, 20f, 4f, shirt, shirt, shirt, shirt, shirt),
        box(0f, 8f, 0f, 4f, 20f, 4f, shirt, shirt, shirt, shirt, skin),
        box(12f, 8f, 0f, 16f, 20f, 4f, shirt, shirt, shirt, shirt, skin),
        box(4f, 20f, 0f, 8f, 32f, 4f, pants, pants, pants, pants, pants),
        box(8f, 20f, 0f, 12f, 32f, 4f, pants, pants, pants, pants, pants),
    )

    Box(
        Modifier.size(width = 112.dp, height = 168.dp)
            .pointerInput(playerName) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        // Invert dari versi lama: geser kanan = putar kanan,
                        // geser bawah = menunduk ke bawah.
                        yaw += dragAmount.x * 0.010f
                        pitch = (pitch - dragAmount.y * 0.006f).coerceIn(-0.45f, 0.55f)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f - 6.dp.toPx()
            // Skala muat: tinggi model 32 + ruang rotasi pitch, lebar 16 + ruang yaw.
            val u = minOf(size.width / 18f, size.height / 37f)
            val cosY = kotlin.math.cos(yaw); val sinY = kotlin.math.sin(yaw)
            val cosX = kotlin.math.cos(pitch); val sinX = kotlin.math.sin(pitch)
            fun rot(v: McVec): McVec {
                val dx = v.x - 8f; val dy = v.y - 16f; val dz = v.z - 2f
                val x1 = dx * cosY + dz * sinY
                val z1 = -dx * sinY + dz * cosY
                val y2 = dy * cosX - z1 * sinX
                val z2 = dy * sinX + z1 * cosX
                return McVec(x1, y2, z2)
            }
            fun proj(v: McVec): androidx.compose.ui.geometry.Offset {
                val r = rot(v)
                return androidx.compose.ui.geometry.Offset(cx + r.x * u, cy + r.y * u)
            }
            val faces = mutableListOf<McFace>()
            fun quadFace(a: McVec, b: McVec, c: McVec, d: McVec, color: Color) {
                val ra = rot(a); val rb = rot(b); val rc = rot(c); val rd = rot(d)
                val depth = (ra.z + rb.z + rc.z + rd.z) / 4f
                faces.add(McFace(a, b, c, d, color, depth))
            }
            fun drawBox(b: McBox) {
                quadFace(McVec(b.maxX, b.minY, b.maxZ), McVec(b.minX, b.minY, b.maxZ), McVec(b.minX, b.maxY, b.maxZ), McVec(b.maxX, b.maxY, b.maxZ), b.colorBack)
                quadFace(McVec(b.minX, b.minY, b.minZ), McVec(b.maxX, b.minY, b.minZ), McVec(b.maxX, b.maxY, b.minZ), McVec(b.minX, b.maxY, b.minZ), b.colorFront)
                quadFace(McVec(b.minX, b.minY, b.maxZ), McVec(b.minX, b.minY, b.minZ), McVec(b.minX, b.maxY, b.minZ), McVec(b.minX, b.maxY, b.maxZ), b.colorLeft)
                quadFace(McVec(b.maxX, b.minY, b.minZ), McVec(b.maxX, b.minY, b.maxZ), McVec(b.maxX, b.maxY, b.maxZ), McVec(b.maxX, b.maxY, b.minZ), b.colorRight)
                quadFace(McVec(b.minX, b.minY, b.minZ), McVec(b.maxX, b.minY, b.minZ), McVec(b.maxX, b.minY, b.maxZ), McVec(b.minX, b.minY, b.maxZ), b.colorTop)
                quadFace(McVec(b.minX, b.maxY, b.maxZ), McVec(b.maxX, b.maxY, b.maxZ), McVec(b.maxX, b.maxY, b.minZ), McVec(b.minX, b.maxY, b.minZ), b.colorBottom)
            }

            // Detail piksel digambar sedikit keluar dari permukaan (epsilon 0.06)
            // agar tidak z-fighting dengan wajah kotaknya.
            fun pxFront(x: Float, y: Float, col: Color, z: Float = -0.06f) {
                quadFace(McVec(x, y, z), McVec(x + 1f, y, z), McVec(x + 1f, y + 1f, z), McVec(x, y + 1f, z), col)
            }
            fun pxRight(x: Float, zz: Float, y: Float, col: Color) {
                quadFace(McVec(x, y, zz), McVec(x, y, zz + 1f), McVec(x, y + 1f, zz + 1f), McVec(x, y + 1f, zz), col)
            }

            for (b in boxes) drawBox(b)

            // Wajah depan kepala (z = -2.06): rambut 2 baris, sisi rambut, mata, hidung, mulut.
            val eyeWhite = Color.White; val iris = Color(0xFF3A2F7A); val mouth = Color(0xFF7A4A21)
            val faceZ = -2.06f
            for (x in 4..11) { pxFront(x.toFloat(), 0f, hair, faceZ); pxFront(x.toFloat(), 1f, hair, faceZ) }
            pxFront(4f, 2f, hair, faceZ); pxFront(11f, 2f, hair, faceZ); pxFront(4f, 3f, hair, faceZ); pxFront(11f, 3f, hair, faceZ)
            pxFront(5f, 4f, eyeWhite, faceZ); pxFront(6f, 4f, iris, faceZ); pxFront(9f, 4f, eyeWhite, faceZ); pxFront(10f, 4f, iris, faceZ)
            pxFront(7f, 5f, mcShade(skin, 0.88f), faceZ); pxFront(8f, 5f, mcShade(skin, 0.88f), faceZ)
            pxFront(7f, 6f, mouth, faceZ); pxFront(8f, 6f, mouth, faceZ)

            // Lengan: baju 5px di atas (y 8..13), kulit di bawah (y 13..20) — depan & sisi kanan.
            for (x in 0..3) for (y in 13..19) pxFront(x.toFloat(), y.toFloat(), skin)
            for (x in 12..15) for (y in 13..19) pxFront(x.toFloat(), y.toFloat(), skin)
            for (y in 13..19) pxRight(16.06f, 0f, y.toFloat(), mcShade(skin, 0.82f))
            // Kaki: sepatu 2px terbawah (y 30..32) — depan & sisi kanan kaki kanan.
            for (x in 4..7) for (y in 30..31) pxFront(x.toFloat(), y.toFloat(), shoes)
            for (x in 8..11) for (y in 30..31) pxFront(x.toFloat(), y.toFloat(), shoes)
            for (y in 30..31) pxRight(12.06f, 0f, y.toFloat(), mcShade(shoes, 0.82f))
            // Rambut menutupi atas kepala (bidang atas y = -0.06).
            for (zz in -2..5) for (x in 4..11) {
                quadFace(McVec(x.toFloat(), -0.06f, zz.toFloat()), McVec(x + 1f, -0.06f, zz.toFloat()), McVec(x + 1f, -0.06f, zz + 1f), McVec(x.toFloat(), -0.06f, zz + 1f), mcShade(hair, 1.14f))
            }

            // Urutkan painter: kedalaman kecil = jauh, besar = dekat kamera (+z).
            val ordered = faces.sortedBy { it.depth }
            for (f in ordered) {
                val pa = proj(f.a); val pb = proj(f.b); val pc = proj(f.c); val pd = proj(f.d)
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(pa.x, pa.y); lineTo(pb.x, pb.y); lineTo(pc.x, pc.y); lineTo(pd.x, pd.y); close()
                }
                drawPath(path, f.color)
            }
        }
        Text(
            "↔ geser untuk memutar",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
        )
    }
}

@Composable
private fun RailButton(tab: MainTab, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(56.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RailIcon(tab, selected)
        Text(tab.label, style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AxelHome(
    vm: InstanceViewModel,
    state: com.axel.launcher.feature.instance.InstanceUiState,
    mojangClient: com.axel.launcher.feature.minecraft.MojangClient,
    modLoaderClient: com.axel.launcher.feature.launch.ModLoaderClient,
    modrinthClient: com.axel.launcher.feature.modrinth.ModrinthClient,
    minecraftRoot: java.io.File,
    repo: com.axel.launcher.feature.instance.InstanceRepository,
    onPlayInstance: (com.axel.launcher.feature.instance.Instance) -> Unit,
    onCreated: (com.axel.launcher.feature.instance.Instance) -> Unit = {},
) {
    var showCreate by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val tmp = java.io.File(context.cacheDir, "import-" + System.currentTimeMillis() + ".zip")
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                        } ?: error("Tidak dapat membuka file import.")
                        repo.importInstance(tmp)
                    }
                }.onSuccess { vm.refresh() }.onFailure { e ->
                    val sel = state.selectedId
                    if (!sel.isNullOrBlank()) {
                        vm.markStatus(sel, com.axel.launcher.feature.instance.InstanceStatus.PERLU_PERBAIKAN, "Import gagal: " + e.message)
                    }
                }
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreate = !showCreate }) { Text("+") }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Instance (" + state.instances.size + ")", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }) {
                    Text("Import .zip")
                }
            }
            Spacer(Modifier.height(8.dp))
            state.ramWarning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall); Spacer(Modifier.height(6.dp)) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall); Spacer(Modifier.height(6.dp)) }

            if (showCreate) {
                CreateInstanceWizard(
                    mojang = mojangClient, loaderClient = modLoaderClient,
                    modrinth = modrinthClient,
                    minecraftRoot = minecraftRoot, repo = repo,
                    onDone = { inst -> vm.select(inst.id); vm.refresh(); showCreate = false; onCreated(inst) },
                    onDismiss = { showCreate = false; vm.refresh() },
                )
            }
            if (state.instances.isEmpty() && !state.loading) {
                Text("Belum ada instance. Ketuk + untuk membuka wizard pembuatan (versi Mojang resmi + loader, diunduh sungguhan).",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 260.dp),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.instances, key = { it.id }) { inst ->
                        ManageInstanceCard(
                            instance = inst, repo = repo,
                            onPlay = { vm.select(inst.id); onPlayInstance(inst) },
                            onChanged = { vm.refresh() },
                            onDeleted = { vm.refresh() },
                        )
                    }
                }
            }
        }
    }
}

/** Panel Kontrol (tab Kontrol): kustomisasi tema, posisi, ukuran, dan tombol overlay. */
@Composable
private fun ControlSettingsPanel(
    theme: OverlayTheme,
    features: Set<OverlayFeature>,
    onThemeChanged: (OverlayTheme) -> Unit,
    onFeaturesChanged: (Set<OverlayFeature>) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)),
        ) {
            Column(Modifier.padding(16.dp)) {
                ControlPanel(
                    theme = theme,
                    visibleFeatures = features,
                    onThemeChanged = onThemeChanged,
                    onFeaturesChanged = onFeaturesChanged,
                )
            }
        }
    }
}

private fun queryTrackTitle(context: Context, uri: Uri): String {
    val name = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
    return name?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: uri.toString()
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val m = totalSec / 60
    val s = totalSec % 60
    return m.toString().padStart(2, '0') + ":" + s.toString().padStart(2, '0')
}

/** Music player nyata: tambah lagu audio dari perangkat (SAF), playlist tersimpan, kontrol penuh. */
@Composable
private fun MusicPanel(controller: MusicPlayerController) {
    val context = LocalContext.current
    val state by controller.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            val tracks = uris.map { uri -> MusicTrack(uri.toString(), queryTrackTitle(context, uri)) }
            controller.addTracks(tracks)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)),
        ) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🎵 Music Player", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Button(onClick = { picker.launch(arrayOf("audio/*")) }) { Text("＋ Tambah Lagu") }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(
                        onClick = { controller.clearPlaylist() },
                        enabled = state.tracks.isNotEmpty(),
                    ) { Text("Hapus Semua") }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Pilih file audio dari perangkat (mp3/ogg/wav/m4a). Playlist & volume tersimpan otomatis; " +
                        "musik berhenti hanya saat aplikasi ditutup.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.error?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)),
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(state.title ?: "Belum ada lagu diputar", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                val durSec = (state.durationMs / 1000f).coerceAtLeast(0f)
                val maxDur = if (durSec > 0f) durSec else 1f
                Slider(
                    value = (state.positionMs / 1000f).coerceIn(0f, maxDur),
                    onValueChange = { v -> controller.seekTo((v * 1000f).toLong()) },
                    valueRange = 0f..maxDur,
                    enabled = state.durationMs > 0,
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(formatMs(state.positionMs), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(formatMs(state.durationMs), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { controller.prev() },
                        enabled = state.tracks.isNotEmpty(),
                    ) { Text("⏮") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = { controller.toggle() },
                        enabled = state.tracks.isNotEmpty(),
                    ) { Text(if (state.isPlaying) "⏸ Pause" else "▶ Putar") }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(
                        onClick = { controller.next() },
                        enabled = state.tracks.isNotEmpty(),
                    ) { Text("⏭") }
                    Spacer(Modifier.width(10.dp))
                    Text("Vol", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = state.volume,
                        onValueChange = { controller.setVolume(it) },
                        valueRange = 0f..1f,
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    )
                    Text("${(state.volume * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth().weight(1f),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)),
        ) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Text("Playlist (${state.tracks.size})", style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(6.dp))
                if (state.tracks.isEmpty()) {
                    Text(
                        "Belum ada lagu. Ketuk “＋ Tambah Lagu” lalu pilih file audio dari perangkat.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(state.tracks, key = { idx, tr -> idx.toString() + ":" + tr.uri }) { idx, track ->
                            val active = idx == state.currentIndex
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (active) MaterialTheme.colorScheme.primaryContainer
                                        else Color.Transparent
                                    )
                                    .clickable { controller.playIndex(idx) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    (if (active) "▶ " else "") + (idx + 1) + ". " + track.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { controller.removeTrack(idx) }) { Text("Hapus") }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Panel Setting (dibuka dari tombol kanan atas). */
@Composable
private fun SettingsPanel(
    playerName: String,
    hasBackground: Boolean,
    onPickBackground: () -> Unit,
    onClearBackground: () -> Unit,
    onLogin: () -> Unit,
    launchSettings: LaunchSettings,
    onLaunchSettingsChanged: (LaunchSettings) -> Unit,
    overlayTheme: OverlayTheme,
    overlayFeatures: Set<OverlayFeature>,
    onOverlayThemeChanged: (OverlayTheme) -> Unit,
    onOverlayFeaturesChanged: (Set<OverlayFeature>) -> Unit,
) {
    val sectionShape = RoundedCornerShape(18.dp)
    fun cardColors() = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // ── Akun & tampilan ──
        Card(Modifier.fillMaxWidth(), shape = sectionShape, colors = cardColors()) {
            Column(Modifier.padding(14.dp)) {
                Text("⚙ Setting", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("Player: $playerName (offline)", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onLogin) { Text("👤 Login / Ganti Nama") }
                    OutlinedButton(onClick = onPickBackground) { Text("🖼 Ganti Background") }
                    if (hasBackground) OutlinedButton(onClick = onClearBackground) { Text("Hapus Background") }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // ── Resolusi game ──
        var wDraft by remember(launchSettings.windowWidth) { mutableStateOf(launchSettings.windowWidth.toString()) }
        var hDraft by remember(launchSettings.windowHeight) { mutableStateOf(launchSettings.windowHeight.toString()) }
        Card(Modifier.fillMaxWidth(), shape = sectionShape, colors = cardColors()) {
            Column(Modifier.padding(14.dp)) {
                Text("Resolusi Game", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(
                    "Ukuran jendela render game. Aktif: ${launchSettings.windowWidth}×${launchSettings.windowHeight} px",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                GameSettings.resolutionPresets.chunked(3).forEach { rowPresets ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowPresets.forEach { (w, h) ->
                            FilterChip(
                                selected = launchSettings.windowWidth == w && launchSettings.windowHeight == h,
                                onClick = { onLaunchSettingsChanged(launchSettings.copy(windowWidth = w, windowHeight = h)) },
                                label = { Text("${w}×${h}") },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = wDraft, onValueChange = { wDraft = it.filter(Char::isDigit).take(4) },
                        label = { Text("Lebar") }, singleLine = true, modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = hDraft, onValueChange = { hDraft = it.filter(Char::isDigit).take(4) },
                        label = { Text("Tinggi") }, singleLine = true, modifier = Modifier.weight(1f),
                    )
                    Button(onClick = {
                        val w = wDraft.toIntOrNull()?.coerceIn(320, 3840)
                        val h = hDraft.toIntOrNull()?.coerceIn(240, 2160)
                        if (w != null && h != null) {
                            onLaunchSettingsChanged(launchSettings.copy(windowWidth = w, windowHeight = h))
                        }
                    }) { Text("Terapkan") }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // ── Batas FPS ──
        Card(Modifier.fillMaxWidth(), shape = sectionShape, colors = cardColors()) {
            Column(Modifier.padding(14.dp)) {
                Text("Batas FPS", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(
                    "Ditulis ke maxFps di options.txt instance saat game dimulai (260 = tak terbatas). " +
                        "Aktif: ${GameSettings.fpsLabel(launchSettings.fpsLimit)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                GameSettings.fpsOptions.chunked(4).forEach { rowFps ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowFps.forEach { fps ->
                            FilterChip(
                                selected = launchSettings.fpsLimit == fps,
                                onClick = { onLaunchSettingsChanged(launchSettings.copy(fpsLimit = fps)) },
                                label = { Text(GameSettings.fpsLabel(fps)) },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // ── Renderer ──
        Card(Modifier.fillMaxWidth(), shape = sectionShape, colors = cardColors()) {
            Column(Modifier.padding(14.dp)) {
                Text("Renderer Grafis", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                GameSettings.renderers.forEach { r ->
                    FilterChip(
                        selected = launchSettings.renderer == r.id,
                        onClick = { onLaunchSettingsChanged(launchSettings.copy(renderer = r.id)) },
                        label = { Text(r.label) },
                    )
                    Text(
                        r.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (r.experimental) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // ── Kustomisasi kontrol sentuh ──
        Card(Modifier.fillMaxWidth(), shape = sectionShape, colors = cardColors()) {
            Column(Modifier.padding(14.dp)) {
                ControlPanel(
                    theme = overlayTheme,
                    visibleFeatures = overlayFeatures,
                    onThemeChanged = onOverlayThemeChanged,
                    onFeaturesChanged = onOverlayFeaturesChanged,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}
