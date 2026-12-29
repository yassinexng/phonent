package local.phonent

import android.app.DatePickerDialog
import android.graphics.Bitmap
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/** Every page apart from the conversation. */
object Screens {
    private val work = Executors.newFixedThreadPool(3)

    /** Title bar with a back arrow, then the content. */
    internal fun page(m: MainActivity, title: String, content: LinearLayout) = m.ui.run {
        column().apply {
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(row(round(R.drawable.i_back, "Back", plain = true) { m.hideKeyboard(); m.goBack() }, text(title, 20f, bold = true).apply { layoutParams = size(0, weight = 1f, start = 8) }))
            addView(scroll(content.apply { setPadding(0, dp(12), 0, dp(24)) }), size(-1, 0, 1f))
            enter(content)
        }
    }

    // Home

    fun home(m: MainActivity): View = m.ui.run {
        val name = Memory.get(m, "name").substringBefore(' ')
        val body = column().apply { setPadding(0, dp(8), 0, dp(24)) }
        body.addView(row(text(if (name.isEmpty()) "Hi there" else "Hi, $name", 30f, bold = true).apply { layoutParams = size(0, weight = 1f); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, avatar(m, 48) { m.open { profile(m) } }))
        body.addView(grid(m), size(-1, top = 20))
        history(m, body, { Chat.list(m, 8) }) { recent(m, body, it) }
        enter(body)
        FrameLayout(m).apply {
            addView(scroll(body).apply { setPadding(dp(16), 0, dp(16), dp(96)) }, FrameLayout.LayoutParams(-1, -1))
            addView(bar(m), FrameLayout.LayoutParams(-1, dp(72), Gravity.BOTTOM).apply { setMargins(dp(16), 0, dp(16), dp(12)) })
            Guide.once(m, this, "home", "The four cards are what I remember for you. Tap + to type, or the microphone to talk.")
        }
    }

    private fun Ui.recent(m: MainActivity, body: LinearLayout, chats: List<Chat.Entry>) {
        if (chats.isEmpty()) {
            body.addView(heading("Try this"), size(-1, top = 28, bottom = 12))
            for ((s, i) in listOf("Turn on the flashlight" to R.drawable.i_star, "Remind me to stretch in 20 minutes" to R.drawable.i_bell, "Make me a water tracker app" to R.drawable.i_apps)) {
                if (i == R.drawable.i_bell && Reminders.warning(m) != null) continue
                body.addView(tap(row(icon(i), text(s).apply { layoutParams = size(0, weight = 1f, start = 12) }).apply { background = ripple(glass(20)); setPadding(dp(16), dp(16), dp(16), dp(16)) }) { m.chat(say = s) }, size(-1, bottom = 8))
            }
        } else {
            body.addView(row(heading("Pick up where you left off").apply { layoutParams = size(0, weight = 1f) }, tap(text("See all", 14f, look.soft, true).apply { gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(64) }) { m.open { chats(m) } }), size(-1, top = 20))
            body.addView(HorizontalScrollView(m).apply {
                isHorizontalScrollBarEnabled = false
                // Whole cards only: as many as fit side by side.
                val room = minOf(m.resources.configuration.screenWidthDp, MainActivity.WIDE) - 32
                val wide = if (room >= 560) (room - 30) / 4 else (room - 10) / 2
                addView(row().apply { gravity = Gravity.TOP; chats.forEach { c -> addView(ChatCard(m).bind(c), size(wide, 132, end = 10)) } })
            }, size(-1, top = 4))
        }
    }

    private fun Ui.avatar(m: MainActivity, s: Int, action: () -> Unit) = Memory.get(m, "name").let { n ->
        if (n.isEmpty()) round(R.drawable.i_person, "Profile", s) { action() }
        else tap(text(n.take(1).uppercase(), s * .42f, look.onAccent, true).apply { gravity = Gravity.CENTER; background = ripple(glass(s / 2, Glass.Kind.SOLID)); layoutParams = size(s, s); contentDescription = Words.say("Profile") }, action)
    }

    private fun Ui.bar(m: MainActivity) = FrameLayout(m).apply {
        background = glass(36, Glass.Kind.SHEET)
        addView(row(
            round(R.drawable.i_chat, "All chats", 56, plain = true) { m.open { chats(m) } }.apply { layoutParams = size(0, 56, 1f) },
            round(R.drawable.i_add, "New chat", 56, main = true) { m.chat() },
            round(R.drawable.i_mic, "Speak", 56, plain = true) { m.speak() }.apply { layoutParams = size(0, 56, 1f) },
        ), FrameLayout.LayoutParams(-1, -1))
    }

    /** Four things worth seeing: the next reminder, then what the person asked to remember, then the profile. */
    private fun Ui.grid(m: MainActivity): View {
        class Card(val icon: Int, val label: String, val text: String, val open: () -> Unit)
        val cards = mutableListOf<Card>()
        Reminders.all(m).firstOrNull { it.at > System.currentTimeMillis() }?.let { r -> cards += Card(R.drawable.i_bell, Reminders.say(r.at), r.text) { m.open { reminders(m) } } }
        Memory.facts(m).forEach { f -> cards += Card(R.drawable.i_star, "Remember", f) { m.open { memories(m) } } }
        for ((key, label) in listOf("job" to "You do", "city" to "You live in", "birthday" to "Birthday", "about" to "About you"))
            Memory.get(m, key).takeIf { it.isNotEmpty() }?.let { v -> cards += Card(R.drawable.i_person, label, v) { m.open { personal(m) } } }
        val empty = listOf(Card(R.drawable.i_star, "Remember", "Tell me something to keep") { m.chat(draft = Words.say("Remember that ")) }, Card(R.drawable.i_bell, "Remind", "Set a reminder") {
            Reminders.warning(m)?.let(m::toast) ?: m.chat(draft = Words.say("Remind me to ")) },
            Card(R.drawable.i_person, "Profile", "Tell me about you") { m.open { personal(m) } }, Card(R.drawable.i_apps, "Build", "Make a small app") { m.chat(draft = Words.say("Make me an app that ")) })
        val shown = (cards.take(4) + empty).take(4)
        return column().apply {
            val across = if (m.resources.configuration.screenWidthDp >= 600) 4 else 2
            shown.chunked(across).forEachIndexed { r, pair -> addView(row().apply { gravity = Gravity.TOP; pair.forEachIndexed { i, c ->
                addView(tap(card(icon(c.icon), View(m).apply { layoutParams = size(1, 0, 1f) }, text(c.label, 13f, look.soft), text(c.text, 16f, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.05f) },
                    tint = look.tints[r * 2 + i], radius = 26), c.open), size(0, 136, 1f, start = if (i == 0) 0 else 5, end = if (i == across - 1) 0 else 5, bottom = 10))
            } }) }
        }
    }

