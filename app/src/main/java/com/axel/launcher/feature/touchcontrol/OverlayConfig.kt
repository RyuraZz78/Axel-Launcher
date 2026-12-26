package com.axel.launcher.feature.touchcontrol

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

/** Fitur overlay yang bisa ditampilkan/disembunyikan per tema & profil. */
@Serializable
enum class OverlayFeature {
    JOYSTICK, DPAD, JUMP, SNEAK, SPRINT, FLY, HOTBAR, CAMERA_GESTURE, INVENTORY,
    // Tombol tambahan yang bisa ditambahkan pengguna lewat menu Setting > Kontrol.
    CHAT, DROP, PERSPECTIVE, PAUSE;

    companion object {
        /** Tombol tambahan (awalnya belum tampil sampai pengguna menambahkannya). */
        val extraButtons: Set<OverlayFeature> = setOf(CHAT, DROP, PERSPECTIVE, PAUSE)
        /** Fitur yang tampil secara default: semua kecuali gesture kamera & tombol tambahan. */
        val defaultVisible: Set<OverlayFeature> = entries.toSet() - CAMERA_GESTURE - extraButtons
    }
}

/**
 * Tema kontrol sentuh. Posisi/ukuran/transparansi tiap tombol disimpan
 * sebagai data (bukan state Compose yang hilang), sehingga bisa
 * dikustomisasi pengguna dan bertahan antar sesi.
 */
@Serializable
data class ControlButtonLayout(
    val feature: OverlayFeature,
    val offsetXFraction: Float = 0f,   // -1..1 relatif terhadap jangkar
    val offsetYFraction: Float = 0f,
    val sizeDp: Float = 64f,
    val opacity: Float = 1f,
)

@Serializable
data class OverlayTheme(
    val id: String,
    val displayName: String,
    val containerColorArgb: Long,      // 0xAARRGGBB
    val accentColorArgb: Long,
    val iconTintArgb: Long,
    val cornerRadiusDp: Float = 18f,
    val showBackdropBlur: Boolean = true, // dimatikan di Potato Mode
    val layouts: List<ControlButtonLayout> = defaultLayout(),
) {
    val container: Color get() = Color(containerColorArgb)
    val accent: Color get() = Color(accentColorArgb)
    val iconTint: Color get() = Color(iconTintArgb)
    fun layoutFor(f: OverlayFeature): ControlButtonLayout =
        layouts.firstOrNull { it.feature == f } ?: ControlButtonLayout(f)
    fun withLayout(updated: ControlButtonLayout) =
        copy(layouts = layouts.filterNot { it.feature == updated.feature } + updated)

    companion object {
        fun defaultLayout(): List<ControlButtonLayout> = listOf(
            ControlButtonLayout(OverlayFeature.JOYSTICK, -0.38f, 0.30f, 120f),
            ControlButtonLayout(OverlayFeature.JUMP, 0.36f, 0.18f, 76f),
            ControlButtonLayout(OverlayFeature.SNEAK, 0.36f, 0.36f, 64f),
            ControlButtonLayout(OverlayFeature.SPRINT, 0.20f, 0.30f, 64f),
            ControlButtonLayout(OverlayFeature.FLY, 0.44f, 0.05f, 56f),
            ControlButtonLayout(OverlayFeature.INVENTORY, -0.44f, -0.30f, 56f),
            ControlButtonLayout(OverlayFeature.HOTBAR, 0f, 0.42f, 52f),
            ControlButtonLayout(OverlayFeature.DPAD, -0.38f, 0.05f, 96f),
            ControlButtonLayout(OverlayFeature.CAMERA_GESTURE, 0f, 0f, 48f, 0.6f),
            ControlButtonLayout(OverlayFeature.CHAT, 0.44f, -0.30f, 52f),
            ControlButtonLayout(OverlayFeature.DROP, 0.44f, 0.30f, 52f),
            ControlButtonLayout(OverlayFeature.PERSPECTIVE, -0.44f, 0.05f, 52f),
            ControlButtonLayout(OverlayFeature.PAUSE, -0.44f, -0.45f, 48f),
        )

        /** Nebula — ungu/biru galaksi, glow lembut, blur aktif. */
        val Nebula = OverlayTheme(
            id = "nebula", displayName = "Nebula",
            containerColorArgb = 0x803B2F63, accentColorArgb = 0xFFB388FF,
            iconTintArgb = 0xFFEDE7FF, cornerRadiusDp = 22f, showBackdropBlur = true,
        )
        /** Kosmik — hitam antariksa dengan aksen sian & bintang halus. */
        val Kosmik = OverlayTheme(
            id = "kosmik", displayName = "Kosmik",
            containerColorArgb = 0xCC05070D, accentColorArgb = 0xFF22D3EE,
            iconTintArgb = 0xFFCFFAFE, cornerRadiusDp = 14f, showBackdropBlur = true,
        )
        /** Minimal — polos, kontras tinggi, tanpa efek (aman HP kentang). */
        val Minimal = OverlayTheme(
            id = "minimal", displayName = "Minimal",
            containerColorArgb = 0x99000000, accentColorArgb = 0xFFFFFFFF,
            iconTintArgb = 0xFFFFFFFF, cornerRadiusDp = 12f, showBackdropBlur = false,
        )

        val all = listOf(Nebula, Kosmik, Minimal)
        fun byId(id: String) = all.firstOrNull { it.id == id } ?: Minimal
    }
}

/** Profil overlay untuk Potato Mode: blur mati, fitur berat dikurangi. */
fun OverlayTheme.potatoAdjusted(potato: Boolean): OverlayTheme =
    if (!potato) this else copy(
        showBackdropBlur = false,
        layouts = layouts.map { it.copy(opacity = it.opacity.coerceAtMost(0.85f)) }
            .filterNot { it.feature == OverlayFeature.CAMERA_GESTURE },
    )

val ControlButtonLayout.size: Dp get() = sizeDp.dp
