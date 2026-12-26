package com.axel.launcher.feature.touchcontrol

import android.content.Context
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Penyimpanan pengaturan kontrol sentuh di SharedPreferences "axel_touch":
 * tema (warna), tata letak tiap tombol (posisi hasil geser, ukuran, opacity),
 * dan daftar tombol yang ditampilkan. Tata letak disimpan sebagai JSON
 * sehingga posisi kustom pengguna bertahan antar sesi dan dipakai di game.
 */
object ControlPrefs {
    private const val PREFS = "axel_touch"
    private const val KEY_THEME_ID = "themeId"
    private const val KEY_LAYOUTS = "layoutsJson"
    private const val KEY_FEATURES = "features"
    private val json = Json { ignoreUnknownKeys = true }

    fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadTheme(context: Context): OverlayTheme {
        val p = prefs(context)
        val id = p.getString(KEY_THEME_ID, "minimal") ?: "minimal"
        val base = OverlayTheme.byId(id)
        val layoutJson = p.getString(KEY_LAYOUTS, null)
        val layouts: List<ControlButtonLayout>? = layoutJson?.let {
            runCatching { json.decodeFromString<List<ControlButtonLayout>>(it) }.getOrNull()
        }
        if (layouts.isNullOrEmpty()) return base
        // Pastikan fitur baru (mis. tombol tambahan) tetap punya layout default.
        val merged = layouts + base.layouts.filter { d -> layouts.none { it.feature == d.feature } }
        return base.copy(layouts = merged)
    }

    fun saveTheme(context: Context, theme: OverlayTheme) {
        prefs(context).edit()
            .putString(KEY_THEME_ID, theme.id)
            .putString(KEY_LAYOUTS, json.encodeToString(theme.layouts))
            .apply()
    }

    fun loadFeatures(context: Context): Set<OverlayFeature> {
        val saved = prefs(context).getStringSet(KEY_FEATURES, null) ?: return OverlayFeature.defaultVisible
        return OverlayFeature.entries.filter { it.name in saved }.toSet()
    }

    fun saveFeatures(context: Context, features: Set<OverlayFeature>) {
        prefs(context).edit()
            .putStringSet(KEY_FEATURES, features.map { it.name }.toSet())
            .apply()
    }
}
