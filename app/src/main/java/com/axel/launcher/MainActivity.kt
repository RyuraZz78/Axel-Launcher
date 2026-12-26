package com.axel.launcher

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
    val faceFront: Color, val faceSide: Color, val faceTop: Color,
)

private fun mcShade(c: Color, f: Float): Color = Color(
    red = (c.red * f).coerceIn(0f, 1f),
    green = (c.green * f).coerceIn(0f, 1f),
    blue = (c.blue * f).coerceIn(0f, 1f),
    alpha = 1f,
)

/**
 * Model pemain Minecraft asli 3D, 1:1 dalam satuan piksel model.
 * Ukuran kotak (lebar x tinggi x dalam, piksel):
 * kepala 8x8x8, badan 8x12x4, lengan 4x12x4, kaki 4x12x4.
 * Tinggi total 32 piksel; rentang x model mulai dari x=0 (lengan kiri)
 * sampai x=16 (ujung lengan kanan); z=0 adalah bidang depan.
 *
 * Proyeksi ortografik miring yang sama untuk semua sisi:
 * layarX = x + 0.38*z, layarY = y - 0.22*z. Jadi wajah depan, sisi kanan,
 * dan atas terlihat seperti render model 3D asli, dengan ukuran piksel
 * model yang tidak pernah diubah.
 *
 * Shader mengikuti tekstur Steve klasik: wajah depan, rambut dua baris di
 * atas wajah, lengan memakai baju di 5 piksel atas lalu kulit, kaki
 * memakai celana lalu sepatu pada 2 piksel terbawah. Warna tiap sisi
 * memakai shading sisi/atas tetap agar kubus terbaca sebagai 3D.
 */
