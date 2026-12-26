package com.axel.launcher.feature.settings

import android.content.Context
import java.io.File

/** Satu pilihan renderer grafis untuk peluncuran game. */
data class RendererOption(
    val id: String,
    val label: String,
    val description: String,
    val experimental: Boolean = false,
)

/**
 * Pengaturan peluncuran global (disimpan di SharedPreferences "axel_settings"):
 * resolusi jendela game, batas FPS, dan renderer. Dibaca saat game diluncurkan.
 */
data class LaunchSettings(
    val windowWidth: Int = 1280,
    val windowHeight: Int = 720,
    /** 0 = tak terbatas (ditulis 260 ke options.txt). */
    val fpsLimit: Int = 0,
    /** id dari [GameSettings.renderers]. */
    val renderer: String = "opengles3",
)

object GameSettings {
    const val PREFS = "axel_settings"
    private const val KEY_W = "windowWidth"
    private const val KEY_H = "windowHeight"
    private const val KEY_FPS = "fpsLimit"
    private const val KEY_RENDERER = "renderer"

    val renderers: List<RendererOption> = listOf(
        RendererOption(
            "opengles3", "OpenGL ES 3 (GL4ES)",
            "Renderer default. Kompatibilitas paling luas untuk Minecraft Java di Android.",
        ),
        RendererOption(
            "opengles2", "OpenGL ES 2 (GL4ES)",
            "Lebih ringan untuk GPU lama; fitur grafis modern terbatas.",
        ),
        RendererOption(
            "vulkan", "Vulkan / Zink (eksperimental)",
            "Butuh driver Vulkan perangkat dan library Zink yang belum dibundel - bisa gagal di banyak HP.",
            experimental = true,
        ),
    )

    val fpsOptions: List<Int> = listOf(30, 60, 90, 120, 144, 240, 0)

    val resolutionPresets: List<Pair<Int, Int>> = listOf(
        854 to 480, 1280 to 720, 1600 to 900, 1920 to 1080, 2560 to 1440,
    )

    fun fpsLabel(fps: Int): String = if (fps <= 0) "Tak terbatas" else "$fps FPS"

    fun load(context: Context): LaunchSettings {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return LaunchSettings(
            windowWidth = p.getInt(KEY_W, 1280).coerceIn(320, 3840),
            windowHeight = p.getInt(KEY_H, 720).coerceIn(240, 2160),
            fpsLimit = p.getInt(KEY_FPS, 0).coerceIn(0, 1000),
            renderer = p.getString(KEY_RENDERER, "opengles3") ?: "opengles3",
        )
    }

    fun save(context: Context, settings: LaunchSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_W, settings.windowWidth.coerceIn(320, 3840))
            .putInt(KEY_H, settings.windowHeight.coerceIn(240, 2160))
            .putInt(KEY_FPS, settings.fpsLimit.coerceIn(0, 1000))
            .putString(KEY_RENDERER, settings.renderer)
            .apply()
    }

    fun rendererById(id: String): RendererOption =
        renderers.firstOrNull { it.id == id } ?: renderers.first()

    /**
     * Tulis batas FPS ke options.txt instance (kunci resmi maxFps;
     * 260 = tak terbatas). Key lain tidak diubah.
     */
    fun applyFpsLimit(gameDir: File, fpsLimit: Int) {
        runCatching {
            val options = File(gameDir, "options.txt")
            val lines = if (options.exists()) options.readLines() else emptyList()
            val value = if (fpsLimit <= 0) 260 else fpsLimit
            var replaced = false
            val out = mutableListOf<String>()
            for (line in lines) {
                if (line.startsWith("maxFps:")) {
                    out.add("maxFps:$value")
                    replaced = true
                } else if (line.startsWith("framerateLimit:")) {
                    // sisa key lama Axel - buang agar tidak membingungkan
                } else {
                    out.add(line)
                }
            }
            if (!replaced) out.add("maxFps:$value")
            gameDir.mkdirs()
            val tmp = File(gameDir, "options.txt.tmp")
            tmp.writeText(out.joinToString("\n") + "\n")
            if (!tmp.renameTo(options)) {
                tmp.copyTo(options, overwrite = true)
                tmp.delete()
            }
        }
    }
}
