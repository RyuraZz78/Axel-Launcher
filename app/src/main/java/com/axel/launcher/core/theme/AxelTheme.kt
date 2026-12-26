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
    secondary = Color(0xFF7DD3FC), background = Color(0xFF0B0F14), onBackground = Color.White,
    surface = Color(0xFF12181F), onSurface = Color.White,
    surfaceVariant = Color(0xFF232D38), onSurfaceVariant = Color(0xFFE8EEF5),
    outline = Color(0xFFB9C4D0), outlineVariant = Color(0xFF8A97A5),
    error = Color(0xFFFF9E97), onError = Color(0xFF2B0A08),
)
private val AxelFallbackLight = lightColorScheme(
    primary = Color(0xFF1A73E8), onPrimary = Color.White,
    secondary = Color(0xFF0288D1), background = Color(0xFFF6F8FB), onBackground = Color(0xFF0B0F14),
    surface = Color.White, onSurface = Color(0xFF0B0F14),
    surfaceVariant = Color(0xFFE3EAF2), onSurfaceVariant = Color(0xFF1F2A37),
    outline = Color(0xFF46566A), outlineVariant = Color(0xFF71839A),
    error = Color(0xFFB3261E), onError = Color.White,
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
                background = Color(0xFF0B0F14).copy(alpha = 0.78f),
                onBackground = Color.White,
                surface = Color(0xFF12181F).copy(alpha = 0.96f),
                onSurface = Color.White,
                surfaceVariant = Color(0xFF232D38).copy(alpha = 0.96f),
                onSurfaceVariant = Color(0xFFE8EEF5),
                outline = Color(0xFFB9C4D0),
                outlineVariant = Color(0xFF8A97A5),
                error = Color(0xFFFF9E97), onError = Color(0xFF2B0A08),
            )
            else lightColorScheme(
                primary = d, onPrimary = extracted.onDominant ?: Color.White,
                secondary = sec,
                background = Color(0xFFF6F8FB).copy(alpha = 0.78f),
                onBackground = Color(0xFF0B0F14),
                surface = Color.White.copy(alpha = 0.97f),
                onSurface = Color(0xFF0B0F14),
                surfaceVariant = Color(0xFFE3EAF2).copy(alpha = 0.97f),
                onSurfaceVariant = Color(0xFF1F2A37),
                outline = Color(0xFF46566A),
                outlineVariant = Color(0xFF71839A),
                error = Color(0xFFB3261E), onError = Color.White,
            )
        }
        useSystemDynamic && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S ->
            // Dynamic color bawaan cenderung pucat — paksa kontras teks permukaannya.
            (if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).let { dyn ->
                if (darkTheme) dyn.copy(
                    onBackground = Color.White, onSurface = Color.White,
                    onSurfaceVariant = dyn.onSurfaceVariant,
                    surface = dyn.surface.copy(alpha = 0.96f),
                    surfaceVariant = dyn.surfaceVariant.copy(alpha = 0.96f),
                    outline = dyn.outline.copy(alpha = 1f),
                ) else dyn.copy(
                    onBackground = Color(0xFF0B0F14), onSurface = Color(0xFF0B0F14),
                    onSurfaceVariant = Color(0xFF1F2A37),
                    surface = dyn.surface.copy(alpha = 0.97f),
                    surfaceVariant = dyn.surfaceVariant.copy(alpha = 0.97f),
                )
            }
        else -> if (darkTheme) AxelFallbackDark else AxelFallbackLight
    }
    MaterialTheme(colorScheme = base, content = content)
}
