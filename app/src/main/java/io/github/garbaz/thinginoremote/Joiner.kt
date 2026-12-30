package io.github.garbaz.thinginoremote

import android.media.MediaExtractor
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.inspector.MediaExtractorCompat
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Writes videos one after the other into one MP4 file, as they are, without encoding them anew. That needs
 * them to have the same format: where it changes, because the settings did, another file begins.
 *
 * [create] gives the file that begins with the video of that index; it is closed once complete.
 */
@OptIn(UnstableApi::class)
class Joiner(private val source: DataSource.Factory, private val create: (Int) -> FileOutputStream) {
    private class Output(val formats: List<Format>, stream: FileOutputStream) {
        val muxer: Mp4Muxer = Mp4Muxer.Builder(stream).build()
        val tracks = formats.map(muxer::addTrack)
        var endUs = 0L
    }

    /** [progress] is called often with the index of the video being written; what it throws ends the work. */
    fun join(videos: List<Uri>, progress: (Int) -> Unit) {
        var output: Output? = null
        try {
            for ((index, video) in videos.withIndex()) {
                val extractor = MediaExtractorCompat(RecordingExtractor.factory, source)
                try {
                    extractor.setDataSource(video, 0)
                    val tracks = (0 until extractor.trackCount)
                        .map { it to MediaFormatUtil.createFormatFromMediaFormat(extractor.getTrackFormat(it)) }
                        .filter { (_, format) -> MimeTypes.isVideo(format.sampleMimeType) || MimeTypes.isAudio(format.sampleMimeType) }
                        .sortedBy { (_, format) -> MimeTypes.isAudio(format.sampleMimeType) }
                    if (tracks.isEmpty()) throw IOException("No video in ${video.lastPathSegment}")
                    val formats = tracks.map { it.second }
                    if (output != null && !same(output.formats, formats)) {
                        val done = output
                        output = null
                        done.muxer.close()
                    }
                    val into = output ?: Output(formats, create(index)).also { output = it }
                    tracks.forEach { extractor.selectTrack(it.first) }
                    copy(extractor, tracks.map { it.first }, into) { progress(index) }
                } finally {
                    extractor.release()
                }
            }
            val done = output
            output = null
            done?.muxer?.close()
        } finally {
            // Only after a failure, which is the one to tell.
            runCatching { output?.muxer?.close() }
        }
    }

    private fun copy(extractor: MediaExtractorCompat, tracks: List<Int>, output: Output, progress: () -> Unit) {
        var buffer = ByteBuffer.allocateDirect(1 shl 20)
        val last = LongArray(tracks.size) { C.TIME_UNSET }
        val ends = LongArray(tracks.size)
        while (true) {
            val track = tracks.indexOf(extractor.sampleTrackIndex)
            if (track < 0) break
            val size = extractor.sampleSize.toInt()
            if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect(size * 2)
            buffer.clear()
            extractor.readSampleData(buffer, 0)
            buffer.position(0).limit(size)
            val time = extractor.sampleTime
            val key = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) C.BUFFER_FLAG_KEY_FRAME else 0
            output.muxer.writeSampleData(output.tracks[track], buffer, BufferInfo(output.endUs + time, size, key))
            // A sample lasts as long as the one before.
            ends[track] = if (last[track] == C.TIME_UNSET) time else 2 * time - last[track]
            last[track] = time
            progress()
            if (!extractor.advance()) break
        }
        // Sound and picture end at slightly different times: from the later one, they start together again.
        output.endUs += ends.max()
    }

    private fun same(a: List<Format>, b: List<Format>) = a.size == b.size && a.zip(b).all { (x, y) ->
        x.sampleMimeType == y.sampleMimeType && x.width == y.width && x.height == y.height &&
            x.sampleRate == y.sampleRate && x.channelCount == y.channelCount && x.initializationDataEquals(y)
    }
}
