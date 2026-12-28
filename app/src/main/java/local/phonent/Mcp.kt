package local.phonent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.KeyStore
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Model Context Protocol client over Streamable HTTP.
 * Only plain Android SDK, Java standard library and org.json are used.
 */
object Mcp {

    /** A saved MCP server. [token] may be blank. */
    class Server(val name: String, val url: String, val token: String, val on: Boolean)

    /** A tool offered by a server. */
    class Tool(
        val server: String,
        val name: String,
        val about: String,
        val schema: JSONObject,
        val readOnly: Boolean
    ) {
        /** Sanitized identifier, at most 60 characters. */
        val id: String = run {
            val source = "mcp_" + server + "_" + name
            val out = StringBuilder(minOf(source.length, 60))
            for (ch in source) {
                if (out.length >= 60) break
                out.append(
                    if ((ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '_') ch else '_'
                )
            }
            out.toString()
        }
    }

    private const val PROTOCOL = "2025-06-18"
    private const val PREFS = "mcp"
    private const val KEY_SERVERS = "servers_v1"
    private const val KEY_TOOLS = "tools_v1"
    private const val KEY_ALIAS = "mcp_token_key_v1"
    private const val MAX_TOOLS_PER_SERVER = 60
    private const val MAX_RESULT_CHARS = 6000
    private const val MAX_BODY_BYTES = 2 * 1024 * 1024

    private class SessionState {
        @Volatile var id: String? = null
        @Volatile var protocol: String = PROTOCOL
    }

    private class Raw(val code: Int, val text: String, val protocol: String?)

    private val sessions = ConcurrentHashMap<String, SessionState>()
    private val nextId = AtomicLong(1)
    private val storageLock = Any()

    /** Returns the saved servers, with tokens decrypted. */
    fun servers(c: Context): List<Server> {
        synchronized(storageLock) {
            val raw = prefs(c).getString(KEY_SERVERS, null) ?: return emptyList()
            val arr = try {
                JSONArray(raw)
            } catch (e: Exception) {
                throw IOException("Saved servers could not be read")
            }
            val out = mutableListOf<Server>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                val url = obj.optString("url").trim()
                if (name.isEmpty() || url.isEmpty()) continue
                out.add(
                    Server(
                        name = name,
                        url = url,
                        token = decryptToken(obj.optString("tokenEnc")),
                        on = obj.optBoolean("on", false)
                    )
                )
            }
            return out
        }
    }

    /** Saves servers, storing every token encrypted. */
    fun save(c: Context, servers: List<Server>) {
        synchronized(storageLock) {
            val arr = JSONArray()
            for (s in servers) {
                val obj = JSONObject()
                obj.put("name", s.name)
                obj.put("url", s.url)
                obj.put("tokenEnc", encryptToken(s.token))
                obj.put("on", s.on)
                arr.put(obj)
            }
            if (!prefs(c).edit().putString(KEY_SERVERS, arr.toString()).commit()) {
                throw IOException("Servers could not be saved")
            }
        }
    }

    /**
     * Connects to [server], lists its tools (at most 60), and returns them.
     * Throws [IOException] with a plain message on failure.
     */
    fun connect(server: Server): List<Tool> {
        try {
            return connectSession(server)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Could not read the server reply")
        }
    }

