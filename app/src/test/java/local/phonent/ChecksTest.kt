package local.phonent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChecksTest {
    private val app: android.app.Application get() = RuntimeEnvironment.getApplication()
    private val tools by lazy { Tools(app) }

    private fun bad(name: String, args: JSONObject = JSONObject()): String {
        val result = tools.run(name, args) { _, _ -> throw AssertionError("Ran $name") }
        assertTrue(result, result.startsWith("Failed: "))
        assertTrue(result, result.endsWith(tools.hint(name)))
        return result
    }

    private fun good(name: String, args: JSONObject): JSONObject {
        lateinit var checked: JSONObject
        assertEquals("ok", tools.run(name, args) { clean, _ -> checked = clean; "ok" })
        return checked
    }

    @Test fun modelAnswersWithoutSearchingOnlyForStableFacts() {
        val answer = Web.unchecked("Why is the sky blue?", "facts", "blue sky") { "Light scatters." }
        assertTrue(answer, answer.contains("Light scatters.") && answer.contains("didn't check online"))
        val missing = Web.unchecked("Why is the sky blue?", "facts", "blue sky") { null }
        assertTrue(missing, missing.contains("didn't check online") && missing.contains("model"))
        assertTrue(Web.unchecked("Who won?", "facts", "winner") { "NEEDS_WEB" }.contains("search"))
        for ((kind, topic) in listOf("weather" to "Lyon", "news" to "sport", "facts" to "gold price",
            "facts" to "cours actuel", "facts" to "últimas noticias", "facts" to "سعر الذهب")) {
            val reply = Web.unchecked(topic, kind, "test") { throw AssertionError("Guessed $topic") }
            assertTrue(reply, reply.contains("didn't check online") && reply.contains("search"))
        }
        for (i in 2..4) {
            Options.set(app, Options.language, i)
            Words.load(app)
            assertTrue(Words.say(answer) != answer && Words.say(answer).contains("Light scatters."))
            assertTrue(Words.say(missing) != missing)
        }
        Options.set(app, Options.language, 0)
        Words.load(app)
    }

    @Test fun modelTaskListFallsBackOnlyForUnknownNames() {
        val text = "buy milk and eggs"
        for ((list, expected) in listOf("Shopping" to Tasks.lists.first(), "proJECTS" to "Projects",
            " REVIsions " to "Révisions", "RÉVISIONS" to "Révisions", "Prójects" to "Projects")) {
            val result = tools.run("add_task", JSONObject().put("text", text).put("list", list))
            assertEquals("Added to $expected: $text", result)
            assertEquals(Tasks.Task(expected, text, false), Tasks.all(app).last())
        }
    }

    @Test fun modelSearchRecordsKindAndPlaceBeforeTheHandler() {
        val args = JSONObject().put("kind", "weather").put("place", "Lyon")
        for (word in listOf("today", "", "Tomorrow", "aujourd’hui", "demain", "اليوم", "غدًا", "hoy", "mañana")) {
            val query = good("web_search", args.put("query", word)).getString("query")
            assertTrue(query, query.contains("Lyon") && query.length > "Lyon $word".length)
            assertTrue(query, query.contains(word))
        }
        args.remove("query")
        assertEquals("news Lyon", good("web_search", args.put("kind", "news")).getString("query"))
        assertEquals("train strike today", good("web_search", args.put("query", "train strike today")).getString("query"))
    }

    @Test fun invalidDatesNeverReachTheHandler() {
        for (time in listOf("2027-02-29T10:00", "2028-04-31T11:00", "2028-01-01T24:00", "2028-01-01T10:00junk")) {
            bad("add_event", JSONObject().put("title", "test").put("start", time))
            bad("set_reminder", JSONObject().put("text", "test").put("time", time))
            bad("send_whatsapp", JSONObject().put("person", "test").put("text", "hi").put("time", time))
        }
        bad("set_alarm", JSONObject().put("time", "12:60"))
        val past = bad("send_whatsapp", JSONObject().put("person", "test").put("text", "hi").put("time", "2000-01-01T13:00"))
        assertTrue(past.contains("Ask the user"))
    }

    @Test fun missingAndBlankIncludeSpecialHandlers() {
        bad("create_app", JSONObject().put("name", "test"))
        bad("web_search", JSONObject().put("query", "  ").put("kind", "news"))
        bad("send_whatsapp", JSONObject().put("person", JSONObject.NULL).put("text", "hi"))
        bad("write_email", JSONObject().put("body", "hi"))
        bad("set_reminder", JSONObject().put("text", "test").put("time", "").put("in_minutes", " "))
        assertTrue(tools.run("add_task", JSONObject()).contains("Call add_task again with:"))
    }

    @Test fun unknownAndSwitchedOffToolsNeverRun() {
        bad("invented_tool")
        bad("mcp_unknown_tool")
        val args = JSONObject().put("code", "console.log(1)")
        good("run_code", args)
        Options.flip(app, Options.code)
        try { bad("run_code", args) } finally { Options.flip(app, Options.code) }
        val mode = Web.mode(app)
        Web.mode(app, Web.Mode.OFF)
        try { bad("web_search", JSONObject().put("query", "test").put("kind", "facts")) } finally { Web.mode(app, mode) }
    }

    @Test fun wrongTypesAndChoices() {
        bad("flashlight", JSONObject().put("on", "true"))
        bad("dial", JSONObject().put("phone", 123))
        bad("add_task", JSONObject().put("text", JSONObject()))
        bad("set_volume", JSONObject().put("percent", "5.5"))
        bad("set_volume", JSONObject().put("percent", 101))
        bad("set_timer", JSONObject().put("minutes", "about 5"))
        bad("set_timer", JSONObject().put("minutes", -1))
        bad("media", JSONObject().put("action", "stop"))
        bad("web_search", JSONObject().put("kind", "video").put("query", "test"))
        bad("create_document", JSONObject().put("kind", "other").put("title", "test").put("content", "test"))
    }

    @Test fun goodValuesSurviveWithoutExtrasOrBlankOptions() {
        val args = JSONObject().put("person", "test").put("text", "  hi!  ").put("time", "").put("send", true)
        val checked = good("send_whatsapp", args)
        assertEquals("  hi!  ", checked.getString("text"))
        assertEquals(2, checked.length())
        assertTrue(args.has("send"))
        val event = JSONObject().put("title", "test").put("start", "2028-02-29T07:05").put("minutes", 45)
        assertEquals(event.toString(), good("add_event", event).toString())
        assertEquals("07:05", good("set_alarm", JSONObject().put("time", "7:5")).getString("time"))
        assertEquals(0.5, good("set_timer", JSONObject().put("minutes", 0.5)).getDouble("minutes"), 0.0)
        val reminder = JSONObject().put("text", "test").put("in_minutes", "0.5").put("time", "")
        assertEquals(0.5, good("set_reminder", reminder).getDouble("in_minutes"), 0.0)
        reminder.put("in_minutes", "").put("time", "2099-01-01T07:05")
        assertFalse(good("set_reminder", reminder).has("in_minutes"))
    }

    @Test fun typedCallsUseTheSameGate() {
        val call = typed("add_task(text='first', list='Today')")!!
        assertEquals("first", good(call.name, call.args).getString("text"))
        assertFalse(good("flashlight", typed("flashlight(on=false)")!!.args).getBoolean("on"))
        bad("flashlight", typed("flashlight(on='false')")!!.args)
        bad(typed("invented_tool()")!!.name)
    }

    @Test fun serverTypesAndRequiredFieldsOnly() {
        val schema = JSONObject("""{"required":["time"],"properties":{"time":{"type":"string"},"count":{"type":"integer"},"kind":{"type":"boolean"}}}""")
        assertThrows(IllegalArgumentException::class.java) { Checks.mcp(schema, JSONObject()) }
        val args = JSONObject().put("time", "soon").put("count", "2").put("extra", false)
        val checked = Checks.mcp(schema, args)
        assertEquals("soon", checked.getString("time"))
        assertEquals(2, checked.getInt("count"))
        assertFalse(checked.has("extra"))
        assertThrows(IllegalStateException::class.java) { Checks.mcp(schema, args.put("kind", "news")) }
    }

    @Test fun oneRepairOnlyEvenIfTheModelOffersMore() {
        var tries = 0
        var repairs = 0
        val bad = Ask("add_task", JSONObject())
        val results = runCalls(listOf(bad), { tries++; tools.run(it.name, it.args) { _, _ -> throw AssertionError("Ran a third call") } }) {
            repairs++
            assertTrue(it.single().second.contains("Call add_task again with:"))
            listOf(bad, Ask("add_task", JSONObject().put("text", "too late")))
        }
        assertEquals(1, repairs)
        assertEquals(2, tries)
        assertTrue(results.first().second.startsWith("Failed:"))
    }

    @Test fun repairDoesNotRepeatGoodSiblings() {
        val first = typed("add_task(text='first')")!!
        val ran = mutableListOf<String>()
        val results = runCalls(listOf(first, Ask("add_task", JSONObject())), { call ->
            tools.run(call.name, call.args) { args, _ -> ran += args.getString("text"); "ok" }
        }) { listOf(first, typed("add_task(text='second')")!!) }
        assertEquals(listOf("first", "second"), ran)
        assertTrue(results.all { it.second == "ok" })
    }
}
