package io.github.garbaz.thinginoremote

import android.os.Build
import java.net.URLEncoder

const val REPOSITORY = "https://github.com/Garbaz/thingino-remote"

/** GitHub refuses longer addresses, and signing in on the way encodes the address once more. */
private const val MAX_URL = 6_000

/**
 * The page for a new issue, filled in with [comment], the versions involved, and as many of the newest
 * [log] lines as fit: a link can fill in text but not attach a file.
 */
fun issueUrl(comment: String, version: String, device: Device?, log: List<String>): String {
    fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    val head = buildString {
        append(comment.trim()).append("\n\n")
        append("- App: $version\n")
        append("- Android: ${Build.VERSION.RELEASE} (${Build.MANUFACTURER} ${Build.MODEL})\n")
        if (device != null) append("- Camera: ${device.model}, ${device.firmware}\n")
    }
    val start = "$REPOSITORY/issues/new?body=" + enc(head)
    if (log.isEmpty()) return start
    val open = enc("\n<details><summary>Log</summary>\n\n````\n")
    val close = enc("````\n</details>\n")
    var room = MAX_URL - start.length - open.length - close.length
    val fitting = log.asReversed().map { enc(it + "\n") }.takeWhile { room -= it.length; room >= 0 }.asReversed()
    return if (fitting.isEmpty()) start else start + open + fitting.joinToString("") + close
}
