package local.phonent

import android.graphics.Canvas
import android.graphics.Paint
import android.text.InputType
import android.view.Gravity
import android.view.View
import java.util.concurrent.Executors

/** Models, replies, usage and connections. */
object Settings {
    private val work = Executors.newSingleThreadExecutor()
    private fun Ui.group(list: android.widget.LinearLayout, name: String?, vararg items: View) {
        name?.let { list.addView(text(it, 14f, look.soft, true), size(-1, top = 20, bottom = 8)) }
        list.addView(rounded(column(*items).apply { background = glass(24) }, 24), size(-1))
    }

    fun page(m: MainActivity): View = m.ui.run {
        val list = column()
        val api = Options.useApi(m)
        fun changed() { m.brain.relearn(); m.refresh() }
        group(list, "Model",
            item(R.drawable.i_star, "Answers come from", if (api) "Connected service" else "This phone") {
                sheet("Answers come from", "The phone's model is private and works offline. A connected service gets your messages and may cost money.",
                    "This phone" to { Options.useApi(m, false); m.brain.switched(); m.refresh() },
                    "Connected service" to { if (Api.load(m).ready) { Options.useApi(m, true); m.brain.switched(); m.refresh() } else m.open { connection(m) } })
            },
            item(R.drawable.i_file, "Model on this phone", Options.model(m).let { if (it.exists()) it.name.removeSuffix(".litertlm") else "Not set up" }) { m.open { models(m) } },
            item(R.drawable.i_apps, "Your computer") { m.open { computer(m) } },
            item(R.drawable.i_send, "API connection", Api.load(m).model.ifEmpty { "Not set up" }) { m.open { connection(m) } },
            item(R.drawable.i_info, "Usage and limits") { m.open { usage(m) } },
            item(R.drawable.i_apps, "MCP servers", runCatching { Mcp.servers(m).size }.getOrDefault(0).toString()) { m.open { servers(m) } })
        fun pick(icon: Int, o: Options.Choice, after: () -> Unit) = item(icon, o.name, o.values[Options.get(m, o)]) {
            sheet(o.name, null, *o.values.mapIndexed { i, v -> v to { Options.set(m, o, i); after() } }.toTypedArray())
        }
        group(list, "Control",
            item(R.drawable.i_info, "Privacy") { m.open { privacy(m) } },
            item(R.drawable.i_settings, Options.appLock.name, if (Options.on(m, Options.appLock)) "On" else "Off") {
                m.authenticate("App lock") { ok -> if (ok) {
                    Options.flip(m, Options.appLock)
                    m.secure()
                    TasksWidget.refresh(m)
                    Reminders.refreshPrivacy(m)
                    m.refresh()
                } }
            },
            item(R.drawable.i_settings, "What Phonent may do") { m.open { access(m) } },
            item(R.drawable.i_again, "What Phonent did") { m.open { history(m) } },
            item(R.drawable.i_file, "Backup") { m.open { backup(m) } })
        group(list, "Replies", pick(R.drawable.i_chat, Options.tone, ::changed), pick(R.drawable.i_edit, Options.length, ::changed), pick(R.drawable.i_star, Options.creativity, ::changed),
            pick(R.drawable.i_info, Options.language) { m.restyle("settings") })
        group(list, "Features", *Options.switches.map { s -> toggle(m, s) }.toTypedArray())
        group(list, "Help", item(R.drawable.i_info, "Guide") { Look.prefs(m).edit().remove("seen").apply(); m.open { Welcome.page(m, 0) } })
        group(list, null, item(R.drawable.i_close, "Delete everything") {
            sheet("Delete everything?", "This clears all Phonent data on this phone, including chats, models, keys and settings. Copies you saved or sent elsewhere will stay.",
                "Delete everything" to {
                    if (!runCatching { m.getSystemService(android.app.ActivityManager::class.java).clearApplicationUserData() }.getOrDefault(false))
                        m.toast("Couldn't clear the app. Try clearing storage in phone settings.")
                }, decline = "Keep it")
        })
        Screens.page(m, "Settings", list)
    }

    internal const val SEARCH = "Searches send your search words or a place for weather. On metered networks, Phonent asks first."

