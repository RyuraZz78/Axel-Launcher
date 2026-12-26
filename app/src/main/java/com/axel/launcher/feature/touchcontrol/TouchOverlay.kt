package com.axel.launcher.feature.touchcontrol

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * Overlay kontrol sentuh ala Minecraft Bedrock. Ini tampilan murni:
 * event diteruskan lewat [onButton] sebagai OverlayFeature — pemetaan ke
 * input game (LWJGL bridge) berada di feature/launch. Tidak ada blur
 * real-time di sini; bila theme.showBackdropBlur=true dan bukan Potato,
 * lapisan blur dapat ditambahkan pemanggil di belakang overlay.
 * Ukuran dari layout (dp) yang disimpan pengguna, bukan hardcoded layar.
 */
@Composable
fun TouchOverlay(
    theme: OverlayTheme,
    visibleFeatures: Set<OverlayFeature>,
    onButton: (OverlayFeature, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shown = remember(theme, visibleFeatures) {
        theme.layouts.filter { it.feature in visibleFeatures }
    }
    Box(modifier.fillMaxSize()) {
        shown.forEach { layout ->
            OverlayButton(theme, layout) { pressed -> onButton(layout.feature, pressed) }
        }
        // Hotbar akses cepat (slot 1-9) — bisa ditekan, slot aktif menyala.
        if (OverlayFeature.HOTBAR in visibleFeatures) {
            var selectedSlot by remember { mutableStateOf(1) }
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                    .background(theme.container.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                    .border(2.dp, theme.accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                (1..9).forEach { slot ->
                    val activeSlot = slot == selectedSlot
                    Box(
                        Modifier.size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (activeSlot) theme.accent.copy(alpha = 0.85f) else theme.container)
                            .border(
                                if (activeSlot) 2.5.dp else 1.5.dp,
                                theme.accent.copy(alpha = if (activeSlot) 1f else 0.55f),
                                RoundedCornerShape(10.dp),
                            )
                            .pointerInput(slot) {
                                detectTapGestures(onTap = {
                                    selectedSlot = slot
                                    // Tap = tekan + lepas: KEY_DOWN lalu KEY_UP.
                                    // Tanpa KEY_UP pendamping, tombol di game bisa "nyangkut".
                                    onButton(OverlayFeature.HOTBAR, true)
                                    onButton(OverlayFeature.HOTBAR, false)
                                })
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "$slot",
                            color = if (activeSlot) theme.container else theme.iconTint,
                            style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.OverlayButton(theme: OverlayTheme, layout: ControlButtonLayout,
                          onPressed: (Boolean) -> Unit) {
    // INTERAKTIF: tekan-tahan memicu onPressed(true/fals), tombol sedikit
    // "mengecil" saat ditekan (efek tekan). Joystick drag penuh & kamera
    // tetap ditangani lapisan input game di tahap runtime (feature/launch);
    // di sini cukup deteksi tekan yang ringan untuk pratinjau maupun overlay.
    var pressed by remember(layout.feature) { mutableStateOf(false) }
    Box(
        Modifier
            .align(
                when (layout.feature) {
                    OverlayFeature.JOYSTICK, OverlayFeature.DPAD -> Alignment.BottomStart
                    OverlayFeature.INVENTORY -> Alignment.TopStart
                    else -> Alignment.BottomEnd
                }
            )
            .offset(x = (layout.offsetXFraction * 300).dp, y = (layout.offsetYFraction * 300).dp)
            .size(layout.size)
            .scale(if (pressed) 0.9f else 1f)
            .alpha(layout.opacity)
            .clip(CircleShape)
            .background(if (pressed) theme.accent.copy(alpha = 0.85f) else theme.container)
            .border(if (pressed) 3.dp else 2.dp, theme.accent.copy(alpha = 0.85f), CircleShape)
            .pointerInput(layout.feature) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        onPressed(true)
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                            onPressed(false)
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            labelFor(layout.feature),
            color = if (pressed) theme.container else theme.iconTint,
            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
        )
    }
}

private fun labelFor(f: OverlayFeature): String = when (f) {
    OverlayFeature.JUMP -> "JUMP"; OverlayFeature.SNEAK -> "SNEAK"
    OverlayFeature.SPRINT -> "RUN"; OverlayFeature.FLY -> "FLY"
    OverlayFeature.JOYSTICK -> "●"; OverlayFeature.DPAD -> "✥"
    OverlayFeature.INVENTORY -> "🎒"; OverlayFeature.HOTBAR -> ""; OverlayFeature.CAMERA_GESTURE -> "◎"
}
