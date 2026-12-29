package local.phonent

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.RenderEffect
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

// Before predictive back, Activity tracks the initial down event and the IME gets first refusal.
private fun KeyEvent.legacyBack() = Build.VERSION.SDK_INT < 33 && keyCode == KeyEvent.KEYCODE_BACK && isTracking && !isCanceled

// Keep the callback type out of MainActivity's generated method signatures on older releases.
private fun MainActivity.listenForBack(): (() -> Unit)? {
    if (Build.VERSION.SDK_INT < 33) return null
    val back = OnBackInvokedCallback { goBack() }
    onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
    return { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back) }
}

/** Holds the screens, moves between them and passes the agent's news to the open conversation. */
class MainActivity : PrivateActivity(), Brain.Listener {
    lateinit var ui: Ui
    val brain by lazy { Brain.get(this) }
    private lateinit var stage: FrameLayout
    private val trail = ArrayDeque<() -> View>()
    private var talk: ChatScreen? = null
    /** The chat the running answer belongs to, also while another page is open. */
    var asked: ChatScreen? = null
    private var voice: VoiceSheet? = null
    private var visible = false
    private var later: (() -> Unit)? = null
    private var removeBack: (() -> Unit)? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        shot = state?.getString("shot")?.let { java.io.File(it) }
        Words.load(this)
        val look = Look(this)
        ui = Ui(this, look)
        window.setBackgroundDrawable(Backdrop(look))
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        stage = FrameLayout(this).apply {
            layoutDirection = if (Words.rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                // On wide screens the page stays a comfortable width, in the middle.
                val spare = ((windowManager.currentWindowMetrics.bounds.width() - b.left - b.right - ui.dp(WIDE)) / 2).coerceAtLeast(0)
                v.setPadding(b.left + spare, b.top, b.right + spare, b.bottom)
                WindowInsets.CONSUMED
            } else addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val spare = ((v.width - ui.dp(WIDE)) / 2).coerceAtLeast(0)
                v.setPadding(spare, 0, spare, 0)
            }
        }
        setContentView(stage)
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (look.light) bars else 0, bars)
        } else if (look.light) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (Look.prefs(this).getBoolean("welcomed", false)) {
            home()
            when (reopen.also { reopen = null }) { "looks" -> open { Screens.looks(this) }; "settings" -> open { Settings.page(this) } }
            afterUnlock { receive(intent) }
        } else {
            // Back still leads through the pages before the one that was left.
            val at = Welcome.at(this)
            for (n in 0 until at) trail.addLast { Welcome.page(this, n) }
            open { Welcome.page(this, at) }
            if (intent.action == Intent.ACTION_VIEW) afterUnlock { receive(intent) }
        }
    }

    override fun onConfigurationChanged(new: android.content.res.Configuration) {
        super.onConfigurationChanged(new)
        stage.requestApplyInsets()
        // Chats and forms keep what was typed; other pages are laid out again for the new shape.
        if (talk == null && voice == null && (trail.size == 1 || pages().lastOrNull()?.tag === Welcome)) stage.post { refresh() }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); afterUnlock { receive(i) } }
    override fun onStart() {
        super.onStart()
        afterUnlock { visible = true; brain.stayAwake(); brain.warm(); Reminders.opened(this); if (!brain.busy) launch() }
    }
    override fun onDestroy() { if (brain.busy && asked != null) brain.stop(); super.onDestroy() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("shot", shot?.path) }
    override fun onStop() { super.onStop(); visible = false; voice?.close(); if (!brain.busy) brain.restIn(60_000) }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (brain.small && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) brain.trim()
    }

    // Moving around

    fun home() { trail.clear(); talk = null; open { Screens.home(this) } }
    fun open(make: () -> View) { trail.addLast(make); show(make(), true) }
    /** Draws the current screen again after something on it changed. */
    fun refresh() {
        val old = pages()
        val at = old.lastOrNull()?.let(::scroller)?.scrollY ?: 0
        old.forEach(stage::removeView)
        val page = trail.last()()
        stage.addView(page, 0)
        // The same page again, so it stays where the person was reading.
        if (at > 0) scroller(page)?.let { s -> s.post { s.scrollTo(0, at) } }
    }
    private fun scroller(v: View): android.widget.ScrollView? = v as? android.widget.ScrollView
        ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { scroller(g.getChildAt(it)) } }
    /** Everything on the stage except an open microphone sheet, which lies on top and closes by itself. */
    private fun pages() = (0 until stage.childCount).map(stage::getChildAt).filter { it !== voice?.view }
    fun goBack() {
        if (voice != null) return voice!!.close()
        if (talk === asked && talk?.dismissQuestion() == true) return
        if (trail.size < 2) return finish()
        trail.removeLast()
        if (trail.size == 1) talk = null
        hideKeyboard()
        show(trail.last()(), false)
    }

    private fun show(v: View, forward: Boolean) {
        (v.parent as? android.view.ViewGroup)?.let { v.animate().cancel(); it.removeView(v) }
        // Not only the top one: a closing microphone sheet can still lie over the page that has to go.
        val old = pages()
        val slide = ui.dp(28).toFloat() * if (forward) 1 else -1
        stage.addView(v)
        if (old.isNotEmpty()) {
            v.alpha = 0f; v.translationX = slide
            v.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(Ui.EASE)
            old.forEach { o -> o.animate().alpha(0f).translationX(-slide / 2).setDuration(140).withEndAction { stage.removeView(o) } }
        }
        removeBack?.invoke()
        removeBack = if (trail.size > 1) listenForBack() else null
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (!event.legacyBack()) return super.onKeyUp(keyCode, event)
        goBack()
        return true
    }

    fun hideKeyboard() {
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.ime())
        else getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(stage.windowToken, 0)
    }
    fun restyle(page: String = "looks") { reopen = page; recreate() }

    // Conversations

    fun chat(chat: Chat = Chat.new(), say: String? = null, draft: String? = null, file: Uri? = null) {
        trail.clear(); trail.addLast { Screens.home(this) }
        val screen = asked?.takeIf { brain.busy && it.chat.id == chat.id } ?: ChatScreen(this, chat)
        talk = screen
        if (!brain.busy) brain.recall(chat.recent())
        open { screen.view }
        file?.let(screen::hold)
        draft?.let(screen::draft)
        say?.let(screen::send)
    }

    /** Something shared from another app. It is only filled in; the person still sends it. */
    private fun receive(i: Intent) {
        if (i.action == Intent.ACTION_VIEW) {
            i.action = null
            val uri = i.data ?: return
            i.data = null
            return offer(uri)
        }
        if ((i.action == "seen" || i.action == "send") && !Reminders.fromNotification(this, i)) return
        if (i.action == "seen") {
            i.action = null
            // Any app can open this screen, so only a reminder that already rang may be cleared this way.
            Reminders.all(this).firstOrNull { it.id == i.getIntExtra("id", 0) && it.person.isEmpty() && it.at <= System.currentTimeMillis() }?.let {
                if (Options.on(this, Options.appLock)) ui.sheet("Reminders", null, "Done" to { Reminders.cancel(this, it.id) }, extra = ui.plain(it.text))
                else Reminders.cancel(this, it.id)
            }
            return
        }
        if (i.action == "send") {
            i.action = null
            val item = Reminders.all(this).firstOrNull { it.id == i.getIntExtra("id", 0) && it.person.isNotEmpty() && it.at <= System.currentTimeMillis() } ?: return
            return ui.sheet("Send to ${item.person}?", null, "Send message" to { deliver(item) }, "Don't send" to { Reminders.cancel(this, item.id); toast(Brain.NOT_SENT) },
                extra = ui.column(ui.plain(item.number, 14f, ui.look.soft), ui.plain(item.text)), dismissed = Brain.NOT_SENT).let {}
        }
        if (i.action != Intent.ACTION_SEND) return
        val sent = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else i.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri
        val file = sent?.takeIf { it.scheme == "content" }
        if (sent != null && (file == null || !Shared.granted(this, file))) return toast("This file can't be read.")
        chat(draft = i.getStringExtra(Intent.EXTRA_TEXT), file = file)
        talk?.quoted = true
        i.action = null
    }

    /** A scanned or pasted link only asks. Nothing is contacted or saved before Connect. */
    fun offer(uri: Uri) {
        if (Computer.legacyLink(uri)) {
            ui.sheet("Not connected", Computer.outdated, "Got it" to {})
            return
        }
        val offer = Computer.read(uri) ?: return toast(SCAN_AGAIN)
        ui.sheet("Connect to this computer?", Computer.warning,
            "Connect" to { connect(offer) }, extra = ui.column(ui.plain(offer.address), ui.plain(offer.model)),
            dismissed = SCAN_AGAIN, decline = "Not now")
    }

    private fun connect(offer: Offer) {
        toast("Connecting…")
        kotlin.concurrent.thread {
            val result = runCatching {
                val old = Api.load(this)
                val config = ApiConfig(offer.address, offer.model, offer.key, old.priceIn, old.priceOut, old.dayLimit, old.monthLimit, offer.cert)
                check(offer.model in Api.models(config))
                Api.save(this, config)
                Options.useApi(this, true)
            }
            runOnUiThread {
                val error = result.exceptionOrNull()
                if (error != null) {
                    if (isDestroyed) return@runOnUiThread
                    if (error is Api.KeyRejected) ui.sheet("Not connected", Computer.replaced, "Got it" to {})
                    else if (error is Computer.ScanAgain) ui.sheet("Not connected", error.message, "Got it" to {})
                    else ui.sheet("Not connected", Computer.unavailable, "Try again" to { connect(offer) }, dismissed = SCAN_AGAIN, decline = "Not now")
                } else {
                    brain.switched()
                    if (!isDestroyed && talk == null && voice == null) refresh()
                    toast("Connected to your computer")
                }
            }
        }
    }

    /** A planned message whose time has come and that was just approved. */
    private fun deliver(item: Reminders.Item) {
        val app = Sender.app(this) ?: return toast("WhatsApp is not installed")
        Reminders.cancel(this, item.id)
        if (Sender.ready && People.certain(this, People.Person(item.person, item.number))) Sender.expect(app, item.person, item.text) { ok -> runOnUiThread { toast(if (ok) "Sent to ${item.person}" else "Not sent. Tap Send in WhatsApp") } }
        go(Sender.chat(app, People.Person(item.person, item.number), item.text))
    }

    fun speak() {
        if (brain.busy || voice != null) return
        if (!allowed(Manifest.permission.RECORD_AUDIO)) { later = ::speak; return requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC) }
        hideKeyboard()
        val under = stage.getChildAt(stage.childCount - 1)
        if (Build.VERSION.SDK_INT >= 31) under.setRenderEffect(RenderEffect.createBlurEffect(ui.dp(14).toFloat(), ui.dp(14).toFloat(), Shader.TileMode.CLAMP))
        voice = VoiceSheet(this, onClose = { if (Build.VERSION.SDK_INT >= 31) under.setRenderEffect(null); voice = null }, onText = { said -> (talk ?: run { chat(); talk!! }).send(said) }, onSound = { pieces -> (talk ?: run { chat(); talk!! }).hear(pieces) })
        stage.addView(voice!!.view)
        voice!!.begin()
    }

    fun allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !allowed(Manifest.permission.POST_NOTIFICATIONS)) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9)
    }

    override fun onRequestPermissionsResult(request: Int, names: Array<String>, results: IntArray) {
        val yes = results.any { it == PackageManager.PERMISSION_GRANTED }
        if (request == 2 && (results.isEmpty() || results.any { it != PackageManager.PERMISSION_GRANTED })) toast("You can still attach a photo or file directly in the chat.")
        if (request == 9 && !yes) toast("Notifications are off; you can still check reminders in Phonent.")
        // The button that asked for them has done its work.
        if (request == 9 && yes && talk == null && voice == null) refresh()
        if (request == 5) { contacts?.invoke(yes); contacts = null }
        val next = later
        if (request == MIC) { later = null; if (yes) next?.invoke() else toast("Allow the microphone in the app's settings to speak") }
    }

    fun pickFile() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "application/pdf", "text/*", "application/json", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.openxmlformats-officedocument.presentationml.presentation")), 1)
    fun pickMedia(wallpaper: Boolean = false) {
        val picker = if (Build.VERSION.SDK_INT >= 33) Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
            else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        if (wallpaper) picker.type = "image/*"
        else if (Build.VERSION.SDK_INT < 33) picker.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
        try { startActivityForResult(picker, if (wallpaper) Screens.WALLPAPER_PHOTO else 1) }
        catch (_: android.content.ActivityNotFoundException) { toast("No app can open that") }
    }
    fun pickModel() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 6)
    /** Copies a model from anywhere on the phone into the models folder, then uses it. */
    private fun addModel(uri: Uri) {
        val (name, size) = contentResolver.query(uri, arrayOf("_display_name", "_size"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) to it.getLong(1) else null } ?: return toast("This file can't be read.")
        if (name == null || name != java.io.File(name).name || !name.endsWith(".litertlm", true)) return toast("Only .litertlm model files work.")
        val folder = Options.folder(this)
        if (folder.usableSpace < size + 500_000_000) return toast("There isn't enough free space for this model.")
        toast("Copying the model. This can take a few minutes.")
        kotlin.concurrent.thread {
            val part = java.io.File(folder, "$name.part")
            val file = java.io.File(folder, java.io.File(name).name.dropLast(9) + ".litertlm")
            val ok = runCatching { contentResolver.openInputStream(uri)!!.use { i -> part.outputStream().use { i.copyTo(it, 1 shl 20) } }; check(part.renameTo(file)) }.isSuccess
            if (!ok) part.delete()
            runOnUiThread {
                if (ok) { Options.model(this, file); Options.useApi(this, false); brain.switched(); if (!isDestroyed) refresh() }
                toast(if (ok) "The model is ready." else "The model couldn't be copied.")
            }
        }
    }
    private var shot: java.io.File? = null
    fun takePhoto() {
        val f = Shared.temporary(this, "Photo.jpg").also { shot = it }
        val at = Shared.uri(this, f.name)
        val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, at).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri("", at)
        try { startActivityForResult(i, 4) } catch (e: Exception) { shot = null; f.delete(); toast("No camera app is available") }
    }
    fun pickBackup(save: Boolean) {
        val i = Intent(if (save) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (save) "application/octet-stream" else "*/*")
        if (save) i.putExtra(Intent.EXTRA_TITLE, "phonent-${java.time.LocalDate.now()}.backup")
        try { startActivityForResult(i, if (save) 8 else 9) } catch (e: Exception) { Settings.backup(this, null, save); toast("No app can open that") }
    }
    fun allowMedia() {
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO), 2)
    }

    @Deprecated("Enough for one picker")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (!confirmed(request, result)) afterUnlock { received(request, result, data) }
    }
    private fun received(request: Int, result: Int, data: Intent?) {
        if (request == 4) { shot?.let {
            val uri = Shared.uri(this, it.name)
            revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if (result == RESULT_OK && it.length() > 0) (talk ?: run { chat(); talk!! }).hold(uri) else it.delete()
        }; shot = null }
        else if (result == RESULT_OK && data?.data?.let { !Shared.granted(this, it, request == 8) } == true) {
            if (request == 8 || request == 9) Settings.backup(this, null, request == 8)
            toast("This file can't be read.")
        }
        else if (request == Screens.WALLPAPER_PHOTO) { if (result == RESULT_OK) data?.data?.let { Screens.photo(this, it) } }
        else if (request == 8 || request == 9) Settings.backup(this, if (result == RESULT_OK) data?.data else null, request == 8)
        else if (request == 6) { if (result == RESULT_OK) data?.data?.let(::addModel) }
        else if (result == RESULT_OK) data?.data?.let { (talk ?: run { chat(); talk!! }).hold(it) }
        if (result != RESULT_OK || (request != 4 && data?.data == null)) toast(when (request) {
            1, 4 -> "You can still attach a photo or file directly in the chat."
            6 -> "No model was added; you can choose a model file later in settings."
            else -> UNCHANGED
        })
    }

    fun toast(s: String) = Toast.makeText(this, Words.say(s), Toast.LENGTH_LONG).show()
    fun go(i: Intent) { try { startActivity(i) } catch (e: Exception) { toast("No app can open that") } }

    // News from the agent

    private fun tell(what: ChatScreen.() -> Unit) = runOnUiThread { asked?.what() }
    override fun status(text: String) = tell { status(text) }
    override fun reply(text: String) = tell { reply(text) }
    override fun computerOffline() = tell { computerOffline() }
    override fun action(text: String) = tell { note("done", text) }
    override fun appReady(id: String) = tell { note("app", id) }
    override fun thinking(text: String) = tell { thinking(text) }
    private var contacts: ((Boolean) -> Unit)? = null
    override fun needContacts(answer: (Boolean) -> Unit) = runOnUiThread { contacts = answer; requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 5) }
    override fun unsay() = tell { unsay() }
    override fun step(text: String) = tell { step(text) }
    override fun fileReady(name: String) = tell { note("file", name) }
    override fun confirm(question: String, yes: String, answer: (Boolean) -> Unit) = tell { confirm(question, yes, answer) }
    override fun webDone(query: String) = tell { note("web", query) }
    override fun heard(text: String) = tell { note("me", text) }
    override fun askWeb(query: String, answer: (Boolean) -> Unit) = tell { askWeb(query, answer) }
    override fun choose(people: List<People.Person>, answer: (People.Person?) -> Unit) = tell { choose(people, answer) }
    override fun sendSwitch() = tell { sendSwitch() }
    override fun askSend(person: People.Person, text: String, answer: (Boolean) -> Unit) = tell { askSend(person, text, answer) }
    override fun askPlan(person: People.Person, text: String, at: Long, answer: (Boolean?) -> Unit) = tell {
        askPlan(person, text, at, { answer(false) }, { answer(null) }) { approve(person, text, at) { ok -> answer(if (ok) true else null) } }
    }
    /** Fingerprint, face or the phone's own PIN. Phonent never sees any of them. */
    private fun approve(person: People.Person, text: String, at: Long, answer: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) {
            return ownerPage("Approve this message", "${person.name} · ${Reminders.say(at)}\n$text", answer)
        }
        val kinds = android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (getSystemService(android.hardware.biometrics.BiometricManager::class.java).canAuthenticate(kinds) != android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) {
            toast("Set a screen lock on this phone first"); return answer(false)
        }
        android.hardware.biometrics.BiometricPrompt.Builder(this).setTitle(Words.say("Approve this message")).setSubtitle("${person.name} · ${Reminders.say(at)}").setDescription(text).setAllowedAuthenticators(kinds).build()
            .authenticate(android.os.CancellationSignal(), mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: android.hardware.biometrics.BiometricPrompt.AuthenticationResult) = answer(true)
                override fun onAuthenticationError(code: Int, why: CharSequence) = answer(false)
            })
    }
    override fun offline() = tell {
        reply("I need the web for this, but the phone is offline. Turn on Wi-Fi and ask me again.")
        choices("Turn on Wi-Fi" to { go(Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) })
    }
    /** Opens what the agent prepared, now or when the person is back. */
    private fun launch() { val ready = brain.tools.opens.toList(); brain.tools.opens.clear(); ready.forEach(::go) }
    override fun finished() = runOnUiThread {
        asked?.finished()
        if (talk !== asked) talk?.face()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (visible) launch() else brain.restIn(60_000)
    }

    companion object {
        private const val SCAN_AGAIN = "No new connection was made; scan the code on your computer to try again."
        const val UNCHANGED = "Nothing changed; you can try again here later."
        private const val MIC = 3
        const val WIDE = 760
        private var reopen: String? = null
    }
}