    internal fun privacy(m: MainActivity): View = m.ui.run {
        val config = Api.load(m)
        val paired = Computer.accepts(config.base) && config.cert.isNotEmpty()
        val active = Options.useApi(m) && !Computer.legacy(config.base)
        val list = column()
        fun line(icon: Int, title: String, state: String, detail: String, action: () -> Unit) {
            group(list, null, item(icon, title, state, action))
            list.addView(text(detail, 16f, look.soft), size(-1, top = 8, bottom = 24))
        }
        val web = Access.mode(m, "web_search")
        line(R.drawable.i_search, "Web search", web.label, SEARCH) {
            sheet("Web search", SEARCH, *Access.Mode.entries.map { mode ->
                mode.label to { Access.set(m, "web_search", mode); m.brain.relearn(); m.refresh() }
            }.toTypedArray())
        }
        val sent = "When you ask for an answer, this service can read your message, recent chat, saved facts, attachments and tool results."
        fun model(pc: Boolean) {
            val on = active && paired == pc
            val label = if (pc) "Your computer" else "API connection"
            line(if (pc) R.drawable.i_apps else R.drawable.i_send, label, if (on) "On" else "Off",
                if (on) sent else "No chat is sent here for answers.") {
                if (!on && (!config.ready || paired != pc || Computer.legacy(config.base))) {
                    m.open { if (pc) computer(m) else connection(m) }
                } else sheet(label, sent, (if (on) "Turn off" else "Turn on") to {
                    Options.useApi(m, !on); m.brain.switched(); m.refresh()
                })
            }
        }
        model(true); model(false)
        val enabled = runCatching { Mcp.servers(m).any { it.on } }.getOrNull()
        line(R.drawable.i_apps, "MCP servers", when (enabled) { true -> "On"; false -> "Off"; null -> "Unknown" },
            "Phonent checks available tools when you change servers. It sends a tool request only after you approve it.") { m.open { servers(m) } }
        Screens.page(m, "Privacy", list)
    }

    internal val steps = listOf("1. Connect both devices to the same home network.",
        "2. In Phonent for PC, choose a model and turn on sharing.",
        "3. Scan the code with your phone's camera and tap Connect.")

    private fun computer(m: MainActivity): View = m.ui.run {
        val list = column(text(Computer.warning))
        for (step in steps) {
            list.addView(text(step), size(-1, top = 16))
        }
        list.addView(text("Anyone with the code can use the model but can't access your files.", 16f, look.soft), size(-1, top = 16))
        list.addView(button("Paste a link") {
            ask("Paste a link", "", "phonent://connect", "Continue", secret = true) { m.offer(android.net.Uri.parse(it)) }
        }, size(-1, top = 16))
        val base = Api.load(m).base
        if (Computer.legacy(base)) list.addView(text(Computer.outdated), size(-1, top = 16))
        if (Options.useApi(m) && (Computer.accepts(base) || Computer.legacy(base))) {
            list.addView(button("Use this phone's model", true) {
                Options.useApi(m, false); m.brain.switched(); m.goBack()
            }, size(-1, top = 24))
        }
        Screens.page(m, "Your computer", list)
    }

    private val names = mapOf("look_at_latest" to "Look at the latest photo", "write_message" to "Write text messages", "send_whatsapp" to "Send WhatsApp messages",
        "write_email" to "Write emails", "dial" to "Open the dialer", "media" to "Control music", "find_place" to "Open maps", "run_code" to "Run small calculations",
        "remember" to "Remember things", "forget" to "Forget things", "phone_status" to "Read battery and storage")
    private val icons = mapOf(Access.Ability.CAMERA to R.drawable.i_image, Access.Ability.MESSAGES to R.drawable.i_chat, Access.Ability.REMINDERS to R.drawable.i_bell,
        Access.Ability.DOCUMENTS to R.drawable.i_file, Access.Ability.APPS to R.drawable.i_apps, Access.Ability.WEB to R.drawable.i_search, Access.Ability.MEMORY to R.drawable.i_person)

    /** Allow, ask or off for every tool. The same check runs whoever asks for it. */
    private fun access(m: MainActivity): View = m.ui.run {
        val list = column(text("Sending, sharing and deleting always ask first.", 16f, look.soft))
        for ((ability, tools) in Access.tools(m).filter { it.id !in listOf("record_voice", "take_photo") }.groupBy { it.ability }) group(list, ability.label, *tools.map { t ->
            val name = Mcp.tools(m).firstOrNull { it.id == t.id }?.let { "${it.server}: ${it.name}" } ?: names[t.id] ?: t.id.replace('_', ' ').replaceFirstChar { it.uppercase() }
            item(icons[ability] ?: R.drawable.i_settings, name, Access.mode(m, t.id).label) {
                sheet(name, null, *t.modes.map { mode -> mode.label to { Access.set(m, t.id, mode); m.brain.relearn(); m.refresh() } }.toTypedArray())
            }
        }.toTypedArray())
        Screens.page(m, "What Phonent may do", list)
    }

