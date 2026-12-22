package io.github.garbaz.thinginoremote.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.mikepenz.aboutlibraries.ui.compose.android.produceLibraries
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.variant.LibraryDetailMode
import io.github.garbaz.thinginoremote.CameraController
import io.github.garbaz.thinginoremote.Connection
import io.github.garbaz.thinginoremote.LocalNetwork
import io.github.garbaz.thinginoremote.MotorParams
import io.github.garbaz.thinginoremote.PanControl
import io.github.garbaz.thinginoremote.R
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val REPOSITORY = "https://github.com/Garbaz/thingino-remote"

/** Full-screen settings page: the camera's settings as a list, one [Setting] each. */
@Composable
fun SettingsScreen(vm: CameraController, onBack: () -> Unit) {
    // Outside the branch below, so the position is kept while the licences are open.
    val scroll = rememberScrollState()
    var showLicenses by remember { mutableStateOf(false) }
    if (showLicenses) {
        LicensesScreen(onBack = { showLicenses = false })
        return
    }
    Page("Settings", onBack, loading = vm.applying, snackbar = rememberMessages(vm)) { padding ->
        Column(Modifier.padding(padding).verticalScroll(scroll).padding(bottom = 32.dp)) {
            ConnectionSection(vm)
            if (vm.connection is Connection.Connected) {
                // While a change is applied, the controls wait for the camera's answer.
                CompositionLocalProvider(LocalEnabled provides !vm.applying) {
                    val video = vm.recorder?.optJSONObject("video")
                    val storage = vm.config?.optJSONObject("storage")
                    when {
                        video != null -> RecordingSection(vm, video)
                        storage != null -> StorageSection(vm, storage)
                    }
                    vm.config?.let { ImageSection(vm, it) }
                }
                vm.motors?.let { PanTiltSection(vm, it) }
            }
            About(onLicenses = { showLicenses = true })
        }
    }
}

