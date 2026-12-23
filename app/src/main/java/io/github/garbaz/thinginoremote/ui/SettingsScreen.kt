package io.github.garbaz.thinginoremote.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import io.github.garbaz.thinginoremote.Connection
import io.github.garbaz.thinginoremote.LocalNetwork
import io.github.garbaz.thinginoremote.MotorParams
import io.github.garbaz.thinginoremote.PanControl
import io.github.garbaz.thinginoremote.R
import io.github.garbaz.thinginoremote.REPOSITORY
import io.github.garbaz.thinginoremote.SavedCamera
import io.github.garbaz.thinginoremote.issueUrl
import io.github.garbaz.thinginoremote.objects
import java.math.BigDecimal
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.json.JSONObject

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
    Page("Settings", onBack, loading = vm.applying, snackbar = rememberMessages(vm)) { padding ->
        Column(Modifier.padding(padding).verticalScroll(scroll).padding(bottom = 32.dp)) {
            CamerasSection(vm)
            if (vm.connection is Connection.Connected) {
                // While a change is applied, the controls wait for the camera's answer.
                CompositionLocalProvider(LocalEnabled provides !vm.applying) {
                    val video = vm.recorder?.optJSONObject("video")
                    val storage = vm.config?.optJSONObject("storage")
                    when {
                        video != null -> RecordingSection(vm, video)
                        storage != null -> StorageSection(vm, storage)
                    }
                    vm.micEnabled?.let { MicrophoneSection(vm, it) }
                    vm.config?.let { config ->
                        config.optJSONObject("motion")?.let { MotionSection(vm, config, it) }
                        ImageSection(vm, config)
                    }
                }
                vm.motors?.let { PanTiltSection(vm, it) }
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
                OutlinedTextField(
                    address, { address = it },
                    label = { Text("Address") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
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

/** The camera's video recorder, in the terms of its web interface. */
@Composable
private fun RecordingSection(vm: CameraController, video: JSONObject) {
    Section("Recording")
    QualitySettings(vm)
    val mount = video.optString("mount")
    val mounts = vm.recorder?.optJSONArray("mounts")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
    Setting("Storage mount", "Where the camera writes its recordings.") {
        ValueMenu(
            options = mounts.filter { it.isNotEmpty() },
            selected = mount,
            text = { it.ifEmpty { "Select a mount" } },
        ) { vm.changeRecorder { put("mount", it) } }
    }
    ClipDuration(video.optInt("duration", 60)) { vm.changeRecorder { put("duration", it) } }
    RecordOnBoot(video.optBoolean("autostart")) { vm.setRecordOnBoot(it) }
    Toggle("Storage manager", "Deletes the oldest recordings so the storage never runs full.", video.optBoolean("cleanup_enabled")) {
        vm.changeRecorder { put("cleanup_enabled", it) }
    }
    if (video.optBoolean("cleanup_enabled")) {
        NumberRow(
            "Storage limit",
            "Above this, the oldest recordings are deleted.",
            video.optInt("limit", 15), "GB", 1..1024,
        ) { vm.changeRecorder { put("limit", it) } }
        NumberRow(
            "Minimum free space",
            "Below this much free space, the oldest recordings are deleted.",
            video.optInt("min_free_mb", 500), "MB", 50..102400,
        ) { vm.changeRecorder { put("min_free_mb", it) } }
        NumberRow(
            "Storage check interval",
            "How often the storage manager checks the two limits above.",
            video.optInt("check_interval", 60), "s", 10..3600,
        ) { vm.changeRecorder { put("check_interval", it) } }
    }
}

/** Recording as the agent has it where prudynt's recorder page is missing (raptor). */
@Composable
private fun StorageSection(vm: CameraController, storage: JSONObject) {
    Section("Recording")
    QualitySettings(vm)
    if (storage.has("duration")) ClipDuration(storage.optInt("duration", 60)) {
        vm.setSetting("Clip duration", "storage/duration", "duration", it)
    }
    if (storage.has("autostart")) RecordOnBoot(storage.optBoolean("autostart")) { vm.setRecordOnBoot(it) }
}

@Composable
private fun ClipDuration(duration: Int, onChange: (Int) -> Unit) {
    Setting("Clip duration", "A recording continues in a new file after this long.") {
        ValueMenu(
            options = (listOf(1, 2, 5, 10, 15, 30, 60).map { it * 60 } + duration).distinct().sorted(),
            selected = duration,
            text = { s -> if (s % 60 == 0) "${s / 60} min" else "$s s" },
            onSelect = onChange,
        )
    }
}

@Composable
private fun RecordOnBoot(on: Boolean, onChange: (Boolean) -> Unit) =
    Toggle("Start recording on boot", "Also after a power cut.", on, onChange)

@Composable
private fun MicrophoneSection(vm: CameraController, on: Boolean) {
    Section("Sound")
    Toggle("Microphone", "Off, neither the recordings nor the preview have sound.", on) { vm.setMicrophone(it) }
}

@Composable
private fun MotionSection(vm: CameraController, config: JSONObject, motion: JSONObject) {
    Section("Motion detection")
    Toggle(
        "Detect motion",
        "What the camera does then, such as sending a message, is set in its web interface.",
        motion.optBoolean("enabled"),
    ) { vm.setSetting("Motion detection", "motion/enabled", "enabled", it) }
    // The ranges of the two streamers; raptor reports nothing while its default, 3, is in use.
    val raptor = config.optJSONObject("backend")?.optString("name") == "raptor"
    val sensitivity = vm.motionSensitivity ?: if (raptor) 3 else return
    val enabled = LocalEnabled.current
    val range = if (raptor) 0..4 else 1..8
    val slider = remember(range) {
        SliderState(sensitivity.toFloat(), steps = range.last - range.first - 1, trackRange = range.first.toFloat()..range.last.toFloat())
    }
    LaunchedEffect(enabled, sensitivity) { if (enabled) slider.value = sensitivity.toFloat() }
    Setting("Sensitivity", below = {
        Slider(
            slider, { slider.value = it },
            enabled = enabled,
            onValueChangeFinished = {
                val value = slider.value.roundToInt()
                if (value != sensitivity) vm.changeMotionSensitivity(value)
            },
        )
    })
}

/** Some settings only take effect once the camera's streamer starts anew. */
@Composable
private fun RestartDialog(vm: CameraController) {
    AlertDialog(
        onDismissRequest = vm::postponeRestart,
        title = { Text("Restart the streamer?") },
        text = { Text("The change takes effect once the camera's streamer restarts. Preview and recording stop meanwhile.") },
        confirmButton = { TextButton(onClick = vm::restartStreamer) { Text("Restart") } },
        dismissButton = { TextButton(onClick = vm::postponeRestart) { Text("Later") } },
    )
}

/** The quality of the main stream, which is the one recorded. */
@Composable
private fun QualitySettings(vm: CameraController) {
    val stream = vm.config?.optJSONArray("streams").objects().firstOrNull { it.optInt("id") == CameraController.MAIN_STREAM } ?: return
    val sensor = vm.sensor
    // A file has one format from start to end.
    CompositionLocalProvider(LocalEnabled provides (LocalEnabled.current && vm.state?.recording != true)) {
        val size = stream.optInt("width") to stream.optInt("height")
        if (sensor != null && size.first > 0) Setting("Resolution", RECORDING_INFO) {
            ValueMenu(
                options = (sensor.sizes + size).distinct().sortedByDescending { it.second },
                selected = size,
                text = { (width, height) -> "$width × $height" },
            ) { (width, height) -> vm.changeMainStream("Resolution", "width" to width, "height" to height) }
        }
        val fps = stream.optInt("fps")
        if (fps > 0) Setting("Frame rate") {
            val most = sensor?.fps ?: 30
            ValueMenu(
                options = (listOf(5, 10, 15, 20, 25, 30, 60).filter { it <= most } + fps).distinct().sorted(),
                selected = fps,
                text = { "$it fps" },
            ) { vm.changeMainStream("Frame rate", "fps" to it) }
        }
        val bitrate = stream.optInt("bitrate")
        if (bitrate > 0) Setting("Bitrate", "Higher looks better and fills the storage faster: 1 Mbit/s takes about 0.45 GB per hour.") {
            // raptor counts in bit/s, prudynt in kbit/s.
            val unit = if (bitrate >= 100_000) 1_000 else 1
            ValueMenu(
                options = (listOf(500, 1000, 2000, 3000, 4000, 6000, 8000).map { it * unit } + bitrate).distinct().sorted(),
                selected = bitrate,
                text = { "${BigDecimal(it / unit).movePointLeft(3).stripTrailingZeros().toPlainString()} Mbit/s" },
            ) { vm.changeMainStream("Bitrate", "bitrate" to it) }
        }
        val format = stream.optString("format")
        // The older chips only encode H.264.
        val model = (vm.connection as? Connection.Connected)?.device?.model.orEmpty()
        val formats = if (Regex("_t(10|20|21|23)").containsMatchIn(model)) listOf("H264") else listOf("H264", "H265")
        if (format.isNotEmpty()) Setting("Encoding", "H.265 looks better at the same bitrate, but not every program plays it.") {
            ValueMenu(
                options = (formats + format).distinct(),
                selected = format,
                text = { it.replace("H26", "H.26") },
            ) { vm.changeMainStream("Encoding", "format" to it) }
        }
    }
}

private const val RECORDING_INFO = "This and the next three are for recordings and snapshots, not the preview. They cannot be changed while recording."

@Composable
private fun ImageSection(vm: CameraController, config: JSONObject) {
    Section("Image")
    // Cameras differ: what one does not report, it does not have.
    val force = config.optJSONObject("daynight")?.let { if (it.isNull("force_mode")) null else it.optString("force_mode") }
    if (config.has("daynight")) Setting("Day/night", "Auto switches to infrared night vision when it gets dark.", below = {
        Choice(
            options = listOf("auto", "day", "night"),
            selected = force ?: "auto",
            label = { it.replaceFirstChar(Char::uppercase) },
        ) { vm.setDayNight(it) }
    })
    val privacy = config.optJSONObject("privacy")?.optBoolean("enabled") ?: false
    if (config.has("privacy")) Toggle("Privacy screen", "Blanks the picture and the recordings until switched off.", privacy) {
        vm.setPrivacy(it)
    }
    val image = config.optJSONObject("image") ?: return
    fun patch(key: String, value: Any) = vm.setSetting("Image", "image/" + key.replace('_', '-'), key, value)
    for ((key, label) in listOf(
        "brightness" to "Brightness",
        "contrast" to "Contrast",
        "saturation" to "Saturation",
        "sharpness" to "Sharpness",
    )) {
        if (image.has(key)) Level(label, image.optInt(key, 128)) { patch(key, it) }
    }
    if (image.has("hflip")) Toggle("Flip horizontally", null, image.optBoolean("hflip")) { patch("hflip", it) }
    if (image.has("vflip")) Toggle("Flip vertically", null, image.optBoolean("vflip")) { patch("vflip", it) }
    if (image.has("anti_flicker")) Setting(
        "Anti-flicker",
        "Set it to the frequency of your mains power, so lamps on it don't flicker in the picture.",
        below = {
            Choice(
                options = listOf(0, 1, 2),
                selected = image.optInt("anti_flicker"),
                label = { listOf("Off", "50 Hz", "60 Hz")[it] },
            ) { patch("anti_flicker", it) }
        },
    )
}

@Composable
private fun PanTiltSection(vm: CameraController, motors: MotorParams) {
    Section("Pan and tilt")
    Setting(
        "Preview controls",
        "Arrows move the camera in steps. Aim: draw an arrow on the picture; when the finger lifts, the camera " +
            "moves by it, so that what is at its tip comes to where it began. Joystick turns the camera for as " +
            "long as a finger drags, faster the longer the arrow. " +
            "Joystick needs the continuous moves of Thingino's motor daemon v2, " +
            "which only firmware with kernel 7 has (the experimental camera profiles with _k7 in their name); " +
            "with kernel 3.10 or 4.4, Thingino has the older daemon.",
        below = {
            Choice(
                PanControl.entries, vm.panControlNow ?: PanControl.Aim, { it.name },
                available = { it != PanControl.Joystick || motors.continuous },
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

@Composable
private fun Toggle(label: String, info: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    // Only the switch toggles, not the whole row.
    Setting(label, info) { Switch(checked, onCheckedChange = onChange, enabled = LocalEnabled.current) }
}

/**
 * 0–255, the camera's neutral value is 128, which Reset returns to. Sent when the slider is let go; the slider stays where it
 * was let go until the camera's value replaces it.
 */
@Composable
private fun Level(label: String, value: Int, onChange: (Int) -> Unit) {
    val enabled = LocalEnabled.current
    val slider = remember { SliderState(value.toFloat().coerceIn(0f, 255f), trackRange = 0f..255f) }
    // Once the camera has answered, the slider shows its value.
    LaunchedEffect(enabled, value) { if (enabled) slider.value = value.toFloat().coerceIn(0f, 255f) }
    Setting(
        label,
        below = {
            Slider(
                slider, { slider.value = it },
                enabled = enabled,
                onValueChangeFinished = { onChange(slider.value.roundToInt()) },
            )
        },
    ) {
        // Always there, so the slider keeps its length; only needed away from neutral.
        TextButton(
            onClick = { slider.value = 128f; onChange(128) },
            enabled = enabled && slider.value.roundToInt() != 128,
        ) { Text("Reset") }
    }
}

/** A whole number within [range] with its [unit], sent on Done or when the field loses focus. */
@Composable
private fun NumberRow(label: String, info: String, value: Int, unit: String, range: IntRange, onChange: (Int) -> Unit) {
    val enabled = LocalEnabled.current
    var text by remember { mutableStateOf(value.toString()) }
    // Once the camera has answered, the field shows its value.
    LaunchedEffect(enabled, value) { if (enabled) text = value.toString() }
    val parsed = text.toIntOrNull()?.takeIf { it in range }
    val focus = LocalFocusManager.current
    Setting(label, info) {
        OutlinedTextField(
            text, { text = it.filter(Char::isDigit).take(6) },
            enabled = enabled,
            singleLine = true,
            isError = parsed == null,
            suffix = { Text(unit) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.width(128.dp).onFocusChanged {
                if (!it.isFocused) {
                    if (parsed != null && parsed != value) onChange(parsed) else text = value.toString()
                }
            },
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
