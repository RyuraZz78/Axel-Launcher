package com.axel.launcher.feature.minecraft

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * Panel unduh Minecraft Java RESMI dari Mojang.
 * - Daftar versi diambil dari version_manifest_v2.json resmi Mojang.
 * - Unduhan streaming + verifikasi SHA-1 (lihat MojangClient).
 * - Progres per item, bisa dibatalkan (Job di-cancel -> .part dibersihkan).
 * - Versi yang sudah terunduh ditandai "Terpasang" dan tidak diunduh ulang.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MinecraftDownloadPanel(
    client: MojangClient,
    destDir: File,
    onInstalled: (MinecraftClientFile) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var versions by remember { mutableStateOf<List<MojangVersionEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var onlyReleases by remember { mutableStateOf(true) }

    // Progres aktif: versionId -> 0..1 (-1 tak diketahui) untuk client.jar
    val active = remember { mutableStateMapOf<String, Float>() }
    // Tahap lanjutan per versi: "Assets 123/2000" / "Libraries 45/80" / "Selesai"
    val phaseText = remember { mutableStateMapOf<String, String>() }
    val jobs = remember { mutableStateMapOf<String, Job>() }
    var installedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun refreshInstalled() {
        installedIds = versions.mapNotNull { e ->
            client.installedClient(destDir, e.id)?.let { e.id }
        }.toSet()
    }

    fun load() {
        loading = true; error = null
        scope.launch {
            runCatching { client.fetchManifest() }
                .onSuccess { manifest ->
                    versions = manifest.versions
                    loading = false
                    refreshInstalled()
                }
                .onFailure { e -> loading = false; error = "Gagal memuat daftar versi Mojang: ${e.message}" }
        }
    }

    LaunchedEffect(Unit) { load() }

    val shown = remember(versions, onlyReleases) {
        versions.filter { !onlyReleases || it.type == "release" }.take(80)
    }
    val downloadingNow = active.keys.firstOrNull()

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
        ),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("⬇ Minecraft Java (Resmi Mojang)", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                FilterChip(
                    selected = onlyReleases,
                    onClick = { onlyReleases = !onlyReleases },
                    label = { Text(if (onlyReleases) "Release saja" else "Release + Snapshot") },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Diunduh langsung dari server resmi Mojang (manifest_v2 → piston-data) " +
                    "dan diverifikasi SHA-1. Tanpa akun berbayar di panel ini.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            error?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(10.dp))

            if (loading && versions.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Mengambil daftar versi resmi dari Mojang…")
                }
            } else if (versions.isEmpty() && !loading) {
                Button(onClick = { load() }) { Text("Muat daftar versi Mojang") }
            } else {
                // Baris unduhan yang sedang berjalan (1 sekaligus — hemat jaringan & RAM)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Versi tersedia (${shown.size})", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.weight(1f))
                    if (downloadingNow != null) {
                        Text("Mengunduh $downloadingNow …", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    } else {
                        TextButton(onClick = { load() }) { Text("↻ Segarkan") }
                    }
                }
                Spacer(Modifier.height(6.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(shown, key = { it.id }) { entry ->
                        val progress = active[entry.id]
                        val installed = entry.id in installedIds
                        val busy = progress != null
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                            ),
                        ) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.id, style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "${entry.type} · ${entry.releaseTime.take(10)}" +
                                                if (installed) " · ✓ Terpasang" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    when {
                                        busy -> OutlinedButton(
                                            onClick = {
                                                jobs.remove(entry.id)?.cancel()
                                                active.remove(entry.id); phaseText.remove(entry.id)
                                            }
                                        ) { Text("Batal") }
                                        installed -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            AssistChip(
                                                onClick = { }, enabled = false,
                                                label = { Text("✓ Terpasang") },
                                            )
                                            // Lengkapi assets/libraries bila tombol ditekan lagi
                                            OutlinedButton(onClick = {
                                                val job = scope.launch {
                                                    active[entry.id] = 0f
                                                    phaseText[entry.id] = "Melengkapi assets/libraries…"
                                                    runCatching {
                                                        val detail = client.fetchVersionDetail(entry)
                                                        val assetsDir = java.io.File(destDir, "assets")
                                                        val libsDir = java.io.File(destDir, "libraries")
                                                        client.downloadAssets(detail, assetsDir) { d, t ->
                                                            phaseText[entry.id] = "Assets $d/$t"
                                                        }
                                                        client.downloadLibraries(detail, libsDir) { d, t ->
                                                            phaseText[entry.id] = "Libraries $d/$t"
                                                        }
                                                        // salin natives-linux ke folder versi (untuk status runtime)
                                                        val nativesDir = java.io.File(destDir, "${entry.id}/natives-linux").apply { mkdirs() }
                                                        var copied = 0
                                                        libsDir.walkTopDown().forEach { f ->
                                                            if (f.isFile && f.name.contains("natives-linux")) {
                                                                f.copyTo(java.io.File(nativesDir, f.name), overwrite = true); copied++
                                                            }
                                                        }
                                                        phaseText[entry.id] = if (copied > 0) "Selesai (natives $copied file)" else "Selesai"
                                                    }.onSuccess {
                                                        active.remove(entry.id); jobs.remove(entry.id)
                                                    }.onFailure { e ->
                                                        active.remove(entry.id); jobs.remove(entry.id)
                                                        phaseText.remove(entry.id)
                                                        error = "Gagal melengkapi ${entry.id}: ${e.message}"
                                                    }
                                                }
                                                jobs[entry.id] = job
                                            }) { Text("Lengkapi") }
                                        }
                                        else -> Button(onClick = {
                                            val job = scope.launch {
                                                active[entry.id] = 0f
                                                phaseText[entry.id] = "client.jar…"
                                                runCatching {
                                                    val file = client.downloadClient(entry, destDir) { p -> active[entry.id] = p }
                                                    // Lanjut: assets + libraries resmi (pipeline lengkap)
                                                    val detail = client.fetchVersionDetail(entry)
                                                    val assetsDir = java.io.File(destDir, "assets")
                                                    val libsDir = java.io.File(destDir, "libraries")
                                                    client.downloadAssets(detail, assetsDir) { d, t ->
                                                        phaseText[entry.id] = "Assets $d/$t"
                                                    }
                                                    client.downloadLibraries(detail, libsDir) { d, t ->
                                                        phaseText[entry.id] = "Libraries $d/$t"
                                                    }
                                                    // Salin natives-linux ke folder versi
                                                    val nativesDir = java.io.File(destDir, "${entry.id}/natives-linux").apply { mkdirs() }
                                                    var copied = 0
                                                    libsDir.walkTopDown().forEach { f ->
                                                        if (f.isFile && f.name.contains("natives-linux")) {
                                                            f.copyTo(java.io.File(nativesDir, f.name), overwrite = true); copied++
                                                        }
                                                    }
                                                    phaseText[entry.id] = if (copied > 0) "Selesai (natives $copied file)" else "Selesai"
                                                    file
                                                }.onSuccess { file ->
                                                    active.remove(entry.id); jobs.remove(entry.id)
                                                    installedIds = installedIds + entry.id
                                                    onInstalled(file)
                                                }.onFailure { e ->
                                                    active.remove(entry.id); jobs.remove(entry.id)
                                                    phaseText.remove(entry.id)
                                                    error = "Gagal mengunduh ${entry.id}: ${e.message}"
                                                }
                                            }
                                            jobs[entry.id] = job
                                        }) { Text("Unduh") }
                                    }
                                }
                                phaseText[entry.id]?.let { ph ->
                                    Spacer(Modifier.height(4.dp))
                                    Text(ph, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary)
                                }
                                if (busy) {
                                    Spacer(Modifier.height(6.dp))
                                    if (progress != null && progress >= 0f) {
                                        LinearProgressIndicator(
                                            progress = { progress },
                                            modifier = Modifier.fillMaxWidth()
                                                .background(Color.Transparent),
                                        )
                                        Text(
                                            "${(progress * 100).toInt()}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    } else {
                                        LinearProgressIndicator(Modifier.fillMaxWidth())
                                        Text("Ukuran tak diketahui…", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
