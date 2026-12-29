package local.phonent

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.Layout
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import kotlin.math.ceil

/** Building blocks shared by every screen, so spacing, type and glass stay the same. */
open class Ui(val a: Activity, val look: Look) {
    val density = a.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()
    private val regular = a.resources.getFont(R.font.inter)
    private val strong = a.resources.getFont(R.font.inter_semibold)

    fun glass(radius: Int, kind: Glass.Kind = Glass.Kind.PANE, tint: Int? = null) = Glass(look, radius * density, density, kind, tint)
    fun column(vararg views: View) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; views.forEach { addView(it) } }
    fun row(vararg views: View) = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; views.forEach { addView(it) } }
    fun size(w: Int, h: Int = -2, weight: Float = 0f, start: Int = 0, top: Int = 0, end: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, weight).apply { marginStart = dp(start); topMargin = dp(top); marginEnd = dp(end); bottomMargin = dp(bottom) }

    /** Interface text, in the chosen language. Use `plain` for what people wrote. */
    fun text(s: String, size: Float = 16f, color: Int = look.text, bold: Boolean = false) = plain(Words.say(s), size, color, bold)
    fun plain(s: CharSequence, size: Float = 16f, color: Int = look.text, bold: Boolean = false) = TextView(a).apply {
        text = s; textSize = size; setTextColor(color); typeface = if (bold) strong else regular
        setLineSpacing(0f, 1.15f)
    }
    /** An answer as people read it: larger models mark bold words and headings with stars and hashes. */
    fun answer(text: String, writing: Boolean = false): CharSequence {
        val s = if (writing) closed(text) else text
        if ("**" !in s && !s.contains('#')) return s
        val out = android.text.SpannableStringBuilder(); var at = 0
        for (m in marks.findAll(s)) {
            out.append(s, at, m.range.first); val from = out.length
            out.append(m.groupValues[1].ifEmpty { m.groupValues[2] })
            out.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), from, out.length, 0); at = m.range.last + 1
        }
        return out.append(s, at, s.length)
    }
    private val marks = Regex("""\*\*(?=\S)([^*\n]+?)(?<=\S)\*\*|^#{1,4} +([^\n]+)$""", RegexOption.MULTILINE)
    fun heading(s: String) = text(s, 18f, bold = true)
    fun icon(id: Int, color: Int = look.text, size: Int = 24) = ImageView(a).apply { setImageResource(id); imageTintList = ColorStateList.valueOf(color); layoutParams = size(size, size) }

    /** Presses in a little while touched. */
    @SuppressLint("ClickableViewAccessibility")
    fun <T : View> tap(v: T, action: () -> Unit) = v.apply {
        isFocusable = true
        setOnClickListener { action() }
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> animate().scaleX(.96f).scaleY(.96f).setDuration(90)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(180)
            }
            false
        }
    }
    fun ripple(under: android.graphics.drawable.Drawable) = RippleDrawable(ColorStateList.valueOf(Tone.setAlphaComponent(look.text, 40)), under, null)

    fun button(s: String, main: Boolean = false, action: () -> Unit) = tap(text(s, 16f, if (main) look.onAccent else look.text, true).apply {
        background = ripple(glass(24, if (main) Glass.Kind.SOLID else Glass.Kind.PANE))
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(18), 0, dp(18), 0)
    }, action)

    fun round(id: Int, says: String, size: Int = 48, main: Boolean = false, plain: Boolean = false, action: () -> Unit) = tap(ImageView(a).apply {
        setImageResource(id)
        imageTintList = ColorStateList.valueOf(if (main) look.onAccent else look.text)
        scaleType = ImageView.ScaleType.CENTER
        if (!plain) background = ripple(glass(size / 2, if (main) Glass.Kind.SOLID else Glass.Kind.PANE))
        contentDescription = Words.say(says)
        layoutParams = size(size, size)
    }, action)

    fun field(value: String, hint: String, lines: Int = 1) = EditText(a).apply {
        setText(value); this.hint = Words.say(hint)
        textSize = 16f; typeface = regular
        setTextColor(look.text); setHintTextColor(look.soft)
        background = glass(16)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        minimumHeight = dp(52) // The view's own: a one-line field resets minHeight.
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
        maxLines = lines
        if (lines > 1) { minLines = 3; gravity = Gravity.TOP }
    }

    fun card(vararg views: View, tint: Int? = null, radius: Int = 24) = column(*views).apply { background = ripple(glass(radius, tint = tint)); setPadding(dp(16), dp(16), dp(16), dp(16)); clipToOutline = true }

    /** A menu row: icon, name, current value, arrow. */
    fun item(id: Int, name: String, value: String = "", action: () -> Unit) = tap(row().apply {
        isBaselineAligned = false
        addView(icon(id))
        val label = text(name).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_START }
        val words = if (value.isEmpty()) label else pair(label, text(value, 16f, look.soft))
        addView(words, size(0, weight = 1f, start = 16, end = 4))
        addView(icon(R.drawable.i_chevron, look.soft, 20))
        minimumHeight = dp(56); setPaddingRelative(dp(16), dp(8), dp(12), dp(8)); background = ripple(ColorDrawable(0))
    }, action)

    /** Only the space between the icons is available, and it can change on rotation. */
    internal fun pair(label: TextView, value: TextView): LinearLayout = object : LinearLayout(a) {
        init {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            value.textAlignment = TEXT_ALIGNMENT_VIEW_START
            addView(label, size(-2))
            addView(Space(a), size(12, 4, 1f))
            addView(value, size(-2))
        }

        // Keep one focusable click target, including when the text group is activated directly.
        override fun performClick() = (parent as? View)?.performClick() ?: false

        override fun onMeasure(w: Int, h: Int) {
            fun TextView.naturalWidth() = ceil(Layout.getDesiredWidth(text, paint)).toInt()
            val needed = label.naturalWidth() + dp(12) + value.naturalWidth()
            orientation = if (MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED && needed > MeasureSpec.getSize(w)) VERTICAL else HORIZONTAL
            super.onMeasure(w, h)
        }
    }

    fun scroll(content: View) = ScrollView(a).apply { addView(content); isVerticalScrollBarEnabled = false; clipToPadding = false }
    fun <T : View> rounded(v: T, radius: Int) = v.apply {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(radius).toFloat()) }
    }

    /** Children rise in one after another. */
    fun enter(group: ViewGroup) {
        for (i in 0 until minOf(group.childCount, 9)) group.getChildAt(i).apply {
            alpha = 0f; translationY = dp(14).toFloat()
            animate().alpha(1f).translationY(0f).setStartDelay(i * 28L).setDuration(220).setInterpolator(EASE)
        }
    }

    /** A glass sheet from the bottom with a title and the given choices. */
    fun sheet(title: String, note: String? = null, vararg choices: Pair<String, () -> Unit>, extra: View? = null,
              dismissed: String? = null, decline: String? = null): Dialog {
        val d = Dialog(a, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        val body = column(heading(title)).apply { background = glass(28, Glass.Kind.SHEET); setPadding(dp(20), dp(20), dp(20), dp(12)) }
        note?.let { body.addView(text(it, 16f, look.soft), size(-1, top = 8)) }
        extra?.let { body.addView(it, size(-1, top = 16)) }
        val list = column()
        fun option(name: String, action: () -> Unit) = list.addView(tap(text(name).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = dp(52); background = ripple(ColorDrawable(0)) }, action), size(-1))
        dismissed?.let { message -> d.setOnDismissListener { android.widget.Toast.makeText(a, Words.say(message), android.widget.Toast.LENGTH_LONG).show() } }
        choices.forEach { (name, action) -> option(name) { d.setOnDismissListener(null); d.dismiss(); action() } }
        decline?.let { option(it) { d.dismiss() } }
        body.addView(list, size(-1, top = 8))
        // A dialog has its own window, outside the activity's language-directed stage.
        d.setContentView(scroll(body).apply { layoutDirection = if (Words.rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR })
        d.window!!.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setGravity(Gravity.BOTTOM)
            setLayout(a.resources.displayMetrics.widthPixels - dp(24), -2)
            attributes = attributes.apply { y = dp(16); if (android.os.Build.VERSION.SDK_INT >= 31) blurBehindRadius = dp(18) }
            if (android.os.Build.VERSION.SDK_INT >= 31) addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            if (a !is PrivateActivity || a.guarded) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setDimAmount(.35f)
        }
        body.translationY = dp(60).toFloat()
        body.animate().translationY(0f).setDuration(220).setInterpolator(EASE)
        if (a is PrivateActivity) a.showSheet(d) else d.show()
        return d
    }

    fun ask(title: String, value: String, hint: String, save: String = "Save", secret: Boolean = false, done: (String) -> Unit) {
        val f = field(value, hint, 4)
        lateinit var d: Dialog
        d = sheet(title, extra = column(f, button(save, true) { d.dismiss(); done(f.text.toString().trim()) }.apply { layoutParams = size(-1, top = 12, bottom = 8) }))
        f.requestFocus()
        if (secret) d.window!!.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        d.window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    companion object { val EASE = PathInterpolator(.2f, 0f, 0f, 1f) }
}

/** An answer still being written, without half a bold or heading mark at its end. */
internal fun closed(s: String): String {
    val line = s.substringAfterLast('\n')
    if (line.isNotEmpty() && line.length <= 5 && line.trimEnd().all { it == '#' }) return s.dropLast(line.length)
    val cut = if (s.endsWith('*') && !s.endsWith("**")) s.dropLast(1) else s
    val last = cut.substringAfterLast('\n')
    if (last.split("**").size % 2 == 1) return cut  // Every bold mark on this line has its partner.
    if (last.substringAfterLast("**").isBlank()) return cut.substringBeforeLast("**")
    return cut.trimEnd() + "**" + cut.takeLastWhile { it.isWhitespace() }
}
