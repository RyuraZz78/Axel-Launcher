package com.axel.launcher.core.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Fallback statis bila ekstraksi warna background belum tersedia / gagal. */
private val AxelFallbackDark = darkColorScheme(
    primary = Color(0xFF8AB4F8), onPrimary = Color(0xFF10233F),
    secondary = Color(0xFF7DD3FC), background = Color(0xFF0B0F14),
    surface = Color(0xFF12181F),
)
private val AxelFallbackLight = lightColorScheme(
    primary = Color(0xFF1A73E8), onPrimary = Color.White,
    secondary = Color(0xFF0288D1), background = Color(0xFFF6F8FB),
    surface = Color.White,
)

/**
 * Tema minimalis Material You:
 * 1) warna hasil ekstraksi background (bila ada) — paling menyatu,
 * 2) dynamic color bawaan Android 12+,
 * 3) fallback statis.
 * Ekstraksi tidak dilakukan di sini (composable) — panggil
 * DynamicColorExtractor dari ViewModel/background thread, lalu teruskan
 * hasilnya sebagai parameter. Composable tetap murni & murah.
 */
@Composable
fun AxelTheme(
    extracted: ExtractedPalette? = null,
    useSystemDynamic: Boolean = true,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val base = when {
        extracted?.dominant != null -> {
            val d = extracted.dominant
            val sec = extracted.vibrant ?: extracted.muted ?: d
            // UI minimalis transparan: permukaan setengah transparan supaya
            // background gambar/video tetap terlihat dari baliknya.
            // KONTRAS: teks selalu dipaksa ke sisi berlawanan luminansi
            // background supaya terbaca di gambar/video terang maupun gelap.
            // Surface dibuat lebih gelap (tema gelap) / lebih terang (tema terang)
            // dan sedikit lebih pekat agar teks di atasnya tegas.
            if (darkTheme) darkColorScheme(
                primary = d, onPrimary = extracted.onDominant ?: Color.Black,
                secondary = sec,
                background = Color(0xFF0B0F14).copy(alpha = 0.62f),
                onBackground = Color.White.copy(alpha = 0.97f),
                surface = Color(0xFF12181F).copy(alpha = 0.80f),
                onSurface = Color.White.copy(alpha = 0.97f),
                surfaceVariant = Color(0xFF1A232E).copy(alpha = 0.80f),
                onSurfaceVariant = Color(0xFFD6DEE8).copy(alpha = 0.95f),
                outline = Color.White.copy(alpha = 0.45f),
                outlineVariant = Color.White.copy(alpha = 0.28f),
            )
            else lightColorScheme(
                primary = d, onPrimary = extracted.onDominant ?: Color.White,
                secondary = sec,
                background = Color(0xFFF6F8FB).copy(alpha = 0.62f),
                onBackground = Color(0xFF101418).copy(alpha = 0.97f),
                surface = Color.White.copy(alpha = 0.85f),
                onSurface = Color(0xFF101418).copy(alpha = 0.97f),
                surfaceVariant = Color(0xFFE8EEF4).copy(alpha = 0.85f),
                onSurfaceVariant = Color(0xFF374151).copy(alpha = 0.97f),
                outline = Color(0xFF101418).copy(alpha = 0.45f),
                outlineVariant = Color(0xFF101418).copy(alpha = 0.28f),
            )
        }
        useSystemDynamic && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> if (darkTheme) AxelFallbackDark else AxelFallbackLight
    }
    MaterialTheme(colorScheme = base, content = content)
}
