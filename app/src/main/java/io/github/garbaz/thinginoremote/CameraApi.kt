package io.github.garbaz.thinginoremote

import android.util.Base64
import java.time.LocalDateTime
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class Device(val name: String, val hostname: String, val model: String, val firmware: String)

/** [rtspUrl] is the stream's address with its login, where the camera reports it (raptor). */
data class Stream(
    val id: Int,
    val enabled: Boolean,
    val width: Int,
    val height: Int,
    val audio: Boolean,
    val recording: Boolean,
    val rtspUrl: String?,
)

/** What the camera is doing now, from /api/v1/state. */
data class CameraState(
    val streams: List<Stream>,
    val dayNightRunning: String?,
    val privacy: Boolean,
)

data class Position(val x: Int, val y: Int, val moving: Boolean)

/** The pan and tilt range in steps, and whether the motors take continuous moves. */
data class MotorParams(val pan: Int, val tilt: Int, val continuous: Boolean) {
    /**
     * About how many steps move the picture by its own width. Cameras report neither their steps per degree
     * nor their angle of view; most turn by nearly 360 degrees and see about 95 of them (measured on a
     * WUUK Y0510: 1070 of 4050 steps, and as many per pixel up and down).
     */
    val pictureWidth get() = pan * 0.264f
}

/** What the camera's image sensor delivers at most. */
data class Sensor(val width: Int, val height: Int, val fps: Int) {
    /** The sizes to choose from: the sensor's own, and common smaller ones of the same shape. */
    val sizes: List<Pair<Int, Int>>
        get() = listOf(width to height) + listOf(2160, 1440, 1080, 720)
            .filter { it < height && it * width % height == 0 && it * width / height % 16 == 0 }
            .map { it * width / height to it }
}

data class Preset(val id: Int, val name: String, val x: Int, val y: Int)

data class Entry(val name: String, val path: String, val size: Long, val time: String, val isDir: Boolean)

/** The RTSP login the camera's streamer uses, for the preview. */
data class RtspLogin(val username: String, val password: String, val port: Int)

/**
 * The parts of the camera's HTTP API this app uses, all blocking (call from Dispatchers.IO):
 * - Thingino's agent API (/api/v1, through /x/agent.cgi) for state, settings and recording
 * - json-motor.cgi for pan/tilt and presets, which the agent does not cover
 * - tool-file-manager.cgi for the recordings on the SD card
 */
class CameraApi(val http: Http) {
    private fun agent(path: String) = "/x/agent.cgi?agent_path=" + enc("/api/v1$path")

    private fun json(method: String, path: String, body: JSONObject? = null, readTimeoutMs: Int = 15_000): JSONObject {
        val bytes = http.request(method, path, body?.toString()?.toByteArray(), readTimeoutMs = readTimeoutMs)
        val text = bytes.toString(Charsets.UTF_8).trim()
        if (text.isEmpty()) {
            // A command may have nothing to say; asked for something, that is no answer.
            if (method != "GET") return JSONObject()
            throw NoDataException(path).also { AppLog.warn(it.message.orEmpty()) }
        }
        return try {
            JSONObject(text)
        } catch (e: org.json.JSONException) {
            throw NoDataException(path).also { AppLog.warn(it.message.orEmpty()) }
        }
    }

    fun device(): Device = json("GET", agent("/device")).run {
        Device(
            name = optString("name"),
            hostname = optString("hostname"),
            model = optString("model"),
            firmware = optJSONObject("software")?.optString("firmware_version").orEmpty(),
        )
    }

    fun state(): CameraState = json("GET", agent("/state")).run {
        val streams = optJSONArray("streams").objects().map {
            Stream(
                it.optInt("id"), it.optBoolean("enabled", true), it.optInt("width"), it.optInt("height"),
                it.optBoolean("audio_enabled", true), it.optBoolean("recording_active"),
                it.optStringOrNull("rtsp_url"),
            )
        }
        CameraState(
            streams = streams,
            dayNightRunning = optJSONObject("daynight")?.optStringOrNull("running_mode"),
            privacy = optJSONObject("privacy")?.optBoolean("enabled") ?: false,
        )
    }

    /** The persisted settings, as the camera reports them. */
    fun config(): JSONObject = json("GET", agent("/config"))

    /** A setting [config] leaves out; null if the camera has no such setting or no value for it. */
    fun setting(path: String, key: String): Any? = try {
        json("GET", agent("/settings/$path")).opt(key).takeUnless { it == JSONObject.NULL }
    } catch (e: AnswerException) {
        null
    }

