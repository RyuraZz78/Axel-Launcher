package com.axel.launcher.feature.launch

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.axel.launcher.feature.launch.nativebridge.NativeBridge
import com.axel.launcher.feature.touchcontrol.OverlayFeature
import com.axel.launcher.feature.touchcontrol.OverlayTheme
import com.axel.launcher.feature.touchcontrol.TouchOverlay
import kotlinx.coroutines.delay

/**
 * Layar game: SurfaceView tempat bridge native menggambar, di atasnya
 * TouchOverlay interaktif (theme/fitur dari tab Kontrol).
 *
 * Alur jujurnya:
 *  - Surface dibuat -> NativeBridge.startGame(surface,...) dipanggil.
 *  - Bila lib/native belum ada, startGame mengembalikan pesan BELUM_TERSEDIA
 *    atau melempar — pesan itu DITAMPILKAN apa adanya di atas surface.
 *    Tidak ada layar hitam yang berpura-pura menjadi game.
 *  - Drag di layar (area kamera) diteruskan ke bridge sebagai TOUCH_MOVE
 *    (kursor mouse GLFW) + tombol kiri ditekan saat mulai drag.
 *  - Tombol overlay meneruskan KEY_DOWN/KEY_UP (keycode GLFW) ke bridge.
 * Surface hanya hidup selama composable ini di komposisi; tidak disimpan.
 */
@Composable
fun GameScreen(
    args: List<String>,
    env: Map<String, String>,
    theme: OverlayTheme,
    visibleFeatures: Set<OverlayFeature>,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    warnings: List<String> = emptyList(),
) {
    val context = LocalContext.current
    var statusText by remember { mutableStateOf("Memulai bridge native…") }
    var surfaceRef by remember { mutableStateOf<android.view.Surface?>(null) }
    var started by remember { mutableStateOf(false) }

    DisposableEffect(surfaceRef) {
        val surf = surfaceRef
        if (surf != null && surf.isValid && !started) {
            started = true
            val result = runCatching { NativeBridge.startGame(surf, args, env) }
            statusText = result.getOrElse { "GAGAL: ${it.message ?: "bridge tidak bisa dipanggil"}" }
        }
        onDispose { /* Surface dilepas oleh SurfaceView holders; tidak disimpan */ }
    }

    // Pantau status bridge tiap 500 ms: MEMUAT_JVM → MEMBUAT_JVM → MENJALANKAN →
    // SELESAI / GAGAL. Dihentikan otomatis saat composable ini keluar dari komposisi.
    LaunchedEffect(started) {
        if (!started) return@LaunchedEffect
        while (true) {
            val s = NativeBridge.status()
            if (s.isNotBlank() && s != "Siap.") statusText = s
            delay(500)
        }
    }

    val failed = statusText.startsWith("BELUM_TERSEDIA") || statusText.startsWith("GAGAL") ||
        statusText.startsWith("Gagal")
    val finished = statusText.startsWith("SELESAI")

    Box(modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            surfaceRef = holder.surface
                        }
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                            surfaceRef = holder.surface
                        }
                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            if (surfaceRef == holder.surface) surfaceRef = null
                        }
                    })
                }
            },
            modifier = Modifier.fillMaxSize()
                // Area kamera: drag diteruskan ke game (TOUCH_MOVE)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { off ->
                            NativeBridge.sendInput(
                                NativeBridge.InputEvent.TOUCH_DOWN,
                                off.x / size.width.coerceAtLeast(1),
                                off.y / size.height.coerceAtLeast(1), 0f,
                            )
                        },
                        onDrag = { change, _ ->
                            NativeBridge.sendInput(
                                NativeBridge.InputEvent.TOUCH_MOVE,
                                change.position.x / size.width.coerceAtLeast(1),
                                change.position.y / size.height.coerceAtLeast(1), 0f,
                            )
                        },
                        onDragEnd = {
                            NativeBridge.sendInput(NativeBridge.InputEvent.TOUCH_UP, 0f, 0f, 0f)
                        },
                        onDragCancel = {
                            NativeBridge.sendInput(NativeBridge.InputEvent.TOUCH_UP, 0f, 0f, 0f)
                        },
                    )
                },
        )

        // Overlay sentuh aktif — event diteruskan ke bridge, BUKAN hilang.
        TouchOverlay(
            theme = theme,
            visibleFeatures = visibleFeatures,
            onButton = { feature, pressed ->
                // Keycode GLFW (dipakai LWJGL/Pojav): SPACE, LEFT_SHIFT, LEFT_CONTROL, E, 1.
                val code = when (feature) {
                    OverlayFeature.JUMP -> 32
                    OverlayFeature.SNEAK -> 340
                    OverlayFeature.SPRINT -> 341
                    OverlayFeature.INVENTORY -> 69
                    OverlayFeature.HOTBAR -> 49
                    OverlayFeature.CHAT -> 84      // T
                    OverlayFeature.DROP -> 81      // Q
                    OverlayFeature.PAUSE -> 256    // ESC
                    OverlayFeature.PERSPECTIVE -> 294 // F5
                    else -> 32
                }
                NativeBridge.sendInput(
                    if (pressed) NativeBridge.InputEvent.KEY_DOWN else NativeBridge.InputEvent.KEY_UP,
                    code.toFloat(), 0f, 0f,
                )
            },
        )

        // Status jujur bila bridge menolak/gagal (tidak pernah disamarkan)
        if (failed || finished) {
            Card(
                Modifier.align(Alignment.Center).padding(20.dp),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)),
                border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        if (finished) "Game ditutup" else "Game tidak bisa dimulai",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(statusText, style = MaterialTheme.typography.bodyMedium)
                    if (warnings.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        warnings.forEach { w ->
                            Text("• $w", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (!finished) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Urutan pemasangan: tab Instance (…) buat instance — unduh file versi lengkapnya (disarankan 1.20.4) → " +
                                "tekan PLAY pada instance (panel Mainkan memasang runtime otomatis) → ▶ Mainkan. " +
                                "Detail teknis ada di logcat dengan tag AxelBridge / AxelJvm.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onExit) { Text("← Kembali ke Launcher") }
                }
            }
        } else {
            // Bridge sedang bekerja (MEMUAT_JVM / MEMBUAT_JVM / MENJALANKAN): status ringkas + tombol keluar
            Column(
                Modifier.align(Alignment.TopCenter).padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier
                        .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(statusText, color = Color.White, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onExit) { Text("Keluar", color = Color.White) }
                }
                warnings.forEach { w ->
                    Text(
                        "⚠ $w",
                        color = Color(0xFFFFD54F),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .background(Color.Black.copy(alpha = 0.70f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}
