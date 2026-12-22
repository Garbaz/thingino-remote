package io.github.garbaz.thinginoremote

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser

/**
 * Makes fragmented MP4 without an index seekable, as raptor records it: a moov, then short moof + mdat
 * fragments, no sidx and an empty mfra. Media3's [FragmentedMp4Extractor] plays such a file but cannot
 * seek in it, nor knows its length. Files with a sidx are left to it alone.
 *
 * Before playing, this reads the moov's tracks and the last fragments' start times from the end of the
 * file, which gives the duration. A seek then
 * 1. narrows down, by the fragments' start times, on one shortly before the target: it jumps to the byte
 *    position in proportion to the time within the range known so far, reads the next fragment's start
 *    and repeats (the bitrate is uneven: key frames are large);
 * 2. walks the fragments from there to the target, noting the last one with a key frame at or before it;
 * 3. plays from that one, so the player decodes from the key frame and shows the target exactly. Where
 *    no key frame came between, it looks again before where the walk began.
 */
@OptIn(UnstableApi::class)
class RecordingExtractor : Extractor {
    private val inner = FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED, 0)
    private var state = HEAD
    private val timescales = mutableMapOf<Int, Long>()
    /** Per track, the trex's default sample duration and flags. */
    private val defaults = mutableMapOf<Int, Pair<Long, Long>>()
    private var videoTrack = -1
    private var firstFragment = 0L
    private var length = C.LENGTH_UNSET.toLong()
    private var totalUs = C.TIME_UNSET

    // The seek in progress.
    private var seeking = NOT_SEEKING
    private var wantUs = 0L
    private var searchUs = 0L
    private var lowAt = 0L
    private var lowUs = 0L
    private var highAt = 0L
    private var highUs = 0L
    private var jumps = 0
    private var walkFromAt = 0L
    private var walkFromUs = 0L
    private var lastKeyAt = -1L

    override fun sniff(input: ExtractorInput): Boolean = inner.sniff(input)

    override fun init(output: ExtractorOutput) {
        inner.init(object : ForwardingExtractorOutput(output) {
            override fun seekMap(seekMap: SeekMap) {
                super.seekMap(if (state == PLAY && !seekMap.isSeekable) ProportionalSeekMap() else seekMap)
            }
        })
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        when (state) {
            HEAD -> {
                state = PASS
                length = input.length
                val handle = input.position == 0L && length != C.LENGTH_UNSET.toLong() && readHead(input)
                input.resetPeekPosition()
                if (handle) {
                    state = TAIL
                    seekPosition.position = maxOf(firstFragment, length - TAIL_BYTES)
                    return Extractor.RESULT_SEEK
                }
            }
            TAIL -> {
                val tail = ByteArray((length - input.position).toInt())
                input.readFully(tail, 0, tail.size)
                totalUs = durationFrom(tail)
                state = if (totalUs > 0) PLAY else PASS
                seekPosition.position = 0
                return Extractor.RESULT_SEEK
            }
        }
        return when (seeking) {
            SEARCHING -> search(input, seekPosition)
            WALKING -> walk(input, seekPosition)
            else -> inner.read(input, seekPosition)
        }
    }

    override fun seek(position: Long, timeUs: Long) {
        inner.seek(position, timeUs)
        seeking = if (state == PLAY && position != 0L && position != firstFragment) SEARCHING else NOT_SEEKING
        wantUs = timeUs
        searchUs = timeUs
        lowAt = firstFragment
        lowUs = 0
        highAt = length
        highUs = totalUs
        jumps = 0
    }

    override fun release() {
        inner.release()
    }

    /** Step 1: from where a jump landed, on to the next fragment; there, jump again or start the walk. */
    private fun search(input: ExtractorInput, seekPosition: PositionHolder): Int {
        val landedAt = input.position
        val fragment = if (skipToFragment(input)) peekFragment(input) else null
        val at = input.position
        when {
            fragment != null && fragment.startUs in searchUs - MAX_LEAD_US..searchUs -> {
                walkFromAt = at
                walkFromUs = fragment.startUs
                lastKeyAt = -1
                seeking = WALKING
                return Extractor.RESULT_CONTINUE
            }
            jumps < MAX_JUMPS && (fragment == null || fragment.startUs > searchUs) && landedAt > lowAt -> {
                highAt = landedAt
                highUs = fragment?.startUs ?: totalUs
            }
            jumps < MAX_JUMPS && fragment != null && fragment.startUs < searchUs && at < highAt -> {
                lowAt = at
                lowUs = fragment.startUs
            }
            else -> {
                // Out of jumps, or the range closed: walk from the latest fragment known to be early enough.
                walkFromAt = lowAt
                walkFromUs = lowUs
                lastKeyAt = -1
                seeking = WALKING
                seekPosition.position = lowAt
                return Extractor.RESULT_SEEK
            }
        }
        jumps++
        seekPosition.position = estimate()
        return Extractor.RESULT_SEEK
    }

    /** Step 2 and 3: one fragment further, or past the target to the last key frame before it. */
    private fun walk(input: ExtractorInput, seekPosition: PositionHolder): Int {
        val header = ByteArray(8)
        val end = !input.peekFully(header, 0, 8, true)
        input.resetPeekPosition()
        val fragment = if (end || !isFragment(header)) null else peekFragment(input)
        if (!end && (fragment == null || fragment.startUs <= wantUs)) {
            if (fragment != null && fragment.keyTimesUs.any { it <= wantUs }) lastKeyAt = input.position
            skip(input, u32(header, 0))
            return Extractor.RESULT_CONTINUE
        }
        if (lastKeyAt >= 0 || walkFromAt <= firstFragment) {
            seeking = NOT_SEEKING
            seekPosition.position = if (lastKeyAt >= 0) lastKeyAt else firstFragment
            return Extractor.RESULT_SEEK
        }
        // No key frame between where the walk began and the target: one before the walk's start, then.
        seeking = SEARCHING
        searchUs = walkFromUs - 1
        highAt = walkFromAt
        highUs = walkFromUs
        if (lowAt >= highAt) {
            lowAt = firstFragment
            lowUs = 0
        }
        jumps++
        seekPosition.position = estimate()
        return Extractor.RESULT_SEEK
    }

    /** Where in the known range the fragment [AIM_LEAD_US] before what is searched would be. */
    private fun estimate(): Long {
        if (highUs <= lowUs || highAt <= lowAt) return lowAt
        val aimUs = (searchUs - AIM_LEAD_US).coerceIn(lowUs, highUs)
        val at = lowAt + ((highAt - lowAt) * ((aimUs - lowUs).toDouble() / (highUs - lowUs))).toLong()
        return at.coerceIn(lowAt, highAt - 1)
    }

    private fun skip(input: ExtractorInput, size: Long) {
        var left = size
        while (left > 0) {
            val n = minOf(left, Int.MAX_VALUE.toLong()).toInt()
            if (!input.skipFully(n, true)) return
            left -= n
        }
    }

    /** Reads the boxes before the first fragment; false where this file is not one to handle. */
    private fun readHead(input: ExtractorInput): Boolean {
        val header = ByteArray(8)
        var position = 0L
        while (true) {
            if (!input.peekFully(header, 0, 8, true)) return false
            val size = u32(header, 0)
            when (String(header, 4, 4, Charsets.ISO_8859_1)) {
                "moof" -> {
                    firstFragment = position
                    return timescales.isNotEmpty()
                }
                "sidx", "mdat" -> return false
                "moov" -> {
                    if (size > MAX_BOX) return false
                    val moov = ByteArray(size.toInt() - 8)
                    input.peekFully(moov, 0, moov.size)
                    readMoov(moov)
                }
                else -> if (size < 8 || !input.advancePeekPosition(size.toInt() - 8, true)) return false
            }
            position += size
        }
    }

    private fun readMoov(moov: ByteArray) {
        val inMoov = boxes(moov, 0, moov.size)
        for (trak in inMoov.filter { it.type == "trak" }) {
            val inTrak = boxes(moov, trak.body, trak.end)
            val tkhd = inTrak.firstOrNull { it.type == "tkhd" } ?: continue
            val inMdia = inTrak.firstOrNull { it.type == "mdia" }?.let { boxes(moov, it.body, it.end) } ?: continue
            val mdhd = inMdia.firstOrNull { it.type == "mdhd" } ?: continue
            // Version 1 boxes have 64-bit times before these fields.
            val id = u32(moov, tkhd.body + if (moov[tkhd.body] == 1.toByte()) 20 else 12).toInt()
            val scale = u32(moov, mdhd.body + if (moov[mdhd.body] == 1.toByte()) 20 else 12)
            if (scale > 0) timescales[id] = scale
            val hdlr = inMdia.firstOrNull { it.type == "hdlr" }
            if (videoTrack < 0 && hdlr != null && String(moov, hdlr.body + 8, 4, Charsets.ISO_8859_1) == "vide") {
                videoTrack = id
            }
        }
        val inMvex = inMoov.firstOrNull { it.type == "mvex" }?.let { boxes(moov, it.body, it.end) }.orEmpty()
        for (trex in inMvex.filter { it.type == "trex" }) {
            defaults[u32(moov, trex.body + 4).toInt()] = u32(moov, trex.body + 12) to u32(moov, trex.body + 20)
        }
    }

    /**
     * The end of the last fragment in µs: its start time, plus the time between the last two fragments for
     * its own length; C.TIME_UNSET where [tail] has no fragment.
     */
    private fun durationFrom(tail: ByteArray): Long {
        val last = lastFragmentAt(tail, tail.size) ?: return C.TIME_UNSET
        val lastUs = fragmentAt(tail, last)?.startUs ?: return C.TIME_UNSET
        val before = lastFragmentAt(tail, last)?.let { fragmentAt(tail, it)?.startUs }
        return lastUs + if (before != null && before < lastUs) lastUs - before else 0
    }

    /** The offset of the last moof in [data] that starts before [end]. */
    private fun lastFragmentAt(data: ByteArray, end: Int): Int? {
        var i = end - 16
        while (i >= 0) {
            if (isFragment(data, i)) return i
            i--
        }
        return null
    }

    /** When a fragment starts, and when its key frames are. */
    private class Fragment(val startUs: Long, val keyTimesUs: List<Long>)

    /** The fragment [input] is at, without reading past it. */
    private fun peekFragment(input: ExtractorInput): Fragment? {
        val header = ByteArray(8)
        input.peekFully(header, 0, 8)
        input.resetPeekPosition()
        val size = u32(header, 0)
        if (size !in 16..MAX_BOX) return null
        val moof = ByteArray(size.toInt())
        input.peekFully(moof, 0, moof.size)
        input.resetPeekPosition()
        return fragmentAt(moof, 0)
    }

    /** The fragment whose moof is at [moof] in [data]: by its video track, else its latest track. */
    private fun fragmentAt(data: ByteArray, moof: Int): Fragment? {
        val end = moof + u32(data, moof).toInt()
        if (end > data.size) return null
        val tracks = boxes(data, moof + 8, end).filter { it.type == "traf" }.mapNotNull { traf ->
            val inTraf = boxes(data, traf.body, traf.end)
            val tfhd = inTraf.firstOrNull { it.type == "tfhd" } ?: return@mapNotNull null
            val id = u32(data, tfhd.body + 4).toInt()
            val scale = timescales[id] ?: return@mapNotNull null
            val tfdt = inTraf.firstOrNull { it.type == "tfdt" } ?: return@mapNotNull null
            val start = if (data[tfdt.body] == 1.toByte()) u64(data, tfdt.body + 4) else u32(data, tfdt.body + 4)
            val keys = inTraf.filter { it.type == "trun" }.flatMap { keyTimes(data, it, tfhd, id, start) }
            id to Fragment(start * 1_000_000 / scale, keys.map { it * 1_000_000 / scale })
        }
        return tracks.firstOrNull { it.first == videoTrack }?.second ?: tracks.maxByOrNull { it.second.startUs }?.second
    }

    /**
     * The times, in the track's timescale, of the key frames in a trun whose samples start at [start]. Each
     * sample's duration and flags come from the trun, else from the defaults of its tfhd, else its trex.
     */
    private fun keyTimes(data: ByteArray, trun: Box, tfhd: Box, track: Int, start: Long): List<Long> {
        val headerFlags = u32(data, tfhd.body) and 0xffffff
        var field = tfhd.body + 8
        if (headerFlags and 0x1 != 0L) field += 8
        if (headerFlags and 0x2 != 0L) field += 4
        val duration = if (headerFlags and 0x8 != 0L) u32(data, field).also { field += 4 } else defaults[track]?.first ?: 0
        if (headerFlags and 0x10 != 0L) field += 4
        val flags = if (headerFlags and 0x20 != 0L) u32(data, field) else defaults[track]?.second ?: NON_SYNC

        val runFlags = u32(data, trun.body) and 0xffffff
        val count = u32(data, trun.body + 4)
        var at = trun.body + 8
        if (runFlags and 0x1 != 0L) at += 4
        val firstFlags = if (runFlags and 0x4 != 0L) u32(data, at).also { at += 4 } else null
        val keys = mutableListOf<Long>()
        var time = start
        for (i in 0 until count) {
            if (at > trun.end) break
            val sampleDuration = if (runFlags and 0x100 != 0L) u32(data, at).also { at += 4 } else duration
            if (runFlags and 0x200 != 0L) at += 4
            val sampleFlags = if (runFlags and 0x400 != 0L) u32(data, at).also { at += 4 }
                else if (i == 0L && firstFlags != null) firstFlags else flags
            // A version 1 trun has a signed offset; one in version 0 is meant to be the same.
            val offset = if (runFlags and 0x800 != 0L) u32(data, at).toInt().toLong().also { at += 4 } else 0
            if (sampleFlags and NON_SYNC == 0L) keys += time + offset
            time += sampleDuration
        }
        return keys
    }

    /** Skips to the next moof from where a jump landed; false at the end of the file. */
    private fun skipToFragment(input: ExtractorInput): Boolean {
        val window = ByteArray(SCAN_BYTES)
        while (true) {
            input.resetPeekPosition()
            var n = 0
            while (n < window.size) {
                val read = input.peek(window, n, window.size - n)
                if (read == C.RESULT_END_OF_INPUT) break
                n += read
            }
            input.resetPeekPosition()
            for (i in 0..n - 16) {
                if (isFragment(window, i)) {
                    input.skipFully(i)
                    return true
                }
            }
            if (n < 16) return false
            input.skipFully(n - 15)
        }
    }

    private inner class ProportionalSeekMap : SeekMap {
        override fun isSeekable(): Boolean = true

        override fun getDurationUs(): Long = totalUs

        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val t = timeUs.coerceIn(0, totalUs)
            val aimUs = t - AIM_LEAD_US
            val position = if (aimUs <= 0) firstFragment else
                firstFragment + ((length - firstFragment) * (aimUs.toDouble() / totalUs)).toLong()
            return SeekMap.SeekPoints(SeekPoint(t, position.coerceIn(firstFragment, length - 1)))
        }
    }

    private class Box(val type: String, val body: Int, val end: Int)

    /** The boxes from [start] to [end] of [data], each with where its contents start and end. */
    private fun boxes(data: ByteArray, start: Int, end: Int): List<Box> {
        val list = mutableListOf<Box>()
        var i = start
        while (i + 8 <= end) {
            val size = u32(data, i).toInt()
            if (size < 8 || i + size > end) break
            list += Box(String(data, i + 4, 4, Charsets.ISO_8859_1), i + 8, i + size)
            i += size
        }
        return list
    }

    /** Whether a moof starts at [i] of [data]: its type, then an mfhd as its first box. */
    private fun isFragment(data: ByteArray, i: Int = 0) =
        data.size >= i + 8 && data[i + 4] == 'm'.code.toByte() && data[i + 5] == 'o'.code.toByte() &&
            data[i + 6] == 'o'.code.toByte() && data[i + 7] == 'f'.code.toByte() &&
            (data.size < i + 16 || data[i + 12] == 'm'.code.toByte() && data[i + 13] == 'f'.code.toByte() &&
                data[i + 14] == 'h'.code.toByte() && data[i + 15] == 'd'.code.toByte())

    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or
            ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)

    private fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)

    companion object {
        private const val HEAD = 0
        private const val TAIL = 1
        private const val PLAY = 2
        private const val PASS = 3

        private const val NOT_SEEKING = 0
        private const val SEARCHING = 1
        private const val WALKING = 2

        /** Enough for the last two fragments of a main stream recording. */
        private const val TAIL_BYTES = 512L * 1024
        private const val SCAN_BYTES = 64 * 1024
        private const val MAX_BOX = 1L shl 20
        /** The walk to the target starts from a fragment at most this long before it… */
        private const val MAX_LEAD_US = 4_000_000L
        /** …found by aiming this far before it. */
        private const val AIM_LEAD_US = 2_000_000L
        private const val MAX_JUMPS = 6
        /** In sample flags: sample_is_non_sync_sample. */
        private const val NON_SYNC = 0x10000L

        /** Media3's extractors, with this one first for fragmented MP4. */
        val factory: ExtractorsFactory = ExtractorsFactory { arrayOf<Extractor>(RecordingExtractor()) + DefaultExtractorsFactory().createExtractors() }
    }
}
