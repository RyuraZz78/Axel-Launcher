package com.axel.launcher.core.optimal

import com.axel.launcher.feature.instance.LoaderType
import com.axel.launcher.feature.modrinth.ModrinthClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Hasil pemeriksaan satu mod untuk satu instance. */
data class ModCheck(
    val modName: String,
    val compatible: Boolean,
    val reason: String,
    val recommended: Boolean = false,
)

/**
 * Mod Optimization Integration (Bagian 8 AOE).
 * Memeriksa nama-nama mod optimasi yang SUDAH terpasang di instance
 * (file JAR di mods/), mendeteksi konflik yang dikenal, dan — atas
 * permintaan eksplisit pengguna — mencari kandidat di Modrinth.
 *
 * Prinsip keras: TIDAK PERNAH memasang mod tanpa persetujuan pengguna.
 * Engine ini hanya membaca & merekomendasikan; unduhan tetap lewat
 * DownloadQueue biasa setelah pengguna menekan tombol.
 */
class ModCompatibilityEngine(
    private val client: ModrinthClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    companion object {
        // Slug Modrinth untuk mod-mi optimasi populer (dicari saat diminta saja).
        val OPTIMIZATION_SLUGS = listOf(
            "sodium", "lithium", "ferritecoremod", "immediatelyfast",
            "entityculling", "modernfix", "moreculling", "dynamic-fps",
        )

        // Pasangan yang saling konflik (heuristik berdasarkan nama file JAR).
        val CONFLICT_PAIRS = listOf(
            "sodium" to "embeddium",
            "sodium" to "oculus",
            "lithium" to "c2me", // keduanya menyentuh mesin chunk secara agresif di versi lama
        )
    }

    /** Periksa mod terpasang di instance (tanpa jaringan). */
    suspend fun checkInstalled(modsDir: File): List<ModCheck> = withContext(io) {
        if (!modsDir.exists()) return@withContext emptyList()
        val jars = modsDir.listFiles().orEmpty()
            .filter { it.name.endsWith(".jar") }
            .map { it.name.lowercase() }
        val results = mutableListOf<ModCheck>()
        for (known in listOf("sodium", "lithium", "ferritecore", "immediatelyfast",
            "entityculling", "modernfix", "moreculling", "dynamic fps", "embeddium", "oculus", "c2me")) {
            val hit = jars.firstOrNull { it.contains(known.replace(" ", "")) || it.contains(known) }
            if (hit != null) results += ModCheck(known, true, "Terpasang: $hit", recommended = true)
        }
        for ((a, b) in CONFLICT_PAIRS) {
            val hasA = jars.any { it.contains(a) }
            val hasB = jars.any { it.contains(b) }
            if (hasA && hasB) results += ModCheck(
                "$a + $b", false,
                "Konflik dikenal: $a dan $b bisa saling menimpa. Aktifkan salah satu saja.",
            )
        }
        if (jars.isEmpty()) results += ModCheck(
            "Semua mod optimasi", false,
            "Belum ada mod optimasi terpasang. Lihat rekomendasi untuk melihat kandidat Modrinth.",
        )
        results
    }

    /**
     * Rekomendasi kombinasi berdasarkan loader (query pencarian, BELUM mengunduh).
     * Hasilnya diteruskan ke UI; pengguna yang memutuskan memasangnya.
     */
    fun recommendationsFor(loader: LoaderType, mcVersion: String): List<String> =
        when (loader) {
            LoaderType.FABRIC, LoaderType.QUILT -> listOf(
                "Sodium", "Lithium", "FerriteCore", "ImmediatelyFast",
                "Entity Culling", "ModernFix", "More Culling", "Dynamic FPS",
            )
            LoaderType.FORGE, LoaderType.NEOFORGE -> listOf(
                "Embeddium", "FerriteCore", "ImmediatelyFast", "ModernFix", "More Culling",
            )
            LoaderType.VANILLA -> emptyList() // vanilla: tidak ada loader untuk mod JAR
        }

    /** Cari kandidat mod optimasi di Modrinth untuk versi+loader ini (hanya pencarian). */
    suspend fun searchOptimizations(mcVersion: String, loader: LoaderType): List<String> {
        if (loader == LoaderType.VANILLA) return emptyList()
        val facets = """[["versions:$mcVersion"],["project_type:mod"],["categories:${
            loader.name.lowercase()
        }"]]"""
        return OPTIMIZATION_SLUGS.mapNotNull { slug ->
            runCatching {
                val r = client.searchMods(query = slug, limit = 1, offset = 0, facetsJson = facets)
                r.hits.firstOrNull()?.title
            }.getOrNull()
        }
    }

    /** Apakah sebuah versi mod cocok untuk game version + loader tertentu. */
    fun isVersionCompatible(gameVersions: List<String>, loaders: List<String>,
                            mcVersion: String, loader: LoaderType): Boolean =
        mcVersion in gameVersions &&
            loader.name.lowercase() in loaders.map { it.lowercase() }
}
