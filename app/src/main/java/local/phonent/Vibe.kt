package local.phonent

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.net.Uri
import android.view.Display
import android.view.WindowManager
import kotlin.random.Random

/** The home wallpaper also decides whether the widgets are dark or light. */
object Vibe {
    private fun prefs(c: Context) = c.getSharedPreferences("vibe", 0)
    fun light(c: Context) = prefs(c).getBoolean("light", false)

    fun text(c: Context) = c.getColor(if (light(c)) R.color.neutral1_900 else R.color.neutral1_50)
    fun soft(c: Context) = c.getColor(if (light(c)) R.color.neutral2_700 else R.color.neutral2_200)
    fun accent(c: Context) = c.getColor(if (light(c)) R.color.accent1_700 else R.color.accent1_200)
    fun onAccent(c: Context) = c.getColor(if (light(c)) R.color.accent1_50 else R.color.accent1_900)

    const val HOME = WallpaperManager.FLAG_SYSTEM
    const val LOCK = WallpaperManager.FLAG_LOCK
    sealed class Choice(val name: String)
    class Photo(val uri: Uri) : Choice("Your photo")
    class Gradient(name: String, val light: Boolean, val base: Int, val glow: Int, val x: Float, val y: Float) : Choice(name)
    val all = listOf(
        Gradient("Charcoal", false, 0x101010, 0x555555, .15f, .12f),
        Gradient("Midnight", false, 0x0B101A, 0x415773, .85f, .65f),
        Gradient("Pine", false, 0x0C1615, 0x44645A, .08f, .82f),
        Gradient("Plum", false, 0x170F19, 0x634D66, .70f, .24f),
        Gradient("Pearl", true, 0xC2C2C2, 0xFCFCFC, .50f, .35f),
        Gradient("Sky", true, 0xB0C8DC, 0xF6FAFC, .20f, .75f),
        Gradient("Sand", true, 0xD6BFA9, 0xFCF9ED, .85f, .15f),
        Gradient("Mint", true, 0xB2CFC4, 0xF1FCF8, .10f, .20f)
    )

    // Keep the old home key. A retired filename or photo starts a fresh cycle.
    private val keys = mapOf(HOME to "wallpaper", LOCK to "lock")
    internal fun changes(choice: Choice, screens: Int) = keys.filterKeys { screens and it != 0 }.values.associateWith { choice.name }

    /** A name, a mood, or the next one in the same mood. Null when there is nothing like it. */
    internal fun pick(wish: String, screens: Int, saved: Map<String, *>): Gradient? {
        val words = wish.lowercase().split(Regex("\\W+")).filter { it.isNotEmpty() }
        all.firstOrNull { it.name.lowercase() in words }?.let { return it }
        val key = keys.getValue(if (screens == LOCK) LOCK else HOME)
        val current = all.firstOrNull { it.name == saved[key] }
        val light = when {
            "light" in words || "bright" in words -> true
            "dark" in words -> false
            words.isEmpty() || words.any { it in setOf("next", "another", "other", "new", "different", "change", "random") } -> current?.light ?: (saved["light"] == true)
            else -> return null
        }
        val group = all.filter { it.light == light }
        return group[(group.indexOf(current) + 1) % group.size]
    }

    internal fun isLight(pixels: IntArray): Boolean {
        val sum = pixels.sumOf { p -> 299L * (p shr 16 and 255) + 587L * (p shr 8 and 255) + 114L * (p and 255) }
        return sum >= pixels.size * 128000L
    }

    fun bright(b: Bitmap): Boolean {
        val sample = Bitmap.createScaledBitmap(b, 48, 48, true)
        val pixels = IntArray(48 * 48)
        sample.getPixels(pixels, 0, 48, 0, 0, 48, 48)
        if (sample !== b) sample.recycle()
        return isLight(pixels)
    }