    /** Returns cached tools of enabled servers. No network is used. */
    fun tools(c: Context): List<Tool> {
        val enabled = servers(c).filter { it.on }.map { it.name }.toSet()
        if (enabled.isEmpty()) return emptyList()
        val raw = prefs(c).getString(KEY_TOOLS, null) ?: return emptyList()
        val arr = try {
            JSONArray(raw)
        } catch (e: Exception) {
            throw IOException("Saved tools could not be read")
        }
        val out = mutableListOf<Tool>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val serverName = obj.optString("server")
            if (serverName !in enabled) continue
            val toolName = obj.optString("name")
            if (toolName.isEmpty()) continue
            val schemaText = obj.optString("schema").ifBlank { "{}" }
            val schema = try {
                JSONObject(schemaText)
            } catch (e: Exception) {
                JSONObject()
            }
            out.add(
                Tool(
                    server = serverName,
                    name = toolName,
                    about = obj.optString("about"),
                    schema = schema,
                    readOnly = obj.optBoolean("readOnly", false)
                )
            )
        }
        return out
    }

    /**
     * Reconnects enabled servers in parallel with an 8 second limit and
     * updates the tool cache. A failing or slow server is skipped.
     */
    fun refresh(c: Context) {
        val enabled = servers(c).filter { it.on }
        if (enabled.isEmpty()) {
            writeCache(c, emptyList())
            return
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        val executor = Executors.newFixedThreadPool(minOf(enabled.size, 16))
        try {
            val futures = enabled.map { srv ->
                executor.submit(Callable<List<Tool>> { connect(srv) })
            }
            val collected = mutableListOf<Tool>()
            for (future in futures) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) {
                    future.cancel(true)
                    continue
                }
                try {
                    collected.addAll(future.get(remaining, TimeUnit.NANOSECONDS))
                } catch (e: TimeoutException) {
                    future.cancel(true)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    future.cancel(true)
                    break
                } catch (e: Exception) {
                    // A failing server is skipped.
                }
            }
            for (future in futures) {
                if (!future.isDone) future.cancel(true)
            }
            writeCache(c, collected)
        } finally {
            executor.shutdownNow()
        }
    }

    /**
     * Calls [tool] on its server and returns the result text, at most 6000
     * characters. The result starts with "Failed: " on error.
     */
    fun call(c: Context, tool: Tool, arguments: JSONObject): String {
        return try {
            val server = servers(c).firstOrNull { it.name == tool.server && it.on }
                ?: return "Failed: Server is not available"
            val session = sessionFor(server)
            synchronized(session) {
                if (session.id == null) initializeOnce(server, session)
                val params = JSONObject()
                params.put("name", tool.name)
                params.put("arguments", arguments)
                val result = doRequest(server, session, "tools/call", params)
                val text = resultText(result)
                if (result.optBoolean("isError", false)) {
                    val message = text.ifBlank { "Tool reported an error" }
                    if (message.startsWith("Failed: ")) message.take(MAX_RESULT_CHARS)
                    else ("Failed: " + message).take(MAX_RESULT_CHARS)
                } else {
                    text.take(MAX_RESULT_CHARS)
                }
            }
        } catch (e: Exception) {
            val message = cleanMessage(e)
            if (message.startsWith("Failed: ")) message else "Failed: " + message
        }
    }

    // ---- connection session ----

    private fun connectSession(server: Server): List<Tool> {
        val session = sessionFor(server)
        synchronized(session) {
            session.id = null
            session.protocol = PROTOCOL
            initializeOnce(server, session)
            val out = mutableListOf<Tool>()
            val seenCursors = mutableSetOf<String>()
            var cursor: String? = null
            while (out.size < MAX_TOOLS_PER_SERVER) {
                val params = JSONObject()
                if (!cursor.isNullOrBlank()) {
                    if (!seenCursors.add(cursor)) break
                    params.put("cursor", cursor)
                }
                val result = doRequest(server, session, "tools/list", params)
                val arr = result.optJSONArray("tools")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        if (out.size >= MAX_TOOLS_PER_SERVER) break
                        val obj = arr.optJSONObject(i) ?: continue
                        val toolName = obj.optString("name").trim()
                        if (toolName.isEmpty()) continue
                        val readOnly = obj.optJSONObject("annotations")
                            ?.optBoolean("readOnlyHint", false) ?: false
                        out.add(
                            Tool(
                                server = server.name,
                                name = toolName,
                                about = obj.optString("description"),
                                schema = obj.optJSONObject("inputSchema") ?: JSONObject(),
                                readOnly = readOnly
                            )
                        )
                    }
                }
                val next = if (result.isNull("nextCursor")) "" else result.optString("nextCursor").trim()
                cursor = next.ifBlank { null }
                if (cursor == null) break
            }
            return out
        }
    }

    private fun sessionFor(server: Server): SessionState {
        val key = server.name + "\n" + server.url + "\n" + server.token.hashCode()
        sessions[key]?.let { return it }
        val fresh = SessionState()
        return sessions.putIfAbsent(key, fresh) ?: fresh
    }

    private fun initializeOnce(server: Server, session: SessionState) {
        val id = nextId.getAndIncrement()
        val params = JSONObject()
        params.put("protocolVersion", PROTOCOL)
        params.put("capabilities", JSONObject())
        params.put(
            "clientInfo",
            JSONObject().put("name", "Phonent").put("version", "1.0.0")
        )
        val raw = rawPost(server, session, rpcBody(id, "initialize", params), id)
        if (raw.code !in 200..299) throw IOException("Server returned HTTP " + raw.code)
        val obj = parseReply(raw.text, id)
            ?: throw IOException("Server reply was unreadable or did not match")
        throwIfError(obj)
        val result = obj.optJSONObject("result")
            ?: throw IOException("Server reply was missing its result")
        val negotiated = result.optString("protocolVersion").trim()
        val headerProtocol = raw.protocol?.trim().orEmpty()
        session.protocol = when {
            headerProtocol.isNotEmpty() -> headerProtocol
            negotiated.isNotEmpty() -> negotiated
            else -> session.protocol
        }
        val noteRaw = rawPost(server, session, rpcBody(null, "notifications/initialized", JSONObject()), null)
        if (noteRaw.code !in 200..299) throw IOException("Server returned HTTP " + noteRaw.code)
    }

    private fun doRequest(
        server: Server,
        session: SessionState,
        method: String,
        params: JSONObject?
    ): JSONObject {
        val id = nextId.getAndIncrement()
        val body = rpcBody(id, method, params)
        var restarted = false
        while (true) {
            val raw = rawPost(server, session, body, id)
            if (raw.code == 404 && session.id != null && !restarted) {
                restarted = true
                session.id = null
                session.protocol = PROTOCOL
                initializeOnce(server, session)
                continue
            }
            if (raw.code !in 200..299) throw IOException("Server returned HTTP " + raw.code)
            val obj = parseReply(raw.text, id)
                ?: throw IOException("Server reply was unreadable or did not match")
            throwIfError(obj)
            return obj.optJSONObject("result")
                ?: throw IOException("Server reply was missing its result")
        }
    }

    private fun rpcBody(id: Long?, method: String, params: JSONObject?): ByteArray {
        val obj = JSONObject()
        obj.put("jsonrpc", "2.0")
        if (id != null) obj.put("id", id)
        obj.put("method", method)
        if (params != null) obj.put("params", params)
        return obj.toString().toByteArray(Charsets.UTF_8)
    }

    private fun throwIfError(obj: JSONObject) {
        if (obj.isNull("error")) return
        val errObj = obj.optJSONObject("error")
        var message = errObj?.optString("message")?.trim().orEmpty()
        if (message.isEmpty()) message = obj.optString("error").trim()
        message = message.replace('\n', ' ').replace('\r', ' ').trim()
        throw IOException(message.ifBlank { "Server reported an error" }.take(300))
    }

    // ---- HTTP ----

    private fun rawPost(server: Server, session: SessionState, body: ByteArray, wantedId: Long?): Raw {
        var current = checkedUrl(server.url)
        var redirects = 0
        while (true) {
            val conn = current.openConnection() as? HttpURLConnection
                ?: throw IOException("Server URL is not valid")
            try {
                conn.requestMethod = "POST"
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 6000
                conn.readTimeout = 30000
                conn.doOutput = true
                conn.setRequestProperty("Accept", "application/json, text/event-stream")
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setRequestProperty("MCP-Protocol-Version", session.protocol)
                session.id?.let { conn.setRequestProperty("Mcp-Session-Id", it) }
                if (server.token.isNotBlank()) {
                    conn.setRequestProperty("Authorization", "Bearer " + server.token.trim())
                }
                try {
                    conn.outputStream.use { it.write(body) }
                } catch (e: IOException) {
                    throw IOException(friendly(e))
                }
                val code = try {
                    conn.responseCode
                } catch (e: IOException) {
                    throw IOException(friendly(e))
                }
                val sid = headerValue(conn, "mcp-session-id")?.trim()
                if (!sid.isNullOrEmpty()) session.id = sid
                val proto = headerValue(conn, "mcp-protocol-version")?.trim()
                if (!proto.isNullOrEmpty()) session.protocol = proto
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val location = headerValue(conn, "location")?.trim()
                    if (location.isNullOrEmpty()) throw IOException("Server tried to redirect")
                    if (redirects >= 3) throw IOException("Server redirected too many times")
                    val next = try {
                        URL(current, location)
                    } catch (e: MalformedURLException) {
                        throw IOException("Server redirect address is not valid")
                    }
                    checkedUrl(next.toString())
                    if (!next.protocol.equals(current.protocol, true) ||
                        !next.host.equals(current.host, true) ||
                        effectivePort(next) != effectivePort(current)
                    ) {
                        throw IOException("Server tried to redirect to another host")
                    }
                    current = next
                    redirects++
                    continue
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val sse = headerValue(conn, "content-type")?.trim()?.startsWith("text/event-stream", true) == true
                val text = if (stream == null || (wantedId == null && code in 200..299)) {
                    ""
                } else {
                    try {
                        stream.use { if (sse && wantedId != null) readReply(it, wantedId) else readCapped(it) }
                    } catch (e: IOException) {
                        throw IOException(friendly(e))
                    }
                }
                return Raw(code, text, proto)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun headerValue(conn: HttpURLConnection, name: String): String? {
        for ((key, values) in conn.headerFields) {
            if (key != null && key.equals(name, true)) return values?.firstOrNull()
        }
        return null
    }

    private fun effectivePort(url: URL): Int {
        if (url.port != -1) return url.port
        return if (url.protocol.equals("https", true)) 443 else 80
    }

    private fun checkedUrl(rawUrl: String): URL {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) throw IOException("Server URL is blank")
        val url = try {
            URL(trimmed)
        } catch (e: MalformedURLException) {
            throw IOException("Server URL is not valid")
        }
        val host = url.host?.trim()?.trimEnd('.')?.lowercase().orEmpty()
        if (host.isEmpty()) throw IOException("Server URL is not valid")
        when (url.protocol.lowercase()) {
            "https" -> return url
            "http" -> {
                if (!isAllowedHttpHost(host)) {
                    throw IOException("Server URL must use HTTPS")
                }
                return url
            }
            else -> throw IOException("Server URL is not valid")
        }
    }

    private fun isAllowedHttpHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local")) return true
        val parts = host.split(".")
        if (parts.size != 4) return false
        val nums = IntArray(4)
        for (i in parts.indices) {
            val n = parts[i].toIntOrNull() ?: return false
            if (n !in 0..255) return false
            nums[i] = n
        }
        return nums[0] == 10 ||
            (nums[0] == 192 && nums[1] == 168) ||
            (nums[0] == 172 && nums[1] in 16..31)
    }

    /** Reads events only until the wanted reply, since a server may keep the stream open. */
    private fun readReply(stream: InputStream, wantedId: Long): String {
        val reader = stream.bufferedReader(Charsets.UTF_8)
        val event = StringBuilder()
        var total = 0
        while (true) {
            val line = reader.readLine() ?: return event.toString()
            total += line.length + 1
            if (total > MAX_BODY_BYTES) throw IOException("Server reply was too large")
            if (line.isEmpty()) {
                if (parseReply(event.toString(), wantedId) != null) return event.toString()
                event.setLength(0)
            } else event.append(line).append('\n')
        }
    }

    private fun readCapped(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n == -1) break
            total += n
            if (total > MAX_BODY_BYTES) throw IOException("Server reply was too large")
            out.write(buf, 0, n)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    // ---- replies ----

    private fun parseReply(text: String, wantedId: Long?): JSONObject? {
        val cleaned = text.trimStart('\uFEFF').trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("{")) {
            val obj = try {
                JSONObject(cleaned)
            } catch (e: Exception) {
                return null
            }
            return matched(obj, wantedId)
        }
        val candidates = mutableListOf<JSONObject>()
        val dataLines = mutableListOf<String>()
        fun flush() {
            if (dataLines.isEmpty()) return
            val payload = dataLines.joinToString("\n").trim()
            dataLines.clear()
            if (payload.isEmpty() || payload == "[DONE]") return
            val obj = try {
                JSONObject(payload)
            } catch (e: Exception) {
                return
            }
            candidates.add(obj)
        }
        for (line in cleaned.lineSequence()) {
            if (line.isEmpty()) {
                flush()
            } else if (line.startsWith("data:")) {
                var value = line.substring(5)
                if (value.startsWith(" ")) value = value.substring(1)
                dataLines.add(value)
            }
        }
        flush()
        for (candidate in candidates) {
            matched(candidate, wantedId)?.let { return it }
        }
        return null
    }

    private fun matched(obj: JSONObject, wantedId: Long?): JSONObject? {
        if (obj.has("method") && !obj.has("result") && !obj.has("error")) return null
        if (wantedId == null) {
            return if (obj.has("result") || obj.has("error")) obj else null
        }
        val id = obj.opt("id") ?: return null
        val ok = when (id) {
            is Number -> id.toLong() == wantedId
            is String -> id == wantedId.toString()
            else -> false
        }
        return if (ok) obj else null
    }

    private fun resultText(result: JSONObject): String {
        val parts = mutableListOf<String>()
        val content = result.optJSONArray("content")
        if (content != null) {
            for (i in 0 until content.length()) {
                val item = content.optJSONObject(i)
                if (item == null) {
                    parts.add("[content]")
                    continue
                }
                val type = item.optString("type").trim()
                when (type.lowercase()) {
                    "text" -> {
                        val t = item.optString("text")
                        if (t.isNotEmpty()) parts.add(t)
                    }
                    "image" -> parts.add("[image]")
                    "audio" -> parts.add("[audio]")
                    "resource" -> {
                        val t = item.optJSONObject("resource")?.optString("text").orEmpty()
                        parts.add(t.ifBlank { "[resource]" })
                    }
                    "" -> {
                        val t = item.optString("text")
                        parts.add(t.ifBlank { "[content]" })
                    }
                    else -> {
                        val safe = type.filter {
                            (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '_' || it == '-'
                        }.take(20)
                        parts.add("[" + safe.ifBlank { "content" } + "]")
                    }
                }
            }
        }
        if (parts.isEmpty()) {
            result.optJSONObject("structuredContent")?.let { parts.add(it.toString()) }
        }
        return parts.joinToString("\n").take(MAX_RESULT_CHARS)
    }

    // ---- storage ----

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun writeCache(c: Context, list: List<Tool>) {
        synchronized(storageLock) {
            val arr = JSONArray()
            for (tool in list) {
                val obj = JSONObject()
                obj.put("server", tool.server)
                obj.put("name", tool.name)
                obj.put("about", tool.about)
                obj.put("schema", tool.schema.toString())
                obj.put("readOnly", tool.readOnly)
                arr.put(obj)
            }
            prefs(c).edit().putString(KEY_TOOLS, arr.toString()).commit()
        }
    }

    @Synchronized
    private fun tokenKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encryptToken(token: String): String {
        if (token.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, tokenKey())
            val combined = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (e: Exception) {
            throw IOException("Server token could not be saved")
        }
    }

    private fun decryptToken(encoded: String): String {
        if (encoded.isEmpty()) return ""
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= 12) throw IOException("Saved server token could not be read")
            val iv = combined.copyOfRange(0, 12)
            val data = combined.copyOfRange(12, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, tokenKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Saved server token could not be read")
        }
    }

    // ---- errors ----

    private fun friendly(e: IOException): String {
        return when (e) {
            is SocketTimeoutException -> "Server took too long to reply"
            is UnknownHostException -> "Server address could not be found"
            is SSLException -> "Server could not be reached securely"
            else -> {
                if (e.javaClass == IOException::class.java) {
                    val message = e.message
                    if (message.isNullOrBlank()) "Could not reach the server" else message
                } else {
                    "Could not reach the server"
                }
            }
        }
    }

    private fun cleanMessage(e: Exception): String {
        val raw = if (e is IOException) friendly(e) else (e.message ?: "Something went wrong")
        val oneLine = raw.replace('\n', ' ').replace('\r', ' ').trim()
        return oneLine.take(300).ifBlank { "Something went wrong" }
    }
}
