package com.axel.launcher

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import com.axel.launcher.feature.minecraft.MinecraftDownloadPanel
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

private enum class MainTab(val label: String, val icon: String) {
    INSTANCE("Instance", "🎮"),
    MINECRAFT("Minecraft", "⛏"),
    DASHBOARD("Dashboard", "📊"),
    MUSIC("Music Player", "🎵"),
    CONTROLS("Kontrol", "🎮"),
    PLAY("Mainkan", "▶"),
    SETTINGS("Setting", "⚙"),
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
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                    .border(2.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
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
                    RailButton("←", "Back", selected = false) {
                        tab = MainTab.INSTANCE
                    }
                }
                Spacer(Modifier.height(10.dp))
                MainTab.entries.filter { it != MainTab.SETTINGS }.forEach { t ->
                    RailButton(t.icon, t.label, selected = tab == t) { tab = t }
                    Spacer(Modifier.height(6.dp))
                }
                Spacer(Modifier.weight(1f))
                RailButton(MainTab.SETTINGS.icon, MainTab.SETTINGS.label, selected = tab == MainTab.SETTINGS) {
                    tab = MainTab.SETTINGS
                }
            }

            // ── KOLOM 2: login / avatar player / kata-kata ──
            Column(
                Modifier.width(196.dp).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f))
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
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f)
                    ),
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            Modifier.size(92.dp).clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.secondary,
                                        )
                                    )
                                )
                                .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                playerName.trim().firstOrNull()?.uppercase() ?: "S",
                                style = MaterialTheme.typography.displayMedium,
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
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
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.70f)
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
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.35f))
                    .border(5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(28.dp))
                    .border(2.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), RoundedCornerShape(28.dp)),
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
                                Color.Black.copy(alpha = 0.55f),
                                Color.Black.copy(alpha = 0.18f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.22f),
                                Color.Black.copy(alpha = 0.55f),
                            )
                        )
                    )
                )

                Column(Modifier.fillMaxSize().padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when (tab) {
                                MainTab.INSTANCE -> "Instance Minecraft Java"
                                MainTab.MINECRAFT -> "Unduh Minecraft Java (Mojang)"
                                MainTab.PLAY -> "Mainkan — Status Runtime"
                                MainTab.DASHBOARD -> "Dashboard AOE"
                                MainTab.MUSIC -> "Music Player"
                                MainTab.CONTROLS -> "Kontrol Sentuh"
                                MainTab.SETTINGS -> "Setting"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.weight(1f))
                        AssistChip(
                            onClick = { pickBackground.launch(arrayOf("image/*", "video/*")) },
                            label = { Text("🖼 Background") },
                        )
                        Spacer(Modifier.width(6.dp))
                        if (bgSource != null) {
                            AssistChip(
                                onClick = { app.backgroundSettings.updateSource(null) },
                                label = { Text("Hapus BG") },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    Box(Modifier.fillMaxSize()) {
                        when (tab) {
                            MainTab.INSTANCE -> AxelHome(
                                vm = vm,
                                state = state,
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
                            MainTab.MINECRAFT -> MinecraftDownloadPanel(
                                client = app.mojangClient,
                                destDir = app.minecraftRoot,
                                onInstalled = { file ->
                                    // Tandai instance yang versinya sama bila ada; tetap aman bila belum ada instance.
                                    val match = state.instances.firstOrNull { it.minecraftVersion == file.versionId }
                                    if (match != null) {
                                        scope.launch {
                                            runCatching {
                                                app.instanceRepository.setModCount(match.id, match.modCount)
                                            }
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
                                onGoDownload = { tab = MainTab.MINECRAFT },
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

@Composable
private fun RailButton(icon: String, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(56.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(icon, style = MaterialTheme.typography.titleMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AxelHome(
    vm: InstanceViewModel,
    state: com.axel.launcher.feature.instance.InstanceUiState,
    onOptimizeSelected: () -> Unit = {},
) {
    var showCreateDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Color.Transparent,
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }) { Text("+") }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Instance (${state.instances.size})", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Spacer(Modifier.weight(1f))
                Button(onClick = onOptimizeSelected) { Text("⚙ Optimalkan (AOE)") }
            }
            Spacer(Modifier.height(8.dp))
            state.ramWarning?.let {
                Text(it, color = MaterialTheme.colorScheme.errorContainer, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
            }
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.errorContainer, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
            }
            if (state.instances.isEmpty() && !state.loading) {
                Text(
                    "Belum ada instance. Ketuk + untuk membuat instance pertama Anda.",
                    style = MaterialTheme.typography.bodyMedium, color = Color.White,
                )
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 170.dp),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.instances, key = { it.id }) { inst ->
                    val selected = inst.id == state.selectedId
                    Card(
                        onClick = { vm.select(inst.id) },
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f)
                        ),
                        border = if (selected) {
                            androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                        } else null,
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(inst.name, style = MaterialTheme.typography.titleSmall)
                            Text("${inst.minecraftVersion} · ${inst.loader} · ${inst.allocatedRamMb}MB")
                            Text("Mod: ${inst.modCount} · Terakhir: ${inst.lastPlayedAtEpochMs ?: "-"}")
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateInstanceDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, mcVersion, loader, ramMb ->
                vm.create(name = name, mcVersion = mcVersion, loader = loader, ramMb = ramMb)
                showCreateDialog = false
            },
        )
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)),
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)),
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

/** Dialog tambah instance — semua aman: error tampil sebagai pesan, tidak crash. */
@Composable
private fun CreateInstanceDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, mcVersion: String, loader: LoaderType, ramMb: Int) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var mcVersion by remember { mutableStateOf("1.21.1") }
    var loader by remember { mutableStateOf(LoaderType.FABRIC) }
    var ramMb by remember { mutableStateOf("1024") }
    var loaderExpanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Instance Baru") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Nama instance") },
                    placeholder = { Text("Instance Baru") }, singleLine = true,
                )
                OutlinedTextField(
                    value = mcVersion, onValueChange = { mcVersion = it },
                    label = { Text("Versi Minecraft") }, singleLine = true,
                )
                Box {
                    OutlinedButton(onClick = { loaderExpanded = true }) { Text("Loader: ${loader.name}") }
                    DropdownMenu(expanded = loaderExpanded, onDismissRequest = { loaderExpanded = false }) {
                        LoaderType.entries.forEach { lt ->
                            DropdownMenuItem(text = { Text(lt.name) }, onClick = { loader = lt; loaderExpanded = false })
                        }
                    }
                }
                OutlinedTextField(
                    value = ramMb,
                    onValueChange = { v -> ramMb = v.filter { it.isDigit() }.take(5) },
                    label = { Text("RAM (MB)") }, singleLine = true,
                )
                Text(
                    "RAM divalidasi terhadap perangkat Anda — nilai aman selalu diterima.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                onCreate(name.ifBlank { "Instance Baru" }, mcVersion.ifBlank { "1.21.1" }, loader, ramMb.toIntOrNull() ?: 1024)
            }) { Text("Buat Instance") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}
