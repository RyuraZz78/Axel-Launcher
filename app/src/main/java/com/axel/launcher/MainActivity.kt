package com.axel.launcher

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.axel.launcher.core.theme.AxelTheme
import com.axel.launcher.core.theme.BackgroundPaletteReader
import com.axel.launcher.core.theme.DynamicColorExtractor
import com.axel.launcher.core.theme.ExtractedPalette
import com.axel.launcher.feature.background.BackgroundSource
import com.axel.launcher.feature.background.DynamicBackground
import com.axel.launcher.feature.dashboard.PerformanceDashboard
import com.axel.launcher.feature.instance.InstanceViewModel
import com.axel.launcher.feature.instance.LoaderType
import com.axel.launcher.feature.launch.GameLaunchPanel
import com.axel.launcher.feature.instance.CreateInstanceWizard
import com.axel.launcher.feature.instance.ManageInstanceCard
import com.axel.launcher.feature.music.MusicPlayerController
import com.axel.launcher.feature.music.StubMusicStreamResolver
import com.axel.launcher.feature.touchcontrol.ControlPanel
import com.axel.launcher.feature.touchcontrol.OverlayFeature
import com.axel.launcher.feature.touchcontrol.OverlayTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Entry activity — LANDSCAPE (dikunci lewat manifest).
 * Layout mengikuti sketsa:
 *  [rail kiri tipis: back / instance / music / setting bawah]
 *  [kolom profil: tombol login / avatar player / kata-kata]
 *  [area utama kanan: background gambar/video + konten tab aktif]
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
    DASHBOARD("Dashboard"),
    MUSIC("Music"),
    CONTROLS("Kontrol"),
    PLAY("Mainkan"),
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
            // Dashboard: garis grafik naik
            MainTab.DASHBOARD -> {
                line(0.18f, 0.30f, 0.38f, 0.48f); line(0.38f, 0.48f, 0.55f, 0.28f); line(0.55f, 0.28f, 0.82f, 0.42f); line(0.15f, 0.78f, 0.85f, 0.78f)
            }
            // Music: not balok
            MainTab.MUSIC -> {
                rect(0.28f, 0.52f, 0.18f, 0.30f, fill = true); line(0.46f, 0.58f, 0.46f, 0.24f); rect(0.46f, 0.24f, 0.28f, 0.14f, fill = true)
            }
            // Kontrol: d-pad + tombol
            MainTab.CONTROLS -> {
                line(0.30f, 0.18f, 0.30f, 0.42f); line(0.18f, 0.30f, 0.42f, 0.30f); circ(0.68f, 0.30f, 0.055f, fill = true); circ(0.68f, 0.68f, 0.055f, fill = true)
            }
            // Mainkan: segitiga play
            MainTab.PLAY -> {
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(0.34f * s, 0.24f * s); lineTo(0.76f * s, 0.50f * s); lineTo(0.34f * s, 0.76f * s); close()
                }, c, style = androidx.compose.ui.graphics.drawscope.Stroke(w * density))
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

private val QUOTES = listOf(
    "Kreatifitas dimulai dari satu blok pertama.",
    "Jangan takut mati, takut tidak pernah mencoba.",
    "Redstone kecil bisa mengubah segalanya.",
    "Dunia baru selalu menunggu untuk dijelajahi.",
    "FPS stabil lebih penting daripada FPS maksimal.",
    "HP kentang pun berhak bermain dengan nyaman.",
)

