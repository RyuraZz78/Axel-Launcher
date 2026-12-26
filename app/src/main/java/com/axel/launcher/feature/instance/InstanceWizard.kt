package com.axel.launcher.feature.instance

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.axel.launcher.feature.launch.ModLoaderClient
import com.axel.launcher.feature.modrinth.ModSearchHit
import com.axel.launcher.feature.modrinth.ModrinthClient
import com.axel.launcher.feature.launch.ModLoaderException
import com.axel.launcher.feature.minecraft.MojangClient
import com.axel.launcher.feature.minecraft.MojangVersionEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateInstanceWizard(
    mojang: MojangClient,
    loaderClient: ModLoaderClient,
    modrinth: ModrinthClient,
    minecraftRoot: File,
    repo: InstanceRepository,
    onDone: (Instance) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) }
    var versions by remember { mutableStateOf<List<MojangVersionEntry>>(emptyList()) }
    var loadingVersions by remember { mutableStateOf(false) }
    var versionError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("release") }
    var selected by remember { mutableStateOf<MojangVersionEntry?>(null) }
    var loaderChoice by remember { mutableStateOf(LoaderType.VANILLA) }
    var loaderVersions by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingLoader by remember { mutableStateOf(false) }
    var loaderError by remember { mutableStateOf<String?>(null) }
    var loaderVersionSelected by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var ramMb by remember { mutableStateOf("1024") }
    var resW by remember { mutableStateOf("1280") }
    var resH by remember { mutableStateOf("720") }
    var phase by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(-1f) }
    var job by remember { mutableStateOf<Job?>(null) }
    var installError by remember { mutableStateOf<String?>(null) }
    var created by remember { mutableStateOf<Instance?>(null) }
    // Bagian Modpack (Modrinth) — pencarian + pilihan; opsional, kosong = tanpa modpack.
    var modpackQuery by remember { mutableStateOf("") }
    var modpackResults by remember { mutableStateOf<List<ModSearchHit>>(emptyList()) }
    var modpackSelected by remember { mutableStateOf<ModSearchHit?>(null) }
    var modpackLoading by remember { mutableStateOf(false) }
    var modpackError by remember { mutableStateOf<String?>(null) }
    fun searchModpacks() {
        modpackLoading = true; modpackError = null
        scope.launch {
            runCatching { modrinth.searchModpacks(modpackQuery, 10) }
                .onSuccess { r -> modpackResults = r.hits; modpackLoading = false }
                .onFailure { e -> modpackLoading = false; modpackError = "Gagal mencari modpack: " + e.message }
        }
    }

    fun loadVersions() {
        loadingVersions = true; versionError = null
        scope.launch {
            runCatching { mojang.fetchManifest() }
                .onSuccess { m -> versions = m.versions; loadingVersions = false }
                .onFailure { e -> loadingVersions = false; versionError = "Gagal memuat manifest Mojang: " + e.message }
        }
    }
    LaunchedEffect(Unit) { loadVersions() }

    fun loadLoaderVersions() {
        val mc = selected ?: return
        loadingLoader = true; loaderError = null; loaderVersions = emptyList(); loaderVersionSelected = null
        scope.launch {
            runCatching {
                when (loaderChoice) {
                    LoaderType.VANILLA -> emptyList()
                    LoaderType.FABRIC -> loaderClient.fabricLoaderVersions()
                    LoaderType.QUILT -> loaderClient.quiltLoaderVersions()
                    LoaderType.FORGE -> loaderClient.forgeVersionsFor(mc.id)
                    LoaderType.NEOFORGE -> loaderClient.neoForgeVersionsFor(mc.id)
                }
            }.onSuccess { list -> loaderVersions = list; loaderVersionSelected = list.firstOrNull(); loadingLoader = false }
            .onFailure { e ->
                loadingLoader = false
                loaderError = (e as? ModLoaderException)?.message ?: ("Gagal memuat versi " + loaderChoice.name + ": " + e.message)
            }
        }
    }

    fun startInstall() {
        val mc = selected ?: return
        val loaderVer = if (loaderChoice == LoaderType.VANILLA) null else loaderVersionSelected
        if (loaderChoice != LoaderType.VANILLA && loaderVer.isNullOrBlank()) { installError = "Pilih versi loader dulu."; return }
        step = 3; phase = "Menyiapkan instance…"; progress = -1f; installError = null
        job = scope.launch {
            var inst: Instance? = created
            try {
                if (inst == null) {
                    val ram = ramMb.toIntOrNull()?.coerceIn(256, 16384) ?: 1024
                    inst = repo.create(Instance(id = "", name = name.ifBlank { mc.id + " " + loaderChoice.name },
                        minecraftVersion = mc.id, loader = loaderChoice, loaderVersion = loaderVer,
                        allocatedRamMb = ram, status = InstanceStatus.MENGUNDUH,
                        resolutionWidth = resW.toIntOrNull() ?: 1280, resolutionHeight = resH.toIntOrNull() ?: 720))
                    withContext(Dispatchers.IO) { repo.ensureIsolationDirs(inst!!.id) }
                    created = inst
                }
                val id = inst!!.id
                phase = "Minecraft " + mc.id + " — client.jar…"
                mojang.downloadClient(mc, minecraftRoot) { p -> progress = p }
                val detail = mojang.fetchVersionDetail(mc)
                val assetsDir = File(minecraftRoot, "assets")
                val libsDir = File(minecraftRoot, "libraries")
                phase = "Mengunduh assets Mojang…"
                mojang.downloadAssets(detail, assetsDir) { d, t -> phase = "Assets " + d + "/" + t; progress = if (t > 0) d.toFloat() / t else -1f }
                phase = "Mengunduh libraries Mojang…"
                mojang.downloadLibraries(detail, libsDir) { d, t -> phase = "Libraries " + d + "/" + t; progress = if (t > 0) d.toFloat() / t else -1f }
                withContext(Dispatchers.IO) {
                    val nativesDir = File(File(minecraftRoot, mc.id), "natives-linux").apply { mkdirs() }
                    libsDir.walkTopDown().forEach { f -> if (f.isFile && f.name.contains("natives-linux")) f.copyTo(File(nativesDir, f.name), overwrite = true) }
                }
                if (loaderChoice != LoaderType.VANILLA) {
                    phase = "Memasang " + loaderChoice.name + " " + loaderVer + "…"
                    val instanceRoot = File(repo.instanceDir(id), "loaderlibs").apply { mkdirs() }
                    val profile = when (loaderChoice) {
                        LoaderType.FABRIC -> loaderClient.installFabric(mc.id, loaderVer!!, libsDir) { f, p -> phase = "Fabric: " + f; progress = p }
                        LoaderType.QUILT -> loaderClient.installQuilt(mc.id, loaderVer!!, libsDir) { f, p -> phase = "Quilt: " + f; progress = p }
                        LoaderType.FORGE -> loaderClient.installForge(mc.id, loaderVer!!, libsDir, instanceRoot) { f, p -> phase = "Forge: " + f; progress = p }
                        LoaderType.NEOFORGE -> loaderClient.installNeoForge(mc.id, loaderVer!!, libsDir, instanceRoot) { f, p -> phase = "NeoForge: " + f; progress = p }
                        LoaderType.VANILLA -> error("vanilla tidak masuk cabang loader")
                    }
                    loaderClient.saveProfile(repo.instanceDir(id), profile)
                }
                modpackSelected?.let { pack ->
                    phase = "Mengunduh modpack " + pack.title + " (.mrpack)…"
                    val packDir = File(repo.gameDir(id), "modpacks").apply { mkdirs() }
                   modrinth.downloadLatestModpackFile(pack.project_id, mc.id, loaderChoice.name.lowercase(), packDir) { p ->
                        progress = p; phase = "Modpack " + pack.title + ": " + if (p >= 0f) (p * 100).toInt().toString() + "%" else "…"
                    }
                }
                repo.setStatus(id, InstanceStatus.TERPASANG)
                repo.refreshModCount(id)
                val done = repo.get(id) ?: inst
                phase = "Selesai — instance terpasang."; progress = 1f
                withContext(Dispatchers.Main) { onDone(done) }
            } catch (ce: CancellationException) {
                val c = created
                if (c != null) runCatching { repo.setStatus(c.id, InstanceStatus.MENGUNDUH, "Unduhan dibatalkan — file .part disimpan untuk dilanjutkan.") }
                phase = "Dibatalkan. File sementara dipertahankan — tekan Mulai lagi untuk melanjutkan."
                progress = -1f
                throw ce
            } catch (e: Exception) {
                val c = created
                if (c != null) runCatching { repo.setStatus(c.id, InstanceStatus.RUSAK, e.message) }
                installError = "Gagal memasang: " + e.message
                phase = "Berhenti karena error."
            }
        }
    }

    // Popup tengah layar: form satu layar sesuai struktur menu:
    // tipe versi (release/beta/dll) -> versi -> loader -> modpack (Modrinth) -> CONFIRM.
    // Langkah unduh (step 3) tetap ditampilkan di layar yang sama setelah CONFIRM.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false),
    ) {
        Card(modifier = modifier.width(520.dp).fillMaxWidth(0.62f).fillMaxHeight(0.84f), shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)),
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)) {
            Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("+ Instance Baru", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Text("✕", fontWeight = FontWeight.Bold) }
            }
            if (step < 3) {
                // -- 1) TIPE VERSI: release / snapshot / old_beta / old_alpha / semua --
                Text("TIPE VERSI", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("release", "snapshot", "old_beta", "old_alpha", "all").forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f; selected = null },
                            label = { Text(when (f) { "all" -> "Semua"; "release" -> "Release"; "snapshot" -> "Snapshot"; "old_beta" -> "Old Beta"; else -> "Old Alpha" }) })
                    }
                }
                Spacer(Modifier.height(8.dp))

                // -- 2) VERSI MINECRAFT (pilihan) --
                Text("VERSION", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Cari versi (mis. 1.20.1)") }, singleLine = true)
                Spacer(Modifier.height(5.dp))
                versionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (loadingVersions && versions.isEmpty()) {
                    Row { CircularProgressIndicator(Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Mengambil manifest Mojang…") }
                } else if (versions.isEmpty()) {
                    Button(onClick = { loadVersions() }) { Text("Muat daftar versi Mojang") }
                } else {
                    val shown = remember(versions, query, filter) {
                        val base = if (filter == "all") versions else versions.filter { it.type == filter }
                        if (query.isBlank()) base else base.filter { it.id.contains(query.trim(), true) }
                    }
                    Text(shown.size.toString() + " versi · dipilih: " + (selected?.id ?: "-"),
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(4.dp))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 150.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(shown, key = { it.id }) { entry ->
                            val isSel = entry.id == selected?.id
                            val installed = mojang.installedClient(minecraftRoot, entry.id) != null
                            Card(onClick = { selected = entry; loaderVersionSelected = null; loadLoaderVersions() }, shape = RoundedCornerShape(10.dp),
                                border = if (isSel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                colors = CardDefaults.cardColors(containerColor = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.98f))) {
                                Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text((if (isSel) "✓ " else "") + entry.id, Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                                        color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                                    Text(entry.type + " · " + entry.releaseTime.take(10) + (if (installed) " · ✓ ada di cache" else ""),
                                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                                        color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                // -- 3) LOADER (pilihan) --
                Text("LOADER", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                    LoaderType.entries.forEach { lt ->
                        FilterChip(selected = loaderChoice == lt, onClick = { loaderChoice = lt; loaderVersionSelected = null; loadLoaderVersions() }, label = { Text(lt.name) })
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (loaderChoice != LoaderType.VANILLA && selected != null) {
                    loaderError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (loadingLoader) {
                        Row { CircularProgressIndicator(Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Mengambil versi " + loaderChoice.name + " yang kompatibel…") }
                    } else if (loaderVersions.isEmpty()) {
                        Text("Tidak ada versi " + loaderChoice.name + " untuk Minecraft " + (selected?.id ?: "-") + " dari metadata resmi.")
                    } else {
                        Text("Versi " + loaderChoice.name + " kompatibel (" + loaderVersions.size + "):",
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(4.dp))
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 120.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(loaderVersions, key = { it }) { v ->
                                val isSel = v == loaderVersionSelected
                                Card(onClick = { loaderVersionSelected = v }, shape = RoundedCornerShape(10.dp),
                                    border = if (isSel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                    colors = CardDefaults.cardColors(containerColor = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.98f))) {
                                    Text((if (isSel) "✓ " else "") + v, Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                                        color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                // -- 4) MODPACK (Modrinth, opsional) --
                Text("MODPACK", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Source: Modrinth", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                    Text("· game/mods instance", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(modpackQuery, { modpackQuery = it }, Modifier.fillMaxWidth(),
                    label = { Text("Cari modpack (mis. RLCraft, Better MC)") }, singleLine = true)
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { searchModpacks() }, enabled = !modpackLoading) { Text(if (modpackLoading) "Mencari…" else "Cari Modpack") }
                    if (modpackSelected != null) {
                        OutlinedButton(onClick = { modpackSelected = null }) { Text("Hapus pilihan") }
                    }
                }
                modpackError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.height(4.dp))
                if (modpackResults.isNotEmpty()) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 120.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(modpackResults, key = { it.project_id }) { hit ->
                            val isSel = modpackSelected?.project_id == hit.project_id
                            Card(onClick = { modpackSelected = hit }, shape = RoundedCornerShape(10.dp),
                                border = if (isSel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                colors = CardDefaults.cardColors(containerColor = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.98f))) {
                                Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                                    Text((if (isSel) "✓ " else "") + hit.title,
                                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                                        color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                                    Text(hit.description.replace("\n", " ").take(160),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                // -- Nama & konfigurasi (ringkas, sebelum CONFIRM) --
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nama instance") },
                    placeholder = { Text("mis. Fabric 1.21.4") }, singleLine = true)
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(ramMb, { ramMb = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), label = { Text("RAM (MB)") }, singleLine = true)
                    OutlinedTextField(resW, { resW = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f), label = { Text("Lebar") }, singleLine = true)
                    OutlinedTextField(resH, { resH = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f), label = { Text("Tinggi") }, singleLine = true)
                }
                Text("RAM divalidasi terhadap perangkat. MC ≥ 1.20.5 butuh Java 21 — JRE terpasang adalah JRE17.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))

                // -- RINGKASAN + CONFIRM --
                Text("Ringkasan: " + (selected?.id ?: "belum pilih versi") + " · " + loaderChoice.name +
                    (loaderVersionSelected?.let { " " + it } ?: "") +
                    (modpackSelected?.let { " · 📦 " + it.title } ?: " · tanpa modpack"),
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(5.dp))
                Button(onClick = { startInstall() },
                    enabled = selected != null && (loaderChoice == LoaderType.VANILLA || loaderVersionSelected != null),
                    modifier = Modifier.fillMaxWidth()) {
                    Text("CONFIRM", fontWeight = FontWeight.Bold)
                }
            } else {
                // Langkah unduh setelah CONFIRM (tetap di popup yang sama)
                Text(phase, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                if (progress >= 0f) LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                if (progress >= 0f) Text((progress * 100).toInt().toString() + "%", style = MaterialTheme.typography.labelSmall)
                installError?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        job?.isActive == true -> OutlinedButton(onClick = { job?.cancel() }) { Text("Batalkan unduhan") }
                        created != null && progress < 1f -> Button(onClick = { startInstall() }) { Text("Lanjutkan / Coba Lagi") }
                        else -> {}
                    }
                    OutlinedButton(onClick = onDismiss) { Text("Tutup") }
                }
                Text("Membatalkan tidak menghapus file .part — unduhan bisa dilanjutkan (HTTP Range). Modpack .mrpack disimpan di game/modpacks/ untuk diekstrak manual.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            }
        }
    }
}

