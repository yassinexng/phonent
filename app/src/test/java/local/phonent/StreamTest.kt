package local.phonent

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Whether an answer that ends early is told apart from a finished one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StreamTest {
    private val hi = """{"choices":[{"delta":{"content":"hi"}}]}"""
    private val call = """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"set_timer","arguments":"{\"minutes\":1"}}]}}]}"""
    private val rest = """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"0}"}}]}}]}"""
    private fun end(reason: String) = """{"choices":[{"delta":{},"finish_reason":"$reason"}]}"""

    private fun answer(socket: Socket, status: String, events: List<String>) = socket.use {
        val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        var size = 0
        while (true) {
            val line = input.readLine() ?: return@use
            if (line.isEmpty()) break
            if (line.startsWith("Content-Length:", ignoreCase = true)) size = line.substringAfter(':').trim().toInt()
        }
        repeat(size) { input.read() }
        val body = events.joinToString("") { event -> "data: $event\n\n" }
        it.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
    }

    private fun ask(vararg events: String, status: String = "200 OK"): Api.Answer =
        ServerSocket(0, 5, InetAddress.getByName("localhost")).use { server ->
            thread(isDaemon = true) { runCatching { while (true) answer(server.accept(), status, events.toList()) } }
            val config = ApiConfig("http://localhost:${server.localPort}/v1", "small", "", 0.0, 0.0, 0.0, 0.0)
            val message = JSONObject().put("role", "user").put("content", "hello")
            Api.stream(config, JSONArray().put(message), JSONArray(), 0.5, 32, {}, {})
        }

    @Test fun eitherMarkerEndsAnAnswer() {
        assertEquals("hi", ask(hi, "[DONE]").text)
        assertEquals("hi", ask(hi, end("stop")).text)
        assertEquals("hi", ask(hi, end("length")).text)
        assertEquals(10, ask(call, rest, end("tool_calls")).calls.single().arguments.getInt("minutes"))
    }

    @Test fun missingMarkerIsReportedWithTheText() {
        val cut = assertThrows(Api.CutOff::class.java) { ask(hi) }
        assertEquals("hi", cut.answer.text)
        assertEquals(Api.CUT, cut.message)
    }

    @Test fun halfAToolCallIsNeverReturned() {
        for (events in listOf(arrayOf(call), arrayOf(call, end("length")), arrayOf(call, end("length"), "[DONE]"))) {
            val cut = assertThrows(Api.CutOff::class.java) { ask(*events) }
            assertTrue(cut.answer.calls.isEmpty())
        }
    }

    @Test fun refusedKeyIsKeptApart() {
        assertThrows(Api.KeyRejected::class.java) { ask(status = "401 Unauthorized") }
    }
}
