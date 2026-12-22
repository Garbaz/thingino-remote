package io.github.garbaz.thinginoremote

import androidx.media3.container.NalUnitUtil
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
class LiveVideoTest {
    /** From a camera: 640x360, High profile, level 5.1, one reference frame, nothing about the order. */
    private val sps = "0000000127640033ad00ce80a02ff966e02020de00000300020000030078604000f4240005b8dffff814".bytes()

    private fun String.bytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun parse(sps: ByteArray) = NalUnitUtil.parseSpsNalUnit(sps, 4, sps.size)

    @Test
    fun saysThatFramesComeInOrder() {
        val before = parse(sps)
        val after = parse(inOrder(sps)!!)
        assertEquals(16, before.maxNumReorderFrames)
        assertEquals(0, after.maxNumReorderFrames)
        assertEquals(listOf(640, 360, before.colorRange), listOf(after.width, after.height, after.colorRange))
    }

    @Test
    fun leavesWhatItCannotImproveAlone() {
        assertNull(inOrder(inOrder(sps)!!))
        assertNull(inOrder(sps.copyOf(12)))
        assertNull(inOrder(ByteArray(0)))
    }

    @Test
    fun takesTheRepeatedHeaderOffAFrame() {
        val frame = ByteBuffer.wrap(sps + byteArrayOf(1, 2, 3))
        removeLeading(frame, sps)
        assertArrayEquals(byteArrayOf(1, 2, 3), ByteArray(frame.remaining()).also { frame.get(it) })
        val other = ByteBuffer.wrap(byteArrayOf(1, 2, 3))
        removeLeading(other, sps)
        assertEquals(3, other.remaining())
    }
}
