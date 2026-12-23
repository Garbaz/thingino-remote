package io.github.garbaz.thinginoremote.ui

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.garbaz.thinginoremote.AppLog
import io.github.garbaz.thinginoremote.LiveRenderersFactory
import kotlinx.coroutines.delay

/** As much video as evens out how irregularly it arrives. */
private const val LIVE_BUFFER_MS = 150

/** The phone's own decoder failed while playing: from then on, until the app ends, its software one is used. */
var decoderFailed by mutableStateOf(false)

/** For a decoder that does not even start, the next one is tried; one that fails later is [decoderFailed]. */
@OptIn(UnstableApi::class)
fun DefaultRenderersFactory.withFallback(): DefaultRenderersFactory {
    if (decoderFailed) setMediaCodecSelector(MediaCodecSelector.PREFER_SOFTWARE)
    return setEnableDecoderFallback(true)
}

/** After this long without new pictures, the stream is asked for again: a streamer that ends may leave it silent. */
private const val STALLED_MS = 6_000

/** Failed attempts in a row after which the preview says so; the first may meet a streamer that is starting. */
private const val PATIENCE = 3

/**
 * The camera's substream over RTSP, with as little buffering as plays smoothly. A spinner turns until there
 * is a picture, if one is [expected]: also before the [uri] is known.
 */
@OptIn(UnstableApi::class)
@Composable
fun LivePreview(uri: Uri?, expected: Boolean, sound: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var failures by remember(uri) { mutableIntStateOf(0) }
    val player = remember(uri, sound, decoderFailed) {
        uri ?: return@remember null
        ExoPlayer.Builder(context, LiveRenderersFactory(context).withFallback())
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(300, 1000, 100, 100).build())
            .build().apply {
                // Muted, the sound is not even fetched.
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !sound).build()
                // TCP: no lost packets and no firewall trouble on the way back from the camera.
                // An address the camera reports may be one Media3 does not take.
                try {
                    setMediaSource(
                        RtspMediaSource.Factory().setForceUseRtpTcp(true).createMediaSource(MediaItem.fromUri(uri)),
                    )
                    playWhenReady = true
                    prepare()
                } catch (e: RuntimeException) {
                    AppLog.warn("Preview", e)
                    error = "bad address"
                    failures = PATIENCE
                }
            }
    }
    var playing by remember(player) { mutableStateOf(false) }
    var picture by remember(player) { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onRenderedFirstFrame() {
                picture = true
                error = null
                failures = 0
            }

            override fun onPlayerError(e: PlaybackException) {
                picture = false
                error = e.errorCodeName
                failures++
                if (e.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED) decoderFailed = true
                AppLog.warn("Preview", e, trace = false)
            }
        }
        player?.addListener(listener)
        onDispose {
            player?.removeListener(listener)
            player?.release()
        }
    }
    // What arrives late, as after a gap in the Wi-Fi, would stay late: play faster until it is caught up.
    LaunchedEffect(player) {
        // Sound would betray small corrections, so it is left alone until it is clearly late.
        val tolerated = if (sound) 250 else 0
        var catchingUp = false
        var waited = 0
        while (player != null) {
            // After an error it is up to the retry below.
            val waiting = player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_ENDED
            waited = if (waiting) waited + 100 else 0
            if (waited >= STALLED_MS) {
                waited = 0
                player.stop()
                player.prepare()
            }
            val late = player.totalBufferedDuration - LIVE_BUFFER_MS
            catchingUp = late > if (catchingUp) 0 else tolerated
            player.setPlaybackSpeed(if (catchingUp) (1 + late / 250f).coerceAtMost(4f) else 1f)
            delay(100)
        }
    }
    // The stream drops when the camera restarts its streamer; keep trying.
    LaunchedEffect(failures, player) {
        if (failures > 0) {
            delay(3000)
            player?.prepare()
        }
    }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        if (player != null) {
            AndroidView(
                factory = {
                    PlayerView(it).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                    }
                },
                update = { it.player = player },
                modifier = Modifier.fillMaxSize(),
            )
        }
        when {
            !expected -> Unit
            uri != null && (failures >= PATIENCE || player == null) ->
                Icon(Icons.Default.Warning, contentDescription = "No picture: $error", tint = Color.Gray)
            !playing || !picture -> CircularProgressIndicator(color = Color.White)
        }
    }
}
