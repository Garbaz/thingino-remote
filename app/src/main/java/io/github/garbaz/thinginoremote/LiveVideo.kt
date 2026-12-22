package io.github.garbaz.thinginoremote

import android.content.Context
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.NalUnitUtil
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import java.nio.ByteBuffer

/**
 * Decodes live video without holding frames back.
 *
 * H.264 lets frames be sent in another order than they are shown, and a stream that does not say whether it
 * does so, as the cameras' do not, makes the decoder keep up to 16 frames before it shows the first: half a
 * second at 30 fps. The cameras send frames in order, so the stream is made to say that.
 */
@OptIn(UnstableApi::class)
class LiveRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildVideoRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, eventHandler: Handler, eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
    ) {
        out += LiveVideoRenderer(
            MediaCodecVideoRenderer.Builder(context)
                .setMediaCodecSelector(mediaCodecSelector)
                .setEnableDecoderFallback(enableDecoderFallback)
                .setEventHandler(eventHandler)
                .setEventListener(eventListener),
        )
    }

    /** The sound's own buffer, a quarter of a second or more by default, would delay the picture as well. */
    override fun buildAudioSink(
        context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink = DefaultAudioSink.Builder(context)
        .setAudioOutputProvider(
            AudioTrackAudioOutputProvider.Builder(context)
                .setAudioTrackBufferSizeProvider(
                    DefaultAudioTrackBufferSizeProvider.Builder().setTargetPcmBufferDurationUs(100_000).build(),
                )
                .build(),
        )
        .build()
}

@OptIn(UnstableApi::class)
private class LiveVideoRenderer(builder: Builder) : MediaCodecVideoRenderer(builder) {
    /** The stream's own SPS, if the decoder got another in its place. */
    private var replaced: ByteArray? = null

    override fun getMediaFormat(
        format: Format, codecMimeType: String, codecMaxValues: CodecMaxValues, codecOperatingRate: Float,
        deviceNeedsNoPostProcessWorkaround: Boolean, tunnelingAudioSessionId: Int,
    ): MediaFormat {
        val result = super.getMediaFormat(
            format, codecMimeType, codecMaxValues, codecOperatingRate, deviceNeedsNoPostProcessWorkaround,
            tunnelingAudioSessionId,
        )
        if (Build.VERSION.SDK_INT >= 30) result.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        replaced = null
        val sps = format.initializationData.firstOrNull()
        if (codecMimeType == "video/avc" && sps != null) {
            inOrder(sps)?.let {
                result.setByteBuffer("csd-0", ByteBuffer.wrap(it))
                replaced = sps
            }
        }
        return result
    }

    /** The stream repeats its SPS before each keyframe, which would undo the replacement. */
    override fun onQueueInputBuffer(buffer: DecoderInputBuffer) {
        val sps = replaced
        val data = buffer.data
        if (sps != null && data != null) removeLeading(data, sps)
        newestUs = buffer.timeUs
        super.onQueueInputBuffer(buffer)
    }

    private var newestUs = Long.MIN_VALUE
    private var positionUs = 0L

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        this.positionUs = positionUs
        super.render(positionUs, elapsedRealtimeUs)
    }

    override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) {
        newestUs = Long.MIN_VALUE
        super.onPositionReset(positionUs, joining, sampleStreamIsResetToKeyFrame)
    }

    /**
     * Playing live, the decoder has usually taken all there is, which alone counts as having run dry and
     * would interrupt the playback; but there is more to show until the newest frame's time has come.
     */
    override fun isReady() = super.isReady() || (state == STATE_STARTED && positionUs < newestUs)
}

/** Takes [head] off the front of [data], if it starts with that and has more. */
internal fun removeLeading(data: ByteBuffer, head: ByteArray) {
    val start = data.position()
    if (data.remaining() <= head.size || head.indices.any { data.get(start + it) != head[it] }) return
    val rest = data.duplicate()
    rest.position(start + head.size)
    val bytes = ByteArray(rest.remaining()).also { rest.get(it) }
    data.put(bytes)
    data.limit(data.position())
    data.position(start)
}

/**
 * The H.264 [sps] (with its start code), saying in addition that frames come in the order they are shown.
 * Null if it says something about that already, may really reorder, or is not understood.
 */