@Composable
private fun AxelAppRoot(app: AxelApplication) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bgSource = app.backgroundSettings.source

    // Nama player (login offline) — disimpan lokal, tanpa server.
    val playerPrefs = remember { context.getSharedPreferences("axel_player", Context.MODE_PRIVATE) }
    var playerName by remember { mutableStateOf(playerPrefs.getString("name", "Steve") ?: "Steve") }
    var showLoginDialog by remember { mutableStateOf(false) }
    var quoteIndex by remember { mutableIntStateOf(0) }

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

    AxelTheme(extracted = palette) {
        val vm: InstanceViewModel = viewModel(
            factory = InstanceViewModel.Factory(app.instanceRepository, app.deviceMemory)
        )
        val state by vm.state.collectAsStateWithLifecycle()
        var tab by remember { mutableStateOf(MainTab.INSTANCE) }
        // Instance yang baru selesai dibuat wizard -> panel Mainkan langsung membuka game.
        var autoPlayInstanceId by remember { mutableStateOf<String?>(null) }
        val plan by app.optimizationEngine.plan.collectAsStateWithLifecycle()
        val perf by app.optimizationEngine.performanceMonitor.snapshot.collectAsStateWithLifecycle()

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

        Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {

            // ── KOLOM 1: rail navigasi kiri (logo AX di Home, back di tab lain; setting bawah) ──
            Column(
                Modifier.width(68.dp).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
                    .border(2.dp, MaterialTheme.colorScheme.outline)
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Di Home (INSTANCE) tombol atas jadi logo "AX" tebal berwarna aksen;
                // di tab lain tampil panah Back untuk kembali ke Home.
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
                // Navigasi bisa di-scroll (landscape pendek / font besar):
                // weight(1f) tetap mendorong Setting ke bawah bila muat,
                // dan daftar menumpuk aman bila tidak muat.
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MainTab.entries.filter { it != MainTab.SETTINGS }.forEach { t ->
                        RailButton(t, selected = tab == t) { tab = t }
                        Spacer(Modifier.height(6.dp))
                    }
                    RailButton(MainTab.SETTINGS, selected = tab == MainTab.SETTINGS) {
                        tab = MainTab.SETTINGS
                    }
                }
            }

            // ── KOLOM 2: login / avatar player / kata-kata ──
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

                // Avatar player — kartu tinggi seperti sketsa.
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

                Spacer(Modifier.height(12.dp))

                // Kata-kata — ketuk untuk ganti kutipan.
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { quoteIndex = (quoteIndex + 1) % QUOTES.size },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)
                    ),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("“${QUOTES[quoteIndex]}”", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(4.dp))
                        Text("Ketuk untuk kata-kata lain", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // ── KOLOM 3: area utama — background gambar/video + konten ──
            // Tepian background: sudut membulat besar (mulus) + tepian tebal
            // berwarna aksen dengan dua lapis (luar tipis lembut, dalam tegas).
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

                // Scrim kontras: gelap di atas & bawah, terang samar di tengah —
                // teks putih selalu terbaca di atas background apa pun.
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
                                MainTab.PLAY -> "Mainkan — Status Runtime"
                                MainTab.DASHBOARD -> "Dashboard AOE"
                                MainTab.MUSIC -> "Music Player"
                                MainTab.CONTROLS -> "Kontrol Sentuh"
                                MainTab.SETTINGS -> "Setting"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                        )

                    }
                    Spacer(Modifier.height(10.dp))

                    Box(Modifier.fillMaxSize()) {
                        when (tab) {
                            MainTab.INSTANCE -> AxelHome(
                                vm = vm,
                                state = state,
                                mojangClient = app.mojangClient,
                                modLoaderClient = app.modLoaderClient,
                                modrinthClient = app.modrinthClient,
                                minecraftRoot = app.minecraftRoot,
                                repo = app.instanceRepository,
                                onPlayInstance = { inst -> vm.select(inst.id); tab = MainTab.PLAY },
                                onCreated = { inst -> vm.select(inst.id); autoPlayInstanceId = inst.id; tab = MainTab.PLAY },
                                onOptimizeSelected = {
                                    val inst = state.instances.firstOrNull { it.id == state.selectedId }
                                    if (inst != null) scope.launch {
                                        val gameDir = withContext(Dispatchers.IO) {
                                            app.instanceRepository.gameDir(inst.id)
                                        }
                                        withContext(Dispatchers.Default) {
                                            app.optimizationEngine.evaluate(inst, gameDir)
                                        }
                                    }
                                },
                            )
                            MainTab.DASHBOARD -> PerformanceDashboard(
                                plan = plan, perf = perf,
                                logLines = app.optimizationEngine.recentLog(),
                                onSelectProfile = { },
                            )
                            MainTab.MUSIC -> MusicPanel()
                            MainTab.PLAY -> GameLaunchPanel(
                                instance = state.instances.firstOrNull { it.id == state.selectedId },
                                mojangRoot = app.minecraftRoot,
                                runtimeManager = app.runtimeManager,
                                onGoDownload = { tab = MainTab.INSTANCE },
                                deviceMemory = app.deviceMemory,
                                gameDirFor = { id -> app.instanceRepository.gameDir(id) },
                                username = playerName,
                                controlTheme = rememberControlTheme(context),
                                controlFeatures = rememberControlFeatures(context),
                                autoPlay = autoPlayInstanceId == state.selectedId,
                                onAutoPlayConsumed = { autoPlayInstanceId = null },
                            )
                            MainTab.CONTROLS -> ControlSettingsPanel()
                            MainTab.SETTINGS -> SettingsPanel(
                                playerName = playerName,
                                hasBackground = bgSource != null,
                                onPickBackground = { pickBackground.launch(arrayOf("image/*", "video/*")) },
                                onClearBackground = { app.backgroundSettings.updateSource(null) },
                                onLogin = { showLoginDialog = true },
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
 * Model pemain Minecraft asli 3D yang bisa DIPUTAR dengan digeser.
 *
 * Kotak model persis aslinya (satuan piksel): kepala 8x8x8, badan 8x12x4,
 * lengan/kaki 4x12x4, total tinggi 32. Geser horizontal memutar model
 * mengelilingi sumbu Y (yaw); geser vertikal memutar mengelilingi sumbu X
 * (pitch, dibatasi -0.45..0.55 rad). Semua wajah digambar dengan painter
 * algorithm (urut kedalaman kamera) sehingga sisi yang menghadap kamera
 * selalu menutupi sisi belakang — seperti render 3D sungguhan.
 *
 * Tekstur memakai palet & tata letak Steve klasik per wajah: wajah depan
 * lengkap dengan mata/hidung/mulut, sisi untuk lengan/kaki digambar per
 * piksel (baju di atas, kulit/sepatu di bawah) agar perbatasan antar-piksel
 * tetap tajam dan proporsional 1:1 dengan model.
 */
@Composable
private fun PlayerSkin(playerName: String) {
    // Sudut awal: sedikit serong agar terlihat 3D sejak pertama.
    var yaw by remember { mutableFloatStateOf(-0.62f) }
    var pitch by remember { mutableFloatStateOf(0.18f) }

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

    // Model berpusat di x=8, z=2 (tengah kedalaman), y dari 0 (atas kepala)
    // sampai 32 (telapak kaki).
    val boxes = listOf(
        box(4f, 0f, -2f, 12f, 8f, 6f, skin, skin, skin, skin, skin),          // kepala 8x8x8 (z -2..6)
        box(4f, 8f, 0f, 12f, 20f, 4f, shirt, shirt, shirt, shirt, shirt),      // badan 8x12x4
        box(0f, 8f, 0f, 4f, 20f, 4f, shirt, shirt, shirt, shirt, skin),         // lengan kiri
        box(12f, 8f, 0f, 16f, 20f, 4f, shirt, shirt, shirt, shirt, skin),       // lengan kanan
        box(4f, 20f, 0f, 8f, 32f, 4f, pants, pants, pants, pants, pants),       // kaki kiri
        box(8f, 20f, 0f, 12f, 32f, 4f, pants, pants, pants, pants, pants),      // kaki kanan
    )

    Box(
        Modifier.size(width = 104.dp, height = 150.dp)
            .pointerInput(playerName) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        yaw -= dragAmount.x * 0.008f
                        pitch = (pitch + dragAmount.y * 0.004f).coerceIn(-0.45f, 0.55f)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f + 4.dp.toPx()
            // Skala: rentang model setelah rotasi -31..31, diberi ruang aman.
            val u = minOf(size.width, size.height) / 17.5f
            val cosY = kotlin.math.cos(yaw); val sinY = kotlin.math.sin(yaw)
            val cosX = kotlin.math.cos(pitch); val sinX = kotlin.math.sin(pitch)
            fun rot(v: McVec): McVec {
                // Pusat model: (8, 16, 2)
                val dx = v.x - 8f; val dy = v.y - 16f; val dz = v.z - 2f
                // Yaw mengelilingi sumbu Y
                val x1 = dx * cosY + dz * sinY
                val z1 = -dx * sinY + dz * cosY
                // Pitch mengelilingi sumbu X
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
                val pa = proj(a); val pb = proj(b); val pc = proj(c); val pd = proj(d)
                val depth = (rot(a).z + rot(b).z + rot(c).z + rot(d).z) / 4f
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(pa.x, pa.y); lineTo(pb.x, pb.y); lineTo(pc.x, pc.y); lineTo(pd.x, pd.y); close()
                }
                // Hanya simpan — digambar sekali terurut painter di akhir Canvas.
                faces.add(McFace(a, b, c, d, color, depth))
            }
            fun drawBox(b: McBox) {
                // Belakang (z maks)
                quadFace(McVec(b.maxX, b.minY, b.maxZ), McVec(b.minX, b.minY, b.maxZ), McVec(b.minX, b.maxY, b.maxZ), McVec(b.maxX, b.maxY, b.maxZ), b.colorBack)
                // Depan (z min)
                quadFace(McVec(b.minX, b.minY, b.minZ), McVec(b.maxX, b.minY, b.minZ), McVec(b.maxX, b.maxY, b.minZ), McVec(b.minX, b.maxY, b.minZ), b.colorFront)
                // Kiri (x min)
                quadFace(McVec(b.minX, b.minY, b.maxZ), McVec(b.minX, b.minY, b.minZ), McVec(b.minX, b.maxY, b.minZ), McVec(b.minX, b.maxY, b.maxZ), b.colorLeft)
                // Kanan (x maks)
                quadFace(McVec(b.maxX, b.minY, b.minZ), McVec(b.maxX, b.minY, b.maxZ), McVec(b.maxX, b.maxY, b.maxZ), McVec(b.maxX, b.maxY, b.minZ), b.colorRight)
                // Atas (y min)
                quadFace(McVec(b.minX, b.minY, b.minZ), McVec(b.maxX, b.minY, b.minZ), McVec(b.maxX, b.minY, b.maxZ), McVec(b.minX, b.minY, b.maxZ), b.colorTop)
                // Bawah (y maks)
                quadFace(McVec(b.minX, b.maxY, b.maxZ), McVec(b.maxX, b.maxY, b.maxZ), McVec(b.maxX, b.maxY, b.minZ), McVec(b.minX, b.maxY, b.minZ), b.colorBottom)
            }

            // Piksel wajah depan/sisi dalam koordinat model, digambar sebagai
            // quad kecil 1x1 piksel agar perbatasan tetap 1:1.
            fun pxFront(x: Float, y: Float, col: Color, z: Float = 0f) {
                quadFace(McVec(x, y, z), McVec(x + 1f, y, z), McVec(x + 1f, y + 1f, z), McVec(x, y + 1f, z), col)
            }
            fun pxRight(x: Float, zz: Float, y: Float, col: Color) {
                // x tetap di sisi kanan kotak; zz adalah kedalaman 0..8 (kepala) / 0..4.
                quadFace(McVec(x, y, zz), McVec(x, y, zz + 1f), McVec(x, y + 1f, zz + 1f), McVec(x, y + 1f, zz), col)
            }

            for (b in boxes) drawBox(b)

            // Wajah depan (z=0): rambut 2 baris, sisi rambut, mata, hidung, mulut.
            val eyeWhite = Color.White; val iris = Color(0xFF3A2F7A); val mouth = Color(0xFF7A4A21)
            for (x in 4..11) { pxFront(x.toFloat(), 0f, hair, -2f); pxFront(x.toFloat(), 1f, hair, -2f) }
            pxFront(4f, 2f, hair, -2f); pxFront(11f, 2f, hair, -2f); pxFront(4f, 3f, hair, -2f); pxFront(11f, 3f, hair, -2f)
            pxFront(5f, 4f, eyeWhite, -2f); pxFront(6f, 4f, iris, -2f); pxFront(9f, 4f, eyeWhite, -2f); pxFront(10f, 4f, iris, -2f)
            pxFront(7f, 5f, mcShade(skin, 0.88f), -2f); pxFront(8f, 5f, mcShade(skin, 0.88f), -2f)
            pxFront(7f, 6f, mouth, -2f); pxFront(8f, 6f, mouth, -2f)

            // Lengan: baju 5px di atas (y 8..13), kulit di bawah (y 13..20) — depan & sisi kanan.
            for (x in 0..3) for (y in 13..19) pxFront(x.toFloat(), y.toFloat(), skin)
            for (x in 12..15) for (y in 13..19) pxFront(x.toFloat(), y.toFloat(), skin)
            for (y in 13..19) pxRight(16f, 0f, y.toFloat(), mcShade(skin, 0.82f))
            // Kaki: sepatu 2px terbawah (y 30..32) — depan & sisi kanan kaki kanan.
            for (x in 4..7) for (y in 30..31) pxFront(x.toFloat(), y.toFloat(), shoes)
            for (x in 8..11) for (y in 30..31) pxFront(x.toFloat(), y.toFloat(), shoes)
            for (y in 30..31) pxRight(12f, 0f, y.toFloat(), mcShade(shoes, 0.82f))
            // Rambut menutupi atas kepala: baris piksel y=0 pada bidang atas
            // (digambar sebagai quad horizontal y=0, x 4..12, z -2..6).
            for (zz in -2..5) for (x in 4..11) {
                quadFace(McVec(x.toFloat(), 0f, zz.toFloat()), McVec(x + 1f, 0f, zz.toFloat()), McVec(x + 1f, 0f, zz + 1f), McVec(x.toFloat(), 0f, zz + 1f), mcShade(hair, 1.14f))
            }

            // Urutkan painter: dari paling jauh ke paling dekat kamera
            // (z hasil rotasi kecil = jauh). Gambar ulang semua wajah terurut.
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
    onOptimizeSelected: () -> Unit = {},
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
                    // Kegagalan import ditandai pada instance terpilih bila ada (jujur di kartu).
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
                Spacer(Modifier.width(6.dp))
                Button(onClick = onOptimizeSelected) { Text("Optimalkan (AOE)") }
            }
            Spacer(Modifier.height(8.dp))
            state.ramWarning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall); Spacer(Modifier.height(6.dp)) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall); Spacer(Modifier.height(6.dp)) }

            // Wizard kini popup tengah layar (Dialog di dalam CreateInstanceWizard);
            // daftar instance tetap tampil di belakangnya.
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


