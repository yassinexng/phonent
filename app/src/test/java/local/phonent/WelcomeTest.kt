package local.phonent

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.EditText
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WelcomeTest {
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun top(v: View, root: View): Int { var y = 0; var x = v; while (x !== root) { y += x.top; x = x.parent as View }; return y }

    /** The title of every page must be above the buttons, standing and lying down, without scrolling. */
    @Test fun titleIsVisible() {
        for (shape in listOf("w360dp-h720dp", "w360dp-h400dp", "w720dp-h330dp-land", "w800dp-h330dp-land")) {
            RuntimeEnvironment.setQualifiers("$shape-xhdpi")
            val control = Robolectric.buildActivity(MainActivity::class.java).create()
            val m = control.get()
            val screen = m.resources.displayMetrics
            for (n in 0..4) {
                val page = Welcome.page(m, n)
                page.measure(View.MeasureSpec.makeMeasureSpec(screen.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(screen.heightPixels, View.MeasureSpec.EXACTLY))
                page.layout(0, 0, screen.widthPixels, screen.heightPixels)
                val words = all(page).filterIsInstance<TextView>()
                val title = words.first()
                val next = words.last()
                assertTrue("$shape page $n", title.height > 0 && top(title, page) >= 0 && top(title, page) + title.height <= top(next, page))
            }
            control.destroy()
        }
    }

    private fun shown(v: View): List<View> = if (v.visibility != View.VISIBLE) emptyList() else listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { shown(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View): List<String> = shown(v).filterIsInstance<TextView>().map { it.text.toString() }
    private fun fit(v: View, m: MainActivity) {
        val screen = m.resources.displayMetrics
        v.measure(View.MeasureSpec.makeMeasureSpec(screen.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(screen.heightPixels, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, screen.widthPixels, screen.heightPixels)
    }
    private fun stage(m: MainActivity) = m.requireViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
    /** The newest page: the one before it may still be sliding away. */
    private fun current(m: MainActivity): View = stage(m).let { it.getChildAt(it.childCount - 1) }
    private fun tap(page: View, label: String) {
        var v: View = shown(page).filterIsInstance<TextView>().first { it.text.toString() == Words.say(label) }
        while (!v.isClickable) v = v.parent as View
        assertTrue(label, v.performClick())
    }
    /** Every button is at least 48 dp both ways, and one without words has a name. */
    private fun buttons(page: View, m: MainActivity, where: String) {
        for (v in shown(page).filter { it.isClickable && it !is AdapterView<*> }) {
            assertTrue("$where: small target ${v.width}x${v.height} ${texts(v)} ${v.contentDescription}", v.width >= m.ui.dp(48) && v.height >= m.ui.dp(48))
            assertTrue("$where: button without a name", texts(v).any { it.isNotBlank() } || !v.contentDescription.isNullOrBlank() || v is EditText)
        }
    }

    @Test fun pagesFit() {
        val app = RuntimeEnvironment.getApplication()
        for (shape in listOf("w320dp-h640dp", "w360dp-h740dp", "w640dp-h320dp-land")) for (scale in listOf(1f, 2f)) for (language in listOf("en", "fr", "ar", "es")) {
            RuntimeEnvironment.setQualifiers("$shape-xhdpi")
            RuntimeEnvironment.setFontScale(scale)
            Options.set(app, Options.language, Words.codes.indexOf(language))
            val control = Robolectric.buildActivity(MainActivity::class.java).create()
            val m = control.get()
            for (n in 0..4) {
                val where = "$language $shape ${scale}x page $n"
                val page = Welcome.page(m, n)
                fit(page, m)
                buttons(page, m, where)
                for (v in shown(page).filterIsInstance<TextView>().filter { it.text.isNotEmpty() }) {
                    val l = v.layout
                    assertTrue("$where: clipped ${v.text}", l != null && l.height <= v.height - v.compoundPaddingTop - v.compoundPaddingBottom && l.getLineEnd(l.lineCount - 1) == v.text.length)
                    var child: View = v
                    while (child !== page) {
                        val parent = child.parent as ViewGroup
                        assertTrue("$where: outside ${v.text}", child.left >= 0 && child.right <= parent.width && child.top >= 0 && (parent is ScrollView || child.bottom <= parent.height))
                        child = parent
                    }
                }
                val foot = if (n == 4) listOf("Start") else listOf("Skip", "Next")
                val title = shown(page).filterIsInstance<TextView>().first()
                for (label in foot) {
                    val b = shown(page).filterIsInstance<TextView>().first { it.text.toString() == Words.say(label) }
                    assertEquals("$where: $label", 1, b.lineCount)
                    assertTrue("$where: title above $label", top(title, page) + title.height <= top(b, page))
                }
                assertTrue("$where: no page number", shown(page).any { it.contentDescription == Words.say("Page ${n + 1} of 5") })
            }
            control.destroy()
        }
    }

    @Test fun opensWhereItWasLeft() {
        val first = Robolectric.buildActivity(MainActivity::class.java).create()
        tap(current(first.get()), "Next")
        tap(current(first.get()), "Next")
        first.destroy()
        val control = Robolectric.buildActivity(MainActivity::class.java).create()
        val m = control.get()
        assertTrue("You stay in charge" in texts(current(m)))
        m.goBack()
        assertTrue("Try it now" in texts(current(m)))
        tap(current(m), "Skip")
        assertTrue("Use your computer too" in texts(current(m)))
        assertFalse(Look.prefs(m).getBoolean("welcomed", false))
        tap(current(m), "Start")
        assertTrue(Look.prefs(m).getBoolean("welcomed", false))
        assertTrue("Hi there" in texts(current(m)))
        control.destroy()
    }

    @Test fun sumWorksWithoutModel() {
        val control = Robolectric.buildActivity(MainActivity::class.java).create()
        val page = Welcome.page(control.get(), 1)
        tap(page, "Work it out")
        assertTrue(texts(page).toString(), "Result: 408" in texts(page))
        shown(page).filterIsInstance<EditText>().single().setText("hello")
        tap(page, "Work it out")
        assertTrue("Type a sum, such as 24 × 17." in texts(page))
        control.destroy()
    }

    @Test fun modelPageSaysWhatIsThere() {
        val control = Robolectric.buildActivity(MainActivity::class.java).create()
        val m = control.get()
        assertTrue("Choose a model file" in texts(Welcome.page(m, 3)))
        assertFalse("model" in texts(Settings.page(m)))
        File(Options.folder(m), "Test.litertlm").writeText("x")
        val page = texts(Welcome.page(m, 3))
        assertFalse("Choose a model file" in page)
        assertTrue(page.toString(), page.any { it.startsWith("Test · ") })
        assertTrue("Test" in texts(Settings.page(m)))
        control.destroy()
    }

    @Test fun guideOpensFromSettings() {
        Look.prefs(RuntimeEnvironment.getApplication()).edit().putBoolean("welcomed", true).commit()
        val control = Robolectric.buildActivity(MainActivity::class.java).create()
        val m = control.get()
        m.open { Settings.page(m) }
        tap(current(m), "Guide")
        assertTrue("Meet Phonent" in texts(current(m)))
        assertTrue(Look.prefs(m).getBoolean("welcomed", false))
        m.goBack()
        assertTrue("Settings" in texts(current(m)))
        control.destroy()
    }

    @Test fun everydayButtonsHaveNamesAndRoom() {
        val app = RuntimeEnvironment.getApplication()
        Look.prefs(app).edit().putBoolean("welcomed", true).commit()
        for (language in listOf("en", "fr", "ar", "es")) for (name in listOf("", "Test")) {
            RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
            Options.set(app, Options.language, Words.codes.indexOf(language))
            Memory.set(app, mapOf("name" to name))
            val control = Robolectric.buildActivity(MainActivity::class.java).create()
            val m = control.get()
            for ((title, page) in listOf("home" to Screens.home(m), "chats" to Screens.chats(m), "profile" to Screens.profile(m), "settings" to Settings.page(m))) {
                fit(page, m)
                buttons(page, m, "$language $title")
                if (title == "home" || title == "profile") assertTrue("$language $title: profile button", shown(page).any { it.isClickable && it.contentDescription == Words.say("Profile") })
            }
            control.destroy()
        }
    }

    @Test fun emptyChatListOffersNewChat() {
        Look.prefs(RuntimeEnvironment.getApplication()).edit().putBoolean("welcomed", true).commit()
        val control = Robolectric.buildActivity(MainActivity::class.java).setup()
        val m = control.get()
        m.open { Screens.chats(m) }
        val end = System.nanoTime() + 5_000_000_000L
        while ("New chat" !in texts(current(m)) && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertTrue("New chat" in texts(current(m)))
        assertFalse("Touch and hold a conversation to delete it." in texts(current(m)))
        control.destroy()
    }
}
