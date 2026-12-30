package io.github.garbaz.thinginoremote.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import io.github.garbaz.thinginoremote.CameraController
import io.github.garbaz.thinginoremote.Connection
import io.github.garbaz.thinginoremote.PanControl
import io.github.garbaz.thinginoremote.Preset
import io.github.garbaz.thinginoremote.Step
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

val RecordRed = Color(0xFFE53935)
val Scrim = Color(0x99000000)

private const val TAP_SHOWN_MS = 600L

/**
 * The camera as a phone's camera app shows it: the preview fills the screen and the controls float over
 * it.
 */
@Composable
fun CameraScreen(vm: CameraController, onRecordings: () -> Unit, onSettings: () -> Unit) {
    val snackbar = rememberMessages(vm)
    val connected = vm.connection is Connection.Connected

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val stream = vm.previewStream
        val aspect = if (stream != null && stream.height > 0) stream.width.toFloat() / stream.height else 16f / 9f
        val landscape = maxWidth > maxHeight
        // In landscape the picture leaves bars at the sides, which take the controls.
        val bar = (maxWidth - minOf(maxWidth, maxHeight * aspect)) / 2

        Box(Modifier.align(Alignment.Center).aspectRatio(aspect)) {
            val showPreview = vm.visible && connected
            LivePreview(
                if (showPreview) vm.previewUri else null,
                expected = vm.connection == Connection.Connecting || connected && (vm.previewUri != null || !vm.previewKnown),
                sound = vm.sound,
                Modifier.fillMaxSize(),
            )
            if (connected) {
                when (vm.panControlNow) {
                    PanControl.Arrows -> PanTilt(vm)
                    PanControl.Aim -> ArrowDrag(
                        onRelease = { v -> vm.aim(v.x / size.width, -v.y / size.width) },
                        tapFromMiddle = true,
                    )
                    PanControl.Joystick -> ArrowDrag(
                        onChange = { v ->
                            // Full speed at half the picture's height.
                            val speed = v / (minOf(size.width, size.height) / 2f)
                            val scaled = speed / maxOf(speed.getDistance(), 1f)
                            vm.drive(scaled.x, -scaled.y)
                        },
                        onEnd = { vm.drive(0f, 0f) },
                    )
                    null -> {}
                }
            }
        }

        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)) {
            TopBar(vm, landscape, bar, onRecordings = onRecordings, onSettings = onSettings)

            Status(vm, onSettings, Modifier.align(Alignment.Center))

            if (landscape) {
                Column(
                    Modifier.align(Alignment.CenterEnd),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RecordButton(vm)
                    Snapshot(vm)
                    // Its place is kept, so the record button does not move once the motors are known.
                    Box(Modifier.size(48.dp)) { if (vm.motors != null) Presets(vm) }
                    if (vm.panControlNow == PanControl.Arrows) StepChoice(vm)
                }
            } else {
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    if (vm.panControlNow == PanControl.Arrows) StepChoice(vm)
                    // Both sides equally wide keep the record button in the middle.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(48.dp),
                    ) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            if (vm.motors != null) Presets(vm)
                        }
                        RecordButton(vm)
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Snapshot(vm) }
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp))
        }
    }
}