    private fun Gradient.draw(b: Bitmap) {
        val canvas = Canvas(b)
        val w = b.width.toFloat(); val h = b.height.toFloat()
        canvas.drawColor(base or 0xFF000000.toInt())
        val paint = Paint()
        fun spot(cx: Float, cy: Float, alpha: Int) {
            paint.shader = RadialGradient(w * cx, h * cy, maxOf(w, h) * .74f, glow or (alpha shl 24), glow, Shader.TileMode.CLAMP)
            canvas.drawPaint(paint)
        }
        spot(x, y, 255); spot(1 - x, 1 - y, 135)
        // Equal noise in all channels keeps the neutral gradients neutral.
        val random = Random(42)
        val row = IntArray(b.width)
        for (line in 0 until b.height) {
            b.getPixels(row, 0, row.size, 0, line, row.size, 1)
            for (i in row.indices) row[i] += random.nextInt(-2, 3) * 0x010101
            b.setPixels(row, 0, row.size, 0, line, row.size, 1)
        }
    }

    // ImageDecoder applies EXIF orientation. Bound both the pixel count and panorama length before allocation.
    private fun Photo.draw(c: Context, b: Bitmap) {
        val src = ImageDecoder.createSource(c.contentResolver, uri)
        val image = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width; val h = info.size.height
            val scale = minOf(1.0, kotlin.math.sqrt(2.0 * b.width * b.height / w / h),
                2.0 * maxOf(b.width, b.height) / maxOf(w, h))
            decoder.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
        }
        try {
            val scale = maxOf(b.width.toFloat() / image.width, b.height.toFloat() / image.height)
            Canvas(b).apply {
                drawColor(android.graphics.Color.BLACK)
                translate((b.width - image.width * scale) / 2, (b.height - image.height * scale) / 2)
                scale(scale, scale)
                drawBitmap(image, null, android.graphics.Rect(0, 0, image.width, image.height), Paint(Paint.FILTER_BITMAP_FLAG))
            }
        } finally { image.recycle() }
    }

    fun render(c: Context, choice: Choice, width: Int, height: Int): Bitmap {
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        when (choice) {
            is Gradient -> choice.draw(b)
            is Photo -> choice.draw(c, b)
        }
        return b
    }

    private fun full(c: Context, choice: Choice): Bitmap {
        val display = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        if (android.os.Build.VERSION.SDK_INT < 31) {
            val size = android.graphics.Point()
            display.getRealSize(size)
            return render(c, choice, size.x, size.y)
        }
        val window = c.createWindowContext(display, WindowManager.LayoutParams.TYPE_APPLICATION, null)
        val bounds = window.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        return render(c, choice, bounds.width(), bounds.height())
    }

    @Synchronized fun apply(c: Context, choice: Choice, screens: Int) {
        val b = full(c, choice)
        try {
            check(WallpaperManager.getInstance(c).setBitmap(b, null, true, screens) > 0)
            val edit = prefs(c).edit()
            changes(choice, screens).forEach { (key, name) -> edit.putString(key, name) }
            if (screens and HOME != 0) edit.putBoolean("light", if (choice is Gradient) choice.light else bright(b))
            check(edit.commit())
        } finally { b.recycle() }
        if (screens and HOME == 0) return
        ClockWidget.refresh(c); TasksWidget.refresh(c); MusicWidget.refresh(c); SystemWidget.refresh(c)
    }

    /** Only the system wallpaper screen can enable motion. */
    fun nativeScreen(c: Context, choice: Choice): Intent {
        val uri = if (choice is Photo) choice.uri else {
            val b = full(c, choice)
            val file = Shared.file(c, "wallpaper_${choice.name}.png")
            try { file.outputStream().use { check(b.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            finally { b.recycle() }
            Shared.uri(c, file.name)
        }
        return WallpaperManager.getInstance(c).getCropAndSetWallpaperIntent(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Synchronized fun choose(c: Context, wish: String, screen: String): String {
        val lock = screen.contains("lock", true)
        val home = screen.contains("home", true)
        val place = when {
            lock && !home -> LOCK
            home && !lock -> HOME
            else -> HOME or LOCK
        }
        val choice = pick(wish, place, prefs(c).all) ?: error("there is no wallpaper called $wish. There are ${all.joinToString { it.name }}, or a photo chosen on the Wallpapers page")
        apply(c, choice, place)
        return choice.name + when (place) { LOCK -> " on the lock screen"; HOME -> " on the home screen"; else -> " on both screens" }
    }
}