    /** The password lives only here, between the form and the file picker. */
    private var secret: CharArray? = null
    private fun backup(m: MainActivity): View = m.ui.run {
        val hidden = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val list = column(text("One encrypted file with your chats, memory, tasks, reminders, apps and settings. API keys and models are left out.", 16f, look.soft))
        val form = column()
        list.addView(form, size(-1, top = 20))
        val password = entry(form, "Password, at least 8 characters", "", "", hidden)
        val again = entry(form, "The same password again, to save", "", "", hidden)
        fun go(save: Boolean) {
            val p = password.text.toString()
            if (p.length < 8) return m.toast("Use at least 8 characters")
            if (save && p != again.text.toString()) return m.toast("The passwords are different")
            secret = p.toCharArray(); password.setText(""); again.setText(""); m.hideKeyboard()
            m.pickBackup(save)
        }
        list.addView(button("Save a backup", true) { go(true) }, size(-1))
        list.addView(button("Restore a backup") { sheet("Restore a backup?", "It replaces the chats, memory, tasks, reminders and apps on this phone.", "Choose the file" to { go(false) }, dismissed = MainActivity.UNCHANGED, decline = "Not now") }, size(-1, top = 8))
        list.addView(text("Without the password nobody can open it, and it can't be recovered.", 14f, look.soft), size(-1, top = 12))
        Screens.page(m, "Backup", list)
    }

    fun backup(m: MainActivity, file: android.net.Uri?, save: Boolean) {
        val password = secret ?: return
        secret = null
        if (file == null) return password.fill('0')
        m.toast(if (save) "Saving…" else "Restoring…")
        val c = m.applicationContext
        work.execute {
            val r = runCatching {
                if (save) c.contentResolver.openOutputStream(file, "wt")!!.use { Backup.write(c, password, it) }
                else { c.contentResolver.openInputStream(file)!!.use { Backup.restore(c, password, it) }; Reminders.restore(c) }
            }
            password.fill('0')
            m.runOnUiThread {
                m.toast(if (r.isSuccess) (if (save) "Backup saved" else "Backup restored") else (r.exceptionOrNull() as? Backup.Failure)?.message ?: "That didn't work. Nothing was changed.")
                if (r.isSuccess && !save) { m.brain.newChat(); m.restyle("settings") }
            }
        }
    }

    /** Everything it did, newest first, with undo where Android allows it. */
    private fun history(m: MainActivity): View = m.ui.run {
        val list = column()
        work.execute {
            val log = ActionLog(m.applicationContext)
            val all = log.history()
            val time = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
            fun then(act: () -> String?) = work.execute { val said = act(); m.runOnUiThread { said?.let(m::toast); m.refresh() } }
            m.runOnUiThread {
                if (all.entries.isEmpty()) return@runOnUiThread list.addView(text("Nothing yet. What I do for you will be listed here.", 16f, look.soft))
                list.addView(text("Names, messages and facts are left out.", 16f, look.soft), size(-1, bottom = 12))
                all.note?.let { list.addView(text(it, 14f, look.soft), size(-1, bottom = 12)) }
                group(list, null, *all.entries.map { e ->
                    val name = e.tool.replace('_', ' ').replaceFirstChar { it.uppercase() }
                    item(if (e.failed) R.drawable.i_close else R.drawable.ic_done, name, if (e.undone) "Undone" else e.result) {
                        val choices = mutableListOf<Pair<String, () -> Unit>>()
                        if (e.kind != ActionLog.Kind.NONE && !e.undone) choices += "Undo" to { then { log.undo(e.id).toString() } }
                        else e.screen()?.let { choices += "Open it" to { m.go(it) } }
                        choices += "Remove from this list" to { then { log.delete(e.id); null } }
                        sheet(name, time.format(java.util.Date(e.time)) + (if (e.kind == ActionLog.Kind.NONE || e.undone) "\n" + Words.say(e.how) else ""), *choices.toTypedArray())
                    }
                }.toTypedArray())
                list.addView(button("Clear the list") { sheet("Clear the list?", "This can't be undone.", "Clear the list" to { then { log.clear(); null } }, dismissed = MainActivity.UNCHANGED, decline = "Keep it") }, size(-1, top = 16))
            }
        }
        Screens.page(m, "What Phonent did", list)
    }

