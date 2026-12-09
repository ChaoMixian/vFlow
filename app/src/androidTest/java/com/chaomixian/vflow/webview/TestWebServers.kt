package com.chaomixian.vflow.webview

import okhttp3.tls.HeldCertificate
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket

data class RecordedRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String
) {
    fun header(name: String): String? = headers[name.lowercase()]
}

data class TestResponse(
    val statusCode: Int,
    val reasonPhrase: String = "",
    val headers: List<Pair<String, String>> = emptyList(),
    val body: ByteArray = ByteArray(0),
    val delayMs: Long = 0
) {
    companion object {
        fun html(body: String): TestResponse = TestResponse(
            200,
            "OK",
            listOf("Content-Type" to "text/html; charset=utf-8"),
            body.toByteArray(Charsets.UTF_8)
        )

        fun redirect(location: String, setCookie: String? = null): TestResponse {
            val headers = mutableListOf("Location" to location)
            if (setCookie != null) headers.add("Set-Cookie" to setCookie)
            return TestResponse(302, "Found", headers)
        }
    }
}

private object HttpWire {
    fun readRequest(input: InputStream): RecordedRequest? {
        val requestLine = readLine(input) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null

        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            headers[name] = headers[name]?.let { "$it, $value" } ?: value
        }
        val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
        var remaining = contentLength
        val body = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            body.write(buffer, 0, read)
            remaining -= read
        }
        return RecordedRequest(parts[0], parts[1], headers, body.toString(Charsets.UTF_8.name()))
    }

    fun writeResponse(output: OutputStream, response: TestResponse) {
        val reason = response.reasonPhrase.ifEmpty { reasonFor(response.statusCode) }
        val headerText = buildString {
            append("HTTP/1.1 ${response.statusCode} $reason\r\n")
            for ((name, value) in response.headers) {
                append("$name: $value\r\n")
            }
            append("Content-Length: ${response.body.size}\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headerText.toByteArray(Charsets.US_ASCII))
        output.write(response.body)
        output.flush()
    }

    private fun reasonFor(code: Int): String = when (code) {
        200 -> "OK"
        204 -> "No Content"
        302 -> "Found"
        307 -> "Temporary Redirect"
        308 -> "Permanent Redirect"
        404 -> "Not Found"
        else -> "Status $code"
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (line.isEmpty()) null else line.toString()
            if (b == '\n'.code) return line.toString().removeSuffix("\r")
            line.append(b.toChar())
            if (line.length > 16_384) return line.toString()
        }
    }
}

class TestHttpServer : Closeable {
    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val thread = Thread({ acceptLoop() }, "test-http-server").apply {
        isDaemon = true
        start()
    }

    @Volatile
    var router: (RecordedRequest) -> TestResponse = {
        TestResponse(404, "Not Found", listOf("Content-Type" to "text/plain"), "not found".toByteArray())
    }

    val requests = CopyOnWriteArrayList<RecordedRequest>()
    val port: Int get() = serverSocket.localPort

    fun url(path: String, host: String = "127.0.0.1"): String = "http://$host:$port$path"

    private fun acceptLoop() {
        while (!serverSocket.isClosed) {
            val socket = try {
                serverSocket.accept()
            } catch (_: SocketException) {
                return
            } catch (_: Exception) {
                continue
            }
            handle(socket)
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.use {
                it.soTimeout = 20_000
                val request = HttpWire.readRequest(BufferedInputStream(it.getInputStream())) ?: return
                requests.add(request)
                val response = router(request)
                if (response.delayMs > 0) Thread.sleep(response.delayMs)
                HttpWire.writeResponse(BufferedOutputStream(it.getOutputStream()), response)
            }
        } catch (_: Exception) {
            // The client may close early; tests assert on recorded requests.
        }
    }

    override fun close() {
        runCatching { serverSocket.close() }
        thread.interrupt()
    }
}

class TestHttpsServer : Closeable {
    private val serverSocket: SSLServerSocket = createSslContext()
        .serverSocketFactory
        .createServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
    private val thread = Thread({ acceptLoop() }, "test-https-server").apply {
        isDaemon = true
        start()
    }

    @Volatile
    var router: (RecordedRequest) -> TestResponse = {
        TestResponse(200, "OK", listOf("Content-Type" to "image/png"), ByteArray(0))
    }

    val requests = CopyOnWriteArrayList<RecordedRequest>()
    val port: Int get() = serverSocket.localPort

    fun url(path: String): String = "https://127.0.0.1:$port$path"

    private fun acceptLoop() {
        while (!serverSocket.isClosed) {
            val socket = try {
                serverSocket.accept()
            } catch (_: SocketException) {
                return
            } catch (_: Exception) {
                continue
            }
            handle(socket)
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.use {
                it.soTimeout = 20_000
                val request = HttpWire.readRequest(BufferedInputStream(it.getInputStream())) ?: return
                requests.add(request)
                val response = router(request)
                HttpWire.writeResponse(BufferedOutputStream(it.getOutputStream()), response)
            }
        } catch (_: Exception) {
            // TLS is expected to fail for the self-signed certificate test.
        }
    }

    override fun close() {
        runCatching { serverSocket.close() }
        thread.interrupt()
    }

    private fun createSslContext(): SSLContext {
        val held = HeldCertificate.Builder()
            .commonName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .addSubjectAlternativeName("localhost")
            .build()
        val password = "vflow-test".toCharArray()
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("server", held.keyPair.private, password, arrayOf(held.certificate))
        }
        val keyManagerFactory = KeyManagerFactory
            .getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(keyStore, password) }
        return SSLContext.getInstance("TLS").apply {
            init(keyManagerFactory.keyManagers, null, null)
        }
    }
}
