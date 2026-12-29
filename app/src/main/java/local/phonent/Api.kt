package local.phonent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.LocalDate
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** Connection settings; prices are dollars per million tokens and zero limits are unlimited. */
class ApiConfig(
    val base: String, val model: String, val key: String,
    val priceIn: Double, val priceOut: Double, val dayLimit: Double, val monthLimit: Double,
    val cert: String = ""
) {
    /** Whether a server address and model have been configured. */
    val ready: Boolean get() = base.isNotBlank() && model.isNotBlank()
}

/** Blocking chat client. Only one stream may run at a time. */
object Api {
    /** A completed tool request. */
    class Call(val id: String, val name: String, val arguments: JSONObject)

    /** Accumulated text, reasoning, tool requests, and token usage. */
    class Answer(
        val text: String, val thinking: String, val calls: List<Call>,
        val tokensIn: Int, val tokensOut: Int
    )

    private const val ALIAS = "local.phonent.api.key"
    internal open class ClientError(message: String) : IOException(message)
    /** Kept apart, because for a paired computer it means that its code was replaced. */
    internal class KeyRejected : ClientError("The server rejected the API key. Check your key.")
    internal const val CUT = "The answer was cut off before the end. Try again."
    /** The connection ended without a finish marker. The text may be shown, but its tool calls are gone. */
    internal class CutOff(val answer: Answer) : IOException(CUT)
    private val lock = Any()
    private class Running {
        @Volatile var cancelled = false
        @Volatile var connection: HttpURLConnection? = null
    }
    @Volatile private var running: Running? = null
    private class Fragment {
        val id = StringBuilder()
        val name = StringBuilder()
        val arguments = StringBuilder()
    }

    private fun normalized(base: String): String = base.trim().trimEnd('/')
        .removeSuffix("/chat/completions").trimEnd('/')

    /** Both manual connection forms use the same cleartext exception. No URL credentials. */
    internal fun serverUrl(address: String, query: Boolean = false): URL {
        val url = try { 
            val uri = java.net.URI(address)
            // Home computers may have an underscore in their name, which URI doesn't take as a host.
            if (uri.host == null && uri.rawAuthority?.matches(Regex("[A-Za-z0-9._-]+(:\\d{1,5})?")) == true) uri.toURL()
            else uri.parseServerAuthority().toURL()
        }
        catch (_: Exception) { throw ClientError("Enter a valid server address.") }
        val host = url.host.lowercase(java.util.Locale.ROOT)
        val octets = host.split('.')
        val ipv4 = octets.size == 4 && octets.all {
            it.isNotEmpty() && it == it.toIntOrNull()?.toString() && it.all { ch -> ch in '0'..'9' } &&
                (it.toIntOrNull() ?: -1) in 0..255
        }
        val privateV4 = ipv4 && (octets[0] == "10" ||
            (octets[0] == "192" && octets[1] == "168") ||
            (octets[0] == "172" && (octets[1].toIntOrNull() ?: 0) in 16..31))
        val local = host == "localhost" || (host.endsWith(".local") && host.length > 6) || privateV4
        if (host.isBlank() || url.userInfo != null || (url.query != null && !query) || url.ref != null || url.port == 0 || url.port > 65535 ||
            !(url.protocol == "https" || (url.protocol == "http" && local))) {
            throw ClientError("Use HTTPS, or HTTP with a local server address.")
        }
        return url
    }

    private class PinMismatch : CertificateException()

    private class Pin(cert: String) : X509TrustManager {
        private val expected = cert.toByteArray(StandardCharsets.US_ASCII)

        fun matches(leaf: X509Certificate): Boolean {
            val digest = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
            val actual = java.util.Base64.getUrlEncoder().withoutPadding().encode(digest)
            return MessageDigest.isEqual(expected, actual)
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (chain.isEmpty() || !matches(chain[0])) throw PinMismatch()
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            throw CertificateException()
        }

        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    }

