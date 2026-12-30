package io.github.garbaz.thinginoremote

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordingsTest {
    /** Files by path, with the time each ended. */
    private fun recordings(vararg files: Pair<String, String?>): List<List<String>> =
        Continuity.join(files.map { (path, end) -> Clip(path, 1, end?.let(LocalDateTime::parse)) }).map { r -> r.clips.map { it.path } }

    @Test
    fun readsTheStartFromTheUsualNames() {
        val start = LocalDateTime.of(2026, 12, 30, 13, 37, 46)
        for (path in listOf(
            "/mnt/x1/cam-51e8/2026/12/30/13-37-46.mp4", "/mnt/x1/raptor/2026-12-30/13/13-37-46.mp4",
            "/mnt/x1/20261230_133746.mp4", "/mnt/x1/2026-12-30T13:37:46.mp4", "/mnt/x1/2026-12-30/133746.mp4",
        )) assertEquals(path, start, Clip.startFrom(path))
        for (path in listOf("/mnt/x1/clip.mp4", "/mnt/x1/13-37-46.mp4", "/mnt/x1/2026-12-30/clip.mp4", "/mnt/2026-13-30/13-37-46.mp4")) {
            assertNull(path, Clip.startFrom(path))
        }
    }

    @Test
    fun joinsAcrossMidnightAndTheNewYear() {
        val a = "/r/2026/12/31/23-59-30.mp4"
        val b = "/r/2027/01/01/00-00-30.mp4"
        assertEquals(listOf(listOf(a, b)), recordings(a to "2027-01-01T00:00:30", b to "2027-01-01T00:01:00"))
    }

    @Test
    fun aPauseWithinTheMinuteSeparates() {
        val a = "/r/2026/12/30/10-00-00.mp4"
        val b = "/r/2026/12/30/10-00-40.mp4"
        assertEquals(listOf(listOf(a), listOf(b)), recordings(a to "2026-12-30T10:00:20", b to "2026-12-30T10:01:00"))
    }

    @Test
    fun onlyTheGapDecidesWhateverTheLengths() {
        val a = "/r/2026/12/30/10-00-00.mp4"
        val b = "/r/2026/12/30/10-10-00.mp4"
        val c = "/r/2026/12/30/10-10-23.mp4"
        val d = "/r/2026/12/30/11-10-23.mp4"
        fun split(end: String) = recordings(a to "2026-12-30T10:09:59", b to end, c to "2026-12-30T11:10:23", d to "2026-12-30T11:11:00")
        assertEquals(listOf(listOf(a, b, c, d)), split("2026-12-30T10:10:20"))
        assertEquals(listOf(listOf(a, b, c, d)), split("2026-12-30T10:10:24"))
        assertEquals(listOf(listOf(a, b), listOf(c, d)), split("2026-12-30T10:10:19"))
        // The same length as always, but a pause between.
        assertEquals(listOf(listOf(a), listOf(b)), recordings(a to "2026-12-30T10:09:50", b to "2026-12-30T10:19:50"))
    }

    @Test
    fun aRemovedClipLeavesAGap() {
        val files = (0..4).map { "/r/2026/12/30/10-0$it-00.mp4" to "2026-12-30T10:0${it + 1}:00" }
        assertEquals(listOf(2, 2), recordings(*(files - files[2]).toTypedArray()).map { it.size })
    }

    @Test
    fun clipsOfMovementStayApart() {
        val recording = "/r/raptor/2026-12-23/02/02-00-00.mp4"
        val clip = "/r/raptor/clips/2026-12-23/02-01-00.mp4"
        assertEquals(
            listOf(listOf(recording), listOf(clip)),
            recordings(recording to "2026-12-23T02:01:00", clip to "2026-12-23T02:01:10"),
        )
    }

    @Test
    fun filesWithoutATimeStandAlone() {
        val (a, b) = "/r/2026/12/30/10-00-00.mp4" to "/r/2026/12/30/10-01-00.mp4"
        assertEquals(listOf(listOf(a), listOf(b)), recordings(a to null, b to null))
        assertEquals(listOf(listOf("/r/a.mp4"), listOf("/r/b.mp4")), recordings("/r/a.mp4" to "2026-12-23T02:01:00", "/r/b.mp4" to "2026-12-23T02:01:00"))
    }
}
