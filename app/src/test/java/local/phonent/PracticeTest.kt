package local.phonent

import java.io.File
import java.time.LocalDateTime
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PracticeTest {
    private val now = LocalDateTime.parse("2026-12-31T10:15:45")
    private class Score(var right: Int = 0, var silent: Int = 0, var wrong: Int = 0) {
        override fun toString() = "$right / $silent / $wrong"
    }

    private fun matches(want: JSONObject, args: JSONObject): Boolean {
        val expected = want.getJSONObject("args")
        val relative = want.has("minutes_from_now")
        if (args.length() != expected.length() + (if (relative) 1 else 0)) return false
        if (relative && args.optDouble("in_minutes") != want.getDouble("minutes_from_now")) return false
        return expected.keys().asSequence().all { key ->
            args.has(key) && Regex(expected.getString(key)).matches(args.get(key).toString())
        }
    }

    @Test fun practice() {
        val requests = JSONArray(File("../tests/practice.json").readText())
        val scores = linkedMapOf<String, Score>()
        val ids = mutableSetOf<String>()
        val wrong = mutableListOf<String>()
        val silent = mutableListOf<String>()
        for (i in 0 until requests.length()) {
            val row = requests.getJSONObject(i)
            val id = row.getString("id")
            require(ids.add(id)) { id }
            val (lang, kind) = id.split('-')
            val score = scores.getOrPut("$lang $kind") { Score() }
            val q = row.getString("q")
            val want = row.getJSONObject("want")
            val tool = want.getString("tool")
            val none = tool.isEmpty() && !want.has("reply")
            require(none == (kind == "none")) { id }

            // Follow the same precedence as Brain, without running a tool or loading a model. The last three steps are Lite's.
            val instant = Instant.read(q, now)
            val exact = if (instant == null) Exact.answer(q, now, Locale.forLanguageTag(lang))?.text else null
            val rest = instant == null && exact == null
            val call = instant ?: if (rest) Parts.timer(q, now) ?: Parts.pick(q)?.let { Instant.Call("create_app", mapOf("name" to it.first)) } else null
            val reply = exact ?: if (rest && call == null) Parts.requestedLanguage(q)?.let { "The mini apps in $it" } else null
            // An ordinary sentence must never reach the small apps, whatever answered it first.
            if (none && (Parts.timer(q, now) != null || Parts.pick(q) != null || Parts.requestedLanguage(q) != null)) wrong.add("$id: mini apps")
            val right = when {
                call != null -> call.tool == tool && matches(want, call.args) &&
                    matches(want, Checks.soon(tool, call.args, q, now))
                reply != null -> want.has("reply") && Regex(want.getString("reply")).matches(reply)
                else -> none
            }
            when {
                right -> score.right++
                call == null && reply == null -> { score.silent++; silent.add(id) }
                else -> { score.wrong++; wrong.add("$id: ${call?.tool} ${call?.fields ?: reply}") }
            }
        }
        println("language kind: right / silent / wrong")
        scores.forEach { (group, score) -> println("$group: $score") }
        val right = scores.values.sumOf { it.right }
        println("Total: $right / ${silent.size} / ${wrong.size}")
        println("Silent: $silent")
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
        for (lang in listOf("en", "fr", "ar", "es")) {
            assertTrue(lang, ids.count { it.startsWith("$lang-") } >= 200)
            assertTrue(lang, scores.getValue("$lang none").right >= 38)
        }
        assertTrue("Only $right right", right >= 780)
    }
}
