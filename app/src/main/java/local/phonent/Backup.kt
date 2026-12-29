package local.phonent

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.SecureRandom
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** V1: fixed header, then settings, (file description, data chunks)* and a sealed empty end record. */
internal class BackupFrames private constructor(private val header: ByteArray, password: CharArray) {
    companion object {
        const val SIZE = 256 * 1024
        private const val ROUNDS = 600_000
        private val magic = "PHONENT\n".toByteArray()

        fun start(out: DataOutputStream, password: CharArray): BackupFrames {
            val random = ByteArray(24).also { SecureRandom().nextBytes(it) }
            val header = ByteBuffer.allocate(44).put(magic).putInt(1).putInt(ROUNDS).putInt(SIZE).put(random).array()
            out.write(header)
            return BackupFrames(header, password)
        }

        fun open(input: DataInputStream, password: CharArray): BackupFrames {
            val header = ByteArray(44).also { input.readFully(it) }
            val fields = ByteBuffer.wrap(header)
            require(ByteArray(magic.size).also { fields.get(it) }.contentEquals(magic))
            val version = fields.int
            if (version > 1) throw Backup.Failure("Update Phonent to open this newer backup.")
            // Never let unauthenticated settings choose the cost or allocation size.
            require(version == 1 && fields.int == ROUNDS && fields.int == SIZE)
            return BackupFrames(header, password)
        }
    }

    private val key: SecretKeySpec
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var next = 0

    init {
        require(password.isNotEmpty())
        val spec = PBEKeySpec(password, header.copyOfRange(20, 36), ROUNDS, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { key = SecretKeySpec(bytes, "AES") } finally { bytes.fill(0) }
        } finally { spec.clearPassword() }
    }

    private fun prepare(mode: Int, size: Int): ByteArray {
        require(size in 0..SIZE && next >= 0)
        val nonce = ByteBuffer.allocate(12).put(header, 36, 8).putInt(next).array()
        val record = ByteBuffer.allocate(8).putInt(next++).putInt(size).array()
        cipher.init(mode, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(header)
        cipher.updateAAD(record)
        return record
    }

    fun write(out: DataOutputStream, bytes: ByteArray, size: Int = bytes.size) {
        out.write(prepare(Cipher.ENCRYPT_MODE, size))
        out.write(cipher.doFinal(bytes, 0, size))
    }

    fun read(input: DataInputStream): ByteArray {
        require(input.readInt() == next)
        val size = input.readInt()
        prepare(Cipher.DECRYPT_MODE, size)
        val data = cipher.doFinal(ByteArray(size + 16).also { input.readFully(it) })
        if (size == 0) require(input.read() == -1)
        return data
    }
}

private typealias SettingsMap = Map<String, Map<String, Any>>

/** Run off the UI thread with other writers idle. The caller owns the streams and password. */
object Backup {
    class Failure(message: String) : IOException(message)

    private const val MAX_FILES = 20_000
    private const val MIB = 1024L * 1024
    private val single = setOf("facts.json", "reminders.json", "tasks.json", "usage.json")
    private val folders = setOf("chats", "apps", "shared")
    private val app = Regex("apps/[a-z0-9-]{1,40}\\.html")
    private val attachment = Regex("shared/[a-z0-9]{1,13}_[\\p{L}\\p{N}. -]{1,60}")

    // Shared.fresh creates flat attachment names. Model imports live outside filesDir.
    private fun allowed(path: String) = path in single || app.matches(path) ||
        (path.startsWith("chats/") && path.endsWith(".json") &&
            path.substringAfter('/').removeSuffix(".json").toLongOrNull()?.let { path == "chats/$it.json" } == true) ||
        (attachment.matches(path) && !path.endsWith(".litertlm", true))

    private class Budget {
        private var left = 16_384 * MIB
        fun take(path: String, size: Long) {
            val limit = if (path.startsWith("shared/")) 2048 * MIB else 8 * MIB
            require(size in 0..minOf(limit, left))
            left -= size
        }
    }

    private fun files(root: File): List<String> {
        val names = mutableListOf<String>()
        fun add(path: String) {
            val file = File(root, path)
            require(!Files.isSymbolicLink(file.toPath()) && file.isFile && names.size < MAX_FILES)
            names.add(path)
        }
        for (name in single + "usage.json.bak") {
            val file = File(root, name)
            require(!Files.isSymbolicLink(file.toPath()))
            if (!Files.notExists(file.toPath())) add(name)
        }
        for (name in folders) {
            val dir = File(root, name).toPath()
            require(!Files.isSymbolicLink(dir))
            if (Files.notExists(dir)) continue
            Files.newDirectoryStream(dir).use { entries ->
                for (entry in entries) {
                    val path = "$name/${entry.fileName}"
                    if (allowed(path)) add(path)
                }
            }
        }
        return names
    }

