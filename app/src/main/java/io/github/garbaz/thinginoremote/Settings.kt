package io.github.garbaz.thinginoremote

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * A camera the user added: its address or hostname with an optional :port, and the admin API key from its
 * Settings → Web Interface → API Access. [name] is the camera's own, known once it was connected.
 */
data class SavedCamera(val id: Int, val host: String, val apiKey: String, val name: String = "") {
    val label get() = name.ifEmpty { host }
}

/** The saved cameras and which of them the app talks to: always one of them, null only if there are none. */
class Cameras(val all: List<SavedCamera>, selectedId: Int?) {
    val selected: SavedCamera? = all.firstOrNull { it.id == selectedId } ?: all.firstOrNull()

    /** With [camera] in place of the one with its id, or added. */
    fun with(camera: SavedCamera) = Cameras(
        if (all.any { it.id == camera.id }) all.map { if (it.id == camera.id) camera else it } else all + camera,
        selected?.id,
    )

    fun without(id: Int) = Cameras(all.filter { it.id != id }, selected?.id)

    fun select(id: Int) = Cameras(all, id)

    val nextId get() = (all.maxOfOrNull { it.id } ?: 0) + 1
}

/** What the app itself remembers. Everything else is the cameras' own configuration. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var cameras: Cameras = load()
        set(v) {
            field = v
            AppLog.secrets = secrets(v)
            prefs.edit {
                putString("cameras", JSONArray(v.all.map {
                    JSONObject().put("id", it.id).put("host", it.host).put("apiKey", it.apiKey).put("name", it.name)
                }).toString())
                putInt("selected", v.selected?.id ?: 0)
            }
        }

    init {
        AppLog.secrets = secrets(cameras)
    }

    private fun load(): Cameras {
        val saved = prefs.getString("cameras", null)
        if (saved != null) {
            val list = runCatching { JSONArray(saved) }.getOrNull().objects()
                .map { SavedCamera(it.optInt("id"), it.optString("host"), it.optString("apiKey"), it.optString("name")) }
            return Cameras(list, prefs.getInt("selected", 0))
        }
        // Up to 0.1.0-dev.1 there was a single camera.
        val host = prefs.getString("host", "").orEmpty()
        val key = prefs.getString("apiKey", "").orEmpty()
        return Cameras(if (host.isEmpty()) emptyList() else listOf(SavedCamera(1, host, key)), 1)
    }

    private fun secrets(cameras: Cameras) =
        cameras.all.flatMap { listOf(it.host, it.host.substringBefore(':'), it.apiKey, it.name) }.toSet()

    /** The user disconnected from the camera and has not connected again. */
    var disconnected: Boolean
        get() = prefs.getBoolean("disconnected", false)
        set(v) = prefs.edit { putBoolean("disconnected", v) }

    /** The recordings list's order. */
    var newestFirst: Boolean
        get() = prefs.getBoolean("newestFirst", true)
        set(v) = prefs.edit { putBoolean("newestFirst", v) }

    /** The recordings list shows clips that follow each other without a break as one. */
    var joinClips: Boolean
        get() = prefs.getBoolean("joinClips", false)
        set(v) = prefs.edit { putBoolean("joinClips", v) }

    /** How the picture pans and tilts the camera, where the camera can do it. */
    var panControl: PanControl
        get() = PanControl.entries.firstOrNull { it.name == prefs.getString("panControl", null) } ?: PanControl.Aim
        set(v) = prefs.edit { putString("panControl", v.name) }

    /** The preview plays the camera's sound. */
    var sound: Boolean
        get() = prefs.getBoolean("sound", false)
        set(v) = prefs.edit { putBoolean("sound", v) }

    /** How far an arrow moves the camera per tap. */
    var step: Step
        get() = Step.entries.firstOrNull { it.name == prefs.getString("step", null) } ?: Step.Fine
        set(v) = prefs.edit { putString("step", v.name) }
}
