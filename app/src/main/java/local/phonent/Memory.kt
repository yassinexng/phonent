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
    fun add(c: Context, fact: String) = save(c, (listOf(fact.trim()) + facts(c).filterNot { it.equals(fact.trim(), true) }).take(40))
    fun remove(c: Context, fact: String) = save(c, facts(c) - fact)
    fun replace(c: Context, old: String, new: String) = save(c, facts(c).map { if (it == old) new.trim() else it }.filter { it.isNotEmpty() })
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

    fun save(c: Context) {
        if (lines.isEmpty()) return
        file(c, id).swap(JSONObject().put("title", title).put("lines", JSONArray(lines.map { JSONArray(listOf(it.kind, it.text, it.thought.take(4000), it.mark)) })).toString())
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
        fun delete(c: Context, id: Long) = file(c, id).delete()
        fun list(c: Context): List<Chat> = dir(c).listFiles().orEmpty().sortedByDescending { it.lastModified() }.take(60).mapNotNull { f ->
            runCatching {
                val o = JSONObject(f.readText())
                val a = o.getJSONArray("lines")
                Chat(f.nameWithoutExtension.toLong(), o.getString("title"), MutableList(a.length()) { a.getJSONArray(it).run { Line(getString(0), getString(1), optString(2), optString(3)) } })
            }.getOrNull()
        }
    }
}
