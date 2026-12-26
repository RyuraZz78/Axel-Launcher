package com.axel.launcher.core.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Mengambil Bitmap kecil dari background aktif untuk ekstraksi warna:
 * - Gambar: decode dibatasi (inSampleSize) — tidak pernah full-res ke heap.
 * - Video: frame pertama via MediaMetadataRetriever.getScaledFrameAtTime
 *   (API 27+) atau getFrameAtTime sebagai fallback.
 * Hasilnya diteruskan ke DynamicColorExtractor (yang mengecilkan lagi ke 112px).
 */
object BackgroundPaletteReader {

    suspend fun readSampleBitmap(
        context: Context,
        uri: Uri,
        isVideo: Boolean,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): Bitmap? = withContext(dispatcher) {
        runCatching {
            if (isVideo) readVideoFrame(context, uri) else readImage(context, uri)
        }.getOrNull()
    }

    private fun readImage(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        // Pass 1: ukuran saja.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        // Pass 2: decode dengan sampling agar sisi terpanjang ~360px.
        var sample = 1
        var w = bounds.outWidth; var h = bounds.outHeight
        while (maxOf(w, h) > 360) { sample *= 2; w /= 2; h /= 2 }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun readVideoFrame(context: Context, uri: Uri): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    360, 360,
                )
            } else {
                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        } finally {
            runCatching { retriever.release() }
        }
    }
}
