package com.axel.launcher.feature.instance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun ManageInstanceCard(
    instance: Instance,
    repo: InstanceRepository,
    onPlay: () -> Unit,
    onChanged: () -> Unit,
    onDeleted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var showManage by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var ramDraft by remember(instance.id) { mutableStateOf(instance.allocatedRamMb.toString()) }
    var javaDraft by remember(instance.id) { mutableStateOf(instance.javaRuntime) }
    var wDraft by remember(instance.id) { mutableStateOf(instance.resolutionWidth.toString()) }
    var hDraft by remember(instance.id) { mutableStateOf(instance.resolutionHeight.toString()) }
    var extraArgs by remember(instance.id) { mutableStateOf(instance.extraJvmArgs) }

    fun run(block: suspend () -> String) {
        busy = true
        scope.launch {
            runCatching { block() }
                .onSuccess { message = it; onChanged() }
                .onFailure { message = "Gagal: " + it.message }
            busy = false
        }
    }

    Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))) {
        Column(Modifier.padding(12.dp)) {
            Column(Modifier.fillMaxWidth()) {
                Text(instance.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("Minecraft " + instance.minecraftVersion + " · " + instance.loaderLabel() + " · " + instance.allocatedRamMb + " MB",
                    style = MaterialTheme.typography.bodySmall)
                Text("Status: " + when (instance.status) {
                    InstanceStatus.BELUM_DIUNDUH -> "Belum diunduh"
                    InstanceStatus.MENGUNDUH -> "Mengunduh (bisa dilanjutkan)"
                    InstanceStatus.TERPASANG -> "Installed"
                    InstanceStatus.RUSAK -> "Rusak — " + (instance.lastError ?: "")
                    InstanceStatus.PERLU_PERBAIKAN -> "Perlu perbaikan" + (instance.lastError?.let { " — " + it } ?: "")
                } + " · Mod aktif: " + instance.modCount,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPlay) { Text("PLAY") }
                OutlinedButton(onClick = { showManage = !showManage }) { Text("MANAGE") }
            }
            message?.let { Spacer(Modifier.height(4.dp)); Text(it, style = MaterialTheme.typography.bodySmall) }

            if (showManage) {
                Spacer(Modifier.height(10.dp))

                Text("Konfigurasi peluncuran", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(ramDraft, { ramDraft = it.filter(Char::isDigit).take(5) },
                    Modifier.fillMaxWidth(), label = { Text("RAM (MB)") }, singleLine = true)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(javaDraft, { javaDraft = it },
                    Modifier.fillMaxWidth(), label = { Text("Java Runtime") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(wDraft, { wDraft = it.filter(Char::isDigit).take(4) },
                        Modifier.weight(1f), label = { Text("Lebar") }, singleLine = true)
                    OutlinedTextField(hDraft, { hDraft = it.filter(Char::isDigit).take(4) },
                        Modifier.weight(1f), label = { Text("Tinggi") }, singleLine = true)
                }
                OutlinedTextField(extraArgs, { extraArgs = it }, Modifier.fillMaxWidth(),
                    label = { Text("Argumen JVM tambahan (pisah spasi)") }, singleLine = true)
                Spacer(Modifier.height(6.dp))
                Button(onClick = {
                    run {
                        val mb = ramDraft.toIntOrNull() ?: instance.allocatedRamMb
                        repo.updateInstance(instance.id) {
                            it.copy(allocatedRamMb = mb, javaRuntime = javaDraft,
                                resolutionWidth = wDraft.toIntOrNull() ?: 1280,
                                resolutionHeight = hDraft.toIntOrNull() ?: 720, extraJvmArgs = extraArgs)
                        }
                        "Konfigurasi tersimpan."
                    }
                }, enabled = !busy) { Text("Simpan Konfigurasi") }
                Spacer(Modifier.height(10.dp))

                Text("Salin & arsip", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { run { val c = repo.duplicate(instance.id); "Diduplikasi: " + (c?.name ?: "-") } }, enabled = !busy) { Text("Duplicate") }
                    OutlinedButton(onClick = {
                        run {
                            val destDir = File(repo.instanceDir(instance.id), "exports").apply { mkdirs() }
                            val f = File(destDir, instance.name.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".zip")
                            repo.exportInstance(instance.id, f)
                            "Export: " + f.absolutePath
                        }
                    }, enabled = !busy) { Text("Export .zip") }
                    OutlinedButton(onClick = { run { val b = repo.backupInstance(instance.id); "Backup dibuat: " + (b?.name ?: "(gagal)") } }, enabled = !busy) { Text("Backup") }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = {
                    run {
                        val report = repo.inspect(instance.id)
                        if (report.problems.isEmpty()) "Sehat. " + report.fixed.joinToString("; ")
                        else "Masalah: " + report.problems.joinToString("; ") +
                            (if (report.fixed.isNotEmpty()) " | Diperbaiki: " + report.fixed.joinToString("; ") else "")
                    }
                }, enabled = !busy) { Text("Repair (periksa & buat folder hilang)") }
                Spacer(Modifier.height(10.dp))

                Text("Folder game (terisolasi)", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                val folders = listOf("game", "game/mods", "game/config", "game/resourcepacks",
                    "game/shaderpacks", "game/saves", "game/screenshots")
                folders.forEach { rel ->
                    val count = remember(instance.id, rel) {
                        runCatching { File(repo.instanceDir(instance.id), rel).listFiles()?.size ?: 0 }.getOrDefault(0)
                    }
                    Text(rel + ": " + count + " item", style = MaterialTheme.typography.bodySmall)
                }
                Text("Mod/resourcepack ditempatkan ke folder di atas per instance (tidak tercampur).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { showDeleteConfirm = true }, enabled = !busy) {
                    Text("Hapus Instance", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Hapus instance?") },
            text = { Text("Instance ini akan dibackup dulu (backups/backup-*.zip), lalu folder instance terhapus. Instance lain tidak disentuh. Lanjutkan?") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false; busy = true
                    scope.launch {
                        runCatching { repo.backupInstance(instance.id); repo.delete(instance.id) }
                            .onFailure { e -> message = "Gagal menghapus: " + e.message }
                        busy = false
                        onDeleted()
                    }
                }) { Text("Backup lalu Hapus") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Batal") } },
        )
    }
}