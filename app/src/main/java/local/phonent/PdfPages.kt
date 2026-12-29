package local.phonent

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.LruCache
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/** Shows a PDF one page at a time: swipe or use the arrows to turn, pinch or double tap to zoom. */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class PdfPages(context: Context, private val source: Uri, private val ink: Int, private val soft: Int, private val face: Typeface) : LinearLayout(context) {
    var onOpen: (() -> Unit)? = null
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private var worker: ExecutorService? = null
    private val pdf = ThreadLocal<PdfRenderer>() // Each worker has its own.
    private var count = 0
    private var at = 0
    private var zoom = 1f
    private val move = floatArrayOf(0f, 0f)
    private val cache = object : LruCache<Int, Bitmap>(24_000_000) { override fun sizeOf(k: Int, b: Bitmap) = b.byteCount }

    private val page = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val note = label("", soft)
    private val stage = FrameLayout(context).apply { addView(page, FrameLayout.LayoutParams(-1, -1)); addView(note, FrameLayout.LayoutParams(-1, -1)); clipChildren = true }
    private val before = arrow("‹", "Previous page") { turn(-1) }
    private val after = arrow("›", "Next page") { turn(1) }
    private val number = label("", ink)
    private val bar = LinearLayout(context).apply { addView(before, LayoutParams(dp(56), dp(48))); addView(number, LayoutParams(0, dp(48), 1f)); addView(after, LayoutParams(dp(56), dp(48))); visibility = GONE; layoutDirection = LAYOUT_DIRECTION_LTR }

    private fun label(s: String, color: Int) = TextView(context).apply { text = s; setTextColor(color); textSize = 14f; typeface = face; gravity = Gravity.CENTER }
    private fun arrow(s: String, says: String, act: () -> Unit) = label(s, ink).apply { textSize = 26f; contentDescription = Words.say(says); isFocusable = true; setOnClickListener { act() } }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { set(zoom * d.scaleFactor); return true }
    })
    private val touch = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onOpen?.invoke(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { set(if (zoom > 1f) 1f else 2.5f); return true }
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (zoom > 1f) { move[0] -= dx; move[1] -= dy; set(zoom) }
            if (zoom > 1f || abs(dx) > abs(dy)) parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean {
            if (zoom == 1f && abs(vx) > abs(vy) && abs(vx) > dp(200)) turn(if (vx < 0) 1 else -1)
            return true
        }
    })

    init {
        orientation = VERTICAL
        isFocusable = true
        addView(stage, LayoutParams(-1, 0, 1f)); addView(bar, LayoutParams(-1, -2))
        stage.setOnTouchListener { _, e ->
            pinch.onTouchEvent(e)
            if (e.pointerCount > 1) parent?.requestDisallowInterceptTouchEvent(true) else touch.onTouchEvent(e)
            true
        }
    }

    private fun set(z: Float) {
        zoom = z.coerceIn(1f, 4f)
        val x = page.width * (zoom - 1) / 2; val y = page.height * (zoom - 1) / 2
        move[0] = move[0].coerceIn(-x, x); move[1] = move[1].coerceIn(-y, y)
        page.scaleX = zoom; page.scaleY = zoom; page.translationX = move[0]; page.translationY = move[1]
    }

    override fun onKeyDown(code: Int, e: KeyEvent) = when (code) {
        KeyEvent.KEYCODE_DPAD_LEFT -> { turn(-1); true }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { turn(1); true }
        else -> super.onKeyDown(code, e)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val w = Executors.newSingleThreadExecutor().also { worker = it }
        w.execute {
            val n = runCatching {
                val file = context.contentResolver.openFileDescriptor(source, "r")!!
                val renderer = try { PdfRenderer(file) } catch (e: Exception) { file.close(); throw e }
                pdf.set(renderer)
                renderer.pageCount
            }.getOrDefault(0)
            post { if (worker === w) { count = n; if (n == 0) note.text = Words.say("This document can't be shown") else show(0) } }
        }
    }
    override fun onDetachedFromWindow() { close(); super.onDetachedFromWindow() }
    /** Frees the document. It opens again when the view comes back. */
    fun close() {
        worker?.run { execute { runCatching { pdf.get()?.close() }; pdf.remove() }; shutdown() }
        worker = null
        cache.evictAll()
    }

    private fun turn(by: Int) { if (at + by in 0 until count) { at += by; show(by) } }

    private fun show(from: Int) {
        val wanted = at
        bar.visibility = if (count > 1) VISIBLE else GONE
        number.text = "${at + 1} / $count"
        before.alpha = if (at > 0) 1f else .3f
        after.alpha = if (at < count - 1) 1f else .3f
        draw(wanted) { b ->
            if (at != wanted) return@draw
            move.fill(0f); set(1f)
            page.setImageBitmap(b)
            page.contentDescription = "${wanted + 1} / $count"
            if (from != 0 && ValueAnimator.areAnimatorsEnabled()) { page.translationX = from * width / 3f; page.alpha = .3f; page.animate().translationX(0f).alpha(1f).setDuration(180) }
            if (wanted + 1 < count) draw(wanted + 1) {}
        }
    }

    private fun draw(n: Int, done: (Bitmap) -> Unit) {
        cache.get(n)?.let { return done(it) }
        val w = worker ?: return
        w.execute {
            val b = runCatching {
                pdf.get()!!.openPage(n).use { p ->
                    val scale = minOf(1100f / p.width, 3000f / p.height)
                    Bitmap.createBitmap((p.width * scale).toInt().coerceAtLeast(1), (p.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
                        it.eraseColor(Color.WHITE)
                        p.render(it, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }.getOrNull()
            post { if (worker === w && b != null) { cache.put(n, b); done(b) } }
        }
    }
}