    private const val unreadable = "This chat can't be read"

    private class ChatCard(private val m: MainActivity) {
        private val title = m.ui.plain("", bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        private val detail = m.ui.plain("", 14f, m.ui.look.soft).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END; layoutParams = m.ui.size(-1, top = 6) }
        private val date = java.text.DateFormat.getDateInstance()
        private val view = m.ui.card(title, detail).apply { tag = this@ChatCard }

        fun bind(c: Chat.Entry, words: String = ""): View = m.ui.run {
            val label = c.title?.ifEmpty { Words.say("Chat") } ?: Words.say(unreadable)
            title.text = highlight(label, words)
            detail.text = c.snippet?.let { highlight(it, words) } ?: (if (c.title == null) Words.say("Delete") + " · " else "") + date.format(java.util.Date(c.date))
            view.setOnLongClickListener { remove(m, c); true }
            tap(view) {
                if (c.title == null) remove(m, c) else work.execute {
                    val chat = Chat.open(m, c.id)
                    m.runOnUiThread {
                        if (!view.isShown || !view.isAttachedToWindow || !view.hasWindowFocus()) return@runOnUiThread
                        if (chat == null) remove(m, c.copy(title = null)) else { m.hideKeyboard(); m.chat(chat) }
                    }
                }
            }
        }
    }

