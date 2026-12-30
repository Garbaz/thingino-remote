package io.github.garbaz.thinginoremote

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

/** The camera answered, but not with what was asked for; the connection itself is fine. */
open class AnswerException(message: String, cause: Throwable? = null) : IOException(message, cause)

class HttpException(val code: Int, message: String) : AnswerException(message)

/** The camera answered with something other than what was asked for, as its web server does for a page it does not have. */
class NoDataException(path: String) : AnswerException("No data from ${path.substringBefore('?')}")

/** A response whose body is still on the wire; close it to close the connection. */
class HttpStream(val code: Int, val headers: Map<String, String>, val body: InputStream, private val socket: Socket) :
    AutoCloseable {
    val contentLength get() = headers["content-length"]?.toLongOrNull()
    override fun close() = socket.close()
}

/**
 * HTTP/1.0 over a plain socket, for the camera only.
 *
 * Thingino's agent.cgi ends its status line in "\r\r\n", which curl and OkHttp refuse; this reads
 * lines leniently. HTTP/1.0 also keeps the body unchunked: the camera closes the connection after it.
 * The API key goes in the query as token=, since the web server does not pass on X-API-Key.
 */
class Http(val host: String, val token: String) {
    fun url(path: String) = "http://$host${withToken(path)}"

    fun withToken(path: String) =
        path + (if ('?' in path) "&" else "?") + "token=" + URLEncoder.encode(token, "UTF-8")

    private fun log(method: String, path: String, e: IOException) =
        AppLog.warn("$method ${URLDecoder.decode(path, "UTF-8")}", e)

    /** Blocking; call from Dispatchers.IO. */
    fun open(
        method: String,
        path: String,
        body: ByteArray? = null,
        contentType: String? = null,
        headers: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 15_000,
    ): HttpStream {
        val (name, port) = host.substringBefore(':') to (host.substringAfter(':', "80").toIntOrNull() ?: 80)
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(name, port), 5_000)
            socket.soTimeout = readTimeoutMs
            val request = buildString {
                append("$method ${withToken(path)} HTTP/1.0\r\n")
                append("Host: $host\r\n")
                append("Accept: application/json\r\n")
                if (body != null) {
                    append("Content-Type: ${contentType ?: "application/json"}\r\n")
                    append("Content-Length: ${body.size}\r\n")
                }
                headers.forEach { (k, v) -> append("$k: $v\r\n") }
                append("\r\n")
            }
            socket.getOutputStream().run {
                write(request.toByteArray(Charsets.ISO_8859_1))
                if (body != null) write(body)
                flush()
            }
            val input = BufferedInputStream(socket.getInputStream())
            val status = readLine(input) ?: throw IOException("No response from $host")
            val code = status.trim().split(Regex("\\s+")).getOrNull(1)?.toIntOrNull()
                ?: throw IOException("Bad status line from $host")
            val responseHeaders = buildMap {
                while (true) {
                    val line = readLine(input)?.trim() ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) put(line.take(colon).trim().lowercase(), line.substring(colon + 1).trim())
                }
            }
            return HttpStream(code, responseHeaders, input, socket)
        } catch (e: Exception) {
            socket.close()
            if (e is IOException) log(method, path, e)
            throw e
        }
    }

    private val requests = AtomicInteger()

    /** The camera still owes an answer. */
    val waiting get() = requests.get() > 0

    /** The whole body; throws [HttpException] for a status other than 2xx. */
    fun request(
        method: String, path: String, body: ByteArray? = null, contentType: String? = null, readTimeoutMs: Int = 15_000,
        headers: Map<String, String> = emptyMap(),
    ): ByteArray {
        requests.incrementAndGet()
        try {
            return exchange(method, path, body, contentType, readTimeoutMs, headers)
        } finally {
            requests.decrementAndGet()
        }
    }

    private fun exchange(
        method: String, path: String, body: ByteArray?, contentType: String?, readTimeoutMs: Int, headers: Map<String, String>,
    ): ByteArray =
        open(method, path, body, contentType, headers, readTimeoutMs = readTimeoutMs).use { response ->
            val bytes = try {
                readAll(response.body, response.contentLength)
            } catch (e: IOException) {
                log(method, path, e)
                throw e
            }
            if (response.code !in 200..299) {
                throw HttpException(response.code, errorMessage(response.code, bytes)).also { log(method, path, it) }
            }
            bytes
        }

    private fun readAll(input: InputStream, length: Long?): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var left = length ?: Long.MAX_VALUE
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (n < 0) break
            out.write(buffer, 0, n)
            left -= n
        }
        return out.toByteArray()
    }

    companion object {
        /** A line up to "\n", without line-end characters; null at the end of the stream. */
        fun readLine(input: InputStream): String? {
            val line = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return if (line.size() == 0) null else line.toString(Charsets.ISO_8859_1.name())
                if (b == '\n'.code) return line.toString(Charsets.ISO_8859_1.name()).trimEnd('\r')
                line.write(b)
            }
        }

        private fun errorMessage(code: Int, body: ByteArray): String {
            val text = body.toString(Charsets.UTF_8).trim()
            val detail = runCatching {
                val json = org.json.JSONObject(text)
                json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotEmpty() }
                    ?: json.optString("error").takeIf { it.isNotEmpty() }
                    ?: json.optString("message").takeIf { it.isNotEmpty() }
            }.getOrNull() ?: text.take(200)
            return when (code) {
                401 -> "The camera refused the API key"
                else -> "Camera error $code: $detail"
            }
        }
    }
}
