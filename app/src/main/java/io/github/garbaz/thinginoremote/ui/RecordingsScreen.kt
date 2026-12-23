package io.github.garbaz.thinginoremote.ui

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import io.github.garbaz.thinginoremote.AppLog
import io.github.garbaz.thinginoremote.CameraController
import io.github.garbaz.thinginoremote.CameraDataSource
import io.github.garbaz.thinginoremote.Entry
import io.github.garbaz.thinginoremote.HttpException
import io.github.garbaz.thinginoremote.RecordingExtractor
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * The recordings on the camera's SD card: every file below the recordings folder, grouped by the folder
 * it is in, whatever folders the recorder's file name template makes. A file plays on a tap.
 */
@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecordingsScreen(vm: CameraController, onBack: () -> Unit) {
    var entries by remember { mutableStateOf<List<Entry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var newestFirst by remember { mutableStateOf(vm.settings.newestFirst) }
    var deleting by remember { mutableStateOf<Entry?>(null) }
    var playing by remember { mutableStateOf<Entry?>(null) }
    val scope = rememberCoroutineScope()
    val snackbar = rememberMessages(vm)
    LaunchedEffect(reload) {
        error = null
        try {
            entries = vm.recordings()
        } catch (e: HttpException) {
            // Before the first recording, the camera has not made its folder yet.
            if (e.code == 404) entries = emptyList() else error = vm.describe(e)
        } catch (e: IOException) {
            error = vm.describe(e)
        }
    }

    playing?.let {
        RecordingPlayer(vm, it, snackbar, onClose = { playing = null })
        return
    }

    Page(
        "Recordings",
        onBack,
        snackbar = snackbar,
        actions = {
            IconButton(onClick = { newestFirst = !newestFirst; vm.settings.newestFirst = newestFirst }) {
                Icon(
                    ArrowUpward,
                    contentDescription = if (newestFirst) "Newest first" else "Oldest first",
                    modifier = Modifier.rotate(if (newestFirst) 180f else 0f),
                )
            }
            IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, contentDescription = "Reload") }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val list = entries?.let { if (newestFirst) it.asReversed() else it }
            when {
                error != null -> OneLine(error!!, Modifier.padding(PageMargin), color = MaterialTheme.colorScheme.error)
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                    val byFolder = list.groupBy { it.path.substringBeforeLast('/') }
                    // The folders the files share are left out: each heading names only what sets it apart.
                    val shared = byFolder.keys.map { it.split('/') }
                        .reduceOrNull { a, b -> a.zip(b).takeWhile { (x, y) -> x == y }.map { it.first } }.orEmpty()
                    // A heading per folder, which stays at the top while its files scroll past.
                    for ((folder, files) in byFolder) {
                        val heading = folder.split('/').drop(shared.size).joinToString("/")
                        if (heading.isNotEmpty()) {
                            stickyHeader(key = "folder:$folder") {
                                Section(heading, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface))
                            }
                        }
                        items(files, key = { it.path }) { entry ->
                            FileRow(
                                entry,
                                downloaded = vm.downloads[entry.path],
                                onOpen = { playing = entry },
                                onDownload = { vm.download(entry) },
                                onDelete = { deleting = entry },
                            )
                        }
                    }
                }
            }
        }
    }

    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${entry.name}?") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        try {
                            vm.delete(entry.path)
                            reload++
                        } catch (e: IOException) {
                            vm.fail("Delete", e)
                        }
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun FileRow(entry: Entry, downloaded: Float?, onOpen: () -> Unit, onDownload: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    ListItem(
        onClick = onOpen,
        supportingContent = { Text(Formatter.formatShortFileSize(context, entry.size), maxLines = 1) },
        trailingContent = {
            Row {
                // While it downloads, its progress takes the button's place.
                if (downloaded == null) {
                    IconButton(onClick = onDownload) { Icon(Download, contentDescription = "Download") }
                } else {
                    Box(Modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { downloaded },
                            modifier = Modifier.size(24.dp).semantics { contentDescription = "Downloading" },
                        )
                    }
                }
                IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, contentDescription = "Delete") }
            }
        },
    ) { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Plays a recording from the camera full screen, with seeking. */
@OptIn(UnstableApi::class)
@Composable
fun RecordingPlayer(vm: CameraController, entry: Entry, snackbar: SnackbarHostState, onClose: () -> Unit) {
    val context = LocalContext.current
    val api = vm.api ?: return
    BackHandler(onBack = onClose)
    var position by remember(entry) { mutableLongStateOf(0) }
    val player = remember(entry, decoderFailed) {
        ExoPlayer.Builder(context, DefaultRenderersFactory(context).withFallback()).build().apply {
            val uri = Uri.parse("http://${api.http.host}${api.filePath(entry.path)}")
            setMediaSource(ProgressiveMediaSource.Factory(CameraDataSource.Factory(api.http), RecordingExtractor.factory).createMediaSource(MediaItem.fromUri(uri)))
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    AppLog.warn("Playback", error, trace = false)
                    if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED && !decoderFailed) {
                        // Goes on from here with another decoder.
                        position = currentPosition
                        decoderFailed = true
                        return
                    }
                    vm.message = "Playback: ${(error.cause as? IOException)?.let(vm::describe) ?: error.errorCodeName}"
                }
            })
            seekTo(position)
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { PlayerView(it) }, update = { it.player = player }, modifier = Modifier.fillMaxSize())
        RoundIcon(
            Icons.AutoMirrored.Filled.ArrowBack, "Back",
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
            onClick = onClose,
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing))
    }
}
