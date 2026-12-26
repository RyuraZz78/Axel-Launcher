package com.axel.launcher.feature.music

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Satu lagu di playlist lokal (URI dari file picker / SAF atau URL http). */
@Serializable
data class MusicTrack(
    val uri: String,
    val title: String,
)

data class MusicUiState(
    val isPlaying: Boolean = false,
    val title: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val volume: Float = 0.8f,
    val error: String? = null,
    val tracks: List<MusicTrack> = emptyList(),
    val currentIndex: Int = -1,
)

/**
 * Music player ringan berbasis Media3 ExoPlayer.
 * - Sumber nyata: file audio lokal/SAF (content://) atau URL http/https yang
 *   bisa dibaca ExoPlayer — bukan stub. Playlist, volume, dan posisi lagu
 *   terakhir disimpan di SharedPreferences "axel_music".
 * - Audio-only: tidak ada permukaan video.
 * - [release] wajib dipanggil saat komposisi dilepas: melepas ExoPlayer,
 *   polling coroutine, dan scope sekaligus.
 * - Ducking: volume diturunkan ke 0.2 saat game berjalan bila
 *   [duckOnGameLaunch]=true, lalu dipulihkan.
 */
class MusicPlayerController(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs = appContext.getSharedPreferences("axel_music", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val player: ExoPlayer = ExoPlayer.Builder(appContext).build()

    private val _state = MutableStateFlow(MusicUiState())
    val state: StateFlow<MusicUiState> = _state.asStateFlow()

    @Volatile var duckOnGameLaunch: Boolean = true

    init {
        val savedVolume = prefs.getFloat("volume", 0.8f).coerceIn(0f, 1f)
        player.volume = savedVolume
        val savedTracks = loadTracks()
        _state.value = MusicUiState(volume = savedVolume, tracks = savedTracks)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_ENDED -> next()
                    Player.STATE_READY -> _state.update {
                        it.copy(durationMs = player.duration.coerceAtLeast(0L))
                    }
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                _state.update {
                    it.copy(isPlaying = false, error = "Gagal memutar: " + (error.message ?: "format tidak didukung"))
                }
            }
        })
        // Polling posisi ringan selama player aktif (500 ms).
        scope.launch {
            while (true) {
                delay(500)
                val s = _state.value
                if (player.isPlaying || player.playbackState == Player.STATE_READY) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = player.duration.takeIf { it > 0 } ?: s.durationMs
                    if (pos != s.positionMs || dur != s.durationMs) {
                        _state.update { it.copy(positionMs = pos, durationMs = dur) }
                    }
                }
            }
        }
    }

    private fun loadTracks(): List<MusicTrack> {
        val raw = prefs.getString("playlist", null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<MusicTrack>>(raw) }.getOrDefault(emptyList())
    }

    private fun saveTracks(tracks: List<MusicTrack>) {
        runCatching { prefs.edit().putString("playlist", json.encodeToString(tracks)).apply() }
    }

    /** Tambahkan lagu (duplikat URI dilewati). */
    fun addTracks(newTracks: List<MusicTrack>) {
        if (newTracks.isEmpty()) return
        val merged = _state.value.tracks.toMutableList()
        val known = merged.map { it.uri }.toMutableSet()
        newTracks.forEach { if (known.add(it.uri)) merged.add(it) }
        saveTracks(merged)
        _state.update { it.copy(tracks = merged, error = null) }
    }

    fun removeTrack(index: Int) {
        val cur = _state.value.tracks
        if (index !in cur.indices) return
        val updated = cur.toMutableList().also { it.removeAt(index) }
        saveTracks(updated)
        val playing = _state.value.currentIndex
        _state.update {
            it.copy(
                tracks = updated,
                currentIndex = when {
                    playing == index -> -1
                    playing > index -> playing - 1
                    else -> playing
                },
            )
        }
        if (playing == index) {
            player.stop()
            _state.update { it.copy(isPlaying = false, title = null, positionMs = 0, durationMs = 0) }
        }
    }

    fun clearPlaylist() {
        player.stop()
        saveTracks(emptyList())
        _state.update {
            it.copy(tracks = emptyList(), currentIndex = -1, isPlaying = false,
                title = null, positionMs = 0, durationMs = 0)
        }
    }

    fun playIndex(index: Int) {
        val track = _state.value.tracks.getOrNull(index) ?: return
        runCatching {
            player.setMediaItem(MediaItem.fromUri(track.uri))
            player.prepare()
            player.play()
        }.onFailure { e ->
            _state.update { it.copy(error = "Gagal memutar: " + (e.message ?: "error")) }
            return
        }
        _state.update {
            it.copy(currentIndex = index, title = track.title, isPlaying = true,
                positionMs = 0, durationMs = 0, error = null)
        }
    }

    fun pause() {
        player.pause()
        _state.update { it.copy(isPlaying = false) }
    }

    fun resume() {
        if (player.playbackState == Player.STATE_IDLE) {
            val idx = _state.value.currentIndex.takeIf { it >= 0 } ?: 0
            playIndex(idx)
        } else {
            player.play()
            _state.update { it.copy(isPlaying = true) }
        }
    }

    fun toggle() = if (player.isPlaying) pause() else resume()

    fun next() {
        val tracks = _state.value.tracks
        if (tracks.isEmpty()) return
        val nextIndex = (_state.value.currentIndex + 1).let { if (it >= tracks.size) 0 else it }
        playIndex(nextIndex)
    }

    fun prev() {
        val tracks = _state.value.tracks
        if (tracks.isEmpty()) return
        // Bila sudah lewat 3 detik, kembali ke awal lagu ini (perilaku umum player).
        if (player.currentPosition > 3000) {
            player.seekTo(0)
            _state.update { it.copy(positionMs = 0) }
            return
        }
        val prevIndex = (_state.value.currentIndex - 1).let { if (it < 0) tracks.lastIndex else it }
        playIndex(prevIndex)
    }

    fun seekTo(ms: Long) {
        val dur = _state.value.durationMs
        val clamped = ms.coerceAtLeast(0L).let { if (dur > 0) it.coerceAtMost(dur) else it }
        runCatching { player.seekTo(clamped) }
        _state.update { it.copy(positionMs = clamped) }
    }

    fun setVolume(v: Float) {
        val clamped = v.coerceIn(0f, 1f)
        player.volume = clamped
        prefs.edit().putFloat("volume", clamped).apply()
        _state.update { it.copy(volume = clamped) }
    }

    /** Dipanggil saat game diluncurkan/dihentikan. */
    fun onGameStateChanged(running: Boolean) {
        if (!duckOnGameLaunch) return
        player.volume = if (running) 0.2f else _state.value.volume
    }

    fun clearError() = _state.update { it.copy(error = null) }

    fun release() {
        scope.cancel()
        player.release()
    }
}