    // api and mcp contain credentials. Connection choice and model selection stay with this phone.
    private enum class Kind { TEXT, FLAG, INDEX, FLOAT, SET }
    private val schema = mapOf(
        "profile" to listOf("name", "birthday", "job", "city", "about").associateWith { Kind.TEXT },
        "options" to (listOf("tone", "length", "creativity", "language") + Access.keys).associateWith { Kind.INDEX } +
            listOf("thinking", "tokens", "avatar", "buttons", "documents", "code").associateWith { Kind.FLAG } + ("notes" to Kind.TEXT),
        "look" to mapOf("theme" to Kind.INDEX, "light" to Kind.FLAG, "welcomed" to Kind.FLAG, "seen" to Kind.SET),
        "tasks" to mapOf("tab" to Kind.INDEX), "web" to mapOf("mode" to Kind.INDEX),
        "voice" to mapOf("language" to Kind.TEXT), "vibe" to mapOf("light" to Kind.FLAG, "wallpaper" to Kind.TEXT, "lock" to Kind.TEXT),
        "pace" to mapOf("rate" to Kind.FLOAT, "size" to Kind.FLOAT),
        "pace_api" to mapOf("rate" to Kind.FLOAT, "size" to Kind.FLOAT)
    )

    private fun snapshot(c: Context): SettingsMap = schema.mapValues { (name, keys) ->
        val all = c.getSharedPreferences(name, 0).all
        keys.keys.mapNotNull { k -> all[k]?.let { k to it } }.toMap()
    }

