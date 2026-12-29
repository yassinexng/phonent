package local.phonent

import java.io.File
import java.time.LocalDateTime
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NaturalTest {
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

    @Test fun natural() {
        val rows = JSONArray(File("../tests/natural.json").readText())
        val scores = sortedMapOf<String, Score>()
        val ids = mutableSetOf<String>()
        val silent = mutableListOf<String>()
        val wrong = mutableListOf<String>()
        for (index in 0 until rows.length()) {
            val row = rows.getJSONObject(index)
            val id = row.getString("id")
            require(ids.add(id)) { id }
            val (lang, kind) = id.split('-')
            val score = scores.getOrPut("$lang $kind") { Score() }
            val want = row.getJSONObject("want")
            val tool = want.getString("tool")
            require(tool.isEmpty() == (kind == "none")) { id }
            val q = row.getString("q")
            val call = Instant.read(q, now)
            val reply = if (call == null) Exact.answer(q, now, Locale.forLanguageTag(lang)) else null
            val right = when {
                call != null -> call.tool == tool && matches(want, call.args) &&
                    matches(want, Checks.soon(tool, call.args, q, now))
                reply != null -> {
                    // The code expectation includes the literal result as an alternative.
                    val value = reply.text.substringAfter(": ").replace(',', '.')
                    tool == "run_code" && value.toBigDecimalOrNull() != null &&
                        matches(want, JSONObject().put("code", "console.log($value)"))
                }
                else -> tool.isEmpty()
            }
            when {
                right -> score.right++
                call == null && reply == null -> { score.silent++; silent.add(id) }
                else -> { score.wrong++; wrong.add(id) }
            }
        }
        println("language kind: right / silent / wrong")
        scores.forEach { (group, score) -> println("$group: $score") }
        val right = scores.values.sumOf { it.right }
        println("Total: $right / ${silent.size} / ${wrong.size}")
        println("Silent: $silent")
        assertEquals(216, ids.size)
        for (lang in listOf("ar", "en", "es", "fr")) assertEquals(lang, 54, ids.count { it.startsWith("$lang-") })
        assertTrue(wrong.toString(), wrong.isEmpty())
        assertTrue("Only $right right", right >= 197)
    }

    @Test fun shortCommandBaseline() = PracticeTest().practice()

    @Test fun otherValuesAndReasons() {
        assertEquals("08:50", Instant.read("Hey, at ten to nine, set an alarm because I have to travel", now)?.fields?.get("time"))
        assertEquals(82.0, Instant.read("Pour quatre-vingt-deux minutes, lance un minuteur, merci", now)?.fields?.get("minutes"))
        assertEquals(35, Instant.read("عند خمسة وثلاثين بالمئة، أبق الصوت هكذا", now)?.fields?.get("percent"))
        assertEquals("42", Exact.answer("Oye, ¿cuánto es seis por siete?", now, Locale.ROOT)?.text?.substringAfter(": "))
    }

    @Test fun noPartialCommands() {
        for (q in listOf(
            "Hey, don't set an alarm for 06:15, I'm busy", "Open Maps, then pause the music",
            "I said, open the camera", "Please, set a timer for five purple minutes",
            "Salut, ouvre la galerie en privé", "Je suis à dix minutes, mets un réveil à midi",
            "Comment faire, allume la torche", "Pon una alarma a las 07:30, o a las 08:30",
            "Oye, abre la cámara, apaga la luz", "احسب خمسة زائد سبعة، ثم افتح الكاميرا",
            "قالت: «اضبط المنبه على السادسة صباحا»", "افتح الخرائط، لا تفعل ذلك"
        )) {
            assertNull(q, Instant.read(q, now))
            assertNull(q, Exact.answer(q, now, Locale.ROOT))
        }
    }

    @Test fun calendarWithAnExplicitLength() {
        val call = Instant.read("Please schedule 'Reading group' on 4 April 2027 at 17:30 for forty minutes", now)
        assertEquals("add_event", call?.tool)
        assertEquals(mapOf("title" to "Reading group", "start" to "2027-04-04T17:30", "minutes" to 40), call?.fields)
    }
}
