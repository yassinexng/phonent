package local.phonent

import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout

/** Listens and shows the words as they are said. The text can be corrected before it is sent. */
class VoiceSheet(private val main: MainActivity, private val onClose: () -> Unit, private val onText: (String) -> Unit, private val onSound: (List<ByteArray>) -> Unit) {
    private val ui = main.ui
    private val look = ui.look
    private val store = main.getSharedPreferences("voice", 0)
    private var language = store.getString("language", null) ?: Listen.languages.firstOrNull { it.first.take(2) == java.util.Locale.getDefault().language }?.first ?: "en-US"
    private var listen: Listen? = null
    private var recorder: Voice? = null
    private var open = true

    private val words = ui.field("", "Say something…", 8).apply {
        background = null; textSize = 22f; minLines = 3
        setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8))
        imeOptions = EditorInfo.IME_ACTION_SEND
        setOnFocusChangeListener { _, on -> if (on) quiet() } // Correcting the text ends the listening.
    }
    private val note = ui.text("Listening", 14f, look.soft)
    private val ring = View(main).apply { background = ui.glass(60, tint = look.tints[0]); alpha = .8f }
    private val send = ui.round(R.drawable.i_send, "Send what I said", 72, main = true) { done() }
    private val tongue = ui.tap(ui.text("", 14f, bold = true).apply { background = ui.ripple(ui.glass(18)); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)) }) { pickLanguage() }
    private val panel = ui.column().apply {
        background = ui.glass(32, Glass.Kind.SHEET)
        setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(20))
        isClickable = true
        addView(ui.row(note.apply { layoutParams = ui.size(0, weight = 1f) }, tongue, ui.round(R.drawable.i_close, "Cancel", plain = true) { close() }))
        addView(words, ui.size(-1, top = 8))
        addView(FrameLayout(main).apply {
            addView(ring, FrameLayout.LayoutParams(ui.dp(88), ui.dp(88), Gravity.CENTER))
            addView(send, FrameLayout.LayoutParams(ui.dp(72), ui.dp(72), Gravity.CENTER))
        }, ui.size(-1, 120, top = 8))
    }
    val view = FrameLayout(main).apply {
        setBackgroundColor(Tone.setAlphaComponent(look.back, 90))
        setOnClickListener { close() }
        addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(ui.dp(8), 0, ui.dp(8), ui.dp(8)) })
    }

    fun begin() {
        view.alpha = 0f; view.animate().alpha(1f).setDuration(180)
        panel.translationY = ui.dp(160).toFloat(); panel.animate().translationY(0f).setDuration(260).setInterpolator(Ui.EASE)
        start()
    }

    private fun start() {
        tongue.text = Listen.languages.first { it.first == language }.second
        note.text = "Listening"
        if (!Listen.possible(main)) {
            if (android.os.Build.VERSION.SDK_INT < 31) tongue.visibility = View.GONE
            return record()
        }
        listen = Listen(main, language, object : Listen.Events {
            override fun words(text: String) { if (!words.hasFocus()) { words.setText(text); words.setSelection(text.length) } }
            override fun level(value: Float) = this@VoiceSheet.level(value)
            override fun unavailable(needsDownload: Boolean) {
                if (needsDownload) runCatching { listen?.download() }.onFailure { main.toast("Speech download failed; you can type your request instead.") }
                quiet()
                if (words.text.isBlank()) record() else note.text = "Tap the arrow to send"
            }
        }).also { it.start() }
    }

    /** Without live words, the model itself listens to the recording afterwards. */
    private fun record() {
        try {
            recorder = Voice().also { v -> v.start { level, seconds -> main.runOnUiThread { if (recorder === v) { level(level * 5); note.text = "Recording  %d:%02d".format(seconds / 60, seconds % 60) } } } }
            words.hint = "I'll write it down when you finish"
        } catch (e: Exception) { note.text = "The microphone is busy" }
    }

    private fun level(value: Float) { val s = 1f + value.coerceIn(0f, 1f) * .42f; ring.animate().scaleX(s).scaleY(s).setDuration(90) }
    private fun quiet() { listen?.stop(); listen = null; ring.animate().scaleX(1f).scaleY(1f).setDuration(180); note.text = "Tap the arrow to send" }

    private fun pickLanguage() = ui.sheet("Which language do you speak?", null, *Listen.languages.map { (code, name) ->
        name to { language = code; store.edit().putString("language", code).apply(); listen?.stop(); recorder?.stop(); recorder = null; if (open) start() }
    }.toTypedArray())

    private fun done() {
        val text = words.text.toString().trim()
        val pieces = recorder?.stop()
        recorder = null
        close(cancelled = text.isEmpty() && pieces.isNullOrEmpty())
        if (text.isNotEmpty()) onText(text) else if (!pieces.isNullOrEmpty()) onSound(pieces)
    }

    fun close(cancelled: Boolean = true) {
        if (!open) return
        open = false
        if (cancelled) main.toast("Nothing was sent; you can type instead or tap the microphone to start again.")
        listen?.stop(); listen = null
        recorder?.cancel(); recorder = null
        onClose()
        panel.animate().translationY(ui.dp(120).toFloat()).setDuration(160)
        view.animate().alpha(0f).setDuration(160).withEndAction { (view.parent as? FrameLayout)?.removeView(view) }
    }
}
