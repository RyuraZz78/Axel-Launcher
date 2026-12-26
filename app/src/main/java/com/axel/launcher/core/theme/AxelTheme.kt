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
import kotlin.math.pow

/** Fallback statis bila ekstraksi warna background belum tersedia / gagal. */
private val AxelFallbackDark = darkColorScheme(
    primary = Color(0xFF8AB4F8), onPrimary = Color(0xFF10233F),
    secondary = Color(0xFF7DD3FC), background = Color(0xFF22282F), onBackground = Color.White,
    surface = Color(0xFF2B323B), onSurface = Color.White,
    surfaceVariant = Color(0xFF39424E), onSurfaceVariant = Color(0xFFE8EEF5),
    outline = Color(0xFFB9C4D0), outlineVariant = Color(0xFF8A97A5),
    error = Color(0xFFFF9E97), onError = Color(0xFF2B0A08),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    primaryContainer = Color(0xFF2A4A66), onPrimaryContainer = Color(0xFFD1E4FF),
    secondaryContainer = Color(0xFF274E63), onSecondaryContainer = Color(0xFFC2E8FF),
)
private val AxelFallbackLight = lightColorScheme(
    primary = Color(0xFF1A73E8), onPrimary = Color.White,
    secondary = Color(0xFF0288D1), background = Color(0xFFF6F8FB), onBackground = Color(0xFF0B0F14),
    surface = Color.White, onSurface = Color(0xFF0B0F14),
    surfaceVariant = Color(0xFFE3EAF2), onSurfaceVariant = Color(0xFF1F2A37),
    outline = Color(0xFF46566A), outlineVariant = Color(0xFF71839A),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
    primaryContainer = Color(0xFFD3E3FD), onPrimaryContainer = Color(0xFF041E49),
    secondaryContainer = Color(0xFFC2E8FF), onSecondaryContainer = Color(0xFF001E2E),
)

/** Campur dua warna (weight = porsi [other], 0..1). Alpha selalu 1 — permukaan pekat. */
private fun Color.blended(other: Color, weight: Float): Color {
    val w = weight.coerceIn(0f, 1f)
    return Color(
        red = red + (other.red - red) * w,
        green = green + (other.green - green) * w,
        blue = blue + (other.blue - blue) * w,
        alpha = 1f,
    )
}

/** Luminansi relatif WCAG (0f hitam .. 1f putih) untuk satu warna Compose. */
private fun Color.wcagLuminance(): Float {
    fun lin(v: Float): Double = if (v <= 0.03928f) (v / 12.92f).toDouble() else ((v + 0.055f) / 1.055f).toDouble().pow(2.4)
    return (0.2126 * lin(red) + 0.7152 * lin(green) + 0.1142 * lin(blue)).toFloat()
}

/** Gelapkan/terangkan warna ke arah hitam/putih agar kontrasnya aman (>= 3.0 vs sisi lawannya). */
private fun Color.ensureContrastAgainst(onOther: Color, darkText: Boolean): Color {
    var c = this
    // Terapkan maksimum 24 langkah kecil; berhenti begitu kontras tercapai.
    repeat(24) {
        val l1 = c.wcagLuminance().toDouble().let { v -> if (v < 0.0031308) 12.92 * v else 1.055 * v.pow(1.0 / 2.4) - 0.055 }
        val l2 = onOther.wcagLuminance().toDouble()
        val hi = maxOf(l1, l2); val lo = minOf(l1, l2)
        val ratio = (hi + 0.05) / (lo + 0.05)
        if (ratio >= 3.0) return c
        c = if (darkText) c.blended(Color.Black, 0.12f) else c.blended(Color.White, 0.12f)
    }
    return c
}