    private fun connect(config: ApiConfig, path: String, post: Boolean): HttpURLConnection {
        val url = serverUrl(normalized(config.base) + path)
        val base = url.toExternalForm().removeSuffix(path)
        if (Computer.legacy(base)) throw Computer.ScanAgain(Computer.outdated)
        val connection = url.openConnection() as HttpURLConnection
        // Without a scanned fingerprint this is a server the person added; the system then checks its certificate as usual.
        if (Computer.accepts(base) && config.cert.isNotEmpty()) {
            val pin = Pin(config.cert)
            val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(pin), null) }
            connection as HttpsURLConnection
            connection.useCaches = false
            connection.sslSocketFactory = context.socketFactory
            // The scanned certificate identifies the computer, not its name on the network.
            connection.setHostnameVerifier { _, session ->
                val leaf = session.peerCertificates.firstOrNull() as? X509Certificate
                leaf != null && pin.matches(leaf)
            }
        }
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 20_000
        connection.readTimeout = 90_000
        connection.requestMethod = if (post) "POST" else "GET"
        connection.setRequestProperty("Accept", if (post) "text/event-stream" else "application/json")
        if (config.key.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer ${config.key}")
        if (post) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        return connection
    }

    @Synchronized private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val old = store.getKey(ALIAS, null)
        if (old is SecretKey) return old
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun encrypt(value: String): String {
        if (value.isEmpty()) return ""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        val data = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(data, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String = try {
        if (value.isEmpty()) "" else {
            val parts = value.split(':', limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secret(),
                GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8)
        }
    } catch (_: Exception) { "" }

    /** Loads settings, returning an empty key when decryption fails. */
    fun load(c: Context): ApiConfig = try {
        val p = c.getSharedPreferences("api", Context.MODE_PRIVATE)
        fun number(name: String): Double = p.getString(name, "0")?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0 } ?: 0.0
        ApiConfig(p.getString("base", "") ?: "", p.getString("model", "") ?: "",
            decrypt(p.getString("key", "") ?: ""), number("priceIn"), number("priceOut"),
            number("dayLimit"), number("monthLimit"), p.getString("cert", "").orEmpty())
    } catch (_: Exception) { throw IOException("Could not load server settings.") }

    /** Saves settings with the API key encrypted by AndroidKeyStore. */
    fun save(c: Context, config: ApiConfig) {
        try {
            val values = listOf(config.priceIn, config.priceOut, config.dayLimit, config.monthLimit)
            if (values.any { !it.isFinite() || it < 0 })
                throw IOException("Prices and limits must be nonnegative numbers.")
            val base = normalized(config.base)
            if (base.isNotEmpty()) serverUrl(base)
            val encrypted = encrypt(config.key)
            val ok = c.getSharedPreferences("api", Context.MODE_PRIVATE).edit()
                .putString("base", base).putString("model", config.model.trim())
                .putString("cert", if (Computer.accepts(base)) config.cert else "")
                .putString("key", encrypted).putString("priceIn", config.priceIn.toString())
                .putString("priceOut", config.priceOut.toString())
                .putString("dayLimit", config.dayLimit.toString())
                .putString("monthLimit", config.monthLimit.toString()).commit()
            if (!ok) throw IOException("Could not save server settings.")
        } catch (e: IOException) { throw e }
        catch (_: Exception) { throw IOException("Could not securely save server settings.") }
    }

    private fun readLimited(input: InputStream?): String {
        if (input == null) return ""
        return input.bufferedReader(StandardCharsets.UTF_8).use { reader ->
            val result = StringBuilder()
            val chars = CharArray(1024)
            while (result.length < 8192) {
                val size = reader.read(chars, 0, minOf(chars.size, 8192 - result.length))
                if (size < 0) break
                result.append(chars, 0, size)
            }
            result.toString()
        }
    }

    // A server error can echo credentials or the entire request.
    private fun httpError(status: Int): IOException {
        val message = when (status) {
            401 -> return KeyRejected()
            402 -> "Your server account needs credit."
            404 -> "The server address or model was not found."
            429 -> "The server is busy or your quota was reached. Try again later."
            in 500..599 -> "The server is having trouble. Try again later."
            in 300..399 -> "The server redirected the request. Check the server address."
            else -> "The server could not complete the request (HTTP $status)."
        }
        return ClientError(message)
    }

    private fun failure(e: Exception, unreadable: String): IOException {
        if (e is ClientError || e is Computer.ScanAgain) return e as IOException
        if (generateSequence<Throwable>(e) { it.cause }.any { it is PinMismatch })
            return Computer.ScanAgain(Computer.changed)
        return if (e is IOException) IOException("Could not reach the server. Check your network and server address.", e)
        else IOException(unreadable, e)
    }

    /** Lists model IDs advertised by the server. */
    fun models(config: ApiConfig): List<String> {
        var connection: HttpURLConnection? = null
        try {
            val conn = connect(config, "/models", false)
            connection = conn
            val status = conn.responseCode
            if (status !in 200..299) throw httpError(status)
            val root = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { JSONObject(it.readText()) }
            val data = root.optJSONArray("data") ?: throw ClientError("The server sent an invalid model list.")
            return (0 until data.length()).mapNotNull {
                data.optJSONObject(it)?.optString("id")?.takeIf { id -> id.isNotBlank() }
            }.distinct().sorted()
        } catch (e: Exception) { throw failure(e, "Could not read the server's model list.") }
        finally { connection?.disconnect() }
    }

    /** Stops the current stream; it returns the material received before cancellation. */
    fun cancel() {
        val state = synchronized(lock) { running?.also { it.cancelled = true } }
        state?.connection?.disconnect()
    }

    /** Streams a completion; callbacks receive the entire accumulated text or reasoning. */
    fun stream(
        config: ApiConfig, messages: JSONArray, tools: JSONArray, temperature: Double,
        maxTokens: Int, onText: (String) -> Unit, onThinking: (String) -> Unit
    ): Answer {
        val state = Running()
        synchronized(lock) {
            if (running != null) throw ClientError("Another response is still running.")
            running = state
        }
        val text = StringBuilder()
        val thinking = StringBuilder()
        val fragments = sortedMapOf<Int, Fragment>()
        var inputTokens: Int? = null
        var outputTokens: Int? = null
        var done = false
        var reason = ""
        try {
            if (!config.ready) throw ClientError("Enter a server address and model first.")
            if (!temperature.isFinite() || maxTokens <= 0)
                throw ClientError("Choose a valid temperature and a positive token limit.")
            val request = JSONObject().put("model", config.model).put("messages", messages)
                .put("stream", true).put("stream_options", JSONObject().put("include_usage", true))
                .put("temperature", temperature).put("max_tokens", maxTokens)
            if (tools.length() > 0) request.put("tools", tools)
            for (attempt in 0..1) {
                if (state.cancelled) break
                val conn = connect(config, "/chat/completions", true)
                state.connection = conn
                try {
                    if (state.cancelled) break
                    conn.outputStream.use { it.write(request.toString().toByteArray(StandardCharsets.UTF_8)) }
                    if (state.cancelled) break
                    val status = conn.responseCode
                    if (status !in 200..299) {
                        val body = readLimited(conn.errorStream)
                        if (status == 400 && attempt == 0) {
                            val error = body.lowercase(java.util.Locale.ROOT)
                            var changed = false
                            for (field in listOf("stream_options", "max_tokens", "temperature")) {
                                if (error.contains(field) && request.has(field)) {
                                    request.remove(field)
                                    if (field == "max_tokens") request.put("max_completion_tokens", maxTokens)
                                    changed = true
                                }
                            }
                            if (changed) continue
                        }
                        throw httpError(status)
                    }
                    conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                        done = readEvents(reader, state) { data ->
                            val event = JSONObject(data)
                            if (!event.isNull("error")) throw httpError(400)
                            event.optJSONObject("usage")?.let { usage ->
                                if (usage.has("prompt_tokens") && !usage.isNull("prompt_tokens"))
                                    inputTokens = usage.optInt("prompt_tokens").coerceAtLeast(0)
                                if (usage.has("completion_tokens") && !usage.isNull("completion_tokens"))
                                    outputTokens = usage.optInt("completion_tokens").coerceAtLeast(0)
                            }
                            val choices = event.optJSONArray("choices")
                            for (i in 0 until (choices?.length() ?: 0)) {
                                val choice = choices?.optJSONObject(i) ?: continue
                                if (choice.optInt("index", 0) != 0) continue
                                if (!choice.isNull("finish_reason")) reason = choice.optString("finish_reason", "").ifEmpty { reason }
                                val delta = choice.optJSONObject("delta") ?: continue
                                if (!delta.isNull("content")) {
                                    val part = delta.optString("content", "")
                                    if (part.isNotEmpty()) { text.append(part); onText(text.toString()) }
                                }
                                val reason = if (!delta.isNull("reasoning_content"))
                                    delta.optString("reasoning_content", "") else delta.optString("reasoning", "")
                                if (reason.isNotEmpty()) { thinking.append(reason); onThinking(thinking.toString()) }
                                val calls = delta.optJSONArray("tool_calls") ?: continue
                                for (j in 0 until calls.length()) {
                                    val call = calls.optJSONObject(j) ?: continue
                                    val index = call.optInt("index", j)
                                    val fragment = fragments.getOrPut(index) { Fragment() }
                                    if (!call.isNull("id") && fragment.id.isEmpty()) fragment.id.append(call.optString("id", ""))
                                    call.optJSONObject("function")?.let { function ->
                                        if (!function.isNull("name") && function.optString("name") != fragment.name.toString()) fragment.name.append(function.optString("name", ""))
                                        if (!function.isNull("arguments")) fragment.arguments.append(function.optString("arguments", ""))
                                    }
                                }
                            }
                        }
                    }
                    break
                } finally {
                    state.connection = null
                    conn.disconnect()
                }
            }
        } catch (e: Exception) {
            if (!state.cancelled) throw failure(e, "Could not read the server's response.")
        } finally {
            synchronized(lock) { if (running === state) running = null }
        }
        // A length limit also ends a tool call halfway.
        val cut = !state.cancelled && (!done && reason.isEmpty() || reason == "length" && fragments.isNotEmpty())
        val calls = if (cut) emptyList() else fragments.values.map {
            val args = try { JSONObject(it.arguments.toString()) } catch (_: Exception) { JSONObject() }
            Call(it.id.toString().ifBlank { "call_" + UUID.randomUUID() }, it.name.toString(), args)
        }
        val outputLength = text.length.toLong() + thinking.length + fragments.values.sumOf {
            it.name.length.toLong() + it.arguments.length
        }
        fun estimate(length: Long): Int = ((length + 3) / 4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val answer = Answer(text.toString(), thinking.toString(), calls,
            inputTokens ?: estimate(messages.toString().length.toLong() +
                (if (tools.length() > 0) tools.toString().length else 0)),
            outputTokens ?: estimate(outputLength))
        if (cut) throw CutOff(answer)
        return answer
    }

    /** True when the server said that it was done. */
    private fun readEvents(reader: BufferedReader, state: Running, consume: (String) -> Unit): Boolean {
        val data = StringBuilder()
        var first = true
        fun dispatch(): Boolean {
            if (data.isEmpty()) return true
            val value = data.toString().removeSuffix("\n")
            data.setLength(0)
            if (value.trim() == "[DONE]") return false
            if (value.isNotBlank() && !state.cancelled) consume(value)
            return !state.cancelled
        }
        while (!state.cancelled) {
            var line = reader.readLine() ?: break
            if (first) { line = line.removePrefix("\uFEFF"); first = false }
            if (line.isEmpty()) {
                if (!dispatch()) return !state.cancelled
            } else if (!line.startsWith(":")) {
                val colon = line.indexOf(':')
                val field = if (colon < 0) line else line.substring(0, colon)
                if (field == "data") {
                    val value = if (colon < 0) "" else line.substring(colon + 1).removePrefix(" ")
                    data.append(value).append('\n')
                }
            }
        }
        return !state.cancelled && !dispatch() && !state.cancelled
    }
}

