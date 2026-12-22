package io.github.garbaz.thinginoremote

import android.content.Context
import androidx.core.content.edit

/** The camera this app talks to. Everything else is the camera's own configuration. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Address or hostname, with an optional :port. */
    var host: String
        get() = prefs.getString("host", "").orEmpty()
        set(v) = prefs.edit { putString("host", v) }

    /** The admin API key from the camera's Settings → Web Interface → API Access. */
    var apiKey: String
        get() = prefs.getString("apiKey", "").orEmpty()
        set(v) = prefs.edit { putString("apiKey", v) }

    /** The user disconnected from the camera and has not connected again. */
    var disconnected: Boolean
        get() = prefs.getBoolean("disconnected", false)
        set(v) = prefs.edit { putBoolean("disconnected", v) }

    /** The recordings list's order. */
    var newestFirst: Boolean
        get() = prefs.getBoolean("newestFirst", true)
        set(v) = prefs.edit { putBoolean("newestFirst", v) }

    /** How the picture pans and tilts the camera, where the camera can do both. */
    var panControl: PanControl
        get() = PanControl.entries.firstOrNull { it.name == prefs.getString("panControl", null) } ?: PanControl.Drag
        set(v) = prefs.edit { putString("panControl", v.name) }

    /** How far an arrow moves the camera per tap. */
    var step: Step
        get() = Step.entries.firstOrNull { it.name == prefs.getString("step", null) } ?: Step.Fine
        set(v) = prefs.edit { putString("step", v.name) }
}
