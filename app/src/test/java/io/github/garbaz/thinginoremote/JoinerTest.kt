package io.github.garbaz.thinginoremote

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.inspector.MediaExtractorCompat
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class JoinerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val video = javaClass.classLoader!!.getResource("raptor-fragmented.mp4").readBytes()
    private val source = DataSource.Factory { ByteArrayDataSource(video) }

    private class Sample(val track: Int, val timeUs: Long, val size: Long, val flags: Int)

    private fun samples(bytes: ByteArray): List<Sample> {
        val extractor = MediaExtractorCompat(RecordingExtractor.factory, DataSource.Factory { ByteArrayDataSource(bytes) })
        extractor.setDataSource(Uri.parse("test:x"), 0)
        repeat(extractor.trackCount) { extractor.selectTrack(it) }
        return buildList {
            while (extractor.sampleTrackIndex >= 0) {
                add(Sample(extractor.sampleTrackIndex, extractor.sampleTime, extractor.sampleSize, extractor.sampleFlags))
                if (!extractor.advance()) break
            }
        }.also { extractor.release() }
    }

    @Test
    fun joinsWithoutLosingOrMixingAnything() {
        val files = mutableListOf<File>()
        val seen = mutableSetOf<Int>()
        Joiner(source) { FileOutputStream(folder.newFile().also(files::add)) }
            .join(List(3) { Uri.parse("test:$it") }) { seen += it }
        assertEquals(setOf(0, 1, 2), seen)
        val once = samples(video)
        val joined = samples(files.single().readBytes())
        for (track in once.map { it.track }.distinct()) {
            val before = once.filter { it.track == track }
            val after = joined.filter { it.track == track }
            assertEquals(List(3) { before.map { it.flags } }.flatten(), after.map { it.flags })
            assertEquals(before.first().timeUs, after.first().timeUs)
            // As far apart as in the single file, also where they meet.
            val steps = after.zipWithNext { a, b -> b.timeUs - a.timeUs }
            assertTrue("$track: ${steps.min()}..${steps.max()}", steps.min() > 0 && steps.max() < 200_000)
        }
        val length = once.maxOf { it.timeUs }
        assertEquals(3.0, joined.maxOf { it.timeUs }.toDouble() / length, 0.02)
    }

    @Test
    fun whatFailsEndsIt() {
        val failure = runCatching {
            Joiner(source) { FileOutputStream(folder.newFile()) }.join(listOf(Uri.parse("test:0"))) { throw IllegalStateException("stop") }
        }.exceptionOrNull()
        assertEquals("stop", failure?.message)
    }
}
