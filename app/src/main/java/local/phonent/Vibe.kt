package local.phonent

import android.app.WallpaperManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.MediaStore

/** The wallpapers. The home wallpaper also decides whether the widgets are dark or light. */
object Vibe {
    private fun prefs(c: Context) = c.getSharedPreferences("vibe", 0)
    fun light(c: Context) = prefs(c).getBoolean("light", false)
    fun current(c: Context) = prefs(c).getString("wallpaper", "")

    fun text(c: Context) = c.getColor(if (light(c)) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_50)
    fun soft(c: Context) = c.getColor(if (light(c)) android.R.color.system_neutral2_700 else android.R.color.system_neutral2_200)
    fun accent(c: Context) = c.getColor(if (light(c)) android.R.color.system_accent1_700 else android.R.color.system_accent1_200)
    fun onAccent(c: Context) = c.getColor(if (light(c)) android.R.color.system_accent1_50 else android.R.color.system_accent1_900)

    fun all(c: Context) = c.assets.list("vibes").orEmpty().toList()
    fun title(file: String) = file.substringAfter('-').removeSuffix(".jpg").replace('-', ' ').replaceFirstChar { it.uppercase() }

    const val HOME = WallpaperManager.FLAG_SYSTEM
    const val LOCK = WallpaperManager.FLAG_LOCK

    /** Sets the wallpaper on the chosen screens. Call off the main thread. */
    fun apply(c: Context, file: String, screens: Int = HOME or LOCK) {
        c.assets.open("vibes/$file").use { WallpaperManager.getInstance(c).setStream(it, null, true, screens) }
        if (screens and HOME == 0) return
        prefs(c).edit().putString("wallpaper", file).putBoolean("light", file.startsWith("light")).commit()
        ClockWidget.refresh(c); TasksWidget.refresh(c); MusicWidget.refresh(c); SystemWidget.refresh(c)
    }

    /** Picks by mood or by name, and moves on to the next one when asked again. */
    /** Opens the picture in the phone's own wallpaper screen, which has the 3D effect. Apps cannot switch it on themselves. */
    fun nativeScreen(c: Context, file: String): Intent {
        val table = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val name = "phonent-$file"
        val saved = c.contentResolver.query(table, arrayOf("_id"), "_display_name = ? AND owner_package_name = ?", arrayOf(name, c.packageName), null)
            ?.use { if (it.moveToFirst()) ContentUris.withAppendedId(table, it.getLong(0)) else null }
        val uri = saved ?: c.contentResolver.insert(table, ContentValues().apply {
            put("_display_name", name); put("mime_type", "image/jpeg"); put("relative_path", "Pictures/Ink")
        })!!.also { new -> c.contentResolver.openOutputStream(new)!!.use { out -> c.assets.open("vibes/$file").use { it.copyTo(out) } } }
        return WallpaperManager.getInstance(c).getCropAndSetWallpaperIntent(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun choose(c: Context, wish: String, screen: String): String {
        val files = all(c)
        val word = wish.lowercase().trim()
        val named = files.firstOrNull { word.isNotEmpty() && word.replace(' ', '-') in it.substringAfter('-') }
        val group = files.filter { it.startsWith(if ("light" in word || "bright" in word) "light" else if ("dark" in word) "dark" else if (light(c)) "light" else "dark") }
        val file = named ?: group[(group.indexOf(current(c)) + 1) % group.size]
        val place = when { "lock" in screen.lowercase() && "home" in screen.lowercase() -> HOME or LOCK; "lock" in screen.lowercase() -> LOCK; "home" in screen.lowercase() -> HOME; else -> HOME or LOCK }
        apply(c, file, place)
        return title(file) + when (place) { LOCK -> " on the lock screen"; HOME -> " on the home screen"; else -> " on both screens" }
    }
}
