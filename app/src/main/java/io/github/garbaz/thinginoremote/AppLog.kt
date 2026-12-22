package io.github.garbaz.thinginoremote

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * The app's own log of warnings and errors, kept across restarts, to look at and to put in an issue report.
 * What identifies the cameras or gives access to them never gets in: see [redact].
 */
object AppLog {
    private const val TAG = "ThinginoRemote"
    private const val MAX_LINES = 400
    private const val MAX_FRAMES = 12
    private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val writer = Executors.newSingleThreadExecutor()
    private var file: File? = null

    /** The last entry without its time, and how often it came in a row: a repeat only counts up. */
    private var last = ""
    private var repeats = 1

    var lines by mutableStateOf(emptyList<String>()); private set

    /** The saved cameras' addresses, names and API keys, which are left out of the log. */
    @Volatile
    var secrets = emptySet<String>()

    fun open(context: Context) {
        val f = File(context.filesDir, "log.txt")
        file = f
        lines = runCatching { f.readLines() }.getOrDefault(emptyList()).takeLast(MAX_LINES)
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                add("Crash", e, trace = true)
                f.writeText(lines.joinToString("\n"))
            } catch (_: Exception) {
            }
            system?.uncaughtException(thread, e)
        }
    }

    /** [e] with its causes and, by default unless it is a mere failure to talk to the camera, where it happened. */
    fun warn(what: String, e: Throwable? = null, trace: Boolean = e !is IOException) {
        add(what, e, trace)
        val f = file ?: return
        val text = lines.joinToString("\n")
        writer.execute {
            try {
                f.writeText(text)
            } catch (_: IOException) {
            }
        }
    }

    @Synchronized
    private fun add(what: String, e: Throwable?, trace: Boolean) {
        Log.w(TAG, what, e)
        val entry = redact(buildString {
            append(what)
            var cause = e
            while (cause != null) {
                append(if (cause === e) ": " else "\n  caused by ")
                append(cause.javaClass.simpleName)
                cause.message?.let { append(": ").append(it.take(300)) }
                if (trace) cause.stackTrace.take(MAX_FRAMES).forEach { append("\n    at ").append(it) }
                cause = cause.cause.takeIf { it !== cause }
            }
        })
        val stamp = LocalDateTime.now().format(time)
        if (entry == last) {
            repeats++
            val before = lines.dropLast(entry.count { it == '\n' } + 1)
            lines = before + "$stamp (${repeats}x) $entry".split('\n')
        } else {
            last = entry
            repeats = 1
            lines = (lines + "$stamp $entry".split('\n')).takeLast(MAX_LINES)
        }
    }

    /** [text] without the cameras' addresses, names and API keys, any other IP address, and logins in URLs. */
    fun redact(text: String): String {
        var out = text
        secrets.filter { it.isNotEmpty() }.sortedByDescending { it.length }.forEach { out = out.replace(it, "***") }
        return out
            .replace(Regex("""://[^/@\s]+@"""), "://***@")
            .replace(Regex("""token=[^&\s"]+"""), "token=***")
            .replace(Regex("""\b\d{1,3}(\.\d{1,3}){3}\b"""), "***")
    }
}
