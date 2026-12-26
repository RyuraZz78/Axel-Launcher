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
 * Panel kustomisasi kontrol sentuh:
 * - pilih tema (Nebula/Kosmik/Minimal), ukuran & transparansi tombol,
 * - geser tombol langsung di pratinjau (posisi disimpan ke tema),
 * - tambah/hapus tombol overlay (termasuk tombol tambahan CHAT/DROP/F5/ESC).
 * Pratinjau memakai TouchOverlay yang sama persis dengan overlay game.
 * Semua perubahan diteruskan lewat onThemeChanged/onFeaturesChanged; pemanggil
 * yang menyimpan ke prefs (lihat ControlPrefs).
 */
@Composable
fun ControlPanel(
    theme: OverlayTheme,
    visibleFeatures: Set<OverlayFeature>,
    onThemeChanged: (OverlayTheme) -> Unit,
    onFeaturesChanged: (Set<OverlayFeature>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val jumpSize = theme.layouts.firstOrNull { it.feature == OverlayFeature.JUMP }?.sizeDp ?: 76f
    val opacity = theme.layouts.firstOrNull { it.feature == OverlayFeature.JUMP }?.opacity ?: 1f

    Column(modifier.fillMaxWidth()) {
        Text("Kustomisasi Kontrol Sentuh", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(
            "Geser tombol di pratinjau untuk memindahkannya. Tambah/hapus tombol lewat chip di bawah. " +
                "Posisi & ukuran tersimpan otomatis dan dipakai saat bermain.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))

        Text("Tema", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverlayTheme.all.forEach { t ->
                FilterChip(
                    selected = theme.id == t.id,
                    onClick = {
                        onThemeChanged(
                            theme.copy(
                                id = t.id, displayName = t.displayName,
                                containerColorArgb = t.containerColorArgb, accentColorArgb = t.accentColorArgb,
                                iconTintArgb = t.iconTintArgb, cornerRadiusDp = t.cornerRadiusDp,
                                showBackdropBlur = t.showBackdropBlur,
                            )
                        )
                    },
                    label = { Text(t.displayName) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Text("Ukuran tombol JUMP: ${jumpSize.toInt()}dp", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface)
        Slider(
            value = jumpSize,
            onValueChange = { v ->
                onThemeChanged(theme.copy(layouts = theme.layouts.map {
                    if (it.feature == OverlayFeature.JUMP) it.copy(sizeDp = v) else it
                }))
            },
            valueRange = 48f..110f,
        )
        Text("Transparansi: ${(opacity * 100).toInt()}%", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface)
        Slider(
            value = opacity,
            onValueChange = { v ->
                onThemeChanged(theme.copy(layouts = theme.layouts.map { it.copy(opacity = v) }))
            },
            valueRange = 0.35f..1f,
        )

        Spacer(Modifier.height(4.dp))
        Text("Tambah / hapus tombol", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(6.dp))
        val mainFeatures = OverlayFeature.entries.filterNot { it in OverlayFeature.extraButtons }
        mainFeatures.chunked(5).forEach { rowFeatures ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowFeatures.forEach { f ->
                    val on = f in visibleFeatures
                    FilterChip(
                        selected = on,
                        onClick = { onFeaturesChanged(if (on) visibleFeatures - f else visibleFeatures + f) },
                        label = { Text(featureLabel(f)) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        Text("Tombol tambahan", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OverlayFeature.extraButtons.forEach { f ->
                val on = f in visibleFeatures
                FilterChip(
                    selected = on,
                    onClick = { onFeaturesChanged(if (on) visibleFeatures - f else visibleFeatures + f) },
                    label = { Text("+ " + featureLabel(f)) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pratinjau — geser tombol untuk memindahkan", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = {
                onThemeChanged(theme.copy(layouts = OverlayTheme.defaultLayout()))
            }) { Text("Reset posisi") }
        }
        Spacer(Modifier.height(6.dp))
        var lastPressed by remember { mutableStateOf("") }
        Box(
            Modifier.fillMaxWidth().height(210.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.97f), RoundedCornerShape(16.dp)),
        ) {
            Text(
                "Pratinjau area game",
                Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TouchOverlay(
                theme = theme,
                visibleFeatures = visibleFeatures,
                onButton = { feature, pressed ->
                    lastPressed = "${feature.name} ${if (pressed) "ditekan" else "dilepas"}"
                },
                onMove = { feature, dx, dy ->
                    val cur = theme.layouts.firstOrNull { it.feature == feature }
                        ?: ControlButtonLayout(feature)
                    val nx = (cur.offsetXFraction + dx).coerceIn(-1f, 1f)
                    val ny = (cur.offsetYFraction + dy).coerceIn(-1f, 1f)
                    onThemeChanged(theme.withLayout(cur.copy(offsetXFraction = nx, offsetYFraction = ny)))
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

private fun featureLabel(f: OverlayFeature): String = when (f) {
    OverlayFeature.JOYSTICK -> "Joystick"
    OverlayFeature.DPAD -> "D-Pad"
    OverlayFeature.JUMP -> "Jump"
    OverlayFeature.SNEAK -> "Sneak"
    OverlayFeature.SPRINT -> "Sprint"
    OverlayFeature.FLY -> "Fly"
    OverlayFeature.HOTBAR -> "Hotbar"
    OverlayFeature.CAMERA_GESTURE -> "Gesture Kamera"
    OverlayFeature.INVENTORY -> "Inventory"
    OverlayFeature.CHAT -> "Chat (T)"
    OverlayFeature.DROP -> "Drop (Q)"
    OverlayFeature.PERSPECTIVE -> "Perspektif (F5)"
    OverlayFeature.PAUSE -> "Pause (Esc)"
}
