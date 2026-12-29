package local.phonent

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Apps written by the agent: one HTML file each, run in an offline web view. */
object MiniApps {
    private fun dir(c: Context) = File(c.filesDir, "apps").apply { mkdirs() }
    private fun id(name: String) = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "app-" + Integer.toHexString(name.hashCode()) }
    private fun file(c: Context, id: String) = File(dir(c), id(id) + ".html")
    fun title(id: String) = id.replace('-', ' ').replaceFirstChar { it.uppercase() }
    fun list(c: Context) = dir(c).listFiles().orEmpty().sortedByDescending { it.lastModified() }.map { it.nameWithoutExtension }
    fun find(c: Context, name: String) = id(name).let { q -> list(c).run { firstOrNull { it == q } ?: firstOrNull { q in it || it in q } } }
    fun read(c: Context, id: String) = file(c, id).readText().removeSuffix(MARK)

    /** Marks an app that gets the shared design when it opens. Older apps bring their own. */
    fun styled(html: String) = html + MARK
    private const val MARK = "\n<!-- phonent design -->"
    /** The model sometimes styles the app after all. Only the arrangement stays; the look is always Phonent's. */
    private val keep = Regex("(display|flex.*|grid.*|gap|row-gap|column-gap|justify-.*|align-.*|place-.*|order|(min-|max-)?(width|height)|aspect-ratio|position|top|left|right|bottom|inset|z-index|overflow.*|transform.*|transition.*|animation.*|opacity|visibility|text-align|text-decoration.*|white-space|touch-action|user-select|cursor|--accent)")
    private val ours = Regex("var\\(--(text|soft|accent|pane|rim|field|on)\\)")
    private val base = Regex("(\\*|html|body|h[1-6]|p|ul|ol|li|label|input|select|textarea|button|\\.card|\\.row|\\.big|\\.soft|\\.quiet|\\.container)([:\\[][^ ]*)?")
    private fun trim(rules: String) = rules.split(';').filter { r -> keep.matches(r.substringBefore(':').trim().lowercase()) || ours.containsMatchIn(r) }.joinToString(";")
    private fun plain(html: String) = html
        .replace(Regex("(?is)(<style\\b[^>]*>)(.*?)(</style\\s*>)")) { style ->
            val (open, css, close) = style.destructured
            open + Regex("([^{}]+)\\{([^{}]*)\\}").replace(css) { rule ->
                val (who, rules) = rule.destructured
                if (who.split(',').all { base.matches(it.trim()) }) "" else "$who{${trim(rules)}}"
            } + close
        }
        // Only attributes inside tags, never the text of a script.
        .replace(Regex("""(?is)<(script|style)\b[^>]*>.*?</\1\s*>|<[a-z](?:[^<>"']++|"[^"]*"|'[^']*')*>""")) { tag ->
            if (tag.groups[1] != null) tag.value else Regex("""(?i)(\sstyle\s*=\s*)"([^"]*)"""").replace(tag.value) { it.groupValues[1] + "\"" + trim(it.groupValues[2]) + "\"" }
        }
    private fun dress(c: Context, page: String): String {
        if (!page.endsWith(MARK)) return page
        val html = plain(page)
        val css = c.assets.open("app.css").bufferedReader().use { it.readText() }
        val head = "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>$css</style><script>addEventListener('submit',e=>e.preventDefault())</script>" +
            if (Look(c).light) "<script>document.documentElement.classList.add('light')</script>" else ""
        val at = (Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html) ?: Regex("<html[^>]*>", RegexOption.IGNORE_CASE).find(html))?.range?.last?.plus(1) ?: 0
        return html.substring(0, at) + head + html.substring(at)
    }
    private fun raw(c: Context, id: String) = file(c, id).readText()
    fun view(c: Context, id: String, onError: (String) -> Unit) = web(c, id, raw(c, id), onError)
    fun taken(c: Context, name: String) = file(c, name).exists()
    @Synchronized fun save(c: Context, name: String, html: String, replace: Boolean) = id(name).also {
        val app = file(c, it)
        check(replace || !app.exists()) { "an app with that name already exists" }
        ActionLog(c).track(if (app.exists()) "change_app" else "create_app", target = app.nameWithoutExtension) { app.writeText(html) }
    }
    fun delete(c: Context, id: String) {
        file(c, id).delete()
        c.getSystemService(ShortcutManager::class.java).disableShortcuts(listOf(id), "This app was deleted")
    }

    fun intent(c: Context, id: String) = Intent(c, MiniAppActivity::class.java).setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse("phonent:app/$id")) // The address gives each app its own window.
        .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT).putExtra("id", id)

    fun pin(c: Context, id: String) {
        val shortcut = ShortcutInfo.Builder(c, id).setShortLabel(title(id))
            .setIcon(Icon.createWithResource(c, R.mipmap.ic_launcher)).setIntent(intent(c, id)).build()
        c.getSystemService(ShortcutManager::class.java).requestPinShortcut(shortcut, null)
    }

    private const val POLICY = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval'; style-src 'unsafe-inline'; img-src data: blob:; media-src data: blob:; form-action 'none'; base-uri 'none'\">"

    fun web(c: Context, id: String, html: String, onError: (String) -> Unit) = WebView(c).apply {
        offline()
        settings.domStorageEnabled = true
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) onError("${m.message()} (line ${m.lineNumber()})")
                return true
            }
        }
        // A separate origin for each app keeps their saved data apart.
        loadDataWithBaseURL("https://$id.ink.invalid/", "<!doctype html>" + POLICY + dress(c, html), "text/html", "utf-8", null)
    }

    /** Fills the fields and presses every button once. True when there are buttons and none of them changes anything. */
    private const val PRESS = "(()=>{const all=q=>[...document.querySelectorAll(q)];const now=()=>document.body.innerHTML+all('input,select,textarea').map(e=>e.value+e.checked).join()+JSON.stringify(localStorage);" +
        "all('input,textarea').forEach(e=>{if(!e.value&&!e.disabled)e.value=e.type=='number'?'10':e.type=='date'?'2030-01-15':e.type=='time'?'10:30':'Test'});" +
        "window.confirm=()=>true;window.alert=()=>{};window.prompt=()=>'Test';const b=all('button').filter(e=>!e.disabled);let moved=0;" +
        "b.forEach(e=>{const was=now();try{e.click()}catch(x){console.error(x)}if(now()!=was)moved++});return b.length>0&&moved==0})()"

    /** Loads the page off screen and returns its first script error, if any. Call off the main thread. */
    fun check(c: Context, html: String): String? {
        var error: String? = null
        val done = CountDownLatch(1)
        val main = Handler(Looper.getMainLooper())
        main.post {
            val view = web(c, "check-${java.util.UUID.randomUUID()}", html) { if (error == null) error = it }
            main.postDelayed({
                view.evaluateJavascript(PRESS) { dead -> if (error == null && dead == "true") error = "pressing the buttons does nothing" }
                main.postDelayed({ view.destroy(); done.countDown() }, 700)
            }, 1200)
        }
        if (!done.await(6, TimeUnit.SECONDS)) return "the check took too long"
        return error
    }
}

class MiniAppActivity : PrivateActivity() {
    private var web: WebView? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getStringExtra("id")?.let { MiniApps.find(this, it) } ?: return finish()
        setTaskDescription(if (android.os.Build.VERSION.SDK_INT >= 33) ActivityManager.TaskDescription.Builder().setLabel(MiniApps.title(id)).build()
            else ActivityManager.TaskDescription(MiniApps.title(id)))
        web = MiniApps.view(this, id) {}
        val frame = FrameLayout(this)
        frame.addView(web, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (android.os.Build.VERSION.SDK_INT >= 30) frame.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(frame)
    }

    override fun onDestroy() {
        web?.destroy()
        super.onDestroy()
    }
}