@Composable
private fun TopBar(vm: CameraController, landscape: Boolean, bar: Dp, onRecordings: () -> Unit, onSettings: () -> Unit) {
    val connected = vm.connection is Connection.Connected
    Box(Modifier.fillMaxSize()) {
        val recordings: @Composable () -> Unit = {
            RoundIcon(Icons.AutoMirrored.Filled.List, "Recordings", enabled = connected, onClick = onRecordings)
        }
        if (landscape) {
            Column(Modifier.align(Alignment.TopStart), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recordings()
                if (bar >= 96.dp) CameraLabel(vm, Modifier.widthIn(max = bar - 24.dp))
            }
        } else {
            // Up to the settings button at the other end.
            Row(Modifier.align(Alignment.TopStart).padding(end = 56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                recordings()
                CameraLabel(vm, Modifier.weight(1f, fill = false))
            }
        }
        RoundIcon(Icons.Default.Settings, "Settings", Modifier.align(Alignment.TopEnd), onClick = onSettings)
    }
}

/** The camera shown; with several saved, a menu to switch between them. */
@Composable
private fun CameraLabel(vm: CameraController, modifier: Modifier) {
    val camera = vm.camera ?: return
    val several = vm.cameras.all.size > 1
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).background(Scrim)
                .clickable(enabled = several, onClickLabel = "Switch camera") { open = true }
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    camera.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    camera.host,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (several) Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = Color.White)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            vm.cameras.all.forEach {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(it.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // Cameras of the same model may have the same name.
                            OneLine(it.host, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    trailingIcon = { if (it.id == camera.id) Icon(Icons.Default.Check, contentDescription = "Selected") },
                    onClick = { open = false; if (it.id != camera.id) vm.switchTo(it.id) },
                )
            }
        }
    }
}

/** What stands between the app and the camera, if anything. */
@Composable
private fun Status(vm: CameraController, onSettings: () -> Unit, modifier: Modifier) {
    Column(
        modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (val connection = vm.connection) {
            Connection.NotConfigured -> FilledTonalButton(onClick = onSettings) { Text("Set up camera") }
            Connection.Disconnected -> FilledTonalButton(onClick = vm::reconnect) { Text("Connect") }
            // The preview shows that there is something to wait for, until there is a picture.
            Connection.Connecting -> Unit
            Connection.NoLocalNetwork -> LocalNetworkRequest()
            is Connection.Failed -> {
                Text(connection.message, color = Color.White, textAlign = TextAlign.Center)
                FilledTonalButton(onClick = vm::connect) { Text("Retry") }
            }
            is Connection.Connected -> Unit
        }
    }
}

@Composable
fun RoundIcon(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = modifier.clip(CircleShape).background(Scrim)) {
        Icon(icon, contentDescription = label, tint = if (enabled) Color.White else Color.Gray)
    }
}

/**
 * Draws an arrow from where a finger goes down on the picture to where it drags to. The arrow goes to
 * [onChange] as it changes and to [onRelease] once the finger lifts; [onEnd] comes in any case, also when
 * the gesture is cut off, as by leaving the screen. With [tapFromMiddle], a tap draws one from the middle
 * of the picture to where it was.
 */
@Composable
private fun ArrowDrag(
    onChange: PointerInputScope.(Offset) -> Unit = {},
    onRelease: PointerInputScope.(Offset) -> Unit = {},
    onEnd: () -> Unit = {},
    tapFromMiddle: Boolean = false,
) {
    val change by rememberUpdatedState(onChange)
    val release by rememberUpdatedState(onRelease)
    val finish by rememberUpdatedState(onEnd)
    var start by remember { mutableStateOf<Offset?>(null) }
    var end by remember { mutableStateOf(Offset.Zero) }
    // Drawn for a moment, so one sees what the tap did.
    var tap by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(tap) {
        if (tap == null) return@LaunchedEffect
        delay(TAP_SHOWN_MS)
        tap = null
    }
    Canvas(
        Modifier.fillMaxSize().pointerInput(tapFromMiddle) {
            awaitEachGesture {
                val down = awaitFirstDown()
                // Moved past the touch slop, it is a drag; the arrow still starts where the finger went down.
                val moved = awaitTouchSlopOrCancellation(down.id) { event, _ -> event.consume() }
                if (moved == null) {
                    // Lifted before that, it is a tap, unless something else took the gesture.
                    val lifted = currentEvent.changes.firstOrNull { it.id == down.id }
                    if (tapFromMiddle && lifted != null && lifted.changedToUp()) {
                        lifted.consume()
                        tap = down.position
                        release(down.position - size.center.toOffset())
                    }
                    return@awaitEachGesture
                }
                tap = null
                start = down.position
                end = moved.position
                try {
                    change(end - down.position)
                    val lifted = drag(moved.id) { event ->
                        event.consume()
                        end = event.position
                        change(end - down.position)
                    }
                    if (lifted) release(end - down.position)
                } finally {
                    start = null
                    finish()
                }
            }
        },
    ) {
        val from = start ?: if (tap != null) center else return@Canvas
        val to = if (start != null) end else tap ?: return@Canvas
        // A soft shadow under the white keeps the arrow visible on a bright picture.
        drawArrow(from, to, Color.Black.copy(alpha = 0.4f), 8.dp.toPx())
        drawArrow(from, to, Color.White, 4.dp.toPx())
    }
}

