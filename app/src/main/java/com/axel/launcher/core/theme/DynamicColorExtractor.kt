package com.axel.launcher.core.theme

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import androidx.palette.graphics.Palette
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Warna aksen yang diekstrak dari background aktif. Immutable, aman di StateFlow. */
data class ExtractedPalette(
    val dominant: Color? = null,
    val vibrant: Color? = null,
    val muted: Color? = null,
    val onDominant: Color? = null,
    /**
     * Luminansi relatif rata-rata seluruh background (0f hitam .. 1f putih,
     * skala WCAG) dan dominan. Dipakai AxelTheme untuk memilih sisi
     * gelap/terang UI supaya kontras teks selalu mengikuti background.
     */
    val meanLuminance: Float? = null,
    val dominantLuminance: Float? = null,
)

/**
 * Ekstraksi warna dominan dari gambar / frame video untuk Material You.
 * Selalu dipanggil di background thread; bitmap PERTAMA di-downscale agar
 * tidak menahan heap besar. Tidak menyimpan Context/Bitmap di singleton.
 */
object DynamicColorExtractor {

    private const val MAX_DIMEN = 112 // px sisi terpanjang untuk sampling Palette

    suspend fun extract(
        source: Bitmap,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): ExtractedPalette = withContext(dispatcher) {
        val scaled = if (maxOf(source.width, source.height) > MAX_DIMEN) {
            val scale = MAX_DIMEN.toFloat() / maxOf(source.width, source.height)
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else source
        try {
            val palette = Palette.from(scaled).maximumColorCount(16).generate()
            fun ColorInt(c: Int?) = c?.let { Color(it) }
            val dominant = palette.dominantSwatch
            // Luminansi rata-rata dari bitmap sampel (sudah kecil) — bukan
            // hanya warna dominan, agar background terang/gelap campur tetap
            // menentukan sisi kontras UI dengan benar.
            var lumSum = 0.0; var lumCount = 0
            for (y in 0 until scaled.height) {
                for (x in 0 until scaled.width) {
                    lumSum += relativeLuminance(scaled.getPixel(x, y)); lumCount++
                }
            }
            val meanLum = if (lumCount > 0) (lumSum / lumCount).toFloat() else null
            ExtractedPalette(
                dominant = ColorInt(dominant?.rgb),
                vibrant = ColorInt(palette.vibrantSwatch?.rgb),
                muted = ColorInt(palette.mutedSwatch?.rgb),
                onDominant = dominant?.let { Color(if (isDark(it.rgb)) AndroidColor.WHITE else AndroidColor.BLACK) },
                meanLuminance = meanLum,
                dominantLuminance = dominant?.let { relativeLuminance(it.rgb) },
            )
        } catch (_: Exception) {
            ExtractedPalette() // background aneh/corrupt tidak boleh crash UI
        } finally {
            if (scaled !== source) scaled.recycle() // lepas bitmap salinan segera
        }
    }

    /** Luminansi relatif WCAG (0f..1f) dari satu piksel ARGB. */
    private fun relativeLuminance(rgb: Int): Float {
        fun lin(c: Int): Double {
            val v = c / 255.0
            return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        return (0.2126 * lin(AndroidColor.red(rgb)) +
            0.7152 * lin(AndroidColor.green(rgb)) +
            0.1142 * lin(AndroidColor.blue(rgb))).toFloat()
    }

    private fun isDark(rgb: Int): Boolean {
        val lum = 0.299 * AndroidColor.red(rgb) + 0.587 * AndroidColor.green(rgb) + 0.114 * AndroidColor.blue(rgb)
        return lum < 128
    }
}