/** Tema kontrol tersimpan (dipakai GameScreen) — baca prefs yang sama dengan panel Kontrol. */
@Composable
private fun rememberControlTheme(context: Context): OverlayTheme {
    val prefs = remember(context) { context.getSharedPreferences("axel_touch", Context.MODE_PRIVATE) }
    val themeId = prefs.getString("themeId", "minimal") ?: "minimal"
    val base = remember(themeId) { OverlayTheme.byId(themeId) }
    val savedSize = prefs.getFloat("jumpSize", -1f)
    return remember(base, savedSize) {
        if (savedSize > 0) base.copy(
            layouts = base.layouts.map {
                if (it.feature == OverlayFeature.JUMP) it.copy(sizeDp = savedSize) else it
            }
        ) else base
    }
}

/** Fitur overlay tersimpan (default: semua kecuali gesture kamera). */
@Composable
private fun rememberControlFeatures(context: Context): Set<OverlayFeature> {
    val prefs = remember(context) { context.getSharedPreferences("axel_touch", Context.MODE_PRIVATE) }
    val saved = prefs.getStringSet("features", null)
    return remember(saved) {
        if (saved == null) OverlayFeature.entries.filter { it != OverlayFeature.CAMERA_GESTURE }.toSet()
        else OverlayFeature.entries.filter { it.name in saved }.toSet()
    }
}

