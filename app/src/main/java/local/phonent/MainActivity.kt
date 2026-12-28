package local.phonent

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.RenderEffect
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/** Holds the screens, moves between them and passes the agent's news to the open conversation. */
class MainActivity : Activity(), Brain.Listener {
    lateinit var ui: Ui
    val brain by lazy { Brain.get(this) }
    private lateinit var stage: FrameLayout
    private val trail = ArrayDeque<() -> View>()
    private var talk: ChatScreen? = null
    private var voice: VoiceSheet? = null
    private var visible = false
    private var later: (() -> Unit)? = null
    private val back = OnBackInvokedCallback { goBack() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val look = Look(this)
        ui = Ui(this, look)
        window.setBackgroundDrawable(Backdrop(look))
        window.setDecorFitsSystemWindows(false)
        val bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        stage = FrameLayout(this).apply {
            setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                WindowInsets.CONSUMED
            }
        }
        setContentView(stage)
        window.insetsController?.setSystemBarsAppearance(if (look.light) bars else 0, bars)
        if (Look.prefs(this).getBoolean("welcomed", false)) {
            home()
            if (reopen == "looks") { reopen = null; open { Screens.looks(this) } }
            receive(intent)
        } else open { Welcome.page(this, 0) }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); receive(i) }
    override fun onStart() { super.onStart(); visible = true; brain.stayAwake(); brain.warm(); }
    override fun onStop() { super.onStop(); visible = false; voice?.close(); if (!brain.busy) brain.restIn(60_000) }

    // Moving around

    fun home() { trail.clear(); talk = null; open { Screens.home(this) } }
    fun open(make: () -> View) { trail.addLast(make); show(make(), true) }
    /** Draws the current screen again after something on it changed. */
    fun refresh() { stage.getChildAt(stage.childCount - 1)?.let { stage.removeView(it) }; stage.addView(trail.last()()) }
    fun goBack() {
        if (voice != null) return voice!!.close()
        if (trail.size < 2) return finish()
        trail.removeLast()
        if (trail.size == 1) talk = null
        hideKeyboard()
        show(trail.last()(), false)
    }

    private fun show(v: View, forward: Boolean) {
        val old = stage.getChildAt(stage.childCount - 1)
        val slide = ui.dp(28).toFloat() * if (forward) 1 else -1
        stage.addView(v)
        if (old != null) {
            v.alpha = 0f; v.translationX = slide
            v.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(Ui.EASE)
            old.animate().alpha(0f).translationX(-slide / 2).setDuration(140).withEndAction { stage.removeView(old) }
        }
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
        if (trail.size > 1) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
    }

    fun hideKeyboard() { window.insetsController?.hide(WindowInsets.Type.ime()) }
    fun restyle() { reopen = "looks"; recreate() }

    // Conversations

    fun chat(chat: Chat = Chat.new(), say: String? = null, draft: String? = null, file: Uri? = null) {
        trail.clear(); trail.addLast { Screens.home(this) }
        val screen = ChatScreen(this, chat)
        talk = screen
        brain.recall(chat.recent())
        open { screen.view }
        file?.let(screen::hold)
        draft?.let(screen::draft)
        say?.let(screen::send)
    }

    /** Something shared from another app. It is only filled in; the person still sends it. */
    private fun receive(i: Intent) {
        if (i.action != Intent.ACTION_SEND) return
        val file = i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.takeIf { it.scheme == "content" }
        chat(draft = i.getStringExtra(Intent.EXTRA_TEXT), file = file)
        i.action = null
    }

    fun speak() {
        if (brain.busy || voice != null) return
        if (!allowed(Manifest.permission.RECORD_AUDIO)) { later = ::speak; return requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC) }
        hideKeyboard()
        val under = stage.getChildAt(stage.childCount - 1)
        under.setRenderEffect(RenderEffect.createBlurEffect(ui.dp(14).toFloat(), ui.dp(14).toFloat(), Shader.TileMode.CLAMP))
        voice = VoiceSheet(this, onClose = { under.setRenderEffect(null); voice = null }, onText = { said -> (talk ?: run { chat(); talk!! }).send(said) }, onSound = { pieces -> (talk ?: run { chat(); talk!! }).hear(pieces) })
        stage.addView(voice!!.view)
        voice!!.begin()
    }

    fun allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    fun allowNotifications() { if (!allowed(Manifest.permission.POST_NOTIFICATIONS)) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9) }

    override fun onRequestPermissionsResult(request: Int, names: Array<String>, results: IntArray) {
        val yes = results.any { it == PackageManager.PERMISSION_GRANTED }
        val next = later
        if (request == MIC) { later = null; if (yes) next?.invoke() else toast("Allow the microphone in the app's settings to speak") }
    }

    fun pickFile() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*", "audio/*")), 1)
    fun allowMedia() = requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO), 2)

    @Deprecated("Enough for one picker")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) { if (result == RESULT_OK) data?.data?.let { talk?.hold(it) } }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    fun go(i: Intent) { try { startActivity(i) } catch (e: Exception) { toast("No app can open that") } }

    // News from the agent

    private fun tell(what: ChatScreen.() -> Unit) = runOnUiThread { talk?.what() }
    override fun status(text: String) = tell { status(text) }
    override fun reply(text: String) = tell { reply(text) }
    override fun action(text: String) = tell { note("done", text) }
    override fun appReady(id: String) = tell { note("app", id) }
    override fun webDone(query: String) = tell { note("web", query) }
    override fun heard(text: String) = tell { note("me", text) }
    override fun askWeb(query: String, answer: (Boolean) -> Unit) = tell { askWeb(query, answer) }
    override fun askSend(person: People.Person, text: String, answer: (Boolean) -> Unit) = tell { askSend(person, text, answer) }
    override fun offline() = tell {
        reply("I need the web for this, but the phone is offline. Turn on Wi-Fi and ask me again.")
        choices("Turn on Wi-Fi" to { go(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) })
    }
    override fun finished() = runOnUiThread {
        talk?.finished()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val opens = brain.tools.opens.toList()
        brain.tools.opens.clear()
        if (visible) opens.forEach(::go) else brain.restIn(60_000)
    }

    companion object {
        private const val MIC = 3
        private var reopen: String? = null
    }
}
