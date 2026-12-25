package com.flo.mediaclub.data

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

internal data class RecordedRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String,
)

internal data class TestResponse(
    val status: Int = 200,
    val body: String = "{}",
)

/**
 * Minimal loopback HTTP server for app contract tests. It uses only JDK sockets
 * so the app tests stay free of extra dependencies and exercise the real
 * `HttpURLConnection` transport used by ApiClient.
 */
internal class TestHttpServer(
    private val concurrentConnections: Boolean = false,
    private val handler: (RecordedRequest) -> TestResponse,
) : Closeable {
    constructor(handler: (RecordedRequest) -> TestResponse) : this(false, handler)

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val lock = Any()
    private val recorded = mutableListOf<RecordedRequest>()

    val baseUrl: String = "http://localhost:${socket.localPort}"

    val requests: List<RecordedRequest>
        get() = synchronized(lock) { recorded.toList() }

    private val thread = Thread(::acceptLoop, "mediaclub-test-http").apply {
        isDaemon = true
        start()
    }

    private fun acceptLoop() {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: Exception) {
                break
            }
            if (concurrentConnections) {
                Thread({ handleConnection(client) }, "mediaclub-test-http-conn").apply {
                    isDaemon = true
                    start()
                }
            } else {
                handleConnection(client)
            }
        }
    }

    private fun handleConnection(client: Socket) {
        try {
            handle(client)
        } catch (_: Exception) {
            // Keep serving other requests; tests assert on recorded requests.
        } finally {
            runCatching { client.close() }
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 5_000
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(" ")
        val method = parts.getOrElse(0) { "" }
        val path = parts.getOrElse(1) { "/" }
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val separator = line.indexOf(':')
            if (separator > 0) {
                headers[line.substring(0, separator).trim().lowercase()] =
                    line.substring(separator + 1).trim()
            }
        }
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val bodyBytes = ByteArray(contentLength)
        var read = 0
        while (read < contentLength) {
            val count = input.read(bodyBytes, read, contentLength - read)
            if (count < 0) break
            read += count
        }
        val request = RecordedRequest(
            method = method,
            path = path,
            headers = headers,
            body = String(bodyBytes, 0, read, Charsets.UTF_8),
        )
        synchronized(lock) { recorded += request }
        val response = handler(request)
        val body = response.body.toByteArray(Charsets.UTF_8)
        val reason = when (response.status) {
            200 -> "OK"
            201 -> "Created"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            409 -> "Conflict"
            else -> "Status"
        }
        val head = "HTTP/1.1 ${response.status} $reason\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        val output = client.getOutputStream()
        output.write(head.toByteArray(Charsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    private fun readLine(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value == -1) {
                return if (bytes.size() == 0) null else String(bytes.toByteArray(), Charsets.US_ASCII)
            }
            if (value == '\n'.code) {
                val line = String(bytes.toByteArray(), Charsets.US_ASCII)
                return line.removeSuffix("\r")
            }
            bytes.write(value)
        }
    }

    override fun close() {
        runCatching { socket.close() }
        thread.interrupt()
    }
}