/**
 * Panel Kontrol: tema + ukuran + transparansi + fitur overlay (disimpan lokal),
 * dengan pratinjau TouchOverlay interaktif yang sama dengan overlay game.
 */
@Composable
private fun ControlSettingsPanel() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("axel_touch", Context.MODE_PRIVATE) }
    var themeId by remember { mutableStateOf(prefs.getString("themeId", "minimal") ?: "minimal") }
    val baseTheme = remember(themeId) { OverlayTheme.byId(themeId) }
    // Terapkan ukuran tersimpan bila ada.
    var theme by remember(themeId) {
        val savedSize = prefs.getFloat("jumpSize", -1f)
        mutableStateOf(
            if (savedSize > 0) baseTheme.copy(
                layouts = baseTheme.layouts.map {
                    if (it.feature == OverlayFeature.JUMP) it.copy(sizeDp = savedSize) else it
                }
            ) else baseTheme
        )
    }
    var visibleFeatures by remember {
        mutableStateOf(
            OverlayFeature.entries.filter { it != OverlayFeature.CAMERA_GESTURE }.toSet()
        )
    }

    ControlPanel(
        theme = theme,
        visibleFeatures = visibleFeatures,
        onThemeChanged = { updated ->
            theme = updated
            themeId = updated.id
            prefs.edit()
                .putString("themeId", updated.id)
                .putFloat(
                    "jumpSize",
                    updated.layouts.firstOrNull { it.feature == OverlayFeature.JUMP }?.sizeDp ?: 76f,
                )
                .apply()
        },
        onFeaturesChanged = { feats ->
            visibleFeatures = feats
            prefs.edit().putStringSet("features", feats.map { it.name }.toSet()).apply()
        },
    )
}