private fun DrawScope.drawArrow(from: Offset, to: Offset, color: Color, width: Float) {
    drawCircle(color, radius = width * 1.5f, center = from)
    drawLine(color, from, to, width, StrokeCap.Round)
    val length = (to - from).getDistance()
    if (length < 1f) return
    val back = (from - to) / length * 16.dp.toPx()
    for (angle in listOf(35.0, -35.0)) {
        val a = Math.toRadians(angle)
        val side = Offset(
            (back.x * cos(a) - back.y * sin(a)).toFloat(),
            (back.x * sin(a) + back.y * cos(a)).toFloat(),
        )
        drawLine(color, to, to + side, width, StrokeCap.Round)
    }
}

/** Eight arrows along the edges and in the corners of the picture. */
@Composable
private fun PanTilt(vm: CameraController) {
    Box(Modifier.fillMaxSize().padding(4.dp)) {
        for (dx in -1..1) for (dy in -1..1) {
            if (dx == 0 && dy == 0) continue
            // Up (+y on the camera) is at the top.
            val alignment = Alignment { size, space, _ ->
                IntOffset((space.width - size.width) * (dx + 1) / 2, (space.height - size.height) * (1 - dy) / 2)
            }
            Arrow(
                dx, dy, Modifier.align(alignment),
                onPress = { vm.hold(dx * vm.step.steps, dy * vm.step.steps) },
                onRelease = vm::release,
            )
        }
    }
}

private val ArrowLabels = mapOf(
    (0 to 1) to "Up", (1 to 1) to "Up right", (1 to 0) to "Right", (1 to -1) to "Down right",
    (0 to -1) to "Down", (-1 to -1) to "Down left", (-1 to 0) to "Left", (-1 to 1) to "Up left",
)

/** Moves one step per tap; held, it keeps moving. A soft shadow keeps it visible on a bright picture. */
@Composable
private fun Arrow(dx: Int, dy: Int, modifier: Modifier, onPress: () -> Unit, onRelease: () -> Unit) {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    // The arrow points up; turned clockwise for the other directions.
    val angle = Math.toDegrees(kotlin.math.atan2(dx.toDouble(), dy.toDouble())).toFloat()
    Box(
        modifier.size(56.dp)
            .semantics { contentDescription = ArrowLabels.getValue(dx to dy); role = Role.Button }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    press()
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        release()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            ArrowUpward, null,
            tint = Color.Black.copy(alpha = 0.6f),
            modifier = Modifier.size(32.dp).rotate(angle).offset(y = 1.dp).blur(3.dp),
        )
        Icon(ArrowUpward, null, tint = Color.White, modifier = Modifier.size(32.dp).rotate(angle))
    }
}

/**
 * Starts and stops recording on the camera: a circle while idle, a pulsating square while recording. While
 * the camera has not said which it is, or not confirmed a change, a progress indicator runs around the ring.
 */
