package io.github.garbaz.thinginoremote.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.garbaz.thinginoremote.CameraController
import io.github.garbaz.thinginoremote.Clip
import io.github.garbaz.thinginoremote.Continuity
import io.github.garbaz.thinginoremote.HttpException
import io.github.garbaz.thinginoremote.Recording
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

/**
 * The recordings on the camera's storage by day. Clips the camera split a recording into are shown, played,
 * chosen and downloaded as the one recording they are, unless the user wants the single clips.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecordingsScreen(vm: CameraController, onBack: () -> Unit) {
    var clips by remember { mutableStateOf<List<Clip>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var newestFirst by remember { mutableStateOf(vm.settings.newestFirst) }
    var join by remember { mutableStateOf(vm.settings.joinClips) }
    var selecting by remember { mutableStateOf(false) }
    // The clips chosen, by path, so that joining and splitting them changes nothing.
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf<List<Clip>?>(null) }
    var downloading by remember { mutableStateOf<List<Recording>?>(null) }
    var playing by remember { mutableStateOf<Recording?>(null) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val snackbar = rememberMessages(vm)
    val haptics = LocalHapticFeedback.current
    val download = rememberDownload(vm)

    // In the order of time.
    val recordings = remember(clips, join) {
        clips?.let { all -> if (join) Continuity.join(all) else all.map { Recording(listOf(it)) }.sortedBy { it.start } }
    }

    LaunchedEffect(reload) {
        loading = true
        try {
            clips = vm.clips()
            error = null
        } catch (e: HttpException) {
            // Before the first recording, the camera has not made its folder yet.
            if (e.code == 404 && clips == null) clips = emptyList() else error = vm.describe(e)
        } catch (e: IOException) {
            error = vm.describe(e)
        }
        // What is there is still of use.
        if (clips != null) error?.let { vm.message = "Recordings: $it" }
        loading = false
    }

    playing?.let {
        RecordingPlayer(vm, recordings.orEmpty(), it, snackbar, onClose = { playing = null })
        return
    }

    fun stopSelecting() {
        selecting = false
        selected = emptySet()
    }

    fun toggle(clips: List<Clip>) {
        val paths = clips.map { it.path }.toSet()
        selected = if (selected.containsAll(paths)) selected - paths else selected + paths
    }

    /** The chosen clips, still as recordings; one that lacks clips in between is several. */
    fun chosen(): List<Recording> = recordings.orEmpty().flatMap { recording ->
        val parts = mutableListOf<MutableList<Clip>>()
        var before = false
        for (clip in recording.clips) {
            val now = clip.path in selected
            if (now) if (before) parts.last() += clip else parts += mutableListOf(clip)
            before = now
        }
        parts.map(::Recording)
    }

    val context = LocalContext.current
    Page(
        when {
            !selecting -> "Recordings"
            selected.isEmpty() -> "Select"
            else -> Formatter.formatShortFileSize(context, chosen().sumOf { it.size })
        },
        onBack = { if (selecting) stopSelecting() else onBack() },
        navigation = if (selecting) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
        loading = loading,
        snackbar = snackbar,
        actions = {
            if (selecting) {
                IconButton(onClick = {
                    val all = recordings.orEmpty().flatMap { it.clips }.map { it.path }.toSet()
                    selected = if (selected.containsAll(all)) emptySet() else all
                }) { Icon(SelectAll, contentDescription = "Select all") }
                IconButton(enabled = selected.isNotEmpty(), onClick = {
                    val chosen = chosen()
                    val files = chosen.flatMap { it.clips }
                    if (files.size > 1) {
                        downloading = chosen
                    } else {
                        download(listOf(files))
                        stopSelecting()
                    }
                }) { Icon(Download, contentDescription = "Download") }
                IconButton(enabled = selected.isNotEmpty(), onClick = { deleting = chosen().flatMap { it.clips } }) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Delete")
                }
            } else {
                IconButton(enabled = !recordings.isNullOrEmpty(), onClick = { selecting = true }) { Icon(Checklist, contentDescription = "Select") }
                IconToggleButton(join, onCheckedChange = { join = it; vm.settings.joinClips = it }) {
                    Icon(Layers, contentDescription = "Continuous recordings as one")
                }
                IconButton(onClick = { newestFirst = !newestFirst; vm.settings.newestFirst = newestFirst }) {
                    Icon(
                        ArrowUpward,
                        contentDescription = if (newestFirst) "Newest first" else "Oldest first",
                        modifier = Modifier.rotate(if (newestFirst) 180f else 0f),
                    )
                }
                IconButton(enabled = !loading, onClick = { reload++ }) { Icon(Icons.Default.Refresh, contentDescription = "Reload") }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val ordered = remember(recordings, newestFirst) { recordings?.let { if (newestFirst) it.asReversed() else it } }
            if (ordered == null) {
                error?.let { OneLine(it, Modifier.padding(PageMargin), color = MaterialTheme.colorScheme.error) }
                return@Box
            }
            val days = remember(ordered) { ordered.groupBy { it.day } }
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 32.dp)) {
                // A heading per day, which stays at the top while its recordings scroll past.
                for ((day, ofDay) in days) {
                    stickyHeader(key = "day:$day") {
                        DayHeading(
                            if (day is LocalDate) day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)) else vm.belowRecordings(day.toString()),
                            state = if (selecting) stateOf(ofDay.flatMap { it.clips }, selected) else null,
                            onToggle = { toggle(ofDay.flatMap { it.clips }) },
                        )
                    }
                    items(ofDay, key = { it.key }) { recording ->
                        RecordingRow(
                            vm, recording,
                            state = if (selecting) stateOf(recording.clips, selected) else null,
                            onClick = { if (selecting) toggle(recording.clips) else playing = recording },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                selecting = true
                                toggle(recording.clips)
                            },
                            onDownload = { download(listOf(recording.clips)) },
                            onDelete = { deleting = recording.clips },
                        )
                    }
                }
            }
        }
    }

    downloading?.let { chosen ->
        DownloadDialog(chosen, onDismiss = { downloading = null }) {
            downloading = null
            stopSelecting()
            download(it)
        }
    }

    deleting?.let { chosen ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = {
                Text(
                    chosen.singleOrNull()?.let { "Delete ${it.name}?" }
                        ?: "Delete ${chosen.size} clips (${Formatter.formatShortFileSize(context, chosen.sumOf { it.size })})?",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    stopSelecting()
                    scope.launch {
                        loading = true
                        try {
                            vm.delete(chosen) { clips = clips.orEmpty() - it }
                        } catch (e: IOException) {
                            vm.fail("Delete", e)
                        }
                        reload++
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

private fun stateOf(clips: List<Clip>, selected: Set<String>) = when (clips.count { it.path in selected }) {
    0 -> ToggleableState.Off
    clips.size -> ToggleableState.On
    else -> ToggleableState.Indeterminate
}

/** Starts downloads; the first time, Android asks whether their progress may show as a notification. */
@Composable
private fun rememberDownload(vm: CameraController): (List<List<Clip>>) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return remember(vm) {
        { files ->
            vm.download(files)
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun DayHeading(title: String, state: ToggleableState?, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable(enabled = state != null, onClick = onToggle),
        verticalAlignment = Alignment.Bottom,
    ) {
        Section(title, Modifier.weight(1f))
        // No higher than the heading, which stays where it is, and in line with it and the rows' boxes.
        if (state != null) TriStateCheckbox(state, onClick = onToggle, Modifier.padding(end = PageMargin).height(32.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordingRow(
    vm: CameraController, recording: Recording, state: ToggleableState?,
    onClick: () -> Unit, onLongClick: () -> Unit, onDownload: () -> Unit, onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val folder = remember(recording.key) { vm.kindOf(recording.first) }
    ListItem(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        headlineContent = {
            Text(
                recording.start?.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM)) ?: recording.first.name,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            val length = recording.length?.let { DateUtils.formatElapsedTime(it.seconds) }
            val clips = recording.clips.size.takeIf { it > 1 }?.let { "$it clips" }
            OneLine(listOfNotNull(folder, clips, Formatter.formatShortFileSize(context, recording.size), length).joinToString(" · "))
        },
        trailingContent = {
            if (state != null) {
                TriStateCheckbox(state, onClick = onClick)
            } else {
                Row {
                    val shares = recording.clips.map { vm.downloads.progress[it.path] }
                    // While it downloads, its progress takes the button's place, and ends it.
                    if (shares.all { it == null }) {
                        IconButton(onClick = onDownload) { Icon(Download, contentDescription = "Download") }
                    } else {
                        val share = recording.clips.zip(shares).sumOf { (clip, share) -> clip.size * (share ?: 1f).toDouble() } / recording.size.coerceAtLeast(1)
                        IconButton(onClick = { recording.clips.forEach(vm.downloads::cancel) }) {
                            CircularProgressIndicator(progress = { share.toFloat() }, modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                            Icon(Icons.Default.Close, contentDescription = "Cancel download", modifier = Modifier.size(16.dp))
                        }
                    }
                    IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, contentDescription = "Delete") }
                }
            }
        },
    )
}

/** Asks how the chosen recordings become files on the phone. */
@Composable
private fun DownloadDialog(chosen: List<Recording>, onDismiss: () -> Unit, onDownload: (List<List<Clip>>) -> Unit) {
    val context = LocalContext.current
    val clips = remember(chosen) { chosen.flatMap { it.clips }.sortedBy { it.start } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download ${Formatter.formatShortFileSize(context, clips.sumOf { it.size })}") },
        text = {
            Column {
                @Composable
                fun option(title: String, detail: String, files: List<List<Clip>>) = ListItem(
                    modifier = Modifier.clickable { onDownload(files) },
                    headlineContent = { Text(title, maxLines = 1) },
                    supportingContent = { OneLine(detail) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
                option("${clips.size} files", "One per clip", clips.map(::listOf))
                if (chosen.size in 2..<clips.size) option("${chosen.size} files", "One per recording", chosen.map { it.clips })
                option("One file", "All joined", listOf(clips))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