@Composable
private fun MusicPanel() {
    val context = LocalContext.current
    val controller = remember {
        MusicPlayerController(context.applicationContext, StubMusicStreamResolver())
    }
    DisposableEffect(controller) { onDispose { controller.release() } }
    val musicState by controller.state.collectAsStateWithLifecycle()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("🎵 Music Player", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                musicState.title ?: "Belum ada lagu diputar. Audio-only, tanpa memuat video.",
                style = MaterialTheme.typography.bodyMedium,
            )
            musicState.error?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { controller.play("lagu contoh") }) { Text("▶ Putar") }
                OutlinedButton(onClick = { controller.toggle() }) { Text("⏯ Pause/Play") }
                OutlinedButton(onClick = { controller.pause() }) { Text("⏸ Pause") }
            }
        }
    }
}

@Composable
private fun SettingsPanel(
    playerName: String,
    hasBackground: Boolean,
    onPickBackground: () -> Unit,
    onClearBackground: () -> Unit,
    onLogin: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("⚙ Setting", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Text("Player: $playerName (offline)", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onLogin) { Text("👤 Login / Ganti Nama") }
                OutlinedButton(onClick = onPickBackground) { Text("🖼 Ganti Background") }
                if (hasBackground) {
                    OutlinedButton(onClick = onClearBackground) { Text("Hapus Background") }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Background gambar/video mengikuti warna tema UI. Posisi landscape dikunci untuk semua layar launcher.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}


