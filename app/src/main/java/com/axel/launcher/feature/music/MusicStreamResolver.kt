package com.axel.launcher.feature.music

/**
 * Resolusi stream audio YouTube Music — MODULAR & BISA DIGANTI.
 *
 * Interface ini sengaja dipisah dari player supaya perubahan endpoint
 * YouTube (yang sering terjadi, plus bot-detection & risiko ToS) cukup
 * diganti di satu file, tanpa menyentuh UI/player sama sekali.
 *
 * CATATAN KEJUJURAN: repo ini TIDAK menyertakan extractor YouTube yang
 * berfungsi. Implementasi konkret adalah stub yang melempar
 * UnsupportedOperationException dengan pesan jelas — silakan isi dengan
 * resolver milik Anda sendiri yang mematuhi Ketentuan Layanan YouTube,
 * atau sumber audio legal lain (mis. koleksi lokal pengguna).
 * JANGAN hardcode URL stream: URL CDN YouTube kedaluwarsa dalam hitungan jam.
 */
interface MusicStreamResolver {
    /** Mengembalikan URL stream audio-only (tanpa memuat video). */
    suspend fun resolveAudioStream(trackIdOrQuery: String): String
    /** Judul & durasi bila diketahui resolver (untuk UI minimal). */
    suspend fun metadata(trackIdOrQuery: String): TrackMetadata?
}

data class TrackMetadata(val title: String, val artist: String? = null, val durationMs: Long? = null)

class StubMusicStreamResolver : MusicStreamResolver {
    override suspend fun resolveAudioStream(trackIdOrQuery: String): String =
        throw UnsupportedOperationException(
            "MusicStreamResolver belum diimplementasikan. Isi dengan extractor " +
            "YouTube Music Anda sendiri (perhatikan ToS YouTube) atau sumber audio lokal.")

    override suspend fun metadata(trackIdOrQuery: String): TrackMetadata? =
        TrackMetadata(title = trackIdOrQuery)
}