    /**
     * Changes one setting through its own endpoint, such as "image/anti-flicker" or "storage/channel".
     * True if that only takes effect once the streamer is restarted.
     */
    fun setSetting(path: String, key: String, value: Any): Boolean {
        // Some take the camera long, such as 16 s for the microphone.
        val answer = json("PATCH", agent("/settings/$path"), JSONObject().put(key, value), readTimeoutMs = 60_000)
        return answer.optJSONArray("restart_required")?.let { it.length() > 0 } == true
    }

    /**
     * A microphone setting such as "mic_gain", which prudynt's agent leaves out, but not its raw [config];
     * null where the camera has none.
     */
    fun micSetting(config: JSONObject?, key: String): Int? {
        val prudynt = config?.optJSONObject("backend")?.optJSONObject("raw")?.optJSONObject("audio")
        return ((if (prudynt?.has(key) == true) prudynt.opt(key) else setting("audio/${key.replace('_', '-')}", key)) as? Number)?.toInt()
    }

    /** Changes a setting prudynt's agent leaves out, as the web interface's audio page does; it counts at once. */
    fun setPrudyntAudio(key: String, value: Any) {
        val body = JSONObject().put("audio", JSONObject().put(key, value)).toString().toByteArray()
        http.request("POST", "/x/json-prudynt-proxy.cgi?upstream_path=" + enc("/api/v1/config"), body, headers = mapOf("X-API-Key" to http.token))
    }

    /** The image sensor's size and frame rate, from the kernel; null if it does not tell. */
    fun sensor(): Sensor? {
        val folder = "/proc/jz/sensor"
        // Newer drivers have one folder per sensor.
        val first = if (number("$folder/width") != null) folder else "$folder/sensor0"
        val width = number("$first/width") ?: return null
        val height = number("$first/height") ?: return null
        // "fps" is the rate it runs at now, which is what the streamer asked for.
        return Sensor(width, height, number("$folder/max_fps") ?: number("$first/max_fps") ?: 30)
    }

    /** The number in a small file on the camera, whose length it reports as 0 for those of the kernel. */
    private fun number(path: String): Int? = http.open("GET", filePath(path)).use { response ->
        if (response.code != 200) return null
        response.body.readBytes().toString(Charsets.UTF_8).trim().toIntOrNull()?.takeIf { it > 0 }
    }

    /** Restarts the camera's streamer; preview and recording stop meanwhile. */
    fun restartStreamer() {
        json("POST", agent("/actions/services/streaming/restart"), readTimeoutMs = 60_000)
    }

    /** What the camera sees now as a JPEG, at the full size of [stream]. */
    fun snapshot(stream: Int): ByteArray {
        val path = "/x/ch$stream.jpg"
        val bytes = http.request("GET", path)
        val jpeg = bytes.size > 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte()
        if (!jpeg) throw NoDataException(path).also { AppLog.warn(it.message.orEmpty()) }
        return bytes
    }

    /** Whether the camera records now. This is quick, while [state] takes the camera several seconds. */
    fun recording(): Boolean {
        val answer = try {
            json("GET", agent("/runtime/recording"))
        } catch (e: HttpException) {
            // Firmware whose agent only has the state as a whole.
            if (e.code == 404) return state().streams.any { it.recording }
            throw e
        }
        return answer.opt("active") as? Boolean ?: throw NoDataException("recording")
    }

    /** The folder recordings are in, as the camera works it out from its settings; null if it does not tell. */
    fun recordRoot(): String? = try {
        json("GET", agent("/runtime/recording")).optStringOrNull("record_root")?.trimEnd('/')?.ifEmpty { null }
    } catch (e: AnswerException) {
        null
    }

    /** Records until stopped, in files of the configured length. */
    fun startRecording(stream: Int) {
        json("POST", agent("/actions/record"), JSONObject().put("action", "start").put("stream_id", stream))
    }

    fun stopRecording(stream: Int) {
        json("POST", agent("/actions/record"), JSONObject().put("action", "stop").put("stream_id", stream))
    }

    /**
     * The video recorder's settings as its web page edits them (tool-record.cgi), with the storage
     * manager that deletes the oldest recordings when the card fills up. "mounts" lists the choices.
     * Null where the camera has no such page, as with the raptor streamer.
     */
    fun recorder(): JSONObject? = try {
        json("GET", "/x/tool-record.cgi").getJSONObject("data")
    } catch (e: NoDataException) {
        null
    }