    private fun highlight(value: String, words: String): CharSequence {
        if (words.isEmpty()) return value
        val at = value.indexOf(words, ignoreCase = true)
        if (at < 0) return value
        return android.text.SpannableString(value).apply {
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, at + words.length, 0)
            setSpan(android.text.style.UnderlineSpan(), at, at + words.length, 0)
        }
    }

    private fun Ui.remove(m: MainActivity, c: Chat.Entry) = sheet(if (c.title == null) unreadable else "Delete this conversation?",
        c.title ?: java.text.DateFormat.getDateTimeInstance().format(java.util.Date(c.date)), "Delete" to {
            if (Chat.delete(m, c.id)) m.refresh() else m.toast("Couldn't delete this chat. Try again.")
        }, dismissed = MainActivity.UNCHANGED, decline = "Keep it")

    private fun history(m: MainActivity, view: View, read: () -> List<Chat.Entry>, show: (List<Chat.Entry>) -> Unit) = work.submit {
        val rows = try { read() } catch (_: java.io.IOException) { null }
        view.post {
            if (view.isAttachedToWindow) {
                if (rows == null) m.toast("Couldn't list chats. Try again.") else show(rows)
            }
        }
    }

    fun chats(m: MainActivity): View = historyPage(m, false)

    private fun historyPage(m: MainActivity, searching: Boolean): View = m.ui.run {
        val name = if (searching) "Search all chats" else "Conversations"
        val box = if (searching) field("", name) else null
        val status = text("", color = look.soft).apply { visibility = View.GONE }
        // Only one of these two shows: how to start, or how to delete.
        val begin = button("New chat", true) { m.chat() }.apply { visibility = View.GONE }
        val hint = text("Touch and hold a conversation to delete it.", 14f, look.soft).apply { visibility = View.GONE }
        val list = android.widget.ListView(m).apply {
            divider = android.graphics.drawable.ColorDrawable(0); dividerHeight = dp(8)
            selector = android.graphics.drawable.ColorDrawable(0)
            setPadding(0, 0, 0, dp(24)); clipToPadding = false
            setItemsCanFocus(true)
        }
        var rows = emptyList<Chat.Entry>()
        val cards = object : android.widget.BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(position: Int) = rows[position]
            override fun getItemId(position: Int) = rows[position].id
            override fun getView(position: Int, recycled: View?, parent: android.view.ViewGroup): View =
                ((recycled?.tag as? ChatCard) ?: ChatCard(m)).bind(rows[position], box?.text?.toString()?.trim().orEmpty())
        }
        list.adapter = cards
        var job: java.util.concurrent.Future<*>? = null
        var turn = 0
        fun load(words: String) {
            val mine = ++turn
            job?.cancel(true)
            status.visibility = View.GONE
            rows = emptyList(); cards.notifyDataSetChanged()
            if (searching && words.isEmpty()) return
            job = history(m, list, { if (searching) Chat.search(m, words) else Chat.list(m) }) { result ->
                if (turn != mine) return@history
                rows = result; cards.notifyDataSetChanged()
                if (!searching) { begin.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE; hint.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE }
                if (rows.isEmpty()) {
                    status.text = Words.say(if (searching) "Nothing found" else "Your conversations will appear here.")
                    status.visibility = View.VISIBLE
                }
            }
        }
        if (box == null) load("") else box.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable) = load(e.toString().trim())
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
        })
        list.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { job?.cancel(true) }
        })
        column().apply {
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(row(round(R.drawable.i_back, "Back", plain = true) { m.hideKeyboard(); m.goBack() }, text(name, 20f, bold = true).apply { layoutParams = size(0, weight = 1f, start = 8) }))
            addView(box ?: item(R.drawable.i_search, "Search all chats") { m.open { search(m, null) } }, size(-1, top = 12, bottom = 8))
            addView(status)
            addView(begin, size(-1, top = 16))
            addView(list, size(-1, 0, 1f))
            addView(hint, size(-1, top = 8, bottom = 8))
        }
    }

    /** Finds words in one chat, or in all of them. */
    fun search(m: MainActivity, only: Chat?): View = m.ui.run {
        if (only == null) return historyPage(m, true)
        val list = column()
        val found = column()
        val box = field("", "Search this chat")
        list.addView(box, size(-1, bottom = 12)); list.addView(found)
        var turn = 0
        fun look(words: String) {
            val mine = ++turn
            work.execute {
                val hits = if (words.length < 2) emptyList() else only.lines.filter { it.kind in listOf("me", "it", "done") && it.text.contains(words, true) }.take(40)
                m.runOnUiThread {
                    if (mine != turn) return@runOnUiThread
                    found.removeAllViews()
                    if (words.length >= 2 && hits.isEmpty()) found.addView(text("Nothing found", color = look.soft))
                    hits.forEach { l ->
                        val at = l.text.indexOf(words, ignoreCase = true)
                        val from = (at - 40).coerceAtLeast(0)
                        val part = highlight((if (from > 0) "…" else "") + l.text.substring(from, minOf(l.text.length, at + maxOf(120, words.length))), words)
                        found.addView(tap(card(plain(only.title, 13f, look.soft), plain(part), radius = 20)) { m.hideKeyboard(); m.goBack() }, size(-1, bottom = 8))
                    }
                }
            }
        }
        box.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable) = look(e.toString().trim())
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
        })
        page(m, "Search this chat", list)
    }

    /** A file inside a chat, with a preview where the phone can draw one. */
    fun file(m: MainActivity, name: String): View = m.ui.run {
        val f = Shared.file(m, name)
        val mime = Documents.mime(name)
        val box = column().apply { background = glass(22); setPadding(dp(8), dp(8), dp(8), dp(4)); clipToOutline = true }
        if (!f.exists()) return@run box.apply { addView(text("This file is no longer here", 14f, look.soft)) }
        when {
            mime.startsWith("image/") -> box.addView(tap(rounded(ImageView(m).apply {
                adjustViewBounds = true; maxHeight = dp(320); contentDescription = Shared.title(name)
                work.execute { runCatching { android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(f)) { d, i, _ -> d.setTargetSampleSize((maxOf(i.size.width, i.size.height) / 1200).coerceAtLeast(1)) } }.onSuccess { b -> m.runOnUiThread { setImageBitmap(b) } } }
            }, 16)) { m.go(Shared.open(m, name)) }, LinearLayout.LayoutParams(-1, -2))
            mime == "application/pdf" -> box.addView(PdfPages(m, Shared.uri(m, name), look.text, look.soft, m.resources.getFont(R.font.inter_semibold)).apply { onOpen = { m.go(Shared.open(m, name)) } }, LinearLayout.LayoutParams(-1, dp(420)))
        }
        box.addView(row(icon(R.drawable.i_file, look.soft, 20), plain(Shared.title(name), 14f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; layoutParams = size(0, weight = 1f, start = 8) },
            tap(text("Open", 14f, bold = true).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(10), 0, dp(10), 0) }) { m.go(Shared.open(m, name)) },
            tap(text("More", 14f, bold = true).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(10), 0, dp(10), 0) }) {
                sheet(Shared.title(name), null, "Share" to { m.go(Shared.share(m, name)) }, "Save to Downloads" to {
                    m.toast(if (runCatching { Shared.download(m, name) }.isSuccess) "Saved to Downloads" else "I couldn't save the file; check free space and try again from the chat.")
                }, dismissed = "The file is still in the chat; you can save or share it later.")
            }).apply { setPadding(dp(8), 0, 0, 0) })
        box
    }

    // Profile

    fun profile(m: MainActivity): View = m.ui.run {
        val name = Memory.get(m, "name")
        val list = column(row(avatar(m, 64) { m.open { personal(m) } }, column(text(name.ifEmpty { "Your profile" }, 20f, bold = true), text(Memory.get(m, "job").ifEmpty { "Tell me about you" }, 14f, look.soft)).apply { layoutParams = size(0, weight = 1f, start = 16) }))
        fun group(vararg items: View) = list.addView(rounded(column(*items).apply { background = glass(24) }, 24), size(-1, top = 16))
        group(
            item(R.drawable.i_person, "Personal data") { m.open { personal(m) } },
            item(R.drawable.i_star, "What I remember", Memory.facts(m).size.toString()) { m.open { memories(m) } },
            item(R.drawable.i_bell, "Reminders", Reminders.all(m).size.toString()) { m.open { reminders(m) } },
        )
        group(
            item(R.drawable.i_theme, "App theme", Look.themes[look.theme].first) { m.open { looks(m) } },
            item(R.drawable.i_image, "Wallpapers") { m.open { wallpapers(m) } },
            item(R.drawable.i_home, "Home screen widgets") { sheet("Add a widget", null, *listOf("Clock" to ClockWidget::class.java, "Tasks" to TasksWidget::class.java, "Music" to MusicWidget::class.java, "System" to SystemWidget::class.java)
                .filter { Build.VERSION.SDK_INT >= 31 || it.second != MusicWidget::class.java }.map { (name, kind) ->
                name to { android.appwidget.AppWidgetManager.getInstance(m).requestPinAppWidget(android.content.ComponentName(m, kind), null, null); Unit }
            }.toTypedArray()) },
            item(R.drawable.i_apps, "My apps", MiniApps.list(m).size.toString()) { m.open { apps(m) } },
        )
        group(
            item(R.drawable.i_settings, "Settings") { m.open { Settings.page(m) } },
            item(R.drawable.i_search, "Web search", Web.mode(m).label) { sheet("Web search", Settings.SEARCH, *Web.Mode.entries.map { w -> (if (w == Web.mode(m)) "✓  " else "") + w.about to { Web.mode(m, w); m.refresh() } }.toTypedArray()) },
            item(R.drawable.i_chat, "WhatsApp sending", if (Sender.ready) "On" else "Off") { m.go(Sender.settings()) },
        )
        page(m, "Profile", list)
    }

    fun personal(m: MainActivity): View = m.ui.run {
        val inputs = mutableMapOf<String, EditText>()
        val form = column()
        for ((key, label, _) in Memory.fields) {
            form.addView(text(label, 14f, look.soft), size(-1, bottom = 6))
            val f = field(Memory.get(m, key), "", if (key == "about") 5 else 1)
            f.contentDescription = Words.say(label)
            if (key == "birthday") { f.isFocusable = false; f.setOnClickListener {
                val d = runCatching { LocalDate.parse(f.text, DAY) }.getOrDefault(LocalDate.of(2000, 1, 1))
                m.showSheet(DatePickerDialog(m, { _, y, mo, da -> f.setText(LocalDate.of(y, mo + 1, da).format(DAY)) }, d.year, d.monthValue - 1, d.dayOfMonth))
            } }
            inputs[key] = f
            form.addView(f, size(-1, bottom = 16))
        }
        form.addView(button("Save", true) {
            Memory.set(m, inputs.mapValues { it.value.text.toString() })
            m.brain.relearn()
            m.toast("Saved. I'll keep it in mind")
            m.goBack()
        }, size(-1, top = 4))
        form.addView(text("This stays on your phone.", 14f, look.soft).apply { gravity = Gravity.CENTER }, size(-1, top = 12))
        page(m, "Personal data", form)
    }
    private val DAY = DateTimeFormatter.ofPattern("d MMMM yyyy")

    fun memories(m: MainActivity): View = m.ui.run {
        val list = column(text("Say “remember that…” in a chat, or add it here. Tap one to change it.", 16f, look.soft), button("Add something", true) { ask("What should I remember?", "", "My sister's birthday is in May") { if (it.isNotEmpty()) { Memory.add(m, it); m.brain.relearn(); m.refresh() } } }.apply { layoutParams = size(-1, top = 16, bottom = 16) })
        Memory.facts(m).forEach { f -> list.addView(tap(card(text(f), radius = 20)) {
            sheet("Memory", f, "Change" to { ask("Change this", f, "") { Memory.replace(m, f, it); m.brain.relearn(); m.refresh() } }, "Forget it" to { Memory.remove(m, f); m.brain.relearn(); m.refresh() })
        }, size(-1, bottom = 8)) }
        page(m, "What I remember", list)
    }

    fun reminders(m: MainActivity): View = m.ui.run {
        val list = column()
        if (Build.VERSION.SDK_INT >= 33 && !m.allowed(android.Manifest.permission.POST_NOTIFICATIONS)) list.addView(button("Allow notifications", true) { m.allowNotifications() }, size(-1, bottom = 16))
        val warning = Reminders.warning(m)
        if (warning != null) list.addView(text(warning), size(-1, bottom = 16))
        val all = Reminders.all(m)
        if (all.isEmpty() && warning == null) list.addView(text("No reminders yet. Try “remind me to call home at 6”.", color = look.soft))
        all.forEach { r -> list.addView(tap(card(text(r.text, bold = true), text(Reminders.say(r.at), 14f, look.soft), radius = 20)) { sheet(r.text, Reminders.say(r.at), "Delete this reminder" to { Reminders.cancel(m, r.id); m.refresh() }, dismissed = MainActivity.UNCHANGED, decline = "Keep it") }, size(-1, bottom = 8)) }
        page(m, "Reminders", list)
    }

    fun apps(m: MainActivity): View = m.ui.run {
        val list = column()
        val all = MiniApps.list(m)
        if (all.isEmpty()) list.addView(text("Apps you ask me to build will appear here.", color = look.soft))
        all.forEach { id -> list.addView(rounded(column(item(R.drawable.i_apps, MiniApps.title(id)) {
            sheet(MiniApps.title(id), null, "Open" to { m.startActivity(MiniApps.intent(m, id)) }, "Add to home screen" to { MiniApps.pin(m, id) }, "Change it" to { m.chat(draft = Words.say("Change my ${MiniApps.title(id)} app: ")) }, "Delete" to { work.execute { ActionLog(m).track("delete_app", ActionLog.Source.SCREEN, target = id) { MiniApps.delete(m, id) }; m.runOnUiThread { m.refresh() } } })
        }).apply { background = glass(20) }, 20), size(-1, bottom = 8)) }
        list.addView(button("Build a new one", true) { m.chat(draft = Words.say("Make me an app that ")) }, size(-1, top = 12))
        page(m, "My apps", list)
    }

    // Themes and wallpapers

    fun looks(m: MainActivity): View = m.ui.run {
        val p = Look.prefs(m)
        val list = column(row(button("Dark", !look.light) { p.edit().putBoolean("light", false).apply(); m.restyle() }.apply { layoutParams = size(0, weight = 1f, end = 4) }, button("Light", look.light) { p.edit().putBoolean("light", true).apply(); m.restyle() }.apply { layoutParams = size(0, weight = 1f, start = 4) }))
        Look.themes.forEachIndexed { i, (name, hue) ->
            if (Build.VERSION.SDK_INT < 31 && hue == null) return@forEachIndexed
            val h = hue ?: 0f
            val dot = View(m).apply { background = Glass(look, 16 * density, density, Glass.Kind.PANE, Tone.HSLToColor(floatArrayOf(h, if (i == 0 || hue == null) 0f else .55f, .62f))) }
            list.addView(tap(row().apply {
                isBaselineAligned = false
                addView(dot, size(32, 32))
                val label = text(name, bold = i == look.theme)
                val words = if (i == look.theme) pair(label, text("✓", 18f, look.accent, true)) else label
                addView(words, size(0, weight = 1f, start = 16))
                background = ripple(glass(20, if (i == look.theme) Glass.Kind.PANE else Glass.Kind.PANE)); setPadding(dp(16), dp(14), dp(16), dp(14))
            }) { p.edit().putInt("theme", i).apply(); m.restyle() }, size(-1, top = 8))
        }
        list.addView(text("This changes only the app. Your wallpaper stays as it is.", 14f, look.soft), size(-1, top = 16))
        page(m, "App theme", list)
    }

    const val WALLPAPER_PHOTO = 7

    fun photo(m: MainActivity, uri: android.net.Uri) = showPreview(m, Vibe.Photo(uri))

    fun wallpapers(m: MainActivity): View = m.ui.run {
        val list = column()
        list.addView(button("Choose your own photo", true) { m.pickMedia(wallpaper = true) }, size(-1))
        val width = ((minOf(m.resources.displayMetrics.widthPixels, dp(MainActivity.WIDE)) - dp(56)) / 4).coerceAtLeast(1)
        for ((light, title) in listOf(false to "Dark", true to "Light")) {
            list.addView(heading(title), size(-1, top = 16, bottom = 12))
            list.addView(row().apply {
                Vibe.all.filter { it.light == light }.forEachIndexed { i, choice ->
                    val tile = picture(m, choice, 18)
                    addView(tap(tile) { showPreview(m, choice) }, size(0, weight = 1f, start = if (i == 0) 0 else 8).apply { height = width * 2 })
                    work.execute {
                        val b = Vibe.render(m, choice, width, width * 2)
                        m.runOnUiThread { tile.setImageBitmap(b) }
                    }
                }
            }, size(-1))
        }
        page(m, "Wallpapers", list)
    }

    private fun Ui.picture(m: MainActivity, choice: Vibe.Choice, radius: Int) = rounded(ImageView(m).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = glass(radius)
        contentDescription = Words.say(choice.name)
    }, radius)

    private fun showPreview(m: MainActivity, choice: Vibe.Choice) = m.ui.run {
        val w = ((minOf(m.resources.displayMetrics.widthPixels, dp(MainActivity.WIDE)) - dp(44)) / 2).coerceAtLeast(1)
        work.execute {
            val b = runCatching { Vibe.render(m, choice, w, w * 2) }.getOrNull()
            val light = b != null && Vibe.bright(b)
            m.runOnUiThread {
                if (m.isDestroyed || m.isFinishing) return@runOnUiThread
                if (b == null) m.toast("Couldn't open this picture. Try another one.")
                else m.open { preview(m, choice, b, light) }
            }
        }
    }

    /** Shows the picture as a lock screen and as a home screen before anything is changed. */
    private fun preview(m: MainActivity, choice: Vibe.Choice, bitmap: Bitmap, light: Boolean): View = m.ui.run {
        val w = (minOf(m.resources.displayMetrics.widthPixels, dp(MainActivity.WIDE)) - dp(44)) / 2
        val ink = if (light) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        fun phone(name: String, over: View) = column(FrameLayout(m).apply {
            addView(picture(m, choice, 26).apply { setImageBitmap(bitmap) }, FrameLayout.LayoutParams(-1, -1))
            addView(over, FrameLayout.LayoutParams(-1, -1))
        }.apply { layoutParams = LinearLayout.LayoutParams(w, w * 2) }, text(name, 14f, look.soft).apply { gravity = Gravity.CENTER; layoutParams = size(-1, top = 8) })
        val clock = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH\nmm"))
        val lock = column(text(clock, 46f, ink, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, .92f) }, text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEE, d MMM")), 12f, ink).apply { gravity = Gravity.CENTER }).apply { setPadding(0, dp(48), 0, 0) }
        fun icons(n: Int) = row().apply { repeat(n) { addView(View(m).apply { background = Glass(look, 9 * density, density, Glass.Kind.PANE, ink) }, LinearLayout.LayoutParams(0, dp(28), 1f).apply { setMargins(dp(5), dp(6), dp(5), dp(6)) }) } }
        val home = column(text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEE, d MMM")), 13f, ink, true), icons(4), icons(4), icons(4), View(m).apply { layoutParams = size(1, 0, 1f) }, icons(4)).apply { setPadding(dp(12), dp(32), dp(12), dp(16)) }
        val body = column(row(phone("Lock screen", lock), phone("Home screen", home).apply { layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) } }))
        fun set(name: String, screens: Int, main: Boolean = false) = body.addView(button(name, main) {
            work.execute { val ok = runCatching { Vibe.apply(m.applicationContext, choice, screens) }.isSuccess; m.runOnUiThread { m.toast(if (ok) "Wallpaper changed" else "That didn't work. Try another one") } }
        }, size(-1, top = 8))
        body.addView(View(m), size(1, 12))
        set("Set on both", Vibe.HOME or Vibe.LOCK, true)
        set("Home screen only", Vibe.HOME)
        set("Lock screen only", Vibe.LOCK)
        body.addView(button("3D motion") { sheet("3D motion", "This opens Pixel's own wallpaper screen with this picture. Tap the effects button there, choose the 3D effect, then set it.", "Open it" to {
            work.execute {
                val intent = runCatching { Vibe.nativeScreen(m, choice) }.getOrNull()
                m.runOnUiThread { if (intent == null) m.toast("This phone doesn't offer it") else m.go(intent) }
            }
        }, dismissed = MainActivity.UNCHANGED, decline = "Not now") }, size(-1, top = 8))
        page(m, choice.name, body)
    }
}