    private fun Ui.toggle(m: MainActivity, s: Options.Switch): View {
        val box = android.widget.Switch(m).apply {
            isChecked = Options.on(m, s); isClickable = false; isFocusable = false
            thumbTintList = android.content.res.ColorStateList.valueOf(look.accent)
            trackTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Tone.setAlphaComponent(look.accent, 130), Tone.setAlphaComponent(look.text, 50)))
        }
        return tap(row(text(s.name).apply { layoutParams = size(0, weight = 1f) }, box).apply { minimumHeight = dp(56); setPadding(dp(16), 0, dp(16), 0); background = ripple(android.graphics.drawable.ColorDrawable(0)) }) {
            Options.flip(m, s); box.isChecked = Options.on(m, s)
            if (s === Options.documents || s === Options.code) m.brain.relearn()
        }
    }

    private fun models(m: MainActivity): View = m.ui.run {
        val list = column()
        val all = Options.models(m)
        val current = Options.model(m)
        if (all.isNotEmpty()) group(list, null, *all.map { f -> item(if (f == current) R.drawable.i_star else R.drawable.i_file, f.name.removeSuffix(".litertlm"), "%.1f GB".format(f.length() / 1e9)) { Options.model(m, f); Options.useApi(m, false); m.brain.switched(); m.refresh() } }.toTypedArray())
        list.addView(button("Choose a model file", true) { m.pickModel() }, size(-1, top = 16))
        list.addView(text("Any model in the LiteRT-LM format (.litertlm) works. You can also put it in this folder:", 16f, look.soft), size(-1, top = 16))
        list.addView(plain(Options.folder(m).path, 14f).apply { setTextIsSelectable(true) }, size(-1, top = 8))
        Screens.page(m, "Models on this phone", list)
    }

    private fun Ui.entry(form: android.widget.LinearLayout, label: String, value: String, hint: String = "", kind: Int = InputType.TYPE_CLASS_TEXT) = field(value, hint).apply {
        inputType = kind; contentDescription = Words.say(label)
        if (kind and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_PASSWORD) {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            (context as? PrivateActivity)?.hideFromScreenshots(this)
            isSaveEnabled = false
        }
        form.addView(text(label, 14f, look.soft), size(-1, bottom = 6)); form.addView(this, size(-1, bottom = 14))
    }

    private fun connection(m: MainActivity): View = m.ui.run {
        val a = Api.load(m)
        val form = column()
        val number = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        fun show(d: Double) = if (d == 0.0) "" else d.toBigDecimal().stripTrailingZeros().toPlainString()
        form.addView(text("Works with any service that offers an OpenAI-compatible API, also one on your own network.", 16f, look.soft), size(-1, bottom = 16))
        val base = entry(form, "Address", a.base, "https://api.example.com/v1", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val key = entry(form, "API key", a.key, "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        // A saved key belongs to this address, not the next one typed into the field.
        base.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (s.toString() != a.base && a.key.isNotEmpty() && key.text.toString() == a.key) key.text.clear()
            }
        })
        val model = entry(form, "Model", a.model)
        val pin = entry(form, "Price per million input tokens ($)", show(a.priceIn), "0", number)
        val pout = entry(form, "Price per million output tokens ($)", show(a.priceOut), "0", number)
        val day = entry(form, "Daily spending limit ($)", show(a.dayLimit), "No limit", number)
        val month = entry(form, "Monthly spending limit ($)", show(a.monthLimit), "No limit", number)
        fun read(): ApiConfig {
            val address = base.text.toString()
            return ApiConfig(address, model.text.toString(), key.text.toString().trim(),
                pin.text.toString().toDoubleOrNull() ?: 0.0, pout.text.toString().toDoubleOrNull() ?: 0.0,
                day.text.toString().toDoubleOrNull() ?: 0.0, month.text.toString().toDoubleOrNull() ?: 0.0,
                if (address == a.base) a.cert else "")
        }
        form.addView(button("Test and choose a model") {
            val c = read(); m.hideKeyboard(); m.toast("Connecting…")
            work.execute {
                val r = runCatching { Api.models(c) }
                m.runOnUiThread { if (!form.isAttachedToWindow) return@runOnUiThread
                    r.onSuccess { found -> sheet("Choose a model", null, *found.take(80).map { it to { model.setText(it) } }.toTypedArray()) }.onFailure { m.toast(it.message ?: "The service can't be reached.") } }
            }
        }, size(-1, bottom = 8))
        form.addView(button("Save and use", true) {
            runCatching { Api.save(m, read()) }.onSuccess { if (Api.load(m).ready) { Options.useApi(m, true); m.brain.switched(); m.hideKeyboard(); m.goBack() } else m.toast("Add an address and a model") }.onFailure { m.toast(it.message ?: "That didn't work") }
        }, size(-1))
        form.addView(text("The key is encrypted on this phone.", 14f, look.soft).apply { gravity = Gravity.CENTER }, size(-1, top = 12))
        Screens.page(m, "API connection", form)
    }

    private fun usage(m: MainActivity): View = m.ui.run {
        val days = Usage.days(m, 14)
        val a = Api.load(m)
        val today = days.last()
        fun money(d: Double) = "$%.2f".format(d)
        fun tile(name: String, value: String, note: String) = card(text(name, 13f, look.soft), plain(value, 24f, bold = true), text(note, 13f, look.soft))
        val list = column(row(
            tile("Today", "%,d".format(today.tokensIn + today.tokensOut), "tokens").apply { layoutParams = size(0, weight = 1f, end = 5) },
            tile("This month", money(Usage.month(m)), if (a.monthLimit > 0) "of ${money(a.monthLimit)}" else "No limit").apply { layoutParams = size(0, weight = 1f, start = 5) }))
        val top = days.maxOf { it.tokensIn + it.tokensOut }.coerceAtLeast(1)
        val chart = object : View(m) {
            val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.accent }
            val base = Paint().apply { color = Tone.setAlphaComponent(look.text, 60) }
            override fun onDraw(c: Canvas) {
                val step = width / days.size.toFloat()
                days.forEachIndexed { i, d ->
                    val h = (d.tokensIn + d.tokensOut) / top.toFloat() * (height - dp(4))
                    if (h > 0) c.drawRoundRect(i * step + dp(3), height - h.coerceAtLeast(dp(3).toFloat()), (i + 1) * step - dp(3), height.toFloat(), dp(4).toFloat(), dp(4).toFloat(), bar)
                }
                c.drawRect(0f, height - density, width.toFloat(), height.toFloat(), base)
            }
        }.apply { contentDescription = Words.say("Tokens per day. Highest: $top") }
        fun date(i: Int) = days[i].date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))
        list.addView(card(text("Tokens per day", 13f, look.soft), chart.apply { layoutParams = size(-1, 120, top = 12) },
            row(plain(date(0), 12f, look.soft).apply { layoutParams = size(0, weight = 1f) }, plain(date(days.lastIndex), 12f, look.soft)).apply { layoutParams = size(-1, top = 6) }), size(-1, top = 10))
        list.addView(text("The model on this phone is free. Costs use the prices you entered.", 14f, look.soft), size(-1, top = 12))
        list.addView(button("Change prices and limits") { m.open { connection(m) } }, size(-1, top = 12))
        Screens.page(m, "Usage and limits", list)
    }

    private fun servers(m: MainActivity): View = m.ui.run {
        val list = column(text("MCP servers lend Phonent more tools. It asks before running anything that can change something.", 16f, look.soft))
        val all = runCatching { Mcp.servers(m) }.getOrDefault(emptyList())
        fun store(next: List<Mcp.Server>) { m.toast("Connecting…"); work.execute { val r = runCatching { Mcp.save(m, next); Mcp.refresh(m) }; m.runOnUiThread { m.brain.relearn(); r.onFailure { m.toast(it.message ?: "That didn't work") }; m.refresh() } } }
        val tools = runCatching { Mcp.tools(m) }.getOrDefault(emptyList())
        if (all.isNotEmpty()) group(list, " ", *all.map { s -> item(R.drawable.i_apps, s.name, if (s.on) "${tools.count { it.server == s.name }} tools" else "Off") {
            sheet(s.name, s.url, (if (s.on) "Turn off" else "Turn on") to { store(all.map { if (it === s) Mcp.Server(s.name, s.url, s.token, !s.on) else it }) }, "Remove" to { store(all - s) })
        } }.toTypedArray())
        list.addView(button("Add a server", true) { m.open { server(m, ::store, all) } }, size(-1, top = 16))
        Screens.page(m, "MCP servers", list)
    }
    private fun server(m: MainActivity, store: (List<Mcp.Server>) -> Unit, all: List<Mcp.Server>): View = m.ui.run {
        val form = column()
        val name = entry(form, "Name", ""); val url = entry(form, "Address", "", "https://example.com/mcp", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val token = entry(form, "Token, if it needs one", "", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        form.addView(button("Connect", true) {
            val s = Mcp.Server(name.text.toString().trim(), url.text.toString().trim(), token.text.toString().trim(), true)
            if (s.name.isEmpty() || all.any { it.name == s.name }) return@button m.toast("Give it a name of its own")
            m.hideKeyboard(); m.toast("Connecting…")
            work.execute { val r = runCatching { Mcp.connect(s) }; m.runOnUiThread { if (!form.isAttachedToWindow) return@runOnUiThread // The person went back.
                r.onSuccess { m.goBack(); store(all + s) }.onFailure { m.toast(it.message ?: "That didn't work") } } }
        }, size(-1))
        Screens.page(m, "Add a server", form)
    }
}
