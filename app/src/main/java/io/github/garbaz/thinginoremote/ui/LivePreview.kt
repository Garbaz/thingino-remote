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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.garbaz.thinginoremote.AppLog
import io.github.garbaz.thinginoremote.LiveRenderersFactory
import kotlinx.coroutines.delay

/** As much video as evens out how irregularly it arrives. */
private const val LIVE_BUFFER_MS = 150

/** The camera's substream over RTSP, with as little buffering as plays smoothly. */
@OptIn(UnstableApi::class)
@Composable
fun LivePreview(uri: Uri?, sound: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var playing by remember(uri) { mutableStateOf(false) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    val player = remember(uri, sound) {
        uri ?: return@remember null
        // Decoder fallback: if a phone's (or the emulator's) H.264 decoder fails, try the next one.
        ExoPlayer.Builder(context, LiveRenderersFactory(context).setEnableDecoderFallback(true))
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
                }
            }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (isPlaying) error = null
            }

            override fun onPlayerError(e: PlaybackException) {
                error = e.errorCodeName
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
        while (player != null) {
            val late = player.totalBufferedDuration - LIVE_BUFFER_MS
            catchingUp = late > if (catchingUp) 0 else tolerated
            player.setPlaybackSpeed(if (catchingUp) (1 + late / 250f).coerceAtMost(4f) else 1f)
            delay(100)
        }
    }
    // The stream drops when the camera restarts its streamer; keep trying.
    LaunchedEffect(error) {
        if (error != null) {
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
            uri == null -> Unit
            error != null -> Icon(Icons.Default.Warning, contentDescription = "No picture: $error", tint = Color.Gray)
            !playing -> CircularProgressIndicator(color = Color.White)
        }
    }
}