    private fun record(block: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().let {
        DataOutputStream(it).block()
        it.toByteArray()
    }

    private fun encode(values: SettingsMap) = record {
        for ((name, fields) in values) {
            writeUTF(name); writeInt(fields.size)
            for ((k, v) in fields) {
                writeUTF(k)
                when (schema.getValue(name).getValue(k)) {
                    Kind.TEXT -> { require((v as String).length <= 65535); writeUTF(v) }
                    Kind.FLAG -> writeBoolean(v as Boolean)
                    Kind.INDEX -> writeInt(v as Int)
                    Kind.FLOAT -> writeFloat(v as Float)
                    Kind.SET -> {
                        require((v as Set<*>).size <= 128); writeInt(v.size)
                        v.forEach { require((it as String).length <= 128); writeUTF(it) }
                    }
                }
            }
        }
    }

    private fun decode(bytes: ByteArray): SettingsMap = with(DataInputStream(bytes.inputStream())) {
        val result = mutableMapOf<String, Map<String, Any>>()
        repeat(schema.size) {
            val name = readUTF()
            val keys = schema.getValue(name)
            val fields = mutableMapOf<String, Any>()
            repeat(readInt().also { require(it in 0..keys.size) }) {
                val k = readUTF()
                val value: Any = when (keys.getValue(k)) {
                    Kind.TEXT -> readUTF().also { text ->
                        if (k == "notes") JsonReader(text.reader()).use { it.strings(0, 4); it.end() }
                        if (name == "voice") require(Listen.languages.any { it.first == text })
                        if (k == "wallpaper" || k == "lock") require('/' !in text && '\\' !in text && text != "..")
                    }
                    Kind.FLAG -> readUnsignedByte().also { require(it <= 1) } == 1
                    Kind.INDEX -> readInt().also { index ->
                        val range = when (k) {
                            "theme" -> Look.themes.indices
                            "tab" -> Tasks.lists.indices
                            "mode" -> Web.Mode.entries.indices
                            "tone" -> Options.tone.values.indices
                            "language" -> Options.language.values.indices
                            "length" -> Options.length.values.indices
                            "creativity" -> Options.creativity.values.indices
                            in Access.keys -> Access.Mode.entries.indices
                            else -> error(k)
                        }
                        require(index in range)
                    }
                    Kind.FLOAT -> readFloat().also { require(it.isFinite() && it > 0) }
                    Kind.SET -> List(readInt().also { require(it in 0..128) }) {
                        readUTF().also { require(it.length <= 128) }
                    }.toSet()
                }
                require(fields.put(k, value) == null)
            }
            require(result.put(name, fields) == null)
        }
        require(read() == -1)
        result
    }

    private fun commit(c: Context, name: String, values: Map<String, Any>) {
        val edit = c.getSharedPreferences(name, 0).edit()
        for (k in schema.getValue(name).keys) when (val v = values[k]) {
            null -> edit.remove(k)
            is Boolean -> edit.putBoolean(k, v)
            is Int -> edit.putInt(k, v)
            is Float -> edit.putFloat(k, v)
            is String -> edit.putString(k, v)
            is Set<*> -> edit.putStringSet(k, v.map { it as String }.toSet())
            else -> error(k)
        }
        check(edit.commit())
    }

    @Synchronized fun write(c: Context, password: CharArray, output: OutputStream) {
        try {
            val root = c.filesDir
            val names = files(root)
            val out = DataOutputStream(output)
            val frames = BackupFrames.start(out, password)
            val settings = encode(snapshot(c))
            require(settings.size <= BackupFrames.SIZE)
            decode(settings)
            frames.write(out, settings)
            val budget = Budget()
            val buffer = ByteArray(BackupFrames.SIZE)
            for (name in names) {
                // AtomicFile gives its legacy backup priority on the next read.
                if (name == "usage.json" && "usage.json.bak" in names) continue
                val path = name.removeSuffix(".bak")
                val file = File(root, name)
                val time = file.lastModified()
                var left = file.length()
                budget.take(path, left)
                validate(path, file)
                frames.write(out, record { writeUTF(path); writeLong(time); writeLong(left) })
                DataInputStream(file.inputStream()).use { input ->
                    while (left > 0) {
                        val size = minOf(left, buffer.size.toLong()).toInt()
                        input.readFully(buffer, 0, size)
                        frames.write(out, buffer, size)
                        left -= size
                    }
                    check(input.read() == -1 && file.lastModified() == time)
                }
            }
            frames.write(out, ByteArray(0))
            out.flush()
        } catch (_: Exception) { throw Failure("Could not save the backup. Check your data and free space, then try again.") }
    }

    @Synchronized fun restore(c: Context, password: CharArray, input: InputStream) {
        restore(c, password, input, { it.usableSpace }, File::renameTo)
        runCatching { ActionLog(c).expire() }
    }

    /** Puts everything back if the phone stopped in the middle of a restore. Runs before anything reads the files, and can itself be interrupted. */
    @Synchronized fun recover(c: Context) {
        for (temp in c.filesDir.listFiles { f -> f.isDirectory && f.name.startsWith(".restore-") }.orEmpty()) {
            val plan = File(temp, MOVING)
            if (plan.exists()) {
                val staged = File(temp, "new")
                val old = File(temp, "old")
                for (path in plan.readLines().filter(::allowed)) {
                    val back = File(staged, path)
                    val now = File(c.filesDir, path)
                    if (!back.exists() && now.exists()) { back.parentFile!!.mkdirs(); check(now.renameTo(back)) }
                }
                for (file in old.walkTopDown().filter { it.isFile }.toList()) {
                    val home = File(c.filesDir, file.relativeTo(old).path)
                    home.parentFile!!.mkdirs()
                    check(file.renameTo(home))
                }
                for ((name, fields) in decode(File(temp, "settings").readBytes())) commit(c, name, fields)
                check(plan.delete())
            }
            temp.deleteRecursively()
        }
    }
    private const val MOVING = "moving"

    internal fun restore(c: Context, password: CharArray, source: InputStream, space: (File) -> Long, move: (File, File) -> Boolean) {
        val root = c.filesDir
        var work: File? = null
        try {
            val input = DataInputStream(source)
            val frames = BackupFrames.open(input, password)
            val settings = decode(frames.read(input))
            fun room(size: Long) {
                if (space(root) < size + 4 * MIB) throw Failure("Free up space on this phone and try restoring again.")
            }
            room(0)
            val temp = Files.createTempDirectory(root.toPath(), ".restore-").toFile()
            work = temp
            val staged = File(temp, "new")
            val old = File(temp, "old")
            val names = mutableSetOf<String>()
            val budget = Budget()
            while (true) {
                val description = frames.read(input)
                if (description.isEmpty()) break
                require(description.size <= 512)
                val meta = DataInputStream(description.inputStream())
                val path = meta.readUTF()
                val time = meta.readLong()
                var left = meta.readLong()
                require(meta.read() == -1 && time >= 0 && allowed(path) && names.size < MAX_FILES && names.add(path))
                budget.take(path, left)
                room(left)
                val file = File(staged, path)
                file.parentFile!!.mkdirs()
                check(file.createNewFile())
                file.outputStream().use { out ->
                    while (left > 0) {
                        val data = frames.read(input)
                        require(data.size.toLong() == minOf(left, BackupFrames.SIZE.toLong()))
                        out.write(data)
                        left -= data.size
                    }
                }
                check(file.setLastModified(time))
                validate(path, file)
            }
            room(0)
            val previous = snapshot(c)
            val current = files(root)
            // Written completely before the first file moves, so a restart knows what to put back.
            File(temp, "settings").writeBytes(encode(previous))
            File(temp, "moving.part").let { it.writeText(names.joinToString("\n")); check(it.renameTo(File(temp, MOVING))) }
            val undo = mutableListOf<() -> Unit>()
            fun relocate(from: File, to: File) {
                to.parentFile!!.mkdirs()
                check(Files.notExists(to.toPath()) && move(from, to))
                undo.add { check(to.renameTo(from)) }
            }
            try {
                for (path in current) relocate(File(root, path), File(old, path))
                for (path in names) relocate(File(staged, path), File(root, path))
                for ((name, fields) in settings) {
                    if (fields == previous[name]) continue
                    // Even a failed commit may have changed Android's in-memory preferences.
                    undo.add { commit(c, name, previous.getValue(name)) }
                    commit(c, name, fields)
                }
                check(File(temp, MOVING).delete()) // From here on the new data counts.
            } catch (_: Exception) {
                var recovered = true
                for (action in undo.asReversed()) try { action() } catch (_: Exception) { recovered = false }
                if (!recovered) {
                    work = null // Never discard the only surviving copy.
                    throw Failure("Could not put all data back. Keep the app installed and get help before trying again.")
                }
                File(temp, MOVING).delete()
                throw Failure("Restore failed. Your previous data is back. Check free space and try again.")
            }
        } catch (e: Failure) { throw e }
        catch (_: Exception) { throw Failure("Could not open the backup. Check the password or choose another backup.") }
        finally { work?.deleteRecursively() }
    }

    // Match the readers in Memory, Reminders, Tasks and Usage without building a JSON tree.
    private fun JsonReader.end() = require(peek() == JsonToken.END_DOCUMENT)
    private fun JsonReader.text() { require(peek() == JsonToken.STRING); nextString() }
    private fun JsonReader.array(max: Int, item: JsonReader.() -> Unit): Int {
        beginArray()
        var count = 0
        while (hasNext()) { require(++count <= max); item() }
        endArray()
        return count
    }
    private fun JsonReader.strings(min: Int, max: Int) = require(array(max) { text() } >= min)
    private fun JsonReader.fields(vararg required: String, read: JsonReader.(String) -> Unit) {
        beginObject()
        val keys = mutableSetOf<String>()
        while (hasNext()) {
            val key = nextName()
            require(keys.size < 100_000 && keys.add(key))
            read(key)
        }
        endObject()
        require(required.all { it in keys })
    }

    private fun validate(path: String, file: File) {
        if (path.startsWith("shared/") || path.startsWith("apps/")) return
        JsonReader(InputStreamReader(file.inputStream(), Charsets.UTF_8.newDecoder())).use { r ->
            when (path) {
                "facts.json" -> r.strings(0, 40)
                "reminders.json" -> r.array(10_000) {
                    fields("id", "text", "at") { when (it) {
                        "id" -> nextInt()
                        "at" -> nextLong()
                        "text", "person", "number" -> text()
                        else -> error(path)
                    } }
                }
                "tasks.json" -> r.array(50_000) {
                    fields("list", "text", "done") { when (it) {
                        "list", "text" -> text()
                        "done" -> nextBoolean()
                        else -> error(path)
                    } }
                }
                "usage.json" -> r.fields("days", "chats") { when (it) {
                    "days" -> fields { day ->
                        LocalDate.parse(day)
                        fields("in", "out", "cost") { key -> when (key) {
                            "in", "out" -> require(nextInt() >= 0)
                            "cost" -> require(nextDouble().let { cost -> cost.isFinite() && cost >= 0 })
                            else -> error(path)
                        } }
                    }
                    "chats" -> fields { key -> key.toLong(); require(nextInt() >= 0) }
                    else -> error(path)
                } }
                else -> r.fields("title", "lines") { when (it) {
                    "title" -> text()
                    "lines" -> array(50_000) { strings(2, 4) }
                    else -> error(path)
                } }
            }
            r.end()
        }
    }
}
