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
            ExtractedPalette(
                dominant = ColorInt(dominant?.rgb),
                vibrant = ColorInt(palette.vibrantSwatch?.rgb),
                muted = ColorInt(palette.mutedSwatch?.rgb),
                onDominant = dominant?.let { Color(if (isDark(it.rgb)) AndroidColor.WHITE else AndroidColor.BLACK) },
            )
        } catch (_: Exception) {
            ExtractedPalette() // background aneh/corrupt tidak boleh crash UI
        } finally {
            if (scaled !== source) scaled.recycle() // lepas bitmap salinan segera
        }
    }

    private fun isDark(rgb: Int): Boolean {
        val lum = 0.299 * AndroidColor.red(rgb) + 0.587 * AndroidColor.green(rgb) + 0.114 * AndroidColor.blue(rgb)
        return lum < 128
    }
}
