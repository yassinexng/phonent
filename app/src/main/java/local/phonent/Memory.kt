package local.phonent

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Writes beside the file first, so an interruption never leaves half a file. */
internal fun File.swap(text: String) { val next = File("$path.new"); next.writeText(text); check(next.renameTo(this)) }

/** What the person told Phonent about themselves. Kept only on the phone. */
object Memory {
    /** Key, question shown in the profile, and how the model reads it. */
    val fields = listOf(
        Triple("name", "Your name", "Name"), Triple("birthday", "Birthday", "Birthday"), Triple("job", "What you do", "Occupation"),
        Triple("city", "City", "Lives in"), Triple("about", "Anything else I should know", "Also"),
    )
    private fun prefs(c: Context) = c.getSharedPreferences("profile", 0)
    private fun file(c: Context) = File(c.filesDir, "facts.json")

    fun get(c: Context, key: String) = prefs(c).getString(key, "")!!
    fun set(c: Context, values: Map<String, String>) = prefs(c).edit().apply { values.forEach { (k, v) -> putString(k, v.trim()) } }.apply()

    @Synchronized fun facts(c: Context): List<String> = if (file(c).exists()) JSONArray(file(c).readText()).let { a -> List(a.length()) { a.getString(it) } } else emptyList()
    @Synchronized private fun save(c: Context, facts: List<String>) = file(c).swap(JSONArray(facts).toString())
    /** Newest first, without repeats. */
    @Synchronized fun add(c: Context, fact: String) = save(c, (listOf(fact.trim()) + facts(c).filterNot { it.equals(fact.trim(), true) }).take(40))
    @Synchronized fun remove(c: Context, fact: String) = save(c, facts(c) - fact)
    @Synchronized fun replace(c: Context, old: String, new: String) = save(c, facts(c).map { if (it == old) new.trim() else it }.filter { it.isNotEmpty() })
    fun find(c: Context, words: String): String? {
        val wanted = words.lowercase().split(Regex("\\W+")).filter { it.length > 2 }
        return facts(c).map { f -> f to wanted.count { it in f.lowercase() } }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }

    /** A short block for the model. Empty when nothing is known, so it has nothing to be confused by. */
    fun forModel(c: Context): String {
        val lines = fields.mapNotNull { (key, _, label) -> get(c, key).takeIf { it.isNotBlank() }?.let { "- $label: ${it.take(200)}" } } + facts(c).take(12).map { "- ${it.take(140)}" }
        return if (lines.isEmpty()) "" else "\n\nFacts about the user, told by the user. \"I\", \"me\" and \"my\" in their messages mean this person, never you:\n" + lines.joinToString("\n") +
            "\nUse a fact only when the request needs it; do not mention these facts otherwise. Before saying whether they can eat, take or do something, check it against their allergies, diet and health above, and warn them."
    }
}

/** Saved conversations, one file each. */
class Chat(val id: Long, var title: String, val lines: MutableList<Line>) {
    /** Kinds: me, it, done, app, web, file. */
    class Line(val kind: String, var text: String, var thought: String = "", var mark: String = "")
    data class Entry(val id: Long, val date: Long, val title: String?, val snippet: String? = null)

    fun save(c: Context) {
        if (lines.isEmpty()) return
        val body = JSONArray(lines.map { JSONArray(listOf(it.kind, it.text, it.thought, it.mark)) })
        // Keep the title first so history can stop at the start of the array.
        file(c, id).swap("{\"title\":${JSONObject.quote(title)},\"lines\":$body}")
    }

