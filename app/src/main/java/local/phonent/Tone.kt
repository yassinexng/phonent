package local.phonent

import android.graphics.Color
import kotlin.math.abs

/** The few colour sums the app needs. */
object Tone {
    fun HSLToColor(hsl: FloatArray): Int {
        val (h, s, l) = hsl
        val c = (1 - abs(2 * l - 1)) * s
        val x = c * (1 - abs(h / 60 % 2 - 1))
        val m = l - c / 2
        val (r, g, b) = when ((h / 60).toInt()) { 0 -> listOf(c, x, 0f); 1 -> listOf(x, c, 0f); 2 -> listOf(0f, c, x); 3 -> listOf(0f, x, c); 4 -> listOf(x, 0f, c); else -> listOf(c, 0f, x) }
        return Color.rgb(r + m, g + m, b + m)
    }
    fun colorToHSL(color: Int, out: FloatArray) { Color.colorToHSV(color, out) } // only the hue is used
    fun setAlphaComponent(color: Int, alpha: Int) = color and 0xFFFFFF or (alpha shl 24)
    fun blendARGB(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())
}
