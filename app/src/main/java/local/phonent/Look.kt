package local.phonent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import local.phonent.Tone as ColorUtils

/** The app's own theme. It is separate from the wallpaper. */
class Look(c: Context) {
    val theme = prefs(c).getInt("theme", 0).coerceIn(themes.indices).let {
        if (android.os.Build.VERSION.SDK_INT < 31 && themes[it].second == null) 0 else it
    }
    val light = prefs(c).getBoolean("light", false)
    private val hue = if (android.os.Build.VERSION.SDK_INT >= 31 && themes[theme].second == null)
        FloatArray(3).also { ColorUtils.colorToHSL(c.getColor(android.R.color.system_accent1_500), it) }[0] else themes[theme].second ?: 0f
    private val rich = if (theme == 0) 0f else 1f
    private fun tone(shift: Float, s: Float, l: Float) = ColorUtils.HSLToColor(floatArrayOf((hue + shift + 360) % 360, s * rich, l))

    val back = if (light) tone(0f, .30f, .93f) else tone(0f, .30f, .055f)
    val glow = if (light) listOf(tone(0f, .60f, .99f), tone(35f, .45f, .80f), tone(-30f, .45f, .86f)) else listOf(tone(0f, .45f, .30f), tone(35f, .40f, .20f), tone(-30f, .40f, .24f))
    val text = if (light) tone(0f, .25f, .09f) else tone(0f, .20f, .96f)
    val soft = if (light) tone(0f, .12f, .32f) else tone(0f, .12f, .72f)
    val accent = if (light) tone(0f, .55f, .20f) else tone(0f, .70f, .86f)
    val onAccent = if (light) tone(0f, .20f, .98f) else tone(0f, .40f, .10f)
    /** The second and third card tints stay in the same family, so the app reads as one theme. */
    val tints = listOf(tone(0f, .55f, if (light) .62f else .62f), tone(35f, .50f, .56f), tone(-30f, .50f, .56f), tone(70f, .40f, .52f))

    companion object {
        val themes = listOf<Pair<String, Float?>>("Monochrome" to 0f, "Ember" to 16f, "Ocean" to 208f, "Forest" to 146f, "Violet" to 266f, "Rose" to 340f, "Match my phone" to null)
        fun prefs(c: Context) = c.getSharedPreferences("look", 0)
    }
}

/** Soft lights behind the glass. Drawn once and still, so it costs nothing while scrolling. */
class Backdrop(private val look: Look) : Drawable() {
    private val paints = List(3) { Paint(Paint.ANTI_ALIAS_FLAG) }
    override fun onBoundsChange(b: Rect) {
        val w = b.width().toFloat().coerceAtLeast(1f)
        val h = b.height().toFloat().coerceAtLeast(1f)
        val spots = listOf(Triple(w * .10f, h * .06f, w * .95f), Triple(w * 1.02f, h * .42f, w * .85f), Triple(w * .12f, h * .92f, w * .90f))
        spots.forEachIndexed { i, (x, y, r) -> paints[i].shader = RadialGradient(x, y, r, look.glow[i], look.glow[i] and 0xFFFFFF, Shader.TileMode.CLAMP) }
    }
    override fun draw(canvas: Canvas) { canvas.drawColor(look.back); paints.forEach { canvas.drawRect(bounds, it) } }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Required by Drawable") override fun getOpacity() = PixelFormat.OPAQUE
}

/** A pane of glass: a see-through fill, brighter at the top, with light on its edge. */
class Glass(look: Look, private val radius: Float, private val density: Float, kind: Kind = Kind.PANE, tint: Int? = null) : Drawable() {
    enum class Kind { PANE, SOLID, SHEET, RING }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = if (kind == Kind.RING) 3 * density else density }
    private val box = RectF()
    private fun see(color: Int, alpha: Float) = ColorUtils.setAlphaComponent(color, (alpha * 255).toInt())
    private val colours = when (kind) {
        Kind.SOLID -> look.accent to look.accent
        Kind.SHEET -> see(ColorUtils.blendARGB(look.back, Color.WHITE, if (look.light) .6f else .09f), .94f).let { it to it }
        Kind.RING -> 0 to 0
        Kind.PANE -> when {
            tint != null -> see(tint, if (look.light) .42f else .40f) to see(tint, if (look.light) .20f else .13f)
            look.light -> see(Color.WHITE, .78f) to see(Color.WHITE, .42f)
            else -> see(Color.WHITE, .13f) to see(Color.WHITE, .05f)
        }
    }
    private val rim = when {
        kind == Kind.RING -> intArrayOf(look.accent, look.accent, look.accent)
        look.light -> intArrayOf(see(Color.BLACK, .12f), see(Color.BLACK, .15f), see(Color.BLACK, .18f))
        else -> intArrayOf(see(Color.WHITE, .42f), see(Color.WHITE, .28f), see(Color.WHITE, .34f))
    }
    override fun onBoundsChange(b: Rect) {
        val half = edge.strokeWidth / 2
        box.set(b.left + half, b.top + half, b.right - half, b.bottom - half)
        fill.shader = LinearGradient(0f, box.top, 0f, box.bottom, colours.first, colours.second, Shader.TileMode.CLAMP)
        edge.shader = LinearGradient(box.left, box.top, box.right, box.bottom, rim, null, Shader.TileMode.CLAMP)
    }
    override fun draw(canvas: Canvas) {
        val r = minOf(radius, box.height() / 2)
        canvas.drawRoundRect(box, r, r, fill)
        canvas.drawRoundRect(box, r, r, edge)
    }
    override fun getOutline(o: Outline) { o.setRoundRect(bounds, minOf(radius, bounds.height() / 2f)); o.alpha = 0f }
    override fun setAlpha(a: Int) { fill.alpha = a; edge.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { fill.colorFilter = f }
    @Deprecated("Required by Drawable") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