@Composable
private fun RecordButton(vm: CameraController) {
    val lit = vm.connection is Connection.Connected
    val recording = vm.recording.takeIf { lit }
    val waiting = lit && (vm.recordPending || recording == null)
    val inner by animateDpAsState(if (recording == true) 28.dp else 56.dp, label = "record")
    val corner by animateDpAsState(if (recording == true) 6.dp else 28.dp, label = "corner")
    Box(
        Modifier.size(72.dp).clip(CircleShape)
            .clickable(enabled = lit && !waiting, onClickLabel = if (recording == true) "Stop recording" else "Start recording") {
                vm.toggleRecording()
            },
        contentAlignment = Alignment.Center,
    ) {
        if (waiting) {
            CircularProgressIndicator(Modifier.matchParentSize(), color = Color.White, strokeWidth = 4.dp)
        } else {
            Box(Modifier.matchParentSize().border(4.dp, if (lit) Color.White else Color.Gray, CircleShape))
        }
        val pulse = if (recording == true) {
            rememberInfiniteTransition(label = "recording").animateFloat(
                1f, 0.3f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "pulse",
            )
        } else {
            null
        }
        // Neither shape until the camera has said which it is.
        if (!lit || recording != null) {
            Box(
                Modifier.size(inner).graphicsLayer { alpha = pulse?.value ?: 1f }
                    .clip(RoundedCornerShape(corner)).background(if (lit) RecordRed else Color.DarkGray),
            )
        }
    }
}

/** Takes a picture at full size, which the camera needs a moment for, and shows it. */
@Composable
private fun Snapshot(vm: CameraController) {
    Box(contentAlignment = Alignment.Center) {
        RoundIcon(PhotoCamera, "Take a snapshot", enabled = vm.connection is Connection.Connected, onClick = vm::takeSnapshot)
        if (vm.takingSnapshot) CircularProgressIndicator(Modifier.size(36.dp), color = Color.White, strokeWidth = 2.dp)
    }
    vm.snapshot?.let { SnapshotDialog(vm, it) }
}

/**
 * The camera's preset positions, in a menu that closes once one is chosen; hold one to delete it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Presets(vm: CameraController) {
    val enabled = vm.connection is Connection.Connected
    var open by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Preset?>(null) }
    val haptics = LocalHapticFeedback.current
    Box {
        RoundIcon(Framing, "Positions", enabled = enabled) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            vm.presets.forEach { preset ->
                MenuRow(
                    null, preset.name,
                    onClick = { open = false; vm.goToPreset(preset) },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        open = false
                        deleting = preset
                    },
                )
            }
            if (vm.presets.isNotEmpty()) HorizontalDivider()
            MenuRow(Icons.Default.Add, "Save position", onClick = { open = false; saving = true })
        }
    }
    if (saving) {
        NameDialog(
            title = "Save position",
            initial = "",
            confirm = "Save",
            onDismiss = { saving = false },
            onConfirm = { saving = false; vm.savePreset(it) },
        )
    }
    deleting?.let { preset ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${preset.name}?") },
            confirmButton = { TextButton(onClick = { deleting = null; vm.deletePreset(preset) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** How far the arrows move the camera: a setting, so its value shows. */
@Composable
private fun StepChoice(vm: CameraController) {
    val enabled = vm.connection is Connection.Connected
    var open by remember { mutableStateOf(false) }
    Box {
        Pill(OpenWith, "Step size", enabled, value = vm.step.name, onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Step.entries.forEach { step ->
                DropdownMenuItem(
                    text = { Text(step.name) },
                    trailingIcon = { if (step == vm.step) Icon(Icons.Default.Check, contentDescription = "Selected") },
                    onClick = { open = false; vm.changeStep(step) },
                )
            }
        }
    }
}

/** What a menu over the picture is about, its value, and the menu's arrow. */
@Composable
private fun Pill(icon: ImageVector, label: String, enabled: Boolean, value: String, onClick: () -> Unit) {
    val tint = if (enabled) Color.White else Color.Gray
    Row(
        Modifier.clip(RoundedCornerShape(24.dp)).background(Scrim)
            .clickable(enabled = enabled, onClickLabel = label, onClick = onClick)
            .padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Text(value, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1)
        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MenuRow(icon: ImageVector?, text: String, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Row(
        Modifier.widthIn(min = 180.dp, max = 280.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Rows without an icon keep their text in line with those that have one.
        Box(Modifier.size(24.dp)) { if (icon != null) Icon(icon, contentDescription = null) }
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(name.trim()) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