@Composable
private fun PlayerSkin(playerName: String) {
    val skin = Color(0xFFB47A4F)
    val hair = Color(0xFF3B2214)
    val shirt = Color(0xFF00AAAA)
    val pants = Color(0xFF4040C8)
    val shoes = Color(0xFF686868)

    val boxes = listOf(
        // Kepala: x 4..12, y 0..8, z 0..8 (8x8x8)
        McBox(4f, 0f, 0f, 12f, 8f, 8f, skin, mcShade(skin, 0.72f), mcShade(skin, 1.16f)),
        // Badan: x 4..12, y 8..20, z 0..4 (8x12x4)
        McBox(4f, 8f, 0f, 12f, 20f, 4f, shirt, mcShade(shirt, 0.72f), mcShade(shirt, 1.16f)),
        // Lengan kiri: x 0..4, y 8..20, z 0..4 (4x12x4)
        McBox(0f, 8f, 0f, 4f, 20f, 4f, shirt, mcShade(shirt, 0.72f), mcShade(shirt, 1.16f)),
        // Lengan kanan: x 12..16, y 8..20, z 0..4 (4x12x4)
        McBox(12f, 8f, 0f, 16f, 20f, 4f, shirt, mcShade(shirt, 0.72f), mcShade(shirt, 1.16f)),
        // Kaki kiri: x 4..8, y 20..32, z 0..4 (4x12x4)
        McBox(4f, 20f, 0f, 8f, 32f, 4f, pants, mcShade(pants, 0.72f), mcShade(pants, 1.16f)),
        // Kaki kanan: x 8..12, y 20..32, z 0..4 (4x12x4)
        McBox(8f, 20f, 0f, 12f, 32f, 4f, pants, mcShade(pants, 0.72f), mcShade(pants, 1.16f)),
    )

    Canvas(Modifier.size(width = 74.dp, height = 136.dp)) {
        // Proyeksi: x layar = x + 0.38*z ; y layar = y - 0.22*z.
        // Rentang layar: x 0..19.04 ; y -1.98..32 (dari z maks 9 dan y 32).
        val totalW = 19.04f
        val totalH = 33.98f
        val u = minOf(size.width / totalW, size.height / totalH)
        val ox = (size.width - totalW * u) / 2f
        val oy = (size.height - totalH * u) / 2f + 1.98f * u
        fun p(x: Float, y: Float, z: Float): androidx.compose.ui.geometry.Offset =
            androidx.compose.ui.geometry.Offset(ox + (x + 0.38f * z) * u, oy + (y - 0.22f * z) * u)
        fun quad(a: androidx.compose.ui.geometry.Offset, b: androidx.compose.ui.geometry.Offset, c: androidx.compose.ui.geometry.Offset, d: androidx.compose.ui.geometry.Offset, col: Color) {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close()
            }
            drawPath(path, col)
        }
        fun rectFront(x: Float, y: Float, w: Float, h: Float, col: Color) {
            drawRect(col, topLeft = p(x, y, 0f), size = androidx.compose.ui.geometry.Size(w * u, h * u))
        }

        // 1) Semua sisi kanan (tergelap) — digambar lebih dulu.
        for (b in boxes) {
            quad(p(b.maxX, b.minY, b.minZ), p(b.maxX, b.minY, b.maxZ), p(b.maxX, b.maxY, b.maxZ), p(b.maxX, b.maxY, b.minZ), b.faceSide)
        }
        // Sisi detail yang terlihat oleh proyeksi ini:
        // lengan kanan bawah kulit (y 13..20), sepatu kaki kanan (y 30..32),
        // telinga pada sisi kepala (y 4..6, z 3..5).
        quad(p(16f, 13f, 0f), p(16f, 13f, 4f), p(16f, 20f, 4f), p(16f, 20f, 0f), mcShade(skin, 0.72f))
        quad(p(12f, 30f, 0f), p(12f, 30f, 4f), p(12f, 32f, 4f), p(12f, 32f, 0f), mcShade(shoes, 0.72f))
        quad(p(12f, 4f, 3f), p(12f, 4f, 5f), p(12f, 6f, 5f), p(12f, 6f, 3f), mcShade(skin, 0.88f))

        // 2) Semua sisi atas (paling terang).
        for (b in boxes) {
            quad(p(b.minX, b.minY, b.minZ), p(b.maxX, b.minY, b.minZ), p(b.maxX, b.minY, b.maxZ), p(b.minX, b.minY, b.maxZ), b.faceTop)
        }
        // Lapisan rambut model asli (overlay diperbesar 0.5 piksel):
        // kepala overlay x 3.5..12.5, y -0.5..8.5, z -0.5..8.5.
        quad(p(3.5f, -0.5f, -0.5f), p(12.5f, -0.5f, -0.5f), p(12.5f, -0.5f, 8.5f), p(3.5f, -0.5f, 8.5f), mcShade(hair, 1.16f))
        quad(p(12.5f, -0.5f, -0.5f), p(12.5f, -0.5f, 8.5f), p(12.5f, 1.5f, 8.5f), p(12.5f, 1.5f, -0.5f), mcShade(hair, 0.72f))
        quad(p(12.5f, -0.5f, 7.5f), p(12.5f, -0.5f, 8.5f), p(12.5f, 8.5f, 8.5f), p(12.5f, 8.5f, 7.5f), mcShade(hair, 0.72f))

        // 3) Semua wajah depan (paling terang kedua).
        for (b in boxes) {
            rectFront(b.minX, b.minY, b.maxX - b.minX, b.maxY - b.minY, b.faceFront)
        }

        // Wajah depan Steve standar, grid kepala x=4..12, y=0..8:
        // rambut 2 baris atas penuh + 1 piksel sisi pada baris 3-4,
        // mata (putih + iris ungu), hidung, mulut.
        val eyeWhite = Color.White
        val iris = Color(0xFF3A2F7A)
        val mouthCol = Color(0xFF7A4A21)
        fun px(x: Int, y: Int, col: Color) = rectFront(x.toFloat(), y.toFloat(), 1f, 1f, col)
        for (x in 4..11) { px(x, 0, hair); px(x, 1, hair) }
        px(4, 2, hair); px(11, 2, hair); px(4, 3, hair); px(11, 3, hair)
        px(5, 4, eyeWhite); px(6, 4, iris); px(9, 4, eyeWhite); px(10, 4, iris)
        px(7, 5, mcShade(skin, 0.88f)); px(8, 5, mcShade(skin, 0.88f))
        px(7, 6, mouthCol); px(8, 6, mouthCol)

        // Lengan: 5 piksel atas baju (y 8..13), bawahnya kulit (y 13..20).
        for (x in 0..3) for (y in 13..19) px(x, y, skin)
        for (x in 12..15) for (y in 13..19) px(x, y, skin)
        // Kaki: celana y 20..30, sepatu abu-abu y 30..32 (2 piksel terbawah).
        for (x in 4..7) for (y in 30..31) px(x, y, shoes)
        for (x in 8..11) for (y in 30..31) px(x, y, shoes)
    }
}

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
                    onDone = { inst -> vm.select(inst.id); vm.refresh(); showCreate = false },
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