/** Short tips, each shown once. */
object Guide {
    fun once(m: MainActivity, on: FrameLayout, key: String, words: String) {
        val p = Look.prefs(m)
        val seen = p.getStringSet("seen", emptySet())!!
        if (key in seen) return
        val ui = m.ui
        lateinit var tip: View
        tip = ui.row(ui.text(words).apply { layoutParams = ui.size(0, weight = 1f, end = 12) }, ui.button("Got it", true) {
            p.edit().putStringSet("seen", p.getStringSet("seen", emptySet())!! + key).apply()
            tip.animate().alpha(0f).translationY(ui.dp(20).toFloat()).setDuration(160).withEndAction { on.removeView(tip) }
        }).apply { background = ui.glass(24, Glass.Kind.SHEET); setPadding(ui.dp(16), ui.dp(12), ui.dp(12), ui.dp(12)); isClickable = true }
        on.addView(tip, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(ui.dp(16), 0, ui.dp(16), ui.dp(100)) })
        tip.alpha = 0f; tip.translationY = ui.dp(24).toFloat()
        tip.animate().alpha(1f).translationY(0f).setStartDelay(500).setDuration(240)
    }
}

/** Five short steps on the first launch, and again from Settings. It opens where it was left. */
object Welcome {
    private const val LAST = 4
    private const val MODEL_PAGE = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm"
    private class Page(val icon: Int, val title: String, val words: String)
    private val pages = listOf(
        Page(R.drawable.i_chat, "Meet Phonent", "An assistant that lives on your phone, not in the cloud. Tell it what to do and it does it."),
        Page(R.drawable.i_star, "Try it now", "Sums work right away, without a model or internet. Change this one if you like."),
        Page(R.drawable.i_person, "You stay in charge", "Your chats stay here. It asks before it searches the web or sends a message, and you can change that."),
        Page(R.drawable.i_file, "The model", "The model is a file that answers open questions on this phone, without internet."),
        Page(R.drawable.i_apps, "Use your computer too", "This is optional. A larger model on your computer can answer instead of the one on this phone."),
    )
    private var sum = "24 × 17"
    private var said = ""
    private var asked = false

