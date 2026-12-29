package local.phonent

import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsLayoutTest {
    private val errors = linkedMapOf<String, String>()

    @Test fun settingsFit() {
        val app = RuntimeEnvironment.getApplication()
        Memory.set(app, mapOf("about" to "API"))
        Memory.add(app, "Test")
        Reminders.add(app, "Test", System.currentTimeMillis() + 3600000)
        MiniApps.save(app, "test", "<p>Test</p>", false)
        for (width in listOf(360, 320)) for (scale in listOf(1f, 2f)) {
            RuntimeEnvironment.setQualifiers("w${width}dp-h720dp-xhdpi")
            RuntimeEnvironment.setFontScale(scale)
            for (language in listOf("ar", "fr", "es", "en")) {
                Options.set(app, Options.language, Words.codes.indexOf(language))
                val control = Robolectric.buildActivity(MainActivity::class.java).create()
                val m = control.get()
                assertEquals(language == "ar", Words.rtl)
                assertEquals(scale, m.resources.configuration.fontScale)
                assertTrue(m.ui.text("Test").textSize >= m.ui.dp(if (scale == 2f) 28 else 16))
                screens(m, width, "$language $width dp ${scale}x")
                control.destroy()
            }
        }
        assertTrue(errors.values.joinToString("\n"), errors.isEmpty())
    }

    private fun screens(m: MainActivity, width: Int, config: String) {
        val stage = m.requireViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        fun page(title: String, open: () -> Unit): ViewGroup {
            stage.removeAllViews()
            open()
            stage.fit(m.ui.dp(width), m.ui.dp(720))
            val page = stage.getChildAt(0) as ViewGroup
            inspect(page, "$config $title")
            return page
        }
        fun ViewGroup.tap(label: String) {
            var v: View = texts().first { it.text.toString() == Words.say(label) }
            while (!v.isClickable) v = v.parent as View
            assertTrue(v.performClick())
        }
        val profile = page("Profile") { m.open { Screens.profile(m) } }
        for (key in listOf("App theme", "Monochrome", "Web search", "Web: ask", "WhatsApp sending", "Off")) {
            assertTrue("$config $key", profile.texts().any { it.text.toString() == Words.say(key) })
        }
        for (title in listOf("Home screen widgets", "Web search")) {
            profile.tap(title)
            val dialog = ShadowDialog.getLatestDialog()
            val sheet = dialog.requireViewById<ViewGroup>(android.R.id.content)
            sheet.fit(m.ui.dp(width - 24), m.ui.dp(720))
            inspect(sheet, "$config $title")
            dialog.dismiss()
        }
        for (title in listOf("Personal data", "What I remember", "Reminders", "App theme", "Wallpapers", "My apps")) {
            page(title) { profile.tap(title) }
        }
        val settings = page("Settings") { profile.tap("Settings") }
        for (title in listOf("Your computer", "Backup", "What Phonent may do", "Model on this phone", "API connection", "Usage and limits", "MCP servers")) {
            val child = page(title) { settings.tap(title) }
            if (title == "MCP servers") page("Add a server") { child.tap("Add a server") }
        }
        page("What Phonent did") {
            settings.tap("What Phonent did")
            val end = System.nanoTime() + 5_000_000_000L
            while (stage.texts().size == 1 && System.nanoTime() < end) shadowOf(Looper.getMainLooper()).idle()
            assertTrue(stage.texts().size > 1)
        }
    }

    private fun View.fit(w: Int, h: Int) {
        measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        layout(0, 0, w, h)
    }

    private fun View.texts(): List<TextView> = when {
        visibility != View.VISIBLE -> emptyList()
        this is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).texts() }
        this is TextView && text.isNotEmpty() -> listOf(this)
        else -> emptyList()
    }

    private fun inspect(root: ViewGroup, where: String) {
        fun problem(reason: String, v: TextView) {
            errors.putIfAbsent(reason, "$where: $reason (${v.text.take(24)})")
        }
        val boxes = mutableMapOf<TextView, Rect>()
        for (v in root.texts()) {
            val l = v.layout
            if (l == null || l.lineCount == 0 || l.height > v.height - v.compoundPaddingTop - v.compoundPaddingBottom ||
                l.getLineEnd(l.lineCount - 1) < v.text.length || (0 until l.lineCount).any {
                    l.getEllipsisCount(it) > 0 || l.getLineLeft(it) < -1 || l.getLineRight(it) > v.width - v.compoundPaddingLeft - v.compoundPaddingRight + 1
                }) problem("clipped text", v)
            val box = Rect(0, 0, v.width, v.height)
            var child: View = v
            while (child !== root) {
                box.offset(child.left, child.top)
                val parent = child.parent as ViewGroup
                if (child.left < 0 || child.right > parent.width || child.top < 0 || parent !is ScrollView && child.bottom > parent.height)
                    problem("outside parent", v)
                child = parent
            }
            if (boxes.values.any { Rect.intersects(it, box) }) problem("overlapping texts", v)
            boxes[v] = box
            for (word in listOf("Monochrome", "WhatsApp")) {
                val start = v.text.indexOf(word)
                if (start >= 0 && l?.isRtlCharAt(start) == true) problem("reversed Latin text", v)
            }
            if (Words.rtl && v.layoutDirection != View.LAYOUT_DIRECTION_RTL) problem("not mirrored", v)
        }
        assertTrue(where, boxes.isNotEmpty())
        fun rows(group: ViewGroup) {
            val first = group.getChildAt(0)
            val last = group.getChildAt(group.childCount - 1)
            val arrow = if (first is ImageView && first.contentDescription == Words.say("Back")) first else last as? ImageView
            val texts = group.texts()
            if (arrow != null && texts.isNotEmpty() && Words.rtl && (!arrow.drawable.isAutoMirrored || arrow.drawable.layoutDirection != View.LAYOUT_DIRECTION_RTL))
                problem("arrow direction", texts.first())
            if (group.isClickable && texts.size == 2) {
                val (label, value) = texts.map { boxes.getValue(it) }
                val gap = if (Words.rtl) label.left - value.right else value.left - label.right
                if (value.top < label.bottom && gap <= 0) problem("label/value order or gap", texts.first())
                if (first is ImageView && value.top < label.bottom && texts.any { it.lineCount > 1 })
                    problem("value should be below label", texts.first())
            }
            for (i in 0 until group.childCount) (group.getChildAt(i) as? ViewGroup)?.let(::rows)
        }
        rows(root)
    }
}