@OptIn(UnstableApi::class)
internal fun inOrder(sps: ByteArray): ByteArray? = try {
    val payload = sps.copyOfRange(START_CODE.size, sps.size)
    val bits = Bits(payload.copyOf(NalUnitUtil.unescapeStream(payload, payload.size)))
    bits.skip(8) // NAL header
    val profile = bits.read(8)
    bits.skip(16)
    bits.ue()
    if (profile in HIGH_PROFILES) {
        val chroma = bits.ue()
        if (chroma == 3) bits.skip(1)
        bits.ue(); bits.ue(); bits.skip(1)
        if (bits.flag()) repeat(if (chroma == 3) 12 else 8) { if (bits.flag()) bits.skipScalingList(if (it < 6) 16 else 64) }
    }
    bits.ue()
    when (bits.ue()) {
        0 -> bits.ue()
        1 -> { bits.skip(1); bits.ue(); bits.ue(); repeat(bits.ue()) { bits.ue() } }
    }
    // To show a frame before one sent earlier takes two others to refer to.
    val references = bits.ue()
    require(references <= 1)
    bits.skip(1)
    bits.ue(); bits.ue()
    if (!bits.flag()) bits.skip(1)
    bits.skip(1)
    if (bits.flag()) repeat(4) { bits.ue() }
    val vuiAt = bits.position
    val kept = if (bits.flag()) {
        if (bits.flag() && bits.read(8) == 255) bits.skip(32)
        if (bits.flag()) bits.skip(1)
        if (bits.flag()) { bits.skip(4); if (bits.flag()) bits.skip(24) }
        if (bits.flag()) { bits.ue(); bits.ue() }
        if (bits.flag()) bits.skip(65)
        val nalRate = bits.flag().also { if (it) bits.skipRate() }
        val vclRate = bits.flag().also { if (it) bits.skipRate() }
        if (nalRate || vclRate) bits.skip(1)
        bits.skip(1)
        val restrictionAt = bits.position
        require(!bits.flag())
        bits.text.substring(0, restrictionAt)
    } else {
        // A VUI with nothing in it so far.
        bits.text.substring(0, vuiAt) + "1" + "00000000"
    }
    // bitstream_restriction: the defaults, then no reordering, and as many frames kept as are referred to.
    val order = "1" + "1" + "1" + "1" + "000010001" + "000010001" + "1" + if (references == 0) "1" else "010"
    START_CODE + escape(toBytes(kept + order + "1"))
} catch (e: IllegalArgumentException) {
    null
} catch (e: IndexOutOfBoundsException) {
    null
}

private val START_CODE = byteArrayOf(0, 0, 0, 1)
private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138)

private class Bits(bytes: ByteArray) {
    val text = bytes.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }
    var position = 0; private set

    fun skip(n: Int) { position += n }
    fun flag() = text[position++] == '1'
    fun read(n: Int) = text.substring(position, position + n).toInt(2).also { position += n }

    /** An Exp-Golomb coded number. */
    fun ue(): Int {
        var zeros = 0
        while (!flag()) zeros++
        require(zeros < 31)
        return if (zeros == 0) 0 else (1 shl zeros) - 1 + read(zeros)
    }

    /** A signed one. */
    private fun se(): Int = ue().let { if (it % 2 == 1) (it + 1) / 2 else -it / 2 }

    /** The HRD parameters: bit rates and buffer sizes. */
    fun skipRate() {
        val count = ue() + 1
        skip(8)
        repeat(count) { ue(); ue(); skip(1) }
        skip(20)
    }

    fun skipScalingList(size: Int) {
        var last = 8
        repeat(size) {
            // At 0, the rest repeats the last one.
            last = (last + se()) and 0xff
            if (last == 0) return
        }
    }
}

private fun toBytes(bits: String) = bits.chunked(8).map { it.padEnd(8, '0').toInt(2).toByte() }.toByteArray()

/** Keeps the bytes from looking like a start code. */
private fun escape(bytes: ByteArray): ByteArray {
    val out = ArrayList<Byte>()
    var zeros = 0
    for (b in bytes) {
        if (zeros == 2 && b in 0..3) { out += 3; zeros = 0 }
        out += b
        zeros = if (b.toInt() == 0) zeros + 1 else 0
    }
    return out.toByteArray()
}
