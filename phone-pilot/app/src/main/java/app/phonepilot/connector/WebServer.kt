package app.phonepilot.connector

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

/** The names of the headers are in lower case. */
class Request(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

sealed interface Response {
    /** An answer that is ready. */
    class Whole(
        val status: Int,
        val body: String = "",
        val type: String = "text/plain; charset=utf-8",
        val headers: Map<String, String> = emptyMap(),
    ) : Response

    /** An answer that takes a while. It goes out piece by piece, so that nobody on the way hangs up. */
    class Stream(val type: String, val write: suspend (send: (String) -> Unit) -> Unit) : Response
}

/** A small web server that only this phone can reach. The tunnel passes on what is sent to the phone's public address. */
class WebServer(scope: CoroutineScope, port: Int, private val answer: suspend (Request) -> Response) : Closeable {
    private val socket = listen(port)
    private val connections = Collections.synchronizedSet(HashSet<Socket>())

    val port: Int get() = socket.localPort

    init {
        scope.launch(Dispatchers.IO) {
            supervisorScope {
                while (isActive && !socket.isClosed) {
                    val connection = try {
                        socket.accept()
                    } catch (_: IOException) {
                        delay(100)
                        continue
                    }
                    if (connections.size >= MAX_CONNECTIONS) {
                        connection.close()
                        continue
                    }
                    connections += connection
                    launch {
                        try {
                            serve(connection)
                        } catch (_: IOException) {
                            // The other side has hung up.
                        } finally {
                            connections -= connection
                            connection.close()
                        }
                    }
                }
            }
        }
    }

    override fun close() {
        socket.close()
        synchronized(connections) { connections.toList() }.forEach { it.close() }
    }

    private suspend fun serve(connection: Socket) {
        connection.soTimeout = IDLE_MS
        connection.tcpNoDelay = true
        val input = BufferedInputStream(connection.getInputStream())
        val output = connection.getOutputStream()
        while (true) {
            val request = try {
                read(input, output) ?: return
            } catch (e: Unreadable) {
                return write(output, Response.Whole(e.status, e.message.orEmpty()), last = true)
            }
            val last = request.headers["connection"].equals("close", ignoreCase = true)
            write(output, answer(request), last)
            if (last) return
        }
    }

    private class Unreadable(val status: Int, message: String) : Exception(message)

    // region Reading

    /** Null when the other side has nothing more to ask. */
    private fun read(input: InputStream, output: OutputStream): Request? {
        val first = line(input) ?: return null
        val parts = first.split(' ')
        if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) throw Unreadable(400, "This is not an HTTP request.")
        val headers = HashMap<String, String>()
        while (true) {
            val line = line(input) ?: throw IOException("Cut off")
            if (line.isEmpty()) break
            if (headers.size >= MAX_HEADERS) throw Unreadable(431, "Too many headers.")
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':', "").trim()
        }
        if (headers["expect"].equals("100-continue", ignoreCase = true)) {
            output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
            output.flush()
        }
        val body = when {
            headers["transfer-encoding"].orEmpty().contains("chunked", ignoreCase = true) -> chunks(input)
            else -> {
                val length = headers["content-length"]?.let { it.toIntOrNull() ?: throw Unreadable(400, "Bad length.") } ?: 0
                bytes(input, length)
            }
        }
        return Request(parts[0].uppercase(), parts[1].substringBefore('?'), headers, body)
    }

    private fun line(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (true) {
            when (val next = input.read()) {
                -1 -> return if (line.size() == 0) null else throw IOException("Cut off")
                '\n'.code -> return line.toString("UTF-8").removeSuffix("\r")
                else -> line.write(next)
            }
            if (line.size() > MAX_LINE) throw Unreadable(431, "This line is too long.")
        }
    }

    private fun bytes(input: InputStream, length: Int): ByteArray {
        if (length !in 0..MAX_BODY) throw Unreadable(413, "This request is too long.")
        val bytes = ByteArray(length)
        var have = 0
        while (have < length) {
            val more = input.read(bytes, have, length - have)
            if (more < 0) throw IOException("Cut off")
            have += more
        }
        return bytes
    }

    private fun chunks(input: InputStream): ByteArray {
        val body = ByteArrayOutputStream()
        while (true) {
            val size = line(input)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: throw Unreadable(400, "Bad chunk.")
            if (size == 0) break
            if (size < 0 || body.size() + size > MAX_BODY) throw Unreadable(413, "This request is too long.")
            body.write(bytes(input, size))
            line(input)
        }
        while (!line(input).isNullOrEmpty()) Unit
        return body.toByteArray()
    }

    // endregion

    private suspend fun write(output: OutputStream, response: Response, last: Boolean) {
        val connection = "Connection: ${if (last) "close" else "keep-alive"}\r\n"
        when (response) {
            is Response.Whole -> {
                val body = response.body.toByteArray()
                val extra = response.headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" }
                val type = if (body.isEmpty()) "" else "Content-Type: ${response.type}\r\n"
                output.write(
                    ("HTTP/1.1 ${response.status} ${REASONS[response.status] ?: "Error"}\r\n$type" +
                        "Content-Length: ${body.size}\r\nCache-Control: no-store\r\n$extra$connection\r\n").toByteArray() + body,
                )
                output.flush()
            }
            is Response.Stream -> {
                output.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: ${response.type}\r\nTransfer-Encoding: chunked\r\n" +
                        "Cache-Control: no-store\r\n$connection\r\n").toByteArray(),
                )
                output.flush()
                response.write { text ->
                    val bytes = text.toByteArray()
                    output.write("${bytes.size.toString(16)}\r\n".toByteArray() + bytes + "\r\n".toByteArray())
                    output.flush()
                }
                output.write("0\r\n\r\n".toByteArray())
                output.flush()
            }
        }
    }

    private companion object {
        const val MAX_CONNECTIONS = 24
        const val MAX_HEADERS = 100
        const val MAX_LINE = 16_384
        const val MAX_BODY = 1_000_000
        const val IDLE_MS = 90_000

        val REASONS = mapOf(
            200 to "OK", 202 to "Accepted", 400 to "Bad Request", 401 to "Unauthorized", 404 to "Not Found",
            405 to "Method Not Allowed", 413 to "Content Too Large", 431 to "Request Header Fields Too Large",
        )

        fun listen(port: Int): ServerSocket {
            val here = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            return try {
                ServerSocket(port, 50, here)
            } catch (_: IOException) {
                // Another app has this one, so take any that is free.
                ServerSocket(0, 50, here)
            }
        }
    }
}
