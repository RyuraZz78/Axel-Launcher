package com.axel.launcher.feature.background

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.axel.launcher.core.perf.PerfTuning

/** Sumber background: gambar atau video pendek looped. */
sealed interface BackgroundSource {
    data class Image(val uri: Uri) : BackgroundSource
    data class Video(val uri: Uri) : BackgroundSource
}

/**
 * Background dinamis hemat baterai:
 * - Gambar: Coil dengan ukuran target = lebar tuning (Potato: maks 720px),
 *   bukan resolusi asli file.
 * - Video: ExoPlayer loop+mute. PAUSE otomatis saat lifecycle ON_STOP,
 *   saat game berjalan ([gameRunning]=true), dan player di-release penuh
 *   lewat DisposableEffect saat composable keluar dari komposisi.
 * - Tidak ada Context yang disimpan di singleton; player lokal per layar.
 */
@Composable
fun DynamicBackground(
    source: BackgroundSource,
    tuning: PerfTuning,
    gameRunning: Boolean = false,
    onFirstFrame: (ImageBitmap?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var paused by remember(source, gameRunning) { mutableStateOf(gameRunning) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_PAUSE -> paused = true
                Lifecycle.Event.ON_RESUME -> paused = gameRunning
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(modifier.fillMaxSize()) {
        when (source) {
            is BackgroundSource.Image -> {
                val targetW = tuning.backgroundMaxWidthPx
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(source.uri)
                        .size(targetW ?: Int.MAX_VALUE, Int.MAX_VALUE) // Coil downscale sesuai target
                        .crossfade(300)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            is BackgroundSource.Video -> {
                val exo = remember(source.uri) {
                    ExoPlayer.Builder(context).build().apply {
                        setMediaItem(MediaItem.fromUri(source.uri))
                        repeatMode = Player.REPEAT_MODE_ALL
                        volume = 0f // mute default — hemat & tidak mengganggu musik
                        prepare()
                    }
                }
                DisposableEffect(exo, paused) {
                    if (paused) exo.pause() else exo.play()
                    onDispose { }
                }
                // Rilis WAJIB: tanpa ini, decoder video bocor dari memori native.
                DisposableEffect(exo) { onDispose { exo.release() } }

                AndroidView(
                    factory = { ctx -> PlayerView(ctx).apply {
                        player = exo; useController = false; resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** Helper kecil untuk pemanggil: konversi frame Bitmap -> ImageBitmap untuk Palette. */
fun androidBitmapToImageBitmap(b: android.graphics.Bitmap): ImageBitmap = b.asImageBitmap()
