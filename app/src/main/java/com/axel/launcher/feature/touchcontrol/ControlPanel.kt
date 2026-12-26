package com.axel.launcher.feature.touchcontrol

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Panel kontrol sentuh: pilih tema (Nebula/Kosmik/Minimal), atur ukuran &
 * transparansi tombol overlay, nyalakan/matikan fitur. Perubahan langsung
 * diteruskan lewat [onThemeChanged] — pemanggil menyimpannya (persist) bila perlu.
 * Pratinjau di panel ini memakai TouchOverlay yang sama persis dengan overlay game.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlPanel(
    theme: OverlayTheme,
    visibleFeatures: Set<OverlayFeature>,
    onThemeChanged: (OverlayTheme) -> Unit,
    onFeaturesChanged: (Set<OverlayFeature>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sizeDp by remember(theme.id) { mutableStateOf(theme.layouts.firstOrNull { it.feature == OverlayFeature.JUMP }?.sizeDp ?: 76f) }
    var opacity by remember(theme.id) { mutableStateOf(theme.layouts.firstOrNull { it.feature == OverlayFeature.JUMP }?.opacity ?: 1f) }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
        ),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("🎮 Kontrol Sentuh (Bedrock-style)", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Pratinjau langsung berubah saat tema/ukuran/transparansi digeser. " +
                    "Overlay ini muncul di layar game nanti (tahap runtime).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))

            // Pilihan tema
            Text("Tema", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OverlayTheme.all.forEach { t ->
                    FilterChip(
                        selected = theme.id == t.id,
                        onClick = { onThemeChanged(theme.copy(id = t.id, displayName = t.displayName,
                            containerColorArgb = t.containerColorArgb, accentColorArgb = t.accentColorArgb,
                            iconTintArgb = t.iconTintArgb, cornerRadiusDp = t.cornerRadiusDp,
                            showBackdropBlur = t.showBackdropBlur)) },
                        label = { Text(t.displayName) },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("Ukuran tombol: ${sizeDp.toInt()}dp", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = sizeDp,
                onValueChange = { v ->
                    sizeDp = v
                    onThemeChanged(theme.copy(layouts = theme.layouts.map {
                        if (it.feature == OverlayFeature.JUMP) it.copy(sizeDp = v) else it
                    }))
                },
                valueRange = 48f..110f,
            )
            Text("Transparansi: ${(opacity * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = opacity,
                onValueChange = { v ->
                    opacity = v
                    onThemeChanged(theme.copy(layouts = theme.layouts.map { it.copy(opacity = v) }))
                },
                valueRange = 0.35f..1f,
            )

            Spacer(Modifier.height(6.dp))
            Text("Fitur yang ditampilkan", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            // Dua baris chip agar muat di landscape sempit
            val features = OverlayFeature.entries.toList()
            features.chunked(5).forEach { rowFeatures ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    rowFeatures.forEach { f ->
                        val on = f in visibleFeatures
                        FilterChip(
                            selected = on,
                            onClick = {
                                onFeaturesChanged(
                                    if (on) visibleFeatures - f else visibleFeatures + f
                                )
                            },
                            label = { Text(f.name.lowercase().replaceFirstChar { it.uppercase() }) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            Spacer(Modifier.height(8.dp))
            Text("Pratinjau (ketuk tombol untuk uji tekan)", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            var lastPressed by remember { mutableStateOf("") }
            Box(
                Modifier.fillMaxWidth().height(190.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.97f), RoundedCornerShape(16.dp)),
            ) {
                // Tambahkan latar 'game' sederhana di belakang pratinjau
                Text(
                    "🌍 Dunia Minecraft (pratinjau)",
                    Modifier.align(Alignment.TopCenter).padding(top = 6.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TouchOverlay(
                    theme = theme,
                    visibleFeatures = visibleFeatures,
                    onButton = { feature, pressed ->
                        lastPressed = "${feature.name} ${if (pressed) "ditekan" else "dilepas"}"
                    },
                )
            }
            if (lastPressed.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(lastPressed, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