    /** Saves all of [video] (the "video" object from [recorder], changed); the form has no partial updates. */
    fun saveRecorder(video: JSONObject) {
        val form = listOf(
            "form" to "video",
            "vr_mount" to video.optString("mount"),
            "vr_device_path" to video.optString("device_path"),
            "vr_filename" to video.optString("filename"),
            "vr_channel" to video.optInt("channel").toString(),
            "vr_duration" to video.optInt("duration", 60).toString(),
            "vr_limit" to video.optInt("limit", 15).toString(),
            "vr_min_free_mb" to video.optInt("min_free_mb", 500).toString(),
            "vr_check_interval" to video.optInt("check_interval", 60).toString(),
            "vr_autostart" to video.optBoolean("autostart").toString(),
            "vr_cleanup_enabled" to video.optBoolean("cleanup_enabled").toString(),
        ).joinToString("&") { (k, v) -> "$k=${enc(v)}" }
        val bytes = http.request("POST", "/x/tool-record.cgi", form.toByteArray(), "application/x-www-form-urlencoded")
        val response = JSONObject(bytes.toString(Charsets.UTF_8))
        response.optJSONObject("error")?.let { throw HttpException(400, it.optString("message", "Saving failed")) }
    }

    /** Whether movement in the picture makes the camera save a clip; null if it cannot. */
    fun recordsOnMotion(): Boolean? {
        val saves = setting(MOTION_TO_STORAGE, "enabled") as? Boolean ?: return null
        return saves && setting("motion/enabled", "enabled") == true && setting("send2/services/storage/send-video", "send_video") == true
    }

    /**
     * Makes movement in the picture save a clip, or no longer. Thingino's motion detection has outputs, one
     * of which saves to storage; unless that is set up already, its clips go to [folder] on [mount], named
     * after [template]. The detection itself stays on, as other outputs may use it. True if it was off before.
     */
    fun setRecordOnMotion(on: Boolean, mount: String, folder: String, template: String): Boolean {
        if (on) {
            val current = json("GET", "/x/json-config-send2.cgi").optJSONObject("config")?.optJSONObject("storage")
            val storage = JSONObject().put("send_video", true)
            if (current?.optString("mount").isNullOrBlank()) {
                storage.put("mount", mount).put("device_path", folder).put("template", template)
            }
            json("POST", "/x/json-config-send2.cgi", JSONObject().put("config", JSONObject().put("storage", storage)))
        }
        setSetting(MOTION_TO_STORAGE, "enabled", on)
        if (!on || setting("motion/enabled", "enabled") == true) return false
        setSetting("motion/enabled", "enabled", true)
        return true
    }

    fun setPrivacy(enabled: Boolean) {
        json("POST", agent("/actions/privacy"), JSONObject().put("enabled", enabled))
    }

    /** "auto", "day" or "night"; the camera keeps it across restarts. */
    fun setDayNight(mode: String) {
        json("POST", agent("/actions/daynight"), JSONObject().put("mode", mode))
    }

    fun rtspLogin(config: JSONObject): RtspLogin? {
        val rtsp = config.optJSONObject("backend")?.optJSONObject("raw")?.optJSONObject("rtsp") ?: return null
        return RtspLogin(rtsp.optString("username"), rtsp.optString("password"), rtsp.optInt("port", 554))
    }

    fun rtspEndpoint(config: JSONObject, stream: Int): String =
        config.optJSONArray("streams").objects().firstOrNull { it.optInt("id") == stream }
            ?.optStringOrNull("rtsp_endpoint") ?: "ch$stream"

    // Pan and tilt

    private fun motor(query: String): JSONObject {
        val response = json("GET", "/x/json-motor.cgi?$query")
        if (response.optString("result") == "error" || response.optInt("code", 200) !in 200..299) {
            throw HttpException(response.optInt("code"), response.optString("message", "Motor command failed"))
        }
        return response
    }

    /** Null where the camera has no motors: the page comes with Thingino's motor daemon. */
    fun motorParams(): MotorParams? {
        val params = try {
            json("GET", "/x/json-motor-params.cgi")
        } catch (e: NoDataException) {
            return null
        }
        // Only the newer motor daemon (thingino-motors v2) reports whether a continuous move runs.
        val continuous = motor("d=j").getJSONObject("message").has("continuous")
        return MotorParams(params.optInt("steps_pan"), params.optInt("steps_tilt"), continuous)
    }

