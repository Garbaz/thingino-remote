package io.github.garbaz.thinginoremote

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import java.io.IOException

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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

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
    var motors by mutableStateOf<MotorParams?>(null); private set
    var presets by mutableStateOf<List<Preset>>(emptyList()); private set

    /** The camera's persisted settings; null until loaded. */
    var config by mutableStateOf<JSONObject?>(null); private set

    /** The video recorder's settings and the mounts it can record to; null until loaded. */
    var recorder by mutableStateOf<JSONObject?>(null); private set

    /** The RTSP address of the substream, with its login, for the preview. */
    var previewUri by mutableStateOf<Uri?>(null); private set

    var message by mutableStateOf<String?>(null)

    /** A command is running; the controls wait for it. */
    var busy by mutableStateOf(false); private set

    /** A settings change is on its way to the camera, and its settings are read back afterwards. */
    var applying by mutableStateOf(false); private set

    /** Recording is being started or stopped; the camera takes a moment. */
    var recordPending by mutableStateOf(false); private set

    /** A screen is visible; the preview only plays meanwhile. */
    var visible by mutableStateOf(false); private set
    private var poller: Job? = null

    init {
        connect()
    }

    fun configure(host: String, apiKey: String) {
        settings.host = host.trim()
        settings.apiKey = apiKey.trim()
        reconnect()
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
        val host = settings.host
        val key = settings.apiKey
        state = null; position = null; motors = null; presets = emptyList(); config = null; recorder = null
        previewUri = null
        if (host.isEmpty() || key.isEmpty()) {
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
        val api = CameraApi(Http(host, key))
        this.api = api
        connection = Connection.Connecting
        scope.launch {
            try {
                val device = io { api.device() }
                if (this@CameraController.api !== api) return@launch
                connection = Connection.Connected(device)
                refreshAll()
            } catch (e: IOException) {
                if (this@CameraController.api === api) connection = Connection.Failed(describe(e))
            }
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
                    poll({ it.position() }) { position = it }
                } else if (connection is Connection.Failed) {
                    connect()
                }
                delay(if (position?.moving == true) 500 else 1500)
            }
        }
    }

    /** Reads [fetch] from the current camera into [apply]; a failure means the connection is lost. */
    private suspend fun <T> poll(fetch: (CameraApi) -> T, apply: (T) -> Unit) {
        val api = api ?: return
        try {
            val value = io { fetch(api) }
            if (this.api === api) apply(value)
        } catch (e: IOException) {
            Log.w(TAG, "Polling failed", e)
            if (this.api === api) connection = Connection.Failed(describe(e))
        }
    }

    suspend fun refreshAll() {
        val api = api ?: return
        try {
            val c = io { api.config() }
            val rec = io { api.recorder() }
            val r = io { api.motorParams() }
            val list = io { api.presets() }
            if (this.api !== api) return
            config = c
            recorder = rec
            motors = r
            presets = list
            previewUri = api.rtspLogin(c)?.let { login ->
                val host = api.http.host.substringBefore(':')
                val user = Uri.encode(login.username) + ":" + Uri.encode(login.password)
                Uri.parse("rtsp://$user@$host:${login.port}/${api.rtspEndpoint(c, 1)}")
            }
            poll({ it.state() }) { state = it }
            poll({ it.position() }) { position = it }
        } catch (e: IOException) {
            if (this.api === api) connection = Connection.Failed(describe(e))
        }
    }

    // Commands. Each runs one at a time; failures become a message.

    /** Afterwards the position is read again, which is quick; a command that changes the state reads that itself. */
    private fun command(what: String, block: suspend (CameraApi) -> Unit) {
        val api = api ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                block(api)
                poll({ it.position() }) { position = it }
            } catch (e: IOException) {
                message = "$what: ${describe(e)}"
            } finally {
                busy = false
            }
        }
    }

    /** The direction a drag wants the camera to turn, in radians (+y is up), or null when none. */
    private var heading: Double? = null
    private var driver: Job? = null

    /**
     * Turns the camera in the direction of [dx], [dy] (+y is up) until called with zero. Without a speed
     * to give the motors, this is one move toward the end of travel in that direction at the camera's own
     * motor speed, renewed when the direction turns, and stopped at the end.
     */
    fun drive(dx: Float, dy: Float) {
        heading = if (dx == 0f && dy == 0f) null else atan2(dy.toDouble(), dx.toDouble())
        val api = api ?: return
        val range = motors ?: return
        if (driver?.isActive == true || heading == null) return
        busy = true
        driver = scope.launch {
            var driving: Double? = null
            try {
                while (true) {
                    val wanted = heading ?: break
                    if (driving == null || turn(wanted, driving) > RESTEER_RAD) {
                        val from = io { api.position() }
                        val (x, y) = travelEnd(from, wanted, range)
                        io { api.moveTo(x, y) }
                        driving = wanted
                    }
                    delay(DRIVE_CHECK_MS)
                }
                io { api.stop() }
                poll({ it.position() }) { position = it }
            } catch (e: IOException) {
                message = "Move: ${describe(e)}"
            } finally {
                busy = false
            }
        }
    }

    /** A motor speed change is on its way to the camera. */
    var speedPending by mutableStateOf(false); private set

    /** Sets the speed both motors turn at, and shows the speed the camera answers with. */
    fun setMotorSpeed(speed: Int) {
        val api = api ?: return
        if (speedPending) return
        speedPending = true
        scope.launch {
            try {
                motors = io { api.setMotorSpeed(speed) }
            } catch (e: IOException) {
                message = "Motor speed: ${describe(e)}"
            } finally {
                speedPending = false
            }
        }
    }

    /** The angle between two directions, 0 to pi. */
    private fun turn(a: Double, b: Double) = abs(atan2(sin(a - b), cos(a - b)))

    /** Where a straight line from [from] in direction [angle] leaves the motors' range. */
    private fun travelEnd(from: Position, angle: Double, range: MotorParams): Pair<Int, Int> {
        val cx = cos(angle)
        val cy = sin(angle)
        // How far the line goes until it meets each side it heads for; the nearer side ends it.
        val tx = if (cx > 1e-6) (range.pan - from.x) / cx else if (cx < -1e-6) -from.x / cx else Double.MAX_VALUE
        val ty = if (cy > 1e-6) (range.tilt - from.y) / cy else if (cy < -1e-6) -from.y / cy else Double.MAX_VALUE
        val t = minOf(tx, ty).coerceAtLeast(0.0)
        return (from.x + cx * t).roundToInt().coerceIn(0, range.pan) to
            (from.y + cy * t).roundToInt().coerceIn(0, range.tilt)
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

    /** The stream the camera records, as set in its recording settings. */
    val recordStream get() = video?.optInt("channel", 0) ?: 0

    /** Starts or stops recording; [recordPending] until the camera's state says it happened. */
    fun toggleRecording() {
        val api = api ?: return
        val s = state ?: return
        if (recordPending) return
        recordPending = true
        scope.launch {
            try {
                if (s.recording) {
                    s.streams.filter { it.recording }.forEach { io { api.stopRecording(it.id) } }
                } else {
                    io { api.startRecording(recordStream) }
                }
                state = io { api.state() }
            } catch (e: IOException) {
                message = "${if (s.recording) "Stop" else "Start"} recording: ${describe(e)}"
            } finally {
                recordPending = false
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
        scope.launch {
            try {
                block(api)
            } catch (e: IOException) {
                message = "$what: ${describe(e)}"
                // What failed may still have been half done.
                try {
                    config = io { api.config() }
                    recorder = io { api.recorder() }
                } catch (_: IOException) {
                }
            } finally {
                applying = false
            }
        }
    }

    fun setDayNight(mode: String) = apply("Day/night") {
        io { it.setDayNight(mode) }
        config = io { it.config() }
        state = io { it.state() }
    }

    /** Changes some of the camera's settings and reloads them. */
    fun patchConfig(patch: JSONObject) = apply("Settings") {
        io { it.patchConfig(patch) }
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
        files.sortedBy { it.path }
    }

    suspend fun delete(path: String) = io { (api ?: throw IOException("Not connected")).delete(path) }

    /** Copies a recording to Movies/[DOWNLOAD_FOLDER] on the phone. */
    fun download(entry: Entry) {
        val api = api ?: return
        message = "Downloading ${entry.name}"
        scope.launch {
            try {
                io {
                    val resolver = app.contentResolver
                    val values = ContentValues().apply {
                        // The camera's name and the path below its recordings folder, which tell recordings apart.
                        val device = (connection as? Connection.Connected)?.device?.hostname
                        val name = listOfNotNull(device, entry.path.removePrefix(recordRoot()).trim('/'))
                        put(MediaStore.Video.Media.DISPLAY_NAME, name.joinToString("_").replace('/', '_'))
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$DOWNLOAD_FOLDER")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IOException("Cannot create the file")
                    try {
                        resolver.openOutputStream(uri)!!.use { out ->
                            CameraFile(api.http, api.filePath(entry.path)).copyTo(out)
                        }
                        resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        throw e
                    }
                }
                message = "Saved ${entry.name} to Movies/$DOWNLOAD_FOLDER"
            } catch (e: IOException) {
                message = "Download failed: ${describe(e)}"
            }
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun describe(e: IOException) = when (e) {
        is HttpException -> e.message ?: "Camera error ${e.code}"
        is java.net.SocketTimeoutException -> "The camera does not answer"
        is java.net.ConnectException, is java.net.NoRouteToHostException -> "Cannot reach the camera"
        is java.net.UnknownHostException -> "Unknown camera address"
        else -> e.message ?: e.javaClass.simpleName
    }

    companion object {
        private const val TAG = "CameraController"
        private const val STATE_INTERVAL_MS = 5_000L
        private const val MAX_DEPTH = 8
        const val DRIVE_CHECK_MS = 50L
        /** A drag that turns this far (15°) sends a new move. */
        val RESTEER_RAD = Math.toRadians(15.0)
        const val DEFAULT_MOUNT = "/mnt/mmcblk0p1"
        const val DOWNLOAD_FOLDER = "Thingino"
    }
}
