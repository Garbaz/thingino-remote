package io.github.garbaz.thinginoremote

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Against a file laid out as raptor records: a moov, 45 s in fragments of a third of a second, no sidx and
 * an empty mfra at the end; no B-frames. Unlike raptor's, its key frames (about one a second) lie inside
 * fragments rather than at their start.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
class RecordingExtractorTest {
    private val file = javaClass.classLoader!!.getResource("raptor-fragmented.mp4").readBytes()
    private var jumps = 0

    @Test
    fun knowsTheDuration() {
        val (extractor, output) = opened()
        val seekMap = output.seekMap
        assertNotNull(seekMap)
        seekMap!!
        assertTrue(seekMap.isSeekable)
        assertEquals(45.07, seekMap.durationUs / 1e6, 0.4)
        extractor.release()
    }

    @Test
    fun seeksNearTheTime() {
        val (extractor, output) = opened()
        for (seconds in listOf(30.0, 5.0, 44.0, 20.0, 1.0)) {
            val timeUs = (seconds * 1e6).toLong()
            val position = output.seekMap!!.getSeekPoints(timeUs).first.position
            extractor.seek(position, timeUs)
            output.samples.clear()
            // The player decodes from the first key frame after the seek and shows from the target on, so
            // that must be the last key frame at or before the target.
            jumps = 0
            val key = readUntil(extractor, output, position) { it.video && it.key }
            assertNotNull("no key frame after a seek to $seconds s", key)
            val keyS = key!!.timeUs / 1e6
            assertTrue("first key frame after a seek to $seconds s is at $keyS s", keyS <= seconds + 0.001)
            assertTrue("first key frame after a seek to $seconds s is at $keyS s", keyS > seconds - KEY_INTERVAL_S)
            assertTrue("a seek to $seconds s took $jumps jumps", jumps <= 8)
            println("seek to $seconds s: key frame at $keyS s after $jumps jumps")
        }
        extractor.release()
    }

    @Test
    fun seeksBackToTheStart() {
        val (extractor, output) = opened()
        val start = output.samples.first { it.video }
        val away = output.seekMap!!.getSeekPoints(20_000_000).first.position
        extractor.seek(away, 20_000_000)
        readUntil(extractor, output, away) { it.video && it.key }
        val position = output.seekMap!!.getSeekPoints(0).first.position
        extractor.seek(position, 0)
        output.samples.clear()
        val first = readUntil(extractor, output, position) { it.video }
        assertEquals(start.timeUs, first!!.timeUs)
        assertTrue(first.key)
        extractor.release()
    }

    /** An extractor that has read up to its seek map and the first video sample. */
    private fun opened(): Pair<Extractor, Output> {
        val extractor = RecordingExtractor()
        val output = Output()
        extractor.init(output)
        readUntil(extractor, output, 0) { it.video }
        return extractor to output
    }

    /** Reads from [start], following the extractor's own seeks, until a sample matches [stop]. */
    private fun readUntil(extractor: Extractor, output: Output, start: Long, stop: (Sample) -> Boolean): Sample? {
        var input = inputAt(start)
        val seekTo = PositionHolder()
        while (true) {
            when (extractor.read(input, seekTo)) {
                Extractor.RESULT_SEEK -> {
                    jumps++
                    input = inputAt(seekTo.position)
                }
                Extractor.RESULT_END_OF_INPUT -> return null
            }
            output.samples.firstOrNull(stop)?.let { return it }
        }
    }

    private fun inputAt(position: Long): DefaultExtractorInput {
        var next = position.toInt()
        val reader = DataReader { buffer, offset, length ->
            if (next >= file.size) {
                C.RESULT_END_OF_INPUT
            } else {
                val n = minOf(length, file.size - next)
                System.arraycopy(file, next, buffer, offset, n)
                next += n
                n
            }
        }
        return DefaultExtractorInput(reader, position, file.size.toLong())
    }

    private companion object {
        /** The longest time between two key frames in the test file (x264 puts them at 0, 1.06, 2.06 s…). */
        const val KEY_INTERVAL_S = 1.1
    }

    class Sample(val video: Boolean, val timeUs: Long, val key: Boolean)

    class Output : ExtractorOutput {
        var seekMap: SeekMap? = null
        val samples = mutableListOf<Sample>()

        override fun track(id: Int, type: Int): TrackOutput = object : TrackOutput {
            override fun format(format: Format) {}

            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
                val n = input.read(ByteArray(length), 0, length)
                if (n == C.RESULT_END_OF_INPUT && !allowEndOfInput) throw java.io.EOFException()
                return n
            }

            override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
                data.skipBytes(length)
            }

            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                samples += Sample(type == C.TRACK_TYPE_VIDEO, timeUs, flags and C.BUFFER_FLAG_KEY_FRAME != 0)
            }
        }

        override fun endTracks() {}

        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }
    }
}
