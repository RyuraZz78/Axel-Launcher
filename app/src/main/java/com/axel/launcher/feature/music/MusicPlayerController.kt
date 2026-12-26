package com.axel.launcher.feature.music

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MusicUiState(
    val isPlaying: Boolean = false,
    val title: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val volume: Float = 0.8f,
    val error: String? = null,
)

/**
 * Kontroler musik ringan berbasis Media3.
 * - Audio-only: tidak pernah memuat track video.
 * - [release] WAJIB dipanggil dari DisposableEffect/onDestroy: melepas
 *   ExoPlayer, MediaSession, dan coroutine scope sekaligus.
 * - Ducking: turunkan volume ke 0.2 saat game berjalan bila
 *   [duckOnGameLaunch]=true, lalu pulihkan — bukan pause paksa.
 * Tidak menyimpan Activity: hanya applicationContext yang diteruskan
 * dari Application (lihat AxelApplication).
 */
class MusicPlayerController(context: Context, private val resolver: MusicStreamResolver) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val player: ExoPlayer = ExoPlayer.Builder(appContext).build()
    private val session: MediaSession = MediaSession.Builder(appContext, player).build()

    private val _state = MutableStateFlow(MusicUiState())
    val state: StateFlow<MusicUiState> = _state.asStateFlow()

    private val queueIds = mutableListOf<String>()
    private var queueIndex = -1
    @Volatile var duckOnGameLaunch: Boolean = true

    fun playQueue(ids: List<String>, startIndex: Int = 0) {
        queueIds.clear(); queueIds.addAll(ids); queueIndex = startIndex
        ids.getOrNull(startIndex)?.let { play(it) }
    }

    fun play(trackIdOrQuery: String) = scope.launch {
        try {
            val url = resolver.resolveAudioStream(trackIdOrQuery)
            val meta = resolver.metadata(trackIdOrQuery)
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare(); player.play()
            _state.value = MusicUiState(isPlaying = true, title = meta?.title ?: trackIdOrQuery,
                durationMs = meta?.durationMs ?: 0, volume = _state.value.volume)
        } catch (e: Exception) {
            _state.value = _state.value.copy(error = e.message, isPlaying = false)
        }
    }

    fun pause() { player.pause(); _state.value = _state.value.copy(isPlaying = false) }
    fun resume() { player.play(); _state.value = _state.value.copy(isPlaying = true) }
    fun toggle() = if (player.isPlaying) pause() else resume()
    fun seekTo(ms: Long) { player.seekTo(ms); _state.value = _state.value.copy(positionMs = ms) }
    fun setVolume(v: Float) {
        val clamped = v.coerceIn(0f, 1f); player.volume = clamped
        _state.value = _state.value.copy(volume = clamped)
    }
    fun next() { if (queueIndex < queueIds.lastIndex) { queueIndex++; play(queueIds[queueIndex]) } }
    fun prev() { if (queueIndex > 0) { queueIndex--; play(queueIds[queueIndex]) } }

    /** Dipanggil saat game diluncurkan/dihentikan. */
    fun onGameStateChanged(running: Boolean) {
        if (!duckOnGameLaunch) return
        player.volume = if (running) 0.2f else _state.value.volume
    }

    fun release() {
        scope.cancel()
        session.release()
        player.release()
    }
}
