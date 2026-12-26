package com.axel.launcher.feature.touchcontrol

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * Overlay kontrol sentuh ala Minecraft Bedrock. Tampilan murni: event
 * diteruskan lewat [onButton] sebagai OverlayFeature — pemetaan ke input
 * game (LWJGL bridge) berada di feature/launch.
 *
 * Posisi tiap tombol memakai offsetXFraction/offsetYFraction (-1..1) dari
 * pusat layar (lihat [ControlButtonLayout]), sehingga tombol bisa digeser
 * pengguna lewat [onMove] (mode kustomisasi di menu Setting).
 * Bila [onMove] null, tombol berfungsi normal (tekan-tahan = event game).
 */
@Composable
fun TouchOverlay(
    theme: OverlayTheme,
    visibleFeatures: Set<OverlayFeature>,
    onButton: (OverlayFeature, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onMove: ((OverlayFeature, Float, Float) -> Unit)? = null,
) {
    val shown = remember(theme.layouts, visibleFeatures) {
        theme.layouts.filter { it.feature in visibleFeatures }
    }
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val maxW = maxWidth
        val maxH = maxHeight
        shown.forEach { layout ->
            if (layout.feature == OverlayFeature.HOTBAR) return@forEach
            val size = layout.size
            val availW = (maxW - size).coerceAtLeast(0.dp)
            val availH = (maxH - size).coerceAtLeast(0.dp)
            val fx = ((layout.offsetXFraction + 1f) / 2f).coerceIn(0f, 1f)
            val fy = ((layout.offsetYFraction + 1f) / 2f).coerceIn(0f, 1f)
            val x = availW * fx
            val y = availH * fy
            OverlayButton(
                theme = theme,
                layout = layout,
                modifier = Modifier.offset(x = x, y = y),
                dragMode = onMove != null,
                availWpx = with(density) { availW.toPx() },
                availHpx = with(density) { availH.toPx() },
                onPressed = { pressed -> onButton(layout.feature, pressed) },
                onDragDelta = { dx, dy -> onMove?.invoke(layout.feature, dx, dy) },
            )
        }
        // Hotbar akses cepat (slot 1-9) — bisa ditekan, slot aktif menyala.
        if (OverlayFeature.HOTBAR in visibleFeatures) {
            var selectedSlot by remember { mutableStateOf(1) }
            val hbLayout = theme.layoutFor(OverlayFeature.HOTBAR)
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (onMove != null) {
                    Text(
                        "Hotbar (posisi tetap di bawah)",
                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        color = theme.iconTint,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Row(
                    Modifier
                        .alpha(hbLayout.opacity)
                        .background(theme.container.copy(alpha = hbLayout.opacity * 0.75f), RoundedCornerShape(14.dp))
                        .border(2.dp, theme.accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    (1..9).forEach { slot ->
                        val activeSlot = slot == selectedSlot
                        Box(
                            Modifier.size(40.dp)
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
}

@Composable
private fun OverlayButton(
    theme: OverlayTheme,
    layout: ControlButtonLayout,
    modifier: Modifier,
    dragMode: Boolean,
    availWpx: Float,
    availHpx: Float,
    onPressed: (Boolean) -> Unit,
    onDragDelta: (Float, Float) -> Unit,
) {
    var pressed by remember(layout.feature) { mutableStateOf(false) }
    var dragged by remember(layout.feature) { mutableStateOf(false) }
    val shape = if (layout.feature == OverlayFeature.DPAD || layout.feature == OverlayFeature.JOYSTICK)
        RoundedCornerShape(theme.cornerRadiusDp.dp) else CircleShape
    val interaction = if (dragMode) {
        Modifier.pointerInput(layout.feature) {
            detectDragGestures(
                onDragStart = { dragged = true },
                onDrag = { change, dragAmount ->
                    change.consume()
                    // Ubah piksel geser menjadi delta fraksi (-1..1 relatif setengah ruang).
                    val halfW = (availWpx / 2f).coerceAtLeast(1f)
                    val halfH = (availHpx / 2f).coerceAtLeast(1f)
                    onDragDelta(dragAmount.x / halfW, dragAmount.y / halfH)
                },
                onDragEnd = { dragged = false },
                onDragCancel = { dragged = false },
            )
        }
    } else {
        Modifier.pointerInput(layout.feature) {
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
        }
    }
    Box(
        modifier
            .size(layout.size)
            .scale(if (pressed) 0.9f else 1f)
            .alpha(layout.opacity)
            .clip(shape)
            .background(
                when {
                    dragMode && dragged -> theme.accent.copy(alpha = 0.85f)
                    pressed -> theme.accent.copy(alpha = 0.85f)
                    else -> theme.container
                }
            )
            .border(
                when {
                    dragMode -> 2.5.dp
                    pressed -> 3.dp
                    else -> 2.dp
                },
                theme.accent.copy(alpha = if (dragMode) 1f else 0.85f),
                shape,
            )
            .then(interaction),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            labelFor(layout.feature),
            color = if (pressed || (dragMode && dragged)) theme.container else theme.iconTint,
            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
        )
    }
}

private fun labelFor(f: OverlayFeature): String = when (f) {
    OverlayFeature.JUMP -> "JUMP"; OverlayFeature.SNEAK -> "SNEAK"
    OverlayFeature.SPRINT -> "RUN"; OverlayFeature.FLY -> "FLY"
    OverlayFeature.JOYSTICK -> "STICK"; OverlayFeature.DPAD -> "PAD"
    OverlayFeature.INVENTORY -> "INV"; OverlayFeature.HOTBAR -> ""
    OverlayFeature.CAMERA_GESTURE -> "CAM"
    OverlayFeature.CHAT -> "CHAT"; OverlayFeature.DROP -> "DROP"
    OverlayFeature.PERSPECTIVE -> "F5"; OverlayFeature.PAUSE -> "ESC"
}