/**
 * Tema minimalis Material You:
 * 1) warna hasil ekstraksi background (bila ada) — paling menyatu dan
 *    sisi gelap/terangnya MENGIKUTI luminansi background aktif,
 * 2) dynamic color bawaan Android 12+ (sisi mengikuti tema sistem),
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
            // Sisi gelap/terang mengikuti background, BUKAN tema sistem:
            // background terang -> UI terang (teks gelap), dan sebaliknya.
            // Pakai luminansi rata-rata; dominan dipakai bila rata-rata tak ada.
            val bgLum = extracted.meanLuminance ?: extracted.dominantLuminance ?: d.wcagLuminance()
            val effectiveDark = bgLum < 0.20f
            // Permukaan netral di-tint warna dominan agar menyatu dengan
            // background, tapi tetap pekat (alpha ~1) supaya teks solid kontras.
            if (effectiveDark) {
                val surf = Color(0xFF272F38).blended(d, 0.12f).copy(alpha = 0.97f)
                val surfVar = Color(0xFF39434F).blended(d, 0.14f).copy(alpha = 0.97f)
                darkColorScheme(
                    primary = d.ensureContrastAgainst(Color.White, darkText = false),
                    onPrimary = extracted.onDominant ?: Color.Black,
                    secondary = sec.ensureContrastAgainst(Color.White, darkText = false),
                    background = Color(0xFF232A31).blended(d, 0.08f).copy(alpha = 0.90f),
                    onBackground = Color.White,
                    surface = surf,
                    onSurface = Color.White,
                    surfaceVariant = surfVar,
                    onSurfaceVariant = Color(0xFFE9EEF6),
                    outline = Color(0xFFC3CEDA),
                    outlineVariant = Color(0xFF98A6B8),
                    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
                    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
                    primaryContainer = surfVar, onPrimaryContainer = Color.White,
                    secondaryContainer = surfVar, onSecondaryContainer = Color.White,
                )
            } else {
                val surf = Color.White.blended(d, 0.05f).copy(alpha = 0.98f)
                val surfVar = Color(0xFFE9EEF3).blended(d, 0.10f).copy(alpha = 0.98f)
                val onSurf = Color(0xFF0B0F14)
                lightColorScheme(
                    primary = d.ensureContrastAgainst(onSurf, darkText = true),
                    onPrimary = extracted.onDominant ?: Color.White,
                    secondary = sec.ensureContrastAgainst(onSurf, darkText = true),
                    background = Color(0xFFF6F8FB).blended(d, 0.06f).copy(alpha = 0.88f),
                    onBackground = onSurf,
                    surface = surf,
                    onSurface = onSurf,
                    surfaceVariant = surfVar,
                    onSurfaceVariant = Color(0xFF1E2A38),
                    outline = Color(0xFF3D526B),
                    outlineVariant = Color(0xFF667C94),
                    error = Color(0xFFB3261E), onError = Color.White,
                    errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
                    primaryContainer = surfVar, onPrimaryContainer = onSurf,
                    secondaryContainer = surfVar, onSecondaryContainer = onSurf,
                )
            }
        }
        useSystemDynamic && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S ->
            // Dynamic color bawaan cenderung pucat — paksa kontras teks permukaannya.
            (if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).let { dyn ->
                if (darkTheme) dyn.copy(
                    background = Color(0xFF232A31).copy(alpha = 0.90f),
                    onBackground = Color.White, onSurface = Color.White,
                    onSurfaceVariant = Color(0xFFE9EEF6),
                    surface = Color(0xFF272F38).copy(alpha = 0.97f),
                    surfaceVariant = Color(0xFF39434F).copy(alpha = 0.97f),
                    outline = dyn.outline.copy(alpha = 1f),
                    outlineVariant = dyn.outlineVariant.copy(alpha = 1f),
                    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
                ) else dyn.copy(
                    background = dyn.background.copy(alpha = 0.88f),
                    onBackground = Color(0xFF0B0F14), onSurface = Color(0xFF0B0F14),
                    onSurfaceVariant = Color(0xFF1E2A38),
                    surface = dyn.surface.copy(alpha = 0.98f),
                    surfaceVariant = dyn.surfaceVariant.copy(alpha = 0.98f),
                    outlineVariant = dyn.outlineVariant.copy(alpha = 1f),
                    errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
                )
            }
        else -> if (darkTheme) AxelFallbackDark else AxelFallbackLight
    }
    MaterialTheme(colorScheme = base, content = content)
}