    fun at(m: MainActivity) = Look.prefs(m).getInt("guide", 0).coerceIn(0, LAST)

    fun page(m: MainActivity, n: Int): View = m.ui.run {
        Look.prefs(m).edit().putInt("guide", n).apply()
        val p = pages[n]
        val words = column(text(p.title, 30f, bold = true), text(p.words, 17f, look.soft).apply { layoutParams = size(-1, top = 12) })
        when (n) { 0 -> examples(words); 1 -> attempt(m, words); 2 -> permissions(m, words); 3 -> model(m, words); else -> computer(m, words) }
        enter(words)
        val screen = m.resources.configuration
        val large = screen.fontScale >= 1.5f
        val short = screen.screenHeightDp < 560
        // The picture is only there when the words leave room for it. Lying down it stands beside them.
        val beside = short && !large && screen.screenWidthDp >= 560
        val read = scroll(if (large || short) words else column().apply { addView(art(m, n), size(-1, 0, 1f)); addView(words) }).apply { isFillViewport = true }
        val dots = row().apply {
            gravity = Gravity.CENTER; contentDescription = Words.say("Page ${n + 1} of ${pages.size}")
            repeat(pages.size) { i -> addView(View(m).apply { background = glass(4, if (i == n) Glass.Kind.SOLID else Glass.Kind.PANE) }, size(if (i == n) 24 else 8, 8, start = 3, end = 3)) }
        }
        val next = button(if (n == LAST) "Start" else "Next", true) { m.hideKeyboard(); if (n == LAST) start(m) else m.open { page(m, n + 1) } }.apply { minHeight = dp(52) }
        column().apply {
            tag = Welcome
            setPadding(dp(24), dp(16), dp(24), dp(20))
            if (beside) addView(row(art(m, n).apply { layoutParams = size(0, -1, 1f) }, read.apply { layoutParams = size(0, -1, 1.5f, start = 16) }), size(-1, 0, 1f))
            else addView(read, size(-1, 0, 1f))
            addView(dots, size(-1, top = 12, bottom = 12))
            if (n == LAST) { addView(next, size(-1)); return@apply }
            val skip = tap(text("Skip", 16f, look.soft, true).apply { gravity = Gravity.CENTER; minHeight = dp(52); minWidth = dp(72) }) { m.hideKeyboard(); m.open { page(m, LAST) } }
            // Large words don't fit side by side on a narrow phone.
            if (large && screen.screenWidthDp < 400) { addView(next, size(-1)); addView(skip, size(-1, top = 4)) }
            else addView(row(skip, next.apply { layoutParams = size(0, weight = 1f, start = 12) }), size(-1))
        }
    }

