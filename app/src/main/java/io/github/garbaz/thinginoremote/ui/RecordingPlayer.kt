package io.github.garbaz.thinginoremote.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import io.github.garbaz.thinginoremote.AppLog
import io.github.garbaz.thinginoremote.CameraApi
import io.github.garbaz.thinginoremote.CameraController
import io.github.garbaz.thinginoremote.CameraDataSource
import io.github.garbaz.thinginoremote.Recording
import io.github.garbaz.thinginoremote.RecordingExtractor
import io.github.garbaz.thinginoremote.lengthsMs
import java.io.IOException
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Plays [recordings] from the camera full screen, from [first] on, one after the other in the order of time.
 * A recording of several clips has one time bar.
 */
@OptIn(UnstableApi::class)
@Composable
fun RecordingPlayer(
    vm: CameraController, recordings: List<Recording>, first: Recording, snackbar: SnackbarHostState, onClose: () -> Unit,
) {
    val context = LocalContext.current
    val api = vm.api ?: return
    BackHandler(onBack = onClose)
    // The list may still grow behind the player, which keeps what it started with.
    val all = remember { recordings }
    var index by remember { mutableIntStateOf(all.indexOfFirst { it.key == first.key }.coerceAtLeast(0)) }
    var position by remember { mutableLongStateOf(0) }
    val player = remember(decoderFailed) {
        ExoPlayer.Builder(context, DefaultRenderersFactory(context).withFallback()).build().apply {
            setMediaSources(all.map { source(api, it) }, index, position)
            addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    index = currentMediaItemIndex
                }

                override fun onPlayerError(error: PlaybackException) {
                    AppLog.warn("Playback", error, trace = false)
                    if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED && !decoderFailed) {
                        // Goes on from here with another decoder.
                        index = currentMediaItemIndex
                        position = currentPosition
                        decoderFailed = true
                        return
                    }
                    vm.message = "Playback: ${(error.cause as? IOException)?.let(vm::describe) ?: error.errorCodeName}"
                }
            })
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { PlayerView(it) }, update = { it.player = player }, modifier = Modifier.fillMaxSize())
        Row(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RoundIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = onClose)
            all.getOrNull(index)?.let {
                OneLine(
                    it.start?.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)) ?: it.first.name,
                    Modifier.clip(RoundedCornerShape(8.dp)).background(Scrim).padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                )
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing))
    }
}

@OptIn(UnstableApi::class)
private fun source(api: CameraApi, recording: Recording): MediaSource {
    val factory = ProgressiveMediaSource.Factory(CameraDataSource.Factory(api.http), RecordingExtractor.factory)
    val clips = recording.clips.map { factory.createMediaSource(MediaItem.fromUri(Uri.parse("http://${api.http.host}${api.filePath(it.path)}"))) }
    if (clips.size == 1) return clips.single()
    // The exact lengths are only known once a clip is opened; until then the time bar goes by these.
    val lengths = recording.lengthsMs()
    val msPerByte = lengths.filterNotNull().sum().toDouble() / recording.clips.zip(lengths).sumOf { (clip, ms) -> if (ms == null) 0 else clip.size }.coerceAtLeast(1)
    return ConcatenatingMediaSource2.Builder().apply {
        clips.forEachIndexed { i, clip -> add(clip, lengths[i] ?: (recording.clips[i].size * msPerByte).toLong().coerceAtLeast(1)) }
    }.build()
}