/** Thread-safe local usage totals, with daily records retained for ninety days. */
object Usage {
    /** Usage for a local calendar date. */
    class Day(val date: LocalDate, val tokensIn: Int, val tokensOut: Int, val cost: Double)

    private fun file(c: Context) = AtomicFile(java.io.File(c.filesDir, "usage.json"))

    private fun read(c: Context): JSONObject = try {
        val atomic = file(c)
        if (!atomic.baseFile.exists() && !java.io.File(c.filesDir, "usage.json.bak").exists())
            JSONObject().put("days", JSONObject()).put("chats", JSONObject())
        else atomic.openRead().bufferedReader(StandardCharsets.UTF_8).use {
            val root = JSONObject(it.readText())
            root.getJSONObject("days")
            root.getJSONObject("chats")
            root
        }
    } catch (_: Exception) { throw IOException("Could not read saved usage.") }

    private fun write(c: Context, root: JSONObject) {
        val atomic = file(c)
        var output: java.io.FileOutputStream? = null
        try {
            val stream = atomic.startWrite()
            output = stream
            stream.write(root.toString().toByteArray(StandardCharsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (_: Exception) {
            try { atomic.failWrite(output) } catch (_: Exception) { }
            throw IOException("Could not save usage. Check available storage.")
        }
    }

    private fun plus(a: Int, b: Int): Int = (a.toLong() + b).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

    /** Adds usage atomically, retaining lifetime chat totals and ninety days of daily totals. */
    @Synchronized fun add(c: Context, chat: Long, tokensIn: Int, tokensOut: Int, cost: Double) {
        if (tokensIn < 0 || tokensOut < 0 || !cost.isFinite() || cost < 0)
            throw IOException("Usage must contain nonnegative tokens and a valid cost.")
        try {
            val root = read(c)
            val days = root.getJSONObject("days")
            val today = LocalDate.now()
            val oldest = today.minusDays(89)
            val keys = days.keys().asSequence().toList()
            for (key in keys) {
                val date = LocalDate.parse(key)
                if (date.isBefore(oldest)) days.remove(key)
            }
            val day = days.optJSONObject(today.toString()) ?: JSONObject()
            val totalCost = day.optDouble("cost", 0.0) + cost
            if (!totalCost.isFinite()) throw IOException("The usage cost is too large.")
            day.put("in", plus(day.optInt("in"), tokensIn))
                .put("out", plus(day.optInt("out"), tokensOut)).put("cost", totalCost)
            days.put(today.toString(), day)
            val chats = root.getJSONObject("chats")
            chats.put(chat.toString(), plus(plus(chats.optInt(chat.toString()), tokensIn), tokensOut))
            write(c, root)
        } catch (e: IOException) { throw e }
        catch (_: Exception) { throw IOException("Could not update saved usage.") }
    }

    /** Returns the total tokens recorded for this chat. */
    @Synchronized fun chat(c: Context, chat: Long): Int = read(c).getJSONObject("chats").optInt(chat.toString())

    private fun day(days: JSONObject, date: LocalDate): Day {
        val entry = days.optJSONObject(date.toString())
        return Day(date, entry?.optInt("in") ?: 0, entry?.optInt("out") ?: 0,
            entry?.optDouble("cost", 0.0) ?: 0.0)
    }

    /** Returns consecutive days, oldest first, including empty days and ending today. */
    @Synchronized fun days(c: Context, count: Int): List<Day> {
        if (count < 0) throw IOException("The number of days cannot be negative.")
        val days = read(c).getJSONObject("days")
        val today = LocalDate.now()
        return List(count) { day(days, today.minusDays((count - 1 - it).toLong())) }
    }

    private fun monthTotal(days: JSONObject, today: LocalDate): Double {
        var date = today.withDayOfMonth(1)
        var total = 0.0
        while (!date.isAfter(today)) { total += day(days, date).cost; date = date.plusDays(1) }
        return total
    }

    /** Returns recorded spending in the current calendar month. */
    @Synchronized fun month(c: Context): Double = monthTotal(read(c).getJSONObject("days"), LocalDate.now())

    /** Explains a reached daily or monthly limit, or returns null. */
    @Synchronized fun blocked(c: Context, config: ApiConfig): String? {
        val days = read(c).getJSONObject("days")
        val today = LocalDate.now()
        return when {
            config.dayLimit > 0 && day(days, today).cost >= config.dayLimit -> "Today's spending limit has been reached."
            config.monthLimit > 0 && monthTotal(days, today) >= config.monthLimit -> "This month's spending limit has been reached."
            else -> null
        }
    }

    /** Calculates the dollar cost of the supplied token counts. */
    fun cost(config: ApiConfig, tokensIn: Int, tokensOut: Int): Double {
        if (tokensIn < 0 || tokensOut < 0 || !config.priceIn.isFinite() || !config.priceOut.isFinite() ||
            config.priceIn < 0 || config.priceOut < 0) throw IOException("Token counts and prices must be nonnegative.")
        val result = tokensIn / 1_000_000.0 * config.priceIn + tokensOut / 1_000_000.0 * config.priceOut
        if (!result.isFinite()) throw IOException("The usage cost is too large.")
        return result
    }
}
