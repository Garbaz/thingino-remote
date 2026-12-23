package io.github.garbaz.thinginoremote

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

sealed interface Connection {
    data object NotConfigured : Connection

    /** The user disconnected; nothing is sent until they connect again. */
    data object Disconnected : Connection

    /** Android 17 and later: the user has not allowed the app to reach the local network. */
    data object NoLocalNetwork : Connection
    data object Connecting : Connection
    data class Connected(val device: Device) : Connection
    data class Failed(val message: String) : Connection
}

/**
 * Owns the connection to the camera and everything known about it, for the whole process.
 *
 * The camera does all the work: recordings run on it and continue without this app. While a
 * screen is visible, the camera's state is polled (this firmware has no working event stream).
 */
class CameraController(private val app: Application) {
    val settings = Settings(app)

    // Nothing a camera answers may end the app: what no one caught is logged and shown.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e ->
            AppLog.warn("Unexpected error", e)
            message = "Unexpected error: ${e.message ?: e.javaClass.simpleName}"
        },
    )

    /** What is asked of the current camera; connecting anew ends it, so no late answer mixes with the next camera's. */
    private var session = SupervisorJob()

    private fun launchInSession(block: suspend CoroutineScope.() -> Unit) = scope.launch(session, block = block)

    var cameras by mutableStateOf(settings.cameras); private set

    /** The camera the app talks to. */
    val camera get() = cameras.selected

    private fun save(cameras: Cameras) {
        settings.cameras = cameras
        this.cameras = cameras
    }

    var connection by mutableStateOf<Connection>(Connection.NotConfigured); private set

    private var localNetworkAllowed = true

    /** The activity reports the local network permission; access to the camera depends on it. */
    fun onLocalNetworkAccess(allowed: Boolean) {
        if (allowed == localNetworkAllowed) return
        localNetworkAllowed = allowed
        connect()
    }

    var api by mutableStateOf<CameraApi?>(null); private set

    var state by mutableStateOf<CameraState?>(null); private set
    var position by mutableStateOf<Position?>(null); private set

    /** Null until known, and where the camera has none. */
    var motors by mutableStateOf<MotorParams?>(null); private set
    var presets by mutableStateOf<List<Preset>>(emptyList()); private set

    /** The camera's persisted settings; null until loaded. */
    var config by mutableStateOf<JSONObject?>(null); private set

    /** The video recorder's settings and the mounts it can record to; null until loaded. */
    var recorder by mutableStateOf<JSONObject?>(null); private set

    /** Settings [config] leaves out; null where the camera has none. */
    var micEnabled by mutableStateOf<Boolean?>(null); private set
    var motionSensitivity by mutableStateOf<Int?>(null); private set

    var sensor by mutableStateOf<Sensor?>(null); private set

    /** A changed setting waits for the camera's streamer to be restarted. */
    var restartNeeded by mutableStateOf(false); private set

    /** The RTSP address of the substream, with its login, for the preview. */
    var previewUri by mutableStateOf<Uri?>(null); private set

    var message by mutableStateOf<String?>(null)

    /** A command is running; the controls wait for it. */
    var busy by mutableStateOf(false); private set

    /** A settings change is on its way to the camera, and its settings are read back afterwards. */
    var applying by mutableStateOf(false); private set

    var step by mutableStateOf(settings.step); private set

    /** Recording is being started or stopped; the camera takes a moment. */
    var recordPending by mutableStateOf(false); private set

    var takingSnapshot by mutableStateOf(false); private set

    /** The picture just taken, in the cache; null once dealt with. */
    var snapshot by mutableStateOf<File?>(null); private set

    /** A screen is visible; the preview only plays meanwhile. */
    var visible by mutableStateOf(false); private set
    private var poller: Job? = null

    init {
        connect()
    }

    /** The preferred way to pan and tilt; [panControlNow] is what the camera gets. */
    var panControl by mutableStateOf(settings.panControl); private set

    /** The preference, or aiming where the camera cannot be steered continuously; null until known. */
    val panControlNow: PanControl?
        get() = motors?.let { if (panControl == PanControl.Joystick && !it.continuous) PanControl.Aim else panControl }

    fun changePanControl(control: PanControl) {
        settings.panControl = control
        panControl = control
    }

    /** The preview plays the camera's sound; what the camera records is its own matter. */
    var sound by mutableStateOf(settings.sound); private set

    fun changeSound(on: Boolean) {
        settings.sound = on
        sound = on
    }

    fun changeStep(step: Step) {
        settings.step = step
        this.step = step
    }

    /** Saves the camera [id], or a new one if null. A new one, and the current one when changed, is connected. */
    fun saveCamera(id: Int?, host: String, apiKey: String) {
        val old = cameras.all.firstOrNull { it.id == id }
        // At another address there may be another camera.
        val name = old?.takeIf { it.host == host }?.name.orEmpty()
        val saved = SavedCamera(old?.id ?: cameras.nextId, host, apiKey, name)
        if (saved == old) return
        save(cameras.with(saved))
        if (old == null) switchTo(saved.id) else if (saved.id == camera?.id) reconnect()
    }

    /** Connects to the camera [id], instead of the one before. */
    fun switchTo(id: Int) {
        save(cameras.select(id))
        reconnect()
    }

    fun deleteCamera(id: Int) {
        val current = camera?.id == id
        save(cameras.without(id))
        // Not on to another camera by itself.
        if (current) disconnect()
    }

    /** Connects again after [disconnect]; remembered across app starts. */
    fun reconnect() {
        settings.disconnected = false
        connect()
    }

    fun disconnect() {
        settings.disconnected = true
        connect()
    }

    fun connect() {
        session.cancel()
        session = SupervisorJob()
        busy = false; applying = false; recordPending = false
        val camera = camera
        leave(next = camera?.id.takeUnless { settings.disconnected })
        state = null; position = null; motors = null; presets = emptyList(); config = null; recorder = null
        micEnabled = null; motionSensitivity = null; sensor = null; restartNeeded = false; takingSnapshot = false
        previewUri = null
        if (camera == null) {
            api = null
            connection = Connection.NotConfigured
            return
        }
        if (settings.disconnected) {
            api = null
            connection = Connection.Disconnected
            return
        }
        if (!localNetworkAllowed) {
            api = null
            connection = Connection.NoLocalNetwork
            return
        }
        val api = CameraApi(Http(camera.host, camera.apiKey))
        this.api = api
        apiCamera = camera.id
        connection = Connection.Connecting
        launchInSession {
            try {
                val device = io { api.device() }
                connection = Connection.Connected(device)
                save(cameras.with(camera.copy(name = device.name)))
                load(api)
            } catch (e: IOException) {
                connection = Connection.Failed(describe(e))
            }
        }
    }

    /** The camera [api] is for. */
    private var apiCamera: Int? = null

    /** The camera just disconnected from, by id, while its last answers are on their way. */
    var disconnecting by mutableStateOf<Int?>(null); private set

    /** Lets the camera connected so far finish, unless it is the [next] one as well. */
    private fun leave(next: Int?) {
        val old = api ?: return
        val id = apiCamera
        if (id == next) return
        disconnecting = id
        scope.launch {
            withTimeoutOrNull(LEAVE_MS) { while (old.http.waiting) delay(50) }
            if (disconnecting == id) disconnecting = null
        }
    }

    /** Polls only while a screen shows the camera. */
    fun setUiVisible(visible: Boolean) {
        this.visible = visible
        poller?.cancel()
        poller = null
        if (!visible) return
        poller = scope.launch {
            var lastState = 0L
            while (isActive) {
                if (connection is Connection.Connected) {
                    // The state takes the camera about 2 s to put together; the position is quick.
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastState >= STATE_INTERVAL_MS) {
                        lastState = now
                        poll({ it.state() }) { state = it }
                    }
                    if (motors != null) poll({ it.position() }) { position = it }
                } else if (connection is Connection.Failed) {
                    connect()
                }
                delay(if (position?.moving == true) 500 else 1500)
            }
        }
    }

    /** The last answer the polling could not use, shown once and not at every turn. */
    private var pollError: String? = null

    /** Reads [fetch] from the current camera into [apply]; without an answer, the connection is lost. */
    private suspend fun <T> poll(fetch: (CameraApi) -> T, apply: (T) -> Unit) {
        val api = api ?: return
        try {
            val value = io { fetch(api) }
            if (this.api === api) apply(value)
        } catch (e: AnswerException) {
            if (this.api !== api || e.message == pollError) return
            if (e is HttpException && e.code == 401) {
                connection = Connection.Failed(describe(e))
                return
            }
            pollError = e.message
            message = describe(e)
        } catch (e: IOException) {
            if (this.api === api) connection = Connection.Failed(describe(e))
        }
    }

    /** The stream the preview shows: the substream, or where that is off the first there is. */
    val previewStream: Stream?
        get() = state?.streams.orEmpty().filter { it.enabled }.let { on -> on.firstOrNull { it.id == 1 } ?: on.firstOrNull() }

    /**
     * Reads everything about the camera. Cameras and firmware versions differ: a part the camera answers
     * with an error is reported and left out, and the rest still works.
     */
    private suspend fun load(api: CameraApi) {
        pollError = null
        config = part("Settings") { api.config() }
        recorder = part("Recording settings") { api.recorder() }
        motors = part("Motors") { api.motorParams() }
        if (motors != null) presets = part("Positions") { api.presets() }.orEmpty()
        state = part("State") { api.state() }
        // The address as the camera reports it, else put together from prudynt's settings.
        previewUri = previewStream?.rtspUrl?.let(Uri::parse) ?: config?.let { c ->
            api.rtspLogin(c)?.let { login ->
                val host = api.http.host.substringBefore(':')
                val user = Uri.encode(login.username) + ":" + Uri.encode(login.password)
                Uri.parse("rtsp://$user@$host:${login.port}/${api.rtspEndpoint(c, previewStream?.id ?: 1)}")
            }
        }
        if (motors != null) poll({ it.position() }) { position = it }
        loadSingleSettings(api)
        sensor = part("Sensor") { api.sensor() }
    }

    private suspend fun loadSingleSettings(api: CameraApi) {
        micEnabled = part("Microphone") { api.setting("audio/mic-enabled", "mic_enabled") as? Boolean }
        if (config?.has("motion") == true) {
            motionSensitivity = part("Motion detection") { (api.setting("motion/sensitivity", "sensitivity") as? Number)?.toInt() }
        }
    }

    private suspend fun <T> part(what: String, fetch: () -> T?): T? = try {
        io(fetch)
    } catch (e: AnswerException) {
        fail(what, e)
        null
    }

    // Commands. Each runs one at a time; failures become a message.

    /** Afterwards the position is read again, which is quick; a command that changes the state reads that itself. */
    private fun command(what: String, block: suspend (CameraApi) -> Unit) {
        val api = api ?: return
        if (busy) return
        busy = true
        launchInSession {
            try {
                block(api)
                if (motors != null) poll({ it.position() }) { position = it }
            } catch (e: IOException) {
                fail(what, e)
            } finally {
                if (this@CameraController.api === api) busy = false
            }
        }
    }

    private var held = false
    private var repeating = false

    /**
     * Moves by [dx], [dy] steps, and while held (until [release]) again each time the camera stands still,
     * so no move ever waits behind another. Releasing stops a repeated move at once; the first runs to its
     * end, so a tap is one whole step.
     */
    fun hold(dx: Int, dy: Int) {
        if (busy) return
        held = true
        command("Move") { api ->
            try {
                var repeat = false
                do {
                    io { api.move(dx, dy) }
                    // A release while this move was on its way may have sent its stop before it.
                    if (repeat && !held) io { api.stop() }
                    do {
                        val at = io { api.position() }
                        if (this.api === api) position = at
                    } while (at.moving)
                    repeat = held
                    repeating = repeat
                } while (held)
            } finally {
                repeating = false
            }
        }
    }

    private var aiming: Job? = null

    /**
     * Moves the picture's middle by [x] (to the right) and [y] (up), both in widths of the picture. A move
     * still running is finished first.
     */
    fun aim(x: Float, y: Float) {
        val api = api ?: return
        val width = (motors ?: return).pictureWidth
        val previous = aiming
        aiming = launchInSession {
            previous?.join()
            try {
                io { api.move((x * width).roundToInt(), (y * width).roundToInt()) }
                do {
                    val at = io { api.position() }
                    position = at
                } while (at.moving)
            } catch (e: IOException) {
                fail("Move", e)
            }
        }
    }

    private var driveX = 0f
    private var driveY = 0f
    private val driveChanged = Channel<Unit>(Channel.CONFLATED)
    private var driver: Job? = null
    private var stopping: Job? = null

    /**
     * Turns the camera at [x], [y] (+y is up) of its motor speed, each -1 to 1, until called with both
     * zero. The continuous move is sent again [RENEW_MS] after the camera answered, and at once when the
     * direction changes, one request at a time; should the app stop sending, the camera stops by itself
     * when the lease runs out. The lease is long because the camera may take a second to answer, and the
     * motors stop whenever it runs out before the next request arrives.
     */
    fun drive(x: Float, y: Float) {
        driveX = x
        driveY = y
        if (x == 0f && y == 0f) {
            stopDriving()
            return
        }
        driveChanged.trySend(Unit)
        if (driver?.isActive == true) return
        val api = api ?: return
        val previousStop = stopping
        driver = launchInSession {
            try {
                previousStop?.join()
                while (true) {
                    io { api.continuous(driveX, driveY, LEASE_MS) }
                    withTimeoutOrNull(RENEW_MS) { driveChanged.receive() }
                }
            } catch (e: IOException) {
                fail("Move", e)
            }
        }
    }

    private fun stopDriving() {
        val job = driver ?: return
        driver = null
        val api = api ?: return
        stopping = scope.launch {
            // A move still on its way would start the motors again after the stop.
            job.cancelAndJoin()
            try {
                io { api.stop() }
                poll({ it.position() }) { position = it }
            } catch (e: IOException) {
                fail("Stop", e)
            }
        }
    }

    fun release() {
        held = false
        if (!repeating) return
        repeating = false
        val api = api ?: return
        scope.launch {
            try {
                io { api.stop() }
            } catch (e: IOException) {
                fail("Stop", e)
            }
        }
    }

    fun goToPreset(preset: Preset) = command("Go to ${preset.name}") { io { it.goToPreset(preset.id) } }

    fun savePreset(name: String) = command("Save preset") {
        io { it.savePreset(name) }
        presets = io { it.presets() }
    }

    fun deletePreset(preset: Preset) = command("Delete preset") {
        io { it.deletePreset(preset.id) }
        presets = io { it.presets() }
    }

    private val video get() = recorder?.optJSONObject("video")

    /** Where prudynt's recorder page is missing (raptor), the agent's recording settings. */
    private val storage get() = config?.optJSONObject("storage")?.takeIf { recorder == null }

    /** Starts or stops recording; [recordPending] until the camera's state says it happened. */
    fun toggleRecording() {
        val api = api ?: return
        val s = state ?: return
        if (recordPending) return
        recordPending = true
        launchInSession {
            try {
                if (s.recording) {
                    s.streams.filter { it.recording }.forEach { io { api.stopRecording(it.id) } }
                } else {
                    io { api.startRecording(MAIN_STREAM) }
                }
                state = io { api.state() }
            } catch (e: IOException) {
                fail("${if (s.recording) "Stop" else "Start"} recording", e)
            } finally {
                if (this@CameraController.api === api) recordPending = false
            }
        }
    }

    /**
     * Sends a settings change, then reads the camera's settings back: the screen shows what the camera
     * has, never what was only asked for.
     */
    private fun apply(what: String, block: suspend (CameraApi) -> Unit) {
        val api = api ?: return
        if (applying) return
        applying = true
        launchInSession {
            try {
                block(api)
            } catch (e: IOException) {
                fail(what, e)
                // What failed may still have been half done.
                try {
                    config = io { api.config() }
                    recorder = io { api.recorder() }
                } catch (_: IOException) {
                }
            } finally {
                if (this@CameraController.api === api) applying = false
            }
        }
    }

    fun setDayNight(mode: String) = apply("Day/night") {
        io { it.setDayNight(mode) }
        config = io { it.config() }
        state = io { it.state() }
    }

    /**
     * Changes one setting through its own endpoint ([path] such as "image/anti-flicker", the value under
     * [key]), as the web interface does, then reads the settings back. (The agent's PATCH of the whole
     * config answers "applied" but leaves some of them unchanged.)
     */
    fun setSetting(what: String, path: String, key: String, value: Any) = apply(what) {
        if (io { it.setSetting(path, key, value) }) restartNeeded = true
        config = io { it.config() }
    }

    /** Changes [settings] of the main stream, such as "fps". */
    fun changeMainStream(what: String, vararg settings: Pair<String, Any>) = apply(what) {
        for ((key, value) in settings) {
            if (io { it.setSetting("streams/$MAIN_STREAM/$key", key, value) }) restartNeeded = true
        }
        config = io { it.config() }
        state = io { it.state() }
    }

    /** Whether the camera starts recording by itself, which it then does from the main stream. */
    fun setRecordOnBoot(on: Boolean) {
        if (video != null) {
            changeRecorder { put("autostart", on); if (on) put("channel", MAIN_STREAM) }
        } else {
            apply("Start recording on boot") {
                if (on) io { it.setSetting("storage/channel", "channel", MAIN_STREAM) }
                io { it.setSetting("storage/autostart", "autostart", on) }
                config = io { it.config() }
                state = io { it.state() }
            }
        }
    }

    fun setMicrophone(on: Boolean) = apply("Microphone") {
        if (io { it.setSetting("audio/mic-enabled", "mic_enabled", on) }) restartNeeded = true
        loadSingleSettings(it)
    }

    fun changeMotionSensitivity(value: Int) = apply("Motion detection") {
        if (io { it.setSetting("motion/sensitivity", "sensitivity", value) }) restartNeeded = true
        loadSingleSettings(it)
    }

    fun postponeRestart() {
        restartNeeded = false
    }

    fun restartStreamer() {
        restartNeeded = false
        apply("Restart") {
            io { it.restartStreamer() }
            config = io { it.config() }
            state = io { it.state() }
        }
    }

    fun setPrivacy(enabled: Boolean) = apply("Privacy screen") {
        io { it.setPrivacy(enabled) }
        config = io { it.config() }
        state = io { it.state() }
    }

    /** Changes recorder settings: [change] edits a copy of the current ones, which are then saved whole. */
    fun changeRecorder(change: JSONObject.() -> Unit) {
        val current = video ?: return
        val changed = JSONObject(current.toString()).apply(change)
        apply("Recording settings") {
            io { it.saveRecorder(changed) }
            recorder = io { it.recorder() }
        }
    }

    // Recordings

    /** Where the camera writes recordings: the recorder's mount (else the first one) plus its device path. */
    private fun recordMount(): String =
        video?.optString("mount")?.takeIf { it.isNotBlank() }
            ?: recorder?.optJSONArray("mounts")?.optString(0)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_MOUNT

    fun recordRoot(): String {
        storage?.optStringOrNull("device_path")?.let { return it.trimEnd('/') }
        val mount = recordMount()
        val hostname = (connection as? Connection.Connected)?.device?.hostname.orEmpty()
        val sub = video?.optString("device_path").orEmpty().replace("%hostname", hostname).trim('/')
        return if (sub.isEmpty()) mount.trimEnd('/') else "${mount.trimEnd('/')}/$sub"
    }

    /**
     * Every file below [recordRoot], in whatever folders the recorder's file name template makes, sorted
     * by path: with the usual date and time names, that is by time.
     */
    suspend fun recordings(): List<Entry> = io {
        val api = api ?: throw IOException("Not connected")
        val files = mutableListOf<Entry>()
        val pending = ArrayDeque(listOf(recordRoot() to 0))
        while (pending.isNotEmpty()) {
            val (dir, depth) = pending.removeFirst()
            for (entry in api.list(dir)) {
                when {
                    !entry.isDir -> files += entry
                    // Deep enough for any sensible template.
                    depth < MAX_DEPTH -> pending += entry.path to depth + 1
                }
            }
        }
        files.distinctBy { it.path }.sortedBy { it.path }
    }

    suspend fun delete(path: String) = io { (api ?: throw IOException("Not connected")).delete(path) }

    /** The recordings being downloaded, by path, with the share of each that has arrived. */
    val downloads = mutableStateMapOf<String, Float>()

    /** Copies a recording to Movies/[DOWNLOAD_FOLDER] on the phone, its progress in [downloads]. */
    fun download(entry: Entry) {
        val api = api ?: return
        if (entry.path in downloads) return
        downloads[entry.path] = 0f
        // The camera's name and the path below its recordings folder tell recordings apart.
        val device = (connection as? Connection.Connected)?.device?.hostname
        val name = listOfNotNull(device, entry.path.removePrefix(recordRoot()).trim('/')).joinToString("_").replace('/', '_')
        scope.launch {
            try {
                io {
                    saveMedia(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, name, "video/mp4", Environment.DIRECTORY_MOVIES,
                    ) { out ->
                        CameraFile(api.http, api.filePath(entry.path)).copyTo(out) { copied ->
                            if (entry.size > 0) downloads[entry.path] = (copied.toFloat() / entry.size).coerceAtMost(1f)
                        }
                    }
                }
                message = "Saved ${entry.name} to Movies/$DOWNLOAD_FOLDER"
            } catch (e: IOException) {
                fail("Download", e)
            } finally {
                downloads.remove(entry.path)
            }
        }
    }

    // Snapshots

    /** Takes a picture at the main stream's full size. */
    fun takeSnapshot() {
        val api = api ?: return
        if (takingSnapshot) return
        takingSnapshot = true
        val name = (connection as? Connection.Connected)?.device?.hostname?.ifEmpty { null } ?: "camera"
        launchInSession {
            try {
                snapshot = io {
                    val bytes = api.snapshot(MAIN_STREAM)
                    val time = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date())
                    val folder = File(app.cacheDir, "snapshots")
                    // An app it was shared with may still be reading the last one, but hardly an older one.
                    folder.listFiles()?.sortedDescending()?.drop(1)?.forEach { it.delete() }
                    folder.mkdirs()
                    File(folder, "${name.replace('/', '_')}_$time.jpg").apply { writeBytes(bytes) }
                }
            } catch (e: IOException) {
                fail("Snapshot", e)
            } finally {
                if (this@CameraController.api === api) takingSnapshot = false
            }
        }
    }

    fun closeSnapshot() {
        snapshot = null
    }

    fun saveSnapshot() {
        val picture = snapshot ?: return
        snapshot = null
        scope.launch {
            try {
                io {
                    saveMedia(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, picture.name, "image/jpeg", Environment.DIRECTORY_PICTURES,
                    ) { out -> picture.inputStream().use { it.copyTo(out) } }
                }
                message = "Saved to Pictures/$DOWNLOAD_FOLDER"
            } catch (e: IOException) {
                fail("Snapshot", e)
            }
        }
    }

    /** Writes a new file into the phone's shared media, visible to other apps once complete. */
    private fun saveMedia(collection: Uri, name: String, type: String, folder: String, write: (OutputStream) -> Unit) {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/$DOWNLOAD_FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Cannot create the file")
        try {
            resolver.openOutputStream(uri)!!.use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** Runs [block], which talks to the camera; whatever an unforeseen answer makes it throw is an [IOException]. */
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            AppLog.warn("Unexpected answer", e)
            throw AnswerException("Unexpected answer from the camera", e)
        }
    }

    /** Shows and logs that [what] failed. */
    fun fail(what: String, e: IOException) {
        message = "$what: ${describe(e)}"
        AppLog.warn(message.orEmpty())
    }

    fun describe(e: IOException) = when (e) {
        is HttpException -> e.message ?: "Camera error ${e.code}"
        is java.net.SocketTimeoutException -> "The camera does not answer"
        is java.net.ConnectException, is java.net.NoRouteToHostException -> "Cannot reach the camera"
        is java.net.UnknownHostException -> "Unknown camera address"
        else -> e.message ?: e.javaClass.simpleName
    }

    companion object {
        /** The stream that is recorded; the preview shows a smaller one. */
        const val MAIN_STREAM = 0
        private const val STATE_INTERVAL_MS = 5_000L
        private const val LEAVE_MS = 5_000L
        private const val LEASE_MS = 2_000
        private const val RENEW_MS = 250L
        private const val MAX_DEPTH = 8
        const val DEFAULT_MOUNT = "/mnt/mmcblk0p1"
        const val DOWNLOAD_FOLDER = "Thingino"
    }
}