    fun position(): Position = motor("d=j").getJSONObject("message").run {
        if (has("busy")) {
            Position(getInt("x"), getInt("y"), getBoolean("busy"))
        } else {
            // The older motor daemon: status is "0" when the motors stand still.
            Position(optString("xpos").toInt(), optString("ypos").toInt(), optString("status") != "0")
        }
    }

    /**
     * Turns the motors at [x], [y] (+y is up) of their speed, each -1 to 1, until [stop], the end of
     * travel, or [leaseMs] without being sent again.
     */
    fun continuous(x: Float, y: Float, leaseMs: Int) {
        motor("d=c&x=${fraction(x)}&y=${fraction(y)}&l=$leaseMs")
    }

    private fun fraction(v: Float) = String.format(java.util.Locale.ROOT, "%.2f", v.coerceIn(-1f, 1f))

    /** Moves by [dx], [dy] steps from where the camera is. */
    fun move(dx: Int, dy: Int) {
        motor("d=g&x=$dx&y=$dy")
    }

    /** Stops the motors, cancelling the move they run. */
    fun stop() {
        motor("d=s")
    }

    fun presets(): List<Preset> =
        motor("d=pg").getJSONObject("message").optJSONArray("presets").objects().map {
            Preset(it.optInt("id"), it.optString("description"), it.optInt("x"), it.optInt("y"))
        }

    fun goToPreset(id: Int) {
        motor("d=pr&n=$id")
    }

    /** Saves the current position under the first free id. */
    fun savePreset(name: String) {
        motor("d=ps&description=${enc(name)}")
    }

    fun deletePreset(id: Int) {
        motor("d=pd&n=$id")
    }

    // Recordings

    fun list(directory: String): List<Entry> =
        json("GET", "/x/tool-file-manager.cgi?cd=${enc(directory)}").optJSONArray("entries").objects().map {
            Entry(
                name = it.optString("name"),
                path = it.optString("path"),
                size = it.optString("size").toLongOrNull() ?: 0,
                time = it.optString("time"),
                isDir = it.optBoolean("is_dir"),
            )
        }

    /**
     * All files below [folder] with their exact times, which [list] has only to the minute, in one quick answer.
     * This uses the page the web interface runs its commands with; null where there is none.
     */
    fun files(folder: String): List<Clip>? {
        val quoted = "'" + folder.replace("'", "'\\''") + "'"
        val command = "find $quoted -type f -exec stat -c '%y|%s|%n' {} +"
        // The page takes the Base64 as it is, not URL-encoded.
        val query = Base64.encodeToString(command.toByteArray(), Base64.NO_WRAP)
        val text = try {
            http.request("GET", "/x/run.cgi?cmd=$query").toString(Charsets.UTF_8)
        } catch (e: HttpException) {
            if (e.code == 404) return null else throw e
        }
        if (!text.startsWith("<b># ")) return null
        // It ends with a prompt if all went well, and with the error otherwise.
        if (!text.trimEnd().endsWith("<b># </b>")) {
            // Before the first recording, the camera has not made its folder yet.
            if ("No such file" in text && FILE.find(text) == null) return emptyList()
            throw AnswerException(text.lines().firstOrNull { it.startsWith("find: ") || it.startsWith("stat: ") } ?: "The list of files is not complete")
        }
        return FILE.findAll(text).map {
            val (date, time, size, path) = it.destructured
            Clip(path, size.toLong(), LocalDateTime.parse("${date}T$time"))
        }.toList()
    }

    fun delete(path: String) {
        http.request("POST", "/x/tool-file-manager.cgi?rm=${enc(path)}", ByteArray(0))
    }

    /** Serves the file with byte ranges, for playing and downloading. */
    fun filePath(path: String) = "/x/tool-file-manager.cgi?play=${enc(path)}"

    companion object {
        /** Such as "2026-12-30 13:54:34.000000000 +0100|15231868|/mnt/mmcblk0p1/…"; the times are the camera's local ones. */
        private val FILE = Regex("^(\\d{4}-\\d{2}-\\d{2}) (\\d{2}:\\d{2}:\\d{2})[^|\\n]*\\|(\\d+)\\|(/[^\\n]*)$", RegexOption.MULTILINE)

        private const val MOTION_TO_STORAGE = "motion/outputs/send2/storage"

        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    }
}

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { has(key) }
