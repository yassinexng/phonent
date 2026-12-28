package local.phonent

import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** One conversation: the lines, what is happening now, and the box to write in. */
class ChatScreen(private val main: MainActivity, private val chat: Chat) {
    private val ui = main.ui
    private val look = ui.look
    private val list = ui.column().apply { setPadding(0, ui.dp(8), 0, ui.dp(16)) }
    private val scroll = ui.scroll(list).apply { isFillViewport = true }
    private val title = ui.text(chat.title.ifEmpty { "New chat" }, 18f, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val state = ui.text("", 14f, look.soft).apply { visibility = View.GONE; setPadding(ui.dp(4), 0, 0, ui.dp(8)) }
    private val input = ui.field("", "Ask or tell me to do something", 5).apply { minLines = 1; gravity = Gravity.CENTER_VERTICAL; background = ui.glass(26) }
    private val go = ui.round(R.drawable.i_mic, "Speak", 52, main = true) { press() }
    private val attached = ui.tap(ui.text("", 14f, bold = true).apply { background = ui.glass(18); setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8)); visibility = View.GONE }) { hold(null) }
    private var file: Uri? = null
    private var streaming: Pair<Chat.Line, TextView>? = null

    val view: View = ui.column().apply {
        setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(12))
        addView(ui.row(ui.round(R.drawable.i_back, "Back", plain = true) { main.goBack() }, title.apply { layoutParams = ui.size(0, weight = 1f, start = 8) },
            ui.round(R.drawable.i_add, "New chat", plain = true) { if (!main.brain.busy) main.chat() }))
        addView(scroll, ui.size(-1, 0, 1f))
        addView(state)
        addView(attached, ui.size(-2, bottom = 8))
        addView(ui.row().apply {
            gravity = Gravity.BOTTOM
            addView(ui.round(R.drawable.i_attach, "Attach a photo, video or sound", 52) { attach() })
            addView(input, ui.size(0, -2, 1f, start = 8, end = 8))
            addView(go)
        })
    }

    init {
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable) = face()
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
        })
        chat.lines.forEach { draw(it, false) }
        if (chat.lines.isEmpty()) list.addView(starters(), ui.size(-1, -2))
        toEnd()
    }

    private fun starters(): View = ui.column().apply {
        tag = "starters"
        addView(ui.text("What can I do for you?", 24f, bold = true), ui.size(-1, top = 24, bottom = 16))
        for (s in listOf("Remind me to drink water in 30 minutes", "Make me a tip calculator app", "What's the weather tomorrow?", "Set an alarm for 7 and turn on the flashlight"))
            addView(ui.tap(ui.text(s).apply { background = ui.ripple(ui.glass(20)); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14)) }) { send(s) }, ui.size(-1, bottom = 8))
        ui.enter(this)
    }

    /** The round button speaks, sends or stops, depending on what makes sense now. */
    private fun face() {
        val (icon, says) = when { main.brain.busy -> R.drawable.i_stop to "Stop"; input.text.isBlank() && file == null -> R.drawable.i_mic to "Speak"; else -> R.drawable.i_send to "Send" }
        if (go.contentDescription == says) return
        go.contentDescription = says
        go.setImageResource(icon)
        go.scaleX = .8f; go.scaleY = .8f
        go.animate().scaleX(1f).scaleY(1f).setDuration(180)
    }
    private fun press() {
        if (main.brain.busy) main.brain.stop()
        else if (input.text.isBlank() && file == null) main.speak()
        else send(input.text.toString().trim().ifEmpty { "What is this?" })
    }

    fun draft(text: String) { input.setText(text); input.setSelection(input.text.length); input.requestFocus() }
    fun hold(uri: Uri?) {
        file = uri
        attached.visibility = if (uri == null) View.GONE else View.VISIBLE
        if (uri != null) attached.text = when (Media.kind(main, uri)) { "image" -> "Photo"; "video" -> "Video"; else -> "Sound" } + " attached  ✕"
        face()
    }
    private fun attach() {
        main.hideKeyboard()
        val more = if (main.allowed(android.Manifest.permission.READ_MEDIA_IMAGES)) emptyArray() else arrayOf<Pair<String, () -> Unit>>("Let Phonent look up my newest photo or video" to { main.allowMedia() })
        ui.sheet("Show me something", null, "Choose a photo, video or sound" to { main.pickFile() }, *more)
    }

    fun send(text: String) {
        if (main.brain.busy) return
        val sent = file
        note("me", (if (sent != null) attached.text.removeSuffix(" attached  ✕").toString() + " · " else "") + text)
        input.setText("")
        hold(null)
        begin()
        main.brain.ask(text, sent, main)
        face()
    }
    fun hear(pieces: List<ByteArray>) { begin(); main.brain.hear(pieces, main); face() }
    private fun begin() {
        streaming = null
        status("Thinking…")
        main.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun status(text: String) { state.text = text; if (state.visibility != View.VISIBLE) { state.visibility = View.VISIBLE; state.alpha = 0f; state.animate().alpha(1f).setDuration(180) } }
    fun finished() { state.visibility = View.GONE; streaming = null; chat.save(main); face(); title.text = chat.title.ifEmpty { "New chat" } }

    fun reply(text: String) {
        val now = streaming ?: Chat.Line("it", text).let { line -> chat.lines += line; line to (draw(line, true) as TextView) }.also { streaming = it }
        now.first.text = text
        now.second.text = text
        toEnd()
    }
    fun note(kind: String, text: String) {
        if (kind != "it") streaming = null
        if (kind == "me" && chat.title.isEmpty()) chat.title = text.take(48)
        val line = Chat.Line(kind, text)
        chat.lines += line
        draw(line, true)
        if (kind == "me") chat.save(main)
    }

    private fun draw(line: Chat.Line, fresh: Boolean): View {
        list.findViewWithTag<View>("starters")?.let(list::removeView)
        val v: View = when (line.kind) {
            "me", "it" -> ui.text(line.text, 16f, if (line.kind == "me") look.onAccent else look.text).apply {
                background = ui.glass(22, if (line.kind == "me") Glass.Kind.SOLID else Glass.Kind.PANE)
                setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
                setTextIsSelectable(true)
                maxWidth = main.resources.displayMetrics.widthPixels * 4 / 5
            }
            "app" -> ui.row(ui.button("Open ${MiniApps.title(line.text)}", true) { main.startActivity(MiniApps.intent(main, line.text)) }, ui.button("Add to home") { MiniApps.pin(main, line.text) }.apply { layoutParams = ui.size(-2, start = 8) })
            "web" -> ui.button("Open in browser") { main.go(Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com/?q=" + Uri.encode(line.text)))) }
            else -> ui.text((if (line.text.startsWith("Failed")) "✕  " else "✓  ") + line.text, 16f, look.accent, true).apply { setPadding(ui.dp(4), ui.dp(4), 0, ui.dp(4)) }
        }
        place(v, line.kind == "me", fresh)
        return v
    }
    private fun place(v: View, mine: Boolean, fresh: Boolean) {
        list.addView(v, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(8); gravity = if (mine) Gravity.END else Gravity.START })
        if (fresh) { v.alpha = 0f; v.translationY = ui.dp(12).toFloat(); v.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(Ui.EASE) }
        toEnd()
    }
    private fun toEnd() { scroll.post { scroll.smoothScrollTo(0, list.height) } }

    /** Buttons under the last line that go away once one is used. */
    fun choices(vararg options: Pair<String, () -> Unit>) {
        val box = ui.column()
        options.forEachIndexed { i, (name, action) -> box.addView(ui.button(name, i == 0) { list.removeView(box); action() }, ui.size(-2, bottom = 8)) }
        place(box, false, true)
    }
    fun askWeb(query: String, answer: (Boolean) -> Unit) {
        reply("I need the web for this. Search for “$query”?")
        streaming = null
        choices("Search" to { answer(true) }, "Always search on Wi-Fi" to { Web.mode(main, Web.Mode.ON); answer(true) }, "Not now" to { answer(false) })
    }
    fun askSend(person: People.Person, text: String, answer: (Boolean) -> Unit) {
        reply("Send this to ${person.name} (${person.number}) on WhatsApp?\n\n$text")
        streaming = null
        choices("Send message" to { answer(true) }, "Don't send" to { answer(false) })
    }
}
