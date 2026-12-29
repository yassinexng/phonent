package local.phonent

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

internal fun sensitiveClip(text: String) = ClipData.newPlainText("Phonent", text).apply {
    description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
}

/** Marks a message whose words came from another app, also after the chat was closed. */
private const val QUOTED = "quoted"

/** One conversation: the lines, what is happening now, and the box to write in. */
class ChatScreen(private val main: MainActivity, val chat: Chat) {
    private val ui = main.ui
    private val look = ui.look
    private fun on(s: Options.Switch) = Options.on(main, s)
    private val list = ui.column().apply { setPadding(0, ui.dp(8), 0, ui.dp(16)) }
    private val scroll = ui.scroll(list).apply { isFillViewport = true; setOnScrollChangeListener { _, _, _, _, _ -> follow() } }
    private val title = ui.tap(ui.plain(chat.title.ifEmpty { Words.say("New chat") }, 18f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL; minHeight = ui.dp(48) }) { about() }
    private val face = View(main).apply { background = ui.glass(12, Glass.Kind.SOLID) }
    private val state = ui.text("", 14f, look.soft)
    private val now = ui.row(face.apply { layoutParams = ui.size(16, 16, end = 10) }, state).apply { visibility = View.GONE; setPadding(ui.dp(4), 0, 0, ui.dp(8)) }
    private var pulse: ValueAnimator? = null
    private val input = ui.field("", "Ask or tell me to do something", 5).apply { minLines = 1; gravity = Gravity.CENTER_VERTICAL; background = ui.glass(26) }
    private val go = ui.round(R.drawable.i_mic, "Speak", 52, main = true) { press() }
    private val attached = ui.tap(ui.plain("", 14f, bold = true).apply { background = ui.glass(18); setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8)); visibility = View.GONE; maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }) { hold(null) }
    private val latest = ui.round(R.drawable.i_down, "Jump to latest", 48, main = true) { toEnd(true) }.apply { visibility = View.GONE }
    private var file: Uri? = null
    private var streaming: Pair<Chat.Line, TextView>? = null
    private var thought = ""
    private var steps = ""
    private var panel: Panel? = null
    private var buttons: View? = null
    private var retryOnPhone = false
    private var atEnd = true

    val view: View = ui.column().apply {
        setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(12))
        addView(ui.row(ui.round(R.drawable.i_back, "Back", plain = true) { main.goBack() }, title.apply { layoutParams = ui.size(0, weight = 1f, start = 8) },
            ui.round(R.drawable.i_search, "Search this chat", plain = true) { main.open { Screens.search(main, chat) } },
            ui.round(R.drawable.i_add, "New chat", plain = true) { if (!main.brain.busy) main.chat() }))
        addView(FrameLayout(main).apply {
            addView(scroll, FrameLayout.LayoutParams(-1, -1))
            addView(latest, FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = ui.dp(8) })
        }, ui.size(-1, 0, 1f))
        addView(now)
        addView(attached, ui.size(-2, bottom = 8))
        addView(ui.row().apply {
            gravity = Gravity.BOTTOM
            addView(ui.round(R.drawable.i_attach, "Attach a photo, video, sound or document", 52) { attach() })
            addView(input, ui.size(0, -2, 1f, start = 8, end = 8))
            addView(go)
        })
    }

    init {
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable) { if (e.isBlank()) quoted = false; face() }
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
        })
        redraw()
    }

    private fun redraw() {
        list.removeAllViews()
        buttons = null
        chat.lines.forEach { draw(it, false) }
        if (chat.lines.isEmpty()) list.addView(starters(), ui.size(-1, -2))
        offer()
        atEnd = true
        toEnd()
    }

    private fun starters(): View = ui.column().apply {
        tag = "starters"
        addView(ui.text("What can I do for you?", 24f, bold = true), ui.size(-1, top = 24, bottom = 16))
        val reminder = if (Reminders.warning(main) == null) "Remind me to drink water in 30 minutes" else null
        for (s in listOfNotNull(reminder, "Make me a tip calculator app", "What's the weather tomorrow?", "Write a one-page PDF about healthy sleep"))
            addView(ui.tap(ui.text(s).apply { background = ui.ripple(ui.glass(20)); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14)) }) { send(Words.say(s)) }, ui.size(-1, bottom = 8))
        ui.enter(this)
    }

    private fun about() {
        val used = Usage.chat(main, chat.id)
        ui.sheet("This chat", if (on(Options.tokens)) "$used tokens" else null,
            "Rename" to { ui.ask("Name this chat", chat.title, "Name") { if (it.isNotEmpty()) { chat.title = it; title.text = it; chat.save(main) } } },
            "Search this chat" to { main.open { Screens.search(main, chat) } })
    }

    /** The round button speaks, sends or stops, depending on what makes sense now. */
    private val working get() = main.brain.busy && main.asked === this
    fun face() {
        val (icon, says) = when { working -> R.drawable.i_stop to "Stop"; input.text.isBlank() && file == null -> R.drawable.i_mic to "Speak"; else -> R.drawable.i_send to "Send" }
        if (go.contentDescription == Words.say(says)) return
        go.contentDescription = Words.say(says)
        go.setImageResource(icon)
        go.scaleX = .8f; go.scaleY = .8f
        go.animate().scaleX(1f).scaleY(1f).setDuration(180)
    }
    private fun press() {
        if (working) { stopped = true; main.brain.stop() }
        else if (input.text.isBlank() && file == null) main.speak()
        else send(input.text.toString().trim().ifEmpty { Words.say(if (Media.kind(main, file!!) in listOf("image", "video", "audio")) "What is this?" else "Summarise this document") })
    }

    /** The text came from another app, so it is not taken as the person's own command. */
    var quoted = false
    fun draft(text: String) { input.setText(text); input.setSelection(input.text.length); input.requestFocus() }
    fun hold(uri: Uri?) {
        if (uri != file) Shared.discard(main, file)
        file = uri
        attached.visibility = if (uri == null) View.GONE else View.VISIBLE
        if (uri != null) attached.text = Words.say(when (Media.kind(main, uri)) { "image" -> "Photo"; "video" -> "Video"; "audio" -> "Sound"; else -> "Document" }) + "  ✕"
        face()
    }
    private fun attach() {
        main.hideKeyboard()
        val more = if (android.os.Build.VERSION.SDK_INT < 33 || main.allowed(android.Manifest.permission.READ_MEDIA_IMAGES)) emptyArray() else arrayOf<Pair<String, () -> Unit>>("Let Phonent look up my newest photo or video" to { main.allowMedia() })
        ui.sheet("Show me something", null, "Take a photo" to { main.takePhoto() }, "Choose from the gallery" to { main.pickMedia() }, "Choose a sound or document" to { main.pickFile() }, *more,
            dismissed = "You can still attach a photo or file directly in the chat.")
    }

    fun send(text: String) {
        if (main.brain.busy) {
            // Never lose what was typed or said, and never stop another chat's work by surprise.
            if (input.text.toString() != text) input.setText(text)
            return main.toast("I'm still working on something else. Try again in a moment.")
        }
        val sent = file
        val from = quoted
        file = null // The worker keeps the camera picture with this chat.
        hold(null)
        input.setText("")
        begin()
        note("me", text)
        if (from) chat.lines.last().mark = QUOTED
        main.brain.ask(text, sent, main, from)
        face()
    }
    fun hear(pieces: List<ByteArray>) { begin(); main.brain.hear(pieces, main); face() }
    private fun begin() {
        main.asked = this
        main.brain.chatId = chat.id
        streaming = null; thought = ""; steps = ""; panel = null
        clearOffer()
        atEnd = true
        status("Thinking…")
        main.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (on(Options.avatar) && ValueAnimator.areAnimatorsEnabled()) pulse = ValueAnimator.ofFloat(.7f, 1.1f).apply {
            duration = 520; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { (it.animatedValue as Float).let { v -> face.scaleX = v; face.scaleY = v; face.alpha = v.coerceAtMost(1f) } }
            start()
        } else face.visibility = View.GONE
    }

    fun status(text: String) { state.text = Words.say(text); if (now.visibility != View.VISIBLE) { now.visibility = View.VISIBLE; now.alpha = 0f; now.animate().alpha(1f).setDuration(180) } }
    private var stopped = false
    private var prompt: View? = null
    fun dismissQuestion(): Boolean {
        if (prompt == null || !main.brain.dismissQuestion()) return false
        prompt?.let(list::removeView); prompt = null
        return true
    }
    fun finished() {
        prompt?.let(list::removeView); prompt = null
        if (stopped) {
            stopped = false
            streaming = null
            reply("I stopped here; tell me what you'd like to try next.")
        }
        pulse?.cancel(); pulse = null
        now.visibility = View.GONE
        chat.lines.lastOrNull { it.kind == "it" || it.kind == "done" }?.takeIf { chat.lines.indexOf(it) > chat.lines.indexOfLast { l -> l.kind == "me" } }?.thought = told()
        streaming = null
        chat.save(main)
        face()
        title.text = chat.title.ifEmpty { Words.say("New chat") }
        if (retryOnPhone) {
            retryOnPhone = false
            val question = chat.lines.lastOrNull { it.kind == "me" }
            if (question != null) buttons = choices("Answer on this phone instead" to {
                if (!main.brain.busy) { begin(); main.brain.onPhone(question.text, main); face() }
            })
        } else offer()
        toEnd()
    }

    // Thinking and steps

    /** A closed line that opens to show how the answer came about. */
    private inner class Panel(text: String) {
        val words = ui.plain(text, 14f, look.soft).apply { visibility = View.GONE; setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(8)); setTextIsSelectable(true) }
        private val arrow = ui.icon(R.drawable.i_chevron, look.soft, 18)
        val view = ui.column(ui.tap(ui.row(ui.text("Thinking and steps", 14f, look.soft, true), arrow).apply { minimumHeight = ui.dp(48); setPadding(ui.dp(4), 0, ui.dp(4), 0) }) {
            val open = words.visibility == View.GONE
            words.visibility = if (open) View.VISIBLE else View.GONE
            arrow.animate().rotation(if (open) 90f else 0f).setDuration(180)
        }, words)
    }
    private fun told() = listOf(thought, steps).filter { it.isNotBlank() }.joinToString("\n\n")
    private fun explain() {
        if (!on(Options.thinking)) return
        val p = panel ?: Panel("").also { panel = it; place(it.view, false, true) }
        p.words.text = told().replace("**", "")
    }
    fun thinking(text: String) { thought = text; explain() }
    fun step(text: String) { steps += (if (steps.isEmpty()) "" else "\n") + "› " + text; explain() }

    fun reply(text: String) {
        prompt?.let(list::removeView); prompt = null
        val current = streaming ?: Chat.Line("it", text).let { line -> chat.lines += line; line to (draw(line, true) as TextView) }.also { streaming = it }
        val (line, bubble) = current
        if (line.text == text) return
        line.text = text
        // At most one redraw a frame, however fast the words come.
        if (bubble.tag == line) return
        bubble.tag = line
        bubble.postOnAnimation { bubble.tag = null; if (bubble.parent === list) { bubble.text = ui.answer(Words.say(line.text), writing = true); toEnd() } }
    }
    fun unsay() { streaming?.let { (line, view) -> chat.lines.remove(line); list.removeView(view) }; streaming = null }
    fun note(kind: String, text: String) {
        if (kind != "it") streaming = null
        if (kind == "me" && chat.title.isEmpty()) { chat.title = text.take(48); title.text = chat.title }
        val line = Chat.Line(kind, text)
        chat.lines += line
        draw(line, true)
        if (kind == "me") chat.save(main)
    }

    private fun draw(line: Chat.Line, fresh: Boolean): View {
        list.findViewWithTag<View>("starters")?.let(list::removeView)
        if (!fresh && line.thought.isNotEmpty() && on(Options.thinking)) place(Panel(line.thought.replace("**", "")).view, false, false)
        val v: View = when (line.kind) {
            "me", "it" -> ui.plain(if (line.kind == "it") ui.answer(Words.say(line.text)) else line.text, 16f, if (line.kind == "me") look.onAccent else look.text).apply {
                background = ui.glass(22, if (line.kind == "me") Glass.Kind.SOLID else Glass.Kind.PANE)
                setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                maxWidth = minOf(main.resources.displayMetrics.widthPixels * 4 / 5, ui.dp(560))
                if (line.kind == "it") setTextIsSelectable(true) else { ui.tap(this) { mine(line) } }
            }
            "app" -> ui.row(ui.button("Open") { main.startActivity(MiniApps.intent(main, line.text)) }, ui.button("Add to home") { MiniApps.pin(main, line.text) }.apply { layoutParams = ui.size(-2, start = 8) })
            "web" -> ui.button("Open in browser") { main.go(Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com/?q=" + Uri.encode(line.text)))) }
            "file" -> Screens.file(main, line.text)
            else -> ui.plain((if (line.text.startsWith("Failed")) "✕  " else "✓  ") + Words.say(line.text), 16f, look.accent, true).apply { setPadding(ui.dp(4), ui.dp(4), 0, ui.dp(4)) }
        }
        if (line.kind == "file") list.addView(v, LinearLayout.LayoutParams(minOf(main.resources.displayMetrics.widthPixels * 4 / 5, ui.dp(420)), -2).apply { topMargin = ui.dp(8); gravity = if (chat.lines.getOrNull(chat.lines.indexOf(line) - 1)?.kind == "me") Gravity.END else Gravity.START })
        else place(v, line.kind == "me", fresh)
        toEnd()
        return v
    }
    private fun place(v: View, mine: Boolean, fresh: Boolean) {
        list.addView(v, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(8); gravity = if (mine) Gravity.END else Gravity.START })
        if (fresh) { v.alpha = 0f; v.translationY = ui.dp(12).toFloat(); v.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(Ui.EASE) }
        toEnd()
    }

    // Scrolling: follow the answer, unless the person has scrolled up to read.

    private fun follow() {
        atEnd = list.height - scroll.height - scroll.scrollY < ui.dp(72)
        val show = !atEnd && chat.lines.isNotEmpty()
        if (show == (latest.visibility == View.VISIBLE)) return
        latest.visibility = if (show) View.VISIBLE else View.GONE
    }
    private fun toEnd(always: Boolean = false) { if (always || atEnd) scroll.post { scroll.smoothScrollTo(0, list.height) } }

    // Changing what was said

    private fun mine(line: Chat.Line) = ui.sheet("Your message", null, "Edit and send again" to {
        ui.ask("Edit your message", line.text, "", "Send") { if (it.isNotEmpty() && !main.brain.busy) { cut(chat.lines.indexOf(line)); if (line.mark == QUOTED) quoted = true; send(it) } }
    }, "Copy" to { copy(line.text) })
    private fun copy(text: String) = main.getSystemService(ClipboardManager::class.java).setPrimaryClip(sensitiveClip(text))
    /** Drops everything from this line on, on screen and for the model. */
    private fun cut(from: Int) {
        while (chat.lines.size > from) chat.lines.removeAt(from)
        main.brain.recall(chat.recent())
        redraw()
    }

    private fun clearOffer() { buttons?.let(list::removeView); buttons = null }
    /** Small buttons under the last answer. */
    private fun offer() {
        clearOffer()
        if (!on(Options.buttons) || main.brain.busy) return
        val asked = chat.lines.indexOfLast { it.kind == "me" }
        val line = chat.lines.lastOrNull()?.takeIf { it.kind == "it" && asked >= 0 } ?: return
        val question = chat.lines[asked].text
        // Asking again must not repeat an action or lose an attachment.
        val plain = chat.lines.drop(asked + 1).all { it.kind == "it" }
        val row = ui.row()
        fun small(view: View) = row.addView(view, ui.size(48, 48))
        fun face(s: String, says: String) = ui.tap(ui.plain(s, 18f).apply { gravity = Gravity.CENTER; alpha = if (line.mark.isEmpty() || line.mark == s) 1f else .4f; contentDescription = Words.say(says) }) { react(line, s) }
        small(face("👍", "Good answer")); small(face("👎", "Bad answer"))
        if (line.mark.isNotEmpty() && line.mark !in listOf("👍", "👎")) small(face(line.mark, "Your reaction"))
        small(ui.round(R.drawable.i_add, "Another reaction", 48, plain = true) { ui.sheet("React", null, *listOf("❤️", "😂", "😮", "🔥", "🙏").map { it to { react(line, it) } }.toTypedArray()) })
        if (plain) {
            small(ui.round(R.drawable.i_again, "Answer again", 48, plain = true) {
                chat.lines.removeAt(chat.lines.lastIndex); redraw(); begin(); face()
                main.brain.again(question, chat.recent().dropLast(if (chat.recent().lastOrNull()?.first == question) 1 else 0), main); face()
            })
            small(ui.round(R.drawable.i_star, "Improve this answer", 48, plain = true) { begin(); main.brain.improve(question, line.text, main); face() })
        }
        if (on(Options.tokens)) row.addView(ui.plain("${Usage.chat(main, chat.id)} tokens", 13f, look.soft), ui.size(-2, start = 8))
        buttons = row
        list.addView(row, ui.size(-2, top = 4))
    }
    private fun react(line: Chat.Line, mark: String) {
        line.mark = if (line.mark == mark) "" else mark
        chat.save(main)
        offer()
        if (line.mark == "👎") ui.ask("What should be different?", "", "For example: shorter answers") { if (it.isNotEmpty()) { Options.note(main, it); main.brain.relearn(); main.toast("I'll keep that in mind") } }
    }

    // Questions

    fun computerOffline() {
        reply(Computer.unavailable)
        retryOnPhone = true
    }

    /** Buttons under the last line that go away once one is used. */
    fun choices(vararg options: Pair<String, () -> Unit>): View {
        val box = ui.column()
        options.forEachIndexed { i, (name, action) -> box.addView(ui.button(name, i == 0) { list.removeView(box); action() }, ui.size(-2, bottom = 8)) }
        place(box, false, true)
        return box
    }
    fun confirm(question: String, yes: String, answer: (Boolean) -> Unit) {
        reply(question)
        streaming = null
        prompt = choices(yes to { answer(true) }, "Not now" to { answer(false) })
    }
    fun askWeb(query: String, answer: (Boolean) -> Unit) {
        reply("I need the web for this. Search for “$query”?")
        streaming = null
        prompt = choices("Search" to { answer(true) }, "Always search on Wi-Fi" to { Web.mode(main, Web.Mode.ON); answer(true) }, "Not now" to { answer(false) })
    }
    fun choose(people: List<People.Person>, answer: (People.Person?) -> Unit) {
        reply("Which one do you mean?")
        streaming = null
        prompt = choices(*people.map { p -> "${p.name} · ${p.number}" to { answer(p) } }.toTypedArray(), "None of them" to { answer(null) })
    }
    fun sendSwitch() {
        reply("Turn on Phonent once in the accessibility settings, and I press Send for you from then on.")
        streaming = null
        choices("Turn it on" to { main.go(Sender.settings()) })
    }
    fun askPlan(person: People.Person, text: String, at: Long, later: () -> Unit, no: () -> Unit, alone: () -> Unit) {
        reply("Send this to ${person.name} (${person.number}) on WhatsApp ${Reminders.say(at)} (${android.text.format.DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), 60_000)})?\n\n$text")
        streaming = null
        prompt = choices("Send by itself, approve now" to alone, "Ask me again then" to later, "Don't send" to no)
    }
    fun askSend(person: People.Person, text: String, answer: (Boolean) -> Unit) {
        reply("Send this to ${person.name} (${person.number}) on WhatsApp?\n\n$text")
        streaming = null
        prompt = choices("Send message" to { answer(true) }, "Don't send" to { answer(false) })
    }
}