    /** The last exchanges, in the form the model remembers them. */
    fun recent(): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (l in lines) when (l.kind) {
            "me" -> out += l.text to ""
            "it", "done" -> if (out.isNotEmpty()) out[out.lastIndex] = out.last().first to (out.last().second + " " + l.text).trim()
        }
        return out.filter { it.second.isNotEmpty() }.takeLast(4)
    }

    companion object {
        private fun dir(c: Context) = File(c.filesDir, "chats").apply { mkdirs() }
        private fun file(c: Context, id: Long) = File(dir(c), "$id.json")
        fun new() = Chat(System.currentTimeMillis(), "", mutableListOf())
        /** The files of a chat go with it, unless another chat still shows them. */
        fun delete(c: Context, id: Long): Boolean {
            fun files(chat: Chat?) = chat?.lines.orEmpty().filter { it.kind == "file" }.map { it.text }.toSet()
            val mine = files(open(c, id))
            if (!file(c, id).delete()) return false
            if (mine.isNotEmpty()) {
                val others = dir(c).listFiles().orEmpty().mapNotNull { it.nameWithoutExtension.toLongOrNull() }.map { open(c, it) }
                // An unreadable chat may still need a file, so then nothing else is removed.
                if (others.none { it == null }) (mine - others.flatMap(::files).toSet()).forEach { runCatching { Shared.file(c, it).delete() } }
            }
            return true
        }
        fun open(c: Context, id: Long): Chat? = try {
            val o = JSONObject(file(c, id).readText())
            val a = o.getJSONArray("lines")
            Chat(id, o.getString("title"), MutableList(a.length()) { a.getJSONArray(it).run { Line(getString(0), getString(1), optString(2), optString(3)) } })
        } catch (_: Exception) { null }

        fun list(c: Context, limit: Int = Int.MAX_VALUE) = scan(c, null, limit)
        fun search(c: Context, words: String) = scan(c, words, Int.MAX_VALUE)

        private fun scan(c: Context, words: String?, limit: Int): List<Entry> {
            val folder = dir(c)
            val files = folder.listFiles() ?: throw java.io.IOException()
            val entries = files.mapNotNull { f ->
                val id = f.nameWithoutExtension.toLongOrNull() ?: return@mapNotNull null
                if (f.name == "$id.json") Entry(id, f.lastModified(), null) else null
            }.sortedByDescending { it.date }
            return entries.asSequence().take(limit).takeWhile { !Thread.currentThread().isInterrupted }.mapNotNull { e ->
                try { readEntry(File(folder, "${e.id}.json"), e, words) }
                catch (_: Exception) { if (words == null) e else null }
            }.toList()
        }

        private fun readEntry(f: File, entry: Entry, words: String?): Entry? = f.inputStream().use { input ->
            // Catch truncated saves without walking the messages. Deeper damage is caught on open.
            if (words == null) {
                val channel = input.channel
                channel.position((channel.size() - 64).coerceAtLeast(0))
                val tail = input.readBytes().toString(Charsets.UTF_8).trimEnd()
                check(tail.isEmpty() || tail.endsWith('}'))
                channel.position(0)
            }
            readEntry(android.util.JsonReader(input.reader()), entry, words)
        }

        // Search retains at most one short excerpt per conversation, never a transcript.
        private fun readEntry(r: android.util.JsonReader, entry: Entry, words: String?): Entry? {
            var title: String? = null
            var lines = false
            var snippet: String? = null
            r.beginObject()
            while (r.hasNext()) when (r.nextName()) {
                "title" -> {
                    check(r.peek() == android.util.JsonToken.STRING)
                    title = r.nextString()
                }
                "lines" -> {
                    lines = true
                    r.beginArray()
                    if (title != null && (words == null || title.contains(words, true))) {
                        if (r.hasNext()) r.beginArray()
                        return entry.copy(title = title)
                    }
                    while (r.hasNext()) {
                        if (Thread.currentThread().isInterrupted) return null
                        r.beginArray()
                        r.skipValue()
                        val text = r.nextString()
                        if (words != null && snippet == null) {
                            val at = text.indexOf(words, ignoreCase = true)
                            if (at >= 0) {
                                val start = (at - 40).coerceAtLeast(0)
                                snippet = (if (start > 0) "…" else "") + text.substring(start, minOf(text.length, at + maxOf(120, words.length)))
                                if (title != null) return entry.copy(title = title, snippet = snippet)
                            }
                        }
                        while (r.hasNext()) r.skipValue()
                        r.endArray()
                    }
                    r.endArray()
                }
                else -> r.skipValue()
            }
            r.endObject()
            check(lines && title != null)
            return if (words == null || snippet != null || title.contains(words, true)) entry.copy(title = title, snippet = snippet) else null
        }
    }
}
