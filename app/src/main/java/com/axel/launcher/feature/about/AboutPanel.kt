package com.axel.launcher.feature.about

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Tab About (menggantikan Dashboard): informasi aplikasi, versi, kredit
 * artefak resmi yang dipakai, dan statistik ringan perangkat/instance.
 */
@Composable
fun AboutPanel(
    versionName: String,
    instanceCount: Int,
    totalPlaytimeSeconds: Long,
    deviceMemoryTotalMb: Long,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
            ),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Axel Launcher", style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface)
                Text("Versi " + versionName, style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Launcher Minecraft Java Edition untuk Android (landscape, tanpa root). " +
                        "Membuat instance terisolasi, mengunduh Minecraft resmi dari Mojang, " +
                        "memasang loader Fabric/Quilt/Forge/NeoForge, dan menjalankan game " +
                        "dengan mesin peluncur Axel + bridge grafis Pojav.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(10.dp))
                AboutLine("Instance", instanceCount.toString() + " terpasang")
                AboutLine("Total main", (totalPlaytimeSeconds / 3600).toString() + " jam")
                AboutLine("RAM perangkat", deviceMemoryTotalMb.toString() + " MB")
                Spacer(Modifier.height(10.dp))
                Text("Kredit & sumber resmi", style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                val credits = listOf(
                    "Mojang piston-meta (client, assets, libraries resmi)",
                    "Fabric / Quilt / Forge / NeoForge (metadata resmi)",
                    "Modrinth API v2 (mod & modpack)",
                    "PojavLauncherTeam: bridge native (libpojavexec, GL4ES, LWJGL) dan OpenJDK-Android JRE17/JRE21",
                    "Media3 ExoPlayer untuk pemutar musik lokal",
                    "github.com/RyuraZz78/axel-launcher",
                )
                Text(
                    credits.joinToString("\n") { "• " + it },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Catatan jujur: akun masih offline, runtime bawaan hanya arm64-v8a, " +
                        "dan belum semua perangkat/versi Minecraft dijamin berjalan. " +
                        "Log teknis peluncuran ada di logcat tag AxelBridge / AxelJvm.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AboutLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(120.dp))
        Text(value, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    }
}
