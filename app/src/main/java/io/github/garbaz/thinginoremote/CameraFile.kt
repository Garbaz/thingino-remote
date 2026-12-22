package io.github.garbaz.thinginoremote

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * A file on the camera, read in ranges of [CHUNK] bytes.
 *
 * The camera answers a range with a single dd block of that size, so an open-ended range of a
 * large recording would need the whole rest of the file in its little RAM at once.
 */
class CameraFile(private val http: Http, private val path: String) {
    /** Known after the first read. */
    var length = -1L
        private set

    /** The bytes from [start] up to [CHUNK] of them; null at the end of the file. */
    fun openChunk(start: Long): InputStream? {
        if (length in 0..start) return null
        val end = start + CHUNK - 1
        val response = http.open("GET", path, headers = mapOf("Range" to "bytes=$start-$end"), readTimeoutMs = 30_000)
        try {
            when (response.code) {
                206 -> response.headers["content-range"]?.substringAfterLast('/')?.toLongOrNull()?.let { length = it }
                200 -> response.contentLength?.let { length = it }
                else -> throw HttpException(response.code, "Camera error ${response.code} reading $path")
            }
        } catch (e: Exception) {
            response.close()
            throw e
        }
        return object : InputStream() {
            override fun read() = response.body.read()
            override fun read(b: ByteArray, off: Int, len: Int) = response.body.read(b, off, len)
            override fun close() = response.close()
        }
    }

    /** Copies the whole file to [out], telling [progress] each time how many bytes it has copied. */
    fun copyTo(out: OutputStream, progress: (Long) -> Unit = {}) {
        var position = 0L
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val chunk = openChunk(position) ?: break
            var copied = 0L
            chunk.use {
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    copied += n
                    progress(position + copied)
                }
            }
            if (copied == 0L) break
            position += copied
        }
        if (length >= 0 && position < length) throw IOException("The camera sent $position of $length bytes")
    }

    companion object {
        const val CHUNK = 1L shl 20
    }
}

/** Plays recordings straight from the camera. The URI's path and query are the file's [CameraApi.filePath]. */
@OptIn(UnstableApi::class)
class CameraDataSource(private val http: Http) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var file: CameraFile? = null
    private var chunk: InputStream? = null
    private var position = 0L
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val path = dataSpec.uri.encodedPath + "?" + dataSpec.uri.encodedQuery
        val f = CameraFile(http, path)
        file = f
        position = dataSpec.position
        chunk = f.openChunk(position)
        val toEnd = if (f.length >= 0) f.length - position else C.LENGTH_UNSET.toLong()
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else toEnd
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        // A chunk that was just opened and has no data means the file ends here.
        var fresh = false
        while (true) {
            val stream = chunk ?: return C.RESULT_END_OF_INPUT
            val want = if (remaining > 0) minOf(length.toLong(), remaining).toInt() else length
            val n = stream.read(buffer, offset, want)
            if (n > 0) {
                position += n
                if (remaining > 0) remaining -= n
                bytesTransferred(n)
                return n
            }
            stream.close()
            chunk = null
            if (fresh) return C.RESULT_END_OF_INPUT
            chunk = file?.openChunk(position) ?: return C.RESULT_END_OF_INPUT
            fresh = true
        }
    }

    override fun getUri() = uri

    override fun close() {
        try {
            chunk?.close()
        } catch (_: IOException) {
        }
        chunk = null
        file = null
        if (uri != null) {
            uri = null
            transferEnded()
        }
    }

    class Factory(private val http: Http) : DataSource.Factory {
        override fun createDataSource() = CameraDataSource(http)
    }
}
