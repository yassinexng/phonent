package local.phonent

import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PinTest {
    private class Identity(val tls: SSLContext, val cert: String)

    companion object {
        private const val base = "https://localhost:8765/v1"
        private const val key = "test-only-bearer-token"
        private val original by lazy { identity() }
        private val replacement by lazy { identity() }

        private fun identity(): Identity {
            val dir = Files.createTempDirectory("pc-tls").toFile()
            try {
                val file = File(dir, "pc.p12")
                val password = UUID.randomUUID().toString()
                // The name deliberately doesn't match localhost. The normal HTTPS test uses the IP.
                val tool = ProcessBuilder(File(System.getProperty("java.home"), "bin/keytool").path,
                    "-genkeypair", "-alias", "pc", "-keyalg", "EC", "-groupname", "secp256r1",
                    "-dname", "CN=pc.invalid", "-ext", "SAN=IP:127.0.0.1", "-storetype", "PKCS12",
                    "-keystore", file.path, "-storepass:env", "TEST_STORE_PASSWORD", "-noprompt")
                tool.environment()["TEST_STORE_PASSWORD"] = password
                val process = tool.redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                check(process.waitFor() == 0) { output }
                val store = KeyStore.getInstance("PKCS12")
                file.inputStream().use { store.load(it, password.toCharArray()) }
                val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                managers.init(store, password.toCharArray())
                val tls = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
                val hash = MessageDigest.getInstance("SHA-256").digest(store.getCertificate("pc").encoded)
                return Identity(tls, Base64.getUrlEncoder().withoutPadding().encodeToString(hash))
            } finally { dir.deleteRecursively() }
        }
    }

    @Before fun enableTunnel() { Computer.tunnel = true }
    @After fun disableTunnel() { Computer.tunnel = false }

    private fun config(pin: String = original.cert, token: String = key, address: String = base) =
        ApiConfig(address, "small", token, 0.0, 0.0, 0.0, 0.0, pin)

    private fun chat(c: ApiConfig) = Api.stream(c, JSONArray().put("hello"), JSONArray(), 0.5, 32, {}, {})

    // Read through TLS so even a partial HTTP header counts, but handshake records don't.
    private fun serve(socket: SSLSocket, redirect: Boolean, count: AtomicInteger): Unit = socket.use {
        it.soTimeout = 5000
        val input = it.inputStream
        val headers = StringBuilder()
        try {
            it.startHandshake()
            while (!headers.endsWith("\r\n\r\n")) {
                val byte = input.read()
                if (byte == -1) return
                count.incrementAndGet()
                headers.append(byte.toChar())
            }
        } catch (_: IOException) { return }
        val size = Regex("(?i)Content-Length: (\\d+)").find(headers)?.groupValues?.get(1)?.toInt() ?: 0
        val body = if (size == 0) ByteArray(0) else ByteArray(size) { input.read().toByte() } // One at a time: this TLS engine waits for a full buffer.
        count.addAndGet(body.size)
        val status = when {
            !headers.contains("Authorization: Bearer $key\r\n", ignoreCase = true) -> "401 Unauthorized"
            redirect -> "302 Found\r\nLocation: https://127.0.0.1:1/v1/models"
            else -> "200 OK"
        }
        val data = when {
            status != "200 OK" -> ""
            headers.startsWith("GET /v1/models ") -> """{"data":[{"id":"small"}]}"""
            else -> {
                check(headers.startsWith("POST /v1/chat/completions ") && body.decodeToString().contains("hello")) { "$headers|${body.decodeToString()}" }
                "data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\n\ndata: [DONE]\n\n"
            }
        }
        val response = "HTTP/1.1 $status\r\nContent-Length: ${data.length}\r\nConnection: close\r\n\r\n$data"
        it.outputStream.write(response.toByteArray())
    }

    private fun exchange(pc: Identity, redirect: Boolean = false, client: () -> Unit): Int {
        val server = pc.tls.serverSocketFactory.createServerSocket() as SSLServerSocket
        return server.use {
            server.reuseAddress = true
            server.bind(InetSocketAddress("127.0.0.1", 8765))
            // A refused client may try a second time. Every connection is answered and every byte counted.
            val bytes = AtomicInteger()
            var broken: Throwable? = null
            val received = FutureTask {
                while (true) {
                    val socket = try { server.accept() as SSLSocket } catch (e: IOException) { if (server.isClosed) break else continue }
                    // Closing after a refusal fails too; what was read is already counted.
                    try { serve(socket, redirect, bytes) } catch (_: IOException) {} catch (e: Throwable) { broken = e }
                }
                bytes.get()
            }
            thread(isDaemon = true) { received.run() }
            try { client() } catch (e: Throwable) { broken?.let(e::addSuppressed); throw e } finally { server.close() }
            received.get(10, TimeUnit.SECONDS)
        }
    }

    @Test fun pinnedModelsAndChatWorkAcrossRestarts() {
        val saved = config()
        assertTrue(exchange(original) { assertEquals(listOf("small"), Api.models(saved)) } > 0)
        assertTrue(exchange(original) { assertEquals("hi", chat(saved).text) } > 0)
    }

    @Test fun wrongPinSendsNoHeaders() {
        val bytes = exchange(original) {
            val error = assertThrows(IOException::class.java) { Api.models(config(pin = replacement.cert)) }
            assertEquals(Computer.changed, error.message)
        }
        assertEquals(0, bytes)
    }

    @Test fun changedCertificateReceivesNoChatBytes() {
        val paired = config()
        exchange(original) { assertEquals(listOf("small"), Api.models(paired)) }
        val bytes = exchange(replacement) {
            val error = assertThrows(IOException::class.java) { chat(paired) }
            assertEquals(Computer.changed, error.message)
        }
        assertEquals(0, bytes)
    }

    @Test fun correctPinDoesNotReplaceKeyOrPermitRedirects() {
        exchange(original) {
            val error = assertThrows(IOException::class.java) { Api.models(config(token = "wrong")) }
            assertEquals("The server rejected the API key. Check your key.", error.message)
        }
        exchange(original, redirect = true) {
            val error = assertThrows(IOException::class.java) { Api.models(config()) }
            assertEquals("The server redirected the request. Check the server address.", error.message)
        }
    }

    /** A new code on the computer is not a network problem. */
    @Test fun replacedCodeAsksForANewScan() {
        val app = RuntimeEnvironment.getApplication()
        Api.save(app, config(token = ""))
        Options.useApi(app, true)
        val said = CompletableFuture<String>()
        val listener = object : Brain.Listener {
            override fun status(text: String) {}
            override fun reply(text: String) { said.complete(text) }
            override fun computerOffline() { said.complete("offline") }
            override fun action(text: String) {}
            override fun appReady(id: String) {}
            override fun heard(text: String) {}
            override fun askSend(person: People.Person, text: String, answer: (Boolean) -> Unit) = answer(false)
            override fun askWeb(query: String, answer: (Boolean) -> Unit) = answer(false)
            override fun webDone(query: String) {}
            override fun offline() {}
            override fun finished() {}
            override fun confirm(question: String, yes: String, answer: (Boolean) -> Unit) = answer(false)
        }
        // Not Brain.get: that one may still hold the application of an earlier test.
        val brain = Brain::class.java.getDeclaredConstructor(android.content.Context::class.java)
            .apply { isAccessible = true }.newInstance(app)
        exchange(original) {
            brain.ask("Write a poem about rain", null, listener)
            assertEquals(Computer.replaced, said.get(20, TimeUnit.SECONDS))
        }
    }

    @Test fun normalHttpsStillRequiresSystemTrustEvenWithMatchingPin() {
        val factory = HttpsURLConnection.getDefaultSSLSocketFactory()
        val verifier = HttpsURLConnection.getDefaultHostnameVerifier()
        exchange(original) { assertEquals(listOf("small"), Api.models(config())) }
        assertSame(factory, HttpsURLConnection.getDefaultSSLSocketFactory())
        assertSame(verifier, HttpsURLConnection.getDefaultHostnameVerifier())
        val bytes = exchange(original) {
            val normal = config(address = "https://127.0.0.1:8765/v1")
            val error = assertThrows(IOException::class.java) { Api.models(normal) }
            assertEquals("Could not reach the server. Check your network and server address.", error.message)
        }
        assertEquals(0, bytes)
    }
}
