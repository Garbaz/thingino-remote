package io.github.garbaz.thinginoremote

import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.abs

/**
 * A video file on the camera. [end] is when the camera last wrote to it, to the second; null if it does not
 * tell. Like [start], it is in the camera's local time.
 */
data class Clip(val path: String, val size: Long, val end: LocalDateTime?) {
    val name get() = path.substringAfterLast('/')

    /** From the path; null where the recorder's file name template has no full date and time. */
    val start: LocalDateTime? = startFrom(path)

    /** The same for files named after the same pattern: raptor also saves clips of movement, in a folder of their own. */
    val series = path.replace(DIGITS, "#")

    companion object {
        private val DIGITS = Regex("\\d+")
        private val DATE = Regex("(?<!\\d)(\\d{4})\\D?(\\d{2})\\D?(\\d{2})(?!\\d)")
        private val TIME = Regex("(?<!\\d)(\\d{2})\\D?(\\d{2})\\D?(\\d{2})(?!\\d)")

        /** From names such as 2026/12/30/13-37-46.mp4, 2026-12-30/13/13-37-46.mp4 or 20261230_133746.mp4. */
        fun startFrom(path: String): LocalDateTime? {
            val numbers = { m: MatchResult -> m.groupValues.drop(1).map(String::toInt) }
            // The time is in the file's name, after the date where that has both.
            val date = DATE.findAll(path).lastOrNull() ?: return null
            val nameAt = path.lastIndexOf('/') + 1
            val time = TIME.findAll(path, maxOf(nameAt, date.range.last + 1)).lastOrNull() ?: return null
            val (year, month, day) = numbers(date)
            val (hour, minute, second) = numbers(time)
            return runCatching { LocalDateTime.of(year, month, day, hour, minute, second) }.getOrNull()
        }
    }
}

/** What is played, chosen and downloaded as one: a clip, or the clips the camera split a recording into. */
data class Recording(val clips: List<Clip>) {
    val first get() = clips.first()
    val key get() = first.path
    val start get() = first.start
    val size get() = clips.sumOf { it.size }

    /** By the camera's clock; null if the files do not tell. */
    val length: Duration?
        get() = first.start?.let { start -> clips.last().end?.let { Duration.between(start, it) } }?.takeIf { it > Duration.ZERO }

    /** The day it is listed under; files that do not tell go by their folder. */
    val day: Any get() = start?.toLocalDate() ?: first.path.substringBeforeLast('/')
}

/**
 * Finds the clips that belong to one recording. The files have no mark for it, on neither streamer: no number,
 * no time, nothing that differs between a split and a new recording. So there is a single rule:
 *
 * **A clip continues the one before it if and only if both are named after the same pattern, and it starts at
 * most [TOLERANCE_S] seconds from when that one ended.**
 *
 * It starts when its name says, and the other ended when the camera last wrote to it. The recorder's settings
 * play no part, as they may have been others then. What follows from the rule:
 * - Without a full date and time in the names, or where the camera does not tell the end, nothing is joined.
 * - Nor is it where the camera's clock was set between two clips, or files were changed or removed.
 * - A recording stopped and started again within the tolerance counts as one; no more than that is missing.
 * - Recorders that write at the same time, such as raptor's for movement, are told apart by their folders.
 */
object Continuity {
    /** [clips] as the recordings they make up, all in the order of time. */
    fun join(clips: List<Clip>): List<Recording> {
        val done = mutableListOf<Recording>()
        for (series in clips.groupBy { it.series }.values) {
            var current = mutableListOf<Clip>()
            for (clip in series.sortedWith(compareBy(nullsFirst<LocalDateTime>()) { c: Clip -> c.start }.thenBy { it.path })) {
                if (current.isNotEmpty() && !continues(current.last(), clip)) {
                    done += Recording(current)
                    current = mutableListOf()
                }
                current += clip
            }
            done += Recording(current)
        }
        return done.sortedWith(compareBy(nullsFirst<LocalDateTime>()) { r: Recording -> r.start }.thenBy { it.key })
    }

    private fun continues(a: Clip, b: Clip): Boolean {
        val start = b.start ?: return false
        val end = a.end ?: return false
        return abs(Duration.between(end, start).seconds) <= TOLERANCE_S
    }

    /** Names leave out fractions of a second, and FAT, as on many memory cards, keeps only every other second. */
    const val TOLERANCE_S = 3L
}

/** How long a recording's clips are, as far as their starts tell; the last one's length is unknown. */
fun Recording.lengthsMs(): List<Long?> =
    clips.zipWithNext { a, b -> if (a.start == null || b.start == null) null else Duration.between(a.start, b.start).toMillis() } + null