    private fun start(m: MainActivity) {
        Look.prefs(m).edit().putBoolean("welcomed", true).remove("guide").apply()
        said = ""
        m.home()
        // Whoever skipped the page about permissions is asked here, once.
        if (!asked) m.allowNotifications()
    }

    private fun Ui.art(m: MainActivity, n: Int) = FrameLayout(m).apply {
        minimumHeight = dp(176)
        addView(View(m).apply { background = glass(80, tint = look.tints[n % 4]) }, FrameLayout.LayoutParams(dp(160), dp(160), Gravity.CENTER))
        addView(View(m).apply { background = glass(28, tint = look.tints[(n + 1) % 4]); rotation = 14f; translationX = dp(62).toFloat(); translationY = dp(-48).toFloat() }, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
        addView(View(m).apply { background = glass(24); rotation = -10f; translationX = dp(-66).toFloat(); translationY = dp(50).toFloat() }, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        addView(icon(pages[n].icon, size = 64), FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
        for (i in 0 until childCount) getChildAt(i).apply { scaleX = .6f; scaleY = .6f; alpha = 0f; animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(80L * i).setDuration(300).setInterpolator(Ui.EASE) }
    }

    private fun Ui.examples(words: LinearLayout) = listOf("“Set an alarm for 7”", "“Open Spotify and turn the volume down”").forEach {
        words.addView(text(it).apply { background = glass(18); setPadding(dp(16), dp(12), dp(16), dp(12)) }, size(-2, top = 12))
    }

    /** The same sums as in a chat, so nothing here is only for show. */
    private fun Ui.attempt(m: MainActivity, words: LinearLayout) {
        val box = field(sum, "24 × 17")
        val answer = plain(said, 20f, bold = true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        words.addView(box, size(-1, top = 16))
        words.addView(button("Work it out") {
            sum = box.text.toString()
            val locale = java.util.Locale.getDefault().takeIf { it.language == Words.language } ?: java.util.Locale.forLanguageTag(Words.language)
            said = Exact.answer(sum, java.time.LocalDateTime.now(), locale)?.text ?: Words.say("Type a sum, such as 24 × 17.")
            answer.text = said
            m.hideKeyboard()
        }, size(-1, top = 8))
        words.addView(answer, size(-1, top = 12))
    }

    private fun Ui.permissions(m: MainActivity, words: LinearLayout) {
        for ((i, s) in listOf(R.drawable.i_bell to "Notifications, so your reminders can reach you.", R.drawable.i_mic to "The microphone, when you tap it to speak.", R.drawable.i_person to "Your contacts, when you name someone to call or write to."))
            words.addView(row(icon(i), text(s).apply { layoutParams = size(0, weight = 1f, start = 12) }), size(-1, top = 12))
        if (m.allowed(android.Manifest.permission.POST_NOTIFICATIONS)) words.addView(text("Notifications are on."), size(-1, top = 16))
        else words.addView(button("Allow notifications") { asked = true; m.allowNotifications() }, size(-1, top = 16))
    }

    private fun Ui.model(m: MainActivity, words: LinearLayout) {
        val file = Options.model(m)
        if (file.exists()) {
            words.addView(text("It's on this phone and ready:"), size(-1, top = 16))
            words.addView(text("${file.name.removeSuffix(".litertlm")} · ${"%.1f GB".format(file.length() / 1e9)}", bold = true), size(-1, top = 4))
            return
        }
        words.addView(text("There is none on this phone yet. The one we tested is a 2.5 GB download. Sums, timers, alarms and reminders work without it."), size(-1, top = 12))
        words.addView(button("Open the download page") { m.go(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(MODEL_PAGE))) }, size(-1, top = 16))
        words.addView(button("Choose a model file") { m.pickModel() }, size(-1, top = 8))
    }

    private fun Ui.computer(m: MainActivity, words: LinearLayout) {
        if (Options.useApi(m) && Computer.accepts(Api.load(m).base)) { words.addView(text("Connected to your computer", bold = true), size(-1, top = 16)); return }
        words.addView(text("Phonent for PC is free, for Linux and Windows. You find it where you found this app."), size(-1, top = 12))
        Settings.steps.forEach { words.addView(text(it), size(-1, top = 12)) }
    }
}
