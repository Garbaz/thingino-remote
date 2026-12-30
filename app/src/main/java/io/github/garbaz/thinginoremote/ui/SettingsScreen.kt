package io.github.garbaz.thinginoremote.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.mikepenz.aboutlibraries.ui.compose.android.produceLibraries
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.variant.LibraryDetailMode
import io.github.garbaz.thinginoremote.AppLog
import io.github.garbaz.thinginoremote.CameraController
import io.github.garbaz.thinginoremote.CameraFinder
import io.github.garbaz.thinginoremote.Connection
import io.github.garbaz.thinginoremote.FoundCamera
import io.github.garbaz.thinginoremote.LocalNetwork
import io.github.garbaz.thinginoremote.PanControl
import io.github.garbaz.thinginoremote.R
import io.github.garbaz.thinginoremote.REPOSITORY
import io.github.garbaz.thinginoremote.SavedCamera
import io.github.garbaz.thinginoremote.issueUrl
import io.github.garbaz.thinginoremote.objects
import io.github.garbaz.thinginoremote.optStringOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import org.json.JSONObject

private val WHITE_BALANCE = listOf(
    "Auto", "Manual", "Daylight", "Cloudy", "Incandescent", "Fluorescent", "Twilight", "Shade", "Warm fluorescent", "Custom",
)

/** The pages the settings lead to. */
private sealed interface SubPage {
    data object Licenses : SubPage
    data object Log : SubPage
}

/** Full-screen settings page: the camera's settings as a list, one [Setting] each. */
@Composable
fun SettingsScreen(vm: CameraController, onBack: () -> Unit) {
    // Outside the branch below, so the position is kept while another page is open.
    val scroll = rememberScrollState()
    var sub by remember { mutableStateOf<SubPage?>(null) }
    when (sub) {
        null -> Unit
        SubPage.Licenses -> return LicensesScreen(onBack = { sub = null })
        SubPage.Log -> return LogScreen(onBack = { sub = null })
    }
    if (vm.restartNeeded) RestartDialog(vm)
    var leaving by remember { mutableStateOf(false) }
    if (leaving) UnappliedDialog(vm, onDismiss = { leaving = false }, onLeave = onBack)
    val connected = vm.connection is Connection.Connected
    Page(
        "Settings",
        onBack = { if (connected && vm.changes.isNotEmpty() && !vm.applying) leaving = true else onBack() },
        loading = vm.applying,
        snackbar = rememberMessages(vm),
        floatingButton = { if (connected) ApplyButton(vm) },
    ) { padding ->
        // The end can be scrolled out from under the floating button.
        Column(Modifier.padding(padding).verticalScroll(scroll).padding(bottom = 88.dp)) {
            CamerasSection(vm)
            AppSection(vm)
            if (connected) {
                // While the changes are applied, the controls wait for the camera's answer.
                CompositionLocalProvider(LocalEnabled provides !vm.applying) {
                    RecordingSection(vm)
                    vm.config?.let { ImageSection(vm, it) }
                }
            }
            About(vm, onLicenses = { sub = SubPage.Licenses }, onLog = { sub = SubPage.Log })
        }
    }
}

