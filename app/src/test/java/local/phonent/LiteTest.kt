package local.phonent

import android.app.ActivityManager
import android.os.Looper
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiteTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private fun info(gb: Int, low: Boolean) = ActivityManager.MemoryInfo().apply {
        totalMem = gb * 1_000_000_000L
        availMem = totalMem
        lowMemory = low
    }
    private fun phone(gb: Int, low: Boolean = false) = Brain(c) { info(gb, low) }
    private fun model() = File(Options.folder(c), "small.litertlm").writeText("test")
    private fun failures() = ShadowLog.getLogsForTag("Phonent").filter { it.msg == "the model didn't load" }
    private fun Brain.loading(text: String) = Result().also {
        ask(text, null, it)
        assertTrue(text, it.done.await(10, TimeUnit.SECONDS))
    }
    private fun connect() {
        c.getSharedPreferences("api", 0).edit().putString("base", "http://127.0.0.1:1/v1").putString("model", "test").commit()
        Options.useApi(c, true)
        assertTrue(Options.useApi(c))
    }

    private class Result : Brain.Listener {
        val done = CountDownLatch(1)
        val replies = mutableListOf<String>()
        val statuses = mutableListOf<String>()
        var app: String? = null
        override fun appReady(id: String) { app = id }
        override fun reply(text: String) { replies += text }
        override fun status(text: String) { statuses += text }
        override fun finished() = done.countDown()
        override fun action(text: String) {}
        override fun heard(text: String) {}
        override fun askSend(person: People.Person, text: String, answer: (Boolean) -> Unit) = answer(false)
        override fun askWeb(query: String, answer: (Boolean) -> Unit) = answer(false)
        override fun webDone(query: String) {}
        override fun offline() {}
        override fun confirm(question: String, yes: String, answer: (Boolean) -> Unit) = answer(false)
    }

    private fun Brain.request(text: String, quoted: Boolean = false): Result = Result().also {
        ask(text, null, it, quoted)
        assertTrue(text, it.done.await(10, TimeUnit.SECONDS))
        assertFalse(text, "Waking up…" in it.statuses)
    }

    @Test fun fortyRequestsSaveTheFixedPagesAndOfferOpen() {
        val brain = phone(4)
        val requests = mapOf(
            "bill" to listOf("split the bill", "partager l’addition", "يقسم الفاتورة", "dividir la cuenta"),
            "tip" to listOf("calculate tips", "calculer le pourboire", "لحساب البقشيش", "calcular propinas"),
            "counter" to listOf("count glasses of water", "compter les verres d’eau", "يعد أكواب الماء", "contar vasos de agua"),
            "tally" to listOf("count several things", "compter plusieurs choses", "عدادات متعددة", "contar varias cosas"),
            "timer" to listOf("a 5 minute timer", "minuteur de 3 minutes", "مؤقت لمدة ٩٠ ثانية", "temporizador de 30 segundos"),
            "stopwatch" to listOf("stopwatch", "chrono", "ساعة إيقاف", "cronómetro"),
            "checklist" to listOf("shopping list", "liste de courses", "قائمة التسوق", "lista de compras"),
            "converter" to listOf("convert units", "convertir des unités", "يحول الوحدات", "convertir unidades"),
            "dice" to listOf("roll dice", "lancer des dés", "لرمي النرد", "lanzar dados"),
            "habit" to listOf("track habits", "suivre mes habitudes", "يتتبع العادات", "seguir mis hábitos"))
        val leads = listOf("Make an app to ", "Fais-moi une appli pour ", "أنشئ لي تطبيقًا ", "Crea una aplicación para ")
        for ((i, lang) in listOf("en", "fr", "ar", "es").withIndex()) for ((kind, examples) in requests) {
            val text = leads[i] + examples[i]
            val result = brain.request(text)
            assertNotNull("$text: ${result.replies}", result.app)
            val id = result.app!!
            assertEquals(id, MiniApps.intent(c, id).getStringExtra("id"))
            val html = MiniApps.read(c, id)
            assertTrue(text, "lang=\"$lang\"" in html && "key = 'parts:$kind'" in html)
            if (kind == "timer" && lang == "ar") assertTrue("data-minutes=\"1\" data-seconds=\"30\"" in html)
        }
        assertEquals(40, MiniApps.list(c).size)
    }

    @Test fun unsupportedAppsOfferAllTenChoicesWithoutSaving() {
        val brain = phone(3)
        for ((lang, text) in mapOf("en" to "Make a weather app", "fr" to "Crée une appli météo",
            "ar" to "أريد تطبيقًا للطقس", "es" to "Hazme una app del tiempo")) {
            val reply = brain.request(text).replies.single()
            val titles = Parts.titles(lang)
            assertEquals(10, titles.size)
            for ((kind, title) in titles) {
                assertTrue(reply, title in reply)
                assertEquals(title, kind, Parts.pick(title)?.first)
            }
        }
        assertTrue(MiniApps.list(c).isEmpty())
    }

    @Test fun onlyDirectPermittedLiteRequestsCanSave() {
        val request = "Build a tip calculator"
        assertTrue(phone(6).request(request).replies.single().contains("model", true))
        val brain = phone(4)
        assertNull(brain.request(request, quoted = true).app)
        Access.set(c, "create_app", Access.Mode.ASK)
        assertNull(brain.request(request).app)
        Access.set(c, "create_app", Access.Mode.OFF)
        assertNull(brain.request(request).app)
        assertTrue(MiniApps.list(c).isEmpty())
    }

    @Test fun rulesWorkWithoutAModelAndTrimIsRefusedWhileAnswering() {
        val brain = phone(4)
        assertEquals("Result: 14", brain.request("2 + 3 × 4").replies.single())
        var trimmed: Boolean? = null
        brain.intercept = { _, _ -> trimmed = brain.trim(); null }
        assertEquals("The task pad is empty", brain.request("read tasks").replies.single())
        assertEquals(false, trimmed)
        assertTrue(brain.trim())
        val reply = brain.request("Why is the sky blue?").replies.single()
        assertTrue(reply, "model" in reply && '/' !in reply && reply.count { it == '.' } == 1)
    }

    @Test fun lowMemoryBlocksLoadingButNotTheRules() {
        val brain = phone(8, low = true)
        File(Options.folder(c), "small.litertlm").writeText("test")
        assertTrue(brain.request("Explain rain").replies.single().contains("enough free memory"))
        assertEquals("Result: 14", brain.request("2 + 3 × 4").replies.single())
    }

    @Test fun aConnectedServiceAnswersInsteadOfLite() {
        connect()
        val brain = phone(4)
        brain.testReply = { "From the service" }
        for (text in listOf("Build a tip calculator", "Make a weather app", "I need a 10 minute timer")) {
            val result = brain.request(text)
            assertEquals(text, listOf("From the service"), result.replies)
            assertNull(text, result.app)
        }
        // An app the service asks for is really built, not answered with the list.
        brain.testReply = { "create_app(name=\"Weather\", description=\"Shows the weather\")" }
        val result = brain.request("Surprise me")
        assertTrue(result.statuses.toString(), result.statuses.any { it.startsWith("Building Weather") })
        assertFalse(result.replies.any { "(Lite)" in it })
    }

    @Test fun aTimerWithALengthIsSetInsteadOfAnApp() {
        val brain = phone(4)
        val calls = mutableListOf<String>()
        brain.intercept = { tool, args -> calls += "$tool ${args.optDouble("minutes")}"; "Done" }
        assertNull(brain.request("I need a 10 minute timer").app)
        assertEquals(listOf("set_timer 10.0"), calls)
    }

    @Test fun aFailedLoadIsLoggedAndCanBeTriedAgain() {
        model()
        assertEquals(listOf(Brain.NOT_STARTED), phone(8).loading("Explain rain").replies)
        assertNotNull(failures().single().throwable)
    }

    @Test fun memoryIsCheckedAgainJustAfterTheModelWasFreed() {
        model()
        var checks = 0
        val brain = Brain(c) { info(8, low = ++checks < 4) }
        brain.freed = System.nanoTime()
        assertEquals(listOf(Brain.NOT_STARTED), brain.loading("Explain rain").replies)
        assertTrue("$checks", checks >= 4)
    }

    @Test fun onlyNormalPhonesPrepareTheModelAndKeepItWhileOpen() {
        model()
        phone(4).run {
            warm()
            Thread.sleep(500)
            restIn(60_000)
        }
        assertTrue(failures().isEmpty())
        val main = shadowOf(Looper.getMainLooper())
        main.idle()
        assertEquals(Duration.ZERO, main.nextScheduledTaskTime)
        val brain = phone(8)
        brain.warm()
        val end = System.nanoTime() + 10_000_000_000L
        while (failures().isEmpty() && System.nanoTime() < end) Thread.sleep(20)
        assertEquals(1, failures().size)
        brain.restIn(60_000)
        assertNotEquals(Duration.ZERO, main.nextScheduledTaskTime)
        brain.stayAwake()
        assertEquals(Duration.ZERO, main.nextScheduledTaskTime)
    }
}
