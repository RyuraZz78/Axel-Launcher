package com.axel.launcher.feature.background

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
/**
 * Penyimpanan pilihan background pengguna (gambar/video) — URI disimpan
 * di SharedPreferences bersama izin baca persisten (takePersistableUriPermission),
 * supaya background tetap ada setelah aplikasi ditutup.
 * TIDAK menyimpan Context/Activity: hanya applicationContext & prefs.
 */
class BackgroundSettings(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("axel_background", Context.MODE_PRIVATE)

    /** State Compose: perubahan langsung memperbarui UI tanpa reload. */
    var source by mutableStateOf<BackgroundSource?>(loadInitial())
        private set

    private fun loadInitial(): BackgroundSource? {
        val uriStr = prefs.getString(KEY_URI, null) ?: return null
        val type = prefs.getString(KEY_TYPE, null) ?: return null
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return null
        return if (type == "video") BackgroundSource.Video(uri) else BackgroundSource.Image(uri)
    }

    // Nama sengaja BUKAN setSource: bentrok dengan JVM setter properti `source` (platform declaration clash).
    fun updateSource(newSource: BackgroundSource?) {
        source = newSource
        if (newSource == null) {
            prefs.edit().remove(KEY_URI).remove(KEY_TYPE).apply()
            return
        }
        val uri = when (newSource) {
            is BackgroundSource.Image -> newSource.uri
            is BackgroundSource.Video -> newSource.uri
        }
        // Izin persisten: tanpa ini URI dari picker hanya berlaku sesi ini.
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        prefs.edit().putString(KEY_URI, uri.toString())
            .putString(KEY_TYPE, if (newSource is BackgroundSource.Video) "video" else "image")
            .apply()
    }

    companion object {
        private const val KEY_URI = "bg_uri"
        private const val KEY_TYPE = "bg_type"
    }
}
