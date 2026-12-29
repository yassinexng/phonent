package local.phonent

import android.app.ActivityManager
import java.io.File
import java.time.LocalDateTime
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LiteToolsTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private fun phone(gb: Int) = Brain(c) { ActivityManager.MemoryInfo().apply { totalMem = gb * 1_000_000_000L } }
    private val lite by lazy { phone(4) }
    private fun request(text: String) = lite.liteRequest(text)!!

    @Test fun coverageBeforeAnyRules() {
        for (file in listOf("everyday", "practice")) {
            val rows = JSONArray(File("../tests/$file.json").readText())
            val misses = mutableListOf<String>()
            var actions = 0
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val tool = row.getJSONObject("want").getString("tool")
                val offered = request(row.getString("q")).offered.keys
                assertTrue((offered - "web_search").size <= 6)
                if (tool.isNotEmpty()) {
                    actions++
                    if (tool !in offered) misses += row.getString("id")
                } else if (file == "everyday") assertTrue(offered.isEmpty())
            }
            println("$file: ${actions - misses.size}/$actions actions; missed $misses")
            assertTrue(actions > 0)
            assertTrue(misses.toString(), if (file == "everyday") misses.isEmpty() else misses.size * 100 <= actions * 5)
        }
    }

    @Test fun foldedWordsRankEnabledToolsOnly() {
        fun names(text: String) = request(text).offered.keys.toList()
        assertTrue(names("Explain the rainbow").isEmpty())
        assertTrue(names("timerless").isEmpty())
        assertEquals(listOf("set_alarm", "web_search"), names("RÉVEILLE-moi"))
        assertEquals(listOf("set_timer", "web_search"), names("المُـؤَقِّت"))
        assertTrue("set_reminder" in names("Recuérdame comprar"))
        val ranked = names("alarm timer flashlight volume calendar sms email dial music playback pause")
        assertEquals(7, ranked.size)
        assertEquals("media", ranked.first())
        assertEquals("web_search", ranked.last())
        Access.set(c, "set_alarm", Access.Mode.OFF)
        assertTrue(names("alarm").isEmpty())
        Web.mode(c, Web.Mode.OFF)
        assertEquals(listOf("set_timer"), names("timer"))
    }

    @Test fun normalOffersStayFullAndLiteKeepsTheSameFields() {
        val normal = phone(6)
        assertNull(normal.liteRequest("alarm"))
        val full = normal.tools.specs(12).map { it.json() }.associateBy { it.getString("name") }
        val before = normal.tools.json().toString()
        val offered = request("alarm timer reminder whatsapp calendar email").offered
        assertTrue(full.size > offered.size)
        for ((name, spec) in offered) {
            val short = spec.json()
            val original = full.getValue(name)
            assertTrue(short.getString("description").length < original.getString("description").length)
            val params = short.getJSONObject("parameters")
            val long = original.getJSONObject("parameters")
            assertEquals(long.getJSONArray("required").toString(), params.getJSONArray("required").toString())
            val fields = params.getJSONObject("properties")
            val old = long.getJSONObject("properties")
            assertEquals(old.keys().asSequence().toSet(), fields.keys().asSequence().toSet())
            for (key in fields.keys()) {
                assertEquals(old.getJSONObject(key).getString("type"), fields.getJSONObject(key).getString("type"))
                assertTrue(fields.getJSONObject(key).getString("description").split(' ').size <= 4)
            }
        }
        assertEquals("Set an alarm at a clock time.", full.getValue("set_alarm").getString("description"))
        assertTrue(before.contains("24-hour time as HH:MM, for example 06:45"))
        assertFalse(before.contains('|'))
        assertEquals(before, normal.tools.json().toString())
    }

    @Test fun rulesAndNormalCallsBypassLiteClarification() {
        val text = "mute the music"
        val rule = Instant.read(text, LocalDateTime.now())!!
        assertNull(lite.liteRequest(text, rule))
        val normal = phone(6)
        val call = typed("set_volume(percent=35)")!!
        assertNull(normal.liteRequest(text))
        assertEquals("ok", normal.tools.run(call.name, call.args) { args, _ ->
            assertEquals(35, args.getInt("percent"))
            "ok"
        })
    }

    @Test fun inventedAndInvalidValuesAskJustOnce() {
        for ((text, call) in listOf(
            "alarm at 06:30" to "set_alarm(time='06:35')",
            "set volume to twenty-five" to "set_volume(percent=5)",
            "timer for 15 minutes" to "set_timer(minutes=5)",
            "start a timer for 30 seconds for tea" to "set_timer(minutes=30)",
            "add lunch to calendar on 14 May 2027" to "add_event(title='lunch',start='2027-05-14T14:00')",
            "open calculator" to "open_app(name='clock')",
            "call office" to "dial(phone='off')",
            "WhatsApp home" to "send_whatsapp(person='work',text='hi')",
            "remind me in 10 minutes" to "set_reminder(text='rest',in_minutes=20)",
            "alarm" to "set_alarm(time='27:90')",
            "volume" to "set_volume(percent=101)",
            "start a timer" to "set_timer()")) {
            val turn = request(text)
            val asked = mutableListOf<String>()
            repeat(2) {
                turn.run(listOf(typed(call)!!), { asked += it; false }, {}) { error("ran $call") }
            }
            assertEquals(call, 1, asked.size)
            assertTrue(asked.single().contains('?'))
        }
    }

    @Test fun yesApprovesOnlyThatValidCall() {
        val turn = request("start a timer")
        val call = typed("set_timer(minutes=8)")!!
        var runs = 0
        turn.run(listOf(call), { assertTrue(it.contains("timer") && it.contains("8")); true }, { error(it) }) {
            assertTrue(turn.confirmOnce(it) { error("asked twice") })
            runs++
            "ok"
        }
        turn.run(listOf(typed("set_timer(minutes=10)")!!), { error("asked twice") }, {}) { error("second timer") }
        assertEquals(1, runs)
        request("timer").run(listOf(typed("set_timer(minutes=-1)")!!), { true }, {}) { error("invalid") }
    }

    @Test fun equivalentFormsNeedNoQuestion() {
        for ((text, call) in listOf(
            "Could you set an alarm for 6:45 pm?" to "set_alarm(time='18:45')",
            "Réveil à 7h05" to "set_alarm(time='07:05')",
            "مؤقت ١٢ دقيقة" to "set_timer(minutes=12)",
            "temporizador de cinco minutos" to "set_timer(minutes=5)",
            "start a timer for 30 seconds for tea" to "set_timer(minutes=0.5)",
            "set volume to twenty-five" to "set_volume(percent=25)",
            "open météo" to "open_app(name='meteo')",
            "add lunch to calendar on 14 May 2027 at 12:30" to "add_event(title='lunch',start='2027-05-14T12:30')")) {
            val result = request(text).run(listOf(typed(call)!!), { error(it) }, { error(it) }) { "ok" }
            assertEquals("ok", result!!.single().second)
        }
    }

    @Test fun unofferedCallsStopEvenAMixedBatch() {
        for (text in listOf("timer", "Explain the rainbow")) {
            val replies = mutableListOf<String>()
            request(text).run(listOf(typed("set_timer(minutes=5)")!!, typed("flashlight(on=true)")!!),
                { error("asked") }, { replies += it }) { error("ran") }
            assertEquals("Okay, I didn't run it.", replies.single())
        }
    }

    @Test fun askingAboutTheChargeOffersTheBatteryCheck() {
        val tools = Tools(RuntimeEnvironment.getApplication())
        for (q in listOf("How much charge is left? Answer in words.", "Combien de charge reste-t-il ?", "كم بقي من الشحن؟", "¿Cuánta carga queda?"))
            assertTrue(q, "phone_status" in tools.shortlist(q))
    }

    @Test fun everydayWordsOfferTheRightAction() {
        val tools = Tools(RuntimeEnvironment.getApplication())
        for ((q, tool) in listOf("Wake me up at half past six" to "set_alarm", "Écris à Lina que j'arrive" to "write_message", "Programa una reunión el lunes" to "add_event",
            "وارسل بالواتساب الى سارة اني في الطريق" to "send_whatsapp", "Anota leche en la lista" to "add_task", "Mets la chanson suivante" to "media", "اين اقرب صيدلية؟" to "find_place"))
            assertTrue(q, tool in tools.shortlist(q))
        for (q in listOf("Why is the sky blue?", "Qui était Marie Curie ?", "¿Qué es una ballena?")) assertTrue(q, tools.shortlist(q).isEmpty())
    }
}
