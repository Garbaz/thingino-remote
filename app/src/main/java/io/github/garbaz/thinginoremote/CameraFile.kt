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

    /** All of it in one go, which is two to three times as fast as in chunks but cannot start elsewhere. */
    fun openWhole(): InputStream = stream(http.open("GET", path.replaceFirst("?play=", "?dl="), readTimeoutMs = 30_000))

    /** The bytes from [start] up to [CHUNK] of them; null at the end of the file. */
    fun openChunk(start: Long): InputStream? {
        if (length in 0..start) return null
        val end = start + CHUNK - 1
        return stream(http.open("GET", path, headers = mapOf("Range" to "bytes=$start-$end"), readTimeoutMs = 30_000))
    }

    private fun stream(response: HttpStream): InputStream {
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
        val buffer = ByteArray(64 * 1024)
        var position = 0L
        reader(0, RETRIES, openWhole()).use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                position += n
                progress(position)
            }
        }
        if (length >= 0 && position < length) throw IOException("The camera sent $position of $length bytes")
    }

    /**
     * The file from [start] on, one chunk after the other. A long download meets a moment without Wi-Fi: it
     * goes on where it was, unless [retries] more attempts in a row fail. [first] is what is open already.
     */
    fun reader(start: Long, retries: Int, first: InputStream?): InputStream = object : InputStream() {
        private var position = start
        private var chunk = first
        private var fresh = first != null
        private var failures = 0

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (true) {
                try {
                    val stream = chunk ?: (openChunk(position) ?: return -1).also { chunk = it; fresh = true }
                    val n = stream.read(b, off, len)
                    if (n > 0) {
                        position += n
                        fresh = false
                        failures = 0
                        return n
                    }
                    close()
                    // A chunk that was just opened and has no data means the file ends here.
                    if (fresh) return -1
                } catch (e: IOException) {
                    close()
                    if (e is AnswerException || ++failures > retries) throw e
                    Thread.sleep(1000L * failures)
                }
            }
        }

        override fun close() {
            chunk?.close()
            chunk = null
        }
    }

    companion object {
        const val CHUNK = 1L shl 20
        const val RETRIES = 5
    }
}

/**
 * Reads recordings straight from the camera, for playing and joining. The URI's path and query are the file's
 * [CameraApi.filePath]. [whole] is for reading a file from start to end. [onRead] gets the number of bytes as
 * they arrive.
 */
@OptIn(UnstableApi::class)
class CameraDataSource(private val http: Http, private val whole: Boolean, private val onRead: (Int) -> Unit) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var input: InputStream? = null
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val file = CameraFile(http, dataSpec.uri.encodedPath + "?" + dataSpec.uri.encodedQuery)
        val first = if (whole && dataSpec.position == 0L) file.openWhole() else file.openChunk(dataSpec.position)
        input = file.reader(dataSpec.position, if (whole) CameraFile.RETRIES else 0, first)
        val toEnd = if (file.length >= 0) file.length - dataSpec.position else C.LENGTH_UNSET.toLong()
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else toEnd
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val want = if (remaining > 0) minOf(length.toLong(), remaining).toInt() else length
        val n = input?.read(buffer, offset, want) ?: -1
        if (n < 0) return C.RESULT_END_OF_INPUT
        if (remaining > 0) remaining -= n
        bytesTransferred(n)
        onRead(n)
        return n
    }

    override fun getUri() = uri

    override fun close() {
        try {
            input?.close()
        } catch (_: IOException) {
        }
        input = null
        if (uri != null) {
            uri = null
            transferEnded()
        }
    }

    /** The player seeks, and retries by itself, so it does without [whole]. */
    class Factory(private val http: Http, private val whole: Boolean = false, private val onRead: (Int) -> Unit = {}) : DataSource.Factory {
        override fun createDataSource() = CameraDataSource(http, whole, onRead)
    }
}
