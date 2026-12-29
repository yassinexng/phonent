package local.phonent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/** Runs files/tests.json and writes files/results.jsonl. Actions are recorded, not carried out, unless a test says "real". */
class TestService : Service() {
    override fun onBind(i: Intent?) = null

    private fun scripted(results: List<Pair<Ask, String>>): String {
        if (results.isEmpty()) return "phone_status()"
        val (call, result) = results.single()
        check(call.name == "phone_status" && result == "Battery: 75%")
        return "The battery is three quarters full."
    }

    /** Speaks into a file with the phone's own voice, to test listening without a microphone. */
    private fun say(c: Context, text: String, language: String, to: File) {
        val ready = CountDownLatch(1)
        val done = CountDownLatch(1)
        val voice = TextToSpeech(c) { ready.countDown() }
        ready.await(10, TimeUnit.SECONDS)
        voice.language = Locale.forLanguageTag(language)
        voice.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) = done.countDown()
            @Deprecated("Needed by the base class") override fun onError(id: String) = done.countDown()
        })
        voice.synthesizeToFile(text, Bundle(), to, "t")
        done.await(40, TimeUnit.SECONDS)
        voice.shutdown()
    }

    /** Every visible label of this app with its place, so a test can tap what a person would see. */
    private fun tree(): String = buildString {
        fun walk(v: android.view.View) {
            if (!v.isShown || v.alpha == 0f) return
            val r = android.graphics.Rect()
            if (!v.getGlobalVisibleRect(r)) return
            val at = IntArray(2).also(v.rootView::getLocationOnScreen)
            val label = (v as? android.widget.TextView)?.text?.toString()?.ifBlank { v.hint?.toString() } ?: v.contentDescription?.toString()
            if (!label.isNullOrBlank()) appendLine("${r.centerX() + at[0]}\t${r.centerY() + at[1]}\t${label.replace('\n', ' ').take(120)}")
            if (v is android.view.ViewGroup) for (n in 0 until v.childCount) walk(v.getChildAt(n))
        }
        for (w in android.view.inspector.WindowInspector.getGlobalWindowViews()) { appendLine("--"); walk(w) }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("t", "Tests", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "t").setSmallIcon(R.drawable.i_info).setContentTitle("Running tests").build())
        val app = applicationContext
        val dir = app.getExternalFilesDir(null)!!
        if (i?.action == "language") {
            val index = Words.codes.indexOf(i.getStringExtra("language").orEmpty())
            if (index > 0) Options.set(app, Options.language, index)
            File(dir, "language.txt").writeText(Words.codes[Options.get(app, Options.language)])
            stopSelf()
            return START_NOT_STICKY
        }
        if (i?.action == "tree") {
            File(dir, "tree.txt").writeText(tree())
            stopSelf()
            return START_NOT_STICKY
        }
        thread {
            val out = File(dir, "results.jsonl").apply { delete() }
            val brain = Brain.get(app)
            brain.testModel = File("/data/local/tmp/phonent/model.litertlm")
            val tests = JSONArray(File(dir, "tests.json").readText())
            for (n in 0 until tests.length()) {
                val t = tests.getJSONObject(n)
                val real = t.optBoolean("real")
                val calls = JSONArray()
                val r = JSONObject().put("q", t.getString("q"))
                brain.intercept = { name, args ->
                    calls.put("$name $args")
                    if (name == "web_search") r.put("query", args.getString("query"))
                    if (real || name == "look_at_latest") null else t.optString("stub").ifEmpty { "Done" }
                }
                val end = CountDownLatch(1)
                val ui = object : Brain.Listener {
                    override fun status(text: String) {}
                    override fun reply(text: String) { r.put("reply", text) }
                    override fun action(text: String) { r.put("action", r.optString("action") + text + "; ") }
                    override fun appReady(id: String) { r.put("app", id) }
                    override fun heard(text: String) { r.put("heard", text) }
                    override fun askWeb(query: String, answer: (Boolean) -> Unit) { r.put("asked", query); answer(!t.optBoolean("declineWeb")) }
                    override fun askSend(person: People.Person, text: String, answer: (Boolean) -> Unit) { r.put("asked", "${person.name}: $text"); answer(false) }
                    override fun step(text: String) { r.put("steps", r.optString("steps") + text + " | ") }
                    override fun fileReady(name: String) { r.put("file", name) }
                    override fun confirm(question: String, yes: String, answer: (Boolean) -> Unit) { r.put("asked", question); answer(true) }
                    override fun webDone(query: String) {}
                    override fun offline() { r.put("reply", "offline") }
                    override fun finished() = end.countDown()
                }
                if (!t.optBoolean("same")) { app.getSharedPreferences("profile", 0).edit().clear().commit(); File(app.filesDir, "facts.json").delete()
                    t.optJSONObject("about")?.let { a -> Memory.set(app, a.keys().asSequence().associateWith { a.getString(it) }) }
                    t.optJSONArray("facts")?.let { a -> for (k in 0 until a.length()) Memory.add(app, a.getString(k)) }
                    brain.newChat() }
                val start = System.currentTimeMillis()
                if (t.has("say")) say(app, t.getString("say"), t.optString("lang", "en-US"), File(dir, "say.wav"))
                val file = t.optString("file").ifEmpty { null }?.let { File(dir, it) }
                if (!real && File(dir, "fake-model").isFile) brain.testReply = ::scripted
                try {
                    if (t.has("say")) brain.hear(Media.speech(app, Uri.fromFile(File(dir, "say.wav"))), ui)
                    else brain.ask(t.getString("q"), file?.let(Uri::fromFile), ui)
                    end.await()
                } finally { brain.testReply = null }
                out.appendText(r.put("calls", calls).put("ms", System.currentTimeMillis() - start).toString() + "\n")
            }
            brain.intercept = null
            out.appendText("{\"end\":true}\n")
            stopSelf()
        }
        return START_NOT_STICKY
    }
}
