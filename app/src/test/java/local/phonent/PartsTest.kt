package local.phonent

import java.io.File
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class PartsTest {
    private val now = LocalDateTime.parse("2026-12-31T10:15:45")
    private val kinds = listOf("bill", "tip", "counter", "tally", "timer", "stopwatch", "checklist", "converter", "dice", "habit")
    private val languages = listOf("en", "fr", "ar", "es")

    private fun script(html: String): String {
        val scripts = Regex("(?is)<script>(.*?)</script>").findAll(html).toList()
        assertEquals(1, scripts.size)
        return scripts.single().groupValues[1].also { assertTrue(it.isNotBlank()) }
    }

    @Test fun completeOfflinePages() {
        val external = Regex("""(?i)http|\b(?:src|href|srcset|action)\s*=|@import|\b(?:url|fetch|import)\s*\(|XMLHttpRequest|WebSocket|sendBeacon""")
        for (kind in kinds) for (lang in languages) {
            val html = Parts.make(kind, "Test", mapOf("lang" to lang))!!
            assertTrue(kind, html.startsWith("<!DOCTYPE html>"))
            assertTrue(kind, html.endsWith(MiniApps.styled("</html>")))
            assertTrue(kind, "lang=\"$lang\"" in html)
            assertEquals(kind, lang == "ar", "dir=\"rtl\"" in html)
            assertTrue(kind, "min-height:48px" in html && "font-size:16px" in html)
            assertFalse(kind, external.containsMatchIn(html))
            assertTrue(kind, "localStorage" in script(html))
        }
        assertNull(Parts.make("weather", "Test", emptyMap()))
    }

    @Test fun hostileTextCannotChangeTheScriptOrAddTagsOrAttributes() {
        val attack = "\"'&></title></h1><script>run()</script><img src=x onerror=run()>"
        val escaped = "&quot;&#39;&amp;&gt;&lt;/title&gt;&lt;/h1&gt;&lt;script&gt;run()&lt;/script&gt;&lt;img src=x onerror=run()&gt;"
        val settings = listOf("lang", "items", "label", "tip", "people", "minutes", "seconds", "start", "sides", attack).associateWith { attack }
        for (kind in kinds) {
            val html = Parts.make(kind, attack, settings)!!
            assertTrue(kind, "<title>$escaped</title>" in html)
            assertTrue(kind, ">$escaped</h1>" in html)
            assertTrue(kind, "data-items=\"$escaped\"" in html)
            assertFalse(kind, "<img" in html || attack in html)
            val js = script(html)
            assertEquals(kind, script(Parts.make(kind, "Safe", emptyMap())!!), js)
            assertFalse(kind, Regex("innerHTML|outerHTML|insertAdjacentHTML|document.write|eval\\(").containsMatchIn(js))
        }
    }

    @Test fun nodeParsesEveryScriptWhenInstalled() {
        assumeTrue(System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, "node").canExecute() })
        for (kind in kinds) {
            val scripts = languages.map { script(Parts.make(kind, "Test", mapOf("lang" to it))!!) }
            val node = ProcessBuilder("node", "--check", "-").redirectErrorStream(true).start()
            node.outputStream.bufferedWriter().use { it.write(scripts.joinToString("\n")) }
            val output = node.inputStream.bufferedReader().readText()
            assertEquals("$kind: $output", 0, node.waitFor())
        }
    }

    // Android 10 can still run its first WebView, which is Chrome 74.
    @Test fun scriptsAvoidWhatOldWebViewsCannotRead() {
        val newer = Regex("""\?\?|\?\.(?!\d)|\|\|=|&&=|\d_\d|\bstatic\s*\{|#\w+\s+in\b|\b(?:replaceChildren|replaceAll|allSettled|structuredClone|hasOwn|findLast(?:Index)?|toSorted|toReversed|toSpliced|groupBy|randomUUID)\b|\.at\(|Promise\.any""")
        assertTrue(newer.containsMatchIn("s.count ??= 0") && newer.containsMatchIn("a?.b") && newer.containsMatchIn("e.replaceChildren()"))
        for (kind in kinds) for (lang in languages) {
            val js = script(Parts.make(kind, "Test", mapOf("lang" to lang))!!)
            assertNull("$kind $lang", newer.find(js)?.value)
        }
    }

    private fun requests(lang: String, vararg examples: Pair<String, String>) {
        for ((kind, request) in examples) {
            val result = Parts.pick(request)
            assertEquals(request, kind, result?.first)
            assertEquals(request, lang, result?.second?.get("lang"))
        }
    }

    @Test fun english() = requests("en",
        "bill" to "make me an app that splits a bill",
        "tip" to "Build a tip calculator",
        "counter" to "counts glasses of water",
        "tally" to "an app to count several things",
        "timer" to "Make a 5-minute countdown timer!",
        "stopwatch" to "I need a stopwatch",
        "checklist" to "Create a shopping list app",
        "converter" to "unit converter",
        "dice" to "a random picker",
        "habit" to "simple habit tracker")

    @Test fun french() = requests("fr",
        "bill" to "Fais-moi une appli qui partage l’addition",
        "tip" to "calcule le pourboire",
        "counter" to "une application qui compte mes verres d'eau",
        "tally" to "plusieurs compteurs",
        "timer" to "crée un minuteur de 3 minutes",
        "stopwatch" to "Je voudrais un chronomètre",
        "checklist" to "une liste de tâches",
        "converter" to "convertisseur d’unités",
        "dice" to "une appli pour lancer des dés",
        "habit" to "suivi d'habitudes")

    @Test fun arabic() = requests("ar",
        "bill" to "أنشئ لي تطبيقًا يقسّم الفاتورة",
        "tip" to "حاسبة الإكرامية",
        "counter" to "تطبيق يعد أكواب الماء",
        "tally" to "عدادات متعددة",
        "timer" to "مؤقت لمدة ٥ دقائق",
        "stopwatch" to "أريد ساعة إيقاف",
        "checklist" to "قائمة المهام",
        "converter" to "محول الوحدات",
        "dice" to "تطبيق لرمي النرد",
        "habit" to "تتبع العادات اليومية")

    @Test fun spanish() = requests("es",
        "bill" to "Hazme una app para dividir la cuenta",
        "tip" to "una calculadora de propinas",
        "counter" to "crea una aplicación que cuente vasos de agua",
        "tally" to "varios contadores",
        "timer" to "temporizador de 90 segundos",
        "stopwatch" to "Quiero un cronómetro",
        "checklist" to "lista de tareas",
        "converter" to "un conversor de unidades",
        "dice" to "lanzar dados",
        "habit" to "seguimiento de hábitos")

    @Test fun passesUsefulDefaultsToThePage() {
        val timer = Parts.pick("مؤقت لمدة ٩٠ ثانية")!!
        assertEquals(mapOf("lang" to "ar", "minutes" to "1", "seconds" to "30"), timer.second)
        val html = Parts.make(timer.first, "مؤقت", timer.second)!!
        assertTrue("data-minutes=\"1\"" in html && "data-seconds=\"30\"" in html)
        assertEquals("Glasses of water", Parts.pick("counts glasses of water")!!.second["label"])
    }

    @Test fun declinesUnrelatedOrAmbiguousRequests() {
        val requests = listOf(
            "pay the bill", "give me a cooking tip", "how does a stopwatch work?", "make a counter for words in a PDF", "timer and checklist",
            "ouvre la calculatrice", "je veux un verre d'eau", "combien coûte ce chronomètre ?", "liste des contacts", "raconte une histoire",
            "ادفع الفاتورة", "كم الساعة؟", "اشرب الماء", "أرسل قائمة المهام", "تطبيق للطقس",
            "paga la cuenta", "cuenta un cuento", "abre el cronómetro", "una lista de canciones", "convierte euros a dólares")
        for (request in requests) assertNull(request, Parts.pick(request))
    }

    @Test fun ordinarySentencesDoNotOfferTheApps() {
        for (request in listOf(
            "Write a poem about a game of chess", "Create a reminder about the game at 6 pm", "Create an event: game night at 8", "I want to know which app drains my battery",
            "I need help with a game", "I need a game plan for Monday", "Write a review of the app", "An app drains my battery", "timer for a bit",
            "Je veux savoir quelle application vide ma batterie", "Je veux un résumé du jeu", "Une application vide ma batterie",
            "Quiero saber qué app gasta más batería", "Quiero un resumen del juego", "Una app gasta mucha batería",
            "أريد معرفة أي تطبيق يستهلك البطارية", "أريد ملخص عن لعبة")) {
            assertNull(request, Parts.requestedLanguage(request))
            assertNull(request, Parts.pick(request))
            assertNull(request, Parts.timer(request, now))
        }
    }

    @Test fun requestsForOtherAppsOfferTheList() {
        for ((lang, examples) in mapOf(
            "en" to listOf("Make a weather app", "Make me a simple chess game", "Build a small loan calculator", "I want an app that counts calories", "I want to make a game",
                "Write an app that counts calories", "Can you create a budget tracker", "an app for my recipes"),
            "fr" to listOf("Crée une appli météo", "Je veux un petit jeu d'échecs", "Je veux créer une application de recettes", "une appli pour mes recettes"),
            "ar" to listOf("أريد تطبيقًا للطقس", "اصنع لي لعبة شطرنج", "أريد إنشاء تطبيق للوصفات", "تطبيق للوصفات"),
            "es" to listOf("Hazme una app del tiempo", "Quiero un pequeño juego de ajedrez", "Quiero crear una aplicación de recetas", "una app para mis recetas")))
            for (request in examples) assertEquals(request, lang, Parts.requestedLanguage(request))
    }

    @Test fun aTimerWithALengthIsARealOneUnlessAnAppIsWanted() {
        for ((request, minutes) in mapOf(
            "I need a 10 minute timer" to 10.0, "I need a ten minute timer" to 10.0, "Make me a 90 second countdown" to 1.5, "Can you make a timer for 5 minutes?" to 5.0,
            "Je veux un minuteur de 10 minutes" to 10.0, "Je voudrais un minuteur d’une heure" to 60.0,
            "أريد مؤقتا لمدة ١٠ دقائق" to 10.0, "Quiero un temporizador de 10 minutos" to 10.0)) {
            val call = Parts.timer(request, now)
            assertEquals(request, "set_timer", call?.tool)
            assertEquals(request, minutes, call!!.fields["minutes"])
        }
        for (request in listOf("Make me a 10 minute timer app", "Fais-moi une appli minuteur de 3 minutes", "أنشئ لي تطبيقا مؤقت لمدة ٥ دقائق",
            "Crea una aplicación para temporizador de 30 segundos", "I need a timer", "I need a stopwatch", "I need a 0 minute timer")) assertNull(request, Parts.timer(request, now))
    }
}