/** The saved cameras, each with a button that connects to it, at most one at a time, or disconnects. */
@Composable
private fun CamerasSection(vm: CameraController) {
    // Without a camera, there is only one to add.
    var adding by remember { mutableStateOf(vm.camera == null) }
    var editing by remember { mutableStateOf<SavedCamera?>(null) }
    val connection = vm.connection
    Section("Cameras")
    vm.cameras.all.forEach { camera ->
        val link = when {
            camera.id == vm.camera?.id && connection != Connection.Disconnected -> when (connection) {
                is Connection.Connected -> LinkState.Connected
                Connection.Connecting -> LinkState.Connecting
                else -> LinkState.Failed
            }
            camera.id == vm.disconnecting -> LinkState.Disconnecting
            else -> LinkState.Off
        }
        val status = when (link) {
            LinkState.Off -> null
            LinkState.Failed -> (connection as? Connection.Failed)?.message ?: "No access to the local network"
            else -> link.name
        }
        // The button and the name say by their colour how it stands.
        val color = when (link) {
            LinkState.Connected -> MaterialTheme.colorScheme.primary
            LinkState.Failed -> MaterialTheme.colorScheme.error
            else -> Color.Unspecified
        }
        val connect = rememberLocalNetworkAccess(vm) { vm.switchTo(camera.id) }
        ListItem(
            supportingContent = {
                OneLine(
                    listOfNotNull(camera.host, status).joinToString(" · "),
                    color = if (link == LinkState.Failed) color else Color.Unspecified,
                )
            },
            trailingContent = {
                Row {
                    LinkButton(link, camera.label, color) {
                        when {
                            link == LinkState.Off || link == LinkState.Disconnecting -> connect()
                            // Asks for the access again.
                            connection == Connection.NoLocalNetwork -> connect()
                            else -> vm.disconnect()
                        }
                    }
                    IconButton(onClick = { editing = camera }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                }
            },
        ) { Text(camera.label, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    // The button asks again, until Android stops asking.
    if (connection == Connection.NoLocalNetwork) {
        Box(Modifier.padding(horizontal = PageMargin)) { AppSettingsButton() }
    }
    ListItem(
        Modifier.clickable { adding = true },
        leadingContent = { Icon(Icons.Default.Add, contentDescription = null) },
    ) { Text("Add camera") }
    if (adding) CameraDialog(vm, null, onDismiss = { adding = false })
    editing?.let { CameraDialog(vm, it, onDismiss = { editing = null }) }
}

private enum class LinkState { Off, Connecting, Connected, Disconnecting, Failed }

/** Connects to a camera and disconnects from it; a ring turns around it while either is under way. */
@Composable
private fun LinkButton(link: LinkState, camera: String, color: Color, onClick: () -> Unit) {
    val action = if (link == LinkState.Off || link == LinkState.Disconnecting) "Connect to" else "Disconnect from"
    Box(contentAlignment = Alignment.Center) {
        IconButton(onClick = onClick) {
            Icon(Link, contentDescription = "$action $camera", tint = color.takeOrElse { LocalContentColor.current })
        }
        if (link == LinkState.Connecting || link == LinkState.Disconnecting) {
            CircularProgressIndicator(Modifier.size(36.dp), strokeWidth = 2.dp)
        }
    }
}

/** [then], after asking for the local network if the app may not use it yet: only connecting needs it. */
@Composable
private fun rememberLocalNetworkAccess(vm: CameraController, then: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        vm.onLocalNetworkAccess(allowed)
        then()
    }
    return { if (LocalNetwork.allowed(context)) then() else request.launch(LocalNetwork.PERMISSION) }
}

/** The address and API key of [camera], or of a new one if null. */
@Composable
private fun CameraDialog(vm: CameraController, camera: SavedCamera?, onDismiss: () -> Unit) {
    var address by remember { mutableStateOf(camera?.host.orEmpty()) }
    // An address copied from the browser comes with more than the host.
    val host = address.trim().removePrefix("http://").substringBefore('/')
    val keyField = rememberTextFieldState(camera?.apiKey.orEmpty())
    val key = keyField.text.toString().trim()
    var showKey by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val complete = host.isNotEmpty() && key.isNotEmpty()
    val save = rememberLocalNetworkAccess(vm) {
        vm.saveCamera(camera?.id, host, key)
        onDismiss()
    }
    if (deleting && camera != null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Delete ${camera.label}?") },
            confirmButton = { TextButton(onClick = { vm.deleteCamera(camera.id); onDismiss() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (camera == null) "Add camera" else "Edit camera", Modifier.weight(1f), maxLines = 1)
                if (camera != null) {
                    IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete") }
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AddressField(vm, address, saved = camera?.host) { address = it }
                OutlinedSecureTextField(
                    keyField,
                    label = { Text("API key") },
                    textObfuscationMode = if (showKey) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
                    trailingIcon = { TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    onKeyboardAction = { if (complete) save() },
                    modifier = Modifier.fillMaxWidth(),
                )
                // Where the web interface has the key; links there once the address is entered.
                val path = "Settings → Web Interface → API Access"
                Text(
                    buildAnnotatedString {
                        if (host.isEmpty()) {
                            append(path)
                        } else {
                            val link = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary))
                            withLink(LinkAnnotation.Url("http://$host/config-webui.html#api_key_display", link)) { append(path) }
                        }
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = save, enabled = complete) { Text(if (camera == null) "Connect" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The address, to type or to choose from the cameras found on the network which are not saved already. */
@Composable
private fun AddressField(vm: CameraController, address: String, saved: String?, onChange: (String) -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(LocalNetwork.allowed(context)) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.onLocalNetworkAccess(it)
        allowed = it
    }
    LaunchedEffect(Unit) { if (!allowed) request.launch(LocalNetwork.PERMISSION) }
    // Null while there is nothing to wait for.
    var found by remember { mutableStateOf<List<FoundCamera>?>(null) }
    LaunchedEffect(allowed) {
        if (!allowed) return@LaunchedEffect
        found = emptyList()
        CameraFinder.cameras(context).onCompletion { found = null }.collect { found = it }
    }
    val others = vm.cameras.all.map { it.host } - saved
    val choices = found.orEmpty().filter { it.address !in others }
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open && choices.isNotEmpty(), onExpandedChange = { open = it }) {
        OutlinedTextField(
            address, onChange,
            label = { Text("Address") },
            singleLine = true,
            trailingIcon = {
                when {
                    choices.isNotEmpty() -> ExposedDropdownMenuDefaults.TrailingIcon(
                        open, Modifier.menuAnchor(ExposedDropdownMenuAnchorType.SecondaryEditable),
                    )
                    found != null -> CircularProgressIndicator(
                        Modifier.size(24.dp).semantics { contentDescription = "Looking for cameras" }, strokeWidth = 2.dp,
                    )
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
        )
        ExposedDropdownMenu(open && choices.isNotEmpty(), onDismissRequest = { open = false }) {
            choices.forEach {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(it.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            OneLine(it.address, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    onClick = { onChange(it.address); open = false },
                )
            }
        }
    }
}

/** Sends the changed settings to the camera; there only while some are. */
@Composable
private fun ApplyButton(vm: CameraController) {
    AnimatedVisibility(vm.changes.isNotEmpty(), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
        ExtendedFloatingActionButton(
            onClick = vm::applyChanges,
            // The icon speaks for the button; Material leaves its text out for screen readers.
            icon = {
                if (vm.applying) {
                    CircularProgressIndicator(
                        Modifier.size(24.dp).semantics { contentDescription = "Applying" },
                        color = LocalContentColor.current,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(Icons.Default.Check, contentDescription = "Apply")
                }
            },
            text = { Text("Apply", maxLines = 1) },
        )
    }
}

@Composable
private fun UnappliedDialog(vm: CameraController, onDismiss: () -> Unit, onLeave: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Apply the changes?") },
        confirmButton = { TextButton(onClick = { vm.applyChanges(); onDismiss(); onLeave() }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = { vm.discardChanges(); onDismiss(); onLeave() }) { Text("Discard") } },
    )
}

/** What the camera records, when, and what becomes of it. */
@Composable
private fun RecordingSection(vm: CameraController) {
    // prudynt has a page of its own for the recorder; raptor has fewer settings, among the agent's.
    val video = vm.recorder?.optJSONObject("video")
    val storage = vm.config?.optJSONObject("storage")
    val recorder = video ?: storage ?: return
    val prefix = if (video != null) CameraController.RECORDER else "storage/"
    Section("Recording")
    QualitySettings(vm)
    vm.micEnabled?.let {
        Toggle(vm, "Microphone", "Turn it off for recordings without sound. The live view is then silent as well.", "audio/mic-enabled", it)
        if (vm.chosen("audio/mic-enabled", it)) MicrophoneSettings(vm)
    }
    if (recorder.has("autostart")) Toggle(
        vm, "Start recording on boot",
        "The camera starts recording by itself whenever it is switched on, also after a power cut.",
        "${prefix}autostart", recorder.optBoolean("autostart"),
    )
    vm.recordOnMotion?.let { current ->
        Toggle(
            vm, "Record on motion",
            "When something moves in the picture, the camera saves a short clip with the other recordings. While it is recording anyway, it saves no extra clips.",
            CameraController.RECORD_ON_MOTION, current,
        )
        if (vm.chosen(CameraController.RECORD_ON_MOTION, current)) MotionSensitivity(vm)
    }
    if (recorder.has("duration")) {
        val current = recorder.optInt("duration", 60)
        Setting("Clip duration", "Long recordings are split into files of this length.") {
            ValueMenu(
                options = (listOf(1, 2, 5, 10, 15, 30, 60).map { it * 60 } + current).distinct().sorted(),
                selected = vm.chosen("${prefix}duration", current),
                text = { if (it % 60 == 0) "${it / 60} min" else "$it s" },
            ) { vm.change("${prefix}duration", it, current) }
        }
    }
    if (video != null) StorageSettings(vm, video)
}

@Composable
private fun MicrophoneSettings(vm: CameraController) {
    vm.micGain?.let {
        Steps(vm, "Microphone gain", "Further right, the recorded sound is louder, and so is its noise.", CameraController.MIC_GAIN, it, 0..31, marks = false)
    }
    vm.noiseSuppression?.let { current ->
        Setting("Noise suppression", "Lowers steady noise in the sound. Higher takes away more, but speech may sound less natural.", below = {
            Choice(
                options = listOf(0, 1, 2, 3),
                selected = vm.chosen(CameraController.NOISE_SUPPRESSION, current),
                label = { if (it == 0) "Off" else "$it" },
            ) { vm.change(CameraController.NOISE_SUPPRESSION, it, current) }
        })
    }
}

/** Where prudynt's recorder saves, and its storage manager. */
@Composable
private fun StorageSettings(vm: CameraController, video: JSONObject) {
    val mount = video.optString("mount")
    val mounts = vm.recorder?.optJSONArray("mounts")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
    Setting("Save to", "The SD card or network folder that the camera saves recordings to.") {
        ValueMenu(
            options = mounts.filter { it.isNotEmpty() },
            selected = vm.chosen(CameraController.RECORDER + "mount", mount),
            text = { it.ifEmpty { "Select" } },
        ) { vm.change(CameraController.RECORDER + "mount", it, mount) }
    }
    val manager = CameraController.RECORDER + "cleanup_enabled"
    val managed = video.optBoolean("cleanup_enabled")
    Toggle(
        vm, "Delete oldest recordings",
        "Makes room when the storage fills up, so that the camera can go on recording. When it does so is set below.",
        manager, managed,
    )
    if (!vm.chosen(manager, managed)) return
    NumberRow(
        vm, "Space for recordings", "When the recordings take more than this, the oldest are deleted.",
        CameraController.RECORDER + "limit", video.optInt("limit", 15), "GB", 1..1024,
    )
    NumberRow(
        vm, "Keep free", "When less than this is free on the storage, the oldest recordings are deleted.",
        CameraController.RECORDER + "min_free_mb", video.optInt("min_free_mb", 500), "MB", 50..102400,
    )
    NumberRow(
        vm, "Check every", "How often the camera checks the two limits above. A small card fills up fast and needs it more often.",
        CameraController.RECORDER + "check_interval", video.optInt("check_interval", 60), "s", 10..3600,
    )
}

/** How little movement is enough to record. */
@Composable
private fun MotionSensitivity(vm: CameraController) {
    // The ranges of the two streamers; raptor reports nothing while its default, 3, is in use.
    val raptor = vm.config?.optJSONObject("backend")?.optString("name") == "raptor"
    val current = vm.motionSensitivity ?: if (raptor) 3 else return
    Steps(
        vm, "Motion sensitivity", "Further right, smaller movements are enough. Lower it if the camera records for no reason.",
        "motion/sensitivity", current, if (raptor) 0..4 else 1..8,
    )
}

/** A slider over the whole numbers in [range], with [marks] at each if they are few. */
@Composable
private fun Steps(
    vm: CameraController, label: String, info: String, path: String, current: Int, range: IntRange, marks: Boolean = true,
) {
    val chosen = vm.chosen(path, current)
    val slider = remember(range) {
        SliderState(
            chosen.toFloat(), steps = if (marks) range.last - range.first - 1 else 0,
            trackRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
    LaunchedEffect(chosen) { slider.value = chosen.toFloat() }
    Setting(label, info, below = {
        Slider(
            slider, { slider.value = it },
            enabled = LocalEnabled.current,
            onValueChangeFinished = { vm.change(path, slider.value.roundToInt(), current) },
        )
    })
}

/** Some settings only take effect once the camera's streamer starts anew, which ends a recording. */
@Composable
private fun RestartDialog(vm: CameraController) {
    AlertDialog(
        onDismissRequest = vm::postponeRestart,
        title = { Text("Stop the recording?") },
        text = { Text("Some of the changes only take effect once the camera's streamer restarts, which ends the running recording.") },
        confirmButton = { TextButton(onClick = vm::restartStreamer) { Text("Stop and restart") } },
        dismissButton = { TextButton(onClick = vm::postponeRestart) { Text("Later") } },
    )
}

/** The quality of the main stream, which is the one recorded. */
@Composable
private fun QualitySettings(vm: CameraController) {
    val stream = vm.config?.optJSONArray("streams").objects().firstOrNull { it.optInt("id") == CameraController.MAIN_STREAM } ?: return
    val sensor = vm.sensor
    val raptor = vm.config?.optJSONObject("backend")?.optString("name") == "raptor"
    val path = "streams/${CameraController.MAIN_STREAM}/"
    // A file has one format from start to end.
    val recording = vm.recording == true
    fun info(text: String) = if (recording) "$text\n\nStop the recording to change this." else text
    CompositionLocalProvider(LocalEnabled provides (LocalEnabled.current && !recording)) {
        val size = stream.optInt("width") to stream.optInt("height")
        if (sensor != null && size.first > 0) {
            Setting("Resolution", info("The size of recordings and snapshots. Larger shows more detail, but needs a higher bitrate to look good. The live view keeps its own size.")) {
                ValueMenu(
                    options = (sensor.sizes + size).distinct().sortedByDescending { it.second },
                    selected = vm.chosen(path + "width", size.first) to vm.chosen(path + "height", size.second),
                    text = { (width, height) -> "$width × $height" },
                ) { (width, height) ->
                    vm.change(path + "width", width, size.first)
                    vm.change(path + "height", height, size.second)
                }
            }
        }
        val fps = stream.optInt("fps")
        if (fps > 0) Setting("Frame rate", info("Pictures per second. More make movement smoother; fewer leave more of the bitrate for each picture.")) {
            val most = sensor?.fps ?: 30
            ValueMenu(
                options = (listOf(5, 10, 15, 20, 25, 30, 60).filter { it <= most } + fps).distinct().sorted(),
                selected = vm.chosen(path + "fps", fps),
                text = { "$it fps" },
            ) { vm.change(path + "fps", it, fps) }
        }
        val bitrate = stream.optInt("bitrate", -1)
        if (bitrate >= 0) {
            // raptor counts in bit/s, prudynt in kbit/s, with 0 for its own choice.
            val unit = if (raptor) 1_000 else 1
            val chosen = vm.chosen(path + "bitrate", bitrate)
            fun number(kbit: Int, digits: Int = 3) = BigDecimal(kbit).movePointLeft(3)
                .setScale(digits, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            val size1h = if (chosen == 0) "" else " At ${number(chosen / unit)} Mbit/s, one hour takes about ${number(chosen / unit * 9 / 20, 1)} GB."
            Setting("Bitrate", info("Higher gives a clearer picture and larger files.$size1h")) {
                ValueMenu(
                    options = (listOfNotNull(0.takeIf { !raptor }) + listOf(500, 1000, 2000, 3000, 4000, 6000, 8000).map { it * unit } + bitrate)
                        .distinct().sorted(),
                    selected = chosen,
                    text = { if (it == 0) "Auto" else "${number(it / unit)} Mbit/s" },
                ) { vm.change(path + "bitrate", it, bitrate) }
            }
        }
        val format = stream.optString("format")
        // The older chips only encode H.264.
        val model = (vm.connection as? Connection.Connected)?.device?.model.orEmpty()
        val formats = if (Regex("_t(10|20|21|23)").containsMatchIn(model)) listOf("H264") else listOf("H264", "H265")
        if (format.isNotEmpty()) {
            Setting("Encoding", info("H.265 gives a clearer picture at the same file size. Choose H.264 if a program or device cannot play the recordings.")) {
                ValueMenu(
                    options = (formats + format).distinct(),
                    selected = vm.chosen(path + "format", format),
                    text = { it.replace("H26", "H.26") },
                ) { vm.change(path + "format", it, format) }
            }
        }
    }
}

@Composable
private fun ImageSection(vm: CameraController, config: JSONObject) {
    Section("Image")
    // Cameras differ: what one does not report, it does not have.
    if (config.has("daynight")) {
        val mode = config.optJSONObject("daynight")?.optStringOrNull("force_mode") ?: "auto"
        Setting(
            "Day/night",
            "Night uses infrared light to see in the dark, usually without colours. Auto switches when it gets dark or light.",
            below = {
                Choice(
                    options = listOf("auto", "day", "night"),
                    selected = vm.chosen(CameraController.DAY_NIGHT, mode),
                    label = { it.replaceFirstChar(Char::uppercase) },
                ) { vm.change(CameraController.DAY_NIGHT, it, mode) }
            },
        )
    }
    if (config.has("privacy")) Toggle(
        vm, "Privacy screen", "Covers the picture, in the live view and in recordings, until you turn it off again.",
        CameraController.PRIVACY, config.optJSONObject("privacy")?.optBoolean("enabled") ?: false,
    )
    val image = config.optJSONObject("image") ?: return
    for ((key, label) in listOf(
        "brightness" to "Brightness",
        "contrast" to "Contrast",
        "saturation" to "Saturation",
        "sharpness" to "Sharpness",
        "ae_compensation" to "Exposure",
    )) {
        if (image.has(key)) Level(vm, label, "image/${key.replace('_', '-')}", image.optInt(key, 128))
    }
    if (image.has("core_wb_mode")) {
        val current = image.optInt("core_wb_mode")
        Setting("White balance", "Choose the kind of light if white things look coloured. Auto adapts by itself.") {
            ValueMenu(
                // The camera's numbers 1 and 9 stand for gains set by hand, which the web interface has.
                options = ((0..8) - 1 + current).distinct().sorted(),
                selected = vm.chosen("image/core-wb-mode", current),
                text = { WHITE_BALANCE.getOrElse(it) { _ -> "$it" } },
            ) { vm.change("image/core-wb-mode", it, current) }
        }
    }
    if (image.has("hflip")) Toggle(vm, "Flip horizontally", null, "image/hflip", image.optBoolean("hflip"))
    if (image.has("vflip")) Toggle(vm, "Flip vertically", "For a camera that hangs upside down, turn on both flips.", "image/vflip", image.optBoolean("vflip"))
    if (image.has("anti_flicker")) {
        val current = image.optInt("anti_flicker")
        Setting(
            "Anti-flicker",
            "If lamps flicker in the picture, choose the frequency of your mains power: 60 Hz in North America, 50 Hz in most other places.",
            below = {
                Choice(
                    options = listOf(0, 1, 2),
                    selected = vm.chosen("image/anti-flicker", current),
                    label = { listOf("Off", "50 Hz", "60 Hz").getOrElse(it) { _ -> "$it" } },
                ) { vm.change("image/anti-flicker", it, current) }
            },
        )
    }
}

/** What concerns only the app, whichever camera is connected; it counts at once. */
@Composable
private fun AppSection(vm: CameraController) {
    // Until a camera says otherwise, all are to choose from.
    val joystick = vm.motors?.continuous != false
    Section("App")
    Setting("Live sound", "Plays the camera's sound on this phone while you watch. Recordings are not affected.") {
        Switch(vm.sound, onCheckedChange = vm::changeSound)
    }
    Setting(
        "Pan and tilt controls",
        "Arrows: tap an arrow to move one step, hold it to keep moving.\n\n" +
            "Aim: draw an arrow on the picture. When you let go, the camera turns until what is at the arrow's tip is where the arrow began. A tap turns the camera until that point is in the middle.\n\n" +
            "Joystick: drag and hold; the camera turns that way until you let go, faster the further you drag." +
            if (joystick) "" else " This camera's firmware cannot do that: it takes Thingino with kernel 7.",
        below = {
            Choice(
                PanControl.entries, vm.panControlNow ?: vm.panControl, { it.name },
                available = { it != PanControl.Joystick || joystick },
            ) { vm.changePanControl(it) }
        },
    )
}

/**
 * A setting as a list item: its name, an ⓘ if it needs explaining, its control at the end, and below
 * it what needs the width, such as options side by side or a slider.
 */
@Composable
private fun Setting(
    label: String,
    info: String? = null,
    modifier: Modifier = Modifier,
    below: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(modifier, supportingContent = below, trailingContent = trailing) { Headline(label, info) }
}

@Composable
private fun Headline(label: String, info: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (info != null) Info(info)
    }
}

/** Whether the settings' controls take input: not while a change waits for the camera. */
private val LocalEnabled = compositionLocalOf { true }

/** A setting that is on or off; [path] and [current] as in [CameraController.change]. */
@Composable
private fun Toggle(vm: CameraController, label: String, info: String?, path: String, current: Boolean) {
    // Only the switch toggles, not the whole row.
    Setting(label, info) {
        Switch(vm.chosen(path, current), onCheckedChange = { vm.change(path, it, current) }, enabled = LocalEnabled.current)
    }
}

/** 0–255; the camera's neutral value is 128, which Reset returns to. */
@Composable
private fun Level(vm: CameraController, label: String, path: String, current: Int) {
    val enabled = LocalEnabled.current
    val chosen = vm.chosen(path, current)
    val slider = remember { SliderState(chosen.toFloat().coerceIn(0f, 255f), trackRange = 0f..255f) }
    LaunchedEffect(chosen) { slider.value = chosen.toFloat().coerceIn(0f, 255f) }
    Setting(
        label,
        below = {
            Slider(
                slider, { slider.value = it },
                enabled = enabled,
                onValueChangeFinished = { vm.change(path, slider.value.roundToInt(), current) },
            )
        },
    ) {
        // Always there, so the slider keeps its length; only needed away from neutral.
        TextButton(
            onClick = { slider.value = 128f; vm.change(path, 128, current) },
            enabled = enabled && slider.value.roundToInt() != 128,
        ) { Text("Reset") }
    }
}

/** A whole number within [range] with its [unit]; what is typed counts at once if it is one. */
@Composable
private fun NumberRow(
    vm: CameraController, label: String, info: String, path: String, current: Int, unit: String, range: IntRange,
) {
    val chosen = vm.chosen(path, current)
    var text by remember { mutableStateOf(chosen.toString()) }
    fun number() = text.toIntOrNull()?.takeIf { it in range }
    LaunchedEffect(chosen) { if (number() != chosen) text = chosen.toString() }
    val focus = LocalFocusManager.current
    Setting(label, info) {
        OutlinedTextField(
            text,
            {
                text = it.filter(Char::isDigit).take(6)
                number()?.let { n -> vm.change(path, n, current) }
            },
            enabled = LocalEnabled.current,
            singleLine = true,
            isError = number() == null,
            suffix = { Text(unit) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            // What is no valid number gives way to the last one that was.
            modifier = Modifier.width(128.dp).onFocusChanged { if (!it.isFocused) text = chosen.toString() },
        )
    }
}

/** A choice from a list: the value on a button, the options in a menu that marks it. */
@Composable
private fun <T> ValueMenu(options: List<T>, selected: T, text: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = LocalEnabled.current) {
            Text(text(selected), maxLines = 1)
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(text(option)) },
                    trailingIcon = { if (option == selected) Icon(Icons.Default.Check, contentDescription = "Selected") },
                    onClick = { open = false; if (option != selected) onSelect(option) },
                )
            }
        }
    }
}

/** A few options side by side, as wide as the list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(
    options: List<T>, selected: T, label: (T) -> String, available: (T) -> Boolean = { true }, onSelect: (T) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { if (option != selected) onSelect(option) },
                enabled = LocalEnabled.current && available(option),
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                // The fill shows the selected option; a check would push the label off centre.
                icon = {},
            ) { Text(label(option), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** An ⓘ that explains the setting beside it in a pop-up. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Info(text: String) {
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { RichTooltip { Text(text) } },
        state = state,
    ) {
        IconButton(onClick = { scope.launch { state.show() } }) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = "About this setting",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** The licences of the libraries in the app, collected at build time by AboutLibraries. */
@Composable
private fun LicensesScreen(onBack: () -> Unit) {
    val libraries by produceLibraries(R.raw.aboutlibraries)
    Page("Open source licenses", onBack) { padding ->
        LibrariesContainer(
            libraries,
            Modifier.fillMaxSize(),
            contentPadding = padding,
            detailMode = LibraryDetailMode.Sheet,
        )
    }
}

/** The app's log, to read and to copy. */
@Composable
private fun LogScreen(onBack: () -> Unit) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val lines = AppLog.lines
    Page(
        "Log",
        onBack,
        actions = {
            TextButton(
                onClick = { clipboard.setPrimaryClip(ClipData.newPlainText("Log", lines.joinToString("\n"))) },
                enabled = lines.isNotEmpty(),
            ) { Text("Copy") }
        },
    ) { padding ->
        // The newest entries are at the end, which shows first.
        LazyColumn(Modifier.padding(padding).fillMaxSize(), state = rememberLazyListState(lines.size)) {
            items(lines) {
                Text(
                    it,
                    Modifier.padding(horizontal = PageMargin, vertical = 2.dp),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ReportDialog(onDismiss: () -> Unit, onReport: (comment: String, log: Boolean) -> Unit) {
    var comment by remember { mutableStateOf("") }
    var log by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Report issue") },
        text = {
            Column {
                OutlinedTextField(
                    comment, { comment = it.take(1000) },
                    label = { Text("Comment") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth().toggleable(log, role = Role.Checkbox) { log = it }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(log, onCheckedChange = null)
                    Text("Include log", style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onReport(comment, log) }) { Text("Open GitHub") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun About(vm: CameraController, onLicenses: () -> Unit, onLog: () -> Unit) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    var reporting by remember { mutableStateOf(false) }
    fun open(url: String) = try {
        uri.openUri(url)
    } catch (e: IllegalArgumentException) {
        // No browser.
        AppLog.warn("Open link", e)
        vm.message = "No app to open the link"
    }
    HorizontalDivider(Modifier.padding(top = 24.dp, bottom = 8.dp))
    Column(Modifier.padding(horizontal = PageMargin)) {
        OneLine(
            "${stringResource(R.string.app_name)} $version, GNU GPL v3 or later",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextLink("Report issue") { reporting = true }
            TextLink("Log", onLog)
            TextLink("Source") { open(REPOSITORY) }
            TextLink("Licenses", onLicenses)
        }
    }
    if (reporting) {
        ReportDialog(
            onDismiss = { reporting = false },
            onReport = { comment, log ->
                reporting = false
                val device = (vm.connection as? Connection.Connected)?.device
                open(issueUrl(comment, version, device, if (log) AppLog.lines else emptyList()))
            },
        )
    }
}

@Composable
private fun TextLink(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(0.dp)) { Text(text, maxLines = 1) }
}
