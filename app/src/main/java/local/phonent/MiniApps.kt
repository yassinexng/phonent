package local.phonent

import android.annotation.SuppressLint
import android.app.Activity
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
    private fun id(name: String) = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "app" }
    private fun file(c: Context, id: String) = File(dir(c), id(id) + ".html")
    fun title(id: String) = id.replace('-', ' ').replaceFirstChar { it.uppercase() }
    fun list(c: Context) = dir(c).listFiles().orEmpty().sortedByDescending { it.lastModified() }.map { it.nameWithoutExtension }
    fun find(c: Context, name: String) = id(name).let { q -> list(c).run { firstOrNull { it == q } ?: firstOrNull { q in it || it in q } } }
    fun read(c: Context, id: String) = file(c, id).readText()
    fun save(c: Context, name: String, html: String) = id(name).also { file(c, it).writeText(html) }
    fun delete(c: Context, id: String) {
        file(c, id).delete()
        c.getSystemService(ShortcutManager::class.java).disableShortcuts(listOf(id), "This app was deleted")
    }

    fun intent(c: Context, id: String) = Intent(c, MiniAppActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("id", id)

    fun pin(c: Context, id: String) {
        val shortcut = ShortcutInfo.Builder(c, id).setShortLabel(title(id))
            .setIcon(Icon.createWithResource(c, R.mipmap.ic_launcher)).setIntent(intent(c, id)).build()
        c.getSystemService(ShortcutManager::class.java).requestPinShortcut(shortcut, null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun web(c: Context, id: String, html: String, onError: (String) -> Unit) = WebView(c).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.blockNetworkLoads = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) onError("${m.message()} (line ${m.lineNumber()})")
                return true
            }
        }
        // A separate origin for each app keeps their saved data apart.
        loadDataWithBaseURL("https://$id.ink.invalid/", html, "text/html", "utf-8", null)
    }

    /** Loads the page off screen and returns its first script error, if any. Call off the main thread. */
    fun check(c: Context, html: String): String? {
        var error: String? = null
        val done = CountDownLatch(1)
        val main = Handler(Looper.getMainLooper())
        main.post {
            val view = web(c, "check", html) { if (error == null) error = it }
            main.postDelayed({ view.destroy(); done.countDown() }, 2000)
        }
        done.await(6, TimeUnit.SECONDS)
        return error
    }
}

class MiniAppActivity : Activity() {
    private var web: WebView? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getStringExtra("id")?.let { MiniApps.find(this, it) } ?: return finish()
        setTaskDescription(ActivityManager.TaskDescription.Builder().setLabel(MiniApps.title(id)).build())
        web = MiniApps.web(this, id, MiniApps.read(this, id)) {}
        val frame = FrameLayout(this)
        frame.addView(web, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        frame.setOnApplyWindowInsetsListener { v, i ->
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
