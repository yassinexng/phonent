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
            item(R.drawable.i_file, "Model on this phone", Options.model(m).name.removeSuffix(".litertlm")) { m.open { models(m) } },
            item(R.drawable.i_send, "API connection", Api.load(m).model.ifEmpty { "Not set up" }) { m.open { connection(m) } },
            item(R.drawable.i_info, "Usage and limits") { m.open { usage(m) } },
            item(R.drawable.i_apps, "MCP servers", runCatching { Mcp.servers(m).size }.getOrDefault(0).toString()) { m.open { servers(m) } })
        fun pick(icon: Int, o: Options.Choice, after: () -> Unit) = item(icon, o.name, o.values[Options.get(m, o)]) {
            sheet(o.name, null, *o.values.mapIndexed { i, v -> v to { Options.set(m, o, i); after() } }.toTypedArray())
        }
        group(list, "Replies", pick(R.drawable.i_chat, Options.tone, ::changed), pick(R.drawable.i_edit, Options.length, ::changed), pick(R.drawable.i_star, Options.creativity, ::changed),
            pick(R.drawable.i_info, Options.language) { m.restyle("settings") })
        group(list, "Features", *Options.switches.map { s -> toggle(m, s) }.toTypedArray())
        Screens.page(m, "Settings", list)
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
        val model = entry(form, "Model", a.model)
        val pin = entry(form, "Price per million input tokens ($)", show(a.priceIn), "0", number)
        val pout = entry(form, "Price per million output tokens ($)", show(a.priceOut), "0", number)
        val day = entry(form, "Daily spending limit ($)", show(a.dayLimit), "No limit", number)
        val month = entry(form, "Monthly spending limit ($)", show(a.monthLimit), "No limit", number)
        fun read() = ApiConfig(base.text.toString(), model.text.toString(), key.text.toString().trim(), pin.text.toString().toDoubleOrNull() ?: 0.0, pout.text.toString().toDoubleOrNull() ?: 0.0, day.text.toString().toDoubleOrNull() ?: 0.0, month.text.toString().toDoubleOrNull() ?: 0.0)
        form.addView(button("Test and choose a model") {
            val c = read(); m.hideKeyboard(); m.toast("Connecting…")
            work.execute {
                val r = runCatching { Api.models(c) }
                m.runOnUiThread { r.onSuccess { found -> sheet("Choose a model", null, *found.take(80).map { it to { model.setText(it) } }.toTypedArray()) }.onFailure { m.toast(it.message ?: "The service can't be reached.") } }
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
        }.apply { contentDescription = "Tokens per day. Highest: $top" }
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
            work.execute { val r = runCatching { Mcp.connect(s) }; m.runOnUiThread { r.onSuccess { m.goBack(); store(all + s) }.onFailure { m.toast(it.message ?: "That didn't work") } } }
        }, size(-1))
        Screens.page(m, "Add a server", form)
    }
}