@Composable
private fun ConnectionSection(vm: CameraController) {
    var host by remember { mutableStateOf(vm.settings.host) }
    val keyField = rememberTextFieldState(vm.settings.apiKey)
    val key = keyField.text.toString().trim()
    var showKey by remember { mutableStateOf(false) }
    var disconnecting by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    // Asked for when first connecting, not before: only then does the app need the local network.
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        vm.onLocalNetworkAccess(allowed)
        vm.configure(host, key)
    }
    fun connect() {
        focus.clearFocus()
        if (LocalNetwork.allowed(context)) vm.configure(host, key) else request.launch(LocalNetwork.PERMISSION)
    }
    Section("Connection")
    Column(Modifier.padding(horizontal = PageMargin), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            host, { host = it.trim() },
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
            onKeyboardAction = { connect() },
            modifier = Modifier.fillMaxWidth(),
        )
        // The path links to the web interface's page with the key, at the address entered above.
        val path = "Settings → Web Interface → API Access"
        Text(
            buildAnnotatedString {
                append("In the web interface: ")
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
    // With what the fields hold: connected, the button shows it and offers to disconnect.
    val connection = vm.connection
    val current = host == vm.settings.host && key == vm.settings.apiKey && connection != Connection.NotConfigured
    Row(
        Modifier.padding(horizontal = PageMargin, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when {
            current && connection is Connection.Connected -> FilledTonalButton(onClick = { disconnecting = true }) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Text("Connected", Modifier.padding(start = ButtonDefaults.IconSpacing), maxLines = 1)
            }
            current && connection == Connection.Connecting -> FilledTonalButton(onClick = {}, enabled = false) {
                Text("Connecting", maxLines = 1)
            }
            else -> Button(onClick = ::connect, enabled = host.isNotEmpty() && key.isNotEmpty()) {
                Text("Connect", maxLines = 1)
            }
        }
        if (current) {
            val failed = connection is Connection.Failed || connection == Connection.NoLocalNetwork
            OneLine(
                when (connection) {
                    is Connection.Connected -> connection.device.model
                    is Connection.Failed -> connection.message
                    Connection.NoLocalNetwork -> "No access to the local network"
                    else -> ""
                },
                Modifier.weight(1f),
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    // Connect asks again, until Android stops asking.
    if (current && connection == Connection.NoLocalNetwork) {
        Box(Modifier.padding(horizontal = PageMargin)) { AppSettingsButton() }
    }
    if (disconnecting) {
        val name = (connection as? Connection.Connected)?.device?.name ?: "the camera"
        AlertDialog(
            onDismissRequest = { disconnecting = false },
            title = { Text("Disconnect from $name?") },
            confirmButton = { TextButton(onClick = { disconnecting = false; vm.disconnect() }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { disconnecting = false }) { Text("Cancel") } },
        )
    }
}

/** The camera's video recorder, in the terms of its web interface. */
@Composable
private fun RecordingSection(vm: CameraController, video: JSONObject) {
    Section("Recording")
    val mount = video.optString("mount")
    val mounts = vm.recorder?.optJSONArray("mounts")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
    Setting("Storage mount", "Select the SD card or share used for recordings") {
        ValueMenu(
            options = mounts.filter { it.isNotEmpty() },
            selected = mount,
            text = { it.ifEmpty { "Select a mount" } },
        ) { vm.changeRecorder { put("mount", it) } }
    }
    StreamChoice(vm, video.optInt("channel")) { vm.changeRecorder { put("channel", it) } }
    val duration = video.optInt("duration", 60)
    Setting("Clip duration", "A recording continues in a new file after this long.") {
        ValueMenu(
            options = (listOf(1, 2, 5, 10, 15, 30, 60).map { it * 60 } + duration).distinct().sorted(),
            selected = duration,
            text = { s -> if (s % 60 == 0) "${s / 60} min" else "$s s" },
        ) { vm.changeRecorder { put("duration", it) } }
    }
    Toggle("Start recording on boot", "Also after a power cut.", video.optBoolean("autostart")) {
        vm.changeRecorder { put("autostart", it) }
    }
    Toggle("Storage manager", "Automatically deletes oldest recordings.", video.optBoolean("cleanup_enabled")) {
        vm.changeRecorder { put("cleanup_enabled", it) }
    }
    if (video.optBoolean("cleanup_enabled")) {
        NumberRow(
            "Storage limit",
            "Maximum total space recordings may occupy; oldest clips are removed first when exceeded",
            video.optInt("limit", 15), "GB", 1..1024,
        ) { vm.changeRecorder { put("limit", it) } }
        NumberRow(
            "Minimum free space",
            "Oldest recordings are removed to keep at least this much space free on the storage target",
            video.optInt("min_free_mb", 500), "MB", 50..102400,
        ) { vm.changeRecorder { put("min_free_mb", it) } }
        NumberRow(
            "Storage check interval",
            "How often the storage manager checks free space and enforces limits",
            video.optInt("check_interval", 60), "s", 10..3600,
        ) { vm.changeRecorder { put("check_interval", it) } }
    }
}

/** Recording as the agent has it where prudynt's recorder page is missing (raptor). */
@Composable
private fun StorageSection(vm: CameraController, storage: JSONObject) {
    Section("Recording")
    StreamChoice(vm, storage.takeUnless { it.isNull("channel") }?.optInt("channel")) {
        vm.setStorage("channel", "channel", it)
    }
    TextRow("Recording folder", "Recordings go into folders per day and hour below it.", storage.optString("device_path")) {
        vm.setStorage("device-path", "device_path", it)
    }
}

/** Which stream to record, each by its height; none chosen where the camera has no setting yet. */
@Composable
private fun StreamChoice(vm: CameraController, selected: Int?, onSelect: (Int) -> Unit) {
    val streams = vm.state?.streams.orEmpty().filter { it.enabled }
    if (streams.isEmpty()) return
    Setting("Stream to record", below = {
        Choice(
            options = streams.map { it.id },
            selected = selected,
            label = { id ->
                val name = when (id) {
                    0 -> "Main"
                    1 -> "Sub"
                    else -> "Stream $id"
                }
                "$name ${streams.first { it.id == id }.height}p"
            },
        ) { it?.let(onSelect) }
    })
}

@Composable
private fun ImageSection(vm: CameraController, config: JSONObject) {
    Section("Image")
    val force = config.optJSONObject("daynight")?.let { if (it.isNull("force_mode")) null else it.optString("force_mode") }
    Setting("Day/night", "Auto switches to infrared night vision when it gets dark.", below = {
        Choice(
            options = listOf("auto", "day", "night"),
            selected = force ?: "auto",
            label = { it.replaceFirstChar(Char::uppercase) },
        ) { vm.setDayNight(it) }
    })
    val privacy = config.optJSONObject("privacy")?.optBoolean("enabled") ?: false
    Toggle("Privacy screen", "Blanks the picture and the recordings until switched off.", privacy) {
        vm.patchConfig(JSONObject().put("privacy", JSONObject().put("enabled", it)))
    }
    val image = config.optJSONObject("image") ?: return
    fun patch(key: String, value: Any) = vm.patchConfig(JSONObject().put("image", JSONObject().put(key, value)))
    for ((key, label) in listOf(
        "brightness" to "Brightness",
        "contrast" to "Contrast",
        "saturation" to "Saturation",
        "sharpness" to "Sharpness",
    )) {
        Level(label, image.optInt(key, 128)) { patch(key, it) }
    }
    Toggle("Flip horizontally", null, image.optBoolean("hflip")) { patch("hflip", it) }
    Toggle("Flip vertically", null, image.optBoolean("vflip")) { patch("vflip", it) }
    Setting(
        "Anti-flicker",
        "Against flickering under lamps: 50 Hz in Europe and most of the world, 60 Hz in the Americas.",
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
        "Drag turns the camera while a finger drags on the picture, faster the longer the arrow. " +
            "It needs a camera whose motors turn continuously (thingino-motors v2).",
        below = {
            CompositionLocalProvider(LocalEnabled provides motors.continuous) {
                Choice(PanControl.entries, vm.panControlNow ?: PanControl.Arrows, { it.name }) { vm.changePanControl(it) }
            }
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
    val slider = remember { SliderState(value.toFloat(), trackRange = 0f..255f) }
    // Once the camera has answered, the slider shows its value.
    LaunchedEffect(enabled, value) { if (enabled) slider.value = value.toFloat() }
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

/** A line of text, sent on Done or when the field loses focus; empty is not sent. */
@Composable
private fun TextRow(label: String, info: String, value: String, onChange: (String) -> Unit) {
    val enabled = LocalEnabled.current
    var text by remember { mutableStateOf(value) }
    // Once the camera has answered, the field shows its value.
    LaunchedEffect(enabled, value) { if (enabled) text = value }
    val focus = LocalFocusManager.current
    ListItem(supportingContent = {
        OutlinedTextField(
            text, { text = it },
            enabled = enabled,
            singleLine = true,
            isError = text.isBlank(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().onFocusChanged {
                if (!it.isFocused) {
                    val v = text.trim()
                    if (v.isNotEmpty() && v != value) onChange(v) else text = value
                }
            },
        )
    }) { Headline(label, info) }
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
private fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { if (option != selected) onSelect(option) },
                enabled = LocalEnabled.current,
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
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

@Composable
private fun About(onLicenses: () -> Unit) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    HorizontalDivider(Modifier.padding(top = 24.dp, bottom = 8.dp))
    Column(Modifier.padding(horizontal = PageMargin)) {
        OneLine(
            "${stringResource(R.string.app_name)} $version, GNU GPL v3 or later",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Link("Source code") { uri.openUri(REPOSITORY) }
            Link("Open source licenses", onLicenses)
    }
    }
}

@Composable
private fun Link(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(0.dp)) { Text(text, maxLines = 1) }
}
